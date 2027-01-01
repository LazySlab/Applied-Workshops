package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.helpers.IMenuCraftingPacket.AutoCraftEntry;
import appeng.menu.locator.MenuLocators;
import appeng.menu.me.crafting.CraftConfirmMenu;
import java.util.Collections;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.server.level.ServerPlayer;

/**
 * Parts for a click that installs something. They come from the bag, and from ME if there are none. What is in neither can be ordered right away, in the
 * window that AE2's terminals have for that, and goes in with a second click once it is there.
 */
final class Order {
    /** The answer to a click that has led to that window. Nothing has gone in, but nothing is wrong either. */
    static final Component ASKED = message("ordered");
    /** The answer to one that has come too early. */
    static final Component UNDERWAY = message("underway");

    private Order() {}

    /** Out of ME: as many as there are, up to so many. */
    static int fetch(CoreBlockEntity core, ServerPlayer player, AEItemKey what, int most) {
        var grid = core.network().grid();
        int got = grid == null ? 0 : (int) grid.getStorageService().getInventory().extract(what, most, Actionable.MODULATE, IActionSource.ofPlayer(player, core.network()));
        if (got > 0) MoveSaver.traded(core.room());
        return got;
    }

    static boolean craftable(CoreBlockEntity core, AEItemKey what) {
        var grid = core.network().grid();
        return grid != null && grid.getCraftingService().isCraftable(what);
    }

    /** Somebody has ordered that many already, and they are not done yet. */
    private static boolean underway(CoreBlockEntity core, AEItemKey what, int amount) {
        var grid = core.network().grid();
        return grid != null && grid.getCraftingService().getCpus().stream().map(ICraftingCPU::getJobStatus).filter(job -> job != null && what.equals(job.crafting().what()))
                .mapToLong(job -> job.crafting().amount()).sum() >= amount;
    }

    /**
     * One window for each of them, one after the other. If there is no pattern for just one, the rest would be of no use, and the player is told what is short.
     * Nobody can see from here when it is done, so he may well click again before. That is no reason to make another one.
     */
    static Component ask(CoreBlockEntity core, ServerPlayer player, Map<AEItemKey, Integer> missing) {
        var open = missing.entrySet().stream().filter(part -> !underway(core, part.getKey(), part.getValue())).toList();
        if (open.isEmpty()) return UNDERWAY;
        // If he had to wait for a machine to wake up, he may be doing something else by now.
        if (player.containerMenu instanceof CoreMenu && open.stream().allMatch(part -> craftable(core, part.getKey()))) {
            core.leave(player);
            player.doCloseContainer(); // Only here. On the client one screen makes way for the next, and the pointer stays where it is.
            CraftConfirmMenu.openWithCraftingList(core, player, MenuLocators.forBlockEntity(core), open.stream()
                    .map(part -> new AutoCraftEntry(part.getKey(), Collections.nCopies(part.getValue(), 0))).toList());
            if (player.containerMenu instanceof CraftConfirmMenu) return ASKED;
            player.closeContainer();
        }
        return missing(player, missing);
    }

    /** What has been used or renamed does not count, and whoever has one of those would wonder why. */
    static Component missing(ServerPlayer player, Map<AEItemKey, Integer> parts) {
        boolean other = parts.keySet().stream().anyMatch(part -> player.getInventory().hasAnyMatching(stack -> stack.is(part.getItem()) && !part.matches(stack)));
        var lines = parts.entrySet().stream().map(part -> Component.empty().append(part.getKey().toStack().getHoverName()).append(" ×" + part.getValue())).toList();
        return message(other ? "missing_new" : "missing", ComponentUtils.formatList(lines, ComponentUtils.DEFAULT_NO_STYLE_SEPARATOR));
    }
}
