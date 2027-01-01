package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.blockentity.AEBaseBlockEntity;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Takes a machine out of its bay as an item, and all that was in it with it. It is broken right there as if its owner did it by hand: some machines
 * keep everything on their item, others throw it all out, and nobody but they know. If anything is missing then, the machine is put back as it was.
 */
final class MachinePickup {
    private static final Logger LOG = LogUtils.getLogger();
    private final ServerLevel rooms;
    private final Machine machine;
    private final BlockPos pos;
    private final BlockState state;
    private final BlockEntity tile;
    private final Blueprint set;
    /** Not the player in person: whatever it is that mods do to somebody who breaks things, it is meant for one who stands there. */
    private final FakePlayer hand;
    private final ItemStack tool = new ItemStack(Items.NETHERITE_PICKAXE);
    private final Map<AEKey, Long> before;
    private final List<ItemStack> found = new ArrayList<>();
    private int experience;
    /** Whoever lived in there and got out. */
    private @Nullable Component escaped;

    private MachinePickup(ServerLevel rooms, Machine machine, ServerPlayer player) {
        this.rooms = rooms;
        this.machine = machine;
        pos = machine.pos;
        state = rooms.getBlockState(pos);
        tile = rooms.getBlockEntity(pos);
        set = Blueprint.capture(rooms, pos, new Vec3i(1, 1, 1));
        hand = FakePlayerFactory.get(rooms, player.getGameProfile());
        rooms.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(Enchantments.SILK_TOUCH).ifPresent(gentle -> tool.enchant(gentle, 1));
        before = MachineContents.inside(rooms, machine);
    }

    /** Null once the player has it. */
    static @Nullable Component take(ServerLevel rooms, CoreBlockEntity core, Room room, Workshop group, Machine m, ServerPlayer player) {
        var bag = player.getInventory();
        if (bag.getFreeSlot() < 0 && bag.getSlotWithRemainingSpace(m.icon) < 0) return message("inventory_full");
        var job = new MachinePickup(rooms, m, player);
        if (job.set.unreadable(rooms, m.pos, Blueprint.EVERYWHERE) instanceof Component stuck) return stuck; // It has to go back if anything is missing.
        try (var step = MoveJournal.begin(rooms.getServer(), MoveJournal.Move.unmade(room, group, m, job.set))) {
            if (step == null) return message("not_recorded");
            Component refusal = job.run(player);
            if (refusal != null && job.untouched()) return refusal;
            if (job.vacant() || rooms.getBlockState(m.pos).is(job.state.getBlock())) job.set.clear(rooms, m.pos, Blueprint.EVERYWHERE); // Of the water it stood in as well.
            if (refusal == null) step.done();
            else if (job.set.place(rooms, m.pos) instanceof Component stuck) {
                LOG.error("{} of room {} cannot return to its bay: {}", job.state, room.id, stuck.getString());
                return MachineMover.hold(rooms, core, room, group, m, job.set, step);
            } else {
                MachinePorts.install(rooms, m.pos, core, group, m); // What is as tall as a tree takes away whatever is above it.
                job.set.announce(rooms, m.pos, true);
                step.back();
                return refusal;
            }
        }
        MachineMover.vacate(rooms, core, room, group, m);
        ExperienceOrb.award(player.serverLevel(), player.position(), job.experience);
        return null;
    }

    private @Nullable Component run(ServerPlayer player) {
        try {
            Component lost = spilt();
            if (lost == null) {
                dismantle();
                lost = lost();
            }
            if (lost != null) return message("pick_up_loses", lost);
            found.addAll(machine.fittings());
            return CoreActions.give(player, found);
        } catch (RuntimeException | LinkageError ex) {
            LOG.warn("{} at {} cannot be picked up", state, pos, ex);
            return message("pick_up_loses", AppliedWorkshops.name(state));
        }
    }

    private boolean untouched() {
        return MachineMover.owns(rooms, pos, tile) && rooms.getBlockState(pos) == state && MachineContents.inside(rooms, machine).equals(before);
    }

    /**
     * What is in a tank that the item does not keep. That has to be known before: it is gone for good, and what is radioactive would get out.
     * Some mods empty a machine as soon as they are asked what it drops, so they are asked about a twin.
     */
    private @Nullable Component spilt() {
        var tanks = new HashMap<>(before);
        tanks.keySet().removeIf(AEItemKey.class::isInstance);
        if (tanks.isEmpty()) return null;
        var twin = BlockEntity.loadStatic(pos, state, set.tiles.get(BlockPos.ZERO).copy(), rooms.registryAccess());
        twin.setLevel(rooms);
        return missing(tanks, Block.getDrops(state, rooms, pos, twin, hand, tool));
    }

    /** Just what {@link net.minecraft.server.level.ServerPlayerGameMode#destroyBlock} does. AE2 has a way of its own for its machines, which keeps their names. */
    private void dismantle() {
        var bag = hand.getInventory();
        var aside = new Inventory(hand); // Somebody else may use the same one.
        aside.replaceWith(bag);
        bag.clearContent();
        try {
            LooseItems.collecting(this::caught, () -> {
                if (tile instanceof AEBaseBlockEntity machine) machine.disassembleWithWrench(hand, rooms, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false), tool);
                if (!MachineMover.owns(rooms, pos, tile)) return; // AE2 has chests that make no use of that.
                hand.setItemInHand(InteractionHand.MAIN_HAND, tool);
                BlockState now = state.getBlock().playerWillDestroy(rooms, pos, state, hand);
                boolean given = found.stream().anyMatch(this::itself); // Create's clipboard would do it once more. No player ever sees that, it comes off when he touches it.
                if (!now.onDestroyedByPlayer(rooms, pos, hand, true, rooms.getFluidState(pos))) return;
                now.getBlock().destroy(rooms, pos, now);
                if (!given) now.getBlock().playerDestroy(rooms, hand, pos, now, tile, tool.copy());
            });
            bag.removeItem(tool);
            for (int i = 0; i < bag.getContainerSize(); i++) if (!bag.getItem(i).isEmpty()) found.add(bag.getItem(i));
        } finally {
            bag.replaceWith(aside);
        }
    }

    private boolean caught(Entity entity) {
        if (entity instanceof ItemEntity item) found.add(item.getItem());
        else if (entity instanceof ExperienceOrb orb) experience += orb.getValue();
        else if (escaped == null) escaped = entity.getName();
        return true;
    }

    private @Nullable Component lost() {
        if (escaped != null) return escaped;
        long others = before.entrySet().stream().filter(entry -> entry.getKey() instanceof AEItemKey item && item.getItem() == state.getBlock().asItem()).mapToLong(Map.Entry::getValue).sum();
        if (!vacant() || found.stream().filter(this::itself).mapToLong(ItemStack::getCount).sum() <= others) return AppliedWorkshops.name(state);
        return missing(before, found);
    }

    private boolean vacant() {
        BlockState left = rooms.getBlockState(pos);
        return left.isAir() || left.getBlock() instanceof LiquidBlock;
    }

    private boolean itself(ItemStack stack) { return stack.is(state.getBlock().asItem()); }

    /** The first thing that there is less of than there was, counting what the machine still holds as an item. */
    private @Nullable Component missing(Map<AEKey, Long> wanted, List<ItemStack> stacks) {
        var have = new HashMap<AEKey, Long>();
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) continue;
            have.merge(AEItemKey.of(stack), (long) stack.getCount(), Long::sum);
            if (itself(stack)) kept(stack).forEach((key, amount) -> have.merge(key, amount, Long::sum));
        }
        return wanted.entrySet().stream().filter(entry -> have.getOrDefault(entry.getKey(), 0L) < entry.getValue()).findFirst()
                .map(entry -> entry.getKey().getDisplayName()).orElse(null);
    }

    private Map<AEKey, Long> kept(ItemStack stack) {
        var kept = MachineContents.inside(stack, rooms.registryAccess());
        // Some only write down a number, or where to find it. They know what they mean by that.
        if (state.getBlock() instanceof EntityBlock block && block.newBlockEntity(pos, state) instanceof BlockEntity twin) {
            twin.setLevel(rooms);
            stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).loadInto(twin, rooms.registryAccess());
            twin.applyComponentsFromItemStack(stack);
            MachineContents.inside(twin, rooms.registryAccess()).forEach((key, amount) -> kept.merge(key, amount, Math::max));
        }
        return kept;
    }
}
