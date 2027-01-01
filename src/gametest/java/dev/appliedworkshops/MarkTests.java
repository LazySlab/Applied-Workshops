package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;
import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;
import static dev.appliedworkshops.InsideFirstTests.sideBySide;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.CoreMenu.Tab;
import dev.appliedworkshops.LooseItemsTests.Inside;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.chemical.gas.GasStack;
import mekanism.api.math.FloatingLong;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** What the player says about single sides of the blocks in an installation. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class MarkTests {
    private static final int ITEMS = 0, FLUIDS = 1, CHEMICALS = 2, POWER = 3;
    private static final int AUTO = 0, IN = 1, OUT = 2, BOTH = 3, NEVER = 4;
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), INGOT = AEItemKey.of(Items.IRON_INGOT);

    static Component mark(AutoRig rig, Machine set, BlockPos block, Direction side, int kind, int mark) { return click(rig, set, "mark", Area.place(block.subtract(set.pos)) << 3 | side.ordinal(), kind * 8 + mark, null); }
    static Component reset(AutoRig rig, Machine set, int kind) { return click(rig, set, "marks", 0, kind, null); }
    /** And nobody has to wait for a second until he is sure of it. */
    private static Component click(AutoRig rig, Machine set, String op, int slot, int arg, AEKey key) {
        var error = CoreActions.execute(rig.r.owner, rig.r.core, op, rig.w.id, slot, arg, set.id.toString(), key);
        set.pausedUntil = 0;
        return error;
    }
    /** Names all sides of these blocks that anything goes in by, or comes out by, whatever that is. A furnace has something else on each of them. */
    static void in(GameTestHelper h, Workshop w, BlockPos... blocks) { name(h, w, null, IN, blocks); }
    static void out(GameTestHelper h, Workshop w, BlockPos... blocks) { name(h, w, null, OUT, blocks); }
    static void in(GameTestHelper h, Workshop w, Direction side, BlockPos... blocks) { name(h, w, side, IN, blocks); }
    static void out(GameTestHelper h, Workshop w, Direction side, BlockPos... blocks) { name(h, w, side, OUT, blocks); }
    private static void name(GameTestHelper h, Workshop w, @Nullable Direction side, int way, BlockPos... blocks) {
        for (var block : blocks) {
            var set = w.machines.stream().filter(machine -> machine.box().isInside(block)).findFirst().orElseThrow();
            var ports = set.openings(Machine.level(h.getLevel())).stream().filter(o -> o.pos.equals(block) && (side == null || o.side == side) && (o.offers & 21 * way) != 0).toList();
            h.assertTrue(!ports.isEmpty(), "There is nothing to name at " + block.subtract(set.pos));
            for (var o : ports) for (int kind = ITEMS; kind < POWER; kind++) {
                int there = Marks.side(block.subtract(set.pos), o.side);
                if ((o.offers >> kind * 2 & way) != 0) set.marks.set(there, kind, set.marks.allows(there) >> kind * 2 & BOTH | way);
            }
            w.marked(set);
        }
    }
    static Component only(AutoRig rig, Machine set, BlockPos block, Direction side, AEKey what) { return click(rig, set, "only", Area.place(block.subtract(set.pos)) << 3 | side.ordinal(), 0, what); }
    static CompoundTag page(AssetTests.Rig r, int page) { return CoreSnapshot.capture(r.core, r.owner, Tab.FACES, r.shop.id, page, 0); }
    static CompoundTag port(CompoundTag page, int place) { return entry(page, "ports", place); }
    static CompoundTag entry(CompoundTag page, String list, int place) {
        return page.getList(list, Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(entry -> entry.getInt("at") == place).findFirst().orElse(null);
    }

    /** Every block with a port is there, with what the player made of it. Those that carry nothing are not. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void thePageShowsAllPorts(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var size = new Vec3i(2, 2, 1);
        var at = rig.ground(size);
        rig.put(at, 1, 0, 0, Blocks.FURNACE.defaultBlockState());
        rig.put(at, 0, 1, 0, Blocks.BARREL.defaultBlockState());
        var set = rig.install(at, size, new BlockPos(1, 0, 0));
        InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:hopper");
        var one = page(r, 0);
        h.assertTrue(one.getBoolean("set") && one.getUUID("setId").equals(set.id) && Arrays.equals(one.getIntArray("size"), new int[] {2, 2, 1}), "Another set: " + one);
        // 1, 0, 0 and 0, 1, 0. The one that the set was picked by comes first.
        h.assertTrue(one.getList("ports", Tag.TAG_COMPOUND).size() == 2 && one.getList("ports", Tag.TAG_COMPOUND).getCompound(0).getInt("at") == 1, "Ports: " + one);
        CompoundTag furnace = port(one, 1), barrel = port(one, 1 << 10);
        h.assertTrue(Arrays.equals(furnace.getIntArray("offers"), new int[] {3, 3, 3, 3, 3, 3}) && furnace.getIntArray("marks").length == 6, "Furnace: " + furnace);
        h.assertTrue(Arrays.equals(barrel.getIntArray("offers"), new int[] {3, 3, 3, 3, 3, 3}), "Barrel: " + barrel);
        r.ok(mark(rig, set, set.main(), Direction.UP, ITEMS, IN));
        r.ok(mark(rig, set, set.main(), Direction.DOWN, ITEMS, OUT));
        one = page(r, 0);
        furnace = port(one, 1);
        h.assertTrue(Arrays.equals(furnace.getIntArray("marks"), new int[] {OUT, IN, 0, 0, 0, 0}) && Arrays.equals(furnace.getIntArray("passes"), new int[] {2, 1, 0, 0, 0, 0}), "Marked: " + furnace);
        h.assertTrue(Arrays.equals(port(one, 1 << 10).getIntArray("passes"), new int[6]), "Nobody has said anything about the barrel");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void nonsenseIsRefused(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:barrel", "minecraft:stone");
        var set = rig.w.machines.get(0);
        r.ok(mark(rig, set, set.pos, Direction.UP, ITEMS, IN));
        var other = r.player("visitor");
        String id = set.id.toString();
        int[] before = set.marks.save();
        int up = Direction.UP.ordinal();
        // Kinds that are not there, a stone, a place outside, a sixth side, marks that do not exist.
        for (int[] wrong : new int[][] {{up, 8 + IN}, {up, 8 + NEVER}, {up, 16 + OUT}, {up, 24 + IN}, {2 << 3 | up, IN}, {2 << 3 | up, NEVER}, {3 << 3 | up, IN}, {32 << 3 | up, IN},
                {6, IN}, {7, IN}, {-1, IN}, {Integer.MIN_VALUE | up, IN}, {1 << 18 | up, IN}, {up, 5}, {up, 7}, {up, 32 + IN}, {up, -1}, {up, -7}, {up, Integer.MIN_VALUE}, {Integer.MAX_VALUE, IN}}) {
            var error = CoreActions.execute(r.owner, r.core, "mark", rig.w.id, wrong[0], wrong[1], id);
            h.assertTrue(message("invalid").equals(error), Arrays.toString(wrong) + " gave " + error);
        }
        for (int kind : new int[] {-1, 4, Integer.MAX_VALUE}) h.assertTrue(message("invalid").equals(CoreActions.execute(r.owner, r.core, "marks", rig.w.id, 0, kind, id)), "Reset kind " + kind);
        for (String op : List.of("mark", "marks", "surge")) {
            for (String text : List.of("", "x", CoreMenu.NONE.toString())) {
                h.assertTrue(message("machine_gone").equals(CoreActions.execute(r.owner, r.core, op, rig.w.id, up, 0, text)), op + " for " + text);
            }
        }
        h.assertTrue(Arrays.equals(before, set.marks.save()), "Refused, but not without a trace: " + Arrays.toString(set.marks.save()));
        // A barrel can be named for anything, and for nothing again.
        for (int mark : new int[] {IN, OUT, BOTH, AUTO}) r.ok(mark(rig, set, set.pos.east(), Direction.UP, ITEMS, mark));
        h.assertTrue(Arrays.equals(before, set.marks.save()), "Something is left of it");
        h.succeed();
    }

    /** Clicking with something in hand writes it there, and clicking once more wipes it off. Whatever is written goes in there, and once nothing goes in there any more nothing is written. */
    @GameTest(template = "empty")
    public static void whatIsWrittenOnASide(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, "minecraft:furnace", "mekanism:rotary_condensentrator", "minecraft:stone");
        var set = rig.w.machines.get(0);
        int up = Marks.side(BlockPos.ZERO, Direction.UP);
        var many = Stream.of(Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER, Items.COAL, Items.DIRT, Items.STONE, Items.SAND, Items.GRAVEL, Items.CLAY, Items.OBSIDIAN).map(AEItemKey::of).toList();
        AEKey water = AEFluidKey.of(Fluids.WATER), hydrogen = MekanismKey.of(MekanismGases.HYDROGEN.getStack(1));
        Runnable write = () -> r.ok(only(rig, set, set.pos, Direction.UP, RAW));
        BiConsumer<Integer, List<? extends AEKey>> now = (marks, keys) -> h.assertTrue((page(r, 0).getList("ports", Tag.TAG_COMPOUND).getCompound(0).getIntArray("marks")[1] & 7) == marks
                && set.marks.only(up).equals(keys), "Marked " + Arrays.toString(set.marks.save()) + ", written " + set.marks.only(up) + ", not " + marks + " and " + keys);
        write.run();
        now.accept(IN, List.of(RAW));
        write.run();
        now.accept(IN, List.of());
        // Whatever else was said about that side.
        for (int[] mark : new int[][] {{OUT, BOTH}, {AUTO, IN}, {BOTH, BOTH}}) {
            r.ok(mark(rig, set, set.pos, Direction.UP, ITEMS, mark[0]));
            write.run();
            now.accept(mark[1], List.of(RAW));
            if (mark[0] == OUT) continue;
            int after = mark[0] == BOTH ? OUT : AUTO;
            r.ok(mark(rig, set, set.pos, Direction.UP, ITEMS, after));
            now.accept(after, List.of());
        }
        for (var key : many.subList(0, Marks.MOST)) r.ok(only(rig, set, set.pos, Direction.UP, key));
        h.assertTrue(message("only_full", 9).equals(only(rig, set, set.pos, Direction.UP, many.get(many.size() - 1))), "One more");
        r.ok(only(rig, set, set.pos, Direction.UP, many.get(3)));
        r.ok(only(rig, set, set.pos, Direction.UP, many.get(many.size() - 1)));
        now.accept(BOTH, Stream.concat(many.stream().limit(3), many.stream().skip(4)).toList());
        // The page has all of them, by the side that they are on, and nothing where nothing is written.
        var listed = port(page(r, 0), 0).getList("only", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList();
        h.assertTrue(listed.stream().allMatch(entry -> entry.getInt("side") == 1) && listed.stream().map(entry -> AEKey.fromTagGeneric(entry.getCompound("key"))).toList()
                .equals(set.marks.only(up)) && !port(page(r, 0), 1).contains("only"), "The page lists " + listed);
        r.ok(reset(rig, set, ITEMS));
        now.accept(AUTO, List.of());
        h.assertTrue(!port(page(r, 0), 0).contains("only"), "There is still something on the page");
        // Liquids and gas on one side, each by itself.
        var tank = set.openings(r.storage).stream().filter(o -> o.pos.equals(set.pos.east()) && (o.offers & 20) == 20).findFirst().orElseThrow();
        for (var key : List.of(water, hydrogen)) r.ok(only(rig, set, tank.pos, tank.side, key));
        r.ok(mark(rig, set, tank.pos, tank.side, FLUIDS, AUTO));
        h.assertTrue(set.marks.only(tank.spot).equals(List.of(hydrogen)), "Written: " + set.marks.only(tank.spot));
        // No port for that, a block without any, a place outside, sides that do not exist, and nothing that a machine takes.
        int[] before = set.marks.save();
        String id = set.id.toString();
        for (var wrong : List.of(Map.entry(up, water), Map.entry(2 << 3 | 1, RAW), Map.entry(3 << 3 | 1, RAW), Map.entry(6, RAW), Map.entry(7, RAW), Map.entry(-1, RAW), Map.entry(Integer.MIN_VALUE | up, RAW), Map.entry(Integer.MAX_VALUE, RAW)))
            h.assertTrue(message("invalid").equals(CoreActions.execute(r.owner, r.core, "only", rig.w.id, wrong.getKey(), 0, id, wrong.getValue())), "Wrote " + wrong);
        h.assertTrue(message("invalid").equals(CoreActions.execute(r.owner, r.core, "only", rig.w.id, up, 0, id, null)), "Wrote nothing");
        h.assertTrue(message("machine_gone").equals(CoreActions.execute(r.owner, r.core, "only", rig.w.id, up, 0, "x", RAW)), "Written on nobody");
        h.assertTrue(Arrays.equals(before, set.marks.save()) && set.marks.only(up).isEmpty(), "Refused, but not without a trace");
        h.succeed();
    }

    /** It is saved with the room. Once the mod that it is from is gone, nothing goes in by that side any more. What is on no side that anything goes in by is left out, and the rest is still right. */
    @GameTest(template = "empty")
    public static void writtenForGood(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:furnace");
        var set = rig.w.machines.get(0);
        var sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.setDamageValue(7);
        for (var key : List.of(RAW, AEItemKey.of(sword))) r.ok(only(rig, set, set.pos.east(), Direction.UP, key));
        r.ok(only(rig, set, set.pos, Direction.UP, INGOT));
        var saved = RoomStore.get(r.level).save(new CompoundTag());
        var machine = saved.getList("Rooms", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(room -> room.getUUID("Id").equals(r.room.id)).findFirst().orElseThrow()
                .getList("Workshops", Tag.TAG_COMPOUND).getCompound(0).getList("Machines", Tag.TAG_COMPOUND).getCompound(0);
        Supplier<Marks> restored = () -> RoomStore.read(saved).byId(r.room.id).workshops.get(0).machines.get(0).marks;
        for (int side : new int[] {1, 1 << 3 | 1, 0}) h.assertTrue(restored.get().only(side).equals(set.marks.only(side)), "Side " + side + " has " + restored.get().only(side));
        var list = machine.getList("Only", Tag.TAG_COMPOUND);
        h.assertTrue(list.size() == 3, "Saved: " + list);
        for (int side : new int[] {0, 1, 1, 1 << 3 | 1, -1, Integer.MAX_VALUE}) { // Nothing goes in there, the same twice, and nowhere.
            var again = list.getCompound(0).copy();
            again.putInt("Side", side);
            list.add(again);
        }
        var gone = list.getCompound(0).copy();
        gone.putInt("Side", 1);
        gone.getCompound("Key").putString("id", "gone:thing");
        for (var item : List.of(Items.DIRT, Items.SAND, Items.GRAVEL, Items.CLAY, Items.STONE, Items.COAL, Items.STICK, Items.STRING, Items.BONE, Items.EGG)) {
            var more = new CompoundTag();
            more.putInt("Side", 1);
            more.put("Key", AEItemKey.of(item).toTagGeneric());
            list.add(more);
        }
        var marks = restored.get();
        h.assertTrue(marks.only(0).isEmpty() && marks.only(-1).isEmpty() && marks.only(Integer.MAX_VALUE).isEmpty() && marks.only(1 << 3 | 1).equals(List.of(RAW, AEItemKey.of(sword), INGOT))
                && marks.only(1).size() == Marks.MOST && new HashSet<>(marks.only(1)).size() == Marks.MOST && marks.only(1).get(0).equals(INGOT), "Read " + marks.only(1) + " and " + marks.only(1 << 3 | 1));
        list.add(gone);
        h.assertTrue(restored.get().only(1).isEmpty() && (restored.get().allows(1) & 1) == 0 && restored.get().only(1 << 3 | 1).equals(marks.only(1 << 3 | 1)), "Just anything goes in where something was written that is gone");
        // Whoever has never heard of it finds all the rest as it was.
        machine.remove("Only");
        h.assertTrue(Arrays.equals(restored.get().save(), set.marks.save()) && restored.get().only(1).isEmpty(), "The marks have changed");
        h.succeed();
    }

    /** Every table of marks against what the player was told: goods pass where he has said so, and nowhere else. Power goes in wherever he has not said no. */
    @GameTest(template = "empty")
    public static void whatTheyMean(GameTestHelper h) {
        var random = RandomSource.create(7);
        for (int round = 0; round < 500; round++) {
            var marks = new Marks();
            var said = new HashMap<Integer, Integer>();
            for (int i = 0; i < 6; i++) {
                int side = Marks.side(new BlockPos(random.nextInt(3) * 8, random.nextInt(2) * 17, random.nextInt(2)), Direction.values()[random.nextInt(6)]), kind = random.nextInt(4), mark = random.nextInt(5);
                marks.set(side, kind, mark);
                said.put(side * 4 + kind, mark);
            }
            if (round % 2 == 1) {
                var saved = marks.save();
                (marks = new Marks()).load(saved);
            }
            if (round % 5 == 4) {
                marks.reset(ITEMS);
                said.keySet().removeIf(spot -> spot % 4 == ITEMS);
            }
            h.assertTrue(marks.isEmpty() == said.entrySet().stream().allMatch(entry -> entry.getValue() == AUTO || entry.getValue() == NEVER && entry.getKey() % 4 < POWER), "Something is left of " + said);
            for (int spot : said.keySet()) for (int way = 1; way < 3; way++) {
                int kind = spot % 4, mark = said.get(spot), one = way;
                boolean named = said.entrySet().stream().anyMatch(other -> other.getKey() % 4 == kind && other.getValue() < NEVER && (other.getValue() & one) != 0);
                boolean open = kind == POWER ? mark != NEVER : mark < NEVER && (mark & way) != 0;
                h.assertTrue(named == marks.names(way << kind * 2), "Named for way " + way + " of kind " + kind + " in " + said);
                if (kind < POWER || way == IN) h.assertTrue(open == ((marks.allows(spot / 4) & way << kind * 2) != 0), "Way " + way + " of kind " + kind + " with " + mark + " in " + said);
            }
        }
        h.succeed();
    }

    /** A workshop with a pattern for iron, so that nobody waits ten seconds for ingots. It keeps four raw ones in every furnace. */
    private static AutoRig iron(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(INGOT, 1), of(RAW, 1)));
        rig.r.core.network().patternsChanged();
        rig.feed(0, -1, RAW, 4);
        return rig;
    }
    private static List<Integer> held(List<BlockEntity> tiles, int slot) { return tiles.stream().map(tile -> ((Container) tile).getItem(slot).getCount()).toList(); }
    private static void put(List<BlockEntity> tiles, int slot, ItemStack stack) { tiles.forEach(tile -> ((Container) tile).setItem(slot, stack.copy())); }
    /** Takes out the ore, so that new one can go in, and says who had got it. As soon as anything changes in there it is looked at, and otherwise once a second. */
    private static void fed(GameTestHelper h, List<BlockEntity> tiles, String when, Integer... wanted) {
        h.assertTrue(held(tiles, 0).equals(List.of(wanted)), when + " they hold " + held(tiles, 0));
        put(tiles, 0, ItemStack.EMPTY);
    }

    /** Two of a kind share it. With only one of them named the other one gets none, and from the next tick on it does again. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void onlyInWhereItIsNamed(GameTestHelper h) { named(iron(h)); }
    /** The same in a workshop that takes no orders, where it is up to {@link Feed} what goes in. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void namedWithoutOrders(GameTestHelper h) { named(ores(h, RAW)); }

    /** It works on whatever there is, and keeps four of each in every furnace. */
    private static AutoRig ores(GameTestHelper h, AEItemKey... ores) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        for (int i = 0; i < ores.length; i++) rig.feed(i, -1, ores[i], 4);
        return rig;
    }
    private static void named(AutoRig rig) {
        var h = rig.h;
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:furnace");
        var first = rig.w.machines.get(0).pos;
        both(rig, first, first.east());
        var turns = h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 1000)).thenIdle(21).thenExecute(() -> fed(h, tiles, "With both named", 4, 4));
        // Several times, so that it cannot be the look around every five seconds that makes the difference.
        for (int i = 0; i < 6; i++) turns.thenExecute(() -> top(rig, first, AUTO)).thenIdle(3).thenExecute(() -> fed(h, tiles, "With one named", 0, 4))
                .thenExecute(() -> top(rig, first, IN)).thenIdle(3).thenExecute(() -> fed(h, tiles, "With both named again", 4, 4));
        turns.thenSucceed();
    }
    /** What a furnace is for: ore on top, and ingots below. */
    private static void both(AutoRig rig, BlockPos... furnaces) {
        in(rig.h, rig.w, Direction.UP, furnaces);
        out(rig.h, rig.w, Direction.DOWN, furnaces);
    }
    private static void top(AutoRig rig, BlockPos block, int mark) { rig.r.ok(mark(rig, rig.w.machines.get(0), block, Direction.UP, ITEMS, mark)); }

    /** All three would take it, and each of them is another kind of machine. So all that are named get some, and nobody else does. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void allOfThoseNamed(GameTestHelper h) {
        var rig = iron(h);
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:blast_furnace", "mekanism:energized_smelter");
        var smelter = InsideFirstTests.input((TileEntityConfigurableMachine) tiles.get(tiles.size() - 1));
        var first = rig.w.machines.get(0).pos;
        both(rig, first, first.east());
        top(rig, first.east(2), IN);
        BiConsumer<String, List<Integer>> got = (when, wanted) -> {
            fed(h, tiles.subList(0, 2), when, wanted.get(0), wanted.get(1));
            h.assertTrue(smelter.getCount() == wanted.get(2), when + " the smelter has got " + smelter.getStack());
            smelter.setStack(ItemStack.EMPTY);
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 1000)).thenIdle(21).thenExecute(() -> got.accept("With all three named", List.of(4, 4, 4)))
                .thenExecute(() -> top(rig, first, AUTO)).thenIdle(3).thenExecute(() -> got.accept("With the last two named", List.of(0, 4, 4)))
                .thenExecute(() -> top(rig, first.east(), AUTO)).thenIdle(3).thenExecute(() -> got.accept("With the last one named", List.of(0, 0, 4)))
                .thenExecute(() -> top(rig, first, IN)).thenIdle(3).thenExecute(() -> got.accept("With the first one named again", List.of(4, 0, 4))).thenSucceed();
    }

    /** The top of the furnace is named for ore, and the infuser for its coal. While there is no ore the furnace would take the coal on top as well, but it could do nothing with it there. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void coalForTheOther(GameTestHelper h) {
        var rig = iron(h);
        var coal = AEItemKey.of(Items.COAL);
        rig.feed(1, -1, coal, 4);
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:air", "mekanism:metallurgic_infuser");
        var set = rig.w.machines.get(0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            both(rig, set.pos);
            in(h, rig.w, set.pos.east(2));
            rig.stock(coal, 100);
        }).thenIdle(100).thenExecute(() -> h.assertTrue(rig.count(coal) < 100 && ((Container) tiles.get(0)).isEmpty(), "The infuser gets none, and the furnace holds " + held(tiles.subList(0, 1), 0))).thenSucceed();
    }

    /** The same for orders, one for each of them in turn. What we know about the last one must not send this one to the wrong machine. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void ordersGoWhereItIsNamed(GameTestHelper h) {
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:blast_furnace");
        var set = rig.w.machines.get(0);
        BlockPos first = set.pos, second = first.east();
        var order = new Cpu(rig.r.core, INGOT, 100, 0, of(RAW, 1));
        var turns = h.startSequence().thenWaitUntil(rig::online).thenIdle(20);
        BiConsumer<Runnable, List<Integer>> goes = (said, wanted) -> turns.thenExecute(said).thenIdle(2).thenExecute(() -> {
            boolean went = order.push() && order.push();
            h.assertTrue(went != wanted.equals(List.of(0, 0)) && held(tiles, 0).equals(wanted), "They hold " + held(tiles, 0) + ", not " + wanted);
            put(tiles, 0, ItemStack.EMPTY);
        });
        goes.accept(() -> {
            both(rig, first, second);
            rig.r.ok(only(rig, set, first, Direction.UP, RAW));
        }, List.of(2, 0));
        // Now it is written on the other one, which has just said that it takes none.
        goes.accept(() -> List.of(first, second).forEach(at -> rig.r.ok(only(rig, set, at, Direction.UP, RAW))), List.of(0, 2));
        goes.accept(() -> rig.r.ok(only(rig, set, second, Direction.UP, RAW)), List.of(1, 1));
        for (int i = 0; i < 2; i++) {
            goes.accept(() -> top(rig, first, AUTO), List.of(0, 2));
            goes.accept(() -> top(rig, first, IN), List.of(1, 1));
        }
        goes.accept(() -> top(rig, first, AUTO), List.of(0, 2));
        goes.accept(() -> top(rig, second, AUTO), List.of(0, 0));
        turns.thenExecute(() -> h.assertTrue(RAW.equals(Routing.refused(rig.r.core, rig.w, set, 0)), "The page does not say what it waits for"));
        // The first one is full. It must not matter that a moment ago nobody took any of it.
        goes.accept(() -> {
            both(rig, first, second);
            ((Container) tiles.get(0)).setItem(0, RAW.toStack(64));
        }, List.of(64, 2));
        turns.thenSucceed();
    }

    /** Something else is written on the first of two furnaces, so that one takes no iron. The other one has its turn all the same. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void alikeButForWhatIsWritten(GameTestHelper h) {
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:furnace", "minecraft:blast_furnace");
        var set = rig.w.machines.get(0);
        both(rig, set.pos, set.pos.east(), set.pos.east(2));
        rig.r.ok(only(rig, set, set.pos, Direction.UP, AEItemKey.of(Items.RAW_COPPER)));
        var order = new Cpu(rig.r.core, INGOT, 4, 0, of(RAW, 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 0; i < 4; i++) h.assertTrue(order.push(), "Nobody takes number " + i);
            h.assertTrue(held(tiles, 0).equals(List.of(0, 2, 2)), "They hold " + held(tiles, 0));
        }).thenSucceed();
    }

    /** For so long nobody has said that anything goes into the furnace that we only ask once a minute. But now somebody has. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void asSoonAsItIsNamed(GameTestHelper h) {
        var rig = ores(h, RAW);
        var tiles = sideBySide(rig, "minecraft:furnace");
        var set = rig.w.machines.get(0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            out(h, rig.w, Direction.DOWN, set.pos);
            rig.stock(RAW, 1000);
        }).thenIdle(400).thenExecute(() -> {
            fed(h, tiles, "Not named", 0);
            top(rig, set.pos, IN);
        }).thenIdle(3).thenExecute(() -> fed(h, tiles, "Named", 4)).thenSucceed();
    }

    /** The smelter has always taken the iron. Now that is for the chamber, which is busy with an order for gold. The iron waits for that one now, and the screen says so. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void itIsTheTurnOfTheOther(GameTestHelper h) {
        AEItemKey rawGold = AEItemKey.of(Items.RAW_GOLD), gold = AEItemKey.of(AutoRig.item("mekanism:dust_gold")), dust = AEItemKey.of(AutoRig.item("mekanism:dust_iron"));
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        rig.w.patterns.set(0, pattern(of(dust, 4), of(RAW, 3)));
        rig.w.patterns.set(1, pattern(of(gold, 4), of(rawGold, 3)));
        rig.r.core.network().patternsChanged();
        var t = PartTests.row(h, rig, 8, "mekanism:energized_smelter", "mekanism:enrichment_chamber");
        Cpu irons = new Cpu(rig.r.core, dust, 1, 0, of(RAW, 3)), golds = new Cpu(rig.r.core, gold, 45, 15, of(rawGold, 3));
        boolean[] asks = {false, false};
        h.onEachTick(() -> { // The gold always comes first.
            rig.power();
            if (asks[0]) golds.tick();
            if (asks[1]) irons.tick();
        });
        h.startSequence().thenIdle(3).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            for (int x = 0; x < 2; x++) in(h, rig.w, Direction.NORTH, t.at(x, 0, 0));
            out(h, rig.w, t.at(0, 0, 0), t.at(1, 0, 0));
        }).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> {
            h.assertTrue(irons.push() && InsideFirstTests.input(InsideFirstTests.at(t, 0, 0)).getCount() == 3, "The smelter has not got the first one");
            rig.r.ok(mark(rig, t.stored, t.at(0, 0, 0), Direction.NORTH, ITEMS, AUTO));
        }).thenIdle(2).thenExecute(() -> asks[0] = true).thenIdle(20).thenExecute(() -> {
            h.assertTrue(golds.done > 20 && !irons.push(), "There is still room for iron, after " + golds.done + " times gold");
            asks[1] = true;
        }).thenIdle(20).thenExecute(() -> {
            var shown = Routing.refused(rig.r.core, rig.w, t.stored, 0);
            h.assertTrue(golds.left > 0 && RAW.equals(shown), "With " + golds.left + " times gold to go it says that it waits for " + shown);
        }).thenWaitUntil(() -> h.assertTrue(irons.done == 1 && golds.left == 0, "Iron got in " + irons.done + " times, and " + golds.left + " times gold is left")).thenSucceed();
    }

    /** Two thirds of a batch still wait for the first chamber when only the other one is named any more. They go after the first third: in both of them one ore would be left, and one dust would be missing for ever. The next batch goes where the player says. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void aBatchStaysTogether(GameTestHelper h) {
        AEItemKey dust = AEItemKey.of(AutoRig.item("mekanism:dust_iron"));
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        rig.w.patterns.set(0, pattern(of(dust, 256), of(RAW, 192)));
        rig.r.core.network().patternsChanged();
        var t = PartTests.row(h, rig, 8, "mekanism:enrichment_chamber", "mekanism:enrichment_chamber");
        var order = new Cpu(rig.r.core, dust, 2, 0, of(RAW, 192));
        Supplier<List<Integer>> held = () -> List.of(InsideFirstTests.input(InsideFirstTests.at(t, 0, 0)).getCount(), InsideFirstTests.input(InsideFirstTests.at(t, 1, 0)).getCount());
        h.onEachTick(rig::power);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            for (int x = 0; x < 2; x++) in(h, rig.w, Direction.NORTH, t.at(x, 0, 0));
            out(h, rig.w, t.at(0, 0, 0), t.at(1, 0, 0));
        }).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> {
            h.assertTrue(order.push() && held.get().equals(List.of(64, 0)) && rig.w.pending().equals(List.of(of(RAW, 128))), "They hold " + held.get() + ", in line " + rig.w.pending());
            rig.r.ok(mark(rig, t.stored, t.at(0, 0, 0), Direction.NORTH, ITEMS, AUTO));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(dust) == 256, rig.count(dust) + " of 256 dusts, and they hold " + held.get())).thenExecute(() ->
                h.assertTrue(order.push() && held.get().equals(List.of(0, 64)), "Of the next one they hold " + held.get())).thenSucceed();
    }

    /** Both have ingots to give. Where only one is named, those of the other one stay. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void onlyOutWhereItIsNamed(GameTestHelper h) {
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:furnace");
        var set = rig.w.machines.get(0);
        Runnable fill = () -> {
            rig.take(INGOT, 100);
            put(tiles, 2, INGOT.toStack(8));
        };
        var turns = h.startSequence().thenWaitUntil(rig::online);
        for (int i = 0; i < 4; i++) turns.thenExecute(() -> {
            rig.r.ok(reset(rig, set, ITEMS));
            out(h, rig.w, Direction.DOWN, set.pos.east());
            fill.run();
        }).thenIdle(3).thenExecute(() -> h.assertTrue(held(tiles, 2).equals(List.of(8, 0)) && rig.count(INGOT) == 8, "With one named they hold " + held(tiles, 2)))
                .thenExecute(() -> out(h, rig.w, Direction.DOWN, set.pos)).thenIdle(3).thenExecute(() -> h.assertTrue(held(tiles, 2).equals(List.of(0, 0)) && rig.count(INGOT) == 16, "With both named they hold " + held(tiles, 2)));
        // On its other sides a furnace gives nothing. But the player said so.
        turns.thenExecute(() -> {
            rig.r.ok(reset(rig, set, ITEMS));
            out(h, rig.w, Direction.UP, set.pos.east());
            fill.run();
        }).thenIdle(3).thenExecute(() -> h.assertTrue(held(tiles, 2).equals(List.of(8, 8)), "With the top named they hold " + held(tiles, 2))).thenSucceed();
    }

    /** A dropper takes and gives anything on any side. One is named for both on top, the other one for what goes in there, and then for what comes out below. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void inHereAndOutThere(GameTestHelper h) {
        var rig = iron(h);
        var tiles = sideBySide(rig, "minecraft:dropper", "minecraft:dropper");
        var set = rig.w.machines.get(0);
        Supplier<List<Integer>> held = () -> tiles.stream().map(Container.class::cast).flatMap(tile -> Stream.of(tile.countItem(Items.RAW_IRON), tile.countItem(Items.IRON_INGOT))).toList();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.r.ok(mark(rig, set, set.pos, Direction.UP, ITEMS, BOTH));
            rig.stock(RAW, 1000);
            put(tiles, 8, INGOT.toStack(8));
        }).thenIdle(3).thenExecute(() -> h.assertTrue(held.get().equals(List.of(4, 0, 0, 8)), "With one named for both they hold " + held.get()))
                .thenExecute(() -> rig.r.ok(mark(rig, set, set.pos.east(), Direction.UP, ITEMS, IN))).thenIdle(3).thenExecute(() -> h.assertTrue(held.get().equals(List.of(4, 0, 4, 8)), "With both for what goes in they hold " + held.get()))
                .thenExecute(() -> rig.r.ok(mark(rig, set, set.pos.east(), Direction.DOWN, ITEMS, OUT))).thenIdle(3).thenExecute(() -> h.assertTrue(held.get().equals(List.of(4, 0, 4, 0)), "With both for what comes out they hold " + held.get()))
                .thenSucceed();
    }

    /** Each side of a machine from Mekanism is there for one thing, and nothing else can be said about it. Or else the player would wait for what never comes out there. Tablets go in by a side of their own, and we charge it anyway. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aSideThatOnlyTakes(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        var alloy = AEItemKey.of(AutoRig.item("mekanism:alloy_infused"));
        List<AEKey> products = List.of(alloy, AEFluidKey.of(Fluids.WATER), MekanismKey.of(MekanismGases.OXYGEN.getStack(1)));
        var tiles = sideBySide(rig, "mekanism:metallurgic_infuser", "minecraft:air", "mekanism:electrolytic_separator", "minecraft:air", "mekanism:basic_chemical_tank");
        TileEntityConfigurableMachine infuser = (TileEntityConfigurableMachine) tiles.get(0), separator = (TileEntityConfigurableMachine) tiles.get(2);
        var tank = (TileEntityMekanism) tiles.get(tiles.size() - 1);
        var set = rig.w.machines.get(0);
        var sides = Map.of(Direction.NORTH, DataType.INPUT, Direction.SOUTH, DataType.EXTRA, Direction.WEST, DataType.OUTPUT, Direction.DOWN, DataType.INPUT_OUTPUT, Direction.UP, DataType.ENERGY, Direction.EAST, DataType.NONE);
        var ways = Map.of(DataType.INPUT, IN, DataType.EXTRA, IN, DataType.OUTPUT, OUT, DataType.INPUT_OUTPUT, BOTH, DataType.ENERGY, AUTO, DataType.NONE, AUTO);
        sides.forEach((side, type) -> InsideFirstTests.side(infuser, TransmissionType.ITEM, type, side));
        InsideFirstTests.side(separator, TransmissionType.FLUID, DataType.INPUT, Direction.values());
        var output = infuser.getInventorySlots(null).stream().filter(OutputInventorySlot.class::isInstance).findFirst().orElseThrow();
        var steps = h.startSequence().thenWaitUntil(() -> products.forEach(rig::online));
        for (int any = ITEMS; any < POWER; any++) for (var side : Direction.values()) {
            int kind = any, can = kind == ITEMS ? ways.get(sides.get(side)) : kind == CHEMICALS && side == tank.getDirection() ? OUT : IN;
            var product = products.get(kind);
            steps.thenExecute(() -> {
                for (int mark : new int[] {IN, BOTH, OUT}) h.assertTrue((mark(rig, set, set.pos.east(2 * kind), side, kind, mark) == null) == ((can & mark) == mark), product + " " + side + ": asked for " + mark + ", and it is " + can);
                output.setStack(alloy.toStack(4));
                separator.getFluidTanks(null).get(0).setStack(new FluidStack(Fluids.WATER, 1000));
                tank.getGasTanks(null).get(0).setStack(MekanismGases.OXYGEN.getStack(1000));
                rig.take(product, 10_000);
            }).thenIdle(5).thenExecute(() -> {
                h.assertTrue(rig.count(product) > 0 == ((can & OUT) != 0), side + " gives " + rig.count(product) + " " + product);
                rig.r.ok(reset(rig, set, kind));
            });
        }
        steps.thenSucceed();
    }

    /** One click too many, and a way out takes something as well. The player takes that back, or writes on it what is to go in there instead. Then all of it comes out, as with an ME Import Bus, no matter who else still takes some. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aClickTooMany(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var coal = AEItemKey.of(Items.COAL);
        var tiles = sideBySide(rig, "minecraft:barrel", "minecraft:barrel", "minecraft:furnace");
        var set = rig.w.machines.get(0);
        BlockPos first = set.pos, second = first.east(), furnace = second.east();
        for (var barrel : List.of(first, second)) rig.r.ok(mark(rig, set, barrel, Direction.UP, ITEMS, BOTH));
        rig.r.ok(mark(rig, set, furnace, Direction.UP, ITEMS, IN));
        rig.r.ok(mark(rig, set, furnace, Direction.EAST, ITEMS, IN));
        rig.feed(0, -1, coal, 64);
        Consumer<List<Integer>> holds = wanted -> {
            var held = tiles.stream().map(tile -> ((Container) tile).countItem(Items.COAL)).toList();
            h.assertTrue(held.equals(wanted) && rig.count(coal) == 640 - wanted.stream().mapToInt(Integer::intValue).sum(), "They hold " + held + ", not " + wanted + ", and there are " + rig.count(coal));
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(coal, 640)).thenIdle(40).thenExecute(() -> holds.accept(List.of(64, 64, 64)))
                .thenExecute(() -> rig.r.ok(mark(rig, set, first, Direction.UP, ITEMS, OUT))).thenIdle(20).thenExecute(() -> holds.accept(List.of(0, 64, 64)))
                // On top the furnace still takes items, but no coal.
                .thenExecute(() -> rig.r.ok(mark(rig, set, furnace, Direction.EAST, ITEMS, OUT))).thenIdle(20).thenExecute(() -> holds.accept(List.of(0, 64, 0)))
                .thenExecute(() -> rig.r.ok(only(rig, set, second, Direction.UP, RAW))).thenIdle(20).thenExecute(() -> holds.accept(List.of(0, 0, 0))).thenSucceed();
    }

    /** Both halves of a chest are one, and so are all the valves of a tank. What goes in on one side does not come out on the other, whatever the player says about anything else. Once there is no way in any more all of it does. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void inByOneHalfAndOutByTheOther(GameTestHelper h) {
        oneContent(h, new Vec3i(3, 1, 1), t -> { for (int x = 0; x < 2; x++) t.put(x, 0, 0, "minecraft:chest"); }, RAW, ITEMS, 64, BlockPos.ZERO, Direction.UP, new BlockPos(1, 0, 0), Direction.UP);
    }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void inByOneValveAndOutByTheOther(GameTestHelper h) {
        BlockPos north = new BlockPos(1, 1, 0), west = new BlockPos(0, 1, 1), middle = new BlockPos(1, 1, 1);
        oneContent(h, new Vec3i(4, 3, 3), t -> {
            for (var spot : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(2, 2, 2)))
                if (!spot.equals(middle)) t.install(spot.getX(), spot.getY(), spot.getZ(), spot.equals(north) || spot.equals(west) ? "mekanism:dynamic_valve" : "mekanism:dynamic_tank");
        }, AEFluidKey.of(Fluids.WATER), FLUIDS, 8000, north, Direction.NORTH, west, Direction.WEST);
    }
    private static void oneContent(GameTestHelper h, Vec3i size, Consumer<Inside> build, AEKey key, int kind, long amount, BlockPos in, Direction inward, BlockPos out, Direction outward) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new Inside(h, size, rig.r.owner);
        var other = new BlockPos(size.getX() - 1, 0, 0);
        long[] since = {0};
        build.accept(t);
        t.install(other.getX(), 0, 0, "minecraft:furnace");
        rig.feed(0, -1, key, amount);
        h.startSequence().thenWaitUntil(() -> rig.online(key)).thenExecute(() -> t.goesIn(rig.r.core, rig.w)).thenWaitUntil(() -> h.assertTrue(mark(rig, t.stored, t.corner().offset(in), inward, kind, IN) == null, "It does not come together"))
                .thenExecute(() -> {
                    rig.r.ok(mark(rig, t.stored, t.corner().offset(out), outward, kind, OUT));
                    rig.stock(key, 10 * amount);
                }).thenIdle(40).thenExecute(() -> since[0] = h.getTick()).thenExecuteFor(200, () -> {
                    // It may be back within the same tick.
                    h.assertTrue(rig.count(key) == 9 * amount && t.stored.idle(t.rooms) >= h.getTick() - since[0], "It goes round in circles, with " + rig.count(key) + " outside");
                    if (h.getTick() % 10 == 0) rig.r.ok(mark(rig, t.stored, t.corner().offset(other), Direction.DOWN, ITEMS, h.getTick() % 20 == 0 ? OUT : AUTO));
                }).thenExecute(() -> rig.r.ok(mark(rig, t.stored, t.corner().offset(in), inward, kind, AUTO))).thenIdle(20).thenExecute(() -> h.assertTrue(rig.count(key) == 10 * amount, "It stays in there, only " + rig.count(key) + " outside")).thenSucceed();
    }

    /** He clicks his way through what he does not want. So nothing goes in there or comes out until he has stopped for a second, and everybody else goes on. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void notWhileHeClicks(GameTestHelper h) {
        var rig = iron(h);
        var tiles = Stream.of(1, 2).map(any -> sideBySide(rig, "minecraft:furnace").get(0)).toList();
        var set = rig.w.machines.get(0);
        for (var tile : tiles) {
            in(h, rig.w, Direction.UP, tile.getBlockPos());
            out(h, rig.w, Direction.DOWN, tile.getBlockPos());
        }
        Runnable start = () -> {
            put(tiles, 0, ItemStack.EMPTY);
            put(tiles, 2, INGOT.toStack(8));
            clicks(rig, set);
        };
        Consumer<Boolean> goes = on -> {
            h.assertTrue(held(tiles, 0).equals(List.of(on ? 4 : 0, 4)) && held(tiles, 2).equals(List.of(on ? 0 : 8, 0)), "They hold " + held(tiles, 0) + " ore and " + held(tiles, 2) + " ingots");
            ((Container) tiles.get(0)).setItem(0, ItemStack.EMPTY);
            h.assertTrue(Routing.insertSupply(rig.r.core, rig.w, 0, RAW, 4, Actionable.SIMULATE) > 0 == on, "What is made for it goes " + (on ? "nowhere" : "in"));
            h.assertTrue(Caps.at(rig.r.storage, ForgeCapabilities.ITEM_HANDLER, set.pos.below(), Direction.UP).insertItem(0, INGOT.toStack(), true).isEmpty() == on, "What it throws out itself goes " + (on ? "nowhere" : "out"));
        };
        // The second time it all begins again.
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 1000)).thenIdle(21).thenExecute(start).thenIdle(19).thenExecute(() -> goes.accept(false))
                .thenExecute(start).thenIdle(19).thenExecute(() -> goes.accept(false)).thenIdle(8).thenExecute(() -> goes.accept(true)).thenSucceed();
    }
    /** Nor does it get any orders, neither one machine in there nor several together. But what has begun goes on, or it would only be in the way. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void noOrdersWhileHeClicks(GameTestHelper h) {
        var rig = iron(h);
        rig.w.supplies.get(0).key = null;
        AEItemKey raw = AEItemKey.of(Items.RAW_COPPER), copper = AEItemKey.of(Items.COPPER_INGOT);
        AEKey water = AEFluidKey.of(Fluids.WATER);
        rig.w.patterns.set(0, pattern(of(INGOT, 100), of(RAW, 100)));
        rig.w.patterns.set(1, pattern(of(copper, 1), of(raw, 1), of(water, 1000)));
        rig.r.core.network().patternsChanged();
        var furnace = (Container) sideBySide(rig, "minecraft:furnace", "mekanism:basic_fluid_tank").get(0);
        var set = rig.w.machines.get(0);
        both(rig, set.pos);
        in(h, rig.w, set.pos.east());
        Cpu irons = new Cpu(rig.r.core, INGOT, 1, 0, of(RAW, 100)), coppers = new Cpu(rig.r.core, copper, 1, 0, of(raw, 1), of(water, 1000));
        Runnable nobody = () -> h.assertTrue(!irons.push() && !coppers.push(), "It gets an order");
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> {
            h.assertTrue(irons.push() && furnace.getItem(0).getCount() == 64, "To begin with it gets " + furnace.getItem(0));
            clicks(rig, set);
            furnace.clearContent();
        }).thenIdle(5).thenExecute(() -> {
            h.assertTrue(furnace.getItem(0).getCount() == 36 && rig.w.pending().isEmpty(), "Of what has begun it gets " + furnace.getItem(0) + ", in line " + rig.w.pending());
            furnace.clearContent();
        }).thenExecute(nobody).thenIdle(14).thenExecute(nobody).thenIdle(1).thenExecute(() -> {
            h.assertTrue(coppers.push(), "Together they still get none");
            furnace.clearContent();
            h.assertTrue(irons.push(), "The furnace still gets none");
        }).thenSucceed();
    }
    /** As he does it himself, on a side that nothing depends on. */
    private static void clicks(AutoRig rig, Machine set) {
        int west = Marks.side(BlockPos.ZERO, Direction.WEST);
        rig.r.ok(CoreActions.execute(rig.r.owner, rig.r.core, "mark", rig.w.id, west, (set.marks.allows(west) & 2) == 0 ? OUT : AUTO, set.id.toString()));
    }

    /** Of what a mod that is gone has left there nothing stays written. So nothing else of its kind goes in there any more, rather than just anything. All the rest is as it was. */
    @GameTest(template = "empty")
    public static void aLiquidThatIsGone(GameTestHelper h) {
        AEKey water = AEFluidKey.of(Fluids.WATER), lava = AEFluidKey.of(Fluids.LAVA), hydrogen = MekanismKey.of(MekanismGases.HYDROGEN.getStack(1));
        // The first of them is gone. What may pass after that, and what is still written there.
        Map.of(List.of(RAW, water), Map.entry(127 - 1, List.of(water)), List.of(water, hydrogen), Map.entry(127 - 4, List.of(hydrogen)), List.of(hydrogen, water), Map.entry(127 - 16, List.of(water)), List.of(water, lava), Map.entry(127 - 4, List.of())).forEach((written, wanted) -> {
            var marks = new Marks();
            for (int kind = ITEMS; kind < POWER; kind++) marks.set(1, kind, BOTH);
            written.forEach(key -> marks.write(1, key));
            var saved = marks.saveOnly();
            for (var name : List.of("id", "gasName")) saved.getCompound(0).getCompound("Key").putString(name, "gone:juice");
            var after = new Marks();
            after.load(marks.save());
            after.load(saved);
            h.assertTrue(Map.entry(after.allows(1), after.only(1)).equals(wanted), "Of " + written + " there is " + after.only(1) + ", and " + after.allows(1) + " may pass");
        });
        h.succeed();
    }

    /** Whatever flows goes by the same rules. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void fluids(GameTestHelper h) {
        AEKey water = AEFluidKey.of(Fluids.WATER), lava = AEFluidKey.of(Fluids.LAVA);
        var rig = flowing(h, AEItems.FLUID_CELL_64K.stack(), water, lava);
        sideBySide(rig, "minecraft:enchanting_table", "minecraft:enchanting_table");
        var blocks = List.of(rig.w.machines.get(0).pos, rig.w.machines.get(0).pos.east());
        var tanks = blocks.stream().map(any -> new Tanks(n -> Tanks.OUT)).toList();
        for (int i = 0; i < 2; i++) tanks.get(i).connect(rig.r.storage, blocks.get(i));
        flows(rig, water, FLUIDS, blocks, blocks, () -> tanks.forEach(tank -> {
            tank.set(Tanks.IN, FluidStack.EMPTY);
            tank.set(Tanks.OUT, new FluidStack(Fluids.LAVA, 300));
        }), () -> Stream.of(Tanks.IN, Tanks.OUT).flatMap(tank -> tanks.stream().map(both -> both.amount(tank))).toList());
    }
    /** Lithium for two crystallizers, and sulfur dioxide out of two oxidizers. There is some room between them, as each has only one side for its product. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void chemicals(GameTestHelper h) {
        AEKey lithium = MekanismKey.of(MekanismGases.LITHIUM.getStack(1)), dioxide = MekanismKey.of(MekanismGases.SULFUR_DIOXIDE.getStack(1));
        var rig = flowing(h, AMItems.CHEMICAL_CELL_64K.get().getDefaultInstance(), lithium, dioxide);
        var tiles = sideBySide(rig, "mekanism:chemical_crystallizer", "minecraft:air", "mekanism:chemical_crystallizer", "minecraft:air", "mekanism:chemical_oxidizer", "minecraft:air", "mekanism:chemical_oxidizer")
                .stream().filter(TileEntityMekanism.class::isInstance).map(TileEntityMekanism.class::cast).toList();
        var blocks = tiles.stream().map(BlockEntity::getBlockPos).toList();
        var tanks = tiles.stream().map(tile -> tile.getGasTanks(null).get(0)).toList();
        flows(rig, lithium, CHEMICALS, blocks.subList(0, 2), blocks.subList(2, 4), () -> {
            for (int i = 0; i < 4; i++) tanks.get(i).setStack(i < 2 ? GasStack.EMPTY : MekanismGases.SULFUR_DIOXIDE.getStack(300));
        }, () -> tanks.stream().map(tank -> (int) tank.getStored()).toList());
    }

    private static AutoRig flowing(GameTestHelper h, ItemStack cell, AEKey in, AEKey out) {
        var rig = new AutoRig(h, cell);
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(out, 1), of(in, 1)));
        rig.r.core.network().patternsChanged();
        rig.feed(0, -1, in, 500);
        return rig;
    }
    /** Two blocks to fill up, and two with 300 of a product: with both of each named, only the second one, only the first one, and both again. */
    private static void flows(AutoRig rig, AEKey what, int kind, List<BlockPos> in, List<BlockPos> out, Runnable start, Supplier<List<Integer>> held) {
        var set = rig.w.machines.get(0);
        var named = List.of(List.of(0, 1), List.of(1), List.of(0), List.of(0, 1));
        var wanted = List.of(List.of(500, 500, 0, 0), List.of(0, 500, 300, 0), List.of(500, 0, 0, 300), List.of(500, 500, 0, 0));
        var turns = rig.h.startSequence().thenWaitUntil(() -> rig.online(what)).thenExecute(() -> rig.stock(what, 10_000));
        for (int i = 0; i < 4; i++) {
            int turn = i;
            turns.thenExecute(() -> {
                rig.r.ok(reset(rig, set, kind));
                for (int one : named.get(turn)) {
                    name(rig, set, in.get(one), kind, IN);
                    name(rig, set, out.get(one), kind, OUT);
                }
                start.run();
            }).thenIdle(3).thenExecute(() -> rig.h.assertTrue(held.get().equals(wanted.get(turn)), "In turn " + turn + " they hold " + held.get()));
        }
        turns.thenSucceed();
    }
    /** Two sides, if the same goods could go in and come out by either. */
    private static void name(AutoRig rig, Machine set, BlockPos block, int kind, int way) {
        var ports = ports(rig, set, block, way << kind * 2);
        rig.r.ok(mark(rig, set, block, way == IN ? ports.get(0) : ports.get(ports.size() - 1), kind, way));
    }
    private static void close(AutoRig rig, Machine set, BlockPos block, int kind) { for (var side : ports(rig, set, block, Workshop.faceMask(kind))) rig.r.ok(mark(rig, set, block, side, kind, NEVER)); }
    private static List<Direction> ports(AutoRig rig, Machine set, BlockPos block, int ways) {
        return set.openings(rig.r.storage).stream().filter(o -> o.pos.equals(block) && (o.offers & ways) != 0).map(o -> o.side).toList();
    }

    /** All get some, unless the player keeps it from one of them. There is nothing else to say about it. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void power(GameTestHelper h) {
        var rig = new AutoRig(h);
        var batteries = sideBySide(rig, "mekanism:energized_smelter", "mekanism:energized_smelter").stream().map(tile -> ((TileEntityMekanism) tile).getEnergyContainers(null).get(0)).toList();
        var set = rig.w.machines.get(0);
        BlockPos first = set.pos, second = first.east();
        out(h, rig.w, first);
        h.onEachTick(rig::power);
        Consumer<List<Boolean>> charged = wanted -> {
            var now = batteries.stream().map(battery -> !battery.getEnergy().isZero()).toList();
            h.assertTrue(now.equals(wanted), "Charged: " + now + ", not " + wanted);
            batteries.forEach(battery -> battery.setEnergy(FloatingLong.ZERO));
        };
        h.startSequence().thenIdle(3).thenExecute(() -> charged.accept(List.of(true, true))).thenExecute(() -> close(rig, set, first, POWER)).thenIdle(3).thenExecute(() -> charged.accept(List.of(false, true)))
                .thenExecute(() -> rig.r.ok(reset(rig, set, POWER))).thenIdle(3).thenExecute(() -> charged.accept(List.of(true, true)))
                .thenExecute(() -> {
                    for (int mark : new int[] {IN, OUT, BOTH}) h.assertTrue(message("invalid").equals(mark(rig, set, second, Direction.UP, POWER, mark)), "Power was named: " + mark);
                }).thenIdle(3).thenExecute(() -> charged.accept(List.of(true, true))).thenSucceed();
    }

    /** The blocks that were named are gone. If anybody else got the ore now it might spoil it, so nobody does. But the player sees why, and can take it back. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void whatWasNamedIsGone(GameTestHelper h) {
        var rig = iron(h);
        var tiles = sideBySide(rig, "minecraft:furnace", "minecraft:furnace", "minecraft:furnace");
        var set = rig.w.machines.get(0);
        BlockPos second = set.pos.east(), third = second.east();
        out(h, rig.w, Direction.DOWN, set.pos);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (var block : List.of(second, third)) {
                rig.r.ok(mark(rig, set, block, Direction.UP, ITEMS, IN));
                rig.r.storage.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
            }
            rig.stock(RAW, 1000);
        }).thenIdle(125).thenExecute(() -> { // It takes five seconds to notice, and another one to show.
            fed(h, tiles.subList(0, 1), "With both of them gone", 0);
            for (int place : new int[] {1, 2}) {
                var gone = port(page(rig.r, 0), place);
                h.assertTrue(gone != null && gone.getIntArray("marks")[Direction.UP.ordinal()] == IN && Arrays.equals(gone.getIntArray("offers"), new int[6]) && Arrays.equals(gone.getIntArray("passes"), new int[6]), "The page shows " + gone);
            }
            h.assertTrue(message("invalid").equals(mark(rig, set, second, Direction.UP, ITEMS, BOTH)), "Named a stone");
            rig.r.ok(mark(rig, set, second, Direction.UP, ITEMS, AUTO));
            h.assertTrue(port(page(rig.r, 0), 1) == null && port(page(rig.r, 0), 2) != null, "Still shows " + page(rig.r, 0));
        }).thenIdle(3).thenExecute(() -> fed(h, tiles.subList(0, 1), "With one of them gone", 0)).thenExecute(() -> {
            rig.r.ok(reset(rig, set, ITEMS));
            h.assertTrue(port(page(rig.r, 0), 2) == null && set.marks.isEmpty(), "Still shows " + page(rig.r, 0));
            both(rig, set.pos);
        }).thenIdle(3).thenExecute(() -> fed(h, tiles.subList(0, 1), "Named itself", 4)).thenSucceed();
    }

    /** What was said about a set is not for whatever stands in its place later. That may be another set from the same spot, or this one with another block in it. */
    @GameTest(template = "empty")
    public static void theNextOneInItsPlace(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var sets = Stream.generate(() -> new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), r.owner)).limit(2).toList();
        // One was picked by the block in the middle and has the last one named. With the other one it is the first block for both.
        for (var t : sets) {
            for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
            t.goesIn(r.core, rig.w, t.at(t == sets.get(0) ? 1 : 0, 0, 0));
            r.ok(reset(rig, t.stored, ITEMS)); // The second one has begun like the first.
            r.ok(mark(rig, t.stored, t.at(t == sets.get(0) ? 2 : 0, 0, 0), Direction.UP, ITEMS, IN));
        }
        r.room.known.clear(); // Only what is known about the place matters here. For the rest see ShapeTests.
        var last = sets.get(sets.size() - 1);
        int[] said = last.stored.marks.save();
        for (var t : sets) {
            r.ok(AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
            t.stored = null;
            if (t != last) for (int x = 0; x < 3; x++) r.level.removeBlock(t.at(x, 0, 0), false);
        }
        last.goesIn(r.core, rig.w);
        h.assertTrue(Arrays.equals(last.stored.marks.save(), said), "It also has what was said about the other one: " + Arrays.toString(last.stored.marks.save()));

        last.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, last.stored, r.owner));
        last.set(0, 0, 0, Blocks.BARREL.defaultBlockState());
        last.goesIn(r.core, rig.w, last.at(1, 0, 0));
        h.assertTrue(last.stored.marks.isEmpty(), "Nothing goes into a barrel, but it is named for that: " + Arrays.toString(last.stored.marks.save()));
        h.succeed();
    }

    /** A set that was out for repairs goes on as before, also after a restart, in a larger box and in another workshop. Only what has become of one of its machines is another matter. */
    @GameTest(template = "empty")
    public static void backFromRepairs(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), r.owner);
        for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.goesIn(r.core, rig.w, t.at(1, 0, 0));
        var ore = AEItemKey.of(Items.RAW_IRON);
        r.ok(only(rig, t.stored, t.at(0, 0, 0), Direction.UP, ore));
        r.ok(mark(rig, t.stored, t.at(0, 0, 0), Direction.DOWN, ITEMS, OUT));
        r.ok(mark(rig, t.stored, t.at(2, 0, 0), Direction.EAST, ITEMS, NEVER));
        int[] said = t.stored.marks.save();
        t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
        var known = r.room.away;
        var saved = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag())).byId(r.room.id).away;
        h.assertTrue(known.size() == 1 && saved.keySet().equals(known.keySet()) && Arrays.equals(first(saved).sides(), first(known).sides())
                && first(saved).only().size() == 1 && first(saved).only().equals(first(known).only()), "Forgotten by the next start: " + saved);
        r.room.known.clear();
        t.goesIn(r.core, rig.w, t.at(1, 0, 0));
        h.assertTrue(Arrays.equals(t.stored.marks.save(), said) && known.isEmpty(), "Forgot some of it: " + Arrays.toString(t.stored.marks.save()));
        h.assertTrue(t.stored.marks.only(Marks.side(BlockPos.ZERO, Direction.UP)).equals(List.of(ore)), "Forgot what goes in there");

        BlockPos next = t.origin.offset(1, 2, 0);
        t.leaves(rig.w, () -> AreaMover.place(r.core, rig.w, t.stored, r.owner, next));
        r.level.setBlockAndUpdate(next.east(2), Blocks.STONE.defaultBlockState());
        var other = new Workshop("Other");
        r.room.workshops.add(other);
        r.room.workshops.remove(rig.w); // One that was only opened for this set is gone as soon as the screen is closed.
        r.ok(AreaMover.store(r.core, other, new Selection(r.level.dimension(), BoundingBox.fromCorners(next.offset(-1, -1, 0), next.offset(2, 0, 0)), next), r.owner));
        var set = other.machines.get(0);
        var wanted = new Marks();
        wanted.set(Marks.side(new BlockPos(1, 1, 0), Direction.UP), ITEMS, IN);
        wanted.set(Marks.side(new BlockPos(1, 1, 0), Direction.DOWN), ITEMS, OUT);
        h.assertTrue(Arrays.equals(set.marks.save(), wanted.save()) && set.marks.names(1) && known.isEmpty(), "In a larger box it is " + Arrays.toString(set.marks.save()) + ", not " + Arrays.toString(wanted.save()));
        h.assertTrue(set.marks.only(Marks.side(new BlockPos(1, 1, 0), Direction.UP)).equals(List.of(ore)), "Forgot what goes in there in a larger box");
        h.succeed();
    }
    private static Marks.Left first(Map<?, Marks.Left> left) { return left.values().iterator().next(); }

    /** Nor does it matter if it comes back without the block that it was picked by, or in two parts. Each of them has what was said about its own blocks, and after that nobody is said to be out there. */
    @GameTest(template = "empty")
    public static void backInTwoParts(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), r.owner);
        for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.goesIn(r.core, rig.w);
        var ore = AEItemKey.of(Items.RAW_IRON);
        r.ok(only(rig, t.stored, t.at(0, 0, 0), Direction.UP, ore));
        r.ok(mark(rig, t.stored, t.at(2, 0, 0), Direction.UP, ITEMS, NEVER));
        t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
        var wanted = new Marks();
        for (int x = 1; x >= 0; x--) { // The last two, and then the first one.
            BlockPos from = t.origin.east(x);
            r.ok(AreaMover.store(r.core, rig.w, new Selection(r.level.dimension(), BoundingBox.fromCorners(from, from.east(x)), from), r.owner));
            wanted.reset(ITEMS);
            wanted.set(Marks.side(new BlockPos(x, 0, 0), Direction.UP), ITEMS, x == 1 ? NEVER : IN);
            int[] now = rig.w.machines.get(rig.w.machines.size() - 1).marks.save();
            h.assertTrue(rig.w.machines.get(rig.w.machines.size() - 1).marks.only(Marks.side(BlockPos.ZERO, Direction.UP)).equals(x == 1 ? List.of() : List.of(ore)), "Not what was written on this part");
            h.assertTrue(Arrays.equals(now, wanted.save()), (x == 1 ? "The last two have " : "The first one has ") + Arrays.toString(now) + ", not " + Arrays.toString(wanted.save()));
            h.assertTrue(r.room.away.size() == x, r.room.away.size() + " are still said to be out there");
        }
        h.succeed();
    }

    /** Taken in one by one, its machines are no set any more. For the next one it does not matter that it is in the same place. */
    @GameTest(template = "empty")
    public static void backOneByOne(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), r.owner);
        Runnable build = () -> { for (int x = 0; x < 2; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState()); };
        build.run();
        t.goesIn(r.core, rig.w);
        r.ok(mark(rig, t.stored, t.at(1, 0, 0), Direction.UP, ITEMS, IN));
        t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
        r.ok(AreaMover.storeEach(r.core, rig.w, new Selection(r.level.dimension(), t.box(), t.origin), r.owner));
        h.assertTrue(rig.w.machines.size() == 2, rig.w.machines.size() + " came in");
        r.room.known.clear();
        build.run();
        t.goesIn(r.core, rig.w);
        h.assertTrue(t.stored.marks.isEmpty() && r.room.away.isEmpty(), "Nobody has said anything about this one, but it has " + Arrays.toString(t.stored.marks.save()));
        h.succeed();
    }

    /**
     * Every second block in the largest box there is, so that all of them have six sides. A client takes no more than two megabytes at once. A third of
     * them are machines, at the top where we look last, and none of these may be left out because of the cables. And as much as possible is written on them.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aHugeSetFitsOnThePage(GameTestHelper h) {
        var rig = new AutoRig(h);
        var size = new Vec3i(Area.MAX_EDGE, Area.MAX_EDGE, Area.MAX_EDGE);
        var at = rig.ground(size);
        BlockPos main = new BlockPos(8, 14, 8);
        var pipe = AutoRig.block("mekanism:basic_universal_cable").defaultBlockState();
        for (int x = 0; x < size.getX(); x++) for (int y = 0; y < size.getY(); y++) for (int z = (x + y) % 2; z < size.getZ(); z += 2) rig.put(at, x, y, z, y < 12 ? pipe : Blocks.FURNACE.defaultBlockState());
        var set = rig.install(at, size, main);
        for (var o : set.openings(rig.r.storage)) for (int i = 0; i < Marks.MOST && o.side == Direction.UP && (o.offers & 1) != 0; i++) set.marks.write(o.spot, AEItemKey.of(BuiltInRegistries.ITEM.byId(i + 1)));
        var page = page(rig.r, 0);
        for (String list : List.of("ports", "boosts")) {
            var all = page.getList(list, Tag.TAG_COMPOUND);
            long furnaces = all.stream().filter(one -> Area.spot(((CompoundTag) one).getInt("at")).getY() >= 12).count();
            h.assertTrue(all.size() == 1024 && furnaces == 6 * 18 * 9, "Of " + all.size() + " " + list + " " + furnaces + " are at furnaces");
        }
        h.assertTrue(page.getList("ports", Tag.TAG_COMPOUND).getCompound(0).getInt("at") == Area.place(main), "Another one comes first");
        BlockPos.betweenClosedStream(set.box()).filter(pos -> rig.r.storage.getBlockState(pos).is(Blocks.FURNACE)).forEach(pos -> (pos.equals(set.at) ? set : set.boost(pos)).surges = 1);
        set.tidy();
        var machine = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.PATTERNS, rig.r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0);
        h.assertTrue(machine.getList("boosts", Tag.TAG_COMPOUND).size() == 48 && machine.getInt("surges") == 6 * 18 * 9, "Names " + machine.getList("boosts", Tag.TAG_COMPOUND).size() + " of " + machine.getInt("surges"));
        var packet = new FriendlyByteBuf(Unpooled.buffer());
        packet.writeNbt(page);
        h.assertTrue(page.equals(packet.readNbt()), "Something else arrives");
        rig.w.machines.clear();
        h.succeed();
    }
}
