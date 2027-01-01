package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Some machines only know what they hold once they are at work. Read from the disk, a crafting CPU of AE2 keeps its items
 * aside until its parts have found each other, and is empty for everybody who saves it before that. So nothing is taken from
 * where it stands, nor put down there, until that place has been running for a second. If it is asleep, it gets woken up.
 */
final class Awake {
    private static final int SECOND = 20, STAY = 200;
    private static final TicketType<ChunkPos> TICKET = TicketType.create("appliedworkshops:awake", Comparator.comparingLong(ChunkPos::toLong), STAY);
    /** What movers answer meanwhile. {@link Errand} asks them again. */
    static final Component TO_STORE = message("waking_store"), TO_RETURN = message("waking_return");
    /** Chunks that came from the disk with something in them, for the first second of their life. */
    private static final Map<LevelChunk, Watch> DROWSY = new IdentityHashMap<>();

    private Awake() {}

    static void register() {
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk) || chunk.getBlockEntitiesPos().isEmpty()) return;
            var watch = new Watch(level, chunk, chunk.getPos().getWorldPosition());
            DROWSY.put(chunk, watch);
            level.addBlockEntityTicker(watch);
        });
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Unload event) -> DROWSY.remove(event.getChunk()));
        MinecraftForge.EVENT_BUS.addListener(Awake::keepOrders);
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> DROWSY.clear());
    }

    /** How AE2 and its addons call what they have put aside. */
    private static final ClassValue<Optional<Method>> ASIDE = new ClassValue<>() {
        @Override protected Optional<Method> computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("getPreviousState");
                return method.getReturnType() == CompoundTag.class && method.trySetAccessible() ? Optional.of(method) : Optional.empty();
            } catch (NoSuchMethodException | LinkageError | RuntimeException none) {
                return Optional.empty();
            }
        }
    };

    /**
     * A crafting CPU does not write down what it has put aside, so a place that is saved before it is awake has lost its orders, and all that
     * was taken from the network for them. That happens to a chunk that is loaded for a glance only: pipes do so when the server starts, and
     * we have to, to put right what a crash has left half done. And it is what a crash leaves behind if somebody has just come there.
     */
    private static void keepOrders(ChunkDataEvent.Save event) {
        if (!(event.getChunk() instanceof LevelChunk chunk)) return;
        for (BlockEntity tile : chunk.getBlockEntities().values()) {
            Method aside = ASIDE.get(tile.getClass()).orElse(null);
            if (aside == null) continue;
            try {
                if (!(aside.invoke(tile) instanceof CompoundTag then)) continue;
                BlockPos pos = tile.getBlockPos();
                for (Tag raw : event.getData().getList("block_entities", Tag.TAG_COMPOUND)) {
                    var now = (CompoundTag) raw;
                    if (now.getInt("x") != pos.getX() || now.getInt("y") != pos.getY() || now.getInt("z") != pos.getZ()) continue;
                    for (String key : then.getAllKeys()) if (!now.contains(key)) now.put(key, then.get(key).copy());
                }
            } catch (ReflectiveOperationException unknown) {
                // Then it is saved the way it wants to be.
            }
        }
    }

    /** Counts how often the block entities of its chunk had their turn, by taking part. */
    private static final class Watch implements TickingBlockEntity {
        private final ServerLevel level;
        private final LevelChunk chunk;
        private final BlockPos pos;
        private int turns;

        private Watch(ServerLevel level, LevelChunk chunk, BlockPos pos) {
            this.level = level;
            this.chunk = chunk;
            this.pos = pos;
        }
        @Override public void tick() { if (runs(level, chunk) && ++turns >= SECOND) DROWSY.remove(chunk); }
        @Override public boolean isRemoved() { return DROWSY.get(chunk) != this; }
        @Override public BlockPos getPos() { return pos; }
        @Override public String getType() { return "appliedworkshops:awake"; }
    }

    /** What LevelChunk wants to see before it lets a block entity have its turn. */
    private static boolean runs(ServerLevel level, LevelChunk chunk) {
        long at = chunk.getPos().toLong();
        return level.shouldTickBlocksAt(at) && chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING) && level.areEntitiesLoaded(at);
    }

    /** Whether that place is meant to be at work, but has yet to get there. Loading what is around it can take a busy server a while. */
    static boolean rising(ServerLevel level, ChunkPos at) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(at.x, at.z);
        return level.shouldTickBlocksAt(at.toLong()) && (chunk == null || !runs(level, chunk));
    }

    static boolean drowsy(LevelChunk chunk) { return DROWSY.containsKey(chunk); }

    /** Whether everything there can be saved as it is. Otherwise it is on its way to that. */
    static boolean settled(ServerLevel level, BoundingBox box) { return ready(level, box, false); }

    /** Whether everything there is at work, too, and whoever lives there is to be seen. They may take longer than the blocks. */
    static boolean running(ServerLevel level, BoundingBox box) { return ready(level, box, true); }

    private static boolean ready(ServerLevel level, BoundingBox box, boolean now) {
        boolean ready = chunks(box).allMatch(at -> {
            LevelChunk chunk = level.getChunkSource().getChunkNow(at.x, at.z);
            return chunk != null && !drowsy(chunk) && (!now || runs(level, chunk));
        });
        if (!ready) keep(level, box);
        return ready;
    }

    /** Whether one can look around there without anything having to be fetched first. To Minecraft a chunk is there as soon as somebody wants it. */
    static boolean there(ServerLevel level, BoundingBox box) {
        return chunks(box).allMatch(at -> level.getChunkSource().getChunkNow(at.x, at.z) != null && level.areEntitiesLoaded(at.toLong()));
    }

    /** For ten seconds from now, even if nobody is anywhere near. */
    static void keep(ServerLevel level, BoundingBox box) {
        chunks(box).forEach(chunk -> level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk));
        level.resetEmptyTime(); // A dimension without players stops after a while.
    }

    /** Those of the box and of what touches it. */
    private static Stream<ChunkPos> chunks(BoundingBox box) {
        BoundingBox near = box.inflatedBy(1);
        return ChunkPos.rangeClosed(new ChunkPos(AreaRules.min(near)), new ChunkPos(AreaRules.max(near)));
    }

    /** Whether a mover has to be asked again. */
    static boolean waits(@Nullable Component answer) { return TO_STORE.equals(answer) || TO_RETURN.equals(answer); }
}
