package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** Moves whole installations between the world and the rooms. Every answer but null means nothing has changed. */
final class AreaMover {
    private static final Logger LOG = LogUtils.getLogger();
    /** So many of its former installations a workshop remembers, and of so many a room still has what was set for them. */
    private static final int SENT = 16, AWAY = 64;

    private AreaMover() {}

    /** Whether the place of this box still has to wake up. What is wrong with it is for {@link AreaRules#check} to say. */
    private static boolean asleep(ServerPlayer player, Selection selection) {
        ServerLevel level = player.server.getLevel(selection.dimension());
        return AreaRules.nowhere(level, selection.box()) == null && !Awake.running(level, selection.box());
    }

    static @Nullable Component store(CoreBlockEntity core, Workshop w, Selection selection, ServerPlayer player) {
        if (asleep(player, selection)) return Awake.TO_STORE;
        var verdict = AreaRules.check(player.serverLevel(), selection, player);
        if (verdict.reason() != null) return verdict.reason();
        ServerLevel from = player.server.getLevel(selection.dimension());
        BoundingBox box = selection.box();
        BlockPos min = AreaRules.min(box);
        if (blocks(from, box).findAny().isEmpty()) return message("none_to_store");
        return alone(core, w, player, true, rooms -> {
            Room room = core.room();
            if (!MachineRecovery.retry(rooms, core, room)) return message("on_hold");
            int free = room.capacity() - room.used();
            if (verdict.bays() > free) return free > 0 ? message("bays_short", verdict.bays(), free) : message("bays_full");
            if (!MachinePolicy.permitted(from, player, blocks(from, box).map(pos -> new BlockEvent.BreakEvent(from, pos, from.getBlockState(pos), player)))) {
                return message("area_protected");
            }
            OpenScreens.close(from, box);
            // Some mods take the question for the deed and change things, so everything has to hold once more.
            if (AreaRules.check(from, selection, player).reason() != null || !stillHere(core, room, w, player, true)) return message("changed");
            Blueprint.mow(from, box);
            var set = Blueprint.capture(from, min, Selection.size(box));
            BlockPos corner = MachineSites.allocate(rooms, set.size);
            if (corner == null) return MachineMover.logged(message("blocked"), room, from, min);
            BlockState main = from.getBlockState(selection.main());
            var m = new Machine(UUID.randomUUID(), corner, MachinePolicy.front(main, from.getBlockEntity(selection.main())), icon(from, selection, verdict.machines()),
                    new Area(set.size, verdict.bays(), GlobalPos.of(from.dimension(), min), selection.main().subtract(min), Ties.outside(set.size, set.tiles)));
            room.away.forEach((there, left) -> {
                if (there.dimension() == selection.dimension()) m.marks.recall(left, there.pos(), from, box);
            });
            if (Shape.of(m, set.states) instanceof Shape shape) shape.begin(room, w);
            for (ChunkPos chunk : m.chunks()) MachineSites.ticket(rooms, room, chunk, true);
            Component error = move(core, room, w, m, set, from, min, rooms, corner);
            if (error != null) {
                MachineSites.release(rooms, room, m);
                return error;
            }
            settled(core, w, m, rooms);
            forget(room, selection);
            set.announce(from, min, false);
            set.announce(rooms, corner, true);
            return null;
        });
    }

    /** Takes the machines out of the box one by one and leaves everything else standing. Stops when the bays run out. */
    static @Nullable Component storeEach(CoreBlockEntity core, Workshop w, Selection selection, ServerPlayer player) {
        if (asleep(player, selection)) return Awake.TO_STORE;
        var verdict = AreaRules.check(player.serverLevel(), selection, player);
        if (verdict.machines().isEmpty()) return verdict.reason() != null && verdict.bad().isEmpty() ? verdict.reason() : message("none_to_store");
        ServerLevel from = player.server.getLevel(selection.dimension());
        return alone(core, w, player, true, rooms -> {
            Room room = core.room();
            if (!MachineRecovery.retry(rooms, core, room)) return message("on_hold");
            int before = room.used();
            Component refusal = null;
            try (var all = MoveJournal.batch(player.server)) {
                if (all == null) return message("not_recorded");
                for (BlockPos pos : verdict.machines()) {
                    Component error = MachineMover.store(from, rooms, pos, core, room, w, player);
                    if (refusal == null) refusal = error;
                    if (room.used() >= room.capacity()) break;
                }
            }
            if (room.used() > before) return null; // The tool tells how many are left.
            return refusal.equals(message("protected")) ? message("area_protected") : refusal;
        });
    }

    static @Nullable Component putBack(CoreBlockEntity core, Workshop w, Machine set, ServerPlayer player) {
        ServerLevel home = player.server.getLevel(set.area.home().dimension());
        return home == null ? message("home_gone") : take(core, w, set, player, home, set.area.home().pos(), true);
    }

    /** Corner is the lowest one, in the player's dimension. The player may be anywhere. */
    static @Nullable Component place(CoreBlockEntity core, Workshop w, Machine set, ServerPlayer player, BlockPos corner) {
        return take(core, w, set, player, player.serverLevel(), corner, false);
    }

    private static @Nullable Component take(CoreBlockEntity core, Workshop w, Machine m, ServerPlayer player, ServerLevel to, BlockPos corner, boolean near) {
        BoundingBox box = BoundingBox.fromCorners(corner, corner.offset(m.area.size()).offset(-1, -1, -1));
        Component absent = AreaRules.nowhere(to, box);
        if (absent != null) return absent;
        ServerLevel inside = player.server.getLevel(Machine.ROOMS);
        if (inside != null) {
            if (!Awake.settled(inside, m.box()) | !Awake.running(to, box)) return Awake.TO_RETURN; // Both at the same time.
            absent = AreaRules.load(inside, m.box()); // With what lies about in there. It goes to the network, not to whoever gets the place next.
            if (absent != null) return absent;
        }
        return alone(core, w, player, near, rooms -> {
            Room room = core.room();
            if (!w.machines.contains(m)) return message("machine_gone");
            if (!MachineMover.matches(rooms, m)) return MachineMover.missing(rooms, core, room, w, m, player);
            if (MachinePolicy.kept(rooms, m.box(), player)) return message("not_yours");
            if (!near && !reaches(core, player)) return message("core_protected");
            Component error = blocked(to, box, player);
            if (error != null) return error;
            if (!CoreActions.fits(player, m.fittings())) return message("inventory_full");
            // Flowers go even where the set has nothing but air, and there they may be in somebody's garden.
            var flowers = blocks(to, box).filter(pos -> Blueprint.flower(to.getBlockState(pos))).map(pos -> new BlockEvent.BreakEvent(to, pos, to.getBlockState(pos), player));
            if (!MachinePolicy.permitted(to, player, Stream.concat(flowers, blocks(rooms, m.box()).map(pos -> new BlockEvent.EntityPlaceEvent(
                    BlockSnapshot.create(to.dimension(), to, pos.subtract(m.pos).offset(corner)), core.getBlockState(), player))))) return message("area_protected");
            if (blocked(to, box, player) != null || !stillHere(core, room, w, player, near) || !w.machines.contains(m)) return message("changed");

            MachinePorts.remove(rooms, m.box()); // First, so that no pipe goes home still reaching for one.
            Blueprint set = null;
            try {
                set = Blueprint.capture(rooms, m.pos, m.area.size());
            } finally {
                if (set == null) MachinePorts.install(rooms, m.pos, core, w, m);
            }
            Ties.recall(set.tiles, m.area.ties(), GlobalPos.of(to.dimension(), corner).equals(m.area.home()));
            error = move(core, room, w, m, set, rooms, m.pos, to, corner);
            if (error != null && w.machines.contains(m)) {
                MachinePorts.install(rooms, m.pos, core, w, m);
                return error;
            }
            w.remove(m);
            LooseItems.collect(rooms, w, m);
            TimeBoost.end(rooms, m.box());
            if (error == null) {
                var there = GlobalPos.of(to.dimension(), corner.offset(m.area.main()));
                forget(room, new Selection(to.dimension(), box, there.pos())); // Whoever stood here before is gone.
                w.sent.add(there);
                if (!m.marks.isEmpty()) room.away.put(there, m.marks.save(m.area.main(), to, corner));
            }
            if (w.sent.size() > SENT) w.sent.removeFirst();
            if (room.away.size() > AWAY) room.away.pollFirstEntry();
            core.dirty();
            MachineSites.release(rooms, room, m);
            if (error != null) return error;
            m.fittings().forEach(player.getInventory()::placeItemBackInInventory);
            set.announce(rooms, m.pos, false);
            set.announce(to, corner, true);
            Awake.keep(to, box);
            return null;
        });
    }

    /** About those that have stood in this box. If a part of one is still out there, what was said about that part is still true. */
    static void forget(Room room, Selection place) {
        for (var w : room.workshops) w.sent.removeIf(place::covers);
        room.away.entrySet().removeIf(set -> {
            if (set.getKey().dimension() == place.dimension()) set.setValue(Marks.outside(set.getValue(), set.getKey().pos(), place.box()));
            return set.getValue().sides().length < 2;
        });
    }

    /** The tool remembers where the installation is, but the land there may have been claimed since. Whoever could not take the core away gets nothing out of it from afar either. */
    private static boolean reaches(CoreBlockEntity core, ServerPlayer player) {
        var home = (ServerLevel) core.getLevel();
        BlockPos at = core.getBlockPos();
        return home.mayInteract(player, at) && MachinePolicy.permitted(home, player, Stream.of(new BlockEvent.BreakEvent(home, at, core.getBlockState(), player)));
    }

    /** What stands in the way of an installation, or of this player putting it there. */
    private static @Nullable Component blocked(ServerLevel level, BoundingBox box, ServerPlayer player) {
        Component error = Blueprint.obstacle(level, BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()));
        if (error != null) return error;
        if (!player.mayBuild() || !BlockPos.betweenClosedStream(box).allMatch(pos -> level.mayInteract(player, pos))) return message("area_protected");
        return AreaRules.occupied(level, box, false);
    }

    /** Null once the set stands at the other end. Otherwise it is back where it was, or in safekeeping and no longer in the workshop. */
    private static @Nullable Component move(CoreBlockEntity core, Room room, Workshop w, Machine m, Blueprint set,
                                            ServerLevel from, BlockPos src, ServerLevel to, BlockPos dst) {
        try (var step = MoveJournal.begin(from.getServer(), new MoveJournal.Move(room, w, m, GlobalPos.of(from.dimension(), src),
                GlobalPos.of(to.dimension(), dst), set))) {
            if (step == null) return message("not_recorded");
            Component error = set.lift(from, src);
            if (error != null) return error;
            Runnable flowers = Blueprint.pick(to, set.box(dst));
            error = set.place(to, dst);
            if (error == null) {
                flowers.run();
                if (from.dimension() == Machine.ROOMS) {
                    var crop = new Workshop("");
                    step.cleared(LooseItems.harvest(from, src, crop), crop.remainders);
                    crop.remainders.forEach(stack -> w.giveBack(stack.what(), stack.amount()));
                }
                step.done(); // The caller changes the list of the workshop next, before anything can be saved.
                return null;
            }
            Component stuck = set.place(from, src);
            if (stuck == null) {
                set.announce(from, src, true); // Pipes outside have lost those of the set.
                step.back();
                return error;
            }
            // Someone built at both ends within this moment. Their blocks stay, and the set waits for a place of its own.
            LOG.error("Installation {} fits neither {} nor {} any more: {}, {}", m.id, dst, src, error, stuck);
            ServerLevel rooms = Machine.level(from);
            w.remove(m);
            MachineRecovery.hold(rooms, room.id, w.id, m, set.save());
            step.held();
            core.dirty();
            return message(MachineRecovery.retry(rooms, core, room) ? "moved_inside" : "on_hold");
        }
    }

    /** Gives an installation out of {@link MachineRecovery} a new place in the rooms. All that is known about it still holds there. */
    static boolean settle(ServerLevel rooms, CoreBlockEntity core, Room room, Workshop w, CompoundTag held, Blueprint set) {
        if (room.used() + RoomStore.readMachine(held, rooms.registryAccess()).bays() > room.capacity()) return false;
        BlockPos corner = MachineSites.allocate(rooms, set.size);
        if (corner == null) return false;
        held.putLong("Pos", corner.asLong());
        var m = RoomStore.readMachine(held, rooms.registryAccess());
        for (ChunkPos chunk : m.chunks()) MachineSites.ticket(rooms, room, chunk, true);
        try (var step = MoveJournal.begin(rooms.getServer(), new MoveJournal.Move(room, w, m, null, GlobalPos.of(rooms.dimension(), corner), set))) {
            if (step == null || set.place(rooms, corner) != null) {
                MachineSites.release(rooms, room, m);
                return false;
            }
            step.done();
        }
        settled(core, w, m, rooms);
        set.announce(rooms, corner, true);
        return true;
    }

    private static void settled(CoreBlockEntity core, Workshop w, Machine m, ServerLevel rooms) {
        w.machines.add(m);
        w.adoptName();
        core.dirty();
        if (!MachinePorts.install(rooms, m.pos, core, w, m)) LOG.warn("No room for the ports of installation {} at {}", m.id, m.pos);
    }

    /** Only one thing at a time: what mods do in answer to a move must not start another. */
    private static @Nullable Component alone(CoreBlockEntity core, Workshop w, ServerPlayer player, boolean near, Function<ServerLevel, @Nullable Component> move) {
        if (!(core.getLevel() instanceof ServerLevel home) || !home.getServer().isSameThread() || home.captureBlockSnapshots
                || MachineMover.MOVING.get() != null || near && !core.canManage(player)) return message("invalid");
        Room room = core.room();
        if (!stillHere(core, room, w, player, near)) return message("workshop_gone");
        RoomStore.get(home).users.add(player.getUUID()); // What was fitted to it goes into his bag.
        ServerLevel rooms = home.getServer().getLevel(Machine.ROOMS);
        if (rooms == null) return MachineMover.logged(message("no_dimension"), room, home, core.getBlockPos());
        MachineMover.MOVING.set(true);
        try {
            return move.apply(rooms);
        } catch (Blueprint.Unsaved ex) {
            return ex.reason;
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Moving an installation failed in room {}", room.id, ex);
            return message("move_error");
        } finally {
            MachineMover.MOVING.remove();
        }
    }

    private static boolean stillHere(CoreBlockEntity core, @Nullable Room room, Workshop w, ServerPlayer player, boolean near) {
        return room != null && core.room() == room && !core.isRemoved() && (!near || core.canManage(player)) && room.workshops.contains(w);
    }

    private static Stream<BlockPos> blocks(ServerLevel level, BoundingBox box) {
        return BlockPos.betweenClosedStream(box).filter(pos -> !level.isEmptyBlock(pos)).map(BlockPos::immutable);
    }

    /** The first machine picked, or any other one if that was only a crate or a wall. Some blocks have no item, and all may be gone by now. */
    static ItemStack icon(ServerLevel level, Selection selection, List<BlockPos> machines) {
        var beds = blocks(level, selection.box()).filter(pos -> level.getBlockEntity(pos) != null && AreaRules.planted(level, pos) != null);
        var known = Stream.of(machines.stream(), Structures.touching(level, selection.box()).values().stream().map(Selection::main), beds).flatMap(Function.identity()).toList();
        var picked = Stream.of(selection.main(), Structures.worker(level, selection.main())).filter(known::contains);
        return Stream.of(picked, known.stream(), Stream.of(selection.main()), blocks(level, selection.box())).flatMap(Function.identity())
                .map(pos -> new ItemStack(level.getBlockState(pos).getBlock())).filter(stack -> !stack.isEmpty()).findFirst().orElse(ItemStack.EMPTY);
    }
}
