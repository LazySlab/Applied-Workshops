package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.core.definitions.AEItems;
import com.buuz135.industrial.block.resourceproduction.tile.ILaserBase;
import com.buuz135.industrial.config.machine.resourceproduction.LaserDrillConfig;
import com.buuz135.industrialforegoingsouls.block.tile.SoulSurgeBlockEntity;
import com.hrznstudio.titanium.block.RotatableBlock;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ObjIntConsumer;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;
import mekanism.api.RelativeSide;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import owmii.powah.block.energizing.EnergizingOrbTile;

/** Every block of an installation has its own surges, no more than fit around it in the world, and none is ever lost. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class BoostTests {
    private static int slot(Machine set, BlockPos block) { return 1 + Area.place(block.subtract(set.pos)); }
    static int in(Machine set, BlockPos block) { return set.boosts.stream().filter(boost -> boost.at.equals(block)).mapToInt(boost -> boost.surges).sum(); }
    /** In the hand, in the bag and in the machines. */
    private static int all(AssetTests.Rig r) {
        ItemStack held = r.menu().getCarried();
        return r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) + (SoulBoost.isSurge(held) ? held.getCount() : 0)
                + r.shop.machines.stream().mapToInt(Machine::installed).sum();
    }
    /** The first machine on the page with the patterns. */
    private static CompoundTag shown(AssetTests.Rig r) {
        return CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0);
    }
    private static Component click(AssetTests.Rig r, Machine m, int slot, int button) {
        int before = all(r);
        var error = CoreActions.execute(r.owner, r.core, "surge", r.shop.id, slot, button, m.id.toString());
        r.h.assertTrue(all(r) == before, "Button " + button + " on " + slot + " made " + before + " surges into " + all(r));
        return error;
    }

    /** Three furnaces, picked by the one in the middle, with a hopper and a chest. */
    private static Machine furnaces(AutoRig rig) {
        var size = new Vec3i(3, 2, 1);
        var at = rig.ground(size);
        for (int x = 0; x < 3; x++) rig.put(at, x, 0, 0, Blocks.FURNACE.defaultBlockState());
        rig.put(at, 0, 1, 0, Blocks.HOPPER.defaultBlockState());
        rig.put(at, 1, 1, 0, Blocks.CHEST.defaultBlockState());
        return rig.install(at, size, new BlockPos(1, 0, 0));
    }

    /** With nothing in there to take out, an empty hand puts some in: those from the bag first, and then what ME has got. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void anEmptyHandFillsThemUp(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var surge = AEItemKey.of(SoulBoost.items(1));
        var furnace = rig.upload("minecraft:furnace", tile -> {});
        r.level.removeBlock(r.top, false);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            var bag = r.owner.getInventory();
            var menu = r.menu();
            bag.setItem(4, SoulBoost.items(3));
            bag.setItem(30, SoulBoost.items(1));
            rig.stock(surge, 10);
            int[] inAll = {14};
            IntConsumer check = left -> h.assertTrue(rig.count(surge) == left && all(r) == inAll[0] - left && bag.isEmpty(), "Left are " + rig.count(surge) + " and not " + left + ", with " + all(r) + " here");
            IntFunction<Component> press = button -> CoreActions.execute(r.owner, r.core, "surge", r.shop.id, 0, button, furnace.id.toString());
            r.ok(press.apply(3));
            check.accept(8);
            h.assertTrue(furnace.installed() == 6, "Six fit, and there are " + furnace.installed());
            r.ok(press.apply(0)); // Now there is something to take out.
            check.accept(8);
            h.assertTrue(furnace.installed() == 0 && menu.getCarried().getCount() == 6, "He has got " + menu.getCarried());
            rig.stock(surge, 6);
            menu.setCarried(ItemStack.EMPTY);
            r.ok(press.apply(2));
            check.accept(14);
            h.assertTrue(furnace.installed() == 0, "Shift only takes them out");
            r.ok(press.apply(4));
            check.accept(13);
            r.ok(press.apply(1));
            h.assertTrue(furnace.installed() == 0 && menu.getCarried().getCount() == 1, "The right button is for one");
            menu.setCarried(ItemStack.EMPTY);
            inAll[0]--; // That one is gone.
            // Each block of a set has a slot like that, and nothing goes anywhere else.
            var set = furnaces(rig);
            IntFunction<Component> point = x -> CoreActions.execute(r.owner, r.core, "surge", r.shop.id, slot(set, set.pos.east(x)), 3, set.id.toString());
            for (int x = 0; x < 3; x++) {
                r.ok(point.apply(x));
                check.accept(new int[] {7, 1, 0}[x]);
                h.assertTrue(in(set, set.pos.east(x)) == new int[] {6, 6, 1}[x], "Number " + x + " has got " + in(set, set.pos.east(x)));
            }
            r.ok(click(r, set, slot(set, set.pos.east(2)), 0));
            menu.setCarried(ItemStack.EMPTY);
            for (var refusal : List.of(press.apply(3), point.apply(2))) h.assertTrue(refusal != null && refusal.toString().contains("soul_surge") && refusal.toString().contains("×6") && furnace.installed() == 0 && set.installed() == 12,
                    "There are none left, but he is told " + refusal);
            // Nobody has said that he wants any for a chest.
            h.assertTrue(CoreActions.execute(r.owner, r.core, "surge", r.shop.id, slot(set, set.pos.offset(1, 1, 0)), 3, set.id.toString()) == null, "There is nothing to be said about a chest");
        }).thenSucceed();
    }

    /** Whoever points at a block means that one. */
    @GameTest(template = "empty")
    public static void whoIsPointedAtGetsThem(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var set = furnaces(rig);
        BlockPos west = set.pos, middle = west.east(), east = middle.east(), hopper = west.above(), chest = middle.above(), nothing = east.above();
        var menu = r.menu();
        menu.setCarried(SoulBoost.items(20));
        r.ok(click(r, set, slot(set, east), 0));
        h.assertTrue(in(set, east) == 6 && set.installed() == 6 && menu.getCarried().getCount() == 14, "Left click fills up that one: " + set.installed());
        h.assertTrue(message("surges_full").equals(click(r, set, slot(set, east), 1)) && set.installed() == 6, "A seventh one");
        r.ok(click(r, set, slot(set, hopper), 1));
        h.assertTrue(in(set, hopper) == 1 && menu.getCarried().getCount() == 13, "A hopper runs faster as well, if somebody wants that");
        for (var wrong : List.of(chest, nothing)) h.assertTrue(message("surge_never").equals(click(r, set, slot(set, wrong), 0)), "Took some at " + wrong);
        var page = MarkTests.page(r, 0);
        var boosts = page.getList("boosts", Tag.TAG_COMPOUND);
        h.assertTrue(boosts.size() == 4 && page.getInt("extraTicks") == SoulPort.extraTicks() && page.getInt("soulTime") == SoulPort.soulTime() && page.contains("soulStock"), "Page: " + page);
        for (var block : List.of(west, middle, east, hopper)) {
            var spot = block.subtract(set.pos);
            var one = MarkTests.entry(page, "boosts", Area.place(spot));
            h.assertTrue(one != null && one.getInt("surges") == in(set, block) && one.getBoolean("boostable") && !one.getBoolean("hungry") && Arrays.equals(one.getIntArray("box"),
                    new int[] {spot.getX(), spot.getY(), spot.getZ(), spot.getX(), spot.getY(), spot.getZ()}), "At " + spot + ": " + one);
        }
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, set, slot(set, chest), 0));
        h.assertTrue(menu.getCarried().isEmpty() && set.installed() == 7, "Took somebody else's");
        r.ok(click(r, set, slot(set, east), 1));
        h.assertTrue(menu.getCarried().getCount() == 1 && in(set, east) == 5, "Right click takes one");
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, set, slot(set, east), 0));
        h.assertTrue(menu.getCarried().getCount() == 5 && in(set, east) == 0 && in(set, hopper) == 1, "Left click takes all of these");
        h.assertTrue(MarkTests.entry(MarkTests.page(r, 0), "boosts", Area.place(east.subtract(set.pos))).getInt("surges") == 0, "Still shows them");
        // A block that is not in there, a button that nobody has, and one of a single machine that has no blocks to choose from.
        String id = set.id.toString();
        for (int[] wrong : new int[][] {{1 + 3, 0}, {1 + (1 << 5), 0}, {1 + (2 << 10), 0}, {1 - (1 << 10), 0}, {-1, 0}, {Integer.MIN_VALUE, 0}, {Integer.MAX_VALUE, 0}, {1, 5}, {1, -1}, {0, 7}}) {
            h.assertTrue(message("invalid").equals(CoreActions.execute(r.owner, r.core, "surge", r.shop.id, wrong[0], wrong[1], id)), "Accepted " + Arrays.toString(wrong));
        }
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(message("invalid").equals(click(r, r.shop.machines.getLast(), 1, 0)) && set.installed() == 1 && menu.getCarried().getCount() == 5, "Refused, but something changed");
        h.succeed();
    }

    /** Nobody has said which one, so none of them gets any and none is taken out. The row of machines names those that have got some. */
    @GameTest(template = "empty")
    public static void notWithoutPointingAtOne(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var set = furnaces(rig);
        BlockPos east = set.pos.east(2), hopper = set.pos.above();
        var menu = r.menu();
        IntConsumer refused = held -> {
            for (int button = 0; button < 3; button++) {
                int before = set.installed();
                menu.setCarried(held == 0 ? ItemStack.EMPTY : SoulBoost.items(held));
                h.assertTrue(message("invalid").equals(click(r, set, 0, button)) && set.installed() == before && menu.getCarried().getCount() == held, "Button " + button + " with " + held + " in the hand: " + set.installed());
            }
        };
        refused.accept(0);
        refused.accept(6);
        h.assertTrue(shown(r).getInt("surges") == 0 && shown(r).contains("boosts") && shown(r).getList("boosts", Tag.TAG_COMPOUND).isEmpty(), "Shows " + shown(r));
        r.ok(click(r, set, slot(set, east), 1));
        r.ok(click(r, set, slot(set, hopper), 0));
        var shown = shown(r);
        var named = shown.getList("boosts", Tag.TAG_COMPOUND);
        h.assertTrue(shown.getInt("surges") == 6 && shown.getBoolean("boostable") && !shown.getBoolean("hungry") && named.size() == 2, "Shows " + shown);
        h.assertTrue(named.stream().map(one -> ((CompoundTag) one).getInt("surges")).toList().equals(List.of(1, 5)) && named.getCompound(0).getString("name").contains("block.minecraft.furnace")
                && named.getCompound(1).getString("name").contains("block.minecraft.hopper"), "Names " + named);
        refused.accept(0);
        for (var block : List.of(east, hopper)) r.ok(click(r, set, slot(set, block), 2));
        h.assertTrue(set.installed() == 0 && set.boosts.size() == 1 && r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) == 6, "Shift click leaves " + set.installed());
        h.succeed();
    }

    /** With every side closed nothing can go in or out, so by what goes where there is no machine at all. But they are there, and faster with surges. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void closedAllAround(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var size = new Vec3i(3, 1, 1);
        var at = rig.ground(size);
        rig.put(at, 0, 0, 0, Blocks.BARREL.defaultBlockState());
        for (int x = 1; x < 3; x++) {
            rig.put(at, x, 0, 0, AutoRig.block("mekanism:crusher").defaultBlockState());
            var config = ((TileEntityConfigurableMachine) r.storage.getBlockEntity(at.east(x))).getConfig();
            for (var type : config.getTransmissions()) for (var side : RelativeSide.values()) config.getConfig(type).setDataType(DataType.NONE, side);
        }
        var set = rig.install(at, size, BlockPos.ZERO);
        h.assertTrue(set.parts(r.storage).isEmpty(), "Not closed: " + set.parts(r.storage));
        var boosts = MarkTests.page(r, 0).getList("boosts", Tag.TAG_COMPOUND);
        h.assertTrue(boosts.size() == 2 && boosts.stream().allMatch(one -> ((CompoundTag) one).getBoolean("boostable")), "Shows " + boosts);
        r.menu().setCarried(SoulBoost.items(4));
        r.ok(click(r, set, slot(set, at.east()), 1));
        r.ok(click(r, set, slot(set, at.east(2)), 0));
        h.assertTrue(in(set, at.east()) == 1 && in(set, at.east(2)) == 3 && r.menu().getCarried().isEmpty(), "They have " + in(set, at.east()) + " and " + in(set, at.east(2)));
        h.succeed();
    }

    /** In the bag they are for the machines that stand alone. For a set he has to point at a block, so that is what he gets to see if nothing else takes any. */
    @GameTest(template = "empty")
    public static void theBagIsForThoseThatStandAlone(GameTestHelper h) {
        var s = new OrderTests.Site(h);
        var r = s.r;
        var bag = s.user.getInventory();
        ObjIntConsumer<Tab> shift = (from, page) -> {
            s.go(from, page);
            s.menu().broadcastChanges();
            s.menu().clicked(0, 0, ClickType.QUICK_MOVE, s.user);
        };
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        // A barrel and a chest are no machines. The furnaces are, and so there is something to point at.
        var size = new Vec3i(2, 1, 1);
        var at = s.rig.ground(size);
        s.rig.put(at, 0, 0, 0, Blocks.BARREL.defaultBlockState());
        s.rig.put(at, 1, 0, 0, Blocks.CHEST.defaultBlockState());
        s.rig.install(at, size, BlockPos.ZERO);
        s.rig.upload("ae2:inscriber", tile -> {});
        bag.setItem(9, SoulBoost.items(7));
        shift.accept(Tab.SUPPLIES, 0);
        h.assertTrue(bag.getItem(9).getCount() == 7 && message("surges_none").equals(s.told), "Nothing here takes any, but there are " + bag.getItem(9) + ", told " + s.told);
        s.back(Tab.PATTERNS);
        var set = furnaces(s.rig);
        Consumer<String> aims = when -> {
            h.assertTrue(set.installed() == 0 && bag.getItem(9).getCount() == 7, when + ", " + set.installed() + " went in, left " + bag.getItem(9));
            h.assertTrue(SoulBoost.AIM.equals(s.told) && set.id.equals(s.menu().view.getUUID("setId")), when + " he sees " + s.menu().view.get("name") + ", told " + s.told);
            s.back(Tab.FACES);
        };
        for (var from : List.of(Tab.PATTERNS, Tab.FACES, Tab.SUPPLIES, Tab.UPGRADES)) {
            shift.accept(from, 0);
            aims.accept("From " + from);
        }
        // With others he only means the set if he is looking at it. Each kind of these has a page as well, before all of the sets.
        var first = s.rig.upload("minecraft:blast_furnace", tile -> {});
        var second = s.rig.upload("minecraft:smoker", tile -> {});
        shift.accept(Tab.FACES, 4);
        aims.accept("On its own page");
        h.assertTrue(SoulBoost.aim(r.storage, r.shop, 9) == 4, "Others have left since he opened the page, and it is " + SoulBoost.aim(r.storage, r.shop, 9));
        Supplier<List<Integer>> all = () -> List.of(first.surges, second.surges, set.installed(), bag.getItem(9).getCount());
        shift.accept(Tab.FACES, 1);
        h.assertTrue(all.get().equals(List.of(4, 3, 0, 0)) && s.told == null, "Of seven there are " + all.get() + ", told " + s.told);
        s.back(Tab.PATTERNS);
        bag.setItem(9, SoulBoost.items(30));
        shift.accept(Tab.PATTERNS, 0);
        h.assertTrue(all.get().equals(List.of(6, 6, 0, 25)) && s.told == null, "Of thirty more there are " + all.get() + ", told " + s.told);
        shift.accept(Tab.PATTERNS, 0);
        h.assertTrue(all.get().equals(List.of(6, 6, 0, 25)) && message("surges_full").equals(s.told), "Of the rest there are " + all.get() + ", told " + s.told);
        h.succeed();
    }

    /** So many are not looked through for the row of machines in every tick, but it says at once what somebody has changed. */
    @GameTest(template = "empty")
    public static void sixteenOfThem(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, Collections.nCopies(16, "minecraft:furnace").toArray(String[]::new));
        var set = rig.w.machines.getFirst();
        IntConsumer check = full -> h.assertTrue(set.installed() == 6 * full && shown(r).getInt("surges") == 6 * full && shown(r).getList("boosts", Tag.TAG_COMPOUND).size() == full,
                "With " + full + " full there are " + set.installed() + ", shown " + shown(r));
        for (int x = 0; x < 16; x++) {
            check.accept(x);
            r.menu().setCarried(SoulBoost.items(6));
            r.ok(click(r, set, slot(set, set.pos.east(x)), 0));
        }
        check.accept(16);
        r.ok(click(r, set, slot(set, set.pos.east(9)), 0));
        h.assertTrue(r.menu().getCarried().getCount() == 6, "In the hand " + r.menu().getCarried());
        check.accept(15);
        h.succeed();
    }

    /** The same furnace four times, for as long as one soul lasts. In the world one has six real surges around it, and in the set only the second one has got any. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void onlyTheSecondOneIsFaster(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:furnace");
        var set = rig.w.machines.getFirst();
        MarkTests.out(h, rig.w, Direction.DOWN, set.pos, set.pos.east());
        BlockPos fast = h.absolutePos(new BlockPos(12, 5, 12)), plain = h.absolutePos(new BlockPos(2, 5, 12));
        var surge = AutoRig.block("industrialforegoingsouls:soul_surge").defaultBlockState();
        for (var at : List.of(fast, plain)) r.level.setBlockAndUpdate(at, Blocks.FURNACE.defaultBlockState());
        var around = Arrays.stream(Direction.values()).map(side -> {
            r.level.setBlockAndUpdate(fast.relative(side), surge.setValue(RotatableBlock.FACING_ALL, side));
            return (SoulSurgeBlockEntity) r.level.getBlockEntity(fast.relative(side));
        }).toList();
        r.menu().setCarried(SoulBoost.items(6));
        r.ok(click(r, set, slot(set, set.pos.east()), 0));
        int[] made = new int[4];
        Runnable serve = () -> {
            made[0] += SurgeTests.serve(r.level, plain, Items.RAW_IRON, Items.IRON_INGOT);
            made[1] += SurgeTests.serve(r.level, fast, Items.RAW_IRON, Items.IRON_INGOT);
            for (int x = 0; x < 2; x++) made[2 + x] += SurgeTests.serve(r.storage, set.pos.east(x), Items.RAW_IRON, Items.IRON_INGOT);
        };
        var regs = r.level.registryAccess();
        int period = SoulPort.soulTime();
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(set.chunks().stream().map(ChunkPos::toLong).allMatch(chunk -> r.storage.shouldTickBlocksAt(chunk) && r.storage.areEntitiesLoaded(chunk)), "Room not ticking"))
                .thenExecute(() -> {
            h.onEachTick(serve);
            serve.run();
            r.room.souls = 50;
            for (var one : around) h.assertTrue(one.getNetwork().addSouls(r.level, 4) == 4, "Surge takes no souls");
        }).thenIdle(period).thenExecute(() -> {
            int ours = 50 - r.room.souls, theirs = around.stream().mapToInt(one -> 4 - one.getNetwork().getSoulAmount()).sum();
            h.assertTrue(ours == 6 && theirs == 6 && set.soulTime == 0, "They burnt " + theirs + " souls, we " + ours + " with " + set.soulTime + " left");
            h.assertTrue(made[1] > 4 * made[0] && made[0] == made[2] && made[1] == made[3], "Plain and fast in the world, and in the set: " + Arrays.toString(made));
            for (int x = 0; x < 2; x++) {
                var there = r.level.getBlockEntity(x == 0 ? plain : fast).saveWithoutMetadata(regs);
                var here = r.storage.getBlockEntity(set.pos.east(x)).saveWithoutMetadata(regs);
                h.assertTrue(there.equals(here), "Different progress of " + x + ": " + there + " and " + here);
            }
        }).thenSucceed();
    }

    /** A laser base only counts what its drills do, so there is more than one machine to speed up around it. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void everyLaserDrillHasItsOwn(GameTestHelper h) {
        sameAsReal(h, "industrialforegoing:laser_drill", RotatableBlock.FACING_ALL, 6, "industrialforegoing:ore_laser_base", base -> ((ILaserBase<?>) base).getBar().getProgress(),
                runs -> runs / LaserDrillConfig.maxProgress, 3);
    }

    /** Neither does an energizing orb do anything by itself. A rod takes twenty ticks to warm up, and one of its sides holds on to a battery, so in the world only five fit around it. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void everyEnergizingRodHasItsOwn(GameTestHelper h) {
        sameAsReal(h, "powah:energizing_rod_starter", BlockStateProperties.FACING, 5, "powah:energizing_orb", orb -> (int) ((EnergizingOrbTile) orb).getBuffer().getStored(),
                runs -> 100 * (runs - 2 * 20), 2 * 100 * 34);
    }

    /** Two that look away from what they work for. Ours are a set, one of them with all the surges it could have and the other with two. The same stands in the world with as many real ones around it, and gets just as far. */
    private static void sameAsReal(GameTestHelper h, String worker, DirectionProperty facing, int most, String middle, ToIntFunction<BlockEntity> counted, IntUnaryOperator all, int near) {
        var r = new AssetTests.Rig(h);
        BlockPos west = h.absolutePos(new BlockPos(3, 5, 12)), base = west.east(2), east = base.east(2);
        var state = AutoRig.block(worker).defaultBlockState();
        Runnable build = () -> {
            if (most < 6) for (var end : List.of(west.west(), east.east())) r.level.setBlockAndUpdate(end, AutoRig.block("powah:energy_cell_starter").defaultBlockState());
            r.level.setBlockAndUpdate(west, state.setValue(facing, Direction.WEST));
            r.level.setBlockAndUpdate(base, AutoRig.block(middle).defaultBlockState());
            r.level.setBlockAndUpdate(east, state.setValue(facing, Direction.EAST));
            var items = r.level.getCapability(Capabilities.ItemHandler.BLOCK, base, Direction.UP);
            if (middle.startsWith("powah:")) h.assertTrue(items.insertItem(1, new ItemStack(Items.EMERALD), false).isEmpty(), "Refused an emerald"); // Takes a million FE.
        };
        build.run();
        r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(west.west(), east.east()), base), r.owner));
        var set = r.shop.machines.getFirst();
        BlockPos first = set.pos.east(), middling = first.east(2), last = middling.east(2);
        MarkTests.out(h, r.shop, middling);
        for (int give : new int[] {most, 2}) {
            r.menu().setCarried(SoulBoost.items(give));
            r.ok(click(r, set, slot(set, give == most ? first : last), 0));
        }
        h.assertTrue(in(set, first) == most && in(set, last) == 2 && set.installed() == most + 2, "Installed " + set.installed());
        build.run();
        var around = new ArrayList<SoulSurgeBlockEntity>();
        for (var side : Direction.values()) for (var at : side.getAxis() == Direction.Axis.Z ? List.of(west, east) : List.of(west)) {
            if (most < 6 && side == Direction.WEST) continue;
            r.level.setBlockAndUpdate(at.relative(side), AutoRig.block("industrialforegoingsouls:soul_surge").defaultBlockState().setValue(RotatableBlock.FACING_ALL, side));
            around.add((SoulSurgeBlockEntity) r.level.getBlockEntity(at.relative(side)));
        }
        ToIntBiFunction<ServerLevel, BlockPos> made = (level, at) -> counted.applyAsInt(level.getBlockEntity(at));
        Consumer<IEnergyStorage> full = energy -> { while (energy.receiveEnergy(Integer.MAX_VALUE, false) > 0); }; // Some take a little at a time.
        Runnable power = () -> {
            for (int x = 0; x <= 4; x += 4) for (var side : Direction.values()) {
                Optional.ofNullable(r.level.getCapability(Capabilities.EnergyStorage.BLOCK, west.east(x), side)).ifPresent(full);
                Optional.ofNullable(r.storage.getCapability(Capabilities.EnergyStorage.BLOCK, first.east(x), side)).ifPresent(full);
            }
        };
        int ticks = 100, period = SoulPort.soulTime(), extra = SoulPort.extraTicks();
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(set.chunks().stream().map(ChunkPos::toLong).allMatch(chunk -> r.storage.shouldTickBlocksAt(chunk) && r.storage.areEntitiesLoaded(chunk)), "Room not ticking"))
                .thenExecute(() -> {
            h.assertTrue(made.applyAsInt(r.level, base) == 0 && made.applyAsInt(r.storage, middling) == 0, "They work without power");
            h.onEachTick(power);
            power.run();
            r.room.souls = 50;
            for (var one : around) h.assertTrue(one.getNetwork().addSouls(r.level, 4) == 4, "Surge takes no souls");
        }).thenIdle(ticks).thenExecute(() -> {
            int ours = made.applyAsInt(r.storage, middling), theirs = made.applyAsInt(r.level, base), expected = all.applyAsInt(ticks * (2 + (most + 2) * extra));
            h.assertTrue(Math.abs(ours - theirs) <= near && Math.abs(ours - expected) <= near && expected > 10 * near, "Counted " + ours + " in the set and " + theirs + " in the world, of " + expected);
            h.assertTrue((50 - r.room.souls) * period - set.soulTime == (most + 2) * ticks, "Burnt " + (50 - r.room.souls) + " souls, with " + set.soulTime + " left");
        }).thenSucceed();
    }

    /** One soul is shared by all of a set. Three machines with two each burn as much as one with six. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void allOfThemBurnSouls(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var set = furnaces(rig);
        BlockPos east = set.pos.east(2);
        MarkTests.out(h, rig.w, Direction.DOWN, east);
        for (int x = 0; x < 3; x++) {
            r.menu().setCarried(SoulBoost.items(2));
            r.ok(click(r, set, slot(set, set.pos.east(x)), 0));
        }
        h.startSequence().thenIdle(20).thenExecute(() -> {
            h.assertTrue(set.boosts.stream().allMatch(boost -> r.storage.getGameTime() < boost.hungryUntil) && shown(r).getBoolean("hungry"), "Nobody is short of souls");
            r.room.souls = 10;
        }).thenIdle(100).thenExecute(() -> {
            h.assertTrue((10 - r.room.souls) * SoulPort.soulTime() - set.soulTime == 6 * 100, "Burnt " + (10 - r.room.souls) + " souls, with " + set.soulTime + " left");
            var page = MarkTests.page(r, 0);
            h.assertTrue(!MarkTests.entry(page, "boosts", Area.place(east.subtract(set.pos))).getBoolean("hungry") && !shown(r).getBoolean("hungry"), "Still short of souls: " + page);
        }).thenSucceed();
    }

    /** Of a crusher of Immersive Engineering one block does the work, as it does in the world. The others are only there for the looks. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aCrusherIsOneBlock(GameTestHelper h) {
        var rig = new AutoRig(h);
        var t = crusher(rig);
        h.startSequence().thenIdle(3).thenExecute(() -> t.goesIn(rig.r.core, rig.w, t.at(0, 0, 0))).thenIdle(3).thenExecute(() -> {
            BlockPos worker = Structures.worker(rig.r.storage, t.at(0, 0, 0)), picked = t.at(0, 0, 0);
            one(rig, t.stored, worker, picked, t.at(2, 2, 1).equals(worker) ? t.at(4, 1, 1) : t.at(2, 2, 1));
            // From an older version, which only knew the block that the set was picked by.
            t.stored.surges = 4;
            rig.r.menu().setCarried(SoulBoost.items(4));
            rig.r.ok(click(rig.r, t.stored, slot(t.stored, worker), 0));
            var shown = MarkTests.page(rig.r, 0).getList("boosts", Tag.TAG_COMPOUND);
            h.assertTrue(t.stored.installed() == 6 && rig.r.menu().getCarried().getCount() == 2 && shown.size() == 1 && shown.getCompound(0).getInt("at") == slot(t.stored, worker) - 1,
                    "With four from before it has " + t.stored.installed() + ": " + shown);
            // They were put there, so there they are.
            rig.r.menu().setCarried(ItemStack.EMPTY);
            rig.r.ok(click(rig.r, t.stored, slot(t.stored, picked), 0));
            h.assertTrue(t.stored.installed() == 0 && rig.r.menu().getCarried().getCount() == 6, "Still has " + t.stored.installed());
        }).thenSucceed();
    }
    private static LooseItemsTests.Inside crusher(AutoRig rig) {
        var t = new LooseItemsTests.Inside(rig.h, new Vec3i(5, 3, 3), rig.r.owner);
        t.crusher(1, false);
        return t;
    }
    /** Of a blast furnace of Modern Industrialization only the controller knows what belongs to it. Hatches do not work even before it does. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aControllerIsOneBlock(GameTestHelper h) {
        var rig = new AutoRig(h);
        var t = new LooseItemsTests.Inside(h, RealSite.FURNACE, rig.r.owner);
        t.floor();
        t.blastFurnace();
        h.startSequence().thenIdle(40).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w, t.at(0, 1, 0));
            rig.r.menu().setCarried(SoulBoost.items(4));
            h.assertTrue(message("surge_never").equals(click(rig.r, t.stored, slot(t.stored, t.at(0, 0, 0)), 0)) && t.stored.installed() == 0, "Sped up a hatch");
            t.stored.surges = 3; // From an older version, for the block that the set was picked by.
        }).thenWaitUntil(() -> {
            var boosts = MarkTests.page(rig.r, 0).getList("boosts", Tag.TAG_COMPOUND);
            var it = boosts.getCompound(0);
            h.assertTrue(boosts.size() == 1 && it.getInt("at") == slot(t.stored, t.at(1, 1, 0)) - 1 && it.getInt("surges") == 3 && it.getBoolean("boostable"), "The page shows " + boosts);
        }).thenExecute(() -> {
            BlockPos controller = t.at(1, 1, 0);
            t.stored.surges = 0;
            one(rig, t.stored, controller, t.at(0, 0, 0), t.at(0, 1, 0));
        }).thenSucceed();
    }
    /** All parts of a tank of Mekanism tick, and still only one of them does something. If that is another one later on, there may be two that have got some. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aTankIsOneBlock(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 3, 3), r.owner);
        for (var at : BlockPos.betweenClosed(0, 0, 0, 2, 2, 2)) if (!at.equals(new BlockPos(1, 1, 1))) t.set(at.getX(), at.getY(), at.getZ(), AutoRig.block("mekanism:dynamic_tank").defaultBlockState());
        BlockPos[] others = new BlockPos[2];
        h.startSequence().thenIdle(3).thenExecute(() -> t.goesIn(r.core, rig.w)).thenWaitUntil(() -> h.assertTrue(Structures.worker(r.storage, t.stored.pos) != null, "It does not form")).thenIdle(10).thenExecute(() -> {
            BlockPos worker = Structures.worker(r.storage, t.stored.pos);
            Stream.of(t.at(2, 0, 0), t.at(0, 2, 0), t.at(0, 0, 2)).filter(pos -> !pos.equals(worker)).limit(2).toList().toArray(others);
            one(rig, t.stored, worker, others);
            t.stored.boost(others[0]).surges = 5;
            t.stored.boost(others[1]).surges = 4;
        }).thenIdle(25).thenExecute(() -> {
            BlockPos worker = Structures.worker(r.storage, t.stored.pos);
            var page = MarkTests.page(r, 0);
            CompoundTag there = MarkTests.entry(page, "boosts", slot(t.stored, worker) - 1), rest = MarkTests.entry(page, "boosts", slot(t.stored, others[1]) - 1);
            h.assertTrue(page.getList("boosts", Tag.TAG_COMPOUND).size() == 2 && there.getInt("surges") == 6 && there.getBoolean("boostable") && rest.getInt("surges") == 3 && !rest.getBoolean("boostable"), "Shows " + page.get("boosts"));
        }).thenSucceed();
    }

    /** It takes six, and all the others that belong to it take none. */
    private static void one(AutoRig rig, Machine set, BlockPos worker, BlockPos... others) {
        var r = rig.r;
        var h = rig.h;
        IntFunction<Component> four = place -> {
            r.menu().setCarried(SoulBoost.items(4));
            return click(r, set, place, 0);
        };
        for (var other : others) h.assertTrue(message("surge_never").equals(four.apply(slot(set, other))) && set.installed() == 0 && r.menu().getCarried().getCount() == 4, "Took some at " + other);
        r.ok(four.apply(slot(set, worker)));
        h.assertTrue(set.installed() == 4 && r.menu().getCarried().isEmpty(), "Took " + set.installed());
        r.ok(four.apply(slot(set, worker)));
        h.assertTrue(set.installed() == 6 && r.menu().getCarried().getCount() == 2, "Took " + set.installed() + " in all");
        h.assertTrue(message("surges_full").equals(four.apply(slot(set, worker))) && four.apply(0) != null && set.installed() == 6, "More than six for one machine: " + set.installed());
        var boosts = MarkTests.page(r, 0).getList("boosts", Tag.TAG_COMPOUND);
        var it = boosts.getCompound(0);
        var spot = worker.subtract(set.pos);
        h.assertTrue(boosts.size() == 1 && it.getInt("at") == Area.place(spot) && it.getInt("surges") == 6 && it.getBoolean("boostable")
                && Arrays.equals(it.getIntArray("box"), new int[] {spot.getX(), spot.getY(), spot.getZ(), spot.getX(), spot.getY(), spot.getZ()}), "Shows " + boosts);
        r.menu().setCarried(ItemStack.EMPTY);
        for (var other : others) if (!other.equals(set.at)) h.assertTrue(message("surge_never").equals(click(r, set, slot(set, other), 0)) && set.installed() == 6, "Gave some at " + other);
        r.ok(click(r, set, slot(set, worker), 0));
        h.assertTrue(set.installed() == 0 && r.menu().getCarried().getCount() == 6, "Left " + set.installed());
    }

    /** What was put into two blocks may be for the same one in the end. That still has no more than six, and the player gets back the rest. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void noMoreThanSixTogether(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = crusher(rig);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            t.goesIn(r.core, rig.w, t.at(0, 0, 0));
            MarkTests.out(h, rig.w, t.at(2, 0, 2));
            t.stored.surges = 5;
            t.stored.boost(Structures.worker(r.storage, t.at(0, 0, 0))).surges = 4;
        }).thenIdle(30).thenExecute(() -> r.room.souls = 10).thenIdle(100).thenExecute(() -> {
            var set = t.stored;
            BlockPos picked = set.at, worker = Structures.worker(r.storage, picked);
            h.assertTrue((10 - r.room.souls) * SoulPort.soulTime() - set.soulTime == 6 * 100, "Burnt " + (10 - r.room.souls) + " souls, with " + set.soulTime + " left");
            var page = MarkTests.page(r, 0);
            CompoundTag there = MarkTests.entry(page, "boosts", slot(set, worker) - 1), rest = MarkTests.entry(page, "boosts", slot(set, picked) - 1);
            h.assertTrue(page.getList("boosts", Tag.TAG_COMPOUND).size() == 2 && there.getInt("surges") == 6 && there.getBoolean("boostable") && rest.getInt("surges") == 3 && !rest.getBoolean("boostable"), "Shows " + page.get("boosts"));
            r.ok(click(r, set, slot(set, picked), 0));
            h.assertTrue(r.menu().getCarried().getCount() == 3 && set.installed() == 6 && in(set, worker) == 6, "In the hand " + r.menu().getCarried() + ", left " + set.installed());
        }).thenSucceed();
    }

    /** Something has happened to a block in there. What was installed is still to be had, and burns nothing. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theirBlockIsGone(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var set = furnaces(rig);
        BlockPos west = set.pos, east = west.east(2);
        MarkTests.out(h, rig.w, Direction.DOWN, west.east());
        r.menu().setCarried(SoulBoost.items(12));
        for (var block : List.of(west, east)) r.ok(click(r, set, slot(set, block), 0));
        r.room.souls = 20;
        r.storage.removeBlock(west, false);
        r.storage.setBlockAndUpdate(east, Blocks.STONE.defaultBlockState());
        h.startSequence().thenIdle(25).thenExecute(() -> {
            h.assertTrue(r.room.souls == 20 && set.installed() == 12, "Burnt souls for nothing: " + r.room.souls + ", " + set.installed() + " installed");
            var page = MarkTests.page(r, 0);
            for (var block : List.of(west, east)) {
                var one = MarkTests.entry(page, "boosts", Area.place(block.subtract(set.pos)));
                h.assertTrue(one != null && one.getInt("surges") == 6 && !one.getBoolean("boostable"), "Shows " + one + " at " + block);
            }
            r.menu().setCarried(SoulBoost.items(1));
            h.assertTrue(message("surge_never").equals(click(r, set, slot(set, east), 0)), "Sped up a stone");
            r.menu().setCarried(ItemStack.EMPTY);
            r.ok(click(r, set, slot(set, east), 0));
            h.assertTrue(r.menu().getCarried().getCount() == 6 && set.installed() == 6, "Not to be had: " + set.installed());
            r.menu().setCarried(ItemStack.EMPTY);
            r.ok(click(r, set, slot(set, west), 2));
            h.assertTrue(set.installed() == 0 && r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) == 6, "Left " + set.installed());
        }).thenSucceed();
    }

    /** The set leaves, home or to a new place, or there is nothing left of it. Either way its surges are for the player, all of them, or nothing happens. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void allOfThemComeBack(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), r.owner);
        for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        Item surge = SoulBoost.items(1).getItem();
        var bag = r.owner.getInventory();
        var ways = List.<Supplier<Component>>of(() -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner), () -> AreaMover.place(r.core, rig.w, t.stored, r.owner, t.origin.above(3)), () -> {
            for (int x = 0; x < 3; x++) r.storage.removeBlock(t.stored.pos.east(x), false);
            return AreaMover.putBack(r.core, rig.w, t.stored, r.owner);
        });
        for (var way : ways) {
            t.goesIn(r.core, rig.w);
            int[] counts = {6, 5, 2};
            for (int x = 0; x < 3; x++) {
                r.menu().setCarried(SoulBoost.items(counts[x]));
                r.ok(click(r, t.stored, slot(t.stored, t.stored.pos.east(x)), 0));
            }
            for (int i = 0; i < bag.items.size(); i++) bag.items.set(i, new ItemStack(Items.STONE, 64));
            bag.items.set(7, SoulBoost.items(52)); // Room for twelve.
            h.assertTrue(message("inventory_full").equals(way.get()) && rig.w.machines.contains(t.stored) && t.stored.installed() == 13 && bag.countItem(surge) == 52, "Left without them: " + t.stored.installed());
            if (way != ways.getLast()) h.assertTrue(BlockPos.betweenClosedStream(t.stored.box()).allMatch(pos -> r.storage.getBlockState(pos).is(Blocks.FURNACE)), "Not where it was");
            bag.items.set(7, SoulBoost.items(51));
            var error = way.get();
            h.assertTrue(rig.w.machines.isEmpty() && bag.countItem(surge) == 64, "Of thirteen there are " + (bag.countItem(surge) - 51) + " in the bag: " + error);
            t.stored = null;
            for (var pos : List.of(t.origin, t.origin.above(3))) for (int x = 0; x < 3; x++) r.level.removeBlock(pos.east(x), false);
            for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        }
        h.succeed();
    }

    /** Somebody else's storage may break down just when it is asked. What he had in his bag is still his. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void storageThatBreaksDown(GameTestHelper h) {
        var s = new OrderTests.Site(h);
        var furnace = s.rig.upload(s.r.shop, "minecraft:furnace", tile -> {});
        s.r.level.removeBlock(s.r.top, false);
        h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> {
            var broken = new boolean[1];
            s.r.core.network().grid().getStorageService().addGlobalStorageProvider(mounts -> mounts.mount(new MEStorage() {
                @Override public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
                    if (broken[0]) throw new IllegalStateException("Out of order");
                    return 0;
                }
                @Override public Component getDescription() { return Component.literal("Broken"); }
            }, 100));
            var bag = s.user.getInventory();
            bag.setItem(4, SoulBoost.items(3));
            broken[0] = true;
            try {
                s.send("surge", 0, 3, furnace.id.toString());
                h.fail("Nobody has asked it for more");
            } catch (IllegalStateException expected) {
                h.assertTrue(expected.getMessage().equals("Out of order"), "Another one: " + expected);
            } finally {
                broken[0] = false;
            }
            h.assertTrue(bag.countItem(SoulBoost.items(1).getItem()) + furnace.installed() == 3, "Of his three surges there are " + bag.getItem(4) + " left, and " + furnace.installed() + " in the machine");
            s.send("surge", 0, 3, furnace.id.toString());
            h.assertTrue(s.told == null && bag.isEmpty() && furnace.installed() == 3, "Now there are " + furnace.installed() + " in the machine, and he is told " + s.told);
        }).thenSucceed();
    }
}
