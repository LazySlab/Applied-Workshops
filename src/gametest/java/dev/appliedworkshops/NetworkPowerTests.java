package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.blockentity.networking.EnergyCellBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import java.util.stream.IntStream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** What AE2 makes runs on the ME network in here, as it would next to a cable. It takes nothing but AE2 to see that. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class NetworkPowerTests {
    private static final AEItemKey SILICON = AEItemKey.of(AEItems.SILICON), PRINT = AEItemKey.of(AEItems.SILICON_PRINT);

    /** The network has so much AE, and nobody brings any more. */
    private static EnergyCellBlockEntity stored(AutoRig rig, double amount) {
        var pos = rig.drive.getBlockPos().south();
        rig.r.level.setBlockAndUpdate(pos, AEBlocks.ENERGY_CELL.block().defaultBlockState());
        var cell = (EnergyCellBlockEntity) rig.r.level.getBlockEntity(pos);
        rig.h.assertTrue(cell.injectAEPower(amount, Actionable.MODULATE) == 0, "The cell is too small");
        return cell;
    }
    private static InscriberBlockEntity press(AutoRig rig, int machine) { return (InscriberBlockEntity) rig.tile(machine); }
    private static void install(AutoRig rig) { rig.upload("ae2:inscriber", tile -> ((InscriberBlockEntity) tile).getInternalInventory().setItemDirect(0, AEItems.SILICON_PRESS.stack())); }

    /** Nobody has connected any FE. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void aPressRunsOnTheNetwork(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var cell = stored(rig, 100_000);
        install(rig);
        rig.feed(0, -1, SILICON, 0);
        double[] before = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SILICON, 8);
            before[0] = cell.getAECurrentPower();
        }).thenWaitUntil(() -> h.assertTrue(rig.count(PRINT) >= 3, "Only " + rig.count(PRINT) + " so far, it has " + press(rig, 0).getAECurrentPower() + " AE")).thenExecute(() -> {
            var shown = CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0);
            h.assertTrue(shown.getLong("lends") > 0 && shown.getInt("power") > 90, "It says " + shown);
            h.assertTrue(rig.r.room.energy == 0 && cell.getAECurrentPower() < before[0] - 1500, "The network has given nothing: " + before[0] + " before, " + cell.getAECurrentPower() + " now");
        }).thenWaitUntil(() -> h.assertTrue(rig.count(PRINT) == 8, rig.count(PRINT) + " of 8")).thenExecute(rig::withdraw).thenSucceed();
    }

    /** With enough FE the network is left alone. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void feComesFirst(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        stored(rig, 100_000);
        rig.power();
        h.onEachTick(rig::power);
        install(rig);
        rig.feed(0, -1, SILICON, 0);
        long[] most = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SILICON, 4);
            h.assertTrue(press(rig, 0).getAECurrentPower() > 1500, "It has only " + press(rig, 0).getAECurrentPower() + " AE"); // The first time it asks for more than the core keeps.
        }).thenIdle(20).thenExecute(() -> h.onEachTick(() -> most[0] = Math.max(most[0], rig.w.machines.getFirst().lent)))
                .thenWaitUntil(() -> h.assertTrue(rig.count(PRINT) == 4, rig.count(PRINT) + " of 4")).thenExecute(() ->
                        h.assertTrue(most[0] == 0, "It has taken " + most[0] + " FE worth of the network's power")).thenSucceed();
    }

    /** Four empty presses want more than there is. They share it, and the lights stay on. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void theNetworkKeepsWhatItNeeds(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var cell = stored(rig, 100_000);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> {
            cell.extractAEPower(cell.getAECurrentPower() - 2500, Actionable.MODULATE, PowerMultiplier.ONE);
            for (int i = 0; i < 4; i++) install(rig);
        }).thenIdle(3).thenExecute(() -> {
            var energy = rig.r.core.network().grid().getEnergyService();
            var given = IntStream.range(0, 4).mapToDouble(i -> press(rig, i).getAECurrentPower()).summaryStatistics();
            double left = energy.extractAEPower(1e6, Actionable.SIMULATE, PowerMultiplier.ONE), idle = energy.getIdlePowerUsage();
            h.assertTrue(energy.isNetworkPowered() && idle > 0 && left >= 15 * idle, "The network uses " + idle + " AE itself, and has only " + left + " left");
            h.assertTrue(given.getMax() - given.getMin() <= 2 && given.getSum() > 1000 && left < 30 * idle, "They have got " + given + ", and " + left + " are left");
        }).thenSucceed();
    }

    /** Whoever closes all sides for power means all of it. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void notThroughClosedSides(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        for (int face = 0; face < 6; face++) rig.w.faces[face] &= ~64;
        install(rig);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            h.assertTrue(press(rig, 0).getAECurrentPower() == 0, "It has " + press(rig, 0).getAECurrentPower() + " AE");
            rig.w.faces[2] |= 64;
        }).thenIdle(5).thenExecute(() -> h.assertTrue(press(rig, 0).getAECurrentPower() > 1500, "Only " + press(rig, 0).getAECurrentPower() + " AE through the open side")).thenSucceed();
    }
}
