package dev.appliedworkshops;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.IntSupplier;
import mekanism.common.registries.MekanismBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.ComposterBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Real machine sets, carried to the rooms dimension and back by nothing but {@link Blueprint}, working at every stop. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class BlueprintTests {
    private static final BlockState AIR = RealSite.AIR, STONE = RealSite.STONE;
    private static int plots = new Random().nextInt(10_000); // The test world is kept, along with what a failed run left there.

    @GameTest(template = "empty", timeoutTicks = 400, skyAccess = true)
    public static void vanillaDetails(GameTestHelper h) {
        var t = new Trip(h, new Vec3i(4, 3, 3));
        t.spills = true; // The torch outside does fall off once its wall is really gone.
        // Outside: two lamps, one beside the set and one behind a block that a repeater powers, and a comparator on the chest.
        t.set(4, 0, 0, Blocks.REDSTONE_LAMP.defaultBlockState());
        t.set(5, 1, 2, Blocks.REDSTONE_LAMP.defaultBlockState());
        t.set(4, 1, 2, STONE);
        t.set(-1, -1, 0, STONE);
        t.set(-1, 0, 0, Blocks.COMPARATOR.defaultBlockState().setValue(ComparatorBlock.FACING, Direction.EAST));
        t.set(0, 0, 0, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) t.home.getBlockEntity(t.at(0, 0, 0))).setItem(3, new ItemStack(Items.DIAMOND, 5));
        t.set(1, 0, 0, Blocks.COMPOSTER.defaultBlockState().setValue(ComposterBlock.LEVEL, 8));
        t.set(2, 0, 0, Blocks.GLOWSTONE.defaultBlockState());
        t.set(3, 0, 0, Blocks.REDSTONE_BLOCK.defaultBlockState());
        for (int[] cell : new int[][] {{0, 0, 2}, {3, 0, 2}, {1, 0, 1}, {0, 1, 1}, {2, 1, 1}, {1, 1, 0}, {1, 1, 2}}) {
            t.set(cell[0], cell[1], cell[2], STONE);
        }
        t.set(2, 1, 2, Blocks.REDSTONE_BLOCK.defaultBlockState());
        t.set(3, 1, 2, Blocks.REPEATER.defaultBlockState().setValue(RepeaterBlock.FACING, Direction.WEST).setValue(RepeaterBlock.POWERED, true));
        // Outside as well: a torch on a wall of the set.
        t.set(1, 1, 3, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.SOUTH));
        var outside = new Object() {
            void check(boolean connected, boolean torch) {
                h.assertTrue(t.home.getBlockState(t.origin.offset(1, 1, 3)).is(Blocks.WALL_TORCH) == torch, "Torch outside: wanted " + torch);
                int signal = ((ComparatorBlockEntity) t.home.getBlockEntity(t.origin.offset(-1, 0, 0))).getOutputSignal();
                h.assertTrue(signal > 0 == connected, "Comparator outside reads " + signal);
                for (int[] lamp : new int[][] {{4, 0, 0}, {5, 1, 2}}) {
                    h.assertTrue(t.home.getBlockState(t.origin.offset(lamp[0], lamp[1], lamp[2])).getValue(RedstoneLampBlock.LIT) == connected,
                            "Lamp outside at " + lamp[0] + " should be " + connected);
                }
            }
        };
        var chest = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, t.home, t.origin, Direction.WEST);
        BlockPos button = t.at(0, 1, 2), compost = t.at(1, 0, 0), lit = t.at(2, 1, 0);
        h.startSequence().thenIdle(20).thenExecute(() -> {
            outside.check(true, true);
            h.assertTrue(chest.getCapability() != null && t.home.getPoiManager().getType(compost).isPresent()
                    && t.home.getBrightness(LightLayer.BLOCK, lit) == 14, "Rig is not what it should be");
            t.refused(3, 1);
        }).thenIdle(20).thenExecute(() -> {
            outside.check(true, true);
            h.assertTrue(t.home.getPoiManager().getType(compost).isPresent(), "A refused move lost the job site");
            // Both kinds of scheduled ticks, still pending while the set travels.
            var pressed = Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR);
            t.home.setBlockAndUpdate(button, pressed);
            ((ButtonBlock) Blocks.STONE_BUTTON).press(pressed, t.home, button, null);
            t.home.setBlockAndUpdate(t.at(1, 1, 1), Blocks.WATER.defaultBlockState());
            t.home.getAuxLightManager(t.origin).setLightAt(t.origin, 9); // Where framed blocks and the like keep theirs.
            var now = Blueprint.capture(t.home, t.origin, t.size);
            h.assertTrue(now.blockTicks.size() == 1 && now.fluidTicks.size() == 1, "Rig has no pending ticks: " + now.blockTicks + now.fluidTicks);
            t.rooms.scheduleTick(t.plot, Blocks.BIRCH_LEAVES, 5); // Of a tree that once stood there.
            t.arrives();
            h.assertTrue(t.home.getAuxLightManager(t.origin).getLightAt(t.origin) == 0
                    && t.rooms.getAuxLightManager(t.plot).getLightAt(t.plot) == 9, "Extra light did not move");
            h.assertTrue(chest.getCapability() == null, "Pipes still see the chest that left");
            h.assertTrue(t.home.getPoiManager().getType(compost).isEmpty() && t.rooms.getPoiManager().getType(t.at(1, 0, 0)).isPresent(),
                    "Job site did not move");
            int floor = t.origin.getY(), top = t.plot.getY() + 1;
            h.assertTrue(t.home.getHeight(Heightmap.Types.WORLD_SURFACE, compost.getX(), compost.getZ()) == floor
                    && t.rooms.getHeight(Heightmap.Types.WORLD_SURFACE, t.at(2, 0, 0).getX(), t.at(2, 0, 0).getZ()) == top, "Heightmap is stale");
            h.assertTrue(t.rooms.getBlockState(t.at(0, 1, 2)).getValue(ButtonBlock.POWERED), "Button let go too early");
        }).thenIdle(30).thenExecute(() -> {
            outside.check(false, false);
            h.assertTrue(!t.rooms.getBlockState(t.at(0, 1, 2)).getValue(ButtonBlock.POWERED), "Button never let go");
            h.assertTrue(t.rooms.getBlockState(t.at(1, 1, 1)).getFluidState().isSource(), "Water basin leaked");
            h.assertTrue(t.rooms.getBrightness(LightLayer.BLOCK, t.at(2, 1, 0)) == 14
                    && t.home.getBrightness(LightLayer.BLOCK, lit) < 10, "Light did not follow");
            t.arrives();
            h.assertTrue(chest.getCapability() != null && chest.getCapability().getStackInSlot(3).getCount() == 5, "Pipes miss the chest");
        }).thenIdle(20).thenExecute(() -> {
            outside.check(true, false);
            h.assertTrue(t.home.getBrightness(LightLayer.BLOCK, lit) == 14, "Light did not come back");
        }).thenSucceed();
    }

    /** Wheat that only lives by a lamp of its own set. Light follows a few ticks later, which must not fail the move. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void wheatInACellar(GameTestHelper h) {
        var t = new Trip(h, new Vec3i(2, 2, 1));
        for (BlockPos wall : BlockPos.betweenClosed(-1, 0, -1, 2, 2, 1)) {
            boolean inside = wall.getX() % 3 != -1 && wall.getX() != 2 && wall.getY() != 2 && wall.getZ() == 0;
            if (!inside) t.set(wall.getX(), wall.getY(), wall.getZ(), STONE);
        }
        BlockState farmland = Blocks.FARMLAND.defaultBlockState(), wheat = Blocks.WHEAT.defaultBlockState();
        t.set(1, 0, 0, STONE);
        t.set(1, 1, 0, Blocks.GLOWSTONE.defaultBlockState());
        t.set(0, 0, 0, farmland);
        Runnable grows = () -> {
            BlockPos pos = t.at(0, 1, 0);
            h.assertTrue(t.level().getBlockState(pos).is(Blocks.WHEAT), "Wheat popped off");
            t.level().neighborShapeChanged(Direction.DOWN, farmland, pos, pos.below(), Block.UPDATE_ALL, 1); // Now it has to ask itself.
            h.assertTrue(t.level().getBlockState(pos).is(Blocks.WHEAT), "Wheat cannot live here");
        };
        h.startSequence().thenIdle(20).thenExecute(() -> {
            h.assertTrue(t.home.getBrightness(LightLayer.SKY, t.at(0, 1, 0)) == 0, "Cellar is not dark");
            t.set(0, 1, 0, wheat);
            grows.run();
            t.arrives();
        }).thenIdle(20).thenExecute(() -> {
            grows.run();
            h.assertTrue(t.home.getBrightness(LightLayer.BLOCK, t.origin.above()) == 0, "Lamp still shines at home");
            t.arrives();
        }).thenIdle(20).thenExecute(grows).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void productiveBees(GameTestHelper h) {
        var t = new Trip(h, RealSite.HIVE);
        t.home.setDayTime(1000); // At night the bees stay inside.
        t.travel(t.hive()).thenExecute(() -> {
            var hive = Blueprint.capture(t.home, t.origin, t.size).tiles.get(new BlockPos(0, 1, 1));
            h.assertTrue(hive.toString().contains("productivelib:upgrade_simulator") && hive.getList("bees", Tag.TAG_COMPOUND).size() == 4,
                    "Upgrade or bees lost: " + hive);
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void industrialForegoing(GameTestHelper h) {
        var t = new Trip(h, RealSite.BEDS);
        t.travel(t.beds()).thenWaitUntil(() -> h.assertTrue(t.count(1, 0, 0, Items.NETHER_WART) > 0, "Waiting for nether wart")).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void immersiveEngineering(GameTestHelper h) {
        var t = new Trip(h, RealSite.CRUSHER);
        int ingots = 12;
        var work = t.crusher(ingots, true);
        t.travel(work).thenWaitUntil(() -> h.assertTrue(work.made().getAsInt() == ingots, "Crushed " + work.made().getAsInt() + " of " + ingots))
                .thenIdle(100).thenExecute(() -> h.assertTrue(work.made().getAsInt() == ingots, "Crusher made dust out of nothing")).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void mekanismSps(GameTestHelper h) {
        var t = new Trip(h, RealSite.SPS);
        t.sps();
        long[] given = {0};
        t.travel(t.feedSps(given)).thenExecute(() -> h.assertTrue(given[0] > 4000, "SPS was hardly fed: " + given[0])).thenSucceed();
    }

    /** Taken away in the middle of a recipe every time. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void modernIndustrialization(GameTestHelper h) {
        var t = new Trip(h, RealSite.FURNACE);
        var work = t.blastFurnace();
        t.travel(work).thenIdle(400).thenExecute(() -> h.assertTrue(work.made().getAsInt() == 4,
                "Four dusts made " + work.made().getAsInt() + " ingots")).thenSucceed();
    }

    /**
     * No limits, only numbers for the log: how long a move takes, and how long until it is on disk. What is on disk then
     * has to be exactly one set, because the server may lose power right after.
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "blueprint_times")
    public static void timesAndSavedChunks(GameTestHelper h) {
        BlockPos sky = h.absolutePos(new BlockPos(0, 40, 0));
        var structure = new Trip(h, sky, RealSite.SPS);
        structure.sps();
        var chests = new Trip(h, sky.above(10), new Vec3i(7, 7, 7));
        var tank = new Trip(h, sky.above(20), new Vec3i(18, 18, 18));
        var solid = new Trip(h, sky.above(40), new Vec3i(18, 18, 18));
        for (var t : List.of(chests, tank, solid)) {
            for (BlockPos at : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(t.size.offset(-1, -1, -1)))) {
                boolean shell = at.getX() % 17 == 0 || at.getY() % 17 == 0 || at.getZ() % 17 == 0;
                if (t == tank && !shell) continue;
                t.set(at.getX(), at.getY(), at.getZ(), t == tank ? MekanismBlocks.DYNAMIC_TANK.defaultState() : Blocks.CHEST.defaultBlockState());
                if (t != tank) ((ChestBlockEntity) t.home.getBlockEntity(t.at(at.getX(), at.getY(), at.getZ()))).setItem(0, new ItemStack(Items.IRON_INGOT, 64));
            }
        }
        h.startSequence().thenWaitUntil(() -> h.assertTrue(structure.spsData().isFormed(), "SPS not formed")).thenIdle(20).thenExecute(() -> {
            structure.race("SPS 7x7x7");
            chests.race("Chests 7x7x7");
            tank.race("Dynamic tank 18x18x18");
            solid.race("Chests 18x18x18");
        }).thenSucceed();
    }

    /** One set, where it belongs, where it goes, and everything that has to hold for each move. */
    private static final class Trip extends RealSite {
        final BlockPos plot;
        boolean away, spills;

        Trip(GameTestHelper h, Vec3i size) {
            this(h, h.absolutePos(new BlockPos(2, 2, 2)), size);
            floor();
        }

        Trip(GameTestHelper h, BlockPos origin, Vec3i size) {
            super(h, h.getLevel(), origin, size, FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "mover")));
            // Out of reach of real rooms, and across a chunk corner on purpose.
            plot = new BlockPos(-20_000 - 256 * plots++ + 15, 100, -20_000 + 15);
            var ticket = new Room(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            ChunkPos.rangeClosed(new ChunkPos(plot), new ChunkPos(plot.offset(size))).forEach(chunk -> {
                MachineSites.ticket(rooms, ticket, chunk, true);
                Tidy.afterwards(() -> MachineSites.ticket(rooms, ticket, chunk, false));
            });
        }

        @Override ServerLevel level() { return away ? rooms : home; }
        @Override BlockPos corner() { return away ? plot : origin; }

        /** Something new has to come out at home, at home after refused moves, in the rooms dimension, and at home again. */
        GameTestSequence travel(Work work) {
            IntSupplier made = work.made();
            int[] before = {0};
            Runnable more = () -> h.assertTrue(made.getAsInt() > before[0], "Nothing new since " + before[0] + (away ? " away" : " at home"));
            h.onEachTick(work.feed());
            return h.startSequence().thenWaitUntil(more).thenExecute(() -> {
                before[0] = made.getAsInt();
                refused(work.freeX(), work.freeZ());
            }).thenWaitUntil(more).thenExecute(() -> {
                before[0] = made.getAsInt();
                var start = Blueprint.capture(home, origin, size);
                arrives();
                arrives();
                same(start, Blueprint.capture(home, origin, size), "There and back again");
                pieces();
                arrives();
            }).thenWaitUntil(more).thenExecute(() -> {
                before[0] = made.getAsInt();
                arrives();
            }).thenWaitUntil(more);
        }

        void arrives() {
            Component error = move();
            h.assertTrue(error == null, "Move refused: " + error);
        }

        /** What sorting out a crash needs: a set that was only a file for a while, put down and cleared one chunk at a time. */
        void pieces() {
            var alive = Blueprint.capture(home, origin, size);
            h.assertTrue(alive.lift(home, origin) == null, "Lift refused");
            var set = reload(alive);
            var chunks = ChunkPos.rangeClosed(new ChunkPos(plot), new ChunkPos(plot.offset(size).offset(-1, -1, -1))).toList();
            h.assertTrue(chunks.size() > 1, "One chunk is no test");
            for (ChunkPos chunk : chunks) {
                h.assertTrue(set.place(rooms, plot, chunk::equals) == null && set.stands(rooms, plot, chunk::equals), "Part not placed: " + chunk);
            }
            same(set, Blueprint.capture(rooms, plot, size), "Placed in pieces");
            for (ChunkPos chunk : chunks) {
                h.assertTrue(set.stands(rooms, plot, chunk::equals), "Clearing took more than its chunk");
                set.clear(rooms, plot, chunk::equals);
            }
            gone(rooms, plot);
            h.assertTrue(set.place(home, origin) == null, "Could not go home");
            same(set, Blueprint.capture(home, origin, size), "After the pieces");
        }

        private Blueprint reload(Blueprint set) {
            var bytes = new ByteArrayOutputStream();
            try {
                NbtIo.writeCompressed(set.save(), bytes);
                var tag = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap());
                var read = Blueprint.load(tag, home.registryAccess());
                same(set, read, "Out of a file");
                h.assertTrue(read.size.equals(size) && read.save().equals(tag), "Saved differently the second time");
                tag.getList("Palette", Tag.TAG_COMPOUND).getCompound(0).putString("Name", "removed_mod:machine");
                try {
                    Blueprint.load(tag, home.registryAccess());
                } catch (IllegalStateException expected) {
                    return read;
                }
                throw new GameTestAssertException("A block that no longer exists was read as something else");
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        /** All ways to fail: something is in the way, a mod interferes halfway, or a block of the set needs one that stays. */
        void refused(int freeX, int freeZ) {
            var corner = size.offset(-1, -1, -1);
            rooms.setBlockAndUpdate(plot.offset(corner), STONE);
            refused("in_the_way");
            rooms.setBlockAndUpdate(plot.offset(corner), AIR);

            // Someone answers the arrival of the first block entity by turning another block into dirt.
            var set = Blueprint.capture(home, origin, size);
            int[] calls = {0};
            BlockPos first = set.tiles.keySet().iterator().next();
            BlockPos other = BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(corner)).map(BlockPos::immutable)
                    .filter(at -> !at.equals(first) && !home.isEmptyBlock(origin.offset(at))).findFirst().orElseThrow();
            ICapabilityInvalidationListener meddler = () -> {
                if (calls[0]++ == 0) scribble(plot.offset(other), Blocks.DIRT.defaultBlockState());
                return false;
            };
            rooms.registerCapabilityListener(plot.offset(first), meddler);
            refused("not_moved");
            h.assertTrue(calls[0] == 1, "Nobody interfered");

            BlockPos torch = origin.offset(freeX, 0, freeZ);
            h.assertTrue(home.isEmptyBlock(torch), "No room for the torch");
            home.setBlockAndUpdate(torch, Blocks.TORCH.defaultBlockState());
            refused("leans");
            home.setBlockAndUpdate(torch, AIR);
        }

        private void scribble(BlockPos pos, BlockState state) {
            var chunk = rooms.getChunkAt(pos);
            chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state);
        }

        private void refused(String why) {
            Component error = move();
            h.assertTrue(error != null && error.getContents() instanceof TranslatableContents text
                    && text.getKey().equals("message.appliedworkshops." + why), "Wanted a refusal because of " + why + ", got " + error);
        }

        /** Every promise a move makes, checked down to the last tag. */
        @Nullable Component move() {
            ServerLevel from = level(), to = away ? home : rooms;
            BlockPos src = away ? plot : origin, dst = away ? origin : plot;
            var target = Blueprint.capture(to, dst, size);
            var set = Blueprint.capture(from, src, size);
            Component error = set.lift(from, src);
            if (error == null) {
                gone(from, src);
                error = set.place(to, dst);
                if (error == null) {
                    set.announce(from, src, false);
                    set.announce(to, dst, true);
                    gone(from, src);
                    same(set, Blueprint.capture(to, dst, size), "After arriving");
                    away = !away;
                } else {
                    Component lost = set.place(from, src);
                    h.assertTrue(lost == null, "Could not go back: " + lost);
                }
            }
            if (error != null) {
                same(target, Blueprint.capture(to, dst, size), "Target after a refused move");
                same(set, Blueprint.capture(from, src, size), "Origin after a refused move");
            }
            if (!spills) {
                dry(home, origin);
                dry(rooms, plot);
            }
            return error;
        }

        /** Five times there and back, saving both ends after each move. */
        void race(String name) {
            var looks = new StringBuilder();
            for (int round = 0; round < 5; round++) {
                long start = System.nanoTime();
                h.assertTrue(AreaRules.check(home, new Selection(home.dimension(), box(), origin), player).bays() > 0, "No answer");
                looks.append(String.format(" %.1f", (System.nanoTime() - start) / 1e6));
            }
            LogUtils.getLogger().info("BLUEPRINT TIMES {}, ms for AreaRules.check:{}", name, looks);
            var steps = new double[10][];
            for (int round = 0; round < steps.length; round++) {
                ServerLevel from = level(), to = away ? home : rooms;
                BlockPos src = away ? plot : origin, dst = away ? origin : plot;
                long[] at = new long[7];
                at[0] = System.nanoTime();
                var set = Blueprint.capture(from, src, size);
                at[1] = System.nanoTime();
                Component error = set.lift(from, src);
                at[2] = System.nanoTime();
                if (error == null) error = set.place(to, dst);
                at[3] = System.nanoTime();
                h.assertTrue(error == null, name + " refused: " + error);
                set.announce(from, src, false);
                set.announce(to, dst, true);
                at[4] = System.nanoTime();
                away = !away;
                try {
                    var save = ChunkMap.class.getDeclaredMethod("save", ChunkAccess.class);
                    save.setAccessible(true);
                    for (var level : List.of(home, rooms)) {
                        for (ChunkPos chunk : chunks(level)) {
                            h.assertTrue((boolean) save.invoke(level.getChunkSource().chunkMap, level.getChunk(chunk.x, chunk.z)), "Nothing to save in " + chunk);
                        }
                    }
                    at[5] = System.nanoTime();
                    home.getChunkSource().chunkMap.flushWorker();
                    rooms.getChunkSource().chunkMap.flushWorker();
                    at[6] = System.nanoTime();
                    saved(to, dst, set, true);
                    saved(from, src, set, false);
                } catch (ReflectiveOperationException | IOException ex) {
                    throw new IllegalStateException(ex);
                }
                steps[round] = new double[6];
                for (int i = 0; i < 6; i++) steps[round][i] = (at[i + 1] - at[i]) / 1e6;
            }
            var log = new StringBuilder(name + ", " + chunks(home).size() + "+" + chunks(rooms).size()
                    + " chunks, ms for capture, lift, place, announce | save, flush:");
            for (double[] step : steps) {
                log.append(String.format("%n  %.1f %.1f %.1f %.1f = %.1f | %.1f %.1f = %.1f", step[0], step[1], step[2], step[3],
                        step[0] + step[1] + step[2] + step[3], step[4], step[5], step[4] + step[5]));
            }
            LogUtils.getLogger().info("BLUEPRINT TIMES {}", log);
        }

        private List<ChunkPos> chunks(ServerLevel level) {
            BlockPos min = level == home ? origin : plot;
            return ChunkPos.rangeClosed(new ChunkPos(min), new ChunkPos(min.offset(size).offset(-1, -1, -1))).toList();
        }

        /** Reads a copy of the region file, the way it would be found after a power cut. */
        private void saved(ServerLevel level, BlockPos min, Blueprint set, boolean there) throws IOException {
            var codec = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES, AIR);
            var folder = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
            var copies = Files.createTempDirectory("aw-region");
            int cells = 0;
            var tiles = new HashMap<BlockPos, CompoundTag>();
            for (ChunkPos at : chunks(level)) {
                var copy = copies.resolve("r." + at.getRegionX() + "." + at.getRegionZ() + ".mca");
                Files.copy(folder.resolve(copy.getFileName()), copy, StandardCopyOption.REPLACE_EXISTING);
                CompoundTag chunk;
                try (var file = new RegionFile(new RegionStorageInfo("copy", level.dimension(), "chunk"), copy, copies, false);
                        var in = file.getChunkDataInputStream(at)) {
                    chunk = NbtIo.read(in);
                } finally {
                    Files.delete(copy);
                }
                for (Tag entry : chunk.getList("block_entities", Tag.TAG_COMPOUND)) {
                    var tag = (CompoundTag) entry;
                    var pos = new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")).subtract(min);
                    for (String key : List.of("x", "y", "z", "keepPacked")) tag.remove(key);
                    if (new AABB(Vec3.ZERO, Vec3.atLowerCornerOf(size)).contains(Vec3.atCenterOf(pos))) tiles.put(pos, tag);
                }
                for (Tag entry : chunk.getList("sections", Tag.TAG_COMPOUND)) {
                    var section = (CompoundTag) entry;
                    var states = codec.parse(NbtOps.INSTANCE, section.getCompound("block_states")).getOrThrow();
                    var corner = new BlockPos(at.getMinBlockX(), section.getByte("Y") * 16, at.getMinBlockZ());
                    for (BlockPos pos : BlockPos.betweenClosed(corner, corner.offset(15, 15, 15))) {
                        BlockPos cell = pos.subtract(min);
                        if (cell.getX() < 0 || cell.getY() < 0 || cell.getZ() < 0
                                || cell.getX() >= size.getX() || cell.getY() >= size.getY() || cell.getZ() >= size.getZ()) continue;
                        var want = there ? set.states[cell.getX() + size.getX() * (cell.getY() + size.getY() * cell.getZ())] : AIR;
                        var got = states.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                        h.assertTrue(got == want, "On disk " + cell + " is " + got + " instead of " + want);
                        cells++;
                    }
                }
            }
            Files.delete(copies);
            h.assertTrue(cells == set.states.length, "Only " + cells + " blocks on disk");
            h.assertTrue(tiles.equals(there ? set.tiles : Map.of()), "Block entities on disk differ, " + tiles.size() + " found");
        }
    }
}
