package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;

/**
 * Works as the machines of Modern Industrialization do, which there are none of in this version: any item may lie in any slot and any liquid in any tank, and as soon as there is
 * enough for a batch somewhere in there it begins. A side may lead to some of them only, like the hatches of a structure. Products have a slot or a tank each, after those of
 * the ingredients, and nothing else comes out again. Enchanting tables in the rooms borrow it.
 */
final class Hatches {
    private static final int CAPACITY = 64_000;
    private final List<GenericStack> made, of;
    private final int slots, tanks, ticks;
    private final ItemStackHandler items;
    private final FluidStack[] fluids;
    private final Map<Direction, View> sides = new EnumMap<>(Direction.class);
    private int worked;
    /** Then there is a slot or a tank for each ingredient, in this order, and it takes nothing else. */
    boolean locked;
    /** Ingredients that only have to be there, and are not used up. */
    Set<AEKey> stay = Set.of();

    Hatches(int slots, int tanks, int ticks, List<GenericStack> made, List<GenericStack> of) {
        this.slots = slots;
        this.tanks = tanks;
        this.ticks = ticks;
        this.made = made;
        this.of = of;
        items = new ItemStackHandler(slots + kind(made, false).size());
        fluids = new FluidStack[tanks + kind(made, true).size()];
        Arrays.fill(fluids, FluidStack.EMPTY);
    }
    private static List<GenericStack> kind(List<GenericStack> all, boolean flows) { return all.stream().filter(stack -> stack.what() instanceof AEFluidKey == flows).toList(); }

    /** Those of its slots and tanks that this side leads to. Without any that is said about, every side leads to all of them. */
    Hatches side(Direction side, int[] slots, int[] tanks) {
        sides.put(side, new View(slots, tanks));
        return this;
    }
    /** Where the products come out. */
    Hatches out(Direction side) { return side(side, IntStream.range(slots, items.getSlots()).toArray(), IntStream.range(tanks, fluids.length).toArray()); }

    /** The table stands there already, so the machine that it belongs to has to look again. */
    Hatches connect(Machine machine, BlockPos table) {
        var all = new View(IntStream.range(0, items.getSlots()).toArray(), IntStream.range(0, fluids.length).toArray());
        Tanks.lend(table, side -> sides.isEmpty() || side == null ? all : sides.get(side));
        machine.improved();
        return this;
    }
    void runs(GameTestHelper h) { h.onEachTick(this::work); }

    /** So much of it is there for the next batches. */
    long held(AEKey key) {
        return key instanceof AEItemKey item ? IntStream.range(0, slots).mapToObj(items::getStackInSlot).filter(item::matches).mapToLong(ItemStack::getCount).sum()
                : Arrays.stream(fluids, 0, tanks).filter(((AEFluidKey) key)::matches).mapToLong(FluidStack::getAmount).sum();
    }

    private void work() {
        worked = of.stream().allMatch(part -> held(part.what()) >= part.amount()) && fits() ? worked + 1 : 0;
        if (worked < ticks) return;
        worked = 0;
        for (var part : of) if (!stay.contains(part.what())) {
            int left = (int) part.amount();
            if (part.what() instanceof AEItemKey item) for (int slot = 0; slot < slots; slot++) { if (item.matches(items.getStackInSlot(slot))) left -= items.extractItem(slot, left, false).getCount(); }
            else for (int tank = 0; tank < tanks; tank++) if (((AEFluidKey) part.what()).matches(fluids[tank])) {
                int some = Math.min(left, fluids[tank].getAmount());
                fluids[tank] = some == fluids[tank].getAmount() ? FluidStack.EMPTY : new FluidStack(fluids[tank], fluids[tank].getAmount() - some);
                left -= some;
            }
        }
        int slot = slots, tank = tanks;
        for (var product : made) {
            if (product.what() instanceof AEItemKey item) items.setStackInSlot(slot, item.toStack(items.getStackInSlot(slot++).getCount() + (int) product.amount()));
            else fluids[tank] = ((AEFluidKey) product.what()).toStack(fluids[tank++].getAmount() + (int) product.amount());
        }
    }
    private boolean fits() {
        int slot = slots, tank = tanks;
        for (var product : made) if (product.what() instanceof AEItemKey item ? items.getStackInSlot(slot++).getCount() + product.amount() > item.getMaxStackSize() : fluids[tank++].getAmount() + product.amount() > CAPACITY) return false;
        return true;
    }
    private boolean meant(boolean flows, int place, AEKey key) { return !locked || kind(of, flows).get(place).what().equals(key); }

    private final class View implements IItemHandler, IFluidHandler {
        private final int[] slots, tanks;
        View(int[] slots, int[] tanks) {
            this.slots = slots;
            this.tanks = tanks;
        }

        @Override public int getSlots() { return slots.length; }
        @Override public ItemStack getStackInSlot(int slot) { return items.getStackInSlot(slots[slot]); }
        @Override public int getSlotLimit(int slot) { return items.getSlotLimit(slots[slot]); }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return slots[slot] < Hatches.this.slots && meant(false, slots[slot], AEItemKey.of(stack)); }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return !stack.isEmpty() && isItemValid(slot, stack) ? items.insertItem(slots[slot], stack, simulate) : stack; }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return slots[slot] < Hatches.this.slots ? ItemStack.EMPTY : items.extractItem(slots[slot], amount, simulate); }

        @Override public int getTanks() { return tanks.length; }
        @Override public FluidStack getFluidInTank(int tank) { return fluids[tanks[tank]].copy(); }
        @Override public int getTankCapacity(int tank) { return CAPACITY; }
        @Override public boolean isFluidValid(int tank, FluidStack stack) { return tanks[tank] < Hatches.this.tanks && meant(true, tanks[tank], AEFluidKey.of(stack)); }

        /** Where there is some already, or else into one that is empty. */
        @Override public int fill(FluidStack stack, FluidAction action) {
            if (stack.isEmpty()) return 0;
            int into = -1;
            for (int tank = 0; tank < tanks.length; tank++) {
                var there = fluids[tanks[tank]];
                if (!isFluidValid(tank, stack) || !there.isEmpty() && !there.isFluidEqual(stack)) continue;
                if (into < 0 || !there.isEmpty() && fluids[into].isEmpty()) into = tanks[tank];
            }
            if (into < 0) return 0;
            int before = fluids[into].getAmount(), moved = Math.min(stack.getAmount(), CAPACITY - before);
            if (action.execute() && moved > 0) fluids[into] = new FluidStack(stack, before + moved);
            return moved;
        }
        @Override public FluidStack drain(FluidStack stack, FluidAction action) {
            for (int tank : tanks) if (tank >= Hatches.this.tanks && !stack.isEmpty() && fluids[tank].isFluidEqual(stack)) return drain(tank, stack.getAmount(), action);
            return FluidStack.EMPTY;
        }
        @Override public FluidStack drain(int amount, FluidAction action) {
            for (int tank : tanks) if (tank >= Hatches.this.tanks && !fluids[tank].isEmpty()) return drain(tank, amount, action);
            return FluidStack.EMPTY;
        }
        private FluidStack drain(int tank, int amount, FluidAction action) {
            var some = new FluidStack(fluids[tank], Math.min(amount, fluids[tank].getAmount()));
            if (action.execute()) fluids[tank] = some.getAmount() == fluids[tank].getAmount() ? FluidStack.EMPTY : new FluidStack(some, fluids[tank].getAmount() - some.getAmount());
            return some;
        }
    }
}
