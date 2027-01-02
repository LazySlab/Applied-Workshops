package dev.appliedworkshops;

import appeng.api.config.PowerUnit;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Nameable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

/**
 * One bounded, read-only window: the folder list plus the visible rows of one tab.
 * Never send the room save or machine NBT; machines only list what they hold, for reading.
 */
final class CoreSnapshot {
    /** "page" is the first visible row, not a page number. */
    private static final int STUCK = 4, PORTS = 1024;
    /** The client refuses a page of more than two megabytes. Beyond the first of them there is no more than what everything looks like. */
    private static final int BYTES = 1 << 20;
    /**
     * When one answer to a search is long enough: after so many nanoseconds or so many bytes, of which only so many may be about one machine.
     * There is no use in counting machines, as one may take as long as hundreds of others, and whoever asks about a hive first has to make its bees.
     */
    private static final int NANOS = 2_000_000, BATCH = 200_000, PLACE = 64_000;
    /**
     * For so long after something went in or came out a machine counts as busy, and for a minute if there is more in line: it is full,
     * and that may take it longer. One with nothing left inside is done, or eight of them would seem to work where they only take turns.
     */
    private static final int BUSY = 400, PATIENT = 1200, DONE = 40, SLOW = 6000;

    /** What else he and those he plays with have that is worth finding. Every new core opened a room, and many were never used. */
    static Stream<Room> others(ServerPlayer player, Room room) {
        return RoomStore.get(player.serverLevel()).all().stream().filter(other -> other != room && other.belongs(player) && !other.isUnused(player.serverLevel()));
    }

    static CompoundTag capture(CoreBlockEntity core, ServerPlayer player, Tab tab, UUID selection, int page, int machineRow) {
        return capture(core, player, tab, selection, page, machineRow, 0);
    }
    /** So many more rows than the smallest window has got. */
    static CompoundTag capture(CoreBlockEntity core, ServerPlayer player, Tab tab, UUID selection, int page, int machineRow, int extra) {
        Room room = core.room();
        Workshop w = room.workshops.stream().filter(it -> it.id.equals(selection)).findFirst().orElse(null);
        // A folder stays selected behind the side pages, so leaving them returns to the same workshop.
        if (w == null && !room.workshops.isEmpty()) w = room.workshops.getFirst();
        if (tab == Tab.DIRECTORY && w != null) tab = Tab.PATTERNS;
        if (tab.ordinal() >= Tab.PATTERNS.ordinal() && w == null) tab = Tab.DIRECTORY;
        var data = new CompoundTag();
        data.putString("tab", tab.name());
        data.putUUID("room", room.id);
        data.putString("roomName", room.name);
        data.putInt("capacity", room.capacity());
        data.putInt("used", room.used());
        data.putInt("mode", room.channelMode());
        data.putBoolean("linked", core.network().grid() != null);
        data.putBoolean("connecting", core.network().connecting());
        data.putInt("total", room.workshops.size());
        var entries = new ListTag();
        data.put("entries", entries);
        var regs = player.registryAccess();
        // The whole folder list is small (at most 256 short rows), so filtering and scrolling stay local.
        var folders = new ListTag();
        for (Workshop item : room.workshops) {
            folders.add(summary(core, item, regs));
        }
        data.put("workshops", folders);
        if (w != null) data.put("selected", summary(core, w, regs));
        switch (tab) {
            case DIRECTORY -> window(data, 0, 0, 1);
            case UPGRADES -> {
                data.putIntArray("counts", room.upgrades.stream().mapToInt(ItemStack::getCount).toArray());
                data.putIntArray("sizes", new int[] {AppliedWorkshops.SMALL.get(), AppliedWorkshops.MEDIUM.get(),
                        AppliedWorkshops.LARGE.get()});
                data.putInt("limit", room.componentLimit());
                window(data, 0, 0, 1);
            }
            case RECOVERY -> {
                data.putBoolean("blank", room.isUnused(player.serverLevel()));
                // Those without a core come first, and his own before the others.
                var choices = others(player, room).sorted(Comparator.<Room, Boolean>comparing(other -> other.core != null).thenComparing(other -> !other.owner.equals(player.getUUID()))).toList();
                int visible = Rows.rooms(extra), start = window(data, page, choices.size(), visible);
                for (int i = start; i < Math.min(start + visible, choices.size()); i++) {
                    Room other = choices.get(i);
                    var entry = new CompoundTag();
                    entry.putUUID("id", other.id);
                    entry.putString("name", other.name.equals(Room.UNNAMED) ? "" : other.name);
                    entry.putInt("machines", other.workshops.stream().mapToInt(group -> group.machines.size()).sum());
                    entry.putInt("groups", other.workshops.size());
                    entry.putIntArray("icons", other.workshops.stream().flatMap(group -> group.machines.stream())
                            .map(machine -> machine.icon.getItem()).distinct().limit(3).mapToInt(Item::getId).toArray());
                    entry.putBoolean("standing", other.core != null);
                    if (!other.owner.equals(player.getUUID())) entry.putString("owner", Teams.name(other.owner));
                    var place = other.core != null ? other.core : other.lastCore;
                    if (place != null) {
                        entry.putString("dimension", place.dimension().location().toString());
                        entry.putString("location", place.pos().toShortString());
                    }
                    entries.add(entry);
                }
            }
            case PATTERNS -> {
                var rows = Rows.of(extra, w);
                int start = window(data, page, w.providers, rows.patterns()) * 9, left = BYTES / 2;
                for (int i = start; i < Math.min(start + rows.patterns() * 9, w.patterns.size()); i++) {
                    var entry = new CompoundTag();
                    icon(entry, w.patterns.get(i), regs, left);
                    left -= entry.sizeInBytes();
                    entries.add(entry);
                }
                machines(data, core, player, w, rows, machineRow);
                if (w.providers == 0 && w.automatic()) {
                    limits(data, core, w, regs);
                    // Most installations bring what feeds them. One that has not done anything yet may be waiting for us.
                    data.putBoolean("unfed", w.bus.isEmpty() && w.machines.stream().anyMatch(machine -> machine.area == null || machine.whole.worked < 0));
                }
            }
            case FACES -> {
                data.putIntArray("faces", w.faces.clone());
                var shown = shown(w);
                int index = window(data, page, shown.size(), 1);
                if (!shown.isEmpty()) preview(data, core, shown.get(index), regs);
                if (data.getBoolean("set")) {
                    var storage = Machine.level(player.serverLevel());
                    TimeBoost.describe(data, storage, shown.get(index), TimeBoost.running(storage));
                    TimeBoost.aims(data, storage, shown.get(index), player.containerMenu.getCarried());
                }
                int shut = data.getBoolean("set") ? shut(w, Machine.level(player.serverLevel())) : 0;
                if (shut != 0) data.putInt("shut", shut);
            }
            case SUPPLIES -> {
                window(data, 0, 0, 1);
                data.putBoolean("crafts", w.crafts());
                data.putBoolean("bus", !w.bus.isEmpty());
                data.putInt("schedule", w.schedule.ordinal());
                data.putBoolean("busOnline", w.busOnline);
                data.putBoolean("sets", !w.machines.isEmpty() && w.machines.stream().allMatch(machine -> machine.area != null));
                var storage = Machine.level(player.serverLevel());
                var grid = core.network().grid();
                int shut = shut(w, storage);
                for (int slot = 0; slot < w.supplies.size(); slot++) {
                    Supply s = w.supplies.get(slot);
                    var entry = resource(s.key, s.amount, regs);
                    entry.putInt("face", s.face);
                    if (s.key != null && ((shut & Routing.inputBit(s.key.getType())) != 0 || !Intake.fits(storage, w, s) && !w.goods.finds(slot))) entry.putBoolean("refused", true);
                    else if (lacks(core, w, slot, storage)) entry.putBoolean("missing", true);
                    entry.putBoolean("craft", s.craft);
                    int kinds = grid == null ? 0 : Feed.kinds(w, slot, grid.getStorageService()).size();
                    if (kinds > 1) entry.putInt("kinds", kinds);
                    entries.add(entry);
                }
            }
        }
        return data;
    }

    /**
     * What there is to be found in the room, from one place on: the slots for the patterns of a workshop, what it is told to keep in stock, its machines, and then the next workshop.
     * The names are up to the client, which reads them in its own language. It asks until there is no next place. By then the room may have changed, so any number will do.
     */
    static CompoundTag scan(CoreBlockEntity core, ServerPlayer player, int from) {
        var data = new CompoundTag();
        var entries = new ListTag();
        data.putString("tab", Tab.SEARCH.name());
        data.putInt("page", from);
        data.put("entries", entries);
        var regs = player.registryAccess();
        var storage = Machine.level(player.serverLevel());
        int start = Math.max(0, from), next = start, place = 0, left = BATCH;
        long since = System.nanoTime();
        for (Workshop w : core.room().workshops) for (int i = 0, slots = w.patterns.size(); i <= slots + w.machines.size(); i++, place++) {
            if (place != next || next > start && (left <= 0 || System.nanoTime() - since > NANOS)) continue;
            next++;
            var entry = new CompoundTag();
            var lists = new LinkedHashMap<String, Collection<AEKey>>();
            if (i < slots) {
                var pattern = WorkshopNetwork.decode(core, w.patterns.get(i));
                if (pattern == null) continue;
                entry.putInt("slot", i);
                lists.put("makes", pattern.getOutputs().stream().map(GenericStack::what).toList());
                lists.put("uses", Arrays.stream(pattern.getInputs()).flatMap(input -> Arrays.stream(input.getPossibleInputs())).map(GenericStack::what).toList());
            } else if (i == slots) {
                // Only what a page shows, or he would look for it in vain.
                if (w.providers == 0 && w.automatic()) rules(entry, "limits", w.limits.stream().map(limit -> limit.key).toList(), regs);
                if (!w.bus.isEmpty()) rules(entry, "supplies", w.supplies.stream().map(rule -> rule.key).toList(), regs);
                if (entry.isEmpty()) continue;
            } else {
                var machine = w.machines.get(i - slots - 1);
                entry.putInt("machine", i - slots - 1);
                entry.putUUID("is", machine.id); // Another one may have that place by the time somebody looks.
                icon(entry, machine.icon, regs);
                name(entry, storage, machine);
                if (machine.loaded(storage)) {
                    var inside = MachineContents.of(storage, machine);
                    var bees = new ListTag();
                    for (var kind : inside.bees.keySet()) bees.add(StringTag.valueOf(Component.Serializer.toJson(kind, regs)));
                    if (!bees.isEmpty()) entry.put("bees", bees);
                    lists.put("upgrades", inside.upgrades.keySet());
                    lists.put("stored", inside.stored.keySet());
                }
            }
            // That there is such a thing matters more than what is written on it.
            if (!names(entry, lists, UnaryOperator.identity(), regs) && !names(entry, lists, AEKey::dropSecondary, regs)) data.putBoolean("partial", true);
            entry.putUUID("id", w.id);
            left -= entry.sizeInBytes();
            entries.add(entry);
        }
        data.putInt("total", place);
        if (next < place) data.putInt("next", next);
        return data;
    }

    /** Each name once: a chest may be full of books that nobody has the room to tell apart. False if there is no room for all the names either. */
    private static boolean names(CompoundTag entry, Map<String, Collection<AEKey>> lists, UnaryOperator<AEKey> as, HolderLookup.Provider regs) {
        int left = PLACE;
        for (var list : lists.entrySet()) {
            var names = new ListTag();
            for (var all = list.getValue().stream().map(as).distinct().map(what -> key(what, regs)).distinct().iterator(); all.hasNext();) {
                var name = all.next();
                if ((left -= name.sizeInBytes()) < 0) return false;
                if (names.isEmpty()) entry.put(list.getKey(), names);
                names.add(name);
            }
        }
        return true;
    }

    private static void rules(CompoundTag entry, String name, List<AEKey> keys, HolderLookup.Provider regs) {
        var list = new ListTag();
        for (int slot = 0; slot < keys.size(); slot++) {
            if (keys.get(slot) == null) continue;
            var rule = new CompoundTag();
            rule.putInt("slot", slot);
            rule.put("key", key(keys.get(slot), regs));
            list.add(rule);
        }
        if (!list.isEmpty()) entry.put(name, list);
    }

    /** The pages about sides: one for each type of machine, as these share their settings, and one for every installation. */
    static List<Machine> shown(Workshop w) {
        var kinds = new LinkedHashMap<Item, Machine>();
        for (Machine machine : w.machines) if (machine.area == null) kinds.putIfAbsent(machine.icon.getItem(), machine);
        return Stream.concat(kinds.values().stream(), w.machines.stream().filter(machine -> machine.area != null)).toList();
    }
    /** Which of those has this one on it. */
    static int page(Workshop w, String id) {
        var pages = shown(w);
        return w.machines.stream().filter(machine -> machine.id.toString().equals(id)).findFirst()
                .map(machine -> IntStream.range(0, pages.size()).filter(i -> pages.get(i) == machine
                        || machine.area == null && pages.get(i).area == null && pages.get(i).icon.is(machine.icon.getItem())).findFirst().orElse(0)).orElse(0);
    }

    /** The machines in view, and what currently stands on the core waiting to be stored. */
    private static void machines(CompoundTag data, CoreBlockEntity core, ServerPlayer player, Workshop w, Rows rows, int requested) {
        int row = Math.clamp(requested, 0, rows.last(w.machines.size()));
        data.putInt("machinePage", row);
        var above = MachineMover.offered(core.getLevel(), core);
        if (core.getLevel().getBlockEntity(above) != null) {
            data.putInt("above", Item.getId(core.getLevel().getBlockState(above).getBlock().asItem()));
        }
        var regs = player.registryAccess();
        var frame = AreaTool.marked(player);
        if (frame != null) {
            var area = area(player, GlobalPos.of(frame.selection().dimension(), frame.selection().main()),
                    Selection.size(frame.selection().box()), frame.verdict().bays());
            area.putInt("units", frame.verdict().machines().size());
            if (frame.verdict().reason() != null) area.putString("reason", Component.Serializer.toJson(frame.verdict().reason(), regs));
            data.put("area", area);
        }
        data.putBoolean("tool", AreaTool.carried(player));
        var storage = Machine.level(player.serverLevel());
        var upgrades = player.getInventory().items.stream().filter(MachineCopy::isUpgrade).toList();
        var list = new ListTag();
        data.put("machines", list);
        int left = BYTES, shut = shut(w, storage);
        var running = TimeBoost.running(storage);
        for (int i = rows.start(row); i < rows.end(row, w.machines.size()); i++) {
            Machine machine = w.machines.get(i);
            var entry = new CompoundTag();
            entry.putUUID("id", machine.id);
            entry.putBoolean("pending", machine.waits());
            if (w.rests()) entry.putBoolean("enough", true);
            if (MachineCopy.improves(storage, machine, upgrades)) entry.putBoolean("improves", true);
            if (machine.asks(storage)) entry.putBoolean("unset", true);
            if (shut != 0 && machine.area != null) entry.putInt("shut", shut);
            var refused = Routing.refused(core, w, machine, 0);
            if (refused != null) {
                var key = refused.toTagGeneric(regs);
                if (key.sizeInBytes() <= 16000) entry.put("refused", key);
                if (machine.area != null && machine.openings(storage).stream().noneMatch(o -> (o.passes & Routing.inputBit(refused.getType())) != 0 && machine.marks.takes(o.spot, refused, false))) entry.putBoolean("closed", true);
            }
            icon(entry, machine.icon, regs, left);
            name(entry, storage, machine);
            MachineContents.describe(entry, storage, machine);
            if (!running.isEmpty()) TimeBoost.describe(entry, storage, machine, running);
            ClickBoost.describe(entry, storage, machine);
            if (machine.draws > 0) entry.putLong("draws", roughly(machine.draws));
            if (2 * machine.lends > machine.draws) entry.putLong("lends", roughly((long) PowerUnit.FE.convertTo(PowerUnit.AE, machine.lends)));
            boolean done = machine.area == null && entry.contains("stored") && entry.getList("stored", Tag.TAG_COMPOUND).isEmpty();
            if (machine.caught != null) entry.put("caught", resource(machine.caught, 0, regs));
            if (stalls(w, machine, storage)) entry.putBoolean("stalled", true);
            else if (w.online && !entry.contains("enough") && !dry(machine) && machine.idle(storage) < (slow(machine) ? SLOW : refused != null ? PATIENT : done ? DONE : BUSY)) entry.putBoolean("busy", true);
            if (machine.area != null) entry.put("area", area(player, machine.area.home(), machine.area.size(), machine.area.bays()));
            var tile = machine.area == null && storage.isLoaded(machine.pos) ? storage.getBlockEntity(machine.pos) : null;
            var copy = tile == null ? null : MachineCopy.of(tile, machine.icon);
            if (copy != null) copy.describe(entry, core, player);
            if (entry.sizeInBytes() > left) for (String detail : List.of("refused", "upgrades", "stored", "copy")) entry.remove(detail);
            left -= entry.sizeInBytes();
            list.add(entry);
        }
    }

    /**
     * The kinds of goods that patterns or supplies are about, while nobody here has a side for them: an installation only takes in what the player has
     * said, and any other machine whatever it has a port for. With nothing to go in nothing is missing. In the bits of {@link Routing#inputBit}.
     */
    private static int shut(Workshop w, ServerLevel storage) {
        if (w.machines.stream().allMatch(machine -> machine.area == null)) return 0;
        var supplied = w.bus.isEmpty() ? Stream.<AEKey>empty() : w.supplies.stream().map(supply -> supply.key).filter(Objects::nonNull);
        int kinds = Stream.concat(w.fed.stream(), supplied).mapToInt(key -> Routing.inputBit(key.getType())).reduce(0, (a, b) -> a | b);
        for (int way : new int[] {1, 4, 16}) if (w.machines.stream().anyMatch(machine -> takes(machine, storage, way))) kinds &= ~way;
        return kinds;
    }
    private static boolean takes(Machine machine, ServerLevel storage, int way) {
        if (machine.area != null) return machine.marks.names(way);
        return !machine.loaded(storage) || machine.openings(storage).stream().anyMatch(o -> (o.open[o.face] & (way == 1 ? 1 | Opening.EXTRA : way)) != 0);
    }

    /** What somebody called it on an anvil. Blocks that know nothing of names keep it all the same. */
    private static void name(CompoundTag entry, ServerLevel storage, Machine machine) {
        var tile = storage.isLoaded(machine.main()) ? storage.getBlockEntity(machine.main()) : null;
        if (tile == null) return;
        var name = tile instanceof Nameable named && named.hasCustomName() ? named.getCustomName() : tile.components().get(DataComponents.CUSTOM_NAME);
        if (name != null) entry.putString("called", name.getString(64));
    }

    /** Two digits tell who takes the most, and seldom change: every change sends the whole page again. */
    static long roughly(long amount) {
        long unit = 1;
        while (amount / unit >= 100) unit *= 10;
        return (amount + unit / 2) / unit * unit;
    }

    /** A box in the world. Its dimension is only worth naming to a player who is in another one. */
    private static CompoundTag area(ServerPlayer player, GlobalPos where, Vec3i size, int bays) {
        var tag = new CompoundTag();
        tag.putIntArray("size", new int[] {size.getX(), size.getY(), size.getZ()});
        tag.putInt("bays", bays);
        tag.putString("location", where.pos().toShortString());
        if (where.dimension() != player.level().dimension()) tag.putString("dimension", where.dimension().location().toString());
        return tag;
    }

    /** The stock comes from AE2's own count, made at most once a tick however many ask. Without a limit nobody asks. */
    private static void limits(CompoundTag data, CoreBlockEntity core, Workshop w, HolderLookup.Provider regs) {
        var grid = core.network().grid();
        boolean any = w.limits.stream().anyMatch(limit -> limit.key != null);
        var stock = grid == null || !any ? null : grid.getStorageService().getCachedInventory();
        var list = new ListTag();
        data.put("limits", list);
        for (Limit limit : w.limits) {
            var entry = resource(limit.key, limit.amount, regs);
            if (limit.key != null && stock != null) entry.putLong("have", stock.get(limit.key));
            list.add(entry);
        }
    }

    /**
     * Which workshop is at work and which one rests tells where a line is held up: 0 for one that rests, 1 for one at work that could do with more, and
     * 2 for one that has all it can do, where another machine would help. A hive that nobody feeds may take minutes for one comb.
     */
    private static int load(Workshop w, ServerLevel storage) {
        if (!w.online) return 0;
        long now = storage.getGameTime(), alone = w.supplies.stream().allMatch(rule -> rule.key == null) ? SLOW : PATIENT;
        long working = w.machines.stream().filter(machine -> machine.idle(storage) < (w.automatic() ? w.rests() ? 0 : machine.area != null ? alone : PATIENT
                : slow(machine) ? SLOW : machine.queues().stream().anyMatch(part -> part.asked(now)) ? PATIENT : BUSY)).count();
        return working == 0 ? 0 : (w.automatic() ? working == w.machines.size() : now < w.crowded) ? 2 : 1;
    }
    /** Some take minutes for one item, and some use it up at once. But whoever goes on taking power is at work. */
    private static boolean slow(Machine machine) { return machine.draws > 0; }
    private static boolean dry(Machine machine) { return machine.flat && machine.draws == 0; }
    private static boolean stalls(Workshop w, Machine machine, ServerLevel storage) { return w.online && !dry(machine) && machine.stalls(storage.getGameTime()); }

    /** A machine has room for it, but the network has none left and is not making any. */
    private static boolean lacks(CoreBlockEntity core, Workshop w, int slot, ServerLevel storage) {
        var rule = w.supplies.get(slot);
        return rule.key != null && !w.rests() && storage.getGameTime() < rule.missingUntil && !core.network().supplyOrdered(w, slot);
    }

    /** Names a resource. */
    private static CompoundTag resource(@Nullable AEKey what, long amount, HolderLookup.Provider regs) {
        var entry = new CompoundTag();
        if (what == null) return entry;
        entry.put("key", key(what, regs));
        entry.putLong("amount", amount);
        return entry;
    }
    /** One stuffed with data goes by its plain name: the page is only read, and has to fit a packet. So does one that nobody could save, such as a box with more in a slot than any item may have. */
    static CompoundTag key(AEKey what, HolderLookup.Provider regs) {
        try {
            var key = what.toTagGeneric(regs);
            if (key.sizeInBytes() <= 4000) return key;
        } catch (RuntimeException unwritable) {
            // Its name is all there is to say.
        }
        return what.dropSecondary().toTagGeneric(regs);
    }

    /** The real block state and orientation, plus the sides that currently expose each resource. No machine data. */
    private static void preview(CompoundTag data, CoreBlockEntity core, Machine machine, HolderLookup.Provider regs) {
        if (machine.area != null) {
            data.putBoolean("set", true);
            icon(data, machine.icon, regs);
            name(data, Machine.level((ServerLevel) core.getLevel()), machine);
            sides(data, Machine.level((ServerLevel) core.getLevel()), machine);
            return;
        }
        var state = Block.byItem(machine.icon.getItem()).defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) && machine.front.getAxis().isHorizontal()) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, machine.front);
        }
        var level = Machine.level((ServerLevel) core.getLevel());
        if (level.isLoaded(machine.pos) && !level.isEmptyBlock(machine.pos)) {
            state = level.getBlockState(machine.pos);
            data.putIntArray("open", machine.openings(level).getFirst().open.clone());
        }
        icon(data, machine.icon, regs);
        name(data, level, machine);
        data.put("state", NbtUtils.writeBlockState(state));
        data.putIntArray("sides", IntStream.range(0, 6).map(i -> machine.side(i).ordinal()).toArray());
    }

    /** What the player can set in an installation. It may have thousands of blocks, so they are only looked at once a second, and only for this. */
    private static void sides(CompoundTag data, ServerLevel level, Machine set) {
        data.putUUID("setId", set.id);
        data.putIntArray("size", new int[] {set.area.size().getX(), set.area.size().getY(), set.area.size().getZ()});
        if (set.asks(level)) data.putBoolean("unset", true);
        if (SoulBoost.SOULS) SoulBoost.rates(data);
        if (set.sides == null || level.getGameTime() >= set.sidesUntil) {
            set.sidesUntil = level.getGameTime() + 20;
            set.sides = new CompoundTag();
            set.sides.put("ports", ports(level, set));
            set.sides.put("stands", SetModel.stands(level, set));
            if (SoulBoost.SOULS) set.sides.put("boosts", SoulBoost.blocks(level, set));
            ClickBoost.blocks(set.sides, level, set);
        }
        for (String list : set.sides.getAllKeys()) data.put(list, set.sides.get(list));
    }

    /** The main block comes first. One that has lost its ports is still listed for what was said about it. */
    private static ListTag ports(ServerLevel level, Machine set) {
        var blocks = new LinkedHashMap<Integer, int[][]>();
        for (Opening o : set.openings(level)) {
            int[][] block = blocks.computeIfAbsent(Area.place(o.pos.subtract(set.pos)), place -> new int[3][6]);
            block[0][o.side.ordinal()] = o.offers;
            block[2][o.side.ordinal()] = o.passes;
        }
        set.marks.forEach((side, marks) -> blocks.computeIfAbsent(side >> 3, place -> new int[3][6])[1][side & 7] = marks);
        // There is only room for so many on a page, and pipes matter least.
        for (int place : blocks.keySet().stream().toList()) {
            BlockPos pos = set.pos.offset(Area.spot(place));
            if (level.isLoaded(pos) && AreaRules.carries(level.getBlockState(pos))) blocks.putLast(place, blocks.get(place));
        }
        var list = new ListTag();
        int[] left = {BYTES / 2};
        blocks.entrySet().stream().limit(PORTS).forEach(block -> {
            var entry = new CompoundTag();
            entry.putInt("at", block.getKey());
            entry.putIntArray("offers", block.getValue()[0]);
            entry.putIntArray("marks", block.getValue()[1]);
            entry.putIntArray("passes", block.getValue()[2]);
            var only = new ListTag();
            for (int side = 0; side < 6 && left[0] > 0; side++) for (AEKey what : set.marks.only(block.getKey() << 3 | side)) {
                var one = new CompoundTag();
                one.putInt("side", side);
                one.put("key", key(what, level.registryAccess()));
                only.add(one);
            }
            if (!only.isEmpty() && (left[0] -= only.sizeInBytes()) > 0) entry.put("only", only);
            list.add(entry);
        });
        return list;
    }

    /** Scroll window: returns the first visible row and records how far the client may scroll. */
    private static int window(CompoundTag data, int requested, int count, int visible) {
        int last = Math.max(0, count - visible);
        int first = Math.clamp(requested, 0, last);
        data.putInt("page", first);
        data.putInt("last", last);
        return first;
    }

    /** "name" is empty for an unnamed workshop; the client then names it after "namesake" in its own language. */
    private static CompoundTag summary(CoreBlockEntity core, Workshop w, HolderLookup.Provider regs) {
        var entry = new CompoundTag();
        if (!w.machines.isEmpty()) icon(entry, w.machines.getFirst().icon, regs);
        entry.putUUID("id", w.id);
        entry.putString("name", w.name);
        entry.putInt("namesake", Item.getId(w.namesake));
        // Several of them with the same machines would all look the same.
        if (w.name.isEmpty() && w.namesake != Items.AIR && core.room().workshops.stream().anyMatch(other -> other != w && other.name.isEmpty() && other.namesake == w.namesake)
                && mark(w, core.getLevel()) instanceof AEKey mark) entry.put("mark", resource(mark, 0, regs));
        entry.putInt("machines", w.machines.size());
        entry.putInt("rows", w.providers);
        if (w.advanced > 0) entry.putInt("advanced", w.advanced);
        entry.putInt("online", w.onlineRows);
        entry.putBoolean("blocking", w.blocking);
        entry.putBoolean("blank", w.isBlank());
        entry.putBoolean("removable", w.isRemovable());
        if (w.providers == 0 && w.automatic()) entry.putBoolean("running", w.online);
        var storage = Machine.level((ServerLevel) core.getLevel());
        int load = load(w, storage);
        if (load > 0) entry.putInt("busy", load);
        if (w.machines.stream().anyMatch(machine -> machine.flat && machine.draws == 0 && machine.idle(storage) >= BUSY)) entry.putBoolean("flat", true);
        if (w.machines.stream().anyMatch(machine -> machine.asks(storage))) entry.putBoolean("unset", true);
        int shut = shut(w, storage);
        if (shut != 0) entry.putInt("shut", shut);
        if (w.machines.stream().anyMatch(machine -> stalls(w, machine, storage))) entry.putBoolean("stalled", true);
        w.machines.stream().map(machine -> machine.caught).filter(Objects::nonNull).findFirst().ifPresent(key -> entry.put("caught", resource(key, 0, regs)));
        if (w.busOnline) IntStream.range(0, w.supplies.size()).filter(slot -> lacks(core, w, slot, storage)).findFirst()
                .ifPresent(slot -> entry.put("missing", resource(w.supplies.get(slot).key, 0, regs)));
        var stuck = new ListTag();
        Routing.stuck(core, w).stream().limit(STUCK).forEach(stack -> stuck.add(resource(stack.what(), stack.amount(), regs)));
        if (!stuck.isEmpty()) entry.put("stuck", stuck);
        w.machines.stream().filter(machine -> !slow(machine)).map(machine -> Routing.refused(core, w, machine, PATIENT)).filter(Objects::nonNull)
                .findFirst().ifPresent(key -> entry.put("waiting", resource(key, 0, regs)));
        return entry;
    }

    /** What tells a workshop from another one: what it makes first, or else what it is fed with. */
    private static @Nullable AEKey mark(Workshop w, Level level) {
        if (w.providers > 0) for (ItemStack stack : w.patterns) {
            var pattern = stack.isEmpty() ? null : PatternDetailsHelper.decodePattern(stack, level);
            if (pattern != null) return pattern.getPrimaryOutput().what();
        }
        return Stream.concat(w.limits.stream().map(limit -> limit.key), w.supplies.stream().map(rule -> rule.key)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    static void icon(CompoundTag entry, ItemStack stack, HolderLookup.Provider regs) { icon(entry, stack, regs, BYTES); }
    private static void icon(CompoundTag entry, ItemStack stack, HolderLookup.Provider regs, int left) {
        if (stack.isEmpty()) return;
        var tag = stack.save(regs);
        if (tag.sizeInBytes() > Math.min(24000, left)) {
            entry.putBoolean("large", true);
            tag = new ItemStack(stack.getItem()).save(regs);
        }
        entry.put("icon", tag);
    }
}
