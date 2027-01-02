package dev.appliedworkshops;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;
import mekanism.common.config.MekanismConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.border.BorderChangeListener;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.world.ForgeChunkManager;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import org.jetbrains.annotations.Nullable;

/** A room never shares its ticking chunks with another room. Each slot and its ports fit in one chunk. */
final class MachineSites extends IOUtilities.Kept {
    static MachineSites read(CompoundTag tag) {
        MachineSites sites = new MachineSites();
        sites.next = tag.getInt("Next");
        for (long chunk : tag.getLongArray("Empty")) sites.empty.add(new ChunkPos(chunk));
        int narrow = tag.getInt("NextPlot"); // So many were given out when they were only half as far apart. The next one is as far from those as from its own kind.
        sites.nextPlot = tag.contains("NextWidePlot") ? tag.getInt("NextWidePlot") : narrow == 0 ? 0 : Mth.square((int) Math.sqrt(narrow - 1) / 2 + 1);
        for (long plot : tag.getLongArray("EmptyPlots")) if (wide(new ChunkPos(plot))) sites.emptyPlots.add(new ChunkPos(plot));
        return sites;
    }

    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    /** In chunks: how far apart installations are, and where the first one is. */
    private static final int PLOT = 8, FIRST = -10;
    private int next, nextPlot;
    private final LinkedHashSet<ChunkPos> empty = new LinkedHashSet<>(), emptyPlots = new LinkedHashSet<>();

    private static MachineSites get(ServerLevel storage) {
        return storage.getDataStorage().computeIfAbsent(MachineSites::read, MachineSites::new, "appliedworkshops_sites");
    }

    static void release(ServerLevel storage, Room room, ChunkPos chunk) {
        if (chunks(room).contains(chunk)) return;
        ticket(storage, room, chunk, false);
        // A damaged or partially occupied chunk is never recycled into another room.
        if (!storage.getChunk(chunk.x, chunk.z).getBlockEntities().isEmpty()) return;
        var sites = get(storage);
        sites.empty.add(chunk);
        sites.setDirty();
    }

    static void register(IEventBus bus) {
        // Tickets follow live cores only. Discard persisted tickets before the server reinstates them;
        // loaded cores reacquire theirs on the first server tick, including after an unclean shutdown.
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> ForgeChunkManager.setForcedChunkLoadingCallback(AppliedWorkshops.ID,
                (level, helper) -> helper.getEntityTickets().keySet().forEach(helper::removeAllTickets))));
        MinecraftForge.EVENT_BUS.addListener((LevelEvent.Load event) -> {
            if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Machine.ROOMS) return;
            level.getWorldBorder().setAbsoluteMaxSize(29_999_984); // What vanilla has, unless a server wants a smaller world.
            level.getWorldBorder().addListener(new Endless(level.getWorldBorder()));
        });
    }

    /**
     * Every dimension gets the border of the overworld, and beyond it nothing works. Players cannot go to the rooms, though,
     * and there is nothing for them to win here, so these have none, however small and wherever that of their world is.
     */
    private record Endless(WorldBorder rooms) implements BorderChangeListener {
        @Override public void onBorderSizeSet(WorldBorder border, double size) { if (size != WorldBorder.MAX_SIZE) rooms.setSize(WorldBorder.MAX_SIZE); }
        @Override public void onBorderSizeLerping(WorldBorder border, double from, double to, long time) { rooms.setSize(WorldBorder.MAX_SIZE); }
        @Override public void onBorderCenterSet(WorldBorder border, double x, double z) { if (x != 0 || z != 0) rooms.setCenter(0, 0); }
        @Override public void onBorderSetWarningTime(WorldBorder border, int time) {}
        @Override public void onBorderSetWarningBlocks(WorldBorder border, int blocks) {}
        @Override public void onBorderSetDamagePerBlock(WorldBorder border, double damage) {}
        @Override public void onBorderSetDamageSafeZOne(WorldBorder border, double size) {}
    }

    @Override public CompoundTag save(CompoundTag tag) {
        tag.putInt("Next", next);
        tag.putLongArray("Empty", empty.stream().mapToLong(ChunkPos::toLong).toArray());
        tag.putInt("NextWidePlot", nextPlot);
        tag.putLongArray("EmptyPlots", emptyPlots.stream().mapToLong(ChunkPos::toLong).toArray());
        return tag;
    }

    static void ticket(ServerLevel storage, Room room, ChunkPos chunk, boolean add) {
        ForgeChunkManager.forceChunk(storage, AppliedWorkshops.ID, room.id, chunk.x, chunk.z, add, true);
    }

    static Set<ChunkPos> chunks(Room room) {
        Set<ChunkPos> chunks = new LinkedHashSet<>();
        for (Workshop group : room.workshops) {
            for (Machine m : group.machines) chunks.addAll(m.chunks());
        }
        return chunks;
    }

    static @Nullable BlockPos allocate(ServerLevel storage, Room room) {
        Set<BlockPos> occupied = new HashSet<>();
        Set<ChunkPos> shared = new LinkedHashSet<>();
        for (Workshop group : room.workshops) {
            for (Machine machine : group.machines) {
                if (machine.area != null) continue; // Installations keep their ground to themselves.
                occupied.add(machine.pos);
                shared.add(new ChunkPos(machine.pos));
            }
        }
        for (ChunkPos chunk : shared) {
            BlockPos pos = find(storage, chunk, occupied);
            if (pos != null) return pos;
        }
        var sites = get(storage);
        while (!sites.empty.isEmpty()) {
            ChunkPos chunk = first(sites.empty);
            sites.setDirty();
            if (storage.getChunk(chunk.x, chunk.z).getBlockEntities().isEmpty()) {
                BlockPos pos = find(storage, chunk, occupied);
                if (pos != null) return pos;
            }
        }
        if (sites.next < 0 || sites.next == Integer.MAX_VALUE) return null;
        ChunkPos at = shell(sites.next++), chunk = new ChunkPos(at.x * 3, at.z * 3);
        sites.setDirty();
        return find(storage, chunk, occupied);
    }

    private static ChunkPos first(Set<ChunkPos> places) {
        var all = places.iterator();
        ChunkPos first = all.next();
        all.remove();
        return first;
    }

    /** Fills a quadrant in square shells rather than jumping across regions. */
    private static ChunkPos shell(int n) {
        int ring = (int) Math.sqrt(n);
        int edge = n - ring * ring;
        return new ChunkPos(Math.min(edge, ring), Math.min(2 * ring - edge, ring));
    }

    /**
     * An installation gets eight by eight chunks of its own in the opposite quadrant, where no straight line leads to a single
     * machine. The largest one fills two by two, with one block to spare for the ports around it, so that a laser does not reach
     * the next one. If the lasers of this server reach further, only every second plot is used, or every third.
     */
    static @Nullable BlockPos allocate(ServerLevel storage, Vec3i size) {
        var sites = get(storage);
        int step = Mth.positiveCeilDiv(Area.MAX_EDGE + (MEKANISM ? Mek.range() : 0), 16 * PLOT);
        while (!sites.emptyPlots.isEmpty() || sites.nextPlot >= 0 && sites.nextPlot < Integer.MAX_VALUE) {
            ChunkPos plot = sites.emptyPlots.isEmpty() ? null : first(sites.emptyPlots);
            if (plot == null) {
                ChunkPos at = shell(sites.nextPlot++);
                plot = new ChunkPos(FIRST - PLOT * at.x, FIRST - PLOT * at.z);
            }
            sites.setDirty();
            if ((FIRST - plot.x) / PLOT % step != 0 || (FIRST - plot.z) / PLOT % step != 0) continue;
            BlockPos corner = plot.getBlockAt(1, 64, 1);
            if (vacant(storage, BoundingBox.fromCorners(corner, corner.offset(size).offset(-1, -1, -1)))) return corner;
        }
        return null;
    }

    /** Older ones are four chunks apart, and stay where they are until they leave. That ground is not used again. */
    private static boolean wide(ChunkPos plot) { return Math.floorMod(plot.x, 4) == Math.floorMod(FIRST, 4); }

    /** The chunks that an installation can grow into. Around the older ones there are no more. */
    static Stream<ChunkPos> ground(BlockPos corner) {
        var at = new ChunkPos(corner);
        return ChunkPos.rangeClosed(new ChunkPos(at.x - 1, at.z - 1), new ChunkPos(at.x + 2, at.z + 2));
    }

    /** Lets the chunks go. Ground where anything is left never gets a new tenant. */
    static void release(ServerLevel storage, Room room, Machine set) {
        for (ChunkPos chunk : set.chunks()) ticket(storage, room, chunk, false);
        if (!wide(new ChunkPos(set.pos)) || !vacant(storage, set.box())) return;
        var sites = get(storage);
        sites.emptyPlots.add(new ChunkPos(set.pos));
        sites.setDirty();
    }

    private static boolean vacant(ServerLevel storage, BoundingBox box) {
        return BlockPos.betweenClosedStream(box.inflatedBy(1)).allMatch(storage::isEmptyBlock);
    }

    private static @Nullable BlockPos find(ServerLevel storage, ChunkPos chunk, Set<BlockPos> occupied) {
        for (int y = storage.getMinBuildHeight() + 2; y < storage.getMaxBuildHeight() - 1; y += 4) {
            slots: for (int i = 0; i < 16; i++) {
                BlockPos pos = new BlockPos(chunk.getMinBlockX() + 2 + 4 * (i % 4), y,
                        chunk.getMinBlockZ() + 2 + 4 * (i / 4));
                if (occupied.contains(pos) || !storage.isEmptyBlock(pos)) continue;
                for (Direction face : Direction.values()) {
                    if (!storage.isEmptyBlock(pos.relative(face))) continue slots;
                }
                return pos;
            }
        }
        return null;
    }

    private static final class Mek {
        static int range() { return MekanismConfig.general.laserRange.get(); }
    }
}
