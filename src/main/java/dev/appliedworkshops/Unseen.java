package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

/**
 * One kind of goods that went into something and does not show there. A crusher keeps a long queue to itself, and a trash can has
 * swallowed them for good. What is left can only be told from the saved data, which is slow to read, so that is done once a second,
 * and there is a stack for each second. Whoever has eaten all of it by then gets twice as many the next time.
 */
final class Unseen {
    private static final int MOST = 64;
    private final AEKey key;
    private final BoundingBox whole;
    private int stacks = 1;
    private long until, room;

    private Unseen(AEKey key, BoundingBox whole) {
        this.key = key;
        this.whole = whole;
    }

    static void begin(Machine machine, Opening o, AEKey key) {
        if (at(machine, o, key) == null) machine.unseen.add(new Unseen(key, Structures.at(o.level, o.pos).box()));
    }

    /** All openings of a structure lead to the same place. Null as long as everything showed that went in there. */
    static @Nullable Unseen at(Machine machine, Opening o, AEKey key) {
        for (var known : machine.unseen) if (known.key.equals(key) && known.whole.isInside(o.pos)) return known;
        return null;
    }

    /** How much more may go in for this rule before we look again. */
    long room(Opening o, Supply rule) {
        long time = o.level.getGameTime();
        if (time >= until) {
            long inside = inside(o.level);
            if (inside > 0) stacks = 1;
            else if (until > 0 && room <= 0) stacks = Math.min(MOST, 2 * stacks);
            until = time + 20;
            long most = stacks * Routing.portion(key);
            room = Math.min(most, (rule.amount > 0 ? rule.amount : most) - inside);
        }
        return Math.max(0, room);
    }

    void took(long amount) { room -= amount; }

    private long inside(ServerLevel level) {
        long sum = 0;
        for (var pos : BlockPos.betweenClosed(AreaRules.min(whole), AreaRules.max(whole))) {
            var tile = level.getBlockEntity(pos);
            long more = tile == null ? 0 : MachineContents.count(tile, key);
            if (more < 0) return Long.MAX_VALUE; // Nobody can tell, not even the save. It had better not get any more.
            sum += more;
        }
        return sum;
    }
}
