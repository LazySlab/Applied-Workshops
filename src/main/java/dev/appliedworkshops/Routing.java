package dev.appliedworkshops;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/** Server-thread routing. Only a CPU handoff or a successful extraction gives us custody of a stack. */
public final class Routing {
    private static final ResourceLocation CHEMICAL = ResourceLocation.fromNamespaceAndPath("appmek", "chemical");
    private static final boolean HAS_INDUSTRIAL = ModList.get().isLoaded("industrialforegoing"), HAS_MEKANISM = ModList.get().isLoaded("mekanism");
    /** Occultism hands out the miner, or the soul, weapon and fuel, on every side but the bottom. */
    private static final Set<BlockEntityType<?>> BOTTOM_ONLY = types("occultism", "dimensional_mineshaft", "dimensional_battlefield");
    /** Productive Bees takes whatever it has no recipe for into the slots for its products, and nobody would ever get it out of there. */
    private static final Set<BlockEntityType<?>> CENTRIFUGES = types("productivebees", "centrifuge", "powered_centrifuge", "heated_centrifuge");
    /** Nothing went in or came out for so long. */
    private static final int STARVED = 1200;
    /** For how long we believe that a kind of machine does not take what an order asks for: the player may have changed something in there. */
    private static final int BELIEVED = 6000;
    /** Openings per tick: the sides of thirty-two single machines. */
    private static final int POLL_BUDGET = 192;
    private static final Runnable NO_CHANGE_LISTENER = () -> {};
    static final ItemStack NONSENSE = new ItemStack(Items.STRUCTURE_VOID);

    private Routing() {}

    private static Set<BlockEntityType<?>> types(String mod, String... ids) {
        return Stream.of(ids).flatMap(id -> BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(ResourceLocation.fromNamespaceAndPath(mod, id)).stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    static int inputBit(AEKeyType type) {
        if (type == AEKeyType.items()) return 1;
        if (type == AEKeyType.fluids()) return 4;
        return CHEMICAL.equals(type.getId()) ? 16 : 0;
    }

    private static ServerLevel storage(CoreBlockEntity core) {
        if (core.isRemoved() || !(core.getLevel() instanceof ServerLevel level)) return null;
        try {
            return Machine.level(level);
        } catch (IllegalStateException missingDimension) {
            return null;
        }
    }

    public static boolean push(CoreBlockEntity core, Workshop w, IPatternDetails pattern, KeyCounter[] inputs) {
        var room = core.room();
        if (room == null || !room.workshops.contains(w) || !w.online || w.machines.isEmpty() || !w.remainders.isEmpty() || core.network().grid() == null
                || !pattern.supportsPushInputsToExternalInventory()) return false;
        var level = storage(core);
        if (level == null || w.turns.patient(pattern.getDefinition(), level.getGameTime())) return false;

        // Preserve the pattern's sparse slot order, but require exact agreement with the CPU's actual inputs.
        var available = new KeyCounter();
        for (var input : inputs) available.addAll(input);
        var batch = new ArrayList<GenericStack>();
        pattern.pushInputsToExternalInventory(inputs, (key, amount) -> {
            if (amount != 0) batch.add(new GenericStack(key, amount));
        });
        if (batch.isEmpty()) return false;
        for (var stack : batch) {
            if (stack.amount() <= 0 || available.get(stack.what()) < stack.amount()) return false;
            available.remove(stack.what(), stack.amount());
        }
        available.removeZeros();
        if (!available.isEmpty()) return false;

        // A pattern may ask for two stacks of the same.
        var sums = new LinkedHashMap<AEKey, Long>();
        for (var stack : batch) sums.merge(stack.what(), stack.amount(), Long::sum);
        var needs = sums.entrySet().stream().map(sum -> new GenericStack(sum.getKey(), sum.getValue())).toList();
        var order = new Order(level, w, pattern.getDefinition(), needs, Advanced.sides(pattern), w.blocking ? blockingKeys(core, w, batch) : Set.of(), core.network().source(), level.getGameTime());
        int size = w.machines.size();
        int start = Math.floorMod(w.cursor, size);
        for (int offset = 0; offset < size; offset++) {
            int index = (start + offset) % size;
            var machine = w.machines.get(index);
            if (!machine.loaded(level)) continue;
            var part = order.taker(machine);
            if (part == null) continue;
            var press = PressRouting.split(level, w, machine);
            int[] targets = press == null ? null : press.plan(machine, batch, order.sides);
            if (press != null && targets == null) continue;
            // Commit before the first external write. Once accepted, even an unexpected partial fit
            // belongs to this machine; never let the CPU retry the same batch on a second provider.
            w.cursor = (index + 1) % size;
            if (machine.area == null || part != machine.whole) w.turns.taken(part, order.pattern);
            part.queue(batch, order.sides);
            machine.pressTargets = targets;
            core.dirty();
            deliver(core, level, w, part, order::mayUse, order.source);
            return true;
        }
        w.turns.refused(w, level, order.pattern);
        w.crowded = order.now + 12;
        return false;
    }

    /** One batch that looks for a machine. Some patterns name sides for what they need, but seldom for all of it. */
    private record Order(ServerLevel level, Workshop w, AEItemKey pattern, List<GenericStack> needs, Map<AEKey, Direction> sides, Set<AEKey> blocked, IActionSource source, long now) {
        /** The one in here that takes it now, all of it for one that stands alone. Null if nobody does. */
        @Nullable Part taker(Machine machine) {
            if (machine.unset(level) || machine.paused(level)) return null;
            if (machine.area == null) return free(machine.whole) && fits(machine.whole) ? machine.whole : null;
            // Those that take all of it take turns, whatever kind of machine they are, as if one provider stood next to them all. Shared out, each could be left with a bit too little.
            var parts = machine.inlets(level);
            var answers = answers(machine);
            var best = machine.kinds.keySet().stream().map(answers::get).min(Comparator.naturalOrder()).orElse(Intake.Answer.NO);
            for (int i = 0; i < parts.size(); i++) {
                int next = Math.floorMod(machine.turn + i, parts.size());
                var part = parts.get(next);
                var answer = answers.get(part.kind);
                if (answer == Intake.Answer.NO && best != answer || !free(part) || (answer == Intake.Answer.YES ? !fits(part) : !seats(part) || refusal(part) != null)) continue;
                answers.put(part.kind, Intake.Answer.YES);
                machine.turn = next + 1;
                return part;
            }
            if (best == Intake.Answer.YES || waits(machine, parts, answers) || !free(machine.whole)) return null;
            if (needs.size() == 1) refuse(machine.whole, needs.getFirst()); // All of them have been asked already.
            else if (fits(machine.whole)) {
                machine.round++;
                return machine.whole;
            }
            return null;
        }

        /** Whether each kind of machine in an installation takes all that this asks for, with room or without. Whoever has done so once is believed, and the others are asked again every five seconds. */
        private Map<Object, Intake.Answer> answers(Machine machine) {
            var answers = machine.answers.row(pattern);
            if (now >= machine.asked.getOrDefault(pattern, 0L)) {
                machine.asked.put(pattern, now + 100);
                answers.values().removeIf(answer -> answer != Intake.Answer.YES);
            }
            machine.kinds.forEach((kind, alike) -> answers.computeIfAbsent(kind, any -> alike.stream().map(this::takes).min(Comparator.naturalOrder()).orElseThrow()));
            return answers;
        }

        /** Where something else is in the way, and nobody can tell, one of that kind has to be empty for once. Nobody waits for that while there is somebody who takes it, nor for good. */
        private boolean waits(Machine machine, List<Part> parts, Map<Object, Intake.Answer> answers) {
            // Where nobody else could be meant the order has to wait for some room, as with any provider.
            boolean only = machine.kinds.keySet().stream().filter(kind -> answers.get(kind) == Intake.Answer.FULL).count() == 1;
            for (var part : parts) {
                if (answers.get(part.kind) != Intake.Answer.FULL || now < Objects.requireNonNullElse(machine.others.get(pattern, part.kind), 0L)) continue;
                if (part.seeks(pattern) && takes(part) == Intake.Answer.NO || !only && part.still(level) >= part.patience(STARVED)) {
                    machine.others.put(pattern, part.kind, now + BELIEVED);
                    part.leave(pattern);
                    continue;
                }
                if (!only) part.seek(pattern, now);
                fits(part); // The page says what it waits for.
                return true;
            }
            return false;
        }

        private Intake.Answer takes(Part part) {
            if (!seats(part)) return Intake.Answer.NO;
            var all = Intake.Answer.YES;
            for (var need : needs) {
                var answer = Routing.takes(level, w, part, need.what(), sides.get(need.what()));
                if (answer == Intake.Answer.NO) return answer;
                if (answer == Intake.Answer.FULL) all = answer;
            }
            return all;
        }

        /** A pedestal takes any of it, but only one, and what they stand around does not get all of it either. */
        private boolean seats(Part part) {
            if (needs.size() < 2) return true;
            if (part == part.machine.middle) return false;
            var inside = level.getCapability(Capabilities.ItemHandler.BLOCK, part.at, null);
            return inside == null || inside.getSlots() >= needs.stream().filter(need -> need.what() instanceof AEItemKey).count();
        }

        /** Nobody stands in line there, neither for some time nor for good. */
        private boolean free(Part part) {
            if (!part.pending.isEmpty() || !mayUse(part)) return false;
            var machine = part.machine;
            // What is still to be shared out may go anywhere.
            if (part != machine.whole && machine.pending.stream().anyMatch(stack -> !ways(level, w, part, stack.what()).isEmpty())) return false;
            return blocked.isEmpty() || inside(level, w, part).stream().noneMatch(key -> blocked.contains(key.dropSecondary()));
        }

        private boolean mayUse(Part part) { return !part.kept(pattern, now); }

        /** Whether it may go in, and what keeps it out if not. */
        private boolean fits(Part part) {
            var refused = refusal(part);
            if (refused == null) part.refused = null;
            else if (w.turns.suits(part, pattern)) refuse(part, refused); // Or else it is there for other things, and does not wait for this one.
            return refused == null;
        }

        private void refuse(Part part, GenericStack stack) { part.refuse(stack, sides.get(stack.what()), now); }

        private @Nullable GenericStack refusal(Part part) {
            return Routing.refusal(level, part, needs, needs.stream().map(need -> ways(level, w, part, need.what(), sides.get(need.what()), this::mayUse)).toList(), source);
        }
    }

    /**
     * What keeps a batch out of there for now, or null if it may go in. All of it has to fit: the machine may be taken elsewhere before
     * the rest is in, and what it got of it would stay in its way for good. But when it has run out of something, or did nothing for a
     * minute, a bit of room is enough. There will never be more for a batch that is larger than the machine.
     */
    private static @Nullable GenericStack refusal(ServerLevel level, Part part, List<GenericStack> needs, List<List<Opening>> ways, IActionSource source) {
        // What has nowhere to go at all comes first: the player has to do something about that, and the others only have to wait.
        for (int i = 0; i < needs.size(); i++) if (ways.get(i).isEmpty()) return needs.get(i);
        GenericStack tight = null;
        for (int i = 0; i < needs.size(); i++) {
            var stack = needs.get(i);
            // Two sides can expose the same slots, so one of them has to have room for all of it.
            long room = 0;
            for (var o : ways.get(i)) {
                var inventory = o.storage(stack.what().getType());
                if (inventory != null) room = Math.max(room, inventory.insert(stack.what(), stack.amount(), Actionable.SIMULATE, source));
                if (room >= stack.amount()) break;
            }
            if (room <= 0) return stack;
            if (room < stack.amount() && tight == null) tight = stack;
        }
        if (tight == null || part.still(level) >= part.patience(STARVED)) return null;
        if (!IntStream.range(0, needs.size()).allMatch(i -> ways.get(i).stream().anyMatch(o -> supplied(part.machine, o, needs.get(i).what())))) return null;
        part.full = level.getGameTime();
        return tight;
    }

    /** Whether there is some left. What goes into a slot of its own is dissolved at once, so nobody can tell. */
    private static boolean supplied(Machine machine, Opening o, AEKey key) {
        return FedSlots.stored(o, key) > 0 || o.extra() && Intake.takes(machine, o, key) == Intake.Answer.YES;
    }

    /** Where any of the patterns here would send this. */
    static List<Opening> ways(ServerLevel level, Workshop w, Part part, AEKey key) {
        return Stream.concat(Stream.of((Direction) null), w.aims.getOrDefault(key, Set.of()).stream()).flatMap(side -> ways(level, w, part, key, side, any -> true).stream()).distinct().toList();
    }

    /**
     * Where this may go in. What is for an installation as a whole goes to those that have nothing else in line, and that nobody wants to see empty.
     * The side that a pattern names comes before what the workshop is set to, as that is for all those that name none. But if this is nothing that
     * ever gets in there, it goes where it would without. In an installation only the sides that the player lets it in by count.
     */
    private static List<Opening> ways(ServerLevel level, Workshop w, Part part, AEKey key, @Nullable Direction side, Predicate<Part> open) {
        int bit = inputBit(key.getType());
        var meant = meant(part.machine, key, false, false);
        boolean any = part.machine.area != null && part == part.machine.whole;
        Predicate<Opening> free = o -> meant.test(o) && (!any || o.part != null && o.part.pending.isEmpty() && open.test(o.part));
        if (side != null) {
            var named = part.openings.stream().filter(o -> o.side == side && (o.face >= 0 || (o.bits(w) & bit) != 0) && free.test(o) && Intake.takes(part.machine, o, key) != Intake.Answer.NO).toList();
            if (!named.isEmpty()) return named;
        }
        return part.openings.stream().filter(o -> (o.bits(w) & bit) != 0 && free.test(o)).toList();
    }

    /** Whether it takes these, even if it has no room for more right now. Half of all mods call anything valid, so with something else in there that says nothing. */
    private static Intake.Answer takes(ServerLevel level, Workshop w, Part part, AEKey key, @Nullable Direction side) {
        var answer = Intake.Answer.NO;
        for (var o : ways(level, w, part, key, side, any -> true)) {
            var next = Intake.takes(part.machine, o, key);
            if (next == Intake.Answer.YES && !(key instanceof AEItemKey item && !takes(part.machine, o, item))) return next;
            if (next != Intake.Answer.NO) answer = Intake.Answer.FULL;
        }
        return answer;
    }

    private static Set<AEKey> blockingKeys(CoreBlockEntity core, Workshop w, List<GenericStack> batch) {
        var keys = new HashSet<AEKey>();
        for (var stack : batch) keys.add(stack.what().dropSecondary());
        for (var encoded : w.patterns) {
            if (encoded.isEmpty()) continue;
            var details = PatternDetailsHelper.decodePattern(encoded, core.getLevel());
            if (details == null) continue;
            for (var input : details.getInputs()) {
                for (var option : input.getPossibleInputs()) keys.add(option.what().dropSecondary());
            }
        }
        return keys;
    }

    /** All that shows through the sides that we put things in by, and what is still in line for them. */
    static Set<AEKey> inside(ServerLevel level, Workshop w, Part part) { return holds(level, w, part).keySet(); }

    /** And how much of it. Several sides often show the same slot, so only the one that shows the most counts. */
    static Map<AEKey, Long> holds(ServerLevel level, Workshop w, Part part) {
        var held = new HashMap<AEKey, Long>();
        for (var o : part.openings) {
            int bits = o.bits(w) | (o.face >= 0 && w.aimsAt(o.side) ? 21 : 0);
            if ((bits & 21) == 0) continue;
            for (var entry : o.strategies().entrySet()) {
                if ((bits & inputBit(entry.getKey())) == 0) continue;
                var inventory = entry.getValue().createWrapper(false, NO_CHANGE_LISTENER);
                if (inventory == null) continue;
                for (var stack : inventory.getAvailableStacks()) if (stack.getLongValue() > 0) held.merge(stack.getKey(), stack.getLongValue(), Math::max);
            }
        }
        for (var stack : part.pending) held.merge(stack.what(), stack.amount(), Long::sum);
        return held;
    }

    /**
     * Where the player has written it on a side of an installation it goes in there and nowhere else, whatever we think of that. All the rest goes where nothing of
     * its type is written, no matter which machine that is.
     */
    private static Predicate<Opening> admitted(Machine machine, AEKey key, boolean fuzzy) {
        var marks = machine.marks;
        boolean written = marks.writes(key, fuzzy);
        return o -> marks.takes(o.spot, key, fuzzy) && (written || o.part == null || o.part.admits(o, key));
    }
    /** But what belongs in the middle of an altar goes there first. The pedestals would take that as well. */
    private static Predicate<Opening> meant(Machine machine, AEKey key, boolean supplied, boolean fuzzy) {
        if (machine.area == null) return o -> supplied && o.part != null ? o.part.admits(o, key) : !strays(o, key);
        var admitted = admitted(machine, key, fuzzy);
        var middle = machine.middle;
        if (middle == null || !(key instanceof AEItemKey item) || middle.openings.stream().noneMatch(o -> (o.passes & 1) != 0 && admitted.test(o) && takes(machine, o, item))) return admitted;
        return o -> o.part == middle && admitted.test(o);
    }
    /** The same for what a supply brings. */
    static Predicate<Opening> served(ServerLevel level, Workshop w, Machine machine, AEKey key) { return meant(machine, key, true, w.fuzzy()); }

    /** Whether that is an ingredient of ours. But only as long as the player lets any of it in there, or else he wants to have it back. */
    private static boolean ours(Workshop w, Machine machine, Opening o, AEKey key) {
        if (!FedSlots.holds(machine, o, key)) return false;
        if (machine.area == null) return true;
        var admitted = admitted(machine, key, false).or(admitted(machine, key, w.fuzzy()));
        return Stream.concat(o.part.openings.stream(), machine.openings(o.level).stream())
                .anyMatch(way -> (way.passes & inputBit(key.getType())) != 0 && admitted.test(way) && FedSlots.leads(way.part, o, key));
    }

    /** Hives of different wood share a type. A composter has none. */
    static Object kind(ServerLevel level, BlockPos pos) {
        var tile = level.getBlockEntity(pos);
        return tile == null ? level.getBlockState(pos).getBlock() : tile.getType();
    }

    /** Whether it would only go where the products belong. */
    static boolean strays(Opening o, AEKey key) {
        if (CENTRIFUGES.isEmpty() || !(key instanceof AEItemKey item) || !(o.level.getBlockEntity(o.pos) instanceof BlockEntity tile) || !CENTRIFUGES.contains(tile.getType())) return false;
        if (o.part != null && o.part.strays.get(key) instanceof Boolean known) return known;
        var items = o.level.getCapability(Capabilities.ItemHandler.BLOCK, o.pos, o.side);
        var some = some(item);
        boolean strays = false;
        for (int slot = 0; items != null && slot < items.getSlots() && !strays; slot++) {
            if (!items.isItemValid(slot, NONSENSE)) continue;
            strays = items.isItemValid(slot, some);
            if (o.part != null) o.part.strays.put(key, strays);
            if (items.getStackInSlot(slot).isEmpty()) break; // All others would say the same.
        }
        return strays;
    }

    /** Whether it takes these at all, even if it has no room for more right now. */
    static boolean takes(Machine machine, Opening o, AEItemKey key) {
        if (!o.offers(AEKeyType.items())) return false;
        if (FedSlots.holds(machine, o, key)) return true;
        var some = some(key);
        var items = o.level.getCapability(Capabilities.ItemHandler.BLOCK, o.pos, o.side);
        var inside = o.level.getCapability(Capabilities.ItemHandler.BLOCK, o.pos, null);
        for (int slot = 0; items != null && slot < items.getSlots(); slot++) {
            if (adds(items, slot, some)) return true;
            var held = items.getStackInSlot(slot);
            if (held.isEmpty()) continue;
            // It is full or busy. Mekanism only gives a straight answer when asked about no side in particular.
            if (wants(items, slot, some)) return true;
            for (int same = 0; inside != null && same < inside.getSlots(); same++) {
                if (inside.getStackInSlot(same) == held && wants(inside, same, some)) return true;
            }
        }
        return false;
    }

    /** What to ask with. A coke oven has no use for a single log, and says that it takes none at all then. */
    static ItemStack some(AEItemKey key) { return key.toStack(key.getMaxStackSize()); }

    /** Whether any of these would go in there now. */
    static boolean adds(IItemHandler items, int slot, ItemStack some) { return items.insertItem(slot, some, true).getCount() < some.getCount(); }

    /** Half of all mods call anything valid, so only believe a slot that can say no as well. */
    private static boolean wants(IItemHandler items, int slot, ItemStack some) {
        return items.isItemValid(slot, some) && !items.isItemValid(slot, NONSENSE);
    }

    private static long send(CoreBlockEntity core, Machine machine, List<Opening> ways, GenericStack stack, IActionSource source) {
        var key = stack.what();
        long left = stack.amount();
        // Shared out, several machines could each be left with a bit too little. So first of all to one that has room for all of it.
        for (int pass = ways.size() < 2 ? 1 : 0; pass < 2 && left > 0; pass++) {
            for (var o : ways) {
                var inventory = o.storage(key.getType());
                long amount = left, room = inventory == null ? 0 : inventory.insert(key, amount, Actionable.SIMULATE, source);
                if (room <= 0 || pass == 0 && room < amount) continue;
                long went = FedSlots.watch(core, machine, o, key, () -> put(inventory, key, amount, source));
                left -= went;
                // The rest is for the same one as long as that takes more, or the next ingredient would find none empty.
                if (left <= 0 || went > 0 && inventory.insert(key, left, Actionable.SIMULATE, source) > 0) return stack.amount() - left;
            }
        }
        return stack.amount() - left;
    }

    /** What goes in at once: a stack, or as many buckets. */
    static long portion(AEKey key) { return key instanceof AEItemKey item ? item.getMaxStackSize() : 64L * key.getType().getAmountPerUnit(); }

    /** Some machines would take any number of items for a single stack, which is more than they can save. Others take no more than one at a time. */
    private static long put(MEStorage into, AEKey key, long amount, IActionSource source) {
        long sent = 0, went = 1;
        for (int times = 0; times < 64 && went > 0 && sent < amount; times++) sent += went = into.insert(key, Math.min(portion(key), amount - sent), Actionable.MODULATE, source);
        return sent;
    }

    /** The rest follows into the machine that got the first of it. */
    private static void deliver(CoreBlockEntity core, ServerLevel level, Workshop w, Part part, Predicate<Part> open, IActionSource source) {
        var machine = part.machine;
        if (machine.pressTargets != null) {
            var press = PressRouting.split(level, w, machine);
            if (press != null) press.deliver(core, w, machine);
            return;
        }
        for (var it = part.pending.listIterator(); it.hasNext();) {
            var stack = it.next();
            var ways = machine.inTurn(ways(level, w, part, stack.what(), part.sides.get(stack.what()), open));
            // One machine has begun this batch, so the rest is for that one, whatever the player has said since. Shared out, there would be a bit too little in each.
            if (ways.isEmpty() && part != machine.whole) ways = part.openings.stream().filter(o -> (o.offers & inputBit(stack.what().getType())) != 0 && part.admits(o, stack.what())).toList();
            long sent = send(core, machine, ways, stack, source);
            if (sent <= 0) continue;
            if (sent == stack.amount()) it.remove();
            else it.set(new GenericStack(stack.what(), stack.amount() - sent));
            core.dirty();
        }
        if (part.pending.isEmpty()) part.sides.clear();
    }

    public static void tick(CoreBlockEntity core) {
        var room = core.room();
        if (room == null) return;
        long time = core.getLevel().getGameTime();
        var level = storage(core);
        if (level == null) return;
        // It says nothing about a machine how long it stands still without us, or without power. In an installation others may have some.
        for (var w : room.workshops) for (var machine : w.machines) {
            if (!w.online) machine.since = time;
            if (!w.online || machine.flat && machine.area == null || w.rests() || machine.unset(level)) machine.able = time;
        }
        var grid = core.network().grid();
        if (grid == null) return;
        var me = grid.getStorageService().getInventory();
        var source = core.network().source();
        int total = 0;
        if (time % 20 == 0) room.returnCards(core, me, source);
        for (var w : room.workshops) {
            // Limits only have to be right within a second, and AE2 sums up its cells at most once per tick.
            if (time % 20 == 0 || w.online && !w.counted) w.count(grid.getStorageService());
            w.counted = w.online;
            if (!w.online) continue;
            if (!w.remainders.isEmpty()) returnRemainders(core, w, me, source);
            for (var machine : w.machines) {
                machine.look(core, level, w);
                total += machine.passing(level).size();
            }
        }
        if (total == 0) return;
        // Rotate a single bounded window over all openings that goods pass through, without flattening the lists. An installation
        // is served in parts if need be, a single machine as a whole when the window reaches its first side.
        int skip = Math.floorMod(time * POLL_BUDGET, total);
        int budget = Math.min(total, POLL_BUDGET);
        for (int pass = 0; pass < 2; pass++) {
            for (var w : room.workshops) {
                if (!w.online) continue;
                for (var machine : w.machines) {
                    var openings = machine.passing(level);
                    int from = skip, to = Math.min(openings.size(), skip + budget);
                    skip = Math.max(0, skip - openings.size());
                    if (from >= to) continue;
                    if (machine.area != null) openings = openings.subList(from, to);
                    if ((machine.area != null || from == 0) && machine.loaded(level)) {
                        if (machine.waits()) for (var part : machine.queues()) if (!part.pending.isEmpty()) deliver(core, level, w, part, any -> true, source);
                        if (w.remainders.isEmpty() && !w.rests()) pull(core, level, w, machine, openings, me, source);
                        if (w.remainders.isEmpty() && !w.rests() && !machine.unset(level) && w.busOnline && !w.bus.isEmpty()) {
                            var feed = new Feed(core, level, w, machine, grid.getStorageService(), source, time);
                            var here = Set.copyOf(openings);
                            // What nobody takes back has to go first.
                            for (var part : machine.inlets(level)) if (here.contains(part.door) && w.remainders.isEmpty()) feed.feed(part);
                        }
                    }
                    budget -= to - from;
                    if (budget == 0) return;
                }
            }
        }
    }

    private static void returnRemainders(CoreBlockEntity core, Workshop w, MEStorage me, IActionSource source) {
        for (var it = w.remainders.listIterator(); it.hasNext();) {
            var stack = it.next();
            long sent = me.insert(stack.what(), stack.amount(), Actionable.MODULATE, source);
            if (sent <= 0) continue;
            if (sent == stack.amount()) it.remove();
            else it.set(new GenericStack(stack.what(), stack.amount() - sent));
            core.dirty();
        }
    }

    private static void pull(CoreBlockEntity core, ServerLevel level, Workshop w, Machine machine, List<Opening> openings,
            MEStorage me, IActionSource source) {
        for (var o : openings) FedSlots.refresh(core, machine, o);
        if (machine.paused(level)) return;
        // Where the player names a side of an installation himself, he wants all that a bus would bring from there.
        boolean alone = machine.area == null;
        // An order names its ingredients. Left to itself, a bed has to give back the very seeds it is also supplied with.
        boolean guarded = alone && !machine.reviewed && !w.automatic();
        for (var o : openings) {
            int bits = o.bits(w);
            if ((bits & 42) == 0) continue;
            var tile = level.getBlockEntity(o.pos);
            boolean digs = tile != null && BOTTOM_ONLY.contains(tile.getType());
            if (alone && (PressRouting.toolFace(tile, o.side) || digs && o.side != Direction.DOWN)) continue;
            for (var entry : o.strategies().entrySet()) {
                if ((bits & (inputBit(entry.getKey()) << 1)) == 0) continue;
                var inventory = entry.getValue().createWrapper(true, NO_CHANGE_LISTENER);
                if (inventory == null) continue;
                for (var stack : inventory.getAvailableStacks()) {
                    var key = stack.getKey();
                    long amount = stack.getLongValue();
                    if (amount <= 0 || alone && protect(tile, o.side, key) || guarded && o.offers(entry.getKey()) && w.ingredient(key)) continue;
                    boolean mixed = ours(w, machine, o, key);
                    long capacity = me.insert(key, amount, Actionable.SIMULATE, source);
                    if (capacity <= 0) {
                        if (!mixed) {
                            machine.unsent = new GenericStack(key, amount);
                            machine.unsentUntil = level.getGameTime() + 200;
                        }
                        continue;
                    }
                    if (machine.unsent != null && key.equals(machine.unsent.what())) machine.unsent = null;
                    long taken = mixed ? FedSlots.extract(core, machine, o, key, capacity)
                            : inventory.extract(key, capacity, Actionable.MODULATE, source);
                    if (taken <= 0) continue;
                    machine.made(o.part);
                    long rest = taken - me.insert(key, taken, Actionable.MODULATE, source);
                    // Next to an ingredient of its kind the machine would take the product back as one.
                    if (rest > 0 && !mixed) rest -= put(inventory, key, rest, source);
                    if (rest > 0) {
                        retain(core, w, key, rest);
                        return;
                    }
                }
            }
        }
        var press = PressRouting.split(level, w, machine);
        if (press != null) press.collect(core, w, machine, me, source);
    }

    /** An ingredient that anybody could take out all the same. */
    private static boolean protect(BlockEntity tile, Direction side, AEKey key) {
        return VanillaReturns.protect(tile, side, key) || HAS_INDUSTRIAL && IndustrialReturns.protect(tile, key) || HAS_MEKANISM && MekanismReturns.protect(tile, key);
    }

    /** What the network has no room for: our own leftovers, then what machines could not get rid of. */
    static List<GenericStack> stuck(CoreBlockEntity core, Workshop w) {
        var stuck = new LinkedHashMap<AEKey, Long>();
        var grid = core.network().grid();
        for (var stack : w.remainders) {
            // What has only just been picked up goes there within a tick.
            if (grid != null && grid.getStorageService().getInventory().insert(stack.what(), stack.amount(), Actionable.SIMULATE, core.network().source()) == stack.amount()) continue;
            stuck.merge(stack.what(), stack.amount(), Long::sum);
        }
        long time = core.getLevel().getGameTime();
        for (var machine : w.machines) {
            if (machine.unsent != null && time < machine.unsentUntil) stuck.merge(machine.unsent.what(), machine.unsent.amount(), Long::sum);
        }
        return stuck.entrySet().stream().map(entry -> new GenericStack(entry.getKey(), entry.getValue())).toList();
    }

    /**
     * What this machine waits for, or in an installation the one that nothing moves in for the longest time, if that is so many ticks. Never
     * display an old failed attempt as current after the face, capacity or network has changed.
     */
    static @Nullable AEKey refused(CoreBlockEntity core, Workshop w, Machine machine, long still) {
        if (!w.online || core.network().grid() == null) return null;
        var level = storage(core);
        if (level == null || !machine.loaded(level)) return null;
        long now = level.getGameTime();
        for (var part : machine.queues().stream().sorted(Comparator.comparingLong(part -> -part.still(level))).toList()) {
            if (part.still(level) < still) break;
            if (!part.pending.isEmpty()) return part.pending.getFirst().what();
            var stack = part.refused;
            if (stack == null || now >= part.refusedUntil) continue;
            if (refusal(level, part, List.of(stack), List.of(ways(level, w, part, stack.what(), part.refusedAt(), any -> true)), core.network().source()) != null) return stack.what();
            part.refused = null;
        }
        return null;
    }

    static void retain(CoreBlockEntity core, Workshop w, AEKey key, long amount) {
        w.remainders.add(new GenericStack(key, amount));
        core.dirty();
    }

    /** Direct delivery from an AE crafting link. The link retains anything we cannot accept. */
    public static long insertSupply(CoreBlockEntity core, Workshop w, int slot, AEKey key, long amount,
            Actionable mode) {
        var room = core.room();
        if (room == null || !room.workshops.contains(w) || !w.online || !w.busOnline || w.bus.isEmpty()
                || key == null || inputBit(key.getType()) == 0 || amount <= 0 || slot < 0 || slot >= w.supplies.size()
                || core.network().grid() == null) return 0;
        var rule = w.supplies.get(slot);
        if (!key.equals(rule.key)) return 0;
        var level = storage(core);
        if (level == null) return 0;
        long left = amount;
        for (var machine : w.machines) {
            if (left == 0 || w.rests()) break;
            if (machine.unset(level) || !machine.loaded(level)) continue;
            left -= new Feed(core, level, w, machine, core.network().grid().getStorageService(), core.network().source(), level.getGameTime()).take(slot, left, mode);
        }
        return amount - left;
    }
}
