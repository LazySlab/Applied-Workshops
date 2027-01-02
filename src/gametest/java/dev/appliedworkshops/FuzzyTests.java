package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import cy.jdkdigital.productivebees.setup.BeeReloadListener;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.api.Upgrade;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/** One supply for all there is of an item. A swarm of bees makes more kinds of combs than there are places on the list, and no two swords out of a trap are alike. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class FuzzyTests {
    private static final AEItemKey NUGGET = AEItemKey.of(Items.IRON_NUGGET), RAW = AEItemKey.of(Items.RAW_IRON), IRON = AEItemKey.of(Items.IRON_INGOT);
    private static final String CENTRIFUGE = "productivebees:heated_centrifuge", COMB = "configurable_honeycomb", BLOCK = "configurable_comb";
    private static final Consumer<BlockEntity> QUICK = tile -> ((TileEntityMekanism) tile).getComponent().addUpgrades(Upgrade.SPEED, 8);

    private static AutoRig rig(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        h.onEachTick(rig::power);
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.r.room.souls = 100_000;
        return rig;
    }
    private static void any(AutoRig rig, int slot, AEItemKey key) {
        rig.feed(slot, -1, key, 0);
    }
    private static AEItemKey comb(GameTestHelper h, String item, String bee) {
        return (AEItemKey) AddonOrderTests.stack(h, "1 productivebees:" + item + "[productivebees:bee_type=\"productivebees:" + bee + "\"]").what();
    }
    /** So many that a centrifuge makes something of. */
    private static List<AEItemKey> combs(AutoRig rig, String item, int count) {
        var slots = slots(rig, 0);
        var all = BeeReloadListener.INSTANCE.getData().keySet().stream().filter(bee -> bee.getNamespace().equals("productivebees")).map(bee -> comb(rig.h, item, bee.getPath()))
                .filter(comb -> slots.isItemValid(1, comb.toStack())).sorted((a, b) -> a.toString().compareTo(b.toString())).toList();
        rig.h.assertTrue(all.size() >= count, "There are only " + all.size() + " kinds of " + item);
        return all.subList(0, count);
    }
    private static Machine centrifuge(AutoRig rig, String... upgrades) {
        var machine = rig.upload(CENTRIFUGE, tile -> {
            var slots = ((cy.jdkdigital.productivelib.common.block.entity.IUpgradeableBlockEntity) tile).getUpgradeHandler();
            for (int i = 0; i < upgrades.length; i++) slots.setStackInSlot(i, new ItemStack(AutoRig.item("productivelib:" + upgrades[i])));
        });
        machine.surges = 6;
        return machine;
    }
    private static IItemHandler slots(AutoRig rig, int machine) { return rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, rig.w.machines.get(machine).main(), null); }
    private static AEItemKey inside(AutoRig rig, int machine, int slot) { return AEItemKey.of(slots(rig, machine).getStackInSlot(slot)); }
    /** No two of them alike. */
    private static List<AEItemKey> swords(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(worn -> {
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.setDamageValue(worn);
            return AEItemKey.of(sword);
        }).toList();
    }
    private static CompoundTag shown(AutoRig rig, int slot) {
        return CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.SUPPLIES, rig.w.id, 0, 0).getList("entries", Tag.TAG_COMPOUND).getCompound(slot);
    }

    /** All of them get there, one kind after the other. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void oneSlotForAllCombs(GameTestHelper h) { oneSlot(h, COMB, 1); }
    /** Next to a second one of these for the blocks. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void anotherOneForTheBlocks(GameTestHelper h) { oneSlot(h, BLOCK, 0); }

    private static void oneSlot(GameTestHelper h, String item, int slot) {
        var rig = rig(h);
        centrifuge(rig, "upgrade_productivity_4", "upgrade_productivity_4", "upgrade_productivity_4", "upgrade_productivity_4");
        var combs = combs(rig, item, 24);
        any(rig, slot, combs.get(5));
        IntSupplier left = () -> (int) combs.stream().filter(comb -> rig.count(comb) > 0).count();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { for (var comb : combs) rig.stock(comb, 8); })
                .thenWaitUntil(() -> h.assertTrue(left.getAsInt() <= 12, left.getAsInt() + " of 24 are left")).thenExecute(() -> h.onEachTick(() ->
                        h.assertTrue(left.getAsInt() == 0 || !shown(rig, slot).contains("refused") && !shown(rig, slot).contains("missing"), left.getAsInt() + " wait, and it says that something is wrong: " + shown(rig, slot))))
                .thenWaitUntil(() -> h.assertTrue(left.getAsInt() == 0, left.getAsInt() + " of 24 are left")).thenSucceed();
    }

    /** Without the card only what is on the list goes in. It works as soon as there is one, and stops when it is taken out again. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void onlyWithTheCard(GameTestHelper h) {
        var rig = rig(h);
        var card = rig.w.cards.set(Workshop.FUZZY, ItemStack.EMPTY);
        centrifuge(rig);
        var combs = combs(rig, COMB, 3);
        any(rig, 0, combs.getFirst());
        long[] left = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { for (var comb : combs) rig.stock(comb, comb == combs.getFirst() ? 5 : 500); }).thenIdle(600).thenExecute(() -> {
            h.assertTrue(combs.stream().map(rig::count).toList().equals(List.of(0L, 500L, 500L)), "Not just the one on the list: " + combs.stream().map(rig::count).toList());
            rig.w.cards.set(Workshop.FUZZY, card);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(combs.get(1)) + rig.count(combs.get(2)) < 1000, "Still only one of them")).thenExecute(() -> rig.w.cards.set(Workshop.FUZZY, ItemStack.EMPTY))
                .thenIdle(20).thenExecute(() -> left[0] = rig.count(combs.get(1)) + rig.count(combs.get(2))).thenIdle(600).thenExecute(() -> h.assertTrue(rig.count(combs.get(1)) + rig.count(combs.get(2)) == left[0], "It goes on without the card")).thenSucceed();
    }

    /** Out of a trap, and every one only once. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void wornSwords(GameTestHelper h) {
        var rig = rig(h);
        rig.upload("mekanism:energized_smelter", QUICK);
        var swords = swords(60);
        any(rig, 0, AEItemKey.of(Items.IRON_SWORD));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { for (var sword : swords) rig.stock(sword, 1); })
                .thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) >= 2, "Waiting for the first ones")).thenExecute(() -> h.assertFalse(shown(rig, 0).contains("missing"), "There are plenty"))
                .thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 60, rig.count(NUGGET) + " of 60 nuggets")).thenIdle(40).thenExecute(() -> {
            h.assertTrue(swords.stream().allMatch(sword -> rig.count(sword) == 0), "Some are left");
            h.assertTrue(shown(rig, 0).getBoolean("missing"), "Nobody says that there are none left");
        }).thenSucceed();
    }

    /** Each line of a factory takes another one. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void aLineForEach(GameTestHelper h) {
        var rig = rig(h);
        rig.upload("mekanism:ultimate_smelting_factory", tile -> {});
        var swords = swords(50);
        any(rig, 0, swords.getFirst());
        int[] most = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var sword : swords) rig.stock(sword, 1);
            h.onEachTick(() -> most[0] = Math.max(most[0], (int) IntStream.range(0, slots(rig, 0).getSlots()).filter(slot -> slots(rig, 0).getStackInSlot(slot).is(Items.IRON_SWORD)).count()));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) == 50, rig.count(NUGGET) + " of 50 nuggets")).thenExecute(() -> h.assertTrue(most[0] == 9, "Only " + most[0] + " of nine lines had one")).thenSucceed();
    }

    /** What has a place of its own goes by what the player has said there. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void whoeverIsOnTheListGoesByThat(GameTestHelper h) {
        var rig = rig(h);
        centrifuge(rig);
        var combs = combs(rig, COMB, 4);
        any(rig, 0, combs.get(1));
        rig.feed(1, -1, combs.getFirst(), 2);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var comb : combs) rig.stock(comb, 10);
            h.onEachTick(() -> {
                var in = slots(rig, 0).getStackInSlot(1);
                h.assertTrue(!combs.getFirst().matches(in) || in.getCount() <= 2, "There are " + in.getCount() + " of it in there, instead of two");
            });
        }).thenWaitUntil(() -> h.assertTrue(combs.stream().allMatch(comb -> rig.count(comb) == 0), "Waiting for all four: " + combs.stream().map(rig::count).toList())).thenSucceed();
    }

    /** The combs and blocks that anybody knows are items of their own. A centrifuge would take them, but nobody has asked for that. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void plainOnesStay(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 2; i++) centrifuge(rig, "upgrade_productivity_4", "upgrade_productivity_4");
        List<AEItemKey> combs = combs(rig, COMB, 3), blocks = combs(rig, BLOCK, 3), plain = List.of(AEItemKey.of(Items.HONEYCOMB), AEItemKey.of(Items.HONEYCOMB_BLOCK));
        Consumer<List<AEItemKey>> stay = keys -> h.assertTrue(keys.stream().allMatch(key -> rig.count(key) == 40), "Nobody has asked for these: " + keys.stream().map(rig::count).toList());
        Consumer<List<AEItemKey>> go = keys -> h.assertTrue(keys.stream().allMatch(key -> rig.count(key) == 0), "Still there: " + keys.stream().map(rig::count).toList());
        any(rig, 0, combs.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> Stream.of(combs, blocks, plain).flatMap(List::stream).forEach(key -> rig.stock(key, 40)))
                .thenWaitUntil(() -> go.accept(combs)).thenIdle(200).thenExecute(() -> {
                    stay.accept(blocks);
                    stay.accept(plain);
                    any(rig, 1, blocks.getFirst());
                }).thenWaitUntil(() -> go.accept(blocks)).thenIdle(200).thenExecute(() -> {
                    stay.accept(plain);
                    for (int i = 0; i < 2; i++) rig.feed(2 + i, -1, plain.get(i), 0);
                }).thenWaitUntil(() -> go.accept(plain)).thenSucceed();
    }

    /** Whoever does not come from here has no recipe. Most of what there is may be of that sort. */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void uselessOnesStayWhereTheyAre(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 2; i++) centrifuge(rig);
        var good = combs(rig, COMB, 3);
        var useless = IntStream.range(0, 50).mapToObj(i -> comb(h, COMB, "nobody_" + i)).toList();
        any(rig, 0, useless.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var comb : useless) rig.stock(comb, 900);
            for (var comb : good) rig.stock(comb, 40);
        }).thenWaitUntil(() -> h.assertTrue(good.stream().allMatch(comb -> rig.count(comb) < 40), "Waiting for the good ones: " + good.stream().map(rig::count).toList())).thenExecute(() -> {
            h.assertTrue(useless.stream().allMatch(comb -> rig.count(comb) == 900), "What is no use went in");
            h.assertFalse(shown(rig, 0).contains("refused"), "It says that nothing goes in, only because of the one on the list");
        }).thenSucceed();
    }

    /** So many of them that they could be asked about for ever. The good ones come last, because there are only a few. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void moreUselessOnesThanAnything(GameTestHelper h) {
        var rig = new AutoRig(h, Stream.concat(Stream.generate(AEItems.ITEM_CELL_64K::stack).limit(9), Stream.of(AEItems.FLUID_CELL_64K.stack())).toArray(ItemStack[]::new));
        h.onEachTick(rig::power);
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.r.room.souls = 100_000;
        centrifuge(rig);
        var good = combs(rig, COMB, 3);
        any(rig, 0, good.getFirst());
        Runnable bring = () -> { for (var comb : good) rig.stock(comb, 4); }, gone = () -> h.assertTrue(good.stream().allMatch(comb -> rig.count(comb) == 0), "Still asking: " + good.stream().map(rig::count).toList());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { for (int i = 0; i < 560; i++) rig.stock(comb(h, COMB, "nobody_" + i), 9); }).thenExecute(bring).thenWaitUntil(gone)
                .thenIdle(1300).thenExecute(bring).thenWaitUntil(gone).thenSucceed(); // The first ones may be asked again by then.
    }

    /** Three machines, and hundreds of kinds that are no use to any of them. Nobody asks about all of those at once. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void aFewQuestionsAtATime(GameTestHelper h) {
        var rig = new AutoRig(h, Stream.generate(AEItems.ITEM_CELL_64K::stack).limit(8).toArray(ItemStack[]::new));
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        for (int i = 0; i < 3; i++) rig.upload("mekanism:enrichment_chamber", tile -> {});
        any(rig, 0, comb(h, COMB, "nobody"));
        // All that any of them was ever asked about. Each forgets what it was told now and then, and the others may ask in that very tick.
        var seen = new HashSet<List<Object>>();
        int[] most = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 0; i < 400; i++) rig.stock(comb(h, COMB, "nobody_" + i), 1);
            h.onEachTick(() -> {
                int before = seen.size();
                for (var machine : rig.w.machines) for (var key : machine.entrances.keySet()) seen.add(List.of(machine.id, key));
                most[0] = Math.max(most[0], seen.size() - before);
            });
        }).thenWaitUntil(() -> h.assertTrue(seen.size() >= 1000, "Only " + seen.size() + " questions yet")).thenExecute(() -> h.assertTrue(most[0] < 400, most[0] + " questions in a single tick")).thenSucceed();
    }

    /** A centrifuge would take those into the slots for its products, whoever brings them, and be full before long. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void nothingStraysIntoTheOutput(GameTestHelper h) {
        var rig = rig(h);
        var useless = comb(h, COMB, "nobody");
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(IRON, 1), of(useless, 1)));
        rig.r.core.network().patternsChanged();
        centrifuge(rig);
        rig.feed(0, -1, useless, 0);
        rig.feed(1, 0, useless, 0);
        var cpu = new Cpu(rig.r.core, IRON, 1, 0, of(useless, 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(useless, 100);
            h.onEachTick(cpu::tick);
        }).thenIdle(200).thenExecute(() -> {
            h.assertTrue(rig.count(useless) == 100 && cpu.done == 0, "It got in: " + rig.count(useless) + " are left, " + cpu.done + " ordered");
            h.assertTrue(shown(rig, 0).getBoolean("refused") && shown(rig, 1).getBoolean("refused"), "Nobody says so");
        }).thenSucceed();
    }

    /** Made to order is only what is on the list, and not before all the others are gone. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void onlyMakesWhatIsOnTheList(GameTestHelper h) {
        AEItemKey cobble = AEItemKey.of(Items.COBBLESTONE), stone = AEItemKey.of(Items.STONE), smooth = AEItemKey.of(Items.SMOOTH_STONE), slate = AEItemKey.of(Items.COBBLED_DEEPSLATE);
        var named = new ItemStack(Items.STONE);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Rosetta"));
        var rosetta = AEItemKey.of(named);
        var rig = rig(h);
        var r = rig.r;
        r.level.setBlockAndUpdate(r.core.getBlockPos().east(2), AEBlocks.CRAFTING_STORAGE_16K.block().defaultBlockState());
        rig.w.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        var producer = new Workshop("Stone");
        r.room.workshops.add(producer);
        producer.resize(1);
        producer.patterns.set(0, pattern(of(stone, 1), of(cobble, 1)));
        producer.patterns.set(1, pattern(of(rosetta, 1), of(slate, 1))); // Nobody has asked for more of these.
        r.core.changed();
        Consumer<BlockEntity> coal = tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL_BLOCK, 64));
        rig.upload(producer, "minecraft:furnace", coal);
        for (int i = 0; i < 3; i++) rig.upload("minecraft:furnace", coal);
        any(rig, 0, stone);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> rig.stock(stone, 3)).thenWaitUntil(() -> h.assertTrue(rig.count(stone) == 0, "Waiting for the plain ones"))
                .thenExecute(() -> rig.stock(rosetta, 6)).thenIdle(25).thenExecute(() -> {
            rig.stock(cobble, 50);
            rig.stock(slate, 50);
            h.onEachTick(() -> h.assertTrue(rig.count(rosetta) == 0 || rig.count(cobble) == 50, "It makes stone although there is some left"));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(smooth) >= 12, rig.count(smooth) + " smooth stone, " + rig.count(cobble) + " cobblestone left")).thenExecute(() -> h.assertTrue(rig.count(slate) == 50, "It has ordered what is not on the list")).thenSucceed();
    }

    /** Two in one installation, side by side. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void inASet(GameTestHelper h) {
        var rig = rig(h);
        centrifuge(rig);
        var combs = combs(rig, COMB, 8);
        rig.withdraw();
        InsideFirstTests.sideBySide(rig, CENTRIFUGE, CENTRIFUGE);
        PartTests.nameAll(h, rig.w, rig.w.machines.getFirst());
        any(rig, 0, combs.getFirst());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { for (var comb : combs) rig.stock(comb, 5); })
                .thenWaitUntil(() -> h.assertTrue(combs.stream().allMatch(comb -> rig.count(comb) == 0), "Waiting for all eight: " + combs.stream().map(rig::count).toList())).thenSucceed();
    }

    /** A sword that comes out repaired is a product, even though swords are what goes in. But not one that is still in there. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aProductMayBeTheSameItem(GameTestHelper h) {
        var rig = rig(h);
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(IRON, 1), of(RAW, 1)));
        rig.r.core.network().patternsChanged();
        rig.upload("mekanism:energized_smelter", tile -> {});
        var swords = swords(2);
        any(rig, 0, swords.get(0));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(swords.get(1), 1))
                .thenWaitUntil(() -> h.assertTrue(rig.count(swords.get(1)) == 0, "Waiting for it to go in")).thenIdle(2).thenExecute(() -> {
                    h.assertTrue(rig.w.ingredient(swords.get(1)), "The one in there could come out as a product");
                    h.assertTrue(rig.w.ingredient(swords.get(0)), "The one on the list as well");
                    h.assertFalse(rig.w.ingredient(AEItemKey.of(Items.IRON_SWORD)), "A new one would never come out");
                }).thenSucceed();
    }
}
