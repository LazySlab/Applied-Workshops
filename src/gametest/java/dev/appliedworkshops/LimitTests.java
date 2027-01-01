package dev.appliedworkshops;
import static dev.appliedworkshops.FeedTests.*;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import com.glodblock.github.appflux.common.me.key.FluxKey;
import com.glodblock.github.appflux.common.me.key.type.EnergyType;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.text.EnumColor;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.registries.MekanismGases;
import mekanism.common.registries.MekanismInfuseTypes;
import mekanism.common.registries.MekanismPigments;
import mekanism.common.registries.MekanismSlurries;
import mekanism.common.resource.PrimaryResource;
import mekanism.common.tile.TileEntityChemicalTank;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemHandlerHelper;

/** What a workshop without providers is told, and what its page shows. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class LimitTests {
    private static final AEItemKey WHEAT = AEItemKey.of(Items.WHEAT);

    @GameTest(template = "empty")
    public static void onlyWhatMachinesHandBackCanBeNamed(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.shop.bus = new ItemStack(Items.STICK); // Any stack unlocks the supply slots.
        var chemicals = Stream.of("gas 1 mekanism:hydrogen", "infusion 1 mekanism:carbon", "pigment 1 mekanism:red", "slurry 1 mekanism:dirty_iron").map(text -> AddonOrderTests.stack(h, text).what()).toList();
        for (String op : new String[] {"limit", "supply"}) {
            var power = FluxKey.of(EnergyType.FE);
            r.denied(CoreActions.execute(r.owner, r.core, op, r.shop.id, 0, 0, "1000", power));
            for (int i = 0; i < 4; i++) r.ok(CoreActions.execute(r.owner, r.core, op, r.shop.id, 1 + i, 0, "1000", chemicals.get(i)));
        }
        h.assertTrue(r.shop.limits.get(0).key == null && r.shop.supplies.get(0).key == null, "FE is not a product");
        for (int i = 0; i < 4; i++) h.assertTrue(chemicals.get(i).equals(r.shop.limits.get(1 + i).key) && chemicals.get(i).equals(r.shop.supplies.get(1 + i).key), "Chemicals are, but not " + chemicals.get(i));
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void pageShowsStockAndStoppedMachines(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var at = r.core.getBlockPos().east();
        r.level.setBlockAndUpdate(at.east(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.level.setBlockAndUpdate(at, AEBlocks.DRIVE.block().defaultBlockState());
        ((DriveBlockEntity) r.level.getBlockEntity(at)).getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        var named = wordy();
        h.assertTrue(!page(r).contains("limits") && !page(r).getCompound("selected").contains("running"),
                "An empty workshop makes nothing that could be limited");
        limit(r, 0, WHEAT, 100);
        limit(r, 1, AEFluidKey.of(Fluids.WATER), 2_500);
        limit(r, 2, AEItemKey.of(named), 7);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var machine = r.upload();
        h.assertTrue(!page(r).getBoolean("linked") && page(r).getCompound("selected").contains("running")
                && !entry(r, 0).contains("have"), "No network yet: " + page(r));
        h.startSequence().thenWaitUntil(() -> {
            var grid = r.core.network().grid();
            h.assertTrue(grid != null && grid.getStorageService().getInventory().insert(WHEAT, 64, Actionable.SIMULATE,
                    r.core.network().source()) == 64, "Waiting for the cell");
        }).thenExecute(() -> r.core.network().grid().getStorageService().getInventory().insert(WHEAT, 64, Actionable.MODULATE,
                r.core.network().source())).thenIdle(3).thenExecute(() -> {
            h.assertTrue(page(r).getBoolean("linked") && page(r).getList("limits", Tag.TAG_COMPOUND).size() == 9, "Wrong page " + page(r));
            h.assertTrue(entry(r, 0).getLong("have") == 64 && entry(r, 0).getLong("amount") == 100
                    && WHEAT.equals(key(r, entry(r, 0))), "Wrong stock " + entry(r, 0));
            h.assertTrue(entry(r, 1).contains("have") && entry(r, 1).getLong("have") == 0 && entry(r, 1).getLong("amount") == 2_500,
                    "Nothing in stock is an answer as well: " + entry(r, 1));
            h.assertTrue(WHEAT.equals(key(r, entry(r, 2))) && entry(r, 2).getLong("have") == 0, "The long name was sent or counted");
            h.assertTrue(entry(r, 3).isEmpty() && !shown(r).getBoolean("enough"), "Nothing set, nothing stopped");
            // Whoever is about to choose an amount gets to see how many there are, until he has.
            var menu = r.menu();
            for (AEKey asked : new AEKey[] {WHEAT, AEItemKey.of(Items.STICK), null}) {
                menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "stock", CoreMenu.NONE, 0, 0, "", asked));
                h.assertTrue(menu.view.contains("stock") == (asked != null) && menu.view.getLong("stock") == (asked == WHEAT ? 64 : 0), "Asked for " + asked + ": " + menu.view.get("stock"));
            }
            r.withdraw(machine);
        }).thenSucceed();
    }

    /** A furnace that is kept stocked: marked as soon as there is enough, and at work again once somebody takes some. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void furnaceStopsAtItsLimitAndGoesOn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey ore = AEItemKey.of(Items.RAW_IRON), iron = AEItemKey.of(Items.IRON_INGOT);
        rig.feed(0, 4, ore, 2);
        rig.limit(0, iron, 3);
        Runnable working = () -> h.assertTrue(!shown(rig.r).getBoolean("enough") && page(rig.r).getCompound("selected").getBoolean("running"),
                "Shown as resting or offline while it works");
        Runnable marked = () -> h.assertTrue(shown(rig.r).getBoolean("enough") && entry(rig.r, 0).getLong("have") >= 3, "Waiting for the mark");
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(ore, 64);
            rig.upload("minecraft:furnace", tile -> ((FurnaceBlockEntity) tile).setItem(1, new ItemStack(Items.COAL, 8)));
        }).thenIdle(5).thenExecute(working).thenWaitUntil(marked).thenExecute(() -> {
            h.assertTrue(rig.count(iron) == 3, "Stopped late: " + rig.count(iron));
            ((FurnaceBlockEntity) rig.tile(0)).setItem(0, ItemStack.EMPTY); // It has fuel left and would go on with these.
        }).thenIdle(250).thenExecute(() -> {
            marked.run();
            h.assertTrue(rig.count(iron) == 3 && ((FurnaceBlockEntity) rig.tile(0)).getItem(0).isEmpty(), "Still served");
            rig.take(iron, 2);
        }).thenIdle(25).thenExecute(working).thenWaitUntil(marked).thenExecute(() -> {
            h.assertTrue(rig.count(iron) >= 3, "Did not make up for what was taken");
            // The patterns take their place, and what nobody sees does not count.
            rig.w.resize(1);
            h.assertTrue(!page(rig.r).contains("limits"), "Next to patterns: " + page(rig.r));
            h.assertTrue(!page(rig.r).getCompound("selected").contains("running") && !shown(rig.r).getBoolean("enough"), "Shown as something else: " + page(rig.r));
        }).thenSucceed();
    }

    // The whole workshop stops, and goes on.

    /** Enough of the first one long before there is any of the second. Everything goes on until there is enough of both, and stands still from then on, until somebody takes some of either. Only the surges burn their souls all the same. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void enoughOfBoth(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 2; i++) rig.upload(SMELTER, QUICK).surges = 1;
        rig.r.room.souls = 10_000;
        supply(rig, 0, RAW, COBBLE);
        rig.limit(0, IRON, 5);
        rig.limit(1, STONE, 20);
        var then = new ArrayList<Long>();
        int[] souls = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 40);
            rig.stock(COBBLE, 500);
        }).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Made " + counts(rig, IRON, STONE))).thenExecute(() -> {
            then.addAll(counts(rig, IRON, STONE, RAW, COBBLE));
            h.assertTrue(then.get(0) >= 15 && then.get(1) >= 20 && then.get(1) <= 40, "Stopped with " + then);
            h.assertTrue(!listed(rig).contains("busy"), "The list shows it at work");
            souls[0] = rig.r.room.souls;
        }).thenIdle(300).thenExecute(() -> {
            h.assertTrue(counts(rig, IRON, STONE, RAW, COBBLE).equals(then), "It goes on: from " + then + " to " + counts(rig, IRON, STONE, RAW, COBBLE));
            h.assertTrue(rig.r.room.souls < souls[0], "No souls are burnt any more");
            rig.take(STONE, then.get(1));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(STONE) >= 10 && listed(rig).contains("busy"), "It does not go on: from " + then + " to " + counts(rig, IRON, STONE))).thenSucceed();
    }

    /** With a provider the page has no room for these numbers, so they do not count, pattern or not. Orders and coal go on as if they were not there. Without one they count again. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void notNextToAProvider(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 2; i++) rig.upload("minecraft:furnace", tile -> {});
        rig.w.resize(1);
        supply(rig, 0, COAL, RAW);
        rig.limit(0, IRON, 3);
        var cpu = new Cpu(rig.r.core, IRON, 6, 0, Cpu.of(RAW, 1));
        long[] then = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(COAL, 200);
            rig.stock(RAW, 6);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 6, "Only " + rig.count(IRON) + " of six")).thenExecute(() -> {
            h.assertTrue(!shown(rig.r).getBoolean("enough") && !rig.w.rests(), "It has stopped");
            rig.w.patterns.set(0, Cpu.pattern(Cpu.of(IRON, 1), Cpu.of(RAW, 1)));
            rig.r.core.network().patternsChanged();
            h.onEachTick(cpu::tick);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 12, "Only " + rig.count(IRON) + " of twelve")).thenExecute(() -> {
            for (int i = 0; i < 2; i++) h.assertTrue(((Container) rig.tile(i)).getItem(1).getCount() >= 63, "Not kept full of coal");
            rig.w.patterns.set(0, ItemStack.EMPTY);
            rig.w.resize(0);
            rig.r.core.network().patternsChanged();
            rig.stock(RAW, 100);
        }).thenIdle(25).thenExecute(() -> {
            h.assertTrue(shown(rig.r).getBoolean("enough") && rig.w.rests(), "It does not stop");
            then[0] = rig.count(IRON);
        }).thenIdle(500).thenExecute(() -> h.assertTrue(rig.count(IRON) == then[0], "Still at it, with " + rig.count(IRON))).thenSucceed();
    }

    /** There is enough smooth stone, so nobody makes any stone for it. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void nothingIsOrderedMeanwhile(GameTestHelper h) {
        var smooth = AEItemKey.of(Items.SMOOTH_STONE);
        var rig = stoneMaker(h);
        supply(rig, 0, STONE);
        rig.limit(0, smooth, 3);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(smooth, 3)).thenIdle(40).thenExecute(() -> rig.stock(COBBLE, 50)).thenIdle(300)
                .thenExecute(() -> h.assertTrue(rig.count(COBBLE) == 50 && rig.count(smooth) == 3, "Made stone of " + (50 - rig.count(COBBLE)))).thenExecute(() -> rig.take(smooth, 2))
                .thenWaitUntil(() -> h.assertTrue(rig.count(smooth) >= 3, "It does not go on")).thenSucceed();
    }

    /** Two furnaces in one set, and all of it stands still: no ore, no power, and what is done stays where it is. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aSetStandsStill(GameTestHelper h) {
        var rig = rig(h);
        var t = PartTests.row(h, rig, 8, SMELTER, SMELTER);
        rig.feed(0, -1, RAW, 0);
        rig.limit(0, IRON, 30);
        long[] then = {0, 0};
        h.startSequence().thenIdle(3).thenExecute(() -> PartTests.goesIn(rig, t)).thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 2000))
                .thenWaitUntil(() -> h.assertTrue(shown(rig.r).getBoolean("enough"), "Made " + rig.count(IRON))).thenIdle(200).thenExecute(() -> {
                    then[0] = rig.count(IRON);
                    then[1] = rig.count(RAW);
                    h.assertTrue(then[0] >= 30 && then[0] <= 34 && rig.r.room.powerDemand == 0, "Made " + then[0] + " of 30, and asks for " + rig.r.room.powerDemand + " FE");
                }).thenIdle(300).thenExecute(() -> h.assertTrue(rig.count(IRON) == then[0] && rig.count(RAW) == then[1], "It goes on")).thenExecute(() -> rig.take(IRON, 25))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= 30, "It does not go on: " + rig.count(IRON))).thenSucceed();
    }

    /** This one pushes its ingots out by itself. While all stands still nobody takes them, so they stay in there. But what lies on the ground would only be in the way. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void whatIsPushedOutStaysIn(GameTestHelper h) {
        var rig = rig(h);
        var t = new LooseItemsTests.Inside(h, new Vec3i(1, 2, 1), rig.r.owner);
        InsideFirstTests.machine(t, 0, 0, SMELTER, 8, Direction.NORTH, true, Direction.DOWN);
        rig.feed(0, -1, RAW, 0);
        rig.limit(0, IRON, 10);
        AEItemKey apple = AEItemKey.of(Items.APPLE);
        long[] then = {0};
        h.startSequence().thenIdle(3).thenExecute(() -> PartTests.goesIn(rig, t)).thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 500))
                .thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Made " + rig.count(IRON))).thenIdle(100).thenExecute(() -> {
                    then[0] = rig.count(IRON);
                    InsideFirstTests.at(t, 0, 0).getInventorySlots(null).stream().filter(OutputInventorySlot.class::isInstance).findFirst().orElseThrow().setStack(new ItemStack(Items.IRON_INGOT, 5));
                    t.drop(1.5, 0.5, Items.APPLE);
                }).thenWaitUntil(() -> h.assertTrue(rig.count(apple) == 1, "The apple is still there")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(rig.count(IRON) == then[0], (rig.count(IRON) - then[0]) + " more came out")).thenExecute(() -> rig.take(IRON, 5))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= then[0], "They never come out: " + rig.count(IRON))).thenSucceed();
    }

    /** A bed needs nothing at all to make potatoes. But while there are enough of them nobody takes any out of there, and once it is full it stops by itself. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void aBedIsLeftAlone(GameTestHelper h) {
        var potato = AEItemKey.of(Items.POTATO);
        var rig = rig(h);
        rig.upload("industrialforegoing:simulated_hydroponic_bed", tile -> {});
        rig.limit(0, potato, 100);
        h.onEachTick(() -> { if (h.getTick() % 20 == 0) ItemHandlerHelper.insertItem(AutoTests.slots(rig.tile(0), "output"), potato.toStack(16), false); });
        long[] then = {0};
        h.startSequence().thenWaitUntil(rig::online).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "There are " + rig.count(potato))).thenExecute(() -> then[0] = rig.count(potato)).thenIdle(200)
                .thenExecute(() -> h.assertTrue(then[0] >= 100 && rig.count(potato) == then[0], "From " + then[0] + " to " + rig.count(potato))).thenExecute(() -> rig.take(potato, then[0] - 20))
                .thenWaitUntil(() -> h.assertTrue(rig.count(potato) >= 100, "It does not go on: " + rig.count(potato))).thenSucceed();
    }

    /** A number of buckets is as good as one of ingots. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void enoughWater(GameTestHelper h) {
        var water = AEFluidKey.of(Fluids.WATER);
        var rig = rig(h);
        var tanks = new Tanks(drained -> Tanks.OUT);
        tanks.connect(rig.r.storage, rig.upload("minecraft:enchanting_table", tile -> {}).pos);
        rig.limit(0, water, 3000);
        h.onEachTick(() -> { if (h.getTick() % 10 == 0) tanks.set(Tanks.OUT, water.toStack(1000)); });
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "There are " + rig.count(water) + " mB")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(rig.count(water) >= 3000 && rig.count(water) <= 6000, "There are " + rig.count(water) + " mB")).thenExecute(() -> rig.take(water, 5000))
                .thenWaitUntil(() -> h.assertTrue(rig.count(water) >= 3000, "It does not go on")).thenExecute(() -> Tanks.disconnect(rig.r.storage, rig.w.machines.get(0).pos)).thenSucceed();
    }

    /** And so is one of a gas. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void enoughHydrogen(GameTestHelper h) {
        AEKey water = AEFluidKey.of(Fluids.WATER), hydrogen = MekanismKey.of(MekanismGases.HYDROGEN.getStack(1));
        var rig = new AutoRig(h, AEItems.FLUID_CELL_64K.stack(), AMItems.CHEMICAL_CELL_64K.get().getDefaultInstance());
        h.onEachTick(rig::power);
        rig.upload("mekanism:electrolytic_separator", tile -> {});
        rig.feed(0, -1, water, 0);
        rig.limit(0, hydrogen, 400);
        long[] then = {0};
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenIdle(40).thenExecute(() -> rig.stock(water, 1_000_000)).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Waiting for hydrogen: " + rig.count(hydrogen)))
                .thenExecute(() -> then[0] = rig.count(hydrogen)).thenIdle(200).thenExecute(() -> h.assertTrue(then[0] >= 400 && rig.count(hydrogen) == then[0], "From " + then[0] + " mB to " + rig.count(hydrogen))).thenSucceed();
    }

    // Gas is only one of the four kinds of chemicals. Each has tanks and pipes of its own, and a tank that never runs out hands out any of them, and pushes it out as well.

    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void enoughOxygen(GameTestHelper h) { enoughOf(h, "gas 1 mekanism:oxygen", tank -> tank.getGasTank().setStack(MekanismGases.OXYGEN.getStack(1))); }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void enoughCarbon(GameTestHelper h) { enoughOf(h, "infusion 1 mekanism:carbon", tank -> tank.getInfusionTank().setStack(MekanismInfuseTypes.CARBON.getStack(1))); }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void enoughRed(GameTestHelper h) { enoughOf(h, "pigment 1 mekanism:red", tank -> tank.getPigmentTank().setStack(MekanismPigments.PIGMENT_COLOR_LOOKUP.get(EnumColor.RED).getStack(1))); }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void enoughSlurry(GameTestHelper h) { enoughOf(h, "slurry 1 mekanism:dirty_iron", tank -> tank.getSlurryTank().setStack(MekanismSlurries.PROCESSED_RESOURCES.get(PrimaryResource.IRON).getDirtySlurry().getStack(1))); }

    private static void enoughOf(GameTestHelper h, String text, Consumer<TileEntityChemicalTank> fill) {
        AEKey chemical = AddonOrderTests.stack(h, text).what();
        var rig = new AutoRig(h, AMItems.CHEMICAL_CELL_64K.get().getDefaultInstance());
        rig.upload("mekanism:creative_chemical_tank", tile -> fill.accept((TileEntityChemicalTank) tile));
        rig.limit(0, chemical, 400);
        long[] then = {0};
        Runnable stands = () -> h.assertTrue(then[0] >= 400 && rig.count(chemical) == then[0], "From " + then[0] + " mB to " + rig.count(chemical));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.r.core.network().grid() != null && rig.w.rests(), "Waiting for it")).thenIdle(5).thenExecute(() -> then[0] = rig.count(chemical)).thenIdle(100).thenExecute(stands)
                .thenExecute(() -> rig.take(chemical, then[0] - 100)).thenWaitUntil(() -> h.assertTrue(rig.count(chemical) >= 400, "It does not go on")).thenSucceed();
    }

    /** That there is enough is all there is to say about it. Nothing is wrong with ore that nothing becomes of, with a list of what is not there, or with a machine that has no power. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void nothingIsWrongWithThat(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.upload("minecraft:furnace", tile -> {});
        rig.upload(SMELTER, tile -> {});
        supply(rig, 0, RAW, COAL);
        rig.limit(0, IRON, 3);
        BooleanSupplier missing = () -> page(rig.r).getCompound("selected").contains("missing");
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 5)).thenIdle(25).thenExecute(() -> {
            h.assertTrue(missing.getAsBoolean(), "Nobody says that there is no coal");
            rig.stock(IRON, 3);
        }).thenIdle(21).thenExecute(() -> h.assertFalse(missing.getAsBoolean(), "It says that there is no coal, but nobody needs any")).thenIdle(2000).thenExecute(() -> {
            var page = page(rig.r);
            for (int i = 0; i < 2; i++) {
                var machine = page.getList("machines", Tag.TAG_COMPOUND).getCompound(i);
                h.assertTrue(machine.getBoolean("enough") && Stream.of("stalled", "flat", "waiting", "stuck").noneMatch(machine::contains), "It says " + machine);
            }
            h.assertTrue(Stream.of("stalled", "flat", "missing", "waiting", "stuck").noneMatch(page.getCompound("selected")::contains), "It says " + page.getCompound("selected"));
            var supplies = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.SUPPLIES, rig.w.id, 0, 0).getList("entries", Tag.TAG_COMPOUND);
            h.assertTrue(!supplies.getCompound(0).contains("missing") && !supplies.getCompound(1).contains("missing"), "It says " + supplies);
            rig.take(IRON, 1);
        }).thenIdle(45).thenExecute(() -> h.assertTrue(missing.getAsBoolean(), "Nobody says any more that there is no coal")).thenSucceed();
    }

    /** The numbers are all that anybody has to remember. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void theNextDay(GameTestHelper h) {
        var rig = rig(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 0, RAW);
        rig.limit(0, IRON, 5);
        long[] then = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 500)).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Made " + rig.count(IRON))).thenExecute(() -> {
            then[0] = rig.count(IRON);
            rig.restart();
        }).thenIdle(200).thenExecute(() -> h.assertTrue(rig.count(IRON) == then[0] && shown(rig.r).getBoolean("enough"), "From " + then[0] + " to " + rig.count(IRON))).thenSucceed();
    }

    /** The player wants something else, or as much as there will ever be. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void anotherNumber(GameTestHelper h) {
        var rig = rig(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 0, RAW);
        limit(rig.r, 0, IRON, 5);
        Runnable rests = () -> h.assertTrue(rig.w.rests(), "Made " + rig.count(IRON)), works = () -> h.assertTrue(!rig.w.rests(), "Still stands still");
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 500)).thenWaitUntil(rests).thenExecute(() -> limit(rig.r, 0, STONE, 5)).thenIdle(20).thenExecute(works)
                .thenExecute(() -> limit(rig.r, 0, IRON, 5)).thenIdle(20).thenExecute(rests).thenExecute(() -> limit(rig.r, 0, null, 0)).thenIdle(20).thenExecute(works)
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= 20, "Only " + rig.count(IRON))).thenSucceed();
    }

    /** Products wait in their machines, and the page says which ones. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void pageNamesWhatMeHasNoRoomFor(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var iron = AEItemKey.of(Items.IRON_INGOT);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.fill(WHEAT);
            rig.upload("minecraft:dropper", tile -> ((Container) tile).setItem(0, new ItemStack(Items.IRON_INGOT, 5)));
            rig.upload("minecraft:dropper", tile -> ((Container) tile).setItem(0, new ItemStack(Items.IRON_INGOT, 4)));
            rig.upload("minecraft:dropper", tile -> ((Container) tile).setItem(0, wordy()));
        }).thenIdle(10).thenExecute(() -> {
            var stuck = page(rig.r).getCompound("selected").getList("stuck", Tag.TAG_COMPOUND);
            h.assertTrue(stuck.size() == 2 && iron.equals(key(rig.r, stuck.getCompound(0))) && stuck.getCompound(0).getLong("amount") == 9
                    && WHEAT.equals(key(rig.r, stuck.getCompound(1))) && stuck.getCompound(1).getLong("amount") == 1, "Not told what is stuck: " + stuck);
            h.assertTrue(((Container) rig.tile(0)).getItem(0).getCount() == 5 && rig.w.remainders.isEmpty(), "The product left its machine");
            rig.take(WHEAT, 2000);
        }).thenIdle(10).thenExecute(() -> h.assertTrue(rig.count(iron) == 9 && !page(rig.r).getCompound("selected").contains("stuck"),
                "Still stuck")).thenSucceed();
    }

    /** Whoever waits in vain shows in the list already, but not before it had its time. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theListShowsWhoWaits(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var furnace = rig.upload("minecraft:furnace", tile -> {});
            Arrays.fill(rig.w.faces, 64); // Power is all that gets in.
            furnace.whole.refused = new GenericStack(WHEAT, 1);
            furnace.whole.refusedUntil = rig.r.storage.getGameTime() + 1000;
        }).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Waiting for the workshop")).thenIdle(2).thenExecute(() -> {
            h.assertTrue(!listed(rig).contains("waiting"), "Nobody has been there for a minute yet: " + listed(rig));
            rig.w.machines.get(0).since -= 1200;
            h.assertTrue(WHEAT.equals(key(rig.r, listed(rig).getCompound("waiting"))), "Nobody seems to wait: " + listed(rig));
            rig.w.machines.get(0).worked(null);
            h.assertTrue(!listed(rig).contains("waiting"), "It has only just been fed: " + listed(rig));
            rig.withdraw();
        }).thenSucceed();
    }
    /** Five workshops that all go by the same machine, one for each ore. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void twinsAreToldApart(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var twin = new Workshop("");
        rig.w.rename("");
        rig.r.room.workshops.add(twin);
        AEItemKey sand = AEItemKey.of(Items.SAND), glass = AEItemKey.of(Items.GLASS), iron = AEItemKey.of(Items.IRON_INGOT);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("minecraft:furnace", tile -> {});
            h.assertTrue(!listed(rig).contains("mark"), "There is only one of them");
            rig.upload(twin, "minecraft:furnace", tile -> {});
            rig.feed(0, -1, sand, 0);
            h.assertTrue(sand.equals(key(rig.r, listed(rig).getCompound("mark"))) && !page(rig.r).getList("workshops", Tag.TAG_COMPOUND).getCompound(1).contains("mark"), "What it is fed with: " + listed(rig));
            rig.limit(3, glass, 5);
            h.assertTrue(glass.equals(key(rig.r, listed(rig).getCompound("mark"))), "What it makes: " + listed(rig));
            rig.w.resize(1);
            rig.w.patterns.set(4, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(WHEAT, 1)}, new GenericStack[] {new GenericStack(iron, 1)}));
            h.assertTrue(iron.equals(key(rig.r, listed(rig).getCompound("mark"))), "What it is ordered: " + listed(rig));
            rig.w.rename("Smelter");
            h.assertTrue(!listed(rig).contains("mark"), "It has a name of its own");
            rig.withdraw(twin);
            rig.withdraw();
        }).thenSucceed();
    }

    private static CompoundTag listed(AutoRig rig) { return page(rig.r).getList("workshops", Tag.TAG_COMPOUND).getCompound(0); }

    /** Too long to send, not to keep. */
    private static ItemStack wordy() {
        var named = new ItemStack(Items.WHEAT);
        named.setHoverName(Component.literal("w".repeat(40_000)));
        return named;
    }

    private static void limit(AssetTests.Rig r, int slot, AEKey key, long amount) {
        r.ok(CoreActions.execute(r.owner, r.core, "limit", r.shop.id, slot, 0, Long.toString(amount), key));
    }

    /** AE2 counts all it has when somebody asks, which takes a while in a large network. A workshop without limits has no reason to. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void nobodyCountsWithoutLimits(GameTestHelper h) {
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.w.resize(1);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(5).thenWaitUntil(() -> h.assertTrue(rig.r.storage.getGameTime() % 20 == 0, "Waiting for the tick in which limits are checked"))
                .thenExecute(() -> {
                    rig.stock(iron, 10);
                    long counted = rig.r.core.network().grid().getStorageService().getCachedInventory().get(iron);
                    h.assertTrue(counted == 10, "Counted before anything was in there: " + counted + " of 10");
                }).thenSucceed();
    }

    private static CompoundTag page(AssetTests.Rig r) {
        return CoreSnapshot.capture(r.core, r.owner, Tab.PATTERNS, r.shop.id, 0, 0);
    }
    private static CompoundTag entry(AssetTests.Rig r, int slot) { return page(r).getList("limits", Tag.TAG_COMPOUND).getCompound(slot); }
    private static CompoundTag shown(AssetTests.Rig r) { return page(r).getList("machines", Tag.TAG_COMPOUND).getCompound(0); }
    private static AEKey key(AssetTests.Rig r, CompoundTag entry) { return AEKey.fromTagGeneric(entry.getCompound("key")); }
}
