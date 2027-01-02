package dev.appliedworkshops;

import appeng.api.config.SchedulingMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/** Per-save room registry. A core's item data is a reference, never a second asset store. */
public final class RoomStore extends SavedData {
    private static final String FILE = "appliedworkshops_rooms";
    private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();
    private static final Codec<List<GlobalPos>> SENT = GlobalPos.CODEC.listOf();
    private final Map<UUID, Room> rooms = new LinkedHashMap<>();
    // Never turn an unresolvable mod item or key into an empty slot on the next save.
    private final List<CompoundTag> quarantined = new ArrayList<>();
    /** That of the save which the quarantined ones are from. */
    private int quarantinedFormat = 1;
    /** The moves this index has taken in, see {@link MoveJournal}. */
    final Set<Long> moves = new HashSet<>();
    long lastMove;
    /** False if a version that knows no such numbers wrote the file last. */
    boolean numbered = true;
    /** Players who may have exchanged something with the rooms since this was saved last. */
    final Set<UUID> users = new HashSet<>();
    private static final Factory<RoomStore> FACTORY = new Factory<>(RoomStore::new, RoomStore::read);
    public static RoomStore get(ServerLevel level) {
        var server = level.getServer();
        var storage = server.overworld().getDataStorage();
        var store = storage.get(FACTORY, FILE);
        if (store != null) return store;
        // Vanilla treats a read exception as a missing file. Fail closed instead of writing an empty registry.
        var path = file(server);
        if (!java.nio.file.Files.notExists(path))
            throw new IllegalStateException("Unreadable machine room registry; refusing to overwrite " + path);
        store = new RoomStore();
        storage.set(FILE, store);
        return store;
    }
    static java.nio.file.Path file(MinecraftServer server) {
        return server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/" + FILE + ".dat");
    }
    public @Nullable Room byId(UUID id) { return rooms.get(id); }
    Collection<Room> all() { return rooms.values(); }
    public List<Room> owned(UUID owner) {
        return rooms.values().stream().filter(r -> r.owner.equals(owner)).toList();
    }
    // A missing integration can prevent decoding a room while its physical core is still breakable.
    // Clear only that exact attachment, leaving the undecodable assets and the dropped key intact.
    void detachQuarantined(UUID id, UUID binding, GlobalPos here) {
        var position = GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, here).getOrThrow();
        for (var raw : quarantined) {
            if (raw.hasUUID("Id") && id.equals(raw.getUUID("Id"))
                    && raw.hasUUID("Binding") && binding.equals(raw.getUUID("Binding"))
                    && position.equals(raw.get("Core"))) {
                raw.remove("Core");
                setDirty();
                return;
            }
        }
    }
    boolean isQuarantined(UUID id) {
        return quarantined.stream().anyMatch(raw -> raw.hasUUID("Id") && id.equals(raw.getUUID("Id")));
    }
    /** Never heard of. A room that cannot be read is not unknown, and if one has lost even its number, it could be any. */
    boolean unknown(UUID id) {
        return !rooms.containsKey(id) && quarantined.stream().allMatch(raw -> raw.hasUUID("Id") && !id.equals(raw.getUUID("Id")));
    }
    /** Rising even if the clock is turned back. */
    long nextMove() { return lastMove = Math.max(lastMove + 1, System.currentTimeMillis()); }
    public void markDirty() { setDirty(); }
    /**
     * Vanilla also saves players without the world: each as soon as he leaves, and all of them on /reload and when the
     * server stops, which can hang before it gets to the world. If the index stayed behind, a crash would lose what was put
     * into the rooms and double what was taken out.
     */
    static void playerSaved(ServerPlayer player) {
        var server = player.server;
        ServerLevel level = server.overworld();
        // An ordinary save gets to the index by itself.
        if (!server.isSameThread() || level.noSave || server.isCurrentlySaving() && !server.isStopped()) return;
        var store = level.getDataStorage().get(FACTORY, FILE);
        if (store == null || !store.users.contains(player.getUUID())) return;
        MoveSaver.saveNow(server);
    }
    /**
     * What hangs on the mouse when somebody leaves falls to the ground, and so does what lies in his crafting grid. Vanilla sees to that after he has
     * been saved. But with the index he is saved once more, with it in his bag, and there would be two of it. So it has to fall first, and is saved there.
     */
    static void playerLeaves(ServerPlayer player) {
        var store = player.server.overworld().getDataStorage().get(FACTORY, FILE);
        if (store == null || !store.users.contains(player.getUUID())) return;
        if (player.containerMenu != player.inventoryMenu) player.doCloseContainer();
        player.inventoryMenu.removed(player);
    }
    /** When the server stops, vanilla shows everybody the door but skips every other one, and whatever that one holds is gone. So it comes back into his bag before. */
    static void serverStops(MinecraftServer server) {
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) if (player.containerMenu instanceof CoreMenu) player.doCloseContainer();
    }
    void add(Room room) {
        if (rooms.putIfAbsent(room.id, room) != null) throw new IllegalStateException("Duplicate room " + room.id);
        setDirty();
    }
    void discard(Room room) {
        if (room.core != null || room.energy != 0) throw new IllegalStateException("Room still in use");
        rooms.remove(room.id, room);
        setDirty();
    }
    @Override public void save(java.io.File file, Provider lookup) {
        MoveSaver.beforeIndex();
        if (isDirty()) users.clear();
        super.save(file, lookup);
    }
    /**
     * Versions that only read format 1 know nothing of installations, surges and machines with a queue of their own, and those that read 2 nothing
     * of what has been set for single blocks of an installation, not even while that is out in the world. Those that read 3 know no clickers. They would
     * drop it without a word, so such a save is marked: an older version then refuses to start and leaves the file alone. Those that read 4 would take the rows of Advanced AE for AE2's, and bring
     * in on any side what is still in line for a certain one.
     */
    private static int format(Machine m) {
        return !m.kept.isEmpty() || m.boosts.stream().anyMatch(boost -> !boost.clicker.isEmpty()) ? 4 : m.installed() > m.surges || !m.marks.isEmpty() ? 3 : m.area != null || m.surges > 0 || m.waits() ? 2 : 1;
    }
    private static int format(Room room) {
        return room.workshops.stream().anyMatch(w -> w.advanced > 0 || w.machines.stream().anyMatch(m -> m.queues().stream().anyMatch(part -> !part.sides.isEmpty()))) ? 5 : !room.away.isEmpty() ? 3 : room.workshops.stream().flatMap(w -> w.machines.stream()).mapToInt(RoomStore::format).max().orElse(1);
    }
    @Override public CompoundTag save(CompoundTag tag, Provider lookup) {
        tag.putInt("Format", Math.max(quarantinedFormat, rooms.values().stream().mapToInt(RoomStore::format).max().orElse(1)));
        ListTag entries = new ListTag();
        for (Room room : rooms.values()) {
            CompoundTag r = new CompoundTag();
            r.putUUID("Id", room.id);
            r.putUUID("Owner", room.owner);
            r.putUUID("Binding", room.binding);
            if (room.core != null) r.put("Core", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, room.core).getOrThrow());
            if (room.lastCore != null) r.put("LastCore", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, room.lastCore).getOrThrow());
            r.putString("Name", room.name);
            r.putLong("Edition", room.edition);
            r.putLong("Energy", room.energy);
            if (room.souls > 0) r.putInt("Souls", room.souls);
            ListTag cards = new ListTag();
            // Older versions know of five slots or six, and leave a room alone that has more. They would lose what is in a bus.
            int slots = room.workshops.stream().anyMatch(w -> w.crafts() || w.fuzzy()) ? 7 : room.upgrades.getLast().isEmpty() ? 5 : 6;
            for (int i = 0; i < slots; i++) {
                ItemStack card = i < room.upgrades.size() ? room.upgrades.get(i) : ItemStack.EMPTY;
                // A configured component limit can exceed the item's vanilla stack size.
                CompoundTag entry = new CompoundTag();
                if (!card.isEmpty()) {
                    entry.put("Kind", card.copyWithCount(1).save(lookup));
                    entry.putInt("Installed", card.getCount());
                }
                cards.add(entry);
            }
            r.put("Upgrades", cards);
            ListTag groups = new ListTag();
            for (Workshop w : room.workshops) groups.add(writeWorkshop(w, lookup));
            r.put("Workshops", groups);
            if (!room.away.isEmpty()) {
                var away = new ListTag();
                room.away.forEach((there, left) -> {
                    var entry = (CompoundTag) GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, there).getOrThrow();
                    entry.putIntArray("Marks", left.sides());
                    if (!left.only().isEmpty()) entry.put("Only", left.only());
                    away.add(entry);
                });
                r.put("Away", away);
            }
            // An older version drops these. It has nobody to give them to, and what the installations are set to themselves is with them.
            if (!room.known.isEmpty()) {
                var shapes = new ListTag();
                room.known.forEach((like, said) -> {
                    var entry = new CompoundTag();
                    entry.putUUID("Workshop", like.workshop());
                    entry.putUUID("Shape", like.shape());
                    write(said, entry, lookup);
                    shapes.add(entry);
                });
                r.put("Shapes", shapes);
            }
            entries.add(r);
        }
        for (var raw : quarantined) entries.add(raw.copy());
        tag.put("Rooms", entries);
        tag.putLongArray("Moves", List.copyOf(moves));
        tag.putLong("LastMove", lastMove);
        return tag;
    }
    /** A machine the way the index lists it. */
    static CompoundTag writeMachine(Machine machine, Provider lookup) {
        var alone = new Workshop("");
        alone.machines.add(machine);
        return writeWorkshop(alone, lookup).getList("Machines", Tag.TAG_COMPOUND).getCompound(0);
    }
    static Machine readMachine(CompoundTag machine, Provider lookup) {
        var tag = new CompoundTag();
        tag.putUUID("Id", net.minecraft.Util.NIL_UUID);
        var machines = new ListTag();
        machines.add(machine);
        tag.put("Machines", machines);
        return readWorkshop(tag, lookup).machines.getFirst();
    }
    private static CompoundTag writeWorkshop(Workshop w, Provider lookup) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", w.id);
        tag.putString("Name", w.name);
        if (w.namesake != Items.AIR) tag.putString("Namesake", BuiltInRegistries.ITEM.getKey(w.namesake).toString());
        tag.putInt("Providers", w.providers);
        if (w.advanced > 0) tag.putInt("Advanced", w.advanced);
        tag.putBoolean("Blocking", w.blocking);
        if (w.schedule != SchedulingMode.DEFAULT) tag.putString("Schedule", w.schedule.name());
        tag.putIntArray("Faces", w.faces);
        tag.put("Bus", w.bus.saveOptional(lookup));
        ListTag cards = new ListTag();
        for (var card : w.cards) cards.add(card.saveOptional(lookup));
        tag.put("Cards", cards);
        ListTag patterns = new ListTag();
        for (int i = 0; i < w.patterns.size(); i++) {
            var stack = w.patterns.get(i);
            if (stack.isEmpty()) continue;
            var entry = new CompoundTag();
            entry.putInt("Index", i);
            entry.put("Stack", Workshop.lost(stack) instanceof CompoundTag saved ? saved : stack.save(lookup));
            patterns.add(entry);
        }
        tag.put("Patterns", patterns);
        ListTag machines = new ListTag();
        for (var m : w.machines) {
            CompoundTag machine = new CompoundTag();
            machine.putUUID("Id", m.id);
            machine.putLong("Pos", m.pos.asLong());
            machine.putInt("Front", m.front.get3DDataValue());
            machine.put("Icon", m.icon.saveOptional(lookup));
            if (m.area != null) machine.put("Area", m.area.save());
            if (m.surges > 0) machine.putInt("Surges", m.surges);
            if (m.installed() > m.surges) machine.putIntArray("SurgesInside", m.boosts.stream().filter(boost -> boost != m && boost.surges > 0)
                    .mapToInt(boost -> Area.place(boost.at.subtract(m.pos)) << 3 | boost.surges).toArray());
            var clickers = new ListTag();
            for (var boost : m.boosts) {
                if (boost.clicker.isEmpty()) continue;
                var entry = new CompoundTag();
                entry.putInt("At", Area.place(boost.at.subtract(m.pos)));
                entry.put("Clicker", boost.clicker.save(lookup));
                Transit.write(boost, entry, lookup);
                clickers.add(entry);
            }
            for (var entry : m.kept) clickers.add(entry.copy());
            if (!clickers.isEmpty()) machine.put("Clickers", clickers);
            write(m.marks, machine, lookup);
            Transit.write(m, machine, lookup);
            machines.add(machine);
        }
        tag.put("Machines", machines);
        ListTag supplies = new ListTag();
        for (var s : w.supplies) {
            CompoundTag supply = new CompoundTag();
            if (s.key != null) supply.put("Key", s.key.toTagGeneric(lookup));
            supply.putInt("Face", s.face);
            supply.putLong("Amount", s.amount);
            supply.putBoolean("Craft", s.craft);
            supplies.add(supply);
        }
        tag.put("Supplies", supplies);
        ListTag limits = new ListTag();
        for (int i = 0; i < w.limits.size(); i++) {
            var limit = w.limits.get(i);
            if (limit.key == null) continue;
            CompoundTag entry = new CompoundTag();
            entry.putInt("Index", i);
            entry.put("Key", limit.key.toTagGeneric(lookup));
            entry.putLong("Amount", limit.amount);
            limits.add(entry);
        }
        if (!limits.isEmpty()) tag.put("Limits", limits);
        if (!w.sent.isEmpty()) tag.put("Sent", SENT.encodeStart(NbtOps.INSTANCE, w.sent).getOrThrow());
        Transit.write(w, tag, lookup);
        return tag;
    }
    private static void write(Marks marks, CompoundTag to, Provider lookup) {
        if (!marks.isEmpty()) to.putIntArray("Marks", marks.save());
        var only = marks.save(lookup);
        if (!only.isEmpty()) to.put("Only", only);
    }
    private static void read(Marks marks, CompoundTag from, Provider lookup) {
        marks.load(from.getIntArray("Marks"));
        marks.load(from.getList("Only", Tag.TAG_COMPOUND), lookup);
    }
    static ListTag writeResources(List<GenericStack> stacks, Provider lookup) {
        ListTag result = new ListTag();
        for (var stack : stacks) result.add(GenericStack.writeTag(lookup, stack));
        return result;
    }
    static void readResources(ListTag list, List<GenericStack> result, Provider lookup) {
        for (int i = 0; i < list.size(); i++) {
            GenericStack stack = GenericStack.readTag(lookup, list.getCompound(i));
            if (stack == null) throw new IllegalStateException("Unresolved in-flight resource; restore required mods");
            result.add(stack);
        }
    }
    static RoomStore read(CompoundTag data, Provider lookup) {
        var store = new RoomStore();
        int format = data.getInt("Format");
        if (format < 1 || format > 5 || !data.contains("Rooms", Tag.TAG_LIST))
            throw new IllegalArgumentException("Unknown machine room save format");
        ListTag entries = data.getList("Rooms", Tag.TAG_COMPOUND);
        if (entries.size() != ((ListTag)data.get("Rooms")).size())
            throw new IllegalArgumentException("Invalid room list");
        for (int i = 0; i < entries.size(); ++i) {
            var t = entries.getCompound(i);
            try {
                var r = new Room(t.getUUID("Id"), t.getUUID("Owner"), t.getUUID("Binding"));
                if (t.contains("Core")) r.core = GlobalPos.CODEC.parse(NbtOps.INSTANCE, t.get("Core")).getOrThrow();
                if (t.contains("LastCore")) r.lastCore = GlobalPos.CODEC.parse(NbtOps.INSTANCE, t.get("LastCore")).result().orElse(null);
                r.name = t.getString("Name");
                // An older version cannot tell. What the core still has from before that is out of date.
                r.edition = t.contains("Edition") ? t.getLong("Edition") : System.currentTimeMillis();
                r.energy = t.getLong("Energy");
                r.souls = t.getInt("Souls");
                var cards = t.getList("Upgrades", Tag.TAG_COMPOUND);
                if (cards.size() > 7) throw new IllegalArgumentException("Saved by a newer version");
                for (int j = 0; j < Math.min(cards.size(), r.upgrades.size()); j++) {
                    var entry = cards.getCompound(j);
                    if (entry.contains("Kind")) {
                        int installed = entry.getInt("Installed");
                        if (installed < 1 || installed > (j < 3 ? 1024 : 1)) throw new IllegalArgumentException("Invalid upgrade count");
                        r.upgrades.set(j, readItem(lookup, entry.getCompound("Kind")).copyWithCount(installed));
                    } else r.upgrades.set(j, readItem(lookup, entry));
                }
                var groups = t.getList("Workshops", Tag.TAG_COMPOUND);
                for (int j = 0; j < groups.size(); j++) r.workshops.add(readWorkshop(groups.getCompound(j), lookup));
                settle(r, groups, Workshop.CRAFTING, "Craft");
                settle(r, groups, Workshop.FUZZY, "Fuzzy");
                var away = t.getList("Away", Tag.TAG_COMPOUND);
                for (int j = 0; j < away.size(); j++) {
                    var entry = away.getCompound(j);
                    GlobalPos.CODEC.parse(NbtOps.INSTANCE, entry).result().ifPresent(there -> r.away.put(there, new Marks.Left(entry.getIntArray("Marks"), entry.getList("Only", Tag.TAG_COMPOUND))));
                }
                for (var raw : t.getList("Shapes", Tag.TAG_COMPOUND)) {
                    var entry = (CompoundTag) raw;
                    if (!entry.hasUUID("Workshop") || !entry.hasUUID("Shape")) continue;
                    var said = new Marks();
                    read(said, entry, lookup);
                    r.remember(new Room.Known(entry.getUUID("Workshop"), entry.getUUID("Shape")), said);
                }
                store.add(r);
                int kept = r.workshops.stream().flatMap(w -> w.machines.stream()).mapToInt(m -> m.kept.size()).sum();
                long lost = r.workshops.stream().flatMap(w -> w.patterns.stream()).filter(stack -> Workshop.lost(stack) != null).count();
                if (lost > 0) LOG.warn("{} patterns in room {} cannot be read. They are kept until their mod is back", lost, r.id);
                if (kept > 0) LOG.warn("{} clickers in room {} cannot be read. They do nothing, and are kept until their mod is back", kept, r.id);
            } catch (RuntimeException unresolved) {
                store.quarantined.add(t.copy());
                store.quarantinedFormat = format;
                LOG.error("Room {} left intact but offline. Restore its dependencies and restart.", i, unresolved);
            }
        }
        store.numbered = data.contains("Moves", Tag.TAG_LONG_ARRAY);
        for (long move : data.getLongArray("Moves")) store.moves.add(move);
        store.lastMove = data.getLong("LastMove");
        store.setDirty(false);
        return store;
    }
    /** The core used to take one card of each kind for all of its workshops. It goes into the first bus that has made use of it. */
    private static void settle(Room r, ListTag groups, int kind, String mark) {
        for (int i = 0; i < groups.size() && !r.upgrades.get(Room.CARDS + kind).isEmpty(); i++) {
            var w = r.workshops.get(i);
            var supplies = groups.getCompound(i).getList("Supplies", Tag.TAG_COMPOUND);
            if (!older(groups.getCompound(i)) || w.bus.isEmpty() || supplies.stream().noneMatch(rule -> marked((CompoundTag) rule, mark))) continue;
            w.cards.set(kind, r.upgrades.set(Room.CARDS + kind, ItemStack.EMPTY));
        }
    }
    /** From before there were any cards in a bus. */
    private static boolean older(CompoundTag workshop) { return !workshop.contains("Cards"); }
    private static boolean marked(CompoundTag supply, String mark) { return supply.contains("Key") && supply.getBoolean(mark); }
    static ItemStack readItem(Provider lookup, CompoundTag data) {
        if (data.isEmpty()) return ItemStack.EMPTY;
        return ItemStack.CODEC.parse(lookup.createSerializationContext(NbtOps.INSTANCE), data).getOrThrow();
    }
    /** Nothing at all if that cannot be read, and an empty stack if there is none. */
    static Optional<ItemStack> known(Provider lookup, CompoundTag data) {
        return data.isEmpty() ? Optional.of(ItemStack.EMPTY) : ItemStack.CODEC.parse(lookup.createSerializationContext(NbtOps.INSTANCE), data).result();
    }
    private static Workshop readWorkshop(CompoundTag tag, Provider lookup) {
        var w = new Workshop(tag.getUUID("Id"), tag.getString("Name"));
        w.resize(tag.getInt("Providers"));
        w.advanced = Math.clamp(tag.getInt("Advanced"), 0, w.providers);
        w.blocking = tag.getBoolean("Blocking");
        for (var mode : SchedulingMode.values()) if (mode.name().equals(tag.getString("Schedule"))) w.schedule = mode;
        int[] faces = tag.getIntArray("Faces");
        if (faces.length == 6) System.arraycopy(faces, 0, w.faces, 0, 6);
        w.bus = readItem(lookup,tag.getCompound("Bus"));
        var cards = tag.getList("Cards", Tag.TAG_COMPOUND);
        for (int i = 0; i < cards.size(); i++) w.cards.set(i, readItem(lookup, cards.getCompound(i)));
        var patterns = tag.getList("Patterns", Tag.TAG_COMPOUND);
        for (int i = 0; i < patterns.size(); i++) {
            var p = patterns.getCompound(i);
            // Without its mod it cannot be used, but everything else in here can.
            w.patterns.set(p.getInt("Index"), known(lookup, p.getCompound("Stack")).orElseGet(() -> Workshop.lost(p.getCompound("Stack"))));
        }
        var machines = tag.getList("Machines", Tag.TAG_COMPOUND);
        for (int i = 0; i < machines.size(); i++) {
            var m = machines.getCompound(i);
            var machine = new Machine(m.getUUID("Id"), BlockPos.of(m.getLong("Pos")),
                    Direction.from3DDataValue(m.getInt("Front")), readItem(lookup,m.getCompound("Icon")),
                    m.contains("Area") ? Area.load(m.getCompound("Area")) : null);
            machine.surges = m.getInt("Surges");
            for (int inside : m.getIntArray("SurgesInside")) machine.boost(machine.pos.offset(Area.spot(inside >> 3))).surges = inside & 7;
            for (var raw : m.getList("Clickers", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) raw;
                var at = machine.pos.offset(Area.spot(entry.getInt("At")));
                var clicker = known(lookup, entry.getCompound("Clicker"));
                var wand = known(lookup, entry.getCompound("Wand"));
                // Only a part of what makes it faster, so nothing else has to wait for that. There may be another one in its place by now.
                if (clicker.isEmpty() || wand.isEmpty() || machine.boosts.stream().anyMatch(one -> one.at.equals(at) && !one.clicker.isEmpty())) {
                    machine.kept.add(entry.copy());
                    continue;
                }
                var boost = machine.boosts.stream().filter(one -> one.at.equals(at)).findFirst().orElseGet(() -> machine.boost(at));
                boost.clicker = clicker.get();
                boost.wand = wand.get();
                if (!boost.wand.isEmpty()) boost.put = entry.getUUID("Put");
            }
            if (machine.boosts.stream().anyMatch(boost -> boost.surges < 0 || boost.surges > SoulBoost.MAX || !machine.box().isInside(boost.at)))
                throw new IllegalArgumentException("Invalid surges or clickers");
            read(machine.marks, m, lookup);
            Transit.read(machine, m, lookup);
            w.machines.add(machine);
        }
        var namesake = ResourceLocation.tryParse(tag.getString("Namesake"));
        if (namesake != null) w.namesake = BuiltInRegistries.ITEM.get(namesake); // Air if its mod is gone.
        w.adoptName(); // Rooms saved before names were settled.
        var supplies = tag.getList("Supplies", Tag.TAG_COMPOUND);
        // It used to be off for each of them until the player said otherwise.
        boolean chosen = !older(tag) || supplies.stream().anyMatch(rule -> marked((CompoundTag) rule, "Craft"));
        for (int i = 0; i < supplies.size(); i++) {
            var entry = supplies.getCompound(i);
            var s = w.supplies.get(i);
            if (entry.contains("Key")) s.key = Objects.requireNonNull(AEKey.fromTagGeneric(lookup, entry.getCompound("Key")), "Unresolved supply key");
            if (s.key != null) s.face = entry.getInt("Face"); // They used to start out with the front.
            s.amount = entry.getLong("Amount");
            s.craft = s.key == null || !chosen || entry.getBoolean("Craft");
        }
        for (var raw : tag.getList("Limits", Tag.TAG_COMPOUND)) {
            // Only a setting: once its mod is gone nothing makes that product any more.
            var entry = (CompoundTag) raw;
            int index = entry.getInt("Index");
            var key = AEKey.fromTagGeneric(lookup, entry.getCompound("Key"));
            if (key == null || index < 0 || index >= w.limits.size()) continue;
            w.limits.get(index).key = key;
            w.limits.get(index).amount = entry.getLong("Amount");
        }
        SENT.parse(NbtOps.INSTANCE, tag.getList("Sent", Tag.TAG_COMPOUND)).result().ifPresent(w.sent::addAll);
        Transit.read(w, tag, lookup);
        if (tag.contains("Pending")) {
            // Version 0.1 had one queue for all machines of a workshop.
            var target = !tag.hasUUID("Target") ? null : w.machines.stream().filter(m -> m.id.equals(tag.getUUID("Target"))).findFirst().orElse(null);
            if (target != null) Transit.readPending(target, tag, lookup);
            else readResources(tag.getList("Pending", Tag.TAG_COMPOUND), w.remainders, lookup);
        }
        return w;
    }
}
