package dev.appliedworkshops;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import dev.appliedworkshops.ResourceTests.Rig;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.registries.MekanismChemicals;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The CPU, not the test, extracts ingredients and dispatches the workshop's processing pattern. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class ResourceCpuTests {
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void dissolutionCpuOrder(GameTestHelper h) {
        var rig = ResourceTests.dissolution(h);
        new Order(rig).run(ResourceTests::dissolutionUpload, () ->
                h.assertTrue(rig.tank("input_fluid") == 0 && rig.tank("output_fluid") == 0,
                        "Dissolution chamber still holds fluid after order"));
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void unlistedWaterSurvivesFullCellAfterCpuCompletes(GameTestHelper h) {
        var rig = ResourceTests.dissolution(h);
        var product = rig.outputs.getFirst();
        var water = rig.outputs.getLast().what();
        // The CPU only asks for the item. No output quantity for water is published to the grid.
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(rig.inputs, List.of(product)));
        rig.core.changed();
        var order = new Order(rig);
        var sequence = order.start(ResourceTests::dissolutionUpload).thenExecute(() -> {
            rig.capacity = rig.storage().insert(water, 100_000_000, Actionable.MODULATE, rig.core.network().source());
            h.assertTrue(rig.capacity > 150 && rig.take(water, 67) == 67, "Cannot limit water capacity");
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(!order.cpu.isBusy() && rig.count(product.what()) == 1 && rig.count(water) == rig.capacity
                    && rig.tank("output_fluid") == 83, "Expected completed item order with 83 mB retained by chamber");
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(rig.tank("output_fluid") == 83 && rig.take(water, rig.capacity - 67) == rig.capacity - 67,
                    "Unlisted byproduct changed while storage was full");
        });
        order.finish(sequence, () -> h.assertTrue(rig.tank("output_fluid") == 0 && rig.tank("input_fluid") == 0,
                "Byproduct not completely delivered"));
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void chemicalInfuserCpuOrder(GameTestHelper h) {
        var rig = ResourceTests.infusion(h);
        new Order(rig).run(ResourceTests::infusionUpload, () -> emptyInfuser(rig));
    }

    /** Items, water and hydrogen go in, items and ethene come out, all by the sides that the chamber comes with. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void reactionChamberCpuOrder(GameTestHelper h) { new Order(ResourceTests.reaction(h)).run(Rig::upload, () -> {}); }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void chemicalOrderSurvivesWorkshopDisconnect(GameTestHelper h) {
        var rig = ResourceTests.infusion(h);
        var order = new Order(rig);
        var sequence = order.start(ResourceTests::infusionUpload)
                .thenWaitUntil(order::loadedInfuser)
                .thenExecute(() -> h.setBlock(Rig.BRIDGE, Blocks.AIR))
                .thenWaitUntil(() -> h.assertTrue(!rig.w.online && rig.core.network().grid() == null,
                        "Core still connected after removing bridge"))
                .thenWaitUntil(() -> {
                    rig.power();
                    order.heldOffline();
                }).thenIdle(30).thenExecute(order::heldOffline)
                .thenExecute(() -> h.setBlock(Rig.BRIDGE, AEBlocks.ENERGY_CELL.block()))
                .thenWaitUntil(order::ready);
        order.finish(sequence, () -> emptyInfuser(rig));
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void chemicalOrderReturnsThroughFirstRow(GameTestHelper h) {
        var rig = ResourceTests.infusion(h);
        var room = rig.core.room();
        var mode = room.channelMode();
        h.assertTrue(mode == Integer.getInteger("aw.testChannels", 1), "Unexpected channel mode " + mode);
        rig.w.resize(2);
        rig.w.patterns.set(9, rig.w.patterns.getFirst());
        var dioxide = MekanismKey.of(new ChemicalStack(MekanismChemicals.SULFUR_DIOXIDE, 1));
        var oxygen = MekanismKey.of(new ChemicalStack(MekanismChemicals.OXYGEN, 1));
        var trioxide = MekanismKey.of(new ChemicalStack(MekanismChemicals.SULFUR_TRIOXIDE, 1));
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(dioxide, 2), new GenericStack(oxygen, 1)), List.of(new GenericStack(trioxide, 2))));
        // Drive + CPU reserve two of eight channels. Reorder without changing demand or rebooting ME.
        for (int i = 0; i < 5; i++) {
            var other = new Workshop("Priority " + i);
            other.resize(1);
            room.workshops.add(other);
        }
        rig.core.changed();
        var order = new Order(rig);
        Runnable checkRows = () -> {
            var grid = rig.core.network().grid();
            h.assertTrue(grid != null && rig.w.online && rig.w.onlineRows == (mode == 2 ? 1 : 2),
                    "Wrong active rows after reorder: " + rig.w.onlineRows);
            h.assertTrue(room.workshops.stream().allMatch(w -> w.online), "Higher priority workshops offline");
            var service = grid.getCraftingService();
            h.assertTrue(service.isCraftable(trioxide), "First row disappeared");
            h.assertTrue(service.isCraftable(rig.outputs.getFirst().what()) == (mode != 2),
                    "Wrong second-row publication after reorder");
            h.assertTrue(!rig.w.patterns.get(9).isEmpty(), "Second row pattern lost");
        };
        var sequence = order.start(ResourceTests::infusionUpload)
                .thenWaitUntil(order::loadedInfuser)
                .thenExecute(() -> {
                    var grid = rig.core.network().grid();
                    h.assertTrue(rig.w.onlineRows == 2 && grid.getCraftingService().isCraftable(trioxide),
                            "Both rows must start online");
                    h.assertTrue(grid.getPathingService().getUsedChannels() == (mode == 0 ? 3 : 8),
                            "Expected an eight-channel ad hoc network with drive and CPU");
                    var error = CoreActions.execute(rig.owner, rig.core, "move", rig.w.id, 0, 5, "");
                    h.assertTrue(error == null && room.workshops.getLast() == rig.w, "Reorder failed: " + error);
                }).thenWaitUntil(checkRows).thenIdle(10).thenExecute(checkRows).thenExecute(order::loadedInfuser);
        order.finish(sequence, () -> {
            checkRows.run();
            emptyInfuser(rig);
        });
    }

    private static void emptyInfuser(Rig rig) {
        var infuser = rig.infuser();
        rig.h.assertTrue(infuser.leftTank.isEmpty() && infuser.rightTank.isEmpty() && infuser.centerTank.isEmpty(),
                "Chemical infuser still holds chemicals after order");
    }

    static final class Order {
        private final Rig rig;
        private final GameTestHelper h;
        private Future<ICraftingPlan> calculation;
        private ICraftingCPU cpu;

        Order(Rig rig) {
            this.rig = rig;
            this.h = rig.h;
            h.setBlock(Rig.CORE.east(2), AEBlocks.CRAFTING_STORAGE_1K.block());
        }

        void run(Consumer<Rig> upload, Runnable checkMachine) {
            finish(start(upload), checkMachine);
        }

        GameTestSequence start(Consumer<Rig> upload) { return start(upload, () -> {}); }

        /** {@code online} runs once the network answers and before anything is stocked. */
        GameTestSequence start(Consumer<Rig> upload, Runnable online) {
            return h.startSequence().thenIdle(3).thenExecute(() -> upload.accept(rig))
                    .thenWaitUntil(this::ready).thenExecute(online).thenIdle(2) // AE2 caches its stock per tick.
                    .thenExecute(this::stockAndPlan)
                    .thenWaitUntil(() -> h.assertTrue(calculation.isDone(), "Waiting for AE2 calculation"))
                    .thenExecute(this::submit);
        }

        // Withhold FE until the CPU has dispatched the entire batch and the network change has settled.
        void loadedInfuser() {
            var machine = rig.infuser();
            h.assertTrue(cpu.isBusy() && machine.leftTank.getStored() == 8 && machine.rightTank.getStored() == 8
                    && rig.inputs.getFirst().what().equals(MekanismKey.of(machine.leftTank.getStack()))
                    && rig.inputs.getLast().what().equals(MekanismKey.of(machine.rightTank.getStack()))
                    && machine.centerTank.isEmpty() && rig.w.pending().isEmpty(), "Waiting for actual H2/Cl2 handoff");
            for (var input : rig.inputs) h.assertTrue(rig.count(input.what()) == 0, "Unspent input in ME");
        }

        void heldOffline() {
            DriveBlockEntity drive = h.getBlockEntity(Rig.DRIVE);
            var node = drive.getMainNode();
            h.assertTrue(node.isActive() && node.getGrid().getCraftingService().getCpus().contains(cpu) && cpu.isBusy(),
                    "Drive and original CPU must remain online and waiting");
            var stock = node.getGrid().getStorageService().getInventory().getAvailableStacks();
            var acid = rig.outputs.getFirst();
            var machine = rig.infuser();
            h.assertTrue(!rig.w.online && rig.core.network().grid() == null && stock.get(acid.what()) == 0
                    && machine.leftTank.isEmpty() && machine.rightTank.isEmpty()
                    && machine.centerTank.getStored() == acid.amount()
                    && acid.what().equals(MekanismKey.of(machine.centerTank.getStack())),
                    "Expected all hydrogen chloride held in offline infuser, tank=" + machine.centerTank.getStored());
        }

        void finish(GameTestSequence sequence, Runnable checkMachine) {
            sequence.thenWaitUntil(() -> {
                        rig.power();
                        delivered();
                    }).thenIdle(20).thenExecute(() -> {
                        delivered();
                        checkMachine.run();
                        rig.finish();
                    }).thenSucceed();
        }

        private void ready() {
            rig.ready();
            var service = rig.core.network().grid().getCraftingService();
            h.assertTrue(service.getCpus().size() == 1, "Waiting for 1k crafting CPU");
            h.assertTrue(service.isCraftable(rig.outputs.getFirst().what()), "Processing pattern not published");
        }

        private void stockAndPlan() {
            var source = rig.core.network().source();
            for (var stack : rig.inputs) {
                long stored = rig.storage().insert(stack.what(), stack.amount(), Actionable.MODULATE, source);
                h.assertTrue(stored == stack.amount() && rig.count(stack.what()) == stored,
                        "Could not stock exact ingredients: " + stack);
            }
            for (var output : rig.outputs) h.assertTrue(rig.count(output.what()) == 0, "Unexpected initial product");
            var primary = rig.outputs.getFirst();
            calculation = rig.core.network().grid().getCraftingService().beginCraftingCalculation(h.getLevel(),
                    () -> source, primary.what(), primary.amount(), CalculationStrategy.REPORT_MISSING_ITEMS);
        }

        private void submit() {
            ICraftingPlan plan;
            try {
                plan = calculation.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            } catch (ExecutionException failed) {
                throw new IllegalStateException(failed.getCause());
            }
            h.assertTrue(!plan.simulation(), "Missing ingredients: " + plan.missingItems());
            var service = rig.core.network().grid().getCraftingService();
            cpu = service.getCpus().iterator().next();
            var result = service.submitJob(plan, null, cpu, false, rig.core.network().source());
            h.assertTrue(result.successful() && cpu.isBusy(), "CPU rejected order: " + result.errorCode());
        }

        private void delivered() {
            h.assertTrue(cpu != null, "Order was never submitted, see the first failure");
            h.assertTrue(!cpu.isBusy(), "Waiting for CPU: " + cpu.getJobStatus() + ", ME="
                    + rig.storage().getAvailableStacks() + ", pending=" + rig.w.pending() + ", FE=" + rig.supplied);
            for (var output : rig.outputs) {
                long actual = rig.count(output.what());
                h.assertTrue(actual == output.amount(), "Expected " + output + " in ME, got " + actual);
            }
        }
    }
}
