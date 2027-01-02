package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEParts;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jetbrains.annotations.Nullable;

/**
 * The player inventory and the core's card slots are real slots. Every other interaction is a server request.
 * Tab.DIRECTORY means "no workshop exists yet"; Tab.SEARCH is only a scan batch and never becomes the view.
 */
public final class CoreMenu extends AbstractContainerMenu {
    static final UUID NONE = new UUID(0, 0);
    /** What takes machines from one place to another, and may have to wait for either. */
    private static final Set<String> MOVES = Set.of("upload", "withdraw", "area", "put_back");
    /** Once these are done there is something else in that place, or nothing. The other half of a double-click is not meant for that. */
    static final Set<String> ONCE = Set.of("upload", "withdraw", "area", "put_back", "relocate", "delete", "adopt", "bus", "abandon");
    /** The screen shows at once what comes of these. That goes for anything that is named in a slot or on a side as well, and for a machine that goes into the bag. */
    private static final Set<String> AHEAD = Set.of("face", "faces", "mark", "marks", "adopt");
    /** These lead to another workshop, and only the server can tell to which one. Until it has, that goes by {@link #NONE}. */
    private static final Set<String> AWAY = Set.of("create", "delete", "recover");
    /** Main panel width; the core's own card hangs in a separate strip to its right, like AE2 upgrade slots. Those of a bus are right next to it. */
    static final int PANEL = 278, INV_X = 91, INV_Y = 155, CARD_X = PANEL + 7, CARD_Y = 5, BUS_Y = 34, PLAYER_SLOTS = 36, BUS_SLOTS = PLAYER_SLOTS + 2;
    /** PATTERNS is the production page: the workshop's machines above, its patterns below. */
    private static final ResourceLocation INDUCTION = ResourceLocation.fromNamespaceAndPath("appflux", "induction_card");
    enum Tab { DIRECTORY, SEARCH, UPGRADES, RECOVERY, PATTERNS, FACES, SUPPLIES }

    private final CoreBlockEntity core;
    private final Player viewer;
    UUID session;
    /** On the client, where the last click on the list or the tabs leads to. */
    Tab tab = Tab.DIRECTORY;
    UUID workshop = NONE;
    /** Opened for what was marked, and gone again with this menu if nothing was put into it. Then he is back at the one before. */
    private @Nullable Workshop spare;
    private UUID before = NONE;
    /** The installation that the client has a picture of, which blocks were in there, and when we have looked at them last. */
    private @Nullable UUID pictured;
    private Block[] picturedBlocks = {};
    private int picturedAt;
    /** On the client, what the server has sent of it. */
    @Nullable CompoundTag model;
    private int page, machineRow;
    /** The installation on show. The number of its page changes when somebody else puts another one in or takes one out, but until he turns to another page he stays with it. */
    private @Nullable UUID onShow;
    /** The machine that was picked, or that the last click was about. On the client, the one from before this was left to order something. */
    UUID subject = NONE;
    /** So many more rows than in the smallest window does the screen show. Until it has told, there may be any number of them. */
    private int extra = Rows.MOST;
    /** On the client, how many it would take to show everything that was there when the player opened this. */
    int wanted;
    private int lastRefresh = -20;
    /** For the first half minute what is marked gets woken up. Not for as long as somebody leaves this open. */
    private int rousing = 60;
    private int requestTick, requests;
    /**
     * How many requests the client has sent, or the server has heard of. None gets lost on the way, so both mean the same one by the same number. And
     * how many there were when the server sent the last page, or the one that is on the screen. Scans are not counted, they go on all the time.
     */
    private int count, answered;
    /** On the client, the last request that is on the screen before it is answered, the last one for another page, and the last one for {@link #ONCE}. */
    private int ahead, leading, moving;
    private @Nullable Request move;
    /** The product somebody is just choosing a limit for. */
    private @Nullable AEKey asked;
    private long patternRevision;
    private java.util.List<ItemStack> shownPatterns = java.util.List.of();
    /** For each of them the revision that showed it first. A quick player clicks the next one before the answer to the last click is back. */
    private long[] shownSince = {};
    CompoundTag view = new CompoundTag();
    /** Latest search batch. It is delivered next to the view so a scan never disturbs what is on screen. */
    CompoundTag scan = new CompoundTag();
    @Nullable Component error;
    int errorUntil;

    /** What was on the screen. */
    record Place(Tab tab, UUID workshop, int page, @Nullable UUID onShow, int machineRow, int extra, UUID machine) {}

    public CoreMenu(int id, Inventory inventory, RegistryFriendlyByteBuf data) {
        this(id, inventory, null, null);
        data.readBlockPos(); // The client never resolves the server's binding from a world position.
        wanted = data.readVarInt();
        subject = data.readUUID();
    }

    CoreMenu(int id, Inventory inventory, @Nullable CoreBlockEntity core, @Nullable Place place) {
        super(AppliedWorkshops.CORE_MENU.get(), id);
        this.core = core;
        viewer = inventory.player;
        session = core == null ? NONE : UUID.randomUUID();
        if (core != null && core.room() instanceof Room room) {
            tab = room.visit(viewer).tab;
            workshop = room.visit(viewer).workshop;
            if (place != null && room.workshops.stream().anyMatch(w -> w.id.equals(place.workshop))) {
                workshop = place.workshop;
                page = place.page;
                onShow = place.onShow;
                machineRow = place.machineRow;
                extra = place.extra; // Or nothing would be left to scroll before the screen has told.
            } else if (AreaTool.marked(viewer) instanceof AreaTool.Frame marked) makeRoom(room, marked);
            if (place != null) tab = place.tab; // Whether or not that workshop is still there: an empty one goes as soon as he leaves.
        }
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 9; col++) {
                int index = row == 3 ? col : 9 + row * 9 + col;
                addSlot(new Slot(inventory, index, INV_X + col * 18, INV_Y + row * 18 + (row == 3 ? 4 : 0)));
            }
        }
        var bus = new Cards(() -> group() instanceof Workshop group && !group.bus.isEmpty() ? group.cards : null, this::supplies);
        for (int i = 0; i < Workshop.CARDS.size(); i++) addSlot(new CardSlot(bus, i, INV_X + 18 * (i + 1), BUS_Y, Workshop.CARDS.get(i).asItem()));
        Item induction = ownCard().getItem();
        if (induction != Items.AIR) addSlot(new CardSlot(new Cards(() -> this.core.room() instanceof Room room ? room.upgrades : null, () -> true), Room.INDUCTION, CARD_X, CARD_Y, induction));
    }

    /**
     * Whoever comes with something marked wants to store it: where it was before, next to others of its kind if that is where he looked last,
     * and on its own if not. What another one has left behind is not for it: by that bus it would be filled with what the other one was fed with.
     */
    private void makeRoom(Room room, AreaTool.Frame marked) {
        tab = Tab.PATTERNS;
        Workshop shown = room.workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().orElse(room.workshops.isEmpty() ? null : room.workshops.getFirst());
        if (shown == null) return;
        boolean like = marked.joins(shown, viewer.getServer());
        if (shown.machines.isEmpty() && !shown.isBlank() && (like || shown.namesake == Items.AIR && shown.sent.isEmpty())) return; // Everything is ready for it.
        Workshop left = room.workshops.stream().filter(w -> w.sent.stream().anyMatch(marked.selection()::covers)
                && (w.machines.isEmpty() || marked.joins(w, viewer.getServer()))).findFirst().orElse(null);
        if (left != null) {
            workshop = left.id;
            return;
        }
        if (like || shown.isBlank()) return;
        Workshop free = room.workshops.stream().filter(w -> untouched(w) && !room.visited(w, viewer)).findFirst().orElse(null);
        if (free == null) {
            if (CoreActions.execute((ServerPlayer) viewer, core, "create", NONE, 0, 0, "") != null) return;
            free = spare = room.workshops.getLast();
            before = shown.id;
        }
        workshop = free.id;
    }
    private static boolean untouched(Workshop w) { return w.isBlank() && w.name.isEmpty(); }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (!(player instanceof ServerPlayer user)) return;
        RoomStore.get(user.serverLevel()).users.add(user.getUUID()); // At the end of this tick he is somewhere else, and what he has just taken is in his bag.
        leave(user, true);
        if (Errand.pending(user) == null) tidy(); // Something may still be on its way into it.
    }
    /** The page of the installation that he was setting is no longer on the screen, so that is all he has to say about it for now. */
    private void leave(ServerPlayer player, boolean closed) {
        if (core.room() == null || !(core.room().visit(player).marked instanceof Machine set) || !closed && tab == Tab.FACES
                && group() instanceof Workshop w && w.machines.contains(set) && page == CoreSnapshot.page(w, set.id.toString())) return;
        Shape.leave(core.room(), player);
        core.changed();
    }
    Place place() { return new Place(tab, workshop, page, onShow, machineRow, extra, subject); }
    private void tidy() {
        Room room = core == null ? null : core.room();
        if (spare == null || room == null || !untouched(spare) || room.visited(spare, viewer)
                || !(core.getLevel() instanceof ServerLevel level) || MachineMover.hasRecovery(level, room, spare) || !room.workshops.remove(spare)) return;
        var visit = room.visit(viewer);
        if (visit.workshop.equals(spare.id)) visit.workshop = before;
        core.changed();
    }

    /** On the server the cards of the room, or of the bus in the workshop that is on show; a mirror filled by vanilla slot sync on the client. */
    private final class Cards implements Container {
        private final List<ItemStack> mirror = NonNullList.withSize(Room.CARDS, ItemStack.EMPTY);
        private final Supplier<List<ItemStack>> place;
        /** Whether the slots are on the screen. Nobody reaches them from any other page. */
        private final BooleanSupplier shown;

        Cards(Supplier<List<ItemStack>> place, BooleanSupplier shown) {
            this.place = place;
            this.shown = shown;
        }
        private @Nullable List<ItemStack> items() { return core == null ? mirror : place.get(); }
        boolean bound() { return shown.getAsBoolean() && items() != null; }
        @Override public int getContainerSize() { return Room.CARDS; }
        @Override public boolean isEmpty() { return false; }
        @Override public ItemStack getItem(int slot) {
            var items = items();
            return items == null ? ItemStack.EMPTY : items.get(slot);
        }
        @Override public ItemStack removeItem(int slot, int amount) {
            var items = items();
            if (items == null) return ItemStack.EMPTY;
            ItemStack taken = ContainerHelper.removeItem(items, slot, amount);
            if (!taken.isEmpty()) setChanged();
            return taken;
        }
        @Override public ItemStack removeItemNoUpdate(int slot) {
            var items = items();
            return items == null ? ItemStack.EMPTY : ContainerHelper.takeItem(items, slot);
        }
        @Override public void setItem(int slot, ItemStack stack) {
            var items = items();
            // Unreachable while stillValid holds, but a card must never vanish into an unbound room.
            if (items == null) viewer.getInventory().placeItemBackInInventory(stack);
            else {
                items.set(slot, stack);
                setChanged();
            }
        }
        @Override public void setChanged() { if (core != null) core.changed(); }
        @Override public boolean stillValid(Player player) { return true; }
        @Override public void clearContent() {}
    }

    /** One real card, taken and returned as the very same stack. */
    private static final class CardSlot extends Slot {
        private final Cards cards;
        private final Item card;
        CardSlot(Cards cards, int index, int x, int y, Item card) {
            super(cards, index, x, y);
            this.cards = cards;
            this.card = card;
        }
        Item card() { return card; }
        @Override public boolean isActive() { return cards.bound(); }
        @Override public boolean mayPlace(ItemStack stack) { return stack.is(card) && cards.bound(); }
        @Override public boolean mayPickup(Player player) { return cards.bound(); }
        @Override public int getMaxStackSize() { return 1; }
        @Override public int getMaxStackSize(ItemStack stack) { return 1; }
    }

    /** One that the core itself has a slot for. */
    static boolean isCard(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(INDUCTION); }
    /** Nothing if Applied Flux is not there. */
    static ItemStack ownCard() { return new ItemStack(BuiltInRegistries.ITEM.get(INDUCTION)); }
    /** The item a card slot accepts, for the empty-slot hint. */
    static Item cardOf(Slot slot) { return slot instanceof CardSlot card ? card.card() : Items.AIR; }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        if (index < PLAYER_SLOTS && part(stack) != null) {
            // The client only waits: the server decides, then syncs the slot and the new row.
            if (player instanceof ServerPlayer p && stillValid(p)) install(p, slot);
            return ItemStack.EMPTY; // Nothing more to do for this click, whatever is left of the stack.
        }
        // Shift-click installs one card and leaves the rest of the stack where it was.
        boolean installed = index < PLAYER_SLOTS && moveItemStackTo(stack, PLAYER_SLOTS, slots.size(), false);
        if (!installed && !(index >= PLAYER_SLOTS ? moveItemStackTo(stack, 0, PLAYER_SLOTS, false)
                : index < 27 ? moveItemStackTo(stack, 27, 36, false)
                : moveItemStackTo(stack, 0, 27, false))) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return installed ? ItemStack.EMPTY : before;
    }

    /** What a shift-click would do with it. */
    @Nullable CoreActions.Part part(ItemStack stack) {
        if (core == null) {
            String first = view.getCompound("selected").getCompound("icon").getString("id");
            return CoreActions.Part.of(stack, view.isEmpty() ? tab : Tab.valueOf(view.getString("tab")), supplies() && !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(first));
        }
        // Once there are slots for that. But one more of the machines in there is hardly anything to supply them with.
        return CoreActions.Part.of(stack, tab, supplies() && group() instanceof Workshop group && (group.machines.isEmpty() || !stack.is(group.machines.getFirst().icon.getItem())));
    }

    /** Whether the page shows a bus, with all that belongs to it. */
    private boolean supplies() {
        return core == null ? view.getString("tab").equals(Tab.SUPPLIES.name()) && view.getBoolean("bus")
                : tab == Tab.SUPPLIES && group() instanceof Workshop group && !group.bus.isEmpty();
    }

    private @Nullable Workshop group() {
        return core.room() instanceof Room room ? room.workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().orElse(null) : null;
    }

    private void install(ServerPlayer player, Slot slot) {
        ItemStack stack = slot.getItem();
        var part = part(stack);
        if (part == CoreActions.Part.BAYS) {
            refresh(player, CoreActions.expand(player, core, slot.getContainerSlot()), true);
            return;
        }
        var group = group();
        if (group == null) return;
        var level = Machine.level(player.serverLevel());
        int open = tab == Tab.FACES ? page : -1, aim = part == CoreActions.Part.SURGE ? SoulBoost.aim(level, group, open)
                : part == CoreActions.Part.CLICKER || part == CoreActions.Part.WAND ? ClickBoost.aim(level, group, open, stack) : -1;
        if (aim >= 0) {
            tab = Tab.FACES;
            page = aim;
            refresh(player, SoulBoost.AIM, true);
            return;
        }
        if (part == CoreActions.Part.WAND && group.machines.stream().noneMatch(m -> m.area == null && ClickBoost.takes(m))) { // No reason to turn to another page.
            refresh(player, ClickBoost.first(), true);
            return;
        }
        var shows = part == CoreActions.Part.BUS || part == CoreActions.Part.CARD ? Tab.SUPPLIES : Tab.PATTERNS;
        if (tab != shows) page = machineRow = 0;
        tab = shows;
        var refused = new Component[1];
        int before = group.machines.size();
        switch (part) {
            case PROVIDER, PATTERN -> {
                int row = CoreActions.install(core, group, stack, message -> refused[0] = message);
                if (row >= 0) page = Math.clamp(page, Math.max(0, row - Rows.of(extra, group).patterns() + 1), row); // Bring the filled row into view.
            }
            case SURGE -> {
                refused[0] = SoulBoost.share(level, group, stack);
                core.dirty();
            }
            case CLICKER, WAND -> {
                refused[0] = ClickBoost.share(level, group, stack);
                core.dirty();
            }
            case UPGRADE -> refused[0] = MachineCopy.improve(player, group.machines, stack, stack.getCount());
            case BUS -> {
                if (!group.bus.isEmpty()) refused[0] = AppliedWorkshops.message("one_bus");
                else {
                    group.bus = stack.split(1);
                    core.changed();
                }
            }
            case CARD -> {
                int kind = Workshop.card(stack);
                if (group.bus.isEmpty()) refused[0] = AppliedWorkshops.message("required", AEParts.EXPORT_BUS.stack().getHoverName());
                else if (!group.cards.get(kind).isEmpty()) refused[0] = AppliedWorkshops.message("one_card");
                else {
                    group.cards.set(kind, stack.split(1));
                    core.changed();
                }
            }
            case MACHINE -> {
                refused[0] = MachineInstall.all(core, group, stack, player);
                if (group.machines.size() > before) machineRow = Integer.MAX_VALUE; // Show the last of the new ones.
            }
        }
        if (refused[0] == null || group.machines.size() > before) slot.setByPlayer(stack.isEmpty() ? ItemStack.EMPTY : stack);
        refresh(player, refused[0], true);
    }

    @Override
    public boolean stillValid(Player player) {
        if (core == null) return player.level().isClientSide();
        BlockPos pos = core.getBlockPos();
        return player == viewer && player.level() == core.getLevel() && !core.isRemoved()
                && player.canInteractWithBlock(pos, 4) && player.level().isLoaded(pos)
                && player.level().getBlockEntity(pos) == core && core.canManage(player) && core.room() != null;
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(player)) return;
        RoomStore.get(player.serverLevel()).users.add(player.getUUID());
        if (player.tickCount - lastRefresh < 10) return;
        if (rousing-- > 0) AreaTool.rouse(player);
        refresh(player, null, false);
    }

    void tell(ServerPlayer player, @Nullable Component message) { if (stillValid(player)) refresh(player, message, true); }

    private void refresh(ServerPlayer player, @Nullable Component message, boolean force) {
        lastRefresh = player.tickCount;
        if (message == null) message = Errand.pending(player);
        if (tab == Tab.FACES && group() instanceof Workshop w && w.machines.stream().anyMatch(machine -> machine.id.equals(onShow))) page = CoreSnapshot.page(w, onShow.toString());
        leave(player, false);
        var snapshot = CoreSnapshot.capture(core, player, tab, workshop, page, machineRow, extra);
        onShow = snapshot.hasUUID("setId") ? snapshot.getUUID("setId") : null;
        if (spare != null) snapshot.putUUID("spare", spare.id);
        tab = Tab.valueOf(snapshot.getString("tab"));
        page = snapshot.getInt("page");
        var chosen = snapshot.getCompound("selected");
        workshop = chosen.hasUUID("id") ? chosen.getUUID("id") : NONE;
        if (tab == Tab.PATTERNS) machineRow = snapshot.getInt("machinePage");
        var visit = core.room().visit(player);
        visit.workshop = workshop;
        if (tab.ordinal() >= Tab.PATTERNS.ordinal()) visit.tab = tab;
        if (tab == Tab.PATTERNS) {
            // Keep the actual stacks, even if an oversized pattern only has a placeholder in the UI.
            var group = core.room().workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().orElseThrow();
            int start = page * 9;
            var current = group.patterns.subList(start, Math.min(start + Rows.of(extra, group).patterns() * 9, group.patterns.size()));
            boolean elsewhere = page != view.getInt("page") || !view.getCompound("selected").hasUUID("id")
                    || !workshop.equals(view.getCompound("selected").getUUID("id")), changed = elsewhere || current.size() != shownPatterns.size();
            long[] since = new long[current.size()];
            for (int i = 0; i < since.length; i++) {
                boolean same = !elsewhere && i < shownPatterns.size() && ItemStack.matches(current.get(i), shownPatterns.get(i));
                since[i] = same ? shownSince[i] : patternRevision + 1;
                changed |= !same;
            }
            if (changed) {
                shownPatterns = current.stream().map(ItemStack::copy).toList();
                shownSince = since;
                patternRevision++;
            }
            snapshot.putLong("revision", patternRevision);
        } else shownPatterns = java.util.List.of();
        if (asked != null && core.network().grid() != null) snapshot.putLong("stock", core.network().grid().getStorageService().getCachedInventory().get(asked));
        var picture = snapshot.hasUUID("setId") ? picture(player, snapshot.getUUID("setId")) : null;
        if (force || picture != null || answered != count || !snapshot.equals(view)) {
            view = snapshot;
            answered = count;
            PacketDistributor.sendToPlayer(player, new Update(containerId, session, count, snapshot, picture, message));
        }
    }

    /** What the installation on show looks like. That is a lot, so it only goes out once some block in there is another one. */
    private @Nullable CompoundTag picture(ServerPlayer player, UUID id) {
        var set = core.room().workshops.stream().flatMap(w -> w.machines.stream()).filter(m -> m.id.equals(id)).findFirst().orElse(null);
        var level = Machine.level(player.serverLevel());
        if (set == null || !set.loaded(level) || id.equals(pictured) && player.tickCount < picturedAt + 40) return null;
        var blocks = SetModel.blocks(level, set);
        picturedAt = player.tickCount;
        if (id.equals(pictured) && Arrays.equals(blocks, picturedBlocks)) return null;
        pictured = id;
        picturedBlocks = blocks;
        return SetModel.of(level, set);
    }

    void open(Tab target, UUID id, int index) { open(target, id, index, null); }
    /** With a machine, to where that is shown. */
    void open(Tab target, UUID id, int index, @Nullable UUID machine) {
        send("view", id, index, target.ordinal(), machine == null ? "" : machine.toString());
        tab = target;
        workshop = id;
        var shown = view.getCompound("selected");
        if (leaving() || !target.name().equals(view.getString("tab")) || !shown.hasUUID("id") || !id.equals(shown.getUUID("id")) || target == Tab.FACES && index != view.getInt("page")) leading = count;
    }
    /** On the client, whether he has asked for another page that is not here yet. */
    boolean leaving() { return answered < leading; }
    /** On the client, whether nothing is on its way any more. */
    boolean settled() { return answered == count; }

    void send(String op, UUID id, int slot, int arg, String text) { send(op, id, slot, arg, text, null); }

    /** The key only ever names a resource to look for. It is never an item to hand out. */
    void send(String op, UUID id, int slot, int arg, String text, @Nullable AEKey key) {
        if (view.isEmpty()) return;
        var request = new Request(containerId, session, view.getUUID("room"),
                op, id, slot, arg, op.equals("pattern") ? Long.toString(view.getLong("revision")) : text, key);
        if (ONCE.contains(op)) {
            if (answered < moving && request.equals(move)) return;
            move = request;
            moving = count + 1;
        }
        if (!op.equals("scan")) count++;
        if (AHEAD.contains(op) || key != null && !op.equals("stock") || op.equals("withdraw") && arg == 1) ahead = count;
        if (AWAY.contains(op)) {
            leading = count;
            tab = op.equals("delete") ? Tab.valueOf(view.getString("tab")) : Tab.PATTERNS;
            workshop = NONE;
        }
        PacketDistributor.sendToServer(request);
    }

    /** Shown for a while on the client. */
    void refuse(Component why) {
        error = why;
        errorUntil = viewer.tickCount + 80;
    }

    void handle(ServerPlayer player, Request r) {
        if (r.id != containerId || !r.session.equals(session)) return;
        if (!r.op.equals("scan")) count++; // Whatever becomes of it, or the client would wait for that forever.
        if (!stillValid(player) || !r.room.equals(core.room().id)) return;
        if (requestTick != player.tickCount) {
            requestTick = player.tickCount;
            requests = 0;
        }
        requests += r.op.equals("scan") ? 4 : 1; // It takes that much longer.
        if (requests > 12) return;
        if (r.op.equals("scan")) {
            PacketDistributor.sendToPlayer(player, new Update(containerId, session, count, CoreSnapshot.scan(core, player, r.slot), null, null));
            return;
        }
        if (r.op.equals("stock")) asked = r.key;
        else if (r.op.equals("rows")) extra = Math.clamp(r.slot, 0, Rows.MOST);
        else if (r.op.equals("view")) {
            if (r.arg < 0 || r.arg >= Tab.values().length || r.slot < 0 || r.arg == Tab.SEARCH.ordinal()) return;
            // The list cannot offer a room whose core only seems to be somewhere. Looked up once, as it can load those places.
            if (r.arg == Tab.RECOVERY.ordinal() && tab != Tab.RECOVERY && core.room().isUnused(player.serverLevel()))
                CoreSnapshot.others(player, core.room()).forEach(other -> CoreBlockEntity.stands(player.serverLevel(), other));
            tab = Tab.values()[r.arg];
            UUID id = r.workshop.equals(NONE) ? workshop : r.workshop; // Or he does not know yet where he is.
            if (!workshop.equals(id)) machineRow = 0;
            workshop = id;
            page = tab != Tab.FACES || r.text.isEmpty() ? r.slot
                    : core.room().workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().map(w -> CoreSnapshot.page(w, r.text)).orElse(0);
            asked = null;
            onShow = null;
        } else if (r.op.equals("machines")) {
            if (tab != Tab.PATTERNS || !workshop.equals(r.workshop) || r.slot < 0) return;
            machineRow = r.slot;
        } else {
            int before = machines(r.workshop);
            subject = Objects.requireNonNullElse(CoreActions.parseId(r.text), NONE);
            if (r.op.equals("drag_pattern") || r.op.equals("pattern")) done(player, r, before, editPattern(player, r));
            else if (!MOVES.contains(r.op)) done(player, r, before, CoreActions.execute(player, core, r.op, r.workshop, r.slot, r.arg, r.text, r.key));
            else {
                var marked = AreaTool.selection(player); // While this waits he may put the tool away.
                Errand.run(player, () -> {
                    if (!core.canManage(player)) return AppliedWorkshops.message("still_loading"); // He has left it meanwhile.
                    return CoreActions.execute(player, core, r.op, r.workshop, r.slot, r.arg, r.text, r.key, marked);
                }, message -> done(player, r, before, message));
            }
            return;
        }
        refresh(player, null, true);
    }

    private void done(ServerPlayer player, Request r, int before, @Nullable Component message) {
        if (message == Order.ASKED) return; // He is looking at that now.
        if (message == null && r.op.equals("recover")) {
            tab = Tab.DIRECTORY; // The snapshot opens the recovered room's first workshop.
            page = machineRow = 0;
            workshop = NONE;
        }
        if (message == null && r.op.equals("delete")) {
            page = machineRow = 0;
            workshop = NONE;
        }
        if (player.containerMenu != this || !stillValid(player)) { // The rest of it happens out in the world, or he did not want to wait here for it.
            if (player.containerMenu instanceof CoreMenu other && other.stillValid(player)) other.tell(player, message);
            else if (message != null) player.displayClientMessage(message, true);
            if (player.containerMenu != this) tidy();
            return;
        }
        // Show the last of the new ones.
        if (message == null && r.op.equals("upload") || r.op.equals("install") && machines(r.workshop) > before) machineRow = Integer.MAX_VALUE;
        if (r.op.equals("area") && machines(r.workshop) > before) machineRow = rows(r.workshop).row(before); // Show the first of them.
        if (message == null && r.op.equals("create")) {
            tab = Tab.PATTERNS; // A new workshop needs its first provider before anything else.
            workshop = core.room().workshops.getLast().id;
            page = machineRow = 0;
        }
        super.broadcastChanges(); // includes the authoritative cursor and all player slots
        tell(player, message);
    }

    private Rows rows(UUID id) {
        return core.room().workshops.stream().filter(w -> w.id.equals(id)).findFirst().map(w -> Rows.of(extra, w)).orElseThrow();
    }
    private int machines(UUID id) {
        return core.room().workshops.stream().filter(w -> w.id.equals(id)).mapToInt(w -> w.machines.size()).sum();
    }

    private @Nullable Component editPattern(ServerPlayer player, Request r) {
        Component stale = AppliedWorkshops.message("changed");
        if (tab != Tab.PATTERNS || !workshop.equals(r.workshop) || !r.text.matches("\\d{1,18}")) return stale;
        long seen = Long.parseLong(r.text);
        var group = core.room().workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().orElse(null);
        if (group == null || !unchanged(group, r.slot, seen)) return stale;
        if (r.op.equals("pattern")) return CoreActions.execute(player, core, "pattern", workshop, r.slot, r.arg, "");
        // One server task: a terminal edit cannot interleave between picking up and placing the pattern.
        if (!getCarried().isEmpty() || r.slot == r.arg || group.patterns.get(r.slot).isEmpty()
                || !unchanged(group, r.arg, seen)) return stale;
        if (Workshop.lost(group.patterns.get(r.slot)) == null && CoreActions.misplaced(core, group, r.arg, group.patterns.get(r.slot)) instanceof Component wrong) return wrong;
        Component error = CoreActions.execute(player, core, "pattern", workshop, r.slot, 0, "");
        if (error != null) return error;
        return CoreActions.execute(player, core, "pattern", workshop, r.arg, 0, "");
    }

    private boolean unchanged(Workshop group, int slot, long seen) {
        int offset = slot - page * 9;
        return slot >= 0 && slot < group.patterns.size() && offset >= 0 && offset < shownPatterns.size()
                && shownSince[offset] <= seen && ItemStack.matches(group.patterns.get(slot), shownPatterns.get(offset));
    }

    /** The inventory stands below all the rows, so on the client it goes down with them. Creative mode's screen moves slots about like this as well. */
    void lower(int down) {
        for (int i = 0; i < PLAYER_SLOTS; i++) {
            Slot old = slots.get(i), slot = new Slot(old.container, old.getContainerSlot(), old.x, INV_Y + down + i / 9 * 18 + (i < 27 ? 0 : 4));
            slot.index = i;
            slots.set(i, slot);
        }
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(CoreMenu::payloads);
    }

    private static void payloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("16"); // default dispatch is on the main thread, on both sides
        registrar.playToServer(Request.TYPE, Request.CODEC, (r, ctx) -> {
            if (ctx.player() instanceof ServerPlayer p && p.containerMenu instanceof CoreMenu m) m.handle(p, r);
        });
        registrar.playToClient(Update.TYPE, Update.CODEC, (u, ctx) -> {
            if (ctx.player().containerMenu instanceof CoreMenu m && m.containerId == u.id
                    && (m.session.equals(NONE) || m.session.equals(u.session))) {
                m.session = u.session;
                if (u.snapshot.getString("tab").equals(Tab.SEARCH.name())) {
                    m.scan = u.snapshot;
                    return;
                }
                if (u.count >= m.ahead) { // Or it is from before something that is on the screen already.
                    m.view = u.snapshot;
                    m.answered = u.count;
                }
                if (u.picture != null) m.model = u.picture;
                if (u.error != null) m.refuse(u.error);
                else if (Awake.waits(m.error)) m.errorUntil = 0; // The wait is over.
            }
        });
        registrar.playToClient(AreaTool.Moved.TYPE, AreaTool.Moved.CODEC, (moved, ctx) -> AreaOverlay.play(moved));
    }

    record Request(int id, UUID session, UUID room, String op, UUID workshop, int slot, int arg, String text,
            @Nullable AEKey key) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(AppliedWorkshops.id("core_request"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.ofMember(Request::write,
                b -> new Request(b.readVarInt(), b.readUUID(), b.readUUID(), b.readUtf(16), b.readUUID(),
                        b.readVarInt(), b.readVarInt(), b.readUtf(64), AEKey.readOptionalKey(b)));
        private void write(RegistryFriendlyByteBuf b) {
            b.writeVarInt(id).writeUUID(session).writeUUID(room).writeUtf(op, 16).writeUUID(workshop)
                    .writeVarInt(slot).writeVarInt(arg).writeUtf(text, 64);
            AEKey.writeOptionalKey(b, key);
        }
        public Type<Request> type() { return TYPE; }
    }

    /** Count is how many requests of this session the server had heard of by then. */
    record Update(int id, UUID session, int count, CompoundTag snapshot, @Nullable CompoundTag picture, @Nullable Component error) implements CustomPacketPayload {
        static final Type<Update> TYPE = new Type<>(AppliedWorkshops.id("core_update"));
        static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.ofMember(Update::write,
                b -> new Update(b.readVarInt(), b.readUUID(), b.readVarInt(), b.readNbt(), b.readNbt(),
                        ComponentSerialization.TRUSTED_OPTIONAL_STREAM_CODEC.decode(b).orElse(null)));
        private void write(RegistryFriendlyByteBuf b) {
            b.writeVarInt(id).writeUUID(session).writeVarInt(count).writeNbt(snapshot).writeNbt(picture);
            ComponentSerialization.TRUSTED_OPTIONAL_STREAM_CODEC.encode(b, Optional.ofNullable(error));
        }
        public Type<Update> type() { return TYPE; }
    }
}
