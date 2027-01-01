package dev.appliedworkshops;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEItems;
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
public final class PressOrderTests {
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void inscriberKeepsLogicPressAcrossCpuOrder(GameTestHelper h) {
        var rig = new Rig(h, "ae2:inscriber", List.of(new GenericStack(AEItemKey.of(Items.GOLD_INGOT), 1)),
                List.of(new GenericStack(AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.stack()), 1)),
                AEItems.ITEM_CELL_1K.stack());
        // A manually installed tool is not a loan, even if the top allows extraction.
        rig.w.faces[4] |= 3;
        rig.w.faces[1] |= 1 | 2;
        InscriberBlockEntity source = (InscriberBlockEntity) h.getBlockEntity(Rig.CORE.above());
        source.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
        source.getInternalInventory().setItemDirect(0, AEItems.LOGIC_PROCESSOR_PRESS.stack());
        source.setChanged();
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> {
            rig.power();
            var press = (InscriberBlockEntity) order.machine();
            checkPress(rig, press);
            h.assertTrue(order.cpu.isBusy() && press.getProcessingTime() > 0
                    && press.getInternalInventory().getStackInSlot(2).is(Items.GOLD_INGOT),
                    "No inscribing progress; FE supplied=" + rig.supplied + ", AE=" + press.getAECurrentPower()
                            + ", middle=" + press.getInternalInventory().getStackInSlot(2));
        }).thenWaitUntil(() -> {
            rig.power();
            order.returned();
        }).thenIdle(20).thenExecute(() -> {
            order.returned();
            var press = (InscriberBlockEntity) order.machine();
            checkPress(rig, press);
            var inventory = press.getInternalInventory();
            for (int slot = 1; slot < inventory.size(); slot++) {
                h.assertTrue(inventory.getStackInSlot(slot).isEmpty(), "Unexpected inscriber leftovers in slot " + slot);
            }
            rig.finish();
            checkPress(rig, (InscriberBlockEntity) h.getBlockEntity(Rig.CORE.above()));
        }).thenSucceed();
    }

    private static void checkPress(Rig rig, InscriberBlockEntity press) {
        var template = AEItems.LOGIC_PROCESSOR_PRESS.stack();
        rig.h.assertTrue(ItemStack.matches(template, press.getInternalInventory().getStackInSlot(0))
                && rig.count(AEItemKey.of(template)) == 0, "Logic press missing, duplicated or returned to ME");
        rig.h.assertTrue(press.getConfigManager().getSetting(Settings.INSCRIBER_SEPARATE_SIDES) == YesNo.YES,
                "Inscriber lost its separate-side configuration");
    }
}
