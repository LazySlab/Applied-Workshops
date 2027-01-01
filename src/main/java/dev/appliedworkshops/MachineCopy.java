package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.config.Actionable;
import appeng.api.ids.AEComponents;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.upgrades.Upgrades;
import appeng.blockentity.AEBaseBlockEntity;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.util.SettingsFrom;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.FrontAndTop;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * "One more like this": which real items a second machine costs, and how to set it up like the first. Only
 * families with a known settings interface take part. Contents, energy, progress, owners and wireless links
 * are never copied, and saved machine data is never cloned.
 */
final class MachineCopy {
    private static final Logger LOG = LogUtils.getLogger();
    static final int BATCH = 64;
    private static final int COUNTED = 999;

    /** One mod family. Implementations are only loaded together with their mod. */
    interface Family {
        boolean owns(BlockEntity tile);
        /** Copies of the installed upgrade items. */
        List<ItemStack> upgrades(BlockEntity tile);
        /** Comparable with equals, so the result can be verified. Must not contain any item to be handed out. Only for those that {@link #copies}. */
        default Object settings(BlockEntity tile, ServerPlayer player) { throw new UnsupportedOperationException(); }
        default void configure(BlockEntity tile, Object settings, ServerPlayer player) { throw new UnsupportedOperationException(); }
        boolean install(BlockEntity tile, ItemStack upgrade);
        /** Whether this is one of the family's upgrades, for some machine or other. */
        default boolean improves(ItemStack stack) { return false; }
        /** Whether one more goes into this one, and is of any use there. */
        default boolean takes(BlockEntity tile, ItemStack upgrade) { return false; }
        /** Whether it can be set up like another one. */
        default boolean copies() { return true; }
        default void placed(ServerLevel level, BlockEntity tile, ItemStack stack, ServerPlayer player) {
            var state = tile.getBlockState();
            state.getBlock().setPlacedBy(level, tile.getBlockPos(), state, player, stack);
        }
    }

    private static final List<Family> FAMILIES = new CopyOnWriteArrayList<>(); // Screens ask as well.
    static {
        FAMILIES.add(new Plain());
        FAMILIES.add(new Ae());
        // Lambdas, not constructor references: linking a reference already loads the class and its mod's types.
        add("mekanism", () -> new Mek());
        add("industrialforegoing", () -> new Industrial());
        add("enderio", () -> new Ender());
        add("ironfurnaces", () -> new Iron());
        add("modern_industrialization", () -> new Modern());
        add("productivelib", () -> new Productive());
        add("mysticalagriculture", () -> new Mystical());
        FAMILIES.add(new Saved());
    }
    private static void add(String mod, Supplier<Family> family) {
        if (ModList.get().isLoaded(mod)) FAMILIES.add(family.get());
    }

    private final Family family;
    private final BlockEntity source;
    /** The machine itself first, then its upgrades. Exact items including components. */
    final Map<AEItemKey, Integer> needs = new LinkedHashMap<>();

    private MachineCopy(Family family, BlockEntity source, ItemStack machine) {
        this.family = family;
        this.source = source;
        needs.put(AEItemKey.of(new ItemStack(machine.getItem())), 1);
        merge(needs, family.upgrades(source));
    }

    /** Null when nobody taught us how to set this machine up. */
    static @Nullable MachineCopy of(BlockEntity tile, ItemStack icon) {
        for (Family family : FAMILIES) {
            try {
                if (family.copies() && family.owns(tile)) return new MachineCopy(family, tile, icon);
            } catch (LinkageError | RuntimeException ex) {
                // Another version of that mod: the rest of the workshop must keep working.
                LOG.error("Machine copying is unavailable for {}", tile.getType(), ex);
                FAMILIES.remove(family);
                return null;
            }
        }
        return null;
    }

    /** Whether players put this into machines to make them better. */
    static boolean isUpgrade(ItemStack stack) {
        for (Family family : FAMILIES) {
            try {
                if (family.improves(stack)) return true;
            } catch (LinkageError | RuntimeException ex) {
                LOG.error("{} cannot tell upgrades apart", family.getClass().getSimpleName(), ex);
                FAMILIES.remove(family);
            }
        }
        return false;
    }

    /** Whether any of these is good for a machine, or for a part of an installation. */
    static boolean improves(ServerLevel rooms, Machine machine, List<ItemStack> upgrades) {
        if (upgrades.isEmpty() || !machine.loaded(rooms)) return false;
        var at = machine.area == null ? Stream.of(machine.pos) : machine.openings(rooms).stream().map(o -> o.pos).distinct();
        return at.map(rooms::getBlockEntity).filter(Objects::nonNull).anyMatch(tile -> upgrades.stream().anyMatch(upgrade -> FAMILIES.stream().anyMatch(family -> {
            try {
                return family.improves(upgrade) && family.owns(tile) && family.takes(tile, upgrade);
            } catch (LinkageError | RuntimeException ex) {
                return true; // The page asks all the time. Whoever clicks finds out, and only then it is worth a line in the log.
            }
        })));
    }

    /** Hands upgrades out one by one, always to the machine that has the fewest. What nobody can take stays in the stack. */
    static @Nullable Component improve(ServerPlayer player, List<Machine> machines, ItemStack stack, int count) {
        ServerLevel rooms = Machine.level(player.serverLevel());
        var hosts = new ArrayList<Host>();
        for (Machine m : machines) {
            if (!m.loaded(rooms)) continue;
            for (BlockPos pos : m.area == null ? List.of(m.pos) : BlockPos.betweenClosed(AreaRules.min(m.box()), AreaRules.max(m.box()))) {
                var tile = rooms.getBlockEntity(pos);
                if (tile != null) for (Family family : FAMILIES) if (Host.suits(family, tile, stack)) hosts.add(new Host(family, tile, stack));
            }
        }
        var chunks = new HashSet<ChunkPos>();
        for (int given = 0; given < count && !hosts.isEmpty(); ) {
            var poorest = Collections.min(hosts, Comparator.comparingInt(host -> host.installed));
            if (!poorest.install(stack)) {
                hosts.remove(poorest);
                continue;
            }
            stack.shrink(1);
            chunks.add(new ChunkPos(poorest.tile.getBlockPos()));
            given++;
        }
        if (chunks.isEmpty()) return message("upgrade_none");
        machines.forEach(Machine::improved);
        MoveSaver.filled(rooms, player, chunks);
        return null;
    }

    /** A machine that may take one more of an upgrade. */
    private static final class Host {
        private final Family family;
        private final BlockEntity tile;
        private int installed;

        Host(Family family, BlockEntity tile, ItemStack upgrade) {
            this.family = family;
            this.tile = tile;
            installed = count(upgrade);
        }
        static boolean suits(Family family, BlockEntity tile, ItemStack upgrade) {
            try {
                return family.improves(upgrade) && family.owns(tile) && family.takes(tile, upgrade);
            } catch (LinkageError | RuntimeException ex) {
                LOG.error("Upgrades are unavailable for {}", tile.getType(), ex);
                return false;
            }
        }
        private int count(ItemStack upgrade) {
            return family.upgrades(tile).stream().filter(stack -> ItemStack.isSameItemSameComponents(stack, upgrade)).mapToInt(ItemStack::getCount).sum();
        }
        /** The player pays for what is in there afterwards, whatever the machine says or throws. */
        boolean install(ItemStack upgrade) {
            int before = installed;
            boolean taken = false;
            try {
                taken = family.takes(tile, upgrade) && family.install(tile, upgrade.copyWithCount(1));
            } catch (LinkageError | RuntimeException ex) {
                LOG.error("{} failed to take {}", tile.getType(), upgrade, ex);
            }
            installed = count(upgrade);
            tile.setChanged();
            return taken || installed > before;
        }
    }

    private static void merge(Map<AEItemKey, Integer> into, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) if (!stack.isEmpty()) into.merge(AEItemKey.of(stack), stack.getCount(), Integer::sum);
    }

    private static int carried(ServerPlayer player, AEItemKey key) {
        return Stream.concat(Stream.of(player.containerMenu.getCarried()), player.getInventory().items.stream()).filter(key::matches).mapToInt(ItemStack::getCount).sum();
    }

    Object settings(ServerPlayer player) { return family.settings(source, player); }

    /** For the button's tooltip: every item with the amount needed and at hand, and whether more of them can be ordered. */
    void describe(CompoundTag entry, CoreBlockEntity core, ServerPlayer player) {
        var grid = core.network().grid();
        var list = new ListTag();
        needs.forEach((key, need) -> {
            var line = new CompoundTag();
            line.put("key", key.toTagGeneric(player.registryAccess()));
            line.putInt("need", need);
            long have = carried(player, key);
            if (grid != null) have += grid.getStorageService().getCachedInventory().get(key);
            line.putInt("have", (int) Math.min(have, COUNTED)); // Capped, or busy storage would resend the page.
            if (have < need && Order.craftable(core, key)) line.putBoolean("made", true);
            list.add(line);
        });
        if (list.sizeInBytes() > 16000) return;
        entry.put("copy", list);
        entry.putBoolean("linked", grid != null);
    }

    /** What is short for one machine. Changes nothing. */
    Map<AEItemKey, Integer> missing(CoreBlockEntity core, ServerPlayer player) {
        var grid = core.network().grid();
        var source = IActionSource.ofPlayer(player, core.network());
        var missing = new LinkedHashMap<AEItemKey, Integer>();
        needs.forEach((key, need) -> {
            long left = need - carried(player, key);
            if (left > 0 && grid != null) left -= grid.getStorageService().getInventory().extract(key, left, Actionable.SIMULATE, source);
            if (left > 0) missing.put(key, (int) left);
        });
        return missing;
    }

    /** Orientation only: working, lit or powered states belong to the original. */
    static BlockState placement(BlockState original) {
        BlockState state = original.getBlock().defaultBlockState();
        for (Property<?> property : original.getProperties()) {
            Object value = original.getValue(property);
            if (value instanceof Direction || value instanceof Direction.Axis || value instanceof FrontAndTop
                    || property.getName().equals("spin")) state = with(state, original, property);
        }
        return state;
    }
    private static <T extends Comparable<T>> BlockState with(BlockState state, BlockState original, Property<T> property) {
        return state.setValue(property, original.getValue(property));
    }

    /** Turns the freshly placed block into a working twin. On any answer but null the caller removes it again. */
    @Nullable Component finish(ServerLevel level, BlockEntity tile, ItemStack machine, ServerPlayer player) {
        var regs = level.registryAccess();
        ItemStack stack = new ItemStack(machine.getItem());
        tile.applyComponentsFromItemStack(stack);
        family.placed(level, tile, stack, player);
        var expected = MachineContents.inside(tile, regs);
        var wanted = settings(player);
        family.configure(tile, wanted, player);
        var parts = new LinkedHashMap<AEItemKey, Integer>();
        merge(parts, family.upgrades(source));
        for (var part : parts.entrySet()) {
            if (!family.install(tile, part.getKey().toStack(part.getValue()))) return message("copy_failed");
            expected.merge(part.getKey(), (long) part.getValue(), Long::sum);
        }
        tile.setChanged();
        var installed = new LinkedHashMap<AEItemKey, Integer>();
        merge(installed, family.upgrades(tile));
        if (!installed.equals(parts) || !family.settings(tile, player).equals(wanted)) {
            LOG.warn("Settings of {} were not reproduced: wanted {} {}, got {} {}", tile.getType(), wanted, parts,
                    family.settings(tile, player), installed);
            return message("copy_failed");
        }
        // The last word against duplication: the new machine may hold the paid upgrades and nothing else.
        Map<AEKey, Long> inside = MachineContents.inside(tile, regs);
        if (!inside.equals(expected)) {
            LOG.warn("Copy of {} would contain {}, expected {}", tile.getType(), inside, expected);
            return message("copy_failed");
        }
        return null;
    }

    /** Items taken for one machine. What is in hand first, then the bag, then ME; a failure gives all of it back. */
    static final class Payment {
        private record Part(AEItemKey key, int carried, int stored) {}
        private final CoreBlockEntity core;
        private final ServerPlayer player;
        private final IActionSource source;
        private final List<Part> parts = new ArrayList<>();

        Payment(CoreBlockEntity core, ServerPlayer player) {
            this.core = core;
            this.player = player;
            this.source = IActionSource.ofPlayer(player, core.network());
        }

        boolean take(Map<AEItemKey, Integer> needs) {
            var inventory = player.getInventory();
            for (var need : needs.entrySet()) {
                AEItemKey key = need.getKey();
                int left = need.getValue();
                ItemStack held = player.containerMenu.getCarried();
                if (key.matches(held)) left -= held.split(left).getCount();
                for (int i = 0; i < inventory.items.size() && left > 0; i++) {
                    ItemStack stack = inventory.items.get(i);
                    if (key.matches(stack)) left -= inventory.removeItem(i, left).getCount();
                }
                int carried = need.getValue() - left, stored = 0;
                var grid = core.network().grid();
                if (left > 0 && grid != null) {
                    stored = (int) grid.getStorageService().getInventory().extract(key, left, Actionable.MODULATE, source);
                }
                parts.add(new Part(key, carried, stored));
                if (stored < left) return false;
            }
            inventory.setChanged();
            return true;
        }

        /** What came out of ME. */
        List<GenericStack> stored() {
            return parts.stream().filter(part -> part.stored > 0).map(part -> new GenericStack(part.key, part.stored)).toList();
        }

        void refund() {
            for (Part part : parts) {
                int left = part.stored;
                var grid = core.network().grid();
                if (left > 0 && grid != null) {
                    left -= (int) grid.getStorageService().getInventory().insert(part.key, left, Actionable.MODULATE, source);
                }
                left += part.carried;
                while (left > 0) {
                    ItemStack stack = part.key.toStack(Math.min(left, part.key.getMaxStackSize()));
                    left -= stack.getCount();
                    player.getInventory().placeItemBackInInventory(stack); // Drops at the player's feet when full.
                }
            }
            parts.clear();
        }
    }

    /** Blocks without any settings or upgrades. */
    private static final class Plain implements Family {
        private static final TagKey<Block> TAG = TagKey.create(Registries.BLOCK, AppliedWorkshops.id("plain_machines"));
        @Override public boolean owns(BlockEntity tile) { return tile.getBlockState().is(TAG); }
        @Override public List<ItemStack> upgrades(BlockEntity tile) { return List.of(); }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) { return ""; }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {}
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) { return false; }
    }

    /** AE2 and addons, through the memory card. The card would also grab upgrades and patterns from the player. */
    private static final class Ae implements Family {
        private static final Set<DataComponentType<?>> NOT_SETTINGS = Set.of(AEComponents.EXPORTED_UPGRADES,
                AEComponents.EXPORTED_PATTERNS, AEComponents.EXPORTED_SETTINGS_SOURCE, AEComponents.EXPORTED_CUSTOM_NAME,
                AEComponents.STORED_ENERGY);

        @Override public boolean owns(BlockEntity tile) {
            return tile instanceof AEBaseBlockEntity && !(tile instanceof PatternProviderLogicHost);
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            if (tile instanceof IUpgradeableObject host) for (ItemStack card : host.getUpgrades()) list.add(card.copy());
            return list;
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            var settings = DataComponentMap.builder();
            for (var component : ((AEBaseBlockEntity) tile).exportSettings(SettingsFrom.MEMORY_CARD, player)) {
                if (!NOT_SETTINGS.contains(component.type())) set(settings, component);
            }
            return settings.build();
        }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            ((AEBaseBlockEntity) tile).importSettings(SettingsFrom.MEMORY_CARD, (DataComponentMap) settings, player);
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            return tile instanceof IUpgradeableObject host && host.getUpgrades().addItems(upgrade).isEmpty();
        }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) {
            return tile instanceof IUpgradeableObject host && host.getUpgrades().simulateAdd(upgrade.copyWithCount(1)).isEmpty();
        }
        @Override public boolean improves(ItemStack stack) { return Upgrades.isUpgradeCardItem(stack); }
    }
    private static <T> void set(DataComponentMap.Builder map, TypedDataComponent<T> component) {
        map.set(component.type(), component.value());
    }

    /** Mekanism and addons, through the configuration card. */
    private static final class Mek implements Family {
        @Override public boolean owns(BlockEntity tile) {
            return tile instanceof mekanism.common.tile.base.TileEntityMekanism machine
                    && !machine.getFrequencyComponent().hasCustomFrequencies(); // Teleporters and the like are links.
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            var machine = (mekanism.common.tile.base.TileEntityMekanism) tile;
            if (machine.supportsUpgrades()) for (var type : machine.getComponent().getInstalledTypes()) {
                list.add(mekanism.common.util.UpgradeUtils.getStack(type, machine.getComponent().getUpgrades(type)));
            }
            return list;
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            return ((mekanism.api.IConfigCardAccess) tile).getConfigurationData(player.registryAccess(), player);
        }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            var card = (mekanism.api.IConfigCardAccess) tile;
            card.setConfigurationData(player.registryAccess(), player, ((CompoundTag) settings).copy());
            card.configurationDataSet();
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            var machine = (mekanism.common.tile.base.TileEntityMekanism) tile;
            return upgrade.getItem() instanceof mekanism.common.item.interfaces.IUpgradeItem item && machine.supportsUpgrades()
                    && machine.getComponent().addUpgrades(item.getUpgradeType(upgrade), upgrade.getCount()) == upgrade.getCount();
        }
        @Override public boolean improves(ItemStack stack) { return stack.getItem() instanceof mekanism.common.item.interfaces.IUpgradeItem; }
        /** Adding does not ask whether it supports them. */
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) {
            var machine = (mekanism.common.tile.base.TileEntityMekanism) tile;
            var type = ((mekanism.common.item.interfaces.IUpgradeItem) upgrade.getItem()).getUpgradeType(upgrade);
            return machine.supportsUpgrades() && machine.getComponent().supports(type) && machine.getComponent().getUpgrades(type) < type.getMax();
        }
    }

    /** Industrial Foregoing, through its settings copier, which would also take addons from the player. */
    private static final class Industrial implements Family {
        private static final String ADDONS = "MACHINE_ADDONS";

        private static com.hrznstudio.titanium.component.inventory.InventoryComponent<?> addons(BlockEntity tile) {
            return ((com.hrznstudio.titanium.block.tile.MachineTile<?>) tile).getAugmentInventory();
        }
        @Override public boolean owns(BlockEntity tile) {
            return tile instanceof com.buuz135.industrial.api.IMachineSettings
                    && tile instanceof com.hrznstudio.titanium.block.tile.MachineTile<?>;
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            for (int i = 0; i < addons(tile).getSlots(); i++) list.add(addons(tile).getStackInSlot(i).copy());
            return list;
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            var settings = new CompoundTag();
            ((com.buuz135.industrial.api.IMachineSettings) tile).saveSettings(player, settings);
            settings.remove(ADDONS);
            return settings;
        }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            ((com.buuz135.industrial.api.IMachineSettings) tile).loadSettings(player, ((CompoundTag) settings).copy());
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            return insert(addons(tile), upgrade);
        }
        @Override public boolean improves(ItemStack stack) { return com.hrznstudio.titanium.item.AugmentWrapper.isAugment(stack); }
        /** A second one of the same would fit into the slot, and be of no use. */
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) {
            return ((com.hrznstudio.titanium.block.tile.MachineTile<?>) tile).canAcceptAugment(upgrade)
                    && upgrades(tile).stream().noneMatch(addon -> addon.is(upgrade.getItem())) && room(addons(tile), upgrade);
        }
    }
    private static boolean room(net.neoforged.neoforge.items.IItemHandler slots, ItemStack stack) {
        return net.neoforged.neoforge.items.ItemHandlerHelper.insertItem(slots, stack.copyWithCount(1), true).isEmpty();
    }
    private static boolean insert(net.neoforged.neoforge.items.IItemHandler slots, ItemStack stack) {
        // One by one: some slots accept a whole stack although the machine only counts single addons.
        for (int left = stack.getCount(); left > 0; left--) {
            if (!net.neoforged.neoforge.items.ItemHandlerHelper.insertItem(slots, stack.copyWithCount(1), false).isEmpty()) return false;
        }
        return true;
    }

    /** Ender IO keeps its settings as item components; the capacitor sits in an ordinary slot. */
    private static final class Ender implements Family {
        private static final Set<String> SETTINGS = Set.of("io_config", "redstone_control", "action_range",
                "is_range_visible", "alloy_smelter_mode");

        @Override public boolean owns(BlockEntity tile) {
            return tile instanceof com.enderio.enderio.foundation.block.entity.MachineBlockEntity;
        }
        private static boolean powered(BlockEntity tile) {
            return tile instanceof com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity machine
                    && machine.supportsCapacitor();
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            return powered(tile) ? List.of(((com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity) tile)
                    .getCapacitorItem().copy()) : List.of();
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            var settings = DataComponentMap.builder();
            for (var component : tile.collectComponents()) {
                var id = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(component.type());
                if (id != null && id.getNamespace().equals("enderio") && SETTINGS.contains(id.getPath())) set(settings, component);
            }
            return settings.build();
        }
        /** Resets every slot of the still empty machine, so it has to come before the capacitor. */
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            tile.applyComponents((DataComponentMap) settings, DataComponentPatch.EMPTY);
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            if (!powered(tile) || upgrade.getCount() != 1) return false;
            var machine = (com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity) tile;
            IItemHandlerModifiable slots = machine.getInventory();
            if (!slots.getStackInSlot(machine.getCapacitorSlotIndex()).isEmpty()) return false;
            slots.setStackInSlot(machine.getCapacitorSlotIndex(), upgrade.copy());
            return true;
        }
        @Override public boolean improves(ItemStack stack) { return stack.getItem() instanceof com.enderio.enderio.content.capacitors.CapacitorItem; }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) {
            if (!powered(tile)) return false;
            var machine = (com.enderio.enderio.foundation.block.entity.PoweredMachineBlockEntity) tile;
            return machine.getCapacitorItem().isEmpty() && machine.getInventory().isItemValid(machine.getCapacitorSlotIndex(), upgrade);
        }
    }

    /**
     * Machines without a settings interface whose few settings are plain saved fields. Only the fields listed here
     * are ever written; everything else in the save stays with the original.
     */
    private static final class Saved implements Family {
        private record Fields(@Nullable String upgrades, Set<String> settings) {}
        private static final Map<ResourceLocation, Fields> MACHINES = new HashMap<>();
        static {
            machines("mysticalagriculture", "UpgradeInventory", Set.of(), "furnace", "seed_reprocessor", "soul_extractor");
            machines("productivebees", "upgrades", Set.of(), "centrifuge", "powered_centrifuge", "heated_centrifuge",
                    "bottler", "incubator", "honey_generator");
            machines("hostilenetworks", null, Set.of("redstoneState", "simMode", "saved_selections"), "sim_chamber", "loot_fabricator");
            machines("actuallyadditions", null, Set.of("IsAutoSplit", "IsPulseMode"), "crusher", "crusher_double",
                    "powered_furnace", "canola_press", "coffee_machine", "fermenting_barrel", "energizer", "enervator");
            machines("integrateddynamics", null, Set.of("autoEjectFluids"), "mechanical_squeezer", "mechanical_drying_basin");
            // Its addons are blocks placed around the machine, so there is nothing inside to copy.
            machines("oritech", null, Set.of("oritech.machine_input_mode"), "pulverizer_block");
        }
        private static void machines(String mod, @Nullable String upgrades, Set<String> settings, String... paths) {
            for (String path : paths) MACHINES.put(ResourceLocation.fromNamespaceAndPath(mod, path), new Fields(upgrades, settings));
        }
        private static Fields fields(BlockEntity tile) {
            return MACHINES.get(BuiltInRegistries.BLOCK.getKey(tile.getBlockState().getBlock()));
        }
        private static CompoundTag save(BlockEntity tile) {
            return tile.saveWithoutMetadata(tile.getLevel().registryAccess());
        }

        /** One that cannot be saved is left out, or its error would count against all the others. */
        @Override public boolean owns(BlockEntity tile) { return fields(tile) != null && MachineContents.data(tile) != null; }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            if (fields(tile).upgrades == null) return list;
            for (var item : save(tile).getCompound(fields(tile).upgrades).getList("Items", Tag.TAG_COMPOUND)) {
                list.add(ItemStack.parseOptional(tile.getLevel().registryAccess(), (CompoundTag) item));
            }
            return list;
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            var all = save(tile);
            var settings = new CompoundTag();
            for (String name : fields(tile).settings) if (all.contains(name)) settings.put(name, all.get(name).copy());
            return settings;
        }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            tile.loadCustomOnly(save(tile).merge((CompoundTag) settings), player.registryAccess());
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            var all = save(tile);
            var slots = all.getCompound(fields(tile).upgrades);
            var items = slots.getList("Items", Tag.TAG_COMPOUND);
            var free = new ArrayList<Integer>();
            for (int i = 0; i < slots.getInt("Size"); i++) free.add(i);
            for (var item : items) free.remove((Integer) ((CompoundTag) item).getInt("Slot"));
            if (free.size() < upgrade.getCount()) return false;
            for (int i = 0; i < upgrade.getCount(); i++) {
                var item = (CompoundTag) upgrade.copyWithCount(1).save(tile.getLevel().registryAccess());
                item.putInt("Slot", free.get(i));
                items.add(item);
            }
            slots.put("Items", items);
            all.put(fields(tile).upgrades, slots);
            tile.loadCustomOnly(all, tile.getLevel().registryAccess());
            return true;
        }
    }

    private static final class Iron implements Family {
        private static final int FIRST = 3, LAST = 5; // Red, green and blue augment slots.

        private static ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase furnace(BlockEntity tile) {
            return (ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase) tile;
        }
        /** The furnace registers its position with the player here, which would be wrong inside the room. */
        @Override public void placed(ServerLevel level, BlockEntity tile, ItemStack stack, ServerPlayer player) {
            if (furnace(tile).getCookTimeConfig() != null) furnace(tile).totalCookTime = furnace(tile).getCookTimeConfig().get();
        }
        @Override public boolean owns(BlockEntity tile) {
            // The rainbow furnace works through the player's own list of furnaces.
            return tile instanceof ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase furnace && !furnace.isRainbowFurnace();
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            for (int slot = FIRST; slot <= LAST; slot++) list.add(furnace(tile).getItem(slot).copy());
            return list;
        }
        @Override public Object settings(BlockEntity tile, ServerPlayer player) {
            var settings = new CompoundTag();
            furnace(tile).furnaceSettings.write(settings);
            return settings.copy(); // The tag shares the furnace's own arrays.
        }
        @Override public void configure(BlockEntity tile, Object settings, ServerPlayer player) {
            furnace(tile).furnaceSettings.read(((CompoundTag) settings).copy());
        }
        /** The slot one of these goes into, or -1. */
        private static int free(BlockEntity tile, ItemStack upgrade) {
            for (int slot = FIRST; slot <= LAST; slot++) {
                if (furnace(tile).getItem(slot).isEmpty() && ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase.isItemAugment(upgrade, slot - FIRST)) return slot;
            }
            return -1;
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            if (upgrade.getCount() != 1 || !takes(tile, upgrade)) return false;
            furnace(tile).setItem(free(tile, upgrade), upgrade.copy());
            return true;
        }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) { return free(tile, upgrade) >= 0; }
        @Override public boolean improves(ItemStack stack) {
            for (int slot = FIRST; slot <= LAST; slot++) {
                if (ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase.isItemAugment(stack, slot - FIRST)) return true;
            }
            return false;
        }
    }

    /** Modern Industrialization, whose machines take upgrades from the hand, up to a whole stack of one kind. */
    private static final class Modern implements Family {
        @Override public boolean copies() { return false; }
        @Override public boolean owns(BlockEntity tile) { return tile instanceof aztech.modern_industrialization.machines.MachineBlockEntity; }
        private static <T> @Nullable T part(BlockEntity tile, Class<T> kind) {
            return ((aztech.modern_industrialization.machines.MachineBlockEntity) tile).components.getNullable(kind);
        }
        private static boolean isModule(ItemStack stack) { return aztech.modern_industrialization.MIItem.OVERDRIVE_MODULE.is(stack); }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            var upgrades = part(tile, aztech.modern_industrialization.machines.components.UpgradeComponent.class);
            var module = part(tile, aztech.modern_industrialization.machines.components.OverdriveComponent.class);
            if (upgrades != null) list.add(upgrades.getDrop().copy());
            if (module != null) list.add(module.getDrop().copy());
            return list;
        }
        @Override public boolean improves(ItemStack stack) {
            return isModule(stack) || aztech.modern_industrialization.machines.components.UpgradeComponent.getExtraEu(stack.getItem()) > 0;
        }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) {
            if (isModule(upgrade)) {
                var slot = part(tile, aztech.modern_industrialization.machines.components.OverdriveComponent.class);
                return slot != null && slot.getDrop().isEmpty();
            }
            var slot = part(tile, aztech.modern_industrialization.machines.components.UpgradeComponent.class);
            if (slot == null) return false;
            ItemStack held = slot.getDrop();
            return held.isEmpty() || ItemStack.isSameItemSameComponents(held, upgrade) && held.getCount() < held.getMaxStackSize();
        }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) {
            if (!takes(tile, upgrade)) return false;
            var machine = (aztech.modern_industrialization.machines.MachineBlockEntity) tile;
            if (isModule(upgrade)) {
                part(tile, aztech.modern_industrialization.machines.components.OverdriveComponent.class).setStackServer(machine, upgrade.copy());
                return true;
            }
            var slot = part(tile, aztech.modern_industrialization.machines.components.UpgradeComponent.class);
            slot.setStackServer(machine, upgrade.copyWithCount(slot.getDrop().getCount() + 1));
            return true;
        }
    }

    /** Productive Bees, Trees and Metalworks share their upgrades. How to copy some of these machines {@link Saved} knows. */
    private static final class Productive implements Family {
        @Override public boolean copies() { return false; }
        @Override public boolean owns(BlockEntity tile) {
            return tile instanceof cy.jdkdigital.productivelib.common.block.entity.IUpgradeableBlockEntity machine && machine.acceptsUpgrades()
                    && machine.getUpgradeHandler() instanceof cy.jdkdigital.productivelib.common.block.entity.InventoryHandlerHelper.UpgradeHandler;
        }
        private static cy.jdkdigital.productivelib.common.block.entity.InventoryHandlerHelper.UpgradeHandler slots(BlockEntity tile) {
            return (cy.jdkdigital.productivelib.common.block.entity.InventoryHandlerHelper.UpgradeHandler)
                    ((cy.jdkdigital.productivelib.common.block.entity.IUpgradeableBlockEntity) tile).getUpgradeHandler();
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) {
            var list = new ArrayList<ItemStack>();
            for (int i = 0; i < slots(tile).getSlots(); i++) list.add(slots(tile).getStackInSlot(i).copy());
            return list;
        }
        @Override public boolean improves(ItemStack stack) { return stack.getItem() instanceof cy.jdkdigital.productivelib.common.item.AbstractUpgradeItem; }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) { return slots(tile).isValidUpgrade(upgrade) && room(slots(tile), upgrade); }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) { return insert(slots(tile), upgrade); }
    }

    private static final class Mystical implements Family {
        @Override public boolean copies() { return false; }
        @Override public boolean owns(BlockEntity tile) { return tile instanceof com.blakebr0.mysticalagriculture.api.machine.IUpgradeableMachine; }
        private static IItemHandlerModifiable slot(BlockEntity tile) {
            return ((com.blakebr0.mysticalagriculture.api.machine.IUpgradeableMachine) tile).getUpgradeInventory();
        }
        @Override public List<ItemStack> upgrades(BlockEntity tile) { return List.of(slot(tile).getStackInSlot(0).copy()); }
        @Override public boolean improves(ItemStack stack) { return stack.getItem() instanceof com.blakebr0.mysticalagriculture.api.machine.IMachineUpgrade; }
        @Override public boolean takes(BlockEntity tile, ItemStack upgrade) { return room(slot(tile), upgrade); }
        @Override public boolean install(BlockEntity tile, ItemStack upgrade) { return insert(slot(tile), upgrade); }
    }
}
