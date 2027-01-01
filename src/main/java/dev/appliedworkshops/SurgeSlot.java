package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.tr;

import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** The soul surges of one machine. The server only mentions them if Industrial Foregoing Souls is there. */
final class SurgeSlot {
    static final int SOUL = 0xff2fb8bd;

    private SurgeSlot() {}

    /** A slot like any other: a click with surges puts them in, an empty hand takes them out. For the place see {@link SoulBoost#click}. */
    static void draw(CoreScreen screen, GuiGraphics g, int x, int y, CompoundTag machine, UUID of, int place) {
        int surges = machine.getInt("surges");
        boolean boostable = machine.getBoolean("boostable");
        var stack = SoulBoost.items(Math.max(1, surges));
        boolean hot = ghost(screen, g, x, y, stack, boostable, surges == 0);
        if (surges > 0) {
            g.renderItemDecorations(Minecraft.getInstance().font, stack, x + 1, y + 1);
            if (boostable) CoreScreen.frame(g, x, y, 18, 18, machine.getBoolean("hungry") ? CoreScreen.ERROR : SOUL);
        }
        if (hot) {
            screen.tips.add(stack.getHoverName());
            if (surges > 0 || !boostable) state(screen, machine);
            else screen.tips.add(tr("surge_first", speed(machine, 1), speed(machine, SoulBoost.MAX)));
            if (surges == 0 && boostable) {
                screen.tips.add(tr("surge_fill").copy().withStyle(ChatFormatting.GRAY));
                screen.source();
                screen.tips.add(tr(place == 0 ? "surge_hint" : "surge_blocks").copy().withStyle(ChatFormatting.GRAY));
            }
        }
        String id = of.toString();
        if (surges == 0 && boostable && screen.getMenu().getCarried().isEmpty()) {
            screen.hit(x, y, 18, 18, () -> screen.fill("surge", place, 3, id), () -> screen.fill("surge", place, 4, id), -1, CoreScreen.NONE);
            return;
        }
        screen.hit(x, y, 18, 18, () -> screen.command("surge", place, Screen.hasShiftDown() ? 2 : 0, id),
                () -> screen.command("surge", place, 1, id), -1, CoreScreen.NONE);
    }

    /** A slot with that in it, or with what could be. Greyed out if it is of no use there. Returns whether the pointer is on it. */
    static boolean ghost(CoreScreen screen, GuiGraphics g, int x, int y, ItemStack stack, boolean works, boolean empty) {
        boolean hot = screen.slot(g, x, y, false);
        if (!works) CoreScreen.raised(g, x, y, 18, 18, CoreScreen.BODY, false); // Like a button that is switched off.
        g.renderItem(stack, x + 1, y + 1);
        g.pose().pushPose();
        g.pose().translate(0, 0, 200); // Above the item, which turns it into a ghost.
        if (!works) CoreScreen.rect(g, x + 1, y + 1, 16, 16, 0xc8cbccd4);
        else if (empty) CoreScreen.rect(g, x + 1, y + 1, 16, 16, 0xb0adb0c4);
        g.pose().popPose();
        return hot;
    }

    /** On the machine's icon, in the corner away from its power bar. A whole installation may have got more than nine. */
    static void badge(GuiGraphics g, int x, int y, CompoundTag machine) {
        int surges = machine.getInt("surges");
        if (surges == 0) return;
        var font = Minecraft.getInstance().font;
        String count = Integer.toString(surges);
        int width = font.width(count) + 1;
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        CoreScreen.rect(g, x + 16 - width, y, width, 9, 0xe01b2530);
        g.drawString(font, count, x + 17 - width, y + 1, !machine.getBoolean("boostable") ? CoreScreen.WELL
                : machine.getBoolean("hungry") ? 0xffff7a6b : 0xff7df9ff, false);
        g.pose().popPose();
    }

    /** For the tooltip of the machine itself. */
    static void tips(CoreScreen screen, CompoundTag machine) {
        int surges = machine.getInt("surges");
        if (surges == 0) return;
        screen.tips.add(SoulBoost.items(1).getHoverName().copy().append(" × " + surges).withStyle(ChatFormatting.AQUA));
        state(screen, machine);
    }

    /** What a bottle or a wand of time still does for it. In an installation for one block, or for each of them if that is negative. */
    static List<Component> times(CompoundTag machine, int place) {
        var level = Minecraft.getInstance().level;
        return CoreScreen.list(machine, "times").stream().map(CompoundTag.class::cast)
                .filter(one -> one.getLong("until") > level.getGameTime() && (place < 0 || place == one.getInt("at"))).map(one -> {
            var line = Component.empty();
            if (place < 0 && one.contains("name")) line.append(Component.Serializer.fromJson(one.getString("name"), level.registryAccess())).append("  ");
            return (Component) line.append(AppliedWorkshops.message("time_on", Item.byId(one.getInt("item")).getDescription(), one.getInt("speed"),
                    Math.ceilDiv((int) (one.getLong("until") - level.getGameTime()), 20))).withStyle(ChatFormatting.AQUA);
        }).toList();
    }

    private static void state(CoreScreen screen, CompoundTag machine) {
        // In an installation each block has its own, and its own speed.
        var parts = CoreScreen.list(machine, "boosts");
        for (int i = 0; i < parts.size(); i++) {
            var part = parts.getCompound(i);
            int surges = part.getInt("surges");
            var line = Component.literal("  ").append(Component.Serializer.fromJson(part.getString("name"), Minecraft.getInstance().level.registryAccess())).append(" × " + surges);
            boolean fine = part.getBoolean("boostable") && !part.getBoolean("hungry");
            screen.tips.add((fine ? line.append("  ").append(tr("surge_part", speed(machine, surges))) : line).withStyle(fine ? ChatFormatting.WHITE : ChatFormatting.RED));
        }
        if (!machine.getBoolean("boostable")) screen.tips.add(tr("surge_never").copy().withStyle(ChatFormatting.RED));
        else if (machine.getBoolean("hungry")) {
            var pipe = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("industrialforegoingsouls", "soul_network_pipe"));
            screen.tips.add(tr("surge_hungry").copy().withStyle(ChatFormatting.RED));
            screen.tips.add(tr("surge_pipe", pipe.getDescription()));
            if (machine.getBoolean("soulStock")) screen.tips.add(tr("surge_me"));
        } else {
            int surges = machine.getInt("surges"), souls = Math.ceilDiv(surges * 1200, machine.getInt("soulTime"));
            screen.tips.add(machine.contains("boosts") ? tr("surge_burns", souls) : tr("surge_speed", speed(machine, surges), souls));
        }
    }

    static int speed(CompoundTag machine) { return speed(machine, machine.getInt("surges")); }
    private static int speed(CompoundTag machine, int surges) { return 1 + surges * machine.getInt("extraTicks"); }
}
