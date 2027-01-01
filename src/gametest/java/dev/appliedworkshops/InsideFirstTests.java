package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;
import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Several machines in an installation would take the same, and the player lets it into all of them. Then they take turns. But what he has written on one of them is for that one, even if it is busy. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class InsideFirstTests {
    private static final AEItemKey ORE = AEItemKey.of(Items.IRON_ORE), INGOT = AEItemKey.of(Items.IRON_INGOT), DUST = AEItemKey.of(AutoRig.item("mekanism:dust_iron")), RAW = AEItemKey.of(Items.RAW_IRON);
    private static final Direction[] ALL = Direction.values();

    /** The smelter takes ore just like the chamber does, and makes half as much of it. So it is written on the chamber, and waits until that has room. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void oreIsForTheChamber(GameTestHelper h) {
        var rig = new ResourceTests.Rig(h, "minecraft:furnace", List.of(new GenericStack(ORE, 8)), List.of(new GenericStack(INGOT, 16)), AEItems.ITEM_CELL_1K.stack());
        var t = busyLine(h, rig.owner);
        h.onEachTick(rig::power);
        var order = new ItemCpuOrder(rig);
        // What was in the chamber before counts as well: AE2 only waits for so many ingots.
        order.start(() -> lineGoesIn(t, rig.core, rig.w)).thenWaitUntil(() -> h.assertTrue(!order.cpu.isBusy() && rig.count(ORE) == 0 && rig.count(INGOT) >= 16,
                "Waiting for " + order.cpu.getJobStatus() + ", ME has " + rig.count(INGOT))).thenSucceed();
    }

    /** Three chambers as one installation, and an order that asks for three ores at a time. Shared out, each could be left with one or two. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void eachGetsAWholeBatch(GameTestHelper h) {
        var rig = new ResourceTests.Rig(h, "minecraft:furnace", List.of(new GenericStack(ORE, 3)), List.of(new GenericStack(DUST, 6)), AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(3, 1, 1), rig.owner);
        for (int i = 0; i < 3; i++) machine(t, i, 0, "mekanism:enrichment_chamber", 0, Direction.NORTH, false, Direction.UP);
        IntSupplier push = () -> {
            var network = rig.core.network();
            for (int taken = 0; ; taken++) {
                var ores = new KeyCounter();
                ores.add(ORE, 3);
                if (!network.pushPattern(network.getAvailablePatterns().getFirst(), new KeyCounter[] {ores})) return taken;
            }
        };
        Supplier<List<Integer>> held = () -> IntStream.range(0, 3).mapToObj(i -> input(at(t, i, 0)).getStack().getCount()).toList();
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(t, rig.core, rig.w)).thenWaitUntil(rig::ready).thenExecute(() -> {
            var ores = new KeyCounter();
            ores.add(ORE, 3);
            var network = rig.core.network();
            for (int i = 0; i < 4; i++) h.assertTrue(network.pushPattern(network.getAvailablePatterns().getFirst(), new KeyCounter[] {ores}), "No room for number " + i);
            h.assertTrue(held.get().equals(List.of(6, 3, 3)), "They do not take turns: " + held.get());
            int more = push.getAsInt();
            h.assertTrue(more == 59 && held.get().equals(List.of(63, 63, 63)) && rig.w.pending().isEmpty(), "After " + more + " more they hold " + held.get() + ", with " + rig.w.pending() + " in line");
        }).thenSucceed();
    }

    /** The same without an order. What is crafted for it has to wait as well. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void suppliedOreIsForTheChamber(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = busyLine(h, rig.r.owner);
        rig.feed(0, 0, ORE, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(ORE, 8);
            lineGoesIn(t, rig.r.core, rig.w);
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(rig.count(ORE) == 8 && Routing.insertSupply(rig.r.core, rig.w, 0, ORE, 8, Actionable.SIMULATE) == 0, "It went somewhere");
            h.onEachTick(rig::power);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(ORE) < 8, "Waiting for room")).thenSucceed();
    }

    /** A chamber that is full, and a smelter that is not. It must never get any ore. */
    private static Inside busyLine(GameTestHelper h, ServerPlayer owner) {
        var t = new Inside(h, new Vec3i(3, 1, 1), owner);
        input(machine(t, 0, 0, "mekanism:enrichment_chamber", 8, Direction.WEST, true, Direction.EAST)).setStack(ORE.toStack(64));
        t.install(1, 0, 0, "mekanism:basic_logistical_transporter");
        machine(t, 2, 0, "mekanism:energized_smelter", 8, Direction.WEST, false, Direction.EAST, Direction.UP);
        h.onEachTick(() -> h.assertTrue(!ORE.matches(input(at(t, 2, 0)).getStack()), "The smelter got the ore"));
        return t;
    }
    private static void lineGoesIn(Inside t, CoreBlockEntity core, Workshop w) {
        goesIn(t, core, w);
        t.stored.marks.write(Marks.side(BlockPos.ZERO, Direction.WEST), ORE);
        w.marked(t.stored);
    }

    /** Whoever takes all of it has his turn, whatever kind of machine that is. But a crafter that is full of swords cannot tell, and nobody waits for that. Once it is empty it has its turn as well. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void whoeverTakesIt(GameTestHelper h) {
        var rig = ordered(h, pattern(of(INGOT, 1), of(RAW, 1)));
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:crafter", "minecraft:blast_furnace").stream().map(Container.class::cast).toList();
        named(rig);
        swords(tiles.get(1));
        var order = new Cpu(rig.r.core, INGOT, 9, 0, of(RAW, 1));
        Consumer<List<Integer>> holds = wanted -> {
            for (int i = 0; i < 3; i++) h.assertTrue(order.push(), "Nobody takes number " + i);
            var held = tiles.stream().map(tile -> tile.countItem(Items.RAW_IRON)).toList();
            h.assertTrue(held.equals(wanted), "They hold " + held + ", not " + wanted);
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> holds.accept(List.of(2, 0, 1))).thenExecute(tiles.get(1)::clearContent)
                .thenExecute(() -> holds.accept(List.of(3, 1, 2))).thenIdle(110).thenExecute(() -> holds.accept(List.of(4, 2, 3))).thenSucceed();
    }

    /** Who takes it is not found out again each time. But one that had no use for it may have one a moment later. If there is another one, which is full, it has a few seconds to say so. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void askedAgain(GameTestHelper h) {
        var lava = AEFluidKey.of(Fluids.LAVA);
        var rig = ordered(h, pattern(of(INGOT, 1), of(lava, 1000)));
        var tiles = sideBySide(rig, "mekanism:basic_fluid_tank", "minecraft:enchanting_table");
        var tank = ((TileEntityMekanism) tiles.getFirst()).getFluidTanks(null).getFirst();
        var other = new Tanks(n -> Tanks.OUT);
        other.connect(rig.r.storage, tiles.getLast().getBlockPos());
        other.room = 0;
        in(h, rig.w, tiles.getLast().getBlockPos());
        out(h, rig.w, Direction.DOWN, tiles.getLast().getBlockPos());
        var order = new Cpu(rig.r.core, INGOT, 4, 0, of(lava, 1000));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(!order.push(), "There is no room yet");
            other.room = Integer.MAX_VALUE;
            h.assertTrue(order.push() && other.amount(Tanks.IN) == 1000, "It still gets nothing");
            other.set(Tanks.IN, FluidStack.EMPTY);
            other.room = 0;
            in(h, rig.w, tiles.getFirst().getBlockPos());
            h.assertTrue(order.push() && tank.getFluidAmount() == 1000, "The tank has " + tank.getFluid());
            tank.setStack(lava.toStack(tank.getCapacity()));
            h.assertTrue(!order.push(), "It is full, and the other one takes nothing");
            other.room = Integer.MAX_VALUE;
        }).thenIdle(110).thenExecute(() -> h.assertTrue(order.push() && other.amount(Tanks.IN) == 1000, "The other one has got " + other.amount(Tanks.IN))).thenSucceed();
    }

    /** Only the mixer can take both, as far as anybody can tell, because it is full of sand. The furnace would take the ore and the tank the water, and nothing would become of that. So the order waits, however long that may be. And once it holds all that it can, the next one waits for it as well. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void theOnlyOneIsFull(GameTestHelper h) {
        var water = AEFluidKey.of(Fluids.WATER);
        var rig = ordered(h, pattern(of(INGOT, 1), of(RAW, 1), of(water, 1000)));
        var tiles = sideBySide(rig, "modern_industrialization:electric_mixer", "minecraft:furnace", "mekanism:basic_fluid_tank");
        BlockPos mixer = tiles.getFirst().getBlockPos();
        in(h, rig.w, tiles.stream().map(BlockEntity::getBlockPos).toArray(BlockPos[]::new));
        out(h, rig.w, Direction.DOWN, tiles.get(1).getBlockPos());
        var items = rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, mixer, Direction.UP);
        for (int slot = 0; slot < items.getSlots(); slot++) items.insertItem(slot, new ItemStack(Items.SAND, 64), false);
        var order = new Cpu(rig.r.core, INGOT, 1, 0, of(RAW, 1), of(water, 1000));
        h.startSequence().thenWaitUntil(rig::online).thenExecuteFor(1500, () -> h.assertTrue(!order.push(), "Somebody has got it")).thenExecute(() -> {
            var told = Routing.refused(rig.r.core, rig.w, rig.w.machines.getFirst(), 0);
            h.assertTrue(RAW.equals(told), "The page says that it waits for " + told);
            rig.r.storage.removeBlock(mixer, false);
            rig.put(mixer, 0, 0, 0, AutoRig.block("modern_industrialization:electric_mixer").defaultBlockState());
        }).thenWaitUntil(() -> h.assertTrue(order.push(), "It is empty now, and gets nothing")).thenExecute(() -> {
            for (int i = 0; i < 100; i++) order.push(); // Now it is full of that.
            h.assertTrue(rig.w.pending().isEmpty() && ((Container) tiles.get(1)).isEmpty() && ((TileEntityMekanism) tiles.getLast()).getFluidTanks(null).getFirst().isEmpty(), "The others have got some of it");
        }).thenSucceed();
    }

    /** There is water in both of them, so nobody can tell whether they take lava, and the order waits for the first one to be empty. Then that says no. So it is there for water again, and the order waits for the other one. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void emptyAndItTakesNone(GameTestHelper h) {
        AEFluidKey lava = AEFluidKey.of(Fluids.LAVA), water = AEFluidKey.of(Fluids.WATER);
        var copper = AEItemKey.of(Items.COPPER_INGOT);
        var rig = ordered(h, pattern(of(INGOT, 1), of(lava, 1000)), pattern(of(copper, 1), of(water, 1000)));
        var tiles = sideBySide(rig, "minecraft:enchanting_table", "mekanism:basic_fluid_tank", "minecraft:barrel");
        BlockPos first = tiles.getFirst().getBlockPos(), second = tiles.get(1).getBlockPos();
        var tank = ((TileEntityMekanism) tiles.get(1)).getFluidTanks(null).getFirst();
        var other = new Tanks(n -> Tanks.OUT) { @Override public int fill(FluidStack stack, FluidAction action) { return stack.is(Fluids.WATER) ? super.fill(stack, action) : 0; } };
        other.connect(rig.r.storage, first);
        other.set(Tanks.IN, water.toStack(1000));
        tank.setStack(water.toStack(1000));
        in(h, rig.w, first, second);
        out(h, rig.w, tiles.getLast().getBlockPos());
        Cpu lavas = new Cpu(rig.r.core, INGOT, 1, 0, of(lava, 1000)), waters = new Cpu(rig.r.core, copper, 1, 0, of(water, 1000));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(!lavas.push(), "It goes into water");
            other.set(Tanks.IN, FluidStack.EMPTY);
            for (int i = 0; i < 2; i++) h.assertTrue(!lavas.push(), "It goes where only water belongs");
            h.assertTrue(waters.push() && other.amount(Tanks.IN) == 1000, "The first one is still kept empty, and the water is in the other one: " + tank.getFluid());
            tank.setStack(FluidStack.EMPTY);
            h.assertTrue(lavas.push() && lava.matches(tank.getFluid()), "The other one has " + tank.getFluid());
        }).thenSucceed();
    }

    /** Nobody takes both, so each goes where it belongs. Two of them take the ore, and they take turns as well. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void sharedOutInTurns(GameTestHelper h) {
        var water = AEFluidKey.of(Fluids.WATER);
        var rig = ordered(h, pattern(of(INGOT, 1), of(RAW, 1), of(water, 1000)));
        var tiles = sideBySide(rig, "minecraft:furnace", "mekanism:basic_fluid_tank", "minecraft:blast_furnace");
        named(rig);
        in(h, rig.w, tiles.get(1).getBlockPos());
        var order = new Cpu(rig.r.core, INGOT, 4, 0, of(RAW, 1), of(water, 1000));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 0; i < 4; i++) h.assertTrue(order.push(), "Nobody takes number " + i);
            var held = Stream.of(tiles.getFirst(), tiles.getLast()).map(tile -> ((Container) tile).getItem(0).getCount()).toList();
            int tank = ((TileEntityMekanism) tiles.get(1)).getFluidTanks(null).getFirst().getFluidAmount();
            h.assertTrue(held.equals(List.of(2, 2)) && tank == 4000, "They hold " + held + ", and " + tank + " mB of water");
        }).thenSucceed();
    }
    private static void swords(Container crafter) { for (int slot = 0; slot < 9; slot++) crafter.setItem(slot, new ItemStack(Items.IRON_SWORD)); }

    /** The smelter would burn the redstone for power, which it gets from us anyway. The infuser cannot do without. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void redstoneIsNotForPower(GameTestHelper h) {
        var alloy = new GenericStack(AEItemKey.of(AutoRig.item("mekanism:alloy_infused")), 2);
        var rig = new ResourceTests.Rig(h, "minecraft:furnace", List.of(new GenericStack(AEItemKey.of(Items.RAW_COPPER), 2),
                new GenericStack(AEItemKey.of(Items.REDSTONE), 2)), List.of(alloy), AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(2, 1, 1), rig.owner);
        var smelter = machine(t, 0, 0, "mekanism:energized_smelter", 8, Direction.WEST, true, Direction.EAST);
        side(smelter, TransmissionType.ITEM, DataType.ENERGY, Direction.SOUTH);
        side(machine(t, 1, 0, "mekanism:metallurgic_infuser", 8, Direction.WEST, false, Direction.EAST), TransmissionType.ITEM, DataType.EXTRA, Direction.DOWN);
        // Charged by hand before, and busy for longer than this may take. Neither makes any difference.
        smelter.getInventorySlots(null).getLast().setStack(new ItemStack(Items.REDSTONE, 5));
        input(smelter).setStack(new ItemStack(Items.RAW_COPPER, 50));
        h.onEachTick(rig::power);
        var order = new ItemCpuOrder(rig);
        order.start(() -> goesIn(t, rig.core, rig.w)).thenWaitUntil(order::returned).thenSucceed();
    }

    /** It turns the redstone into a chemical first, and lets everybody have that back. There would be no end to it. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void infuserKeepsWhatItDissolved(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        var redstone = AEItemKey.of(Items.REDSTONE);
        var dissolved = MekanismKey.of(MekanismChemicals.REDSTONE.asStack(1));
        rig.feed(0, 0, redstone, 16);
        sideBySide(rig, "mekanism:metallurgic_infuser");
        PartTests.nameAll(h, rig.w, rig.w.machines.getFirst());
        h.startSequence().thenWaitUntil(() -> rig.online(dissolved)).thenExecute(() -> rig.stock(redstone, 2000)).thenIdle(300).thenExecute(() ->
                h.assertTrue(rig.count(dissolved) == 0 && rig.count(redstone) >= 1800, "Got " + rig.count(dissolved) + " mB back, redstone left: " + rig.count(redstone)))
                .thenSucceed();
    }

    /** Not every block that takes something has a block entity. It takes one at a time, and the furnace would bake the others. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void writtenOnAComposter(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var potatoes = AEItemKey.of(Items.POTATO);
        rig.feed(0, 0, potatoes, 0);
        var tiles = sideBySide(rig, "minecraft:composter", "minecraft:furnace");
        named(rig);
        rig.r.ok(MarkTests.only(rig, rig.w.machines.getFirst(), rig.w.machines.getFirst().pos, Direction.UP, potatoes));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(potatoes, 5)).thenWaitUntil(() -> h.assertTrue(rig.count(potatoes) == 0, "There are " + rig.count(potatoes) + " left"))
                .thenExecute(() -> h.assertTrue(((Container) tiles.getLast()).isEmpty(), "The furnace got some")).thenSucceed();
    }

    /** Hives of different wood are one kind of machine. And what flows is often used by more than one of a line. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void othersGetTheirs(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_64K.stack());
        var bottles = AEItemKey.of(Items.GLASS_BOTTLE);
        var water = AEFluidKey.of(Fluids.WATER);
        rig.feed(0, 0, bottles, 4);
        rig.feed(1, 0, water, 1000);
        var hives = sideBySide(rig, "productivebees:advanced_oak_beehive", "productivebees:advanced_birch_beehive");
        var mekanism = sideBySide(rig, "mekanism:electrolytic_separator", "mekanism:chemical_washer");
        named(rig);
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenExecute(() -> {
            rig.stock(bottles, 20);
            rig.stock(water, 10_000);
        }).thenIdle(20).thenExecute(() -> {
            for (var tile : hives) h.assertTrue(rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, tile.getBlockPos(), Direction.UP)
                    .getStackInSlot(0).getCount() == 4, "No bottles in " + tile);
            for (var tile : mekanism) h.assertTrue(((TileEntityConfigurableMachine) tile).getFluidTanks(null).stream().anyMatch(tank -> !tank.isEmpty()), "No water in " + tile);
        }).thenSucceed();
    }

    /** Both call anything valid. The macerator is full of raw copper when the first order for iron comes, and there is always more of it. So one of them has to be empty for once, and never again after that. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void ironWhileItIsFullOfCopper(GameTestHelper h) { ironAndCopper(h, "modern_industrialization:electric_macerator", "minecraft:crafter"); }
    /** Nobody ever takes the swords out of the crafter. It is asked first, and the order waits for a moment, but not for good. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void swordsInTheFirstOne(GameTestHelper h) { ironAndCopper(h, "minecraft:crafter", "modern_industrialization:electric_macerator"); }
    private static void ironAndCopper(GameTestHelper h, String... ids) {
        AEItemKey copper = AEItemKey.of(Items.RAW_COPPER), ironDust = AEItemKey.of(AutoRig.item("modern_industrialization:iron_dust")), copperDust = AEItemKey.of(AutoRig.item("modern_industrialization:copper_dust"));
        var rig = ordered(h, pattern(of(ironDust, 2), of(RAW, 1)), pattern(of(copperDust, 2), of(copper, 1)));
        for (var tile : sideBySide(rig, ids)) {
            in(h, rig.w, tile.getBlockPos());
            if (tile instanceof Container crafter) swords(crafter);
            else out(h, rig.w, tile.getBlockPos());
        }
        Cpu coppers = new Cpu(rig.r.core, copperDust, 2000, 15, of(copper, 1)), irons = new Cpu(rig.r.core, ironDust, 1, 0, of(RAW, 1));
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(coppers::tick)).thenIdle(100).thenExecute(() -> h.onEachTick(irons::tick))
                .thenWaitUntil(() -> h.assertTrue(rig.count(ironDust) > 0, irons.done + " sent, no iron dust yet, but " + rig.count(copperDust) + " of copper"))
                // The copper is back, and there is more iron.
                .thenIdle(20).thenExecuteFor(300, () -> h.assertTrue(!irons.push() && rig.w.machines.getFirst().parts(rig.r.storage).stream().noneMatch(part -> part.kept(AEItemKey.of(rig.w.patterns.get(1)), rig.r.storage.getGameTime())),
                        "Everybody knows by now that it takes iron, and still the copper has to wait")).thenSucceed();
    }

    private static AutoRig ordered(GameTestHelper h, ItemStack... patterns) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        rig.w.resize(1);
        for (int i = 0; i < patterns.length; i++) rig.w.patterns.set(i, patterns[i]);
        rig.r.core.network().patternsChanged();
        h.onEachTick(rig::power);
        return rig;
    }

    /** Whatever they take may go into all of them, and only the last one that gives anything is there to take something out of. */
    private static void goesIn(Inside t, CoreBlockEntity core, Workshop w) {
        t.goesIn(core, w);
        named(t.h, w, t.stored);
    }
    private static void named(AutoRig rig) { for (var set : rig.w.machines) named(rig.h, rig.w, set); }
    private static void named(GameTestHelper h, Workshop w, Machine set) {
        var all = set.parts(Machine.level(h.getLevel())).stream().map(part -> part.at).toArray(BlockPos[]::new);
        in(h, w, all);
        set.openings(Machine.level(h.getLevel())).stream().filter(o -> (o.offers & 42) != 0).map(o -> o.pos).reduce((before, last) -> last).ifPresent(last -> out(h, w, last));
    }

    static List<BlockEntity> sideBySide(AutoRig rig, String... ids) {
        var size = new Vec3i(ids.length, 1, 1);
        var at = rig.ground(size);
        var tiles = new ArrayList<BlockEntity>();
        for (int x = 0; x < ids.length; x++) {
            var block = AutoRig.block(ids[x]);
            rig.put(at, x, 0, 0, block.defaultBlockState());
            tiles.add(rig.r.storage.getBlockEntity(at.east(x)));
            if (tiles.get(x) != null) tiles.get(x).applyComponentsFromItemStack(new ItemStack(block));
        }
        rig.install(at, size, BlockPos.ZERO);
        return tiles;
    }

    static TileEntityConfigurableMachine at(RealSite t, int x, int y) { return (TileEntityConfigurableMachine) t.level().getBlockEntity(t.at(x, y, 0)); }

    /** Takes items from one side at most, and has them come out only where it says so. */
    static TileEntityConfigurableMachine machine(RealSite t, int x, int y, String id, int speed, Direction in, boolean eject, Direction... out) {
        t.install(x, y, 0, id);
        var machine = at(t, x, y);
        machine.getComponent().addUpgrades(Upgrade.SPEED, speed);
        side(machine, TransmissionType.ITEM, DataType.NONE, ALL);
        side(machine, TransmissionType.ITEM, DataType.OUTPUT, out);
        if (in != null) side(machine, TransmissionType.ITEM, DataType.INPUT, in);
        machine.getConfig().getConfig(TransmissionType.ITEM).setEjecting(eject);
        return machine;
    }

    static void side(TileEntityConfigurableMachine machine, TransmissionType what, DataType type, Direction... sides) {
        for (var side : sides) machine.getConfig().getConfig(what).setDataType(type, RelativeSide.fromDirections(machine.getDirection(), side));
    }

    static IInventorySlot input(TileEntityConfigurableMachine machine) {
        return machine.getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).findFirst().orElseThrow();
    }
}
