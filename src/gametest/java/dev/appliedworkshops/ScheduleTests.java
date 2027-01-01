package dev.appliedworkshops;

import static dev.appliedworkshops.FeedTests.*;

import appeng.api.config.SchedulingMode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEItems;
import cy.jdkdigital.productivebees.setup.BeeReloadListener;
import cy.jdkdigital.productivelib.common.block.entity.UpgradeableBlockEntity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** The player has chosen another order than that of the list. Then each machine gets a portion of one thing, and something else once that is used up. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ScheduleTests {
    private static AutoRig rig(GameTestHelper h, SchedulingMode schedule) {
        var rig = FeedTests.rig(h);
        rig.w.schedule = schedule;
        return rig;
    }
    private static AutoRig inTurn(GameTestHelper h) { return rig(h, SchedulingMode.ROUNDROBIN); }
    /** Every portion that turns up in the first slot of a machine, as "8 raw_iron". */
    private static List<String> portions(AutoRig rig, int machine) {
        var portions = new ArrayList<String>();
        ItemStack[] last = {ItemStack.EMPTY};
        rig.h.onEachTick(() -> {
            if (rig.w.machines.size() <= machine || rig.tile(machine) == null) return;
            var now = first(rig, machine);
            if (!now.isEmpty() && (now.getCount() > last[0].getCount() || !now.is(last[0].getItem()))) portions.add(now.getCount() + " " + now.getItem());
            last[0] = now.copy();
        });
        return portions;
    }
    private static ItemStack first(AutoRig rig, int machine) { return rig.tile(machine) instanceof Container furnace ? furnace.getItem(0) : lines(rig, machine).get(0); }
    private static List<String> expected(int each, AEItemKey... keys) { return Stream.of(keys).map(key -> each + " " + key.getItem()).toList(); }
    private static void starts(GameTestHelper h, List<String> portions, List<String> expected) {
        h.assertTrue(portions.size() >= expected.size(), "Only " + portions);
        h.assertTrue(portions.subList(0, expected.size()).equals(expected), "They were " + portions);
    }

    /** One furnace, three ores and no number: a stack of each, one after the other, and then all over again. */
    @GameTest(template = "empty", timeoutTicks = 6500)
    public static void aStackOfEach(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 0, RAW, COBBLE, SAND);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND)).thenWaitUntil(() -> starts(h, portions, expected(64, RAW, COBBLE, SAND, RAW)))
                .thenExecute(() -> h.assertTrue(counts(rig, IRON, STONE, GLASS).equals(List.of(64L, 64L, 64L)), "It was not all used up: " + counts(rig, IRON, STONE, GLASS))).thenSucceed();
    }

    /** When it is the turn of what has run out, another one gets in. As long as there is any, nobody has to hear about it, and least of all now and then. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void skippedIsNotMissing(GameTestHelper h) { skipped(h, SchedulingMode.ROUNDROBIN); }
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void skippedByChanceIsNotMissing(GameTestHelper h) { skipped(h, SchedulingMode.RANDOM); }
    private static void skipped(GameTestHelper h, SchedulingMode schedule) {
        var rig = rig(h, schedule);
        rig.upload(SMELTER, QUICK);
        supply(rig, 8, RAW, RAW_GOLD, COBBLE);
        int[] ticks = {0, 0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 60, RAW, COBBLE)).thenIdle(120).thenExecute(() -> { // Until just now there was nothing at all.
            h.onEachTick(() -> {
                if (rig.count(RAW) < 8 || rig.count(COBBLE) < 8) return;
                ticks[0]++;
                if (missing(rig, 1)) ticks[1]++;
            });
        }).thenWaitUntil(() -> h.assertTrue(rig.count(RAW) == 0 && rig.count(COBBLE) == 0 && missing(rig, 0) && missing(rig, 1) && missing(rig, 2), "Nobody hears that there is nothing left"))
                .thenExecute(() -> h.assertTrue(ticks[0] > 100 && ticks[1] == 0, "For " + ticks[1] + " of " + ticks[0] + " ticks the page said that the gold is missing")).thenSucceed();
    }
    private static boolean missing(AutoRig rig, int slot) {
        return CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.SUPPLIES, rig.w.id, 0, 0).getList("entries", Tag.TAG_COMPOUND).getCompound(slot).getBoolean("missing");
    }

    /** Eight is what the player has written. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void eightOfEach(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 8, RAW, COBBLE, SAND);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND)).thenWaitUntil(() -> starts(h, portions, expected(8, RAW, COBBLE, SAND, RAW, COBBLE, SAND, RAW))).thenSucceed();
    }

    /** Six furnaces and three ores. None of them begins with the same as the one before it. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void eachBeginsWithAnother(GameTestHelper h) {
        var rig = inTurn(h);
        for (int i = 0; i < 6; i++) rig.upload("minecraft:furnace", tile -> {});
        supply(rig, 0, RAW, COBBLE, SAND);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(25).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND)).thenWaitUntil(() -> h.assertTrue(IntStream.range(0, 6).noneMatch(i -> first(rig, i).isEmpty()), "Waiting for all six"))
                .thenExecute(() -> {
                    var got = IntStream.range(0, 6).mapToObj(i -> first(rig, i).getItem()).toList();
                    for (var ore : List.of(RAW, COBBLE, SAND)) h.assertTrue(got.stream().filter(item -> item == ore.getItem()).count() == 2, "They got " + got);
                }).thenSucceed();
    }

    /** Fifty furnaces and nine things to cook. Each may only ask about a few of them at a time, but nobody has to wait for long. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aLongRow(GameTestHelper h) {
        var rig = inTurn(h);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        for (int i = 0; i < 50; i++) rig.upload("minecraft:furnace", tile -> {});
        var things = Stream.concat(Stream.of(ORES), Stream.of(Items.CLAY_BALL, Items.NETHERRACK, Items.CACTUS, Items.POTATO).map(AEItemKey::of)).toArray(AEKey[]::new);
        supply(rig, 0, things);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 5000, things)).thenIdle(60).thenExecute(() -> {
            long idle = IntStream.range(0, 50).filter(i -> first(rig, i).isEmpty()).count();
            h.assertTrue(idle == 0, idle + " of 50 have nothing");
        }).thenSucceed();
    }

    /** The lines of a factory as well, and with five ores for three lines everybody gets a turn. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void threeLinesFiveOres(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload("mekanism:basic_smelting_factory", QUICK);
        supply(rig, 8, ORES);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, ORES)).thenWaitUntil(() -> h.assertTrue(lines(rig, 0).stream().noneMatch(ItemStack::isEmpty), "Waiting for all three"))
                .thenExecute(() -> h.assertTrue(lines(rig, 0).stream().map(ItemStack::getItem).distinct().count() == 3, "They began with " + lines(rig, 0))).thenIdle(2000)
                .thenExecute(() -> h.assertTrue(counts(rig, COOKED).stream().allMatch(count -> count >= 40 && count <= 90), "Not shared out: " + counts(rig, COOKED))).thenSucceed();
    }

    /** Two raw gold are not enough for anything, and nobody waits for them here either. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void twoGoldAreLeftInTurn(GameTestHelper h) { twoGold(inTurn(h)); }

    /** A blast furnace only takes the iron, and the furnace next to it gets everything all the same. Each has a turn of its own. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void nextToAPickyOne(GameTestHelper h) {
        var rig = inTurn(h);
        for (String id : List.of("minecraft:furnace", "minecraft:blast_furnace", "minecraft:blast_furnace")) rig.upload(id, tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL_BLOCK, 9)));
        supply(rig, 1, RAW, COBBLE, SAND);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND)).thenWaitUntil(() -> h.assertTrue(portions.size() >= 9, "Only " + portions))
                .thenExecute(() -> { for (int i = 3; i < 9; i++) h.assertTrue(portions.get(i).equals(portions.get(i - 3)) && !portions.get(i).equals(portions.get(i - 1)), "The furnace got " + portions); }).thenSucceed();
    }

    /** Raw ore goes three at a time, so a stack of it is only 63, and two of it are three. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void wholeLoads(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(CHAMBER, QUICK);
        supply(rig, 2, RAW, RAW_COPPER);
        rig.feed(2, -1, RAW_GOLD, 0);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, RAW_COPPER, RAW_GOLD))
                .thenWaitUntil(() -> starts(h, portions, List.of("3 " + Items.RAW_IRON, "3 " + Items.RAW_COPPER, "63 " + Items.RAW_GOLD, "3 " + Items.RAW_IRON, "3 " + Items.RAW_COPPER))).thenSucceed();
    }

    /** The same evening as in {@link FeedTests}, one portion after the other. */
    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void anEveningInTurn(GameTestHelper h) { evening(inTurn(h), 2, 2, "mekanism:advanced_enriching_factory"); }

    /** Four sands make a sandstone, and the player has written ten. After two of them there are two sands left, which get some more once it is clear that nothing happens any more. There are only two slots, so nothing else gets in before that. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void theRestOfAPortion(GameTestHelper h) {
        AEItemKey dust = AEItemKey.of(Items.GLOWSTONE_DUST);
        AEKey[] made = {AEItemKey.of(Items.SANDSTONE), AEItemKey.of(Items.GLOWSTONE)};
        var rig = inTurn(h);
        Mixer.upload(rig, 2, 20, new Mixer.Recipe(Cpu.of(AEItemKey.of(Items.SANDSTONE), 1), Cpu.of(SAND, 4)), new Mixer.Recipe(Cpu.of(AEItemKey.of(Items.GLOWSTONE), 1), Cpu.of(dust, 4)));
        supply(rig, 10, SAND, dust);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, SAND, dust)).thenWaitUntil(() -> h.assertTrue(counts(rig, made).stream().allMatch(count -> count >= 8), "Stuck at " + counts(rig, made)))
                .thenExecute(() -> h.assertTrue(h.getTick() > 1000, "It has not run out of anything after " + h.getTick())).thenSucceed();
    }

    /** A machine that needs two things at once, and takes just anything. There is no tin yet, so the copper must not have all the room. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void bothIngredients(GameTestHelper h) {
        var rig = inTurn(h);
        mixer(rig);
        supply(rig, 0, COPPER_DUST, TIN_DUST);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COPPER_DUST, 500)).thenIdle(200).thenExecute(() -> rig.stock(TIN_DUST, 500))
                .thenWaitUntil(() -> h.assertTrue(rig.count(BRONZE) >= 8, "Only " + rig.count(BRONZE))).thenSucceed();
    }

    /** Two alloys, and one of each at a time. What is refused while the first one is made gets in after that, so both are made. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void twoAlloysInTurn(GameTestHelper h) { twoAlloys(inTurn(h)); }
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void twoAlloysAtRandom(GameTestHelper h) { twoAlloys(rig(h, SchedulingMode.RANDOM)); }

    private static void twoAlloys(AutoRig rig) {
        var h = rig.h;
        rig.upload(ALLOYER, CAPACITOR);
        supply(rig, 1, GOLD, SOUL_SAND, IRON, PEARL);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, GOLD, SOUL_SAND, IRON, PEARL))
                .thenWaitUntil(() -> h.assertTrue(rig.count(SOULARIUM) > 0 && rig.count(PULSATING) > 0, rig.count(SOULARIUM) + " soularium, " + rig.count(PULSATING) + " pulsating")).thenSucceed();
    }

    /** The same row of inscribers as in {@link FeedTests}, with four of each at a time. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void nobodyStandsEmptyInTurn(GameTestHelper h) { inscribers(inTurn(h), 4); }

    /** There is no cobblestone for a while. Nobody waits for that, and as soon as somebody brings some it has its turn again. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void whatIsMissingIsLeftOut(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 4, RAW, COBBLE, SAND);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, SAND)).thenWaitUntil(() -> starts(h, portions, expected(4, RAW, SAND, RAW, SAND, RAW))).thenExecute(() -> {
            portions.clear();
            rig.stock(COBBLE, 500);
        }).thenWaitUntil(() -> h.assertTrue(portions.size() >= 6, "Only " + portions)).thenExecute(() -> {
            int from = portions.indexOf(expected(4, COBBLE).get(0));
            h.assertTrue(from >= 0 && from < 3, "No stone again: " + portions);
            h.assertTrue(portions.subList(from, from + 3).equals(expected(4, COBBLE, SAND, RAW)), "Not in turn: " + portions);
        }).thenSucceed();
    }

    /** The one whose turn it is has been taken off the list. It goes on with what was next. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void theLastOneIsGone(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 8, RAW, COBBLE, SAND, RAW_COPPER);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND, RAW_COPPER)).thenWaitUntil(() -> starts(h, portions, expected(8, RAW, COBBLE)))
                .thenExecute(() -> rig.feed(1, -1, null, 0)).thenWaitUntil(() -> starts(h, portions, expected(8, RAW, COBBLE, SAND, RAW_COPPER, RAW, SAND))).thenSucceed();
    }

    /** One slot for all combs of a swarm, and one centrifuge for them. Every kind of them has its turn before any has a second one. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void combsInTurn(GameTestHelper h) {
        var rig = inTurn(h);
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.r.room.souls = 100_000;
        rig.upload("productivebees:heated_centrifuge", tile -> {
            var slots = ((UpgradeableBlockEntity) tile).getUpgradeHandler().orElseThrow(IllegalStateException::new);
            for (int i = 0; i < 4; i++) slots.setStackInSlot(i, new ItemStack(AutoRig.item("productivebees:upgrade_productivity_4")));
        }).surges = 6;
        var slots = Caps.at(rig.r.storage, ForgeCapabilities.ITEM_HANDLER, rig.w.machines.get(0).main(), null);
        var combs = BeeReloadListener.INSTANCE.getData().keySet().stream().filter(bee -> bee.startsWith("productivebees:"))
                .map(bee -> (AEItemKey) AddonOrderTests.stack(h, "1 productivebees:configurable_honeycomb{EntityTag:{type:\"" + bee + "\"}}").what())
                .filter(comb -> slots.isItemValid(1, comb.toStack())).sorted((a, b) -> a.toString().compareTo(b.toString())).limit(24).toList();
        rig.feed(0, -1, combs.get(0), 4);
        var turns = new ArrayList<AEItemKey>();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var comb : combs) rig.stock(comb, 200);
            h.onEachTick(() -> {
                var in = AEItemKey.of(slots.getStackInSlot(1));
                if (in != null && (turns.isEmpty() || !turns.get(turns.size() - 1).equals(in))) turns.add(in);
            });
        }).thenWaitUntil(() -> h.assertTrue(turns.size() >= 49, "Only " + turns.size() + " turns yet")).thenExecute(() -> {
            for (int round : new int[] {0, 24}) h.assertTrue(new HashSet<>(turns.subList(round, round + 24)).size() == 24, "Some had two turns before others had one: " + turns.stream().map(combs::indexOf).toList());
        }).thenSucceed();
    }

    /** Water has no turn, and neither has coal: there is always as much of them as goes in. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void waterAndCoalJustFlow(GameTestHelper h) {
        var water = AEFluidKey.of(Fluids.WATER);
        var rig = inTurn(h);
        var tanks = new Tanks(drained -> Tanks.IN);
        tanks.connect(rig.r.storage, rig.upload("minecraft:enchanting_table", tile -> {}).pos);
        rig.upload("minecraft:furnace", tile -> {});
        rig.feed(0, -1, water, 0);
        rig.feed(1, -1, COAL, 0);
        supplyFrom(rig, 2, RAW, COBBLE);
        var furnace = (Container) rig.tile(1);
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenExecute(() -> {
            rig.stock(water, 100_000);
            stock(rig, 500, COAL, RAW, COBBLE);
        }).thenWaitUntil(() -> h.assertTrue(tanks.amount(Tanks.IN) == 1000 && furnace.getItem(1).getCount() >= 63 && !furnace.getItem(0).isEmpty(), "Not full yet")).thenExecute(() -> {
            tanks.set(Tanks.IN, water.toStack(300));
            furnace.getItem(1).setCount(5);
        }).thenIdle(2).thenExecute(() -> h.assertTrue(tanks.amount(Tanks.IN) == 1000 && furnace.getItem(1).getCount() >= 63, "It waits for a turn, with " + tanks.amount(Tanks.IN) + " mB and " + furnace.getItem(1)))
                .thenExecute(() -> Tanks.disconnect(rig.r.storage, rig.w.machines.get(0).pos)).thenSucceed();
    }
    private static void supplyFrom(AutoRig rig, int slot, AEKey... keys) { for (int i = 0; i < keys.length; i++) rig.feed(slot + i, -1, keys[i], 2); }

    /** Whoever has just chosen this wants to see it. A furnace takes ten minutes for a stack, so for a minute after the player has touched the list it is only four of each. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void justATasteAtFirst(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 500, RAW, COBBLE, SAND);
            list(rig, 0, RAW);
            list(rig, 1, COBBLE);
            list(rig, 2, SAND);
        }).thenWaitUntil(() -> starts(h, portions, expected(4, RAW, COBBLE, SAND, RAW, COBBLE, SAND))).thenWaitUntil(() -> h.assertTrue(portions.get(portions.size() - 1).startsWith("64 "), "Still " + portions.get(portions.size() - 1)))
                .thenExecute(() -> h.assertTrue(portions.stream().filter(portion -> portion.startsWith("4 ")).count() >= 12, "Not even for a minute: " + portions)).thenSucceed();
    }

    /** Another number says nothing about what is still to come. So there is no such minute after that. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void onlyAnotherNumber(GameTestHelper h) {
        var rig = inTurn(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 0, RAW, COBBLE, SAND);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND)).thenWaitUntil(() -> starts(h, portions, expected(64, RAW))).thenIdle(600)
                .thenExecute(() -> rig.r.ok(CoreActions.execute(rig.r.owner, rig.r.core, "supply", rig.w.id, 2, 3, "8"))).thenWaitUntil(() -> starts(h, portions, List.of("64 " + Items.RAW_IRON, "64 " + Items.COBBLESTONE, "8 " + Items.SAND))).thenSucceed();
    }

    /** Any of them, and not always the same one after the other. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void anyOfThem(GameTestHelper h) {
        var rig = rig(h, SchedulingMode.RANDOM);
        rig.upload(SMELTER, QUICK);
        supply(rig, 2, RAW, COBBLE, SAND, RAW_COPPER);
        var portions = portions(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE, SAND, RAW_COPPER)).thenWaitUntil(() -> h.assertTrue(portions.size() >= 40, "Only " + portions.size())).thenExecute(() -> {
            h.assertTrue(new HashSet<>(portions).size() == 4, "Not all of them: " + portions);
            h.assertTrue(IntStream.range(1, 40).mapToObj(i -> portions.get(i - 1) + " > " + portions.get(i)).distinct().count() > 4, "Always in the same order: " + portions);
        }).thenSucceed();
    }

    /** From one to the other and back, while there is a stack of iron in there. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void atOnce(GameTestHelper h) {
        var rig = FeedTests.rig(h);
        rig.upload(SMELTER, QUICK);
        supply(rig, 0, RAW, COBBLE);
        Consumer<SchedulingMode> choose = schedule -> rig.r.ok(CoreActions.execute(rig.r.owner, rig.r.core, "schedule", rig.w.id, 0, schedule.ordinal(), ""));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, RAW, COBBLE)).thenWaitUntil(() -> h.assertTrue(first(rig, 0).getCount() == 64, "Waiting for a stack")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(first(rig, 0).getCount() >= 63, "Not kept full")).thenExecute(() -> choose.accept(SchedulingMode.ROUNDROBIN)).thenIdle(100)
                .thenExecute(() -> h.assertTrue(first(rig, 0).getCount() < 61, "Still kept full")).thenExecute(() -> choose.accept(SchedulingMode.DEFAULT)).thenIdle(25)
                .thenExecute(() -> h.assertTrue(first(rig, 0).getCount() >= 63, "Not filled up again")).thenSucceed();
    }

    /** What has to be made first is ordered when its turn comes, and does not hold up the others until it is there. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void madeToOrder(GameTestHelper h) {
        AEItemKey smooth = AEItemKey.of(Items.SMOOTH_STONE);
        var rig = stoneMaker(h);
        rig.w.schedule = SchedulingMode.ROUNDROBIN;
        supply(rig, 4, RAW, STONE);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> stock(rig, 100, RAW, COBBLE))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= 20 && rig.count(smooth) >= 20, rig.count(IRON) + " iron, " + rig.count(smooth) + " smooth stone")).thenSucceed();
    }

    /** Not even if that comes before them on the list. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void theFirstOneIsMadeToOrderInTurn(GameTestHelper h) {
        var rig = stoneMaker(h);
        rig.w.schedule = SchedulingMode.ROUNDROBIN;
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            stock(rig, 100, RAW, COBBLE);
            supply(rig, 4, STONE, RAW);
        }).thenIdle(10).thenExecute(() -> h.assertTrue(rig.count(RAW) == 96, "It waits for the stone")).thenSucceed();
    }

    /** One ingredient is there, and the other one has to be made. The same as in {@link FeedTests}. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void goldToOrderInTurn(GameTestHelper h) { goldToOrder(h, SchedulingMode.ROUNDROBIN, SOUL_SAND, GOLD); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void goldToOrderFirstInTurn(GameTestHelper h) { goldToOrder(h, SchedulingMode.ROUNDROBIN, GOLD, SOUL_SAND); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void ironToOrderInTurn(GameTestHelper h) { ironToOrder(h, SchedulingMode.ROUNDROBIN, FLINT, IRON); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void ironToOrderFirstInTurn(GameTestHelper h) { ironToOrder(h, SchedulingMode.ROUNDROBIN, IRON, FLINT); }
}
