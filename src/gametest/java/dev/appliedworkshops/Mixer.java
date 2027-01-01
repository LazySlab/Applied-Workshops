package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.ItemStackHandler;

/** A machine that takes just anything in any of its slots until they are full, as those of some mods do. The last slot is for what it makes. Enchanting tables in the rooms borrow it. */
class Mixer extends ItemStackHandler {
    record Recipe(GenericStack made, GenericStack... of) {}
    private final int in, ticks;
    private final List<Recipe> recipes;
    private int worked;
    /** Then it takes nothing at all. */
    boolean locked;

    Mixer(int in, int ticks, Recipe... recipes) {
        super(in + 1);
        this.in = in;
        this.ticks = ticks;
        this.recipes = List.of(recipes);
    }

    static Mixer upload(AutoRig rig, int in, int ticks, Recipe... recipes) {
        return new Mixer(in, ticks, recipes).connect(rig, rig.upload("minecraft:enchanting_table", tile -> {}).pos);
    }
    Mixer connect(AutoRig rig, BlockPos pos) {
        Tanks.lend(pos, this);
        rig.h.onEachTick(this::work);
        return this;
    }

    @Override public boolean isItemValid(int slot, ItemStack stack) { return slot < in && !locked; }
    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return slot < in ? ItemStack.EMPTY : super.extractItem(slot, amount, simulate); }

    int count(GenericStack of) { return IntStream.range(0, in).mapToObj(this::getStackInSlot).filter(((AEItemKey) of.what())::matches).mapToInt(ItemStack::getCount).sum(); }

    private void work() {
        var able = recipes.stream().filter(recipe -> Stream.of(recipe.of).allMatch(part -> count(part) >= part.amount()) && fits(recipe.made)).findFirst();
        worked = able.isEmpty() ? 0 : worked + 1;
        if (able.isEmpty() || worked < ticks) return;
        worked = 0;
        for (var part : able.get().of) {
            int left = (int) part.amount();
            for (int slot = 0; slot < in; slot++) if (((AEItemKey) part.what()).matches(getStackInSlot(slot))) left -= super.extractItem(slot, left, false).getCount();
        }
        var made = able.get().made;
        setStackInSlot(in, ((AEItemKey) made.what()).toStack(getStackInSlot(in).getCount() + (int) made.amount()));
    }
    private boolean fits(GenericStack made) {
        var there = getStackInSlot(in);
        return there.isEmpty() || ((AEItemKey) made.what()).matches(there) && there.getCount() + made.amount() <= there.getMaxStackSize();
    }
}
