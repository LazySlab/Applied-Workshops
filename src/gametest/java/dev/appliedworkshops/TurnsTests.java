package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.ArrayList;
import java.util.stream.Stream;
import mekanism.api.Upgrade;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Several orders want the same machines. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class TurnsTests {
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), RAW_GOLD = AEItemKey.of(Items.RAW_GOLD), DUST = AEItemKey.of(AutoRig.item("mekanism:dust_iron")), GOLD_DUST = AEItemKey.of(AutoRig.item("mekanism:dust_gold"));

    private static AutoRig rig(GameTestHelper h, ItemStack... patterns) {
        var rig = dark(h, patterns);
        h.onEachTick(rig::power);
        return rig;
    }
    /** Without any power. */
    private static AutoRig dark(GameTestHelper h, ItemStack... patterns) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_256K.stack());
        rig.w.resize(1 + patterns.length / 9);
        for (int i = 0; i < patterns.length; i++) rig.w.patterns.set(i, patterns[i]);
        rig.r.core.network().patternsChanged();
        return rig;
    }
    private static TileEntityConfigurableMachine mek(AutoRig rig, String id, int speed) {
        rig.upload(id, tile -> ((TileEntityConfigurableMachine) tile).getComponent().addUpgrades(Upgrade.SPEED, speed));
        return (TileEntityConfigurableMachine) rig.tile(rig.w.machines.size() - 1);
    }

    /** As with a pattern provider: the iron was there first, so the gold waits until all of that is in, and does not hold it up. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aLargeOrderGoesOnToItsEnd(GameTestHelper h) {
        var rig = rig(h, pattern(of(DUST, 4), of(RAW, 3)), pattern(of(GOLD_DUST, 4), of(RAW_GOLD, 3)));
        mek(rig, "mekanism:enrichment_chamber", 8);
        Cpu iron = new Cpu(rig.r.core, DUST, 120, 15, of(RAW, 3)), gold = new Cpu(rig.r.core, GOLD_DUST, 4, 15, of(RAW_GOLD, 3));
        long[] alone = {0, 0}, both = {0, 0};
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(() -> {
            iron.tick();
            if (both[0] > 0) gold.tick();
            h.assertTrue(gold.done == 0 || iron.left == 0, "The gold went in with " + iron.left + " batches of iron still to go");
        })).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) > 0, "Waiting for the first dust")).thenExecute(() -> alone[0] = rig.count(DUST)).thenIdle(600).thenExecute(() -> {
            alone[0] = rig.count(DUST) - alone[0];
            both[0] = h.getTick();
            both[1] = rig.count(DUST);
        }).thenWaitUntil(() -> h.assertTrue(iron.left == 0, iron.left + " batches of iron to go")).thenExecute(() -> {
            long took = h.getTick() - both[0], made = rig.count(DUST) - both[1];
            h.assertTrue(took > 600 && made * 600 >= alone[0] * took * 0.95, alone[0] + " dust in 600 ticks before, and " + made + " in " + took + " with an order waiting");
        }).thenWaitUntil(() -> h.assertTrue(rig.count(GOLD_DUST) == 16, gold.done + " of 4 batches of gold got in, " + rig.count(GOLD_DUST) + " are done")).thenSucceed();
    }

    /** Hundred patterns ask every tick, and none of sixty-four machines has any room. That may take a bit of a tick, not all of it. */
    @GameTest(template = "empty", timeoutTicks = 3000, batch = "cost")
    public static void manyOrdersForManyMachines(GameTestHelper h) { cost(h, false); }
    @GameTest(template = "empty", timeoutTicks = 3000, batch = "cost of a set")
    public static void manyOrdersForALargeSet(GameTestHelper h) { cost(h, true); }

    private static void cost(GameTestHelper h, boolean set) {
        var ores = Stream.of("minecraft:raw_gold", "minecraft:raw_copper", "mekanism:raw_osmium", "mekanism:raw_tin", "mekanism:raw_lead", "mekanism:raw_uranium").map(id -> AEItemKey.of(AutoRig.item(id))).toList();
        var products = BuiltInRegistries.ITEM.stream().skip(1).limit(100).map(AEItemKey::of).toList();
        var orders = new ArrayList<Cpu>();
        var patterns = new ItemStack[100];
        for (int i = 0; i < 100; i++) patterns[i] = pattern(of(products.get(i), 1), of(i == 0 ? RAW : ores.get(i % ores.size()), 3)); // The first one is at work.
        var rig = dark(h, patterns);
        for (int i = 0; i < 100; i++) orders.add(new Cpu(rig.r.core, products.get(i), 1, 0, of(i == 0 ? RAW : ores.get(i % ores.size()), 3)));
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack(2));
        var tiles = new ArrayList<TileEntityConfigurableMachine>();
        if (set) {
            var size = new Vec3i(8, 8, 1);
            var at = rig.ground(size);
            var block = AutoRig.block("mekanism:enrichment_chamber");
            for (int i = 0; i < 64; i++) {
                rig.put(at, i % 8, i / 8, 0, block.defaultBlockState());
                tiles.add((TileEntityConfigurableMachine) rig.r.storage.getBlockEntity(at.offset(i % 8, i / 8, 0)));
                tiles.getLast().applyComponentsFromItemStack(new ItemStack(block));
            }
            rig.install(at, size, BlockPos.ZERO);
        } else for (int i = 0; i < 64; i++) tiles.add(mek(rig, "mekanism:enrichment_chamber", 0));
        for (var tile : tiles) InsideFirstTests.input(tile).setStack(RAW.toStack(64));
        var spent = new ArrayList<Long>();
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(() -> {
            long before = System.nanoTime();
            for (var order : orders) order.tick();
            spent.add((System.nanoTime() - before) / 1000);
        })).thenIdle(1000).thenExecute(() -> {
            var last = spent.subList(600, 1000).stream().sorted().toList();
            long average = last.stream().mapToLong(Long::longValue).sum() / last.size();
            String found = average + " us on average, " + last.get(200) + " in the median tick, " + last.get(390) + " in the tenth worst of 400";
            com.mojang.logging.LogUtils.getLogger().info("Hundred orders for sixty-four machines{}: {}", set ? " in a set" : "", found);
            h.assertTrue(orders.stream().allMatch(order -> order.done == 0), "Somebody took it");
            h.assertTrue(average < 5000 && last.get(390) < 15_000, "Too slow: " + found);
        }).thenSucceed();
    }
}
