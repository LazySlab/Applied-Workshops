package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.AssetTests.Rig;
import dev.appliedworkshops.MoveJournalTests.Crash;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/**
 * Two sets go in and out, also where the other one was, and get surges, marks, a line and something to keep, in any order. Cane grows above them. Then the power
 * fails, and every file is as old as it likes: the index with the bag, the core, each chunk outside and each one in the rooms. Most of the time that is not the last
 * time before a start has found everything in order, so the records of all that has moved since are still there.
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class CrashTests {
    private static final Vec3i SIZE = new Vec3i(18, 2, 2), AROUND = SIZE.offset(2, 2, 2);
    /** The machines are at both ends, in chunks of their own. */
    private static final BlockPos FIRST = BlockPos.ZERO, SECOND = new BlockPos(17, 0, 0), BARREL = new BlockPos(17, 1, 1);
    private static final int SURGES = 24, ORES = 40, ROUNDS = 60, INSIDE = -1;
    /** Above the box, in the first and in the last chunk. */
    private static final List<BlockPos> CROWNS = List.of(new BlockPos(3, 2, 0), new BlockPos(16, 2, 1));
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), CANE = AEItemKey.of(Items.SUGAR_CANE);

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash1(GameTestHelper h) { new Life(h, 1).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash2(GameTestHelper h) { new Life(h, 2).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash3(GameTestHelper h) { new Life(h, 3).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash4(GameTestHelper h) { new Life(h, 4).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash5(GameTestHelper h) { new Life(h, 5).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash6(GameTestHelper h) { new Life(h, 6).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash7(GameTestHelper h) { new Life(h, 7).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash8(GameTestHelper h) { new Life(h, 8).run(); }
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crash9(GameTestHelper h) { new Life(h, 9).run(); }

    /** What waits in the lines of a set. */
    private static Map<String, String> flow(Machine m) {
        var lines = new TreeMap<String, String>();
        if (!m.pending.isEmpty()) lines.put("all", m.pending.toString());
        m.lines.forEach((at, line) -> { if (!line.pending.isEmpty()) lines.put(at.subtract(m.pos).toShortString(), line.pending.toString()); });
        return lines;
    }

    /** Cane that moves have harvested and that machines have made, how much has ever grown, and how much is standing in the rooms. */
    private record Canes(long cut, long made, long grown, long standing) {}

    /** Which of its trips brought a set in, and the marks that it began with in that workshop. */
    private record Entry(int trip, int[] said) {}

    /** All files as they are at one moment, and what has to be in them. */
    private record Moment(String after, long edition, Runnable index, Runnable core, Map<ChunkPos, Runnable> outside, Map<ChunkPos, Runnable> rooms,
                          int[] where, int[] trips, int[][] said, List<LinkedHashMap<Integer, int[]>> latest, String[] surges, Map<UUID, Map<String, String>> flows, Map<GlobalPos, List<Integer>> away, Canes canes) {}

    private static final class Life {
        final GameTestHelper h;
        final long seed;
        final Random random;
        final Rig rig;
        final Crash crash;
        /** Two places outside for the two sets, by lowest corner, and the box around both. */
        final List<BlockPos> places;
        final BoundingBox outside;
        final Blueprint[] looks = new Blueprint[2];
        /** Which of them a machine in the index is. It gets another number each time it goes in. */
        final Map<UUID, Integer> names = new HashMap<>();
        final Map<UUID, Entry> entries = new HashMap<>();
        /** By number of the place, how often each has gone in or out, and what the player has said about it. */
        int[] where = {0, 1};
        final int[] trips = {0, 0};
        int[][] said = {{}, {}};
        /** What he has set last in each workshop for one like it. No other set is, so that is always the same one. The latest change comes last. */
        List<LinkedHashMap<Integer, int[]>> latest = List.of(new LinkedHashMap<>(), new LinkedHashMap<>());
        /** The parts of the rooms that were in use in this round, by chunk. */
        final Map<ChunkPos, BoundingBox> grounds = new LinkedHashMap<>();
        /** See {@link Canes}. All that was harvested or made still waits in the workshops. */
        long cut, made, grown;
        /** Since the power failed the last time, no start has found everything in order. */
        boolean open;
        int steps, refused, older, newer, held, caught, twice, still;

        Life(GameTestHelper h, long seed) {
            this.h = h;
            this.seed = seed;
            random = new Random(seed);
            rig = new Rig(h);
            crash = new Crash(rig);
            rig.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
            rig.room.workshops.add(new Workshop("Other"));
            // Above the barriers around the test, which are closer than that, and each on a level of its own. Where the chunks end is up to the seed as well, or
            // it would depend on where the test happens to be what can be torn apart.
            BlockPos corner = h.absolutePos(new BlockPos(1, 32 + 3 * (int) (seed % 9), 9));
            BlockPos out = corner.offset(Math.floorMod(random.nextInt(16) - corner.getX(), 16), 0, Math.floorMod(random.nextInt(16) - corner.getZ(), 16));
            places = List.of(out, out.south(4));
            outside = BoundingBox.fromCorners(out, out.south(4).offset(SIZE).offset(-1, -1, -1));
        }

        void run() {
            h.startSequence().thenWaitUntil(() -> h.assertTrue(Awake.running(rig.level, outside), "Still asleep")).thenExecute(this::build).thenExecute(this::live).thenSucceed();
        }

        private void build() {
            h.assertTrue(BlockPos.betweenClosedStream(outside).allMatch(rig.level::isEmptyBlock), "No room for the sets");
            for (int i = 0; i < 2; i++) {
                BlockPos at = places.get(i);
                rig.level.setBlockAndUpdate(at, Blocks.FURNACE.defaultBlockState());
                rig.level.setBlockAndUpdate(at.offset(SECOND), (i == 0 ? Blocks.FURNACE : Blocks.BLAST_FURNACE).defaultBlockState());
                for (int x = 1; x < 17; x++) rig.level.setBlockAndUpdate(at.east(x), (i == 0 ? Blocks.OAK_PLANKS : Blocks.BIRCH_PLANKS).defaultBlockState());
                rig.level.setBlockAndUpdate(at.offset(BARREL), Blocks.BARREL.defaultBlockState());
                ((Container) rig.level.getBlockEntity(at)).setItem(0, new ItemStack(Items.IRON_ORE, 3 + i));
                ((Container) rig.level.getBlockEntity(at.offset(SECOND))).setItem(0, new ItemStack(Items.IRON_ORE, 7 + i));
                ((Container) rig.level.getBlockEntity(at.offset(BARREL))).setItem(5, new ItemStack(Items.DIAMOND, 20 + i));
                looks[i] = Blueprint.capture(rig.level, at, SIZE);
            }
            rig.owner.getInventory().add(SoulBoost.items(SURGES));
            rig.shop.remainders.add(new GenericStack(RAW, ORES));
            rig.core.changed();
        }

        private void live() {
            // How many chunks there are to go back in time depends on whether a set gets the same plot again, and with that all that is up to the seed from then on.
            MoveJournalTests.onlyPlots(rig, SIZE, (int) seed - 1);
            for (int round = 0; round < ROUNDS; round++) {
                String name = "Seed " + seed + ", round " + round;
                if (open) still++;
                else crash.settled(name + " before");
                grounds.clear();
                var history = new ArrayList<Moment>();
                history.add(now("nothing"));
                for (int step = random.nextInt(10) + 1; step > 0; step--) {
                    String did = step();
                    steps++;
                    count(name + " after " + history.stream().map(Moment::after).toList() + " and " + did);
                    history.add(now(did));
                }
                fail(name, history);
            }
            System.out.println("AW_CRASH seed " + seed + ": " + ROUNDS + " times the power failed after " + steps + " steps, " + refused + " refused. The core was older than the index "
                    + older + " times and newer " + newer + " times, " + held + " sets had to be kept, " + caught + " sets had marks, " + twice + " times it failed again during the repair, "
                    + "and " + still + " times there were still records from before");
        }

        List<Workshop> shops() { return rig.room.workshops; }
        List<Machine> sets() { return shops().stream().flatMap(w -> w.machines.stream()).toList(); }
        Workshop shop(Machine m) { return shops().stream().filter(w -> w.machines.contains(m)).findFirst().orElseThrow(); }

        // What the player does

        String step() {
            if (random.nextInt(4) == 0) return stone();
            if (random.nextInt(6) == 0) return cane();
            int i = random.nextInt(2);
            if (where[i] != INSIDE) return store(i);
            Machine m = machine(i);
            // Where something was in the way a moment ago. In the world as it was saved, it may still be there.
            for (int at = 0; at < 2; at++) {
                var there = stones(places.get(at));
                if (there.isEmpty() || random.nextInt(3) > 0) continue;
                there.forEach(pos -> rig.level.removeBlock(pos, false));
                int to = at;
                cut += crowns(m).count();
                crash.move(() -> rig.ok(AreaMover.place(rig.core, shop(m), m, rig.owner, places.get(to))));
                arrived(i, at);
                return i + " goes out to " + at + " instead of a stone";
            }
            return i + switch (random.nextInt(11)) {
                case 0, 1, 2 -> leaves(i, m);
                case 3, 4 -> " gets surges" + surges(m, false);
                case 5 -> " loses surges" + surges(m, true);
                case 6, 7 -> " is marked" + mark(i, m);
                case 8, 9 -> line(m);
                default -> adopt(i, m);
            };
        }

        private String store(int i) {
            BlockPos place = places.get(where[i]);
            Workshop shop = shops().get(random.nextInt(2));
            crash.move(() -> rig.ok(AreaMover.store(rig.core, shop, new Selection(rig.level.dimension(), box(place), place), rig.owner)));
            Machine m = shop.machines.get(shop.machines.size() - 1);
            names.put(m.id, i);
            arrived(i, INSIDE);
            begins(i, m);
            entries.put(m.id, new Entry(trips[i], said[i]));
            return i + " goes in";
        }

        /** With what was set last for one like it here, or else in the other workshop, or else for this one. */
        private void begins(int i, Machine m) {
            var known = latest.get(i);
            said[i] = known.isEmpty() ? said[i] : known.getOrDefault(shops().indexOf(shop(m)), known.values().stream().reduce((first, last) -> last).orElseThrow());
            h.assertTrue(Arrays.equals(m.marks.save(), said[i]), "Seed " + seed + ": set " + i + " begins with marks " + Arrays.toString(m.marks.save()) + ", not " + Arrays.toString(said[i]));
        }

        private String leaves(int i, Machine m) {
            int to = random.nextInt(2);
            BlockPos place = places.get(to);
            boolean home = m.area.home().pos().equals(place) && random.nextBoolean(), free = where[1 - i] != to && stones(place).isEmpty();
            Component[] error = {null};
            long crop = crowns(m).count();
            crash.move(() -> error[0] = home ? AreaMover.putBack(rig.core, shop(m), m, rig.owner) : AreaMover.place(rig.core, shop(m), m, rig.owner, place));
            h.assertTrue((error[0] == null) == free, "Seed " + seed + ": set " + i + " to place " + to + ", which is " + (free ? "free" : "taken") + ": " + error[0]);
            if (!free) {
                refused++;
                return " does not fit at " + to;
            }
            cut += crop;
            arrived(i, to);
            return " goes out to " + to;
        }

        private void arrived(int i, int at) {
            where[i] = at;
            trips[i]++;
        }

        private String surges(Machine m, boolean out) {
            var menu = rig.owner.containerMenu;
            var bag = rig.owner.getInventory();
            int slot = 1 + Area.place(List.of(FIRST, SECOND, BARREL).get(random.nextInt(3)));
            if (!out) {
                var stack = bag.items.stream().filter(SoulBoost::isSurge).findFirst().orElse(null);
                if (stack == null) return ", but none are left";
                menu.setCarried(stack.split(1 + random.nextInt(8)));
            }
            var error = CoreActions.execute(rig.owner, rig.core, "surge", shop(m).id, slot, out ? 2 : random.nextInt(2), m.id.toString());
            bag.placeItemBackInInventory(menu.getCarried());
            menu.setCarried(ItemStack.EMPTY);
            if (error != null) refused++;
            return ", now " + surges(m);
        }

        private String mark(int i, Machine m) {
            BlockPos spot = List.of(FIRST, SECOND, BARREL).get(random.nextInt(3));
            int side = Area.place(spot) << 3 | random.nextInt(6);
            var error = random.nextInt(8) == 0 ? CoreActions.execute(rig.owner, rig.core, "marks", shop(m).id, 0, 0, m.id.toString())
                    : CoreActions.execute(rig.owner, rig.core, "mark", shop(m).id, side, random.nextInt(5), m.id.toString());
            said[i] = m.marks.save();
            int shop = shops().indexOf(shop(m));
            if (error != null) refused++;
            else if (said[i].length == 0) latest.get(i).remove(shop);
            else {
                latest.get(i).remove(shop); // It goes to the end.
                latest.get(i).put(shop, said[i]);
            }
            return ", now " + Arrays.toString(said[i]);
        }

        /** An order that did not fit in at once, or what is left of it when nobody wants it any more. */
        private String line(Machine m) {
            var line = (switch (random.nextInt(3)) {
                case 0 -> m.whole;
                case 1 -> m.line(FIRST);
                default -> m.line(SECOND);
            }).pending;
            boolean back = random.nextInt(3) == 0;
            var rest = shop(m).remainders;
            var from = back ? line : rest;
            var all = from.stream().filter(stack -> stack.what().equals(RAW)).findFirst().orElse(null);
            if (all == null) return " waits for nothing";
            from.remove(all);
            long some = 1 + random.nextInt((int) all.amount());
            if (some < all.amount()) from.add(new GenericStack(RAW, all.amount() - some));
            (back ? rest : line).add(new GenericStack(RAW, some));
            rig.core.changed();
            return back ? " gives back " + some : " waits for " + some;
        }

        private String adopt(int i, Machine m) {
            Workshop from = shop(m), to = shops().get(random.nextInt(2));
            var error = CoreActions.execute(rig.owner, rig.core, "adopt", to.id, 0, 0, m.id.toString());
            if (error != null) refused++;
            if (from != to && said[i].length == 0) begins(i, m);
            return " is for workshop " + shops().indexOf(shop(m));
        }

        /** Somebody builds where a set could go, and takes it away again. */
        private String stone() {
            int at = random.nextInt(2);
            if (where[0] == at || where[1] == at) return "nothing";
            var there = stones(places.get(at));
            if (there.isEmpty()) rig.level.setBlockAndUpdate(places.get(at).east(random.nextInt(18)), Blocks.STONE.defaultBlockState());
            else there.forEach(pos -> rig.level.removeBlock(pos, false));
            return (there.isEmpty() ? "stone at " : "no stone at ") + at;
        }

        /** It grows above a set in the rooms, or some machine makes it. */
        private String cane() {
            var free = sets().stream().flatMap(m -> CROWNS.stream().map(m.pos::offset)).filter(rig.storage::isEmptyBlock).toList();
            if (free.isEmpty() || random.nextInt(3) == 0) {
                int some = 1 + random.nextInt(3);
                shops().get(random.nextInt(2)).giveBack(CANE, some);
                made += some;
                rig.core.changed();
                return some + " cane made";
            }
            rig.storage.setBlock(free.get(random.nextInt(free.size())), Blocks.SUGAR_CANE.defaultBlockState(), Block.UPDATE_CLIENTS);
            grown++;
            return "cane grows";
        }
        private Stream<BlockPos> crowns(Machine m) { return CROWNS.stream().map(m.pos::offset).filter(this::isCane); }
        private boolean isCane(BlockPos pos) { return rig.storage.getBlockState(pos).is(Blocks.SUGAR_CANE); }

        // The files

        private Moment now(String after) {
            var list = crash.index();
            var alone = new RoomStore();
            alone.add(rig.room);
            var file = alone.save(new CompoundTag()); // The way it is written, but without the rooms of all the other tests.
            var bag = rig.owner.getInventory().items.stream().map(ItemStack::copy).toList();
            Runnable index = () -> {
                list.run();
                Room read = RoomStore.read(file.copy()).byId(rig.room.id);
                h.assertTrue(read != null && read.edition == rig.room.edition, "The index cannot be read");
                for (int w = 0; w < 2; w++) {
                    Workshop shop = shops().get(w), then = read.workshops.get(w);
                    shop.machines.clear();
                    shop.machines.addAll(then.machines);
                    shop.remainders.clear();
                    shop.remainders.addAll(then.remainders);
                    shop.sent.clear();
                    shop.sent.addAll(then.sent);
                }
                rig.room.away.clear();
                rig.room.away.putAll(read.away);
                rig.room.known.clear();
                rig.room.known.putAll(read.known);
                for (int i = 0; i < bag.size(); i++) rig.owner.getInventory().items.set(i, bag.get(i).copy());
            };
            for (Machine m : sets()) split(BoundingBox.fromCorners(plot(m), plot(m).offset(AROUND).offset(-1, -1, -1))).forEach(grounds::putIfAbsent);
            var flows = sets().stream().collect(Collectors.toMap(m -> m.id, CrashTests::flow));
            var surges = new String[] {"{}", "{}"};
            for (Machine m : sets()) surges[names.get(m.id)] = surges(m);
            return new Moment(after, rig.room.edition, index, crash.core(), files(rig.level, split(outside)), files(rig.storage, grounds),
                    where.clone(), trips.clone(), said.clone(), latest.stream().map(LinkedHashMap::new).toList(), surges, flows, away(), new Canes(cut, made, grown, standing()));
        }

        private Map<ChunkPos, Runnable> files(ServerLevel level, Map<ChunkPos, BoundingBox> parts) {
            var files = new HashMap<ChunkPos, Runnable>();
            parts.forEach((chunk, box) -> files.put(chunk, crash.place(level, AreaRules.min(box), Selection.size(box))));
            return files;
        }

        private void fail(String name, List<Moment> history) {
            int index = random.nextInt(history.size()), core = random.nextInt(history.size());
            Moment then = history.get(index), late = history.get(core);
            var ages = new ArrayList<Integer>();
            var chunks = new LinkedHashMap<ChunkPos, Runnable>();
            var saved = new HashMap<ChunkPos, Moment>();
            for (ChunkPos chunk : split(outside).keySet()) {
                int age = random.nextInt(history.size());
                ages.add(age);
                saved.put(chunk, history.get(age));
                chunks.put(chunk, history.get(age).outside.get(chunk));
            }
            ages.add(-1);
            var bays = new LinkedHashMap<ChunkPos, Runnable>();
            grounds.forEach((chunk, box) -> {
                int age = random.nextInt(history.size());
                ages.add(age);
                // Nobody had been there yet.
                bays.put(chunk, history.get(age).rooms.getOrDefault(chunk, crash.nothing(rig.storage, AreaRules.min(box), Selection.size(box))));
            });
            chunks.values().forEach(Runnable::run);
            bays.values().forEach(Runnable::run);
            then.index.run();
            late.core.run();
            var stones = Set.copyOf(stones(null));
            name += ", did " + history.stream().map(Moment::after).toList() + ", index " + index + ", core " + core + ", chunks outside and inside " + ages;
            var records = crash.records();
            var order = MoveJournalTests.saves(crash);
            h.assertTrue(rig.core.room() == rig.room, name + ": the core has lost its room");
            boolean further = late.edition > then.edition;
            if (further) newer++;
            else if (late.edition < then.edition) older++;
            check(name, then, further ? late : then, stones);
            boolean safe = kept(0) != null || kept(1) != null;
            if (safe || !crash.records().isEmpty() && random.nextInt(3) == 0) {
                // The power fails again before all of the repair is on disk. What is in safekeeping goes first, then the index, then the chunks where a half of that
                // had stood, and then all else. The records are the last to change.
                twice++;
                var repaired = now("repaired");
                var again = new ArrayList<String>();
                boolean indexed = file(again, then.index, repaired.index, true), rest = indexed || !safe;
                if (!indexed || random.nextBoolean()) crash.restore(records);
                var first = new HashSet<ChunkPos>();
                for (int i = 0; i < 2; i++) {
                    if (kept(i) == null) continue;
                    int set = i;
                    // Had it been standing there, as the index has it, when that chunk was saved?
                    var parts = parts(i, places.get(then.where[i])).stream().collect(Collectors.partitioningBy(chunk -> saved.get(chunk).trips[set] == then.trips[set]));
                    h.assertTrue(parts.get(true).stream().allMatch(half -> parts.get(false).stream().allMatch(other -> order.indexOf(half) < order.indexOf(other))),
                            name + ": half of set " + i + " had stood in " + parts.get(true) + ", but the chunks are saved as " + order);
                    first.addAll(parts.get(true));
                }
                again.add("halves");
                for (ChunkPos chunk : first) rest &= file(again, chunks.get(chunk), repaired.outside.get(chunk), indexed);
                again.add("rest");
                boolean may = rest;
                file(again, late.core, repaired.core, may);
                chunks.forEach((chunk, old) -> { if (!first.contains(chunk)) file(again, old, repaired.outside.get(chunk), may); });
                bays.forEach((chunk, old) -> file(again, old, repaired.rooms.get(chunk), may));
                name += ", and then again with " + again;
                crash.restart();
                h.assertTrue(rig.core.room() == rig.room, name + ": the core has lost its room");
                check(name, then, further ? late : then, stones);
            }
            open = !safe && random.nextInt(4) > 0;
            if (!open) crash.settled(name);
            tidyUp(name, then);
        }

        private boolean file(List<String> told, Runnable old, Runnable repaired, boolean may) {
            boolean late = may && random.nextBoolean();
            told.add(late ? "new" : "old");
            (late ? repaired : old).run();
            return late;
        }

        private void check(String name, Moment then, Moment last, Set<BlockPos> stones) {
            // What the index has seen harvested and the core has seen made is still on its way. What has grown since may stand, be on its way or be gone with its chunk,
            // but is not there twice.
            long waits = canes(), least = then.canes.cut + last.canes.made, most = least + then.canes.standing + grown - then.canes.grown;
            h.assertTrue(waits >= least && waits + standing() <= most, name + ": " + waits + " cane on the way and " + standing()
                    + " standing, but it has to be " + least + " at least and all in all no more than " + most);
            made = last.canes.made;
            cut = waits - made;
            count(name);
            h.assertTrue(sets().size() == Arrays.stream(then.where).filter(at -> at == INSIDE).count(), name + ": " + sets().size() + " sets listed");
            var full = new ArrayList<BoundingBox>();
            var used = new HashSet<ChunkPos>();
            for (int i = 0; i < 2; i++) {
                int at = then.where[i];
                Machine m = machine(i);
                h.assertTrue((m != null) == (at == INSIDE), name + ": set " + i + " is not where the index had it");
                if (m == null) {
                    BlockPos place = places.get(at);
                    if (kept(i) != null) {
                        h.assertTrue(stones.stream().anyMatch(box(place)::isInside), name + ": nothing was in the way of set " + i);
                        continue;
                    }
                    h.assertTrue(stands(i, rig.level, place), name + ": set " + i + " is not at place " + at);
                    full.add(box(place));
                    continue;
                }
                split(m.box().inflatedBy(1)).keySet().forEach(used::add);
                h.assertTrue(kept(i) == null && stands(i, rig.storage, m.pos), name + ": set " + i + " is not in its room");
                h.assertTrue(Arrays.equals(m.marks.save(), then.said[i]), name + ": set " + i + " has marks " + Arrays.toString(m.marks.save()) + ", not " + Arrays.toString(then.said[i]));
                h.assertTrue(surges(m).equals(then.surges[i]), name + ": set " + i + " has surges " + surges(m) + ", not " + then.surges[i]);
                if (!m.marks.isEmpty()) caught++;
                // The core may never have heard of it, or have seen it leave. Then nothing waits for it.
                var known = last.flows.getOrDefault(m.id, Map.of());
                h.assertTrue(flow(m).equals(known), name + ": set " + i + " has " + flow(m) + ", not " + known);
            }
            var out = new HashMap<>(then.away);
            for (int i = 0; i < 2; i++) if (kept(i) != null) out.remove(GlobalPos.of(rig.level.dimension(), places.get(then.where[i]))); // The index had it there, but it is not.
            h.assertTrue(away().equals(out), name + ": remembered " + away() + " for sets that are out, not " + out);
            for (int i = 0; i < 2; i++) for (int at = 0; at < 2; at++) if (then.where[i] == INSIDE && then.where[1 - i] != at)
                h.assertTrue(!away().containsKey(GlobalPos.of(rig.level.dimension(), places.get(at))), name + ": still remembers one at place " + at + ", where none is");
            BlockPos.betweenClosedStream(outside).filter(pos -> full.stream().noneMatch(box -> box.isInside(pos))).forEach(pos ->
                    h.assertTrue(stones.contains(pos) ? rig.level.getBlockState(pos).is(Blocks.STONE) : rig.level.isEmptyBlock(pos), name + ": " + rig.level.getBlockState(pos) + " outside at " + pos));
            grounds.forEach((chunk, box) -> { if (!used.contains(chunk)) h.assertTrue(BlockPos.betweenClosedStream(box).allMatch(rig.storage::isEmptyBlock), name + ": something is left in the rooms at " + chunk); });
        }

        /** Whoever had no place gets one, and the next round begins. */
        private void tidyUp(String name, Moment then) {
            stones(null).forEach(pos -> rig.level.removeBlock(pos, false));
            where = then.where.clone();
            said = then.said.clone();
            latest = then.latest.stream().map(LinkedHashMap::new).toList();
            var kept = new UUID[] {kept(0), kept(1)};
            if (kept[0] != null || kept[1] != null) crash.move(() -> MachineRecovery.retry(rig.storage, rig.core, rig.room)); // All of them at once.
            for (int i = 0; i < 2; i++) {
                if (kept[i] == null) continue;
                held++;
                // The index had it outside. If it went in after that, it cannot go back, so it stays in the workshop that it went to, as it began there. Or else it
                // is one that left and never arrived, with the marks that it had then.
                var entry = entries.get(kept[i]);
                if (entry.trip > then.trips[i]) said[i] = entry.said;
                Machine m = machine(i);
                h.assertTrue(m != null && kept(i) == null && stands(i, rig.storage, m.pos), name + ": set " + i + " is still kept");
                h.assertTrue(Arrays.equals(m.marks.save(), said[i]), name + ": set " + i + " was kept with marks " + Arrays.toString(m.marks.save()) + ", not " + Arrays.toString(said[i]));
                where[i] = INSIDE;
                count(name + ", and set " + i + " was kept");
            }
        }

        // What is there

        /** Nothing lost and nothing doubled. */
        private void count(String when) {
            int bag = rig.owner.getInventory().items.stream().filter(SoulBoost::isSurge).mapToInt(ItemStack::getCount).sum(), installed = sets().stream().mapToInt(Machine::installed).sum();
            h.assertTrue(bag + installed == SURGES, when + ": " + bag + " surges in the bag and " + installed + " installed");
            h.assertTrue(sets().stream().flatMap(m -> m.boosts.stream()).allMatch(boost -> boost.surges >= 0 && boost.surges <= SoulBoost.MAX), when + ": too many in one block");
            h.assertTrue(rig.owner.containerMenu.getCarried().isEmpty(), when + ": something hangs on the mouse");
            long lines = sets().stream().flatMap(m -> m.queued().stream()).mapToLong(GenericStack::amount).sum(), rest = back(RAW);
            h.assertTrue(lines + rest == ORES, when + ": " + lines + " ores in line and " + rest + " on their way back");
            h.assertTrue(canes() == cut + made, when + ": " + canes() + " cane on the way, but " + cut + " harvested and " + made + " made");
        }
        private long canes() { return back(CANE); }
        private long back(AEItemKey key) { return shops().stream().flatMap(w -> w.remainders.stream()).filter(stack -> stack.what().equals(key)).mapToLong(GenericStack::amount).sum(); }
        private long standing() { return grounds.values().stream().flatMap(BlockPos::betweenClosedStream).filter(this::isCane).count(); }

        private Machine machine(int i) {
            var found = sets().stream().filter(m -> names.get(m.id) == i).toList();
            h.assertTrue(found.size() < 2, "Seed " + seed + ": set " + i + " is listed twice");
            return found.isEmpty() ? null : found.get(0);
        }
        private UUID kept(int i) { return names.keySet().stream().filter(id -> names.get(id) == i && MachineRecovery.holds(rig.storage, id)).findFirst().orElse(null); }
        private boolean stands(int i, ServerLevel level, BlockPos corner) {
            var there = Blueprint.capture(level, corner, SIZE);
            return Arrays.equals(there.states, looks[i].states) && there.tiles.equals(looks[i].tiles);
        }
        /** The chunks that get a block of this set when it stands there. */
        private List<ChunkPos> parts(int i, BlockPos corner) {
            return BlockPos.betweenClosedStream(box(corner)).filter(pos -> {
                var at = pos.subtract(corner);
                return !looks[i].states[at.getX() + SIZE.getX() * (at.getY() + SIZE.getY() * at.getZ())].isAir();
            }).map(ChunkPos::new).distinct().toList();
        }
        /** In the way at this place, or at any. */
        private List<BlockPos> stones(BlockPos place) {
            return BlockPos.betweenClosedStream(place == null ? outside : box(place)).filter(pos -> rig.level.getBlockState(pos).is(Blocks.STONE)).map(BlockPos::immutable).toList();
        }
        private Map<GlobalPos, List<Integer>> away() {
            return rig.room.away.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> Arrays.stream(entry.getValue().sides()).boxed().toList()));
        }
        private static String surges(Machine m) {
            return m.boosts.stream().filter(boost -> boost.surges > 0).collect(Collectors.toMap(boost -> boost.at.subtract(m.pos).toShortString(), boost -> boost.surges, Integer::sum, TreeMap::new)).toString();
        }
        private static BoundingBox box(BlockPos corner) { return BoundingBox.fromCorners(corner, corner.offset(SIZE).offset(-1, -1, -1)); }
        private static BlockPos plot(Machine m) { return m.pos.offset(-1, -1, -1); }
        /** What is in each chunk, because that is a file of its own. */
        private static Map<ChunkPos, BoundingBox> split(BoundingBox box) {
            var parts = new LinkedHashMap<ChunkPos, BoundingBox>();
            ChunkPos.rangeClosed(new ChunkPos(box.minX() >> 4, box.minZ() >> 4), new ChunkPos(box.maxX() >> 4, box.maxZ() >> 4)).forEach(chunk -> parts.put(chunk, new BoundingBox(
                    Math.max(box.minX(), chunk.getMinBlockX()), box.minY(), Math.max(box.minZ(), chunk.getMinBlockZ()), Math.min(box.maxX(), chunk.getMaxBlockX()), box.maxY(), Math.min(box.maxZ(), chunk.getMaxBlockZ()))));
            return parts;
        }
    }
}
