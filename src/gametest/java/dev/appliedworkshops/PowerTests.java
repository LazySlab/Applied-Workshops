package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IAEPowerStorage;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.me.helpers.IGridConnectedBlockEntity;
import com.glodblock.github.appflux.common.AFSingletons;
import com.glodblock.github.appflux.common.me.key.FluxKey;
import com.glodblock.github.appflux.common.me.key.type.EnergyType;
import java.util.List;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PowerTests {
    @GameTest(template = "empty")
    public static void inductionCardUsesOnlyItsOwnSlot(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.busPage();
        var card = new ItemStack(AFSingletons.INDUCTION_CARD).getItem();
        h.assertTrue(menu.slots.size() == 39, "Missing induction slot");
        menu.setCarried(new ItemStack(card));
        h.assertTrue(AppliedWorkshops.message("invalid").equals(r.action(r.owner, "upgrade", 3, 1))
                && r.cardCount(card) == 1 && menu.getCarried().is(card), "Old request consumed induction card");
        r.clickCard(36, ClickType.PICKUP, card);
        h.assertTrue(!r.shop.crafts() && menu.getCarried().is(card), "Induction card entered crafting slot");
        r.clickCard(37, ClickType.PICKUP, card);
        h.assertTrue(!r.shop.fuzzy() && menu.getCarried().is(card), "Induction card entered fuzzy slot");
        r.clickCard(38, ClickType.PICKUP, card);
        h.assertTrue(menu.getCarried().isEmpty() && r.room.upgrades.get(3).is(card), "Induction slot not backed by room");
        r.shiftCard(38, false);
        h.assertTrue(r.owner.getInventory().countItem(card) == 1 && r.room.upgrades.get(3).isEmpty(), "Induction return failed");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void inductionOnlyCoversDeficit(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var pos = r.core.getBlockPos();
        r.level.setBlockAndUpdate(pos.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.level.setBlockAndUpdate(pos.east(), AEBlocks.DRIVE.block().defaultBlockState());
        var drive = (DriveBlockEntity) r.level.getBlockEntity(pos.east());
        drive.getInternalInventory().setItemDirect(0, new ItemStack(AFSingletons.FE_CELL_1k));
        var fe = FluxKey.of(EnergyType.FE);
        var network = r.core.network();
        var source = network.source();
        long stock = 100_000;
        h.startSequence().thenIdle(3).thenExecute(() -> upload(r)).thenWaitUntil(() -> {
            h.assertTrue(network.grid() != null && network.grid().getEnergyService().isNetworkPowered(), "ME offline");
            h.assertTrue(storage(r).insert(fe, stock, Actionable.SIMULATE, source) == stock, "Flux cell offline");
            h.assertTrue(r.room.powerDemand > 0, "No demand from first chamber");
        }).thenExecute(() -> {
            h.assertTrue(storage(r).insert(fe, stock, Actionable.MODULATE, source) == stock, "Flux deposit failed");
            r.owner.getInventory().add(new ItemStack(AFSingletons.INDUCTION_CARD));
            r.shiftCard(38, true);
            var first = battery(r, 0);
            int need = first.getMaxEnergyStored();
            h.assertTrue(need > 0 && r.room.powerDemand == need, "Six faces must count as one battery");
            h.assertTrue(input(r).receiveEnergy(need, false) == need, "Core rejected external FE");
        }).thenIdle(5).thenExecute(() -> {
            var first = battery(r, 0);
            h.assertTrue(first.getEnergyStored() == first.getMaxEnergyStored() && r.room.energy == 0,
                    "External FE did not reach the chamber");
            h.assertTrue(count(r) == stock, "Induction drew FE despite sufficient external power");
            r.shiftCard(38, false);
            upload(r);
        }).thenIdle(5).thenExecute(() -> {
            h.assertTrue(r.room.powerDemand > 0 && battery(r, 1).getEnergyStored() == 0 && count(r) == stock,
                    "Removing the card did not stop induction");
            h.assertTrue(input(r).receiveEnergy(400, false) == 400, "Core rejected partial supply");
            r.shiftCard(38, true);
        }).thenIdle(5).thenExecute(() -> {
            var second = battery(r, 1);
            h.assertTrue(second.getEnergyStored() == second.getMaxEnergyStored() && r.room.energy == 0,
                    "Induction failed to cover partial supply");
            h.assertTrue(count(r) == stock - second.getEnergyStored() + 400, "Incorrect deficit charged to ME");
            r.ok(CoreActions.execute(r.owner, r.core, "create", r.shop.id, 0, 0, "Second workshop"));
            upload(r, r.room.workshops.getLast());
        }).thenIdle(5).thenExecute(() -> {
            var other = r.room.workshops.getLast();
            h.assertTrue(other != r.shop && other.machines.size() == 1, "Expected a separate workshop");
            var third = battery(r, other, 0);
            h.assertTrue(third.getEnergyStored() == third.getMaxEnergyStored() && r.room.energy == 0,
                    "ME alone did not power an idle chamber");
            h.assertTrue(count(r) == stock - battery(r, 1).getEnergyStored() + 400 - third.getEnergyStored(),
                    "Unexpected inventory debit for ME-only power");
            cleanup(r);
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void twoIdleChambersShareScarcePower(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var sequence = h.startSequence().thenIdle(3).thenExecute(() -> {
            upload(r);
            upload(r);
        }).thenWaitUntil(() -> h.assertTrue(r.room.powerDemand > 0, "No FE demand"));
        for (int round = 1; round <= 6; round++) {
            int expected = round * 200;
            sequence.thenExecute(() -> h.assertTrue(input(r).receiveEnergy(400, false) == 400, "FE input refused"))
                    .thenIdle(2).thenExecute(() -> {
                        int a = battery(r, 0).getEnergyStored();
                        int b = battery(r, 1).getEnergyStored();
                        h.assertTrue(a == expected && b == expected && r.room.energy == 0,
                                "Uneven or duplicate FE delivery: " + a + "/" + b + ", expected " + expected);
                    });
        }
        sequence.thenExecute(() -> cleanup(r)).thenSucceed();
    }

    /** There is no FE at all. What was made for an ME network runs on that, whoever made it, and nobody else gets any of it. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theNetworkIsForItsOwn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var own = List.of("ae2:inscriber", "ae2:charger", "extendedae:ex_inscriber", "advanced_ae:reaction_chamber");
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        for (var id : own) rig.upload(id, tile -> {});
        rig.upload("mekanism:enrichment_chamber", tile -> {});
        h.startSequence().thenWaitUntil(rig::online).thenIdle(5).thenExecute(() -> {
            for (int i = 0; i < own.size(); i++) {
                var battery = (IAEPowerStorage) rig.tile(i);
                h.assertTrue(battery.getAEMaxPower() >= 1600 && battery.getAECurrentPower() == battery.getAEMaxPower() && !rig.w.machines.get(i).flat,
                        own.get(i) + " has " + battery.getAECurrentPower() + " of " + battery.getAEMaxPower() + " AE");
            }
            h.assertTrue(battery(rig.r, 4).getEnergyStored() == 0 && rig.w.machines.get(4).flat && rig.r.room.energy == 0, "The chamber has got " + battery(rig.r, 4).getEnergyStored() + " FE");
        }).thenSucceed();
    }

    /** A set may bring a network of its own. Its machines get theirs, but nobody fills up all of its cells. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theNetworkInsideStaysEmpty(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "ae2:energy_acceptor", "ae2:energy_cell", "ae2:controller", "ae2:inscriber");
        MarkTests.out(h, rig.w, tiles.get(3).getBlockPos());
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            var held = tiles.stream().map(tile -> ((IAEPowerStorage) tile).getAECurrentPower()).toList();
            h.assertTrue(((IGridConnectedBlockEntity) tiles.get(1)).getMainNode().getGrid() == ((IGridConnectedBlockEntity) tiles.get(3)).getMainNode().getGrid(), "They are not connected");
            h.assertTrue(held.subList(0, 3).equals(List.of(0.0, 0.0, 0.0)) && held.get(3) == 1600, "They hold " + held);
        }).thenSucceed();
    }

    /** The list and the machine say so when it has run dry, and how much it takes while there is some. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void whoHasNoPowerIsTold(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        h.startSequence().thenIdle(3).thenExecute(() -> upload(r)).thenIdle(3).thenExecute(() -> {
            h.assertTrue(selected(r).contains("flat"), "Nobody hears that it has no power");
            h.assertTrue(input(r).receiveEnergy(1000, false) == 1000, "FE input refused");
        }).thenIdle(2).thenExecute(() -> h.assertTrue(!selected(r).contains("flat"), "Flat although it was charged"))
                .thenWaitUntil(() -> h.assertTrue(r.shop.machines.getFirst().draws == 50, "It draws " + r.shop.machines.getFirst().draws))
                .thenIdle(21).thenExecute(() -> {
                    h.assertTrue(r.shop.machines.getFirst().draws == 0 && !selected(r).contains("flat"), "It still has something in its battery");
                    // What is left of it does not get one more piece done.
                    ((TileEntityMekanism) r.storage.getBlockEntity(r.shop.machines.getFirst().pos)).getEnergyContainers(null).getFirst().setEnergy(100);
                }).thenIdle(2).thenExecute(() -> {
                    h.assertTrue(selected(r).contains("flat"), "Nobody hears that it has run dry");
                    r.shop.machines.getFirst().openings(r.storage);
                    r.shop.machines.getFirst().worked(null);
                    h.assertTrue(!selected(r).contains("flat"), "Whatever still works needs no power");
                    cleanup(r);
                }).thenSucceed();
    }

    /** With good upgrades it eats most of its battery at once, but only every few ticks, and is filled up again each time. That is no shortage, and must not look like one. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aBigBiteIsNoShortage(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var sequence = h.startSequence().thenIdle(3).thenExecute(() -> upload(r)).thenIdle(2);
        Runnable cable = () -> input(r).receiveEnergy(Integer.MAX_VALUE, false), bite = () -> {
            var battery = ((TileEntityMekanism) r.storage.getBlockEntity(r.shop.machines.getFirst().pos)).getEnergyContainers(null).getFirst();
            battery.setEnergy(battery.getMaxEnergy() / 4);
        };
        for (int i = 0; i < 3; i++) sequence.thenExecute(cable).thenIdle(1);
        for (int tick = 0; tick < 12; tick++) {
            boolean eats = tick % 3 == 0;
            sequence.thenExecute(() -> {
                cable.run();
                if (eats) bite.run();
                int stored = 100 * battery(r, 0).getEnergyStored() / battery(r, 0).getMaxEnergyStored(), shown = charge(r);
                h.assertTrue((stored < 30) == eats && shown >= 99, "It has " + stored + "%, and the page says " + shown + "%");
            }).thenIdle(1);
        }
        sequence.thenExecute(() -> {
            r.room.energy = 0;
            bite.run();
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(charge(r) < 30, "Nobody fills it up any more, and the page says " + charge(r) + "%");
            cleanup(r);
        }).thenSucceed();
    }
    private static int charge(AssetTests.Rig r) {
        return CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0).getInt("power");
    }

    private static CompoundTag selected(AssetTests.Rig r) {
        return CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getCompound("selected");
    }

    private static void upload(AssetTests.Rig r) { upload(r, r.shop); }

    private static void upload(AssetTests.Rig r, Workshop target) {
        var block = MekanismBlocks.ENRICHMENT_CHAMBER;
        r.level.setBlockAndUpdate(r.top, block.defaultState());
        r.level.getBlockEntity(r.top).applyComponentsFromItemStack(block.asItem().getDefaultInstance());
        r.ok(MachineMover.upload(r.core, target, r.owner));
    }

    private static IEnergyStorage input(AssetTests.Rig r) {
        return r.level.getCapability(Capabilities.EnergyStorage.BLOCK, r.core.getBlockPos(), Direction.DOWN);
    }

    private static IEnergyStorage battery(AssetTests.Rig r, int index) {
        return battery(r, r.shop, index);
    }

    private static IEnergyStorage battery(AssetTests.Rig r, Workshop target, int index) {
        var machine = target.machines.get(index);
        for (var side : Direction.values()) {
            var port = r.storage.getCapability(Capabilities.EnergyStorage.BLOCK, machine.pos, side);
            if (port != null && port.canReceive()) return port;
        }
        throw new IllegalStateException("No sided FE capability on chamber " + index);
    }

    private static MEStorage storage(AssetTests.Rig r) {
        return r.core.network().grid().getStorageService().getInventory();
    }

    private static long count(AssetTests.Rig r) {
        return storage(r).getAvailableStacks().get(FluxKey.of(EnergyType.FE));
    }

    private static void cleanup(AssetTests.Rig r) {
        for (var shop : r.room.workshops) {
            while (!shop.machines.isEmpty()) {
                r.ok(MachineMover.withdraw(r.core, shop, shop.machines.getLast(), r.owner));
                r.level.removeBlock(r.top, false);
            }
        }
    }
}
