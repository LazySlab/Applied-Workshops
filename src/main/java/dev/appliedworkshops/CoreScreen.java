package dev.appliedworkshops;
import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.MathExpressionParser;
import appeng.client.gui.style.Blitter;
import appeng.core.AppEng;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.core.localization.ButtonToolTips;
import appeng.crafting.pattern.EncodedPatternItem;
import appeng.util.ReadableNumberConverter;
import dev.appliedworkshops.CoreMenu.Tab;
import guideme.GuidesCommon;
import guideme.PageAnchor;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.stream.IntStream;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * One level only: workshop folders stay on the left, the selected workshop's tabs on the right, and each
 * side scrolls on its own. Drawn with AE2's palette; card slots sit in a strip beside the panel.
 */
public final class CoreScreen extends AbstractContainerScreen<CoreMenu> {
    // Sampled from AE2's own panels so the screen sits next to its terminals without a seam.
    static final int EDGE = 0xff000000, LIGHT = 0xffffffff, BODY = 0xffc6c6c6, SHADE = 0xff555555, INSET = 0xff373737;
    static final int WELL = 0xffdbdbdb, SLOT = 0xff8b8b8b, DEEP = 0xff6f6f6f, FOCUS = 0xff606060, OVER = 0xffb7b7b7, OFF = 0xffa0a0a0;
    static final int TEXT = 0xff404040, MUTED = 0xff606060, SELECT = 0xfface9ff, PICKED = 0xff00d5ff, ERROR = 0xffce2401;
    /** The slots in rows of Advanced AE, with a bit of the colour of its providers, and the line above them. */
    private static final int TINT = 0xff9381a3, VIOLET = 0xff8a63c9;
    static final int GOOD = 0xff2c7a55, WARN = 0xffa3611a, GOOD_BAR = 0xff59c98d, WARN_BAR = 0xffe2a341;
    private static final Tab[] TABS = {Tab.PATTERNS, Tab.FACES, Tab.SUPPLIES};
    /** The height is that in the smallest window, and what has to stay free above and below in any other. */
    private static final int W = CoreMenu.PANEL, H = 237, FREE = 4, STRIP = W + 2;
    /** Folder well, right pane, and the shared row height. */
    static final int LX = 7, LY = 18, LW = 78, RX = 90, RW = 180, TOP = 55, ROW = 18, ROOM = 24;
    /**
     * Production page: the 18 pixel bar for the picked machine and the first row of machines, which stay where they are however many machines there
     * are. Then the provider bar and the first pattern row. These go down with every further row of machines.
     */
    static final int BAR = 34, MY = 53, PROVIDERS = 74, PY = 90;
    /** The bar's last two buttons. Anything else in it goes to the left of them. */
    static final int PLUS = RX + 115, TAKE = RX + 133;
    static final int NONE = 0, FOLDER = 1, PATTERN = 2, MACHINE = 3;

    /** Unfolded machine: top row, middle row, bottom row; indexes are the workshop's relative sides. */
    private static final int CELL = 24, NX = RX + 1, NY = 53;
    private static final int[] NET_X = {NX + 25, NX, NX, NX + 50, NX + 25, NX + 25};
    private static final int[] NET_Y = {NY + 25, NY + 50, NY + 25, NY + 25, NY, NY + 50};
    static final int VX = RX + 80, VY = NY, VW = RW - 80, VH = 74;
    private static final boolean CHEMICALS = ModList.get().isLoaded("appmek");
    private static final DecimalFormat AMOUNTS = new DecimalFormat("#.######");
    /** What a limit begins with, and beyond which we propose none. */
    private static final long LIMIT = 1000, MOST = 1_000_000_000;
    static { AMOUNTS.setParseBigDecimal(true); }
    private static final Icon[] SCHEDULES = {Icon.SCHEDULING_DEFAULT, Icon.SCHEDULING_ROUND_ROBIN, Icon.SCHEDULING_RANDOM};

    private final List<Hit> hits = new ArrayList<>();
    /** The second one shows although the player is holding something. */
    final List<Component> tips = new ArrayList<>();
    List<Component> heldTips = List.of();
    private final Map<CompoundTag, ItemStack> icons = new IdentityHashMap<>();
    private final Map<CompoundTag, AEKey> keys = new IdentityHashMap<>();
    final Finder finder = new Finder(this);
    /** The folders on the list, by their place in the room: all of them, or those where something was found. */
    final List<Integer> shown = new ArrayList<>();
    CompoundTag data = new CompoundTag(), selected = new CompoundTag();
    ListTag entries = new ListTag(), machines = new ListTag(), folders = new ListTag();
    private Tab tab, content = Tab.PATTERNS;
    private UUID group = CoreMenu.NONE;
    /** The machine the bar acts on; storing one picks it, so its next copy is one click away. */
    UUID picked;
    boolean storing;
    /** The pointer, from the corner of this screen. Exact, like a click: the far blocks of a big set are smaller than a pixel of the GUI. */
    double mx, my;
    private int page, last, wanted, wantedMachines, rule, folderScroll, spare;
    /** How many more rows than in the smallest window there are, and what the server has been told about that. */
    private int extra, told = -1;
    Rows rows = new Rows(1, 3);
    private UUID room;
    private EditBox search, input;
    private String prompt, detail;
    /** What the prompt asks for cannot be undone. */
    private boolean grave;
    private Consumer<String> submit;
    /** Set while the prompt asks for an amount of it, together with what zero means. */
    private AEKey counted;
    /** What stands in the field as long as nobody has typed, if that depends on how many there are. */
    private String proposed;
    private String zero;
    private boolean swallowed, left;
    /**
     * Until then another click right there is taken for the other half of a double-click, which would take out again what the first one has put in.
     * That is forever while something is about to change in that place, and starts to run out as soon as it has.
     */
    private long calm;
    private double lastX, lastY;
    /** The buttons that went down on something of ours. Vanilla must not hear of it when they come up, or it throws away what is in the hand. */
    private int ours;
    /** The last refusal, and what was pointed at when it came. It shows right above that slot, whose own tooltip would cover it. */
    private Component heard;
    private Slot hushed;
    private Hit grabbed;
    /** The machine that is grabbed, as it was shown then. */
    private CompoundTag hauled = new CompoundTag();
    private int startX, startY;
    int kind;
    private boolean spinning, spun;
    final FacePreview preview = new FacePreview();
    final SetPane set = new SetPane(this);
    private final AreaBar area = new AreaBar(this);
    private final AutoPane auto = new AutoPane(this);
    private final GhostSlots feed = new GhostSlots(this, (key, slot) -> {
        rule = slot;
        var entry = entries.getCompound(slot);
        name(entry, key, (Object) key(entry.getCompound("key")) instanceof AEKey old && old.getType() == key.getType() ? entry.getLong("amount") : 0);
        command("supply", slot, 0, "", key);
    }, slot -> rule = slot, slot -> {
        rule = slot;
        keep();
    });
    /** The rows drawn in this frame. What nobody has aimed anywhere goes to the first. */
    final List<GhostSlots> ghosts = new ArrayList<>();

    private record Hit(int x, int y, int w, int h, Runnable left, Runnable right, int index, int kind) {
        boolean contains(int px, int py) { return px >= x && px < x + w && py >= y && py < y + h; }
        /** On the list, among the tabs or in the strip, and not on the page itself. */
        boolean leads() { return x < RX ? index >= 0 : y <= LY || x > W; }
    }

    public CoreScreen(CoreMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = STRIP + 26; // Recipe viewers must leave the card strip alone as well.
        if (!menu.subject.equals(CoreMenu.NONE)) picked = menu.subject;
        // Back from AE2's window. The other half of a double-click on a button there is not meant for whatever is in that place here.
        var game = Minecraft.getInstance();
        if (game.screen instanceof AEBaseScreen<?>) {
            var window = game.getWindow();
            calm = Util.getMillis() + 400;
            lastX = game.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth();
            lastY = game.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight();
        }
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("gui.appliedworkshops." + key, args);
    }
    static String t(String key, Object... args) { return tr(key, args).getString(); }
    static Component bays(int count) { return tr(count == 1 ? "bay_one" : "bay_many", count); }
    private static String tabName(Tab target) { return t(target.name().toLowerCase(Locale.ROOT)); }
    private static String toggle(boolean on) { return t(on ? "on" : "off"); }
    private static String state(boolean on) { return t(on ? "online" : "offline"); }
    /** A workshop without providers is served as long as it gets a channel. */
    private static boolean served(CompoundTag workshop) { return workshop.contains("running") ? workshop.getBoolean("running") : workshop.getInt("online") == workshop.getInt("rows"); }
    String running(CompoundTag workshop) {
        int online = workshop.getInt("online");
        if (served(workshop) || online > 0) return workshop.contains("running") ? t("online") : t("rows", online, workshop.getInt("rows"));
        return lacking();
    }
    /** What keeps a row from being online. */
    private String lacking() {
        if (data.getBoolean("connecting")) return t("connecting");
        return t(data.getBoolean("linked") ? "no_channel" : "offline");
    }
    /** For what has no channel, or not yet. */
    int offline() { return data.getBoolean("connecting") ? MUTED : WARN; }
    private int offlineBar() { return data.getBoolean("connecting") ? DEEP : WARN_BAR; }
    Component stuck(CompoundTag stack) {
        AEKey what = key(stack.getCompound("key"));
        return what == null ? Component.empty() : tr("stuck", what.getDisplayName(), what.formatAmount(stack.getLong("amount"), AmountFormat.FULL));
    }
    /** What its supplies have run out of. */
    @Nullable Component lacking(CompoundTag workshop) {
        return (Object) key(workshop.getCompound("missing").getCompound("key")) instanceof AEKey what ? tr("out_of", what.getDisplayName()) : null;
    }
    static ListTag list(CompoundTag tag, String name) { return tag.getList(name, Tag.TAG_COMPOUND); }
    /** Same rule as Workshop.label(), but in this client's language. */
    String label(CompoundTag workshop) {
        String mark = workshop.getString("name").isEmpty() ? mark(workshop) : "";
        return mark.isEmpty() ? plain(workshop) : plain(workshop) + " · " + mark;
    }
    /** Without what only tells it from another one. */
    String plain(CompoundTag workshop) {
        if (!workshop.getString("name").isEmpty()) return workshop.getString("name");
        var machine = new ItemStack(Item.byId(workshop.getInt("namesake")));
        return machine.isEmpty() ? t("unnamed") : name(machine);
    }
    /** What it makes, if there are others with the same name. Or why there is one that he has not made himself. */
    private String mark(CompoundTag workshop) {
        if (workshop.getBoolean("blank") && data.contains("area") && data.hasUUID("spare") && data.getUUID("spare").equals(workshop.getUUID("id"))) return t("spare");
        return (Object) key(workshop.getCompound("mark").getCompound("key")) instanceof AEKey mark ? mark.getDisplayName().getString() : "";
    }
    /** What the player has called this machine, or else what it is. */
    String called(CompoundTag machine) { return machine.contains("called") ? machine.getString("called") : name(icon(machine)); }
    /** A multiblock goes by the wall that stands for it, but nobody would call it one. */
    static String name(ItemStack machine) { return name(machine.getHoverName()); }
    static String name(Component machine) {
        String name = machine.getString(), wall = t("wall");
        return name.length() > wall.length() && name.endsWith(wall) ? name.substring(0, name.length() - wall.length()) : name;
    }

    @Override public void onClose() {
        left = true;
        super.onClose();
    }
    @Override public void removed() {
        super.removed();
        set.close();
        if (!left) AreaOverlay.screenGone();
    }

    /** As high as it takes to show everything, or as the window allows. That is settled here and not touched again, or things would move away from under the pointer. */
    @Override
    protected void init() {
        var all = list(menu.view, "workshops");
        int most = menu.view.isEmpty() ? menu.wanted : Rows.wanted(IntStream.range(0, all.size()).mapToObj(all::getCompound).mapToInt(e -> Rows.needs(e.getInt("machines"), e.getInt("rows"))));
        extra = Mth.clamp(most, 0, Mth.clamp((height - H - 2 * FREE) / ROW, 0, Rows.MOST));
        imageHeight = H + down();
        menu.lower(down());
        super.init();
        share();
        String query = search == null ? "" : search.getValue(), typed = input == null ? "" : input.getValue();
        search = addRenderableWidget(new EditBox(font, leftPos + 175, topPos + 6, 92, 9, tr("query")));
        search.setBordered(false);
        search.setMaxLength(64);
        search.setTextColor(0xffffff);
        search.setHint(tr("query"));
        search.setValue(query);
        search.setResponder(finder::typed);
        input = addRenderableWidget(new EditBox(font, leftPos + RX + 9, topPos + 79, RW - 18, 9, title));
        input.setBordered(false);
        input.setTextColor(0xffffff);
        input.setValue(typed);
        input.setVisible(false);
        if (prompt != null) configureInput(typed);
    }

    private void configureInput(String initial) {
        input.setVisible(detail == null);
        if (detail != null) return;
        input.setWidth(RW - 18 - unitWidth());
        input.setValue(initial);
        input.setHighlightPos(0);
        setFocused(input);
        input.setFocused(true);
    }

    void ask(String label, String initial, String explanation, Consumer<String> callback) {
        prompt = label;
        detail = explanation;
        grave = false;
        submit = callback;
        clearFocus();
        configureInput(initial);
    }

    /** Asks for an amount as AE2 does: whole items, buckets of anything else, and a sum such as 27*64 is fine too. */
    void ask(AEKey what, long initial, String label, String zero, LongConsumer callback) {
        counted = what;
        this.zero = zero;
        ask(label, AMOUNTS.format(BigDecimal.valueOf(initial).divide(BigDecimal.valueOf(what.getAmountPerUnit()))), null,
                s -> callback.accept(amount(s, what)));
    }

    /** The same for a limit. One that has been reached already is of no use, so the next round number is proposed once we know how many there are. */
    void ask(AEKey what, String label, String zero, LongConsumer callback) {
        ask(what, LIMIT * what.getAmountPerUnit(), label, zero, callback);
        proposed = input.getValue();
    }
    private void propose() {
        if (input.getValue().equals(proposed)) {
            long have = data.getLong("stock") / counted.getAmountPerUnit(), more = LIMIT;
            while (more <= have && more < MOST) more *= 10;
            configureInput(AMOUNTS.format(more));
        }
        proposed = null;
    }

    /** In the unit the network counts in, or negative while the text is no such amount. */
    private static long amount(String text, AEKey what) {
        try {
            return MathExpressionParser.parse(text, AMOUNTS)
                    .map(units -> units.multiply(BigDecimal.valueOf(what.getAmountPerUnit())).longValueExact()).orElse(-1L);
        } catch (ArithmeticException tooFineOrTooLarge) {
            return -1;
        }
    }
    private boolean answered() { return counted == null || amount(input.getValue(), counted) >= 0; }
    private int unitWidth() { return counted == null || counted.getUnitSymbol() == null ? 0 : font.width(counted.getUnitSymbol()) + 4; }

    private void dismiss(boolean accept) {
        if (data.contains("stock")) menu.send("stock", CoreMenu.NONE, 0, 0, "");
        var action = submit;
        prompt = null;
        detail = null;
        counted = null;
        proposed = null;
        input.setVisible(false);
        clearFocus();
        if (accept) action.accept(input.getValue().strip());
    }

    private void open(Tab target, UUID id, int first) { menu.open(target, id, first); }
    void command(String op, int slot, int arg, String text) {
        menu.send(op, group, slot, arg, text);
        if (CoreMenu.ONCE.contains(op)) calm = Long.MAX_VALUE;
    }
    void command(String op, int slot, int arg, String text, AEKey key) { menu.send(op, group, slot, arg, text, key); }
    void command(String op, int arg) { command(op, 0, arg, ""); }
    /** Shown at once, or whoever goes on would find that slot still free. The answer replaces all of this. */
    void name(CompoundTag slot, AEKey what, long amount) {
        slot.put("key", CoreSnapshot.key(what));
        slot.putLong("amount", amount);
        finder.stale();
    }
    /** Goes along with whatever may lead away from here, so that the same machine is picked when he is back. */
    private String mark() { return picked == null ? "" : picked.toString(); }
    /** For a slot that has its own way of getting filled. */
    void fill(String op, int slot, int arg, String text) {
        calm = Util.getMillis() + 250;
        command(op, slot, arg, text);
    }
    /** To what a machine does on its sides. Once, even if he has clicked twice. */
    private void sides(UUID machine) {
        menu.open(Tab.FACES, group, 0, machine);
        calm = Long.MAX_VALUE;
    }

    /** Where he is, or is going to be as soon as the server has answered. */
    private Tab tab() { return menu.leaving() ? menu.tab : tab; }
    private UUID group() { return menu.leaving() ? menu.workshop : group; }
    private Tab content() { return tab().ordinal() < Tab.PATTERNS.ordinal() ? content : tab(); }

    /** Changing folders keeps the tab. What was found in there by anything but its name is on a page of its own, and that opens instead. */
    private void choose(UUID id) {
        var best = finder.best(id);
        if (best == null || best.place() == Finder.Place.NAME) open(content(), id, 0);
        else if (best.place() == Finder.Place.SUPPLY) open(Tab.SUPPLIES, id, 0);
        else {
            int machine = finder.first(id, Finder.Place.MACHINE);
            open(Tab.PATTERNS, id, Math.max(0, finder.first(id, Finder.Place.PATTERN)) / 9);
            if (machine >= 0) folders.stream().map(CompoundTag.class::cast).filter(e -> e.getUUID("id").equals(id)).forEach(e ->
                    menu.send("machines", id, Rows.of(extra, e.getInt("machines"), e.getInt("rows")).row(machine), 0, ""));
        }
    }
    /** The first that was found. */
    void show(Finder.Thing best) {
        if (best.place() != Finder.Place.NAME || !best.workshop().equals(group()) || tab() != content()) choose(best.workshop());
    }
    /** Whoever holds something or drags it here is looking for that, even if he has done so before. */
    void look(AEKey what) {
        search.setValue(what.getDisplayName().getString());
        finder.head();
    }
    void type() { setFocused(search); }
    boolean searching() { return over(172, 3, 98, 13); }
    @Nullable Rect2i field() { return prompt != null ? null : new Rect2i(leftPos + 172, topPos + 3, 98, 13); }

    private void side(Tab target) { open(tab() == target ? content : target, group(), 0); }

    private void scroll(int first) {
        wanted = Mth.clamp(first, 0, last);
        if (wanted != page || !menu.settled()) open(tab, group, wanted);
    }

    private void scrollMachines(int row) {
        wantedMachines = Mth.clamp(row, 0, rows.last(selected.getInt("machines")));
        if (wantedMachines != data.getInt("machinePage") || !menu.settled()) command("machines", wantedMachines, 0, "");
    }

    private void acceptView() {
        if (menu.view == data || menu.view.isEmpty()) return;
        if (!menu.view.getUUID("room").equals(room)) {
            boolean recovered = room != null;
            room = menu.view.getUUID("room");
            if (recovered) {
                rebuildWidgets(); // That is another one with more in it.
                finder.stale();
            }
        }
        Tab old = tab;
        UUID before = group;
        boolean edited = data.getLong("revision") != menu.view.getLong("revision"), told = data.getInt("machinePage") == menu.view.getInt("machinePage") && !rules(data).equals(rules(menu.view));
        // Answers come while a button is down as well. Only if there is another pattern in that place now, he did not mean that.
        if (grabbed != null && grabbed.kind == PATTERN && !pattern(data, grabbed.index).equals(pattern(menu.view, grabbed.index))) grabbed = null;
        int machinesBefore = selected.getInt("machines"), pageBefore = page;
        data = menu.view;
        icons.clear();
        keys.clear();
        tab = Tab.valueOf(data.getString("tab"));
        selected = data.getCompound("selected");
        group = selected.isEmpty() ? CoreMenu.NONE : selected.getUUID("id");
        entries = list(data, "entries");
        machines = list(data, "machines");
        folders = list(data, "workshops");
        page = data.getInt("page");
        if (menu.settled()) { // Or he has turned the wheel again since.
            wanted = page;
            wantedMachines = data.getInt("machinePage");
            if (calm == Long.MAX_VALUE) calm = Util.getMillis() + 250;
        }
        share();
        if (tab.ordinal() >= Tab.PATTERNS.ordinal()) content = tab;
        if (old != tab || !group.equals(before)) {
            if (grabbed != null && grabbed.kind != FOLDER) grabbed = null; // The list is the same on every page.
            area.settle();
            rule = tab == Tab.SUPPLIES ? Math.max(0, finder.first(group, Finder.Place.SUPPLY)) : 0;
            if (prompt != null) dismiss(false);
            if (old != tab) preview.home();
            set.leave();
        }
        if (storing && group.equals(before) && selected.getInt("machines") > machinesBefore && !machines.isEmpty()) {
            var stored = machines.getCompound(machines.size() - 1);
            picked = stored.getUUID("id");
            storing = false;
            if (stored.contains("area")) { // It does nothing before somebody has said where its products come out.
                set.fresh = picked;
                if (!menu.leaving()) sides(picked);
            }
        }
        if (proposed != null && data.contains("stock")) propose();
        boolean visible = false;
        for (int i = 0; i < machines.size(); i++) visible |= machines.getCompound(i).getUUID("id").equals(picked);
        // Withdrawn or scrolled away: the bar never acts on a machine out of sight. The other pages only remember it, for the way there and back.
        if (tab == Tab.PATTERNS ? !visible || old != tab && data.contains("area") : !group.equals(before) && !before.equals(CoreMenu.NONE)) picked = null;
        if (data.hasUUID("setId")) picked = data.getUUID("setId");
        if (old == tab && group.equals(before) && page == pageBefore && (edited || told || selected.getInt("machines") != machinesBefore)) finder.stale();
        filter();
        if (!group.equals(before) && !group.equals(menu.workshop)) reveal(); // What he has clicked on he has seen, and may have turned the list on since.
    }

    private static CompoundTag pattern(CompoundTag view, int index) { return list(view, "entries").getCompound(index - view.getInt("page") * 9); }

    /** What there is room for. The server's first answer comes before it knows that, so it may have more in it. */
    private void share() {
        rows = Rows.of(extra, selected.getInt("machines"), selected.getInt("rows"));
        last = tab == Tab.PATTERNS ? Math.max(0, selected.getInt("rows") - rows.patterns()) : data.getInt("last");
        rewind(0);
        if (told != extra && !menu.view.isEmpty()) menu.send("rows", CoreMenu.NONE, told = extra, 0, "");
    }
    /** What a page has in its ghost slots, one after the other, and then in the machines on show for good. Supplies only count with a bus. */
    private static List<Tag> rules(CompoundTag view) {
        var all = new ArrayList<Tag>(list(view, "limits"));
        if (view.getString("tab").equals(Tab.SUPPLIES.name()) && view.getBoolean("bus")) all.addAll(list(view, "entries"));
        for (Tag machine : list(view, "machines")) all.addAll(list((CompoundTag) machine, "upgrades"));
        return all.stream().map(rule -> (Tag) ((CompoundTag) rule).getCompound("key")).toList();
    }
    private void rewind(int step) { folderScroll = Mth.clamp(folderScroll + step, 0, Math.max(0, shown.size() - folderRows())); }

    /** Hides folders only. The numbers shown are always those of the room's real channel order. */
    void filter() {
        shown.clear();
        var orders = new LinkedHashMap<UUID, Integer>();
        for (int i = 0; i < folders.size(); i++) orders.put(folders.getCompound(i).getUUID("id"), i);
        for (UUID id : finder.asks() ? finder.sift(folders) : orders.keySet()) if (orders.containsKey(id)) shown.add(orders.get(id)); // One may be gone since that was read.
        finder.show(group);
        rewind(0);
    }
    /** Where the first that was found is, or else the one he is at. */
    void top() {
        if (finder.asks()) folderScroll = 0;
        else reveal();
    }
    /** What all of that moves down which stands below the rows: on every page the inventory, and on this one the patterns below the machines. */
    int down() { return extra * ROW; }
    /** The view of a machine has all of it, and its middle a bit above that of the view, as the name is at the lower edge. */
    int tall() { return VH + down(); }
    int middle() { return (tall() - 10) / 2; }
    /** Where a page says how it works, or what is wrong: below what it shows. */
    private int foot() { return tab == Tab.FACES ? 130 + down() : tab == Tab.RECOVERY ? TOP + Rows.rooms(extra) * ROOM + 3 : 130; }
    int below() { return (rows.machines() - 1) * ROW; }
    private int folderRows() { return Rows.FOLDERS + extra; }

    private void reveal() {
        for (int i = 0; i < shown.size(); i++) {
            if (folders.getCompound(shown.get(i)).getUUID("id").equals(group)) {
                if (i < folderScroll) folderScroll = i;
                else if (i >= folderScroll + folderRows()) folderScroll = i - folderRows() + 1;
            }
        }
    }

    AEKey key(CompoundTag tag) {
        return tag.isEmpty() ? null : keys.computeIfAbsent(tag, n -> AEKey.fromTagGeneric(n));
    }
    ItemStack icon(CompoundTag tag) {
        return icons.computeIfAbsent(tag, n -> ItemStack.of(n.getCompound("icon")));
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float partialTick) {
        acceptView();
        finder.tick(search.isFocused());
        var window = minecraft.getWindow();
        mx = x - leftPos + Mth.frac(minecraft.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth());
        my = y - topPos + Mth.frac(minecraft.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight());
        tips.clear();
        heldTips = List.of();
        hits.clear();
        ghosts.clear();
        if (menu.error != heard) {
            heard = menu.error;
            hushed = hoveredSlot;
        } else if (hoveredSlot != hushed) hushed = null;
        renderBackground(g);
        super.render(g, x, y, partialTick);
        if (!tips.isEmpty() && menu.getCarried().isEmpty()) g.renderComponentTooltip(font, tips, x, y);
        else if (!heldTips.isEmpty()) g.renderComponentTooltip(font, heldTips, x, y);
        else if (!quiet()) renderTooltip(g, x, y);
    }
    /** While he reads why nothing came of his click, until he points at something else. */
    boolean quiet() { return hushed != null && hoveredSlot == hushed && minecraft.player.tickCount < menu.errorUntil; }
    @Override protected void renderLabels(GuiGraphics g, int x, int y) {}
    /** Or else the cursor does not blink. */
    @Override protected void containerTick() {
        search.tick();
        input.tick();
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int x, int y) {
        g.pose().pushPose();
        g.pose().translate(leftPos, topPos, 0);
        panel(g, 0, 0, W, imageHeight);
        for (Slot slot : menu.slots) if (slot.index < CoreMenu.PLAYER_SLOTS) slot(g, slot.x - 1, slot.y - 1, false);
        g.drawString(font, playerInventoryTitle, CoreMenu.INV_X, CoreMenu.INV_Y - 11 + down(), TEXT, false);
        strip(g);
        if (tab == null) center(g, t("loading"), RX, 84, RW, TEXT);
        else {
            header(g);
            folders(g);
            if (prompt != null) {
                hits.clear();
                tips.clear();
                center(g, prompt, RX, 60, RW, TEXT);
                if (detail != null) center(g, detail, RX, 79, RW, grave ? ERROR : WARN);
                else field(g, RX + 6, 76, RW - 12, 14, true);
                if (counted != null) amount(g);
                input.setTextColor(answered() ? 0xffffff : 0xff9c8a);
                btn(g, RX + 6, 106, 80, 16, t("cancel"), false, () -> dismiss(false));
                btn(g, RX + 94, 106, 80, 16, t("confirm"), true, answered() ? () -> dismiss(true) : null);
            } else {
                switch (tab) {
                    case DIRECTORY, SEARCH -> center(g, t("empty"), RX, 84, RW, TEXT);
                    case UPGRADES -> upgrades(g);
                    case RECOVERY -> recovery(g);
                    case PATTERNS -> production(g);
                    case FACES -> faces(g);
                    case SUPPLIES -> supplies(g);
                }
                if (minecraft.player.tickCount < menu.errorUntil) {
                    int line = tab == Tab.PATTERNS ? CoreMenu.INV_Y - 11 + down() : foot(); // That one fills the pane down to the inventory label.
                    rect(g, RX, line, RW, 10, BODY);
                    if (over(RX, line, RW, 10)) {
                        tips.clear(); // The covered line may have left its own.
                        menu.errorUntil = Math.max(menu.errorUntil, minecraft.player.tickCount + 20); // Somebody is reading.
                    }
                    center(g, menu.error.getString(), RX, line, RW, Awake.waits(menu.error) || Order.ASKED.equals(menu.error) || SoulBoost.AIM.equals(menu.error) || TimeBoost.went(menu.error) ? TEXT : ERROR); // Shown in full under the pointer when cut short.
                }
                if (hauling()) haul(g);
            }
        }
        g.pose().popPose();
    }

    /** What is being counted above the field, its unit inside and the meaning of zero below. */
    private void amount(GuiGraphics g) {
        String name = counted.getDisplayName().getString();
        int width = Math.min(font.width(name), RW - 40), x = RX + (RW - width - 20) / 2;
        AEKeyRendering.drawInGui(minecraft, g, x, 38, counted);
        text(g, name, x + 20, 42, width, TEXT);
        if (counted.getUnitSymbol() != null) right(g, counted.getUnitSymbol(), RX + 9, 79, RW - 18, LIGHT);
        center(g, data.contains("stock") ? t("limit_now", counted.formatAmount(data.getLong("stock"), AmountFormat.FULL)) + " · " + zero : zero, RX, 93, RW, MUTED);
    }

    private void header(GuiGraphics g) {
        String room = data.getString("roomName");
        String name = room.equals(Room.UNNAMED) ? title.getString() : room;
        int width = finder.active() ? Finder.X - 11 : 158;
        text(g, name, 8, 6, width, TEXT);
        if (over(8, 4, width, 12)) {
            tips.add(Component.literal(name));
            tips.add(tr("room_name_tip"));
            tips.add(tr("move_tip").copy().withStyle(ChatFormatting.GRAY));
        }
        hit(8, 4, width, 12, () -> ask(t("room_name"), room, null,
                s -> command("room_name", 0, 0, s)), null, -1, NONE);
        field(g, 172, 3, 98, 13, search.isFocused());
        finder.draw(g);
        for (int i = 0; i < TABS.length; i++) {
            Tab target = TABS[i];
            btn(g, RX + i * 60, LY, 60, 15, tabName(target), target == tab,
                    group.equals(CoreMenu.NONE) ? null : () -> menu.open(target, group(), 0, picked));
            if (target == Tab.PATTERNS || !over(RX + i * 60, LY, 60, 15)) continue;
            tips.add(tr(target == Tab.FACES ? "faces_tip" : "supplies_tip"));
            if (target == Tab.FACES) tips.add(tr("faces_sets").copy().withStyle(ChatFormatting.GRAY));
        }
    }

    private void folders(GuiGraphics g) {
        int visible = folderRows();
        well(g, LX, LY, LW, visible * ROW + 2);
        boolean scrolls = shown.size() > visible, filtered = finder.asks();
        int width = LW - 2 - (scrolls ? 4 : 0);
        if (shown.isEmpty() && !folders.isEmpty()) center(g, t(finder.reading() ? "loading" : "no_matches"), LX + 2, LY + 6, LW - 4, MUTED);
        for (int i = 0; i < visible && i + folderScroll < shown.size(); i++) {
            int order = shown.get(i + folderScroll), y = LY + 1 + i * ROW;
            var e = folders.getCompound(order);
            UUID id = e.getUUID("id");
            boolean hot = over(LX + 1, y, width, ROW), current = id.equals(group);
            if (current || hot) rect(g, LX + 1, y, width, ROW, current ? DEEP : OVER);
            if (hot && hauling() && !current) frame(g, LX + 1, y, width, ROW, EDGE);
            int rows = e.getInt("rows");
            boolean automatic = e.contains("running"), served = served(e);
            // The same as around a machine: green for one at work, nothing for one that rests. Half of it for one that could do with more.
            boolean warns = warns(e), blank = rows == 0 && !automatic;
            int load = e.getInt("busy"), tall = warns || !served || load > 1 ? ROW - 2 : load * (ROW / 2 - 1);
            if (warns || !blank) rect(g, LX + 1, y + ROW - 1 - tall, 2, tall, warns ? WARN_BAR : served ? GOOD_BAR : offlineBar());
            ItemStack stack = icon(e);
            if (stack.isEmpty()) center(g, Integer.toString(order + 1), LX + 4, y + 5, 16, current ? LIGHT : MUTED);
            else g.renderItem(stack, LX + 4, y + 1);
            name(g, label(e), mark(e), LX + 22, y, width - 23 - finder.marks(g, id, LX + 1 + width, y), current ? LIGHT : TEXT);
            if (hot) {
                tips.clear(); // Where it was cut short it has added itself already.
                tips.add(Component.literal(label(e)));
                String state = rows > 0 || automatic ? running(e) + " · " : "";
                tips.add(Component.literal(state + t("machine_count", e.getInt("machines"))));
                if (!warns && load > 0) tips.add(tr(load > 1 && !automatic ? "busy_full" : "busy").copy().withStyle(ChatFormatting.GREEN));
                else if (!warns && served && !blank) tips.add(tr("idle").copy().withStyle(ChatFormatting.GRAY));
                if (e.contains("flat")) {
                    tips.add(tr("no_power").copy().withStyle(ChatFormatting.GOLD));
                    tips.add(tr("no_power_tip"));
                }
                if (asks(e)) askTips(e);
                if (e.contains("stalled")) stalledTips(e, false);
                if ((Object) lacking(e) instanceof Component lack) tips.add(lack.copy().withStyle(ChatFormatting.GOLD));
                if (e.contains("stuck")) tips.add(stuck(list(e, "stuck").getCompound(0)).copy().withStyle(ChatFormatting.GOLD));
                if ((Object) key(e.getCompound("waiting").getCompound("key")) instanceof AEKey missed) tips.add(tr("refused", missed.getDisplayName()).copy().withStyle(ChatFormatting.GOLD));
                finder.tips(id, label(e));
                if (!filtered) tips.add(tr("sort").copy().withStyle(ChatFormatting.GRAY));
            }
            // A filtered list has gaps, so dragging there would not mean what it shows.
            hit(LX + 1, y, width, ROW, () -> choose(id), null, order, filtered ? NONE : FOLDER);
        }
        if (scrolls) {
            int track = visible * ROW - 2, size = Math.max(8, track * visible / shown.size());
            rect(g, LX + LW - 4, LY + 2 + (track - size) * folderScroll / (shown.size() - visible), 2, size, SLOT);
            // Or nobody would know that further down there is one that has stopped.
            for (int i = 0; i < shown.size(); i++) {
                if (!halts(folders.getCompound(shown.get(i)))) continue;
                int from = track * i / shown.size(), to = track * (i + 1) / shown.size();
                rect(g, LX + LW - 4, LY + 2 + from, 2, Math.max(2, to - from - 1), WARN_BAR);
            }
        }
        int y = LY + visible * ROW + 5;
        // No name prompt: an unnamed workshop is shown as its first machine and can be named any time.
        btn(g, LX, y, LW, 14, t("new"), false, () -> command("create", 0, 0, ""));
        boolean any = !selected.isEmpty();
        String name = any ? label(selected) : "";
        btn(g, LX, y + 16, 38, 14, t("rename"), false, any ? () -> ask(t("rename_group"), selected.getString("name"), null,
                s -> command("rename", 0, 0, s)) : null);
        if (any && over(LX, y + 16, 38, 14)) tips.add(tr("rename_tip"));
        boolean removable = selected.getBoolean("removable");
        btn(g, LX + 40, y + 16, 38, 14, t("remove"), false, !removable ? null : selected.getBoolean("blank") && selected.getString("name").isEmpty()
                ? () -> command("delete", 0) // As new.
                : () -> ask(t("remove_ask", name), "", selected.getBoolean("blank") ? "" : t("remove_back"), s -> command("delete", 0)));
        if (any && !removable && over(LX + 40, y + 16, 38, 14)) tips.add(AppliedWorkshops.message("workshop_in_use"));
        center(g, t("slots", data.getInt("used"), data.getInt("capacity")), LX, y + 35, LW, TEXT);
        if (over(LX, y + 32, LW, 13)) {
            tips.add(tr("slots_free", data.getInt("capacity") - data.getInt("used")));
            if (tab != Tab.UPGRADES) tips.add(tr("slots_tip"));
            tips.add(tr("mode" + data.getInt("mode")));
        }
        hit(LX, y + 32, LW, 13, () -> side(Tab.UPGRADES), null, -1, NONE);
    }

    private static boolean blocked(CompoundTag e) { return e.contains("stuck") || e.contains("waiting") || e.contains("flat") || e.contains("stalled") || asks(e); }
    /** Something there is not as it should be. What that is, it says when the pointer is on it. */
    private static boolean warns(CompoundTag e) { return blocked(e) || e.contains("missing"); }
    /** It has come to a stop. Whoever uses something up faster than it is made runs out of it all the time, and is still at work. */
    private boolean halts(CompoundTag e) {
        return blocked(e) || e.contains("missing") && e.getInt("busy") == 0 || (e.getInt("rows") > 0 || e.contains("running")) && !served(e) && offlineBar() == WARN_BAR;
    }

    /**
     * One that is too long gets two lines in smaller letters, if there are enough pixels for them. If not, or if that is still too long, what tells
     * it from the others matters most: the icon next to it says what kind of machine it is.
     */
    private void name(GuiGraphics g, String label, String mark, int x, int y, int width, int color) {
        int scale = (int) minecraft.getWindow().getGuiScale(), small = scale * 3 / 4;
        boolean legible = small > 1 || small == 1 && label.chars().allMatch(letter -> letter < 0x2e80); // Chinese has twice as many.
        if (font.width(label) < width || !legible) {
            text(g, mark.isEmpty() || font.width(label) < width ? label : mark, x + 1, y + 5, width - 1, color);
            return;
        }
        float size = (float) small / scale;
        int wide = (int) (width / size);
        var lines = font.getSplitter().splitLines(label, wide, Style.EMPTY);
        String first = lines.get(0).getString(), rest = label.substring(first.length()).strip();
        if (font.width(rest) > wide && !mark.isEmpty() && label.endsWith(mark)) {
            first = label.substring(0, label.length() - mark.length());
            rest = mark;
        }
        // The dot stands between two on the same line.
        if (!rest.isEmpty()) first = cut(first.replaceFirst("\\s*·\\s*$", ""), wide);
        rest = cut(rest.replaceFirst("^·\\s*", ""), wide);
        g.pose().pushPose();
        g.pose().translate(x, y + (float) ((ROW * scale - (rest.isEmpty() ? 9 : 18) * small) / 2) / scale, 0);
        g.pose().scale(size, size, 1);
        g.drawString(font, first, 0, 0, color, false);
        g.drawString(font, rest, 0, 9, color, false);
        g.pose().popPose();
    }

    private String cut(String text, int width) { return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("…")).strip() + "…"; }

    /** The workshop that is listed there, if any. */
    private @Nullable UUID folder(int px, int py) {
        int row = Math.floorDiv(py - LY - 1, ROW), at = row + folderScroll;
        return px > LX && px < LX + LW - 1 && row >= 0 && row < folderRows() && at < shown.size() ? folders.getCompound(shown.get(at)).getUUID("id") : null;
    }
    /** Whether a machine is on its way to another workshop. */
    private boolean hauling() {
        return grabbed != null && grabbed.kind == MACHINE && Math.abs(mx + leftPos - startX) + Math.abs(my + topPos - startY) >= 4;
    }
    private void haul(GuiGraphics g) {
        var target = folder(Mth.floor(mx), Mth.floor(my));
        tips.clear();
        if (target == null || target.equals(group)) tips.add(tr("machine_drag"));
        else for (int order : shown) {
            var e = folders.getCompound(order);
            if (e.getUUID("id").equals(target)) tips.add(tr("machine_drop", label(e)));
        }
        g.pose().pushPose();
        g.pose().translate(0, 0, 250); // Above everything, as with an item in hand.
        g.renderItem(icon(hauled), Mth.floor(mx) - 8, Mth.floor(my) - 8);
        g.pose().popPose();
    }

    /** Real slots for one card each. */
    private void cards(GuiGraphics g, List<Slot> slots) {
        for (Slot slot : slots) {
            slot(g, slot.x - 1, slot.y - 1, false);
            if (slot.hasItem()) continue;
            ItemStack card = new ItemStack(CoreMenu.cardOf(slot));
            g.renderItem(card, slot.x, slot.y);
            g.pose().pushPose();
            g.pose().translate(0, 0, 200); // Above the ghost item, below a real stack in the slot.
            rect(g, slot.x, slot.y, 16, 16, 0xb08b8b8b);
            g.pose().popPose();
            if (over(slot.x, slot.y, 16, 16)) {
                tips.add(card.getHoverName());
                tips.add(tr(card.is(AEItems.CRAFTING_CARD.asItem()) ? "craft_card" : card.is(AEItems.FUZZY_CARD.asItem()) ? "fuzzy_card" : "induction"));
                tips.add(tr("card_slot"));
                source();
            }
            if (!menu.getCarried().isEmpty()) continue; // It goes in as anywhere else.
            int kind = Workshop.card(card);
            Runnable fill = () -> fill(kind < 0 ? "own_card" : "card", Math.max(kind, 0), 0, mark());
            hit(slot.x - 1, slot.y - 1, 18, 18, fill, fill, -1, NONE);
        }
    }

    /** Where that comes from which a click puts in. */
    void source() { tips.add(tr("install_info").copy().withStyle(ChatFormatting.GRAY)); }

    /** The strip beside the panel: the core's own card on top if there is such a thing, what is rarely used below. */
    private void strip(GuiGraphics g) {
        var own = menu.slots.subList(CoreMenu.BUS_SLOTS, menu.slots.size());
        int height = own.isEmpty() ? 0 : 8 + own.size() * 18;
        if (height > 0) panel(g, STRIP, 0, 26, height);
        cards(g, own);
        if (tab == null) return;
        int x = STRIP + 4, y = height == 0 ? 0 : height + 2, help = y + 44;
        panel(g, STRIP, y, 26, 66);
        tool(g, y + 4, AEItems.SPATIAL_2_CELL_COMPONENT.stack(), Tab.UPGRADES);
        tool(g, y + 24, new ItemStack(AppliedWorkshops.CORE.get()), Tab.RECOVERY);
        // The same button as on AE2's machines: holding G only opens the guide for items, not for a placed core.
        sign(g, x, help, Icon.HELP.getBlitter(), () -> GuidesCommon.openGuide(minecraft.player, AppEng.makeId("guide"), lesson()), null);
        if (over(x, help, 18, 18)) tips.add(ButtonToolTips.OpenGuide.text());
    }

    /** The page about what is on the screen right now. */
    private PageAnchor lesson() {
        if (tab == Tab.FACES && data.getBoolean("set")) return new PageAnchor(AppliedWorkshops.id("sets.md"), "sides");
        return PageAnchor.page(AppliedWorkshops.id(switch (tab) {
            case FACES -> "sides.md";
            case SUPPLIES -> "supplies.md";
            case UPGRADES -> "bays.md";
            case RECOVERY -> "core.md";
            // Whoever has nothing in here yet wants to know how to begin.
            default -> folders.stream().allMatch(folder -> ((CompoundTag) folder).getInt("machines") == 0) ? "index.md" : "core.md";
        }));
    }

    private void tool(GuiGraphics g, int y, ItemStack item, Tab target) {
        int x = STRIP + 4;
        boolean hot = over(x, y, 18, 18);
        if (tab == target) pressed(g, x, y, 18, 18);
        else raised(g, x, y, 18, 18, WELL, hot);
        g.renderItem(item, x + 1, y + 1);
        if (hot) tips.add(Component.literal(tabName(target)));
        hit(x, y, 18, 18, () -> side(target), null, -1, NONE);
    }

    private void upgrades(GuiGraphics g) {
        int[] counts = data.getIntArray("counts"), sizes = data.getIntArray("sizes");
        var items = CoreActions.COMPONENTS.stream().map(ItemStack::new).toList();
        text(g, tabName(Tab.UPGRADES), RX + 1, 40, 80, TEXT);
        right(g, t("components", counts[0] + counts[1] + counts[2], data.getInt("limit")), RX + 82, 40, RW - 82, MUTED);
        for (int col = 0; col < 3; col++) {
            int slot = col, x = RX + col * 61;
            well(g, x, TOP, 58, 72);
            center(g, new String[] {"2³", "16³", "128³"}[col], x, TOP + 5, 58, TEXT);
            slot(g, x + 20, TOP + 16, false);
            g.renderItem(items.get(col), x + 21, TOP + 17);
            hit(x + 20, TOP + 16, 18, 18, () -> command("component", slot, 0, ""), () -> command("component", slot, 1, ""), -1, NONE);
            center(g, "× " + counts[col], x, TOP + 38, 58, TEXT);
            if (over(x, TOP, 58, 52)) {
                tips.add(items.get(col).getHoverName());
                tips.add(tr("plus", sizes[col]));
                tips.add(tr("components_hint").copy().withStyle(ChatFormatting.GRAY));
            }
            btn(g, x + 3, TOP + 52, 25, 16, "-", false, counts[col] == 0 ? null : () -> command("upgrade", slot, -1, ""));
            btn(g, x + 30, TOP + 52, 25, 16, "+", false, () -> command("upgrade", slot, 1, mark()));
            if (over(x + 30, TOP + 52, 25, 16)) {
                tips.add(items.get(col).getHoverName());
                source();
            }
        }
        status(g, t("base", sizes[0]));
    }

    /** Most rooms never get a name, so each is shown by the machines in it and the place its core was last seen. */
    private void recovery(GuiGraphics g) {
        text(g, tabName(Tab.RECOVERY), RX + 1, 40, RW - 2, TEXT);
        if (entries.isEmpty()) {
            center(g, t("no_rooms"), RX, 86, RW, MUTED);
            return;
        }
        boolean blank = data.getBoolean("blank");
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.getCompound(i);
            int y = TOP + i * ROOM, x = RX + 4;
            boolean standing = e.getBoolean("standing"), open = blank && !standing, his = !standing && !e.contains("owner"), cross = his && over(RX + 148, y + 5, 14, 14), hot = !cross && over(RX, y, 166, ROOM);
            int width = his ? 88 : 106;
            String id = e.getUUID("id").toString(), name = e.getString("name");
            raised(g, RX, y, 166, ROOM, open ? WELL : BODY, open && hot);
            for (int item : e.getIntArray("icons")) {
                g.renderItem(new ItemStack(Item.byId(item)), x, y + 4);
                x += 17;
            }
            text(g, name.isEmpty() ? t("machine_count", e.getInt("machines")) : name, RX + 57, y + 3, width, open ? TEXT : MUTED);
            text(g, e.contains("location") ? e.getString("location") : t("missing"), RX + 57, y + 13, width, standing ? WARN : MUTED);
            if (his) {
                btn(g, RX + 148, y + 5, 14, 14, "", false, () -> {
                    ask(name.isEmpty() ? t("abandon_this") : t("abandon_ask", name), "", e.getInt("machines") == 0 ? t("abandon_rest") : t("abandon_info", e.getInt("machines")),
                            s -> command("abandon", 0, 0, id));
                    grave = true;
                });
                center(g, "×", RX + 148, y + 8, 14, ERROR);
                if (cross) tips.add(tr("abandon"));
            }
            if (hot) {
                tips.clear();
                if (!name.isEmpty()) tips.add(Component.literal(name));
                tips.add(tr("room_info", e.getInt("groups"), e.getInt("machines")));
                if (e.contains("owner")) tips.add(tr("room_owner", e.getString("owner")));
                tips.add(e.contains("location") ? tr(standing ? "core_at" : "core_was_at", place(e)) : tr("missing"));
                if (standing) tips.add(AppliedWorkshops.message("old_core").copy().withStyle(ChatFormatting.GOLD));
            }
            hit(RX, y, 166, ROOM, !open ? null : () -> ask(name.isEmpty() ? t("recover_this") : t("recover_ask", name), "",
                    t("recover_info"), s -> command("recover", 0, 0, id)), null, -1, NONE);
        }
        scrollbar(g, TOP, Rows.rooms(extra) * ROOM, 15, page, last, this::scroll);
        if (blank) status(g, t("recover_hint"));
        else center(g, AppliedWorkshops.message("core_in_use").getString(), RX, foot(), RW, WARN);
    }

    /** Only names the dimension if the server did, because it is not the one the player is in. */
    static Component place(CompoundTag tag) {
        var location = Component.literal(tag.getString("location"));
        if (!tag.contains("dimension")) return location;
        return AppliedWorkshops.dimension(new ResourceLocation(tag.getString("dimension"))).copy().append(" ").append(location);
    }

    /** Production page: the machines below the bar for the picked one, then the patterns they share below the one for providers. */
    private void production(GuiGraphics g) {
        machineBar(g);
        machines(g);
        providers(g);
        if (selected.getInt("rows") > 0) patterns(g);
        else auto.draw(g);
    }

    private void machines(GuiGraphics g) {
        int stored = selected.getInt("machines"), row = data.getInt("machinePage"), start = rows.start(row), last = rows.last(stored);
        int visible = Math.min(machines.size(), rows.end(row, stored) - start);
        well(g, RX - 1, MY - 1, 9 * 18 + 2, rows.machines() * ROW + 2);
        // What is on the mouse goes in as with any slot: all of it with the left button, one with the right.
        ItemStack held = menu.getCarried();
        String gift = SoulBoost.isSurge(held) ? "surge" : TimeBoost.is(held) ? "time" : MachineCopy.isUpgrade(held) ? "improve" : CoreActions.isMachine(held) ? "install" : null;
        for (int i = 0; i < visible; i++) {
            var e = machines.getCompound(i);
            if (!area.arrived(start + i, start + visible - 1)) continue;
            UUID id = e.getUUID("id");
            int x = RX + i % 9 * 18, y = MY + i / 9 * ROW;
            boolean busy = e.getBoolean("busy"), set = e.contains("area");
            boolean hot = slot(g, x, y, id.equals(picked)) && !hauling();
            if (busy) rect(g, x + 1, y + 1, 16, 16, 0x70079c6a); // As AE2 colours what is being crafted.
            if (waits(e)) frame(g, x, y, 18, 18, WARN);
            else if (id.equals(picked)) frame(g, x, y, 18, 18, PICKED);
            else if (busy) frame(g, x, y, 18, 18, GOOD);
            g.renderItem(icon(e), x + 1, y + 1);
            if (e.contains("power") && !drained(e)) powerBar(g, x + 1, y + 1, e.getInt("power"));
            if (set) AreaBar.corners(g, x, y, e);
            if (e.getBoolean("enough")) AutoPane.tick(g, x, y, true);
            SurgeSlot.badge(g, x + 1, y + 1, e);
            finder.fade(g, Finder.Place.MACHINE, id, x, y);
            if (hot) {
                tips.add(Component.literal(called(e)));
                if (set) tips.add(AreaBar.about(e));
                AEKey refused = key(e.getCompound("refused"));
                if (asks(e)) askTips(e);
                else if (e.getBoolean("stalled")) stalledTips(e, set);
                else if (busy) tips.add((refused == null ? tr("busy") : tr("busy_next", refused.getDisplayName())).copy().withStyle(ChatFormatting.GREEN));
                else if (refused != null) refusedTips(e, refused);
                else if (e.getBoolean("pending")) tips.add(tr("pending"));
                else if (!e.getBoolean("enough")) tips.add(tr("idle").copy().withStyle(ChatFormatting.GRAY));
                if (e.getBoolean("enough")) tips.add(tr("enough").copy().withStyle(ChatFormatting.GREEN));
                contents(e, busy || set, new ArrayList<>(finder.inside(id)));
                SurgeSlot.tips(this, e);
                tips.addAll(SurgeSlot.times(e, -1));
                if (!asks(e) && (!set || !id.equals(picked))) tips.add(tr(set ? "set_hint" : "machine_hint").copy().withStyle(ChatFormatting.GRAY));
                if (e.getBoolean("improves")) tips.add(tr("upgrade_hint").copy().withStyle(ChatFormatting.GRAY));
                if (folders.size() > 1) tips.add(tr("machine_drag").copy().withStyle(ChatFormatting.GRAY));
                if ("time".equals(gift)) {
                    heldTips = new ArrayList<>(List.of(Component.literal(called(e))));
                    heldTips.addAll(SurgeSlot.times(e, -1));
                    heldTips.add(tr(set ? "time_pick" : "time_hint").copy().withStyle(ChatFormatting.GRAY));
                }
            }
            // Surges and time are for one block of an installation, so with them still in the hand he gets to where these can be clicked.
            IntConsumer there = any -> sides(id), give = set && ("surge".equals(gift) || "time".equals(gift)) ? there : arg -> command(gift, 0, arg, id.toString());
            hit(x, y, 18, 18, () -> {
                if (gift != null) give.accept(0);
                else if (asks(e) && held.isEmpty() && !(id.equals(picked) && data.contains("area"))) there.accept(0); // The first thing to be done about it. When he comes back it is picked.
                else if (!held.isEmpty()) menu.refuse(AppliedWorkshops.message("only_upgrades"));
                // An installation does not fit above the core, so it has to be told where to go.
                else if (hasShiftDown() && !set) take(id);
                // The bar has something else to offer for the box in the hand.
                else picked = id.equals(picked) && !hasShiftDown() && data.contains("area") ? null : id;
            }, gift == null ? null : () -> give.accept(1), i, MACHINE);
        }
        // Right behind the last machine, and never scrolled away: storing is always one click.
        int x = RX + visible % 9 * 18, y = MY + visible / 9 * ROW;
        boolean hot = over(x, y, 18, 18);
        raised(g, x, y, 18, 18, BODY, hot);
        var waiting = new ItemStack(Item.byId(data.getInt("above")));
        if (!waiting.isEmpty()) g.renderItem(waiting, x + 1, y + 1);
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        if (!waiting.isEmpty()) rect(g, x + 1, y + 1, 16, 16, 0x90c6c6c6);
        int color = waiting.isEmpty() ? DEEP : TEXT;
        rect(g, x + 8, y + 3, 2, 5, color);
        for (int i = 0; i < 4; i++) rect(g, x + 5 + i, y + 8 + i, 8 - 2 * i, 1, color);
        rect(g, x + 4, y + 13, 10, 2, color);
        g.pose().popPose();
        if (hot) {
            tips.add(tr("upload"));
            tips.add((waiting.isEmpty() ? tr("upload_hint") : waiting.getHoverName()).copy().withStyle(ChatFormatting.GRAY));
        }
        // Everything that is still empty takes machines as well.
        if ("install".equals(gift)) hit(RX, MY, 9 * 18, rows.machines() * ROW, () -> command(gift, 0), () -> command(gift, 0, 1, ""), -1, NONE);
        hit(x, y, 18, 18, () -> {
            storing = true;
            command("upload", 0);
        }, null, -1, NONE);
        scrollbar(g, MY - 1, rows.machines() * ROW + 2, rows.machines() == 1 ? 6 : 15, row, last, this::scrollMachines);
    }

    /** Into his bag. */
    private void take(UUID id) {
        menu.send("withdraw", group, 0, 1, id.toString());
        storing = false;
        gone(id);
    }
    /** At once, and the next one is in that place: whoever empties a row does not wait. The answer replaces all of this. */
    private void gone(UUID id) {
        if (machines.removeIf(e -> id.equals(((CompoundTag) e).getUUID("id")))) selected.putInt("machines", selected.getInt("machines") - 1);
        finder.stale();
    }

    /** At rest because there is enough, and so not charged either. Nothing is wrong with that. */
    private static boolean drained(CompoundTag machine) { return machine.getBoolean("enough") && machine.getInt("power") == 0; }

    /** Same place, size and colours as an item's durability bar. Shown when full too: a working machine would make it blink. */
    private static void powerBar(GuiGraphics g, int x, int y, int percent) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        rect(g, x + 2, y + 13, 13, 2, percent > 0 ? 0xff000000 : 0xffe02020); // Black on a dark machine would not be seen.
        rect(g, x + 2, y + 13, Mth.clamp(Math.round(percent * 13 / 100F), percent > 0 ? 1 : 0, 13), 1,
                0xff000000 | Mth.hsvToRgb(percent / 300F, 1, 1));
        g.pose().popPose();
    }

    private void machineBar(GuiGraphics g) {
        int y = BAR + 2;
        CompoundTag e = null, blocked = null;
        for (int i = 0; i < machines.size(); i++) {
            var machine = machines.getCompound(i);
            if (machine.getUUID("id").equals(picked)) e = machine;
            if (blocked == null && waits(machine)) blocked = machine;
        }
        if (e == null) {
            if (area.offer(g)) return;
            AEKey refused = blocked == null ? null : key(blocked.getCompound("refused"));
            if (blocked != null && asks(blocked)) text(g, blocked.contains("unset") ? t("unset_pick") : ask(blocked).getString(), RX + 1, y + 3, RW - 2, WARN);
            else if (blocked != null && blocked.getBoolean("stalled")) text(g, stalled(blocked).getString(), RX + 1, y + 3, RW - 2, WARN);
            else if (refused != null) text(g, t("refused", refused.getDisplayName()), RX + 1, y + 3, RW - 2, WARN);
            else if (!machines.isEmpty()) text(g, t("machine_count", selected.getInt("machines")) + " · " + t("pick_hint"), RX + 1, y + 3, RW - 2, MUTED);
            else if (data.contains("above")) text(g, t("store_hint"), RX + 1, y + 3, RW - 2, MUTED);
            else if (selected.getInt("rows") > 0) text(g, t("learn_machine"), RX + 1, y + 3, RW - 2, MUTED); // Otherwise the lesson below starts with it.
            return;
        }
        String id = e.getUUID("id").toString();
        boolean copies = e.contains("copy"), set = e.contains("area");
        int end = set ? RX + area.actions(g, e) : PLUS - 1; // What the name leaves over is taken from the right.
        if (e.contains("surges") && !set) SurgeSlot.draw(this, g, end -= 18, BAR, e, e.getUUID("id"), 0);
        AEKey refused = waits(e) ? key(e.getCompound("refused")) : null;
        if (refused != null) {
            int x = end -= 18;
            AEKeyRendering.drawInGui(minecraft, g, x, y - 1, refused);
            if (over(x, y - 1, 16, 16)) refusedTips(e, refused);
        }
        name(g, called(e), "", RX, BAR, end - RX - 1, waits(e) ? WARN : TEXT);
        if (set) return;
        btn(g, PLUS, y, 16, 14, "", false, copies ? () -> command("clone", 0, hasShiftDown() ? 0 : 1, id) : null);
        int color = copies && ready(e) ? LIGHT : OFF;
        rect(g, PLUS + 4, y + 6, 8, 2, color);
        rect(g, PLUS + 7, y + 3, 2, 8, color);
        if (over(PLUS, y, 16, 14)) {
            if (copies) copyTips(e);
            else tips.add(tr("copy_none"));
        }
        btn(g, TAKE, y, 47, 14, t("withdraw"), false, () -> command("withdraw", 0, hasShiftDown() ? 1 : 0, id));
        if (over(TAKE, y, 47, 14)) {
            tips.add(tr("withdraw_hint"));
            tips.add(tr("withdraw_bag"));
        }
    }

    /** Has more to do than fits in, but nothing has moved for a while. */
    private static boolean waits(CompoundTag machine) {
        return asks(machine) || !machine.getBoolean("busy") && (machine.contains("refused") || machine.getBoolean("pending") || machine.getBoolean("stalled"));
    }
    /** An installation has to be told where its products come out, and where to put in what there is for it. */
    static boolean asks(CompoundTag e) { return e.contains("unset") || e.contains("shut"); }
    static Component ask(CompoundTag e) {
        return e.contains("unset") ? tr("unset") : tr("shut", tr("kind" + Integer.numberOfTrailingZeros(e.getInt("shut")) / 2));
    }
    private void askTips(CompoundTag e) {
        tips.add(ask(e).copy().withStyle(ChatFormatting.GOLD));
        tips.add(tr(e.contains("unset") ? "unset_tip" : "shut_tip").copy().withStyle(ChatFormatting.GRAY));
    }
    private Component stalled(CompoundTag e) { return (Object) key(e.getCompound("caught").getCompound("key")) instanceof AEKey what ? tr("caught", what.getDisplayName()) : tr("stalled"); }
    private void stalledTips(CompoundTag e, boolean set) {
        tips.add(stalled(e).copy().withStyle(ChatFormatting.GOLD));
        tips.add(tr(e.contains("caught") ? "caught_tip" : "stalled_tip").copy().withStyle(ChatFormatting.GRAY));
        if (set && !e.contains("caught")) tips.add(tr("stalled_set").copy().withStyle(ChatFormatting.GRAY));
    }
    private void refusedTips(CompoundTag machine, AEKey refused) {
        tips.add(tr("refused", refused.getDisplayName()).copy().withStyle(ChatFormatting.GOLD));
        tips.add(tr(machine.getBoolean("closed") ? "refused_closed" : "refused_tip").copy().withStyle(ChatFormatting.GRAY));
    }

    private void providers(GuiGraphics g) {
        int rows = selected.getInt("rows"), advanced = selected.getInt("advanced"), bar = PROVIDERS + below();
        boolean blocking = selected.getBoolean("blocking");
        if (advanced > 0) {
            int plain = rows - advanced, online = selected.getInt("online");
            providers(g, RX, bar, AEBlocks.PATTERN_PROVIDER.stack(), 0, Math.min(online, plain), plain);
            providers(g, RX + 68, bar, Advanced.provider(), 1, Math.max(0, online - plain), advanced);
            blocking(g, RX + 136, bar, 44, blocking);
            return;
        }
        g.renderItem(AEBlocks.PATTERN_PROVIDER.stack(), RX + 1, bar - 1);
        if (rows == 0) text(g, t("no_provider"), RX + 20, bar + 3, 65, MUTED);
        else text(g, running(selected), RX + 20, bar + 3, 65, served(selected) ? GOOD : offline());
        btn(g, RX + 86, bar, 17, 14, "+", false, () -> command("provider", 0, 1, mark()));
        btn(g, RX + 105, bar, 17, 14, "-", false, rows == 0 ? null : () -> command("provider", -1));
        if (over(RX, bar, 104, 14)) {
            tips.add(tr("provider_info"));
            source();
        } else if (over(RX + 105, bar, 17, 14)) tips.add(tr("provider_take"));
        if (rows == 0) {
            auto.state(g);
            return;
        }
        blocking(g, RX + 126, bar, 54, blocking);
    }
    private void blocking(GuiGraphics g, int x, int y, int w, boolean on) {
        btn(g, x, y, w, 14, t("blocking"), on, () -> command("blocking", 0));
        if (over(x, y, w, 14)) {
            tips.add(Component.literal(t("blocking") + ": " + toggle(on)));
            tips.add(tr("blocking_tip"));
        }
    }

    /** One of two kinds next to each other. There is only room for numbers, and the rest is under the pointer. */
    private void providers(GuiGraphics g, int x, int y, ItemStack provider, int kind, int online, int rows) {
        boolean gone = provider.isEmpty();
        g.renderItem(gone ? new ItemStack(Items.BARRIER) : provider, x - 1, y - 1);
        String count = online + "/" + rows;
        // From a hundred rows on there is no room for both numbers, but the colour says whether that is all of them.
        text(g, font.width(count) > 30 ? "" + online : count, x + 15, y + 3, 30, rows == 0 ? MUTED : online == rows ? GOOD : offline());
        btn(g, x + 45, y, 10, 14, "+", false, gone ? null : () -> command("provider", kind, 1, mark()));
        btn(g, x + 56, y, 10, 14, "-", false, gone || rows == 0 ? null : () -> command("provider", kind, -1, ""));
        if (!over(x, y, 66, 14)) return;
        if (gone) {
            tips.add(tr("advanced_gone"));
            return;
        }
        tips.add(provider.getHoverName());
        tips.add(Component.literal(rows == 0 ? t("no_provider") : online > 0 ? t("rows", online, rows) : lacking()));
        if (over(x + 56, y, 10, 14)) {
            tips.add(tr("provider_take"));
            return;
        }
        tips.add(kind == 0 ? tr("provider_info") : tr("advanced_info"));
        source();
    }

    private void patterns(GuiGraphics g) {
        int online = selected.getInt("online");
        int visible = Math.min(entries.size(), rows.patterns() * 9), plain = selected.getInt("rows") - selected.getInt("advanced");
        for (int i = 0; i < visible; i++) {
            int row = page + i / 9, index = row * 9 + i % 9;
            int x = RX + (i % 9) * 18, y = PY + below() + (i / 9) * ROW;
            boolean active = row < online, advanced = row >= plain;
            if (i % 9 == 0) rect(g, RX + 164, y + 1, 2, 16, active ? GOOD_BAR : offlineBar());
            var entry = entries.getCompound(i);
            ItemStack item = icon(entry);
            boolean hot = slot(g, x, y, grabbed != null && grabbed.kind == PATTERN && grabbed.index == index, advanced ? TINT : SLOT);
            // By what it makes, as in AE2's own providers.
            ItemStack makes = item.getItem() instanceof EncodedPatternItem pattern ? pattern.getOutput(item) : ItemStack.EMPTY;
            var other = GenericStack.unwrapItemStack(makes);
            if (other != null) AEKeyRendering.drawInGui(minecraft, g, x + 1, y + 1, other.what());
            else if (!item.isEmpty()) g.renderItem(makes.isEmpty() ? item : makes, x + 1, y + 1);
            finder.fade(g, Finder.Place.PATTERN, index, x, y);
            if (hot) {
                if (entry.getBoolean("large")) tips.add(tr("large"));
                else if (!item.isEmpty() && Workshop.lost(item) == null) tips.addAll(getTooltipFromItem(minecraft, item));
                if ((Object) Workshop.lost(item) instanceof CompoundTag saved) {
                    tips.add(Component.literal(saved.getString("id")));
                    tips.add(AppliedWorkshops.message("pattern_lost"));
                } else if (!item.isEmpty()) tips.add(tr("pattern_drag"));
                else if (advanced) tips.add(tr("advanced_slot"));
                tips.add(tr("pattern_info"));
                tips.add(tr("row", row + 1, state(active)));
            }
            hit(x, y, 18, 18, () -> {
                if (data.getLong("revision") == menu.view.getLong("revision")) {
                    command("pattern", index, hasShiftDown() ? 1 : 0, "");
                }
            }, null, index, PATTERN);
        }
        if (plain > page && plain < page + visible / 9) rect(g, RX, PY + below() + (plain - page) * ROW - 1, 9 * 18, 2, VIOLET);
        scrollbar(g, PY + below(), rows.patterns() * ROW, 15, page, last, this::scroll);
    }

    private static boolean scarce(CompoundTag part) { return part.getInt("have") < part.getInt("need"); }
    /** Everything is there, or can at least be ordered. */
    private static boolean ready(CompoundTag machine) {
        return list(machine, "copy").stream().map(CompoundTag.class::cast).allMatch(part -> !scarce(part) || part.getBoolean("made"));
    }
    private void copyTips(CompoundTag machine) {
        tips.add(tr("copy"));
        var needs = list(machine, "copy");
        for (int i = 0; i < needs.size(); i++) {
            var line = needs.getCompound(i);
            AEKey what = key(line.getCompound("key"));
            if (what == null) continue;
            int need = line.getInt("need"), have = line.getInt("have");
            boolean made = line.getBoolean("made");
            tips.add(Component.literal("  ").append(what.getDisplayName()).append(" × " + need + "  ")
                    .append(!scarce(line) ? tr("copy_have", have >= 999 ? "999+" : have) : tr(made ? "copy_make" : "copy_short", have, need - have))
                    .withStyle(!scarce(line) ? ChatFormatting.GREEN : made ? ChatFormatting.YELLOW : ChatFormatting.RED));
        }
        tips.add(tr(machine.getBoolean("linked") ? "copy_from" : "copy_offline").copy().withStyle(ChatFormatting.GRAY));
        tips.add(tr("copy_skips").copy().withStyle(ChatFormatting.GRAY));
        boolean orders = ready(machine) && needs.stream().map(CompoundTag.class::cast).anyMatch(CoreScreen::scarce);
        tips.add(tr(orders ? "copy_order" : "copy_hint").copy().withStyle(ChatFormatting.GRAY));
    }

    /** What was looked for stands out, and is told even where there is no room for all of it. */
    private void contents(CompoundTag machine, boolean unsure, List<Finder.Name> sought) {
        if (!machine.contains("stored")) return;
        var upgrades = list(machine, "upgrades");
        var stored = list(machine, "stored");
        spare = 5;
        if (!upgrades.isEmpty()) tips.add(tr("upgrades_in").copy().withStyle(ChatFormatting.AQUA));
        resources(upgrades, sought);
        // A quick machine is empty between two batches, and that would look like a contradiction. Of a set only the outside is known.
        var bees = list(machine, "bees");
        boolean none = stored.isEmpty() && bees.isEmpty();
        if (!unsure || !none) tips.add(tr(none ? "stored_none" : "stored_in").copy().withStyle(none ? ChatFormatting.GRAY : ChatFormatting.GOLD));
        for (int i = 0; i < bees.size(); i++) {
            var kind = bees.getCompound(i);
            var name = Component.Serializer.fromJson(kind.getString("name"));
            boolean fits = sought.removeIf(one -> one.item() == null && one.text().equals(name.getString()));
            tips.add(Component.literal("  ").append(name).append(" × " + kind.getInt("count")).withStyle(fits ? ChatFormatting.YELLOW : ChatFormatting.WHITE));
        }
        resources(stored, sought);
        for (var one : sought) fits("  " + one.text());
        if (machine.getInt("hidden") > 0) tips.add(tr("stored_more", machine.getInt("hidden")).copy().withStyle(ChatFormatting.GRAY));
        if (!machine.contains("power") || drained(machine)) return;
        int percent = machine.getInt("power");
        tips.add((machine.contains("lends") ? tr("power_lent", percent, ReadableNumberConverter.format(machine.getLong("lends"), 4))
                : machine.contains("draws") ? tr("power_draw", percent, ReadableNumberConverter.format(machine.getLong("draws"), 4)) : tr("power", percent))
                .copy().withStyle(percent == 0 ? ChatFormatting.RED : ChatFormatting.GRAY));
    }
    private void resources(ListTag stacks, List<Finder.Name> sought) {
        for (int i = 0; i < stacks.size(); i++) {
            var stack = stacks.getCompound(i);
            AEKey what = key(stack.getCompound("key"));
            if (what == null) continue;
            var fits = sought.stream().filter(one -> what.equals(one.item())).toList();
            sought.removeAll(fits);
            tips.add(Component.literal("  ").append(what.getDisplayName()).append(" × ")
                    .append(what.formatAmount(stack.getLong("amount"), AmountFormat.FULL)).withStyle(fits.isEmpty() ? ChatFormatting.WHITE : ChatFormatting.YELLOW));
            for (var one : fits) if (one.english() == null) fits("    " + one.text());
        }
    }
    /** There is only room for so many lines more, or the name of the machine would be out of the window. */
    private void fits(String line) { if (spare-- > 0) tips.add(Component.literal(line).withStyle(ChatFormatting.YELLOW)); }

    private static boolean hasKind(int kind) { return kind != 2 || CHEMICALS; }
    private int faceMode(int side) {
        int flags = data.getIntArray("faces")[side];
        return (flags & Workshop.faceMask(kind)) >> kind * 2;
    }
    private void setFace(int side, int mode) {
        if (mode == faceMode(side)) return;
        // Show it at once, so quick clicks keep cycling; the server's answer to the last of them replaces this view either way.
        int[] flags = data.getIntArray("faces");
        flags[side] = flags[side] & ~Workshop.faceMask(kind) | mode << kind * 2;
        command("face", side, kind * 4 + mode, "");
    }
    private void cycle(int side, int step) {
        int modes = kind == 3 ? 2 : 4;
        setFace(side, hasShiftDown() ? 0 : Math.floorMod(faceMode(side) + step, modes));
    }

    private void faces(GuiGraphics g) {
        boolean whole = data.getBoolean("set");
        if (whole) kind = set.kind(kind);
        int width = CHEMICALS ? 34 : 45;
        for (int i = 0, x = RX; i < 4; i++) {
            if (!hasKind(i)) continue;
            int target = i;
            btn(g, x, 36, width, 14, t("kind" + i), i == kind, () -> {
                kind = target;
                set.asked = true;
            });
            x += width;
        }
        btn(g, RX + 140, 36, 40, 14, t(whole ? "clear" : "reset"), false, whole ? () -> set.reset(kind) : () -> {
            Workshop.reset(data.getIntArray("faces"), kind);
            command("faces", kind);
        });
        if (over(RX + 140, 36, 40, 14)) tips.add(tr(whole ? "set_clear" : "reset_tip", tr("kind" + kind)));
        if (whole) {
            set.draw(g, kind);
            return;
        }

        int[] flags = data.getIntArray("faces"), open = data.getIntArray("open"), spares = new int[6];
        boolean known = open.length == 6;
        int mask = Workshop.faceMask(kind), ports = 0, replaced = 0;
        for (int i = 0; known && i < 6; i++) {
            if ((open[i] & (kind == 0 ? mask | Opening.CHARGES | Opening.EXTRA : mask)) != 0) ports |= 1 << i;
            spares[i] = (Workshop.spare(flags, open, i) & mask) >> kind * 2;
            replaced |= spares[i] & open[i] >> kind * 2; // The slot for a second ingredient replaces none of the others.
        }
        boolean useless = known && ports == 0;
        var uses = new FacePreview.Use[6];
        for (int i = 0; i < 6; i++) {
            int mode = faceMode(i), idle = known && !useless ? (ports >> i & 1) == 0 ? mode : mode & replaced : 0;
            uses[i] = new FacePreview.Use(mode & ~idle, spares[i], idle);
        }
        var state = data.contains("state") ? NbtUtils.readBlockState(minecraft.level.holderLookup(Registries.BLOCK),
                data.getCompound("state")) : Blocks.FURNACE.defaultBlockState();
        int[] sides = data.contains("state") ? data.getIntArray("sides") : new int[] {2, 3, 5, 4, 1, 0};
        preview.update(state, sides, ModelData.EMPTY, icon(data));
        preview.fit(VW, middle());

        // The same cross as Mekanism's side configuration: top above, left/front/right, back/bottom below.
        int cell = -1;
        for (int i = 0; i < 6; i++) if (over(NET_X[i], NET_Y[i], CELL, CELL)) cell = i;
        boolean inView = over(VX, VY, VW, tall());
        int hovered = cell >= 0 ? cell : inView && !spinning ? preview.pick(mx - VX - VW / 2, my - VY - middle()) : -1;
        for (int i = 0; i < 6; i++) {
            int side = i;
            preview.cell(g, NET_X[i], NET_Y[i], CELL, i, uses[i], i == hovered);
            hit(NET_X[i], NET_Y[i], CELL, CELL, () -> cycle(side, 1), () -> cycle(side, -1), -1, NONE);
        }
        sunk(g, VX, VY, VW, tall(), SLOT); // On the light one a machine that is faded can hardly be seen.
        g.enableScissor(leftPos + VX + 1, topPos + VY + 1, leftPos + VX + VW - 1, topPos + VY + tall() - 1);
        preview.model(g, VX + VW / 2, VY + middle(), uses, hovered, cell);
        g.disableScissor();
        kinds(g, icon(data).isEmpty() ? t("sample") : called(data), LIGHT, VX, VY + tall(), VW);

        Component name = tr("kind" + kind);
        if (hovered >= 0) {
            int mode = faceMode(hovered), spare = spares[hovered], idle = uses[hovered].idle();
            var auto = tr("face_auto", tr("face_mode" + spare));
            String line = t("face_state", tr("side" + hovered), name, mode == 0 && spare != 0 ? auto : tr("face_mode" + mode));
            if (mode != 0 && spare != 0) line += " · " + auto.getString();
            else if (idle != 0 || known && !useless && (ports >> hovered & 1) == 0) line += " · " + t("face_closed");
            center(g, line, RX, foot(), RW, TEXT);
        } else if (useless) center(g, t("face_none", name), RX, foot(), RW, WARN);
        else status(g, t(inView ? "face_spin" : "face_info"));
    }

    /** Names what is on show, along the lower edge of the view, and leads to the others. */
    void kinds(GuiGraphics g, String name, int color, int x, int bottom, int width) {
        boolean several = last > 0;
        int room = width - (several ? 26 : 6), scale = (int) minecraft.getWindow().getGuiScale(), small = scale * 3 / 4;
        if (font.width(name) <= room || small < 2) center(g, name, x + (width - room) / 2, bottom - 11, room, color);
        else {
            float size = (float) small / scale;
            String shown = cut(name, (int) (room / size));
            g.pose().pushPose();
            g.pose().translate(x + (width - font.width(shown) * size) / 2, bottom - 10, 0);
            g.pose().scale(size, size, 1);
            g.drawString(font, shown, 0, 0, color, false);
            g.pose().popPose();
            if (!shown.equals(name) && over(x + (width - room) / 2, bottom - 11, room, 9)) tips.add(Component.literal(name));
        }
        if (!several) return;
        btn(g, x + 1, bottom - 13, 11, 12, "<", false, () -> scroll(Math.floorMod(page - 1, last + 1)));
        btn(g, x + width - 12, bottom - 13, 11, 12, ">", false, () -> scroll(Math.floorMod(page + 1, last + 1)));
    }

    private void supplies(GuiGraphics g) {
        boolean installed = data.getBoolean("bus");
        int y = CoreMenu.BUS_Y, take = RX + RW - 40;
        g.renderItem(AEParts.EXPORT_BUS.stack(), RX + 1, y);
        btn(g, take, y, 40, 16, t(installed ? "eject" : "install"), false, installed ? () -> command("bus", -1) : () -> fill("bus", 0, 1, mark()));
        if (over(RX, y - 1, 18, 18) || over(take, y, 40, 16)) {
            tips.add(AEParts.EXPORT_BUS.stack().getHoverName());
            if (!installed) source();
        }
        if (!installed) {
            text(g, t("bus"), RX + 21, y + 4, take - RX - 25, TEXT);
            center(g, t("no_bus"), RX, 86, RW, MUTED);
            status(g, t("install_info"));
            return;
        }
        cards(g, menu.slots.subList(CoreMenu.PLAYER_SLOTS, CoreMenu.BUS_SLOTS));
        schedule(g, RX + 56, y - 1);
        boolean active = data.getBoolean("busOnline"), sets = data.getBoolean("sets");
        int hovered = feed.draw(g, TOP, entries, rule);
        for (int i = 0; i < entries.size(); i++) finder.fade(g, Finder.Place.SUPPLY, i, RX + i * 18, TOP);
        if (hovered >= 0 && feed.key(hovered) == null) tips.add(GhostSlots.hint().copy().withStyle(ChatFormatting.GRAY));
        if (entries.getCompound(hovered).contains("kinds")) tips.add(tr("fuzzy_kinds", entries.getCompound(hovered).getInt("kinds")).copy().withStyle(ChatFormatting.GRAY));
        int said = RX + 78, wide = take - said - 4;
        boolean bare = selected.getInt("machines") == 0; // Then there is no channel either, but that is not what is wrong.
        String state = bare ? t("feed_bare") : state(active);
        for (int i = 0; active && i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            boolean closed = entry.getBoolean("refused");
            if (!closed && !entry.getBoolean("missing") || !((Object) key(entry.getCompound("key")) instanceof AEKey what)) continue;
            int side = entry.getInt("face");
            Component why = !closed ? tr("feed_none") : sets ? tr("feed_unmarked") : side < 0 ? tr("feed_nowhere") : tr("feed_closed", tr("side" + side));
            if (closed || state.equals(state(true))) state = t(closed ? "feed_refused" : "feed_missing"); // First what no stock will help.
            frame(g, RX + i * 18, TOP, 18, 18, WARN);
            if (hovered == i) tips.add(why.copy().withStyle(ChatFormatting.GOLD));
            else if (over(said, y, wide, 16)) tips.add(tr("feed_about", what.getDisplayName(), why));
        }
        text(g, state, said, y + 4, wide, bare ? MUTED : active && state.equals(state(true)) ? GOOD : WARN);
        var e = entries.getCompound(rule);
        AEKey resource = feed.key(rule);
        long amount = e.getLong("amount");
        String name = resource != null ? resource.getDisplayName().getString() : t("no_key");
        text(g, t("rule", rule + 1) + " · " + (e.contains("kinds") ? t("any_kind", name, e.getInt("kinds")) : name), RX + 1, 78, RW - 2, TEXT);
        int face = e.getInt("face");
        btn(g, RX, 90, 62, 16, sets ? t("own_ports") : t("face", t(face < 0 ? "side_auto" : "side" + face)), false,
                sets ? null : () -> command("supply", rule, 1, ""), sets ? null : () -> command("supply", rule, 5, ""));
        if (sets && over(RX, 90, 62, 16)) tips.add(tr("set_faces", tr("faces")));
        btn(g, RX + 63, 90, 58, 16, amount > 0 && resource != null ? t("keep", resource.formatAmount(amount, AmountFormat.FULL)) : t("fill"), false,
                resource == null ? null : this::keep);
        if (over(RX + 63, 90, 58, 16)) tips.add(tr("amount"));
        if (data.getBoolean("crafts")) {
            boolean craft = e.getBoolean("craft");
            btn(g, RX + 122, 90, 58, 16, t("craft"), craft, () -> command("supply", rule, 2, ""));
            if (over(RX + 122, 90, 58, 16)) {
                tips.add(Component.literal(t("craft") + ": " + toggle(craft)));
                tips.add(tr("craft_card"));
            }
        }
        btn(g, RX, 108, 62, 16, t("clear"), false, resource == null ? null : () -> command("supply", rule, 4, ""));
        status(g, GhostSlots.hint().getString());
    }

    /** The same three as on AE2's own bus, by the same signs and names. */
    private void schedule(GuiGraphics g, int x, int y) {
        int now = data.getInt("schedule"), all = SCHEDULES.length;
        sign(g, x, y, SCHEDULES[now].getBlitter(), () -> command("schedule", (now + 1) % all), () -> command("schedule", (now + all - 1) % all));
        if (!over(x, y, 18, 18)) return;
        tips.add(ButtonToolTips.SchedulingMode.text());
        tips.add((now == 0 ? ButtonToolTips.SchedulingModeDefault : now == 1 ? ButtonToolTips.SchedulingModeRoundRobin : ButtonToolTips.SchedulingModeRandom).text().copy().withStyle(ChatFormatting.GRAY));
        if (now > 0) tips.add((now == 1 ? tr("schedule_turns") : tr("schedule_random")).copy().withStyle(ChatFormatting.GRAY));
    }

    /** How much of it every machine is to have. */
    private void keep() {
        AEKey what = feed.key(rule);
        if (what != null) ask(what, entries.getCompound(rule).getLong("amount"), t("amount"), t("amount_zero"), n -> command("supply", rule, 3, Long.toString(n)));
    }

    void status(GuiGraphics g, String line) { center(g, line, RX, foot(), RW, MUTED); }

    /** AE2 scroll bar for the right pane. A click on the track jumps there. */
    private void scrollbar(GuiGraphics g, int y, int height, int thumb, int first, int end, IntConsumer jump) {
        if (end == 0) return; // An empty box beside a single row of machines looks like a slot for something.
        int x = RX + 168, travel = height - 2 - thumb;
        sunk(g, x, y, 12, height, SLOT);
        raised(g, x + 1, y + 1 + travel * first / end, 10, thumb, BODY, false);
        hit(x, y, 12, height, () -> jump.accept(Math.round((Mth.floor(my) - y - thumb / 2F) * end / travel)), null, -1, NONE);
    }

    boolean slot(GuiGraphics g, int x, int y, boolean marked) { return slot(g, x, y, marked, SLOT); }
    private boolean slot(GuiGraphics g, int x, int y, boolean marked, int fill) {
        boolean hot = over(x, y, 18, 18);
        sunk(g, x, y, 18, 18, marked ? SELECT : fill);
        if (hot && x < W && y < CoreMenu.INV_Y - 1 + down()) rect(g, x + 1, y + 1, 16, 16, 0x80ffffff);
        return hot;
    }
    static void frame(GuiGraphics g, int x, int y, int w, int h, int color) {
        rect(g, x, y, w, 1, color);
        rect(g, x, y + h - 1, w, 1, color);
        rect(g, x, y, 1, h, color);
        rect(g, x + w - 1, y, 1, h, color);
    }
    /** A recessed list area, as in AE2's pattern access terminal. */
    static void well(GuiGraphics g, int x, int y, int w, int h) {
        sunk(g, x, y, w, h, WELL);
    }
    static void sunk(GuiGraphics g, int x, int y, int w, int h, int fill) {
        rect(g, x, y, w, h, LIGHT);
        rect(g, x, y, w - 1, h - 1, INSET);
        rect(g, x + 1, y + 1, w - 2, h - 2, fill);
    }
    private static void field(GuiGraphics g, int x, int y, int w, int h, boolean focused) {
        sunk(g, x, y, w, h, focused ? FOCUS : SLOT);
    }
    private static void panel(GuiGraphics g, int x, int y, int w, int h) {
        rect(g, x + 1, y, w - 2, h, EDGE);
        rect(g, x, y + 1, w, h - 2, EDGE);
        rect(g, x + 1, y + 1, w - 2, h - 2, SHADE);
        rect(g, x + 1, y + 1, w - 4, h - 4, LIGHT);
        rect(g, x + 3, y + 3, w - 6, h - 6, BODY);
        rect(g, x + w - 3, y + 1, 1, 2, BODY); // Where the light side meets the dark one, as in vanilla.
        rect(g, x + 1, y + h - 3, 2, 1, BODY);
    }
    static void raised(GuiGraphics g, int x, int y, int w, int h, int fill, boolean hot) {
        rect(g, x, y, w, h, EDGE);
        rect(g, x + 1, y + 1, w - 2, h - 2, SLOT);
        rect(g, x + 1, y + 1, w - 3, h - 3, LIGHT);
        rect(g, x + 2, y + 2, w - 4, h - 4, hot ? SELECT : fill);
    }
    /** What is switched on or open, among the dark ones that are not. */
    static void pressed(GuiGraphics g, int x, int y, int w, int h) {
        rect(g, x, y, w, h, EDGE);
        sunk(g, x + 1, y + 1, w - 2, h - 2, WELL);
    }
    boolean over(int x, int y, int w, int h) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    void hit(int x, int y, int w, int h, Runnable left, Runnable right, int index, int kind) {
        hits.add(new Hit(x, y, w, h, left, right, index, kind));
    }
    static void rect(GuiGraphics g, int x, int y, int width, int height, int color) {
        g.fill(x, y, x + width, y + height, color);
    }
    void text(GuiGraphics g, String label, int x, int y, int width, int color) {
        boolean trim = font.width(label) > width;
        String visible = trim ? font.plainSubstrByWidth(label, width - font.width("…")) + "…" : label;
        g.drawString(font, visible, x, y, color, false);
        if (trim && over(x, y, width, 9)) tips.add(Component.literal(label));
    }
    void center(GuiGraphics g, String label, int x, int y, int width, int color) {
        text(g, label, x + Math.max(0, (width - font.width(label)) / 2), y, width, color);
    }
    void right(GuiGraphics g, String label, int x, int y, int width, int color) {
        text(g, label, x + Math.max(0, width - font.width(label)), y, width, color);
    }
    /** The same button as in every window of AE2 in this version, which is that of the game; "active" is a pressed toggle or the open tab. */
    void btn(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, Runnable action) { btn(g, x, y, w, h, label, active, action, null); }
    /** One that goes through a list can go back with the right button. */
    private void btn(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, Runnable action, Runnable back) {
        boolean enabled = action != null, hot = enabled && over(x, y, w, h);
        if (active) pressed(g, x, y, w, h);
        else g.blitNineSliced(AbstractWidget.WIDGETS_LOCATION, x, y, w, h, 20, 4, 200, 20, 0, 46 + 20 * (!enabled ? 0 : hot ? 2 : 1));
        int color = active ? TEXT : enabled ? LIGHT : OFF;
        if (!active) g.drawString(font, cut(label, w - 4), x + 3 + Math.max(0, (w - 4 - font.width(label)) / 2), y + (h - 8) / 2 + 1, (color & 0xfcfcfc) >> 2 | 0xff000000, false);
        center(g, label, x + 2, y + (h - 8) / 2, w - 4, color);
        hit(x, y, w, h, action, back, -1, NONE);
    }

    /** One with a sign of AE2's. Some of these are black in this version and some are white. */
    private void sign(GuiGraphics g, int x, int y, Blitter sign, Runnable action, Runnable back) {
        boolean hot = over(x, y, 18, 18);
        raised(g, x, y, 18, 18, SLOT, hot);
        sign.dest(x + 1, y + 1).blit(g);
        hit(x, y, 18, 18, action, back, -1, NONE);
    }

    private Hit at(double x, double y) {
        for (Hit hit : hits) if (hit.contains((int) x - leftPos, (int) y - topPos)) return hit;
        return null;
    }

    boolean spinning() { return spinning; }
    void click() { minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F)); }
    private boolean inPreview(double x, double y) {
        if (data.getBoolean("set")) return set.inView(x - leftPos, y - topPos);
        double px = x - leftPos - VX, py = y - topPos - VY;
        return px >= 0 && py >= 0 && px < VW && py < tall();
    }

    @Override
    protected boolean hasClickedOutside(double x, double y, int left, int top, int button) {
        // The strip is part of the screen's bounds, but the empty area beside and below it is not.
        if (x >= left + W && y >= top && y < top + imageHeight) {
            for (Slot slot : menu.slots) {
                if (slot.index >= CoreMenu.PLAYER_SLOTS && isHovering(slot.x, slot.y, 16, 16, x, y)) return false;
            }
            return at(x, y) == null;
        }
        return super.hasClickedOutside(x, y, left, top, button);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        boolean done = press(x, y, button);
        ours = swallowed ? ours | 1 << button : ours & ~(1 << button);
        return done;
    }
    private boolean press(double x, double y, int button) {
        swallowed = false;
        grabbed = null;
        if (Util.getMillis() < calm && Math.abs(x - lastX) + Math.abs(y - lastY) < 8) return swallowed = true;
        calm = 0;
        lastX = x;
        lastY = y;
        if (prompt == null && search.isMouseOver(x, y)) {
            ItemStack held = menu.getCarried();
            AEKey what = held.isEmpty() ? null : button == 1 ? GhostSlots.inside(held) : AEItemKey.of(held);
            if (what != null) look(what);
            else if (button == 1) search.setValue(""); // AE2's habit: right-click empties the search field.
            type();
            return search.mouseClicked(x, y, 0) || true;
        }
        if (prompt != null && input.isVisible() && input.isMouseOver(x, y)) return super.mouseClicked(x, y, button);
        if (prompt == null) clearFocus();
        finder.stay();
        if (prompt == null && button == 0 && hasShiftDown() && hoveredSlot != null && hoveredSlot.index < CoreMenu.PLAYER_SLOTS
                && shiftClicked(hoveredSlot)) return swallowed = true;
        Hit hit = at(x, y);
        // He means the page that he is waiting for, and in that place there may be something else on it.
        if (prompt == null && menu.leaving() && (hit == null ? tab == Tab.FACES && inPreview(x, y) : !hit.leads())) return swallowed = true;
        if (prompt == null && menu.getCarried().isEmpty() && minecraft.options.keyPickItem.matchesMouse(button) && ghosts.stream().anyMatch(row -> row.count(x, y))) {
            return swallowed = true;
        }
        if (hit == null && prompt == null && tab == Tab.FACES && button <= 1 && inPreview(x, y)) {
            swallowed = spinning = true;
            spun = false;
            startX = (int) x;
            startY = (int) y;
            return true;
        }
        if (hit == null) return prompt != null || super.mouseClicked(x, y, button);
        swallowed = true;
        Runnable action = button == 0 ? hit.left : button == 1 ? hit.right : null;
        if (action == null) return true;
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        if (hit.kind != NONE && !hasShiftDown() && menu.getCarried().isEmpty()) {
            grabbed = hit;
            if (hit.kind == MACHINE) hauled = machines.getCompound(hit.index);
            startX = (int) x;
            startY = (int) y;
        } else action.run();
        return true;
    }

    /** The one place that decides what it means: whatever goes in is put in, anything else names a free ghost slot. */
    private boolean shiftClicked(Slot slot) {
        ItemStack stack = slot.getItem();
        var part = menu.part(stack);
        if (part != null) {
            storing = part == CoreActions.Part.MACHINE;
            // Exactly one install per click: vanilla would also sweep the same item out of every slot on a double-click.
            slotClicked(slot, slot.index, 0, ClickType.QUICK_MOVE);
        } else if (!ghosts.isEmpty() && !stack.isEmpty() && menu.slots.stream().skip(CoreMenu.PLAYER_SLOTS).noneMatch(card -> card.mayPlace(stack))) {
            ghosts.get(0).fill(stack);
        } else return false;
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (spinning) {
            if (Math.abs(x - startX) + Math.abs(y - startY) >= 4) spun = true;
            if (spun && data.getBoolean("set")) set.drag(button, (float) dx, (float) dy);
            else if (spun) preview.spin((float) dx, (float) dy);
        }
        return swallowed || prompt != null || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        boolean mine = (ours & 1 << button) != 0;
        ours &= ~(1 << button);
        if (!mine) return prompt != null || super.mouseReleased(x, y, button);
        swallowed = false;
        if (spinning) {
            spinning = false;
            boolean still = !spun && tab == Tab.FACES && prompt == null;
            if (still && data.getBoolean("set")) set.click(x - leftPos, y - topPos, button);
            int side = !still || data.getBoolean("set") ? -1
                    : preview.pick(x - leftPos - VX - VW / 2.0, y - topPos - VY - middle());
            if (side >= 0) {
                click();
                cycle(side, button == 0 ? 1 : -1);
            }
            return true;
        }
        Hit from = grabbed;
        grabbed = null;
        if (from == null) return true;
        Hit to = at(x, y);
        if (from.kind == MACHINE && (Object) folder((int) x - leftPos, (int) y - topPos) instanceof UUID target) {
            if (!target.equals(group)) {
                UUID id = hauled.getUUID("id");
                menu.send("adopt", target, 0, 0, id.toString());
                gone(id);
            }
            return true;
        }
        if (to == null || to.kind != from.kind) return true;
        if (from.index == to.index || Math.abs(x - startX) + Math.abs(y - startY) < 4) from.left.run();
        else if (from.kind == FOLDER) {
            if (from.index < folders.size()) menu.send("move", folders.getCompound(from.index).getUUID("id"), 0, to.index, "");
        } else if (tab == Tab.PATTERNS) {
            int local = from.index - page * 9;
            if (local >= 0 && local < entries.size() && !icon(entries.getCompound(local)).isEmpty()) {
                command("drag_pattern", from.index, to.index, Long.toString(data.getLong("revision")));
            }
        }
        return true;
    }

    private void clearFocus() {
        if (getCurrentFocusPath() != null) getCurrentFocusPath().applyFocus(false);
    }

    /** The wheel belongs to whichever side the pointer is on; nothing turns whole pages. */
    @Override
    public boolean mouseScrolled(double x, double y, double vertical) {
        if (tab == null || prompt != null || grabbed != null || vertical == 0) return super.mouseScrolled(x, y, vertical);
        int px = (int) x - leftPos, py = (int) y - topPos, step = vertical > 0 ? -1 : 1;
        if (px >= LX && px < LX + LW && py >= LY && py < LY + folderRows() * ROW + 2) {
            rewind(step);
            return true;
        }
        if (tab == Tab.FACES && data.getBoolean("set") && inPreview(x, y)) {
            set.zoom(vertical, px, py);
            return true;
        }
        if (px >= RX && px < W && py >= 34 && py < CoreMenu.INV_Y - 11 + down()) {
            if (tab() != tab || !group().equals(group)) return true; // That would lead back here.
            if (tab == Tab.PATTERNS && py < PROVIDERS + below()) scrollMachines(wantedMachines + step);
            else scroll(wanted + step);
            return true;
        }
        return super.mouseScrolled(x, y, vertical);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        boolean typing = search.isFocused();
        // As with AE2's terminals, Escape closes all of it even while he is typing.
        if (prompt != null || typing && key != GLFW.GLFW_KEY_ESCAPE) {
            if (key == GLFW.GLFW_KEY_ESCAPE) dismiss(false);
            else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (prompt != null) {
                    if (answered()) dismiss(true);
                } else {
                    finder.again();
                    clearFocus();
                }
            } else if (typing) search.keyPressed(key, scanCode, modifiers);
            else if (input.isFocused()) input.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }
}
