package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.config.SchedulingMode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.api.Upgrade;
import mekanism.common.attachments.FormulaAttachment;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.machine.TileEntityFormulaicAssemblicator;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Several supplies and no orders, and the bus brings them as AE2's own does by default: in the order of the list, and all that goes in. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class FeedTests {
    static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), RAW_COPPER = AEItemKey.of(Items.RAW_COPPER), RAW_GOLD = AEItemKey.of(Items.RAW_GOLD), COBBLE = AEItemKey.of(Items.COBBLESTONE), SAND = AEItemKey.of(Items.SAND),
            COAL = AEItemKey.of(Items.COAL), IRON = AEItemKey.of(Items.IRON_INGOT), COPPER = AEItemKey.of(Items.COPPER_INGOT), GOLD = AEItemKey.of(Items.GOLD_INGOT), STONE = AEItemKey.of(Items.STONE), GLASS = AEItemKey.of(Items.GLASS),
            REDSTONE = AEItemKey.of(Items.REDSTONE);
    static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    static final AEItemKey[] ORES = {RAW, COBBLE, SAND, RAW_COPPER, RAW_GOLD}, COOKED = {IRON, STONE, GLASS, COPPER, GOLD};
    static final String SMELTER = "mekanism:energized_smelter", CHAMBER = "mekanism:enrichment_chamber", SMELTERS = "mekanism:ultimate_smelting_factory", CHAMBERS = "mekanism:ultimate_enriching_factory", MIXER = "modern_industrialization:electric_mixer", ALLOYER = "enderio:alloy_smelter";
    static final Consumer<BlockEntity> QUICK = tile -> ((TileEntityMekanism) tile).getComponent().addUpgrades(Upgrade.SPEED, 8);
    static final Consumer<BlockEntity> CAPACITOR = tile -> {
        var machine = (PoweredMachineBlockEntity) tile;
        machine.getInventory().setStackInSlot(machine.getCapacitorSlotIndex(), new ItemStack(AutoRig.item("enderio:basic_capacitor")));
    };

    static AEItemKey item(String id) { return AEItemKey.of(AutoRig.item(id)); }
    static AutoRig rig(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        h.onEachTick(rig::power);
        return rig;
    }
    static void supply(AutoRig rig, long amount, AEKey... keys) { for (int i = 0; i < keys.length; i++) rig.feed(i, -1, keys[i], amount); }
    static void stock(AutoRig rig, long amount, AEKey... keys) { for (var key : keys) rig.stock(key, amount); }
    /** The player puts it on the list himself. */
    static void list(AutoRig rig, int slot, AEKey key) {
        rig.w.bus = AEParts.EXPORT_BUS.stack();
        rig.r.ok(CoreActions.execute(rig.r.owner, rig.r.core, "supply", rig.w.id, slot, 0, "", key));
    }
    static List<Long> counts(AutoRig rig, AEKey... keys) { return Stream.of(keys).map(rig::count).toList(); }
    /** What lies in the slots that a machine of Mekanism works on. */
    static List<ItemStack> lines(AutoRig rig, int machine) {
        return ((TileEntityMekanism) rig.tile(machine)).getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).map(slot -> slot.getStack()).toList();
    }
    /** All that lies in there, whatever it is for. */
    static List<ItemStack> inside(AutoRig rig, int machine) {
        var items = rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, rig.w.machines.get(machine).main(), null);
        return IntStream.range(0, items.getSlots()).mapToObj(items::getStackInSlot).filter(stack -> !stack.isEmpty()).toList();
    }
    static boolean hold(AutoRig rig, AEItemKey key, int least) {
        return IntStream.range(0, rig.w.machines.size()).allMatch(i -> lines(rig, i).stream().allMatch(stack -> key.matches(stack) && stack.getCount() >= least));
    }

    /** A row of furnaces, and five ores. All of them are kept full of the first one for as long as there is any. Then all go on with the second one. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void oneOreAfterTheOther(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 3; i++) rig.upload(SMELTER, QUICK);
        supply(rig, 0, ORES);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 500, ORES)).thenWaitUntil(() -> h.assertTrue(hold(rig, RAW, 64), "Waiting for a stack each"))
                .thenExecuteFor(200, () -> h.assertTrue(hold(rig, RAW, 63), "Not kept full")).thenExecute(() -> {
                    h.assertTrue(counts(rig, ORES).subList(1, 5).equals(List.of(500L, 500L, 500L, 500L)), "The others are not left alone: " + counts(rig, ORES));
                    rig.take(RAW, 500);
                }).thenWaitUntil(() -> h.assertTrue(hold(rig, COBBLE, 63), "They do not go on: " + counts(rig, ORES)))
                .thenExecute(() -> h.assertTrue(counts(rig, ORES).subList(2, 5).equals(List.of(500L, 500L, 500L)), "Not the second one: " + counts(rig, ORES))).thenSucceed();
    }

    /** One at a time, and each takes only a few ticks. The next one is there as soon as that is used up. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void nobodyWaitsForTheNextOne(GameTestHelper h) {
        var rig = rig(h);
        rig.upload(SMELTER, QUICK).surges = SoulBoost.MAX;
        rig.r.room.souls = 100_000;
        supply(rig, 1, RAW);
        long[] then = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 500)).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= 2, "Waiting for the first ones")).thenExecute(() -> then[0] = rig.count(IRON))
                .thenIdle(400).thenExecute(() -> h.assertTrue(rig.count(IRON) >= then[0] + 60, "Only " + (rig.count(IRON) - then[0]) + " in 400 ticks")).thenSucceed();
    }

    /** Nine lines, and five ores side by side. With nothing left but iron all nine of them do that. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void aLineForEachOre(GameTestHelper h) {
        var rig = rig(h);
        rig.upload("mekanism:ultimate_smelting_factory", tile -> {});
        supply(rig, 0, ORES);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 1000, ORES)).thenWaitUntil(() -> h.assertTrue(lines(rig, 0).stream().noneMatch(ItemStack::isEmpty), "Waiting for all nine"))
                .thenExecute(() -> h.assertTrue(lines(rig, 0).stream().map(ItemStack::getItem).distinct().count() == 5, "They do " + lines(rig, 0))).thenExecute(() -> {
                    for (int i = 1; i < 5; i++) rig.take(ORES[i], 1000);
                    ((TileEntityMekanism) rig.tile(0)).getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).forEach(slot -> slot.setStack(ItemStack.EMPTY));
                }).thenWaitUntil(() -> h.assertTrue(hold(rig, RAW, 64), "They do " + lines(rig, 0))).thenSucceed();
    }

    /** All nine lines are full of iron when the first gold turns up. It gets one as soon as that has run dry, and not only when there is no iron any more. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aLineForTheGold(GameTestHelper h) {
        var rig = rig(h);
        rig.upload("mekanism:ultimate_smelting_factory", QUICK);
        supply(rig, 0, RAW, RAW_GOLD);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 5000)).thenWaitUntil(() -> h.assertTrue(hold(rig, RAW, 64), "Waiting for all nine")).thenExecute(() -> rig.stock(RAW_GOLD, 5000))
                .thenWaitUntil(() -> h.assertTrue(rig.count(GOLD) > 0, "No gold after " + rig.count(IRON) + " iron")).thenSucceed();
    }

    /** From then on eight of nine lines have something to do, on average. */
    private static void nineLines(AutoRig rig, GameTestSequence then, int ticks) {
        long[] sum = {0};
        then.thenExecuteFor(ticks, () -> sum[0] += lines(rig, 0).stream().filter(stack -> !stack.isEmpty()).count())
                .thenExecute(() -> rig.h.assertTrue(sum[0] >= 8L * ticks, "Only " + sum[0] * 10 / ticks / 10.0 + " of nine lines have something to do. They hold " + lines(rig, 0))).thenSucceed();
    }

    /** There has never been any gold. At first there is iron for two lines only, and then for all of them. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void moreIronComes(GameTestHelper h) {
        var rig = rig(h);
        rig.upload(SMELTERS, tile -> {});
        supply(rig, 0, RAW, RAW_GOLD);
        nineLines(rig, h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 110)).thenIdle(100).thenExecute(() -> rig.stock(RAW, 5000)).thenIdle(200), 200);
    }

    /** It takes three raw gold at once, and there are two left in the network. No line waits for those. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void twoGoldAreLeft(GameTestHelper h) { twoGold(rig(h)); }
    static void twoGold(AutoRig rig) {
        rig.upload(CHAMBERS, QUICK);
        supply(rig, 0, RAW, RAW_GOLD);
        nineLines(rig, rig.h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 60_000);
            rig.stock(RAW_GOLD, 2);
        }).thenIdle(600), 400);
    }

    /** That is what most of a day looks like: always enough iron, and every ten seconds a few of something else. */
    @GameTest(template = "empty", timeoutTicks = 8000)
    public static void aFewOfTheOthers(GameTestHelper h) {
        AEKey[] ores = {RAW, RAW_GOLD, RAW_COPPER, item("mekanism:raw_tin"), item("mekanism:raw_lead")};
        var random = new Random(5);
        var rig = rig(h);
        rig.upload(CHAMBERS, QUICK);
        supply(rig, 0, ores);
        nineLines(rig, h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 60_000);
            h.onEachTick(() -> { if (random.nextInt(200) == 0) rig.stock(ores[1 + random.nextInt(4)], 1 + random.nextInt(60)); });
        }).thenIdle(20), 6000);
    }

    /** The first thing that anybody does: a new factory, and iron on the list. More may follow, but each line works by itself, so none of them waits for that. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void allNineFromTheStart(GameTestHelper h) { fromTheStart(h, SMELTERS, RAW); }
    /** Not only Mekanism makes factories. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void allNineOfAnotherMod(GameTestHelper h) { fromTheStart(h, "mekmm:ultimate_recycling_factory", AEItemKey.of(Items.DIRT)); }

    private static void fromTheStart(GameTestHelper h, String id, AEItemKey key) {
        var rig = rig(h);
        rig.upload(id, tile -> {});
        nineLines(rig, h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(key, 5000);
            list(rig, 0, key);
        }).thenIdle(20), 200);
    }

    /** Raw ore goes three at a time. What is not enough for that waits in the network, instead of keeping all the others out. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void nothingIsLeftOver(GameTestHelper h) {
        AEItemKey iron = item("mekanism:dust_iron"), copper = item("mekanism:dust_copper"), gold = item("mekanism:dust_gold");
        var rig = rig(h);
        supply(rig, 0, RAW, RAW_COPPER, RAW_GOLD);
        rig.upload(CHAMBER, QUICK);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 64);
            rig.stock(RAW_COPPER, 50);
            rig.stock(RAW_GOLD, 31);
        }).thenWaitUntil(() -> h.assertTrue(counts(rig, iron, copper, gold).equals(List.of(84L, 64L, 40L)), "Made " + counts(rig, iron, copper, gold))).thenIdle(40).thenExecute(() -> {
            h.assertTrue(counts(rig, RAW, RAW_COPPER, RAW_GOLD).equals(List.of(1L, 2L, 1L)), "Some of it lies in the machine: " + counts(rig, RAW, RAW_COPPER, RAW_GOLD));
            rig.stock(RAW_COPPER, 1);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(copper) == 68, "The last ones are not taken")).thenSucceed();
    }

    /** What a player brings home over an evening: six ores, any number at any time. In the end all of it is done but for two of each at most, and those are in the network. Nobody else should have to wait for that. */
    @GameTest(template = "empty", timeoutTicks = 12000, batch = "evening")
    public static void anEveningOfThreeChambers(GameTestHelper h) { evening(rig(h), 1, 3, CHAMBER); }
    @GameTest(template = "empty", timeoutTicks = 12000, batch = "evening")
    public static void anEveningOfTwoFactories(GameTestHelper h) { evening(rig(h), 3, 2, "mekanism:advanced_enriching_factory"); }

    static void evening(AutoRig rig, int seed, int machines, String id) {
        var h = rig.h;
        var metals = List.of("iron", "copper", "gold", "tin", "lead", "osmium");
        var ores = metals.stream().map(metal -> item((metals.indexOf(metal) < 3 ? "minecraft" : "mekanism") + ":raw_" + metal)).toArray(AEKey[]::new);
        var dusts = metals.stream().map(metal -> item("mekanism:dust_" + metal)).toArray(AEKey[]::new);
        var random = new Random(seed);
        long[] came = new long[6];
        supply(rig, 0, ores);
        for (int i = 0; i < machines; i++) rig.upload(id, QUICK);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            long start = h.getTick();
            h.onEachTick(() -> {
                if (h.getTick() > start + 6000 || random.nextInt(150) > 0) return;
                int which = random.nextInt(6), many = 1 + random.nextInt(40);
                rig.stock(ores[which], many);
                came[which] += many;
            });
        }).thenIdle(10_000).thenExecute(() -> {
            for (int i = 0; i < 6; i++) h.assertTrue(rig.count(ores[i]) == came[i] % 3 && rig.count(dusts[i]) == came[i] / 3 * 4, "Of " + came[i] + " " + ores[i] + " there are " + rig.count(ores[i]) + " left, and " + rig.count(dusts[i]) + " dusts");
        }).thenSucceed();
    }

    // Two ingredients for one machine.

    static final AEItemKey TIN_DUST = item("modern_industrialization:tin_dust"), COPPER_DUST = item("modern_industrialization:copper_dust"), BRONZE = item("modern_industrialization:bronze_dust"), ALLOY = item("enderio:redstone_alloy_ingot");

    /** This one takes just anything in any of its slots. The player lists the copper, and the tin a few seconds later. By then the copper must not be everywhere. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void tinALittleLater(GameTestHelper h) { later(h, MIXER, tile -> {}, COPPER_DUST, TIN_DUST, BRONZE); }
    /** And this one only what it has a use for. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void redstoneALittleLater(GameTestHelper h) { later(h, ALLOYER, CAPACITOR, COPPER, REDSTONE, ALLOY); }

    private static void later(GameTestHelper h, String id, Consumer<BlockEntity> prepare, AEItemKey first, AEItemKey second, AEItemKey product) {
        var rig = rig(h);
        rig.upload(id, prepare);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 500, first, second);
            list(rig, 0, first);
        }).thenIdle(200).thenExecute(() -> list(rig, 1, second)).thenWaitUntil(() -> h.assertTrue(rig.count(product) >= 8, "Only " + rig.count(product))).thenSucceed();
    }

    /** One wart is enough for three bottles. They do not stack, so the second one does not wait for whatever else the player may list. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void threeBottlesForAWart(GameTestHelper h) {
        AEItemKey powder = AEItemKey.of(Items.BLAZE_POWDER), wart = AEItemKey.of(Items.NETHER_WART);
        AEItemKey water = AEItemKey.of(PotionContents.createItemStack(Items.POTION, Potions.WATER)), awkward = AEItemKey.of(PotionContents.createItemStack(Items.POTION, Potions.AWKWARD));
        var rig = rig(h);
        rig.upload("minecraft:brewing_stand", tile -> {});
        var stand = (Container) rig.tile(0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 9, powder, water, wart);
            for (int i = 0; i < 3; i++) list(rig, i, List.of(powder, water, wart).get(i));
        }).thenIdle(1000).thenExecute(() -> {
            long used = 9 - rig.count(wart) - stand.getItem(3).getCount(), made = rig.count(awkward) + IntStream.range(0, 3).filter(i -> awkward.matches(stand.getItem(i))).count();
            h.assertTrue(used > 0 && made == 3 * used, made + " potions out of " + used + " warts");
        }).thenSucceed();
    }
    /** But where just anything goes in, swords would have all the room before the player gets to the next thing. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void notASwordInEverySlot(GameTestHelper h) {
        AEItemKey sword = AEItemKey.of(Items.IRON_SWORD);
        var rig = rig(h);
        rig.upload(MIXER, tile -> {});
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(sword, 9);
            list(rig, 0, sword);
        }).thenIdle(100).thenExecute(() -> h.assertTrue(rig.count(sword) == 8, "They are everywhere: " + inside(rig, 0))).thenSucceed();
    }

    /** Both are on the list, and the network runs out of the second one for more than a minute. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void outOfTin(GameTestHelper h) { without(h, MIXER, tile -> {}, COPPER_DUST, TIN_DUST, BRONZE); }
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void outOfRedstone(GameTestHelper h) { without(h, ALLOYER, CAPACITOR, COPPER, REDSTONE, ALLOY); }

    /** This one takes nothing but flint and iron, and both of them in all of its eighteen slots. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void outOfIron(GameTestHelper h) { without(h, ASSEMBLICATOR, FLINT_AND_STEEL, FLINT, IRON, LIGHTER); }
    /** Sticks burn, so in search of a fire they go in by another side than the cobblestone. But it is the same slots that they get to. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void outOfSticks(GameTestHelper h) { without(h, ASSEMBLICATOR, LEVERS, COBBLE, STICK, LEVER); }
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void outOfCobblestone(GameTestHelper h) { without(h, ASSEMBLICATOR, LEVERS, STICK, COBBLE, LEVER); }

    private static final String ASSEMBLICATOR = "mekanism:formulaic_assemblicator";
    static final AEItemKey FLINT = AEItemKey.of(Items.FLINT), LIGHTER = AEItemKey.of(Items.FLINT_AND_STEEL), STICK = AEItemKey.of(Items.STICK), LEVER = AEItemKey.of(Items.LEVER);
    private static final Consumer<BlockEntity> FLINT_AND_STEEL = formula(Map.of(0, IRON, 1, FLINT)), LEVERS = formula(Map.of(0, STICK, 3, COBBLE));
    private static Consumer<BlockEntity> formula(Map<Integer, AEItemKey> recipe) {
        return tile -> {
            var grid = NonNullList.withSize(9, ItemStack.EMPTY);
            recipe.forEach((slot, key) -> grid.set(slot, key.toStack()));
            var formula = new ItemStack(AutoRig.item("mekanism:crafting_formula"));
            formula.set(MekanismDataComponents.FORMULA_HOLDER.get(), new FormulaAttachment(grid, false));
            var assemblicator = (TileEntityFormulaicAssemblicator) tile;
            assemblicator.getFormulaSlot().setStack(formula);
            assemblicator.onLoad(); // Has a look at it.
            assemblicator.nextMode();
        };
    }

    private static void without(GameTestHelper h, String id, Consumer<BlockEntity> prepare, AEItemKey first, AEItemKey second, AEItemKey product) {
        var rig = rig(h);
        rig.upload(id, prepare);
        supply(rig, 0, first, second);
        long[] made = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(first, 1500);
            rig.stock(second, 2);
        }).thenIdle(2000).thenExecute(() -> {
            made[0] = rig.count(product);
            h.assertTrue(made[0] > 0, "It has not even begun");
            rig.stock(second, 10);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(product) >= 2 * made[0], "It does not go on: " + rig.count(product) + " after " + made[0])).thenSucceed();
    }

    /** The tin comes from us, and the copper with each order. It would not get in if there was tin in every slot. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void roomForAnOrder(GameTestHelper h) {
        var rig = rig(h);
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(BRONZE, 4), of(COPPER_DUST, 3)));
        rig.r.core.network().patternsChanged();
        rig.upload(MIXER, tile -> {});
        supply(rig, 0, TIN_DUST);
        var cpu = new Cpu(rig.r.core, BRONZE, 5, 0, of(COPPER_DUST, 3));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(TIN_DUST, 1000)).thenIdle(100).thenExecute(() -> h.onEachTick(cpu::tick))
                .thenWaitUntil(() -> h.assertTrue(rig.count(BRONZE) == 20, "Only " + rig.count(BRONZE) + " of 20, and " + cpu.done + " of 5 orders got in")).thenSucceed();
    }

    /** Each furnace has a pattern to work on and gets its coal from us, always as much as fits. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void coalForTheOrders(GameTestHelper h) {
        var rig = rig(h);
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(IRON, 1), of(RAW, 1)));
        rig.r.core.network().patternsChanged();
        for (int i = 0; i < 2; i++) rig.upload("minecraft:furnace", tile -> {});
        supply(rig, 0, COAL);
        var cpu = new Cpu(rig.r.core, IRON, 20, 0, of(RAW, 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(COAL, 1000);
            h.onEachTick(cpu::tick);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 20, "Only " + rig.count(IRON) + " of 20"))
                .thenExecute(() -> h.assertTrue(IntStream.range(0, 2).allMatch(i -> ((Container) rig.tile(i)).getItem(1).getCount() >= 63), "Not kept full of coal")).thenSucceed();
    }

    // Who takes what.

    /** A blast furnace calls sand valid as well. Only its recipes know better. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void everyFurnaceGetsWhatItCooks(GameTestHelper h) {
        var rig = rig(h);
        supply(rig, 0, COBBLE, SAND, RAW);
        rig.feed(3, -1, COAL, 8);
        for (String id : List.of("minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker")) rig.upload(id, tile -> {});
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 3, COBBLE, SAND);
            stock(rig, 100, RAW, COAL);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(STONE) == 3 && rig.count(GLASS) == 3 && rig.count(IRON) >= 12, "Made " + counts(rig, COOKED))).thenExecute(() -> {
            h.assertTrue(((Container) rig.tile(1)).getItem(0).is(Items.RAW_IRON), "The blast furnace holds " + ((Container) rig.tile(1)).getItem(0));
            h.assertTrue(((Container) rig.tile(2)).getItem(0).isEmpty(), "The smoker holds " + ((Container) rig.tile(2)).getItem(0));
        }).thenSucceed();
    }

    /** While there is carbon in the tank, redstone would only fit where it is burnt for power, and never come out of there again. It is for the copper, after the iron. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void redstoneIsNotForPower(GameTestHelper h) {
        AEItemKey alloy = item("mekanism:alloy_infused");
        var rig = rig(h);
        supply(rig, 0, IRON, COAL, COPPER, REDSTONE);
        rig.upload("mekanism:metallurgic_infuser", QUICK);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 20, IRON, COAL, COPPER, REDSTONE))
                .thenWaitUntil(() -> h.assertTrue(rig.count(alloy) == 20, rig.count(alloy) + " of 20 infused alloys, and left: " + counts(rig, IRON, COAL, COPPER, REDSTONE))).thenSucceed();
    }

    static final AEItemKey SOUL_SAND = AEItemKey.of(Items.SOUL_SAND), PEARL = AEItemKey.of(Items.ENDER_PEARL), SOULARIUM = item("enderio:soularium_ingot"), PULSATING = item("enderio:pulsating_alloy_ingot");

    /** While there is gold in there it says no to iron and pearls. As soon as the first alloy is done it takes them, and gets them, too. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void onWithTheNextAlloy(GameTestHelper h) {
        var rig = rig(h);
        rig.upload(ALLOYER, CAPACITOR);
        supply(rig, 0, GOLD, SOUL_SAND, IRON, PEARL);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 1, GOLD, SOUL_SAND);
            stock(rig, 500, IRON, PEARL);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(SOULARIUM) == 1, "Waiting for the first one")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(rig.count(IRON) < 500 && rig.count(PEARL) < 500, "Five seconds later there is nothing in there but " + inside(rig, 0))).thenSucceed();
    }

    /** While it presses, an inscriber takes nothing at all. There is plenty of everything, so none of them stands empty for more than three seconds. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void nobodyStandsEmpty(GameTestHelper h) { inscribers(rig(h), 1); }
    /** Not even next to a slot for all swords. Nobody has any use for those, and in every minute it takes ten seconds to ask about them all. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void nobodyStandsEmptyNextToSwords(GameTestHelper h) {
        var rig = rig(h);
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        inscribers(rig, 1, IntStream.rangeClosed(1, 120).mapToObj(FeedTests::sword).toArray(AEKey[]::new));
    }
    private static AEItemKey sword(int worn) {
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(worn);
        return AEItemKey.of(sword);
    }
    static void inscribers(AutoRig rig, long amount, AEKey... swords) {
        var h = rig.h;
        AEKey print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT), silicon = AEItemKey.of(AEItems.SILICON_PRINT);
        for (int i = 0; i < 24; i++) rig.upload("ae2:inscriber", tile -> { for (int card = 0; card < 4; card++) ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack()); });
        supply(rig, amount, Stream.concat(Stream.of(swords).limit(1), Stream.of(print, REDSTONE, silicon)).toArray(AEKey[]::new));
        int[] now = new int[24], most = new int[24];
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            stock(rig, 5000, print, REDSTONE, silicon);
            stock(rig, 1, swords);
        }).thenIdle(300).thenExecuteFor(3000, () -> {
            for (int i = 0; i < 24; i++) most[i] = Math.max(most[i], now[i] = inside(rig, i).isEmpty() ? now[i] + 1 : 0);
        }).thenExecute(() -> h.assertTrue(IntStream.of(most).allMatch(ticks -> ticks <= 60), "They stood empty for up to so many ticks: " + Arrays.toString(most))).thenSucceed();
    }

    /** What is not enough for all of them is shared out. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void eachGetsHisShare(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 4; i++) rig.upload(SMELTER, tile -> {});
        supply(rig, 0, RAW);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(25).thenExecute(() -> rig.stock(RAW, 100)).thenWaitUntil(() -> h.assertTrue(rig.count(RAW) == 0, "Waiting for all of it"))
                .thenExecute(() -> h.assertTrue(IntStream.range(0, 4).allMatch(i -> lines(rig, i).getFirst().getCount() >= 10), "They got " + IntStream.range(0, 4).mapToObj(i -> lines(rig, i)).toList())).thenSucceed();
    }

    // Made to order.

    /** The iron has run out, so the furnace has room for stone, and that has to be made first. As long as there was any iron nobody has asked for that. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void stoneOnlyWhenThereIsRoom(GameTestHelper h) {
        AEItemKey smooth = AEItemKey.of(Items.SMOOTH_STONE);
        var rig = stoneMaker(h);
        supply(rig, 0, RAW, STONE);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            rig.stock(RAW, 30);
            rig.stock(COBBLE, 10);
            h.onEachTick(() -> h.assertTrue(rig.count(COBBLE) == 10 || rig.count(IRON) >= 29, "Makes stone with " + rig.count(IRON) + " of 30 ingots done"));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(smooth) >= 5, rig.count(IRON) + " iron, " + rig.count(smooth) + " smooth stone")).thenSucceed();
    }
    /** Another workshop makes stone out of cobblestone, but only for an order. */
    static AutoRig stoneMaker(GameTestHelper h) {
        var rig = maker(h, STONE, COBBLE);
        rig.upload(SMELTER, QUICK);
        return rig;
    }
    static AutoRig maker(GameTestHelper h, AEItemKey product, AEItemKey raw) {
        var rig = rig(h);
        rig.r.level.setBlockAndUpdate(rig.r.core.getBlockPos().east(2), AEBlocks.CRAFTING_STORAGE_16K.block().defaultBlockState());
        rig.w.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        var producer = new Workshop("Maker");
        rig.r.room.workshops.add(producer);
        producer.resize(1);
        producer.patterns.set(0, pattern(of(product, 1), of(raw, 1)));
        rig.r.core.changed();
        rig.upload(producer, SMELTER, QUICK);
        return rig;
    }

    private static final AEItemKey SMOOTH = AEItemKey.of(Items.SMOOTH_STONE);

    /** What comes first on the list has to be made first. Until it is there, there is only one slot, and plenty of iron. That gets in when there is nothing left to make any stone of. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void theFirstOneIsMadeToOrder(GameTestHelper h) {
        var rig = stoneMaker(h);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            rig.stock(RAW, 1000);
            rig.stock(COBBLE, 10);
            supply(rig, 0, STONE, RAW);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(SMOOTH) == 10, rig.count(SMOOTH) + " smooth stone")).thenExecute(() -> h.assertTrue(rig.count(IRON) == 0, "There are " + rig.count(IRON) + " iron already"))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) > 0, "It still waits for stone")).thenSucceed();
    }

    /** Four of them. It is made for the first one, and the others do not wait for that. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void theOthersDoNotWait(GameTestHelper h) {
        var rig = stoneMaker(h);
        for (int i = 0; i < 3; i++) rig.upload(SMELTER, QUICK);
        firstStone(rig, 3, () -> IntStream.range(0, 4).mapToObj(i -> lines(rig, i).getFirst()).toList(), () -> {});
    }
    /** A factory has a line for it, and only that one waits. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void oneLineWaits(GameTestHelper h) {
        var rig = maker(h, STONE, COBBLE);
        rig.upload(SMELTERS, QUICK);
        firstStone(rig, 8, () -> lines(rig, 0), () -> {});
    }
    /** There is some in there already, and more to come. Then no line waits any more. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void eightForTheIron(GameTestHelper h) {
        var rig = maker(h, STONE, COBBLE);
        rig.upload(SMELTERS, tile -> {});
        supply(rig, 0, STONE, RAW);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COBBLE, 1000)).thenWaitUntil(() -> h.assertTrue(lines(rig, 0).stream().anyMatch(STONE::matches), "No stone yet")).thenExecute(() -> rig.stock(RAW, 1000))
                .thenIdle(25).thenExecute(() -> h.assertTrue(lines(rig, 0).stream().filter(RAW::matches).count() == 8, "They hold " + lines(rig, 0))).thenSucceed();
    }
    /** After a restart nobody knows who it was for. It still gets in. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void restartedWhileItIsMade(GameTestHelper h) {
        var rig = stoneMaker(h);
        firstStone(rig, 0, () -> lines(rig, 0), rig::restart);
    }
    /** While the stone is made there is iron in so many of them, and in no more than that. */
    private static void firstStone(AutoRig rig, int iron, Supplier<List<ItemStack>> slots, Runnable meanwhile) {
        var h = rig.h;
        long[] before = {0};
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            stock(rig, 1000, RAW, COBBLE);
            supply(rig, 0, STONE, RAW);
        }).thenIdle(10).thenExecute(meanwhile).thenWaitUntil(() -> {
            if (slots.get().stream().anyMatch(STONE::matches)) return;
            before[0] = slots.get().stream().filter(RAW::matches).count();
            h.fail("No stone, but " + slots.get());
        }).thenExecute(() -> h.assertTrue(before[0] == iron, "There was iron in " + before[0] + " of them")).thenSucceed();
    }

    /** What burns goes somewhere else, and so does the flint that a mill grinds with. So the ore does not wait for that. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void oreBeforeTheCharcoal(GameTestHelper h) { oreBefore(h, "minecraft:furnace", tile -> {}, AEItemKey.of(Items.CHARCOAL), AEItemKey.of(Items.OAK_LOG), IRON); }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void oreBeforeTheFlint(GameTestHelper h) { oreBefore(h, "enderio:sag_mill", CAPACITOR, FLINT, AEItemKey.of(Items.GRAVEL), item("enderio:powdered_iron")); }

    private static void oreBefore(GameTestHelper h, String id, Consumer<BlockEntity> prepare, AEItemKey first, AEItemKey raw, AEItemKey product) {
        var rig = maker(h, first, raw);
        rig.upload(id, prepare);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            stock(rig, 100, RAW, raw);
            supply(rig, 0, first, RAW);
        }).thenIdle(10).thenExecute(() -> h.assertTrue(rig.count(RAW) < 100, "It waits for " + first)).thenWaitUntil(() -> h.assertTrue(rig.count(product) > 0, "Nothing done")).thenSucceed();
    }

    /** One ingredient is there, and the other one has to be made. It gets in whenever it is done, whichever of them comes first on the list. */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void goldToOrder(GameTestHelper h) { goldToOrder(h, SchedulingMode.DEFAULT, SOUL_SAND, GOLD); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void goldToOrderFirst(GameTestHelper h) { goldToOrder(h, SchedulingMode.DEFAULT, GOLD, SOUL_SAND); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void ironToOrder(GameTestHelper h) { ironToOrder(h, SchedulingMode.DEFAULT, FLINT, IRON); }
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void ironToOrderFirst(GameTestHelper h) { ironToOrder(h, SchedulingMode.DEFAULT, IRON, FLINT); }

    static void goldToOrder(GameTestHelper h, SchedulingMode schedule, AEKey... list) { toOrder(maker(h, GOLD, RAW_GOLD), schedule, ALLOYER, CAPACITOR, SOUL_SAND, RAW_GOLD, SOULARIUM, list); }
    static void ironToOrder(GameTestHelper h, SchedulingMode schedule, AEKey... list) { toOrder(maker(h, IRON, RAW), schedule, ASSEMBLICATOR, FLINT_AND_STEEL, FLINT, RAW, LIGHTER, list); }

    private static void toOrder(AutoRig rig, SchedulingMode schedule, String id, Consumer<BlockEntity> prepare, AEItemKey there, AEItemKey raw, AEItemKey product, AEKey... list) {
        var h = rig.h;
        rig.w.schedule = schedule;
        rig.upload(id, prepare);
        supply(rig, 0, list);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            rig.stock(there, 1500);
            rig.stock(raw, 3);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(product) == 3, "Made " + rig.count(product) + ", with " + inside(rig, 0))).thenIdle(100).thenExecute(() -> rig.stock(raw, 3))
                .thenWaitUntil(() -> h.assertTrue(rig.count(product) == 6, "It does not go on after " + rig.count(product) + ", with " + inside(rig, 0))).thenSucceed();
    }

    /** The card goes for both of them, but nobody knows how to make any. So one that is left over does not wait for more, and the copper gets in. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void nobodyMakesAny(GameTestHelper h) {
        AEItemKey dust = item("mekanism:dust_copper");
        var rig = rig(h);
        rig.w.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        supply(rig, 0, RAW, RAW_COPPER);
        rig.upload(CHAMBER, QUICK);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 31);
            rig.stock(RAW_COPPER, 90);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(dust) == 120, rig.count(dust) + " of 120 copper dust")).thenSucceed();
    }

    /** Both ores are used up three at a time. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void lessThanALoadStaysOut(GameTestHelper h) {
        var rig = rig(h);
        for (int i = 0; i < 2; i++) rig.upload(CHAMBER, tile -> {});
        supply(rig, 2, RAW, RAW_COPPER); // The player may say less than that, but a whole one is the least that makes sense.
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> stock(rig, 2, RAW, RAW_COPPER)).thenIdle(60)
                .thenExecute(() -> h.assertTrue(counts(rig, RAW, RAW_COPPER).equals(List.of(2L, 2L)), "They lie in there for nothing: " + counts(rig, RAW, RAW_COPPER))).thenExecute(() -> stock(rig, 10, RAW))
                .thenWaitUntil(() -> h.assertTrue(rig.count(RAW) == 6, "There are " + rig.count(RAW) + " left of 12")).thenIdle(60).thenExecute(() -> h.assertTrue(rig.count(RAW) == 6 && new HashSet<>(lines(rig, 0).stream().map(ItemStack::getCount).toList()).equals(new HashSet<>(List.of(3))), "They hold " + lines(rig, 0))).thenSucceed();
    }

    /** What it has no room for is asked for once a second. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void askedOnceASecond(GameTestHelper h) { asked(h, 1, true, 200); }
    /** And what it has no use for as well, if the player has listed it. It may only be busy. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void askedAgainAndAgain(GameTestHelper h) { asked(h, 1, false, 200); }
    /** A hundred of them would be too much for that, so each of them is only asked every four seconds. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void askedMoreRarely(GameTestHelper h) { asked(h, 100, false, 60); }

    /** Each time on all six sides. */
    private static void asked(GameTestHelper h, int machines, boolean full, int most) {
        boolean[] takes = {full};
        int[] asked = {0, 0};
        var rig = rig(h);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var all = IntStream.range(0, machines).mapToObj(i -> new Tanks(drained -> Tanks.OUT) {
            @Override public int fill(FluidStack stack, FluidAction action) {
                asked[0]++;
                return takes[0] ? super.fill(stack, action) : 0;
            }
        }).toList();
        for (var tanks : all) {
            tanks.connect(rig.r.storage, rig.upload("minecraft:enchanting_table", tile -> {}).pos);
            if (full) tanks.set(Tanks.IN, new FluidStack(Fluids.LAVA, 1000));
        }
        supply(rig, 0, WATER);
        h.startSequence().thenWaitUntil(() -> rig.online(WATER)).thenExecute(() -> rig.stock(WATER, 200_000)).thenIdle(40).thenExecute(() -> asked[1] = asked[0]).thenIdle(400).thenExecute(() -> {
            int each = (asked[0] - asked[1]) / machines;
            h.assertTrue(each >= 20 && each <= most, "Asked " + each + " times in 400 ticks");
            for (var tanks : all) tanks.set(Tanks.IN, FluidStack.EMPTY);
            takes[0] = true;
        }).thenIdle(machines > 1 ? 101 : 21).thenExecute(() -> h.assertTrue(all.stream().allMatch(tanks -> tanks.amount(Tanks.IN) == 1000), "Still empty")).thenExecute(() -> {
            for (var machine : rig.w.machines) Tanks.disconnect(rig.r.storage, machine.pos);
        }).thenSucceed();
    }

    /** With a fuzzy card there may be thousands of kinds. What it has no use for among those is asked for once a minute. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void askedOnceAMinute(GameTestHelper h) {
        var rig = rig(h);
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.upload("minecraft:crafter", tile -> {});
        var crafter = (CrafterBlockEntity) rig.tile(0);
        for (int slot = 0; slot < 9; slot++) crafter.setSlotState(slot, false);
        supply(rig, 0, AEItemKey.of(Items.IRON_SWORD));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(sword(7), 1)).thenIdle(40).thenExecute(() -> { for (int slot = 0; slot < 9; slot++) crafter.setSlotState(slot, true); })
                .thenExecuteFor(1000, () -> h.assertTrue(crafter.isEmpty(), "Asked again after " + h.getTick())).thenWaitUntil(() -> h.assertFalse(crafter.isEmpty(), "Nobody asks any more")).thenSucceed();
    }
}
