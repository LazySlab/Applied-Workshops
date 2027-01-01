package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;

/** Orders get in as they would with a pattern provider: whoever asks first when there is some room, and a large one may well keep a machine to its end. */
final class Turns {
    /** After how long an order has stopped asking, and how often we look which machines are still there. */
    private static final int GONE = 20, SECOND = 20;
    /** How many machines may be asked in one tick. If there are more orders than that, each only asks every few ticks. */
    private static final int BUDGET = 2000, FEW = 4;
    /** When nobody had any room for an order. */
    private final Map<AEItemKey, Long> waiting = new HashMap<>();
    /** Who has taken a pattern before. */
    private final Map<AEItemKey, Set<Part>> takers = new HashMap<>();
    private long counted = Long.MIN_VALUE / 2;
    private int machines;

    /** Whether it has asked just before, and there are so many of them that it is not its turn yet. */
    boolean patient(AEItemKey pattern, long now) {
        int rounds = Math.min(FEW, 1 + waiting.size() * machines / BUDGET);
        return rounds > 1 && Math.floorMod(now + pattern.hashCode(), rounds) != 0 && waiting.containsKey(pattern);
    }

    void taken(Part part, AEItemKey pattern) { takers.computeIfAbsent(pattern, any -> new HashSet<>()).add(part); }

    /** Whether it may be waiting for this one. As soon as anybody has taken it, those that have not are there for other things, or empty enough. */
    boolean suits(Part part, AEItemKey pattern) {
        var known = takers.getOrDefault(pattern, Set.of());
        return known.isEmpty() || known.contains(part);
    }

    /** Those patterns are all there is left. */
    void only(Set<AEItemKey> patterns) {
        waiting.keySet().retainAll(patterns);
        takers.keySet().retainAll(patterns);
    }

    /** Nobody had any room for it. Crafting CPUs ask again every tick. */
    void refused(Workshop w, ServerLevel level, AEItemKey pattern) {
        long now = level.getGameTime();
        waiting.put(pattern, now);
        if (now < counted + SECOND) return;
        counted = now;
        waiting.values().removeIf(last -> now - last > GONE);
        var here = w.machines.stream().filter(machine -> machine.loaded(level)).flatMap(machine -> machine.inlets(level).stream()).collect(Collectors.toSet());
        machines = here.size();
        for (var known : takers.values()) known.retainAll(here);
    }
}
