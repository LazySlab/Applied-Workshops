package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.client.gui.me.crafting.CraftAmountScreen;
import appeng.client.gui.me.crafting.CraftConfirmScreen;
import appeng.client.gui.widgets.TabButton;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.core.localization.GuiText;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Parts that a click takes out of ME, and those that it leads to AE2's own window for. That is the real one, started with its own button. */
final class OrderSmoke {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final AEItemKey INSCRIBER = AEItemKey.of(AEBlocks.INSCRIBER), SPEED = AEItemKey.of(AEItems.SPEED_CARD), SMALL = AEItemKey.of(AEItems.SPATIAL_2_CELL_COMPONENT);
    /** The plus below the first kind of components. */
    private static final int MORE_X = CoreScreen.RX + 42, MORE_Y = CoreScreen.TOP + 60;
    private final AreaSmoke it;

    private OrderSmoke(AreaSmoke it) { this.it = it; }

    static void run(AreaSmoke it) throws Exception { new OrderSmoke(it).run(); }

    private void run() throws Exception {
        it.server((level, player) -> {
            var pos = it.core;
            var core = (CoreBlockEntity) level.getBlockEntity(pos);
            // Out of sight, and not in the way of whoever clicks at the core.
            for (var at : List.of(pos.north().below(), pos.east().below())) level.setBlockAndUpdate(at, AEBlocks.CRAFTING_STORAGE_4K.block().defaultBlockState());
            ((DriveBlockEntity) level.getBlockEntity(pos.north())).getInternalInventory().setItemDirect(5, AEItems.ITEM_CELL_4K.stack());
            player.getInventory().clearContent();
            var line = new Workshop("");
            core.room().workshops.add(line);
            level.setBlockAndUpdate(pos.above(), AEBlocks.INSCRIBER.block().defaultBlockState());
            ((IUpgradeableObject) level.getBlockEntity(pos.above())).getUpgrades().addItems(AEItems.SPEED_CARD.stack(2));
            var error = MachineMover.upload(core, line, player);
            if (error != null) throw new IllegalStateException(error.getString());
            line.bus = AEParts.EXPORT_BUS.stack();
            line.resize(1);
            var products = List.of(INSCRIBER, SPEED, SMALL, AEItemKey.of(AEBlocks.PATTERN_PROVIDER));
            for (int i = 0; i < products.size(); i++) line.patterns.set(i, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(AEItemKey.of(Items.WHEAT), 1)}, new GenericStack[] {new GenericStack(products.get(i), 1)}));
            core.room().visit(player).workshop = line.id;
            core.room().visit(player).tab = Tab.SUPPLIES;
            core.changed();
            return null;
        });
        it.open();
        AreaSmoke.until("bus", () -> screen().data.getBoolean("bus") && screen().data.getBoolean("linked"));
        stock(AEItemKey.of(Items.WHEAT), 64);
        stock(AEItemKey.of(AEItems.FUZZY_CARD), 1);

        // One out of ME, and the other half of a double-click does not take it out again.
        int card = CoreMenu.PLAYER_SLOTS + Workshop.FUZZY;
        AreaSmoke.hover(slot(card).x + 8, slot(card).y + 8);
        it.both("ORDER_CARD");
        AreaSmoke.client(() -> ClientSmoke.click(screen(), slot(card).x + 8, slot(card).y + 8));
        AreaSmoke.until("card in the bus", () -> slot(card).hasItem());
        AreaSmoke.client(() -> {
            screen().fill("card", Workshop.FUZZY, 0, ""); // As if that click had only just come.
            ClientSmoke.click(screen(), slot(card).x + 8, slot(card).y + 8);
            if (!screen().getMenu().getCarried().isEmpty()) throw new IllegalStateException("A double-click takes the card out again");
            ClientSmoke.click(screen(), slot(card - 1).x + 8, slot(card - 1).y + 8); // But whoever is quick can go on with the next.
        });
        AreaSmoke.until("told that there is no other card", () -> MC.screen instanceof CoreScreen core && core.getMenu().error != null);
        seen();

        // None left, but a pattern for them. The machine that he has picked before is still picked when he is done over there.
        AreaSmoke.client(() -> screen().getMenu().open(Tab.PATTERNS, screen().selected.getUUID("id"), 0));
        AreaSmoke.until("machine", () -> screen().machines.size() == 1);
        AreaSmoke.client(() -> ClientSmoke.click(screen(), ClientSmoke.cellX(0), ClientSmoke.cellY(0)));
        AreaSmoke.until("picked", () -> screen().picked != null);
        var picked = AreaSmoke.client(() -> screen().picked);
        AreaSmoke.client(() -> screen().getMenu().open(Tab.UPGRADES, screen().selected.getUUID("id"), 0));
        AreaSmoke.until("components", () -> screen().data.getString("tab").equals(Tab.UPGRADES.name()));
        AreaSmoke.hover(MORE_X, MORE_Y);
        it.both("ORDER_MORE");
        int before = AreaSmoke.client(() -> screen().data.getIntArray("counts")[0]);
        AreaSmoke.client(() -> ClientSmoke.click(screen(), MORE_X, MORE_Y));
        order("ORDER_WINDOW");
        back(Tab.UPGRADES, "ORDER_STARTED");
        stock(SMALL, 1);
        AreaSmoke.client(() -> ClientSmoke.click(screen(), MORE_X, MORE_Y));
        AreaSmoke.until("one more component", () -> screen().data.getIntArray("counts")[0] == before + 1);

        // Another machine takes two windows, and the one that it is like stays picked.
        AreaSmoke.client(() -> screen().getMenu().open(Tab.PATTERNS, screen().selected.getUUID("id"), 0));
        AreaSmoke.until("picked, with patterns for all of it", () -> screen().machines.size() == 1 && picked.equals(screen().picked) && screen().machines.getCompound(0).getList("copy", 10).stream()
                .allMatch(part -> ((net.minecraft.nbt.CompoundTag) part).getBoolean("made")));

        // He thinks better of it, and takes AE2's way back. A provider has nothing to do with that machine, but it stays picked all the same.
        AreaSmoke.client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 94, CoreScreen.PROVIDERS + 7 + screen().below()));
        AreaSmoke.until("the plan for a provider", () -> window() != null);
        AreaSmoke.client(() -> { press(button -> button.getMessage().equals(GuiText.Cancel.text())); });
        AreaSmoke.until("how many", () -> MC.screen instanceof CraftAmountScreen);
        AreaSmoke.client(() -> { press(TabButton.class::isInstance); });
        AreaSmoke.until("picked as before", () -> MC.screen instanceof CoreScreen core && core.machines.size() == 1 && picked.equals(core.picked));

        AreaSmoke.hover(CoreScreen.PLUS + 8, CoreScreen.BAR + 9);
        it.both("ORDER_COPY");
        AreaSmoke.client(() -> ClientSmoke.click(screen(), CoreScreen.PLUS + 8, CoreScreen.BAR + 9));
        order(null);
        AreaSmoke.until("the second window", () -> window() != null && window().getMenu().getPlan() != null && window().getMenu().getPlan().getEntries().stream().anyMatch(entry -> SPEED.equals(entry.getWhat())));
        order(null);
        back(Tab.PATTERNS, "ORDER_PICKED");
        AreaSmoke.until("still picked", () -> picked.equals(screen().picked));
        stock(INSCRIBER, 1);
        stock(SPEED, 2);
        AreaSmoke.client(() -> ClientSmoke.click(screen(), CoreScreen.PLUS + 8, CoreScreen.BAR + 9));
        AreaSmoke.until("another machine", () -> screen().machines.size() == 2);

        // The other half of a double-click on "Start" comes when the core is there again, with a pattern in that very place.
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            var line = core.room().workshops.get(core.room().workshops.size() - 1);
            line.resize(Rows.MOST);
            for (int i = 9; i < line.patterns.size(); i++) line.patterns.set(i, line.patterns.get(0).copy());
            core.changed();
            return null;
        });
        AreaSmoke.until("patterns everywhere", () -> screen().selected.getInt("rows") == Rows.MOST && screen().entries.size() > 9);
        seen();
        AreaSmoke.client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 94, CoreScreen.PROVIDERS + 7 + screen().below()));
        var at = order(null);
        AreaSmoke.until("back again", () -> MC.screen instanceof CoreScreen core && core.entries.size() > 9);
        again(at);
        Thread.sleep(500);
        seen();
        AreaSmoke.client(() -> { if (!screen().getMenu().getCarried().isEmpty()) throw new IllegalStateException("A double-click on \"Start\" takes a pattern out"); });
        again(at);
        AreaSmoke.until("a pattern that he has clicked on purpose", () -> !screen().getMenu().getCarried().isEmpty());
        again(at);
        AreaSmoke.until("the same one back in its place", () -> screen().getMenu().getCarried().isEmpty());

        // Leaves the room as it was.
        AreaSmoke.client(() -> MC.screen.onClose());
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            var line = core.room().workshops.get(core.room().workshops.size() - 1);
            for (var machine : new ArrayList<>(line.machines)) {
                var error = MachineMover.pickUp(core, line, machine, player);
                if (error != null) throw new IllegalStateException(error.getString());
            }
            core.network().grid().getCraftingService().getCpus().forEach(ICraftingCPU::cancelJob);
            line.patterns.replaceAll(pattern -> ItemStack.EMPTY);
            core.room().workshops.remove(line);
            core.changed();
            return null;
        });
    }

    private static CoreScreen screen() { return AreaSmoke.screen(); }
    private static Slot slot(int index) { return screen().getMenu().getSlot(index); }
    private static CraftConfirmScreen window() { return MC.screen instanceof CraftConfirmScreen window ? window : null; }

    /** Whatever was ordered is taken for done. */
    private void stock(AEItemKey what, int count) throws Exception {
        it.server((level, player) -> {
            var network = ((CoreBlockEntity) level.getBlockEntity(it.core)).network();
            network.grid().getCraftingService().getCpus().forEach(ICraftingCPU::cancelJob);
            if (network.grid().getStorageService().getInventory().insert(what, count, Actionable.MODULATE, network.source()) != count) throw new IllegalStateException("No room for " + what);
            return null;
        });
        Thread.sleep(150); // Until it has been counted.
    }

    /** Waits for the plan and presses the button that starts it. */
    private double[] order(String shot) throws Exception {
        AreaSmoke.until("the plan", () -> window() != null && window().getMenu().getPlan() != null && !window().getMenu().getPlan().isSimulation());
        Thread.sleep(300);
        if (shot != null) it.both(shot);
        return AreaSmoke.client(() -> press(button -> button.getMessage().equals(GuiText.Start.text())));
    }
    /** Where that button was. The pointer stays there. */
    private static double[] press(Predicate<Button> which) {
        var button = MC.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).filter(which).findFirst().orElseThrow();
        if (!button.active) throw new IllegalStateException("Cannot be pressed: " + button.getMessage().getString());
        double x = button.getX() + 5, y = button.getY() + 5;
        ClientSmoke.point(MC, x, y);
        MC.screen.mouseClicked(x, y, 0);
        if (MC.screen != null) MC.screen.mouseReleased(x, y, 0);
        return new double[] {x, y};
    }
    /** One more click right there, whatever is there by now. */
    private static void again(double[] at) throws Exception {
        AreaSmoke.client(() -> {
            var now = MC.screen;
            now.mouseClicked(at[0], at[1], 0);
            now.mouseReleased(at[0], at[1], 0);
        });
    }

    /** In the core again, where he is told to click once more later on. */
    private void back(Tab tab, String shot) throws Exception {
        AreaSmoke.until("back in the core", () -> MC.screen instanceof CoreScreen core && core.data.getString("tab").equals(tab.name()) && Order.ASKED.equals(core.getMenu().error));
        Thread.sleep(200);
        it.both(shot);
        seen();
    }
    private static void seen() throws Exception {
        AreaSmoke.client(() -> {
            var menu = ((CoreScreen) MC.screen).getMenu();
            menu.error = null;
            menu.errorUntil = 0;
        });
    }
}
