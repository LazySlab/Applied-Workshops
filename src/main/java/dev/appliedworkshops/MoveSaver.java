package dev.appliedworkshops;
import appeng.api.networking.IGridMultiblock;
import appeng.api.networking.IGridNode;
import appeng.api.storage.IStorageProvider;
import appeng.me.InWorldGridNode;
import appeng.parts.AEBasePart;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.MoveRepair.Place;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Makes moves final. A crash takes back whatever the index has not seen, and vanilla saves the index every five minutes.
 * By then a machine that was taken out may have been dismantled, or be back at work: there would be two of it, or it would
 * have worked for nothing. So about a second after a move all that it has changed is saved, and little else. Once that is
 * on disk its record goes, and the machine is as safe as anything else in the world.
 */
final class MoveSaver {
    private static final Logger LOG = LogUtils.getLogger();
    /** Ticks after a move that it has been at work. By then Mekanism has formed a structure again and given it a new name, which its own file has to know. */
    private static final int REST = 20;
    /** Ticks by which a burst of moves can put it off, and that have to pass before another try. */
    private static final int LIMIT = 100, RETRY = 200;
    /** In chunks. That far somebody may have walked with what another one has given him. */
    private static final int AROUND = 4;
    private static final Method SAVE_CHUNK = ObfuscationReflectionHelper.findMethod(ChunkMap.class, "m_140258_", ChunkAccess.class);
    private static final Field ENTITY_FILES = ObfuscationReflectionHelper.findField(PersistentEntitySectionManager.class, "f_157493_");
    private static final Field ENTITY_WORKER = ObfuscationReflectionHelper.findField(EntityStorage.class, "f_156539_");
    private static final Field BAGS = ObfuscationReflectionHelper.findField(MinecraftServer.class, "f_129745_");
    private static final Field WORLD = ObfuscationReflectionHelper.findField(MinecraftServer.class, "f_129744_");
    /** What the disk of one server still has to do must not reach the next one. */
    private static @Nullable MoveSaver running;

    /** A move that is not final yet, and the core it was made with. Cores that move themselves have no record. */
    private record Moved(int tick, long id, @Nullable Path record, Set<Place> chunks, @Nullable GlobalPos core) {}
    private final MinecraftServer server;
    /** Oldest first. */
    private final List<Moved> waiting = new ArrayList<>();
    /** What to do once the disk is done. The server would run it on any thread while it stops. */
    private final Queue<Runnable> next = new ConcurrentLinkedQueue<>();
    /** Records of moves that are final. */
    private final Set<Path> settled = new HashSet<>();
    private boolean busy;
    private int pause;
    /** When the last of them came in, or was at work at last. */
    private int stirred;

    private MoveSaver(MinecraftServer server) { this.server = server; }

    static void register() {
        MinecraftForge.EVENT_BUS.addListener((ServerStartingEvent event) -> running = new MoveSaver(event.getServer()));
        MinecraftForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> { if (!event.getLevel().isClientSide()) IOUtilities.waitUntilIOWorkerComplete(); });
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> running = null);
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> { if (event.phase == TickEvent.Phase.END && running != null) running.tick(); });
    }

    /** One was set down or taken away. Until the index knows that, a crash would leave it without its room. */
    static void coreMoved(ServerLevel level, BlockPos pos, Room room) {
        var users = RoomStore.get(level).users;
        var place = new ChunkPos(pos);
        users.add(room.owner);
        // Anybody can take it away, and then it is in his bag.
        if (room.core == null) for (var player : level.getServer().getPlayerList().getPlayers()) if (near(player, level, place)) users.add(player.getUUID());
        add(0, null, Set.of(new Place(level, place)), null);
    }

    /** This player has put something of his into machines. The next move saves his bag, and must not leave behind what is no longer in it. */
    static void filled(ServerLevel rooms, ServerPlayer player, Set<ChunkPos> chunks) {
        RoomStore.get(rooms).users.add(player.getUUID());
        add(0, null, chunks.stream().map(chunk -> new Place(rooms, chunk)).collect(Collectors.toSet()), null);
    }

    /** Something has come out of ME and is in this room now, or the other way round. The drives are saved within seconds, and only the index knows the rest. */
    static void traded(Room room) { add(0, null, Set.of(), room.core); }

    static void add(long id, @Nullable Path record, Set<Place> chunks, @Nullable GlobalPos core) {
        if (running == null) return;
        running.stirred = running.server.getTickCount();
        running.waiting.add(new Moved(running.stirred, id, record, chunks, core));
        chunks.forEach(Place::hold); // Nobody else may want an empty bay or a place far away, and a busy server is slow to save what it unloads.
    }

    private void tick() {
        for (Runnable task; (task = next.poll()) != null; ) task.run();
        int now = server.getTickCount();
        if (waiting.stream().flatMap(move -> move.chunks.stream()).anyMatch(chunk -> Awake.rising(chunk.level(), chunk.pos()))
                || !waiting.isEmpty() && around().anyMatch(place -> (Object) place.loaded() instanceof LevelChunk chunk && Awake.drowsy(chunk))) stirred = now;
        if (waiting.isEmpty() || busy || now < pause || server.overworld().noSave
                || now - stirred < REST && now - waiting.get(0).tick < LIMIT) return;
        var round = waiting.stream().filter(move -> now - move.tick >= REST).toList();
        waiting.removeAll(round);
        busy = true;
        long start = System.currentTimeMillis();
        var levels = saveWorld(round);
        var moves = round.stream().filter(move -> move.record != null).toList(); // The rest can wait for the next ordinary save if this fails.
        if (levels == null) {
            done(moves);
            return;
        }
        // The index goes last, together with the players. So what it has seen is on disk, but for chunks, and those have their own numbers.
        IOUtilities.withIOWorker(() -> next.add(() -> {
            if (server.overworld().noSave) {
                done(moves);
                return;
            }
            saveWorld(loose()); // Meanwhile somebody may have taken something out of a chest, and his bag is saved now.
            saveIndex(server);
            IOUtilities.withIOWorker(() -> {
                Set<Long> known = known();
                // On a thread of its own: flushing never ends if the level is closed meanwhile.
                var checking = new Thread(() -> check(moves, levels, start, known), "Machine moves");
                checking.setDaemon(true);
                checking.start();
            });
        }));
    }

    /** Nothing tells after a crash which of the files have seen these. What somebody has got out of ME would be in the index, and in the drive as well. So the index never goes without the chunks. */
    private List<Moved> loose() { return waiting.stream().filter(move -> move.record == null).toList(); }

    /**
     * Vanilla is about to write the index, but none of the chunks that it has written within the last ten seconds. We would put that right a second later,
     * but not while the game is paused, and in singleplayer that is just when vanilla saves.
     */
    static void beforeIndex() {
        if (running == null || !running.server.isCurrentlySaving()) return;
        try {
            running.saveChunks(running.loose(), Stream.empty());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            LOG.error("Cannot save along with the index what has just changed", ex);
        }
    }

    /** For somebody who is saved without the world: what he has just done goes with him. */
    static void saveNow(MinecraftServer server) {
        if (running != null) running.saveWorld(running.waiting);
        saveIndex(server);
    }

    /**
     * The chunks that these moves have changed, and all the files of every level but the index. Returns those levels, or null if that failed.
     * What players carry is saved along with the index, minutes before its time. So wherever they have just taken it from has to be saved
     * as well, or a crash would leave it in both places, or in neither: the chests around them, the network of the core, and all that
     * lies on the ground or rides in a cart, however far away that is by now.
     */
    private @Nullable Set<ServerLevel> saveWorld(List<Moved> round) {
        var index = RoomStore.get(server.overworld());
        long start = Util.getMillis();
        try {
            int chunks = saveChunks(round, around());
            var levels = new HashSet<ServerLevel>();
            for (ServerLevel level : server.getAllLevels()) {
                levels.add(level);
                ((PersistentEntitySectionManager<?>) AreaRules.ENTITIES.get(level)).autoSave();
            }
            index.setDirty(false);
            levels.forEach(level -> level.getDataStorage().save());
            LOG.debug("Saved {} chunks and all entities after {} moves in {} ms", chunks, round.size(), Util.getMillis() - start);
            return levels;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            LOG.error("Cannot save the last machine moves early", ex);
            return null;
        } finally {
            index.setDirty();
        }
    }

    /** What these have changed, and wherever their networks keep things. Returns how many chunks that were. */
    private int saveChunks(List<Moved> round, Stream<Place> more) throws ReflectiveOperationException {
        var networks = round.stream().map(Moved::core).distinct().flatMap(this::network);
        var chunks = Stream.of(round.stream().flatMap(move -> move.chunks.stream()), networks, more).flatMap(all -> all).collect(Collectors.toSet());
        // Somebody may have come to a place just now. What the disk has of it is right, unlike what would be saved before it is awake.
        for (Place place : chunks) if ((Object) place.loaded() instanceof LevelChunk chunk && !Awake.drowsy(chunk)) SAVE_CHUNK.invoke(place.level().getChunkSource().chunkMap, chunk);
        return chunks.size();
    }

    /** At once, and whatever is saved after this is newer on disk as well. */
    static void write(Collection<Place> chunks) {
        try {
            for (Place place : chunks) SAVE_CHUNK.invoke(place.level().getChunkSource().chunkMap, place.load());
        } catch (ReflectiveOperationException ex) {
            LOG.error("Cannot save the chunks that have been put right", ex);
        }
        chunks.stream().map(Place::level).distinct().forEach(level -> level.getChunkSource().chunkMap.flushWorker());
    }

    private Stream<Place> around() {
        return users(server, RoomStore.get(server.overworld())).stream().flatMap(player -> ChunkPos.rangeClosed(player.chunkPosition(), 1).map(chunk -> new Place(player.serverLevel(), chunk)));
    }

    /**
     * The core with all its machines, and where its network keeps its things. An order takes all it needs along to its CPU, and what has left
     * that one is in a machine by now. Unless they are all equally new, it may wait for something that nobody has.
     */
    private Stream<Place> network(@Nullable GlobalPos core) {
        ServerLevel level = core == null ? null : server.getLevel(core.dimension());
        if (level == null || !level.isLoaded(core.pos()) || !(level.getBlockEntity(core.pos()) instanceof CoreBlockEntity tile)) return Stream.empty();
        var grid = tile.network().grid();
        var places = new HashSet<>(Set.of(new Place(level, new ChunkPos(core.pos()))));
        ServerLevel rooms = Machine.level(level);
        if (tile.room() != null) MachineSites.chunks(tile.room()).forEach(chunk -> places.add(new Place(rooms, chunk)));
        if (grid != null) for (IGridNode node : grid.getNodes()) {
            if (node instanceof InWorldGridNode at && (node.getService(IStorageProvider.class) != null || node.getService(IGridMultiblock.class) != null))
                places.add(new Place(node.getLevel(), new ChunkPos(at.getLocation())));
            // A storage bus has nothing itself, but the chest that it looks at may be across the border.
            else if (node.getOwner() instanceof AEBasePart part && part.getSide() != null && node.getService(IStorageProvider.class) != null)
                places.add(new Place(node.getLevel(), new ChunkPos(part.getBlockEntity().getBlockPos().relative(part.getSide()))));
        }
        return places.stream();
    }

    /**
     * Those whose bags are saved along with the index: everybody who has used the rooms, and whoever is around them, as one may just have thrown
     * something to the other. It must not be in both bags, or in neither. All players of a large server would take too long.
     */
    private static List<ServerPlayer> users(MinecraftServer server, RoomStore index) {
        var others = new ArrayList<>(server.getPlayerList().getPlayers());
        var users = new ArrayList<ServerPlayer>();
        others.removeIf(player -> index.users.contains(player.getUUID()) && users.add(player));
        for (int i = 0; i < users.size(); i++) { // There may be somebody around those as well.
            var user = users.get(i);
            others.removeIf(player -> near(player, user.level(), user.chunkPosition()) && users.add(player));
        }
        return users;
    }
    private static boolean near(ServerPlayer player, Level level, ChunkPos place) { return player.level() == level && player.chunkPosition().getChessboardDistance(place) <= AROUND; }

    static void saveIndex(MinecraftServer server) {
        var index = RoomStore.get(server.overworld());
        var users = users(server, index);
        index.users.clear(); // Saving a player leads back here.
        try {
            for (ServerPlayer player : users) {
                // What hangs on the mouse is not in any file. Vanilla rarely saves right then, but we do: he has just put a part of it into a machine.
                var bag = player.getInventory();
                int free = player.containerMenu.getCarried().isEmpty() ? -1 : bag.getFreeSlot();
                if (free >= 0) bag.items.set(free, player.containerMenu.getCarried());
                try {
                    ((PlayerDataStorage) BAGS.get(server)).save(player); // Without advancements: they take far longer, and are not at stake.
                    // Whoever plays in his own world gets his bag from here instead.
                    if (server.isSingleplayerOwner(player.getGameProfile())) ((LevelStorageAccess) WORLD.get(server))
                            .saveDataTag(server.registryAccess(), server.getWorldData(), player.saveWithoutId(new CompoundTag()));
                } finally {
                    if (free >= 0) bag.items.set(free, ItemStack.EMPTY);
                }
            }
        } catch (IllegalAccessException impossible) {
            throw new IllegalStateException(impossible);
        }
        index.setDirty();
        index.save(RoomStore.file(server).toFile());
    }

    /** The moves that the file of the index has seen. */
    private Set<Long> known() {
        try {
            return Arrays.stream(NbtIo.readCompressed(RoomStore.file(server).toFile()).getCompound("data").getLongArray("Moves"))
                    .boxed().collect(Collectors.toSet());
        } catch (IOException | RuntimeException ex) {
            LOG.error("Cannot read the index that was just written", ex);
            return Set.of();
        }
    }

    /** Vanilla only logs what it could not write, so this compares the same files as the next start would. */
    private void check(List<Moved> round, Set<ServerLevel> levels, long start, Set<Long> known) {
        var open = new ArrayList<>(round);
        Path world = server.getWorldPath(LevelResource.ROOT), folder = MoveJournal.folder(server);
        try {
            // A power cut need not leave the files as old as each other. So the records are safe before the chunks, and all else before a record goes.
            sync(folder, start);
            levels.forEach(level -> level.getChunkSource().chunkMap.flushWorker());
            for (ServerLevel level : levels) if (ENTITY_FILES.get(AreaRules.ENTITIES.get(level)) instanceof EntityStorage storage) {
                ((IOWorker) ENTITY_WORKER.get(storage)).synchronize(true).join();
            }
            levels.forEach(level -> sync(DimensionType.getStorageFolder(level.dimension(), world).resolve("data"), start));
            sync(server.getWorldPath(LevelResource.PLAYER_DATA_DIR), start);
            sync(world, start);
            var seen = new HashMap<Place, List<Long>>();
            open.removeIf(move -> known.contains(move.id) && move.chunks.stream().allMatch(chunk -> seen.computeIfAbsent(chunk, Place::saved).contains(move.id)));
            round.forEach(move -> settled.add(move.record));
            open.forEach(move -> settled.remove(move.record));
            // Oldest first, and none after one that stays: how that one is settled can depend on what came later.
            for (Path record : MoveJournal.records(folder)) {
                if (!settled.remove(record)) break;
                MoveJournal.delete(record);
            }
        } catch (IOException | RuntimeException | IllegalAccessException ex) {
            LOG.error("Cannot read what was just written", ex);
        } finally {
            next.add(() -> done(open));
        }
    }

    /** Neither what the game has written into a file since then has to be on disk yet, nor the name of a new one. */
    private static void sync(Path folder, long since) {
        if (!Files.isDirectory(folder)) return; // Nothing has moved in this world yet.
        try (var files = Files.newDirectoryStream(folder, "*.dat")) {
            for (Path file : files) if (Files.getLastModifiedTime(file).toMillis() >= since - 2000) force(file, StandardOpenOption.WRITE);
        } catch (IOException | DirectoryIteratorException ex) {
            LOG.warn("Cannot look through {}", folder, ex);
        }
        force(folder, StandardOpenOption.READ);
    }

    private static void force(Path file, OpenOption how) {
        try (var open = FileChannel.open(file, how)) {
            open.force(true);
        } catch (IOException ex) {
            // Windows does not open folders, and somebody may be about to replace that file.
        }
    }

    /** With those that are not on disk yet. Their records stay, so a crash still takes them back. */
    private void done(List<Moved> open) {
        busy = false;
        var left = open.stream().filter(move -> Files.exists(move.record)).toList();
        if (left.isEmpty()) return;
        LOG.warn("Machine moves {} are not completely on disk yet. Trying again in ten seconds", left.stream().map(Moved::id).toList());
        waiting.addAll(0, left);
        pause = server.getTickCount() + RETRY;
    }
}
