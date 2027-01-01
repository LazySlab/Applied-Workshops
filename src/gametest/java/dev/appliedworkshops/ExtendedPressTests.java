package dev.appliedworkshops;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import com.glodblock.github.extendedae.common.tileentities.TileExInscriber;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ExtendedPressTests {
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void extendedInscriberKeepsInstalledPress(GameTestHelper h) {
        run(h, false);
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void extendedInscriberReturnsCpuSuppliedPress(GameTestHelper h) {
        run(h, true);
    }

    private static void run(GameTestHelper h, boolean loan) {
        var press = new GenericStack(AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.stack()), 1);
        var gold = new GenericStack(AEItemKey.of(Items.GOLD_INGOT), 1);
        var print = new GenericStack(AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.stack()), 1);
        var rig = new Rig(h, "expatternprovider:ex_inscriber", loan ? List.of(press, gold) : List.of(gold),
                List.of(print), AEItems.ITEM_CELL_1K.stack());
        TileExInscriber source = (TileExInscriber) h.getBlockEntity(Rig.CORE.above());
        rig.w.faces[1] |= 1 | 2;
        if (loan) {
            // Only separate-side mode allows automation to recover a reusable press from the top.
            source.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
            rig.w.faces[4] |= 1 | 2;
        } else {
            source.getIndexInventory(0).setItemDirect(0, AEItems.LOGIC_PROCESSOR_PRESS.stack());
        }
        source.setChanged();
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> {
            rig.power();
            var machine = (TileExInscriber) order.machine();
            boolean active = false;
            for (int i = 0; i < TileExInscriber.MAX_THREAD; i++) {
                var lane = machine.getIndexInventory(i);
                active |= machine.getProcessingTime(i) > 0 && lane.getStackInSlot(2).is(Items.GOLD_INGOT)
                        && ItemStack.matches(lane.getStackInSlot(0), AEItems.LOGIC_PROCESSOR_PRESS.stack());
            }
            h.assertTrue(active && order.cpu.isBusy() && rig.count(press.what()) == 0,
                    "No lane processing gold with its press; ME press=" + rig.count(press.what())
                            + ", ME gold=" + rig.count(gold.what()) + ", FE=" + rig.supplied + ", pending=" + rig.w.pending());
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(!order.cpu.isBusy() && rig.count(print.what()) == 1 && rig.count(press.what()) == (loan ? 1 : 0),
                    "Waiting for CPU delivery; ME print=" + rig.count(print.what()) + ", press=" + rig.count(press.what()));
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(rig.count(print.what()) == 1 && rig.count(press.what()) == (loan ? 1 : 0)
                    && rig.count(gold.what()) == 0, "Incorrect final ME contents");
            h.assertTrue(rig.supplied > rig.core.room().energy && rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(),
                    "No FE transferred or materials stuck in routing buffers");
            checkMachine(h, (TileExInscriber) order.machine(), loan);
            var pos = rig.w.machines.get(0).pos;
            var error = MachineMover.withdraw(rig.core, rig.w, rig.w.machines.get(0), rig.owner);
            h.assertTrue(error == null && rig.w.machines.isEmpty() && Machine.level(h.getLevel()).isEmptyBlock(pos),
                    "Withdrawal failed or left a machine copy: " + error);
            checkMachine(h, (TileExInscriber) h.getBlockEntity(Rig.CORE.above()), loan);
        }).thenSucceed();
    }

    private static void checkMachine(GameTestHelper h, TileExInscriber machine, boolean loan) {
        h.assertTrue(machine.isSeparateSides() == loan, "Separate-side mode changed during relocation");
        for (int i = 0; i < TileExInscriber.MAX_THREAD; i++) {
            var lane = machine.getIndexInventory(i);
            for (int slot = 0; slot < lane.size(); slot++) {
                var expected = !loan && i == 0 && slot == 0 ? AEItems.LOGIC_PROCESSOR_PRESS.stack() : ItemStack.EMPTY;
                h.assertTrue(ItemStack.matches(expected, lane.getStackInSlot(slot)),
                        "Wrong contents in lane " + i + ", slot " + slot + ": " + lane.getStackInSlot(slot));
            }
        }
    }
}
