package dev.appliedworkshops;

import appeng.api.stacks.GenericStack;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.common.IOUtilities;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Settles the moves that a crash left half on disk, before anything ticks again. {@link RoomStore} decides, because it
 * was saved together with the players: a move it has not seen is taken back, one it has seen is finished in every chunk
 * that missed it. First all sets disappear from where they should not be, then they are put down where they belong.
 */
final class MoveRepair {
    private static final Logger LOG = LogUtils.getLogger();
    /**
     * Keeps what we load for ten seconds, and the chunks next to it, where blocks hear of our changes. After a single tick
     * they would begin to unload just when the cores wake up and ask for them again. Vanilla then spins on those chunks
     * until they are complete, and a server that stops meanwhile never ends. {@link MoveSaver} needs less than that.
     */
    private static final TicketType<ChunkPos> HOLD = TicketType.create("appliedworkshops_moves", Comparator.comparingLong(ChunkPos::toLong), 200);
    private final MinecraftServer server;
    private final HolderLookup.Provider registries;
    private final ServerLevel rooms;
    private final RoomStore store;
    /** Everything that did happen, oldest first. */
    private final List<Past> moves = new ArrayList<>();
    /** Those that some file has seen and another has not. */
    private final List<Past> open = new ArrayList<>();
    private final Map<Place, List<Long>> numbers = new HashMap<>();
    /** Cells that a set has already been given back. */
    private final Set<GlobalPos> taken = new HashSet<>();
    /** All chunks that are different now, and among them those where a part of what is held has just been taken away. */
    private final Set<Place> changed = new HashSet<>(), halves = new HashSet<>();
    private final List<Runnable> news = new ArrayList<>();
    /** The last move that each core had seen when it woke up. */
    private final Map<Room, Long> heard = new HashMap<>();

    private MoveRepair(MinecraftServer server, ServerLevel rooms, RoomStore store) {
        this.server = server;
        this.registries = server.registryAccess();
        this.rooms = rooms;
        this.store = store;
    }

    static void run(MinecraftServer server, Path folder) {
        List<Path> files;
        RoomStore store;
        try {
            store = RoomStore.get(server.overworld());
            if (Files.isDirectory(folder)) IOUtilities.tryCleanupTempFiles(folder, null);
            files = MoveJournal.records(folder);
        } catch (IllegalStateException | IOException ex) {
            LOG.error("Cannot look for machine moves that a crash interrupted", ex);
            return;
        }
        ServerLevel rooms = server.getLevel(Machine.ROOMS);
        if (!store.numbered) {
            // Written before another version took over and moved machines without a word.
            files.forEach(MoveJournal::delete);
            store.numbered = true;
            store.setDirty();
            save(server.overworld());
        } else if (files.isEmpty()) {
            if (!store.moves.isEmpty()) store.setDirty();
            store.moves.clear();
        } else if (rooms != null) new MoveRepair(server, rooms, store).run(files);
    }

    private static void save(ServerLevel level) {
        level.getDataStorage().save();
        IOUtilities.waitUntilIOWorkerComplete();
    }

    private void run(List<Path> files) {
        var all = new ArrayList<Past>();
        var broken = new HashSet<Path>();
        for (Path file : files) {
            var found = new ArrayList<Past>();
            try {
                for (Tag note : NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getList("Moves", Tag.TAG_COMPOUND)) {
                    found.add(new Past(file, (CompoundTag) note));
                }
                all.addAll(found);
            } catch (IOException | RuntimeException ex) {
                broken.add(file);
                LOG.error("Cannot read {}. If a crash interrupted that machine move, it stays half done until the file can be read", file, ex);
            }
        }
        all.sort(Comparator.comparingLong(move -> move.id));
        // Without a trace, a move never took place or has been taken back before. A later one of the same set is a trace, too.
        var traced = new HashSet<Long>();
        var untraced = new ArrayList<Past>();
        for (Past move : all.reversed()) {
            if (!move.known && move.seen.isEmpty() && !traced.contains(move.id)) {
                untraced.add(move);
                // That start had no place for the set and kept it. So whatever had brought it to where it was must not do that again.
                if (MachineRecovery.holds(rooms, move.machine)) moves.addFirst(move);
                continue;
            }
            for (long before : move.before) traced.add(before);
            moves.addFirst(move);
        }
        for (Past move : moves) {
            if (untraced.contains(move) || move.settled()) continue;
            try {
                move.decode();
                move.refresh();
                open.add(move);
            } catch (RuntimeException | LinkageError ex) {
                broken.add(move.file);
                LOG.error("Cannot settle the machine move in {}. It stays half done until everything it needs is back", move.file, ex);
            }
        }
        moves.removeIf(move -> broken.contains(move.file));
        open.removeIf(move -> broken.contains(move.file));
        if (!all.isEmpty()) store.lastMove = Math.max(store.lastMove, all.getLast().id);
        try {
            untraced.removeIf(move -> !uncount(move)); // The core is not at either end, and may have seen it all the same.
            if (!untraced.isEmpty()) save(server.overworld()); // Before the records go.
            if (open.isEmpty() && broken.isEmpty()) forget(all);
            else {
                if (!open.isEmpty()) settle();
                all.stream().filter(move -> !move.known && !broken.contains(move.file)).forEach(MoveRepair::strike);
            }
        } catch (RuntimeException | LinkageError ex) {
            // Whatever it is, a world that does not open any more would be worse.
            LOG.error("Not all machine moves that a crash interrupted could be settled. The next start tries again", ex);
        }
    }

    private void settle() {
        open.forEach(this::takeAway);
        open.stream().filter(move -> move.known).forEach(this::putDown);
        open.stream().filter(move -> !move.known).forEach(this::putDown);
        for (Past move : open) {
            // Nobody has moved in there, so what has grown there belongs to the set that went home, if that is as old as it is.
            if (move.known || !move.whole || move.to == null || move.to.level != rooms || tenant(move.to.min)) continue;
            MachineSites.ground(move.to.min).map(chunk -> new Place(rooms, chunk)).peek(Place::load).forEach(changed::add);
            LooseItems.harvest(rooms, move.to.min, move.fresh ? home(move) : null);
            store.setDirty();
        }
        for (Past move : open) {
            LOG.warn("The server went down while move {} was being saved. {} {} of room {}", move.id,
                    move.known ? "Finished the move of" : "Took back the move of", move.machine, move.room);
            for (Place place : move.chunks()) {
                LevelChunk chunk = place.load();
                var seen = new ArrayList<>(MoveJournal.seen(chunk));
                seen.remove(move.id);
                if (move.known) seen.add(move.id);
                MoveJournal.setSeen(chunk, seen);
                changed.add(place);
            }
        }
        news.forEach(Runnable::run);
        // Whatever is held now has to be safe before the chunks forget about it. The files stay until the next start
        // has seen that all of this did reach the disk.
        var levels = Stream.concat(Stream.of(rooms, server.overworld()), open.stream().flatMap(move -> move.ends().stream()).map(Spot::level)).distinct().toList();
        levels.forEach(MoveRepair::save);
        open.stream().filter(Past::refund).forEach(move -> MoveJournal.delete(move.file)); // Never pay twice.
        // Not save(false): that skips whatever is next to a chunk that is still being loaded, which is nearly all of them by now. Nor save(true): that also waits
        // for unloading chunks, forever if a neighbour is still being generated. Instead, one after the other, so that another crash meanwhile does no harm.
        MoveSaver.write(halves); // Once the others have their numbers, no later start would look for these.
        MoveSaver.write(changed.stream().filter(chunk -> chunk.level != rooms).toList());
        MoveSaver.write(changed.stream().filter(chunk -> chunk.level == rooms).toList()); // Nobody else knows a set as it is now, until it is on disk at home.
        // Some of it only falls into place once it is at work: conduits find each other, and Mekanism gives each structure a new name. Their files have to hear of that, too.
        MoveSaver.add(0, null, changed, null);
    }

    /** All files agree, so the records have done their duty. Numbers in chunks nobody has loaded go with the next move there. */
    private void forget(List<Past> all) {
        var ids = all.stream().map(move -> move.id).collect(Collectors.toSet());
        for (Past move : all) {
            MoveJournal.delete(move.file);
            for (Place place : move.chunks()) {
                LevelChunk chunk = place.loaded();
                var seen = chunk == null ? List.<Long>of() : MoveJournal.seen(chunk);
                if (!Collections.disjoint(seen, ids)) MoveJournal.setSeen(chunk, seen.stream().filter(id -> !ids.contains(id)).toList());
            }
        }
        if (store.moves.removeAll(ids)) store.setDirty();
    }

    /** Empties the end where the set must not be any more, or not yet. */
    private void takeAway(Past move) {
        Spot wrong = move.known ? move.from : move.to;
        if (wrong == null) {
            if (move.paid == null) MachineRecovery.drop(rooms, move.machine);
            return;
        }
        for (Place chunk : wrong.chunks()) {
            // Where a later move has left, whatever is there now came by itself.
            if (move.seen.contains(chunk) != move.known) clear(move.set, wrong, chunk, pos -> moves.stream().noneMatch(later ->
                    later.id > move.id && later.seen.contains(chunk) && later.from != null && later.from.covers(wrong.level, pos)));
        }
        if (wrong.level != rooms) return;
        MachinePorts.remove(rooms, wrong.box());
        // The index was saved along with what had grown there. A chunk that is older than this has nothing else in it.
        if (move.known && move.whole && move.to != null) for (Place chunk : move.chunks()) if (chunk.level == rooms && !move.seen.contains(chunk)) wipe(chunk);
    }

    private void wipe(Place place) {
        var left = new ArrayList<BlockPos>();
        place.load().findBlocks(state -> !state.isAir(), (pos, state) -> left.add(pos.immutable()));
        BoundingBox.encapsulatingPositions(left).ifPresent(box -> Blueprint.look(place.level, AreaRules.min(box), Selection.size(box))
                .clear(place.level, AreaRules.min(box), Blueprint.EVERYWHERE));
    }

    /** Whether the index has an installation on this ground. */
    private boolean tenant(BlockPos corner) {
        return store.all().stream().flatMap(room -> room.workshops.stream()).flatMap(group -> group.machines.stream())
                .anyMatch(machine -> machine.area != null && machine.pos.equals(corner));
    }

    /** Makes sure that the set, as far as nothing else has become of it, is at the end where it belongs. */
    private void putDown(Past move) {
        Spot right = move.known ? move.to : move.from;
        if (right == null && move.paid != null) { // Then it is a machine no more, or never was one. Whoever has the items for it has them in the bag, which is as old as the index.
            if (move.refund()) {
                home(move).remainders.addAll(move.paid);
                store.setDirty();
            }
            return;
        }
        Blueprint set = trim(move.set, (at, state) -> {
            BlockPos pos = right == null ? null : right.min.offset(at);
            return moves.stream().noneMatch(move.known ? later -> later.replaces(move, right, pos)
                    : earlier -> !earlier.known && earlier.brought(move, at, pos));
        });
        if (set == null) return;
        if (MachineRecovery.holds(rooms, move.machine)) {
            // From an earlier start that did not get to the end. The part of it that this had taken away from there may stand there again.
            if (right != null) for (Place chunk : right.chunks()) if (move.seen.contains(chunk) == move.known) leave(set, right, chunk);
            unlist(move);
            return;
        }
        if (right == null) {
            hold(move, set);
            return;
        }
        var missing = new HashSet<ChunkPos>();
        for (Place chunk : right.chunks()) {
            if (move.seen.contains(chunk)) {
                if (!move.known) missing.add(chunk.pos);
            } else if (!stands(set, right, chunk)) {
                clear(set, right, chunk, pos -> true); // Saved while it was still being built.
                missing.add(chunk.pos);
            }
        }
        // Parts that are still there know the structure by its present name; two of them would count twice.
        if (MoveJournal.MEKANISM && missing.size() == right.chunks().size()) MoveJournal.Mek.restore(move.note.getList("Mekanism", Tag.TAG_COMPOUND), set, registries);
        // Cables let go of machines in chunks that are not loaded, and at this moment nobody has loaded those next door.
        if (!missing.isEmpty()) new Spot(right.level, right.min.offset(-1, -1, -1), right.size.offset(2, 2, 2)).chunks().forEach(Place::load);
        // First, because the box around these can include the set, but not the other way round.
        if (!move.known) move.grown.forEach((min, blocks) -> {
            var there = new Place(right.level, new ChunkPos(min));
            if (!move.seen.contains(there)) return;
            there.load();
            Component error = blocks.place(right.level, min);
            if (error != null) LOG.warn("What had grown around machine {} of room {} is lost: {}", move.machine, move.room, error.getString());
        });
        if (!move.known) uncount(move);
        Component reason = missing.isEmpty() ? null : set.place(right.level, right.min, missing::contains);
        var tiles = new HashMap<BlockPos, CompoundTag>();
        set.tiles.forEach((at, tile) -> tiles.put(right.min.offset(at), tile.copy()));
        try {
            if (reason != null) Ties.forget(right.level, tiles);
            else if (!move.known) Ties.restore(right.level, right.box(), tiles); // Otherwise the level is newer than the record.
        } catch (RuntimeException | LinkageError ex) {
            LOG.warn("The pipes of machine {} in room {} may have lost what was in them", move.machine, move.room, ex);
        }
        if (reason != null) {
            LOG.warn("Machine {} of room {} cannot return to {} in {}: {}", move.machine, move.room, right.min,
                    right.level.dimension().location(), reason.getString());
            for (Place chunk : right.chunks()) if (!missing.contains(chunk.pos)) leave(set, right, chunk);
            hold(move, set);
            return;
        }
        news.add(() -> set.announce(right.level, right.min, true, missing::contains));
        for (BlockPos at : cells(set)) {
            BlockPos pos = right.min.offset(at);
            if (missing.contains(new ChunkPos(pos))) taken.add(GlobalPos.of(right.level.dimension(), pos));
        }
    }

    /** What had grown there stands again. But a core that was saved after the move has already counted it among its leftovers. */
    private boolean uncount(Past move) {
        Room room = store.byId(move.room);
        if (move.crop.isEmpty() || room == null || room.core == null || !wake(room) || heard.computeIfAbsent(room, r -> r.lastMove) < move.id || room.workshops.isEmpty()) return false;
        Workshop home = room.workshops.stream().filter(group -> group.id.equals(move.workshop)).findFirst().orElseGet(room.workshops::getFirst);
        move.crop.forEach(stack -> home.takeBack(stack.what(), stack.amount()));
        room.lastMove = Math.min(room.lastMove, move.id - 1); // If the record has to stay as it is, the next start must not take as much again.
        store.setDirty();
        return true;
    }

    /**
     * The index is safe by now, so this move has never been. But its record stays for a while, and by the next start the core will have seen others. Nobody
     * could tell then whether it had counted what had grown there, so that has to go. If the disk refuses, the record stays as it is.
     */
    private static void strike(Past move) {
        if (!move.note.contains("Crop")) return;
        move.note.remove("Crop");
        MoveJournal.write(move.file, List.of(move.note)); // A set that leaves has a record of its own.
    }

    private void leave(Blueprint set, Spot right, Place chunk) {
        clear(set, right, chunk, pos -> true);
        halves.add(chunk);
    }

    private void hold(Past move, Blueprint set) {
        Machine machine = unlist(move);
        if (machine == null) {
            machine = RoomStore.readMachine(move.note.getCompound("Machine"), registries);
            machine.dismiss(); // Its workshop has that back.
            // It did get out, so the player has them back, and his bag is as old as the index.
            if (move.known && move.to != null) {
                machine.boosts.forEach(Boost::clear);
                machine.kept.clear();
                machine.soulTime = 0;
            }
        }
        MachineRecovery.hold(rooms, move.room, home(move).id, machine, set.save());
    }

    /** It is in safekeeping. So it is not in the workshop, and not out in the world either, where the index may have it. */
    private @Nullable Machine unlist(Past move) {
        Room room = store.byId(move.room);
        Spot right = move.known ? move.to : move.from;
        if (room != null && right != null && right.level != rooms) {
            AreaMover.forget(room, new Selection(right.level.dimension(), right.box(), right.min));
            store.setDirty();
        }
        if (room != null) for (Workshop group : room.workshops) for (Machine machine : group.machines) {
            if (!machine.id.equals(move.machine)) continue;
            group.remove(machine);
            store.setDirty();
            return machine;
        }
        return null;
    }

    /** Where the machine belongs. Room and workshop may both be younger than the last autosave. */
    private Workshop home(Past move) {
        Room room = store.byId(move.room);
        boolean unknown = room == null;
        if (unknown) {
            room = new Room(move.room, move.note.getUUID("Owner"), move.note.getUUID("Binding"));
            store.add(room);
            if (move.note.contains("Core")) room.core = room.lastCore = GlobalPos.CODEC.parse(NbtOps.INSTANCE, move.note.get("Core")).getOrThrow();
        }
        Workshop home = room.workshops.stream().filter(group -> group.id.equals(move.workshop)).findFirst().orElse(null);
        if (home == null) {
            room.workshops.add(home = new Workshop(move.workshop, move.note.getString("Name")));
            store.setDirty();
        }
        // The core may know better than the index what was on its way, and would forget whatever we add to that now.
        if (room.core != null && !wake(room) && unknown) room.core = null;
        return home;
    }

    private boolean wake(Room room) {
        ServerLevel level = server.getLevel(room.core.dimension());
        if (level == null) return false;
        new Place(level, new ChunkPos(room.core.pos())).load();
        return level.getBlockEntity(room.core.pos()) instanceof CoreBlockEntity core && core.room() == room;
    }

    /** Removes from one chunk what still is a block of this set. */
    private void clear(Blueprint set, Spot spot, Place place, Predicate<BlockPos> ours) {
        LevelChunk chunk = place.load();
        Blueprint part = trim(set, (at, state) -> {
            BlockPos pos = spot.min.offset(at);
            return chunk.getPos().equals(new ChunkPos(pos)) && chunk.getBlockState(pos).is(state.getBlock())
                    && !taken.contains(GlobalPos.of(spot.level.dimension(), pos)) && ours.test(pos);
        });
        if (part == null) return;
        var found = new ArrayList<BlockPos>();
        boolean others = false;
        int i = 0;
        for (BlockPos at : cells(part)) {
            BlockPos pos = spot.min.offset(at);
            if (!part.states[i++].isAir()) found.add(pos);
            else others |= chunk.getPos().equals(new ChunkPos(pos)) && !chunk.getBlockState(pos).isAir();
        }
        if (others) for (BlockPos pos : found) Blueprint.look(spot.level, pos, new Vec3i(1, 1, 1)).clear(spot.level, pos, Blueprint.EVERYWHERE);
        else part.clear(spot.level, spot.min, chunk.getPos()::equals);
        news.add(() -> part.announce(spot.level, spot.min, false, chunk.getPos()::equals));
    }

    /** Whether the blocks of this set are there, in whatever state they are by now. */
    private boolean stands(Blueprint set, Spot spot, Place place) {
        LevelChunk chunk = place.load();
        int i = 0;
        for (BlockPos at : cells(set)) {
            BlockState state = set.states[i++];
            BlockPos pos = spot.min.offset(at);
            if (state.isAir() || !chunk.getPos().equals(new ChunkPos(pos))) continue;
            BlockEntity tile = chunk.getBlockEntity(pos);
            CompoundTag tag = set.tiles.get(at);
            if (taken.contains(GlobalPos.of(spot.level.dimension(), pos)) || !chunk.getBlockState(pos).is(state.getBlock())
                    || (tile == null ? tag != null : tag == null || !tag.getString("id").equals(String.valueOf(BlockEntityType.getKey(tile.getType()))))) return false;
        }
        return true;
    }

    /** A copy with nothing but these blocks, or null if there are none. */
    private @Nullable Blueprint trim(Blueprint set, BiPredicate<BlockPos, BlockState> keep) {
        Blueprint copy = Blueprint.load(set.save(), registries);
        boolean any = false;
        int i = 0;
        for (BlockPos at : cells(set)) {
            BlockState state = copy.states[i];
            if (!state.isAir() && keep.test(at, state)) any = true;
            else {
                copy.states[i] = Blocks.AIR.defaultBlockState();
                copy.tiles.remove(at);
            }
            i++;
        }
        return any ? copy : null;
    }

    /** Offsets in the order of {@link Blueprint#states}. */
    private static List<BlockPos> cells(Blueprint set) {
        return BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(set.size).offset(-1, -1, -1)).map(BlockPos::immutable).toList();
    }

    /** A chunk at one end of a move. After a normal stop there is nothing to do, so finding that out loads none. */
    record Place(ServerLevel level, ChunkPos pos) {
        @Nullable LevelChunk loaded() { return level.getChunkSource().getChunkNow(pos.x, pos.z); }
        void hold() { level.getChunkSource().addRegionTicket(HOLD, pos, 0, pos); }
        LevelChunk load() {
            ChunkPos.rangeClosed(pos, 1).forEach(near -> new Place(level, near).hold());
            return level.getChunk(pos.x, pos.z);
        }
        List<Long> seen() {
            LevelChunk chunk = loaded();
            return chunk != null ? MoveJournal.seen(chunk) : saved();
        }
        List<Long> saved() { return level.getChunkSource().chunkMap.read(pos).join().map(MoveJournal::seen).orElse(List.of()); }
    }

    /** One end of a move. */
    private record Spot(ServerLevel level, BlockPos min, Vec3i size) {
        List<Place> chunks() {
            return ChunkPos.rangeClosed(new ChunkPos(min), new ChunkPos(min.offset(size).offset(-1, -1, -1))).map(pos -> new Place(level, pos)).toList();
        }
        BoundingBox box() { return BoundingBox.fromCorners(min, min.offset(size).offset(-1, -1, -1)); }
        boolean covers(ServerLevel other, BlockPos pos) { return level == other && box().isInside(pos); }
    }

    /** A recorded move, and which chunks were saved after it. */
    private final class Past {
        final long id;
        final Path file;
        final CompoundTag note;
        final UUID room, workshop, machine;
        final @Nullable Spot from, to;
        final boolean known;
        /** An installation, which has a plot of its own in the rooms. */
        final boolean whole;
        /** What had grown around it there, by lowest corner. */
        final Map<BlockPos, Blueprint> grown = new HashMap<>();
        /** Whether it goes back as it is now, and not as it came. */
        boolean fresh;
        final Set<Place> seen = new HashSet<>();
        /** The earlier moves that had brought its parts, in the order of the block entities. */
        final long[] before;
        final Map<BlockPos, Long> origin = new HashMap<>();
        Blueprint set;
        /** What a machine made in the rooms has cost ME, nothing if it was the player's or is now, or null if it neither came from items nor became some. */
        @Nullable List<GenericStack> paid;
        /** What came of all that had grown. Things whose mod is gone cannot be among anybody's leftovers. */
        final List<GenericStack> crop;

        Past(Path file, CompoundTag note) {
            this.file = file;
            this.note = note;
            id = note.getLong("Id");
            room = note.getUUID("Room");
            workshop = note.getUUID("Workshop");
            machine = note.getCompound("Machine").getUUID("Id");
            from = spot("From");
            to = spot("To");
            before = note.getLongArray("Before");
            whole = note.getCompound("Machine").contains("Area");
            known = store.moves.contains(id);
            crop = note.getList("Crop", Tag.TAG_COMPOUND).stream().map(stack -> GenericStack.readTag(registries, (CompoundTag) stack)).filter(Objects::nonNull).toList();
            for (Place chunk : chunks()) if (numbers.computeIfAbsent(chunk, Place::seen).contains(id)) seen.add(chunk);
        }

        private @Nullable Spot spot(String name) {
            if (!note.contains(name)) return null;
            var pos = GlobalPos.CODEC.parse(NbtOps.INSTANCE, note.get(name)).getOrThrow();
            ServerLevel level = server.getLevel(pos.dimension());
            if (level == null) throw new IllegalStateException("Missing dimension " + pos.dimension().location());
            int[] size = note.getCompound("Set").getIntArray("Size");
            return new Spot(level, pos.pos(), new Vec3i(size[0], size[1], size[2]));
        }

        List<Spot> ends() {
            var ends = new ArrayList<Spot>();
            if (from != null) ends.add(from);
            if (to != null) ends.add(to);
            return ends;
        }

        List<Place> chunks() {
            return Stream.concat(ends().stream().flatMap(end -> end.chunks().stream()), note.getList("Grown", Tag.TAG_COMPOUND).stream()
                    .map(tag -> new Place(from.level, new ChunkPos(corner((CompoundTag) tag))))).distinct().toList();
        }
        private static BlockPos corner(CompoundTag grown) { return NbtUtils.readBlockPos(grown, "Min").orElseThrow(); }

        boolean settled() {
            if (!known || !seen.containsAll(chunks())) return false;
            if (from != null && to != null || note.contains("Paid")) return true;
            // One end is MachineRecovery, which has a file of its own.
            boolean later = moves.stream().anyMatch(move -> move.id > id && move.machine.equals(machine));
            return later || MachineRecovery.holds(rooms, machine) == (to == null);
        }

        void decode() {
            if (store.isQuarantined(room)) throw new IllegalStateException("Room " + room + " is offline");
            set = Blueprint.load(note.getCompound("Set"), registries);
            for (Tag tag : note.getList("Grown", Tag.TAG_COMPOUND)) grown.put(corner((CompoundTag) tag), Blueprint.load((CompoundTag) tag, registries));
            RoomStore.readMachine(note.getCompound("Machine"), registries);
            if (note.contains("Paid")) RoomStore.readResources(note.getList("Paid", Tag.TAG_COMPOUND), paid = new ArrayList<>(), registries);
            int i = 0;
            for (BlockPos at : set.tiles.keySet()) if (i < before.length) origin.put(at, before[i++]);
        }

        /** Whether ME gets something back for a machine that never was. */
        boolean refund() { return !known && paid != null && !paid.isEmpty(); }

        /**
         * In the rooms a machine deals with nobody but ME, which was saved along with the chunks. So if it is still at
         * work there, it goes back as it is now and not as it came.
         */
        void refresh() {
            if (known || from == null || to == null || to.level != rooms || !seen.containsAll(chunks())
                    || !to.chunks().stream().allMatch(chunk -> stands(set, to, chunk))
                    || moves.stream().anyMatch(later -> later.id > id && later.from != null && later.from.level == rooms
                            && later.from.box().intersects(to.box()))) return;
            var live = Blueprint.capture(rooms, to.min, set.size);
            // Mekanism's structures and the networks of pipes are in other files, which only know them as they were before the move.
            live.tiles.forEach((at, tile) -> {
                CompoundTag before = set.tiles.getOrDefault(at, new CompoundTag()); // There may be more by now than what came.
                for (String key : List.of("inventory_id", Ties.NETWORKS)) {
                    tile.remove(key);
                    if (before.contains(key)) tile.put(key, before.get(key));
                }
            });
            Ties.recall(live.tiles, Ties.outside(set.size, set.tiles), true);
            set = live;
            fresh = true;
        }

        /** Whether this move shows that a cell which {@code earlier} had filled was empty or taken away afterwards. */
        boolean replaces(Past earlier, @Nullable Spot there, @Nullable BlockPos pos) {
            if (id <= earlier.id) return false;
            if (there == null) return machine.equals(earlier.machine);
            return from != null && from.covers(there.level, pos) || known && to != null && to.covers(there.level, pos);
        }

        /** Whether that cell of {@code later} was there because of this move, so that taking this back is all it needs. */
        boolean brought(Past later, BlockPos at, @Nullable BlockPos pos) {
            if (later.set.tiles.containsKey(at)) return later.origin.getOrDefault(at, 0L) == id;
            return Arrays.stream(later.before).anyMatch(move -> move == id) && (to == null || pos != null && to.covers(later.from.level, pos));
        }
    }
}
