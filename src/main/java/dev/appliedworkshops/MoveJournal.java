package dev.appliedworkshops;
import appeng.api.stacks.GenericStack;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mekanism.common.lib.multiblock.IMultiblock;
import mekanism.common.lib.multiblock.MultiblockCache;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.lib.multiblock.MultiblockManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.capabilities.RegisterCapabilitiesEvent;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Keeps every machine exactly once when the server dies. Chunks, the index and the players' inventories are not saved at
 * the same moment, so a crash can leave a move half done. Each move is therefore written down before it starts, and its
 * number is saved along with all it changes: with the chunks and with {@link RoomStore}. The next start compares those
 * numbers, see {@link MoveRepair}, unless {@link MoveSaver} has seen all of them on disk before.
 */
final class MoveJournal {
    private static final Logger LOG = LogUtils.getLogger();
    private static final ResourceLocation SEEN = AppliedWorkshops.id("moves");
    private static final Capability<Seen> MOVES = CapabilityManager.get(new CapabilityToken<>() {});

    /** The numbers of the moves that a chunk has seen. Goes to the disk along with it, and nowhere without it. */
    private static final class Seen implements ICapabilitySerializable<LongArrayTag> {
        private final LazyOptional<Seen> self = LazyOptional.of(() -> this);
        private List<Long> moves = List.of();
        @Override public <T> LazyOptional<T> getCapability(Capability<T> kind, @Nullable Direction side) { return MOVES.orEmpty(kind, self); }
        @Override public LongArrayTag serializeNBT() { return new LongArrayTag(moves); }
        @Override public void deserializeNBT(LongArrayTag saved) { moves = numbers(saved); }
    }

    private static List<Long> numbers(LongArrayTag saved) { return Arrays.stream(saved.getAsLongArray()).boxed().toList(); }

    static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    /** Which move brought the block entity that stands here. Tells a machine that is stored again from another one. */
    private static final Map<GlobalPos, Arrival> ARRIVALS = new HashMap<>();
    private static final Map<UUID, Long> HELD = new HashMap<>();
    private static @Nullable Batch open;

    private MoveJournal() {}

    static void register(IEventBus bus) {
        bus.addListener((RegisterCapabilitiesEvent event) -> event.register(Seen.class));
        MinecraftForge.EVENT_BUS.addGenericListener(LevelChunk.class, (AttachCapabilitiesEvent<LevelChunk> event) -> {
            if (!event.getObject().getLevel().isClientSide) event.addCapability(SEEN, new Seen());
        });
        MoveSaver.register();
        MinecraftForge.EVENT_BUS.addListener((ServerStartedEvent event) -> start(event.getServer(), folder(event.getServer())));
        MinecraftForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> RoomStore.serverStops(event.getServer()));
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, (PlayerEvent.PlayerLoggedOutEvent event) -> RoomStore.playerLeaves((ServerPlayer) event.getEntity()));
        MinecraftForge.EVENT_BUS.addListener((PlayerEvent.SaveToFile event) -> RoomStore.playerSaved((ServerPlayer) event.getEntity()));
    }

    static void start(MinecraftServer server, Path folder) {
        ARRIVALS.clear();
        HELD.clear();
        open = null;
        MoveRepair.run(server, folder);
    }

    static Path folder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data/appliedworkshops_moves");
    }

    /**
     * From and to are lowest corners. One of them is null while the machine is in {@link MachineRecovery}, or if it was made
     * from items or has become items again: then paid is what came out of ME. What players gave or got is in their inventories.
     */
    record Move(Room room, Workshop workshop, Machine machine, @Nullable GlobalPos from, @Nullable GlobalPos to,
                Blueprint set, @Nullable List<GenericStack> paid) {
        Move(Room room, Workshop workshop, Machine machine, @Nullable GlobalPos from, @Nullable GlobalPos to, Blueprint set) {
            this(room, workshop, machine, from, to, set, null);
        }
        static Move made(Room room, Workshop workshop, Machine machine, Blueprint set, List<GenericStack> paid) {
            return new Move(room, workshop, machine, null, GlobalPos.of(Machine.ROOMS, machine.pos), set, paid);
        }
        static Move unmade(Room room, Workshop workshop, Machine machine, Blueprint set) {
            return new Move(room, workshop, machine, GlobalPos.of(Machine.ROOMS, machine.pos), null, set, List.of());
        }
    }

    /** To be called while the set still stands at its old place. Null if the disk refuses: then nothing may move. Never null within a batch. */
    static @Nullable Step begin(MinecraftServer server, Move move) {
        var step = new Step(server, move);
        return step.batch != null || write(step.file, List.of(step.note)) ? step : null;
    }

    /** Writes everything that is moved until it closes into one file. Null if the disk refuses: then nothing may move. */
    static @Nullable Batch batch(MinecraftServer server) {
        if (open != null) throw new IllegalStateException("Nested batch");
        // Nothing of this tick reaches the disk before the tick is over, so the contents may follow at the end.
        var batch = new Batch(folder(server).resolve(RoomStore.get(server.overworld()).nextMove() + ".nbt"));
        return write(batch.file, List.of()) ? open = batch : null;
    }

    static boolean write(Path file, List<CompoundTag> notes) {
        var list = new ListTag();
        list.addAll(notes);
        var tag = new CompoundTag();
        tag.put("Moves", list);
        try {
            Files.createDirectories(file.getParent());
            IOUtilities.writeNbtCompressed(tag, file);
            return true;
        } catch (IOException ex) {
            LOG.error("Cannot write {}", file, ex);
            return false;
        }
    }

    static List<Long> seen(LevelChunk chunk) { return chunk.getCapability(MOVES).map(seen -> seen.moves).orElse(List.of()); }

    /** The same out of the file of a chunk. */
    static List<Long> seen(CompoundTag chunk) { return chunk.getCompound("ForgeCaps").get(SEEN.toString()) instanceof LongArrayTag saved ? numbers(saved) : List.of(); }

    static void setSeen(LevelChunk chunk, List<Long> moves) {
        chunk.getCapability(MOVES).orElseThrow(() -> new IllegalStateException("Chunk without move numbers")).moves = List.copyOf(moves);
        chunk.setUnsaved(true);
    }

    static List<LevelChunk> chunks(ServerLevel level, BlockPos min, Vec3i size) {
        return ChunkPos.rangeClosed(new ChunkPos(min), new ChunkPos(min.offset(size).offset(-1, -1, -1)))
                .map(at -> level.getChunk(at.x, at.z)).toList();
    }

    private record Arrival(long move, BlockEntityType<?> type, WeakReference<BlockEntity> tile, WeakReference<LevelChunk> chunk) {
        static long at(ServerLevel level, BlockPos pos) {
            var last = ARRIVALS.get(GlobalPos.of(level.dimension(), pos));
            if (last == null) return 0;
            LevelChunk chunk = level.getChunkAt(pos);
            BlockEntity tile = chunk.getBlockEntity(pos);
            // After its chunk was reloaded, the same machine is a new object. Otherwise a new object is another machine.
            return tile == last.tile.get() || chunk != last.chunk.get() && tile != null && tile.getType() == last.type ? last.move : 0;
        }
        static void note(MinecraftServer server, GlobalPos corner, BlockPos at, long move) {
            BlockPos pos = corner.pos().offset(at);
            LevelChunk chunk = server.getLevel(corner.dimension()).getChunkAt(pos);
            BlockEntity tile = chunk.getBlockEntity(pos);
            if (tile != null) ARRIVALS.put(GlobalPos.of(corner.dimension(), pos), new Arrival(move, tile.getType(), new WeakReference<>(tile), new WeakReference<>(chunk)));
        }
    }

    static final class Batch implements AutoCloseable {
        private final Path file;
        private final List<CompoundTag> notes = new ArrayList<>();

        private Batch(Path file) { this.file = file; }

        @Override public void close() {
            open = null;
            if (notes.isEmpty()) delete(file);
            else if (!write(file, notes)) LOG.error("{} machines were moved without a record. A crash within the next seconds could lose or double them", notes.size());
        }
    }

    /** Oldest first. */
    static List<Path> records(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (var files = Files.list(folder)) {
            return files.filter(file -> file.toString().endsWith(".nbt")).sorted().toList();
        }
    }

    static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            LOG.error("Cannot delete {}", file, ex);
        }
    }

    /** One move under way. Closed without a report, everything is back where it was and the record is void. */
    static final class Step implements AutoCloseable {
        private final MinecraftServer server;
        private final RoomStore store;
        private final Move move;
        private final @Nullable Batch batch = open;
        private final long id;
        private final Path file;
        private final CompoundTag note = new CompoundTag();
        private Map<BlockPos, Blueprint> grown = Map.of();
        private boolean reported;

        private Step(MinecraftServer server, Move move) {
            this.server = server;
            this.move = move;
            store = RoomStore.get(server.overworld());
            id = store.nextMove();
            file = folder(server).resolve(id + ".nbt");
            note.putLong("Id", id);
            note.putUUID("Room", move.room.id);
            note.putUUID("Owner", move.room.owner);
            note.putUUID("Binding", move.room.binding);
            put("Core", move.room.core);
            note.putUUID("Workshop", move.workshop.id);
            note.putString("Name", move.workshop.name);
            note.put("Machine", RoomStore.writeMachine(move.machine));
            put("From", move.from);
            put("To", move.to);
            note.put("Set", move.set.save());
            // In the order in which the set lists its block entities.
            note.putLongArray("Before", move.set.tiles.keySet().stream().map(at -> move.from == null ? HELD.getOrDefault(move.machine.id, 0L)
                    : Arrival.at(server.getLevel(move.from.dimension()), move.from.pos().offset(at))).toList());
            if (move.paid != null) note.put("Paid", RoomStore.writeResources(move.paid));
            if (MEKANISM && move.from != null) note.put("Mekanism", Mek.save(server.getLevel(move.from.dimension()), move.from.pos(), move.set));
        }

        private void put(String name, @Nullable GlobalPos pos) {
            if (pos != null) note.put(name, GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, pos).getOrThrow(false, any -> {}));
        }

        /** What had grown around the set in the rooms has been removed as well, and this much came of it. To be told before the set is reported. */
        void cleared(Map<BlockPos, Blueprint> grown, List<GenericStack> crop) {
            if (grown.isEmpty()) return;
            this.grown = grown;
            var list = new ListTag();
            grown.forEach((min, blocks) -> {
                var tag = blocks.save();
                tag.put("Min", NbtUtils.writeBlockPos(min));
                list.add(tag);
            });
            note.put("Grown", list);
            note.put("Crop", RoomStore.writeResources(crop));
            if (batch == null) write(file, List.of(note)); // Without it, a crash could at worst lose some plants.
        }

        /** The set has arrived. */
        void done() {
            reported = true;
            if (batch != null) batch.notes.add(note);
            var changed = new LinkedHashSet<LevelChunk>();
            for (GlobalPos end : new GlobalPos[] {move.from, move.to}) if (end != null) changed.addAll(chunks(server.getLevel(end.dimension()), end.pos(), move.set.size));
            for (BlockPos min : grown.keySet()) changed.add(server.getLevel(move.from.dimension()).getChunkAt(min));
            var places = new HashSet<MoveRepair.Place>();
            for (LevelChunk chunk : changed) {
                places.add(new MoveRepair.Place((ServerLevel) chunk.getLevel(), chunk.getPos()));
                // A number nobody has written down any more says nothing.
                var seen = new ArrayList<>(seen(chunk).stream().filter(store.moves::contains).toList());
                seen.add(id);
                setSeen(chunk, seen);
            }
            move.room.lastMove = id;
            store.moves.add(id);
            store.users.add(move.room.owner);
            store.setDirty();
            MoveSaver.add(id, batch == null ? file : batch.file, places, move.room.core);
            if (note.contains("To")) move.set.tiles.keySet().forEach(at -> Arrival.note(server, move.to, at, id));
        }

        /** The set stands again where it was, but in new block entities. What had brought it there is still the same move. */
        void back() {
            long[] before = note.getLongArray("Before");
            int i = 0;
            for (BlockPos at : move.set.tiles.keySet()) Arrival.note(server, move.from, at, before[i++]);
        }

        /** The set found no place and is in {@link MachineRecovery} now. */
        void held() {
            note.remove("To");
            note.remove("Paid");
            // Should this fail, both ends still have the number, so nobody will put a second one there.
            if (batch == null) write(file, List.of(note));
            HELD.put(move.machine.id, id);
            done();
        }

        @Override public void close() {
            if (!reported && batch == null) delete(file);
        }
    }

    /**
     * Mekanism keeps what is in a structure in a file of its own, under an id that is new each time the structure forms.
     * That file is as old as the index, so after a crash it may not know the id that a set comes back with.
     */
    static final class Mek {
        private static ListTag save(ServerLevel level, BlockPos min, Blueprint set) {
            var found = new ListTag();
            var ids = new HashSet<UUID>();
            for (BlockPos at : set.tiles.keySet()) {
                if (!(level.getBlockEntity(min.offset(at)) instanceof IMultiblock<?> tile) || tile.getCacheID() == null || !ids.add(tile.getCacheID())) continue;
                var cache = contents(tile);
                if (cache == null) continue;
                var tag = new CompoundTag();
                cache.save(tag);
                tag.putUUID("Id", tile.getCacheID());
                tag.put("At", NbtUtils.writeBlockPos(at));
                found.add(tag);
            }
            return found;
        }

        private static BlockState state(Blueprint set, BlockPos at) {
            return set.states[at.getX() + set.size.getX() * (at.getY() + set.size.getY() * at.getZ())];
        }

        private static <T extends MultiblockData> @Nullable MultiblockCache<T> contents(IMultiblock<T> tile) {
            tile.getManager().handleDirtyMultiblock(tile.getMultiblock());
            return tile.getManager().getCache(tile.getCacheID());
        }

        /** For a set that is about to be put down as a whole. */
        static void restore(ListTag saved, Blueprint set) {
            for (Tag entry : saved) {
                var tag = (CompoundTag) entry;
                BlockPos at = NbtUtils.readBlockPos(tag.getCompound("At"));
                CompoundTag tile = set.tiles.get(at);
                if (tile != null && BlockEntity.loadStatic(BlockPos.ZERO, state(set, at), tile.copy()) instanceof IMultiblock<?> part) {
                    restore(part.getManager(), tag);
                }
            }
        }

        private static <T extends MultiblockData> void restore(MultiblockManager<T> manager, CompoundTag tag) {
            if (manager.getCache(tag.getUUID("Id")) != null) return;
            var cache = manager.createCache();
            cache.load(tag);
            manager.trackCache(tag.getUUID("Id"), cache);
        }
    }
}
