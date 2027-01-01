package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.tr;

import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/** The clicker of one machine, and next to it the wand that it holds. The server only mentions them where they can be used, or where some are left. */
final class ClickSlot {
    private ClickSlot() {}

    /** What the server says about that block. One that nothing can be done with it does not mention. */
    static CompoundTag of(CompoundTag machine, int at) {
        return CoreScreen.list(machine, "clicks").stream().map(CompoundTag.class::cast).filter(one -> one.getInt("at") == at).findFirst().orElseGet(CompoundTag::new);
    }
    static boolean waits(CompoundTag one) { return one.contains("clicker") && !one.contains("wand") && !one.getBoolean("off"); }

    /** There is only a slot for the wand once somebody is there to use it. For the place see {@link ClickBoost#click}. */
    static void draw(CoreScreen screen, GuiGraphics g, int x, int wand, int y, CompoundTag machine, CompoundTag one, UUID of, int place) {
        slot(screen, g, x, y, machine, one, of.toString(), place, false);
        if (one.contains("clicker")) slot(screen, g, wand, y, machine, one, of.toString(), place, true);
    }

    private static void slot(CoreScreen screen, GuiGraphics g, int x, int y, CompoundTag machine, CompoundTag one, String id, int place, boolean wand) {
        String op = wand ? "wand" : "clicker";
        boolean works = one.getBoolean("works") && !one.getBoolean("off"), empty = !one.contains(op);
        var stack = empty ? ClickBoost.icon(wand) : screen.icon(one.getCompound(op));
        boolean hot = SurgeSlot.ghost(screen, g, x, y, stack, works, empty);
        if (!empty) {
            g.renderItemDecorations(Minecraft.getInstance().font, stack, x + 1, y + 1);
            if (one.contains("lacks")) CoreScreen.frame(g, x, y, 18, 18, CoreScreen.ERROR);
            else if (works && one.contains("wand") && !SurgeSlot.times(machine, one.getInt("at")).isEmpty()) CoreScreen.frame(g, x, y, 18, 18, SurgeSlot.SOUL);
        }
        if (hot) {
            screen.tips.add(stack.getHoverName());
            state(screen, machine, one);
            if (empty && works) {
                screen.tips.add((wand ? tr("click_wand") : tr("click_clicker", ClickBoost.icon(true).getHoverName())));
                if (wand) screen.tips.add(tr("click_cost").copy().withStyle(ChatFormatting.GRAY));
                screen.source();
                screen.tips.add(tr(place > 0 ? "surge_blocks" : wand ? "click_share_wand" : "click_share").copy().withStyle(ChatFormatting.GRAY));
            }
        }
        if (empty && works && screen.getMenu().getCarried().isEmpty()) {
            screen.hit(x, y, 18, 18, () -> screen.fill(op, place, 3, id), () -> screen.fill(op, place, 4, id), -1, CoreScreen.NONE);
            return;
        }
        screen.hit(x, y, 18, 18, () -> screen.command(op, place, Screen.hasShiftDown() ? 2 : 0, id), () -> screen.command(op, place, 1, id), -1, CoreScreen.NONE);
    }

    /** What comes of it, and what does not. */
    private static void state(CoreScreen screen, CompoundTag machine, CompoundTag one) {
        if (one.contains("wand")) screen.tips.addAll(SurgeSlot.times(machine, one.getInt("at")));
        if (one.getBoolean("off")) red(screen, tr("click_off"));
        else if (!one.getBoolean("works")) red(screen, AppliedWorkshops.message("time_never"));
        lacks(screen, one, Component.empty());
    }
    private static void lacks(CoreScreen screen, CompoundTag one, Component name) {
        int lacks = one.getInt("lacks");
        if ((lacks & ClickBoost.POWER) != 0) red(screen, name.copy().append(tr("click_power")));
        if ((lacks & ClickBoost.FLUID) != 0) red(screen, name.copy().append(tr("click_fluid")));
    }
    private static void red(CoreScreen screen, Component line) { screen.tips.add(line.copy().withStyle(ChatFormatting.RED)); }

    /** For the tooltip of the machine itself. How fast it is by now is told there anyway. */
    static void tips(CoreScreen screen, CompoundTag machine) { tips(screen, CoreScreen.list(machine, "clicks").stream().map(CompoundTag.class::cast)); }
    /** Those of them that have got one. */
    static void tips(CoreScreen screen, Stream<CompoundTag> blocks) {
        var all = blocks.filter(one -> one.contains("clicker")).toList();
        if (all.isEmpty()) return;
        long wands = all.stream().filter(one -> one.contains("wand")).count();
        var line = ClickBoost.icon(false).getHoverName().copy().append(" × " + all.size());
        if (wands > 0) line.append("  ").append(ClickBoost.icon(true).getHoverName()).append(" × " + wands);
        screen.tips.add(line.withStyle(ChatFormatting.AQUA));
        if (all.getFirst().getBoolean("off")) red(screen, tr("click_off"));
        for (var one : all) lacks(screen, one, !one.contains("name") ? Component.empty()
                : Component.empty().append(Component.Serializer.fromJson(one.getString("name"), Minecraft.getInstance().level.registryAccess())).append("  "));
    }
}
