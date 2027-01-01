package dev.appliedworkshops;

import appeng.api.networking.IGrid;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.capabilities.Capabilities.ItemHandler;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/** Identity, address and routing metadata. Contents live in the original machine, never in this index. */
public final class Machine extends Boost {
    public static final ResourceKey<Level> ROOMS = ResourceKey.create(Registries.DIMENSION, AppliedWorkshops.id("rooms"));
    public final UUID id;
    public final BlockPos pos;
    public final Direction front;
    public final ItemStack icon;
    final boolean reviewed;
    /** Null for a single block. An installation's pos is its lowest corner, and the block there may even be air. */
    final @Nullable Area area;
    /** All that soul surges and clickers are installed in: first the machine itself, or the block that an installation was picked by, and then others in there. */
    final List<Boost> boosts = new ArrayList<>(List.of(this));
    /** Clickers that cannot be read, most likely because their mod is gone, each with its wand and just as it was saved. They wait in there for its return. */
    final List<CompoundTag> kept = new ArrayList<>();
    /** How many ticks of all these the last soul still pays for. */
    int soulTime;
    /** The structures that stand in an installation, looked up again every second if anybody asks. Null while not all of it is loaded. */
    transient Supplier<List<Selection>> wholes;
    transient long wholesUntil;
    /** What may go in and come out where, in an installation. */
    final Marks marks = new Marks();
    /** What {@link CoreSnapshot} shows of all that, and until when that will do. */
    transient CompoundTag sides;
    transient long sidesUntil;
    private final List<ChunkPos> chunks;
    private transient ServerLevel openedIn;
    /** Since when we have looked after it, and since when it could have worked as well. */
    transient long since, able;
    private transient List<Opening> openings = List.of(), passing = List.of();
    /** Blocks that hold something the openings do not tell about: bees, what lies in a feeder, and what is on a stand for all to see. */
    transient List<BlockPos> holders = List.of();
    private transient long reopen;
    private transient List<Opening> grouped;
    private transient Collection<List<Opening>> together;
    private transient List<Opening> counted;
    private transient Map<BlockPos, BoundingBox> makers = Map.of();
    /** All of it. In an installation only what none of the machines takes by itself waits here, and is shared out. */
    final Part whole;
    /** The machines in an installation, by their main block, and those of them that are there right now. */
    final Map<BlockPos, Part> lines = new LinkedHashMap<>();
    private transient List<Part> parts = List.of(), inlets = List.of();
    /** Those that goods go into, by what kind of machine they are. */
    transient Map<Object, List<Part>> kinds = Map.of();
    /** See {@link #unset}. */
    private transient boolean unset;
    /** What is done and lies in there while an order waits for it, but none of the ways out that are open leads to it. */
    @Nullable transient AEKey caught;
    /** What waits for all of it, see {@link #whole}. */
    public final List<GenericStack> pending;
    int[] pressTargets; // Optional per-stack lane/slot for a split inscriber's pending handoff.
    // Count only the outer ingredients inserted by a processing handoff, never preinstalled tools.
    int[] pressLoans;
    /** Slots still holding ingredients we delivered, by {@link FedSlots#port side} and slot. */
    final Map<Integer, Map<Integer, AEKey>> fed = new HashMap<>();
    /** What went in and does not show there. Counted again after a restart. */
    final transient List<Unseen> unseen = new ArrayList<>();
    /** Where it takes in what a supply brings without naming a side, or what {@link Intake#find} says instead. */
    final transient Map<AEKey, Integer> entrances = new HashMap<>();
    /** FE a tick that it was given over the last second, and what has been given since. */
    transient long draws, drawn;
    /** How much of that was power of the ME network, over the last second and since. */
    transient long lends, lent;
    /** It takes FE, has next to none left and gets none either. */
    transient boolean flat;
    /**
     * What was in its batteries once they had last been filled up in this tick and in the one before, or nothing while it rests. And how much of that
     * it used in the last tick that it worked. With surges that is one of many, and the batteries are filled up after each of them.
     */
    transient long charge, lately, uses;
    /** Which machine of an installation is next, and how many batches have been shared out so far. */
    transient int turn, round;
    /** Which kinds of them take all that an order asks for, until when we believe those that do not, and until when we no longer wait for one that cannot tell. */
    final transient Table<AEItemKey, Object, Intake.Answer> answers = HashBasedTable.create();
    final transient Map<AEItemKey, Long> asked = new HashMap<>();
    final transient Table<AEItemKey, Object, Long> others = HashBasedTable.create();
    /** What the plain furnaces in an installation do not cook, by the kind of them, and the recipes that say so. */
    private final transient Table<AEItemKey, Object, Boolean> useless = HashBasedTable.create();
    private transient RecipeManager recipes;
    /** What all the pedestals in an installation stand around, if the player lets items into both and has not said which. */
    transient @Nullable Part middle;
    /** Until when nothing goes in or comes out, except for what has begun: the player may still be clicking his way to what he wants. */
    transient long pausedUntil;
    /** What there is to be found in here, and until when that will do. */
    transient MachineContents shown;
    transient long shownUntil;
    /** What the bees in here are called. To find that out one has to make them, so it is remembered as long as they stay in. */
    transient Map<CustomData, Component> bees = Map.of();
    /** A product the network had no room for at all when we last came by; see {@link Routing#stuck}. */
    transient GenericStack unsent;
    transient long unsentUntil;

    public Machine(BlockPos pos, Direction front, ItemStack icon) { this(UUID.randomUUID(), pos, front, icon, null); }
    Machine(UUID id, BlockPos pos, Direction front, ItemStack icon, @Nullable Area area) {
        super(area == null ? pos : pos.offset(area.main()));
        this.id = id;
        this.pos = pos.immutable();
        this.front = front;
        this.icon = icon.isEmpty() ? ItemStack.EMPTY : new ItemStack(icon.getItem());
        this.area = area;
        whole = new Part(this, main());
        pending = whole.pending;
        // What we know about one block says nothing about the others standing next to it.
        this.reviewed = area == null && MachinePolicy.reviewed(this.icon);
        var box = box().inflatedBy(1);
        this.chunks = ChunkPos.rangeClosed(new ChunkPos(box.minX() >> 4, box.minZ() >> 4), new ChunkPos(box.maxX() >> 4, box.maxZ() >> 4)).toList();
    }
    /** All that changes while it works. */
    void goOnFrom(Machine then, Provider lookup) {
        soulTime = then.soulTime;
        dismiss();
        pending.addAll(then.pending);
        then.lines.values().forEach(line -> line(line.at.subtract(then.pos)).pending.addAll(line.pending));
        pressTargets = then.pressTargets;
        pressLoans = then.pressLoans;
        fed.clear();
        fed.putAll(then.fed);
        // Which wands there are only the index can tell, as it is saved along with the players' bags. But what is left in them changes with every click.
        for (var later : then.kept) {
            var put = later.getUUID("Put");
            for (var boost : boosts) if (put.equals(boost.put)) RoomStore.known(lookup, later.getCompound("Wand")).ifPresent(wand -> boost.wand = wand);
            for (var entry : kept) if (entry.hasUUID("Put") && put.equals(entry.getUUID("Put"))) entry.put("Wand", later.getCompound("Wand").copy());
        }
    }
    /** The block that stands for the whole machine. */
    BlockPos main() { return at; }
    /** One more block that something is installed in. */
    Boost boost(BlockPos at) {
        var boost = new Boost(at);
        boosts.add(boost);
        return boost;
    }
    int installed() { return boosts.stream().mapToInt(boost -> boost.surges).sum(); }
    /** All that it is sped up with, which goes back to the player along with it. */
    List<ItemStack> fittings() {
        var all = new ArrayList<ItemStack>();
        if (SoulBoost.SOULS && installed() > 0) all.add(SoulBoost.items(installed())); // Without the mod there is nothing to hand out.
        for (var boost : boosts) for (var part : List.of(boost.clicker, boost.wand)) if (!part.isEmpty()) all.add(part.copy());
        return all;
    }
    /** Somebody has put some in or taken some out. */
    void tidy() {
        boosts.removeIf(boost -> boost != this && boost.surges == 0 && boost.clicker.isEmpty());
        shown = null;
        sides = null;
    }
    int bays() { return area == null ? 1 : area.bays(); }
    BoundingBox box() {
        return area == null ? new BoundingBox(pos) : BoundingBox.fromCorners(pos, pos.offset(area.size()).offset(-1, -1, -1));
    }
    /** Every chunk this machine or its ports reach into. */
    List<ChunkPos> chunks() { return chunks; }
    /** Never load the room ourselves: a machine is only served while all of it is there. */
    boolean loaded(ServerLevel level) {
        for (ChunkPos chunk : chunks) if (!level.hasChunk(chunk.x, chunk.z)) return false;
        return true;
    }
    /** Looked at again every five seconds, as crops give way. A multiblock takes a few ticks to come together, and nobody should wait that long for its ports. */
    List<Opening> openings(ServerLevel level) {
        long time = level.getGameTime();
        if ((openedIn != level || time >= reopen) && (area == null || loaded(level))) {
            openings = Opening.find(level, this, openedIn == level ? openings : List.of());
            if (openedIn != level) since = time;
            openedIn = level;
            reopen = time + 100 - Math.floorMod(time + id.hashCode(), 100); // Not all of them in the same tick.
            if (area != null && time < since + 60) reopen = Math.min(reopen, time + 10);
            sort(level, time);
            if (area == null && loaded(level)) entrances.entrySet().removeIf(entry -> entry.getValue() < 0
                    || !Intake.stays(this, openings.get(entry.getValue()), entry.getKey()));
        }
        return openings;
    }
    /** Those of them that goods pass through. In an installation that is up to the player. One at least, as something may still be in line for it. */
    List<Opening> passing(ServerLevel level) {
        openings(level);
        return passing;
    }
    /**
     * Whether an installation still waits for the player to say what it gives. Until then it gets nothing to do, nor any power. If nothing could be taken out
     * of it anywhere, he has nothing to say.
     */
    boolean unset(ServerLevel level) {
        openings(level);
        // A multiblock takes a few ticks to come together. Before that nobody can tell, and with power it would use up all that it has brought along.
        return unset || area != null && level.getGameTime() < since + 60 && openings.stream().noneMatch(o -> (o.offers & 42) != 0);
    }
    /** Whether the player is to hear of that. Right after a restart not every block may be up again, and he has seen to it long ago. */
    boolean asks(ServerLevel level) {
        openings(level);
        return unset && !(marks.names(42) && level.getGameTime() < since + 60);
    }
    /** Halfway between two of those. */
    void look(CoreBlockEntity core, ServerLevel level, Workshop w) {
        if (Math.floorMod(level.getGameTime() + id.hashCode(), 100) != 50 || !loaded(level)) return;
        for (Part part : parts(level)) part.look(level, w);
        caught = caught(core, level, w);
        // Where nothing passes nobody else would notice that what we had put in is gone.
        if (area != null) for (var o : openings) FedSlots.refresh(core, this, o);
    }
    /** Something is in there that nothing becomes of. */
    boolean stalls(long now) { return caught != null || whole.stalls(now) || lines.values().stream().anyMatch(line -> line.stalls(now)); }
    /** Only after a minute in which nothing has moved. The way out may be the front of a furnace, where there is nothing but coal. */
    private @Nullable AEKey caught(CoreBlockEntity core, ServerLevel level, Workshop w) {
        if (w.made.isEmpty() || whole.still(level) < 1200 || !(core.network().grid() instanceof IGrid grid)) return null;
        var orders = grid.getCraftingService();
        return w.made.stream().filter(key -> !w.fed.contains(key) && orders.isRequesting(key) && shows(level, key) && openings.stream().noneMatch(o -> o.gives(w, key))).findFirst().orElse(null);
    }
    /** In what works there. What is in a chest or on a stand may be the player's own. */
    private boolean shows(ServerLevel level, AEKey key) {
        var works = openings.stream().filter(o -> !o.stores && !o.shows).toList();
        return works.stream().anyMatch(o -> FedSlots.stored(o, key) > 0) || key instanceof AEItemKey item && works.stream().map(o -> o.pos).distinct()
                .anyMatch(at -> level.getCapability(ItemHandler.BLOCK, at, null) instanceof IItemHandler items && IntStream.range(0, items.getSlots()).anyMatch(slot -> item.matches(items.getStackInSlot(slot))));
    }
    /** Finds out which opening leads to which machine. */
    private void sort(ServerLevel level, long time) {
        if (area == null) {
            whole.opens(openings);
            for (var o : openings) o.part = whole;
            whole.kind = null; // An upgrade may have put another block there.
            whole.door = openings.getFirst();
            parts = inlets = List.of(whole);
            passing = openings;
            return;
        }
        whole.openings = openings;
        var found = new LinkedHashMap<BlockPos, List<Opening>>();
        for (var o : openings) {
            o.part = null;
            if (maker(o.pos) instanceof BlockPos maker) found.computeIfAbsent(maker, any -> new ArrayList<>()).add(o);
        }
        found.forEach((at, leading) -> {
            var part = lines.computeIfAbsent(at, any -> new Part(this, at));
            part.opens(List.copyOf(leading));
            part.kind = Routing.kind(level, at);
            part.orphaned = 0;
            for (var o : leading) o.part = part;
        });
        open();
        parts = found.keySet().stream().map(lines::get).filter(part -> !part.openings.getFirst().stores).toList();
        for (var line : List.copyOf(lines.values())) {
            if (found.containsKey(line.at)) continue;
            line.opens(List.of());
            // A multiblock takes a moment to come together, and then speaks for its parts. If it never does, let anybody have that.
            if (line.orphaned == 0) line.orphaned = time;
            var heir = maker(line.at) instanceof BlockPos maker ? lines.get(maker) : time - line.orphaned >= 200 ? whole : null;
            if (heir != null) {
                heir.pending.addAll(line.pending);
                line.pending.clear();
            }
            if (line.pending.isEmpty()) lines.remove(line.at);
        }
    }
    /** What may pass now that the player has had his say. */
    private void open() {
        for (var o : openings) {
            o.spot = Marks.side(o.pos.subtract(pos), o.side);
            o.passes = o.offers & marks.allows(o.spot);
        }
        passing = openings.stream().filter(o -> (o.passes & 63) != 0).toList();
        if (passing.isEmpty()) passing = openings.stream().limit(1).toList();
        unset = openings.stream().noneMatch(o -> (o.passes & 42) != 0) && openings.stream().anyMatch(o -> (o.offers & 42) != 0);
        lines.values().forEach(part -> part.door = null);
        var into = new ArrayList<Part>();
        for (var o : openings) {
            if ((o.passes & 21) == 0 || o.part.door != null) continue;
            o.part.door = o;
            into.add(o.part);
        }
        inlets = into;
        kinds = into.stream().collect(Collectors.groupingBy(part -> part.kind));
        // Pedestals are all alike, but there is only one of what they stand around. Next to some altars there are vessels as well.
        var in = openings.stream().filter(o -> (o.passes & 1) != 0 && !o.stores && !marks.picks(o.spot, AEKeyType.items())).toList();
        var single = in.stream().filter(o -> !o.shows).map(o -> o.part).distinct().collect(Collectors.groupingBy(part -> part.kind)).values().stream().filter(alike -> alike.size() == 1).toList();
        middle = single.size() == 1 && in.stream().anyMatch(o -> o.shows) ? single.getFirst().getFirst() : null;
    }
    /** An upgrade has been put in, so it may take other things from now on. */
    void improved() {
        reopen = 0;
        reconsider();
    }
    /** Whoever had no use for something may have by now. */
    void reconsider() { queues().forEach(part -> part.known.reconsider()); }
    /** The player has said something else. Who takes what has to be found out once more. */
    void marked() {
        open();
        answers.clear();
        others.clear();
        sides = null;
        reconsider();
    }
    /** The machines in here, each with a line of its own. The one that an installation was picked by comes first. */
    List<Part> parts(ServerLevel level) {
        openings(level);
        if (whole.kind == null && area == null && loaded(level)) whole.kind = Routing.kind(level, pos);
        return parts;
    }
    /** All that goods go into, chests as well. */
    List<Part> inlets(ServerLevel level) {
        parts(level);
        return paused(level) ? List.of() : inlets;
    }
    boolean paused(ServerLevel level) { return level.getGameTime() < pausedUntil; }
    /** Where one of several machines gets what is shared out, it is another one each time. */
    List<Opening> inTurn(List<Opening> ways) {
        var parts = ways.stream().map(o -> o.part).distinct().collect(Collectors.toCollection(ArrayList::new));
        Collections.rotate(parts, 1 - round);
        return ways.stream().sorted(Comparator.comparingInt(o -> parts.indexOf(o.part))).toList();
    }
    /** A plain furnace calls anything valid, but what it does not cook would lie in there for good. */
    boolean useless(ServerLevel level, @Nullable Object kind, AEKey key) {
        var furnace = kind == null ? null : Intake.FURNACES.get(kind);
        if (furnace == null || !(key instanceof AEItemKey item)) return false;
        if (recipes != level.getRecipeManager()) { // A data pack may have changed everything.
            recipes = level.getRecipeManager();
            useless.clear();
        }
        if (useless.size() > 1024) useless.clear(); // There is no end of different swords.
        var known = useless.get(item, kind);
        if (known == null) useless.put(item, kind, known = !Intake.cooks(level, furnace, item.toStack()));
        return known;
    }
    /** One of them, by its place in here. For what was saved before anybody has looked who is there. */
    Part line(BlockPos spot) { return area == null ? whole : lines.computeIfAbsent(pos.offset(spot), at -> new Part(this, at)); }
    /** Everybody that something can be waiting for. */
    List<Part> queues() {
        if (lines.isEmpty()) return List.of(whole);
        var all = new ArrayList<Part>(lines.values());
        all.add(whole);
        return all;
    }
    /** All that waits for room in here. */
    List<GenericStack> queued() { return queues().stream().flatMap(part -> part.pending.stream()).toList(); }
    boolean waits() {
        for (Part line : lines.values()) if (!line.pending.isEmpty()) return true;
        return !pending.isEmpty();
    }
    /** Nothing does any more: somebody else has it now. */
    void dismiss() {
        queues().forEach(part -> part.pending.clear());
        pressTargets = null;
    }
    /** Something went in, and here. */
    void worked(@Nullable Part part) {
        if (openedIn == null) return;
        whole.worked(openedIn.getGameTime());
        if (part != null && part != whole) part.worked(whole.worked);
    }
    /** Something came out, and of this one if anybody knows. */
    void made(@Nullable Part part) {
        if (openedIn == null) return;
        whole.made(openedIn.getGameTime());
        if (part != null && part != whole) part.made(whole.worked);
    }
    /** Ticks since something went in or came out. */
    long idle(ServerLevel level) { return level.getGameTime() - whole.worked; }
    /** The same, as far as we have been there to see it. */
    long still(ServerLevel level) { return whole.still(level); }
    /** The machines and chests in an installation, by their main block, and the room each takes up. */
    private Map<BlockPos, BoundingBox> makers() {
        if (counted == openings || openedIn == null) return makers;
        counted = openings;
        makers = new LinkedHashMap<>();
        var wholes = Structures.touching(openedIn, box()).values();
        var loose = new HashSet<BlockPos>();
        for (var o : openings) {
            if (!AreaRules.carries(openedIn.getBlockState(o.pos)) && maker(o.pos) == null) {
                var whole = wholes.stream().filter(known -> known.box().isInside(o.pos)).findFirst().orElse(null);
                var both = whole == null && o.stores ? Structures.bound(openedIn, o.pos) : null; // The two halves of a chest are one.
                var room = whole != null ? whole.box() : both != null ? both : new BoundingBox(o.pos);
                makers.put(whole != null ? whole.main() : AreaRules.min(room), room);
                if (whole == null && Structures.part(openedIn.getBlockEntity(o.pos))) loose.add(o.pos);
            }
            o.loose = loose.contains(o.pos);
        }
        return makers;
    }
    /** The room that one takes up. */
    BoundingBox extent(BlockPos maker) { return area == null ? box() : makers().getOrDefault(maker, new BoundingBox(maker)); }
    /** Whose block that is, if anybody's. */
    @Nullable Part part(BlockPos block) { return area == null ? whole : maker(block) instanceof BlockPos maker ? lines.get(maker) : null; }
    /** The one that a block is a part of, if any. */
    @Nullable BlockPos maker(BlockPos block) {
        if (area == null) return pos;
        var all = makers();
        if (all.containsKey(block)) return block;
        return all.entrySet().stream().filter(maker -> maker.getValue().isInside(block)).map(Map.Entry::getKey).findFirst().orElse(null);
    }
    /** Always the same side for the same goods: once the fuel is full, more coal must not end up where the ore goes. */
    int entrance(ServerLevel level, AEKey key) {
        var sides = openings(level);
        return entrances.computeIfAbsent(key, any -> Intake.find(this, sides, key));
    }
    /** The same openings, with those that lead to one content side by side. */
    Collection<List<Opening>> together(ServerLevel level) {
        var now = openings(level);
        if (grouped != now) together = Structures.together(level, box(), grouped = now);
        return together;
    }
    public static ServerLevel level(ServerLevel any) {
        var storage = any.getServer().getLevel(ROOMS);
        if (storage == null) throw new IllegalStateException("Missing dimension appliedworkshops:rooms");
        return storage;
    }
    public Direction side(int relative) { return side(front, relative); }
    static Direction side(Direction front, int relative) {
        boolean vertical = front.getAxis().isVertical();
        return switch (relative) {
            case 0 -> front;
            case 1 -> front.getOpposite();
            case 2 -> vertical ? Direction.WEST : front.getClockWise();
            case 3 -> vertical ? Direction.EAST : front.getCounterClockWise();
            case 4 -> vertical ? (front == Direction.UP ? Direction.NORTH : Direction.SOUTH) : Direction.UP;
            case 5 -> side(front, 4).getOpposite();
            default -> throw new IllegalArgumentException("Invalid relative side " + relative);
        };
    }
}
