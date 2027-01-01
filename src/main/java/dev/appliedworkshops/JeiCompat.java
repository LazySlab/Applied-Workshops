package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/** Lets items, fluids and chemicals be dragged into the ghost slots, or to where one looks for them. Only JEI loads this class. */
@JeiPlugin
public final class JeiCompat implements IModPlugin, IGhostIngredientHandler<CoreScreen> {
    private static final boolean CHEMICALS = ModList.get().isLoaded("appmek");

    @Override public ResourceLocation getPluginUid() { return AppliedWorkshops.id("jei"); }
    @Override public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGhostIngredientHandler(CoreScreen.class, this);
    }

    @Override
    public <I> List<Target<I>> getTargetsTyped(CoreScreen screen, ITypedIngredient<I> dragged, boolean start) {
        AEKey key = key(dragged.getIngredient());
        if (key == null) return List.of();
        if (start) screen.finder.stay(); // He means the page that he sees.
        var sides = screen.set.drops(key);
        Stream<Target<I>> places = screen.data.getBoolean("set") && !sides.isEmpty()
                ? sides.entrySet().stream().map(side -> target(side.getKey(), () -> side.getValue().accept(key)))
                : screen.ghosts.stream().flatMap(row -> IntStream.range(0, row.size()).mapToObj(slot -> target(row.area(slot), () -> row.drop(key, slot))));
        return Stream.concat(places, Stream.ofNullable(screen.field()).map(area -> JeiCompat.<I>target(area, () -> screen.look(key)))).toList();
    }
    private static <I> Target<I> target(Rect2i area, Runnable drop) {
        return new Target<>() {
            @Override public Rect2i getArea() { return area; }
            @Override public void accept(I ignored) { drop.run(); }
        };
    }
    @Override public void onComplete() {}

    static @Nullable AEKey key(Object ingredient) {
        if (ingredient instanceof ItemStack stack) return AEItemKey.of(stack);
        if (ingredient instanceof FluidStack stack) return AEFluidKey.of(stack);
        return CHEMICALS ? ChemicalView.key(ingredient) : null;
    }
}
