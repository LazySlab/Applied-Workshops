package dev.appliedworkshops;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.mojang.authlib.GameProfile;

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
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;

/** A standalone ME network. Only the removable bridge separates the room from the powered CPU and drive. */
final class AeOrderRig {
    static final BlockPos CORE = new BlockPos(5, 2, 5);
    private static final BlockPos BRIDGE = CORE.east();
    static final BlockPos DRIVE = BRIDGE.east();
    private static final BlockPos ENERGY = DRIVE.south();
    private static final BlockPos CPU = DRIVE.east();
    static final AEItemKey SAND = AEItemKey.of(Items.SAND);
    static final AEItemKey GRAVEL = AEItemKey.of(Items.GRAVEL);

    final GameTestHelper test;
    private final FakePlayer owner;
    final CoreBlockEntity core;
    final Workshop workshop = new Workshop("Enrichment");
    private final DriveBlockEntity drive;
    private final ServerLevel rooms;
    Machine machine;
    private Future<ICraftingPlan> calculation;
    ICraftingCPU cpu;
    private long supplied;

    AeOrderRig(GameTestHelper test) {
        this.test = test;
        rooms = Machine.level(test.getLevel());
        test.assertTrue(rooms != test.getLevel(), "Machine storage must be a separate dimension");
        owner = new FakePlayer(test.getLevel(), new GameProfile(UUID.randomUUID(), "WorkshopTester"));
        owner.setPos(test.absolutePos(CORE.south()).getCenter());
        test.setBlock(CORE, AppliedWorkshops.CORE.get());
        core = test.getBlockEntity(CORE);
        var room = Room.create(test.getLevel(), core.getBlockPos(), owner.getUUID());
        core.bind(room);
        room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        room.workshops.add(workshop);
        workshop.resize(1);
        workshop.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(SAND, 1)), List.of(new GenericStack(GRAVEL, 1))));
        // Use the new workshop's actual defaults with an unmodified machine.
        placeChamber();
        core.changed();
        test.setBlock(ENERGY, AEBlocks.CREATIVE_ENERGY_CELL.block());
        test.setBlock(CPU, AEBlocks.CRAFTING_STORAGE_1K.block());
        test.setBlock(DRIVE, AEBlocks.DRIVE.block());
        drive = test.getBlockEntity(DRIVE);
        drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        connect();
    }

    TileEntityEnrichmentChamber placeChamber() {
        test.setBlock(CORE.above(), MekanismBlocks.ENRICHMENT_CHAMBER.defaultState());
        TileEntityEnrichmentChamber placed = test.getBlockEntity(CORE.above());
        // setBlock skips BlockItem's placement step, including Mek's factory side configuration.
        placed.applyComponentsFromItemStack(MekanismBlocks.ENRICHMENT_CHAMBER.asItem().getDefaultInstance());
        return placed;
    }

    GameTestSequence startOrder() {
        // Retry only read-only checks. Stocking and submission must never run twice on a delayed tick.
        return test.startSequence().thenIdle(3)
                .thenExecute(this::upload)
                .thenWaitUntil(() -> assertReady(1))
                .thenExecute(() -> plan(SAND, GRAVEL, 1))
                .thenWaitUntil(this::assertCalculated)
                .thenExecute(() -> cpu = submit())
                .thenWaitUntil(this::assertProcessing);
    }

    void upload() {
        machine = uploadTo(workshop);
        // The initial core buffer is only 1,000 FE. Keep an external supply connected throughout processing.
        test.onEachTick(() -> {
            if (!core.isRemoved()) supplied += core.receiveEnergy(100_000, false);
        });
    }

    Machine uploadTo(Workshop target) {
        int before = target.machines.size();
        var error = MachineMover.upload(core, target, owner);
        test.assertTrue(error == null, "Upload failed: " + error);
        test.assertTrue(target.machines.size() == before + 1, "Expected one additional machine after upload");
        test.assertTrue(test.getBlockState(CORE.above()).isAir(), "Upload left a copy above the core");
        return target.machines.getLast();
    }

    IGrid grid() {
        var grid = drive.getMainNode().getGrid();
        test.assertTrue(grid != null && drive.getMainNode().isActive(), "Drive offline");
        return grid;
    }

    void assertReady(int cpus) {
        var grid = grid();
        test.assertTrue(workshop.online && core.network().grid() == grid, "Workshop has no channel on drive grid");
        var service = grid.getCraftingService();
        test.assertTrue(service.getCpus().size() == cpus, "Waiting for " + cpus + " independent CPUs");
        test.assertTrue(service.isCraftable(GRAVEL), "Processing pattern not published to ME");
        test.assertTrue(grid.getStorageService().getInventory().insert(SAND, 1, Actionable.SIMULATE,
                core.network().source()) == 1, "Waiting for item cell");
    }

    void plan(AEItemKey input, AEItemKey output, int count) {
        var grid = grid();
        var source = core.network().source();
        test.assertTrue(grid.getStorageService().getInventory().insert(input, count, Actionable.MODULATE, source) == count,
                "Could not stock " + input);
        calculation = grid.getCraftingService().beginCraftingCalculation(test.getLevel(), () -> source,
                output, count, CalculationStrategy.REPORT_MISSING_ITEMS);
    }

    void assertCalculated() {
        test.assertTrue(calculation.isDone(), "Waiting for AE2 calculation");
    }

    ICraftingCPU submit() {
        ICraftingPlan plan;
        try {
            plan = calculation.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (ExecutionException failed) {
            throw new IllegalStateException(failed.getCause());
        }
        test.assertTrue(!plan.simulation(), "Missing ingredients: " + plan.missingItems());
        var service = grid().getCraftingService();
        var cpu = service.getCpus().stream().filter(candidate -> !candidate.isBusy()).findFirst().orElseThrow();
        var result = service.submitJob(plan, null, cpu, false, core.network().source());
        test.assertTrue(result.successful() && cpu.isBusy(), "CPU refused order: " + result.errorCode());
        return cpu;
    }

    private TileEntityEnrichmentChamber chamber() {
        return chamber(machine);
    }

    TileEntityEnrichmentChamber chamber(Machine machine) {
        var tile = rooms.getBlockEntity(machine.pos);
        test.assertTrue(tile instanceof TileEntityEnrichmentChamber, "No enrichment chamber at " + machine.pos);
        return (TileEntityEnrichmentChamber) tile;
    }

    private int inMachine(AEItemKey key) {
        return inMachine(machine, key);
    }

    int inMachine(Machine machine, AEItemKey key) {
        return chamber(machine).getInventorySlots(null).stream().map(slot -> slot.getStack())
                .filter(stack -> stack.is(key.getItem())).mapToInt(stack -> stack.getCount()).sum();
    }

    private void assertProcessing() {
        var tile = chamber();
        if (tile.getOperatingTicks() == 0) {
            var stock = grid().getStorageService().getInventory().getAvailableStacks();
            test.fail("No Mek processing progress; sand=" + inMachine(SAND) + ", ME sand=" + stock.get(SAND)
                    + ", ME gravel=" + stock.get(GRAVEL) + ", pending=" + workshop.pending()
                    + ", machine energy=" + tile.getEnergyContainer().getEnergy() + ", supplied FE=" + supplied
                    + ", online=" + workshop.online + ", CPU=" + cpu.getJobStatus()
                    + ", requested gravel=" + grid().getCraftingService().getRequestedAmount(GRAVEL));
        }
        test.assertTrue(cpu.isBusy() && inMachine(SAND) == 1, "CPU must wait while the machine has the sand");
        assertStored(0);
    }

    void disconnect() {
        test.setBlock(BRIDGE, Blocks.AIR);
    }

    void connect() {
        test.setBlock(BRIDGE, AEBlocks.ENERGY_CELL.block());
    }

    void assertOutputHeld() {
        test.assertTrue(!workshop.online, "Disconnected workshop still online");
        test.assertTrue(inMachine(GRAVEL) == 1 && inMachine(SAND) == 0, "Waiting for offline gravel in chamber");
        test.assertTrue(cpu.isBusy(), "Order ended while output was still in the machine");
        assertStored(0);
    }

    void assertReturned() {
        test.assertTrue(workshop.online && core.network().grid() == grid(), "Workshop offline at return");
        test.assertTrue(!cpu.isBusy(), "CPU waiting for gravel; in chamber=" + inMachine(GRAVEL));
        assertStored(1);
        test.assertTrue(inMachine(SAND) == 0 && inMachine(GRAVEL) == 0, "Unexpected leftovers in chamber");
        test.assertTrue(workshop.pending().isEmpty() && workshop.remainders.isEmpty(), "Unexpected routed leftovers");
    }

    private void assertStored(long gravel) {
        var stock = grid().getStorageService().getInventory().getAvailableStacks();
        test.assertTrue(stock.get(SAND) == 0 && stock.get(GRAVEL) == gravel,
                "Expected zero sand and " + gravel + " gravel in ME, got " + stock.get(SAND) + "/" + stock.get(GRAVEL));
    }

    void withdraw(Workshop target, Machine machine) {
        var error = MachineMover.withdraw(core, target, machine, owner);
        test.assertTrue(error == null, "Withdraw failed: " + error);
        test.assertTrue(test.getBlockEntity(CORE.above()) instanceof TileEntityEnrichmentChamber,
                "Chamber not restored above core");
        test.assertTrue(rooms.isEmptyBlock(machine.pos) && !target.machines.contains(machine), "Withdraw left a copy");
        test.setBlock(CORE.above(), Blocks.AIR);
    }

    void withdrawAndClose() {
        withdraw(workshop, machine);
        test.assertTrue(workshop.machines.isEmpty(), "Expected an empty workshop after withdrawal");
        for (var pos : List.of(CORE, BRIDGE, CPU, DRIVE, ENERGY)) {
            test.setBlock(pos, Blocks.AIR);
        }
    }
}
