package dev.appliedworkshops;

import com.glodblock.github.modularbees.common.MBSingletons;
import com.glodblock.github.modularbees.common.recipe.TreaterRecipe;
import com.glodblock.github.modularbees.common.tileentities.hive.TileBeehiveTreater;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.wrapper.ForwardingItemHandler;

/**
 * Loaded only with Modular Bees. Its treater accepts anything and never gives it back, though it eats nothing but bee food.
 * Among the rooms it takes only that: nobody can reach in to clear it out, and an order would wait for the rest for good.
 */
final class TreaterPort extends ForwardingItemHandler {
    private final Level level;

    private TreaterPort(TileBeehiveTreater treater) {
        super(treater.getItemInventory());
        level = treater.getLevel();
    }

    static void register(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.ItemHandler.BLOCK, (level, pos, state, tile, side) -> level.dimension() == Machine.ROOMS
                && tile instanceof TileBeehiveTreater treater ? new TreaterPort(treater) : null, MBSingletons.MODULAR_TREATER);
    }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        return level.getRecipeManager().getAllRecipesFor(TreaterRecipe.TYPE).stream().anyMatch(recipe -> recipe.value().isValidInput(stack));
    }
    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return isItemValid(slot, stack) ? super.insertItem(slot, stack, simulate) : stack;
    }
}
