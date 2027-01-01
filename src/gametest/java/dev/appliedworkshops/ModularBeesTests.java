package dev.appliedworkshops;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.me.helpers.IGridConnectedBlockEntity;
import com.glodblock.github.modularbees.common.inventory.MBItemInventory;
import com.glodblock.github.modularbees.common.tileentities.centrifuge.TileModularCentrifuge;
import com.glodblock.github.modularbees.common.tileentities.hive.TileBeehiveAlveary;
import com.glodblock.github.modularbees.common.tileentities.hive.TileModularBeehive;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;

/** The two structures of Modular Bees. Only their core block knows that they are one, and it looks again wherever it wakes up. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class ModularBeesTests {
    private static final int ITEMS = 0, BOTH = 3;
    private static final String MB = "modularbees:";
    private static final AEItemKey GLASS = AEItemKey.of(Items.GLASS_BOTTLE), HONEYED = AEItemKey.of(Items.HONEY_BOTTLE), COMB = AEItemKey.of(Items.HONEYCOMB),
            WAX = AEItemKey.of(RealSite.item("productivebees:wax")), TREAT = AEItemKey.of(RealSite.item(MB + "royal_treat"));
    private static final AEFluidKey HONEY = AEFluidKey.of(BuiltInRegistries.FLUID.get(ResourceLocation.parse("productivebees:honey")));
    private static final Vec3i CUBE = new Vec3i(3, 3, 3);
    private static final Map<Character, String> PARTS = Map.ofEntries(
            Map.entry('H', "modular_beehive_core"), Map.entry('h', "modular_beehive_part"), Map.entry('b', "modular_beehive_alveary"),
            Map.entry('f', "modular_beehive_feeder"), Map.entry('o', "modular_beehive_overclocker"), Map.entry('t', "modular_treater"),
            Map.entry('e', "modular_export"), Map.entry('d', "modular_dragon_hive"), Map.entry('s', "modular_beehive_stacker"),
            Map.entry('m', "me_beehive_export"),
            Map.entry('C', "modular_centrifuge_core"), Map.entry('c', "modular_centrifuge_part"), Map.entry('O', "modular_centrifuge_overclocker"),
            Map.entry('E', "modular_centrifuge_export"), Map.entry('I', "modular_centrifuge_import"),
            Map.entry('G', "modular_centrifuge_gearbox"), Map.entry('M', "me_centrifuge_export"), Map.entry('i', "me_centrifuge_import"));
    /** Layers from the bottom up, rows from the front to the back. A bee hive, a feeder in front and one in the very middle. */
    private static final String[] HIVE = {"oeo hhh hhh", "bHb hfh hhh", "sft dhh hhh"};
    /** On four feet. There is a gap between them. */
    private static final String[] CENTRIFUGE = {"c c     c c", "ICE cGc ccc", "GOc ccc ccc"};

    /** Built the way a player would, looking south, so that every front faces north. */
    private static void build(Stay t, int x0, String... layers) {
        for (int y = 0; y < 3; y++) {
            String[] rows = {layers[y].substring(0, 3), layers[y].substring(4, 7), layers[y].substring(8, 11)};
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 3; x++) {
                    if (rows[z].charAt(x) != ' ') t.put(x0 + x, y, z, MB + PARTS.get(rows[z].charAt(x)));
                }
            }
        }
    }

    private static TileModularBeehive hive(Stay t, int x0) { return (TileModularBeehive) t.level().getBlockEntity(t.at(x0 + 1, 1, 0)); }
    private static TileModularCentrifuge centrifuge(Stay t, int x0) { return (TileModularCentrifuge) t.level().getBlockEntity(t.at(x0 + 1, 1, 0)); }
    private static IItemHandler items(Stay t, int x, int y, int z) { return t.cap(Capabilities.ItemHandler.BLOCK, x, y, z, Direction.NORTH); }

    private static void insert(Stay t, int x, int y, int z, ItemStack stack) {
        t.h.assertTrue(ItemHandlerHelper.insertItem(items(t, x, y, z), stack, false).isEmpty(), "Does not take " + stack);
    }

    /** Bees, flowers, food, electrodes and upgrades. Fast enough for a cycle of some hundred ticks. */
    private static void furnish(Stay t, int x0) {
        for (int x : new int[] {x0, x0 + 2}) {
            for (int i = 0; i < 2; i++) {
                var cage = RealSite.item("productivebees:bee_cage");
                t.player.setItemInHand(InteractionHand.MAIN_HAND, cage);
                var bee = EntityType.BEE.create(t.home);
                bee.setSavedFlowerPos(t.at(x0 + 1, 1, 1)); // It used to grow where the hive is now.
                cage.interactLivingEntity(t.player, bee, InteractionHand.MAIN_HAND);
                var hit = new BlockHitResult(Vec3.atCenterOf(t.at(x, 1, 0)), Direction.NORTH, t.at(x, 1, 0), false);
                t.home.getBlockState(t.at(x, 1, 0)).useItemOn(cage, t.home, t.player, InteractionHand.MAIN_HAND, hit);
            }
            t.h.assertTrue(((TileBeehiveAlveary) t.home.getBlockEntity(t.at(x, 1, 0))).getBees().size() == 2, "The bees did not move in");
            insert(t, x, 0, 0, RealSite.item(MB + "electrode_netherite"));
            t.cap(Capabilities.EnergyStorage.BLOCK, x, 0, 0, Direction.NORTH).receiveEnergy(1_000_000, false);
        }
        insert(t, x0 + 1, 1, 1, new ItemStack(Items.POPPY, 3)); // In the middle, where only its screen reaches.
        insert(t, x0 + 1, 2, 0, new ItemStack(Items.DANDELION));
        insert(t, x0 + 2, 2, 0, RealSite.item(MB + "royal_treat").copyWithCount(60));
        var upgrades = hive(t, x0).getHandlerByName("upgrade");
        for (int i = 0; i < 3; i++) upgrades.setStackInSlot(i, RealSite.item("productivelib:upgrade_time"));
        upgrades.setStackInSlot(3, RealSite.item("productivelib:upgrade_productivity"));
    }

    /** Combs, plus honey in hundreds of millibuckets: all it has made so far. */
    private static int made(Stay t, int x0) {
        var hive = hive(t, x0);
        return t.count(x0 + 1, 1, 0, Items.HONEYCOMB) + hive.getFluidInventory().getFluidAmount() / 100 + 3 * t.count(x0 + 1, 1, 0, Items.HONEY_BOTTLE);
    }

    private static void whole(Stay t, int x0) {
        var found = Structures.at(t.level(), t.at(x0 + 2, 2, 2));
        var want = new Selection(t.level().dimension(), BoundingBox.fromCorners(t.at(x0, 0, 0), t.at(x0 + 2, 2, 2)), t.at(x0 + 1, 1, 0));
        t.h.assertTrue(found.equals(want), "Not one structure: " + found);
        var wholes = Structures.wholes(t.level(), want.box());
        t.h.assertTrue(BlockPos.betweenClosedStream(want.box()).allMatch(pos -> t.level().isEmptyBlock(pos) || want.main().equals(Structures.worker(t.level(), () -> wholes, pos))), "Works in other places as well");
    }

    /** One click, one set, one bay, under the name of its core. Nobody has to help it come together again. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void hive(GameTestHelper h) {
        var t = new Stay(h, CUBE);
        t.floor();
        build(t, 0, HIVE);
        furnish(t, 0);
        insert(t, 1, 1, 0, new ItemStack(Items.GLASS_BOTTLE, 2));
        insert(t, 0, 2, 1, new ItemStack(Items.GLASS_BOTTLE, 5));
        ((MBItemInventory) items(t, 0, 2, 1)).forceInsertItem(1, new ItemStack(Items.DRAGON_BREATH, 3), false);
        var household = List.of(household(t, 0, 1, 0), household(t, 2, 1, 0), household(t, 1, 1, 1), household(t, 1, 2, 0));
        int[] before = {0};
        Runnable more = () -> {
            whole(t, 0);
            h.assertTrue(made(t, 0) > before[0], "Made nothing since " + before[0]);
        };
        h.startSequence().thenWaitUntil(more).thenExecute(() -> {
            before[0] = made(t, 0);
            t.goesIn(1, Structures.at(t.home, t.at(0, 0, 2)));
            h.assertTrue(t.stored.icon.is(RealSite.item(MB + "modular_beehive_core").getItem()), "Goes by the name of " + t.stored.icon);
            bottles(t);
        }).thenWaitUntil(more).thenExecute(() -> {
            before[0] = made(t, 0);
            bottles(t);
            t.comesBack();
            bottles(t);
        }).thenWaitUntil(more).thenExecute(() -> {
            // Bees and flowers.
            h.assertTrue(household.equals(List.of(household(t, 0, 1, 0), household(t, 2, 1, 0), household(t, 1, 1, 1), household(t, 1, 2, 0))),
                    "Not who they were: " + household + ", now " + household(t, 0, 1, 0));
        }).thenSucceed();
    }

    /** The dragon hive does not save them, so comparing what is saved does not tell. */
    private static void bottles(Stay t) {
        t.h.assertTrue(t.count(0, 2, 1, Items.GLASS_BOTTLE) == 5 && t.count(0, 2, 1, Items.DRAGON_BREATH) == 3, "The dragon hive lost its bottles");
    }

    private static CompoundTag household(Stay t, int x, int y, int z) {
        return t.level().getBlockEntity(t.at(x, y, z)).saveWithId(t.home.registryAccess()).copy();
    }

    /** Every comb is worth one wax and 100 mB of honey, however often it is carried off half way through. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void centrifuge(GameTestHelper h) {
        var t = new Stay(h, CUBE);
        t.floor();
        build(t, 0, CENTRIFUGE);
        int[] before = {0};
        h.onEachTick(() -> {
            if (!combs(t, 0).isEmpty()) h.assertTrue(combs(t, 0).equals(List.of(200, 0)), "Lost or gained: " + combs(t, 0));
        });
        Runnable more = () -> {
            whole(t, 0);
            h.assertTrue(waxed(t, 0) > before[0], "Made nothing since " + before[0]);
        };
        h.startSequence().thenWaitUntil(() -> whole(t, 0)).thenExecute(() -> load(t, 0)).thenWaitUntil(more).thenIdle(3).thenExecute(() -> {
            before[0] = waxed(t, 0);
            double process = centrifuge(t, 0).getProcess();
            h.assertTrue(process > 0, "Caught it between two rounds");
            t.goesIn(1, Structures.at(t.home, t.at(2, 0, 2)));
            h.assertTrue(t.stored.icon.is(RealSite.item(MB + "modular_centrifuge_core").getItem()) && centrifuge(t, 0).getProcess() == process,
                    "Goes by the name of " + t.stored.icon + ", at " + centrifuge(t, 0).getProcess() + " instead of " + process);
        }).thenWaitUntil(more).thenExecute(() -> {
            before[0] = waxed(t, 0);
            t.comesBack();
        }).thenWaitUntil(more).thenSucceed();
    }

    /** Combs in the core and in the hatch, wax for both gearboxes, power, and an upgrade. */
    private static void load(Stay t, int x0) {
        insert(t, x0 + 1, 1, 0, new ItemStack(Items.HONEYCOMB, 100));
        insert(t, x0, 1, 0, new ItemStack(Items.HONEYCOMB, 100));
        insert(t, x0, 2, 0, RealSite.item("productivebees:wax").copyWithCount(50));
        insert(t, x0 + 1, 1, 1, RealSite.item("productivebees:wax").copyWithCount(50));
        insert(t, x0 + 1, 2, 0, RealSite.item(MB + "electrode_gold"));
        t.cap(Capabilities.EnergyStorage.BLOCK, x0 + 1, 2, 0, Direction.NORTH).receiveEnergy(1_000_000, false);
        centrifuge(t, x0).getHandlerByName("upgrade").setStackInSlot(0, RealSite.item("productivelib:upgrade_productivity"));
    }

    private static int waxed(Stay t, int x0) {
        var wax = RealSite.item("productivebees:wax").getItem();
        return t.count(x0 + 1, 1, 0, wax) + centrifuge(t, x0).getSending().stream().filter(stack -> stack.is(wax)).mapToInt(ItemStack::getCount).sum();
    }

    /** Combs and wax together, and how much honey is missing for that much wax. */
    private static List<Integer> combs(Stay t, int x0) {
        var core = centrifuge(t, x0);
        int combs = t.count(x0 + 1, 1, 0, Items.HONEYCOMB) + t.count(x0, 1, 0, Items.HONEYCOMB);
        int honey = IntStream.range(0, 3).map(tank -> core.getFluidInventory().getFluidInTank(tank).getAmount()).sum()
                + core.getFilling().stream().mapToInt(FluidStack::getAmount).sum();
        return combs + waxed(t, x0) == 0 ? List.of() : List.of(combs + waxed(t, x0), 100 * waxed(t, x0) - honey);
    }

    /** Both at once, and each of them across a border between chunks, here as well as in the room. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void acrossChunks(GameTestHelper h) {
        var random = h.getLevel().random;
        var corner = new BlockPos(16 * random.nextInt(100_000, 200_000) - 1, 100, 16 * random.nextInt(100_000, 200_000) - 1);
        var t = new Stay(new AssetTests.Rig(h), h.getLevel(), corner, new Vec3i(17, 3, 3));
        var chunks = ChunkPos.rangeClosed(new ChunkPos(corner), new ChunkPos(corner.offset(16, 0, 2))).toList();
        for (var chunk : chunks) t.home.setChunkForced(chunk.x, chunk.z, true);
        for (var chunk : chunks) t.home.getChunk(chunk.x, chunk.z);
        t.floor();
        build(t, 0, CENTRIFUGE);
        build(t, 14, HIVE);
        furnish(t, 14);
        int[] before = {0, 0};
        Runnable more = () -> {
            whole(t, 0);
            whole(t, 14);
            h.assertTrue(waxed(t, 0) > before[0] && made(t, 14) > before[1], "Made nothing since " + before[0] + " and " + before[1]);
        };
        Runnable note = () -> {
            before[0] = waxed(t, 0);
            before[1] = made(t, 14);
        };
        h.startSequence().thenWaitUntil(() -> whole(t, 0)).thenExecute(() -> load(t, 0)).thenWaitUntil(more).thenExecute(() -> {
            note.run();
            var verdict = AreaRules.check(t.home, t.selection(), t.player);
            h.assertTrue(verdict.machines().isEmpty() && verdict.bays() == 6, "Not two structures: " + verdict);
            t.goesIn(6);
        }).thenWaitUntil(more).thenExecute(() -> {
            note.run();
            h.assertTrue(!new ChunkPos(t.at(14, 0, 0)).equals(new ChunkPos(t.at(16, 0, 0))), "In the room, no border runs through the hive");
            t.comesBack();
        }).thenWaitUntil(more).thenExecute(() -> {
            h.assertTrue(combs(t, 0).equals(List.of(200, 0)), "Lost or gained: " + combs(t, 0));
            for (var chunk : chunks) t.home.setChunkForced(chunk.x, chunk.z, false);
        }).thenSucceed();
    }

    /** One click marks all of it, wherever it lands. Unfinished, it is just blocks. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void oneClick(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(7, 3, 3));
        t.floor();
        build(t, 0, HIVE);
        build(t, 4, CENTRIFUGE);
        t.home.removeBlock(t.at(2, 2, 2), false);
        t.home.removeBlock(t.at(6, 2, 2), false);
        Runnable apart = () -> each(t, pos -> h.assertTrue(Structures.at(t.home, pos).equals(new Selection(t.home.dimension(), new BoundingBox(pos), pos)),
                "Not finished, and yet " + Structures.at(t.home, pos)));
        h.startSequence().thenIdle(5).thenExecute(() -> {
            apart.run();
            t.put(2, 2, 2, MB + "modular_beehive_part");
            t.put(6, 2, 2, MB + "modular_centrifuge_part");
        }).thenIdle(5).thenExecute(() -> each(t, pos -> {
            int x0 = pos.getX() - t.origin.getX() < 3 ? 0 : 4;
            var whole = new Selection(t.home.dimension(), BoundingBox.fromCorners(t.at(x0, 0, 0), t.at(x0 + 2, 2, 2)), t.at(x0 + 1, 1, 0));
            h.assertTrue(Structures.at(t.home, pos).equals(whole), "Clicked " + pos.subtract(t.origin) + ", marked " + Structures.at(t.home, pos));
        })).thenExecute(() -> {
            var half = new Selection(t.home.dimension(), BoundingBox.fromCorners(t.at(0, 0, 0), t.at(1, 2, 2)), t.at(1, 1, 0));
            t.expect("incomplete", AreaRules.check(t.home, half, t.player).reason());
            t.home.setBlockAndUpdate(t.r.top, AutoRig.block(MB + "modular_beehive_alveary").defaultBlockState());
            t.expect("multiblock", MachineMover.upload(t.r.core, t.r.shop, t.r.owner));
        }).thenSucceed();
    }

    private static Stay in(AutoRig rig, Vec3i size) { return new Stay(rig.r, rig.r.level, rig.h.absolutePos(new BlockPos(8, 2, 9)), size); }

    /** The player lets things in wherever they fit in, and takes them out of the core. */
    private static void named(AutoRig rig, Machine set) {
        MarkTests.in(rig.h, rig.w, set.openings(rig.r.storage).stream().map(o -> o.pos).distinct().toArray(BlockPos[]::new));
        MarkTests.out(rig.h, rig.w, set.main());
    }

    private static int fe(Stay t, int x, int y) { return t.cap(Capabilities.EnergyStorage.BLOCK, x, y, 0, Direction.NORTH).getEnergyStored(); }

    /**
     * Nobody put a provider into the workshop. Combs and honey leave on their own, bottled or not, and there is power. Told to
     * keep food and bottles in stock, it brings them to those who use them, though the feeder and the treater take anything.
     */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void hiveOnItsOwn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = in(rig, CUBE);
        t.floor();
        build(t, 0, HIVE);
        furnish(t, 0);
        rig.feed(0, 0, GLASS, 0);
        rig.feed(1, 0, TREAT, 0);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> {
            rig.online(HONEY);
            whole(t, 0);
        }).thenExecute(() -> {
            rig.stock(GLASS, 1000);
            rig.stock(TREAT, 1000);
            t.goesIn(1, Structures.at(t.home, t.at(0, 0, 2)));
            named(rig, t.stored);
        }).thenWaitUntil(() -> {
            whole(t, 0);
            h.assertTrue(rig.count(COMB) >= 20 && rig.count(HONEY) + 250 * rig.count(HONEYED) >= 1000,
                    "Waiting for combs and honey, got " + rig.count(COMB) + " and " + rig.count(HONEY));
            h.assertTrue(fe(t, 0, 0) > 1_900_000 && fe(t, 2, 0) > 1_900_000, "Waiting for power, at " + fe(t, 0, 0));
        }).thenExecute(() -> {
            h.assertTrue(t.count(2, 2, 0, TREAT.getItem()) > 0 && t.count(2, 2, 0, stack -> !TREAT.matches(stack)) == 0, "Food ran out, or there is something else");
            h.assertTrue(t.count(1, 1, 1, Items.POPPY) == 3 && t.count(1, 2, 0, Items.DANDELION) == 1 && t.count(1, 2, 0, stack -> !stack.is(Items.DANDELION)) == 0,
                    "The flowers changed");
            var told = new CompoundTag();
            MachineContents.describe(told, t.level(), rig.w.machines.getFirst());
            h.assertTrue(AutoTests.bees(told, t.level()).equals(Map.of(EntityType.BEE.getDescription(), 4)), "It says that these are in there: " + told.get("bees"));
            h.assertTrue(AutoTests.listed(told, "stored", t.level(), AEItemKey.of(Items.POPPY)) == 3 && AutoTests.listed(told, "stored", t.level(), AEItemKey.of(Items.DANDELION)) == 1,
                    "Not a word about the flowers: " + told.get("stored"));
            h.assertTrue(rig.count(GLASS) >= 1000 - 2 * 64 && t.count(1, 1, 0, Items.GLASS_BOTTLE) > 0, "Bottles went astray, left " + rig.count(GLASS));
        }).thenSucceed();
    }

    /** Combs from ME, a wax and 100 mB for each of them back. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void centrifugeOnItsOwn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = in(rig, CUBE);
        t.floor();
        build(t, 0, CENTRIFUGE);
        rig.feed(0, 0, COMB, 0);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> {
            rig.online(HONEY);
            whole(t, 0);
        }).thenExecute(() -> {
            rig.stock(COMB, 300);
            load(t, 0);
            quick(t, 0);
            t.goesIn(1, Structures.at(t.home, t.at(2, 0, 2)));
            named(rig, t.stored);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(WAX) == 500 && rig.count(HONEY) == 50_000 && rig.count(COMB) == 0,
                "Got " + rig.count(WAX) + " wax and " + rig.count(HONEY) + " mB of 500 combs")).thenExecute(() -> {
            h.assertTrue(combs(t, 0).isEmpty() && fe(t, 1, 2) > 1_900_000, "Something is left, or without power: " + combs(t, 0) + ", " + fe(t, 1, 2));
        }).thenIdle(100).thenExecute(() -> h.assertTrue(rig.count(WAX) == 500 && rig.count(HONEY) == 50_000, "And then there was more")).thenSucceed();
    }

    /** Thirty-two at a time. */
    private static void quick(Stay t, int x0) {
        centrifuge(t, x0).getHandlerByName("upgrade").setStackInSlot(1, RealSite.item("productivelib:upgrade_productivity_4"));
    }

    /** The hive is asked as well. Its treater used to swallow half of the combs. */
    @GameTest(template = "empty", timeoutTicks = 8000)
    public static void combsOrderedNextToAHive(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = in(rig, new Vec3i(7, 3, 3));
        t.floor();
        build(t, 0, HIVE);
        furnish(t, 0);
        build(t, 4, CENTRIFUGE);
        h.startSequence().thenWaitUntil(() -> {
            whole(t, 0);
            whole(t, 4);
        }).thenExecute(() -> {
            quick(t, 4);
            for (int x : new int[] {0, 4}) {
                rig.r.ok(AreaMover.store(rig.r.core, rig.w, Structures.at(t.home, t.at(x, 0, 0)), t.player));
                named(rig, rig.w.machines.getLast());
            }
        });
        ordered(rig, COMB, WAX, 200);
    }

    /** Sixty-four fit, and nobody else takes the others while they wait. Without a cell for it, the honey stays where the bottles are. */
    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void bottlesOrdered(GameTestHelper h) { bottles(h, "sft hhh hhh", ModularBeesTests::named, AEItems.ITEM_CELL_1K.stack()); }

    /** A dragon hive takes bottles as well, but never fills them with honey. So the player has written them on the core. */
    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void bottlesOrderedNextToADragon(GameTestHelper h) {
        bottles(h, HIVE[2], (rig, set) -> {
            named(rig, set);
            rig.r.ok(MarkTests.only(rig, set, set.main(), Direction.NORTH, GLASS));
        }, AEItems.ITEM_CELL_1K.stack());
    }

    /** The network would take all of the honey, but the bottles need it. So the player has only named the core for items, and the honey stays in there. */
    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void bottlesBeforeTheNetwork(GameTestHelper h) {
        bottles(h, HIVE[2], (rig, set) -> rig.r.ok(MarkTests.mark(rig, set, set.main(), Direction.NORTH, ITEMS, BOTH)), AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
    }

    private static void bottles(GameTestHelper h, String top, BiConsumer<AutoRig, Machine> named, ItemStack... cells) {
        var rig = new AutoRig(h, cells);
        var t = in(rig, CUBE);
        t.floor();
        build(t, 0, HIVE[0], HIVE[1], top);
        furnish(t, 0);
        h.startSequence().thenWaitUntil(() -> whole(t, 0)).thenExecute(() -> {
            t.goesIn(1, Structures.at(t.home, t.at(0, 0, 2)));
            named.accept(rig, t.stored);
        });
        ordered(rig, GLASS, HONEYED, 100);
    }

    /** An order placed with a real CPU. It stays busy until everything is back. */
    private static void ordered(AutoRig rig, AEItemKey in, AEItemKey out, int amount) {
        var h = rig.h;
        rig.w.resize(1);
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(in, 1)), List.of(new GenericStack(out, 1))));
        rig.r.core.changed();
        rig.r.level.setBlockAndUpdate(rig.drive.getBlockPos().east(), AEBlocks.CRAFTING_STORAGE_64K.block().defaultBlockState());
        h.onEachTick(rig::power);
        var plan = new AtomicReference<Future<ICraftingPlan>>();
        var cpu = new AtomicReference<ICraftingCPU>();
        Supplier<ICraftingService> service = () -> rig.r.core.network().grid().getCraftingService();
        h.startSequence().thenWaitUntil(() -> {
            rig.online();
            h.assertTrue(rig.w.machines.size() > 0 && service.get().isCraftable(out) && service.get().getCpus().size() == 1, "Waiting for the pattern and the CPU");
        }).thenExecute(() -> {
            rig.stock(in, amount);
            plan.set(service.get().beginCraftingCalculation(rig.r.level, () -> rig.r.core.network().source(), out, amount, CalculationStrategy.REPORT_MISSING_ITEMS));
        }).thenWaitUntil(() -> h.assertTrue(plan.get().isDone(), "Waiting for the plan")).thenExecute(() -> {
            cpu.set(service.get().getCpus().iterator().next());
            var result = service.get().submitJob(plan.get().resultNow(), null, cpu.get(), false, rig.r.core.network().source());
            h.assertTrue(result.successful() && cpu.get().isBusy(), "Not accepted: " + result.errorCode());
        }).thenWaitUntil(() -> h.assertTrue(!cpu.get().isBusy(), "Still waiting for " + service.get().getRequestedAmount(out) + " of " + amount))
                .thenExecute(() -> h.assertTrue(rig.count(out) == amount && rig.w.pending().isEmpty(), "Got " + rig.count(out))).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 8000)
    public static void hiveWithNetworkHatch(GameTestHelper h) {
        hatches(h, COMB, t -> furnish(t, 0), HIVE[0], HIVE[1], "mft hhh hhh");
    }

    @GameTest(template = "empty", timeoutTicks = 8000)
    public static void centrifugeWithNetworkHatches(GameTestHelper h) {
        boolean imports = BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(MB + "me_centrifuge_import")); // Not in older versions.
        hatches(h, WAX, t -> {
            load(t, 0);
            if (!imports) return;
            var wanted = new ItemStackHandler(9);
            wanted.setStackInSlot(0, new ItemStack(Items.HONEYCOMB));
            var hatch = t.home.getBlockEntity(t.at(2, 1, 0));
            var tag = hatch.saveWithoutMetadata(t.home.registryAccess());
            tag.put("config", wanted.serializeNBT(t.home.registryAccess()));
            hatch.loadWithComponents(tag, t.home.registryAccess());
        }, CENTRIFUGE[0], "IC" + (imports ? 'i' : 'c') + " cGc ccc", "GOM ccc ccc");
    }

    /**
     * Hatches with a cable of their own. The network they were on stays outside, and there is none for them in the room, so
     * everything comes out of the core instead. At home they find it again, and nobody has to do anything about that.
     */
    private static void hatches(GameTestHelper h, AEItemKey product, Consumer<Stay> furnish, String... layers) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = in(rig, CUBE);
        t.floor();
        build(t, 0, layers);
        for (var cell : List.of(new BlockPos(0, 2, -1), new BlockPos(2, 2, -1), new BlockPos(2, 1, -1))) {
            t.set(cell.getX(), cell.getY(), cell.getZ(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        }
        t.set(1, 2, -1, AEBlocks.DRIVE.block().defaultBlockState());
        var drive = (DriveBlockEntity) t.home.getBlockEntity(t.at(1, 2, -1));
        drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        drive.getInternalInventory().setItemDirect(1, AEItems.FLUID_CELL_1K.stack());
        long[] sent = {0};
        ToLongFunction<AEKey> outside = key -> drive.getMainNode().getGrid().getStorageService().getInventory().getAvailableStacks().get(key);
        Runnable sending = () -> {
            whole(t, 0);
            each(t, pos -> h.assertTrue(!(t.home.getBlockEntity(pos) instanceof IGridConnectedBlockEntity hatch) || hatch.getMainNode().isActive()
                    && hatch.getMainNode().getGrid() == drive.getMainNode().getGrid(), "Not connected: " + t.home.getBlockState(pos)));
            h.assertTrue(outside.applyAsLong(product) > sent[0], "Sends nothing");
        };
        h.startSequence().thenWaitUntil(() -> whole(t, 0)).thenExecute(() -> furnish.accept(t)).thenWaitUntil(sending).thenExecute(() -> {
            sent[0] = outside.applyAsLong(product);
            t.goesIn(1, Structures.at(t.home, t.at(0, 0, 0)));
            MarkTests.out(h, rig.w, t.stored.main());
        }).thenWaitUntil(() -> {
            rig.online(HONEY);
            h.assertTrue(rig.count(product) >= 16 && rig.count(HONEY) > 0, "Only " + rig.count(product) + " came out of the core");
        }).thenExecute(() -> {
            h.assertTrue(outside.applyAsLong(product) == sent[0], "Still sends to the network outside");
            t.comesBack();
        }).thenWaitUntil(sending).thenSucceed();
    }

    private static void each(Stay t, Consumer<BlockPos> check) {
        BlockPos.betweenClosedStream(t.box()).map(BlockPos::immutable).filter(pos -> !t.home.isEmptyBlock(pos)).forEach(check);
    }
}
