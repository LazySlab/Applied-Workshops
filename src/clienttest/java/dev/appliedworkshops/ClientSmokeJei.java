package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Finds something in JEI's own list to drag. Loaded by JEI, and by the smoke test only with JEI there. */
@JeiPlugin
public final class ClientSmokeJei implements IModPlugin {
    private static IJeiRuntime runtime;
    @Override public ResourceLocation getPluginUid() { return AppliedWorkshops.id("smoke"); }
    @Override public void onRuntimeAvailable(IJeiRuntime available) { runtime = available; }

    record Found(int x, int y, AEKey what) {}

    static void search(String text) { runtime.getIngredientFilter().setFilterText(text); }

    /** Leaves the pointer on the first thing listed that is no item. */
    static @Nullable Found find(Minecraft mc, String type) {
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        for (int y = 4; y < height; y += 6) {
            for (int x = width * 3 / 4; x < width; x += 6) {
                ClientSmoke.point(mc, x, y);
                var listed = runtime.getIngredientListOverlay().getIngredientUnderMouse();
                AEKey what = listed.map(found -> JeiCompat.key(found.getIngredient())).orElse(null);
                if (what != null && what.getType().getId().toString().equals(type)) return new Found(x, y, what);
            }
        }
        return null;
    }
}
