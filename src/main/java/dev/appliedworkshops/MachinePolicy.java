package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.networking.IInWorldGridNodeHost;
import appeng.blockentity.AEBaseBlockEntity;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.LockCode;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Any single block with its own data may be stored; the player judges whether it is useful. Only structures,
 * other players' machines and blocks marked as fixed are refused; MachineMover rehearses the rest first.
 */
final class MachinePolicy {
    private static final List<TagKey<Block>> FIXED = List.of(tag("appliedworkshops:immovable"), tag("forge:immovable"));
    /** Aimed at movers that take one block after the other. What was seen to survive as a whole set is let through as one. */
    private static final List<TagKey<Block>> FRAGILE = List.of(tag("forge:relocation_not_supported"),
            tag("ae2:blacklisted/spatial"), tag("mekanism:cardboard_blacklist"));
    private static final TagKey<Block> MOVABLE = tag("appliedworkshops:movable_structures");
    private static final Set<String> MEK_MACHINES = Set.of("enrichment_chamber", "crusher", "energized_smelter",
            "osmium_compressor", "combiner", "metallurgic_infuser", "purification_chamber", "chemical_injection_chamber",
            "chemical_infuser", "chemical_oxidizer", "chemical_dissolution_chamber", "chemical_washer",
            "chemical_crystallizer", "electrolytic_separator", "rotary_condensentrator", "precision_sawmill",
            "nutritional_liquifier", "pigment_extractor", "painting_machine", "formulaic_assemblicator",
            "antiprotonic_nucleosynthesizer");

    private static TagKey<Block> tag(String id) {
        return TagKey.create(Registries.BLOCK, new ResourceLocation(id));
    }

    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    /** Other mods name their structure types this way; a lone piece of one must not leave its structure. */
    private static final ClassValue<Boolean> STRUCTURE = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            String name = type.getSimpleName().toLowerCase(Locale.ROOT);
            if (name.contains("multiblock")) return true;
            for (Class<?> parent : type.getInterfaces()) if (get(parent)) return true;
            return type.getSuperclass() != null && get(type.getSuperclass());
        }
    };

    /** Whether this is a part of some multiblock, as far as its name can tell. */
    static boolean structural(BlockEntity tile) { return STRUCTURE.get(tile.getClass()); }

    /** Machines whose extraction behaviour was checked one by one. Others get the generic input guard in Routing. */
    static boolean reviewed(ItemStack icon) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(icon.getItem());
        String path = id.getPath();
        return switch (id.getNamespace()) {
            case "minecraft" -> switch (path) {
                case "furnace", "blast_furnace", "smoker", "barrel", "chest", "brewing_stand", "crafter" -> true;
                default -> false;
            };
            case "ae2" -> path.equals("inscriber") || path.equals("molecular_assembler") || path.equals("charger");
            case "expatternprovider" -> path.equals("ex_inscriber");
            case "ironfurnaces" -> path.endsWith("_furnace");
            case "enderio" -> path.equals("sag_mill");
            case "industrialforegoing" -> path.equals("dissolution_chamber") || path.equals("resourceful_furnace")
                    || path.equals("latex_processing_unit");
            case "mekanism" -> MEK_MACHINES.contains(path) || path.endsWith("_factory");
            default -> false;
        };
    }

    static @Nullable Component check(ServerLevel level, BlockPos pos, BlockState state, BlockEntity entity, ServerPlayer player) {
        ItemStack icon = new ItemStack(state.getBlock());
        if (unbreakable(level, pos, state)) return message("unbreakable", AppliedWorkshops.name(state));
        if (surrounds(player, state)) return message("around_core");
        if (Structures.halved(state) || state.getOptionalValue(BlockStateProperties.CHEST_TYPE).orElse(ChestType.SINGLE) != ChestType.SINGLE
                || Structures.bound(level, pos) != null || Structures.beyond(level, new BoundingBox(pos), pos) != null
                || !reviewed(icon) && (structural(entity) || STRUCTURE.get(state.getBlock().getClass())) || Structures.masterful(entity)) {
            return message("multiblock");
        }
        boolean fixed = fixed(state, MEKANISM && Mek.single(state, entity));
        if (fixed && !fixed(state, true)) return message("multiblock"); // As a set it could come.
        if (fixed) return message("stays_outside", AppliedWorkshops.name(state));
        // Some mods have an air that does something. There is nothing to get hold of.
        if (icon.isEmpty() || state.isAir() || !entity.getType().isValid(state)) return message("cannot_store", AppliedWorkshops.name(state));
        if (MEKANISM && Mek.structure(state, entity)) return message("multiblock");
        // A provider, an interface or a molecular assembler. It would swallow what it is fed, and never do a thing with it.
        if (entity instanceof IInWorldGridNodeHost && Arrays.stream(Direction.values())
                .allMatch(side -> Caps.at(level, ForgeCapabilities.ENERGY, pos, side) == null)) {
            return message(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("molecular_assembler") ? "crafting_outside" : "network_needed");
        }
        if (!state.getFluidState().isEmpty()) return message("waterlogged");
        if (entity instanceof BeehiveBlockEntity hive && !AreaRules.simulated(hive)) return message("bees_lost", AppliedWorkshops.name(state));
        var data = MachineContents.data(entity);
        return data == null ? message("unreadable", AppliedWorkshops.name(state)) : guarded(level, pos, state, entity, data, player);
    }

    /** Nobody can take bedrock anywhere, nor the walls inside a compact machine. Asked first: whatever else there is to say about them does not matter. */
    static boolean unbreakable(ServerLevel level, BlockPos pos, BlockState state) { return state.getDestroySpeed(level, pos) < 0; }

    /** Whoever stores something is at his core. If that is inside a compact machine, taking in this very one would lock them both in. That mod has walls to build with, too, which lead nowhere. */
    static boolean surrounds(ServerPlayer player, BlockState state) {
        return state.hasBlockEntity() && player.level().dimension().location().getNamespace().equals("compactmachines")
                && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("compactmachines");
    }

    /** Whether this block has to stay where it is and does its work outside, such as a digital miner. Our own always do: a core is known by its place. */
    static boolean fixed(BlockState state, boolean wholeSet) {
        return FIXED.stream().anyMatch(state::is) || FRAGILE.stream().anyMatch(state::is) && !(wholeSet && state.is(MOVABLE))
                || BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals(AppliedWorkshops.ID);
    }

    /** Whether he is kept off it. Whose it is does not matter by itself: anybody can dig it up, unless the land is claimed. */
    static @Nullable Component guarded(ServerLevel level, BlockPos pos, BlockState state, BlockEntity entity, CompoundTag data, ServerPlayer player) {
        // Asking a locked container itself makes it click and complain to the player each time.
        if (entity instanceof BaseContainerBlockEntity container && !(data.contains("Lock")
                ? LockCode.fromTag(data).unlocksWith(player.getMainHandItem()) : container.canOpen(player))) return message("locked");
        return MEKANISM && !Mek.accessible(entity, player) ? message("not_yours") : null;
    }

    /** The same for one that is not placed yet. Mekanism writes its owner on the item, and only hands him over once it stands there. */
    static @Nullable Component guarded(ItemStack machine, ServerPlayer player) { return MEKANISM && !Mek.accessible(machine, player) ? message("not_yours") : null; }

    /** Whether somebody else keeps any of it private. Out in the world he could not dig that up either. */
    static boolean kept(ServerLevel level, BoundingBox box, ServerPlayer player) {
        return MEKANISM && BlockPos.betweenClosedStream(box).anyMatch(pos -> (Object) level.getBlockEntity(pos) instanceof BlockEntity entity
                && !Mek.accessible(entity, player));
    }

    /**
     * Posts what other mods would get to hear if the player did this by hand, and stops at the first one that forbids it.
     * Some of them answer a broken block by digging on with the tool in hand, so the hand is empty meanwhile. Others look
     * up land claims in the dimension the player is in instead of the one of the block, so that is where he has to be.
     */
    static boolean permitted(ServerLevel level, ServerPlayer player, Stream<? extends BlockEvent> events) {
        var hotbar = player.getInventory().items;
        int slot = player.getInventory().selected;
        ItemStack tool = hotbar.get(slot);
        ServerLevel here = player.serverLevel();
        hotbar.set(slot, ItemStack.EMPTY);
        player.setServerLevel(level);
        try {
            return events.noneMatch(MinecraftForge.EVENT_BUS::post);
        } finally {
            player.setServerLevel(here);
            ItemStack received = hotbar.get(slot);
            hotbar.set(slot, tool);
            if (!received.isEmpty()) player.getInventory().placeItemBackInInventory(received);
            // A refusal may have told the client about the empty hand.
            if (!tool.isEmpty()) player.connection.send(new ClientboundContainerSetSlotPacket(-2, 0, slot, tool));
        }
    }

    static Direction front(BlockState state, BlockEntity entity) {
        return entity instanceof AEBaseBlockEntity ae ? ae.getFront() : front(state);
    }
    static Direction front(BlockState state) {
        for (var property : state.getProperties()) {
            if (property.getName().equals("facing") && state.getValue(property) instanceof Direction facing) return facing;
        }
        return Direction.NORTH;
    }

    private static final class Mek {
        static boolean structure(BlockState state, BlockEntity entity) {
            return entity instanceof mekanism.common.lib.multiblock.IMultiblock
                    || entity instanceof mekanism.common.lib.multiblock.IInternalMultiblock
                    || entity instanceof mekanism.common.lib.multiblock.IStructuralMultiblock
                    || entity instanceof mekanism.common.tile.TileEntityBoundingBlock
                    || mekanism.common.block.attribute.Attribute.has(state,
                            mekanism.common.block.attribute.AttributeHasBounding.class);
        }

        /** The reaction chamber and its factories are listed along with the tall machines, but they are blocks like any other. */
        static boolean single(BlockState state, BlockEntity entity) {
            return entity instanceof mekanism.common.tile.base.TileEntityMekanism && !structure(state, entity);
        }

        static boolean accessible(ICapabilityProvider machine, ServerPlayer player) {
            return mekanism.api.security.ISecurityUtils.INSTANCE.canAccess(player, machine);
        }
    }
}
