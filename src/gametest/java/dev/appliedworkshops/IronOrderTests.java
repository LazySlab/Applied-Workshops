package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ResourceTests.Rig;
import ironfurnaces.tileentity.furnaces.BlockIronFurnaceTile;
import ironfurnaces.util.DirectionUtil;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class IronOrderTests {
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void ironFurnaceBurnsCoalFromCpuOrder(GameTestHelper h) {
        var rig = new Rig(h, "ironfurnaces:iron_furnace",
                List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1), new GenericStack(AEItemKey.of(Items.COAL), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)), AEItems.ITEM_CELL_1K.stack());
        Arrays.fill(rig.w.faces, 0); // No FE connection or factory augment: only the CPU's coal can fire this furnace.
        rig.w.faces[4] = 1;
        rig.w.faces[5] = 2;
        BlockIronFurnaceTile original = (BlockIronFurnaceTile) h.getBlockEntity(Rig.CORE.above());
        original.furnaceSettings.set(DirectionUtil.getId(Direction.UP), 1);   // input and fuel
        original.furnaceSettings.set(DirectionUtil.getId(Direction.DOWN), 2); // result only
        original.setChanged();
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> {
            var furnace = (BlockIronFurnaceTile) order.machine();
            h.assertTrue(order.cpu.isBusy() && furnace.isBurning() && furnace.cookTime > 0
                    && furnace.getItem(BlockIronFurnaceTile.INPUT).is(Items.RAW_IRON)
                    && furnace.getItem(BlockIronFurnaceTile.FUEL).isEmpty(),
                    "No coal-fired smelting; burn=" + furnace.furnaceBurnTime + ", cook=" + furnace.cookTime
                            + ", input=" + furnace.getItem(0) + ", fuel=" + furnace.getItem(1));
        }).thenWaitUntil(order::returned).thenIdle(20).thenExecute(() -> {
            order.returned();
            var furnace = (BlockIronFurnaceTile) order.machine();
            checkFurnace(h, furnace);
            h.assertTrue(rig.supplied == 0 && rig.core.room().energy == 0, "Unexpected FE in a fuel-only order");
            var error = MachineMover.withdraw(rig.core, rig.w, rig.w.machines.get(0), rig.owner);
            h.assertTrue(error == null, "Withdraw failed: " + error);
            checkFurnace(h, (BlockIronFurnaceTile) h.getBlockEntity(Rig.CORE.above()));
        }).thenSucceed();
    }

    private static void checkFurnace(GameTestHelper h, BlockIronFurnaceTile furnace) {
        h.assertTrue(!furnace.isFactory() && furnace.isBurning() && furnace.furnaceBurnTime > 0,
                "Expected an ordinary furnace retaining unused coal burn time");
        h.assertTrue(furnace.getItem(BlockIronFurnaceTile.INPUT).isEmpty()
                && furnace.getItem(BlockIronFurnaceTile.FUEL).isEmpty()
                && furnace.getItem(BlockIronFurnaceTile.OUTPUT).isEmpty(), "Unexpected furnace leftovers");
    }
}

/** One physical item pattern, one independent CPU. Never retry a write inside a GameTest wait. */
final class ItemCpuOrder {
    private final Rig rig;
    private final GameTestHelper h;
    private Future<ICraftingPlan> calculation;
    ICraftingCPU cpu;

    ItemCpuOrder(Rig rig) {
        this.rig = rig;
        h = rig.h;
        h.setBlock(Rig.CORE.east(2), AEBlocks.CRAFTING_STORAGE_1K.block());
    }

    Object machine() {
        return Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos);
    }

    GameTestSequence start() {
        return start(() -> {
            rig.upload();
            h.assertTrue(h.getBlockState(Rig.CORE.above()).isAir(), "Upload left a machine copy");
        });
    }

    GameTestSequence start(Runnable upload) {
        var output = rig.outputs.get(0);
        // AE2 sums up its cells once a tick, and may have done that already when the ingredients come in.
        return h.startSequence().thenIdle(3).thenExecute(upload).thenWaitUntil(() -> {
            rig.ready();
            var service = rig.core.network().grid().getCraftingService();
            h.assertTrue(service.getCpus().size() == 1 && service.isCraftable(output.what()), "CPU or pattern offline");
        }).thenExecute(() -> {
            var source = rig.core.network().source();
            h.assertTrue(rig.count(output.what()) == 0, "ME already contained the requested output");
            for (var stack : rig.inputs) {
                h.assertTrue(rig.storage().insert(stack.what(), stack.amount(), Actionable.MODULATE, source) == stack.amount(),
                        "Failed to stock " + stack);
            }
        }).thenWaitUntil(() -> {
            var known = rig.core.network().grid().getStorageService().getCachedInventory();
            for (var stack : rig.inputs) h.assertTrue(known.get(stack.what()) >= stack.amount(), "Waiting for " + stack);
        }).thenExecute(() -> {
            var source = rig.core.network().source();
            calculation = rig.core.network().grid().getCraftingService().beginCraftingCalculation(h.getLevel(),
                    () -> source, output.what(), output.amount(), CalculationStrategy.REPORT_MISSING_ITEMS);
        }).thenWaitUntil(() -> h.assertTrue(calculation.isDone(), "Waiting for AE2 plan")).thenExecute(this::submit);
    }

    private void submit() {
        try {
            var plan = calculation.get();
            h.assertTrue(!plan.simulation(), "Missing ingredients: " + plan.missingItems());
            var service = rig.core.network().grid().getCraftingService();
            cpu = service.getCpus().iterator().next();
            var result = service.submitJob(plan, null, cpu, false, rig.core.network().source());
            h.assertTrue(result.successful() && cpu.isBusy(), "CPU refused order: " + result.errorCode());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (ExecutionException failed) {
            throw new IllegalStateException(failed.getCause());
        }
    }

    void returned() {
        h.assertTrue(cpu != null, "Not ordered yet");
        var output = rig.outputs.get(0);
        h.assertTrue(!cpu.isBusy() && rig.count(output.what()) == output.amount(),
                "Waiting for exact ME delivery of " + output + "; CPU=" + cpu.getJobStatus() + ", ME=" + rig.count(output.what()));
        for (var input : rig.inputs) h.assertTrue(rig.count(input.what()) == 0, "Unconsumed input: " + input);
        h.assertTrue(rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(), "Routing buffers still hold material");
    }
}
