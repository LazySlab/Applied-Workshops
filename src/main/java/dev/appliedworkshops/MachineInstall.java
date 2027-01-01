package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Puts a machine into a bay straight from its item. The item places itself there as it would in the world: every mod
 * has its own way of carrying contents, owners and settings over, and nobody but the item knows them all.
 */
final class MachineInstall {
    private static final Logger LOG = LogUtils.getLogger();

    private MachineInstall() {}

    /**
     * Takes machines from exactly this stack of the player's, as many as there is room for. Of chests and the like it takes
     * just one: a workshop hardly needs more, and each would have to be taken out by hand again.
     */
    static @Nullable Component all(CoreBlockEntity core, Workshop group, ItemStack stack, ServerPlayer player) {
        boolean chest = stack.getItem() instanceof BlockItem item && AreaRules.stores(item.getBlock().defaultBlockState());
        return install(core, group, stack, player, chest ? 1 : stack.getCount());
    }

    /** A refusal changes nothing, or leaves the rest where it was. */
    static @Nullable Component install(CoreBlockEntity core, Workshop group, ItemStack stack, ServerPlayer player, int most) {
        if (!(core.getLevel() instanceof ServerLevel home) || !home.getServer().isSameThread()
                || MachineMover.MOVING.get() != null || !core.canManage(player)) return message("invalid");
        Room room = core.room();
        if (room == null || !room.workshops.contains(group)) return message("workshop_gone");
        ServerLevel storage = home.getServer().getLevel(Machine.ROOMS);
        if (storage == null || storage.captureBlockSnapshots) {
            return MachineMover.logged(message("no_dimension"), room, home, core.getBlockPos());
        }
        MachineMover.MOVING.set(true);
        try {
            if (!MachineRecovery.retry(storage, core, room)) return message("on_hold");
            // Asked as if it were put above the core first. Nobody can claim the rooms, and some servers let nobody build on unclaimed land.
            BlockPos top = core.getBlockPos().above();
            if (!player.mayBuild() || !home.mayInteract(player, top) || !MachinePolicy.permitted(home, player, Stream.of(new BlockEvent.EntityPlaceEvent(
                    BlockSnapshot.create(home.dimension(), home, top), core.getBlockState(), player)))) return message("protected");
            // Some mods take the question for the deed and change things.
            if (!core.canManage(player) || core.room() != room || !room.workshops.contains(group)
                    || stack.isEmpty() || player.containerMenu.getCarried() != stack && !player.getInventory().hasAnyMatching(held -> held == stack)) return message("changed");
            // Opened before the item is placed, which may use up contents that are kept outside of it.
            try (var record = MoveJournal.batch(home.getServer())) {
                Component error = record == null ? message("not_recorded") : null;
                for (int done = 0; done < most && error == null; done++) {
                    error = room.used() >= room.capacity() ? message("bays_full") : build(storage, core, room, group, stack, player);
                }
                return error;
            }
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Could not install {} in room {}", stack, room.id, ex);
            return message("copy_error");
        } finally {
            MachineMover.MOVING.remove();
        }
    }

    private static @Nullable Component build(ServerLevel storage, CoreBlockEntity core, Room room, Workshop group,
                                             ItemStack stack, ServerPlayer player) {
        BlockPos pos = MachineSites.allocate(storage, room);
        if (pos == null) return MachineMover.logged(message("blocked"), room, storage, core.getBlockPos());
        ChunkPos chunk = new ChunkPos(pos);
        MachineSites.ticket(storage, room, chunk, true);
        Machine site = new Machine(pos, Direction.NORTH, stack); // The ports only need its ID. Which way it faces shows once it stands.
        boolean ports = false, done = false;
        BlockEntity tile = null;
        try {
            ports = MachinePorts.install(storage, pos, core, group, site);
            if (!ports) return MachineMover.logged(message("blocked"), room, storage, pos);
            Component error = place(storage, pos, stack.copyWithCount(1), player);
            if (error != null) return error;
            tile = storage.getBlockEntity(pos);
            // What Forge does as soon as a placement by hand is final.
            storage.getBlockState(pos).onPlace(storage, pos, MachineMover.AIR, false);
            BlockState state = storage.getBlockState(pos);
            storage.markAndNotifyBlock(pos, storage.getChunkAt(pos), MachineMover.AIR, state, Block.UPDATE_ALL, 512);
            if (!MachineMover.owns(storage, pos, tile)) return MachineMover.logged(message("copy_error"), room, storage, pos);
            var machine = new Machine(site.id, pos, MachinePolicy.front(state, tile), new ItemStack(state.getBlock()), null);
            try (var step = MoveJournal.begin(storage.getServer(), MoveJournal.Move.made(room, group, machine,
                    Blueprint.capture(storage, pos, new Vec3i(1, 1, 1)), List.of()))) {
                group.machines.add(machine);
                done = true;
                step.done();
            }
            group.adoptName();
            stack.shrink(1);
            core.dirty();
            return null;
        } finally {
            if (!done) {
                if (tile != null) MachineMover.discardShell(storage, pos, tile, MachineMover.AIR);
                if (ports) MachinePorts.remove(storage, pos);
                MachineSites.release(storage, room, chunk);
            }
        }
    }

    /** Every block touched in here is on record, and is put back before anybody hears of it if the machine cannot stay. */
    private static @Nullable Component place(ServerLevel storage, BlockPos pos, ItemStack one, ServerPlayer player) {
        var changes = storage.capturedBlockSnapshots;
        boolean done = false;
        storage.captureBlockSnapshots = true;
        try {
            var item = (BlockItem) one.getItem();
            // Not the player in person: placing may read hands, inventory and sneaking, or load chunks around the placer.
            var standIn = FakePlayerFactory.get(storage, player.getGameProfile());
            var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
            var context = new BlockPlaceContext(storage, standIn, InteractionHand.MAIN_HAND, one, hit);
            Component error = rehearse(storage, pos, item.getBlock(), context, player);
            if (error != null) return error;
            if (!item.place(context).consumesAction() || changes.stream().anyMatch(change -> !change.getPos().equals(pos))) {
                return message("multiblock");
            }
            BlockEntity tile = storage.getBlockEntity(pos);
            error = tile == null ? message("cannot_store", AppliedWorkshops.name(item.getBlock().defaultBlockState()))
                    : MachinePolicy.check(storage, pos, storage.getBlockState(pos), tile, player);
            done = error == null;
            return error;
        } finally {
            var seen = new HashSet<BlockPos>();
            // The first record of a place is what stood there before.
            if (!done) for (var change : List.copyOf(changes)) if (seen.add(change.getPos())) {
                takeBack(storage, change.getPos(), change.getReplacedBlock());
                if (change.getTag() != null && (Object) storage.getBlockEntity(change.getPos()) instanceof BlockEntity before) before.load(change.getTag());
            }
            storage.captureBlockSnapshots = false;
            changes.clear();
        }
    }

    /**
     * What the item would become. Its own code may use up contents that are kept outside the item, so everything that
     * can be refused beforehand has to be.
     */
    private static @Nullable Component rehearse(ServerLevel storage, BlockPos pos, Block block, BlockPlaceContext context, ServerPlayer player) {
        ItemStack one = context.getItemInHand();
        BlockState wanted = block.getStateForPlacement(context);
        BlockState state = noted(one, wanted == null ? block.defaultBlockState() : wanted);
        Component error;
        boolean clean = false;
        try {
            storage.getChunkAt(pos).setBlockState(pos, state, false);
            BlockEntity tile = storage.getBlockEntity(pos);
            if (tile == null) error = message("cannot_store", AppliedWorkshops.name(state));
            else {
                BlockItem.updateCustomBlockEntityTag(storage, player, pos, one);
                error = MachinePolicy.check(storage, pos, state, tile, player);
            }
            if (error == null) error = MachinePolicy.guarded(one, player);
            if (error == null && !state.canSurvive(storage, pos)) error = message("needs_neighbors");
            if (error == null) {
                // Network blocks join their network now, but not while their placement could still be undone.
                storage.captureBlockSnapshots = false;
                storage.getBlockState(pos).onPlace(storage, pos, MachineMover.AIR, false);
                // It leaves the room by being read from its own save at another place. What fails at that would never get out.
                var twin = BlockEntity.loadStatic(pos.above(), state, tile.saveWithId());
                if (twin == null || twin.getType() != tile.getType()) error = message("unreadable", AppliedWorkshops.name(state));
            }
        } finally {
            storage.captureBlockSnapshots = true;
            clean = takeBack(storage, pos, MachineMover.AIR);
        }
        // Some of them cannot leave it again without an error. Such a block could never be taken out of the room.
        return error == null && !clean ? message("needs_neighbors") : error;
    }

    /** An item may say how its block is to stand there. The game does this only while it places one. */
    private static BlockState noted(ItemStack one, BlockState state) {
        var wishes = one.getTagElement(BlockItem.BLOCK_STATE_TAG);
        if (wishes == null) return state;
        for (String name : wishes.getAllKeys()) {
            var property = state.getBlock().getStateDefinition().getProperty(name);
            if (property != null) state = with(state, property, wishes.get(name).getAsString());
        }
        return state;
    }
    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(wish -> state.setValue(property, wish)).orElse(state);
    }

    /** Straight from the chunk: Level.setBlock would bring an empty block entity back just to take its picture. */
    private static boolean takeBack(ServerLevel storage, BlockPos pos, BlockState before) {
        var chunk = storage.getChunkAt(pos);
        BlockState state = chunk.getBlockState(pos);
        boolean clean = true;
        // The block entity first, or the block would drop its contents.
        for (Runnable step : new Runnable[] {() -> chunk.removeBlockEntity(pos), () -> chunk.setBlockState(pos, before, true)}) {
            try {
                step.run();
            } catch (RuntimeException ex) {
                LOG.warn("{} complained while it was taken back at {}", state, pos, ex);
                clean = false;
            }
        }
        // The player still has the item. LooseItems would bring whatever fell out of it to the network.
        storage.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2), drop -> drop.tickCount == 0).forEach(ItemEntity::discard);
        return clean;
    }
}
