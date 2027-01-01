package dev.appliedworkshops;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

/** Emergency custody only when a machine or a set has no place left, neither where it came from nor where it was going. */
final class MachineRecovery extends SavedData {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Factory<MachineRecovery> FACTORY = new Factory<>(MachineRecovery::new, (tag, lookup) -> {
        var recovery = new MachineRecovery();
        for (Tag entry : tag.getList("Held", Tag.TAG_COMPOUND)) recovery.held.add(upToDate((CompoundTag) entry, lookup));
        return recovery;
    });
    private final List<CompoundTag> held = new ArrayList<>();

    /** Until Alpha 12 an entry was a single block with its own set of fields. */
    static CompoundTag upToDate(CompoundTag old, HolderLookup.Provider lookup) {
        if (!old.contains("State")) return old;
        CompoundTag state = old.getCompound("State"), index = old.copy(), set = new CompoundTag(), tile = new CompoundTag();
        for (String field : List.of("Room", "Workshop", "Machine", "State", "Data")) index.remove(field);
        index.putUUID("Id", old.getUUID("Machine"));
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(state.getString("Name")));
        index.put("Icon", new ItemStack(block).saveOptional(lookup));
        set.putIntArray("Size", new int[] {1, 1, 1});
        var palette = new ListTag();
        palette.add(state);
        set.put("Palette", palette);
        set.putIntArray("Blocks", new int[] {0});
        tile.put("At", NbtUtils.writeBlockPos(BlockPos.ZERO));
        tile.put("Data", old.getCompound("Data"));
        var tiles = new ListTag();
        tiles.add(tile);
        set.put("Tiles", tiles);
        return entry(old.getUUID("Room"), old.getUUID("Workshop"), index, set);
    }

    private static CompoundTag entry(UUID room, UUID workshop, CompoundTag index, CompoundTag set) {
        var entry = new CompoundTag();
        entry.putUUID("Room", room);
        entry.putUUID("Workshop", workshop);
        entry.put("Index", index);
        entry.put("Set", set);
        return entry;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        var entries = new ListTag();
        for (var entry : held) entries.add(entry.copy());
        tag.put("Held", entries);
        return tag;
    }

    private static MachineRecovery get(ServerLevel storage) {
        return storage.getDataStorage().computeIfAbsent(FACTORY, "appliedworkshops_recovery");
    }

    static boolean has(ServerLevel storage, Room room, Workshop group) {
        return get(storage).held.stream().anyMatch(entry -> room.id.equals(entry.getUUID("Room"))
                && group.id.equals(entry.getUUID("Workshop")));
    }

    static boolean holds(ServerLevel storage, UUID machine) {
        return get(storage).held.stream().anyMatch(entry -> machine.equals(entry.getCompound("Index").getUUID("Id")));
    }

    static void drop(ServerLevel storage, UUID machine) {
        var recovery = get(storage);
        if (recovery.held.removeIf(entry -> machine.equals(entry.getCompound("Index").getUUID("Id")))) recovery.setDirty();
    }

    /** Set is what {@link Blueprint#save} gives, also for a single block. */
    static void hold(ServerLevel storage, UUID room, UUID workshop, Machine machine, CompoundTag set) {
        var recovery = get(storage);
        recovery.held.add(entry(room, workshop, RoomStore.writeMachine(machine, storage.registryAccess()), set));
        recovery.setDirty();
        LOG.warn("No place for machine {} ({}) of room {}; keeping it until the core finds one", machine.id, machine.icon, room);
    }

    /** False as long as something of this room is still waiting. */
    static boolean retry(ServerLevel storage, CoreBlockEntity core, Room room) {
        for (var entry : List.copyOf(get(storage).held)) {
            if (room.id.equals(entry.getUUID("Room")) && !putDown(storage, core, room, entry)) return false;
        }
        return true;
    }

    private static boolean putDown(ServerLevel storage, CoreBlockEntity core, Room room, CompoundTag entry) {
        var group = room.workshops.stream().filter(w -> w.id.equals(entry.getUUID("Workshop"))).findFirst().orElse(null);
        if (group == null || core.room() != room) return false;
        var index = entry.getCompound("Index").copy();
        var id = index.getUUID("Id");
        if (room.used() >= room.capacity() || group.machines.stream().anyMatch(m -> m.id.equals(id))) return false;
        Blueprint set;
        try {
            set = Blueprint.load(entry.getCompound("Set"), storage.registryAccess());
        } catch (RuntimeException ex) {
            LOG.error("Cannot read machine {} of room {}. Is its mod missing?", id, room.id, ex);
            return false;
        }
        if (index.contains("Area")) {
            if (!AreaMover.settle(storage, core, room, group, index, set)) return false;
            letGo(storage, entry);
            return true;
        }
        BlockPos pos = MachineSites.allocate(storage, room);
        if (pos == null) return false;
        index.putLong("Pos", pos.asLong());
        Machine machine = RoomStore.readMachine(index, storage.registryAccess());
        var chunk = new ChunkPos(pos);
        MachineSites.ticket(storage, room, chunk, true);
        try (var step = MoveJournal.begin(storage.getServer(), new MoveJournal.Move(room, group, machine, null,
                GlobalPos.of(storage.dimension(), pos), set))) {
            if (step == null || !place(storage, core, group, machine, set)) return false;
            group.machines.add(machine);
            letGo(storage, entry);
            core.dirty();
            step.done();
            return true;
        } finally {
            if (!group.machines.contains(machine)) MachineSites.release(storage, room, chunk);
        }
    }

    private static void letGo(ServerLevel storage, CompoundTag entry) {
        var recovery = get(storage);
        recovery.held.remove(entry);
        recovery.setDirty();
    }

    /** A single block with its ports. Leaves nothing behind if it fails. */
    private static boolean place(ServerLevel storage, CoreBlockEntity core, Workshop group, Machine machine, Blueprint set) {
        BlockPos pos = machine.pos;
        var entity = BlockEntity.loadStatic(pos, set.states[0], set.tiles.getOrDefault(BlockPos.ZERO, new CompoundTag()).copy(), storage.registryAccess());
        if (entity == null || !MachinePorts.install(storage, pos, core, group, machine)) return false;
        BlockEntity shell = storage.isEmptyBlock(pos) ? MachineMover.shell(storage, pos, set.states[0], entity) : null;
        if (shell != null) {
            try {
                MachineMover.place(storage, pos, storage.getBlockState(pos), entity);
            } catch (RuntimeException ex) {
                LOG.warn("Interrupted emergency placement at {}", pos, ex);
            }
            if (MachineMover.owns(storage, pos, entity)) return true;
            MachineMover.discardShell(storage, pos, shell, Blocks.AIR.defaultBlockState());
        }
        MachinePorts.remove(storage, pos);
        return false;
    }
}
