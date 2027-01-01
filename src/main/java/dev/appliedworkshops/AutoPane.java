package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.GOOD;
import static dev.appliedworkshops.CoreScreen.MUTED;
import static dev.appliedworkshops.CoreScreen.NONE;
import static dev.appliedworkshops.CoreScreen.PROVIDERS;
import static dev.appliedworkshops.CoreScreen.PY;
import static dev.appliedworkshops.CoreScreen.RW;
import static dev.appliedworkshops.CoreScreen.RX;
import static dev.appliedworkshops.CoreScreen.TEXT;
import static dev.appliedworkshops.CoreScreen.WARN;
import static dev.appliedworkshops.CoreScreen.list;
import static dev.appliedworkshops.CoreScreen.t;
import static dev.appliedworkshops.CoreScreen.tr;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.core.definitions.AEBlocks;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** The production page below its machines while no provider is in: how to begin, or what goes on by itself and when it stops. */
final class AutoPane {
    private static final int HEIGHT = 54;
    private final CoreScreen screen;
    private final GhostSlots limits;

    AutoPane(CoreScreen screen) {
        this.screen = screen;
        limits = new GhostSlots(screen, this::name, this::edit, this::edit);
    }

    /** Where the blocking switch would be. */
    void state(GuiGraphics g) {
        if (!screen.selected.contains("running")) return;
        boolean running = screen.selected.getBoolean("running"), flat = running && screen.selected.contains("flat"), asks = running && !flat && CoreScreen.asks(screen.selected);
        int y = PROVIDERS + screen.below();
        screen.right(g, flat ? t("no_power") : asks ? t(screen.selected.contains("unset") ? "no_way_out" : "no_way_in") : screen.running(screen.selected), RX + 124, y + 3, 56, flat || asks ? WARN : running ? GOOD : screen.offline());
        if (flat && screen.over(RX + 124, y, 56, 14)) screen.tips.add(tr("no_power_tip"));
    }

    void draw(GuiGraphics g) {
        var menu = screen.getMenu();
        int y = PY + screen.below();
        if (PatternDetailsHelper.isEncodedPattern(menu.getCarried())) {
            Runnable refuse = () -> menu.refuse(AppliedWorkshops.message("no_slot"));
            screen.hit(RX, y, RW, HEIGHT, refuse, refuse, -1, NONE);
        }
        if (!screen.data.contains("limits")) {
            lesson(g, y, AEBlocks.INSCRIBER.stack(), t("learn_machine"));
            lesson(g, y + 18, new ItemStack(BuiltInRegistries.ITEM.get(AppliedWorkshops.id("selection_tool"))), t("learn_area"));
            lesson(g, y + 36, AEBlocks.PATTERN_PROVIDER.stack(), t("learn_orders"));
            return;
        }
        var stuck = list(screen.selected, "stuck");
        var lack = screen.lacking(screen.selected);
        if (stuck.isEmpty() && lack != null) screen.text(g, lack.getString(), RX + 1, y + 1, RW - 2, WARN);
        else if (stuck.isEmpty()) screen.text(g, t(screen.data.getBoolean("unfed") ? "auto_feed" : "auto"), RX + 1, y + 1, RW - 2, TEXT);
        else {
            screen.text(g, screen.stuck(stuck.getCompound(0)).getString(), RX + 1, y + 1, RW - 2, WARN);
            if (stuck.size() > 1 && screen.over(RX, y, RW, 10)) for (var stack : stuck) screen.tips.add(screen.stuck((CompoundTag) stack));
        }
        screen.text(g, t("auto_orders"), RX + 1, y + 11, RW - 2, MUTED);
        screen.text(g, t("limits"), RX + 1, y + 24, RW - 1, TEXT);
        var entries = list(screen.data, "limits");
        int hovered = limits.draw(g, y + 35, entries, -1);
        for (int i = 0; i < entries.size(); i++) {
            if (reached(entries.getCompound(i))) tick(g, RX + i * 18, y + 35, false);
            screen.finder.fade(g, Finder.Place.LIMIT, i, RX + i * 18, y + 35);
        }
        if (hovered >= 0) tips(entries.getCompound(hovered), limits.key(hovered));
    }

    private void lesson(GuiGraphics g, int y, ItemStack icon, String text) {
        g.renderItem(icon, RX + 1, y + 1);
        screen.text(g, text, RX + 21, y + 5, RW - 21, TEXT);
    }

    private static boolean reached(CompoundTag limit) {
        return limit.getLong("amount") > 0 && limit.getLong("have") >= limit.getLong("amount");
    }

    /** The same tick on a product there is enough of and on the machines resting because of it, which look the part. */
    static void tick(GuiGraphics g, int x, int y, boolean machine) {
        CoreScreen.frame(g, x, y, 18, 18, GOOD); // Below an amount, which reaches the edge.
        g.pose().pushPose();
        g.pose().translate(0, 0, 200); // Above items and their charge.
        if (machine) CoreScreen.rect(g, x + 1, y + 1, 16, 16, 0xb0adb0c4);
        for (int i = 0; i < 7; i++) CoreScreen.rect(g, x + 1 + i, y + 1 + (i < 3 ? i + 2 : 6 - i), 3, 4, 0xff1f4d3a);
        for (int i = 0; i < 7; i++) CoreScreen.rect(g, x + 2 + i, y + 2 + (i < 3 ? i + 2 : 6 - i), 1, 2, 0xff7df0b3);
        g.pose().popPose();
    }

    private void tips(CompoundTag limit, @Nullable AEKey what) {
        if (what == null) {
            screen.tips.add(tr("limit_empty"));
            screen.tips.add(GhostSlots.hint().copy().withStyle(ChatFormatting.GRAY));
            return;
        }
        String amount = what.formatAmount(limit.getLong("amount"), AmountFormat.FULL);
        screen.tips.add((limit.contains("have") ? tr("limit_have", what.formatAmount(limit.getLong("have"), AmountFormat.FULL), amount)
                : tr("limit", amount)).copy().withStyle(reached(limit) ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        screen.tips.add(tr("limit_all").copy().withStyle(ChatFormatting.GRAY));
        screen.tips.add(tr("limit_edit").copy().withStyle(ChatFormatting.GRAY));
    }

    private void name(AEKey what, int slot) {
        stock(what);
        screen.ask(what, t("limit_ask"), t("limit_zero"), n -> {
            if (n > 0) screen.name(list(screen.data, "limits").getCompound(slot), what, n);
            screen.command("limit", slot, 0, Long.toString(n), what);
        });
    }
    /** Only the amount changes, without a name: the page may show a shortened one. */
    private void edit(int slot) {
        AEKey what = limits.key(slot);
        if (what == null) return;
        stock(what);
        screen.ask(what, list(screen.data, "limits").getCompound(slot).getLong("amount"), t("limit_ask"), t("limit_zero"),
                n -> screen.command("limit", slot, 0, Long.toString(n), null));
    }
    /** How many there are helps to choose. */
    private void stock(AEKey what) { screen.getMenu().send("stock", CoreMenu.NONE, 0, 0, "", what); }
}
