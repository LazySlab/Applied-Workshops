package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/**
 * A machine with a line of its own: a single block, or one of those in an installation. What waits for it, how long nothing has moved,
 * and which order is next there is a matter of this one alone. So none of them stands still because the one next to it is full.
 */
final class Part {
    /** Longer than anything takes for one batch. */
    private static final int LONGEST = 36_000, SECOND = 20;
    final Machine machine;
    /** Its main block. */
    final BlockPos at;
    /** A batch that did not fit in at once, as with a pattern provider next to it. It belongs to this one until accepted or explicitly returned. */
    final List<GenericStack> pending = new ArrayList<>();
    /** On which side that is to go in, by the world, for as much of it as its pattern says so. */
    final Map<AEKey, Direction> sides = new HashMap<>();
    /** What leads into it, and for fuel what leads to its fire. */
    List<Opening> openings = List.of();
    private final Map<AEKey, List<Opening>> fires = new HashMap<>();
    /** The first of them that anything may go in by. In an installation that is up to the player, so there may be none. */
    @Nullable Opening door;
    /** What {@link Routing#strays} has found out within the last five seconds. */
    final Map<AEKey, Boolean> strays = new HashMap<>();
    /** What makes others the same kind of machine. Null for an installation as a whole. */
    @Nullable Object kind;
    /** The last ingredient that there was no room for. */
    @Nullable GenericStack refused;
    @Nullable private Direction refusedAt;
    long refusedUntil;
    /** When something last went in or came out, how long nothing had done so the last time, and when that was over. */
    long worked = Long.MIN_VALUE / 2;
    private long quiet, woke;
    /** When there last were ingredients in it, as far as anybody has looked. */
    long full;
    /** How long it is at work without anything to be seen, and when it last took about that long. */
    private long pace, paced;
    /** Since when there is a line, but nobody to stand in it for. */
    long orphaned;
    /** What it was like when it was last looked at with something in it that it should be working on, and since when it is like that. */
    private int state;
    private long same;
    /** An order that wants to see it empty, as nobody can tell otherwise whether it is for this one. Until then nothing else goes in. */
    @Nullable private AEItemKey seeker;
    private long sought;
    final Feed.Known known = new Feed.Known();

    Part(Machine machine, BlockPos at) {
        this.machine = machine;
        this.at = at;
    }

    void opens(List<Opening> openings) {
        this.openings = openings;
        fires.clear();
        strays.clear();
    }

    /**
     * Nobody names a side in here. A furnace would take coal from above as well, and never get rid of it there. So what burns goes to the fire. The same
     * for anything else that it does not cook: that is for somebody else.
     */
    boolean admits(Opening o, AEKey key) { return fires(key).isEmpty() ? !machine.useless(o.level, kind, key) && !Routing.strays(o, key) : burns(o, key); }
    boolean burns(Opening o, AEKey key) { return fires(key).contains(o); }
    private List<Opening> fires(AEKey key) {
        return key instanceof AEItemKey item ? fires.computeIfAbsent(key, any -> Intake.fires(openings, item.toStack())) : List.of();
    }

    /** Ticks since something went in or came out, as far as we have been there to see it. */
    long still(ServerLevel level) { return level.getGameTime() - Math.max(worked, machine.since); }

    /** Something went in or came out. */
    void worked(long now) {
        if (now > worked + SECOND) {
            quiet = worked > 0 ? now - Math.max(worked, machine.able) : 0;
            woke = now;
        }
        worked = now;
    }

    /**
     * A product came out of it. If it had something to do while nothing moved, that is how long it takes. The slot is often free a moment before,
     * and filled up again. By-products come later than that, so the longest time counts until there has been none like it for a while.
     */
    void made(long now) {
        worked(now);
        if (now <= woke + SECOND && full > woke - quiet && (quiet >= pace - pace / 8 || now - paced > 4 * pace)) {
            pace = Math.min(quiet, LONGEST);
            paced = now;
        }
    }

    /** How long nothing may move before it seems to do nothing. A coke oven takes five minutes for one batch. */
    long patience(long least) { return Math.max(least, 2 * pace); }

    /**
     * There is no coal, no capacitor, or nobody turns the wheel. Whoever only takes his time writes down how far he has got, so not even that has
     * changed for a minute, although there is something in there to work on.
     */
    boolean stalls(long now) { return state != 0 && now - same >= 60 * SECOND; }

    /** Every five seconds. */
    void look(ServerLevel level, Workshop w) {
        int now = still(level) >= 10 * SECOND && laden(level, w) ? state(level) : 0;
        if (now != state) same = level.getGameTime();
        state = now;
    }

    /** All that its blocks have written down, or 0 if that is too much or cannot be told. */
    private int state(ServerLevel level) {
        var box = machine.extent(at);
        int sum = 1;
        if (box.getXSpan() * box.getYSpan() * box.getZSpan() > 512) return 0;
        for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            var tile = level.getBlockEntity(pos);
            var data = tile == null ? null : MachineContents.data(tile);
            if (tile != null && data == null) return 0;
            if (tile != null) sum = 31 * sum + data.hashCode();
        }
        return sum;
    }

    /**
     * Enough for an order, or an ingredient of what it makes by itself. A bit of coal is no work, nor is one ore if it takes three or has nothing to go
     * with, and if the ore has run out the page says so already.
     */
    private boolean laden(ServerLevel level, Workshop w) {
        long now = level.getGameTime();
        if (w.rests() || machine.unsent != null && now < machine.unsentUntil || AreaRules.stores(level.getBlockState(at))) return false;
        var supplies = w.supplies.stream().filter(rule -> rule.key != null).toList();
        if (w.automatic() && supplies.stream().anyMatch(rule -> now < rule.missingUntil)) return false;
        if (supplies.isEmpty() && w.batches.isEmpty()) return false;
        var held = Routing.holds(level, w, this);
        if (w.automatic()) return held.keySet().stream().anyMatch(key -> fires(key).isEmpty() && supplies.stream().anyMatch(rule -> w.brings(rule, key)));
        return w.batches.stream().anyMatch(batch -> batch.keySet().stream().anyMatch(key -> fires(key).isEmpty())
                && batch.entrySet().stream().allMatch(need -> held.getOrDefault(need.getKey(), 0L) >= need.getValue() || !fires(need.getKey()).isEmpty()));
    }

    /** Whether another order wants to see it empty first. Crafting CPUs ask again every tick. */
    boolean kept(AEItemKey order, long now) { return seeker != null && !seeks(order) && now - sought <= SECOND; }
    boolean seeks(AEItemKey order) { return order.equals(seeker); }
    void seek(AEItemKey order, long now) {
        if (kept(order, now)) return;
        seeker = order;
        sought = now;
    }
    void leave(AEItemKey order) { if (seeks(order)) seeker = null; }

    /** Whether an order was told not long ago that there is no room. */
    boolean asked(long now) { return !pending.isEmpty() || now < refusedUntil; }

    /** All of a batch. Nothing else is in line by then. */
    void queue(List<GenericStack> batch, Map<AEKey, Direction> named) {
        sides.clear();
        named.forEach((key, side) -> { if (side != null) sides.put(key, side); });
        pending.addAll(batch);
    }
    /** What another one had in line. */
    void inherit(Part from) {
        sides.putAll(from.sides);
        pending.addAll(from.pending);
    }
    void clear() {
        pending.clear();
        sides.clear();
    }

    /** The side that its pattern has named for what was refused last. */
    @Nullable Direction refusedAt() { return refusedAt; }
    void refuse(GenericStack stack, @Nullable Direction side, long now) {
        refused = stack;
        refusedAt = side;
        refusedUntil = now + 12;
    }
}
