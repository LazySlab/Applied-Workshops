package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.config.SchedulingMode;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * Brings what is on the list of a workshop, as an export bus would that sits on each of its machines: whatever goes in, in the order of the list, or one portion
 * after the other. Whether all of it ever gets in is up to the player.
 */
record Feed(CoreBlockEntity core, ServerLevel level, Workshop w, Machine machine, IStorageService network, IActionSource source, long now) {
    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    private static final int SECOND = 20, MINUTE = 60 * SECOND;
    /** For how long nothing may move before a machine seems to be stuck with the rest of a portion. */
    private static final int STUCK = 15 * SECOND;
    /** A portion while the player is still at the list. A furnace takes ten minutes for a stack, and nobody would see that they take turns. */
    private static final int TASTE = 4;
    /** So often a second all machines of a workshop may be asked about something new, and so many kinds of an item before the others have no room either. */
    private static final int ASKS = 300, ALIKE = 2;
    /** There is no end of different swords, and nobody has to remember all that have been in there. */
    private static final int MANY = 1024;

    /** A slot of the list, or one of the kinds that a fuzzy card makes of it. */
    private record Good(int slot, AEKey key, Supply rule, boolean fuel) {
        /** A turn can go on from there even if that one is no longer listed. */
        private static final Comparator<Good> ORDER = Comparator.comparingInt(Good::slot).thenComparingInt(good -> good.key.hashCode());
        Good(int slot, AEKey key, Supply rule) { this(slot, key, rule, key instanceof AEItemKey item && ForgeHooks.getBurnTime(item.toStack(), null) > 0); }
        /** Not only one of many that a fuzzy card stands for. There are nine of these at most. */
        boolean named() { return key.equals(rule.key); }
    }

    /** All that a workshop has to bring. */
    static final class Goods {
        private List<Good> all = List.of();
        private long until, written = Long.MIN_VALUE / 2;
        private int sharers = 1;
        /** What the last machine began with. */
        @Nullable private Good last;
        /** What somebody had a use for. */
        private final Set<AEKey> taken = new HashSet<>();
        /** How many of something a kind of machine uses up at once. */
        private final Map<List<Object>, Integer> loads = new HashMap<>();
        @Nullable private RecipeManager recipes;
        /** Whoever had room for what is being made for a slot of the list. After a restart nobody knows. */
        private final Part[] by = new Part[9];

        void changed() { until = 0; }
        /** By the player, who may not be done yet. */
        void written(long now) { written = now; }
        /** Whether any of what a slot stands for has ever got in somewhere. */
        boolean finds(int slot) { return all.stream().anyMatch(good -> good.slot == slot && taken.contains(good.key)); }
    }

    /** What we know about one machine. */
    static final class Known {
        /** Until when we believe that it has no use for something, or 0 if it may have. */
        private final Map<Good, Long> answers = new HashMap<>();
        /** What was in there when we last looked. */
        private final Map<Good, Held> inside = new LinkedHashMap<>();
        /** So many kinds in each slot of the list had no room this time. */
        private final int[] full = new int[9];
        /** What the network had none of this time, and whether it was to go into an empty slot. */
        private final Map<Good, Boolean> lacking = new LinkedHashMap<>();
        private int asks;
        private long next;
        /** What it got last. */
        @Nullable private Good last;

        void reconsider() {
            answers.clear();
            inside.clear();
            next = 0;
        }
        private int slots() { return inside.values().stream().flatMap(held -> held.slots.values().stream()).mapToInt(slots -> slots.length).sum(); }
        boolean holds(AEKey key) { return inside.keySet().stream().anyMatch(good -> good.key.equals(key)); }
    }
    /** So much of it, and in which slots. Only those are looked at in every tick. */
    private record Held(Map<Opening, int[]> slots, long amount) {
        static Held of(List<Opening> ways, AEKey key) {
            var slots = new HashMap<Opening, int[]>();
            for (var o : ways) if ((Object) FedSlots.view(o, key.getType()) instanceof FedSlots.View view) slots.put(o, IntStream.range(0, view.size()).filter(slot -> view.amount(slot, key) > 0).toArray());
            slots.values().removeIf(all -> all.length == 0);
            return new Held(slots, sum(slots, key));
        }
        private static long sum(Map<Opening, int[]> slots, AEKey key) {
            long sum = 0;
            for (var side : slots.entrySet()) if ((Object) FedSlots.view(side.getKey(), key.getType()) instanceof FedSlots.View view) for (int slot : side.getValue()) if (slot < view.size()) sum += view.amount(slot, key);
            return sum;
        }
        /** Whether some of it has been used up. */
        boolean less(AEKey key) { return sum(slots, key) < amount; }
    }

    /** How much of it there is behind one side, what lies in each slot, and how many more go there. Liquids find their tank by themselves. */
    private record Plan(@Nullable IItemHandler items, long inside, int[] held, long[] more, int load) {
        /** No more than so many, and only whole loads. How many that are. */
        long cut(long most) {
            long sum = 0;
            for (int slot = 0; slot < more.length; slot++) sum += more[slot] = whole(held[slot], Math.min(more[slot], most - sum), load);
            return sum;
        }
    }
    private static long whole(long held, long more, int load) { return Math.max(0, (held + more) / load * load - held); }

    /** What a slot of the list stands for: with a fuzzy card all that there is of the same item, except for what is listed by itself. */
    static List<AEKey> kinds(Workshop w, int slot, IStorageService network) {
        var key = w.supplies.get(slot).key;
        if (key == null || Routing.inputBit(key.getType()) == 0) return List.of();
        if (!w.fuzzy() || !(key instanceof AEItemKey item) || w.supplies.stream().limit(slot).anyMatch(rule -> rule.key instanceof AEItemKey other && other.getItem() == item.getItem() && !other.equals(item))) return List.of(key);
        var listed = w.supplies.stream().map(rule -> rule.key).collect(Collectors.toSet());
        var kinds = network.getCachedInventory().findFuzzy(key, FuzzyMode.IGNORE_ALL).stream().filter(kind -> kind.getLongValue() > 0 && (kind.getKey().equals(key) || !listed.contains(kind.getKey()))).map(Map.Entry::getKey).toList();
        return kinds.isEmpty() ? List.of(key) : kinds;
    }

    private List<Good> goods() {
        var goods = w.goods;
        if (now < goods.until) return goods.all;
        goods.until = now + SECOND;
        goods.sharers = Math.max(1, w.machines.stream().mapToInt(machine -> machine.inlets(level).size()).sum());
        if (goods.recipes != level.getRecipeManager() || goods.loads.size() > MANY) goods.loads.clear(); // A data pack may have changed everything.
        goods.recipes = level.getRecipeManager();
        goods.all = IntStream.range(0, w.supplies.size()).boxed().flatMap(slot -> kinds(w, slot, network).stream().map(kind -> new Good(slot, kind, w.supplies.get(slot)))).sorted(Good.ORDER).toList();
        goods.taken.retainAll(goods.all.stream().map(Good::key).collect(Collectors.toSet()));
        return goods.all;
    }

    private boolean turns() { return w.schedule != SchedulingMode.DEFAULT; }
    /** Whether the player may still be adding to the list. */
    private boolean fresh() { return now < w.goods.written + MINUTE; }
    /** Nobody waits for a turn with liquids, or with what burns. */
    private boolean flows(Part part, Good good) {
        return !turns() || !(good.key instanceof AEItemKey item) || good.fuel && part.openings.stream().anyMatch(o -> Intake.burns(o, item));
    }

    void feed(Part part) {
        var lacking = part.known.lacking;
        look(part);
        // Where something else has got in by now, nobody has to hear about it.
        lacking.forEach((good, portion) -> {
            if (ways(part, good).stream().anyMatch(o -> plan(part, good, o, portion, false).cut(Long.MAX_VALUE) > 0)) good.rule.missingUntil = now + 5 * SECOND;
        });
        lacking.clear();
    }

    /** Looks after one machine: once a second, and as soon as some of what was in there is gone. */
    private void look(Part part) {
        var known = part.known;
        if (part.openings.get(0).loose) return; // It says no to everything, but only until it has come together.
        if (!known.inside.isEmpty()) part.full = now;
        boolean every = now >= known.next;
        if (!every && known.inside.entrySet().stream().noneMatch(held -> held.getValue().less(held.getKey().key))) return;
        var goods = goods();
        int slots = known.slots();
        if (every) {
            known.next = now + SECOND - Math.floorMod(now + part.at.hashCode(), SECOND); // Not all of them in the same tick.
            known.asks = 1 + ASKS / w.goods.sharers;
            Stream.concat(Stream.of(known.answers.keySet(), machine.entrances.keySet(), machine.unseen), part.openings.stream().flatMap(o -> Stream.of(o.shown, o.shared.keySet())))
                    .filter(all -> all.size() > MANY + goods.size()).forEach(Collection::clear);
            known.inside.keySet().removeIf(good -> !w.brings(good.rule, good.key)); // Somebody has taken the fuzzy card.
        }
        machine.entrances.values().removeIf(face -> face == Intake.UNKNOWN); // What was in the way may be gone.
        Arrays.fill(known.full, 0);
        boolean stuck = part.still(level) >= part.patience(STUCK);
        for (var good : List.copyOf(known.inside.keySet())) {
            if (stuck || flows(part, good)) give(part, good, false);
            else hold(part, good, ways(part, good));
        }
        if (!every && known.slots() >= slots) return; // No room for anything else.
        for (var good : goods) if (flows(part, good) && fits(part, good) && !known.inside.containsKey(good)) give(part, good, false);
        while (turns() && turn(part));
    }

    /** Whether it is worth a try. Nobody could ask all machines about everything at once. */
    private boolean fits(Part part, Good good) {
        var known = part.known;
        if (known.full[good.slot] >= ALIKE) return false;
        var answer = known.answers.get(good);
        if (answer == null ? w.goods.taken.contains(good.key) : answer == 0) return true;
        // What is listed by itself is asked for again in any case, however many kinds of something else there are.
        return answer == null ? known.asks-- > 0 : now >= answer && (good.named() || known.asks-- > 0);
    }

    /** Brings a portion of what comes after the last one. False if nothing goes in. */
    private boolean turn(Part part) {
        var known = part.known;
        var last = known.last != null ? known.last : w.goods.last;
        var goods = new ObjectArrayList<>(goods());
        if (w.schedule == SchedulingMode.RANDOM) Util.shuffle(goods, level.random);
        else if (last != null) Collections.rotate(goods, -(int) goods.stream().filter(good -> Good.ORDER.compare(good, last) <= 0).count());
        for (var good : goods) {
            if (flows(part, good) || !fits(part, good) || !give(part, good, true)) continue;
            if (known.last == null) w.goods.last = good;
            known.last = good;
            return true;
        }
        return false;
    }

    /** Takes it from the network and puts it there: all that goes in, or one portion into a slot that is empty. */
    private boolean give(Part part, Good good, boolean portion) {
        var key = good.key;
        var ways = ways(part, good);
        if (portion && !part.known.inside.containsKey(good) && hold(part, good, ways)) return false; // It was there before we came.
        boolean chosen = false, room = false, went = false;
        for (var o : ways) {
            var plan = plan(part, good, o, portion, chosen);
            long fits = plan.cut(Long.MAX_VALUE);
            chosen |= plan.inside > 0 || fits > 0;
            if (fits == 0) continue;
            room = true;
            // What is not enough for all is shared out, or the first machine would get everything.
            long there = stock(key), next = plan.cut(Math.min(there, Math.max(plan.load, there / w.goods.sharers))), taken = next == 0 ? 0 : network.getInventory().extract(key, next, Actionable.MODULATE, source);
            if (taken == 0) {
                if (!went) lacks(part, good, fits, portion);
                break; // Nobody else gets any either.
            }
            long sent = put(good, o, plan, taken), rest = taken - sent;
            if (rest > 0) rest -= network.getInventory().insert(key, rest, Actionable.MODULATE, source);
            if (rest > 0) Routing.retain(core, w, key, rest);
            if (sent == 0) continue;
            if (sent < taken) part.known.next = now + 1; // A crafter takes the next one into another slot.
            went = true;
            if (portion) break;
        }
        boolean held = hold(part, good, chosen ? ways : List.of());
        if (!held && !machine.unseen.isEmpty()) part.known.next = now + 1; // Nobody would notice when that has been used up.
        if (held || room) return went;
        // Unless it never goes in there, there may be room any moment.
        if (machine.area == null && good.rule.face < 0 ? machine.entrance(level, key) == Intake.NOWHERE : ways.stream().allMatch(o -> Intake.takes(machine, o, key) == Intake.Answer.NO)) {
            // It may only be busy, so whatever is listed by itself is asked for again when we look the next time, and one of many kinds in a minute. Or later, if it takes longer to ask about all of them.
            boolean named = good.named();
            part.known.answers.put(good, now + (named ? 1 : MINUTE) + (named ? 9 : w.goods.all.size()) * w.goods.sharers / ASKS * SECOND);
            if (named) machine.entrances.remove(key);
        } else part.known.full[good.slot]++;
        return false;
    }

    /** Writes down how much of it there is, and whether there is any. */
    private boolean hold(Part part, Good good, List<Opening> ways) {
        var held = Held.of(ways, good.key);
        part.known.answers.put(good, 0L);
        if (held.amount == 0) part.known.inside.remove(good);
        else part.known.inside.put(good, held);
        return held.amount > 0;
    }

    /** Takes what a crafting CPU has just made for a slot of the list, or says how much of it would go in. */
    long take(int slot, long amount, Actionable mode) {
        var rule = w.supplies.get(slot);
        var good = new Good(slot, rule.key, rule);
        long left = amount;
        for (var part : machine.inlets(level)) {
            boolean chosen = false;
            long most = 0;
            for (var o : ways(part, good)) {
                var plan = plan(part, good, o, !flows(part, good), chosen);
                long fits = plan.cut(left);
                chosen |= plan.inside > 0 || fits > 0;
                // Several sides of an installation can lead to the same slots. Promise no more than one of them takes.
                if (mode == Actionable.SIMULATE) most = Math.max(most, fits);
                else if (fits > 0) left -= put(good, o, plan, fits);
                if (left <= 0) return amount;
            }
            left -= most;
        }
        return amount - left;
    }

    /** What goes in by one side. Whatever has been chosen before that is where it goes first of all. */
    private Plan plan(Part part, Good good, Opening o, boolean portion, boolean chosen) {
        var key = good.key;
        var rule = good.rule;
        long inside = FedSlots.stored(o, key), most = (Object) Unseen.at(machine, o, key) instanceof Unseen unseen ? unseen.room(o, rule) : Long.MAX_VALUE;
        if (!(key instanceof AEItemKey item) || PressRouting.share(o, item, rule.amount, 1, Actionable.SIMULATE) != null) {
            if (rule.amount > 0) most = Math.min(most, rule.amount - inside);
            long fits = portion && inside > 0 ? 0 : insert(good, o, Math.min(most, 64 * Routing.portion(key)), Actionable.SIMULATE);
            return new Plan(null, inside, new int[1], new long[] {fits > 0 && chosen && modest(part, good, o, null, 0) ? 0 : fits}, 1);
        }
        var items = Caps.at(level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
        int slots = items == null ? 0 : items.getSlots(), load = load(part, item);
        var held = new int[slots];
        var more = new long[slots];
        var some = Routing.some(item);
        if (rule.amount > 0) most = Math.min(most, Math.max(rule.amount, load) - inside);
        if (portion) most = Math.min(most, Math.max(load, fresh() ? TASTE : some.getCount()));
        List<AEItemKey> ordered = null;
        Boolean modest = null;
        for (int slot = 0; slot < slots && most > 0; slot++) {
            var stack = items.getStackInSlot(slot);
            if (!stack.isEmpty() && (portion || !item.matches(stack))) continue;
            boolean second = chosen || stack.isEmpty() && inside > 0;
            chosen |= !stack.isEmpty();
            held[slot] = stack.getCount();
            long fits = whole(held[slot], Math.min(most, some.getCount() - items.insertItem(slot, some, true).getCount()), load);
            if (fits == 0) continue;
            if (ordered == null) ordered = ordered(part, good, o);
            if (stack.isEmpty() && kept(ordered, items, slot)) continue;
            if (second && modest == null) modest = modest(part, good, o, items, slot);
            if (second && modest) continue;
            chosen = true;
            more[slot] = fits;
            most -= fits;
            if (portion) break;
        }
        return new Plan(items, inside, held, more, load);
    }

    /** What comes before it on the list, is being made for this machine and has not come yet. As on AE2's own bus, nobody else gets the slot that is meant for that. */
    private List<AEItemKey> ordered(Part part, Good good, Opening o) {
        var ordered = new ArrayList<AEItemKey>();
        for (int slot = 0; slot < good.slot && !turns(); slot++) {
            var rule = w.supplies.get(slot);
            if (core.network().supplyOrdered(w, slot) && (w.goods.by[slot] == null || w.goods.by[slot] == part) && rule.key instanceof AEItemKey first && none(ways(part, new Good(slot, first, rule)), o, first)) ordered.add(first);
        }
        return ordered;
    }
    /** One slot for each of them. */
    private static boolean kept(List<AEItemKey> ordered, IItemHandler items, int slot) {
        for (var first : ordered) if (Routing.adds(items, slot, Routing.some(first))) return ordered.remove(first);
        return false;
    }

    /** Puts so much of it there. How much of that went in. */
    private long put(Good good, Opening o, Plan plan, long most) {
        var key = good.key;
        plan.cut(most);
        var unseen = Unseen.at(machine, o, key);
        long all = FedSlots.watch(core, machine, o, key, () -> {
            long sent = 0;
            for (int slot = 0; slot < plan.more.length; slot++) for (long left = plan.more[slot], went = 1; left > 0 && went > 0; left -= went, sent += went) {
                long before = FedSlots.stored(o, key), next = Math.min(left, Routing.portion(key));
                // One is enough to find out whether it shows in there. But a cauldron takes no less than a bucket.
                if (unseen == null && !o.shown.contains(key) && (plan.items != null || insert(good, o, 1, Actionable.SIMULATE) > 0)) next = 1;
                went = plan.items == null ? insert(good, o, next, Actionable.MODULATE) : next - plan.items.insertItem(slot, ((AEItemKey) key).toStack((int) next), false).getCount();
                if (went == 0 || unseen != null) continue;
                if (FedSlots.stored(o, key) > before) o.shown.add(key);
                else { // It may be gone for good.
                    o.shown.remove(key);
                    Unseen.begin(machine, o, key);
                    return sent + went;
                }
            }
            if (unseen != null) unseen.took(sent);
            return sent;
        });
        if (all == 0) return 0;
        w.goods.taken.add(key);
        good.rule.askedUntil = good.rule.missingUntil = 0;
        return all;
    }
    private long insert(Good good, Opening o, long amount, Actionable mode) {
        if (amount <= 0 || !((Object) o.storage(good.key.getType()) instanceof MEStorage into)) return 0;
        return good.key instanceof AEItemKey item && (Object) PressRouting.share(o, item, good.rule.amount, amount, mode) instanceof Long shared ? shared : into.insert(good.key, amount, mode, source);
    }

    /** AE2 counts all it has when it is asked for its list, so we do not in every tick. */
    private long stock(AEKey key) { return network.getInventory().extract(key, Long.MAX_VALUE, Actionable.SIMULATE, source); }

    /** There is room for it, but nothing to put there. Unless others of its kind are still waiting. */
    private void lacks(Part part, Good good, long amount, boolean portion) {
        if (goods().stream().anyMatch(other -> other.slot == good.slot && !other.equals(good))) return;
        good.rule.askedUntil = now + 5 * SECOND;
        part.known.lacking.put(good, portion);
        // A drawer or a voiding port may have almost no end. What is ordered at once has one, not what is brought from the network.
        if (core.network().requestSupply(w, good.slot, good.key, Math.min(amount, 64L * Math.max(1, good.key.getAmountPerOperation()))) > 0) w.goods.by[good.slot] = part;
    }

    /** Mekanism uses up some things several at a time, and never lets go of what is not enough. So we only bring whole loads. */
    private int load(Part part, AEItemKey key) {
        return !MEKANISM ? 1 : w.goods.loads.computeIfAbsent(List.of(Routing.kind(level, part.at), key), any -> Math.min(key.getMaxStackSize(), MekanismReturns.load(level.getBlockEntity(part.at), key.toStack())));
    }

    /** Where it may go in. Those come first where there is some already. */
    private List<Opening> ways(Part part, Good good) {
        var served = Routing.served(level, w, machine, good.key);
        return part.openings.stream().filter(o -> o.serves(machine, good.key, good.rule.face) && served.test(o)).sorted(Comparator.comparing(o -> FedSlots.stored(o, good.key) == 0)).toList();
    }

    /** Whether it gets to the slots behind this side, and there is none of it behind any of its own. */
    private static boolean none(List<Opening> ways, Opening o, AEKey key) {
        return ways.stream().anyMatch(way -> way == o || key instanceof AEItemKey item && Intake.meet(o, way, item)) && ways.stream().allMatch(way -> FedSlots.stored(way, key) == 0);
    }

    /**
     * Whether it has to leave this slot or tank to something that has none in there yet. What takes just anything would be full of the first of two ingredients, and
     * nobody could ever get that out again. Other slots only take what they have a use for, so it is enough to make room for what there is enough of.
     */
    private boolean modest(Part part, Good good, Opening o, @Nullable IItemHandler items, int slot) {
        boolean empty = items != null && items.getStackInSlot(slot).isEmpty();
        // An assemblicator only takes what its formula says, but any of that everywhere, and it needs all of it.
        boolean anything = items == null || MEKANISM && MekanismReturns.assembles(level.getBlockEntity(part.at))
                || (empty ? Routing.adds(items, slot, Routing.NONSENSE.copy()) : items.isItemValid(slot, Routing.NONSENSE) && !Intake.refuses(items, Caps.at(level, ForgeCapabilities.ITEM_HANDLER, o.pos, null), slot, Routing.NONSENSE));
        // The player may be about to list something that goes with it. But no line of a factory waits for another one, and neither do bottles.
        if (fresh() && (anything || ((AEItemKey) good.key).getMaxStackSize() > 1 && !(MEKANISM && MekanismReturns.lines(level.getBlockState(part.at))))) return true;
        Predicate<AEKey> other = key -> key.getType() == good.key.getType() && !key.equals(good.key);
        BiPredicate<AEKey, Supplier<List<Opening>>> waits = (key, ways) -> other.test(key) && (anything || (empty ? Routing.adds(items, slot, Routing.some((AEItemKey) key)) : Intake.shares(o, good.key, key)) && stock(key) >= load(part, (AEItemKey) key)) && none(ways.get(), o, key);
        // Those that nobody has asked about yet may be anything.
        return goods().stream().anyMatch(next -> (Object) part.known.answers.get(next) instanceof Long answer ? answer == 0 && waits.test(next.key, () -> ways(part, next)) : other.test(next.key))
                || anything && w.fed.stream().anyMatch(key -> waits.test(key, () -> Routing.ways(level, w, part, key)));
    }
}
