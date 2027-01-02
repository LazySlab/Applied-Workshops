package dev.appliedworkshops;

import appeng.api.config.FuzzyMode;
import appeng.api.config.SchedulingMode;
import appeng.api.ids.AEComponents;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ItemLike;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jetbrains.annotations.Nullable;

public final class Workshop {
    public final UUID id;
    /** Empty until the player names it; see {@link #label()}. */
    public String name;
    /** All rows: first those of AE2's providers and then those of Advanced AE's, which is how many of them. */
    public int providers, advanced;
    public ItemStack bus = ItemStack.EMPTY;
    static final int CRAFTING = 0, FUZZY = 1;
    static final List<ItemLike> CARDS = List.of(AEItems.CRAFTING_CARD, AEItems.FUZZY_CARD);
    /** What is in the bus, so it only counts for this workshop and leaves together with it. */
    public final List<ItemStack> cards = NonNullList.withSize(2, ItemStack.EMPTY);
    public final List<ItemStack> patterns = new ArrayList<>();
    public final List<Machine> machines = new ArrayList<>();
    public boolean blocking;
    public int cursor;
    // Relative front, back, left, right, top, bottom. Keep default fuel/tool slots out of extraction.
    // Workshop input from the top, Mek item output on the right, furnace output below.
    private static final int[] DEFAULT_FACES = {64, 64, 64, 64 | 2, 64 | 1 | 4 | 16, 64 | 2 | 8 | 32};
    public final int[] faces = DEFAULT_FACES.clone();
    public final List<Supply> supplies = new ArrayList<>();
    /** Which of them comes next, as on AE2's own export bus. */
    SchedulingMode schedule = SchedulingMode.DEFAULT;
    /** Once there is enough of all of these, everything in here stands still. */
    public final List<Limit> limits = new ArrayList<>();
    /** Whether there is, as of the last second. */
    transient boolean enough;
    /** Whether anybody has looked for that since it is online. */
    transient boolean counted;
    /** What this workshop's patterns send in and expect back; rebuilt with the published patterns. */
    transient Set<AEKey> fed = Set.of(), made = Set.of();
    /** As little of each ingredient as a pattern can possibly do with, see {@link WorkshopNetwork}. */
    transient List<Map<AEKey, Long>> batches = List.of();
    /** The sides that patterns name for what they send in, see {@link Advanced#sides}. */
    transient Map<AEKey, Set<Direction>> aims = Map.of();
    boolean aimsAt(Direction side) { return !aims.isEmpty() && aims.values().stream().anyMatch(sides -> sides.contains(side)); }
    final transient Turns turns = new Turns();
    final transient Feed.Goods goods = new Feed.Goods();
    public transient int onlineRows;
    /** Until when we believe that no machine has room for what was ordered last. */
    transient long crowded;
    public transient boolean busOnline, online;
    /** On the way back to the network. */
    public final List<GenericStack> remainders = new ArrayList<>();
    /** Where the installations stand that were put down from here. Their patterns are still here, so this is where they belong. */
    final List<GlobalPos> sent = new ArrayList<>();

    public Workshop(String name) { this(UUID.randomUUID(), name); }
    Workshop(UUID id, String name) {
        this.id = id;
        this.name = name;
        for (int i = 0; i < 9; i++) {
            supplies.add(new Supply());
            limits.add(new Limit());
        }
    }
    /** Without a single pattern machines take no orders: they run by themselves for as long as they are fed. */
    public boolean automatic() {
        if (machines.isEmpty() || taught < patterns.size() && !patterns.get(taught).isEmpty()) return false;
        for (taught = 0; taught < patterns.size(); taught++) if (!patterns.get(taught).isEmpty()) return false;
        return true;
    }
    /** Where we have last found one. */
    private transient int taught;
    boolean limiting() { return limits.stream().anyMatch(limit -> limit.key != null && limit.amount > 0); }
    void count(IStorageService network) {
        enough = limiting() && limits.stream().allMatch(limit -> limit.key == null || network.getCachedInventory().get(limit.key) >= limit.amount);
    }
    /** Neither fed, powered nor emptied. With a provider the page has no room for those numbers, and what nobody sees must not stop anything. */
    boolean rests() { return enough && providers == 0; }
    /** Nothing in here that would be lost along with it. A machine in {@link MachineRecovery} has to be asked for separately. */
    boolean isBlank() {
        return machines.isEmpty() && providers == 0 && bus.isEmpty() && patterns.isEmpty() && remainders.isEmpty();
    }
    /** Nor anything else but what can be handed back: patterns, providers and the bus. */
    boolean isRemovable() { return machines.isEmpty() && remainders.isEmpty(); }
    /** All that waits for room in one of the machines. */
    List<GenericStack> pending() { return machines.stream().flatMap(machine -> machine.queued().stream()).toList(); }
    /** The first machine stored, until only others are left, or nothing at all. An item, so each client reads its own language. */
    Item namesake = Items.AIR;
    void adoptName() {
        if (isBlank()) namesake = Items.AIR;
        else if (name.isEmpty() && !machines.isEmpty() && machines.stream().noneMatch(machine -> machine.icon.is(namesake))) {
            namesake = machines.getFirst().icon.getItem();
        }
    }
    void giveBack(AEKey key, long amount) {
        for (var it = remainders.listIterator(); it.hasNext();) {
            var stack = it.next();
            if (!stack.what().equals(key)) continue;
            it.set(new GenericStack(key, stack.amount() + amount));
            return;
        }
        remainders.add(new GenericStack(key, amount));
    }
    /** As much of it as is still here. */
    void takeBack(AEKey key, long amount) {
        for (var it = remainders.listIterator(); it.hasNext() && amount > 0;) {
            var stack = it.next();
            if (!stack.what().equals(key)) continue;
            if (stack.amount() > amount) it.set(new GenericStack(key, stack.amount() - amount));
            else it.remove();
            amount -= stack.amount();
        }
    }
    /** Whatever was on its way to a machine that leaves goes back to the network. */
    void remove(Machine machine) {
        machines.remove(machine);
        adoptName();
        remainders.addAll(machine.queued());
        machine.dismiss();
    }
    /**
     * A machine of the same room changes hands, and stays where it is. To a workshop that nobody has set up yet it brings the sides it worked with, and always all that is still in line for it:
     * without that it could be left with half a batch, which would be in the way for good.
     */
    void adopt(Workshop from, Machine machine) {
        if (machines.isEmpty() && Arrays.equals(faces, DEFAULT_FACES)) System.arraycopy(from.faces, 0, faces, 0, faces.length);
        from.machines.remove(machine);
        from.adoptName();
        machine.reconsider();
        machines.add(machine);
        adoptName();
    }
    /** The sides of an installation have been set. What we know about who takes the orders is out of date. */
    void marked(Machine set) {
        set.marked();
        turns.only(Set.of());
        goods.changed();
    }
    /** The list, a side or a machine is not what it was. */
    void reconsider() {
        goods.changed();
        machines.forEach(Machine::reconsider);
    }
    /** An empty name goes back to the machine the workshop holds now, or waits for the next one. */
    void rename(String text) {
        name = text;
        namesake = Items.AIR;
        adoptName();
    }
    /** The player's name, else the first machine it received, so most workshops never need naming. */
    public Component label() {
        if (!name.isEmpty()) return Component.literal(name);
        if (namesake != Items.AIR) return new ItemStack(namesake).getHoverName();
        return Component.translatable("gui.appliedworkshops.unnamed");
    }
    /** Resource kinds 0 items, 1 fluids, 2 chemicals (bit pairs in, out) and 3 power (in only). */
    static int faceMask(int kind) { return kind == 3 ? 64 : 3 << kind * 2; }
    void setFace(int side, int kind, int mode) {
        faces[side] = faces[side] & ~faceMask(kind) | mode << kind * 2;
        reconsider();
    }
    void resetFaces(int kind) {
        reset(faces, kind);
        reconsider();
    }
    static void reset(int[] faces, int kind) {
        int mask = faceMask(kind);
        for (int i = 0; i < faces.length; i++) faces[i] = faces[i] & ~mask | DEFAULT_FACES[i] & mask;
    }
    /**
     * What passes on this side although nobody set it: a machine may have none of the sides open that are set for something, and
     * uses the others then. That goes for a second ingredient with a slot of its own as well. Products leave where we send nothing
     * in, if there is such a side.
     */
    static int spare(int[] faces, int[] open, int side) {
        int wanted = 0, found = 0, apart = 0;
        for (int i = 0; i < faces.length; i++) {
            int set = faces[i] | (faces[i] & 1) * Opening.EXTRA;
            wanted |= set;
            found |= set & open[i];
            apart |= open[i] & ~out(faces[i]);
        }
        int spare = open[side] & wanted & ~found & ~(out(faces[side]) & apart);
        return (spare | spare / Opening.EXTRA) & 127 & ~faces[side];
    }
    /** The way out of all that goes in there. */
    private static int out(int face) { return (face & 21) << 1; }
    /** What the bus has none of any more is made to order, unless the player has said otherwise for that one. */
    boolean crafts() { return !cards.get(CRAFTING).isEmpty(); }
    /** The bus brings whatever is the same item, however worn, enchanted or filled. */
    boolean fuzzy() { return !cards.get(FUZZY).isEmpty(); }
    /** Whether that may be what it stands for. */
    boolean brings(Supply rule, AEKey key) { return key.equals(rule.key) || fuzzy() && rule.key instanceof AEItemKey && rule.key.fuzzyEquals(key, FuzzyMode.IGNORE_ALL); }
    /** Which of the two that is, or -1. */
    static int card(ItemStack stack) { return CARDS.stream().map(ItemLike::asItem).toList().indexOf(stack.getItem()); }
    /** The bus with all that is in it, for whoever takes it out. */
    List<ItemStack> fittings() { return Stream.concat(Stream.of(bus), cards.stream()).filter(part -> !part.isEmpty()).toList(); }
    /** Something only ever sent in, which a machine we know nothing about must not hand back as a product. A sword that has been repaired is still the same item. */
    boolean ingredient(AEKey key) {
        if (made.contains(key)) return false;
        if (fed.contains(key)) return true;
        if (!bus.isEmpty()) for (Supply rule : supplies) if (key.equals(rule.key) || brings(rule, key) && machines.stream().anyMatch(machine -> machine.queues().stream().anyMatch(part -> part.known.holds(key)))) return true;
        return false;
    }
    int rows(boolean advanced) { return advanced ? this.advanced : providers - this.advanced; }
    /** Where the rows of that kind end, and so where the next one goes. */
    private int end(boolean advanced) { return 9 * (advanced ? providers : rows(false)); }
    /** Whether a slot belongs to one of Advanced AE's. */
    boolean advanced(int slot) { return slot / 9 >= rows(false); }
    /** The patterns in the rows behind it stay in their own ones, so they move down along with those. Returns its number. */
    int add(boolean advanced) {
        int at = end(advanced);
        patterns.addAll(at, Collections.nCopies(9, ItemStack.EMPTY));
        providers++;
        if (advanced) this.advanced++;
        return at / 9;
    }
    /** What is in the last row of that kind, which is the one that goes first. */
    List<ItemStack> last(boolean advanced) { return patterns.subList(end(advanced) - 9, end(advanced)); }
    void drop(boolean advanced) {
        var row = last(advanced);
        if (row.stream().anyMatch(stack -> !stack.isEmpty())) throw new IllegalStateException("Cannot remove populated rows");
        row.clear();
        providers--;
        if (advanced) this.advanced--;
    }
    /** AE2's own sign for something whose mod is gone. It keeps the place of a pattern, along with all that was saved of it, and nobody can take it. */
    static ItemStack lost(CompoundTag saved) {
        var sign = AEItems.MISSING_CONTENT.stack();
        sign.set(AEComponents.MISSING_CONTENT_ITEMSTACK_DATA, CustomData.of(saved));
        return sign;
    }
    static @Nullable CompoundTag lost(ItemStack pattern) {
        var saved = AEItems.MISSING_CONTENT.is(pattern) ? pattern.get(AEComponents.MISSING_CONTENT_ITEMSTACK_DATA) : null;
        return saved == null ? null : saved.copyTag();
    }
    public void resize(int count) {
        int slots = Math.multiplyExact(count, 9);
        if (slots < 0) throw new IllegalArgumentException("Negative row count");
        if (slots < patterns.size()) {
            var tail = patterns.subList(slots, patterns.size());
            if (tail.stream().anyMatch(s -> !s.isEmpty())) throw new IllegalStateException("Cannot remove populated rows");
            tail.clear();
        }
        while (patterns.size() < slots) patterns.add(ItemStack.EMPTY);
        providers = count;
        advanced = Math.min(advanced, count);
    }
}
