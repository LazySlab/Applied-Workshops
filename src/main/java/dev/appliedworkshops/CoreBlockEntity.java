package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.security.IActionHost;
import appeng.api.storage.ISubMenuHost;
import appeng.api.util.AECableType;
import appeng.capabilities.Capabilities;
import appeng.menu.ISubMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.network.NetworkHooks;
import org.jetbrains.annotations.Nullable;

public final class CoreBlockEntity extends BlockEntity implements MenuProvider, ISubMenuHost, IActionHost, IInWorldGridNodeHost {
    private UUID roomId, binding;
    /** Whose it is, for an index that has never heard of the room. Null if an older version set it down. */
    private @Nullable UUID owner;
    /** What was on its way when this chunk was saved, until somebody asks for the room. */
    private @Nullable CompoundTag last;
    // Placement protections can roll back setPlacedBy before the server calls onPlace.
    private ServerPlayer pendingOwner;
    private ItemStack pendingKey;
    private boolean running, hasTickets;
    /** The machines standing above it that have just been taken out, see {@link MachineMover}. */
    final Map<BlockPos, Block> returned = new HashMap<>();
    private final WorkshopNetwork network = new WorkshopNetwork(this);
    private final IEnergyStorage input = new IEnergyStorage() {
        @Override public int receiveEnergy(int amount, boolean simulate) { return (int) CoreBlockEntity.this.receiveEnergy(amount, simulate); }
        @Override public int extractEnergy(int amount, boolean simulate) { return 0; }
        @Override public int getEnergyStored() {
            var r = room();
            return r == null ? 0 : (int) Math.min(Integer.MAX_VALUE, r.energy);
        }
        @Override public int getMaxEnergyStored() {
            var r = room();
            return r == null ? 0 : (int) Math.min(Integer.MAX_VALUE, Math.max(r.energy, WorkshopPower.capacity(r)));
        }
        @Override public boolean canExtract() { return false; }
        @Override public boolean canReceive() { return true; }
    };
    /** What cables and AE2 get hold of. */
    private final LazyOptional<IEnergyStorage> powered = LazyOptional.of(() -> input);
    private final LazyOptional<IInWorldGridNodeHost> wired = LazyOptional.of(() -> network);

    public CoreBlockEntity(BlockPos pos, BlockState state) { super(AppliedWorkshops.CORE_ENTITY.get(), pos, state); }
    public WorkshopNetwork network() { return network; }
    IEnergyStorage powerInput() { return input; }
    // A flux accessor never asks for the capability. To it the core would be a machine outside that it has to feed, until the network it belongs to is empty.
    @Override public @Nullable IGridNode getGridNode(Direction side) { return network.getGridNode(side); }
    @Override public AECableType getCableConnectionType(Direction side) { return network.getCableConnectionType(side); }

    @Override public <T> LazyOptional<T> getCapability(Capability<T> kind, @Nullable Direction side) {
        if (isRemoved()) return LazyOptional.empty();
        if (kind == ForgeCapabilities.ENERGY) return powered.cast();
        if (kind == Capabilities.IN_WORLD_GRID_NODE_HOST) return wired.cast();
        return super.getCapability(kind, side);
    }

    @Override public void invalidateCaps() {
        super.invalidateCaps();
        for (var port : List.of(powered, wired)) port.invalidate();
    }
    public long receiveEnergy(long max, boolean simulate) {
        Room r = room();
        if (r == null || max <= 0 || isRemoved()) return 0;
        long accepted = WorkshopPower.accept(r, max, simulate);
        if (accepted > 0 && !simulate) dirty();
        return accepted;
    }
    public @Nullable Room room() {
        if (roomId == null || !(level instanceof ServerLevel server)) return null;
        Room r = RoomStore.get(server).byId(roomId);
        if (r == null || !r.binding.equals(binding) || r.core == null || !r.core.dimension().equals(server.dimension())
                || !r.core.pos().equals(worldPosition)) return null;
        if (last != null) {
            if (Transit.catchUp(r, last)) RoomStore.get(server).setDirty();
            last = null;
        }
        return r;
    }
    /** Anybody may, as with AE2. To keep strangers out is what claimed land is for. */
    public boolean canManage(Player player) {
        return !isRemoved() && room() != null && player.level() == level && !player.isSpectator()
                && level.getBlockEntity(worldPosition) == this && new AABB(worldPosition).distanceToSqr(player.getEyePosition()) < Mth.square(player.getBlockReach() + 4);
    }
    void commitPlacement() {
        if (pendingOwner == null) return;
        ServerPlayer owner = pendingOwner;
        ItemStack item = pendingKey;
        pendingOwner = null;
        pendingKey = null;
        place(owner, item);
    }
    void place(ServerPlayer player, ItemStack stack) {
        ServerLevel server = (ServerLevel) level;
        if (server.captureBlockSnapshots) {
            pendingOwner = player;
            pendingKey = stack.copyWithCount(1);
            return;
        }
        if (roomId != null) return;
        CompoundTag key = stack.hasTag() ? stack.getTag() : new CompoundTag();
        RoomStore store = RoomStore.get(server);
        if (key.hasUUID("Room") && !store.unknown(key.getUUID("Room"))) {
            Room existing = store.byId(key.getUUID("Room"));
            if (existing == null || !key.hasUUID("Binding") || !existing.binding.equals(key.getUUID("Binding")) || stands(server, existing)) {
                player.displayClientMessage(message("invalid_binding"), true);
                return;
            }
            if (existing.isUnused(server)) existing.owner = player.getUUID(); // As with a new one: it looks just like that, and he may have been given it.
            bind(existing);
            store.users.add(player.getUUID()); // It has come out of his bag, and he need not be its owner.
        } else {
            Room fresh = Room.create(server, worldPosition, player.getUUID());
            fresh.workshops.add(new Workshop("")); // Nobody wants to start by pressing "New".
            bind(fresh);
        }
    }
    void bind(Room r) {
        var here = GlobalPos.of(level.dimension(), worldPosition);
        if (r.core != null && !r.core.equals(here)) throw new IllegalStateException("Room already attached");
        if (room() != null && room() != r) throw new IllegalStateException("Core already bound");
        last = null; // That was another room.
        r.binding = UUID.randomUUID();
        attach(r);
    }
    private void attach(Room r) {
        r.core = GlobalPos.of(level.dimension(), worldPosition);
        roomId = r.id;
        binding = r.binding;
        owner = r.owner;
        changed();
        MoveSaver.coreMoved((ServerLevel) level, worldPosition, r);
    }
    /**
     * Chunks are saved within seconds. If the power fails before the index is, that one has never heard of a new core, and
     * nothing can have been in its room yet. Under the same numbers the core still fits if a backup of the index returns.
     */
    private @Nullable Room reopen(@Nullable UUID who) {
        if (who == null || roomId == null || binding == null) return null;
        RoomStore store = RoomStore.get((ServerLevel) level);
        if (!store.unknown(roomId)) return null;
        last = null; // If it had a room, that one has been deleted since, with whatever was on its way there.
        Room fresh = new Room(roomId, who, binding);
        fresh.workshops.add(new Workshop(""));
        store.add(fresh);
        attach(fresh);
        return fresh;
    }
    /** If nobody knows whose it is, it belongs to whoever uses it first. */
    void touch(ServerPlayer player) { if (owner == null) reopen(player.getUUID()); }
    /**
     * Whether the core of this room is where the index has it. When it was taken away just before a crash, the index can have
     * missed that, and the room would be locked forever. If nobody is there, the file will tell. No need to wake up that place.
     */
    static boolean stands(ServerLevel any, Room r) {
        if (r.core == null) return false;
        ServerLevel there = any.getServer().getLevel(r.core.dimension());
        if (there != null && (there.isLoaded(r.core.pos()) ? there.getBlockEntity(r.core.pos()) instanceof CoreBlockEntity core && core.room() == r : written(there, r))) return true;
        r.lastCore = r.core;
        r.core = null;
        RoomStore.get(any).setDirty();
        return false;
    }
    private static boolean written(ServerLevel there, Room r) {
        BlockPos pos = r.core.pos();
        try {
            return there.getChunkSource().chunkMap.read(new ChunkPos(pos)).join().stream()
                    .flatMap(chunk -> chunk.getList("block_entities", Tag.TAG_COMPOUND).stream()).map(CompoundTag.class::cast)
                    .anyMatch(tile -> tile.getInt("x") == pos.getX() && tile.getInt("y") == pos.getY() && tile.getInt("z") == pos.getZ()
                            && tile.hasUUID("Room") && tile.getUUID("Room").equals(r.id) && tile.hasUUID("Binding") && tile.getUUID("Binding").equals(r.binding));
        } catch (CompletionException unreadable) {
            return false; // Nor would there be a core if somebody went there.
        }
    }
    public @Nullable Component recover(ServerPlayer player, UUID target) {
        Room current = room();
        if (!canManage(player) || current == null) return message("invalid");
        ServerLevel server = (ServerLevel) level;
        if (!current.isUnused(server)) return message("core_in_use");
        RoomStore store = RoomStore.get(server);
        Room old = store.byId(target);
        if (old == null || !old.belongs(player)) return message("not_your_room");
        if (stands(server, old)) return message("old_core");
        if (Long.MAX_VALUE - old.energy < current.energy) return message("invalid");
        detach();
        old.energy += current.energy;
        old.souls += current.souls;
        current.energy = 0;
        store.discard(current);
        bind(old);
        return null;
    }
    /**
     * He wants nothing back of what is in there. Those he plays with cannot say that for him: he may be on his way with the core.
     * The machines stay where they are, for nobody ever gets to that place, and no other room is given it.
     * So whoever regrets this only needs the index from a backup.
     */
    @Nullable Component abandon(ServerPlayer player, @Nullable UUID target) {
        ServerLevel server = (ServerLevel) level;
        RoomStore store = RoomStore.get(server);
        Room old = store.byId(target);
        if (old == null || !old.owner.equals(player.getUUID())) return message("not_your_room");
        if (stands(server, old)) return message("old_core");
        if (old.workshops.stream().anyMatch(w -> MachineMover.hasRecovery(server, old, w))) return message("on_hold");
        old.energy = 0;
        store.discard(old);
        return null;
    }
    void detach() {
        Room r = room();
        if (r != null) {
            releaseTickets();
            r.lastCore = r.core;
            r.core = null;
            dirty();
            MoveSaver.coreMoved((ServerLevel) level, worldPosition, r);
        } else if (roomId != null && binding != null && level instanceof ServerLevel server) {
            RoomStore.get(server).detachQuarantined(roomId, binding, GlobalPos.of(server.dimension(), worldPosition));
        }
        // Keep the two IDs until loot is generated, but room() no longer resolves here.
    }
    public void dirty() {
        if (!(level instanceof ServerLevel server)) return;
        Room r = room();
        if (r != null) r.stir(server);
        else RoomStore.get(server).setDirty();
    }
    public void changed() {
        dirty();
        setChanged();
        if (running) network.patternsChanged();
    }
    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel && !running) {
            running = true;
            network.onLoad();
        }
    }
    void serverTick() {
        if (!running || isRemoved()) return;
        Room r = room();
        if (r == null) r = reopen(owner);
        if (r == null) return;
        if (!hasTickets) {
            MachineMover.activate(this);
            hasTickets = true;
        }
        network.tick();
        SoulBoost.tick(this, r, WorkshopPower.tick(this, r));
        Routing.tick(this);
    }
    private void releaseTickets() {
        MachineMover.deactivate(this);
        hasTickets = false;
    }
    private void stop() {
        if (!running) return;
        running = false;
        releaseTickets();
        network.onUnload();
    }
    @Override public void onChunkUnloaded() { stop(); super.onChunkUnloaded(); }
    @Override public void setRemoved() { stop(); super.setRemoved(); }
    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        writeKey(tag);
        if (owner != null) tag.putUUID("Owner", owner);
        CompoundTag ae = new CompoundTag();
        network.save(ae);
        tag.put("Ae", ae);
        Room r = last == null ? room() : null; // Nobody has asked yet, so nothing has changed either.
        if (last != null) tag.put("Transit", last);
        else if (r != null) tag.put("Transit", Transit.write(r));
    }
    @Override public void load(CompoundTag tag) {
        super.load(tag);
        roomId = tag.hasUUID("Room") ? tag.getUUID("Room") : null;
        binding = tag.hasUUID("Binding") ? tag.getUUID("Binding") : null;
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        network.load(tag.getCompound("Ae"));
        last = tag.contains("Transit") ? tag.getCompound("Transit") : null;
    }
    private void writeKey(CompoundTag tag) {
        if (roomId != null && binding != null) {
            tag.putUUID("Room", roomId);
            tag.putUUID("Binding", binding);
        }
    }
    /** Onto the item, next to whatever is there already. */
    void writeKey(ItemStack stack) {
        CompoundTag key = stack.getOrCreateTag();
        writeKey(key);
        Room left = roomId != null && level instanceof ServerLevel server ? RoomStore.get(server).byId(roomId) : null;
        if (left != null && !left.isUnused((ServerLevel) level)) {
            key.putInt("Machines", left.workshops.stream().mapToInt(w -> w.machines.size()).sum()); // For the tooltip.
        }
        if (key.isEmpty()) stack.setTag(null);
    }

    @Override public Component getDisplayName() { return Component.translatable("block.appliedworkshops.core"); }
    @Override public CoreMenu createMenu(int id, Inventory inv, Player player) {
        return canManage(player) ? new CoreMenu(id, inv, this, null) : null;
    }
    void open(ServerPlayer player) { open(player, null); }
    /** With a place, right where he was. */
    private void open(ServerPlayer player, @Nullable CoreMenu.Place place) {
        var menu = new CoreMenu[1]; // This version asks for what goes along before it asks for the menu, but the menu may bring one more workshop with it, and that needs its row.
        NetworkHooks.openScreen(player, new SimpleMenuProvider((id, inv, user) -> menu[0], getDisplayName()), buf -> {
            menu[0] = new CoreMenu(player.containerCounter, player.getInventory(), this, place);
            buf.writeBlockPos(worldPosition).writeVarInt(Rows.wanted(room())).writeUUID(place == null ? CoreMenu.NONE : place.machine());
        });
    }
    /** AE2 only lets him order from here, see {@link Order}. */
    void leave(ServerPlayer player) { room().visit(player).left = player.containerMenu instanceof CoreMenu menu ? menu.place() : null; }
    @Override public void returnToMainMenu(Player player, ISubMenu from) {
        if (!(player instanceof ServerPlayer user)) return;
        if (!canManage(user)) {
            user.closeContainer();
            return;
        }
        open(user, room().visit(user).left);
        if (from instanceof CraftConfirmMenu && user.containerMenu instanceof CoreMenu menu) menu.tell(user, Order.ASKED); // It has been started.
    }
    @Override public ItemStack getMainMenuIcon() { return new ItemStack(AppliedWorkshops.CORE.get()); }
    @Override public @Nullable IGridNode getActionableNode() { return network.getActionableNode(); }
}
