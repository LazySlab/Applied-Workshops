package dev.appliedworkshops;

import static dev.appliedworkshops.AreaSmoke.client;
import static dev.appliedworkshops.AreaSmoke.screen;
import static dev.appliedworkshops.AreaSmoke.until;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.crafting.pattern.EncodedPatternItem;
import dev.appliedworkshops.CoreMenu.Tab;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** The same screen with a server that is far away. Whoever is quick has clicked again before the answer to his last click is here. */
final class LagSmoke {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final List<String> NAMES = List.of("Lag 1", "Lag 2");
    private static final List<Item> THINGS = List.of(Items.COAL, Items.SAND, Items.IRON_INGOT, Items.GOLD_INGOT, Items.DIAMOND);
    /** In milliseconds: how long everything is on its way, and what somebody takes from one click to the next. */
    private static final int WAY = 100, QUICK = 160;
    private static final int LIST = 40, PUT_BACK = 205, BAR = CoreScreen.BAR + 9;

    private final AreaSmoke it;
    /** Behind him, or the screen would close to show how something gets there. */
    private final BlockPos pair;
    private final Lag lag = new Lag();
    private List<Workshop> others;
    private ItemStack bays;

    /** Everything arrives that much later, and in the order in which it was sent. */
    private static final class Lag extends ChannelDuplexHandler {
        volatile int millis;
        private long in, out;
        private final Queue<Runnable> arriving = new ArrayDeque<>(), leaving = new ArrayDeque<>();
        @Override public void channelRead(ChannelHandlerContext ctx, Object msg) { in = later(ctx, in, arriving, () -> ctx.fireChannelRead(msg)); }
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) { out = later(ctx, out, leaving, () -> ctx.writeAndFlush(msg, promise)); }
        private long later(ChannelHandlerContext ctx, long last, Queue<Runnable> line, Runnable task) {
            long now = System.nanoTime(), due = Math.max(last, now + millis * 1_000_000L);
            line.add(task); // Two that are due at the same moment may well change places, so whichever it is, the first in line goes.
            ctx.executor().schedule(() -> line.remove().run(), due - now, TimeUnit.NANOSECONDS);
            return due;
        }
    }
    private interface Part { void play() throws Exception; }

    private LagSmoke(AreaSmoke it) {
        this.it = it;
        pair = it.core.offset(-9, 0, -8);
    }

    static void run(AreaSmoke it) throws Exception { new LagSmoke(it).run(); }

    private void run() throws Exception {
        it.open(); // Wherever he has been before. Nothing is stored from further away.
        MC.getConnection().getConnection().channel().pipeline().addBefore("packet_handler", "aw_lag", lag);
        it.server((level, player) -> {
            var room = ((CoreBlockEntity) level.getBlockEntity(it.core)).room();
            others = List.copyOf(room.workshops);
            bays = room.upgrades.get(1);
            return room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        });
        var wrong = new ArrayList<String>();
        for (var part : List.<Part>of(this::supplies, this::limits, this::sides, this::pages, this::patterns, this::fresh, this::once, this::empties, this::bus, this::set, this::wheel)) {
            try {
                part.play();
            } catch (Exception e) {
                wrong.add(e.toString());
            }
        }
        leave();
        it.server((level, player) -> ((CoreBlockEntity) level.getBlockEntity(it.core)).room().upgrades.set(1, bays));
        if (!wrong.isEmpty()) throw new IllegalStateException("With a delay: " + String.join("\n", wrong));
    }

    /** A free slot is one that is free on the screen, whatever the server has heard by now. */
    private void supplies() throws Exception {
        begin(true, Tab.SUPPLIES);
        // Nobody can see yet what is free in the one that he has just clicked on.
        lag.millis = 20 * WAY;
        client(() -> press(LIST, row(1)));
        bag(1, () -> {});
        lag.millis = WAY;
        answered("nothing in the second one", () -> at(1, Tab.SUPPLIES) && named("entries").isEmpty());
        client(() -> press(LIST, row(0)));
        answered("nothing in the first one", () -> at(0, Tab.SUPPLIES) && named("entries").isEmpty());
        bag(THINGS.size(), () -> {});
        answered("five kinds in five slots", () -> named("entries").equals(THINGS));
        it.server((level, player) -> same(shop(0).supplies.stream().map(rule -> rule.key).toList()));
    }
    private void limits() throws Exception {
        begin(true, Tab.PATTERNS);
        bag(2, () -> screen().keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0));
        answered("two limits", () -> named("limits").equals(THINGS.subList(0, 2)));
        it.server((level, player) -> same(shop(0).limits.stream().map(limit -> limit.key).toList()));
    }
    private static Object same(List<?> keys) {
        var named = keys.stream().filter(key -> key != null).toList();
        if (!named.equals(THINGS.stream().limit(named.size()).map(AEItemKey::of).toList()) || named.size() < 2) throw new IllegalStateException("The server has got " + keys);
        return named;
    }

    /** Round and round, and never back. */
    private void sides() throws Exception {
        begin(true, Tab.FACES);
        round("right side", 153, 90, new int[] {2, 3, 0, 1}, LagSmoke::right);
        agreed();
        client(() -> { for (int i = 0; i < 13; i++) press(153, 90); }); // The server only does twelve of them in a tick.
        settle();
        agreed();
    }
    private static int right() { return screen().data.getIntArray("faces")[3] & 3; }
    private void agreed() throws Exception {
        int shows = client(LagSmoke::right);
        it.server((level, player) -> {
            int has = shop(0).faces[3] & 3;
            if (shows != has) throw new IllegalStateException("It shows " + shows + ", and the server has got " + has);
            return null;
        });
    }
    private void round(String what, int x, int y, int[] ways, IntSupplier now) throws Exception {
        for (int click = 0; click <= 5; click++) {
            int way = ways[click % 4];
            if (click > 0) client(() -> press(x, y));
            for (long end = System.nanoTime() + (click < 5 ? QUICK : 1000) * 1_000_000L; System.nanoTime() < end; Thread.sleep(5)) {
                int shown = client(now::getAsInt);
                if (shown != way) throw new IllegalStateException(what + " after " + click + " clicks: " + shown + ", not " + way);
            }
        }
    }

    /** What he has clicked on the list or among the tabs is where he is, although it cannot be seen yet. */
    private void pages() throws Exception {
        begin(true, Tab.PATTERNS, AEBlocks.PATTERN_PROVIDER.stack(2));
        client(() -> {
            press(LIST, row(1));
            more();
        });
        answered("the second one, as it was", () -> at(1, Tab.PATTERNS) && screen().selected.getInt("rows") == 0);
        rows(0, 0);
        client(() -> more());
        answered("a provider in the second one", () -> screen().selected.getInt("rows") == 1);
        rows(0, 1);
        client(() -> {
            press(LIST, row(0));
            tab(Tab.SUPPLIES);
        });
        answered("what the first one is supplied with", () -> at(0, Tab.SUPPLIES));
        client(() -> {
            tab(Tab.FACES);
            press(LIST, row(1));
        });
        answered("the sides of the second one", () -> at(1, Tab.FACES));
        client(() -> {
            press(LIST, row(0));
            below(19, 28);
            if (screen().field() == null) throw new IllegalStateException("It asks how the one that he has left is to be called");
        });
        answered("the first one", () -> at(0, Tab.FACES));
        for (var tab : List.of(Tab.FACES, Tab.PATTERNS)) { // Another workshop has other patterns, too.
            client(() -> tab(tab));
            answered("the first one", () -> at(0, tab));
            during(() -> press(LIST, row(1)), LIST, row(0), "the second one", () -> at(1, tab));
            answered("the first one again", () -> at(0, tab));
        }
    }
    /** The answer to what he has done before comes just while he has the button down on something else. */
    private static void during(Part before, int x, int y, String what, BooleanSupplier answer) throws Exception {
        client(() -> {
            before.play();
            screen().mouseClicked(screen().getGuiLeft() + x, screen().getGuiTop() + y, 0);
            return null;
        });
        until(what, answer);
        client(() -> { screen().mouseReleased(screen().getGuiLeft() + x, screen().getGuiTop() + y, 0); });
    }

    /** From one place to another. If there is another one in that place by the time he lets go, he did not mean that. */
    private void patterns() throws Exception {
        begin(true, Tab.PATTERNS);
        it.server((level, player) -> {
            shop(0).resize(1);
            return shop(0).patterns.set(0, pattern(Items.IRON_INGOT));
        });
        until("a pattern", () -> screen().entries.size() == 9 && made(0) == Items.IRON_INGOT);
        int y = CoreScreen.PY + 9 + client(() -> screen().below());
        BooleanSupplier carried = () -> !screen().getMenu().getCarried().isEmpty();
        during(() -> press(ClientSmoke.cellX(0), y), ClientSmoke.cellX(3), y, "it is on the mouse", carried);
        answered("in the other place", () -> made(0) == Items.AIR && made(3) == Items.IRON_INGOT && !carried.getAsBoolean());
        during(() -> it.server((level, player) -> shop(0).patterns.set(3, pattern(Items.GOLD_INGOT))), ClientSmoke.cellX(3), y, "another one", () -> made(3) == Items.GOLD_INGOT);
        answered("still there", () -> made(3) == Items.GOLD_INGOT && !carried.getAsBoolean());
    }
    private static ItemStack pattern(Item product) {
        return PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(AEItemKey.of(Items.DIRT), 1)}, new GenericStack[] {new GenericStack(AEItemKey.of(product), 1)});
    }
    private static Item made(int slot) {
        ItemStack item = screen().icon(screen().entries.getCompound(slot));
        return item.getItem() instanceof EncodedPatternItem pattern ? pattern.getOutput(item).getItem() : item.getItem();
    }
    private void rows(int... rows) throws Exception {
        it.server((level, player) -> {
            for (int i = 0; i < 2; i++) if (shop(i).providers != rows[i]) throw new IllegalStateException("Providers in " + NAMES.get(i) + ": " + shop(i).providers);
            return null;
        });
    }

    /** With these he leaves it as well, but only the server can tell for which one. */
    private void fresh() throws Exception {
        begin(true, Tab.PATTERNS, AEBlocks.PATTERN_PROVIDER.stack(2));
        client(() -> {
            below(39, 12);
            more();
        });
        answered("a new one", () -> latest(Tab.PATTERNS));
        rows(0, 0);
        client(() -> {
            below(39, 12);
            tab(Tab.SUPPLIES);
        });
        answered("what the next one is supplied with", () -> latest(Tab.SUPPLIES));
        client(() -> tab(Tab.PATTERNS));
        answered("its patterns", () -> latest(Tab.PATTERNS));
        client(() -> {
            below(59, 28);
            more();
        });
        answered("the first one", () -> at(0, Tab.PATTERNS));
        rows(0, 0);
    }
    private static boolean latest(Tab tab) {
        var last = screen().folders.getCompound(screen().folders.size() - 1);
        return last.getString("name").isEmpty() && last.getUUID("id").equals(screen().selected.getUUID("id")) && last.getInt("rows") == 0 && screen().data.getString("tab").equals(tab.name());
    }

    /** What is on its way already is not asked for once more, wherever on that button he clicks. */
    private void once() throws Exception {
        begin(true, Tab.PATTERNS);
        client(() -> press(ClientSmoke.cellX(0), ClientSmoke.cellY(0)));
        client(() -> { for (int x : new int[] {10, 35}) press(CoreScreen.TAKE + x, BAR); });
        answered("above the core", () -> screen().selected.getInt("machines") == 0 && screen().data.contains("above"));
        client(() -> { for (int x : new int[] {-5, 5}) press(ClientSmoke.cellX(0) + x, ClientSmoke.cellY(0)); });
        answered("in there again", () -> screen().selected.getInt("machines") == 1 && !screen().data.contains("above"));
    }

    /** One Shift-click after the other in the same place, and each of them is meant. The same goes for dragging them to another workshop. */
    private void empties() throws Exception {
        for (int way : new int[] {0, WAY}) for (boolean drag : new boolean[] {false, true}) {
            begin(true, Tab.PATTERNS);
            it.server((level, player) -> {
                var core = (CoreBlockEntity) level.getBlockEntity(it.core);
                for (int i = 1; i < 5; i++) {
                    level.setBlockAndUpdate(it.core.above(), Blocks.FURNACE.defaultBlockState());
                    ok(MachineMover.upload(core, shop(0), player));
                }
                return null;
            });
            until("five of them", () -> screen().selected.getInt("machines") == 5);
            lag.millis = way;
            client(() -> ClientSmoke.shift(MC, !drag));
            until("Shift", () -> Screen.hasShiftDown() != drag);
            for (int i = 0; i < 5; i++) {
                client(() -> {
                    screen().mouseClicked(screen().getGuiLeft() + ClientSmoke.cellX(0), screen().getGuiTop() + ClientSmoke.cellY(0), 0);
                    screen().mouseReleased(screen().getGuiLeft() + (drag ? LIST : ClientSmoke.cellX(0)), screen().getGuiTop() + (drag ? row(1) : ClientSmoke.cellY(0)), 0);
                });
                Thread.sleep(QUICK);
            }
            client(() -> ClientSmoke.shift(MC, false));
            until("no Shift", () -> !Screen.hasShiftDown());
            answered("empty, with " + way + (drag ? ", dragged" : ""), () -> screen().selected.getInt("machines") == 0);
            it.server((level, player) -> { if (shop(1).machines.size() != (drag ? 6 : 1)) throw new IllegalStateException("The second one has " + shop(1).machines.size()); return null; });
        }
    }

    /** The other half of a double-click is for the button that has been there, and not for the one that is there now. */
    private void bus() throws Exception {
        begin(true, Tab.SUPPLIES);
        for (boolean there : new boolean[] {false, true}) {
            BooleanSupplier done = () -> screen().data.getBoolean("bus") == there;
            twice(CoreScreen.RX + CoreScreen.RW - 20, CoreMenu.BUS_Y + 8, done);
            answered(there ? "put in" : "taken out", done);
        }
    }

    /** At once, when it is stored but the page where he sets it is not here yet, and when that is. */
    private void set() throws Exception {
        for (BooleanSupplier then : Arrays.<BooleanSupplier>asList(null, () -> screen().selected.getInt("machines") == 1, () -> screen().data.hasUUID("setId"))) {
            begin(false, Tab.PATTERNS);
            until("offer", () -> screen().data.getCompound("area").contains("units") && screen().data.getCompound("area").getInt("units") == 0);
            twice(PUT_BACK, BAR, then);
            answered("stored, and asked where things come out", () -> screen().data.hasUUID("setId") && screen().data.getBoolean("unset") && screen().getMenu().model != null && screen().kind == 0);
            stands(false);
        }
        round("bottom", SetPane.NET_X[5] + 9, SetPane.NET_Y[5] + 9, new int[] {0, 2, 3, 1}, () -> Direction.stream().mapToInt(side -> screen().set.mark(0, side) + screen().set.mark(Area.place(new BlockPos(1, 0, 0)), side)).sum());
        client(() -> tab(Tab.PATTERNS));
        answered("still picked", () -> screen().picked != null && at(0, Tab.PATTERNS));
        twice(PUT_BACK, BAR, null);
        answered("nothing left", () -> screen().selected.getInt("machines") == 0);
        stands(true);
    }
    private void stands(boolean there) throws Exception {
        it.server((level, player) -> {
            if (level.getBlockState(pair).is(Blocks.BARREL) != there || shop(0).machines.isEmpty() != there) throw new IllegalStateException(there ? "It is not back in the world" : "It has been put back at once");
            return null;
        });
    }

    /** Nothing is shown ahead of the server here, so what it says is shown as it comes. */
    private void wheel() throws Exception {
        begin(true, Tab.PATTERNS);
        it.server((level, player) -> { shop(0).resize(40); return null; });
        until("many rows", () -> screen().selected.getInt("rows") == 40);
        var seen = new TreeSet<Integer>();
        for (int step = 1; step <= 12; step++) {
            client(() -> scroll(-1));
            for (long end = System.nanoTime() + (step < 12 ? QUICK / 2 : 1000) * 1_000_000L; System.nanoTime() < end; Thread.sleep(5)) {
                int page = client(() -> screen().data.getInt("page"));
                if (!seen.isEmpty() && page < seen.last()) throw new IllegalStateException("Goes back from " + seen + " to " + page);
                seen.add(page);
            }
        }
        if (seen.last() != 12 || seen.size() < 8) throw new IllegalStateException("Scrolled by " + seen);
        client(() -> {
            scroll(-1);
            scroll(1);
        });
        answered("where it was", () -> screen().data.getInt("page") == 12);
        // But it does not lead back to where he is no longer.
        client(() -> {
            press(LIST, row(1));
            scroll(-1);
        });
        answered("the second one", () -> at(1, Tab.PATTERNS));
        // The list stays as he has left it, though what he has clicked on there is no longer to be seen.
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            for (int i = 0; i < 60; i++) core.room().workshops.add(new Workshop("Lag"));
            core.changed();
            return null;
        });
        until("a long list", () -> screen().folders.size() > 60);
        client(() -> {
            press(LIST, row(0));
            for (int i = 0; i < 3; i++) screen().mouseScrolled(screen().getGuiLeft() + LIST, screen().getGuiTop() + row(1), -1);
        });
        answered("the first one", () -> at(0, Tab.PATTERNS));
        client(() -> press(LIST, row(0)));
        answered("the one that is at the top now", () -> screen().selected.getUUID("id").equals(screen().folders.getCompound(3).getUUID("id")));
    }

    /** Two workshops at the top of the list. He is at the first one, with all of this in his bag, or else with two barrels marked. */
    private void begin(boolean furnaces, Tab tab, ItemStack... bag) throws Exception {
        leave();
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            for (int i = 0; i < 2; i++) {
                var shop = new Workshop(NAMES.get(i));
                shop.bus = AEParts.EXPORT_BUS.stack();
                core.room().workshops.add(i, shop);
                if (!furnaces) continue;
                level.setBlockAndUpdate(it.core.above(), Blocks.FURNACE.defaultBlockState());
                ok(MachineMover.upload(core, shop, player));
            }
            var inventory = player.getInventory();
            for (int i = 0; i < THINGS.size(); i++) inventory.setItem(9 + i, i < bag.length ? bag[i] : new ItemStack(THINGS.get(i), 3));
            if (!furnaces) {
                for (int x = 0; x < 2; x++) level.setBlockAndUpdate(pair.east(x), Blocks.BARREL.defaultBlockState());
                var box = new Selection(level.dimension(), BoundingBox.fromCorners(pair, pair.east()), pair);
                var tool = new ItemStack(AreaTool.ITEM.get());
                AreaTool.FRAME.set(tool, new AreaTool.Frame(box, AreaRules.check(level, box, player)));
                inventory.setItem(0, tool);
            }
            core.room().visit(player).workshop = shop(0).id;
            core.room().visit(player).tab = tab;
            core.changed();
            return null;
        });
        client(() -> MC.player.getInventory().selected = 0);
        it.open();
        until("the first one", () -> at(0, tab));
        lag.millis = WAY;
    }
    /** The room is as it was before. Where he has looked last decides where the next thing goes that he brings along, so that is not left to chance either. */
    private void leave() throws Exception {
        lag.millis = 0;
        if (client(() -> MC.screen instanceof CoreScreen)) settle(); // Or what is still on its way would be done in the middle of this.
        client(() -> { if (MC.screen != null) MC.screen.onClose(); });
        Thread.sleep(1000); // What stands there has to be awake.
        it.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(it.core);
            player.getInventory().clearContent();
            for (var shop : List.copyOf(core.room().workshops)) {
                if (others.contains(shop)) continue;
                for (var m : List.copyOf(shop.machines)) ok(m.area == null ? MachineMover.pickUp(core, shop, m, player) : AreaTool.putBack(core, shop, m, player));
                core.room().workshops.remove(shop);
            }
            core.room().visit(player).workshop = others.get(0).id;
            for (var at : List.of(it.core.above(), pair, pair.east())) level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            player.getInventory().clearContent();
            core.changed();
            return null;
        });
    }
    private static void ok(@Nullable Component error) { if (error != null) throw new IllegalStateException(error.getString()); }
    private Workshop shop(int order) {
        return ((CoreBlockEntity) MC.getSingleplayerServer().overworld().getBlockEntity(it.core)).room().workshops.stream().filter(w -> w.name.equals(NAMES.get(order))).findFirst().orElseThrow();
    }

    /** Until everything has been answered, however long that takes, and whatever comes of it has come as well. */
    private static void settle() throws Exception {
        until("an answer to everything", () -> screen().getMenu().settled());
        Thread.sleep(2 * WAY + 300);
    }
    /** In the end, and nothing red has come of it. */
    private static void answered(String what, BooleanSupplier condition) throws Exception {
        settle();
        for (long end = System.nanoTime() + 10_000_000_000L; System.nanoTime() < end && !client(condition::getAsBoolean);) Thread.sleep(50);
        client(() -> {
            if (!condition.getAsBoolean()) throw new IllegalStateException("Not " + what + ", but " + screen().data.getString("tab") + " of " + screen().selected.getString("name"));
            var menu = screen().getMenu();
            if (menu.error != null && MC.player.tickCount < menu.errorUntil) throw new IllegalStateException("Yes, " + what + ", but it says " + menu.error.getString());
        });
    }
    private static boolean at(int order, Tab tab) { return screen().selected.getString("name").equals(NAMES.get(order)) && screen().data.getString("tab").equals(tab.name()); }
    private static List<Item> named(String list) {
        return CoreScreen.list(screen().data, list).stream().map(rule -> ((CompoundTag) rule).getCompound("key")).filter(key -> !key.isEmpty()).map(key -> ((AEItemKey) screen().key(key)).getItem()).toList();
    }

    private static int row(int order) { return CoreScreen.LY + 10 + order * CoreScreen.ROW; }
    private static void tab(Tab tab) { press(CoreScreen.RX + 30 + 60 * List.of(Tab.PATTERNS, Tab.FACES, Tab.SUPPLIES).indexOf(tab), CoreScreen.LY + 7); }
    private static void press(int x, int y) { ClientSmoke.click(screen(), x, y); }
    /** One more provider. */
    private static void more() { press(CoreScreen.RX + 94, CoreScreen.PROVIDERS + 7 + screen().below()); }
    /** On what is below the list. */
    private static void below(int x, int y) { press(CoreScreen.LX + x, CoreScreen.LY + Rows.FOLDERS * CoreScreen.ROW + screen().down() + y); }
    private static void scroll(int up) { screen().mouseScrolled(screen().getGuiLeft() + CoreScreen.RX + 50, screen().getGuiTop() + CoreScreen.PROVIDERS + 7 + screen().below(), up); }
    /** The second one right after the first, or as soon as that has happened. */
    private static void twice(int x, int y, @Nullable BooleanSupplier then) throws Exception {
        client(() -> press(x, y));
        until("an answer", () -> {
            if (then != null && !then.getAsBoolean()) return false;
            press(x, y);
            return true;
        });
    }
    /** A Shift-click on each of the first things in the bag, one right after the other. */
    private static void bag(int count, Runnable then) throws Exception {
        client(() -> ClientSmoke.shift(MC, true));
        until("Shift", Screen::hasShiftDown);
        for (int i = 0; i < count; i++) {
            int index = i;
            var slot = client(() -> screen().getMenu().getSlot(index));
            client(() -> ClientSmoke.point(MC, screen().getGuiLeft() + slot.x + 8, screen().getGuiTop() + slot.y + 8));
            until("pointing at it", () -> screen().getSlotUnderMouse() == slot);
            client(() -> {
                press(slot.x + 8, slot.y + 8);
                then.run();
            });
        }
        client(() -> ClientSmoke.shift(MC, false));
        until("no Shift", () -> !Screen.hasShiftDown());
    }
}
