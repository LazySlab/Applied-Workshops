package dev.appliedworkshops;
import static dev.appliedworkshops.AreaSmoke.client;
import static dev.appliedworkshops.AreaSmoke.until;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** The rows of Advanced AE's providers below those of AE2, from the first pattern that has no place yet to a core that has only such rows. */
final class AdvancedSmoke {
    private static final Minecraft MC = Minecraft.getInstance();
    /** In the bag: a pattern with sides, a provider that takes it, and more of those patterns. */
    private static final int PATTERN = 0, PROVIDER = 1, MORE = 2, PLAIN = 9;
    private static final List<Item> ORES = List.of(Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER), INGOTS = List.of(Items.IRON_INGOT, Items.GOLD_INGOT, Items.COPPER_INGOT);
    private final AreaSmoke it;

    private AdvancedSmoke(AreaSmoke it) { this.it = it; }

    static void run(AreaSmoke it) throws Exception {
        if (!Advanced.provider().isEmpty()) new AdvancedSmoke(it).run();
    }

    /** Out of reach for a game without that mod. */
    private static final class Sided {
        static ItemStack pattern(GenericStack out, Map<AEKey, Direction> sides, GenericStack... in) {
            return net.pedroksl.advanced_ae.common.patterns.AdvPatternDetailsEncoder.encodeProcessingPattern(in, new GenericStack[] {out}, new HashMap<>(sides));
        }
    }

    private static GenericStack of(Item item, int count) { return new GenericStack(AEItemKey.of(item), count); }
    private static ItemStack plain(Item ore, Item ingot) { return PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {of(ore, 1)}, new GenericStack[] {of(ingot, 1)}); }
    private static ItemStack sided(Item ore, Item ingot) {
        return Sided.pattern(of(ingot, 8), Map.of(AEItemKey.of(ore), Direction.UP, AEItemKey.of(Items.COAL), Direction.NORTH), of(ore, 8), of(Items.COAL, 1));
    }

    private void run() throws Exception {
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            var inv = player.getInventory();
            inv.clearContent();
            inv.setItem(9 + PATTERN, sided(Items.RAW_IRON, Items.IRON_INGOT));
            inv.setItem(9 + PROVIDER, Advanced.provider().copyWithCount(2));
            for (int i = 0; i < 3; i++) inv.setItem(9 + MORE + i, sided(ORES.get(i), INGOTS.get(i)));
            inv.setItem(9 + PLAIN, plain(Items.SAND, Items.GLASS));
            inv.setItem(9 + PLAIN + 1, AEBlocks.PATTERN_PROVIDER.stack(3));
            var line = new Workshop("");
            core.room().workshops.add(line);
            level.setBlockAndUpdate(it.core.above(), Blocks.FURNACE.defaultBlockState());
            var error = MachineMover.upload(core, line, player);
            if (error != null) throw new IllegalStateException(error.getString());
            line.resize(1);
            for (int i = 0; i < 3; i++) line.patterns.set(i, plain(ORES.get(i), INGOTS.get(i)));
            core.room().visit(player).workshop = line.id;
            core.room().visit(player).tab = Tab.PATTERNS;
            core.changed();
            return null;
        });
        it.open();
        until("row online", () -> row("online") == 1);
        rest();
        it.both("ADVANCED_NONE");
        bar(5);
        it.both("ADVANCED_NONE_TIP");

        quick(PATTERN);
        until("told what it needs", () -> screen().getMenu().error != null);
        rest();
        it.both("ADVANCED_FIRST");
        quick(PROVIDER);
        until("second row", () -> row("rows") == 2 && row("advanced") == 1 && row("online") == 2);
        for (int i = 0; i < 3; i++) {
            int slot = MORE + i;
            quick(slot);
            until("pattern put away", () -> !screen().getMenu().getSlot(slot).hasItem());
        }
        quick(PLAIN);
        until("plain one put away", () -> !screen().getMenu().getSlot(PLAIN).hasItem());
        rest();
        it.both("ADVANCED_BOTH");
        cell(1, 0);
        it.both("ADVANCED_PATTERN");
        cell(1, 5);
        it.both("ADVANCED_EMPTY");
        bar(5);
        it.both("ADVANCED_PLAIN_TIP");
        bar(72);
        it.both("ADVANCED_TIP");
        bar(126);
        it.both("ADVANCED_TAKE");

        // By hand into the wrong row: it stays on the pointer, and the message says where it goes.
        var bag = client(() -> screen().getMenu().getSlot(PATTERN));
        client(() -> ClientSmoke.pickup(MC, screen().getMenu(), PATTERN));
        until("pattern on the pointer", () -> !screen().getMenu().getCarried().isEmpty());
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 5 * 18 + 9, patterns() + 9));
        until("told where it goes", () -> screen().getMenu().error != null);
        hover(CoreScreen.RX + 6 * 18, patterns() - 50);
        it.both("ADVANCED_WRONG");
        client(() -> ClientSmoke.pickup(MC, screen().getMenu(), PATTERN));
        until("pattern back in the bag", () -> screen().getMenu().getCarried().isEmpty() && bag.hasItem());

        // More rows than are in view, with numbers of two digits and of three.
        grow(10, 9);
        hover(CoreScreen.RX + 60, patterns() + 9);
        client(() -> { for (int i = 0; i < 10; i++) screen().mouseScrolled(screen().getGuiLeft() + CoreScreen.RX + 60, screen().getGuiTop() + patterns() + 9, -1); });
        rest();
        it.both("ADVANCED_MANY");
        grow(0, 90);
        rest();
        it.both("ADVANCED_HUNDRED");
        grow(-10, -99);

        // The last row of AE2 goes, and the others keep what they hold.
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 61, CoreScreen.PROVIDERS + screen().below() + 7));
        until("only advanced", () -> row("rows") == 1 && row("advanced") == 1);
        rest();
        it.both("ADVANCED_ONLY");
        client(() -> MC.screen.onClose());
        // Without a controller there are only so many channels, and the next ones need theirs.
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            var line = core.room().workshops.get(core.room().workshops.size() - 1);
            var error = MachineMover.withdraw(core, line, line.machines.get(0), player);
            if (error == null) error = CoreActions.execute(player, core, "delete", line.id, 0, 0, "");
            if (error != null) throw new IllegalStateException(error.getString());
            level.setBlockAndUpdate(it.core.above(), Blocks.AIR.defaultBlockState());
            player.getInventory().clearContent();
            return null;
        });
    }

    /** Adds empty rows of AE2 and of Advanced AE, or takes them away. */
    private void grow(int plain, int advanced) throws Exception {
        int rows = client(() -> row("rows")) + plain + advanced;
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            var line = core.room().workshops.stream().filter(w -> w.id.equals(core.room().visit(player).workshop)).findFirst().orElseThrow();
            for (int i = 0; i < Math.abs(plain); i++) if (plain > 0) line.add(false); else line.drop(false);
            for (int i = 0; i < Math.abs(advanced); i++) if (advanced > 0) line.add(true); else line.drop(true);
            core.changed();
            return null;
        });
        until("other rows", () -> row("rows") == rows && row("online") == rows);
    }
    /** Messages are what this is about, so they do not count as a failure here. */
    private static CoreScreen screen() { return (CoreScreen) MC.screen; }
    private static void hover(int x, int y) throws Exception {
        client(() -> ClientSmoke.point(MC, screen().getGuiLeft() + x, screen().getGuiTop() + y));
        Thread.sleep(300);
    }
    private static int row(String what) { return screen().selected.getInt(what); }
    private static int patterns() { return CoreScreen.PY + screen().below(); }
    /** On the frame, where there is nothing to explain. */
    private static void rest() throws Exception { hover(275, 100); }
    private static void bar(int x) throws Exception { hover(CoreScreen.RX + x, CoreScreen.PROVIDERS + client(() -> screen().below()) + 7); }
    private static void cell(int row, int slot) throws Exception { hover(CoreScreen.RX + slot * 18 + 9, client(AdvancedSmoke::patterns) + row * CoreScreen.ROW + 9); }
    private static void quick(int slot) throws Exception {
        var at = client(() -> screen().getMenu().getSlot(slot));
        hover(at.x + 8, at.y + 8);
        client(() -> ClientSmoke.shift(MC, true));
        until("Shift", Screen::hasShiftDown);
        client(() -> ClientSmoke.click(screen(), at.x + 8, at.y + 8));
        client(() -> ClientSmoke.shift(MC, false));
        until("no Shift", () -> !Screen.hasShiftDown());
    }
}
