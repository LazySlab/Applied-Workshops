package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Tells our unprocessed ingredients from products of the same kind. Looking at every side right before and
 * right after a handoff, a slot that grew holds what we put in: the machine cannot run in between. The slot is
 * forgotten as soon as it is empty or holds something else.
 */
final class FedSlots {
    static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    static final boolean CHEMICALS = MEKANISM && ModList.get().isLoaded("appmek");

    /** One side's slots or tanks. Indexes are only meaningful for that side. */
    interface View {
        int size();
        long amount(int slot, AEKey key);
        boolean full(int slot);
        /** Takes from exactly this slot, except for fluids: see {@link Fluids#take}. */
        long take(int slot, AEKey key, long amount);
    }

    private FedSlots() {}

    private static int kind(AEKeyType type) { return type == AEKeyType.items() ? 0 : type == AEKeyType.fluids() ? 1 : 2; }

    /** Stays the same for as long as the machine stands, unlike its place in a list. Saved, so never change it. */
    static int port(Machine machine, Opening o, int kind) {
        if (o.face >= 0) return kind << 3 | o.face;
        var at = o.pos.subtract(machine.pos);
        return kind << 18 | o.side.ordinal() << 15 | at.getZ() << 10 | at.getY() << 5 | at.getX();
    }

    static View view(Opening o, AEKeyType type) {
        if (type == AEKeyType.items()) {
            var items = o.level.getCapability(Capabilities.ItemHandler.BLOCK, o.pos, o.side);
            return items == null ? null : new Items(items);
        }
        if (type == AEKeyType.fluids()) {
            var fluids = o.level.getCapability(Capabilities.FluidHandler.BLOCK, o.pos, o.side);
            return fluids == null ? null : new Fluids(fluids);
        }
        return CHEMICALS ? ChemicalView.of(o.level, o.pos, o.side) : null;
    }

    /** How much of it there is behind this side, ours or not. */
    static long stored(Opening o, AEKey key) {
        var view = view(o, key.getType());
        long sum = 0;
        for (int slot = 0; view != null && slot < view.size(); slot++) sum += view.amount(slot, key);
        return sum;
    }

    static boolean full(Opening o, AEKey key) {
        var view = view(o, key.getType());
        for (int slot = 0; view != null && slot < view.size(); slot++) if (view.amount(slot, key) > 0 && view.full(slot)) return true;
        return false;
    }

    /** Runs one real insertion and remembers which slots it filled. */
    static long watch(CoreBlockEntity core, Machine machine, Opening into, AEKey key, LongSupplier insertion) {
        long moved = machine.reviewed ? insertion.getAsLong() : compare(core, machine, into, key, insertion);
        if (moved > 0) machine.worked(into.part);
        return moved;
    }

    private static long compare(CoreBlockEntity core, Machine machine, Opening into, AEKey key, LongSupplier insertion) {
        // The blocks of an installation may share a tank. Which do shows the first time; asking all of them again and again is slow.
        var known = into.shared.get(key);
        var openings = known == null ? machine.openings(into.level) : known;
        var views = new View[openings.size()];
        var before = new long[views.length][];
        for (int i = 0; i < views.length; i++) {
            var o = openings.get(i);
            var view = views[i] = o.offers(key.getType()) ? view(o, key.getType()) : null;
            if (view == null) continue;
            before[i] = new long[view.size()];
            for (int slot = 0; slot < before[i].length; slot++) before[i][slot] = view.amount(slot, key);
        }
        long moved = insertion.getAsLong();
        if (moved <= 0) return moved;
        var touched = new ArrayList<Opening>();
        for (int i = 0; i < views.length; i++) {
            var o = openings.get(i);
            boolean grew = o.pos.equals(into.pos);
            for (int slot = 0; views[i] != null && slot < Math.min(before[i].length, views[i].size()); slot++) {
                if (views[i].amount(slot, key) <= before[i][slot]) continue;
                grew = true;
                if (!key.equals(machine.fed.computeIfAbsent(port(machine, o, kind(key.getType())), port -> new HashMap<>()).put(slot, key))) core.dirty();
            }
            if (grew) touched.add(o);
        }
        if (known == null && into.face < 0) into.shared.put(key, List.copyOf(touched));
        return moved;
    }

    /** Drops slots whose ingredient is gone, so a product appearing there later is collected normally. */
    static void refresh(CoreBlockEntity core, Machine machine, Opening o) {
        for (int kind = 0; kind < 3 && !machine.fed.isEmpty(); kind++) {
            int port = port(machine, o, kind);
            var slots = machine.fed.get(port);
            if (slots == null) continue;
            var view = view(o, slots.values().iterator().next().getType());
            // No interface says nothing about what is inside: a multiblock has none until it came together again.
            if (view == null || view.size() == 0
                    || !slots.entrySet().removeIf(e -> e.getKey() >= view.size() || view.amount(e.getKey(), e.getValue()) == 0)) continue;
            if (slots.isEmpty()) machine.fed.remove(port);
            core.dirty();
        }
    }

    static boolean holds(Machine machine, Opening o, AEKey key) {
        var slots = machine.fed.get(port(machine, o, kind(key.getType())));
        return slots != null && slots.containsValue(key);
    }

    /** Whether what goes into that machine shows up behind this side of another one as well. After a restart nobody can tell until something has gone in once more, and both of them hold it. */
    static boolean leads(Part into, Opening o, AEKey key) {
        if (into == o.part) return true;
        var known = into.openings.stream().map(way -> way.shared.get(key)).filter(Objects::nonNull).findFirst();
        return known.isPresent() ? known.get().contains(o) : into.openings.stream().anyMatch(way -> holds(into.machine, way, key));
    }

    /** Extracts a product next to an ingredient of the same kind, and leaves the ingredient. */
    static long extract(CoreBlockEntity core, Machine machine, Opening from, AEKey key, long wanted) {
        var view = view(from, key.getType());
        var ours = machine.fed.get(port(machine, from, kind(key.getType())));
        long taken = 0;
        for (int slot = 0; view != null && slot < view.size() && taken < wanted; slot++) {
            long held = view.amount(slot, key);
            if (held == 0 || key.equals(ours.get(slot))) continue;
            long kept = view instanceof Fluids ? ours.keySet().stream().mapToLong(tank -> view.amount(tank, key)).sum() : 0;
            long got = view.take(slot, key, Math.min(held, wanted - taken));
            if (view instanceof Fluids tanks) {
                // It came out of our tank after all. Back it goes; what nobody takes back goes on to the network, never lost.
                long back = Math.clamp(kept - ours.keySet().stream().mapToLong(tank -> view.amount(tank, key)).sum(), 0, got);
                if (back > 0) got -= watch(core, machine, from, key, () -> tanks.handler.fill(((AEFluidKey) key).toStack((int) back), FluidAction.EXECUTE));
            }
            taken += got;
        }
        return taken;
    }

    private record Items(IItemHandler handler) implements View {
        @Override public int size() { return handler.getSlots(); }
        @Override public long amount(int slot, AEKey key) {
            var stack = handler.getStackInSlot(slot);
            return ((AEItemKey) key).matches(stack) ? stack.getCount() : 0;
        }
        @Override public boolean full(int slot) {
            var stack = handler.getStackInSlot(slot);
            return stack.getCount() >= Math.min(stack.getMaxStackSize(), handler.getSlotLimit(slot));
        }
        @Override public long take(int slot, AEKey key, long amount) {
            int count = (int) Math.min(amount, Integer.MAX_VALUE);
            if (!((AEItemKey) key).matches(handler.extractItem(slot, count, true))) return 0;
            return handler.extractItem(slot, count, false).getCount();
        }
    }

    private record Fluids(IFluidHandler handler) implements View {
        @Override public int size() { return handler.getTanks(); }
        @Override public long amount(int slot, AEKey key) {
            var fluid = handler.getFluidInTank(slot);
            return ((AEFluidKey) key).matches(fluid) ? fluid.getAmount() : 0;
        }
        @Override public boolean full(int slot) { return handler.getFluidInTank(slot).getAmount() >= handler.getTankCapacity(slot); }
        /** drain() picks the tank by itself. Try one unit, and only go on if it came out of this one. */
        @Override public long take(int slot, AEKey key, long amount) {
            var fluid = (AEFluidKey) key;
            long before = amount(slot, key);
            int got = handler.drain(fluid.toStack(1), FluidAction.EXECUTE).getAmount();
            if (amount > 1 && amount(slot, key) < before) got += handler.drain(fluid.toStack((int) amount - 1), FluidAction.EXECUTE).getAmount();
            return got;
        }
    }
}
