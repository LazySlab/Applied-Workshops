package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.enderio.enderio.api.components.GrindingBallData;
import com.enderio.enderio.foundation.block.entity.MachineInventoryHolder;
import com.enderio.enderio.foundation.inventory.MachineInventory;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class GrindingTests {
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void sagMillKeepsOneSpareAndReturnsUsedBall(GameTestHelper h) {
        var line = new Line(h);
        h.startSequence().thenIdle(3).thenExecute(line::upload)
                .thenWaitUntil(line::ready)
                .thenExecute(() -> line.stock(line.ball, 4))
                .thenWaitUntil(line::idleSupply).thenIdle(20)
                .thenExecute(() -> {
                    line.idleSupply();
                    line.plan();
                }).thenWaitUntil(() -> h.assertTrue(line.plan.isDone(), "Waiting for SAG mill plan"))
                .thenExecute(line::submit)
                .thenWaitUntil(line::finished).thenIdle(20)
                .thenExecute(line::withdraw).thenSucceed();
    }

    private static final class Line {
        final AssetTests.Rig r;
        final DriveBlockEntity drive;
        final AEItemKey ball = AEItemKey.of(BuiltInRegistries.ITEM.get(ResourceLocation.parse("enderio:dark_steel_grinding_ball")));
        final AEItemKey clay = AEItemKey.of(Items.CLAY);
        final AEItemKey product = AEItemKey.of(Items.CLAY_BALL);
        Machine machine;
        BlockEntity mill;
        final AEItemKey capacitor = AEItemKey.of(BuiltInRegistries.ITEM.get(ResourceLocation.parse("enderio:basic_capacitor")));
        Future<ICraftingPlan> plan;
        ICraftingCPU cpu;

        Line(GameTestHelper h) {
            r = new AssetTests.Rig(h);
            r.owner.getInventory().setItem(0, AEBlocks.PATTERN_PROVIDER.stack());
            r.owner.getInventory().setItem(1, AEParts.EXPORT_BUS.stack());
            r.act("provider", 0, 1);
            r.act("bus", 0, 1);
            r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, 0, 0, "", ball));
            r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, 0, 3, "1"));
            // Ender IO 8.2.11 installs a ball in consumeInputs *after* the first operation finishes.
            // The second operation wears it. One CPU dispatch must send both clay blocks; only
            // the guaranteed two clay balls per operation count towards the order.
            r.owner.containerMenu.setCarried(PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(clay, 2)), List.of(new GenericStack(product, 4))));
            r.act("pattern", 0, 0);
            var pos = r.core.getBlockPos().east();
            r.level.setBlockAndUpdate(pos.south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos.east(), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos, AEBlocks.DRIVE.block().defaultBlockState());
            drive = (DriveBlockEntity) r.level.getBlockEntity(pos);
            drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("enderio:sag_mill"));
            r.level.setBlockAndUpdate(r.top, block.defaultBlockState());
            var inventory = inventory(r.level.getBlockEntity(r.top));
            inventory.setStackInSlot(inventory.getLayout().getCapacitorSlot(), capacitor.toStack());
            Arrays.fill(r.shop.faces, 64);
            r.shop.faces[1] |= 1; // clay from the back, balls from the top, extraction below
            r.shop.faces[5] |= 2;
        }

        MachineInventory inventory(BlockEntity tile) {
            return ((MachineInventoryHolder) tile).getInventory();
        }

        CompoundTag state(BlockEntity tile) {
            return tile.saveWithoutMetadata(r.level.registryAccess());
        }

        void checkCapacitor(BlockEntity tile) {
            var inventory = inventory(tile);
            r.h.assertTrue(capacitor.matches(inventory.getStackInSlot(inventory.getLayout().getCapacitorSlot())),
                    "Mill lost its basic capacitor");
        }

        void upload() {
            machine = r.upload();
            mill = r.storage.getBlockEntity(machine.pos);
            checkCapacitor(mill);
            r.h.onEachTick(() -> r.core.receiveEnergy(100_000, false));
        }

        IGrid grid() {
            var grid = r.core.network().grid();
            r.h.assertTrue(grid != null && drive.getMainNode().isActive() && drive.getMainNode().getGrid() == grid,
                    "Waiting for SAG mill grid");
            return grid;
        }

        void ready() {
            var grid = grid();
            var service = grid.getCraftingService();
            r.h.assertTrue(r.shop.online && r.shop.busOnline && service.getCpus().size() == 1
                    && service.isCraftable(product), "Waiting for SAG mill provider, export bus and CPU");
            r.h.assertTrue(grid.getStorageService().getInventory().insert(ball, 4, Actionable.SIMULATE,
                    r.core.network().source()) == 4, "Waiting for ME cell");
        }

        void stock(AEItemKey key, int count) {
            long inserted = grid().getStorageService().getInventory().insert(key, count, Actionable.MODULATE,
                    r.core.network().source());
            r.h.assertTrue(inserted == count, "Cannot stock " + key);
        }

        long stored(AEItemKey key) {
            return grid().getStorageService().getInventory().getAvailableStacks().get(key);
        }

        void spare(BlockEntity tile, long expectedStock) {
            // Ender IO 8.2.11: input, four outputs, grinding ball, capacitor.
            var stack = inventory(tile).getStackInSlot(5);
            long remaining = stored(ball);
            r.h.assertTrue(ball.matches(stack) && stack.getCount() == 1 && remaining == expectedStock,
                    "Expected one spare via external IO and " + expectedStock + " in ME, got " + stack + " / " + remaining);
        }

        void idleSupply() {
            spare(mill, 3);
            var top = r.storage.getCapability(Capabilities.ItemHandler.BLOCK, machine.pos, machine.side(4));
            r.h.assertTrue(top != null, "No top item capability");
            int visible = 0;
            for (int i = 0; i < top.getSlots(); i++) {
                var stack = top.getStackInSlot(i);
                if (ball.matches(stack)) visible += stack.getCount();
            }
            r.h.assertTrue(visible == 1, "Top handler did not expose one spare for quota checks: " + visible);
            r.h.assertTrue(!state(mill).contains("GrindingBal") && inventory(mill).getStackInSlot(0).isEmpty()
                    && grid().getCraftingService().getCpus().stream().noneMatch(ICraftingCPU::isBusy),
                    "Mill consumed a ball or started work before receiving clay");
        }

        void plan() {
            stock(clay, 2);
            plan = grid().getCraftingService().beginCraftingCalculation(r.level, () -> r.core.network().source(),
                    product, 4, CalculationStrategy.REPORT_MISSING_ITEMS);
        }

        void submit() {
            ICraftingPlan result;
            try {
                result = plan.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException e) {
                throw new IllegalStateException(e.getCause());
            }
            r.h.assertTrue(!result.simulation(), "Missing SAG mill ingredients: " + result.missingItems());
            var service = grid().getCraftingService();
            cpu = service.getCpus().iterator().next();
            var job = service.submitJob(result, null, cpu, false, r.core.network().source());
            r.h.assertTrue(job.successful() && cpu.isBusy(), "SAG mill job refused: " + job.errorCode());
        }

        void finished() {
            r.h.assertTrue(!cpu.isBusy() && stored(product) >= 4 && stored(clay) == 0
                    && inventory(mill).getStackInSlot(0).isEmpty(),
                    "Waiting for clay products; ME clay=" + stored(clay) + ", product=" + stored(product)
                            + ", input=" + inventory(mill).getStackInSlot(0) + ", pending=" + r.shop.pending());
            spare(mill, 2); // one active ball inside the mill; the external slot now holds its replacement
            var saved = state(mill);
            // The single 'l' in GrindingBal is the actual 8.2.11 persistence key.
            var active = GrindingBallData.parseOptional(r.level.registryAccess(), saved.getCompound("GrindingBal"));
            var expected = ball.toStack().getItemHolder().getData(GrindingBallData.DATA_MAP_TYPE);
            int damage = saved.getInt("GrindingBallDamage");
            r.h.assertTrue(active.equals(expected) && damage > 0 && damage < active.durability(),
                    "Mill has no partially used dark steel ball: " + active + ", damage=" + damage);
            r.h.assertTrue(r.shop.pending().isEmpty() && r.shop.remainders.isEmpty(), "Unsettled SAG mill resources");
        }

        void withdraw() {
            finished();
            var before = state(mill);
            r.withdraw(machine);
            var returned = r.level.getBlockEntity(r.top);
            spare(returned, 2);
            checkCapacitor(returned);
            var after = state(returned);
            r.h.assertTrue(before.getCompound("GrindingBal").equals(after.getCompound("GrindingBal"))
                    && before.getInt("GrindingBallDamage") == after.getInt("GrindingBallDamage"),
                    "Withdrawal reset the active ball or its damage");
        }
    }
}
