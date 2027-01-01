package dev.appliedworkshops;
import static dev.appliedworkshops.CoreScreen.RX;
import static dev.appliedworkshops.CoreScreen.tr;

import appeng.api.behaviors.ContainerItemStrategies;
import appeng.api.behaviors.EmptyingAction;
import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.client.gui.me.common.StackSizeRenderer;
import appeng.core.localization.ButtonToolTips;
import appeng.core.localization.Tooltips;
import java.util.function.IntConsumer;
import java.util.function.ObjIntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * A row of slots that name a resource and never hold one. They work like AE2's config slots: click with an item, right-click
 * with a container for what is inside, shift-click something in the inventory, or drag it in from JEI.
 */
final class GhostSlots {
    private static final boolean JEI = ModList.get().isLoaded("jei");
    private final CoreScreen screen;
    private int y;
    private final ObjIntConsumer<AEKey> set;
    private final IntConsumer pick, amount;
    private ListTag entries = new ListTag();

    /** Pick is the empty-handed click, and amount the middle one, as in AE2. */
    GhostSlots(CoreScreen screen, ObjIntConsumer<AEKey> set, IntConsumer pick, IntConsumer amount) {
        this.screen = screen;
        this.set = set;
        this.pick = pick;
        this.amount = amount;
    }

    static Component hint() { return JEI ? tr("ghost_jei") : tr("ghost"); }

    /** Returns the slot under an empty hand, with its name already in the tooltip, or -1. */
    int draw(GuiGraphics g, int y, ListTag entries, int selected) {
        this.y = y;
        this.entries = entries;
        screen.ghosts.add(this);
        var minecraft = Minecraft.getInstance();
        ItemStack held = screen.getMenu().getCarried();
        int hovered = -1;
        for (int i = 0; i < entries.size(); i++) {
            int slot = i, x = RX + i * 18;
            if (screen.slot(g, x, y, i == selected)) hovered = i;
            if (i == selected) CoreScreen.frame(g, x, y, 18, 18, CoreScreen.PICKED);
            AEKey key = key(i);
            if (key != null) {
                AEKeyRendering.drawInGui(minecraft, g, x + 1, y + 1, key);
                long amount = entries.getCompound(i).getLong("amount");
                if (amount > 0) StackSizeRenderer.renderSizeLabel(g, minecraft.font, x + 1, y + 1, key.formatAmount(amount, AmountFormat.SLOT));
            }
            screen.hit(x, y, 18, 18, () -> click(slot, false), () -> click(slot, true), -1, CoreScreen.NONE);
        }
        if (hovered < 0) return -1;
        AEKey inside = inside(held), named = key(hovered);
        if (inside != null) screen.heldTips = Tooltips.getEmptyingTooltip(ButtonToolTips.SetAction, held,
                new EmptyingAction(inside.getDisplayName(), inside, 1));
        if (named != null) screen.tips.add(named.getDisplayName());
        return hovered;
    }

    @Nullable AEKey key(int slot) { return screen.key(entries.getCompound(slot).getCompound("key")); }

    private void click(int slot, boolean right) {
        ItemStack held = screen.getMenu().getCarried();
        AEKey inside = right ? inside(held) : null;
        if (held.isEmpty()) pick.accept(slot);
        else drop(inside == null ? AEItemKey.of(held) : inside, slot);
    }

    /** Asks how many of what is named there. False if the pointer is on none of these slots. */
    boolean count(double x, double y) {
        for (int slot = 0; slot < size(); slot++) {
            if (!area(slot).contains((int) x, (int) y) || key(slot) == null) continue;
            amount.accept(slot);
            return true;
        }
        return false;
    }

    static @Nullable AEKey inside(ItemStack held) {
        var content = ContainerItemStrategies.getContainedStack(held.copyWithCount(1));
        return content != null && content.amount() > 0 && CoreActions.nameable(content.what()) ? content.what() : null;
    }

    /** The next free slot, unless one names it already. */
    void fill(ItemStack stack) {
        AEKey key = AEItemKey.of(stack);
        int free = -1;
        for (int i = entries.size() - 1; i >= 0; i--) {
            AEKey named = key(i);
            if (key.equals(named)) return;
            if (named == null) free = i;
        }
        if (free >= 0) drop(key, free);
    }

    int size() { return entries.size(); }
    Rect2i area(int slot) { return new Rect2i(screen.getGuiLeft() + RX + slot * 18 + 1, screen.getGuiTop() + y + 1, 16, 16); }
    void drop(AEKey key, int slot) { if (!screen.getMenu().leaving()) set.accept(key, slot); }
}
