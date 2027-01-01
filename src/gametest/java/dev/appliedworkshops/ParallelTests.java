package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ParallelTests {
    private static final AEItemKey SOUL_SAND = AEItemKey.of(Items.SOUL_SAND);
    private static final AEItemKey SOUL_SOIL = AEItemKey.of(Items.SOUL_SOIL);
    // The drive's front (north) does not expose a grid node. Connect through the creative cell
    // on its south side, leaving the two CPU blocks physically separated.
    private static final BlockPos SECOND_CPU = AeOrderRig.DRIVE.south(2);

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void sharedWorkshopRunsTwoPatternsAtOnce(GameTestHelper test) {
        var pair = new Pair(test, false);
        pair.start()
                .thenWaitUntil(pair::assertOverlap)
                .thenWaitUntil(pair::assertComplete)
                .thenIdle(40)
                .thenExecute(pair::assertComplete)
                .thenExecute(pair::close)
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1800)
    public static void blockedWorkshopDoesNotStopAnotherOrder(GameTestHelper test) {
        var pair = new Pair(test, true);
        pair.start()
                .thenWaitUntil(pair::assertOtherWorkshopFinished)
                .thenIdle(30)
                .thenExecute(pair::assertOtherWorkshopFinished)
                .thenExecute(pair::restorePower)
                .thenWaitUntil(pair::assertComplete)
                .thenIdle(40)
                .thenExecute(pair::assertComplete)
                .thenExecute(pair::close)
                .thenSucceed();
    }

    private static final class Pair {
        private final GameTestHelper test;
        private final AeOrderRig rig;
        private final Workshop second;
        private final int sandOrders;
        private Machine other;
        private ICraftingCPU sandCpu;
        private ICraftingCPU soulCpu;

        Pair(GameTestHelper test, boolean separate) {
            this.test = test;
            rig = new AeOrderRig(test);
            test.setBlock(SECOND_CPU, AEBlocks.CRAFTING_STORAGE_1K.block());
            if (separate) {
                second = new Workshop("Soul sand");
                second.resize(1);
                rig.core.room().workshops.add(second);
                System.arraycopy(rig.workshop.faces, 0, second.faces, 0, second.faces.length);
                // Keep the first sand in the input slot. Blocking must prevent a second, otherwise
                // valid, sand insertion while the other workshop gets a new CPU order and finishes.
                rig.workshop.blocking = true;
                for (int i = 0; i < rig.workshop.faces.length; i++) rig.workshop.faces[i] &= ~64;
                sandOrders = 2;
            } else {
                second = rig.workshop;
                sandOrders = 1;
            }
            second.patterns.set(separate ? 0 : 1, PatternDetailsHelper.encodeProcessingPattern(
                    new GenericStack[] {new GenericStack(SOUL_SAND, 1)}, new GenericStack[] {new GenericStack(SOUL_SOIL, 1)}));
            rig.core.changed();
        }

        GameTestSequence start() {
            return test.startSequence().thenIdle(3)
                    .thenExecute(rig::upload)
                    .thenExecute(rig::placeChamber)
                    .thenIdle(3)
                    .thenExecute(() -> other = rig.uploadTo(second))
                    .thenWaitUntil(() -> {
                        rig.assertReady(2);
                        test.assertTrue(second.online && rig.grid().getCraftingService().isCraftable(SOUL_SOIL),
                                "Second processing pattern is offline");
                    })
                    .thenExecute(() -> rig.plan(AeOrderRig.SAND, AeOrderRig.GRAVEL, sandOrders))
                    .thenWaitUntil(rig::assertCalculated)
                    .thenExecute(() -> sandCpu = rig.submit())
                    .thenWaitUntil(this::assertFirstDispatched)
                    .thenExecute(() -> rig.plan(SOUL_SAND, SOUL_SOIL, 1))
                    .thenWaitUntil(rig::assertCalculated)
                    .thenExecute(() -> {
                        soulCpu = rig.submit();
                        test.assertTrue(sandCpu != soulCpu && sandCpu.isBusy(), "Expected two simultaneous CPU orders");
                    })
                    .thenWaitUntil(() -> {
                        assertFirstDispatched();
                        test.assertTrue(soulCpu.isBusy() && rig.inMachine(other, SOUL_SAND) == 1
                                && rig.chamber(other).getOperatingTicks() > 0, "Second machine did not start soul sand");
                    });
        }

        private void assertFirstDispatched() {
            test.assertTrue(sandCpu.isBusy() && rig.inMachine(rig.machine, AeOrderRig.SAND) == 1,
                    "Expected exactly one sand in the first chamber; got " + rig.inMachine(rig.machine, AeOrderRig.SAND));
            if (second != rig.workshop) {
                test.assertTrue(rig.grid().getCraftingService().getRequestedAmount(AeOrderRig.GRAVEL) == 1,
                        "Blocking must leave the second sand batch undispatched");
            }
        }

        private void assertOverlap() {
            assertFirstDispatched();
            test.assertTrue(soulCpu.isBusy() && rig.inMachine(other, SOUL_SAND) == 1
                    && rig.chamber(rig.machine).getOperatingTicks() > 0 && rig.chamber(other).getOperatingTicks() > 0,
                    "Both chambers must show real processing progress in the same tick");
        }

        private void assertOtherWorkshopFinished() {
            assertFirstDispatched();
            test.assertTrue(!soulCpu.isBusy(), "Second CPU stalled behind blocked workshop");
            assertStock(0);
        }

        private void restorePower() {
            for (int i = 0; i < rig.workshop.faces.length; i++) rig.workshop.faces[i] |= 64;
            rig.core.changed();
        }

        private void assertComplete() {
            test.assertTrue(!sandCpu.isBusy() && !soulCpu.isBusy(), "Both CPU orders must complete");
            assertStock(sandOrders);
            for (var machine : List.of(rig.machine, other)) {
                test.assertTrue(rig.chamber(machine).getInventorySlots(null).stream().allMatch(slot -> slot.getStack().isEmpty()),
                        "Unexpected chamber leftovers at " + machine.pos);
            }
            for (var workshop : List.of(rig.workshop, second)) {
                test.assertTrue(workshop.pending().isEmpty() && workshop.remainders.isEmpty(), "Unrouted material remains");
            }
        }

        private void assertStock(int gravel) {
            var stock = rig.grid().getStorageService().getInventory().getAvailableStacks();
            test.assertTrue(stock.get(AeOrderRig.SAND) == 0 && stock.get(SOUL_SAND) == 0
                    && stock.get(AeOrderRig.GRAVEL) == gravel && stock.get(SOUL_SOIL) == 1,
                    "Expected " + gravel + " gravel, one soul soil and no inputs; got " + stock);
        }

        private void close() {
            rig.withdraw(second, other);
            rig.withdrawAndClose();
            test.setBlock(SECOND_CPU, Blocks.AIR);
        }
    }
}
