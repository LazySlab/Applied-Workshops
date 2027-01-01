package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.misc.InscriberBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SupplyTests {
    private static final AEItemKey GLASS = AEItemKey.of(Items.GLASS);
    private static final AEItemKey SAND = AEItemKey.of(Items.SAND);
    private static final int RULE = 7;

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void quotaOnlyReplacesWhatWasConsumed(GameTestHelper h) {
        var rig = new SupplyRig(h, 5);
        h.startSequence().thenWaitUntil(rig::ready)
                .thenExecute(() -> rig.stock(GLASS, 12))
                .thenWaitUntil(() -> rig.checkGlass(5, 7))
                .thenIdle(20)
                .thenExecute(() -> {
                    rig.checkGlass(5, 7);
                    rig.consume(2);
                })
                .thenWaitUntil(() -> rig.checkGlass(5, 5))
                .thenIdle(20)
                .thenExecute(() -> {
                    rig.checkGlass(5, 5);
                    rig.close();
                }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void cardOrdersMissingGlassOnceAndDeliversToRule(GameTestHelper h) {
        var rig = new SupplyRig(h, 1);
        rig.addFurnace();
        var r = rig.r;
        h.startSequence().thenWaitUntil(rig::ready)
                .thenExecute(() -> {
                    // Enough sand for several jobs: duplicate submission cannot hide behind missing inputs.
                    rig.stock(SAND, 4);
                    rig.stock(GLASS, 1);
                    r.shiftCard(36, true);
                    r.act("supply", RULE, 2); // Not for this one, and then it is again.
                    h.assertTrue(!r.shop.supplies.get(RULE).craft, "It stays ticked");
                    r.act("supply", RULE, 2);
                })
                .thenWaitUntil(() -> rig.checkGlass(1, 0))
                .thenIdle(30)
                .thenExecute(() -> {
                    rig.checkIdle(4);
                    r.shiftCard(36, false);
                    rig.consume(1);
                })
                .thenIdle(60)
                .thenExecute(() -> {
                    rig.ready();
                    rig.checkGlass(0, 0);
                    rig.checkIdle(4);
                    r.shiftCard(36, true);
                    h.assertTrue(r.shop.supplies.get(RULE).craft, "Card removal erased per-rule preference");
                })
                .thenWaitUntil(rig::processing)
                .thenExecute(() -> {
                    rig.order = rig.requester().getRequestedJobs().iterator().next().getCraftingID();
                    // Consumer is polled before producer. An indirect delivery via ME stock would
                    // leave the glass in the cell for at least one tick before the next supply pass.
                    h.onEachTick(() -> h.assertTrue(rig.stored(GLASS) == 0, "Crafted glass leaked to public stock"));
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    rig.processing();
                    h.assertTrue(rig.order.equals(rig.requester().getRequestedJobs().iterator().next().getCraftingID()),
                            "Repeated supply polls replaced the active job");
                })
                .thenWaitUntil(() -> {
                    rig.checkGlass(1, 0);
                    rig.checkIdle(3);
                })
                .thenIdle(50)
                .thenExecute(() -> {
                    rig.checkGlass(1, 0);
                    rig.checkIdle(3);
                    rig.close();
                }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void externalPowerAndFluidPortWithoutIntegrationCards(GameTestHelper h) {
        var rig = new SupplyRig(h, 1);
        var r = rig.r;
        rig.drive.getInternalInventory().setItemDirect(1, AEItems.FLUID_CELL_1K.stack());
        // This is a capability transfer test, not a recipe. Only AE2 and vanilla blocks are used.
        r.shop.faces[5] = 8;
        var water = AEFluidKey.of(Fluids.WATER);
        var port = r.storage.getCapability(Capabilities.FluidHandler.BLOCK, rig.barrel.pos.below(), Direction.UP);
        var bucket = new FluidStack(Fluids.WATER, 1000);
        h.startSequence().thenWaitUntil(() -> {
            rig.ready();
            h.assertTrue(port != null && port.fill(bucket, FluidAction.SIMULATE) == 1000, "Waiting for fluid cell");
        }).thenExecute(() -> {
            var me = rig.grid().getStorageService().getInventory();
            h.assertTrue(me.getAvailableStacks().get(water) == 0 && port.fill(bucket, FluidAction.EXECUTE) == 1000
                    && me.getAvailableStacks().get(water) == 1000, "Fluid transfer did not settle exactly once");
            rig.close();
            h.assertTrue(port.fill(bucket, FluidAction.EXECUTE) == 0, "Removed port still accepts water");
            r.level.removeBlock(r.top, false);
            r.level.setBlockAndUpdate(r.top, AEBlocks.INSCRIBER.block().defaultBlockState());
            Arrays.fill(r.shop.faces, 64);
            var cable = r.level.getCapability(Capabilities.EnergyStorage.BLOCK, r.core.getBlockPos(), Direction.DOWN);
            h.assertTrue(!r.room.hasInductionCard() && cable != null && cable.receiveEnergy(100, false) == 100, "Missing external FE connection");
            r.upload();
        }).thenWaitUntil(() -> {
            // The ME network brings the rest of what fits in there.
            var machine = r.shop.machines.getFirst();
            var press = (InscriberBlockEntity) r.storage.getBlockEntity(machine.pos);
            h.assertTrue(press.getAECurrentPower() == press.getAEMaxPower() && r.room.energy == 0 && machine.drawn == 100 + machine.lent, "It has " + press.getAECurrentPower()
                    + " AE, there are " + r.room.energy + " FE left, and of " + machine.drawn + " FE the network has brought " + machine.lent);
        }).thenExecute(() -> r.withdraw(r.shop.machines.getFirst())).thenSucceed();
    }

    private static final class SupplyRig {
        final AssetTests.Rig r;
        final Machine barrel;
        final DriveBlockEntity drive;
        Workshop producer;
        UUID order;

        SupplyRig(GameTestHelper h, int quota) {
            r = new AssetTests.Rig(h);
            var inv = r.owner.getInventory();
            inv.setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem(), 2));
            inv.setItem(1, AEParts.EXPORT_BUS.stack());
            inv.setItem(2, AEItems.CRAFTING_CARD.stack());
            r.act("provider", 0, 1);
            r.act("bus", 0, 1);
            Arrays.fill(r.shop.faces, 0); // The barrel is a consumer; never pull its contents back into ME.
            r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, RULE, 0, "", GLASS));
            r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, RULE, 3, Integer.toString(quota)));
            r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
            barrel = r.upload();
            var pos = r.core.getBlockPos().east();
            r.level.setBlockAndUpdate(pos.south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos.east(), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos, AEBlocks.DRIVE.block().defaultBlockState());
            drive = (DriveBlockEntity) r.level.getBlockEntity(pos);
            drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        }

        void addFurnace() {
            r.ok(CoreActions.execute(r.owner, r.core, "create", r.shop.id, 0, 0, "Glass furnace"));
            producer = r.room.workshops.getLast();
            r.ok(CoreActions.execute(r.owner, r.core, "provider", producer.id, 0, 1, ""));
            Arrays.fill(producer.faces, 0);
            producer.faces[4] = 1; // top: sand
            producer.faces[5] = 2; // bottom: glass
            r.owner.containerMenu.setCarried(PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(SAND, 1)), List.of(new GenericStack(GLASS, 1))));
            r.ok(CoreActions.execute(r.owner, r.core, "pattern", producer.id, 0, 0, ""));
            r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
            ((FurnaceBlockEntity) r.level.getBlockEntity(r.top)).setItem(1, new ItemStack(Items.COAL));
            r.ok(MachineMover.upload(r.core, producer, r.owner));
        }

        IGrid grid() {
            var grid = drive.getMainNode().getGrid();
            r.h.assertTrue(grid != null && drive.getMainNode().isActive() && grid == r.core.network().grid(),
                    "Waiting for core and drive on the same grid");
            return grid;
        }

        void ready() {
            var grid = grid();
            r.h.assertTrue(r.shop.online && r.shop.busOnline, "Waiting for supply channels");
            r.h.assertTrue(grid.getCraftingService().getCpus().size() == 1, "Waiting for crafting CPU");
            r.h.assertTrue(grid.getStorageService().getInventory().insert(GLASS, 12, Actionable.SIMULATE,
                    r.core.network().source()) == 12, "Waiting for item cell");
            if (producer != null) r.h.assertTrue(producer.online && grid.getCraftingService().isCraftable(GLASS),
                    "Waiting for furnace pattern");
        }

        ICraftingRequester requester() {
            return r.core.network().getActionableNode().getService(ICraftingRequester.class);
        }

        void stock(AEItemKey key, int amount) {
            r.h.assertTrue(grid().getStorageService().getInventory().insert(key, amount, Actionable.MODULATE,
                    r.core.network().source()) == amount, "Could not stock " + key);
        }

        long stored(AEItemKey key) {
            return grid().getStorageService().getInventory().getAvailableStacks().get(key);
        }

        BarrelBlockEntity barrel() {
            return (BarrelBlockEntity) r.storage.getBlockEntity(barrel.pos);
        }

        FurnaceBlockEntity furnace() {
            return (FurnaceBlockEntity) r.storage.getBlockEntity(producer.machines.getFirst().pos);
        }

        void consume(int amount) {
            var taken = barrel().removeItem(0, amount);
            r.h.assertTrue(taken.is(Items.GLASS) && taken.getCount() == amount, "Missing barrel stock");
        }

        void checkGlass(int inBarrel, int inCell) {
            int actual = barrel().countItem(Items.GLASS);
            long me = stored(GLASS);
            r.h.assertTrue(actual == inBarrel && me == inCell, "Expected glass in barrel/ME "
                    + inBarrel + "/" + inCell + ", got " + actual + "/" + me);
        }

        void processing() {
            var service = grid().getCraftingService();
            r.h.assertTrue(service.getCpus().iterator().next().isBusy() && requester().getRequestedJobs().size() == 1
                    && furnace().countItem(Items.SAND) == 1 && stored(SAND) == 3,
                    "Expected exactly one linked CPU job with one sand in the furnace");
            checkGlass(0, 0);
        }

        void checkIdle(long sand) {
            r.h.assertTrue(!grid().getCraftingService().getCpus().iterator().next().isBusy()
                    && requester().getRequestedJobs().isEmpty() && stored(SAND) == sand
                    && furnace().countItem(Items.SAND) == 0 && furnace().countItem(Items.GLASS) == 0
                    && producer.pending().isEmpty() && producer.remainders.isEmpty(),
                    "Unexpected order, missing sand or leftover furnace output");
        }

        void close() {
            if (producer != null) {
                r.ok(MachineMover.withdraw(r.core, producer, producer.machines.getFirst(), r.owner));
                r.level.removeBlock(r.top, false);
            }
            r.withdraw(barrel);
        }
    }
}
