package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.RW;
import static dev.appliedworkshops.CoreScreen.RX;
import static dev.appliedworkshops.CoreScreen.t;
import static dev.appliedworkshops.CoreScreen.tr;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** What the production page has for whole installations: storing what the selection tool marked, and the way back out. */
final class AreaBar {
    private static final int Y = CoreScreen.BAR + 2, H = 14, POP = 90;

    private final CoreScreen screen;
    private final Font font = Minecraft.getInstance().font;
    /** Machines from this one on were stored one by one just now, and drop into the row in turn. */
    private int first = Integer.MAX_VALUE, popped;
    private long since;

    AreaBar(CoreScreen screen) { this.screen = screen; }

    /** Two buttons for the marked box. They stay clickable when they turn red: it may have changed, and the server answers. */
    boolean offer(GuiGraphics g) {
        CompoundTag area = screen.data.getCompound("area");
        if (area.isEmpty()) return false;
        int bays = area.getInt("bays"), units = area.getInt("units"), free = screen.data.getInt("capacity") - screen.data.getInt("used");
        int[] size = area.getIntArray("size");
        // One by one as many go in as there is room for. The others stay where they are.
        int fit = free > 0 ? Math.min(units, free) : units;
        String set = t("area_set", CoreScreen.bays(bays)), each = fit == 1 ? t("area_unit") : t("area_units", fit);
        // A lone machine is no installation, and a box without one has nothing to take out of it.
        boolean lone = units == 1 && size[0] * size[1] * size[2] == 1, choice = units > 0 && !lone;
        set = choice ? t("area_as", set) : t("area_store", set);
        each = choice ? t("area_as", each) : t("area_store", each);
        int left = units == 0 ? RW : lone ? 0 : (RW - 2 + font.width(set) - font.width(each)) / 2;
        if (left > 0) {
            boolean refused = area.contains("reason");
            if (button(g, RX, left, set, refused || bays > free, () -> {
                screen.storing = true;
                screen.command("area", 0);
            })) {
                tip(tr("area_set_tip", size[0], size[1], size[2]), ChatFormatting.WHITE);
                tip(tr("area_set_for"), ChatFormatting.GRAY);
                if (refused) tip(Component.Serializer.fromJson(area.getString("reason"), Minecraft.getInstance().level.registryAccess()), ChatFormatting.RED);
                if (bays > free) tip(tr("area_short", bays, free), ChatFormatting.RED);
                away(area);
            }
        }
        if (left < RW) {
            int x = left == 0 ? RX : RX + left + 2;
            if (button(g, x, RX + RW - x, each, fit > free, () -> {
                first = screen.selected.getInt("machines");
                popped = 0;
                since = 0;
                screen.command("area", 1);
            })) {
                if (left > 0) {
                    tip(tr("area_units_tip"), ChatFormatting.WHITE);
                    tip(tr("area_units_for"), ChatFormatting.GRAY);
                }
                if (fit > free) tip(tr("area_short", units, free), ChatFormatting.RED);
                else if (fit < units) tip(tr("area_rest", units - fit), ChatFormatting.GOLD);
                away(area);
            }
        }
        return true;
    }

    /** The buttons of a picked installation, and what they leave of the bar. */
    int actions(GuiGraphics g, CompoundTag machine) {
        String id = machine.getUUID("id").toString(), back = t("put_back"), move = t("relocate");
        int moving = RW - font.width(move) - 6, returning = moving - 2 - font.width(back) - 6;
        if (button(g, RX + returning, moving - 2 - returning, back, false, () -> screen.command("put_back", 0, 0, id))) {
            tip(tr("put_back_tip", CoreScreen.place(machine.getCompound("area"))), ChatFormatting.WHITE);
        }
        boolean tool = screen.data.getBoolean("tool");
        if (button(g, RX + moving, RW - moving, move, false, tool ? () -> screen.command("relocate", 0, 0, id) : null)) {
            tip(tr(tool ? "relocate_tip" : "relocate_tool", AreaTool.ITEM.get().getDescription()), ChatFormatting.WHITE);
        }
        return returning - 1;
    }

    private boolean button(GuiGraphics g, int x, int w, String label, boolean bad, Runnable action) {
        screen.btn(g, x, Y, w, H, bad ? "" : label, false, action);
        if (bad) screen.center(g, label, x + 2, Y + 3, w - 4, CoreScreen.ERROR);
        return screen.over(x, Y, w, H);
    }
    private void tip(Component text, ChatFormatting color) { screen.tips.add(text.copy().withStyle(color)); }
    private void away(CompoundTag area) {
        if (area.contains("dimension")) tip(tr("area_where", CoreScreen.place(area)), ChatFormatting.GRAY);
    }

    static Component about(CompoundTag machine) {
        var area = machine.getCompound("area");
        int[] size = area.getIntArray("size");
        return tr("set_info", size[0], size[1], size[2], CoreScreen.bays(area.getInt("bays"))).copy().withStyle(ChatFormatting.AQUA);
    }

    /** The corners the tool draws in the world, around the icon of what it brought. Other marks take the place of the one they sit in. */
    static void corners(GuiGraphics g, int x, int y, CompoundTag machine) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        for (int i = 0; i < 4; i++) {
            boolean right = (i & 1) != 0, low = i > 1;
            if (!low && (right ? machine.getInt("surges") > 0 : machine.getBoolean("enough"))) continue;
            int cx = right ? x + 16 : x + 1, cy = low ? y + 16 : y + 1;
            CoreScreen.rect(g, right ? cx - 4 : cx, cy, 5, 1, 0xff3d7fd9);
            CoreScreen.rect(g, cx, low ? cy - 4 : cy, 1, 5, 0xff3d7fd9);
        }
        g.pose().popPose();
    }

    /** False while this machine is still on its way into the row, which ends with the given one. */
    boolean arrived(int index, int last) {
        if (index < first) return true;
        long now = Util.getMillis();
        if (since == 0) since = now;
        int turn = index - first;
        if (now < since + (long) turn * POP) return false;
        if (turn >= popped) {
            popped = turn + 1;
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ITEM_PICKUP, 1 + turn * 0.08F, 0.25F));
        }
        if (index == last) settle();
        return true;
    }
    void settle() { first = Integer.MAX_VALUE; }
}
