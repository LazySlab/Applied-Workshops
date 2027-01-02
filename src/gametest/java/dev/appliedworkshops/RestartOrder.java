package dev.appliedworkshops;

import static dev.appliedworkshops.AdvancedRowsTests.COAL;
import static dev.appliedworkshops.AdvancedRowsTests.INGOT;
import static dev.appliedworkshops.AdvancedRowsTests.IRON;
import static dev.appliedworkshops.AeOrderRig.GRAVEL;
import static dev.appliedworkshops.AeOrderRig.SAND;

import appeng.api.config.Actionable;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Separate owner, room and ME grid in the restart suite's forced home chunk. */
final class RestartOrder {
    private static final AEItemKey PRESS = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.stack());
    private static final AEItemKey GOLD = AEItemKey.of(Items.GOLD_INGOT);
    private static final AEItemKey PRINT = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.stack());
    private final boolean testPress = System.getProperty("aw.restart.crash", "").isEmpty();
    private final GameTestHelper h;
    private final ServerLevel home;
    private final BlockPos pos;
    private Future<ICraftingPlan> calculation;
    private ICraftingLink link;
    private boolean powered;
    private boolean sawPressWork;
    /** What waits for a furnace with something else in its slots, and by which sides it is to go in. */
    private List<GenericStack> line = List.of(Cpu.of(IRON, 1), Cpu.of(COAL, 3));
    private Map<AEKey, Direction> sides = Map.of(IRON, Direction.UP, COAL, Direction.NORTH);

    RestartOrder(GameTestHelper h, BlockPos pos) {
        this.h = h;
        this.home = h.getLevel();
        this.pos = pos;
    }

    GameTestSequence dispatch() {
        var owner = new FakePlayer(home, new GameProfile(UUID.randomUUID(), "OrderOwner"));
        owner.setPos(pos.south().getCenter());
        var block = AppliedWorkshops.CORE.get();
        home.setBlockAndUpdate(pos, block.defaultBlockState());
        block.setPlacedBy(home, pos, home.getBlockState(pos), owner, new ItemStack(block));
        var shop = core().room().workshops.getFirst(); // The one every new core comes with.
        shop.rename("Unpowered line");
        shop.resize(1);
        shop.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(SAND, 1)), List.of(new GenericStack(GRAVEL, 1))));
        if (testPress) {
            var printing = new Workshop("Unpowered inscriber");
            core().room().workshops.add(printing);
            printing.resize(1);
            printing.faces[3] |= 3;
            printing.faces[4] |= 3;
            for (int i = 0; i < 6; i++) printing.faces[i] &= ~64; // Or it would live on the ME network, and be done before the restart.
            printing.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(PRESS, 1), new GenericStack(GOLD, 1)), List.of(new GenericStack(PRINT, 1))));
        }
        var sided = new Workshop("By its sides");
        core().room().workshops.add(sided);
        sided.add(true);
        sided.patterns.set(0, AdvancedRowsTests.pattern(Cpu.of(INGOT, 1), sides, Cpu.of(IRON, 1), Cpu.of(COAL, 3)));
        core().changed();
        home.setBlockAndUpdate(pos.above(), MekanismBlocks.ENRICHMENT_CHAMBER.defaultState());
        var chamber = (TileEntityEnrichmentChamber) home.getBlockEntity(pos.above());
        chamber.applyComponentsFromItemStack(MekanismBlocks.ENRICHMENT_CHAMBER.asItem().getDefaultInstance());
        home.setBlockAndUpdate(pos.east(2).south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        home.setBlockAndUpdate(pos.east(3), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        home.setBlockAndUpdate(pos.east(2), AEBlocks.DRIVE.block().defaultBlockState());
        drive().getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        home.setBlockAndUpdate(pos.east(), AEBlocks.ENERGY_CELL.block().defaultBlockState());
        return h.startSequence().thenIdle(3).thenExecute(() -> {
            var error = MachineMover.upload(core(), shop, owner);
            h.assertTrue(error == null, "Restart order upload failed: " + error);
            if (testPress) {
                // Reuse the now-empty upload position before the inscriber can join the powered home grid.
                home.setBlockAndUpdate(pos.above(), AEBlocks.INSCRIBER.block().defaultBlockState());
                var press = (InscriberBlockEntity) home.getBlockEntity(pos.above());
                press.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
                error = MachineMover.upload(core(), printing(), owner);
                h.assertTrue(error == null, "Restart inscriber upload failed: " + error);
            }
            home.setBlockAndUpdate(pos.above(), Blocks.FURNACE.defaultBlockState());
            error = MachineMover.upload(core(), sided, owner);
            h.assertTrue(error == null, "Restart furnace upload failed: " + error);
            for (int slot = 0; slot < 2; slot++) furnace().setItem(slot, new ItemStack(Items.COBBLESTONE));
            sided.machines.getFirst().whole.queue(line, sides);
            core().changed();
        }).thenWaitUntil(this::ready).thenExecute(() -> {
            if (testPress) {
                var keys = new KeyCounter[] {new KeyCounter(), new KeyCounter()};
                keys[0].add(PRESS, 1);
                keys[1].add(GOLD, 1);
                var pattern = PatternDetailsHelper.decodePattern(printing().patterns.getFirst(), home);
                h.assertTrue(Routing.push(core(), printing(), pattern, keys), "Inscriber refused restart inputs");
                checkPress(false);
            }
            var source = core().network().source();
            h.assertTrue(grid().getStorageService().getInventory().insert(SAND, 1, Actionable.MODULATE, source) == 1,
                    "Could not stock restart order");
            calculation = grid().getCraftingService().beginCraftingCalculation(home, () -> source,
                    GRAVEL, 1, CalculationStrategy.REPORT_MISSING_ITEMS);
        }).thenWaitUntil(() -> h.assertTrue(calculation.isDone(), "Waiting for restart order calculation"))
                .thenExecute(this::submit).thenWaitUntil(this::blocked).thenIdle(20).thenExecute(this::blocked);
    }

    private void submit() {
        try {
            var plan = calculation.get();
            h.assertTrue(!plan.simulation(), "Missing ingredients: " + plan.missingItems());
            var result = grid().getCraftingService().submitJob(plan, null, cpu(), false, core().network().source());
            h.assertTrue(result.successful(), "CPU refused restart order: " + result.errorCode());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (ExecutionException failed) {
            throw new IllegalStateException(failed.getCause());
        }
    }

    String identity() {
        return core().room().id + " " + machine().id + " " + cpu().craftingLogic.getLastLink().getCraftingID()
                + " " + sided().id + " " + sided().machines.getFirst().id + (testPress ? " " + printing().id + " " + printing().machines.getFirst().id : "");
    }

    GameTestSequence processPastCheckpoint(GameTestSequence sequence, Runnable checkpoint) {
        h.onEachTick(() -> {
            if (powered) core().receiveEnergy(100_000, false);
        });
        return sequence.thenExecute(() -> powered = true)
                .thenWaitUntil(() -> h.assertTrue(chamber().getOperatingTicks() >= 10, "No processing before save"))
                .thenExecute(checkpoint)
                .thenWaitUntil(() -> h.assertTrue(chamber().getOperatingTicks() >= 40, "No work after save"))
                .thenExecute(() -> {
                    counts(1, 0);
                    h.assertTrue(cpu().isBusy(), "CPU finished before forced exit");
                });
    }

    /** The line has moved on since the world was saved, and only the core's own chunk knows. */
    void goneOn() {
        line = List.of(Cpu.of(IRON, 2), Cpu.of(COAL, 5));
        sides = Map.of(IRON, Direction.UP, COAL, Direction.WEST);
    }
    void moveOn() {
        goneOn();
        var part = sided().machines.getFirst().whole;
        part.clear();
        part.queue(line, sides);
    }
    private void inLine() {
        var part = sided().machines.getFirst().whole;
        h.assertTrue(sided().advanced == 1 && part.pending.equals(line) && part.sides.equals(sides) && furnace().countItem(Items.COBBLESTONE) == 2,
                "Expected " + line + " by " + sides + "; got " + part.pending + " by " + part.sides + ", rows " + sided().advanced);
    }

    int progress() { return chamber().getOperatingTicks(); }

    GameTestSequence resume(GameTestSequence sequence, String expected, int savedProgress) {
        h.onEachTick(() -> {
            if (!powered) return;
            core().receiveEnergy(100_000, false);
            // The inscriber can finish before the chamber starts. Observe both machines independently.
            if (testPress && !sawPressWork) sawPressWork = inscriber().getProcessingTime() > 0;
        });
        sequence.thenWaitUntil(this::ready);
        if (testPress) sequence.thenExecute(this::blocked).thenIdle(25);
        sequence.thenExecute(() -> {
            link = cpu().craftingLogic.getLastLink();
            if (savedProgress == 0) blocked();
            else {
                h.assertTrue(cpu().isBusy() && cpu().craftingLogic.getWaitingFor(GRAVEL) == 1
                        && progress() >= savedProgress, "Lost CPU or saved processing progress after crash");
                counts(1, 0);
            }
            h.assertTrue(identity().equals(expected), "Room, machine or AE2 job replaced during restart");
            inLine();
            furnace().clearContent();
            powered = true;
            if (testPress) for (int i = 0; i < 6; i++) printing().faces[i] |= 64;
            core().changed();
        }).thenWaitUntil(() -> h.assertTrue(chamber().getOperatingTicks() > 0 && cpu().isBusy()
                && inMachine(SAND) == 1, "Original order did not resume processing"));
        return sequence.thenWaitUntil(this::returned).thenIdle(80).thenExecute(this::returned);
    }

    private CoreBlockEntity core() { return (CoreBlockEntity) home.getBlockEntity(pos); }
    private Workshop shop() { return core().room().workshops.getFirst(); }
    private Workshop printing() { return core().room().workshops.get(1); }
    private InscriberBlockEntity inscriber() {
        return (InscriberBlockEntity) Machine.level(home).getBlockEntity(printing().machines.getFirst().pos);
    }
    private Workshop sided() { return core().room().workshops.getLast(); }
    private Container furnace() { return (Container) Machine.level(home).getBlockEntity(sided().machines.getFirst().pos); }
    private Machine machine() { return shop().machines.getFirst(); }
    private DriveBlockEntity drive() { return (DriveBlockEntity) home.getBlockEntity(pos.east(2)); }
    private IGrid grid() { return drive().getMainNode().getGrid(); }
    private CraftingCPUCluster cpu() {
        return (CraftingCPUCluster) grid().getCraftingService().getCpus().iterator().next();
    }
    private TileEntityEnrichmentChamber chamber() {
        return (TileEntityEnrichmentChamber) Machine.level(home).getBlockEntity(machine().pos);
    }
    private int inMachine(AEItemKey key) {
        return chamber().getInventorySlots(null).stream().map(slot -> slot.getStack())
                .filter(stack -> stack.is(key.getItem())).mapToInt(ItemStack::getCount).sum();
    }

    private void ready() {
        h.assertTrue(core() != null && core().room() != null && shop().online && drive().getMainNode().isActive()
                && grid() != null && core().network().grid() == grid(), "Waiting for restart order network");
        var service = grid().getCraftingService();
        h.assertTrue(service.getCpus().size() == 1 && service.isCraftable(GRAVEL)
                && grid().getStorageService().getInventory().insert(SAND, 1, Actionable.SIMULATE,
                        core().network().source()) == 1, "Waiting for restart order CPU, pattern and storage");
        var storage = Machine.level(home);
        h.assertTrue(storage.isLoaded(machine().pos) && storage.shouldTickBlocksAt(ChunkPos.asLong(machine().pos))
                && chamber() != null && home.isEmptyBlock(pos.above()), "Waiting for stored chamber");
        if (testPress) {
            var site = printing().machines.getFirst().pos;
            h.assertTrue(printing().online && storage.isLoaded(site) && storage.shouldTickBlocksAt(ChunkPos.asLong(site))
                    && inscriber() != null, "Waiting for stored inscriber");
        }
    }

    private void checkPress(boolean finished) {
        var press = inscriber();
        var inventory = press.getInternalInventory();
        var stock = grid().getStorageService().getInventory().getAvailableStacks();
        int expected = finished ? 1 : 0;
        h.assertTrue(stock.get(PRESS) == expected && stock.get(PRINT) == expected && stock.get(GOLD) == 0
                && printing().pending().isEmpty() && printing().remainders.isEmpty(),
                "Expected ME press/print=" + expected + " each, gold=0; got " + stock.get(PRESS) + "/"
                        + stock.get(PRINT) + "/" + stock.get(GOLD));
        if (finished) {
            h.assertTrue(sawPressWork, "No real inscriber progress observed after restart");
            h.assertTrue(inventory.isEmpty(), "Inscriber retained items after restart order");
        } else {
            var top = inventory.getStackInSlot(0);
            var middle = inventory.getStackInSlot(2);
            h.assertTrue(press.getConfigManager().getSetting(Settings.INSCRIBER_SEPARATE_SIDES) == YesNo.YES
                    && core().room().energy == 0 && press.getAECurrentPower() == 0
                    && press.getProcessingTime() == 0 && PRESS.matches(top) && top.getCount() == 1
                    && GOLD.matches(middle) && middle.getCount() == 1 && inventory.getStackInSlot(1).isEmpty()
                    && inventory.getStackInSlot(3).isEmpty(), "Inscriber lost or processed unpowered inputs");
        }
    }

    private void blocked() {
        h.assertTrue(cpu().isBusy() && cpu().craftingLogic.getWaitingFor(GRAVEL) == 1
                && cpu().craftingLogic.getLastLink() != null, "CPU not waiting for one gravel");
        h.assertTrue(chamber().getEnergyContainer().getEnergy() == 0 && chamber().getOperatingTicks() == 0,
                "Chamber not stalled without power");
        counts(1, 0);
        if (testPress) checkPress(false);
        if (!powered) inLine();
    }

    private void returned() {
        ready();
        // A standalone AE2 link has no requester nexus to set isDone(); cancellation still sets isCanceled().
        h.assertTrue(!link.isCanceled() && !cpu().isBusy() && cpu().craftingLogic.getLastLink() == null
                && grid().getCraftingService().getRequestedAmount(GRAVEL) == 0, "Restart order not completed");
        counts(0, 1);
        if (testPress) checkPress(true);
        // One coal burns, and the others stay beside the fire. From above they would be in the way of the iron.
        var stock = grid().getStorageService().getInventory().getAvailableStacks();
        h.assertTrue(stock.get(INGOT) == line.getFirst().amount() && stock.get(IRON) == 0 && stock.get(COAL) == 0 && sided().pending().isEmpty() && sided().machines.getFirst().whole.sides.isEmpty()
                && furnace().getItem(0).isEmpty() && furnace().getItem(1).is(Items.COAL) && furnace().getItem(1).getCount() == line.getLast().amount() - 1 && furnace().getItem(2).isEmpty(),
                "Of " + line + ": in the furnace " + furnace().getItem(0) + ", " + furnace().getItem(1) + ", " + furnace().getItem(2) + ", in line " + sided().pending() + ", in ME " + stock.get(INGOT) + " ingots, " + stock.get(IRON) + " iron, " + stock.get(COAL) + " coal");
    }

    private void counts(int sand, int gravel) {
        var stock = grid().getStorageService().getInventory().getAvailableStacks();
        h.assertTrue(inMachine(SAND) == sand && inMachine(GRAVEL) == 0 && stock.get(SAND) == 0
                && stock.get(GRAVEL) == gravel && shop().pending().isEmpty() && shop().remainders.isEmpty(),
                "Expected machine sand=" + sand + ", ME gravel=" + gravel + "; got machine sand/gravel="
                        + inMachine(SAND) + "/" + inMachine(GRAVEL) + ", ME=" + stock.get(SAND) + "/" + stock.get(GRAVEL));
    }
}
