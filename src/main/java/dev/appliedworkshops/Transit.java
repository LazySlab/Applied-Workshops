package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

/**
 * What passes through a room, and what we remember about it. The chunks of the network and of the machines are saved every
 * ten seconds, but the index only every five minutes. After a crash a batch between the two would be gone, or be there twice.
 * So the core keeps all of this along with its own block as well, like a pattern provider does, and the newer of both counts.
 */
final class Transit {
    private static final Logger LOG = LogUtils.getLogger();

    private Transit() {}

    static void write(Workshop w, CompoundTag tag, Provider lookup) {
        tag.putInt("Cursor", w.cursor);
        tag.put("Remainders", RoomStore.writeResources(w.remainders, lookup));
    }

    /** Into a new workshop, like the one below. */
    static void read(Workshop w, CompoundTag tag, Provider lookup) {
        w.cursor = tag.getInt("Cursor");
        RoomStore.readResources(tag.getList("Remainders", Tag.TAG_COMPOUND), w.remainders, lookup);
    }

    static void write(Machine m, CompoundTag tag, Provider lookup) {
        if (m.soulTime > 0) tag.putInt("SoulTime", m.soulTime);
        write(m.whole, tag, lookup);
        var lines = new ListTag();
        for (Part line : m.lines.values()) {
            if (line.pending.isEmpty()) continue;
            var entry = new CompoundTag();
            entry.putLong("At", line.at.subtract(m.pos).asLong());
            write(line, entry, lookup);
            lines.add(entry);
        }
        if (!lines.isEmpty()) tag.put("Lines", lines);
        if (m.pressTargets != null) tag.putIntArray("PressTargets", m.pressTargets.clone());
        if (m.pressLoans != null) tag.putIntArray("PressLoans", m.pressLoans.clone());
        if (!m.fed.isEmpty()) {
            var fed = new ListTag();
            m.fed.forEach((port, slots) -> slots.forEach((slot, key) -> {
                var entry = new CompoundTag();
                if (m.area == null) entry.putInt("Spot", slot << 5 | port);
                else {
                    entry.putInt("Port", port);
                    entry.putInt("Slot", slot);
                }
                entry.put("Key", key.toTagGeneric(lookup));
                fed.add(entry);
            }));
            tag.put(m.area == null ? "Fed" : "FedInside", fed);
        }
    }

    /** What is in line there, and next to it for each of these the side it is to go in by, or -1. */
    private static void write(Part line, CompoundTag tag, Provider lookup) {
        if (line.pending.isEmpty()) return;
        tag.put("Pending", RoomStore.writeResources(line.pending, lookup));
        if (line.pending.stream().anyMatch(stack -> line.sides.containsKey(stack.what()))) tag.putIntArray("Sides", line.pending.stream()
                .mapToInt(stack -> line.sides.get(stack.what()) instanceof Direction side ? side.get3DDataValue() : -1).toArray());
    }
    private static void read(Part line, CompoundTag tag, Provider lookup) {
        RoomStore.readResources(tag.getList("Pending", Tag.TAG_COMPOUND), line.pending, lookup);
        int[] sides = tag.getIntArray("Sides");
        for (int i = 0; i < Math.min(sides.length, line.pending.size()); i++) if (sides[i] >= 0) line.sides.put(line.pending.get(i).what(), Direction.from3DDataValue(sides[i]));
    }

    /** The wand in a clicker, with what is left in it. */
    static void write(Boost boost, CompoundTag tag, Provider lookup) {
        if (boost.wand.isEmpty()) return;
        tag.putUUID("Put", boost.put);
        tag.put("Wand", boost.wand.save(lookup));
    }

    static void readPending(Machine m, CompoundTag tag, Provider lookup) {
        read(m.whole, tag, lookup);
        if (!tag.contains("PressTargets")) return;
        m.pressTargets = tag.getIntArray("PressTargets");
        if (m.pressTargets.length != m.pending.size() || m.pending.isEmpty() || m.pending.size() > 3
                || Arrays.stream(m.pressTargets).anyMatch(i -> i < 0 || i >= 16 || i % 4 == 3))
            throw new IllegalArgumentException("Invalid press targets");
    }

    static void read(Machine m, CompoundTag tag, Provider lookup) {
        m.soulTime = tag.getInt("SoulTime");
        if (m.soulTime < 0) throw new IllegalArgumentException("Invalid soul time");
        readPending(m, tag, lookup);
        for (var raw : tag.getList("Lines", Tag.TAG_COMPOUND)) {
            var line = (CompoundTag) raw;
            read(m.line(BlockPos.of(line.getLong("At"))), line, lookup);
        }
        if (tag.contains("PressLoans")) {
            int[] loans = tag.getIntArray("PressLoans");
            if ((loans.length != 2 && loans.length != 8) || Arrays.stream(loans).anyMatch(n -> n < 0 || n > 64))
                throw new IllegalArgumentException("Invalid press loans");
            m.pressLoans = loans;
        }
        for (var raw : tag.getList(m.area == null ? "Fed" : "FedInside", Tag.TAG_COMPOUND)) {
            // Only a hint: a resource whose mod is gone cannot be sitting in that slot any more.
            var entry = (CompoundTag) raw;
            var key = AEKey.fromTagGeneric(lookup, entry.getCompound("Key"));
            int spot = entry.getInt("Spot");
            int port = m.area == null ? spot & 31 : entry.getInt("Port"), slot = m.area == null ? spot >> 5 : entry.getInt("Slot");
            if (key != null) m.fed.computeIfAbsent(port, unused -> new HashMap<>()).put(slot, key);
        }
    }

    /** The copy that goes along with the core. */
    static CompoundTag write(Room room, Provider lookup) {
        var tag = new CompoundTag();
        tag.putLong("Edition", room.edition);
        tag.putLong("LastMove", room.lastMove);
        tag.putLong("Energy", room.energy);
        tag.putInt("Souls", room.souls);
        var groups = new ListTag();
        for (Workshop w : room.workshops) {
            var group = new CompoundTag();
            group.putUUID("Id", w.id);
            write(w, group, lookup);
            var machines = new ListTag();
            for (Machine m : w.machines) {
                var machine = new CompoundTag();
                machine.putUUID("Id", m.id);
                write(m, machine, lookup);
                var wands = new ListTag();
                for (var boost : m.boosts) {
                    if (boost.wand.isEmpty()) continue;
                    var wand = new CompoundTag();
                    write(boost, wand, lookup);
                    wands.add(wand);
                }
                for (var entry : m.kept) {
                    if (!entry.contains("Wand")) continue;
                    var wand = new CompoundTag();
                    wand.put("Put", entry.get("Put").copy());
                    wand.put("Wand", entry.get("Wand").copy());
                    wands.add(wand);
                }
                if (!wands.isEmpty()) machine.put("Wands", wands);
                machines.add(machine);
            }
            group.put("Machines", machines);
            groups.add(group);
        }
        tag.put("Workshops", groups);
        return tag;
    }

    /**
     * Goes on from where the core was, if that is newer. Which workshops and machines there are, only the index can tell. What
     * was on its way to one that it does not have goes back to the network. False if the index is as new, or the copy cannot be read.
     */
    static boolean catchUp(Room room, CompoundTag copy, Provider lookup) {
        if (copy.getLong("Edition") <= room.edition) return false;
        var machines = room.workshops.stream().flatMap(w -> w.machines.stream()).collect(Collectors.toMap(m -> m.id, m -> m));
        var groups = new ArrayList<Workshop>();
        try {
            for (Tag raw : copy.getList("Workshops", Tag.TAG_COMPOUND)) {
                var tag = (CompoundTag) raw;
                var then = new Workshop(tag.getUUID("Id"), "");
                read(then, tag, lookup);
                for (Tag machine : tag.getList("Machines", Tag.TAG_COMPOUND)) {
                    UUID id = ((CompoundTag) machine).getUUID("Id");
                    var m = new Machine(id, BlockPos.ZERO, Direction.NORTH, ItemStack.EMPTY, machines.containsKey(id) ? machines.get(id).area : null);
                    read(m, (CompoundTag) machine, lookup);
                    for (Tag wand : ((CompoundTag) machine).getList("Wands", Tag.TAG_COMPOUND)) m.kept.add((CompoundTag) wand);
                    then.machines.add(m);
                }
                groups.add(then);
            }
        } catch (RuntimeException unresolved) {
            LOG.error("Cannot read what was on its way in room {} when the server went down. It goes on from the last full save instead", room.id, unresolved);
            return false;
        }
        // All that has arrived since the index was saved.
        room.workshops.forEach(w -> w.remainders.clear());
        machines.values().forEach(Machine::dismiss);
        for (Workshop then : groups) {
            for (Machine m : then.machines) {
                if (machines.containsKey(m.id)) machines.get(m.id).goOnFrom(m, lookup);
                else then.remainders.addAll(m.queued());
            }
            Workshop now = room.workshops.stream().filter(w -> w.id.equals(then.id)).findFirst().orElse(null);
            if (now != null) now.cursor = then.cursor;
            else if (then.remainders.isEmpty()) continue;
            else if (room.workshops.isEmpty()) room.workshops.add(now = new Workshop(""));
            else now = room.workshops.getFirst();
            now.remainders.addAll(then.remainders);
        }
        room.energy = copy.getLong("Energy");
        room.souls = copy.getInt("Souls");
        room.edition = copy.getLong("Edition");
        room.lastMove = copy.getLong("LastMove");
        LOG.info("The core of room {} was saved after the index. It goes on from there", room.id);
        return true;
    }
}
