package dev.appliedworkshops;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.crafting.PatternProviderBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One disposable GameTest server per mode/size. No CPU orders, buses or ME storage:
 * identical direct loads and retained output isolate running machines and online provider overhead. */
@GameTestHolder("aw_bench")
@PrefixGameTestTemplate(false)
public final class BenchmarkTests {
    private static final int SAMPLES = 400;
    private static final int BATCH = 8;
    private static final BlockPos CORE = new BlockPos(5, 2, 5);

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void furnaceTicks(GameTestHelper test) {
        String mode = System.getProperty("aw.bench.mode");
        int size = Integer.getInteger("aw.bench.size", 16);
        test.assertTrue("room".equals(mode) || "external".equals(mode), "Expected aw.bench.mode=room or external");
        test.assertTrue(size == 16 || size == 64 || size == 256 || size == 1024, "Invalid aw.bench.size");
        var rig = new Rig(test, mode, size);
        var sequence = test.startSequence().thenIdle(3);
        for (int i = 0; i < size / BATCH; i++) sequence.thenExecuteAfter(1, rig::installBatch);
        sequence.thenWaitUntil(rig::checkNetwork).thenIdle(120).thenExecute(() -> rig.checkFurnaces(false, 0));
        rig.measure(sequence, "idle");
        sequence.thenExecute(() -> rig.checkFurnaces(false, 0)).thenExecute(rig::load)
                .thenIdle(40).thenExecute(() -> rig.checkFurnaces(true, 0));
        rig.measure(sequence, "smelting");
        sequence.thenExecute(() -> rig.checkFurnaces(true, 2)).thenExecute(rig::report).thenSucceed();
    }

    private static final class Rig {
        final GameTestHelper test;
        final String mode;
        final int size;
        final ServerLevel home;
        final ServerLevel level;
        final List<BlockPos> furnaces = new ArrayList<>();
        final List<PatternProviderBlockEntity> providers = new ArrayList<>();
        final List<String> results = new ArrayList<>();
        final Workshop workshop = new Workshop("Smelting");
        final FakePlayer owner;
        final CoreBlockEntity core;
        final ItemStack pattern = PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(AEItemKey.of(Items.COBBLESTONE), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.STONE), 1)));

        Rig(GameTestHelper test, String mode, int size) {
            this.test = test;
            this.mode = mode;
            this.size = size;
            home = test.getLevel();
            if (mode.equals("room")) {
                level = Machine.level(home);
                test.assertTrue(level != home, "Room dimension missing");
                owner = new FakePlayer(home, new GameProfile(UUID.randomUUID(), "BenchOwner"));
                owner.setPos(test.absolutePos(CORE.south()).getCenter());
                test.setBlock(CORE, AppliedWorkshops.CORE.get());
                core = test.getBlockEntity(CORE);
                var room = Room.create(home, core.getBlockPos(), owner.getUUID());
                core.bind(room);
                room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack((size + 63) / 64));
                room.workshops.add(workshop);
                workshop.resize(1);
                workshop.patterns.set(0, pattern.copy());
                core.changed();
                test.setBlock(CORE.east(), AEBlocks.CREATIVE_ENERGY_CELL.block());
            } else {
                level = home;
                owner = null;
                core = null;
            }
        }

        void installBatch() {
            if (core != null) {
                for (int i = 0; i < BATCH; i++) {
                    test.setBlock(CORE.above(), Blocks.FURNACE);
                    var error = MachineMover.upload(core, workshop, owner);
                    test.assertTrue(error == null && test.getBlockState(CORE.above()).isAir(), "Upload failed: " + error);
                    furnaces.add(workshop.machines.getLast().pos);
                }
                return;
            }
            // Eight channels per independent ad-hoc grid. Stack separated rows above the
            // template in its already ticking chunk, so no remote overworld ticket is needed.
            int row = furnaces.size() / BATCH;
            var anchor = test.absolutePos(CORE);
            var chunk = new ChunkPos(anchor);
            var power = new BlockPos(chunk.getMinBlockX() + 1, anchor.getY() + 12 + 3 * (row / 8),
                    chunk.getMinBlockZ() + 2 * (row % 8));
            home.setBlockAndUpdate(power, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            for (int i = 1; i <= BATCH; i++) {
                var pos = power.east(i);
                home.setBlockAndUpdate(pos.below(), Blocks.FURNACE.defaultBlockState());
                home.setBlockAndUpdate(pos, AEBlocks.PATTERN_PROVIDER.block().defaultBlockState());
                var provider = (PatternProviderBlockEntity) home.getBlockEntity(pos);
                provider.getLogic().getPatternInv().setItemDirect(0, pattern.copy());
                providers.add(provider);
                furnaces.add(pos.below());
            }
        }

        void checkNetwork() {
            test.assertTrue(furnaces.size() == size, "Incomplete furnace array");
            if (core != null) {
                test.assertTrue(workshop.machines.size() == size && workshop.online && core.network().grid() != null
                        && core.network().getAvailablePatterns().size() == 1, "Room provider offline");
            } else {
                test.assertTrue(providers.size() == size, "Incomplete provider array");
                for (var provider : providers) {
                    test.assertTrue(!provider.isRemoved() && provider.getMainNode().isActive()
                            && provider.getLogic().getAvailablePatterns().size() == 1, "External provider offline");
                }
            }
        }

        FurnaceBlockEntity furnace(BlockPos pos) {
            test.assertTrue(level.isLoaded(pos) && level.getBlockEntity(pos) instanceof FurnaceBlockEntity,
                    "Missing or unloaded furnace at " + pos);
            return (FurnaceBlockEntity) level.getBlockEntity(pos);
        }

        void load() {
            for (var pos : furnaces) {
                var furnace = furnace(pos);
                furnace.setItem(0, new ItemStack(Items.COBBLESTONE, 8));
                furnace.setItem(1, new ItemStack(Items.COAL));
            }
        }

        void checkFurnaces(boolean running, int made) {
            checkNetwork();
            test.assertTrue(furnaces.stream().distinct().count() == size, "Duplicate machine position");
            for (var pos : furnaces) {
                var furnace = furnace(pos);
                var input = furnace.getItem(0);
                var output = furnace.getItem(2);
                test.assertTrue(furnace.getBlockState().getValue(BlockStateProperties.LIT) == running
                        && furnace.getItem(1).isEmpty()
                        && (running ? input.is(Items.COBBLESTONE) && input.getCount() == 8 - made : input.isEmpty())
                        && (made == 0 ? output.isEmpty() : output.is(Items.STONE) && output.getCount() == made),
                        "Unexpected furnace load at " + pos + ": " + input + " -> " + output);
            }
        }

        void measure(GameTestSequence sequence, String phase) {
            var server = home.getServer();
            long[] samples = new long[SAMPLES];
            // The server writes tickCount % 100 after tickChildren. Read only completed ticks,
            // excluding the 20 TPS sleep and the boundary tick containing validation scans.
            sequence.thenIdle(2);
            int[] previous = new int[1];
            for (int i = 0; i < SAMPLES; i++) {
                int index = i;
                sequence.thenExecuteAfter(1, () -> {
                    int tick = server.getTickCount() - 1;
                    long[] times = server.getTickTimesNanos();
                    samples[index] = times[tick % times.length];
                    test.assertTrue(samples[index] > 0 && (index == 0 || tick == previous[0] + 1), "Invalid tick sample");
                    previous[0] = tick;
                });
            }
            sequence.thenExecute(() -> {
                Arrays.sort(samples);
                results.add(String.format(Locale.ROOT,
                        "AW_BENCH mode=%s size=%d phase=%s samples=%d median_ms=%.6f p95_ms=%.6f mean_ms=%.6f",
                        mode, size, phase, SAMPLES, (samples[SAMPLES / 2 - 1] + samples[SAMPLES / 2]) / 2e6,
                        samples[(int) Math.ceil(SAMPLES * .95) - 1] / 1e6, Arrays.stream(samples).average().orElseThrow() / 1e6));
            });
        }

        void report() {
            for (String result : results) LogUtils.getLogger().info(result);
            LogUtils.getLogger().info("AW_BENCH verified mode={} size={} online_providers={} lit={} coal_consumed={} stone={} cpu_orders=0",
                    mode, size, core == null ? providers.size() : workshop.onlineRows, size, size, size * 2);
        }
    }
}
