package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.api.Upgrade;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.interfaces.IRedstoneControl.RedstoneControl;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/** What a player runs into with many kinds of the same item: machines that stand still for a while, that call anything valid, or that he has done something to. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class FuzzyCasesTests {
    private static final AEItemKey NUGGET = AEItemKey.of(Items.IRON_NUGGET), RAW = AEItemKey.of(Items.RAW_IRON), RAW_GOLD = AEItemKey.of(Items.RAW_GOLD),
            IRON = AEItemKey.of(Items.IRON_INGOT), GOLD = AEItemKey.of(Items.GOLD_INGOT), COAL = AEItemKey.of(Items.COAL), GRAVEL = AEItemKey.of(Items.GRAVEL), COPPER = AEItemKey.of(Items.RAW_COPPER),
            COPPER_DUST = AEItemKey.of(AutoRig.item("mekanism:dust_copper"));
    private static final String SMELTER = "mekanism:energized_smelter", ANYTHING = "mysticalagriculture:furnace";
    private static final Consumer<BlockEntity> QUICK = tile -> ((TileEntityMekanism) tile).getComponent().addUpgrades(Upgrade.SPEED, 8), NONE = tile -> {};

    private static AutoRig rig(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.r.room.souls = 100_000;
        return rig;
    }
    private static void any(AutoRig rig, int slot, AEItemKey key) {
        rig.feed(slot, -1, key, 0);
    }
    private static List<AEItemKey> swords(Item item, int count) {
        return IntStream.rangeClosed(1, count).mapToObj(worn -> {
            var sword = new ItemStack(item);
            sword.setDamageValue(worn);
            return AEItemKey.of(sword);
        }).toList();
    }
    private static AEItemKey named(Item item, int number) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("No. " + number));
        return AEItemKey.of(stack);
    }
    private static void one(AutoRig rig, List<AEItemKey> all) { all.forEach(key -> rig.stock(key, 1)); }
    private static IItemHandler slots(AutoRig rig, Direction side) { return rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, rig.w.machines.getFirst().main(), side); }
    private static List<ItemStack> inside(AutoRig rig, Direction side) {
        var items = slots(rig, side);
        return IntStream.range(0, items.getSlots()).mapToObj(items::getStackInSlot).filter(stack -> !stack.isEmpty()).toList();
    }
    /** Those that still wait outside, by number. */
    private static List<Integer> left(AutoRig rig, List<AEItemKey> all) { return all.stream().filter(key -> rig.count(key) > 0).map(all::indexOf).toList(); }
    /** For how long there was nothing like this in there although some of these were waiting. */
    private static int[] idle(AutoRig rig, Direction side, Predicate<ItemStack> like, List<AEItemKey> all) {
        int[] idle = {0, 0};
        rig.h.onEachTick(() -> {
            idle[1] = inside(rig, side).stream().noneMatch(like) && !left(rig, all).isEmpty() ? idle[1] + 1 : 0;
            idle[0] = Math.max(idle[0], idle[1]);
        });
        return idle;
    }

    // Whatever stands still for a while goes on where it was.

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void switchedOffForAWhile(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload(SMELTER, QUICK);
        var swords = swords(Items.IRON_SWORD, 12);
        any(rig, 0, swords.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> one(rig, swords)).thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) >= 2, "Waiting for the first ones"))
                .thenExecute(() -> ((TileEntityMekanism) rig.tile(0)).setControlType(RedstoneControl.HIGH)).thenIdle(2600).thenExecute(() -> ((TileEntityMekanism) rig.tile(0)).setControlType(RedstoneControl.DISABLED))
                .thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 12, rig.count(NUGGET) + " of 12 nuggets. Nobody takes these any more: " + left(rig, swords))).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aSetWithoutPower(GameTestHelper h) {
        boolean[] power = {true};
        var rig = rig(h);
        h.onEachTick(() -> {
            if (power[0]) rig.power();
            else rig.r.room.energy = 0;
        });
        var smelters = InsideFirstTests.sideBySide(rig, SMELTER, "minecraft:air", SMELTER); // Each has only one side for its products, so nothing may stand there.
        for (int x : new int[] {0, 2}) QUICK.accept(smelters.get(x));
        PartTests.nameAll(h, rig.w, rig.w.machines.getFirst());
        var swords = swords(Items.IRON_SWORD, 40);
        any(rig, 0, swords.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> one(rig, swords)).thenWaitUntil(() -> h.assertTrue(left(rig, swords).size() < 34, "Waiting for the first ones")).thenExecute(() -> power[0] = false).thenIdle(2600)
                .thenExecute(() -> power[0] = true).thenWaitUntil(() -> h.assertTrue(left(rig, swords).isEmpty(), "Nobody takes these any more: " + left(rig, swords))).thenSucceed();
    }

    // Some call anything valid, whatever lies there already. So nobody can tell whether the next one waits or has no business there.

    /** One after the other, without a break. */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void swordsWhereAnythingIsValid(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload(ANYTHING, NONE);
        rig.feed(8, -1, COAL, 16);
        var swords = swords(Items.IRON_SWORD, 8);
        any(rig, 0, swords.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COAL, 500)).thenIdle(60).thenExecute(() -> one(rig, swords))
                .thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 8, "Only " + rig.count(NUGGET) + " of 8, waiting: " + left(rig, swords))).thenSucceed();
    }

    /** The same with two ores by name. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void twoOresWhereAnythingIsValid(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload(ANYTHING, NONE);
        rig.feed(8, -1, COAL, 16);
        rig.feed(0, -1, RAW, 4);
        rig.feed(1, -1, RAW_GOLD, 4);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> List.of(COAL, RAW, RAW_GOLD).forEach(key -> rig.stock(key, 6)))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 6 && rig.count(GOLD) == 6, rig.count(IRON) + " iron, " + rig.count(GOLD) + " gold")).thenSucceed();
    }

    /** There is still some ore in there that nobody brings any more. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void someOreIsStillInThere(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload(SMELTER, NONE);
        rig.feed(0, -1, RAW, 0);
        var swords = swords(Items.IRON_SWORD, 4);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 6)).thenWaitUntil(() -> h.assertTrue(rig.count(RAW) == 0, "Waiting for the ore")).thenExecute(() -> {
            any(rig, 0, swords.getFirst());
            one(rig, swords);
        }).thenWaitUntil(() -> h.assertTrue(inside(rig, null).stream().noneMatch(stack -> stack.is(Items.RAW_IRON)), "Waiting for the last ore")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(left(rig, swords).size() < 4, "It is empty, and nobody brings any of the swords")).thenSucceed();
    }

    // Two slots, or three.

    /** Three of them go into an alloy smelter at once, and it takes one of each. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void swordsForAnAlloySmelter(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload("enderio:alloy_smelter", tile -> {
            var machine = (PoweredMachineBlockEntity) tile;
            machine.getInventory().setStackInSlot(machine.getCapacitorSlotIndex(), new ItemStack(AutoRig.item("enderio:basic_capacitor")));
        });
        var swords = swords(Items.IRON_SWORD, 12);
        any(rig, 0, swords.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> one(rig, swords))
                .thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 12, rig.count(NUGGET) + " of 12 nuggets, inside " + inside(rig, null))).thenSucceed();
    }

    /** Flint and cobblestone make gravel, whatever anybody has written on them. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void anyCobbleGoesWithFlint(GameTestHelper h) { gravel(h, Items.FLINT, Items.COBBLESTONE); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void anyFlintGoesWithCobble(GameTestHelper h) { gravel(h, Items.COBBLESTONE, Items.FLINT); }
    private static void gravel(GameTestHelper h, Item plain, Item written) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload("mekanism:combiner", QUICK);
        rig.feed(0, -1, AEItemKey.of(plain), 0);
        var all = IntStream.range(0, 8).mapToObj(i -> named(written, i)).toList();
        any(rig, 1, AEItemKey.of(written));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(AEItemKey.of(plain), 200);
            all.forEach(key -> rig.stock(key, 5));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(GRAVEL) == 40, rig.count(GRAVEL) + " of 40 gravel, still outside: " + left(rig, all))).thenSucceed();
    }

    // Combs, by name or not.

    private static AEItemKey comb(GameTestHelper h, String bee) {
        return (AEItemKey) AddonOrderTests.stack(h, "1 productivebees:configurable_honeycomb[productivebees:bee_type=\"productivebees:" + bee + "\"]").what();
    }
    /** An upgrade that lets no comb in any more. From then on a centrifuge takes even those that it is at into the slots for its products. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aFilterWhileItRuns(GameTestHelper h) { filter(h, true); }
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aFilterForANamedOne(GameTestHelper h) { filter(h, false); }
    private static void filter(GameTestHelper h, boolean fuzzy) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        var machine = rig.upload("productivebees:heated_centrifuge", NONE);
        machine.surges = 2;
        var combs = Stream.of("glowing", "obsidian", "diamond").map(bee -> comb(h, bee)).toList();
        if (fuzzy) any(rig, 0, combs.getFirst());
        else rig.feed(0, -1, combs.getFirst(), 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> combs.forEach(comb -> rig.stock(comb, 3000)))
                .thenWaitUntil(() -> h.assertTrue(slots(rig, null).getStackInSlot(1).getCount() > 20, "Waiting for the first ones")).thenIdle(20).thenExecute(() ->
                        rig.r.ok(MachineCopy.improve(rig.r.owner, List.of(machine), new ItemStack(AutoRig.item("productivelib:upgrade_entity_filter")), 1))).thenIdle(400).thenExecute(() -> {
                    var items = slots(rig, null);
                    var astray = IntStream.range(2, items.getSlots()).filter(slot -> items.getStackInSlot(slot).is(combs.getFirst().getItem())).mapToObj(items::getStackInSlot).toList();
                    h.assertTrue(astray.isEmpty(), "Combs lie where the products should go: " + astray);
                }).thenSucceed();
    }

    /** He wants copper instead, and then he puts something else next to it. All lines are still full of iron, and each goes on with copper after that, as this never gets less than it takes at once. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void somethingElseInstead(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        any(rig, 0, RAW);
        rig.upload("mekanism:basic_enriching_factory", QUICK);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(named(Items.RAW_IRON, 1), 1);
            rig.stock(RAW, 1500);
            rig.stock(COPPER, 1500);
        }).thenIdle(400).thenExecute(() -> any(rig, 0, COPPER)).thenIdle(10).thenExecute(() -> any(rig, 1, RAW_GOLD))
                .thenWaitUntil(() -> h.assertTrue(rig.count(COPPER_DUST) >= 100, "Copper dust: " + rig.count(COPPER_DUST) + ", in there: " + inside(rig, null))).thenSucceed();
    }

    /** Others of its kind have turned up. Iron still comes before gold, as he has written it down. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void whoeverIsFurtherUp(GameTestHelper h) {
        var rig = rig(h);
        rig.upload("minecraft:furnace", NONE);
        any(rig, 0, RAW);
        any(rig, 1, RAW_GOLD);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var key : List.of(RAW, named(Items.RAW_IRON, 1), RAW_GOLD)) rig.stock(key, 64);
        }).thenWaitUntil(() -> h.assertTrue(!inside(rig, Direction.UP).isEmpty(), "Waiting for the first one")).thenExecute(() -> h.assertTrue(inside(rig, Direction.UP).getFirst().is(Items.RAW_IRON), "Gold has come first"))
                .thenSucceed();
    }

    /** A trap never makes two that are alike, so there is no end of them, and nobody could remember all that have been in there. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void nobodyKeepsThemInMind(GameTestHelper h) {
        var rig = rig(h);
        h.onEachTick(rig::power);
        rig.upload("mekanism:ultimate_smelting_factory", QUICK);
        any(rig, 0, AEItemKey.of(Items.IRON_SWORD));
        int[] next = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> h.onEachTick(() -> {
            if (next[0] < 1200 && h.getTick() % 2 == 0) rig.stock(named(Items.IRON_SWORD, next[0]++), 1);
        })).thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 1200, rig.count(NUGGET) + " of 1200 nuggets")).thenIdle(20).thenExecute(() -> {
            var machine = rig.w.machines.getFirst();
            h.assertTrue(machine.entrances.size() < 1100 && machine.openings(rig.r.storage).stream().allMatch(o -> o.shown.size() < 1100 && o.shared.size() < 1100), "It still remembers all of them");
        }).thenSucceed();
    }
}
