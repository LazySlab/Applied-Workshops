package dev.appliedworkshops;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.pedroksl.advanced_ae.common.patterns.IAdvPatternDetails;

/**
 * Advanced AE has patterns that say on which side of the machine each ingredient goes in, and providers of its own for them. Without it there are none,
 * and a version that lacks either of the two counts as not there. That is for whoever has an old one: he could play with it before, so he still can.
 */
final class Advanced {
    private static final ResourceLocation PROVIDER = ResourceLocation.fromNamespaceAndPath("advanced_ae", "small_adv_pattern_provider");
    private static final boolean THERE = BuiltInRegistries.ITEM.containsKey(PROVIDER) && readable();

    private Advanced() {}

    private static boolean readable() {
        try {
            // By name, as anything that mentions it does not even load without it. The method has to be the very one that we are compiled for.
            return Class.forName("net.pedroksl.advanced_ae.common.patterns.IAdvPatternDetails").getMethod("getDirectionMap").getReturnType() == HashMap.class;
        } catch (ReflectiveOperationException | LinkageError other) {
            return false;
        }
    }

    /** The one for nine patterns, as a block, or nothing if the mod is not there. */
    static ItemStack provider() { return THERE ? new ItemStack(BuiltInRegistries.ITEM.get(PROVIDER)) : ItemStack.EMPTY; }
    static boolean owns(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(PROVIDER.getNamespace()); }

    static boolean is(IPatternDetails pattern) { return THERE && Patterns.is(pattern); }
    /** By the world, as in there. Ingredients that may go in anywhere have none. */
    static Map<AEKey, Direction> sides(IPatternDetails pattern) { return is(pattern) ? Patterns.sides(pattern) : Map.of(); }

    private static final class Patterns {
        static boolean is(IPatternDetails pattern) { return pattern instanceof IAdvPatternDetails; }
        static Map<AEKey, Direction> sides(IPatternDetails pattern) { return ((IAdvPatternDetails) pattern).getDirectionMap(); }
    }
}
