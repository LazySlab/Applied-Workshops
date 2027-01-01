package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.storage.ISubMenuHost;
import appeng.menu.ISubMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.IEnergyStorage;
import org.jetbrains.annotations.Nullable;

public final class CoreBlockEntity extends BlockEntity implements MenuProvider, ISubMenuHost, IActionHost {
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
    public CoreBlockEntity(BlockPos pos, BlockState state) { super(AppliedWorkshops.CORE_ENTITY.get(), pos, state); }
    public WorkshopNetwork network() { return network; }
    IEnergyStorage powerInput() { return input; }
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
            if (Transit.catchUp(r, last, server.registryAccess())) RoomStore.get(server).setDirty();
            last = null;
        }
        return r;
    }
    /** Anybody may, as with AE2. To keep strangers out is what claimed land is for. */
    public boolean canManage(Player player) {
        return !isRemoved() && room() != null && player.level() == level && !player.isSpectator()
                && level.getBlockEntity(worldPosition) == this && player.canInteractWithBlock(worldPosition, 4);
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
        CompoundTag key = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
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
        var power = WorkshopPower.tick(this, r);
        ClickBoost.tick(this, r, power); // Before the surges, as these have a use for whatever is left.
        SoulBoost.tick(this, r, power);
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
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        writeKey(tag);
        if (owner != null) tag.putUUID("Owner", owner);
        CompoundTag ae = new CompoundTag();
        network.save(ae, registries);
        tag.put("Ae", ae);
        Room r = last == null ? room() : null; // Nobody has asked yet, so nothing has changed either.
        if (last != null) tag.put("Transit", last);
        else if (r != null) tag.put("Transit", Transit.write(r, registries));
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        roomId = tag.hasUUID("Room") ? tag.getUUID("Room") : null;
        binding = tag.hasUUID("Binding") ? tag.getUUID("Binding") : null;
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        network.load(tag.getCompound("Ae"), registries);
        last = tag.contains("Transit") ? tag.getCompound("Transit") : null;
    }
    private void writeKey(CompoundTag tag) {
        if (roomId != null && binding != null) {
            tag.putUUID("Room", roomId);
            tag.putUUID("Binding", binding);
        }
    }
    @Override protected void collectImplicitComponents(DataComponentMap.Builder out) {
        super.collectImplicitComponents(out);
        CompoundTag key = new CompoundTag();
        writeKey(key);
        Room left = roomId != null && level instanceof ServerLevel server ? RoomStore.get(server).byId(roomId) : null;
        if (left != null && !left.isUnused((ServerLevel) level)) {
            key.putInt("Machines", left.workshops.stream().mapToInt(w -> w.machines.size()).sum()); // For the tooltip.
        }
        out.set(DataComponents.CUSTOM_DATA, CustomData.of(key));
    }
    @Override public Component getDisplayName() { return Component.translatable("block.appliedworkshops.core"); }
    @Override public CoreMenu createMenu(int id, Inventory inv, Player player) {
        return canManage(player) ? new CoreMenu(id, inv, this, null) : null;
    }
    void open(ServerPlayer player) { open(player, null); }
    /** With a place, right where he was. */
    private void open(ServerPlayer player, @Nullable CoreMenu.Place place) {
        player.openMenu(new MenuProvider() {
            @Override public Component getDisplayName() { return CoreBlockEntity.this.getDisplayName(); }
            @Override public CoreMenu createMenu(int id, Inventory inv, Player user) { return new CoreMenu(id, inv, CoreBlockEntity.this, place); }
            @Override public boolean shouldTriggerClientSideContainerClosingOnOpen() { return false; } // That would send the pointer to the middle.
        }, buf -> buf.writeBlockPos(worldPosition).writeVarInt(Rows.wanted(room())).writeUUID(place == null ? CoreMenu.NONE : place.machine()));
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
