package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.stacks.AEItemKey;
import com.mojang.logging.LogUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** Synchronous server-thread moves only. The room index never holds a second copy of machine contents. */
public final class MachineMover {
    private static final Logger LOG = LogUtils.getLogger();
    static final int QUIET = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_MOVE_BY_PISTON;
    static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** So many of those that come back stand on top of each other. The last one can still be reached from the ground. */
    private static final int PILE = 4;
    static final ThreadLocal<Boolean> MOVING = new ThreadLocal<>();
    /** For another machine like that one there are parts missing, and whoever asked knows which. */
    private static final Component SHORT = Component.empty();

    private MachineMover() {}

    public static void register(IEventBus bus) {
        MachineSites.register(bus);
        LooseItems.register();
        Awake.register();
        Errand.register();
        MoveJournal.register(bus);
    }

    public static boolean hasRecovery(ServerLevel home, Room room, Workshop group) {
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        return storage == null || MachineRecovery.has(storage, room, group);
    }

    public static void activate(CoreBlockEntity core) {
        if (!(core.getLevel() instanceof ServerLevel home) || core.isRemoved()) return;
        Room room = core.room();
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        if (storage == null || room == null) return;
        for (var chunk : MachineSites.chunks(room)) MachineSites.ticket(storage, room, chunk, true);
        if (MOVING.get() == null) {
            MOVING.set(true);
            try {
                MachineRecovery.retry(storage, core, room);
            } finally {
                MOVING.remove();
            }
        }
        for (Workshop group : room.workshops) {
            for (Machine m : group.machines) {
                if (!matches(storage, m) || !MachinePorts.install(storage, m.pos, core, group, m)) {
                    LOG.warn("Cannot restore machine {} at {} in room {}", m.id, m.pos, room.id);
                }
            }
        }
    }

    public static void deactivate(CoreBlockEntity core) {
        if (!(core.getLevel() instanceof ServerLevel home)) return;
        Room room = core.room();
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        if (storage == null || room == null) return;
        for (var chunk : MachineSites.chunks(room)) MachineSites.ticket(storage, room, chunk, false);
    }

    public static @Nullable Component upload(CoreBlockEntity core, Workshop group, ServerPlayer player) {
        return transfer(core, group, null, player, false);
    }

    public static @Nullable Component withdraw(CoreBlockEntity core, Workshop group, Machine machine, ServerPlayer player) {
        if (machine == null) return message("machine_gone");
        return machine.area != null ? AreaMover.putBack(core, group, machine, player) : transfer(core, group, machine, player, false);
    }

    /** Out of the workshop into the bag, as an item. */
    static @Nullable Component pickUp(CoreBlockEntity core, Workshop group, Machine machine, ServerPlayer player) {
        return transfer(core, group, machine, player, true);
    }

    /** For refusals that send the player to the server log: there has to be something to find. */
    static Component logged(Component refusal, Room room, ServerLevel level, BlockPos pos) {
        LOG.warn("{} in room {}: found {} at {} in {}", refusal, room.id, level.getBlockState(pos), pos, level.dimension().location());
        return refusal;
    }

    /** Builds up to {@code limit} new machines like a stored one, each paid for with real items in the same tick. */
    static @Nullable Component duplicate(CoreBlockEntity core, Workshop group, Machine like, ServerPlayer player, int limit) {
        var missing = new LinkedHashMap<AEItemKey, Integer>();
        Component error = duplicate(core, group, like, player, limit, missing);
        return error == null || missing.isEmpty() ? error : Order.ask(core, player, missing); // Once nothing is on the move any more.
    }
    private static @Nullable Component duplicate(CoreBlockEntity core, Workshop group, Machine like, ServerPlayer player, int limit, Map<AEItemKey, Integer> missing) {
        if (!(core.getLevel() instanceof ServerLevel home) || !home.getServer().isSameThread()
                || MOVING.get() != null || !core.canManage(player)) return message("invalid");
        Room room = core.room();
        if (room == null || !room.workshops.contains(group) || !group.machines.contains(like)) return message("workshop_gone");
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        if (storage == null || storage.captureBlockSnapshots) return logged(message("no_dimension"), room, home, core.getBlockPos());
        MOVING.set(true);
        try (var all = MoveJournal.batch(home.getServer())) {
            if (all == null) return message("not_recorded");
            if (!MachineRecovery.retry(storage, core, room)) return message("on_hold");
            for (int built = 0; built < limit; built++) {
                Component error = build(storage, core, room, group, like, player, missing);
                if (error != null) return built == 0 ? error : null;
            }
            return null;
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Could not build another {} in room {}", like.icon, room.id, ex);
            return message("copy_error");
        } finally {
            MOVING.remove();
        }
    }

    private static @Nullable Component build(ServerLevel storage, CoreBlockEntity core, Room room, Workshop group,
                                             Machine like, ServerPlayer player, Map<AEItemKey, Integer> missing) {
        if (room.used() >= room.capacity()) return message("bays_full");
        if (like.area != null) return message("copy_failed");
        if (!matches(storage, like)) return logged(message("machine_missing"), room, storage, like.pos);
        BlockEntity original = storage.getBlockEntity(like.pos);
        var copy = MachineCopy.of(original, like.icon);
        if (copy == null) return message("copy_failed");
        missing.putAll(copy.missing(core, player));
        if (!missing.isEmpty()) return SHORT;
        BlockPos pos = MachineSites.allocate(storage, room);
        if (pos == null) return logged(message("blocked"), room, storage, like.pos);
        Machine m = new Machine(pos, like.front, like.icon);
        BlockState state = MachineCopy.placement(original.getBlockState());
        var payment = new MachineCopy.Payment(core, player);
        ChunkPos chunk = new ChunkPos(pos);
        MachineSites.ticket(storage, room, chunk, true);
        boolean installed = false;
        BlockEntity tile = null;
        try {
            if (!MachinePorts.install(storage, pos, core, group, m)) return logged(message("blocked"), room, storage, pos);
            installed = true;
            if (!payment.take(copy.needs)) return message("changed");
            if (!storage.setBlock(pos, state, QUIET & ~Block.UPDATE_MOVE_BY_PISTON)) return message("copy_failed");
            tile = storage.getBlockEntity(pos);
            if (tile == null || tile.getType() != original.getType()) return message("copy_failed");
            Component error = copy.finish(storage, tile, like.icon, player);
            if (error != null) return error;
            if (!owns(storage, pos, tile)) return message("copy_failed");
            try (var step = MoveJournal.begin(storage.getServer(), MoveJournal.Move.made(room, group, m,
                    Blueprint.capture(storage, pos, new Vec3i(1, 1, 1)), payment.stored()))) {
                group.machines.add(m);
                core.dirty();
                step.done();
            }
        } finally {
            if (!group.machines.contains(m)) {
                // The half-built machine disappears without drops, so giving the items back cannot duplicate them.
                if (tile != null) discardShell(storage, pos, tile, AIR);
                payment.refund();
                if (installed) MachinePorts.remove(storage, pos);
                MachineSites.release(storage, room, chunk);
            }
        }
        notifyNeighbors(storage, pos, AIR, storage.getBlockState(pos));
        return null;
    }

    private static @Nullable Component transfer(CoreBlockEntity core, Workshop group, @Nullable Machine machine, ServerPlayer player, boolean bag) {
        if (!(core.getLevel() instanceof ServerLevel home) || !home.getServer().isSameThread()
                || MOVING.get() != null || !core.canManage(player)) return message("invalid");
        Room room = core.room();
        if (room == null || !room.workshops.contains(group)) return message("workshop_gone");
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        if (storage == null || storage == home) return logged(message("no_dimension"), room, home, core.getBlockPos());
        BlockPos top = bag ? core.getBlockPos() : machine == null ? offered(home, core) : landing(home, core);
        if (!player.mayBuild() || !home.mayInteract(player, top) || home.isOutsideBuildHeight(top)
                || home.captureBlockSnapshots || storage.captureBlockSnapshots) return message("protected");
        if (!(machine == null ? Awake.settled(home, new BoundingBox(top)) : Awake.settled(storage, machine.box()))) return machine == null ? Awake.TO_STORE : Awake.TO_RETURN;
        MOVING.set(true);
        try {
            if (!MachineRecovery.retry(storage, core, room) && machine == null) return message("on_hold");
            if (machine == null) return store(home, storage, top, core, room, group, player);
            if (!group.machines.contains(machine)) return message("machine_gone");
            if (!matches(storage, machine)) return missing(storage, core, room, group, machine, player);
            if (MachinePolicy.kept(storage, machine.box(), player)) return message("not_yours");
            return bag ? MachinePickup.take(storage, core, room, group, machine, player)
                    : retrieve(home, storage, top, core, room, group, machine, player);
        } catch (Blueprint.Unsaved ex) {
            return ex.reason;
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Machine move failed for room {} at {}", room.id, top, ex);
            return message("move_error");
        } finally {
            MOVING.remove();
        }
    }

    static @Nullable Component store(ServerLevel home, ServerLevel storage, BlockPos top, CoreBlockEntity core,
                                     Room room, Workshop group, ServerPlayer player) {
        if (room.used() >= room.capacity()) return message("bays_full");
        BlockState state = home.getBlockState(top);
        BlockEntity entity = home.getBlockEntity(top);
        if (entity == null || entity.isRemoved()) return message("no_machine");
        Component error = MachinePolicy.check(home, top, state, entity, player);
        if (error != null) return error;
        if (AreaRules.planted(home, top) != null) return message("planted");
        if (!MachinePolicy.permitted(home, player, Stream.of(new BlockEvent.BreakEvent(home, top, state, player)))) return message("protected");
        OpenScreens.close(home, new BoundingBox(top));
        BlockState now = home.getBlockState(top); // A barrel closes its lid.
        if (!owns(home, top, entity) || !now.is(state.getBlock())) return message("changed");
        state = now;
        BlockPos pos = MachineSites.allocate(storage, room);
        if (pos == null) return logged(message("blocked"), room, home, top);
        Machine m = new Machine(pos, MachinePolicy.front(state, entity), new ItemStack(state.getBlock()));
        ChunkPos chunk = new ChunkPos(pos);
        MachineSites.ticket(storage, room, chunk, true);
        boolean installed = false;
        try {
            if (!MachinePorts.install(storage, pos, core, group, m)) return logged(message("blocked"), room, storage, pos);
            installed = true;
            Component result = move(home, top, state, entity, storage, pos, core, room, group, m, player, false);
            if (result != null) return result;
            AreaMover.forget(room, new Selection(home.dimension(), new BoundingBox(top), top)); // It may have been a part of an installation.
            group.machines.add(m);
            group.adoptName();
            core.dirty();
        } finally {
            if (!group.machines.contains(m)) {
                if (installed) MachinePorts.remove(storage, pos);
                MachineSites.release(storage, room, chunk);
            }
        }
        notifyMove(home, top, storage, pos, state);
        return null;
    }

    static boolean matches(ServerLevel storage, Machine machine) {
        if (machine.area != null) return BlockPos.betweenClosedStream(machine.box()).anyMatch(pos -> !storage.isEmptyBlock(pos));
        return !machine.icon.isEmpty() && storage.getBlockState(machine.pos).getBlock().asItem() == machine.icon.getItem()
                && storage.getBlockEntity(machine.pos) != null;
    }

    /**
     * Right above the core, or on top of those that have just come back, as far up as one can reach. Whoever wants several of them would have to
     * leave the screen for each one otherwise. But never past anything else, or they would end up on the floor above.
     */
    private static BlockPos landing(ServerLevel home, CoreBlockEntity core) {
        core.returned.entrySet().removeIf(entry -> !home.isLoaded(entry.getKey()) || !home.getBlockState(entry.getKey()).is(entry.getValue()));
        BlockPos pos = core.getBlockPos().above();
        for (int height = 1; height < PILE && core.returned.containsKey(pos); height++) pos = pos.above();
        return pos;
    }

    /** What there is to store: right above the core, or the lowest of those that have just come back, if he has taken away all below it. */
    static BlockPos offered(Level home, CoreBlockEntity core) {
        BlockPos top = core.getBlockPos().above();
        return IntStream.range(0, PILE).mapToObj(top::above).filter(pos -> home.getBlockEntity(pos) != null
                && (pos.equals(top) || home.getBlockState(pos).is(core.returned.get(pos)))).findFirst().orElse(top);
    }

    private static @Nullable Component retrieve(ServerLevel home, ServerLevel storage, BlockPos top, CoreBlockEntity core,
                                                Room room, Workshop group, Machine m, ServerPlayer player) {
        BlockState state = storage.getBlockState(m.pos);
        BlockEntity entity = storage.getBlockEntity(m.pos);
        if (!Blueprint.yields(home.getBlockState(top)) || !home.isUnobstructed(state, top, CollisionContext.of(player))) {
            return message("top_blocked");
        }
        if (!SoulBoost.fits(player, m.surges)) return message("inventory_full");
        Runnable flowers = Blueprint.pick(home, new BoundingBox(top));
        Component result = move(storage, m.pos, state, entity, home, top, core, room, group, m, player, true);
        if (result != null) return result;
        flowers.run();
        core.returned.put(top, home.getBlockState(top).getBlock());
        SoulBoost.give(player, m.surges);
        vacate(storage, core, room, group, m);
        notifyMove(storage, m.pos, home, top, state);
        return null;
    }

    /** Its bay is empty now, and somebody else may have it. */
    static void vacate(ServerLevel storage, CoreBlockEntity core, Room room, Workshop group, Machine m) {
        group.remove(m);
        LooseItems.collect(storage, group, m);
        TimeBoost.end(storage, m.box());
        MachinePorts.remove(storage, m.box());
        if (m.area == null) MachineSites.release(storage, room, new ChunkPos(m.pos));
        else MachineSites.release(storage, room, m);
        core.dirty();
    }

    /** Where there is nothing but air, nothing can come back any more, and nothing can get lost either: only the bay is still taken. */
    static Component missing(ServerLevel storage, CoreBlockEntity core, Room room, Workshop group, Machine m, ServerPlayer player) {
        if (BlockPos.betweenClosedStream(m.box()).anyMatch(pos -> !storage.isEmptyBlock(pos))) return logged(message("machine_missing"), room, storage, m.pos);
        if (!SoulBoost.fits(player, m.installed())) return message("inventory_full");
        SoulBoost.give(player, m.installed());
        vacate(storage, core, room, group, m);
        core.changed();
        return logged(message("nothing_left"), room, storage, m.pos);
    }

    /**
     * Stage only an empty shell for the placement event. Decode the actual data off-world before
     * touching the source. Detach the source BE before invoking onRemove: otherwise furnaces,
     * AE2 and Titanium drop their inventories even when UPDATE_SUPPRESS_DROPS is set.
     */
    private static @Nullable Component move(ServerLevel from, BlockPos src, BlockState state, BlockEntity original,
                                            ServerLevel to, BlockPos dst, CoreBlockEntity core, Room room,
                                            Workshop group, Machine machine, ServerPlayer player, boolean returning) {
        if (!Blueprint.yields(to.getBlockState(dst))) return logged(message("not_moved"), room, to, dst);
        if (!state.canSurvive(to, dst)) return message("needs_neighbors");
        var snapshot = BlockSnapshot.create(to.dimension(), to, dst);
        BlockEntity shell = shell(to, dst, state, original);
        if (shell == null) return logged(message("not_moved"), room, to, dst);
        BlockState placed = to.getBlockState(dst); // The shell itself may not know: a state changed during placement never reaches it.
        if (!returning && !MachinePolicy.reviewed(machine.icon)) {
            // Rehearse with the empty shell: network blocks can throw when replaced, which is only safe to learn now.
            boolean clean = retire(to, dst);
            if (bare(to, dst, placed)) clear(to, dst, snapshot.getReplacedBlock(), QUIET);
            if (!clean || !to.isEmptyBlock(dst)) return message("needs_neighbors");
            shell = shell(to, dst, state, original);
            if (shell == null) return logged(message("not_moved"), room, to, dst);
            placed = to.getBlockState(dst);
        }
        boolean committed = false;
        try {
            if (returning && MinecraftForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(snapshot, core.getBlockState(), player))) {
                return message("protected");
            }
            if (!core.canManage(player) || core.room() != room || !room.workshops.contains(group)
                    || !owns(from, src, original) || from.getBlockState(src) != state
                    || !owns(to, dst, shell) || to.getBlockState(dst) != placed) return message("changed");
            var set = Blueprint.capture(from, src, new Vec3i(1, 1, 1));
            CompoundTag data = set.tiles.getOrDefault(BlockPos.ZERO, new CompoundTag());
            BlockEntity restored = BlockEntity.loadStatic(dst, placed, data.copy());
            if (restored == null || restored.getType() != original.getType()) return logged(message("not_moved"), room, from, src);
            if (!owns(from, src, original) || !owns(to, dst, shell)) return message("changed");
            try (var step = MoveJournal.begin(from.getServer(), new MoveJournal.Move(room, group, machine,
                    GlobalPos.of(from.dimension(), src), GlobalPos.of(to.dimension(), dst), set))) {
                if (step == null) return message("not_recorded");
                try {
                    detach(from, src, state);
                    // Invalidation listeners may already have placed another block at the source.
                    // Never remove their replacement, even when it has the very same block type.
                    if (bare(from, src, state)) clear(from, src, AIR, QUIET);
                    if (!owns(from, src, original) && !bare(from, src, state) && owns(to, dst, shell)) {
                        place(to, dst, placed, restored);
                    }
                } catch (RuntimeException | LinkageError ex) {
                    LOG.warn("Machine move interrupted between {} and {}; checking both endpoints", src, dst, ex);
                }
                // setBlockEntity may throw from a listener after committing to the chunk map.
                if (owns(to, dst, restored)) {
                    committed = true;
                    step.done();
                    return null;
                }
                if (restoreSource(from, src, state, original, data)) return logged(message("not_moved"), room, to, dst);
                if (owns(to, dst, shell)) {
                    try {
                        restored = BlockEntity.loadStatic(dst, placed, data.copy());
                        place(to, dst, placed, restored);
                    } catch (RuntimeException | LinkageError ex) {
                        LOG.warn("Could not finish interrupted move at {}", dst, ex);
                    }
                    if (owns(to, dst, restored)) {
                        committed = true;
                        step.done();
                        return null;
                    }
                }
                // Both endpoints were taken. Never erase a third-party block to make room.
                ServerLevel storage = returning ? from : to;
                return hold(storage, core, room, group, machine, set, step);
            }
        } finally {
            if (!committed) discardShell(to, dst, shell, snapshot.getReplacedBlock());
        }
    }

    /** It has a place nowhere any more, so it waits for another bay. Nearly always there is one right away. */
    static Component hold(ServerLevel storage, CoreBlockEntity core, Room room, Workshop group, Machine m, Blueprint set, MoveJournal.Step step) {
        if (group.machines.contains(m)) vacate(storage, core, room, group, m); // First, or what was on its way to it would be in there as well.
        MachineRecovery.hold(storage, room.id, group.id, m, set.save());
        step.held();
        return message(MachineRecovery.retry(storage, core, room) ? "moved_inside" : "on_hold");
    }

    /** Puts down an empty twin of a machine. The world may adjust its state, as redstone does with a hopper. Null leaves nothing behind. */
    static @Nullable BlockEntity shell(ServerLevel level, BlockPos pos, BlockState state, BlockEntity original) {
        level.setBlock(pos, state, QUIET);
        if (!level.getBlockState(pos).is(state.getBlock())) return null;
        BlockEntity shell = level.getBlockEntity(pos);
        if (shell != null && shell.getType() == original.getType()) return shell;
        if (shell != null) discardShell(level, pos, shell, AIR);
        else clear(level, pos, AIR, QUIET);
        return null;
    }

    /**
     * Takes a block away whose entity has already gone. Asked how much light it lets through, some blocks look for that
     * entity, and the level invents a blank one. Taken away like this, they would leave it behind in thin air.
     */
    private static void clear(ServerLevel level, BlockPos pos, BlockState previous, int flags) {
        level.setBlock(pos, previous, flags);
        if (!level.getBlockState(pos).hasBlockEntity()) retire(level, pos);
    }

    /**
     * Whoever has used it hears that it goes, and may look at once what is there now, as pipes of Mekanism do. If the block still stood there, the level would
     * invent a blank entity for it, which would look like a replacement by somebody else and stay: one more machine. So they find nothing.
     */
    private static void detach(ServerLevel level, BlockPos pos, BlockState state) {
        Blueprint.write(level, pos, AIR);
        try {
            level.getChunkAt(pos).removeBlockEntity(pos);
        } finally {
            if (level.isEmptyBlock(pos)) Blueprint.write(level, pos, state); // It has yet to hear that it is taken away.
        }
    }

    /** Removes the entity of an empty shell. False if its mod complained. */
    private static boolean retire(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkAt(pos);
        try {
            chunk.removeBlockEntity(pos);
            return true;
        } catch (RuntimeException ex) {
            LOG.warn("{} complained while its empty shell was removed at {}", chunk.getBlockState(pos), pos, ex);
            chunk.removeBlockEntity(pos); // By now the chunk has forgotten the entity, but not its ticker.
            return false;
        }
    }

    static boolean owns(ServerLevel level, BlockPos pos, BlockEntity entity) {
        // Level.getBlockEntity would auto-create another BE in the middle of a detach.
        return !entity.isRemoved() && level.getChunkAt(pos).getBlockEntities().get(pos) == entity;
    }

    private static boolean bare(ServerLevel level, BlockPos pos, BlockState state) {
        return level.getBlockState(pos) == state && !level.getChunkAt(pos).getBlockEntities().containsKey(pos);
    }

    /**
     * Retire the automatically created entity first. Level.setBlockEntity announces the new one before the old
     * one leaves, so mods that register by position would collide with their own empty shell.
     */
    static void place(ServerLevel level, BlockPos pos, BlockState state, BlockEntity entity) {
        level.getChunkAt(pos).removeBlockEntity(pos);
        if (bare(level, pos, state)) level.setBlockEntity(entity);
    }

    static void discardShell(ServerLevel level, BlockPos pos, BlockEntity shell, BlockState previous) {
        BlockState state = level.getBlockState(pos);
        if (!state.is(shell.getBlockState().getBlock()) || !owns(level, pos, shell) && !bare(level, pos, state)) return;
        retire(level, pos); // Whatever it says, the block has to go, or this room could never store again.
        if (bare(level, pos, state)) clear(level, pos, previous, QUIET | Block.UPDATE_CLIENTS);
    }

    /** Once an entity has been taken away, everybody who looks for its slots finds none, for good. So another one takes its place. */
    private static boolean restoreSource(ServerLevel level, BlockPos pos, BlockState state, BlockEntity original, CompoundTag data) {
        if (owns(level, pos, original)) return true;
        BlockEntity again = null;
        try {
            if (level.isEmptyBlock(pos)) {
                if (!level.setBlock(pos, state, QUIET | Block.UPDATE_CLIENTS) || level.getBlockState(pos) != state) return false;
            } else if (!bare(level, pos, state)) return false;
            again = BlockEntity.loadStatic(pos, state, data.copy());
            place(level, pos, state, again);
        } catch (RuntimeException ex) {
            LOG.warn("Could not restore original machine at {}", pos, ex);
        }
        return again != null && owns(level, pos, again);
    }

    private static void notifyMove(ServerLevel from, BlockPos src, ServerLevel to, BlockPos dst, BlockState state) {
        // setBlock already notified POI and state-change hooks. Only deferred physics and client
        // updates belong here; calling markAndNotifyBlock again would register/remove POIs twice.
        if (from.isEmptyBlock(src)) notifyNeighbors(from, src, state, AIR);
        BlockState placed = to.getBlockState(dst);
        if (placed.is(state.getBlock())) notifyNeighbors(to, dst, AIR, placed);
    }

    private static void notifyNeighbors(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        level.sendBlockUpdated(pos, before, after, Block.UPDATE_ALL);
        level.blockUpdated(pos, before.getBlock());
        if (before.hasAnalogOutputSignal() || after.hasAnalogOutputSignal()) {
            level.updateNeighbourForOutputSignal(pos, after.getBlock());
        }
        before.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        after.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        after.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
    }
}
