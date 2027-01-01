package dev.appliedworkshops;
import static dev.appliedworkshops.AeOrderRig.CORE;
import static dev.appliedworkshops.AeOrderRig.GRAVEL;
import static dev.appliedworkshops.AeOrderRig.SAND;

import com.mojang.authlib.GameProfile;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ServiceOrderTests {
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void originalCpuWaitsThroughChamberService(GameTestHelper h) {
        service(h, false);
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void cancelledOrderStillReturnsOnlyRealGravel(GameTestHelper h) {
        service(h, true);
    }

    private static FakePlayer owner(AeOrderRig r) {
        var player = new FakePlayer(r.test.getLevel(), new GameProfile(r.core.room().owner, "WorkshopTester"));
        player.setPos(r.core.getBlockPos().south().getCenter());
        return player;
    }

    private static void service(GameTestHelper h, boolean cancel) {
        var r = new AeOrderRig(h);
        var player = owner(r);
        int[] savedProgress = new int[1];
        r.startOrder().thenIdle(10).thenExecute(() -> {
            int progress = r.chamber(r.machine).getOperatingTicks();
            var error = MachineMover.withdraw(r.core, r.workshop, r.machine, player);
            h.assertTrue(error == null, "Could not withdraw processing chamber: " + error);
            TileEntityEnrichmentChamber tile = (TileEntityEnrichmentChamber) h.getBlockEntity(CORE.above());
            h.assertTrue(progress > 0 && tile.getOperatingTicks() == progress && r.workshop.machines.isEmpty()
                    && Machine.level(h.getLevel()).isEmptyBlock(r.machine.pos), "Withdrawal lost progress or left a copy");
            h.assertTrue(tile.getInventorySlots(null).stream().anyMatch(s -> SAND.matches(s.getStack())
                    && s.getStack().getCount() == 1), "Sand did not travel with the chamber");
        }).thenIdle(10).thenExecute(() -> {
            assertWaiting(r);
            if (cancel) {
                r.cpu.cancelJob();
                h.onEachTick(() -> h.assertTrue(!r.cpu.isBusy(), "Cancelled order restarted"));
            }
        }).thenIdle(10).thenExecute(() -> {
            TileEntityEnrichmentChamber tile = (TileEntityEnrichmentChamber) h.getBlockEntity(CORE.above());
            int progress = tile.getOperatingTicks();
            r.machine = r.uploadTo(r.workshop);
            h.assertTrue(progress > 0 && r.chamber(r.machine).getOperatingTicks() == progress
                    && r.inMachine(r.machine, SAND) == 1, "Re-upload lost progress or changed input");
            savedProgress[0] = progress;
        // Chunk ticket activation is asynchronous. Wait for the actual machine to tick, not a fixed delay.
        }).thenWaitUntil(() -> h.assertTrue(r.chamber(r.machine).getOperatingTicks() > savedProgress[0],
                "Re-uploaded chamber did not advance past its saved progress")).thenExecute(() -> {
            h.assertTrue(r.workshop.online && r.inMachine(r.machine, SAND) == 1, "Unexpected input after service");
            if (!cancel) assertWaiting(r);
            // Hold the actual Mek output for inspection before allowing ME to collect it.
            r.disconnect();
        }).thenWaitUntil(() -> {
            h.assertTrue(!r.workshop.online && r.inMachine(r.machine, SAND) == 0
                    && r.inMachine(r.machine, GRAVEL) == 1, "Waiting for exactly one real gravel in chamber");
        }).thenExecute(() -> {
            if (!cancel) assertWaiting(r);
            else h.assertTrue(r.grid().getCraftingService().getRequestedAmount(GRAVEL) == 0, "Order still requested");
            r.connect();
        }).thenWaitUntil(r::assertReturned).thenIdle(40).thenExecute(r::assertReturned)
                .thenExecute(r::withdrawAndClose).thenSucceed();
    }

    private static void assertWaiting(AeOrderRig r) {
        var grid = r.grid();
        var stock = grid.getStorageService().getInventory().getAvailableStacks();
        r.test.assertTrue(r.cpu.isBusy() && grid.getCraftingService().getRequestedAmount(GRAVEL) == 1
                && stock.get(SAND) == 0 && stock.get(GRAVEL) == 0, "Original CPU no longer waiting for one gravel");
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void minedCoreResumesOriginalOrder(GameTestHelper h) {
        var r = new AeOrderRig(h);
        var room = r.core.room();
        var player = owner(r);
        var pos = r.core.getBlockPos();
        var level = h.getLevel();
        r.startOrder().thenExecute(() -> {
            h.setBlock(CORE.below(), Blocks.STONE);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
            h.assertTrue(player.gameMode.destroyBlock(pos) && level.isEmptyBlock(pos) && room.core == null,
                    "Mining did not detach the core");
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos),
                    e -> e.getItem().is(AppliedWorkshops.CORE.get().asItem()));
            h.assertTrue(drops.size() == 1 && drops.get(0).getItem().getCount() == 1, "Expected one mined core");
            var drop = drops.get(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, drop.getItem());
            drop.discard();
        }).thenIdle(20).thenExecute(() -> {
            assertWaiting(r);
            var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
            var result = player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            CoreBlockEntity moved = (CoreBlockEntity) h.getBlockEntity(CORE);
            h.assertTrue(result.consumesAction() && moved != r.core && moved.room() == room, "Lost room on placement");
            h.onEachTick(() -> moved.receiveEnergy(100_000, false));
        }).thenWaitUntil(() -> assertMovedReturn(r)).thenIdle(40).thenExecute(() -> {
            assertMovedReturn(r);
            var error = MachineMover.withdraw((CoreBlockEntity) h.getBlockEntity(CORE), r.workshop, r.machine, player);
            h.assertTrue(error == null, "Could not withdraw from reconnected core: " + error);
            h.setBlock(CORE.above(), Blocks.AIR);
            h.setBlock(CORE, Blocks.AIR);
        }).thenSucceed();
    }

    private static void assertMovedReturn(AeOrderRig r) {
        var moved = (CoreBlockEntity) r.test.getBlockEntity(CORE);
        var grid = r.grid();
        var stock = grid.getStorageService().getInventory().getAvailableStacks();
        r.test.assertTrue(r.workshop.online && moved.network().grid() == grid && !r.cpu.isBusy()
                && stock.get(SAND) == 0 && stock.get(GRAVEL) == 1 && r.inMachine(r.machine, SAND) == 0
                && r.inMachine(r.machine, GRAVEL) == 0 && r.workshop.pending().isEmpty() && r.workshop.remainders.isEmpty(),
                "Waiting for reconnected core to return exactly one gravel");
    }
}
