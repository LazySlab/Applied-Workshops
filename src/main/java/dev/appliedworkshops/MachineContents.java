package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import com.mojang.logging.LogUtils;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import org.jetbrains.annotations.Nullable;

/**
 * A read-only list of what is inside a stored machine, for its tooltip and for whoever searches. Saved data is the one place where
 * every mod writes down its slots, including those it never shows to automation. An installation would have to save
 * all of its blocks for that, so there it is what can be seen from outside, and the upgrades. Never used to move anything.
 */
final class MachineContents {
    private static final int KINDS = 10, SIDES = 64, MACHINES = 2;
    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism"), MODULAR = ModList.get().isLoaded("modularbees"),
            CHEMICAL = ModList.get().isLoaded("appmek");
    /** Markers and predictions, not things that are in the machine. */
    private static final List<String> NOT_CONTENTS = List.of("filter", "ghost", "template", "recipe", "config", "task", "display");
    private static final List<String> UPGRADES = List.of("upgrade", "augment", "addon", "capacitor");
    private static final List<String> CHEMICALS = List.of("chemical", "gas");
    private static final Set<BlockEntity> BROKEN = Collections.newSetFromMap(new WeakHashMap<>());

    private final HolderLookup.Provider regs;
    final Map<AEKey, Long> upgrades = new LinkedHashMap<>(), stored = new LinkedHashMap<>();
    Map<Component, Integer> bees = Map.of();
    /** What the page shows of all that, and of how the machine is doing. */
    private CompoundTag page;

    private MachineContents(HolderLookup.Provider regs) { this.regs = regs; }

    /** All of that changes the page. An installation of hundreds of chests takes a while to go through, so once in a few seconds has to do. */
    static MachineContents of(ServerLevel level, Machine machine) {
        long now = level.getGameTime();
        if (machine.shown == null || now >= machine.shownUntil) {
            machine.shown = read(level, machine);
            if (SoulBoost.SOULS) SoulBoost.describe(machine.shown.page, level, machine);
            machine.shownUntil = now + (machine.area == null ? 0 : machine.openings(level).size() / SIDES + machine.parts(level).size() / MACHINES);
        }
        return machine.shown;
    }
    static void describe(CompoundTag entry, ServerLevel level, Machine machine) { entry.merge(of(level, machine).page.copy()); }

    private static MachineContents read(ServerLevel level, Machine machine) {
        var contents = new MachineContents(level.registryAccess());
        var entry = contents.page = new CompoundTag();
        var tile = tile(level, machine.main());
        if (tile == null && machine.area == null) return contents;
        var openings = machine.openings(level);
        boolean known = machine.area != null || contents.scan(tile);
        if (machine.area != null) contents.set(level, machine);
        else if (known) visible(openings).forEach((key, amount) -> {
            if (!contents.upgrades.containsKey(key)) see(contents.stored, key, amount);
        });
        var bees = contents.bees = bees(level, machine);
        if (known) {
            entry.put("upgrades", contents.list(contents.upgrades));
            entry.put("stored", contents.list(contents.stored));
            entry.putInt("hidden", Stream.of(contents.upgrades, contents.stored, bees).mapToInt(kinds -> Math.max(0, kinds.size() - KINDS)).sum());
        }
        if (!bees.isEmpty()) {
            var list = new ListTag();
            entry.put("bees", list);
            bees.entrySet().stream().limit(KINDS).forEach(kind -> {
                var line = new CompoundTag();
                line.putString("name", Component.Serializer.toJson(kind.getKey(), level.registryAccess()));
                line.putInt("count", kind.getValue());
                list.add(line);
            });
        }
        var asked = new HashSet<BlockPos>();
        long power = 0, most = 0;
        for (var opening : openings) {
            if (asked.contains(opening.pos)) continue; // All sides of a block lead to the same battery.
            var battery = level.getCapability(Capabilities.EnergyStorage.BLOCK, opening.pos, opening.side);
            if (battery == null || battery.getMaxEnergyStored() <= 0) continue;
            if (battery.getEnergyStored() <= 0 && !battery.canReceive()) continue; // An iron furnace that burns coal has one as well.
            asked.add(opening.pos);
            power += battery.getEnergyStored();
            most += battery.getMaxEnergyStored();
        }
        // A percentage: exact FE would change every tick and resend the whole page. Many use up most of it at once, in every tick or every few of
        // them, and are filled up again each time, though a cable takes a tick longer. So count what they had to begin with, or it would look as if
        // they never got enough.
        if (most > 0) entry.putInt("power", (int) (100 * Math.min(most, Math.max(power, Math.max(machine.charge, machine.lately))) / most));
        return contents;
    }

    /** The upgrades of all the machines in an installation, what is in its feeders, and all else that can be seen from outside. */
    private void set(ServerLevel level, Machine machine) {
        var installed = new LinkedHashMap<BlockPos, Set<AEKey>>();
        installed.put(machine.main(), Set.of()); // It may be a chest, or walled in on all sides.
        for (var part : machine.parts(level)) installed.put(part.at, Set.of());
        for (var pos : machine.holders) installed.put(pos, Set.of());
        for (var block : installed.entrySet()) {
            var own = new MachineContents(regs);
            var tile = tile(level, block.getKey());
            if (tile == null || AreaRules.shows(tile.getBlockState()) || !own.scan(tile)) continue;
            own.upgrades.forEach((key, amount) -> add(key, amount, true));
            // Nothing goes in or out there, but the player has put something in.
            if (tile.getBlockState().is(Opening.CLOSED)) own.stored.forEach((key, amount) -> add(key, amount, false));
            block.setValue(own.upgrades.keySet());
        }
        machine.together(level).forEach(sides -> {
            var part = sides.getFirst().part;
            var own = part == null ? Set.<AEKey>of() : installed.getOrDefault(part.at, Set.of());
            visible(sides).forEach((key, amount) -> { if (!own.contains(key)) add(key, amount, false); });
        });
    }

    /** No items, but whoever has caught them wants to know that they are all still there. */
    private static Map<Component, Integer> bees(ServerLevel level, Machine machine) {
        var known = machine.bees;
        machine.bees = new IdentityHashMap<>();
        // They come and go. The lines should not. And there are two kinds of amber bees.
        var kinds = new TreeMap<Component, Integer>(Comparator.comparing((Component name) -> name.getString()).thenComparing(Component::toString));
        for (var pos : machine.holders) for (var bee : bees(tile(level, pos))) {
            var name = known.get(bee.entityData());
            if (name == null) name = kind(level, pos, bee);
            machine.bees.put(bee.entityData(), name);
            kinds.merge(name, 1, Integer::sum);
        }
        return kinds;
    }
    /** The same as on the screen of the hive, which does not go by what one of them is called. */
    private static Component kind(ServerLevel level, BlockPos pos, BeehiveBlockEntity.Occupant bee) {
        try {
            if (bee.createEntity(level, pos) instanceof Entity made) {
                made.setCustomName(null);
                return made.getName();
            }
        } catch (RuntimeException | LinkageError unknown) {
            LogUtils.getLogger().debug("Nobody knows what lives at {}", pos, unknown);
        }
        return EntityType.BEE.getDescription();
    }
    private static List<BeehiveBlockEntity.Occupant> bees(@Nullable BlockEntity tile) {
        if (tile instanceof BeehiveBlockEntity hive) return hive.collectComponents().getOrDefault(DataComponents.BEES, List.of());
        return MODULAR ? Modular.bees(tile) : List.of();
    }
    /** Nobody should have to wait for a chunk because of a tooltip. */
    static @Nullable BlockEntity tile(ServerLevel level, BlockPos pos) { return level.isLoaded(pos) ? level.getBlockEntity(pos) : null; }
    static boolean hive(BlockEntity tile) { return tile instanceof BeehiveBlockEntity || MODULAR && Modular.hive(tile); }

    /**
     * Null for a machine that cannot be saved, usually because there is more in one of its slots than any item may have. Others can
     * do that to it at any time, so nothing here may fail over it. The log hears about each of them only once.
     */
    static @Nullable CompoundTag data(BlockEntity tile) {
        try {
            return tile.saveWithoutMetadata(tile.getLevel().registryAccess());
        } catch (RuntimeException ex) {
            if (BROKEN.add(tile)) LogUtils.getLogger().error("{} at {} cannot be saved", tile.getBlockState(), tile.getBlockPos(), ex);
            return null;
        }
    }

    /** How much of it a machine holds, even where nobody can see it. Less than nothing if that cannot be told. */
    static long count(BlockEntity tile, AEKey key) {
        var data = data(tile);
        if (data == null) return -1;
        var contents = new MachineContents(tile.getLevel().registryAccess());
        contents.scan(data);
        return contents.stored.getOrDefault(key, 0L) + contents.upgrades.getOrDefault(key, 0L);
    }

    /** These all lead to one content, but some of them may show only a part of it. */
    private static Map<AEKey, Long> visible(List<Opening> sides) {
        var here = new LinkedHashMap<AEKey, Long>();
        for (var side : sides) {
            for (var type : side.strategies().keySet()) {
                var storage = side.storage(type);
                if (storage == null) continue;
                for (var stack : storage.getAvailableStacks()) here.merge(stack.getKey(), stack.getLongValue(), Math::max);
            }
        }
        here.keySet().removeIf(key -> !CoreActions.nameable(key));
        return here;
    }

    /** Everything found in the machine, upgrades included. Used to prove that a new copy holds nothing extra. */
    static Map<AEKey, Long> inside(BlockEntity tile, HolderLookup.Provider regs) {
        var contents = new MachineContents(regs);
        if (MEKANISM) Mek.upgrades(tile, contents);
        contents.scan(tile.saveWithoutMetadata(regs));
        return contents.all();
    }

    /** And everything that shows, because not everybody writes it down so that we can read it. Used to prove that nothing gets lost of a machine that is picked up. */
    static Map<AEKey, Long> inside(ServerLevel level, Machine machine) {
        var all = inside(level.getBlockEntity(machine.pos), level.registryAccess());
        visible(machine.openings(level)).forEach((key, amount) -> see(all, key, amount));
        return all;
    }

    /**
     * Not everybody writes it down so that we can read it. But of all that wears out AE2 only looks at how worn it is and at a hash, and so it may take
     * two swords for one, and then there are two of that. If those are written down, that is right.
     */
    private static void see(Map<AEKey, Long> all, AEKey key, long amount) {
        all.merge(key, amount, (written, visible) -> key.supportsFuzzyRangeSearch() ? written : Math.max(written, visible));
    }

    /** What the item of a machine keeps. Some of it only gets into the machine when somebody puts that down. */
    static Map<AEKey, Long> inside(ItemStack stack, HolderLookup.Provider regs) {
        var contents = new MachineContents(regs);
        contents.scan(((CompoundTag) stack.save(regs)).getCompound("components"), false, false);
        return contents.all();
    }

    private Map<AEKey, Long> all() {
        var all = new LinkedHashMap<>(stored);
        upgrades.forEach((key, amount) -> all.merge(key, amount, Long::sum));
        return all;
    }

    private static boolean named(String name, List<String> words) {
        String lower = name.toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(lower::contains);
    }

    /** All that is in there. False if nobody can tell. */
    private boolean scan(BlockEntity tile) {
        var data = data(tile);
        if (data == null) return false;
        if (MEKANISM) Mek.upgrades(tile, this);
        scan(data);
        return true;
    }

    /** Without what is left of the item that the machine was put down from. With some mods all of it is there once more. */
    private void scan(CompoundTag saved) {
        saved.remove("components");
        scan(saved, false, false);
    }

    private void scan(Tag tag, boolean upgrade, boolean chemical) {
        if (tag instanceof ListTag list) for (Tag child : list) scan(child, upgrade, chemical);
        if (!(tag instanceof CompoundTag data)) return;
        if (resource(data, upgrade, chemical)) return; // What an item carries inside itself is its own business.
        for (String name : data.getAllKeys()) {
            if (!named(name, NOT_CONTENTS)) {
                scan(data.get(name), upgrade || named(name, UPGRADES), chemical || named(name, CHEMICALS));
            }
        }
    }

    private boolean resource(CompoundTag data, boolean upgrade, boolean chemical) {
        if (data.contains("#t") && data.contains("#")) {
            var stack = GenericStack.readTag(regs, data);
            if (stack != null) add(stack.what(), stack.amount(), upgrade);
            return true;
        }
        if (!data.contains("id", Tag.TAG_STRING)) return beside(data, upgrade, chemical);
        // Whoever reads the stack has to know what it is of: if not, the game and AE2 say so in the log, and this comes by twice a second.
        var id = ResourceLocation.tryParse(data.getString("id"));
        if (data.contains("count", Tag.TAG_ANY_NUMERIC)) {
            ItemStack stack = item(id) ? ItemStack.parseOptional(regs, data) : ItemStack.EMPTY;
            if (stack.isEmpty()) return false;
            add(AEItemKey.of(stack), stack.getCount(), upgrade || named(id.getPath(), UPGRADES));
            return true;
        }
        if (id == null || !data.contains("amount", Tag.TAG_ANY_NUMERIC)) return false;
        var key = new CompoundTag();
        // Mekanism has liquid and gaseous oxygen under one ID, so the kind of tank has to decide first.
        boolean fluid = !chemical && BuiltInRegistries.FLUID.get(id) != Fluids.EMPTY;
        key.putString("#t", fluid ? "ae2:f" : "appmek:chemical");
        key.putString("id", id.toString());
        if (!fluid && !(CHEMICAL && Mek.knows(id))) return false; // Among others, all that makes a bee stronger or faster has an ID and an amount.
        var what = AEKey.fromTagGeneric(regs, key);
        if (what == null) return false;
        add(what, data.getLong("amount"), upgrade);
        return true;
    }

    /** Modern Industrialization keeps the amount next to the thing, and not in it. */
    private boolean beside(CompoundTag data, boolean upgrade, boolean chemical) {
        var things = data.getAllKeys().stream().map(data::get).filter(tag -> tag instanceof CompoundTag thing && thing.contains("id", Tag.TAG_STRING)).toList();
        var amount = Stream.of("amount", "amt").filter(name -> data.contains(name, Tag.TAG_ANY_NUMERIC)).findFirst();
        if (things.size() != 1 || amount.isEmpty()) return false;
        var thing = ((CompoundTag) things.getFirst()).copy();
        var id = ResourceLocation.tryParse(thing.getString("id"));
        long much = data.getLong(amount.get());
        if (item(id) && !BuiltInRegistries.FLUID.containsKey(id)) {
            thing.putInt("count", 1);
            ItemStack stack = ItemStack.parseOptional(regs, thing);
            if (!stack.isEmpty()) add(AEItemKey.of(stack), much, upgrade);
            return true;
        }
        thing.putLong("amount", much);
        return resource(thing, upgrade, chemical);
    }

    private static boolean item(@Nullable ResourceLocation id) { return id != null && BuiltInRegistries.ITEM.get(id) != Items.AIR; }

    private void add(AEKey key, long amount, boolean upgrade) {
        if (key != null && amount > 0) (upgrade ? upgrades : stored).merge(key, amount, Long::sum);
    }

    private ListTag list(Map<AEKey, Long> found) {
        var list = new ListTag();
        for (var stack : found.entrySet()) {
            if (list.size() == KINDS) break;
            var entry = new CompoundTag();
            entry.put("key", CoreSnapshot.key(stack.getKey(), regs));
            entry.putLong("amount", stack.getValue());
            list.add(entry);
        }
        return list;
    }

    /** Modular Bees keeps them in a block of its own kind. */
    private static final class Modular {
        static boolean hive(@Nullable BlockEntity tile) { return tile instanceof com.glodblock.github.modularbees.common.tileentities.hive.TileBeehiveAlveary; }

        static List<BeehiveBlockEntity.Occupant> bees(@Nullable BlockEntity tile) {
            return tile instanceof com.glodblock.github.modularbees.common.tileentities.hive.TileBeehiveAlveary hive
                    ? hive.getBees().stream().map(com.glodblock.github.modularbees.common.tileentities.hive.TileBeehiveAlveary.AlvearyBee::toOccupant).toList() : List.of();
        }
    }

    /** Mekanism saves installed upgrades as numbers rather than items. */
    private static final class Mek {
        static boolean knows(ResourceLocation id) { return !mekanism.api.MekanismAPI.CHEMICAL_REGISTRY.get(id).isEmptyType(); }

        static void upgrades(BlockEntity tile, MachineContents contents) {
            if (!(tile instanceof mekanism.common.tile.interfaces.IUpgradeTile machine) || !machine.supportsUpgrades()) return;
            for (var type : machine.getComponent().getInstalledTypes()) {
                contents.add(AEItemKey.of(mekanism.common.util.UpgradeUtils.getStack(type, 1)), machine.getComponent().getUpgrades(type), true);
            }
        }
    }
}
