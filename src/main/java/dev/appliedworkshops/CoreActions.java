package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.config.SchedulingMode;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.blockentity.crafting.IMolecularAssemblerSupportedPattern;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

/** Server-authoritative commands. The menu supplies intent and IDs, never item stacks. */
public final class CoreActions {
    private static final int MAX_WORKSHOPS = 256, MAX_ROWS = 256, MAX_ROOM_ROWS = 1024;
    private static final Component INVALID = message("invalid");
    private static final Component ROWS_FULL = message("provider_limit");
    private static final Component FULL = message("inventory_full");
    private static final Component LOST = message("pattern_lost");
    private static final ResourceLocation CHEMICAL = ResourceLocation.fromNamespaceAndPath("appmek", "chemical");
    /** What makes room for more machines, in the order of the first three upgrades of a room. */
    static final List<ItemLike> COMPONENTS = List.of(AEItems.SPATIAL_2_CELL_COMPONENT, AEItems.SPATIAL_16_CELL_COMPONENT, AEItems.SPATIAL_128_CELL_COMPONENT);

    private CoreActions() {}

    private static int component(ItemStack stack) { return COMPONENTS.stream().map(ItemLike::asItem).toList().indexOf(stack.getItem()); }

    public static @Nullable Component execute(ServerPlayer player, CoreBlockEntity core, String op,
            UUID workshopId, int slot, int arg, String text) {
        return execute(player, core, op, workshopId, slot, arg, text, null);
    }

    static @Nullable Component execute(ServerPlayer player, CoreBlockEntity core, String op,
            UUID workshopId, int slot, int arg, String text, @Nullable AEKey key) {
        return execute(player, core, op, workshopId, slot, arg, text, key, AreaTool.selection(player));
    }

    /** With the box that was marked in his hand when he clicked. */
    static @Nullable Component execute(ServerPlayer player, CoreBlockEntity core, String op,
            UUID workshopId, int slot, int arg, String text, @Nullable AEKey key, @Nullable Selection marked) {
        if (!player.serverLevel().getServer().isSameThread() || !player.isAlive() || !core.canManage(player)) return INVALID;
        Room room = core.room();
        if (room == null) return message("invalid_binding");
        RoomStore.get(player.serverLevel()).users.add(player.getUUID()); // This may be a click that had to wait, long after he has closed the screen.
        if (op == null || text == null || text.length() > 64 || key != null && !writable(key, player.registryAccess())) return INVALID;
        if (op.equals("recover")) {
            UUID id = parseId(text);
            return id == null ? INVALID : core.recover(player, id);
        }
        if (op.equals("abandon")) return core.abandon(player, parseId(text));
        if (op.equals("create") || op.equals("rename") || op.equals("room_name")) {
            text = text.strip();
            // A workshop may stay unnamed (it is then shown as its first machine); a room may not.
            if ((text.isBlank() && op.equals("room_name")) || text.length() > 32 || text.codePoints().anyMatch(c ->
                    Character.isISOControl(c) || c == '§' || Character.getType(c) == Character.FORMAT)) {
                return message("name");
            }
        }
        Component error = null;
        switch (op) {
            case "create" -> {
                if (room.workshops.size() >= MAX_WORKSHOPS) return message("workshop_limit");
                room.workshops.add(new Workshop(text));
            }
            case "room_name" -> room.name = text;
            case "upgrade" -> error = upgrade(player, core, slot, arg, -1);
            case "component" -> error = component(player, core, slot, arg == 1);
            case "own_card" -> error = card(player, core, room.upgrades, Room.INDUCTION, CoreMenu.ownCard());
            default -> {
                Workshop w = room.workshops.stream().filter(x -> x.id.equals(workshopId)).findFirst().orElse(null);
                if (w == null) return message("workshop_gone");
                switch (op) {
                    case "rename" -> w.rename(text);
                    case "delete" -> {
                        if (!w.isRemovable()) return message("workshop_in_use");
                        if (MachineMover.hasRecovery(player.serverLevel(), room, w)) return message("on_hold");
                        if (stuck(w.patterns, w.advanced > 0)) return LOST;
                        var parts = new ArrayList<>(w.patterns.stream().filter(stack -> !stack.isEmpty()).toList());
                        for (boolean advanced : new boolean[] {false, true}) {
                            for (int left = w.rows(advanced); left > 0; left -= 64) parts.add(provider(advanced).copyWithCount(Math.min(left, 64)));
                        }
                        parts.addAll(w.fittings());
                        if (give(player, parts) != null) return FULL;
                        room.workshops.remove(w);
                    }
                    case "move" -> {
                        if (arg < 0 || arg >= room.workshops.size()) return INVALID;
                        room.workshops.remove(w);
                        room.workshops.add(arg, w);
                    }
                    case "upload" -> {
                        if (room.used() >= room.capacity()) return message("bays_full");
                        error = MachineMover.upload(core, w, player);
                    }
                    case "install" -> {
                        ItemStack held = player.containerMenu.getCarried();
                        if (arg != 0 && arg != 1 || !isMachine(held)) return INVALID;
                        error = arg == 1 ? MachineInstall.install(core, w, held, player, 1) : MachineInstall.all(core, w, held, player);
                    }
                    case "withdraw" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        if (machine.area != null || arg != 0 && arg != 1) return INVALID;
                        error = arg == 1 ? MachineMover.pickUp(core, w, machine, player) : MachineMover.withdraw(core, w, machine, player);
                    }
                    case "clone" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        if (machine.area != null || arg != 0 && arg != 1) return INVALID;
                        error = MachineMover.duplicate(core, w, machine, player, arg == 1 ? 1 : MachineCopy.BATCH);
                    }
                    case "area" -> {
                        if (arg != 0 && arg != 1) return INVALID;
                        if (room.used() >= room.capacity()) return message("bays_full");
                        error = AreaTool.store(core, w, player, marked, arg == 1);
                    }
                    case "put_back", "relocate" -> {
                        Machine set = AreaTool.set(w, parseId(text));
                        if (set == null) return message("machine_gone");
                        error = op.equals("relocate") ? AreaTool.carry(room, set, player) : AreaTool.putBack(core, w, set, player);
                    }
                    case "surge" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        error = SoulBoost.click(player, core, machine, slot, arg);
                    }
                    case "clicker", "wand" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        error = ClickBoost.click(player, core, machine, slot, arg, op.equals("wand"));
                    }
                    case "time" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        error = TimeBoost.click(player, core, machine, slot);
                    }
                    case "mark" -> {
                        Machine set = AreaTool.set(w, parseId(text));
                        if (set == null) return message("machine_gone");
                        if (arg < 0 || arg >= 2 * Marks.ALIKE || !mark(player, set, slot, arg >> 3 & 7, arg & 7, (arg & Marks.ALIKE) != 0)) return INVALID;
                        Shape.changed(room, w, set, player);
                    }
                    case "only" -> {
                        Machine set = AreaTool.set(w, parseId(text));
                        if (set == null) return message("machine_gone");
                        error = only(player, set, slot, key);
                        if (error == null) Shape.changed(room, w, set, player);
                    }
                    case "marks" -> {
                        Machine set = AreaTool.set(w, parseId(text));
                        if (set == null) return message("machine_gone");
                        if (arg < 0 || arg > 3) return INVALID;
                        set.marks.reset(arg);
                        Shape.changed(room, w, set, player);
                    }
                    case "improve" -> {
                        UUID id = parseId(text);
                        Machine machine = w.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
                        if (machine == null) return message("machine_gone");
                        ItemStack held = player.containerMenu.getCarried();
                        if (arg != 0 && arg != 1 || !MachineCopy.isUpgrade(held)) return INVALID;
                        error = MachineCopy.improve(player, List.of(machine), held, arg == 1 ? 1 : held.getCount());
                    }
                    case "adopt" -> {
                        UUID id = parseId(text);
                        Workshop from = room.workshops.stream().filter(x -> x.machines.stream().anyMatch(m -> m.id.equals(id))).findFirst().orElse(null);
                        if (from == null) return message("machine_gone");
                        if (from != w) {
                            Machine machine = from.machines.stream().filter(m -> m.id.equals(id)).findFirst().orElseThrow();
                            w.adopt(from, machine);
                            if (machine.area != null && machine.marks.isEmpty() && Shape.of(machine, Machine.level(player.serverLevel())) instanceof Shape shape) {
                                shape.begin(room, w);
                                w.marked(machine);
                            }
                        }
                    }
                    case "provider" -> error = provider(player, core, w, slot == 1, arg);
                    case "pattern" -> error = pattern(player, core, w, slot, arg);
                    case "blocking" -> w.blocking = !w.blocking;
                    case "schedule" -> {
                        if (arg < 0 || arg >= SchedulingMode.values().length) return INVALID;
                        if (w.bus.isEmpty()) return message("required", AEParts.EXPORT_BUS.stack().getHoverName());
                        w.schedule = SchedulingMode.values()[arg];
                    }
                    case "face" -> {
                        // arg = kind * 4 + mode, so a repeated or late click can never flip the wrong way.
                        int kind = arg >> 2, mode = arg & 3;
                        if (slot < 0 || slot >= w.faces.length || arg < 0 || kind > 3 || kind == 3 && mode > 1) return INVALID;
                        w.setFace(slot, kind, mode);
                    }
                    case "faces" -> {
                        if (arg < 0 || arg > 3) return INVALID;
                        w.resetFaces(arg);
                    }
                    case "bus" -> error = bus(player, core, w, arg);
                    case "card" -> {
                        if (slot < 0 || slot >= Workshop.CARDS.size()) return INVALID;
                        if (w.bus.isEmpty()) return message("required", AEParts.EXPORT_BUS.stack().getHoverName());
                        error = card(player, core, w.cards, slot, new ItemStack(Workshop.CARDS.get(slot)));
                    }
                    case "supply" -> {
                        error = supply(w, slot, arg, text, key, core.getLevel().getGameTime());
                        if (error == null) w.reconsider();
                    }
                    case "limit" -> error = limit(w, slot, text, key);
                    default -> { return INVALID; }
                }
            }
        }
        if (error == null) core.changed();
        return error;
    }

    static @Nullable UUID parseId(String text) {
        try {
            UUID id = UUID.fromString(text);
            return id.toString().equalsIgnoreCase(text) ? id : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean hasCargo(Workshop w) {
        return !w.pending().isEmpty() || !w.remainders.isEmpty();
    }

    private static boolean rowsFull(Room room, Workshop w) {
        return w.providers >= MAX_ROWS || room.workshops.stream().mapToInt(x -> x.providers).sum() >= MAX_ROOM_ROWS;
    }

    /** What the row of machines takes from the mouse, next to surges, clickers and upgrades. */
    static boolean isMachine(ItemStack held) { return Part.of(held, CoreMenu.Tab.PATTERNS, false) == Part.MACHINE; }

    /** What a shift-click makes of an inventory item, the most specific meaning first. */
    enum Part {
        PROVIDER, PATTERN, SURGE, CLICKER, WAND, UPGRADE, BUS, CARD, BAYS, MACHINE;

        /** Null leaves the click to the inventory. Shared by both sides, so the client never predicts a move. */
        static @Nullable Part of(ItemStack stack, CoreMenu.Tab tab, boolean supply) {
            // The screen opens on the page that was shown last. What a core or a machine is fitted with goes there from any of them.
            if (tab.ordinal() < CoreMenu.Tab.PATTERNS.ordinal() && tab != CoreMenu.Tab.UPGRADES) return null;
            if (stack.is(AEParts.EXPORT_BUS.asItem())) return BUS;
            if (Workshop.card(stack) >= 0) return CARD;
            if (PatternDetailsHelper.isEncodedPattern(stack)) return PATTERN;
            if (component(stack) >= 0) return BAYS;
            if (provides(stack)) return PROVIDER;
            if (SoulBoost.isSurge(stack)) return SURGE;
            if (ClickBoost.isClicker(stack)) return CLICKER;
            if (ClickBoost.isWand(stack)) return WAND;
            // Our own card goes to the core, whatever else it is good for.
            if (!CoreMenu.isCard(stack) && MachineCopy.isUpgrade(stack)) return UPGRADE;
            // On the supply page a block may be meant as something to supply.
            return !supply && stack.getItem() instanceof BlockItem item && item.getBlock() instanceof EntityBlock ? MACHINE : null;
        }
    }

    /** Also the flat ones, and those of other mods. Only two blocks make a row, but who tries another should be told. */
    private static boolean provides(ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return id.endsWith("pattern_provider") || id.endsWith("pattern_provider_part");
    }

    /** The block that makes a row of that kind. Nothing if its mod is not there. */
    private static ItemStack provider(boolean advanced) { return advanced ? Advanced.provider() : AEBlocks.PATTERN_PROVIDER.stack(); }
    private static boolean makes(ItemStack stack, boolean advanced) { return !stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, provider(advanced)); }
    /** What to say about one that makes no row. */
    private static Component unfit(ItemStack stack) {
        if (Advanced.provider().isEmpty() || !Advanced.owns(stack)) return message("provider_needed");
        boolean small = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().startsWith("small_");
        return message(small ? "provider_plain" : "provider_large");
    }
    /** Whether a pattern in there cannot be handed out, or the provider cannot, as their mod is gone. */
    private static boolean stuck(List<ItemStack> patterns, boolean advanced) { return advanced && Advanced.provider().isEmpty() || patterns.stream().anyMatch(stack -> Workshop.lost(stack) != null); }

    /** Installs a provider or pattern from exactly the clicked stack and returns its row; a refusal changes nothing. */
    static int install(CoreBlockEntity core, Workshop w, ItemStack stack, Consumer<Component> refusal) {
        Room room = core.room();
        if (w.patterns.size() != w.providers * 9) refusal.accept(INVALID);
        else if (provides(stack)) {
            if (rowsFull(room, w)) refusal.accept(ROWS_FULL);
            else if (!makes(stack, false) && !makes(stack, true)) refusal.accept(unfit(stack));
            else {
                int row = w.add(makes(stack, true));
                stack.shrink(1);
                core.changed();
                return row;
            }
        } else if (WorkshopNetwork.decode(core, stack) == null) refusal.accept(unsuited(core, stack));
        else {
            boolean plain = WorkshopNetwork.fits(core, stack, false);
            for (int i = plain ? 0 : 9 * w.rows(false); i < w.patterns.size(); i++) {
                if (!w.patterns.get(i).isEmpty()) continue;
                w.patterns.set(i, stack.split(1));
                core.changed();
                return i / 9;
            }
            refusal.accept(plain ? message("no_slot") : w.advanced == 0 ? needed() : message("pattern_full"));
        }
        return -1;
    }

    private static @Nullable Component provider(ServerPlayer player, CoreBlockEntity core, Workshop w, boolean advanced, int arg) {
        if (w.patterns.size() != w.providers * 9) return INVALID;
        if (arg == 1 && makes(player.containerMenu.getCarried(), true)) advanced = true; // There is no other button for the first one.
        ItemStack provider = provider(advanced);
        if (arg == 1) {
            if (provider.isEmpty()) return LOST;
            if (rowsFull(core.room(), w)) return ROWS_FULL;
            Component error = pay(player, core, provider);
            // The flat provider has the very same name, so "missing" would not explain anything to somebody who has one of those.
            if (error != null) {
                boolean own = advanced;
                return error == Order.ASKED || error == Order.UNDERWAY ? error
                        : player.getInventory().items.stream().filter(stack -> provides(stack) && own == Advanced.owns(stack)).findFirst().map(CoreActions::unfit).orElse(error);
            }
            w.add(advanced);
        } else if (arg == -1) {
            if (w.rows(advanced) == 0) return null; // The second half of a double-click.
            if (w.providers == 1 && hasCargo(w)) return message("inputs_pending");
            var row = w.last(advanced);
            if (stuck(row, advanced)) return LOST;
            var parts = new ArrayList<>(row);
            parts.add(provider);
            if (give(player, parts) != null) return FULL;
            row.replaceAll(returned -> ItemStack.EMPTY);
            w.drop(advanced);
        } else return INVALID;
        return null;
    }

    /** A crafting pattern is a good one, but only an assembler can use it. Other mods have patterns of their own, which are neither. */
    private static Component unsuited(CoreBlockEntity core, ItemStack stack) {
        return message(PatternDetailsHelper.decodePattern(stack, core.getLevel()) instanceof IMolecularAssemblerSupportedPattern ? "crafting_pattern" : "pattern_needed");
    }

    private static @Nullable Component pattern(ServerPlayer player, CoreBlockEntity core, Workshop w, int slot, int arg) {
        if (slot < 0 || slot >= w.patterns.size()) return INVALID;
        ItemStack old = w.patterns.get(slot);
        if (Workshop.lost(old) != null) return LOST;
        if (arg == 1) {
            if (old.isEmpty()) return null;
            if (give(player, List.of(old)) != null) return FULL;
            w.patterns.set(slot, ItemStack.EMPTY);
        } else if (arg == 0) {
            ItemStack held = player.containerMenu.getCarried();
            if (!held.isEmpty() && (held.getCount() != 1 || WorkshopNetwork.decode(core, held) == null)) {
                return unsuited(core, held);
            }
            if (misplaced(core, w, slot, held) instanceof Component wrong) return wrong;
            w.patterns.set(slot, held);
            player.containerMenu.setCarried(old);
        } else return INVALID;
        return null;
    }

    /** Whether a good pattern goes in another row, and in which one. */
    static @Nullable Component misplaced(CoreBlockEntity core, Workshop w, int slot, ItemStack pattern) {
        return pattern.isEmpty() || WorkshopNetwork.fits(core, pattern, w.advanced(slot)) ? null : w.advanced == 0 ? needed() : message("pattern_row");
    }
    private static Component needed() { return message("pattern_provider", Advanced.provider().getHoverName()); }

    private static @Nullable Component bus(ServerPlayer player, CoreBlockEntity core, Workshop w, int arg) {
        if (arg == 1 && w.bus.isEmpty()) {
            ItemStack bus = AEParts.EXPORT_BUS.stack();
            Component error = pay(player, core, bus);
            if (error != null) return error;
            w.bus = bus;
        } else if (arg == -1 && !w.bus.isEmpty()) {
            if (give(player, w.fittings()) != null) return FULL;
            w.bus = ItemStack.EMPTY;
            Collections.fill(w.cards, ItemStack.EMPTY);
            w.busOnline = false;
        } else return message(arg == 1 ? "one_bus" : "nothing_here");
        return null;
    }

    /** An empty hand on an empty slot for a card. One that is in hand goes in as with any other slot. */
    private static @Nullable Component card(ServerPlayer player, CoreBlockEntity core, List<ItemStack> slots, int slot, ItemStack card) {
        if (card.isEmpty()) return INVALID;
        if (!slots.get(slot).isEmpty()) return null; // The second half of a double-click.
        Component error = pay(player, core, card);
        if (error == null) slots.set(slot, card);
        return error;
    }

    /** Some mods let a slot hold more than a save can. With a box like that named anywhere in here, nothing about any room would be saved from then on. */
    private static boolean writable(AEKey key, HolderLookup.Provider lookup) {
        try {
            key.toTagGeneric(lookup);
            return true;
        } catch (RuntimeException unwritable) {
            return false;
        }
    }

    /** The kinds of resource machines take and hand back. A ghost slot can name nothing else, such as FE. */
    static boolean nameable(AEKey key) {
        var type = key.getType();
        return type == AEKeyType.items() || type == AEKeyType.fluids() || CHEMICAL.equals(type.getId());
    }

    /**
     * Only says what the block there has a port for. A chest has none to put anything in. But whatever was said can always be taken back.
     * Power can only be kept away: named for one machine, it would be gone from all the others, and nobody wants that.
     */
    private static boolean mark(ServerPlayer player, Machine set, int side, int kind, int mark, boolean alike) {
        if (kind > 3 || mark > Marks.NEVER || kind == 3 && mark != 0 && mark != Marks.NEVER || side < 0 || (side & 7) > 5 || !set.area.holds(side >> 3)) return false;
        var level = Machine.level(player.serverLevel());
        int ways = (mark & 3) << kind * 2;
        boolean any = false;
        for (int one : alike ? alike(level, set, side) : List.of(side)) {
            if (mark != 0 && set.openings(level).stream().noneMatch(o -> Marks.side(o.pos.subtract(set.pos), o.side) == one
                    && (o.offers & Workshop.faceMask(kind)) != 0 && (o.offers & ways) == ways)) continue;
            set.marks.set(one, kind, mark);
            any = true;
        }
        return any;
    }
    /** A side of a block, and the same one of all others of its kind in there: eight pedestals, or a row of hives. */
    private static List<Integer> alike(ServerLevel level, Machine set, int side) {
        BlockPos at = set.pos.offset(Area.spot(side >> 3));
        var kind = Routing.kind(level, at);
        int way = IntStream.range(0, 6).filter(i -> Machine.side(front(level, at), i).ordinal() == (side & 7)).findFirst().orElseThrow();
        return Stream.concat(Stream.of(at), set.openings(level).stream().map(o -> o.pos).distinct().filter(pos -> !pos.equals(at) && Routing.kind(level, pos) == kind))
                .map(pos -> Marks.side(pos.subtract(set.pos), Machine.side(front(level, pos), way))).toList();
    }
    private static Direction front(ServerLevel level, BlockPos pos) { return MachinePolicy.front(level.getBlockState(pos)); }

    /** Writes on a side what is to go in there and nowhere else, or wipes it off again. */
    private static @Nullable Component only(ServerPlayer player, Machine set, int side, @Nullable AEKey key) {
        if (key == null || !nameable(key)) return INVALID;
        if (set.marks.erase(side, key::equals)) return null;
        int in = Routing.inputBit(key.getType());
        if (set.openings(Machine.level(player.serverLevel())).stream().noneMatch(o -> o.spot == side && (o.offers & in) != 0)) return INVALID;
        if (set.marks.only(side).size() >= Marks.MOST) return message("only_full", Marks.MOST);
        set.marks.write(side, key);
        return null;
    }

    /** In the unit the network counts in; the client has already turned buckets into it. Negative if it is no amount. */
    private static long amount(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException notOne) {
            return -1;
        }
    }

    /** Zero clears the slot. Without a key only the amount changes. */
    private static @Nullable Component limit(Workshop w, int slot, String text, @Nullable AEKey key) {
        long amount = amount(text);
        if (slot < 0 || slot >= w.limits.size() || amount < 0 || key != null && !nameable(key)) return INVALID;
        Limit limit = w.limits.get(slot);
        if (key == null) key = limit.key;
        if (key == null && amount > 0) return INVALID;
        limit.key = amount == 0 ? null : key;
        limit.amount = amount;
        return null;
    }

    private static @Nullable Component supply(Workshop w, int slot, int arg, String text, @Nullable AEKey key, long now) {
        if (w.bus.isEmpty()) return message("required", AEParts.EXPORT_BUS.stack().getHoverName());
        if (slot < 0 || slot >= w.supplies.size()) return INVALID;
        Supply rule = w.supplies.get(slot);
        switch (arg) {
            case 0 -> {
                if (key == null || !nameable(key)) return INVALID;
                if (rule.key != null && rule.key.getType() != key.getType()) rule.amount = 0; // Sixteen what?
                if (!key.equals(rule.key)) w.goods.written(now); // There may be more to come. A number says nothing about that.
                rule.key = key;
            }
            case 1 -> rule.face = (rule.face + 2) % 7 - 1;
            case 5 -> rule.face = (rule.face + 7) % 7 - 1;
            case 2 -> {
                if (!w.crafts()) return message("required", AEItems.CRAFTING_CARD.stack().getHoverName());
                rule.craft = !rule.craft;
            }
            case 3 -> {
                long amount = amount(text);
                if (amount < 0) return INVALID;
                rule.amount = amount;
            }
            case 4 -> w.supplies.set(slot, new Supply());
            default -> { return INVALID; }
        }
        return null;
    }

    /** Like a click on any other slot: what is in hand goes in, and an empty hand takes out all that can be spared. */
    private static @Nullable Component component(ServerPlayer player, CoreBlockEntity core, int slot, boolean one) {
        if (slot < 0 || slot >= 3) return INVALID;
        Room room = core.room();
        var menu = player.containerMenu;
        ItemStack held = menu.getCarried(), in = room.upgrades.get(slot);
        if (!held.isEmpty()) {
            int kind = component(held), more = one ? 1 : Math.clamp(room.componentLimit() - components(room), 1, held.getCount());
            if (kind < 0) return message("hand_full");
            for (int done = 0; done < more; done++) {
                Component error = upgrade(player, core, kind, 1, -1);
                if (error != null) return done == 0 ? error : null;
            }
            return null;
        }
        for (int count = Math.min(one ? 1 : in.getMaxStackSize(), in.getCount()); count > 0; count--) {
            room.upgrades.set(slot, in.copyWithCount(in.getCount() - count));
            if (room.capacity() < room.used()) continue;
            menu.setCarried(in.copyWithCount(count));
            return null;
        }
        room.upgrades.set(slot, in);
        return in.isEmpty() ? null : message("bays_in_use");
    }

    /** Puts in as much of the clicked stack as there is room for. When all places are taken, one of it replaces a smaller one. */
    static @Nullable Component expand(ServerPlayer player, CoreBlockEntity core, int from) {
        Room room = core.room();
        ItemStack stack = player.getInventory().getItem(from);
        int slot = component(stack), more = Math.clamp(room.componentLimit() - components(room), 1, stack.getCount());
        for (int done = 0; done < more; done++) {
            Component error = upgrade(player, core, slot, 1, from);
            if (error != null) return done == 0 ? error : null;
            core.changed();
        }
        return null;
    }
    private static int components(Room room) { return room.upgrades.subList(0, 3).stream().mapToInt(ItemStack::getCount).sum(); }

    /** The part that goes in is looked for from this place in the inventory on, or everywhere if that is negative. */
    private static @Nullable Component upgrade(ServerPlayer player, CoreBlockEntity core, int slot, int arg, int from) {
        if (slot < 0 || slot >= 3 || (arg != -1 && arg != 1)) return INVALID;
        Room room = core.room();
        var upgrades = room.upgrades;
        ItemStack old = upgrades.get(slot);
        int remove = -1;
        ItemStack cost = ItemStack.EMPTY;
        if (arg == -1) {
            if (old.isEmpty()) return message("nothing_here");
            remove = slot;
        } else {
            cost = new ItemStack(COMPONENTS.get(slot));
            ItemStack held = player.containerMenu.getCarried();
            if (!held.isEmpty() && !ItemStack.isSameItemSameComponents(held, cost)) return message("hand_full");
            if (!old.isEmpty() && !ItemStack.isSameItemSameComponents(old, cost)) return INVALID;
            if (components(room) >= room.componentLimit()) {
                for (int i = 0; i < slot; i++) {
                    if (!upgrades.get(i).isEmpty()) { remove = i; break; }
                }
                if (remove < 0) return message("component_limit");
            }
        }
        ItemStack previous = remove < 0 ? ItemStack.EMPTY : upgrades.get(remove);
        ItemStack refund = previous.copyWithCount(1);
        // Evaluate the exact configured capacity, including replacements, before charging either side.
        boolean committed = false;
        try {
            if (remove >= 0) upgrades.set(remove, previous.copyWithCount(previous.getCount() - 1));
            if (arg == 1) upgrades.set(slot, cost.copyWithCount(old.getCount() + 1));
            if (remove >= 0 && room.capacity() < room.used()) return message("bays_in_use");
            Component error = exchange(player, core, cost, List.of(refund), from);
            committed = error == null;
            return error;
        } finally {
            if (!committed) {
                upgrades.set(slot, old);
                if (remove >= 0) upgrades.set(remove, previous);
            }
        }
    }

    private static @Nullable Component pay(ServerPlayer player, CoreBlockEntity core, ItemStack cost) { return exchange(player, core, cost, List.of(), -1); }

    /** All of it or nothing. */
    static @Nullable Component give(ServerPlayer player, List<ItemStack> stacks) { return exchange(player, null, ItemStack.EMPTY, stacks, -1); }
    static boolean fits(ServerPlayer player, List<ItemStack> stacks) { return fits(bag(player), stacks); }
    private static boolean fits(ItemStackHandler plan, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) if (!ItemHandlerHelper.insertItemStacked(plan, stack.copy(), false).isEmpty()) return false;
        return true;
    }
    /** A copy, to try something out. */
    private static ItemStackHandler bag(ServerPlayer player) {
        var items = player.getInventory().items;
        var plan = new ItemStackHandler(items.size());
        for (int i = 0; i < plan.getSlots(); i++) plan.setStackInSlot(i, items.get(i).copy());
        return plan;
    }

    /**
     * Debits one plain part and/or returns stacks, on a copy of the inventory first: all of it or nothing, even in creative. The part comes from the mouse,
     * then from the bag, then from ME. If it is in none of these, {@link Order} has the last word. But whoever has clicked something in his bag
     * wants that one, or another one after it, and none out of ME.
     */
    private static @Nullable Component exchange(ServerPlayer player, @Nullable CoreBlockEntity core, ItemStack cost, List<ItemStack> refund, int from) {
        var inventory = player.getInventory();
        var menu = player.containerMenu;
        var plan = bag(player);
        boolean carried = !cost.isEmpty() && ItemStack.isSameItemSameComponents(menu.getCarried(), cost), stored = false;
        if (!cost.isEmpty() && !carried) {
            int source = Math.max(from, 0);
            while (source < plan.getSlots() && !ItemStack.isSameItemSameComponents(plan.getStackInSlot(source), cost)) source++;
            stored = source == plan.getSlots();
            if (!stored) plan.extractItem(source, 1, false);
            else if (from >= 0) return Order.missing(player, Map.of(AEItemKey.of(cost), 1));
        }
        if (!fits(plan, refund)) return FULL;
        // The last thing that can go wrong, and nothing has been touched yet.
        if (stored && Order.fetch(core, player, AEItemKey.of(cost), 1) == 0) return Order.ask(core, player, Map.of(AEItemKey.of(cost), 1));
        if (carried) menu.setCarried(menu.getCarried().copyWithCount(menu.getCarried().getCount() - 1));
        for (int i = 0; i < plan.getSlots(); i++) {
            if (!ItemStack.matches(plan.getStackInSlot(i), inventory.getItem(i))) inventory.setItem(i, plan.getStackInSlot(i));
        }
        inventory.setChanged();
        return null;
    }
}
