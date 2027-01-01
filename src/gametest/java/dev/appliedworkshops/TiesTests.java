package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import aztech.modern_industrialization.pipes.fluid.FluidNetworkNode;
import aztech.modern_industrialization.pipes.impl.PipeBlockEntity;
import dev.appliedworkshops.Lines.Conduits;
import dev.appliedworkshops.Lines.Industrial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** What pipes and drawers have outside of their own blocks: all of it has to come along, and none of it may stay behind. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class TiesTests {
    private static final List<String> KINDS = List.of("item", "fluid", "energy");

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduits(GameTestHelper h) { lines(h, Conduits::new); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsCutItems(GameTestHelper h) { cut(h, Conduits::new, "item", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsUnpluggedItems(GameTestHelper h) { cut(h, Conduits::new, "item", 0); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsCutFluids(GameTestHelper h) { cut(h, Conduits::new, "fluid", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsUnpluggedFluids(GameTestHelper h) { cut(h, Conduits::new, "fluid", 0); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsCutEnergy(GameTestHelper h) { cut(h, Conduits::new, "energy", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void conduitsUnpluggedEnergy(GameTestHelper h) { cut(h, Conduits::new, "energy", 0); }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipes(GameTestHelper h) { lines(h, Industrial::new); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesCutItems(GameTestHelper h) { cut(h, Industrial::new, "item", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesUnpluggedItems(GameTestHelper h) { cut(h, Industrial::new, "item", 0); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesCutFluids(GameTestHelper h) { cut(h, Industrial::new, "fluid", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesUnpluggedFluids(GameTestHelper h) { cut(h, Industrial::new, "fluid", 0); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesCutEnergy(GameTestHelper h) { cut(h, Industrial::new, "energy", 1); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void industrialPipesUnpluggedEnergy(GameTestHelper h) { cut(h, Industrial::new, "energy", 0); }

    /** Three lines with a pipe of one kind each, and above them one with all three in the same cells. */
    private static void lines(GameTestHelper h, Function<Stay, Lines> mod) {
        var t = new Stay(h, new Vec3i(7, 3, 3));
        var pipes = mod.apply(t);
        t.floor();
        Direction[] sides = {Direction.WEST, Direction.NORTH, Direction.SOUTH};
        BlockPos[][] ends = new BlockPos[6][];
        for (int i = 0; i < 3; i++) {
            ends[i] = new BlockPos[] {new BlockPos(0, 0, i), new BlockPos(6, 0, i)};
            var mixed = new BlockPos(1, 2, 1);
            ends[i + 3] = new BlockPos[] {mixed.relative(sides[i]), i == 0 ? new BlockPos(6, 2, 1) : mixed.relative(sides[i]).east(4)};
        }
        for (int i = 0; i < 6; i++) {
            pipes.store(ends[i][0], i < 3 ? Direction.EAST : sides[i % 3].getOpposite(), KINDS.get(i % 3));
            pipes.store(ends[i][1], i < 3 ? Direction.EAST : Direction.UP, KINDS.get(i % 3));
        }
        for (int x = 1; x < 6; x++) {
            for (int i = 0; i < 3; i++) {
                pipes.lay(new BlockPos(x, 0, i), KINDS.get(i));
                pipes.lay(new BlockPos(x, 2, 1), KINDS.get(i));
            }
        }
        for (int i = 0; i < 6; i++) {
            pipes.end(i < 3 ? new BlockPos(1, 0, i) : new BlockPos(1, 2, 1), i < 3 ? Direction.WEST : sides[i % 3], KINDS.get(i % 3), true, 0);
            pipes.end(i < 3 ? new BlockPos(5, 0, i) : new BlockPos(5, 2, 1), i <= 3 ? Direction.EAST : sides[i % 3], KINDS.get(i % 3), false, 0);
        }
        long[] given = new long[3];
        h.onEachTick(() -> {
            for (int i = 0; i < 3; i++) {
                String what = KINDS.get(i);
                long have = pipes.sum(what);
                for (int line = i; line < 6; line += 3) have += pipes.amount(ends[line][0], what) + pipes.amount(ends[line][1], what);
                h.assertTrue(have == given[i], "Holds " + have + " " + what + " instead of " + given[i]);
                for (int line = i; line < 6; line += 3) given[i] += pipes.add(ends[line][0], what);
            }
        });
        long[] before = new long[6];
        Runnable more = () -> {
            for (int i = 0; i < 6; i++) h.assertTrue(pipes.amount(ends[i][1], KINDS.get(i % 3)) > before[i], "Line " + i + " stands still at " + before[i]);
        };
        Runnable now = () -> Arrays.setAll(before, i -> pipes.amount(ends[i][1], KINDS.get(i % 3)));
        h.startSequence().thenWaitUntil(more).thenExecute(() -> {
            now.run();
            t.goesIn(3);
        }).thenWaitUntil(more).thenExecute(() -> {
            now.run();
            t.comesBack();
        }).thenWaitUntil(more).thenSucceed();
    }

    /**
     * A line from outside through the box to the other side, with so many pipes of it outside at both ends, and a branch from one store to another in the box. Inside,
     * only that branch goes on, and what is left outside must not find a way through where nothing is any more. After the
     * set came home, all of it works again without anyone lending a hand.
     */
    private static void cut(GameTestHelper h, Function<Stay, Lines> mod, String what, int out) {
        var t = new Stay(h, new Vec3i(4, 2, 1));
        var pipes = mod.apply(t);
        t.floor();
        BlockPos left = new BlockPos(-out, 0, 0), right = new BlockPos(3 + out, 0, 0);
        BlockPos from = left.west(), to = right.east(), in = new BlockPos(1, 1, 0), on = new BlockPos(2, 1, 0);
        pipes.store(from, Direction.EAST, what);
        pipes.store(to, Direction.EAST, what);
        pipes.store(in, Direction.DOWN, what);
        pipes.store(on, Direction.UP, what);
        for (int x = -out; x <= 3 + out; x++) pipes.lay(new BlockPos(x, 0, 0), what);
        pipes.end(left, Direction.WEST, what, true, 0);
        pipes.end(right, Direction.EAST, what, false, 10); // Gets everything as long as it can be reached.
        pipes.end(new BlockPos(1, 0, 0), Direction.UP, what, true, 0);
        pipes.end(new BlockPos(2, 0, 0), Direction.UP, what, false, 0);
        long[] given = {0, 0, 0};
        h.onEachTick(() -> {
            long have = pipes.sum(what) + out * (pipes.inside(left, what) + pipes.inside(right, what));
            for (BlockPos store : List.of(from, to, in, on)) have += pipes.amount(store, what);
            h.assertTrue(have == given[0], "Holds " + have + " instead of " + given[0]);
            long beyond = pipes.amount(to, what) + out * pipes.inside(right, what);
            given[2] = t.stored == null ? 0 : given[2] + 1;
            if (given[2] < 3) given[1] = beyond; // Conduits only notice at the end of the tick what is no longer connected.
            else h.assertTrue(beyond == given[1], "Went through thin air: " + beyond + " after " + given[1]);
            given[0] += pipes.add(from, what) + pipes.add(in, what);
        });
        long[] before = {0};
        Runnable through = () -> h.assertTrue(pipes.amount(to, what) > before[0] + 200, "Stands still at " + pipes.amount(to, what) + " after " + before[0]);
        BlockPos corner = t.origin.west(out);
        Vec3i all = new Vec3i(4 + 2 * out, 1, 1);
        var first = new Blueprint[1];
        h.startSequence().thenWaitUntil(through).thenExecute(() -> {
            first[0] = Blueprint.capture(t.home, corner, all);
            before[0] = pipes.amount(on, what);
            t.r.ok(AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
            t.stored = t.r.shop.machines.getLast();
            t.gone(t.home, t.origin);
            for (int x = 0; x < 4; x++) h.assertTrue(!pipes.ghost(t.home, t.origin.offset(x, 0, 0), what), "A ghost at " + x);
        }).thenIdle(100).thenExecute(() -> {
            h.assertTrue(pipes.amount(on, what) > before[0] + (what.equals("item") ? 10 : 50), "Stands still inside at " + pipes.amount(on, what) + " after " + before[0]);
            before[0] = given[1];
            BlockPos plot = t.stored.pos;
            t.r.ok(AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner));
            t.left();
            for (int x = 0; x < 4; x++) h.assertTrue(!pipes.ghost(t.rooms, plot.offset(x, 0, 0), what), "A ghost inside at " + x);
            t.dry(t.home, t.origin);
        }).thenWaitUntil(through).thenIdle(20).thenExecute(() -> {
            var last = Blueprint.capture(t.home, corner, all);
            // What flows through right now, and whose turn it is to get something.
            for (var set : List.of(first[0], last)) set.tiles.values().forEach(tag -> {
                tag.remove("NodeData");
                for (String key : List.of("inactiveTicks", "amount_ftl", "eu")) tag.getCompound("pipe_data_0").remove(key);
            });
            t.same(first[0], last, "In the end");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void conduitsCutByHand(GameTestHelper h) { cutByHand(h, Conduits::new); }
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void industrialPipesCutByHand(GameTestHelper h) { cutByHand(h, Industrial::new); }

    /** All kinds of pipes in two cells at the edge of the box. The player has used his wrench on all sides of the second one. */
    private static void cutByHand(GameTestHelper h, Function<Stay, Lines> mod) {
        var t = new Stay(h, new Vec3i(1, 1, 3));
        var pipes = mod.apply(t);
        edge(t, pipes);
        var before = new ArrayList<String>();
        h.startSequence().thenIdle(20).thenExecute(() -> {
            before.addAll(ties(pipes));
            for (String what : KINDS) h.assertTrue(before.contains(what + " at 0, 0 east") && !before.contains(what + " at 0, 2 east"), "Not cut: " + before);
            h.assertTrue(before.contains("energy at 0, 0 west") && !before.contains("energy at 0, 2 west"), "Not cut: " + before);
            store(t);
        }).thenIdle(20).thenExecute(() -> {
            t.r.ok(AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner));
            t.left();
        }).thenIdle(20).thenExecute(() -> {
            var after = ties(pipes);
            h.assertTrue(after.equals(before), "Not as the player left it: " + after + " instead of " + before);
        }).thenSucceed();
    }

    /** Next to other pipes, these behave like some that have just been laid there: what was cut at home does not matter here. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void industrialPipesAtANewPlace(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(1, 1, 3));
        var pipes = new Industrial(t);
        edge(t, pipes);
        pipes.battery(new BlockPos(3, 0, 2), Direction.WEST);
        h.startSequence().thenIdle(20).thenExecute(() -> store(t)).thenIdle(20).thenExecute(() -> {
            t.r.ok(AreaMover.place(t.r.core, t.r.shop, t.stored, t.r.owner, t.origin.east(2)));
            t.left();
        }).thenIdle(20).thenExecute(() -> {
            for (int z = 0; z < 3; z += 2) for (String what : KINDS) h.assertTrue(pipes.tied(new BlockPos(2, 0, z), Direction.WEST, what), "Does not join the " + what + " next to it at " + z);
            h.assertTrue(pipes.tied(new BlockPos(2, 0, 2), Direction.EAST, "energy"), "Does not find the battery");
        }).thenSucceed();
    }

    /** In the box one cell at each end, outside a battery to the west and more pipes to the east. At the second one, nothing is connected any more. */
    private static void edge(Stay t, Lines pipes) {
        t.floor();
        t.set(0, 0, 1, RealSite.STONE);
        for (int z = 0; z < 3; z += 2) {
            pipes.battery(new BlockPos(-1, 0, z), Direction.EAST);
            for (int x = 0; x < 2; x++) for (String what : KINDS) pipes.lay(new BlockPos(x, 0, z), what);
        }
        for (String what : KINDS) for (Direction side : List.of(Direction.EAST, Direction.WEST)) {
            if (pipes.tied(new BlockPos(0, 0, 2), side, what)) pipes.cut(new BlockPos(0, 0, 2), side, what);
        }
    }

    /** Not like Stay.goesIn: in the rooms, pipes cannot be the same as at home. */
    private static void store(Stay t) {
        t.r.ok(AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
        t.stored = t.r.shop.machines.getLast();
    }

    private static List<String> ties(Lines pipes) {
        var ties = new ArrayList<String>();
        for (int x = 0; x < 2; x++) for (int z = 0; z < 3; z += 2) for (String what : KINDS) for (Direction side : Direction.values()) {
            if (pipes.tied(new BlockPos(x, 0, z), side, what)) ties.add(what + " at " + x + ", " + z + " " + side);
        }
        return ties;
    }

    /** Two lines of the same colour side by side, cut apart by hand and full of different fluids that have nowhere to go. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void industrialPipesFull(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(4, 2, 1));
        var pipes = new Industrial(t);
        t.floor();
        for (int y = 0; y < 2; y++) {
            var tank = new BlockPos(0, y, 0);
            pipes.store(tank, Direction.UP, "fluid");
            pipes.fluid(tank).fill(new FluidStack(y == 0 ? Fluids.WATER : Fluids.LAVA, 5000), FluidAction.EXECUTE);
            for (int x = 1; x < 4; x++) {
                pipes.lay(tank.east(x), "fluid");
                if (y > 0) pipes.tile(tank.east(x), PipeBlockEntity.class).removeConnection(Industrial.type("fluid"), Direction.DOWN);
            }
            pipes.end(tank.east(), Direction.WEST, "fluid", true, 0);
        }
        Runnable full = () -> {
            for (int y = 0; y < 2; y++) {
                var line = ((FluidNetworkNode) pipes.tile(new BlockPos(3, y, 0), PipeBlockEntity.class).getNodes().first()).collectNetworkInfo();
                h.assertTrue(line.stored() == 3000 && line.capacity() == 3000 && line.fluid().getFluid() == (y == 0 ? Fluids.WATER : Fluids.LAVA)
                        && pipes.amount(new BlockPos(0, y, 0), "fluid") == 2000, "Line " + y + " holds " + line);
            }
        };
        h.startSequence().thenWaitUntil(full).thenExecute(() -> t.goesIn(1)).thenIdle(40).thenExecute(full).thenExecute(() -> {
            pipes.haunt(new BlockPos(2, 0, 0), "fluid");
            t.comesBack();
        }).thenIdle(40).thenExecute(full).thenSucceed();
    }

    /** What else can be in the same blocks: it only has to come along unharmed. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void otherLines(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(4, 1, 2));
        var conduits = new Conduits(t);
        t.floor();
        for (int x = 0; x < 4; x++) {
            for (String what : List.of("redstone", "me", "chemical", "heat")) conduits.lay(new BlockPos(x, 0, 0), what);
            new Industrial(t).click(t.at(x, 0, 1), Direction.UP, "me_wire");
        }
        var first = new Blueprint[1];
        h.startSequence().thenIdle(20).thenExecute(() -> {
            first[0] = Blueprint.capture(t.home, t.origin, t.size);
            t.r.ok(AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
            t.stored = t.r.shop.machines.getLast();
        }).thenIdle(20).thenExecute(() -> {
            t.same(first[0], Blueprint.capture(t.rooms, t.stored.pos, t.size), "Inside");
            t.r.ok(AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner));
            t.left();
        }).thenIdle(20).thenExecute(() -> t.same(first[0], Blueprint.capture(t.home, t.origin, t.size), "In the end")).thenSucceed();
    }

    /** A controller with an upgrade, drawers with and without a frame, and a hopper that feeds them through the controller. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void drawers(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(4, 2, 2));
        t.floor();
        drawer(t, 0, 0, 0, "storage_controller");
        t.set(0, 1, 0, Blocks.HOPPER.defaultBlockState());
        int[][] at = {{1, 0, 0}, {2, 0, 0}, {3, 0, 0}, {1, 1, 0}, {2, 1, 0}, {1, 0, 1}};
        String[] ids = {"oak_1", "spruce_2", "framed_1", "framed_4", "compacting_drawer", "controller_extension"};
        for (int i = 0; i < 6; i++) drawer(t, at[i][0], at[i][1], at[i][2], ids[i]);
        for (int i = 0; i < 5; i++) insert(t, at[i], i == 0 ? Items.COBBLESTONE : Items.IRON_INGOT, 40);
        for (int[] pos : new int[][] {{0, 0, 0}, at[0], at[5]}) upgrade(t, pos);
        link(t, new int[][] {{0, 0, 0}}, at);
        ToIntFunction<int[]> cobble = pos -> t.count(pos[0], pos[1], pos[2], Items.COBBLESTONE);
        int[] given = {40}, before = {0}, controller = {0, 0, 0};
        h.onEachTick(() -> {
            h.assertTrue(cobble.applyAsInt(at[0]) + cobble.applyAsInt(new int[] {0, 1, 0}) == given[0], "Holds " + cobble.applyAsInt(at[0]) + " of " + given[0]);
            given[0] += 1 - t.cap(Capabilities.ItemHandler.BLOCK, 0, 1, 0, Direction.UP).insertItem(0, new ItemStack(Items.COBBLESTONE), false).getCount();
        });
        Runnable more = () -> {
            h.assertTrue(cobble.applyAsInt(at[0]) > before[0], "Nothing gets into the drawer after " + before[0]);
            var seen = List.of(cobble.applyAsInt(controller), cobble.applyAsInt(at[5]), t.count(0, 0, 0, Items.IRON_INGOT));
            h.assertTrue(seen.equals(List.of(cobble.applyAsInt(at[0]), cobble.applyAsInt(at[0]), 160)), "The controller sees something else: " + seen);
        };
        h.startSequence().thenWaitUntil(more).thenExecute(() -> {
            before[0] = cobble.applyAsInt(at[0]);
            t.goesIn(1);
        }).thenIdle(20).thenWaitUntil(more).thenExecute(() -> {
            before[0] = cobble.applyAsInt(at[0]);
            t.comesBack();
        }).thenIdle(20).thenWaitUntil(more).thenSucceed();
    }

    /**
     * Drawers whose controller stays outside. It must not go on handing out what has left, and finds them again at home.
     * The other way round, a controller would forget its drawers, so that is refused.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void drawersCut(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 1, 1));
        t.floor();
        drawer(t, -1, 0, 0, "storage_controller");
        int[][] at = {{0, 0, 0}, {1, 0, 0}, {2, 0, 0}, {-2, 1, 0}}; // Each at its own distance, by which the controller sorts them.
        String[] ids = {"oak_1", "framed_2", "controller_extension", "birch_1"};
        for (int i = 0; i < 4; i++) drawer(t, at[i][0], at[i][1], at[i][2], ids[i]);
        for (int i : new int[] {0, 1, 3}) insert(t, at[i], Items.COBBLESTONE, 40);
        link(t, new int[][] {{-1, 0, 0}}, at);
        var outside = t.origin.west();
        var there = new ChunkPos(outside);
        t.rooms.setChunkForced(there.x, there.z, true); // In a room, that same place may well be in use.
        t.rooms.getChunk(there.x, there.z);
        IntSupplier seen = () -> {
            var items = t.home.getCapability(Capabilities.ItemHandler.BLOCK, outside, Direction.UP);
            return IntStream.range(0, items.getSlots()).map(slot -> items.getStackInSlot(slot).getCount()).sum();
        };
        h.onEachTick(() -> h.assertTrue(t.stored == null || seen.getAsInt() == 40, "The controller still hands out " + seen.getAsInt()));
        var first = new Blueprint[1];
        h.startSequence().thenIdle(20).thenExecute(() -> {
            h.assertTrue(seen.getAsInt() == 120 && t.count(2, 0, 0, Items.COBBLESTONE) == 120, "Not linked: " + seen.getAsInt());
            first[0] = Blueprint.capture(t.home, t.origin.west(2), new Vec3i(5, 2, 1));
            var whole = new Selection(t.home.dimension(), BoundingBox.fromCorners(outside, t.origin.east(2)), outside);
            t.expect("drawers_left", AreaMover.store(t.r.core, t.r.shop, whole, t.r.owner));
            t.goesIn(1);
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(t.count(0, 0, 0, Items.COBBLESTONE) == 40 && t.count(1, 0, 0, Items.COBBLESTONE) == 40, "Lost something inside");
            t.comesBack();
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(seen.getAsInt() == 120 && t.count(2, 0, 0, Items.COBBLESTONE) == 120, "Did not find each other: " + seen.getAsInt());
            t.same(first[0], Blueprint.capture(t.home, t.origin.west(2), new Vec3i(5, 2, 1)), "In the end");
            t.rooms.setChunkForced(there.x, there.z, false);
        }).thenSucceed();
    }

    /** Every block of that mod with something in it, side by side. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void drawerKinds(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(7, 7, 1));
        t.floor();
        var ids = BuiltInRegistries.BLOCK.keySet().stream().filter(id -> id.toString().startsWith(FS)).map(ResourceLocation::getPath).sorted().toList();
        h.assertTrue(ids.size() == 49, "Other blocks than expected: " + ids);
        int[] filled = {0};
        for (int i = 0; i < 49; i++) {
            drawer(t, i % 7, i / 7, 0, ids.get(i));
            var items = t.home.getCapability(Capabilities.ItemHandler.BLOCK, t.at(i % 7, i / 7, 0), Direction.UP);
            var fluids = t.home.getCapability(Capabilities.FluidHandler.BLOCK, t.at(i % 7, i / 7, 0), Direction.UP);
            var stack = ids.get(i).equals("armory_cabinet") ? new ItemStack(Items.DIAMOND_SWORD) : new ItemStack(Items.IRON_INGOT, 30);
            stack = click(t, t.at(i % 7, i / 7, 0), stack);
            if (fluids != null && fluids.fill(new FluidStack(Fluids.WATER, 3000), FluidAction.EXECUTE) == 3000
                    || items != null && ItemHandlerHelper.insertItem(items, stack, false).isEmpty()) filled[0]++;
        }
        h.assertTrue(filled[0] == 45, "Filled only " + filled[0]); // All but controllers and extensions.
        var first = new Blueprint[1];
        h.startSequence().thenIdle(20).thenExecute(() -> {
            first[0] = Blueprint.capture(t.home, t.origin, t.size);
            t.goesIn(2);
        }).thenIdle(20).thenExecute(() -> {
            t.same(first[0], Blueprint.capture(t.rooms, t.stored.pos, t.size), "Inside");
            t.comesBack();
        }).thenIdle(20).thenExecute(() -> t.same(first[0], Blueprint.capture(t.home, t.origin, t.size), "In the end")).thenSucceed();
    }

    /**
     * Their controller shows all of it once more, and so does its extension. With all of them named everything leaves, and what is added later as well,
     * but nothing arrives twice.
     */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void drawersGiveEverythingOnce(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Stay(rig.r, h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), new Vec3i(3, 2, 1));
        t.floor();
        drawer(t, 0, 0, 0, "storage_controller");
        int[][] at = {{1, 0, 0}, {2, 0, 0}, {0, 1, 0}, {1, 1, 0}};
        String[] ids = {"oak_1", "compacting_drawer", "framed_4", "controller_extension"};
        Item[] goods = {Items.COBBLESTONE, Items.IRON_INGOT, Items.GOLD_INGOT};
        for (int i = 0; i < 4; i++) drawer(t, at[i][0], at[i][1], at[i][2], ids[i]);
        for (int i = 0; i < 3; i++) insert(t, at[i], goods[i], 40);
        link(t, new int[][] {{0, 0, 0}}, at);
        // It comes out of the compacting drawer in whatever form is asked for first.
        IntConsumer came = each -> {
            var n = Stream.of(Items.COBBLESTONE, Items.GOLD_INGOT, Items.IRON_NUGGET, Items.IRON_INGOT, Items.IRON_BLOCK).map(item -> rig.count(AEItemKey.of(item))).toList();
            h.assertTrue(n.get(0) == each && n.get(1) == each && n.get(2) + 9 * n.get(3) + 81 * n.get(4) == 9 * each, "In the network: " + n + ", not " + each + " of each");
        };
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> t.goesIn(1)).thenIdle(20).thenExecute(() -> {
            MarkTests.out(h, rig.w, t.at(0, 0, 0));
            for (int[] pos : at) MarkTests.out(h, rig.w, t.at(pos[0], pos[1], pos[2]));
        }).thenWaitUntil(() -> came.accept(40)).thenWaitUntil(() -> h.assertTrue(ItemHandlerHelper.insertItem(t.cap(Capabilities.ItemHandler.BLOCK, 0, 0, 0, Direction.UP),
                new ItemStack(goods[0]), true).isEmpty(), "The controller has not found its drawers again")).thenExecute(() -> {
            for (Item item : goods) {
                var rest = ItemHandlerHelper.insertItem(t.cap(Capabilities.ItemHandler.BLOCK, 0, 0, 0, Direction.UP), new ItemStack(item, 7), false);
                h.assertTrue(rest.isEmpty(), "The controller does not take " + rest);
            }
        }).thenWaitUntil(() -> came.accept(47)).thenIdle(100).thenExecute(() -> came.accept(47)).thenSucceed();
    }

    private static final String FS = "functionalstorage:";

    /** Framed ones in two kinds of planks. */
    @SuppressWarnings("unchecked")
    static void drawer(Stay t, int x, int y, int z, String id) {
        var stack = RealSite.item(FS + id);
        if (id.contains("framed")) {
            var style = new CompoundTag();
            for (String part : List.of("particle", "side", "front", "front_divider")) style.putString(part, part.equals("front") ? "minecraft:birch_planks" : "minecraft:oak_planks");
            stack.set((DataComponentType<CompoundTag>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(ResourceLocation.parse(FS + "style")), style);
        }
        t.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos pos = t.origin.offset(x, y, z);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        t.h.assertTrue(((BlockItem) stack.getItem()).place(new BlockPlaceContext(t.player, InteractionHand.MAIN_HAND, stack, hit)).consumesAction(), "Cannot place " + id);
    }

    static void insert(Stay t, int[] at, Item item, int count) {
        BlockPos pos = t.origin.offset(at[0], at[1], at[2]);
        var rest = click(t, pos, new ItemStack(item, count));
        var items = t.home.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        t.h.assertTrue(ItemHandlerHelper.insertItem(items, rest, false).isEmpty(), "Does not fit at " + Arrays.toString(at));
    }

    /** Only by hand does a compacting drawer learn what it is for. Returns what is left in the hand. */
    static ItemStack click(RealSite t, BlockPos pos, ItemStack stack) {
        var tile = t.home.getBlockEntity(pos);
        if (!BuiltInRegistries.BLOCK.getKey(tile.getBlockState().getBlock()).getPath().contains("compacting")) return stack;
        t.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        try {
            tile.getClass().getMethod("onSlotActivated", Player.class, InteractionHand.class, Direction.class, double.class, double.class, double.class, int.class)
                    .invoke(tile, t.player, InteractionHand.MAIN_HAND, Direction.NORTH, 0, 0, 0, 1);
            return t.player.getMainHandItem();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Behind the back of the block: a controller only takes them in its screen. */
    private static void upgrade(Stay t, int[] at) {
        var tile = t.home.getBlockEntity(t.origin.offset(at[0], at[1], at[2]));
        var data = tile.saveWithFullMetadata(t.home.registryAccess()).copy();
        var upgrade = (CompoundTag) RealSite.item(FS + "copper_upgrade").save(t.home.registryAccess());
        upgrade.putInt("Slot", 0);
        data.getCompound("storageUpgrades").put("Items", Util.make(new ListTag(), list -> list.add(upgrade)));
        tile.loadWithComponents(data, t.home.registryAccess());
        t.h.assertTrue(tile.saveWithFullMetadata(t.home.registryAccess()).getCompound("storageUpgrades").toString().contains("copper_upgrade"), "No upgrade in there");
    }

    /** With the linking tool: first the controller, and then one drawer after the other. */
    static void link(Stay t, int[][] controller, int[][] drawers) {
        var tool = RealSite.item(FS + "linking_tool");
        t.player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        for (int[][] group : new int[][][] {controller, drawers}) {
            for (int[] at : group) {
                BlockPos pos = t.origin.offset(at[0], at[1], at[2]);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                t.h.assertTrue(tool.useOn(new UseOnContext(t.player, InteractionHand.MAIN_HAND, hit)).consumesAction(), "Cannot link " + Arrays.toString(at));
            }
        }
    }
}
