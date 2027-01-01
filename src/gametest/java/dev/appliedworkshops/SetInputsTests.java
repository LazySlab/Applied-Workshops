package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import blusunrize.immersiveengineering.api.multiblocks.TemplateMultiblock;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import blusunrize.immersiveengineering.common.blocks.multiblocks.logic.RefineryLogic;
import blusunrize.immersiveengineering.common.blocks.multiblocks.logic.arcfurnace.ArcFurnaceLogic;
import blusunrize.immersiveengineering.common.blocks.wooden.SorterBlockEntity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.block.attribute.AttributeStateBoilerValveMode;
import mekanism.common.block.attribute.AttributeStateBoilerValveMode.BoilerValveMode;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.multiblock.TileEntityBoilerCasing;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemStackHandler;

/** Sets that take things in more than one place, and not the same everywhere. What else has been tried is in docs/research/set-inputs.md. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SetInputsTests {
    static final String IE = "immersiveengineering:", MA = "mysticalagriculture:";
    private static final int ITEMS = 0, FLUIDS = 1, CHEMICALS = 2, IN = 1, OUT = 2, BOTH = 3;
    /** Where the stand-ins for multiblocks with hatches have the first of those, and where the second. The products come out below. */
    private static final Direction FIRST = Direction.NORTH, SECOND = Direction.SOUTH;
    /** The arc furnace's, in its template. The other one is for additives, and what it makes comes out in front. */
    static final BlockPos MAIN_PORT = new BlockPos(1, 3, 2), OTHER_PORT = new BlockPos(3, 3, 2), FRONT = new BlockPos(2, 0, 4);

    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnace(GameTestHelper h) { arcFurnace(h, Rotation.NONE, false); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceMirrored(GameTestHelper h) { arcFurnace(h, Rotation.NONE, true); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceRight(GameTestHelper h) { arcFurnace(h, Rotation.CLOCKWISE_90, false); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceRightMirrored(GameTestHelper h) { arcFurnace(h, Rotation.CLOCKWISE_90, true); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceBack(GameTestHelper h) { arcFurnace(h, Rotation.CLOCKWISE_180, false); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceBackMirrored(GameTestHelper h) { arcFurnace(h, Rotation.CLOCKWISE_180, true); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceLeft(GameTestHelper h) { arcFurnace(h, Rotation.COUNTERCLOCKWISE_90, false); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void arcFurnaceLeftMirrored(GameTestHelper h) { arcFurnace(h, Rotation.COUNTERCLOCKWISE_90, true); }

    /**
     * Which port comes first depends on where it faces. Either of them takes anything, and what is in the wrong one never comes out again. So for ore only the
     * main port is marked. An alloy needs the right thing in both, and that is written on them.
     */
    private static void arcFurnace(GameTestHelper h, Rotation turn, boolean mirrored) {
        var ore = new Trial(h, item("minecraft:gold_ingot", 2), item("minecraft:gold_ore", 1)).arcFurnace(turn, mirrored).mark(MAIN_PORT, Direction.UP, ITEMS, IN).stored(4).ordered(4);
        var steel = ore.next(item(IE + "ingot_steel", 1), item("minecraft:iron_ingot", 1), item(IE + "dust_coke", 1));
        steel.then(() -> {
            steel.write(MAIN_PORT, Direction.UP, steel.in[0].what());
            steel.write(OTHER_PORT, Direction.UP, steel.in[1].what());
            steel.stock(4);
        }).ordered(4).supplied(8, 4).done();
    }

    /** An alloy needs the right thing in either port, and neither of them is choosy. Two of the mod's own item routers on top tell them apart. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void arcFurnaceBelowItemRouters(GameTestHelper h) {
        var trial = new Trial(h, item(IE + "ingot_steel", 1), item("minecraft:iron_ingot", 1), item(IE + "dust_coke", 1)).arcFurnace(Rotation.NONE, false);
        for (int i = 0; i < 2; i++) {
            BlockPos at = (i == 0 ? MAIN_PORT : OTHER_PORT).above();
            trial.t.set(at.getX(), at.getY(), at.getZ(), AutoRig.block(IE + "sorter").defaultBlockState());
            var router = (SorterBlockEntity) trial.t.home.getBlockEntity(trial.t.origin.offset(at));
            router.filter.setStackInSlot(Direction.DOWN.ordinal() * SorterBlockEntity.FILTER_SLOTS_PER_SIDE, ((AEItemKey) trial.in[i].what()).toStack());
            trial.mark(at, Direction.UP, ITEMS, IN);
        }
        trial.stored(4).ordered(4).supplied(8, 4).done();
    }

    /** Two fluids on two sides, and it knows itself which tank is for which. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void refinery(GameTestHelper h) {
        var trial = new Trial(h, fluid(IE + "biodiesel", 2000), fluid(IE + "plantoil", 1000), fluid(IE + "ethanol", 1000)).form("refinery", Rotation.NONE, false)
                .mark(new BlockPos(0, 0, 1), Direction.WEST, FLUIDS, IN).mark(new BlockPos(4, 0, 1), Direction.EAST, FLUIDS, IN).mark(new BlockPos(2, 0, 2), Direction.SOUTH, FLUIDS, OUT);
        trial.<RefineryLogic.State>state().inventory.setStackInSlot(0, RealSite.item(IE + "dust_saltpeter"));
        trial.stored(2).ordered(2).supplied(2, 1).done();
    }

    /** Any item may lie in any of its slots. As long as there is a number to it, each of them gets its share. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void mixer(GameTestHelper h) { concrete(h).stored(4).ordered(4).supplied(8, 4).done(); }

    /** The network runs out of clay, and the other two would fill up all of the slots. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void mixerWithoutClay(GameTestHelper h) { concrete(h).stored(0).without(2, 1800, 4).steps.thenSucceed(); }

    private static Trial concrete(GameTestHelper h) {
        return new Trial(h, fluid(IE + "concrete", 500), item("minecraft:sand", 2), item("minecraft:gravel", 1), item("minecraft:clay_ball", 1), fluid("minecraft:water", 500)).form("mixer", Rotation.NONE, false)
                .mark(new BlockPos(1, 1, 0), Direction.NORTH, ITEMS, IN).mark(new BlockPos(0, 0, 1), Direction.WEST, FLUIDS, IN).mark(new BlockPos(1, 0, 2), Direction.SOUTH, FLUIDS, OUT);
    }

    /** One hatch with one slot for each of the two. An order brings both at once, so each of them finds a place, even when it is for more than goes in. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aHatchForEach(GameTestHelper h) { steelFrom(h, 1, 1, 1).stored(20).ordered(20).done(); }

    /** Not the same kind of hatch, but the same furnace. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void unlikeHatches(GameTestHelper h) { steelFrom(h, 1, 1, 2).stored(20).ordered(20).done(); }

    /** The supplies are named, and the boiler still has to come together. Until then nobody takes anything, not from a crafting CPU either, and nobody gives up on it. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aValveForEachSupply(GameTestHelper h) {
        var trial = boilers(h, 1).stored(4);
        trial.rig.w.bus = AEParts.EXPORT_BUS.stack();
        trial.then(() -> {
            trial.supply(0);
            h.assertTrue(Routing.insertSupply(trial.rig.r.core, trial.rig.w, 0, trial.in[0].what(), 1, Actionable.SIMULATE) == 0, "A valve takes what has just been made");
        }).steps.thenWaitUntil(() -> trial.made(4)).thenSucceed();
    }

    /** One hatch with two slots, marked on two sides, and nothing has moved for a while. So the first supply does not begin with just a taste. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aSlotForEachSupply(GameTestHelper h) {
        var trial = steelFrom(h, 1, 2).mark(BlockPos.ZERO, Direction.WEST, ITEMS, IN).stored(200);
        trial.steps.thenIdle(320).thenExecute(() -> trial.supply(0)).thenWaitUntil(() -> trial.made(5)).thenSucceed();
    }

    /** What belongs in each of them is written on it, and there is no iron for a while. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void writtenOnEachHatch(GameTestHelper h) { written(h).stored(0).without(1, 1800, 3).steps.thenSucceed(); }

    /** The order is there first. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void writtenAndAnOrderWaits(GameTestHelper h) { written(h).awaited(5).supplied(5, 0).done(); }

    private static Trial written(GameTestHelper h) { return steelFrom(h, 1, 1, 1).only(BlockPos.ZERO, FIRST, iron().what()).only(BlockPos.ZERO, SECOND, carbon().what()); }

    /** By the time that somebody writes it on them the carbon is where the iron should be. It gets used up, and then everything is right. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void writtenLater(GameTestHelper h) {
        var trial = steelFrom(h, 1, 1, 1).stored(20);
        trial.then(() -> trial.supply(1)).steps.thenWaitUntil(() -> trial.made(2));
        trial.then(() -> {
            trial.write(BlockPos.ZERO, FIRST, iron().what());
            trial.write(BlockPos.ZERO, SECOND, carbon().what());
        }).steps.thenWaitUntil(() -> trial.made(20)).thenSucceed();
    }

    /** One hatch for both of them, and for nothing else. They leave some room for each other as before. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void bothOnOneHatch(GameTestHelper h) {
        var trial = steelFrom(h, 1, 2).only(BlockPos.ZERO, FIRST, carbon().what()).only(BlockPos.ZERO, FIRST, iron().what()).stored(0);
        var dirt = AEItemKey.of(Items.DIRT);
        trial.then(() -> {
            trial.rig.stock(dirt, 100);
            trial.rig.feed(2, -1, dirt, 0);
        }).without(1, 1800, 2).then(() -> h.assertTrue(trial.rig.count(dirt) == 100, "It took some of the dirt")).steps.thenSucceed();
    }

    /** The network has no iron for a minute and a half. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aSlotIsLeftForTheIron(GameTestHelper h) { steelFrom(h, 1, 2).stored(0).without(1, 1800, 2).steps.thenSucceed(); }

    /** Two boilers side by side. The order is there first, and waits until they have come together: all of a batch is for one of them. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void anOrderWaitsForTwoBoilers(GameTestHelper h) { boilers(h, 2).awaited(5).done(); }

    /** The dropper next to the furnace takes just anything, and comes first in the box. But what goes in there is written on the hatches of the furnace. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void nextToADropper(GameTestHelper h) {
        var trial = steelFrom(h, 2, 1, 1);
        trial.marks.removeIf(mark -> mark.at.equals(BlockPos.ZERO));
        trial.t.set(0, 0, 0, Blocks.DROPPER.defaultBlockState());
        trial.main = new BlockPos(2, 0, 0);
        trial.mark(BlockPos.ZERO, Direction.UP, ITEMS, IN).only(trial.main, FIRST, iron().what()).only(trial.main, SECOND, carbon().what());
        trial.stored(5).ordered(5).supplied(10, 2).done();
    }

    /** Where each slot is locked to one of them no hatch fills up with what belongs in the other, even while the network is out of iron. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void lockedHatches(GameTestHelper h) {
        var trial = steelFrom(h, 1, 1, 1);
        trial.lock();
        trial.stored(0).without(1, 400, 3).steps.thenSucceed();
    }

    /** Two fluids and two tanks that take either, but as many of the first as it likes only once the second has one. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aTankForEachSupply(GameTestHelper h) {
        var trial = exchanger(h).stored(40);
        trial.then(() -> trial.supply(0)).steps.thenWaitUntil(() -> trial.made(40)).thenSucceed();
    }

    /** The lines of a factory take nothing but ore, so nobody has to keep one free for the gold that never comes. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everyLineOfAFactory(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var factory = (TileEntityConfigurableMachine) InsideFirstTests.sideBySide(rig, "mekanism:basic_smelting_factory").get(0);
        rig.feed(0, -1, item("minecraft:raw_iron", 1).what(), 1000);
        rig.feed(1, -1, item("minecraft:raw_gold", 1).what(), 1000);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            for (var way : List.of(IN, OUT)) {
                var port = set.openings(rig.r.storage).stream().filter(o -> (o.offers & way) != 0 && (way == IN) == (o.side == Direction.UP)).findFirst().orElseThrow();
                rig.r.ok(MarkTests.mark(rig, set, set.pos, port.side, ITEMS, way));
            }
            rig.stock(rig.w.supplies.get(0).key, 1000);
        }).thenWaitUntil(() -> {
            var held = factory.getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).map(slot -> slot.getStack().getCount()).toList();
            h.assertTrue(held.equals(List.of(64, 64, 64)), "The lines hold " + held);
        }).thenSucceed();
    }

    /** The same for what comes straight from a crafting CPU. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aTankIsLeftForTheSteam(GameTestHelper h) {
        var trial = exchanger(h).stored(0);
        var water = trial.in[1].what();
        trial.then(() -> trial.supply(0)).steps.thenIdle(60).thenExecute(() -> {
            for (int i = 0; i < 2; i++) Routing.insertSupply(trial.rig.r.core, trial.rig.w, 1, water, 1_000_000, Actionable.MODULATE);
            var full = trial.t.stored.openings(trial.t.rooms).stream().filter(o -> FedSlots.stored(o, water) > 0).map(o -> o.side).filter(List.of(FIRST, SECOND)::contains).distinct().toList();
            h.assertTrue(full.size() == 1, "There is water in " + full);
        }).thenSucceed();
    }

    /** Nothing stays in a condenser, so neither of them ever has any in there. That is no reason to throw in all there is. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void nothingIsLeftForNobody(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var in = List.of(AEItemKey.of(Items.STONE), AEItemKey.of(Items.DIRT));
        InsideFirstTests.sideBySide(rig, "ae2:condenser");
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.UP, ITEMS, IN));
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.DOWN, ITEMS, OUT));
            for (int i = 0; i < 2; i++) {
                rig.stock(in.get(i), 10_000);
                rig.feed(i, -1, in.get(i), 1000);
            }
        }).thenIdle(15).thenExecute(() -> {
            var gone = in.stream().map(key -> 10_000 - rig.count(key)).toList();
            h.assertTrue(gone.stream().allMatch(n -> n > 0 && n <= 128), "Gone at once: " + gone);
        }).thenSucceed();
    }

    /** The order is there first. In its first moments inside nobody can tell what the valves lead to, and it is not for either of them alone. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void anOrderWaitsForTheBoiler(GameTestHelper h) { boilers(h, 1).awaited(4).done(); }

    /** Two fluids, and written on each tank which one is for that. The second one is only written there once both are in use. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void writtenOnEachTank(GameTestHelper h) {
        var trial = exchanger(h);
        trial.only(BlockPos.ZERO, FIRST, trial.in[1].what()).awaited(4);
        trial.then(() -> trial.write(BlockPos.ZERO, SECOND, trial.in[0].what())).supplied(8, 0).done();
    }

    /** The same with fluids, and a tank for each. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void lockedTanks(GameTestHelper h) {
        var trial = exchanger(h);
        trial.lock();
        trial.stored(4).ordered(4).supplied(4, 0).done();
    }

    /** Eight pedestals that take anything, and the altar. It is not hard to tell what they all stand around, so what goes in the middle does not end up on one of those. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void infusionAltar(GameTestHelper h) { altar(h, new BlockPos(3, 1, 3)).stored(2).ordered(2).done(); }

    /** The same, but the player has clicked a pedestal first. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void aPedestalClickedFirst(GameTestHelper h) { altar(h, new BlockPos(3, 1, 0)).stored(2).ordered(2).done(); }

    /** By itself nobody could tell a supply which of the pedestals to lie on. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void whatLiesOnWhichPedestal(GameTestHelper h) {
        var trial = altar(h, new BlockPos(3, 1, 3));
        for (var mark : List.copyOf(trial.marks)) trial.only(mark.at, mark.side, trial.in[mark.way == BOTH ? 0 : mark.at.getX() % 3 == 0 ? 1 : 2].what());
        trial.stored(0).supplied(3, 0).done();
    }

    /** The altar has a second slot, for what comes out of it. So with only two kinds of things there would be one for each, but the other kind is still for the pedestals. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void notAllOfItInTheMiddle(GameTestHelper h) {
        var trial = altar(h, new BlockPos(3, 1, 3), item("minecraft:brick", 1), item("minecraft:stone", 1), item("minecraft:dirt", 4));
        trial.stored(0).then(() -> trial.pattern(Cpu.pattern(trial.out, trial.in))).steps.thenIdle(3).thenExecute(() ->
                h.assertTrue(new Cpu(trial.rig.r.core, trial.out.what(), 1, 0, trial.in).push(), "Nobody takes it")).thenIdle(5).thenExecute(() -> {
            var held = trial.marks.stream().map(mark -> trial.t.count(mark.at.getX(), 1, mark.at.getZ(), mark.way == BOTH ? Items.STONE : Items.DIRT)).toList();
            h.assertTrue(held.get(held.size() - 1) == 1 && held.stream().mapToInt(Integer::intValue).sum() == 5 && trial.rig.w.pending().isEmpty(), "On the pedestals and in the middle: " + held + ", in line " + trial.rig.w.pending());
        }).thenSucceed();
    }

    /** It does not matter what else there is in the box: a machine with something written on it, a barrel, or two of a kind. But where the pedestals could belong to either of two, nobody comes first. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void moreThanAnAltar(GameTestHelper h) {
        var stone = item("minecraft:stone", 1);
        var trial = altar(h, new BlockPos(3, 1, 3), item("minecraft:brick", 1), stone);
        BlockPos furnace = new BlockPos(0, 0, 0), barrel = new BlockPos(6, 0, 6);
        var tables = List.of(new BlockPos(0, 0, 6), new BlockPos(6, 0, 0));
        trial.t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        trial.t.set(6, 0, 6, Blocks.BARREL.defaultBlockState());
        for (var at : tables) {
            trial.t.set(at.getX(), at.getY(), at.getZ(), Blocks.ENCHANTING_TABLE.defaultBlockState());
            trial.lent.put(at, new Hatches(9, 0, 0, List.of(), List.of())); // They take anything, and make nothing of it.
            trial.mark(at, Direction.UP, ITEMS, IN);
        }
        Consumer<Integer> outside = left -> {
            var held = trial.marks.stream().map(mark -> trial.t.count(mark.at.getX(), mark.at.getY(), mark.at.getZ(), Items.STONE)).toList();
            h.assertTrue(trial.rig.count(stone.what()) == left && held.get(8) == 1, "On the pedestals, in the middle, on the tables and in the barrel: " + held);
        };
        trial.only(furnace, Direction.UP, iron().what()).mark(barrel, Direction.UP, ITEMS, IN).stored(20).then(() -> trial.supply(1)).steps.thenIdle(60).thenExecute(() -> outside.accept(19))
                .thenExecute(() -> trial.rig.r.ok(MarkTests.mark(trial.rig, trial.t.stored, trial.t.corner().offset(tables.get(0)), Direction.UP, ITEMS, 0))).thenIdle(60).thenExecute(() -> outside.accept(9)).thenSucceed();
    }

    /** Two blocks with two slots that take one at a time, over and over. All of the iron is for one of them, although that takes more than a tick, and the rest for the other. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void oneByOne(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "minecraft:enchanting_table", "minecraft:enchanting_table");
        var slots = tiles.stream().map(tile -> new OneByOne()).toList();
        for (int i = 0; i < 2; i++) Tanks.lend(tiles.get(i).getBlockPos(), slots.get(i));
        var product = AEItemKey.of(Items.OBSIDIAN);
        var in = new GenericStack[] {item("minecraft:iron_ingot", 300), item("minecraft:gold_ingot", 1), item("minecraft:copper_ingot", 1)};
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(new GenericStack(product, 1), in));
        rig.r.core.network().patternsChanged();
        var cpu = new Cpu(rig.r.core, product, 1, 0, in);
        long[] since = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            for (var tile : tiles) rig.r.ok(MarkTests.mark(rig, set, tile.getBlockPos(), Direction.UP, ITEMS, IN));
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.DOWN, ITEMS, OUT));
        }).thenWaitUntil(() -> {
            if (cpu.done == 0) since[0] = h.getTick();
            cpu.tick();
            h.assertTrue(cpu.done == 1 && rig.w.pending().isEmpty(), "Still waiting: " + rig.w.pending());
        }).thenExecute(() -> {
            var held = slots.stream().map(OneByOne::toString).toList();
            h.assertTrue(held.equals(List.of("150 minecraft:iron_ingot, 150 minecraft:iron_ingot", "1 minecraft:gold_ingot, 1 minecraft:copper_ingot")), "They hold " + held);
            h.assertTrue(h.getTick() - since[0] <= 4, "It took " + (h.getTick() - since[0]) + " ticks");
        }).thenSucceed();
    }

    /** Enchanting tables in the rooms borrow it. */
    private static final class OneByOne extends ItemStackHandler {
        OneByOne() { super(2); }

        @Override protected int getStackLimit(int slot, ItemStack stack) { return 1000; }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return stack.isEmpty() || !super.insertItem(slot, stack.copyWithCount(1), simulate).isEmpty() ? stack : stack.copyWithCount(stack.getCount() - 1);
        }

        @Override
        public String toString() { return stacks.stream().map(stack -> stack.getCount() + " " + BuiltInRegistries.ITEM.getKey(stack.getItem())).collect(Collectors.joining(", ")); }
    }

    /** Iron goes where it is written and nowhere else, gold and copper into the third block, and coal where nothing is written. It does not matter who was clicked first. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void allThatIsWritten(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "minecraft:dropper", "minecraft:enchanting_table", "minecraft:dropper");
        Tanks.lend(tiles.get(1).getBlockPos(), new OneByOne());
        AEKey iron = AEItemKey.of(Items.IRON_INGOT), gold = AEItemKey.of(Items.GOLD_INGOT), copper = AEItemKey.of(Items.COPPER_INGOT), coal = AEItemKey.of(Items.COAL);
        var batch = Stream.of(coal, copper, gold, iron).map(key -> new GenericStack(key, 1)).toArray(GenericStack[]::new);
        var product = AEItemKey.of(Items.OBSIDIAN);
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(new GenericStack(product, 1), batch));
        rig.r.core.network().patternsChanged();
        var cpu = new Cpu(rig.r.core, product, 1, 0, batch);
        Supplier<List<Set<AEKey>>> held = () -> tiles.stream().map(tile -> {
            var items = Caps.at(rig.r.storage, ForgeCapabilities.ITEM_HANDLER, tile.getBlockPos(), Direction.UP);
            return IntStream.range(0, items.getSlots()).mapToObj(items::getStackInSlot).filter(stack -> !stack.isEmpty()).map(AEItemKey::of).map(AEKey.class::cast).collect(Collectors.toSet());
        }).toList();
        var wanted = List.<Set<AEKey>>of(Set.of(iron), Set.of(coal), Set.of(gold, copper));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            rig.r.ok(MarkTests.only(rig, set, tiles.get(0).getBlockPos(), Direction.UP, iron));
            rig.r.ok(MarkTests.mark(rig, set, tiles.get(1).getBlockPos(), Direction.UP, ITEMS, IN));
            for (var key : List.of(gold, copper)) rig.r.ok(MarkTests.only(rig, set, tiles.get(2).getBlockPos(), Direction.UP, key));
            rig.r.ok(MarkTests.mark(rig, set, tiles.get(1).getBlockPos(), Direction.DOWN, ITEMS, OUT));
        }).thenWaitUntil(() -> {
            cpu.tick();
            h.assertTrue(cpu.done == 1 && rig.w.pending().isEmpty(), "Still waiting: " + rig.w.pending());
        }).thenExecute(() -> {
            h.assertTrue(held.get().equals(wanted), "After the order they hold " + held.get());
            for (int i = 0; i < batch.length; i++) {
                rig.stock(batch[i].what(), 1000);
                rig.feed(i, -1, batch[i].what(), 0);
            }
        }).thenWaitUntil(() -> h.assertTrue(Stream.of(batch).allMatch(stack -> rig.count(stack.what()) < 1000), "Not all of them went in"))
                .thenIdle(20).thenExecute(() -> h.assertTrue(held.get().equals(wanted), "With supplies they hold " + held.get())).thenSucceed();
    }

    /** Iron is written there, and that says nothing about liquids. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void eachTypeByItself(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var tile = InsideFirstTests.sideBySide(rig, "minecraft:enchanting_table").get(0);
        var machine = new Hatches(2, 1, 0, List.of(), List.of());
        machine.connect(rig.w.machines.get(0), tile.getBlockPos());
        var in = List.of(AEItemKey.of(Items.GOLD_INGOT), AEItemKey.of(Items.IRON_INGOT), AEFluidKey.of(Fluids.WATER));
        h.startSequence().thenWaitUntil(() -> rig.online(in.get(in.size() - 1))).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.UP, FLUIDS, IN));
            rig.r.ok(MarkTests.only(rig, set, set.pos, Direction.UP, in.get(1)));
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.DOWN, ITEMS, OUT));
            for (int i = 0; i < 3; i++) {
                rig.stock(in.get(i), 1000);
                rig.feed(i, -1, in.get(i), 10);
            }
        }).thenIdle(20).thenExecute(() -> {
            var held = in.stream().map(machine::held).toList();
            h.assertTrue(held.get(0) == 0 && held.get(1) > 0 && held.get(2) == 10, "Gold, iron and mB of water in it: " + held);
        }).thenSucceed();
    }

    /** Iron and gold have a place, and the coal has none. So the order waits, and says so, also while there is no room for the iron either. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void nowhereToGo(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "minecraft:dropper", "minecraft:dropper");
        var dropper = (Container) tiles.get(0);
        AEKey iron = AEItemKey.of(Items.IRON_INGOT), gold = AEItemKey.of(Items.GOLD_INGOT), coal = AEItemKey.of(Items.COAL);
        var batch = Stream.of(iron, gold, coal).map(key -> new GenericStack(key, 1)).toArray(GenericStack[]::new);
        var product = AEItemKey.of(Items.OBSIDIAN);
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(new GenericStack(product, 1), batch));
        rig.r.core.network().patternsChanged();
        var cpu = new Cpu(rig.r.core, product, 1, 0, batch);
        var set = rig.w.machines.get(0);
        Consumer<AEKey> waits = key -> {
            cpu.tick();
            h.assertTrue(cpu.done == 0 && Objects.equals(Routing.refused(rig.r.core, rig.w, set, 0), key), "Waits for " + Routing.refused(rig.r.core, rig.w, set, 0) + " and not for " + key);
            var shown = CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0);
            h.assertTrue(shown.getBoolean("closed") == (key == coal), "Whether there is a side for " + key + ": " + shown);
        };
        for (int i = 0; i < batch.length; i++) rig.feed(i, -1, batch[i].what(), 1);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.r.ok(MarkTests.only(rig, set, set.pos, Direction.UP, iron));
            rig.r.ok(MarkTests.only(rig, set, set.pos.east(), Direction.UP, gold));
            rig.r.ok(MarkTests.mark(rig, set, set.pos.east(), Direction.DOWN, ITEMS, OUT));
            h.assertTrue(rig.w.supplies.stream().filter(rule -> rule.key != null).map(rule -> Intake.fits(rig.r.storage, rig.w, rule)).toList().equals(List.of(true, true, false)), "Only the coal has no place");
        }).thenWaitUntil(() -> waits.accept(coal)).thenExecute(() -> {
            for (int slot = 0; slot < 9; slot++) dropper.setItem(slot, new ItemStack(Items.IRON_SWORD));
        }).thenIdle(20).thenExecute(() -> waits.accept(coal)).thenExecute(() -> rig.r.ok(MarkTests.only(rig, set, set.pos.east(), Direction.UP, coal)))
                .thenWaitUntil(() -> waits.accept(iron)).thenExecute(dropper::clearContent).thenWaitUntil(() -> {
                    cpu.tick();
                    h.assertTrue(cpu.done == 1 && rig.w.pending().isEmpty(), "Still waiting: " + rig.w.pending());
                }).thenSucceed();
    }

    /** By itself coal goes to the fire. But somebody may want to have it cooked. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void coalOnTop(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var furnace = (Container) InsideFirstTests.sideBySide(rig, "minecraft:furnace").get(0);
        var coal = AEItemKey.of(Items.COAL);
        rig.feed(0, -1, coal, 5);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var set = rig.w.machines.get(0);
            rig.stock(coal, 100);
            rig.r.ok(MarkTests.only(rig, set, set.pos, Direction.UP, coal));
            rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.DOWN, ITEMS, OUT));
        }).thenIdle(20).thenExecute(() -> h.assertTrue(furnace.getItem(0).getCount() == 5 && furnace.getItem(1).isEmpty(), "It holds " + furnace.getItem(0) + " and " + furnace.getItem(1))).thenSucceed();
    }

    /** Ore and coal are written on the barrel, so the furnace gets neither of them, although it would take both and comes before any barrel. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void writtenOnABarrel(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:barrel");
        BlockPos furnace = tiles.get(0).getBlockPos(), barrel = tiles.get(tiles.size() - 1).getBlockPos();
        var in = Stream.of(Items.RAW_IRON, Items.COAL, Items.RAW_GOLD).map(AEItemKey::of).toList();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            MarkTests.in(h, rig.w, furnace);
            for (var key : in.subList(0, 2)) rig.r.ok(MarkTests.only(rig, rig.w.machines.get(0), barrel, Direction.UP, key));
            MarkTests.out(h, rig.w, Direction.DOWN, furnace);
            for (int i = 0; i < 3; i++) rig.feed(i, -1, in.get(i), 4);
        }).thenWaitUntil(() -> h.assertTrue(Routing.insertSupply(rig.r.core, rig.w, 1, in.get(1), 9, Actionable.MODULATE) == 4, "What comes straight from a crafting CPU does not go in"))
                .thenExecute(() -> in.forEach(key -> rig.stock(key, 64))).thenIdle(40).thenExecute(() -> {
                    var held = tiles.stream().map(Container.class::cast).map(tile -> in.stream().map(key -> tile.countItem(key.getItem())).toList()).toList();
                    h.assertTrue(held.equals(List.of(List.of(0, 0, 4), List.of(4, 4, 0))), "They hold " + held);
                }).thenSucceed();
    }

    /** With a fuzzy card any sword will do where one is written, unless that very one is written somewhere else. Without the card, or in an order, it is another item. And what has gone in like that stays in there, even if things come out by the same side. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aWornSword(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = InsideFirstTests.sideBySide(rig, "minecraft:dropper", "minecraft:dropper", "minecraft:dropper");
        var swords = IntStream.range(0, 3).mapToObj(damage -> {
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(damage);
            return AEItemKey.of(sword);
        }).toList();
        Supplier<List<List<Integer>>> held = () -> tiles.stream().map(Container.class::cast).map(dropper -> IntStream.range(0, 9).mapToObj(dropper::getItem).filter(stack -> !stack.isEmpty())
                .map(ItemStack::getDamageValue).distinct().sorted().toList()).toList();
        var product = AEItemKey.of(Items.OBSIDIAN);
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(new GenericStack(product, 1), new GenericStack(swords.get(1), 1)));
        rig.r.core.network().patternsChanged();
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        var set = rig.w.machines.get(0);
        var cpu = new Cpu(rig.r.core, product, 1, 0, new GenericStack(swords.get(1), 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int x = 0; x < 3; x++) rig.r.ok(MarkTests.mark(rig, set, set.pos.east(x), Direction.UP, ITEMS, BOTH));
            rig.r.ok(MarkTests.only(rig, set, set.pos, Direction.UP, swords.get(0)));
            rig.r.ok(MarkTests.only(rig, set, set.pos.east(), Direction.UP, swords.get(2)));
        }).thenWaitUntil(() -> {
            cpu.tick();
            h.assertTrue(cpu.done == 1 && rig.w.pending().isEmpty(), "Still waiting: " + rig.w.pending());
        }).thenIdle(10).thenExecute(() -> {
            h.assertTrue(held.get().equals(List.of(List.of(), List.of(), List.of(1))), "After the order they hold " + held.get());
            ((Container) tiles.get(tiles.size() - 1)).clearContent();
            rig.stock(swords.get(2), 12);
            rig.feed(0, -1, swords.get(0), 0);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(swords.get(2)) == 3, "There are " + rig.count(swords.get(2)) + " left")).thenIdle(20).thenExecute(() -> {
            h.assertTrue(held.get().equals(List.of(List.of(), List.of(2), List.of())) && rig.count(swords.get(2)) == 3, "What has a place of its own lies in " + held.get());
            rig.stock(swords.get(1), 1);
        }).thenWaitUntil(() -> h.assertTrue(held.get().equals(List.of(List.of(1), List.of(2), List.of())), "With the card they hold " + held.get())).thenIdle(40).thenExecute(() -> {
            // It may be back within the same tick.
            h.assertTrue(set.idle(rig.r.storage) > 30, "Something has moved " + set.idle(rig.r.storage) + " ticks ago");
            tiles.forEach(tile -> ((Container) tile).clearContent());
            rig.w.cards.set(Workshop.FUZZY, ItemStack.EMPTY);
            rig.stock(swords.get(1), 1);
            rig.feed(0, -1, swords.get(1), 0);
        }).thenWaitUntil(() -> h.assertTrue(held.get().equals(List.of(List.of(), List.of(), List.of(1))), "Without the card they hold " + held.get())).thenSucceed();
    }

    static Trial altar(GameTestHelper h, BlockPos clicked) {
        return altar(h, clicked, item(MA + "absorption_i_augment", 1), item(MA + "unattuned_augment", 1), item("minecraft:golden_apple", 4), item(MA + "inferium_essence", 4));
    }
    private static Trial altar(GameTestHelper h, BlockPos clicked, GenericStack out, GenericStack... in) {
        var trial = new Trial(h, out, in);
        trial.t = new LooseItemsTests.Inside(h, new Vec3i(7, 2, 7), trial.rig.r.owner);
        trial.t.set(3, 0, 3, Blocks.REDSTONE_BLOCK.defaultBlockState()); // Or somebody would have to use a wand on it each time.
        trial.t.set(3, 1, 3, AutoRig.block(MA + "infusion_altar").defaultBlockState());
        for (int[] at : new int[][] {{0, 3}, {6, 3}, {3, 0}, {3, 6}, {5, 5}, {1, 1}, {5, 1}, {1, 5}}) {
            trial.t.set(at[0], 1, at[1], AutoRig.block(MA + "infusion_pedestal").defaultBlockState());
            trial.mark(new BlockPos(at[0], 1, at[1]), Direction.UP, ITEMS, IN);
        }
        trial.main = clicked;
        return trial.mark(new BlockPos(3, 1, 3), Direction.UP, ITEMS, BOTH);
    }

    /** A tank behind each of two sides, and either of them takes both liquids. */
    static Trial exchanger(GameTestHelper h) {
        return new Trial(h, fluid(IE + "creosote", 16_000), fluid("minecraft:lava", 2000), fluid("minecraft:water", 1000)).hatches(1, FLUIDS, 1, 1);
    }

    /** As many blast furnaces in a row, with a hatch or two for their ingredients, and so many slots in each. */
    static Trial steelFrom(GameTestHelper h, int furnaces, int... slots) { return new Trial(h, steel(), carbon(), iron()).hatches(furnaces, ITEMS, slots); }

    /** As many of Mekanism's in a row. Any valve in front takes the water as well as the sodium, whose heat makes steam of that, once it is hot enough. */
    static Trial boilers(GameTestHelper h, int count) {
        return new Trial(h, gas(MekanismGases.STEAM.getStack(1), 1000), fluid("minecraft:water", 1000), gas(MekanismGases.SUPERHEATED_SODIUM.getStack(1), 60_000)).boilers(count);
    }

    static GenericStack item(String id, long amount) { return new GenericStack(AEItemKey.of(AutoRig.item(id)), amount); }
    static GenericStack fluid(String id, long amount) { return new GenericStack(AEFluidKey.of(BuiltInRegistries.FLUID.getOptional(new ResourceLocation(id)).orElseThrow()), amount); }
    static GenericStack gas(ChemicalStack<?> gas, long amount) { return new GenericStack(MekanismKey.of(gas), amount); }
    static GenericStack carbon() { return item(IE + "dust_coke", 1); }
    static GenericStack iron() { return item("mekanism:dust_iron", 4); }
    static GenericStack steel() { return item("mekanism:ingot_steel", 5); }

    /** A set that a player builds, a core with power and a CPU to take it, and what one batch of it takes and makes. */
    static final class Trial {
        /** What the player says about the side of a block, as it is in the template. */
        record Mark(BlockPos at, Direction side, int kind, int way) {}
        final GameTestHelper h;
        final AutoRig rig;
        final RealCpu cpu;
        final GenericStack out;
        final GenericStack[] in;
        final List<Mark> marks = new ArrayList<>();
        /** What the enchanting tables in it are good for. */
        private final Map<BlockPos, Hatches> lent = new HashMap<>();
        /** What he writes there. */
        private final List<Runnable> written = new ArrayList<>();
        /** It has been marked before, and now it has to come together again, as after every start of the game. A valve has nothing to mark until then. */
        private boolean apart;
        /** Before it goes in. */
        Runnable outside = () -> {};
        LooseItemsTests.Inside t;
        BlockPos main, shift = BlockPos.ZERO;
        Rotation turn = Rotation.NONE;
        Mirror mirror = Mirror.NONE;
        long due;
        GameTestSequence steps;

        Trial(GameTestHelper h, GenericStack out, GenericStack... in) {
            this.h = h;
            this.out = out;
            this.in = in;
            rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack(), AEItems.FLUID_CELL_16K.stack(), AMItems.CHEMICAL_CELL_4K.get().getDefaultInstance());
            rig.r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
            rig.w.resize(1);
            cpu = new RealCpu(rig);
            h.onEachTick(rig::power);
        }

        /** The same set goes on with something else. */
        Trial next(GenericStack out, GenericStack... in) { return new Trial(this, out, in); }
        private Trial(Trial before, GenericStack out, GenericStack... in) {
            h = before.h;
            rig = before.rig;
            cpu = before.cpu;
            t = before.t;
            main = before.main;
            shift = before.shift;
            turn = before.turn;
            mirror = before.mirror;
            steps = before.steps;
            this.out = out;
            this.in = in;
        }

        /** Where that is, of what is there in the template. */
        BlockPos at(BlockPos template) { return TemplateMultiblock.getAbsoluteOffset(template, mirror, turn).offset(shift); }
        Direction side(Direction template) { return turn.rotate(mirror.mirror(template)); }
        Trial mark(BlockPos at, Direction side, int kind, int way) {
            marks.add(new Mark(at, side, kind, way));
            return this;
        }
        Trial only(BlockPos at, Direction side, AEKey what) {
            written.add(() -> write(at, side, what));
            return this;
        }
        void write(BlockPos at, Direction side, AEKey what) { rig.r.ok(MarkTests.only(rig, t.stored, t.corner().offset(at(at)), side(side), what)); }

        /** One of Immersive Engineering's, from its template, and formed with the hammer. */
        Trial form(String id, Rotation turn, boolean mirrored) {
            this.turn = turn;
            mirror = mirrored ? Mirror.FRONT_BACK : Mirror.NONE;
            var kind = (TemplateMultiblock) MultiblockHandler.getByUniqueName(new ResourceLocation(IE + "multiblocks/" + id));
            var size = kind.getSize(h.getLevel());
            BlockPos far = at(new BlockPos(size).offset(-1, -1, -1));
            shift = new BlockPos(-Math.min(0, far.getX()), 0, -Math.min(0, far.getZ()));
            t = new LooseItemsTests.Inside(h, new Vec3i(Math.abs(far.getX()) + 1, size.getY(), Math.abs(far.getZ()) + 1), rig.r.owner);
            for (var part : kind.getStructure(t.home)) t.home.setBlockAndUpdate(t.origin.offset(at(part.pos())), part.state().mirror(mirror).rotate(turn));
            BlockPos trigger = t.origin.offset(at(kind.getTriggerOffset()));
            var hammer = RealSite.item(IE + "hammer");
            t.player.setItemInHand(InteractionHand.MAIN_HAND, hammer);
            hammer.onItemUseFirst(new UseOnContext(t.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(trigger), side(Direction.SOUTH), trigger, false)));
            main = at(kind.getMasterFromOriginOffset());
            return this;
        }

        /** What the formed machine has on board. */
        @SuppressWarnings("unchecked")
        <S> S state() { return (S) ((IMultiblockBE<?>) t.home.getBlockEntity(t.origin.offset(main))).getHelper().getState(); }

        Trial arcFurnace(Rotation turn, boolean mirrored) {
            form("arcfurnace", turn, mirrored);
            for (int slot = 0; slot < 3; slot++) this.<ArcFurnaceLogic.State>state().inventory.setStackInSlot(ArcFurnaceLogic.FIRST_ELECTRODE_SLOT + slot, RealSite.item(IE + "graphite_electrode"));
            return mark(FRONT, Direction.SOUTH, ITEMS, OUT);
        }

        /** So many in a row, with a gap between them. The first hatch is in front and shows on the left as well, the second one is at the back, and what they make comes out below. */
        Trial hatches(int count, int kind, int... places) {
            t = new LooseItemsTests.Inside(h, new Vec3i(2 * count - 1, 1, 1), rig.r.owner);
            main = BlockPos.ZERO;
            int all = IntStream.of(places).sum();
            int[] none = {}, first = IntStream.range(0, places[0]).toArray(), second = IntStream.range(places[0], all).toArray();
            for (int i = 0; i < count; i++) {
                BlockPos at = new BlockPos(2 * i, 0, 0);
                var machine = kind == ITEMS ? new Hatches(all, 0, 60, List.of(out), List.of(in)) : new Hatches(0, all, 20, List.of(out), List.of(in));
                for (var side : List.of(FIRST, Direction.WEST)) machine.side(side, kind == ITEMS ? first : none, kind == ITEMS ? none : first);
                if (places.length > 1) machine.side(SECOND, kind == ITEMS ? second : none, kind == ITEMS ? none : second);
                machine.out(Direction.DOWN).runs(h);
                lent.put(at, machine);
                t.set(at.getX(), 0, 0, Blocks.ENCHANTING_TABLE.defaultBlockState());
                mark(at, FIRST, kind, IN).mark(at, Direction.DOWN, kind, OUT);
                if (places.length > 1) mark(at, SECOND, kind, IN);
            }
            return this;
        }

        /** The smallest there are: a heating element, a disperser above that, and one layer for the steam. Between two of them there has to be a gap, or neither is one. */
        Trial boilers(int count) {
            t = new LooseItemsTests.Inside(h, new Vec3i(4 * count - 1, 4, 3), rig.r.owner);
            main = BlockPos.ZERO;
            for (int i = 0; i < count; i++) {
                BlockPos corner = new BlockPos(4 * i, 0, 0), front = corner.offset(1, 1, 0), upper = corner.offset(1, 2, 0), back = corner.offset(1, 1, 2);
                for (BlockPos spot : BlockPos.betweenClosed(corner, corner.offset(2, 3, 2))) {
                    BlockPos at = spot.immutable();
                    boolean middle = at.getX() == corner.getX() + 1 && at.getZ() == 1;
                    var valve = AutoRig.block("mekanism:boiler_valve").defaultBlockState();
                    t.set(at.getX(), at.getY(), at.getZ(), at.equals(front) || at.equals(upper) ? valve : at.equals(back) ? valve.setValue(AttributeStateBoilerValveMode.modeProperty, BoilerValveMode.OUTPUT_STEAM)
                            : AutoRig.block("mekanism:" + (middle && at.getY() == 1 ? "superheating_element" : middle && at.getY() == 2 ? "pressure_disperser" : "boiler_casing")).defaultBlockState());
                }
                for (var valve : List.of(front, upper)) mark(valve, Direction.NORTH, FLUIDS, IN).mark(valve, Direction.NORTH, CHEMICALS, IN);
                mark(back, Direction.SOUTH, CHEMICALS, OUT);
            }
            apart = true;
            outside = () -> {
                for (int i = 0; i < count; i++) h.assertTrue(((TileEntityBoilerCasing) t.home.getBlockEntity(t.origin.east(4 * i))).getMultiblock().isFormed(), "The structure has not come together");
            };
            return this;
        }

        /** Each slot and each tank for one of the ingredients. */
        void lock() { lent.values().forEach(machine -> machine.locked = true); }

        void stock(int batches) { for (var stack : in) if (batches > 0) rig.stock(stack.what(), stack.amount() * batches); }
        void supply(long batches) { for (int i = 0; i < in.length; i++) rig.feed(i, -1, in[i].what(), in[i].amount() * batches); }
        void made(long batches) { h.assertTrue(rig.count(out.what()) >= out.amount() * batches, "Made " + rig.count(out.what()) + " of " + out.amount() * batches + " " + out.what()); }
        private void pattern(ItemStack pattern) {
            rig.w.patterns.set(0, pattern);
            rig.r.core.network().patternsChanged();
        }

        /** Whatever it is, the player marks what he wants to go in and come out. */
        private void goesIn() {
            outside.run();
            t.goesIn(rig.r.core, rig.w, t.origin.offset(main));
            lent.forEach((at, machine) -> { if (t.level().getBlockState(t.corner().offset(at)).is(Blocks.ENCHANTING_TABLE)) machine.connect(t.stored, t.corner().offset(at)); });
            for (var mark : marks) {
                if (!apart) rig.r.ok(MarkTests.mark(rig, t.stored, t.corner().offset(at(mark.at)), side(mark.side), mark.kind, mark.way));
                else {
                    int spot = Marks.side(at(mark.at), side(mark.side));
                    t.stored.marks.set(spot, mark.kind, mark.way);
                }
            }
            if (apart) rig.w.marked(t.stored);
            written.forEach(Runnable::run);
        }
        /** Mekanism only looks at the shape once in a while. */
        private GameTestSequence built() { return steps = h.startSequence().thenWaitUntil(() -> rig.online(in[0].what())).thenIdle(45); }

        /** Taken in, with what so many batches need in the network. */
        Trial stored(int batches) {
            built().thenExecute(() -> {
                goesIn();
                stock(batches);
            });
            return this;
        }

        Trial then(Runnable step) {
            steps.thenExecute(step);
            return this;
        }

        /** What is there is made into the product by an order. */
        Trial ordered(int batches) {
            due += batches;
            long all = due;
            then(() -> pattern(Cpu.pattern(out, in)));
            cpu.order(steps, out.what(), out.amount() * batches).thenWaitUntil(() -> made(all));
            return this;
        }

        /** The same, but the order is there first. */
        Trial awaited(int batches) {
            due += batches;
            built().thenExecute(() -> {
                stock(batches);
                pattern(Cpu.pattern(out, in));
            });
            cpu.order(steps, out.what(), out.amount() * batches).thenIdle(20).thenExecute(this::goesIn).thenWaitUntil(() -> made(batches));
            return this;
        }

        /** So many more without a pattern, with as much of everything in there as this many batches take, 0 for as much as fits. */
        Trial supplied(int batches, long kept) {
            due += batches;
            long all = due;
            then(() -> {
                pattern(ItemStack.EMPTY);
                stock(batches);
                supply(kept);
            });
            steps.thenWaitUntil(() -> made(all));
            return this;
        }

        /** There is plenty of everything but one, which only comes after so many ticks, and enough of that for so many batches. */
        Trial without(int late, int ticks, int batches) {
            then(() -> {
                for (int i = 0; i < in.length; i++) if (i != late) rig.stock(in[i].what(), 1000 * in[i].amount());
                supply(0);
            }).steps.thenIdle(ticks).thenExecute(() -> rig.stock(in[late].what(), batches * in[late].amount())).thenWaitUntil(() -> made(batches));
            return this;
        }

        /** All that was there has gone into the product, and there is no more of that than there should be. */
        void done() {
            steps.thenIdle(40).thenExecute(() -> {
                h.assertTrue(rig.count(out.what()) == due * out.amount(), rig.count(out.what()) + " instead of " + due * out.amount() + " " + out.what());
                for (var stack : in) h.assertTrue(rig.count(stack.what()) == 0, "Left over: " + rig.count(stack.what()) + " " + stack.what());
            }).thenSucceed();
        }
    }
}
