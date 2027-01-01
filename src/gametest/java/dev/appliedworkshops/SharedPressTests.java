package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.AEBaseInvBlockEntity;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SharedPressTests {
    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void oneInscriberMakesProcessorThenDust(GameTestHelper h) {
        processorThenDust(h, "ae2:inscriber");
    }

    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void extendedInscriberMakesProcessorThenDust(GameTestHelper h) {
        processorThenDust(h, "expatternprovider:ex_inscriber");
    }

    private static void processorThenDust(GameTestHelper h, String block) {
        var gold = one(Items.GOLD_INGOT);
        var silicon = one(AEItems.SILICON);
        var redstone = one(Items.REDSTONE);
        var crystal = one(AEItems.CERTUS_QUARTZ_CRYSTAL);
        var logicPress = one(AEItems.LOGIC_PROCESSOR_PRESS);
        var siliconPress = one(AEItems.SILICON_PRESS);
        var logicPrint = one(AEItems.LOGIC_PROCESSOR_PRINT);
        var siliconPrint = one(AEItems.SILICON_PRINT);
        var processor = one(AEItems.LOGIC_PROCESSOR);
        var dust = one(AEItems.CERTUS_QUARTZ_DUST);
        var rig = new Rig(h, block, List.of(gold, silicon, redstone, crystal),
                List.of(processor, dust), AEItems.ITEM_CELL_1K.stack());
        // Only the actual recipe products are advertised. The two reusable tools are ordinary inputs.
        var patterns = rig.w.patterns;
        patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {logicPress, gold}, new GenericStack[] {logicPrint}));
        patterns.set(1, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {siliconPress, silicon}, new GenericStack[] {siliconPrint}));
        patterns.set(2, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {logicPrint, redstone, siliconPrint}, new GenericStack[] {processor}));
        patterns.set(3, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {crystal}, new GenericStack[] {dust}));
        rig.w.faces[3] |= 3;
        rig.w.faces[4] |= 3;
        rig.w.faces[5] |= 1; // The lower input is consumed; only the top tool needs a return path.
        AEBaseInvBlockEntity source = (AEBaseInvBlockEntity) h.getBlockEntity(Rig.CORE.above());
        var settings = ((IConfigurableObject) source).getConfigManager();
        settings.putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
        if (source instanceof InscriberBlockEntity) settings.putSetting(Settings.INSCRIBER_BUFFER_SIZE, YesNo.NO);
        source.setChanged();
        h.setBlock(Rig.CORE.east(2), AEBlocks.CRAFTING_STORAGE_1K.block());
        var orders = new Orders(rig);
        var sequence = h.startSequence().thenIdle(3).thenExecute(() -> {
            orders.machine = (AEBaseInvBlockEntity) rig.upload();
            h.assertTrue(h.getBlockState(Rig.CORE.above()).isAir(), "Upload left a machine copy");
        }).thenWaitUntil(() -> {
            rig.ready();
            var service = rig.core.network().grid().getCraftingService();
            h.assertTrue(service.getCpus().size() == 1, "Waiting for CPU");
            for (var product : List.of(logicPrint, siliconPrint, processor, dust)) {
                h.assertTrue(service.isCraftable(product.what()), "Pattern not published: " + product);
            }
        }).thenExecute(() -> {
            orders.cpu = rig.core.network().grid().getCraftingService().getCpus().iterator().next();
            for (var stack : List.of(logicPress, siliconPress, gold, silicon, redstone, crystal)) {
                h.assertTrue(rig.storage().insert(stack.what(), 1, Actionable.MODULATE, rig.core.network().source()) == 1
                        && rig.count(stack.what()) == 1, "Could not stock exactly one " + stack);
            }
        });
        orders.request(sequence, processor);
        sequence.thenExecute(() -> h.assertTrue(rig.count(crystal.what()) == 1 && rig.count(dust.what()) == 0,
                "Crystal consumed before dust order"));
        orders.request(sequence, dust);
        sequence.thenExecute(() -> {
            h.assertTrue(rig.count(processor.what()) == 1, "First delivery changed during second order");
            rig.finish();
            orders.checkEmpty((AEBaseInvBlockEntity) h.getBlockEntity(Rig.CORE.above()));
        }).thenSucceed();
    }

    private static GenericStack one(ItemLike item) {
        return new GenericStack(AEItemKey.of(item.asItem()), 1);
    }

    private static final class Orders {
        private final Rig rig;
        private final GameTestHelper h;
        private AEBaseInvBlockEntity machine;
        private ICraftingCPU cpu;
        private Future<ICraftingPlan> plan;

        Orders(Rig rig) {
            this.rig = rig;
            h = rig.h;
        }

        void request(GameTestSequence sequence, GenericStack output) {
            sequence.thenExecute(() -> {
                h.assertTrue(rig.count(output.what()) == 0, "Unexpected initial product");
                plan = rig.core.network().grid().getCraftingService().beginCraftingCalculation(h.getLevel(),
                        rig.core.network()::source, output.what(), 1, CalculationStrategy.REPORT_MISSING_ITEMS);
            }).thenWaitUntil(() -> h.assertTrue(plan.isDone(), "Waiting for AE2 calculation"))
                    .thenExecute(this::submit).thenWaitUntil(() -> {
                        rig.power();
                        var inv = machine.getInternalInventory();
                        h.assertTrue(!cpu.isBusy() && rig.count(output.what()) == 1,
                                "Waiting for " + output + "; ME logic press=" + rig.count(one(AEItems.LOGIC_PROCESSOR_PRESS).what())
                                        + ", silicon press=" + rig.count(one(AEItems.SILICON_PRESS).what())
                                        + ", slots=" + List.of(inv.getStackInSlot(0), inv.getStackInSlot(1),
                                                inv.getStackInSlot(2), inv.getStackInSlot(3)) + ", pending=" + rig.w.pending());
                    }).thenIdle(20).thenExecute(() -> {
                        h.assertTrue(rig.w.machines.size() == 1 && Machine.level(h.getLevel())
                                .getBlockEntity(rig.w.machines.get(0).pos) == machine, "Inscriber replaced");
                        h.assertTrue(rig.count(output.what()) == 1 && rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(),
                                "Wrong delivery or buffered material");
                        checkEmpty(machine);
                    });
        }

        void checkEmpty(AEBaseInvBlockEntity press) {
            var settings = ((IConfigurableObject) press).getConfigManager();
            h.assertTrue(settings.getSetting(Settings.INSCRIBER_SEPARATE_SIDES) == YesNo.YES
                    && (!(press instanceof InscriberBlockEntity) || settings.getSetting(Settings.INSCRIBER_BUFFER_SIZE) == YesNo.NO),
                    "Inscriber settings changed");
            var inv = press.getInternalInventory();
            for (int i = 0; i < inv.size(); i++) h.assertTrue(inv.getStackInSlot(i).isEmpty(), "Leftover in slot " + i);
            for (var tool : List.of(AEItems.LOGIC_PROCESSOR_PRESS, AEItems.SILICON_PRESS)) {
                h.assertTrue(rig.count(one(tool).what()) == 1, "Missing or duplicated press: " + tool);
            }
            for (var used : List.of(Items.GOLD_INGOT, AEItems.SILICON, Items.REDSTONE,
                    AEItems.LOGIC_PROCESSOR_PRINT, AEItems.SILICON_PRINT)) {
                h.assertTrue(rig.count(one(used).what()) == 0, "Unexpected leftover: " + used);
            }
        }

        private void submit() {
            try {
                var job = plan.get();
                h.assertTrue(!job.simulation(), "Missing ingredients: " + job.missingItems());
                var service = rig.core.network().grid().getCraftingService();
                var result = service.submitJob(job, null, cpu, false, rig.core.network().source());
                h.assertTrue(result.successful() && cpu.isBusy(), "CPU rejected order: " + result.errorCode());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            } catch (ExecutionException failed) {
                throw new IllegalStateException(failed.getCause());
            }
        }
    }
}
