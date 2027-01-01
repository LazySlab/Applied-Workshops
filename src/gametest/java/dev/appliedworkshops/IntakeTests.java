package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.RelativeSide;
import mekanism.api.text.EnumColor;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.registries.MekanismInfuseTypes;
import mekanism.common.registries.MekanismPigments;
import mekanism.common.registries.MekanismSlurries;
import mekanism.common.resource.PrimaryResource;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.machine.TileEntityElectrolyticSeparator;
import mekanism.common.tile.prefab.TileEntityAdvancedElectricMachine;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Standing supplies that name no side, as they all do at first. Everything has to end up where a player would have put it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class IntakeTests {
    private static final AEItemKey COAL = AEItemKey.of(Items.COAL), RAW = AEItemKey.of(Items.RAW_IRON), IRON = AEItemKey.of(Items.IRON_INGOT),
            LOG = AEItemKey.of(Items.OAK_LOG), REDSTONE = AEItemKey.of(Items.REDSTONE);

    /** What everybody starts with. A recipe of ours smelts coal, as Extreme Reactors has one, and still it is there to burn. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void ironAndCoal(GameTestHelper h) { furnace(h, "minecraft:furnace", RAW, COAL, IRON); }

    /** Logs burn as well. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void logsAndCoal(GameTestHelper h) { furnace(h, "minecraft:furnace", LOG, COAL, AEItemKey.of(Items.CHARCOAL)); }

    /** But these two do not turn them into charcoal. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void ironAndLogs(GameTestHelper h) { furnace(h, "minecraft:blast_furnace", RAW, LOG, IRON); }

    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void beefAndLogs(GameTestHelper h) { furnace(h, "minecraft:smoker", AEItemKey.of(Items.BEEF), LOG, AEItemKey.of(Items.COOKED_BEEF)); }

    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void anotherFurnace(GameTestHelper h) { furnace(h, "ironfurnaces:iron_furnace", RAW, COAL, IRON); }

    private static void furnace(GameTestHelper h, String block, AEItemKey smelted, AEItemKey burned, AEItemKey product) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        supply(rig, burned, smelted);
        rig.upload(block, tile -> tile.getBlockState().getBlock().setPlacedBy(rig.r.level, rig.r.top, tile.getBlockState(), rig.r.owner, new ItemStack(AutoRig.block(block))));
        var furnace = (Container) rig.tile(0);
        h.onEachTick(() -> {
            only(h, furnace, 0, Items.AIR, smelted.getItem());
            only(h, furnace, 1, Items.AIR, burned.getItem());
        });
        h.startSequence().thenWaitUntil(rig::online).thenWaitUntil(() -> h.assertTrue(says(rig, "missing").equals(List.of(0, 1)), "Does not say that there is none of it"))
                .thenExecute(() -> List.of(smelted, burned).forEach(key -> rig.stock(key, 200)))
                .thenWaitUntil(() -> h.assertTrue(furnace.getItem(0).getCount() == 64 && furnace.getItem(1).getCount() == 64, "Waiting for both slots to fill up"))
                // After a restart it has to decide again, and now there is no room to try.
                .thenExecute(() -> rig.w.machines.get(0).entrances.clear())
                .thenWaitUntil(() -> h.assertTrue(rig.count(product) >= 2 && rig.count(smelted) < 200 - 64, "Only " + rig.count(product) + " made"))
                .thenExecute(() -> {
                    h.assertTrue(rig.tile(0).getBlockState().getValue(BlockStateProperties.LIT) && furnace.getItem(1).is(burned.getItem()) && rig.count(burned) < 200 - 64, "No fire: " + rig.tile(0).getBlockState() + " with " + furnace.getItem(1));
                    h.assertTrue(refused(rig).isEmpty() && says(rig, "missing").isEmpty(), "Full does not mean refused");
                }).thenSucceed();
    }

    /** Blaze powder is good for strength potions, too. And while there are bottles in it, a brewing stand calls no bottle valid. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void brewing(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var powder = AEItemKey.of(Items.BLAZE_POWDER);
        var wart = AEItemKey.of(Items.NETHER_WART);
        var water = AEItemKey.of(PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.WATER));
        supply(rig, powder, wart, water);
        rig.upload("minecraft:brewing_stand", tile -> {});
        var stand = (Container) rig.tile(0);
        h.onEachTick(() -> {
            only(h, stand, 3, Items.AIR, Items.NETHER_WART);
            only(h, stand, 4, Items.AIR, Items.BLAZE_POWDER);
            h.assertTrue(refused(rig).isEmpty(), "Says it refuses " + refused(rig));
        });
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var key : List.of(powder, wart)) rig.stock(key, 128);
            rig.stock(water, 9);
        }).thenWaitUntil(() -> h.assertTrue(stand.getItem(4).getCount() == 64, "Waiting for the powder")).thenExecute(() -> rig.w.machines.get(0).entrances.clear())
                .thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.AWKWARD))) >= 6, "Still brewing")).thenSucceed();
    }

    /** Even with no room on top for a while, logs must not end up as fuel. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void logsWait(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        supply(rig, LOG);
        rig.upload("minecraft:furnace", tile -> {});
        var furnace = (Container) rig.tile(0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(LOG, 3))
                .thenWaitUntil(() -> h.assertTrue(furnace.getItem(0).getCount() == 3, "Waiting for the logs")).thenExecute(() -> {
                    furnace.setItem(0, new ItemStack(Items.SAND, 64));
                    rig.stock(LOG, 3);
                }).thenIdle(110).thenExecute(() -> rig.w.machines.get(0).entrances.clear()).thenIdle(110)
                .thenExecute(() -> h.assertTrue(furnace.getItem(1).isEmpty() && rig.count(LOG) == 3, "Logs went elsewhere: " + furnace.getItem(1)))
                .thenExecute(() -> furnace.setItem(0, ItemStack.EMPTY)).thenWaitUntil(() -> only(h, furnace, 0, Items.OAK_LOG)).thenSucceed();
    }

    /** The player closes that side on the machine itself, and it has to go somewhere else. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void findsAnotherSide(GameTestHelper h) {
        var rig = new AutoRig(h);
        var machine = rig.upload("mekanism:enrichment_chamber", tile -> {});
        h.startSequence().thenWaitUntil(() -> h.assertTrue(machine.entrance(rig.r.storage, REDSTONE) == 4, "Not on top"))
                .thenExecute(() -> SpareSidesTests.set(rig.tile(0), TransmissionType.ITEM, DataType.NONE, Map.of(RelativeSide.LEFT, DataType.INPUT)))
                .thenWaitUntil(() -> h.assertTrue(machine.entrance(rig.r.storage, REDSTONE) == 2, "Still not on the left")).thenSucceed();
    }

    /** At the back it would be burned for power. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void redstoneIsForInfusing(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        supply(rig, REDSTONE, IRON);
        rig.upload("mekanism:metallurgic_infuser", tile -> {});
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> List.of(REDSTONE, IRON).forEach(key -> rig.stock(key, 1)))
                .thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(AutoRig.item("mekanism:alloy_infused"))) == 1, "Waiting for the alloy")).thenSucceed();
    }

    /** Both go in on the left or on the right. As long as there is neither, both would choose the left. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void chemicals(GameTestHelper h) {
        var rig = new AutoRig(h, AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        var hydrogen = MekanismKey.of(MekanismGases.HYDROGEN.getStack(1));
        var chlorine = MekanismKey.of(MekanismGases.CHLORINE.getStack(1));
        supply(rig, hydrogen, chlorine);
        rig.upload("mekanism:chemical_infuser", tile -> {});
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> rig.online(hydrogen)).thenExecute(() -> rig.stock(hydrogen, 12_000))
                .thenWaitUntil(() -> h.assertTrue(rig.count(hydrogen) == 2_000, "Waiting for a full tank")).thenIdle(110).thenExecute(() -> rig.stock(chlorine, 100))
                .thenWaitUntil(() -> h.assertTrue(rig.count(MekanismKey.of(MekanismGases.HYDROGEN_CHLORIDE.getStack(1))) == 100, "Waiting for the acid")).thenSucceed();
    }

    /** The other three kinds of chemicals go in and come out like gas does. Here one of them is dissolved already, and iron goes with it. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void infusion(GameTestHelper h) {
        made(h, "mekanism:metallurgic_infuser", new GenericStack(AEItemKey.of(AutoRig.item("mekanism:alloy_infused")), 2), new GenericStack(MekanismKey.of(MekanismInfuseTypes.REDSTONE.getStack(1)), 20), new GenericStack(IRON, 2));
    }
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void pigments(GameTestHelper h) { made(h, "mekanism:painting_machine", new GenericStack(AEItemKey.of(Items.RED_DYE), 1), pigment(EnumColor.RED, 256), new GenericStack(AEItemKey.of(AutoRig.item("mekanism:dye_base")), 1)); }
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void pigmentsComeOut(GameTestHelper h) { made(h, "mekanism:pigment_extractor", pigment(EnumColor.RED, 256), new GenericStack(AEItemKey.of(Items.RED_DYE), 1)); }
    private static GenericStack pigment(EnumColor color, long amount) { return new GenericStack(MekanismKey.of(MekanismPigments.PIGMENT_COLOR_LOOKUP.get(color).getStack(1)), amount); }
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void slurry(GameTestHelper h) {
        var iron = MekanismSlurries.PROCESSED_RESOURCES.get(PrimaryResource.IRON);
        made(h, "mekanism:chemical_washer", new GenericStack(MekanismKey.of(iron.getCleanSlurry().getStack(1)), 100), new GenericStack(MekanismKey.of(iron.getDirtySlurry().getStack(1)), 100), new GenericStack(AEFluidKey.of(Fluids.WATER), 500));
    }
    /** All of it is used up, and what becomes of it is in the network. */
    private static void made(GameTestHelper h, String id, GenericStack product, GenericStack... in) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        supply(rig, Stream.of(in).map(GenericStack::what).toArray(AEKey[]::new));
        rig.upload(id, tile -> {});
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> Stream.of(in).forEach(stack -> rig.online(stack.what()))).thenExecute(() -> Stream.of(in).forEach(stack -> rig.stock(stack.what(), stack.amount())))
                .thenWaitUntil(() -> h.assertTrue(rig.count(product.what()) == product.amount(), "Waiting for " + product + ", there is " + rig.count(product.what())))
                .thenExecute(() -> h.assertTrue(Stream.of(in).allMatch(stack -> rig.count(stack.what()) == 0) && refused(rig).isEmpty(), "Something is left over, or refused: " + refused(rig))).thenSucceed();
    }

    /** A full tank gets more as soon as there is room, and not five seconds later. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void fluids(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        var water = AEFluidKey.of(Fluids.WATER);
        supply(rig, water);
        var machine = rig.upload("mekanism:electrolytic_separator", tile -> {});
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenExecute(() -> rig.stock(water, 100_000))
                .thenWaitUntil(() -> h.assertTrue(rig.tile(0) instanceof TileEntityElectrolyticSeparator tile && tile.fluidTank.getNeeded() == 0, "Waiting for a full tank"))
                .thenExecuteFor(110, () -> h.assertTrue(machine.entrance(rig.r.storage, water) >= 0, "Does not know any more where it goes"))
                .thenWaitUntil(() -> {
                    rig.power();
                    h.assertTrue(rig.count(MekanismKey.of(MekanismGases.HYDROGEN.getStack(1))) > 0, "Waiting for the hydrogen");
                }).thenSucceed();
    }

    /** The page only complains about what never goes in, and names it. */
    @GameTest(template = "empty")
    public static void saysWhatDoesNotFit(GameTestHelper h) {
        var rig = new AutoRig(h);
        supply(rig, RAW, COAL, AEFluidKey.of(Fluids.WATER));
        check(rig); // There is no machine yet.
        rig.upload("minecraft:furnace", tile -> {});
        check(rig, 2);
        rig.w.supplies.get(0).face = 0;
        check(rig, 0, 2);
        rig.w.supplies.get(0).face = 4;
        var furnace = (Container) rig.tile(0);
        for (var other : List.of(new ItemStack(Items.SAND, 3), new ItemStack(Items.SAND, 64))) {
            furnace.setItem(0, other);
            check(rig, 2);
            rig.w.supplies.get(0).face = -1;
            rig.w.machines.get(0).entrances.clear();
            check(rig, 2);
        }
        h.succeed();
    }

    /** As soon as there is something in it, every slot of these machines says that anything goes. */
    @GameTest(template = "empty")
    public static void saysWhatMekanismRefuses(GameTestHelper h) {
        var rig = new AutoRig(h);
        supply(rig, RAW, REDSTONE, AEItemKey.of(Items.STICK));
        rig.upload("mekanism:enrichment_chamber", tile -> {});
        var slots = ((TileEntityConfigurableMachine) rig.tile(0)).getInventorySlots(null);
        for (int count : new int[] {0, 3, 64}) {
            slots.get(0).setStack(new ItemStack(Items.REDSTONE, count));
            slots.get(1).setStack(new ItemStack(AutoRig.item("mekanism:dust_iron"), Math.min(count, 63)));
            rig.w.machines.get(0).entrances.clear();
            check(rig, 2);
        }
        h.succeed();
    }

    /** An installation does not care for the side that a rule names. But it may well be the wrong one. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void setsRefuseAsWell(GameTestHelper h) {
        var rig = new AutoRig(h);
        supply(rig, REDSTONE, AEItemKey.of(Items.STICK));
        rig.w.supplies.get(0).face = 0;
        var corner = rig.ground(new Vec3i(1, 1, 2));
        var chamber = AutoRig.block("mekanism:enrichment_chamber");
        rig.put(corner, 0, 0, 0, chamber.defaultBlockState());
        rig.put(corner, 0, 0, 1, AutoRig.block("minecraft:barrel").defaultBlockState());
        rig.install(corner, new Vec3i(1, 1, 2), BlockPos.ZERO);
        MarkTests.in(h, rig.w, Direction.UP, corner);
        MarkTests.out(h, rig.w, corner.south());
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.w.machines.get(0).loaded(rig.r.storage), "Waiting for the ground"))
                .thenExecute(() -> check(rig, 1)).thenSucceed();
    }

    /** What has a side keeps it. The empty slots of old rooms all said front. */
    @GameTest(template = "empty")
    public static void oldRulesKeepTheirSide(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.shop.supplies.get(0).key = COAL;
        r.shop.supplies.get(0).face = 0;
        r.shop.supplies.get(1).face = 0;
        r.shop.supplies.get(2).key = RAW;
        var read = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag())).byId(r.room.id).workshops.get(0).supplies;
        h.assertTrue(read.get(0).face == 0 && read.get(1).face == -1 && read.get(2).face == -1, "Sides changed: " + read.stream().map(rule -> rule.face).toList());
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        for (int step : new int[] {1, 5}) for (int i = 0; i < 7; i++) {
            r.act("supply", 2, step);
            h.assertTrue(r.shop.supplies.get(2).face == (step == 1 ? i == 6 ? -1 : i : 5 - i), "Wrong side after " + (i + 1) + " clicks: " + r.shop.supplies.get(2).face);
        }
        h.succeed();
    }

    private static void supply(AutoRig rig, AEKey... keys) {
        rig.w.bus = AEParts.EXPORT_BUS.stack();
        for (int i = 0; i < keys.length; i++) rig.w.supplies.get(i).key = keys[i];
        rig.r.core.changed();
    }

    private static void only(GameTestHelper h, Container in, int slot, Item... wanted) {
        h.assertTrue(List.of(wanted).contains(in.getItem(slot).getItem()), "Slot " + slot + " holds " + in.getItem(slot));
    }

    /** The slots of the page that complain. */
    private static List<Integer> refused(AutoRig rig) { return says(rig, "refused"); }
    private static List<Integer> says(AutoRig rig, String what) {
        var entries = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.SUPPLIES, rig.w.id, 0, 0).getList("entries", Tag.TAG_COMPOUND);
        return IntStream.range(0, entries.size()).filter(i -> entries.getCompound(i).getBoolean(what)).boxed().toList();
    }

    private static void check(AutoRig rig, Integer... wanted) {
        rig.h.assertTrue(refused(rig).equals(List.of(wanted)), "Refuses " + refused(rig) + " instead of " + List.of(wanted));
    }
    /** The tank holds hardly more than one batch. What chance has left in there must not keep the next one out, but as long as there is a whole one in, nothing else goes. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whatIsLeftKeepsNobodyOut(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey raw = AEItemKey.of(Items.RAW_IRON);
        var acid = MekanismKey.of(MekanismGases.HYDROGEN_CHLORIDE.getStack(1));
        rig.w.resize(1);
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(raw, 3), new GenericStack(acid, 200)},
                new GenericStack[] {new GenericStack(AEItemKey.of(AutoRig.item("mekanism:shard_iron")), 8)}));
        var network = rig.r.core.network();
        network.patternsChanged();
        rig.upload("mekanism:chemical_injection_chamber", tile -> ((TileEntityAdvancedElectricMachine) tile).gasTank.setStack(MekanismGases.HYDROGEN_CHLORIDE.getStack(60)));
        BooleanSupplier push = () -> {
            KeyCounter items = new KeyCounter(), gas = new KeyCounter();
            items.add(raw, 3);
            gas.add(acid, 200);
            return network.pushPattern(network.getAvailablePatterns().get(0), new KeyCounter[] {items, gas});
        };
        // Without power it only holds what it gets.
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var tank = ((TileEntityAdvancedElectricMachine) rig.tile(0)).gasTank;
            long room = tank.getCapacity() - 60;
            h.assertTrue(room < 200 && push.getAsBoolean() && tank.getNeeded() == 0 && rig.w.pending().equals(List.of(new GenericStack(acid, 200 - room))), "It has " + tank.getStored() + ", in line are " + rig.w.pending());
            tank.setStack(MekanismGases.HYDROGEN_CHLORIDE.getStack(100));
        }).thenIdle(5).thenExecute(() -> {
            h.assertTrue(rig.w.pending().isEmpty(), "Still in line: " + rig.w.pending());
            h.assertTrue(!push.getAsBoolean() && rig.w.pending().isEmpty(), "Half of the next batch went in");
        }).thenExecute(rig::withdraw).thenSucceed();
    }
}
