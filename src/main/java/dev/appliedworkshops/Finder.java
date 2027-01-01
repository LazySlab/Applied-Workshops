package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.BODY;
import static dev.appliedworkshops.CoreScreen.DEEP;
import static dev.appliedworkshops.CoreScreen.LIGHT;
import static dev.appliedworkshops.CoreScreen.NONE;
import static dev.appliedworkshops.CoreScreen.list;
import static dev.appliedworkshops.CoreScreen.t;
import static dev.appliedworkshops.CoreScreen.tr;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.client.gui.me.search.RepoSearch;
import appeng.menu.me.common.GridInventoryEntry;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * What the search field looks through, and what of that fits. The search of AE2's own terminal decides, so the same signs mean the same here, and a mod
 * that teaches it to read pinyin has taught us as well. All of this is up to the client: only that knows what things are called in its language.
 */
final class Finder {
    /** What there is to look through, the likeliest first: whoever types the name of a machine wants to get there, and not to where it is made. */
    enum Scope { MACHINES, MAKES, USES, HOLDS }
    /** Where on its pages a workshop shows that. */
    enum Place { NAME, MACHINE, PATTERN, LIMIT, SUPPLY }

    /**
     * What something is called, in the form that AE2 looks at. That goes for a line as well which only this one item has in its tooltip: nothing else
     * tells what a simulation is about. English is for whoever knows it by that although the game speaks another language.
     */
    record Name(@Nullable AEKey item, String text, GridInventoryEntry entry, @Nullable String english) {}
    /**
     * Machines go by who they are, and all else by its slot: when one of them is taken out, those behind it move up. A workshop has two names, its own and
     * all that stands on the list. What is only in the second one tells it from another, so that counts last.
     */
    record Thing(UUID workshop, Scope scope, Place place, int index, @Nullable UUID machine, Name name) {
        int rank() { return place != Place.NAME ? 1 + scope.ordinal() : index == 0 ? 0 : 1 + Scope.values().length; }
        Object at() { return machine == null ? index : machine; }
    }

    private static final ResourceLocation SIGNS = AppliedWorkshops.id("textures/gui/search.png");
    /** Signs alone would fit everything. */
    private static final Pattern BLANK = Pattern.compile("[@#$*|\\s]*");
    static final int X = 119;
    private static final int STEP = 13, PALE = 0xb0adb0c4;
    /** In ticks: after the last key, before what has been read is out of date, and before a request must have got lost. */
    private static final int PAUSE = 5, AGE = 100, LATE = 40;
    /** In nanoseconds, how long a frame may take longer for reading. */
    private static final long SHARE = 5_000_000;

    private final CoreScreen screen;
    private final CoreMenu menu;
    private final RepoSearch search = new RepoSearch();
    private final EnumSet<Scope> scopes = EnumSet.allOf(Scope.class);
    /** AE2 remembers what fits by the number of an entry, so everything keeps its own for as long as this screen is open. */
    private final Map<AEKey, GridInventoryEntry> entries = new HashMap<>();
    private final Map<AEKey, List<Name>> names = new HashMap<>();
    /** What is written on each of a kind, whatever else there is to it. */
    private final Map<AEKey, List<String>> common = new HashMap<>();
    /** What has been read, and what is being read. The first time that is the same: some of it is better than nothing. */
    private List<Thing> things = new ArrayList<>(), coming = things;
    /** What the patterns and supplies of each workshop are about. It comes and goes in the machines there, and says nothing about them. */
    private final Map<UUID, Set<AEKey>> goods = new HashMap<>();
    /** The best workshop comes first, and in each of them the best of what fits. */
    private final Map<UUID, List<Thing>> found = new LinkedHashMap<>();
    /** What fits in the workshop on show, and where. */
    private List<Thing> shown = List.of();
    private final Map<Place, Set<Object>> here = new EnumMap<>(Place.class);
    private CompoundTag batch = new CompoundTag();
    /** What has not been read of that. */
    private @Nullable Iterator<Tag> rest;
    private String needle = "";
    /** The same, taken apart: all the words of one of these. */
    private List<List<String>> words = List.of();
    private boolean typing, old = true, reading, partial, heading;
    private int from, total, asked, done, moved;

    Finder(CoreScreen screen) {
        this.screen = screen;
        menu = screen.getMenu();
    }

    private static int now() { return Minecraft.getInstance().player.tickCount; }
    boolean asks() { return !needle.isEmpty(); }
    boolean reading() { return reading; }
    /** The scopes would be in the way as long as nobody is looking for anything. */
    boolean active() { return typing || asks(); }

    void typed(String value) {
        String now = BLANK.matcher(value).matches() ? "" : value.strip().toLowerCase(Locale.ROOT);
        if (now.equals(needle)) return;
        needle = now;
        words = Stream.of(now.split("\\|")).map(either -> List.of(either.strip().split("\\s+"))).toList();
        search.setSearchString(now);
        ripen();
        turn();
    }
    private void turn() {
        moved = now();
        heading = asks();
        screen.filter();
        screen.top();
    }
    private void ripen() { old |= !reading && now() - done > AGE; }
    /** Something was changed since. */
    void stale() { old = true; }
    /** The player has gone somewhere himself. */
    void stay() { heading = false; }
    /** Right to the first of it, even if he has been there before. */
    void head() {
        ripen();
        moved = 0;
        heading = asks();
    }
    /** The same, and everything is read once more. */
    void again() {
        stale();
        head();
    }

    /** Once in every frame. */
    void tick(boolean focused) {
        if (focused && !typing) ripen(); // By the time he has typed something, most of it is here.
        typing = focused;
        if (menu.view.isEmpty()) return;
        if (!reading && old && active()) {
            old = false;
            reading = true;
            partial = false;
            batch = menu.scan;
            goods.clear();
            if (done > 0) coming = new ArrayList<>();
            ask(0);
        } else if (reading && rest == null && menu.scan != batch && menu.scan.getInt("page") == from) {
            if (now() > asked) rest = list(batch = menu.scan, "entries").iterator(); // The server only answers a few in each tick.
        } else if (reading && rest == null && now() - asked > LATE) ask(from); // One that was dropped must not hang the search.
        if (rest != null) take();
        if (heading && now() - moved >= PAUSE) follow();
    }
    private void ask(int position) {
        from = position;
        asked = now();
        menu.send("scan", CoreMenu.NONE, position, 0, "");
    }

    /** He would go on working in a workshop that is not even listed any more. By any other name than its own a better one may still turn up. */
    private void follow() {
        var first = screen.shown.isEmpty() ? null : best(screen.folders.getCompound(screen.shown.getFirst()).getUUID("id"));
        if (reading && (first == null || first.rank() > 0)) return;
        heading = false;
        if (first != null) screen.show(first);
    }

    /** Among many mods it takes long to find out what is written on things, and he should not feel that. */
    private void take() {
        partial |= batch.getBoolean("partial");
        total = batch.getInt("total");
        for (long since = System.nanoTime(); rest.hasNext() && System.nanoTime() - since < SHARE; ) read((CompoundTag) rest.next());
        if (rest.hasNext()) return;
        rest = null;
        if (batch.contains("next")) ask(batch.getInt("next"));
        else {
            reading = false;
            things = coming;
            done = now();
        }
        if (things == coming) screen.filter();
    }

    private void read(CompoundTag e) {
        UUID id = e.getUUID("id");
        for (Tag key : list(e, "makes")) good(id, Scope.MAKES, Place.PATTERN, e.getInt("slot"), key);
        for (Tag key : list(e, "uses")) good(id, Scope.USES, Place.PATTERN, e.getInt("slot"), key);
        for (Tag limit : list(e, "limits")) good(id, Scope.MAKES, Place.LIMIT, ((CompoundTag) limit).getInt("slot"), ((CompoundTag) limit).getCompound("key"));
        for (Tag supply : list(e, "supplies")) good(id, Scope.USES, Place.SUPPLY, ((CompoundTag) supply).getInt("slot"), ((CompoundTag) supply).getCompound("key"));
        if (!e.contains("machine")) return;
        int index = e.getInt("machine");
        UUID machine = e.getUUID("is");
        var regs = Minecraft.getInstance().level.registryAccess();
        var icon = ItemStack.parseOptional(regs, e.getCompound("icon"));
        if (!icon.isEmpty()) add(id, Scope.MACHINES, Place.MACHINE, index, machine, names(AEItemKey.of(icon)).subList(0, 1));
        if (e.contains("called")) add(id, Scope.MACHINES, Place.MACHINE, index, machine, List.of(name(icon, e.getString("called"))));
        for (Tag key : list(e, "upgrades")) if (key(key) instanceof AEKey what) add(id, Scope.HOLDS, Place.MACHINE, index, machine, names(what));
        for (Tag key : list(e, "stored")) {
            if (key(key) instanceof AEKey what && !goods.getOrDefault(id, Set.of()).contains(what)) add(id, Scope.HOLDS, Place.MACHINE, index, machine, names(what));
        }
        for (Tag bee : e.getList("bees", Tag.TAG_STRING)) {
            add(id, Scope.HOLDS, Place.MACHINE, index, machine, List.of(name(icon, Component.Serializer.fromJson(bee.getAsString(), regs).getString())));
        }
    }
    private static @Nullable AEKey key(Tag key) { return AEKey.fromTagGeneric(Minecraft.getInstance().level.registryAccess(), (CompoundTag) key); }
    private void good(UUID workshop, Scope scope, Place place, int slot, Tag key) {
        if (!(key(key) instanceof AEKey what)) return;
        goods.computeIfAbsent(workshop, id -> new HashSet<>()).add(what);
        add(workshop, scope, place, slot, null, names(what));
    }
    private void add(UUID workshop, Scope scope, Place place, int index, @Nullable UUID machine, List<Name> names) {
        for (Name name : names) coming.add(new Thing(workshop, scope, place, index, machine, name));
    }

    private List<Name> names(AEKey what) {
        var known = names.get(what);
        if (known != null) return known;
        var all = new ArrayList<Name>();
        all.add(new Name(what, what.getDisplayName().getString(), entry(what), what.getId().getPath()));
        if (what instanceof AEItemKey item && !item.getReadOnlyStack().isComponentsPatchEmpty()) { // AEItemKey.hasComponents() says the opposite.
            var plain = common.computeIfAbsent(item.dropSecondary(), Finder::lines);
            for (String line : lines(item)) if (!plain.contains(line)) all.add(new Name(what, line, entry(carrier(item.getReadOnlyStack(), line)), null));
        }
        names.put(what, all);
        return all;
    }
    private static List<String> lines(AEKey what) {
        try {
            return AEKeyRendering.getTooltip(what).stream().skip(1).map(line -> ChatFormatting.stripFormatting(line.getString()).strip()).filter(line -> !line.isEmpty()).toList();
        } catch (RuntimeException | LinkageError e) {
            return List.of(); // Nobody has pointed at it, so a mistake in there must not be what ends the game.
        }
    }
    private Name name(ItemStack like, String text) { return new Name(null, text, entry(carrier(like, text)), null); }
    /** AE2 only looks at items, so one of these bears the name. It is of the kind that this is about, for whoever asks for its mod. */
    private static AEKey carrier(ItemStack like, String name) {
        var stack = new ItemStack(like.isEmpty() ? AppliedWorkshops.CORE.get() : like.getItem());
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return AEItemKey.of(stack);
    }
    private GridInventoryEntry entry(AEKey what) {
        return entries.computeIfAbsent(what, key -> new GridInventoryEntry(entries.size(), key, 0, 0, false));
    }

    /** The workshops where something fits, in the order in which they are to be listed. */
    Set<UUID> sift(ListTag folders) {
        found.clear();
        var all = new ArrayList<Thing>();
        for (Tag folder : folders) all.add(called((CompoundTag) folder, 0, screen.plain((CompoundTag) folder)));
        all.addAll(things);
        all.removeIf(thing -> !scopes.contains(thing.scope));
        // Something that only sounds like it was meant that way, and then it is no English name.
        boolean heard = all.stream().anyMatch(thing -> search.matches(thing.name.entry) && !reads(thing.name.text));
        all.stream().filter(thing -> search.matches(thing.name.entry) || !heard && thing.name.english != null && reads(thing.name.english))
                .sorted(Comparator.comparingInt(Thing::rank).thenComparing(thing -> !thing.name.text.equalsIgnoreCase(needle)))
                .forEach(thing -> found.computeIfAbsent(thing.workshop, id -> new ArrayList<>()).add(thing));
        if (scopes.contains(Scope.MACHINES)) for (Tag folder : folders) {
            var listed = called((CompoundTag) folder, 1, screen.label((CompoundTag) folder));
            if (search.matches(listed.name.entry)) found.putIfAbsent(listed.workshop, List.of(listed));
        }
        return found.keySet();
    }
    private Thing called(CompoundTag workshop, int index, String text) {
        return new Thing(workshop.getUUID("id"), Scope.MACHINES, Place.NAME, index, null, name(screen.icon(workshop), text));
    }
    /** Whether that is what it says, letter by letter. */
    private boolean reads(String text) {
        String low = text.toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(either -> either.stream().allMatch(low::contains));
    }

    private List<Thing> of(UUID workshop) { return found.getOrDefault(workshop, List.of()); }
    @Nullable Thing best(UUID workshop) { return found.containsKey(workshop) ? of(workshop).getFirst() : null; }
    /** Where the best of them is, or -1. */
    int first(UUID workshop, Place place) { return of(workshop).stream().filter(thing -> thing.place == place).mapToInt(Thing::index).findFirst().orElse(-1); }
    /** What there is in one of the machines on show. If something fits itself, what is written on it says nothing new. */
    List<Name> inside(UUID machine) {
        var all = shown.stream().filter(thing -> thing.scope == Scope.HOLDS && machine.equals(thing.machine)).map(Thing::name).distinct().toList();
        var fits = all.stream().filter(name -> name.english != null).map(Name::item).collect(Collectors.toSet());
        return all.stream().filter(name -> name.english != null || !fits.contains(name.item)).toList();
    }
    void show(UUID workshop) {
        if (!asks()) found.clear();
        shown = of(workshop);
        here.clear();
        for (Thing thing : shown) here.computeIfAbsent(thing.place, place -> new HashSet<>()).add(thing.at());
    }

    /** Only where there is something that fits, or all of it would fade. */
    boolean pale(Place place, Object at) { return here.containsKey(place) && !here.get(place).contains(at); }
    /** What fits looks the same as ever, and everything next to it fades. A frame around what fits soon turns into a net. */
    void fade(GuiGraphics g, Place place, Object at, int x, int y) {
        if (!pale(place, at)) return;
        g.pose().pushPose();
        g.pose().translate(0, 0, 210); // Above an item with all that is drawn on it.
        CoreScreen.rect(g, x, y, 18, 18, PALE);
        g.pose().popPose();
    }

    /** At the very end of its line, what it is that fits in a workshop: a name of five Chinese letters just has the room. Returns the width that takes. */
    int marks(GuiGraphics g, UUID workshop, int right, int y) {
        var kinds = of(workshop).stream().map(Thing::scope).distinct().limit(2).toList();
        for (int i = 0; i < kinds.size(); i++) sign(g, right - 8, kinds.size() == 1 ? y + 5 : y + 9 * i, kinds.get(i), true);
        return kinds.isEmpty() ? 0 : 7; // Every letter ends with a blank.
    }
    void tips(UUID workshop, String label) {
        for (Scope scope : Scope.values()) {
            var names = of(workshop).stream().filter(thing -> thing.scope == scope && thing.place != Place.NAME).map(thing -> thing.name.text)
                    .distinct().filter(name -> scope != Scope.MACHINES || !label.contains(name)).limit(4).toList();
            if (names.isEmpty()) continue;
            String line = names.stream().limit(3).reduce((one, next) -> t("list", one, next)).get() + (names.size() > 3 ? "…" : "");
            screen.tips.add(tr("fits" + scope.ordinal(), line).copy().withStyle(ChatFormatting.YELLOW));
        }
    }

    /** One button for each scope, left of the search field, and what that says about itself. */
    void draw(GuiGraphics g) {
        for (Scope scope : active() ? Scope.values() : new Scope[0]) {
            int x = X + STEP * scope.ordinal();
            boolean on = scopes.contains(scope), hot = screen.over(x, 3, 12, 13);
            CoreScreen.raised(g, x, 3, 12, 13, on ? DEEP : hot ? LIGHT : BODY, hot);
            sign(g, x + 2, 5, scope, on);
            screen.hit(x, 3, 12, 13, () -> pick(scope), null, -1, NONE);
            if (!hot) continue;
            screen.tips.add(tr("scope" + scope.ordinal()));
            screen.tips.add(tr("scope_tip").copy().withStyle(ChatFormatting.GRAY));
        }
        if (!screen.searching()) return;
        screen.tips.add(tr("query_tip"));
        screen.tips.add(tr("query_signs").copy().withStyle(ChatFormatting.GRAY));
        screen.tips.add(tr("query_clear").copy().withStyle(ChatFormatting.GRAY));
        if (reading) screen.tips.add(tr("searching", from, total));
        else if (partial) screen.tips.add(tr("incomplete"));
    }
    private void pick(Scope scope) {
        boolean alone = scopes.equals(EnumSet.of(scope));
        if (!Screen.hasShiftDown()) scopes.clear();
        if (alone) scopes.addAll(EnumSet.allOf(Scope.class));
        else if (!scopes.remove(scope)) scopes.add(scope);
        turn();
        screen.type(); // He may not be done with that yet.
    }
    private static void sign(GuiGraphics g, int x, int y, Scope scope, boolean on) {
        RenderSystem.enableBlend();
        g.setColor(1, 1, 1, on ? 1 : 0.35F);
        g.blit(SIGNS, x, y, 8 * scope.ordinal(), 0, 8, 8, 32, 8);
        g.setColor(1, 1, 1, 1);
        RenderSystem.disableBlend();
    }
}
