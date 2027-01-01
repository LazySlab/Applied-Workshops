package dev.appliedworkshops;

import appeng.api.orientation.BlockOrientation;
import appeng.api.orientation.IOrientableBlock;
import appeng.api.orientation.RelativeSide;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEItems;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.CoreMenu.Tab;
import dev.appliedworkshops.LooseItemsTests.Inside;
import dev.appliedworkshops.Room.Known;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.api.Upgrade;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.FrontAndTop;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Installations that are built the same. What the player has set last for one of them is what the next one begins with. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ShapeTests {
    private static final int ITEMS = 0, FLUIDS = 1, POWER = 3, IN = 1, OUT = 2, NEVER = 4;
    private static final String HIVE = "productivebees:advanced_%s_beehive", BOX = "productivebees:expansion_box_%s", FEEDER = "productivebees:feeder",
            FURNACE = "minecraft:furnace", SMOKER = "minecraft:smoker", BARREL = "minecraft:barrel", PLANKS = "minecraft:oak_planks", CABLE = "mekanism:basic_universal_cable";
    /** The hive on a barrel with a box on top, and in front of it the feeder. */
    private static final Vec3i HIVES = new Vec3i(1, 3, 2);
    /** A furnace, a barrel behind it and a smoker beside that. No other way round looks the same. */
    private static final Vec3i KITCHEN = new Vec3i(2, 1, 2);
    private static final List<Part> COOKS = List.of(new Part(0, 0, 0, FURNACE), new Part(0, 0, 1, BARREL), new Part(1, 0, 1, SMOKER));

    /** Of a plan, as it is seen looking south. */
    private record Part(int x, int y, int z, String id) {}

    private static AutoRig rig(GameTestHelper h) {
        var rig = new AutoRig(h);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack(4));
        return rig;
    }
    private static Workshop shop(AutoRig rig, String name) {
        var w = new Workshop(name);
        rig.r.room.workshops.add(w);
        return w;
    }

    /** By a player who looks another way each time. All of it comes out turned, and so does every block. */
    private static Inside build(AutoRig rig, Rotation turn, Vec3i size, List<Part> plan) {
        var spots = plan.stream().map(part -> new BlockPos(part.x, part.y, part.z)).toArray(BlockPos[]::new);
        for (int quarter = 0; quarter < turn.ordinal(); quarter++) {
            for (int i = 0; i < spots.length; i++) spots[i] = new BlockPos(size.getZ() - 1 - spots[i].getZ(), spots[i].getY(), spots[i].getX());
            size = new Vec3i(size.getZ(), size.getY(), size.getX());
        }
        var t = new Inside(rig.h, size, rig.r.owner);
        float looks = turn.rotate(Direction.SOUTH).toYRot();
        rig.r.owner.setYRot(looks);
        rig.r.owner.setYHeadRot(looks);
        for (int i = 0; i < spots.length; i++) t.put(spots[i].getX(), spots[i].getY(), spots[i].getZ(), plan.get(i).id);
        return t;
    }
    private static Inside kitchen(AutoRig rig, Rotation turn) { return build(rig, turn, KITCHEN, COOKS); }
    private static Inside kitchen(AutoRig rig) { return kitchen(rig, Rotation.NONE); }
    private static Inside kitchen(AutoRig rig, Workshop w) {
        var t = kitchen(rig);
        t.goesIn(rig.r.core, w);
        return t;
    }

    private static BlockPos find(Inside t, String id) {
        return BlockPos.betweenClosedStream(t.box()).filter(pos -> t.level().getBlockState(pos).is(AutoRig.block(id))).map(BlockPos::immutable).findFirst().orElseThrow();
    }
    /** What the player says about one side of a block. The side is counted from the front of another one, so it goes along whichever way they all look. */
    private record Said(String block, String front, UnaryOperator<Direction> side, int mark) {
        void about(AutoRig rig, Workshop w, Inside t) { rig.r.ok(act(rig, w, t.stored, "mark", Marks.side(at(t).subtract(t.corner()), way(t)), mark)); }
        BlockPos at(Inside t) { return find(t, block); }
        Direction way(Inside t) { return side.apply(t.level().getBlockState(find(t, front)).getValue(BlockStateProperties.HORIZONTAL_FACING)); }
    }
    /** What has to be set in there. */
    private static int[] all(Inside t, List<Said> said) {
        var marks = new Marks();
        for (var one : said) marks.set(Marks.side(one.at(t).subtract(t.corner()), one.way(t)), one.mark >> 3, one.mark & 7);
        return marks.save();
    }
    private static Component act(AutoRig rig, Workshop w, Machine set, String op, int slot, int arg) {
        return CoreActions.execute(rig.r.owner, rig.r.core, op, w.id, slot, arg, set.id.toString());
    }
    private static void set(AutoRig rig, Workshop w, Inside t, List<Said> said) { for (var one : said) one.about(rig, w, t); }
    private static void has(Inside t, List<Said> said, String when) {
        int[] now = t.stored.marks.save(), wanted = all(t, said);
        t.h.assertTrue(Arrays.equals(now, wanted), when + " it has " + Arrays.toString(now) + ", not " + Arrays.toString(wanted));
    }
    /** Two ways to set a kitchen. */
    private static final Said OVEN = new Said(FURNACE, FURNACE, front -> Direction.UP, IN), CRATE = new Said(BARREL, FURNACE, Direction::getCounterClockWise, OUT), GRILL = new Said(SMOKER, FURNACE, Direction::getOpposite, OUT);
    private static final List<Said> FIRST = List.of(OVEN, CRATE), SECOND = List.of(GRILL), NOTHING = List.of();

    /** It has gone home. Nobody remembers where that was, and somebody has taken it apart. */
    private static void scrapped(AutoRig rig, Workshop w, Inside t) {
        rig.r.ok(AreaMover.putBack(rig.r.core, w, t.stored, rig.r.owner));
        t.stored = null;
        BlockPos.betweenClosedStream(t.box()).forEach(pos -> t.home.removeBlock(pos, false));
        rig.r.room.away.clear();
    }

    /** Out of the back of a real hive and out of the left of its barrel, and into its right. That is so wherever the next one looks, and whatever wood it is made of. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void hivesLookingAnyWay(GameTestHelper h) {
        var rig = rig(h);
        Function<String, List<Said>> said = hive -> List.of(new Said(hive, hive, Direction::getOpposite, OUT), new Said(hive, hive, Direction::getClockWise, IN),
                new Said(BARREL, hive, Direction::getCounterClockWise, OUT), new Said(BARREL, hive, Direction::getOpposite, OUT));
        String oak = HIVE.formatted("oak"), birch = HIVE.formatted("birch");
        var other = shop(rig, "Other");
        for (var turn : Rotation.values()) {
            var first = hives(rig, turn, "oak");
            first.goesIn(rig.r.core, rig.w);
            h.assertTrue(first.stored.marks.isEmpty(), "Nobody has said anything about the first one");
            set(rig, rig.w, first, said.apply(oak));
            has(first, said.apply(oak), "Set by the player");
            for (var next : Rotation.values()) for (var hive : List.of(oak, birch)) {
                var t = hives(rig, next, hive.equals(oak) ? "oak" : "birch");
                h.assertTrue(t.home.getBlockState(find(t, hive)).getValue(BeehiveBlock.FACING) == next.rotate(Direction.NORTH), "Built the wrong way: " + t.home.getBlockState(find(t, hive)));
                t.goesIn(rig.r.core, hive.equals(oak) ? rig.w : other);
                has(t, said.apply(hive), "Turned by " + next + " after one turned by " + turn);
            }
            rig.r.room.known.clear();
        }
        h.succeed();
    }
    private static Inside hives(AutoRig rig, Rotation turn, String wood) {
        var t = build(rig, turn, HIVES, List.of(new Part(0, 0, 1, BARREL), new Part(0, 1, 1, HIVE.formatted(wood)), new Part(0, 2, 1, BOX.formatted(wood)), new Part(0, 0, 0, PLANKS), new Part(0, 1, 0, FEEDER)));
        BlockPos hive = find(t, HIVE.formatted(wood)).subtract(t.corner());
        t.player.setShiftKeyDown(true);
        t.use(hive.getX(), hive.getY(), hive.getZ(), "productivelib:upgrade_simulator");
        t.player.setShiftKeyDown(false);
        return t;
    }

    /** The next one is set the way that the last change was, and the ones before stay as they are. To be set like that is no change. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theLastChangeCounts(GameTestHelper h) {
        var rig = rig(h);
        var first = kitchen(rig, rig.w);
        has(first, NOTHING, "At first");
        set(rig, rig.w, first, FIRST);
        var second = kitchen(rig, rig.w);
        has(second, FIRST, "After the first one");
        rig.r.ok(act(rig, rig.w, second.stored, "marks", 0, ITEMS));
        set(rig, rig.w, second, SECOND);
        has(first, FIRST, "The other one has changed, but");
        var third = kitchen(rig, rig.w);
        has(third, SECOND, "After the second one");
        // Whoever has changed something last is not the one that has come in last.
        CRATE.about(rig, rig.w, first);
        var fourth = kitchen(rig, rig.w);
        has(fourth, FIRST, "After the first one was touched again");
        has(second, SECOND, "All the while");
        has(third, SECOND, "All the while");
        h.assertTrue(rig.r.room.known.size() == 1, "Remembers " + rig.r.room.known.size() + " of them");
        h.succeed();
    }

    /** What is written on a side is still there when the set has been out in the world, and on the same side of the next one, whichever way that looks. From then on each has its own. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whatIsWrittenGoesAlong(GameTestHelper h) {
        var rig = rig(h);
        AEKey ore = AEItemKey.of(Items.RAW_IRON), coal = AEItemKey.of(Items.COAL);
        var back = new Said(SMOKER, FURNACE, Direction::getOpposite, IN);
        BiConsumer<Inside, AEKey> write = (t, key) -> rig.r.ok(MarkTests.only(rig, t.stored, back.at(t), back.way(t), key));
        BiConsumer<Inside, List<AEKey>> says = (t, keys) -> {
            has(t, List.of(OVEN, CRATE, back), "It should be set like the first one, but");
            for (var side : Direction.values()) for (var block : List.of(SMOKER, FURNACE, BARREL)) {
                var there = t.stored.marks.only(Marks.side(find(t, block).subtract(t.corner()), side));
                h.assertTrue(there.equals(block.equals(SMOKER) && side == back.way(t) ? keys : List.of()), there + " is written on the " + side + " of " + block);
            }
        };
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        write.accept(one, coal);
        write.accept(one, ore);
        restart(rig);
        rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, one.stored, rig.r.owner));
        one.stored = null;
        rig.r.room.away.clear();
        one.goesIn(rig.r.core, rig.w);
        says.accept(one, List.of(coal, ore));
        Inside last = null;
        for (var turn : Rotation.values()) {
            last = kitchen(rig, turn);
            last.goesIn(rig.r.core, rig.w);
            says.accept(last, List.of(coal, ore));
        }
        write.accept(last, coal); // Once more, so it is off again.
        says.accept(one, List.of(coal, ore));
        says.accept(kitchen(rig, rig.w), List.of(ore));
        h.succeed();
    }

    /** What is set in this workshop goes first, then the last change in any other. Where one stood outside only matters if nobody knows better. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whoIsAskedFirst(GameTestHelper h) {
        var rig = rig(h);
        Workshop second = shop(rig, "Second"), third = shop(rig, "Third");
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        var two = kitchen(rig, second);
        has(two, FIRST, "There was only the one in the other workshop, so");
        rig.r.ok(act(rig, second, two.stored, "marks", 0, ITEMS));
        set(rig, second, two, SECOND);
        has(kitchen(rig, rig.w), FIRST, "In its own workshop");
        has(kitchen(rig, third), SECOND, "In a new workshop");
        CRATE.about(rig, rig.w, one);
        has(kitchen(rig, third), FIRST, "After a change in the first workshop");
        GRILL.about(rig, second, two);
        // It has been out in the world, and it is still known there. But since then the player has said something else about one like it.
        rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, one.stored, rig.r.owner));
        one.stored = null;
        h.assertTrue(rig.r.room.away.size() == 1, "Nobody knows that it is out");
        one.goesIn(rig.r.core, third);
        has(one, SECOND, "Back from outside");
        // Once all of those are forgotten, there is still that.
        rig.r.ok(AreaMover.putBack(rig.r.core, third, one.stored, rig.r.owner));
        one.stored = null;
        rig.r.room.known.clear();
        one.goesIn(rig.r.core, third);
        has(one, SECOND, "Only known from outside");
        h.succeed();
    }

    /** Whoever has cleared it wants it that way. What he had said before does not turn up again. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void clearedIsCleared(GameTestHelper h) {
        var rig = rig(h);
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, one.stored, rig.r.owner));
        one.stored = null;
        one.goesIn(rig.r.core, rig.w);
        has(one, FIRST, "Back again");
        OVEN.about(rig, rig.w, one);
        rig.r.ok(act(rig, rig.w, one.stored, "marks", 0, ITEMS));
        h.assertTrue(one.stored.marks.isEmpty() && rig.r.room.known.isEmpty(), "Still remembers " + rig.r.room.known);
        rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, one.stored, rig.r.owner));
        one.stored = null;
        one.goesIn(rig.r.core, rig.w);
        has(one, NOTHING, "Cleared, out and in again");
        has(kitchen(rig, rig.w), NOTHING, "The next one");
        h.succeed();
    }

    /**
     * Three of them came in before any was set, and one that is set differently. The player opens the page of one, says where things go in, looks something up
     * elsewhere, and says where they come out. Once he turns away from that, the others are set the same. Any sooner, and they would have begun with half of
     * it. The one that is set already stays as it is.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theUnsetOnesFollow(GameTestHelper h) {
        var rig = rig(h);
        var elsewhere = shop(rig, "Elsewhere");
        var ways = Map.<String, Consumer<Inside>>of("another set", next -> view(rig, rig.w, Tab.FACES, next.stored), "another page", next -> view(rig, rig.w, Tab.PATTERNS, null),
                "another workshop", next -> view(rig, elsewhere, Tab.FACES, null), "no screen at all", next -> rig.r.owner.doCloseContainer());
        ways.forEach((way, leave) -> {
            var sets = Stream.of(Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.COUNTERCLOCKWISE_90).map(turn -> {
                var t = kitchen(rig, turn);
                t.goesIn(rig.r.core, rig.w);
                return t;
            }).toList();
            var known = kitchen(rig, elsewhere);
            view(rig, elsewhere, Tab.FACES, known.stored);
            GRILL.about(rig, elsewhere, known);
            rig.r.owner.doCloseContainer();
            rig.r.ok(act(rig, rig.w, known.stored, "adopt", 0, 0));
            rig.r.room.known.clear();
            var stranger = kitchen(rig, elsewhere);
            Inside one = sets.get(1), next = sets.get(2);
            sets.forEach(t -> t.stored.openings(rig.r.storage)); // At work for a while. They only look at their sides every few seconds.
            Runnable waits = () -> {
                for (var t : sets) has(t, t == one ? one.stored.marks.save().length == 1 ? List.of(OVEN) : FIRST : NOTHING, "Before he turns to " + way);
                has(known, SECOND, "Before he turns to " + way);
            };
            view(rig, rig.w, Tab.FACES, one.stored);
            for (var said : FIRST) {
                handle(rig, rig.w, "mark", Marks.side(said.at(one).subtract(one.corner()), said.way(one)), said.mark, one.stored.id.toString());
                waits.run();
                for (int i = 0; i < 25; i++) { // He looks at it for a while.
                    rig.r.owner.tickCount++;
                    rig.r.menu().broadcastChanges();
                }
                waits.run();
                if (said == FIRST.getLast()) break;
                leave.accept(next);
                waits.run();
                view(rig, rig.w, Tab.FACES, one.stored);
            }
            leave.accept(next);
            for (var t : sets) has(t, FIRST, "After he has turned to " + way);
            has(known, SECOND, "Set before, after he has turned to " + way);
            has(stranger, NOTHING, "In the other workshop, after he has turned to " + way);
            if (way.equals("another set")) h.assertTrue(Arrays.equals(marks(rig.r.menu().view, find(next, FURNACE).subtract(next.corner())), new int[] {0, IN, 0, 0, 0, 0}), "He does not see it: " + rig.r.menu().view.get("ports"));
            // It works by that at once. Only the one that he has clicked on waits for a second, as he may not be done.
            for (var t : sets) h.assertTrue(t.stored.paused(rig.r.storage) == (t == one), "Waits, or does not, after he has turned to " + way);
            var passes = next.stored.openings(rig.r.storage).stream().filter(o -> (o.passes & OUT) != 0).toList();
            h.assertTrue(passes.size() == 1 && passes.getFirst().pos.equals(find(next, BARREL)), "Things come out at " + passes.stream().map(o -> o.pos + " " + o.side).toList());
            // He may still think again, about any of them. That is for this one alone.
            view(rig, rig.w, Tab.FACES, next.stored);
            handle(rig, rig.w, "marks", 0, ITEMS, next.stored.id.toString());
            handle(rig, rig.w, "mark", Marks.side(GRILL.at(next).subtract(next.corner()), GRILL.way(next)), GRILL.mark, next.stored.id.toString());
            rig.r.owner.doCloseContainer();
            has(next, SECOND, "Set once more");
            has(sets.getFirst(), FIRST, "Another one was set once more, but");
            has(one, FIRST, "Another one was set once more, but");
            for (var w : List.of(rig.w, elsewhere)) for (var m : List.copyOf(w.machines)) {
                rig.r.ok(AreaMover.putBack(rig.r.core, w, m, rig.r.owner));
                BlockPos.betweenClosedStream(BoundingBox.fromCorners(one.origin, one.origin.offset(1, 0, 1))).forEach(pos -> one.home.removeBlock(pos, false));
            }
            rig.r.room.away.clear();
            rig.r.room.known.clear();
        });
        h.succeed();
    }
    /** Meanwhile somebody else has the same core open on another page. That does not mean that this one is done with it. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whileAFriendLooksElsewhere(GameTestHelper h) {
        var rig = rig(h);
        Inside one = kitchen(rig, rig.w), next = kitchen(rig, rig.w);
        var friend = rig.r.online("friend");
        rig.r.core.open(friend);
        view(rig, rig.w, Tab.FACES, one.stored);
        for (var said : FIRST) {
            handle(rig, rig.w, "mark", Marks.side(said.at(one).subtract(one.corner()), said.way(one)), said.mark, one.stored.id.toString());
            for (int i = 0; i < 25; i++) {
                friend.tickCount++;
                friend.containerMenu.broadcastChanges();
            }
            has(next, NOTHING, "Before he is done with the first one");
        }
        friend.doCloseContainer();
        has(next, NOTHING, "Once the other player has gone");
        rig.r.owner.doCloseContainer();
        has(next, FIRST, "Once he is done with the first one");
        h.succeed();
    }
    private static void handle(AutoRig rig, Workshop w, String op, int slot, int arg, String text) {
        var menu = rig.r.menu();
        rig.r.owner.tickCount++; // There are only so many requests in a tick.
        menu.handle(rig.r.owner, new CoreMenu.Request(menu.containerId, menu.session, rig.r.room.id, op, w.id, slot, arg, text, null));
    }
    private static void view(AutoRig rig, Workshop w, Tab tab, Machine set) {
        handle(rig, w, "view", 0, tab.ordinal(), set == null ? "" : set.id.toString());
        var view = rig.r.menu().view;
        rig.h.assertTrue(view.getString("tab").equals(tab.name()) && view.getCompound("selected").getUUID("id").equals(w.id) && (set == null || view.getUUID("setId").equals(set.id)), "Shows something else: " + view.getString("tab"));
    }
    private static int[] marks(CompoundTag page, BlockPos spot) { return MarkTests.port(page, Area.place(spot)).getIntArray("marks"); }

    /** One that is set keeps that, whatever they do in the workshop that it is for now. One that is not begins the way that they do there. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void draggedToAnotherWorkshop(GameTestHelper h) {
        var rig = rig(h);
        Workshop second = shop(rig, "Second"), third = shop(rig, "Third");
        Inside unset = kitchen(rig, rig.w), lost = kitchen(rig, rig.w), mine = kitchen(rig, rig.w);
        set(rig, rig.w, mine, FIRST);
        var theirs = kitchen(rig, second);
        rig.r.ok(act(rig, second, theirs.stored, "marks", 0, ITEMS));
        set(rig, second, theirs, SECOND);
        unset.stored.openings(rig.r.storage); // At work for a while. It only looks at its sides every few seconds.
        for (var t : List.of(unset, mine)) rig.r.ok(act(rig, second, t.stored, "adopt", 0, 0));
        has(mine, FIRST, "Set before, in the second workshop");
        has(unset, SECOND, "Not set before, in the second workshop");
        has(theirs, SECOND, "With others beside it");
        var passes = unset.stored.openings(rig.r.storage).stream().filter(o -> (o.passes & OUT) != 0).toList();
        h.assertTrue(passes.size() == 1 && passes.getFirst().pos.equals(find(unset, SMOKER)), "Things come out at " + passes.stream().map(o -> o.pos + " " + o.side).toList());
        has(kitchen(rig, second), SECOND, "To come along is no change, so the next one");
        rig.r.ok(act(rig, third, lost.stored, "adopt", 0, 0));
        has(lost, SECOND, "Where nobody has set any, the last change anywhere counts, so");
        h.succeed();
    }

    /** Out, taken apart, and the server starts again. Whoever builds another one still finds it set, also where the workshop is gone. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void rememberedForGood(GameTestHelper h) {
        var rig = rig(h);
        var second = shop(rig, "Second");
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        scrapped(rig, rig.w, one);
        restart(rig);
        var next = kitchen(rig, rig.w);
        has(next, FIRST, "After a restart");
        scrapped(rig, rig.w, next);
        rig.r.ok(CoreActions.execute(rig.r.owner, rig.r.core, "delete", rig.w.id, 0, 0, ""));
        restart(rig);
        has(kitchen(rig, second), FIRST, "With its workshop gone");
        h.succeed();
    }
    private static Room reread(AutoRig rig) {
        var lookup = rig.r.level.registryAccess();
        var alone = new RoomStore();
        alone.add(rig.r.room);
        return RoomStore.read(alone.save(new CompoundTag(), lookup), lookup).byId(rig.r.room.id);
    }
    private static void restart(AutoRig rig) {
        var saved = reread(rig).known;
        rig.h.assertTrue(List.copyOf(saved.keySet()).equals(List.copyOf(rig.r.room.known.keySet())), "Saved " + saved.keySet() + ", not " + rig.r.room.known.keySet());
        rig.r.room.known.clear();
        rig.r.room.known.putAll(saved);
    }

    /** There is room for sixty-four. The one that nobody has touched for longest goes first. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theOldestOfSixtyFour(GameTestHelper h) {
        var rig = rig(h);
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        var marks = new Marks();
        marks.set(Marks.side(BlockPos.ZERO, Direction.UP), ITEMS, OUT);
        Runnable more = () -> rig.r.room.remember(new Known(rig.w.id, UUID.randomUUID()), marks);
        for (int i = 0; i < 63; i++) more.run();
        restart(rig);
        h.assertTrue(rig.r.room.known.size() == 64, "Remembers " + rig.r.room.known.size());
        var oldest = rig.r.room.known.sequencedKeySet().getFirst();
        CRATE.about(rig, rig.w, one);
        h.assertTrue(rig.r.room.known.sequencedKeySet().getLast().equals(oldest), "A change does not count as the latest");
        for (int i = 0; i < 63; i++) more.run();
        h.assertTrue(rig.r.room.known.size() == 64 && rig.r.room.known.sequencedKeySet().getFirst().equals(oldest), "It should be the oldest by now");
        has(kitchen(rig, rig.w), FIRST, "Sixty-three others came after it, but");
        more.run();
        restart(rig);
        h.assertTrue(rig.r.room.known.size() == 64 && !rig.r.room.known.containsKey(oldest), "Remembers " + rig.r.room.known.size() + " with the sixty-fifth");
        has(kitchen(rig, rig.w), NOTHING, "Sixty-four others came after it, so");
        h.succeed();
    }

    /** What an older version has saved, and what somebody has spoiled. The room opens all the same, and takes in the next one. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void olderAndBrokenSaves(GameTestHelper h) {
        var rig = rig(h);
        var lookup = rig.r.level.registryAccess();
        var one = kitchen(rig, rig.w);
        set(rig, rig.w, one, FIRST);
        scrapped(rig, rig.w, one);
        var like = rig.r.room.known.sequencedKeySet().getFirst();
        var alone = new RoomStore();
        alone.add(rig.r.room);
        var saved = alone.save(new CompoundTag(), lookup);
        h.assertTrue(saved.getInt("Format") == 1, "An older version refuses to start with it: " + saved.getInt("Format"));
        var room = saved.getList("Rooms", Tag.TAG_COMPOUND).getCompound(0);
        var good = room.getList("Shapes", Tag.TAG_COMPOUND).getCompound(0).copy();
        Function<Tag, Room> with = shapes -> {
            var copy = saved.copy();
            var there = copy.getList("Rooms", Tag.TAG_COMPOUND).getCompound(0);
            if (shapes == null) there.remove("Shapes");
            else there.put("Shapes", shapes);
            var read = RoomStore.read(copy, lookup).byId(rig.r.room.id);
            h.assertTrue(read != null, "The room is lost with " + shapes);
            return read;
        };
        h.assertTrue(with.apply(null).known.isEmpty(), "Knows something that was never saved");
        for (var wrong : List.of(IntTag.valueOf(3), new CompoundTag(), new ListTag())) h.assertTrue(with.apply(wrong).known.isEmpty(), "Reads something out of " + wrong);
        var list = new ListTag();
        list.add(new CompoundTag());
        for (String key : List.of("Workshop", "Shape", "Marks")) for (var wrong : Arrays.asList(null, IntTag.valueOf(3), new IntArrayTag(new int[] {1, 2, 3}))) {
            var entry = good.copy();
            if (wrong == null) entry.remove(key);
            else if (!key.equals("Marks") || wrong instanceof IntTag) entry.put(key, wrong);
            else continue;
            list.add(entry);
        }
        list.add(good);
        var read = with.apply(list).known;
        h.assertTrue(read.size() == 1 && read.firstEntry().getKey().equals(like) && Arrays.equals(read.firstEntry().getValue().save(), rig.r.room.known.firstEntry().getValue().save()), "Read " + read.keySet());
        // Far too many, and sides that no installation has.
        var random = RandomSource.create(3);
        for (int i = 0; i < 200; i++) {
            var entry = good.copy();
            entry.putUUID("Workshop", UUID.randomUUID());
            entry.putIntArray("Marks", IntStream.concat(IntStream.of(Marks.side(new BlockPos(17, 17, 17), Direction.UP) << 12 | OUT), IntStream.generate(random::nextInt).limit(50)).toArray());
            list.add(entry);
        }
        var many = with.apply(list).known;
        h.assertTrue(many.size() == 64, "Keeps " + many.size());
        rig.r.room.known.clear();
        rig.r.room.known.putAll(many);
        var t = kitchen(rig, rig.w);
        var blocks = COOKS.stream().map(part -> Area.place(new BlockPos(part.x, part.y, part.z))).toList();
        t.stored.marks.forEach((side, marks) -> h.assertTrue(blocks.contains(side >> 3) && (side & 7) < 6, "Something is set at " + side));
        reread(rig);
        h.succeed();
    }

    /** The player takes it out and builds on. What is still there is as he has set it, and that goes for the pipes as well, which nobody else needs to know about. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void changedOutside(GameTestHelper h) {
        var rig = rig(h);
        var size = new Vec3i(3, 1, 2);
        var plan = Stream.concat(COOKS.stream(), Stream.of(new Part(1, 0, 0, CABLE))).toList();
        var one = build(rig, Rotation.NONE, size, plan);
        one.goesIn(rig.r.core, rig.w);
        set(rig, rig.w, one, FIRST);
        rig.r.ok(act(rig, rig.w, one.stored, "mark", Marks.side(new BlockPos(1, 0, 0), Direction.UP), POWER * 8 + NEVER));
        var all = new Marks();
        all.load(all(one, FIRST));
        all.set(Marks.side(new BlockPos(1, 0, 0), Direction.UP), POWER, NEVER);
        for (boolean more : new boolean[] {false, true}) {
            rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, one.stored, rig.r.owner));
            one.stored = null;
            if (more) one.put(2, 0, 0, FURNACE);
            one.goesIn(rig.r.core, rig.w);
            h.assertTrue(Arrays.equals(one.stored.marks.save(), all.save()), (more ? "With one more " : "As it was ") + "it has " + Arrays.toString(one.stored.marks.save()) + ", not " + Arrays.toString(all.save()));
        }
        // Another one, whose pipe is as it always was.
        var other = build(rig, Rotation.NONE, size, plan);
        other.goesIn(rig.r.core, rig.w);
        has(other, FIRST, "Another one");
        // This one has been set there, though not by hand. So the next change makes it known, with all that was set before.
        GRILL.about(rig, rig.w, one);
        var same = build(rig, Rotation.NONE, size, Stream.concat(plan.stream(), Stream.of(new Part(2, 0, 0, FURNACE))).toList());
        same.goesIn(rig.r.core, rig.w);
        h.assertTrue(same.stored.marks.save().length == 3, "The next one with a furnace more has " + Arrays.toString(same.stored.marks.save()));
        h.succeed();
    }

    /** The floor, the walls and the pipes are up to the player each time. The machines and crates are what makes it another one. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whatMakesTheDifference(GameTestHelper h) {
        var rig = rig(h);
        var size = new Vec3i(4, 3, 3);
        Function<Part[], Inside> with = more -> {
            var t = build(rig, Rotation.NONE, size, Stream.concat(COOKS.stream(), Arrays.stream(more)).toList());
            t.goesIn(rig.r.core, rig.w);
            return t;
        };
        set(rig, rig.w, with.apply(new Part[] {new Part(1, 0, 0, CABLE)}), FIRST);
        String stone = "minecraft:stone", glass = "minecraft:glass", pipe = "mekanism:basic_mechanical_pipe", belt = "immersiveengineering:conveyor_basic";
        for (var same : List.of(new Part[] {}, new Part[] {new Part(1, 0, 0, pipe), new Part(3, 0, 0, stone)}, new Part[] {new Part(2, 0, 1, glass), new Part(3, 1, 0, CABLE), new Part(3, 2, 0, belt), new Part(3, 0, 2, PLANKS)}))
            has(with.apply(same), FIRST, "With " + Arrays.toString(same));
        for (var id : List.of("minecraft:oak_sign", "minecraft:white_banner", "minecraft:skeleton_skull", "minecraft:red_bed"))
            has(with.apply(new Part[] {new Part(3, 0, 1, stone), new Part(3, 1, 1, id)}), FIRST, "With " + id);
        for (var id : List.of(FURNACE, BARREL, "minecraft:hopper", "minecraft:composter", "extendedae:ex_inscriber", "ae2:charger", "immersiveengineering:capacitor_lv"))
            has(with.apply(new Part[] {new Part(3, 0, 2, id)}), NOTHING, "With another block, " + id + ",");
        BiConsumer<List<Said>, List<Part>> built = (said, plan) -> {
            var t = build(rig, Rotation.NONE, size, plan);
            t.goesIn(rig.r.core, rig.w);
            has(t, said, "Built as " + plan);
        };
        // Somewhere else in the box is still the same. One block further away from the others is not.
        built.accept(FIRST, COOKS.stream().map(part -> new Part(part.x + 2, part.y, part.z + 1, part.id)).toList());
        built.accept(FIRST, Stream.concat(Stream.of(new Part(0, 0, 0, stone), new Part(0, 0, 1, stone), new Part(1, 0, 1, glass)), COOKS.stream().map(part -> new Part(part.x, part.y + 1, part.z, part.id))).toList());
        for (int i = 0; i < 3; i++) {
            int moved = i;
            built.accept(NOTHING, IntStream.range(0, 3).mapToObj(COOKS::get).map(part -> part == COOKS.get(moved) ? new Part(part.x, part.y + 1, part.z, part.id) : part).toList());
        }
        // The barrel may look any way. The furnace may not, as its sides would be others.
        for (var id : List.of(BARREL, FURNACE)) {
            var t = build(rig, Rotation.NONE, size, COOKS);
            BlockPos pos = find(t, id);
            t.home.setBlockAndUpdate(pos, t.home.getBlockState(pos).rotate(t.home, pos, Rotation.CLOCKWISE_90));
            t.goesIn(rig.r.core, rig.w);
            has(t, id.equals(BARREL) ? FIRST : NOTHING, "With its " + id + " turned");
        }
        // Another kind, one less, two that have changed places, and the same as in a mirror.
        built.accept(NOTHING, List.of(new Part(0, 0, 0, "minecraft:blast_furnace"), COOKS.get(1), COOKS.get(2)));
        built.accept(NOTHING, List.of(COOKS.get(0), new Part(0, 0, 1, "minecraft:chest"), COOKS.get(2)));
        built.accept(NOTHING, COOKS.subList(0, 2));
        built.accept(NOTHING, List.of(new Part(0, 0, 0, SMOKER), COOKS.get(1), new Part(1, 0, 1, FURNACE)));
        built.accept(NOTHING, COOKS.stream().map(part -> new Part(1 - part.x, part.y, part.z, part.id)).toList());
        h.succeed();
    }

    /** With the ore written on the chamber two ingots come out of each, in all four of them. Where he begins with the tool and which way it all looks makes no difference. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void millsWithTheOreWrittenOnThem(GameTestHelper h) { mills(h, true); }
    /** Without that the smelter gets its share as well, the same in all of them. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void millsWithNothingWrittenOnThem(GameTestHelper h) { mills(h, false); }
    private static void mills(GameTestHelper h, boolean written) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey ore = AEItemKey.of(Items.IRON_ORE), ingot = AEItemKey.of(Items.IRON_INGOT);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(Cpu.of(ingot, 2), Cpu.of(ore, 1)));
        rig.r.core.network().patternsChanged();
        h.onEachTick(rig::power);
        var order = new Cpu(rig.r.core, ingot, 4, 0, Cpu.of(ore, 1));
        var steps = h.startSequence().thenWaitUntil(rig::online);
        var latest = new Inside[1];
        for (var looks : List.of(Direction.SOUTH, Direction.NORTH)) for (int[] clicks : new int[][] {{0, 3}, {2, 1}}) { // Counted from the wall next to the chamber. The first time it is a wall that he clicks on.
            var when = "Looking " + looks + ", from " + clicks[0] + " to " + clicks[1];
            steps.thenExecute(() -> {
                boolean first = latest[0] == null;
                var t = latest[0] = mill(rig, looks);
                var tool = new ItemStack(AreaTool.ITEM.get());
                for (int click : clicks) rig.r.ok(AreaTool.mark(rig.r.owner, tool, t.origin.east(looks == Direction.SOUTH ? click : 3 - click)));
                rig.r.ok(AreaMover.store(rig.r.core, rig.w, AreaTool.frame(tool).selection(), rig.r.owner));
                t.stored = rig.w.machines.getLast();
                h.assertTrue(!t.stored.paused(rig.r.storage), when + " it waits, but nobody has clicked on it");
                if (!first) return;
                for (var id : List.of(CHAMBER, SMELTER)) rig.r.ok(MarkTests.mark(rig, t.stored, within(rig, t, id), Direction.UP, ITEMS, IN));
                rig.r.ok(MarkTests.mark(rig, t.stored, within(rig, t, SMELTER), looks, ITEMS, OUT));
                if (written) rig.r.ok(MarkTests.only(rig, t.stored, within(rig, t, CHAMBER), Direction.UP, ore));
            }).thenIdle(2).thenExecute(() -> {
                for (int i = 0; i < 4; i++) h.assertTrue(order.push(), when + " nobody takes number " + i);
                var held = Stream.of(CHAMBER, SMELTER).map(id -> InsideFirstTests.input((TileEntityConfigurableMachine) rig.r.storage.getBlockEntity(within(rig, latest[0], id))).getCount()).toList();
                h.assertTrue(held.equals(written ? List.of(4, 0) : List.of(2, 2)), when + " they hold " + held);
            }).thenWaitUntil(() -> h.assertTrue(!written || rig.count(ingot) == 8, when + " there are only " + rig.count(ingot) + " ingots")).thenExecute(() -> {
                rig.take(ingot, 100);
                scrapped(rig, rig.w, latest[0]);
            });
        }
        steps.thenSucceed();
    }
    private static final String CHAMBER = "mekanism:enrichment_chamber", SMELTER = "mekanism:energized_smelter";
    /** The chamber hands its dust over to the smelter, which would take the ore as well and make half as much of it. Things go in on top of both, as the smelter has work of its own. There is a wall at either end. */
    private static Inside mill(AutoRig rig, Direction looks) {
        var t = new Inside(rig.h, new Vec3i(4, 1, 1), rig.r.owner);
        int chamber = looks == Direction.SOUTH ? 1 : 2;
        for (int x = 0; x < 4; x += 3) t.set(x, 0, 0, Blocks.STONE.defaultBlockState());
        for (int x = 1; x < 3; x++) {
            t.install(x, 0, 0, x == chamber ? CHAMBER : SMELTER);
            var machine = InsideFirstTests.at(t, x, 0);
            machine.setFacing(looks);
            machine.getComponent().addUpgrades(Upgrade.SPEED, 8);
            var items = machine.getConfig().getConfig(TransmissionType.ITEM);
            if (x == chamber) items.setEjecting(true);
            else items.setDataType(DataType.OUTPUT, mekanism.api.RelativeSide.FRONT);
        }
        return t;
    }
    private static BlockPos within(AutoRig rig, Inside t, String id) {
        return BlockPos.betweenClosedStream(t.stored.box()).filter(pos -> rig.r.storage.getBlockState(pos).is(AutoRig.block(id))).map(BlockPos::immutable).findFirst().orElseThrow();
    }

    /** Not every block that takes something has a block entity. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void composters(GameTestHelper h) {
        var rig = rig(h);
        String composter = "minecraft:composter";
        var plan = List.of(new Part(0, 0, 0, FURNACE), new Part(1, 0, 0, composter));
        var said = List.of(new Said(composter, FURNACE, front -> Direction.DOWN, OUT), new Said(composter, FURNACE, front -> Direction.UP, IN));
        var one = build(rig, Rotation.NONE, new Vec3i(2, 1, 1), plan);
        one.goesIn(rig.r.core, rig.w);
        set(rig, rig.w, one, said);
        one.rooms.setBlockAndUpdate(one.at(1, 0, 0), AutoRig.block(composter).defaultBlockState().setValue(BlockStateProperties.LEVEL_COMPOSTER, 5));
        said.getFirst().about(rig, rig.w, one);
        var next = build(rig, Rotation.CLOCKWISE_180, new Vec3i(2, 1, 1), plan);
        next.goesIn(rig.r.core, rig.w);
        has(next, said, "The next one");
        h.succeed();
    }

    /** Nor has a cauldron, and that is another block with each fluid. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void cauldrons(GameTestHelper h) {
        var rig = rig(h);
        String empty = "minecraft:cauldron", lava = "minecraft:lava_cauldron", water = "minecraft:water_cauldron";
        Function<String, List<Said>> said = cauldron -> List.of(new Said(cauldron, FURNACE, front -> Direction.UP, FLUIDS * 8 + OUT), OVEN);
        var plan = List.of(new Part(0, 0, 0, FURNACE), new Part(1, 0, 0, empty));
        var one = build(rig, Rotation.NONE, new Vec3i(2, 1, 1), plan);
        one.goesIn(rig.r.core, rig.w);
        one.rooms.setBlockAndUpdate(one.at(1, 0, 0), AutoRig.block(lava).defaultBlockState());
        set(rig, rig.w, one, said.apply(lava));
        var next = build(rig, Rotation.CLOCKWISE_90, new Vec3i(2, 1, 1), plan);
        next.home.setBlockAndUpdate(find(next, empty), AutoRig.block(water).defaultBlockState());
        next.goesIn(rig.r.core, rig.w);
        has(next, said.apply(water), "The next one");
        h.succeed();
    }

    // Any heap of blocks

    private record Side(BlockPos at, Direction side) {}
    /** Blocks and what was said about them. The lowest corner is always at zero. */
    private record Heap(Map<BlockPos, BlockState> blocks, Map<Side, Integer> said) {
        Heap {
            BlockPos min = AreaRules.min(BoundingBox.encapsulatingPositions(blocks.keySet()).orElseThrow());
            var from = Map.copyOf(blocks);
            var about = Map.copyOf(said);
            blocks = new HashMap<>();
            said = new HashMap<>();
            for (var block : from.entrySet()) blocks.put(block.getKey().subtract(min), block.getValue());
            for (var one : about.entrySet()) said.put(new Side(one.getKey().at.subtract(min), one.getKey().side), one.getValue());
        }
        /** All of it to the right by a quarter, the way that every mod does it for its own blocks. */
        Heap turned() {
            var there = new HashMap<BlockPos, BlockState>();
            var about = new HashMap<Side, Integer>();
            blocks.forEach((at, state) -> there.put(right(at), right(state)));
            said.forEach((one, marks) -> about.put(new Side(right(one.at), one.side.getAxis().isVertical() ? one.side : one.side.getClockWise()), marks));
            return new Heap(there, about);
        }
        private static BlockPos right(BlockPos at) { return new BlockPos(-at.getZ(), at.getY(), at.getX()); }
        private static BlockState right(BlockState state) {
            if (state.is(Blocks.BARREL)) return state; // Nobody cares which way that looks.
            if (!(state.getBlock() instanceof IOrientableBlock block)) return state.rotate(Rotation.CLOCKWISE_90);
            var way = BlockOrientation.get(state).rotateClockwiseAround(Direction.UP);
            return block.getOrientationStrategy().setOrientation(state, way.getSide(RelativeSide.FRONT), way.getSpin());
        }
        /** Whether it is this one that somebody has turned. */
        boolean is(Heap other) {
            var turned = this;
            for (int i = 0; i < 4; i++, turned = turned.turned()) if (turned.blocks.equals(other.blocks)) return true;
            return false;
        }
        /** Whether that was said about it, or the same about it when it looks the same from another side. */
        boolean means(Map<Side, Integer> other) {
            var turned = this;
            for (int i = 0; i < 4; i++, turned = turned.turned()) if (turned.blocks.equals(blocks) && turned.said.equals(other)) return true;
            return false;
        }
    }
    private static final List<String> FACING = List.of(FURNACE, BARREL, "minecraft:crafter", "minecraft:hopper", "minecraft:enchanting_table", "minecraft:composter", "ae2:inscriber", "ae2:drive", "ae2:condenser"),
            LOOSE = List.of("minecraft:stone", "minecraft:oak_stairs", "minecraft:air", "minecraft:air", CABLE, "ae2:cable_bus", "minecraft:moving_piston");

    /** Turned, moved and at work, with another floor and other pipes, it is the same, and every side can be found again. With any block changed it is another one. */
    @GameTest(template = "empty")
    public static void anyHeapAnyWay(GameTestHelper h) {
        var random = RandomSource.create(11);
        int alike = 0, changed = 0, even = 0;
        for (int round = 0; round < 2000; round++) {
            var blocks = new HashMap<BlockPos, BlockState>();
            var kinds = random.nextBoolean() ? FACING : List.of(FURNACE, "minecraft:enchanting_table"); // With few kinds, many of them look the same from two sides.
            for (int i = 1 + random.nextInt(6); i > 0; i--) blocks.put(new BlockPos(random.nextInt(3), random.nextInt(2), random.nextInt(3)), any(kinds, random));
            var said = new HashMap<Side, Integer>();
            for (int i = random.nextInt(5); i > 0; i--) said.put(new Side(Util.getRandom(List.copyOf(blocks.keySet()), random), Direction.getRandom(random)),
                    1 + random.nextInt(3) | random.nextInt(4) << 3 | random.nextInt(4) << 6 | NEVER * random.nextInt(2) << POWER * 3);
            var heap = new Heap(blocks, said);
            var turned = heap;
            int quarters = random.nextInt(4);
            for (int i = 0; i < quarters; i++) turned = turned.turned();
            Placed one = place(h, heap, random), other = place(h, turned, random);
            String name = "Round " + round + ", " + quarters + " quarters, " + heap;
            h.assertTrue(one.shape.id().equals(other.shape.id()), name + ": not the same");
            one.shape.set().marks.load(one.marks(heap.said));
            other.shape.follow(one.shape.said());
            var got = other.said();
            h.assertTrue(turned.means(got) && (quarters > 0 || got.equals(heap.said)), name + ": " + got + " is said about it");
            if (heap.turned().is(heap) && (heap.turned().blocks.equals(heap.blocks) || heap.turned().turned().blocks.equals(heap.blocks))) even++;
            // Back the same way.
            one.shape.follow(other.shape.said());
            h.assertTrue(one.said().equals(heap.said), name + ": there and back it is " + one.said());

            var next = change(turned, kinds, random);
            boolean same = next.is(heap);
            h.assertTrue(place(h, next, random).shape.id().equals(one.shape.id()) == same, name + (same ? ": still the same as " : ": taken for ") + next.blocks);
            if (same) alike++;
            else changed++;
        }
        h.assertTrue(even > 50 && alike > 50 && changed > 500, "Only " + even + " of them look the same from two sides, " + alike + " changes made no difference and " + changed + " did");
        // Nothing in there that anything goes into.
        h.assertTrue(Shape.of(set(h, new Vec3i(2, 1, 1)), new BlockState[] {Blocks.STONE.defaultBlockState(), AutoRig.block(CABLE).defaultBlockState()}) == null, "Knows a floor by its shape");
        h.succeed();
    }
    /** Somewhere in a larger box, and what stands there now. */
    private record Placed(Shape shape, BlockPos corner) {
        int[] marks(Map<Side, Integer> said) { return said.entrySet().stream().mapToInt(one -> Marks.side(one.getKey().at.offset(corner), one.getKey().side) << 12 | one.getValue()).toArray(); }
        Map<Side, Integer> said() {
            var said = new HashMap<Side, Integer>();
            shape.set().marks.forEach((side, marks) -> said.put(new Side(Area.spot(side >> 3).subtract(corner), Direction.values()[side & 7]), marks));
            return said;
        }
    }
    private static Placed place(GameTestHelper h, Heap heap, RandomSource random) {
        var corner = new BlockPos(random.nextInt(3), random.nextInt(3), random.nextInt(3));
        var size = AreaRules.max(BoundingBox.encapsulatingPositions(heap.blocks.keySet()).orElseThrow()).offset(corner).offset(1 + random.nextInt(2), 1 + random.nextInt(2), 1 + random.nextInt(2));
        var states = new BlockState[size.getX() * size.getY() * size.getZ()];
        for (int i = 0; i < states.length; i++) {
            var block = heap.blocks.get(new BlockPos(i % size.getX(), i / size.getX() % size.getY(), i / size.getX() / size.getY()).subtract(corner));
            states[i] = block == null ? AutoRig.block(Util.getRandom(LOOSE, random)).defaultBlockState() : busy(block, random);
        }
        var shape = Shape.of(set(h, size), states);
        h.assertTrue(shape != null, "Nothing in there: " + heap.blocks);
        return new Placed(shape, corner);
    }
    private static Machine set(GameTestHelper h, Vec3i size) {
        return new Machine(UUID.randomUUID(), BlockPos.ZERO, Direction.NORTH, ItemStack.EMPTY, new Area(size, 1, GlobalPos.of(h.getLevel().dimension(), BlockPos.ZERO), BlockPos.ZERO));
    }
    private static BlockState any(List<String> kinds, RandomSource random) {
        var state = AutoRig.block(Util.getRandom(kinds, random)).defaultBlockState();
        for (var property : state.getProperties()) if (way(state, property)) state = cycle(state, property, random);
        return state;
    }
    /** Lit, open, filled, or whatever else it may be from one moment to the next. */
    private static BlockState busy(BlockState state, RandomSource random) {
        for (var property : state.getProperties()) if (!way(state, property)) state = cycle(state, property, random);
        return state;
    }
    private static <T extends Comparable<T>> BlockState cycle(BlockState state, Property<T> property, RandomSource random) { return state.setValue(property, Util.getRandom(List.copyOf(property.getPossibleValues()), random)); }
    private static boolean way(BlockState state, Property<?> property) {
        return !state.is(Blocks.BARREL) && (property.getValueClass() == Direction.class || property.getValueClass() == FrontAndTop.class || property.getName().equals("spin"));
    }
    private static Heap change(Heap heap, List<String> kinds, RandomSource random) {
        var blocks = new HashMap<>(heap.blocks);
        var all = List.copyOf(blocks.keySet());
        BlockPos one = Util.getRandom(all, random), two = Util.getRandom(all, random), beside = one.relative(Direction.getRandom(random));
        switch (random.nextInt(5)) {
            case 0 -> blocks.put(one, any(kinds, random));
            case 1 -> blocks.put(beside, any(kinds, random));
            case 2 -> { if (all.size() > 1) blocks.remove(one); }
            case 3 -> blocks.put(beside, blocks.remove(one));
            default -> {
                var swapped = blocks.get(one);
                blocks.put(one, blocks.get(two));
                blocks.put(two, swapped);
            }
        }
        return new Heap(blocks, Map.of());
    }

    // Real structures

    /** The same in the world, right after it has come in, all the time that it works there, and out in the world again. The next one is set like it. */
    private static void staysTheSame(AutoRig rig, Inside t, BooleanSupplier formed, RealSite.Work work, BlockPos port, Direction side, int kind, int mark) {
        var h = rig.h;
        var id = new UUID[1];
        Runnable same = () -> h.assertTrue(id(t).equals(id[0]), "Another shape at " + h.getTick());
        h.startSequence().thenIdle(3).thenWaitUntil(() -> h.assertTrue(formed.getAsBoolean(), "It has not formed yet")).thenExecute(() -> {
            id[0] = id(t);
            t.goesIn(rig.r.core, rig.w);
            same.run();
            h.onEachTick(() -> {
                if (t.stored == null) return;
                work.feed().run();
                same.run();
            });
        }).thenWaitUntil(() -> h.assertTrue(work.made().getAsInt() > 0, "It has made nothing yet")).thenExecute(() -> {
            t.stored.openings(rig.r.storage);
            rig.r.ok(act(rig, rig.w, t.stored, "mark", Marks.side(port, side), kind * 8 + mark));
            rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, t.stored, rig.r.owner));
            t.stored = null;
            same.run();
            rig.r.room.away.clear();
        }).thenIdle(3).thenWaitUntil(() -> h.assertTrue(formed.getAsBoolean(), "It has not formed again")).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            h.assertTrue(Arrays.equals(t.stored.marks.save(), new int[] {Marks.side(port, side) << 12 | mark << kind * 3}), "It comes in with " + Arrays.toString(t.stored.marks.save()));
        }).thenSucceed();
    }
    private static UUID id(Inside t) {
        var shape = t.stored != null ? Shape.of(t.stored, t.rooms) : Shape.of(set(t.h, t.size), Blueprint.look(t.home, t.corner(), t.size).states);
        t.h.assertTrue(shape != null, "It has no shape");
        return shape.id();
    }

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aCrusherAtWork(GameTestHelper h) {
        var rig = rig(h);
        var t = new Inside(h, RealSite.CRUSHER, rig.r.owner);
        var work = t.crusher(12, true);
        staysTheSame(rig, t, () -> true, work, new BlockPos(2, 2, 1), Direction.UP, ITEMS, IN);
    }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void anSpsAtWork(GameTestHelper h) {
        var rig = rig(h);
        var t = new Inside(h, RealSite.SPS, rig.r.owner);
        t.sps();
        staysTheSame(rig, t, () -> t.spsData().isFormed(), t.feedSps(new long[1]), new BlockPos(3, 3, 6), Direction.SOUTH, 2, IN);
    }

    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void aBlastFurnaceAtWork(GameTestHelper h) {
        var rig = rig(h);
        var t = new Inside(h, RealSite.FURNACE, rig.r.owner);
        t.floor();
        var work = t.blastFurnace();
        staysTheSame(rig, t, () -> ((aztech.modern_industrialization.machines.multiblocks.MultiblockMachineBlockEntity) t.level().getBlockEntity(t.at(1, 1, 0))).isShapeValid(), work, new BlockPos(2, 0, 0), Direction.NORTH, ITEMS, OUT);
    }

    /** Bees fly in, and it fills up with honey. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aHiveFullOfHoney(GameTestHelper h) {
        var rig = rig(h);
        var t = new Inside(h, RealSite.HIVE, rig.r.owner);
        var work = t.hive();
        BlockPos hive = new BlockPos(0, 1, 1);
        UUID[] id = {null};
        h.startSequence().thenIdle(3).thenExecute(() -> {
            id[0] = id(t);
            t.goesIn(rig.r.core, rig.w);
            work.feed().run();
        }).thenIdle(20).thenExecute(() -> {
            var states = new HashSet<BlockState>();
            for (BlockPos pos : BlockPos.betweenClosed(t.at(0, 0, 0), t.at(1, 2, 1))) {
                var state = t.rooms.getBlockState(pos);
                for (var property : state.getProperties()) if (property.getName().contains("honey")) states.add(state = full(state, property));
                t.rooms.setBlockAndUpdate(pos, state);
            }
            h.assertTrue(states.size() > 1 && t.rooms.getBlockState(t.corner().offset(hive)).getValue(BlockStateProperties.LEVEL_HONEY) == 5, "Not full: " + states);
            h.assertTrue(id(t).equals(id[0]), "Full of honey it is another one");
        }).thenSucceed();
    }
    private static <T extends Comparable<T>> BlockState full(BlockState state, Property<T> property) { return state.setValue(property, property.getPossibleValues().stream().max(Comparator.naturalOrder()).orElseThrow()); }

    /** A crusher that looks another way. All its parts have turned along with it, and in is still where the hopper is. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crushersLookingAnyWay(GameTestHelper h) {
        var rig = rig(h);
        var plan = MultiblockHandler.getByUniqueName(ResourceLocation.parse("immersiveengineering:multiblocks/crusher"));
        Vec3i size = new Vec3i(5, 3, 3);
        BlockPos[] hopper = {null}, power = {null};
        for (var turn : Rotation.values()) {
            boolean across = turn.ordinal() % 2 == 1;
            var t = new Inside(h, across ? new Vec3i(3, 3, 5) : size, rig.r.owner);
            var zero = BlockPos.ZERO.offset(turn == Rotation.CLOCKWISE_90 ? 2 : turn == Rotation.CLOCKWISE_180 ? 4 : 0, 0, turn == Rotation.CLOCKWISE_180 ? 2 : turn == Rotation.COUNTERCLOCKWISE_90 ? 4 : 0);
            for (var part : plan.getStructure(t.home)) t.home.setBlockAndUpdate(t.origin.offset(zero).offset(part.pos().rotate(turn)), part.state().rotate(t.home, BlockPos.ZERO, turn));
            h.assertTrue(plan.createStructure(t.home, t.origin.offset(zero).offset(plan.getTriggerOffset().rotate(turn)), turn.rotate(Direction.SOUTH), rig.r.owner), "It did not form");
            hopper[0] = zero.offset(new BlockPos(2, 2, 1).rotate(turn));
            power[0] = zero.offset(new BlockPos(4, 1, 1).rotate(turn));
            t.goesIn(rig.r.core, rig.w);
            var wanted = new Marks();
            wanted.set(Marks.side(hopper[0], Direction.UP), ITEMS, IN);
            wanted.set(Marks.side(power[0], Direction.UP), POWER, NEVER);
            if (turn == Rotation.NONE) {
                rig.r.ok(act(rig, rig.w, t.stored, "mark", Marks.side(hopper[0], Direction.UP), IN));
                rig.r.ok(act(rig, rig.w, t.stored, "mark", Marks.side(power[0], Direction.UP), POWER * 8 + NEVER));
            }
            h.assertTrue(Arrays.equals(t.stored.marks.save(), wanted.save()), "Turned by " + turn + " it has " + Arrays.toString(t.stored.marks.save()) + ", not " + Arrays.toString(wanted.save()));
            // Its ports are really there.
            for (BlockPos port : List.of(hopper[0], power[0])) h.assertTrue(t.stored.openings(t.rooms).stream().anyMatch(o -> o.pos.equals(t.corner().offset(port)) && o.side == Direction.UP), "No port at " + port + ", turned by " + turn);
        }
        // Built the other way round, its ports are elsewhere.
        var state = AutoRig.block("immersiveengineering:crusher").defaultBlockState();
        var mirrored = state.getProperties().stream().filter(property -> property.getName().equals("mirrored")).findFirst().orElseThrow();
        var one = Shape.of(set(h, new Vec3i(1, 1, 1)), new BlockState[] {state});
        h.assertTrue(!one.id().equals(Shape.of(set(h, new Vec3i(1, 1, 1)), new BlockState[] {state.cycle(mirrored)}).id()), "A mirrored one is taken for the same");
        h.succeed();
    }

    /** The largest box there is, full of machines, and twenty of them in one workshop. The player must not notice when one comes in, when he sets it, or when he turns away and the others follow. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aHugeOneTakesNoTime(GameTestHelper h) {
        var rig = rig(h);
        var size = new Vec3i(Area.MAX_EDGE, Area.MAX_EDGE, Area.MAX_EDGE);
        var at = rig.ground(size);
        for (BlockPos spot : BlockPos.betweenClosed(BlockPos.ZERO, new BlockPos(17, 17, 17)))
            rig.put(at, spot.getX(), spot.getY(), spot.getZ(), AutoRig.block(FACING.get((spot.getX() + spot.getY() * 3 + spot.getZ() * 5) % 4)).defaultBlockState());
        for (int i = 0; i < 20; i++) { // All on the same ground. Only what they look like matters here.
            rig.w.machines.add(new Machine(UUID.randomUUID(), at, Direction.NORTH, ItemStack.EMPTY, new Area(size, 1, GlobalPos.of(rig.r.level.dimension(), rig.r.top), BlockPos.ZERO)));
            rig.w.machines.getLast().openings(rig.r.storage);
        }
        var states = Blueprint.look(rig.r.storage, at, size).states;
        var first = rig.w.machines.getFirst();
        int side = Marks.side(BlockPos.ZERO, Direction.NORTH);
        first.marks.set(side, ITEMS, OUT);
        rig.w.marked(first);
        var steps = Map.<String, Runnable>of("coming in", () -> Shape.of(first, states).begin(rig.r.room, rig.w), "setting a side", () -> Shape.changed(rig.r.room, rig.w, first, rig.r.owner),
                "setting nineteen others", () -> {
                    rig.w.machines.forEach(other -> { if (other != first) other.marks.reset(ITEMS); });
                    rig.r.room.visit(rig.r.owner).marked = first;
                    Shape.leave(rig.r.room, rig.r.owner);
                    h.assertTrue(rig.w.machines.stream().allMatch(set -> set.marks.save().length == 1), "Some have not followed");
                });
        steps.forEach((what, step) -> {
            var times = new long[60];
            for (int i = 0; i < times.length; i++) {
                times[i] = System.nanoTime();
                step.run();
                times[i] = (System.nanoTime() - times[i]) / 1000;
            }
            long once = times[0];
            Arrays.sort(times);
            LogUtils.getLogger().info("SHAPE TIMES 18x18x18 full of machines, {}: {} us, the first time {} us, the best {} us", what, times[30], once, times[0]);
            h.assertTrue(times[0] < 100_000, "Too slow, " + what + ": " + times[0] + " us at best"); // The others also tell what else goes on around here.
        });
        rig.w.machines.clear();
        h.succeed();
    }
}
