package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import java.util.List;
import java.util.stream.Stream;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.recipes.ChemicalDissolutionRecipe;
import mekanism.api.recipes.CombinerRecipe;
import mekanism.api.recipes.ItemStackToItemStackRecipe;
import mekanism.api.recipes.MekanismRecipe;
import mekanism.api.recipes.PressurizedReactionRecipe;
import mekanism.api.recipes.SawmillRecipe;
import mekanism.api.recipes.chemical.ItemStackChemicalToItemStackRecipe;
import mekanism.api.recipes.chemical.ItemStackToChemicalRecipe;
import mekanism.api.recipes.ingredients.ItemStackIngredient;
import mekanism.common.block.attribute.Attribute;
import mekanism.common.block.attribute.AttributeTier;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.recipe.lookup.IRecipeLookupHandler;
import mekanism.common.tier.FactoryTier;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.machine.TileEntityFormulaicAssemblicator;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Optional Mekanism integration. Its machines keep their ingredients to themselves, but hand out the formula they work by. */
final class MekanismReturns {
    private MekanismReturns() {}

    static boolean protect(BlockEntity tile, AEKey key) {
        return tile instanceof TileEntityFormulaicAssemblicator machine && key instanceof AEItemKey item && item.matches(machine.getFormulaSlot().getStack());
    }

    /** So many of these it uses up at once, at least. Copper with tin goes in by threes, and with redstone one by one. */
    static int load(@Nullable BlockEntity tile, ItemStack stack) {
        if (!(tile instanceof IRecipeLookupHandler<?> machine)) return 1;
        return (int) machine.getRecipeType().getRecipes(tile.getLevel()).stream().flatMap(recipe -> inputs(recipe)).filter(input -> input.testType(stack))
                .mapToLong(input -> input.getNeededAmount(stack)).min().orElse(1);
    }

    /** None of its slots is for this, whatever lies in there. Only those for products call anything valid. */
    static boolean useless(@Nullable BlockEntity tile, ItemStack stack) {
        var slots = tile instanceof TileEntityMekanism machine ? machine.getInventorySlots(null) : List.<IInventorySlot>of();
        return !slots.isEmpty() && slots.stream().allMatch(slot -> slot instanceof OutputInventorySlot || !slot.isItemValid(stack));
    }

    static boolean assembles(@Nullable BlockEntity tile) { return tile instanceof TileEntityFormulaicAssemblicator; }

    /** Each slot of a factory is a line of its own, whoever makes them. */
    static boolean lines(BlockState state) { return Attribute.get(state.getBlock(), AttributeTier.class) instanceof AttributeTier<?> size && size.tier() instanceof FactoryTier; }

    private static Stream<ItemStackIngredient> inputs(MekanismRecipe recipe) {
        if (recipe instanceof ItemStackToItemStackRecipe one) return Stream.of(one.getInput());
        if (recipe instanceof ItemStackChemicalToItemStackRecipe<?, ?, ?> one) return Stream.of(one.getItemInput());
        if (recipe instanceof ChemicalDissolutionRecipe one) return Stream.of(one.getItemInput());
        if (recipe instanceof ItemStackToChemicalRecipe<?, ?> one) return Stream.of(one.getInput());
        if (recipe instanceof SawmillRecipe one) return Stream.of(one.getInput());
        if (recipe instanceof PressurizedReactionRecipe one) return Stream.of(one.getInputSolid());
        if (recipe instanceof CombinerRecipe two) return Stream.of(two.getMainInput(), two.getExtraInput());
        return Stream.of();
    }
}
