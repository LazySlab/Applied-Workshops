package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PressPlanTests {
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void twoPrintsWithInputPress(GameTestHelper h) {
        calculate(h, false);
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void twoPrintsWithReturnedPress(GameTestHelper h) {
        calculate(h, true);
    }

    private static void calculate(GameTestHelper h, boolean returnPress) {
        var gold = AEItemKey.of(Items.GOLD_INGOT);
        var press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.stack());
        var print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.stack());
        var template = new GenericStack(press, 1);
        var product = new GenericStack(print, 1);
        var rig = new Rig(h, "ae2:inscriber", List.of(new GenericStack(gold, 1), template),
                returnPress ? List.of(product, template) : List.of(product), AEItems.ITEM_CELL_1K.stack());
        Arrays.fill(rig.w.faces, 64 | 1 | 2);
        InscriberBlockEntity machine = (InscriberBlockEntity) h.getBlockEntity(Rig.CORE.above());
        machine.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
        h.setBlock(Rig.CORE.east(2), AEBlocks.CRAFTING_STORAGE_1K.block());
        class Calculation {
            Future<ICraftingPlan> future;
            ICraftingCPU cpu;

            void start() {
                var source = rig.core.network().source();
                h.assertTrue(rig.storage().insert(gold, 2, Actionable.MODULATE, source) == 2
                        && rig.storage().insert(press, 1, Actionable.MODULATE, source) == 1, "Failed to stock ME");
                h.assertTrue(rig.count(gold) == 2 && rig.count(press) == 1 && rig.count(print) == 0,
                        "Unexpected initial ME contents");
                future = rig.core.network().grid().getCraftingService().beginCraftingCalculation(h.getLevel(),
                        () -> source, print, 2, CalculationStrategy.REPORT_MISSING_ITEMS);
            }

            void check() {
                ICraftingPlan plan;
                try {
                    plan = future.get();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                } catch (ExecutionException failed) {
                    throw new IllegalStateException(failed.getCause());
                }
                String diagnostic = "returnPress=" + returnPress + ", simulation=" + plan.simulation()
                        + ", missingPress=" + plan.missingItems().get(press) + ", usedPress=" + plan.usedItems().get(press)
                        + ", missingGold=" + plan.missingItems().get(gold) + ", usedGold=" + plan.usedItems().get(gold)
                        + ", times=" + plan.patternTimes().values() + ", output=" + plan.finalOutput();
                h.assertTrue(plan.finalOutput().equals(new GenericStack(print, 2))
                        && plan.patternTimes().size() == 1 && plan.patternTimes().containsValue(2L)
                        && plan.simulation() == !returnPress && plan.missingItems().get(press) == (returnPress ? 0 : 1)
                        && plan.usedItems().get(press) == 1 && plan.usedItems().get(gold) == 2
                        && plan.missingItems().get(gold) == 0, diagnostic);
                if (!returnPress) return;
                var service = rig.core.network().grid().getCraftingService();
                cpu = service.getCpus().iterator().next();
                var result = service.submitJob(plan, null, cpu, false, rig.core.network().source());
                h.assertTrue(result.successful() && cpu.isBusy(), "CPU refused order: " + result.errorCode());
            }

            void returned() {
                h.assertTrue(!cpu.isBusy() && rig.count(print) == 2 && rig.count(press) == 1 && rig.count(gold) == 0,
                        "Waiting for two prints and one press; CPU=" + cpu.getJobStatus() + ", prints=" + rig.count(print)
                                + ", presses=" + rig.count(press) + ", gold=" + rig.count(gold));
                h.assertTrue(rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(), "Routing buffers not empty");
                var machine = (InscriberBlockEntity) Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos);
                var inventory = machine.getInternalInventory();
                for (int slot = 0; slot < inventory.size(); slot++) {
                    h.assertTrue(inventory.getStackInSlot(slot).isEmpty(), "Inscriber leftovers in slot " + slot);
                }
            }
        }
        var calculation = new Calculation();
        var sequence = h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(() -> {
            rig.ready();
            var service = rig.core.network().grid().getCraftingService();
            h.assertTrue(service.getCpus().size() == 1 && service.isCraftable(print), "CPU or pattern offline");
        }).thenExecute(calculation::start).thenWaitUntil(() -> h.assertTrue(calculation.future.isDone(), "Waiting for AE2 plan"))
                .thenExecute(calculation::check);
        if (returnPress) {
            sequence.thenWaitUntil(() -> {
                rig.power();
                calculation.returned();
            }).thenIdle(20).thenExecute(calculation::returned);
        }
        sequence.thenSucceed();
    }
}
