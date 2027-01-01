package dev.appliedworkshops;

import static dev.appliedworkshops.CoreScreen.RW;
import static dev.appliedworkshops.CoreScreen.RX;
import static dev.appliedworkshops.CoreScreen.t;
import static dev.appliedworkshops.CoreScreen.tr;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

/**
 * The page for the faces of a whole installation. The model is there to pick a block from. Next to it are the six sides of that block, as for
 * any other machine, the soul surges it has got, and its clicker.
 */
final class SetPane {
    static final int VX = RX + 60, VY = 53, VW = RW - 60;
    /** What one click after the other makes of a side: the way out comes first, as nothing works without one. The other button goes round the other way. */
    private static final int[] ROUND = {0, 2, 3, 1};
    private static final int CELL = 18, NX = RX + 1, NY = 53, SURGES = NY + 57;
    /** Front, back, left, right, top, bottom, laid out as for a single machine. */
    static final int[] NET_X = {NX + 19, NX, NX, NX + 38, NX + 19, NX + 19}, NET_Y = {NY + 19, NY + 38, NY + 19, NY + 19, NY, NY + 38};

    /** What a block has ports for, what the player made of them, and what passes, each by the side of the world. Some sides only take what is named there. */
    private record Port(int place, int[] offers, int[] marks, int[] passes, List<Only> only) {}
    private record Only(int side, AEKey key) {}

    private final CoreScreen screen;
    final SetPreview preview = new SetPreview();
    private final FacePreview net = new FacePreview();
    private ListTag read = new ListTag();
    private final Map<Integer, Port> ports = new LinkedHashMap<>();
    /** The blocks that surges speed up. Of a multiblock that is the one that does the work, as it is in the world. */
    private final Map<Integer, CompoundTag> boosts = new LinkedHashMap<>();
    /** The blocks that can have a clicker, or have got one. */
    private final Map<Integer, CompoundTag> clicks = new LinkedHashMap<>();
    /** The blocks that the bottle or the wand in his hand is good for. */
    private Set<Integer> timed = Set.of();
    private UUID shown, faced;
    /** The block whose sides are shown, whether the player has picked it, and whether that was only to speed it up. */
    private int picked = -1;
    private boolean chosen, fed;
    int kind;
    /** Whether the player has said himself which goods he wants to see, or has begun to set the sides for these. */
    boolean asked;
    /** The one that has just been collected, and whether it came with its sides set, like the last one of its kind. He is told so until he does something here. */
    @Nullable UUID fresh;
    boolean ready;
    /** What a click can be meant for, and what is meant first: with something in the hand that speeds them up that is a machine, even if there is a pipe in front of it. */
    private List<BoundingBox> targets = List.of(), framed = List.of();

    SetPane(CoreScreen screen) { this.screen = screen; }

    /** What he clicks is shown at once, and the page still says what the server has answered. So whatever gets changed here has to be a copy. */
    private void accept(CompoundTag data) {
        var list = CoreScreen.list(data, "ports");
        if (list == read) return;
        read = list;
        ports.clear();
        boosts.clear();
        clicks.clear();
        for (Tag one : CoreScreen.list(data, "clicks")) clicks.put(((CompoundTag) one).getInt("at"), (CompoundTag) one);
        timed = IntStream.of(data.getIntArray("timed")).boxed().collect(Collectors.toSet());
        for (int i = 0; i < list.size(); i++) {
            var tag = list.getCompound(i);
            var port = new Port(tag.getInt("at"), tag.getIntArray("offers"), tag.getIntArray("marks").clone(), tag.getIntArray("passes").clone(), new ArrayList<>());
            for (Tag one : CoreScreen.list(tag, "only")) if (screen.key(((CompoundTag) one).getCompound("key")) instanceof AEKey key) port.only.add(new Only(((CompoundTag) one).getInt("side"), key));
            ports.put(port.place, port);
        }
        var others = CoreScreen.list(data, "boosts");
        for (int i = 0; i < others.size(); i++) {
            var tag = others.getCompound(i).copy();
            for (String name : List.of("extraTicks", "soulTime", "soulStock")) if (data.contains(name)) tag.put(name, data.get(name));
            boosts.put(tag.getInt("at"), tag);
        }
        if (!data.getUUID("setId").equals(shown)) {
            shown = data.getUUID("setId");
            picked = -1;
            asked = false;
            ready = shown.equals(fresh) && !CoreScreen.asks(data) && ports.values().stream().anyMatch(port -> IntStream.of(port.marks).anyMatch(mark -> mark != 0));
            fresh = null;
        }
    }

    /** The goods to begin with: those that still need a way out of here or in, as that is what he has come for. Or else what he has seen last, if any of that passes here. */
    int kind(int now) {
        accept(screen.data);
        if (asked) return now;
        for (int bits : new int[] {screen.data.getBoolean("unset") ? 42 : screen.data.getInt("shut"), mask(now), 63}) for (int kind : new int[] {0, 2, 1, 3}) if (passes(bits & mask(kind))) return kind;
        return now;
    }
    boolean passes(int bits) { return ports.values().stream().anyMatch(port -> IntStream.of(port.offers).anyMatch(offers -> (offers & bits) != 0)); }

    private static BoundingBox box(int place) { return new BoundingBox(Area.spot(place)); }
    static int mask(int kind) { return kind == 3 ? 64 : 3 << kind * 2; }
    /** In, out or both, from the bits that a side has. */
    private int ways(int bits) { return (bits & mask(kind)) >> kind * 2; }
    /** Also if there is no port any more, but the player has once set it to something: that still counts, and he may want it back. */
    private boolean open(Port port) {
        for (var side : Direction.values()) if (offers(port.place, side) != 0 || mark(port.place, side) != 0) return true;
        return false;
    }
    private boolean timing() { return TimeBoost.is(screen.getMenu().getCarried()); }
    private boolean clicking() { return ClickBoost.isClicker(screen.getMenu().getCarried()); }
    /** What the thing in his hand can speed up: surges, a clicker, or a bottle or a wand of time. */
    private Stream<Integer> fast() {
        return clicking() ? clicks.keySet().stream().filter(place -> clicks.get(place).getBoolean("works")) : timing() ? timed.stream() : SoulBoost.isSurge(screen.getMenu().getCarried()) ? boosts.keySet().stream().filter(place -> boosts.get(place).getBoolean("boostable")) : Stream.empty();
    }
    /** With one of these in the hand, and something here that it is good for. */
    private boolean holding() { return fast().findAny().isPresent(); }

    /** What a click can be meant for: with one of these in the hand whatever it speeds up, and otherwise the blocks that these goods pass through. */
    private List<BoundingBox> targets() {
        if (holding()) return fast().map(SetPane::box).toList();
        var boxes = new ArrayList<BoundingBox>();
        for (var port : ports.values()) if (open(port)) boxes.add(box(port.place));
        boosts.forEach((place, boost) -> { if (boost.getInt("surges") > 0) boxes.add(box(place)); });
        clicks.forEach((place, one) -> { if (one.contains("clicker")) boxes.add(box(place)); });
        // Nothing goes in or out of a feeder, but what lies in there is worth seeing. Without any others all of them can be seen.
        if (!boxes.isEmpty()) for (int place : preview.stands()) if (!ports.containsKey(place)) boxes.add(box(place));
        return boxes;
    }

    /** The ones of these that get a frame. Pipes are lit like all the others, but there may be hundreds of them. */
    private List<BoundingBox> framed() {
        return fast().filter(place -> !AreaRules.carries(preview.state(place)) && !AreaRules.stores(preview.state(place))).map(SetPane::box).toList();
    }
    private @Nullable SetPreview.Spot spot(double x, double y) {
        var spot = preview.pick(x - VX - VW / 2.0, y - VY - middle(), framed);
        return spot != null ? spot : preview.pick(x - VX - VW / 2.0, y - VY - middle(), targets);
    }

    void draw(GuiGraphics g, int kind) {
        if (this.kind != kind) {
            this.kind = kind;
            if (!(ports.get(picked) instanceof Port port && open(port))) picked = -1; // Rather one that has something to do with these goods.
        }
        preview.fit(VW, (screen.tall() - 25) / 2F);
        if (!preview.show(screen.getMenu().model, shown)) {
            targets = framed = List.of();
            screen.center(g, t("loading"), RX, 86, RW, CoreScreen.MUTED);
            return;
        }
        if (!shown.equals(faced)) {
            faced = shown;
            preview.face(this::worth);
        }
        preview.stands(CoreScreen.list(screen.data, "stands"));
        targets = targets();
        framed = framed();
        if (picked < 0 || preview.state(picked).isAir()) {
            picked = ports.values().stream().filter(this::open).max(Comparator.comparingInt(this::seen)).map(Port::place).orElse(preview.main());
            chosen = false;
        }
        var spot = over(VX, VY, VW, screen.tall()) && !screen.spinning() ? spot(screen.mx, screen.my) : null;
        var solid = new ArrayList<>(targets);
        if (!holding() && !targets.isEmpty()) solid.add(box(picked)); // It has marks on its sides, and behind these there would be nothing to be seen of a faint one.
        var gift = gift();
        preview.highlight(solid);

        // The net always belongs to the picked block, as that is the one that a click there changes, whatever the pointer came by on its way.
        int[] sides = SetPreview.sides(MachinePolicy.front(preview.state(picked)));
        net.update(preview.state(picked), sides, preview.about(picked), preview.item(picked));
        Direction hot = spot == null ? null : spot.side(), wanted = null;
        for (int i = 0; i < 6; i++) {
            var side = Direction.values()[sides[i]];
            if (over(NET_X[i], NET_Y[i], CELL, CELL)) hot = wanted = side;
            net.cell(g, NET_X[i], NET_Y[i], CELL, i, use(picked, side), side == hot && (spot == null || spot.place() == picked));
            if (only(picked, side) instanceof AEKey only) {
                g.pose().pushPose();
                g.pose().translate(NET_X[i] + 2, NET_Y[i] + 2, 220);
                g.pose().scale(0.875F, 0.875F, 1);
                AEKeyRendering.drawInGui(Minecraft.getInstance(), g, 0, 0, only);
                g.pose().popPose();
            }
            if (offers(picked, side) != 0 || mark(picked, side) != 0) screen.hit(NET_X[i], NET_Y[i], CELL, CELL, () -> cycle(picked, side, 1), () -> cycle(picked, side, -1), -1, CoreScreen.NONE);
        }
        int place = spot == null ? picked : spot.place();
        var state = preview.state(place);
        preview.ease(wanted);
        model(g, place, hot, spot != null);
        var boost = boosts.getOrDefault(place, new CompoundTag());
        if (screen.data.contains("boosts")) surges(g, picked, boosts.getOrDefault(picked, new CompoundTag()));
        if (screen.data.contains("clicks")) {
            int x = screen.data.contains("boosts") ? NX + 18 : NX;
            ClickSlot.draw(screen, g, x, x + 18, SURGES, screen.data, clicks.getOrDefault(picked, new CompoundTag()), shown, 1 + picked);
        }
        if (spot != null) {
            screen.tips.add(AppliedWorkshops.name(state));
            SurgeSlot.tips(screen, boost);
            ClickSlot.tips(screen, Stream.ofNullable(clicks.get(place)));
            screen.tips.addAll(SurgeSlot.times(screen.data, place));
            if (timing() && holding()) screen.heldTips = Stream.concat(Stream.of(AppliedWorkshops.name(state)), SurgeSlot.times(screen.data, place).stream()).toList();
        }
        if (hot != null && !holding()) {
            var names = names(place, hot);
            if (gift != null && (offers(place, hot) & 1) != 0) screen.heldTips = List.of(tr(names.contains(gift.getDisplayName()) ? "set_only_not" : "set_only", gift.getDisplayName()));
            if (names.size() > 1) {
                screen.tips.add(tr("set_only_these"));
                for (var name : names) screen.tips.add(Component.literal("  ").append(name));
            }
            if (why(state, place, hot) instanceof Component why) screen.tips.add(why.copy().withStyle(ChatFormatting.GRAY));
        }
        boolean surging = clicking() || SoulBoost.isSurge(screen.getMenu().getCarried()) && screen.data.contains("boosts");
        screen.status(g, timing() ? holding() ? t("set_time") : t(screen.data.contains("timed") ? "set_never" : "loading")
                : surging ? spot == null || !holding() || clicking() ? t(holding() ? "set_surge" : "set_never") : t("set_boost", boost.getInt("surges"), SoulBoost.MAX, CoreScreen.name(AppliedWorkshops.name(state)))
                : gift != null && (hot == null || (offers(place, hot) & 1) != 0) ? t("set_only_where", gift.getDisplayName())
                : hot != null && !use(place, hot).free() ? line(state, place, hot) // Of one that is still to be set there is nothing to say but how that is done.
                : spot != null && !known(place) && ports.get(place) instanceof Port port && open(port) ? t("set_choose")
                : ports.values().stream().noneMatch(this::open) ? t("set_none", t("kind" + kind)) : kind == 3 ? t("set_power") : how(hot == null ? 3 : offers(place, hot)));
    }
    /** What the two buttons do. A side that things only come out of, or only go in, is set to that by either. */
    private static String how(int ways) { return ways == 1 ? t("set_in") : ways == 2 ? t("set_out") : t("set_pick"); }

    private boolean over(int x, int y, int w, int h) { return screen.over(x, y, w, h); }
    /** Of the room between what may be written above the model and its name below. */
    int middle() { return (screen.tall() + 1) / 2; }

    /** How many blocks have something to look at on that side: what the player has set there, or whatever he can set as long as that is nothing. */
    private int worth(Direction side) {
        boolean set = ports.values().stream().anyMatch(port -> IntStream.of(port.marks).anyMatch(mark -> mark != 0));
        return (int) ports.values().stream().filter(port -> set ? port.marks[side.ordinal()] != 0 : offers(port.place, side) != 0).count();
    }
    /** How much of that is in view. */
    private int seen(Port port) {
        return Stream.of(Direction.values()).filter(preview::faces).mapToInt(side -> mark(port.place, side) != 0 ? 9 : offers(port.place, side) != 0 ? 1 : 0).sum();
    }

    private void model(GuiGraphics g, int place, @Nullable Direction hot, boolean pointed) {
        int x = VX + VW / 2, y = VY + middle(), bottom = VY + screen.tall();
        CoreScreen.well(g, VX, VY, VW, bottom - VY);
        g.enableScissor(screen.getGuiLeft() + VX + 1, screen.getGuiTop() + VY + 1, screen.getGuiLeft() + VX + VW - 1, screen.getGuiTop() + bottom - 1);
        preview.draw(g, x, y, () -> {
            if (holding()) {
                for (var box : framed) preview.frame(g, x, y, box, SurgeSlot.SOUL);
                if (pointed) preview.frame(g, x, y, box(place), FacePreview.OUTLINE);
            } else for (boolean letters : new boolean[] {false, true}) g.drawManaged(() -> { // By turns they would take a draw call each, and there may be thousands.
                for (var side : Direction.values()) {
                    if (!preview.faces(side)) continue;
                    for (var port : ports.values()) {
                        var use = use(port.place, side);
                        var only = only(port.place, side);
                        if (!use.blank() && !(letters && (use.free() || only != null))) preview.mark(g, x, y, port.place, side, use, false, letters);
                        if (letters && only != null) preview.item(g, x, y, port.place, side, only);
                    }
                    if ((side == hot || hot == null && !pointed) && !(letters && only(place, side) != null)) preview.mark(g, x, y, place, side, use(place, side), true, letters);
                }
            });
        });
        float small = preview.scale() < 14 ? 0.5F : 1; // Or the numbers of a big set would hide all of it.
        boosts.forEach((spot, boost) -> {
            if (boost.getInt("surges") == 0 || !(preview.label(spot) instanceof float[] at)) return;
            g.pose().pushPose();
            g.pose().translate(Math.round(x + at[0]), Math.round(y + at[1]), 0);
            g.pose().scale(small, small, 1);
            SurgeSlot.badge(g, -12, -4, boost);
            g.pose().popPose();
        });
        g.disableScissor();
        int last = screen.data.getInt("last");
        String name = chosen ? AppliedWorkshops.name(preview.state(picked)).getString() : screen.called(screen.data);
        g.fill(VX + 1, bottom - 13, VX + VW - 1, bottom - 1, CoreScreen.WELL & 0xB0FFFFFF); // Up close the model lies behind it.
        screen.kinds(g, last == 0 ? name : (screen.data.getInt("page") + 1) + "/" + (last + 1) + " " + name, CoreScreen.LIGHT, VX, bottom, VW);
        boolean asks = CoreScreen.asks(screen.data);
        if (!asks && !ready) return;
        g.fill(VX + 1, VY + 1, VX + VW - 1, VY + 13, asks ? 0xd0402a12 : 0xd0173524);
        screen.center(g, asks ? CoreScreen.ask(screen.data).getString() : t("set_ready"), VX + 2, VY + 3, VW - 4, asks ? 0xffffc66b : 0xffa6ecc0);
    }

    private void surges(GuiGraphics g, int place, CompoundTag boost) {
        SurgeSlot.draw(screen, g, NX, SURGES, boost, shown, 1 + place);
        if (boost.getInt("surges") == 0) return;
        if (!screen.data.contains("clicks")) screen.text(g, SurgeSlot.speed(boost) + "×", NX + 22, SURGES + 5, 34, CoreScreen.TEXT);
        else if (screen.down() > 0) screen.text(g, SurgeSlot.speed(boost) + "×", NX + 1, SURGES + 20, 34, CoreScreen.TEXT); // In the smallest window that is where the line below begins.
    }

    /** The name comes last: if there is no room for all of it, that is what gets cut. */
    private String line(BlockState state, int place, Direction side) {
        String name = AppliedWorkshops.name(state).getString(), what = t("kind" + kind);
        int mark = mark(place, side);
        if (offers(place, side) == 0 && mark == 0) return t("set_no_port", what, name);
        var names = names(place, side);
        String how = mark == FacePreview.CLOSED ? t("face_never") : mark == 0 ? t("set_auto") : t("face_mode" + mark);
        if (names.size() == 1) how = t("set_state", how, t("set_only", names.getFirst()));
        else if (names.size() > 1) how = t("set_state", how, t("set_only_many", names.size()));
        return t("set_state", what + " " + how, name);
    }

    /** Why a side does not do what somebody may expect of it. */
    private @Nullable Component why(BlockState state, int place, Direction side) {
        var port = ports.get(place);
        boolean works = kind == 0 ? port != null || boosts.containsKey(place) : port != null && open(port);
        if (!works || offers(place, side) != 0 || state.is(Opening.CLOSED) || AreaRules.carries(state)) return null;
        if (Opening.blocked(state, preview.beside(place, side))) return tr("set_blocked");
        return AreaRules.stores(state) ? null : tr("set_shut"); // Chests have nothing like that in their own screen.
    }

    private int offers(int place, Direction side) {
        var port = ports.get(place);
        return port == null ? 0 : ways(port.offers[side.ordinal()]);
    }
    int mark(int place, Direction side) {
        var port = ports.get(place);
        return port == null ? 0 : port.marks[side.ordinal()] >> kind * 3 & 7;
    }
    private FacePreview.Use use(int place, Direction side) {
        var port = ports.get(place);
        if (port == null) return new FacePreview.Use(0, 0, 0);
        int mark = mark(place, side), passes = ways(port.passes[side.ordinal()]);
        if (mark == 0) return kind == 3 ? new FacePreview.Use(0, passes, 0) : new FacePreview.Use(0, 0, 0, offers(place, side) != 0);
        return mark == FacePreview.CLOSED ? new FacePreview.Use(mark, 0, 0) : new FacePreview.Use(mark & passes, 0, mark & ~passes);
    }

    /** What a side is there for alone, if anything is named there. If there are several, one after the other. */
    private @Nullable AEKey only(int place, Direction side) {
        var keys = keys(place, side);
        return keys.isEmpty() ? null : keys.get((int) (Util.getMillis() / 1000 % keys.size()));
    }
    private List<Component> names(int place, Direction side) { return keys(place, side).stream().map(AEKey::getDisplayName).toList(); }
    private List<AEKey> keys(int place, Direction side) {
        var port = ports.get(place);
        if (port == null || port.only.isEmpty() || kind == 3) return List.of();
        return port.only.stream().filter(one -> one.side == side.ordinal() && of(one.key, kind)).map(Only::key).toList();
    }
    private static boolean of(AEKey key, int kind) { return Routing.inputBit(key.getType()) == 1 << kind * 2; }

    /** What the thing in the hand would be on this page: itself, or what is in there. */
    private @Nullable AEKey gift() {
        var held = screen.getMenu().getCarried();
        if (held.isEmpty() || kind == 3 || SoulBoost.isSurge(held) || ClickBoost.isClicker(held) || TimeBoost.is(held)) return null;
        var key = kind == 0 ? AEItemKey.of(held) : GhostSlots.inside(held);
        return key != null && of(key, kind) ? key : null;
    }

    /** The other blocks of this kind, and which of their sides is the same as this one of that block. */
    private Map<Port, Direction> alike(int place, Direction side) {
        var state = preview.state(place);
        int way = IntStream.of(SetPreview.sides(MachinePolicy.front(state))).boxed().toList().indexOf(side.ordinal());
        var alike = new LinkedHashMap<Port, Direction>();
        for (var port : ports.values()) {
            var other = preview.state(port.place);
            if (port.place != place && other.is(state.getBlock())) alike.put(port, Direction.values()[SetPreview.sides(MachinePolicy.front(other))[way]]);
        }
        return alike;
    }

    /** Out, both, in, nothing: only what this side has a port for. Power is either kept away or not. */
    private void cycle(int place, Direction side, int step) {
        int offers = offers(place, side), now = mark(place, side), next = now;
        pick(place);
        ready = false;
        if (gift() instanceof AEKey gift) {
            if ((offers & 1) != 0) name(place, side, gift);
            return;
        }
        var alike = CoreScreen.hasShiftDown() ? alike(place, side) : Map.<Port, Direction>of();
        // All of them become as this one is, or go on together if they are the same already.
        boolean follow = now != 0 && alike.entrySet().stream().anyMatch(other -> offers(other.getKey().place, other.getValue()) != 0 && mark(other.getKey().place, other.getValue()) != now);
        if (kind == 3) next = follow || now == 0 && offers != 0 ? FacePreview.CLOSED : 0;
        else if (!follow) {
            int at = IntStream.of(ROUND).boxed().toList().indexOf(now);
            do next = ROUND[at = Math.floorMod(at + step, ROUND.length)]; while ((next & ~offers) != 0);
        }
        if (next == now && !follow) return;
        // Show it at once, so that quick clicks keep going round. The answer to the last of them replaces all of this.
        show(ports.get(place), side, kind, next);
        for (var other : alike.entrySet()) if ((next & 3 & ~offers(other.getKey().place, other.getValue())) == 0) show(other.getKey(), other.getValue(), kind, next);
        screen.command("mark", place << 3 | side.ordinal(), kind * 8 + next + (CoreScreen.hasShiftDown() ? Marks.ALIKE : 0), shown.toString());
    }
    /** As {@link Marks#set} does it. */
    private static void show(Port port, Direction side, int kind, int mark) {
        int at = side.ordinal();
        port.marks[at] = port.marks[at] & ~(7 << kind * 3) | mark << kind * 3;
        port.passes[at] = port.passes[at] & ~mask(kind) | (mark == FacePreview.CLOSED ? 0 : kind == 3 ? 64 & port.offers[at] : mark << kind * 2);
        if ((mark & 1) == 0) port.only.removeIf(one -> one.side == at && of(one.key, kind));
    }
    private void name(int place, Direction side, AEKey key) {
        asked = true;
        ready = false;
        var port = ports.get(place);
        var one = new Only(side.ordinal(), key);
        if (!port.only.remove(one)) { // If it is there already, that wipes it off.
            int kind = Marks.kind(key);
            show(port, side, kind, port.marks[one.side] >> kind * 3 & 3 | 1);
            port.only.add(one);
        }
        screen.command("only", place << 3 | side.ordinal(), 0, shown.toString(), key);
    }

    /** Where something can be dropped that was dragged here from a recipe viewer, and what comes of it: the sides that take such goods, whichever are on show. */
    Map<Rect2i, Consumer<AEKey>> drops(AEKey key) {
        var drops = new LinkedHashMap<Rect2i, Consumer<AEKey>>();
        var port = ports.get(picked);
        int[] sides = port == null ? new int[0] : SetPreview.sides(MachinePolicy.front(preview.state(picked)));
        for (int i = 0; i < sides.length; i++) {
            var side = Direction.values()[sides[i]];
            if ((port.offers[side.ordinal()] & Routing.inputBit(key.getType())) == 0) continue;
            drops.put(new Rect2i(screen.getGuiLeft() + NET_X[i], screen.getGuiTop() + NET_Y[i], CELL, CELL), dropped -> { if (!screen.getMenu().leaving()) name(port.place, side, dropped); });
        }
        return drops;
    }
    void reset(int kind) {
        ready = false;
        for (var port : ports.values()) for (var side : Direction.values()) show(port, side, kind, 0);
        screen.command("marks", 0, kind, shown.toString());
    }
    void leave() { ready = asked = false; }

    /** A click on the model that did not turn it. */
    void click(double x, double y, int button) {
        var spot = spot(x, y);
        if (spot == null) return;
        boolean known = !fed && known(spot.place());
        pick(spot.place());
        if (holding()) {
            fed = true; // Whoever has put in the last one and clicks once more does not mean its sides.
            screen.command(timing() ? "time" : clicking() ? "clicker" : "surge", 1 + spot.place(), button, shown.toString());
        } else if (!timing() && (known || gift() != null || CoreScreen.hasShiftDown())) cycle(spot.place(), spot.side(), button == 0 ? 1 : -1);
        screen.click();
    }
    /** Whether a click changes its sides, or only picks it. He may just want to look at a chest, and not to have all of it in the network. With only one block there is nothing to pick. */
    private boolean known(int place) { return picked == place && (chosen || ports.values().stream().filter(this::open).count() == 1); }
    private void pick(int place) {
        picked = place;
        chosen = asked = true;
        fed = false;
    }
    boolean inView(double x, double y) { return x >= VX && y >= VY && x < VX + VW && y < VY + screen.tall(); }
    void drag(int button, float dx, float dy) {
        if (button == 0) preview.spin(dx, dy);
        else preview.shift(dx, dy);
    }
    void zoom(double steps, double x, double y) { preview.zoom((float) steps, (float) (x - VX - VW / 2.0), (float) (y - VY - middle())); }

    void close() { preview.close(); }
}
