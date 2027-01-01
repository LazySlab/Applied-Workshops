package dev.appliedworkshops;

import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEBlocks;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import net.minecraft.gametest.framework.GameTestSequence;

/** A crafting CPU of AE2 next to the drive, and real orders on it. */
final class RealCpu {
    private final AutoRig rig;
    private Future<ICraftingPlan> plan;

    RealCpu(AutoRig rig) {
        this.rig = rig;
        rig.r.level.setBlockAndUpdate(rig.r.core.getBlockPos().east(2), AEBlocks.CRAFTING_STORAGE_4K.block().defaultBlockState());
    }

    private ICraftingService service() { return rig.r.core.network().grid().getCraftingService(); }

    /** Waits until everything is ready, and then for the calculation. */
    GameTestSequence order(GameTestSequence steps, AEKey product, long count) {
        return steps.thenWaitUntil(() -> {
            rig.h.assertTrue(service().getCpus().size() == 1 && service().isCraftable(product), "Waiting for the CPU and the pattern of " + product);
            // A calculation goes by what AE2 has counted, and that may be a tick old.
            var counted = rig.r.core.network().grid().getStorageService().getCachedInventory();
            for (var stack : rig.me().getAvailableStacks()) rig.h.assertTrue(counted.get(stack.getKey()) == stack.getLongValue(), "AE2 has not counted " + stack.getKey() + " yet");
        }).thenExecute(() -> {
            var source = rig.r.core.network().source();
            plan = service().beginCraftingCalculation(rig.r.level, () -> source, product, count, CalculationStrategy.REPORT_MISSING_ITEMS);
        }).thenWaitUntil(() -> rig.h.assertTrue(plan.isDone(), "Waiting for the calculation")).thenExecute(() -> {
            try {
                var made = plan.get();
                rig.h.assertTrue(!made.simulation(), "Missing " + made.missingItems());
                var result = service().submitJob(made, null, null, false, rig.r.core.network().source());
                rig.h.assertTrue(result.successful(), "Refused: " + result.errorCode());
            } catch (InterruptedException | ExecutionException ex) {
                throw new IllegalStateException(ex);
            }
        });
    }
}
