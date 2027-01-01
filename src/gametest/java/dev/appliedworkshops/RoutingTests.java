package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.parts.automation.StackWorldBehaviors;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import me.ramidzkh.mekae2.AMItems;
import mekanism.api.RelativeSide;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.TileEntityChemicalTank;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class RoutingTests {
    private static final AEItemKey SAND = AEItemKey.of(Items.SAND);
    private static final AEItemKey GLASS = AEItemKey.of(Items.GLASS);

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void providerRotatesSkipsFullAndHonorsBlocking(GameTestHelper h) {
        var line = new Line(h);
        var first = line.furnace();
        var second = line.furnace();
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            h.assertTrue(line.push() && line.push() && line.push(), "Provider refused an available furnace");
            line.sand(first, 8);
            line.sand(second, 4);
            second.setItem(0, new ItemStack(Items.SAND, 64));
            h.assertTrue(line.push(), "Full second furnace blocked the first");
            line.sand(first, 12);
            line.sand(second, 64);
            second.removeItemNoUpdate(0);
            line.r.shop.blocking = true;
            h.assertTrue(line.push(), "Empty furnace blocked");
            h.assertTrue(!line.push(), "Blocking allowed another batch into an occupied input");
            line.sand(first, 12);
            line.sand(second, 4);
            second.removeItemNoUpdate(0);
            h.assertTrue(line.push(), "Blocking failed to skip occupied first furnace");
            line.sand(first, 12);
            line.sand(second, 4);
            line.close();
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void partialBatchStaysOnOriginalMachine(GameTestHelper h) {
        var line = new Line(h);
        var first = line.furnace();
        var second = line.furnace();
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            h.assertTrue(line.push(67), "Partial batch not accepted");
            line.pending(3);
            line.sand(first, 64);
            h.assertTrue(line.push() && line.push(), "The first furnace held up the second");
            line.sand(second, 8);
            second.setItem(0, new ItemStack(Items.SAND, 64));
            h.assertTrue(!line.push(), "The first furnace accepted another job before settling its pending batch");
            second.removeItemNoUpdate(0);
            line.r.shop.blocking = true; // Never block a previously accepted batch.
        }).thenIdle(5).thenExecute(() -> {
            line.pending(3);
            line.sand(second, 0);
            first.removeItem(0, 1);
        }).thenWaitUntil(() -> line.pending(2)).thenExecute(() -> {
            line.sand(first, 64);
            line.sand(second, 0);
            first.removeItem(0, 5);
        }).thenWaitUntil(() -> line.pending(0)).thenIdle(5).thenExecute(() -> {
            line.sand(first, 61);
            line.sand(second, 0);
            h.assertTrue(line.me().getAvailableStacks().get(SAND) == 0, "Pending inputs leaked into ME");
            line.close();
        }).thenSucceed();
    }

    /** Whoever asks for more at once than fits into a slot would otherwise see one machine at work, and the others idle. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void everyMachineHasItsOwnQueue(GameTestHelper h) {
        var line = new Line(h);
        var furnaces = List.of(line.furnace(), line.furnace(), line.furnace());
        BooleanSupplier push = () -> line.push(192);
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            h.assertTrue(push.getAsBoolean() && push.getAsBoolean() && push.getAsBoolean(), "One machine keeps all others waiting");
            h.assertTrue(!push.getAsBoolean() && !line.push(), "There is no room for a fourth");
            for (var furnace : furnaces) line.sand(furnace, 64);
            h.assertTrue(line.r.shop.machines.stream().allMatch(m -> m.pending.equals(List.of(new GenericStack(SAND, 128)))), "On their way: " + line.r.shop.pending());
            furnaces.get(1).removeItem(0, 60);
        }).thenIdle(5).thenExecute(() -> {
            for (var furnace : furnaces) line.sand(furnace, 64);
            h.assertTrue(line.r.shop.machines.stream().map(m -> m.pending.get(0).amount()).toList().equals(List.of(128L, 68L, 128L)), "On their way: " + line.r.shop.pending());
            furnaces.forEach(furnace -> furnace.removeItemNoUpdate(0));
        }).thenIdle(5).thenExecute(() -> {
            for (var furnace : furnaces) line.sand(furnace, 64);
            furnaces.forEach(furnace -> furnace.removeItemNoUpdate(0));
        }).thenIdle(5).thenExecute(() -> {
            line.sand(furnaces.get(0), 64);
            line.sand(furnaces.get(1), 4);
            line.sand(furnaces.get(2), 64);
            line.close();
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void bottomExtractionLeavesInputAndFuelAlone(GameTestHelper h) {
        var line = new Line(h);
        var furnace = line.furnace();
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            furnace.setItem(0, new ItemStack(Items.SAND, 6));
            furnace.setItem(1, new ItemStack(Items.COAL, 3));
            furnace.setItem(2, new ItemStack(Items.GLASS, 7));
            // No intervening furnace tick: burning a fuel item must not mask an erroneous extraction.
            Routing.tick(line.r.core);
            Routing.tick(line.r.core);
            var stored = line.me().getAvailableStacks();
            h.assertTrue(stored.get(GLASS) == 7 && furnace.getItem(2).isEmpty(), "Glass missing or duplicated");
            h.assertTrue(stored.get(SAND) == 0 && stored.get(AEItemKey.of(Items.COAL)) == 0
                    && furnace.getItem(1).getCount() == 3, "Furnace input or fuel extracted through bottom");
            line.sand(furnace, 6);
            line.close();
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void machineEjectsThroughPortExactlyOnce(GameTestHelper h) {
        Ejection.run(h);
    }

    /** Each kind of chemicals looks for a port of its own kind. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void tanksEjectThroughPortExactlyOnce(GameTestHelper h) {
        var line = new Line(h);
        var r = line.r;
        line.drive.getInternalInventory().setItemDirect(1, AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        Arrays.fill(r.shop.faces, 0);
        r.level.setBlockAndUpdate(r.top, MekanismBlocks.BASIC_CHEMICAL_TANK.getBlock().defaultBlockState());
        var machine = r.upload();
        var tile = (TileEntityChemicalTank) r.storage.getBlockEntity(machine.pos);
        h.startSequence().thenWaitUntil(line::ready).thenWaitUntil(() -> h.assertTrue(line.me().insert(GenericMachineTests.OXYGEN, 1, Actionable.SIMULATE, r.core.network().source()) == 1, "Waiting for the cell")).thenExecute(() -> {
            for (var key : List.of(GenericMachineTests.OXYGEN, GenericMachineTests.CARBON, GenericMachineTests.RED, GenericMachineTests.SLURRY)) {
                r.shop.faces[0] = 0;
                var inside = StackWorldBehaviors.createExternalStorageStrategies(r.storage, machine.pos, machine.side(4)).get(key.getType()).createWrapper(false, () -> {});
                h.assertTrue(inside.insert(key, 700, Actionable.MODULATE, IActionSource.empty()) == 700, "No room for " + key);
                for (int i = 0; i < 40; i++) tile.getEjector().tickServer();
                h.assertTrue(inside.getAvailableStacks().get(key) == 700 && line.me().getAvailableStacks().get(key) == 0, "A closed side takes " + key);
                r.shop.faces[0] = 32;
                for (int i = 0; i < 40; i++) tile.getEjector().tickServer();
                h.assertTrue(inside.getAvailableStacks().isEmpty() && line.me().getAvailableStacks().get(key) == 700, "In the tank there is " + inside.getAvailableStacks().get(key) + " of " + key + " and in the network " + line.me().getAvailableStacks().get(key));
                Routing.tick(r.core);
                h.assertTrue(line.me().getAvailableStacks().get(key) == 700, "Once more when we came by: " + key);
            }
            line.close();
        }).thenSucceed();
    }

    private static final class Ejection {
        static void run(GameTestHelper h) {
            var line = new Line(h);
            var r = line.r;
            Arrays.fill(r.shop.faces, 0);
            r.level.setBlockAndUpdate(r.top, MekanismBlocks.ENRICHMENT_CHAMBER.getBlock().defaultBlockState());
            var machine = r.upload();
            var tile = (TileEntityEnrichmentChamber) r.storage.getBlockEntity(machine.pos);
            var config = tile.getConfig().getConfig(TransmissionType.ITEM);
            config.setDataType(DataType.OUTPUT, RelativeSide.FRONT);
            config.setEjecting(true);
            var output = tile.getInventorySlots(null).stream().filter(OutputInventorySlot.class::isInstance)
                    .findFirst().orElseThrow();
            h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
                output.setStack(new ItemStack(Items.GRAVEL, 7));
                for (int i = 0; i < 40; i++) tile.getEjector().tickServer();
                var gravel = AEItemKey.of(Items.GRAVEL);
                h.assertTrue(output.getStack().getCount() == 7 && line.me().getAvailableStacks().get(gravel) == 0,
                        "Disabled port accepted gravel");
                // Synchronous ejector ticks only. Polling cannot accidentally satisfy this assertion.
                r.shop.faces[0] = 2;
                for (int i = 0; i < 40; i++) tile.getEjector().tickServer();
                h.assertTrue(output.getStack().isEmpty() && line.me().getAvailableStacks().get(gravel) == 7,
                        "Machine failed to eject through its front port");
                Routing.tick(r.core);
                h.assertTrue(line.me().getAvailableStacks().get(gravel) == 7, "Polling duplicated ejected gravel");
                line.close();
            }).thenSucceed();
        }
    }

    private static final class Line {
        final AssetTests.Rig r;
        final DriveBlockEntity drive;

        Line(GameTestHelper h) {
            r = new AssetTests.Rig(h);
            r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem()));
            r.act("provider", 0, 1);
            r.owner.containerMenu.setCarried(PatternDetailsHelper.encodeProcessingPattern(
                    new GenericStack[] {new GenericStack(SAND, 4)}, new GenericStack[] {new GenericStack(GLASS, 4)}));
            r.act("pattern", 0, 0);
            Arrays.fill(r.shop.faces, 0);
            r.shop.faces[4] = 1;
            r.shop.faces[5] = 2;
            var pos = r.core.getBlockPos().east();
            r.level.setBlockAndUpdate(pos.south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos, AEBlocks.DRIVE.block().defaultBlockState());
            drive = (DriveBlockEntity) r.level.getBlockEntity(pos);
            drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        }

        FurnaceBlockEntity furnace() {
            r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
            return (FurnaceBlockEntity) r.storage.getBlockEntity(r.shop.machines.get(r.shop.machines.size() - 1).pos);
        }

        MEStorage me() {
            var grid = r.core.network().grid();
            r.h.assertTrue(grid != null && drive.getMainNode().isActive() && drive.getMainNode().getGrid() == grid,
                    "Waiting for ME drive");
            return grid.getStorageService().getInventory();
        }

        void ready() {
            var network = r.core.network();
            r.h.assertTrue(r.shop.online && !network.isBusy() && network.getAvailablePatterns().size() == 1,
                    "Waiting for provider and pattern");
            r.h.assertTrue(me().insert(GLASS, 7, Actionable.SIMULATE, network.source()) == 7, "Waiting for cell");
        }

        boolean push() {
            var network = r.core.network();
            var items = new KeyCounter();
            items.add(SAND, 4);
            return network.pushPattern(network.getAvailablePatterns().get(0), new KeyCounter[] { items });
        }

        /** More than a furnace holds goes in bit by bit. */
        boolean push(int sand) {
            var pattern = PatternDetailsHelper.decodePattern(PatternDetailsHelper.encodeProcessingPattern(
                    new GenericStack[] {new GenericStack(SAND, sand)}, new GenericStack[] {new GenericStack(GLASS, sand)}), r.h.getLevel());
            var items = new KeyCounter();
            items.add(SAND, sand);
            return Routing.push(r.core, r.shop, pattern, new KeyCounter[] {items});
        }

        void sand(FurnaceBlockEntity machine, int count) {
            var input = machine.getItem(0);
            r.h.assertTrue(count == 0 ? input.isEmpty() : input.is(Items.SAND) && input.getCount() == count,
                    "Expected " + count + " sand, got " + input);
        }

        void pending(int count) {
            var w = r.shop;
            var expected = count == 0 ? List.of() : List.of(new GenericStack(SAND, count));
            r.h.assertTrue(w.machines.get(0).pending.equals(expected) && w.pending().equals(expected), "Unexpected pending batch: " + w.pending());
        }

        void close() {
            r.h.assertTrue(r.shop.pending().isEmpty() && r.shop.remainders.isEmpty(), "Unsettled resources");
            while (r.shop.machines.size() > 1) {
                r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.get(r.shop.machines.size() - 1), r.owner));
                r.level.removeBlock(r.top, false);
            }
            r.withdraw(r.shop.machines.get(0));
        }
    }
}
