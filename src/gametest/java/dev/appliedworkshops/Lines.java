package dev.appliedworkshops;
import com.enderio.api.conduit.ConduitData;
import com.enderio.api.conduit.ConduitType;
import com.enderio.api.misc.RedstoneControl;
import com.enderio.conduits.common.conduit.ConduitBlockItem;
import com.enderio.conduits.common.conduit.ConduitGraphObject;
import com.enderio.conduits.common.conduit.block.ConduitBlockEntity;
import com.enderio.conduits.common.conduit.connection.DynamicConnectionState;
import com.enderio.conduits.common.conduit.connection.StaticConnectionStates;
import com.enderio.conduits.common.conduit.type.energy.EnergyConduitData;
import com.enderio.conduits.common.init.EIOConduitTypes;
import com.enderio.conduits.common.network.ConduitSavedData;
import dev.gigaherz.graph3.Graph;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import mekanism.api.math.FloatingLong;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.util.UnitDisplayUtils.EnergyUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.items.ItemHandlerHelper;

/** The pipes of one mod with something at their ends. Places count from the corner of the box, and those outside stay at home. */
abstract class Lines {
    final RealSite t;

    Lines(RealSite t) { this.t = t; }

    abstract void lay(BlockPos at, String what);
    abstract void end(BlockPos at, Direction side, String what, boolean pull);
    abstract void battery(BlockPos at, Direction out);
    /** Adds some, and tells how much is in there now. */
    abstract long charge(BlockPos at, long more);
    /** What is in the pipe itself. */
    abstract long inside(BlockPos at, String what);
    /** What a player does to one side with a wrench. */
    abstract void cut(BlockPos at, Direction side, String what);
    /** Whether that side is connected, to another pipe or to anything else. */
    abstract boolean tied(BlockPos at, Direction side, String what);
    abstract boolean ghost(ServerLevel level, BlockPos pos, String what);
    /** Leaves one there, as if the level had been saved before the set left, and not since. */
    abstract void haunt(BlockPos at, String what);

    private boolean boxed(BlockPos at) { return at.getX() >= 0 && at.getX() < t.size.getX() && at.getZ() >= 0 && at.getZ() < t.size.getZ(); }
    ServerLevel level(BlockPos at) { return boxed(at) ? t.level() : t.home; }
    BlockPos pos(BlockPos at) { return (boxed(at) ? t.corner() : t.origin).offset(at); }
    <T> T tile(BlockPos at, Class<T> type) {
        var tile = level(at).getBlockEntity(pos(at));
        t.h.assertTrue(type.isInstance(tile), "Found " + tile + " at " + at);
        return type.cast(tile);
    }

    void store(BlockPos at, Direction out, String what) {
        switch (what) {
            case "item" -> t.home.setBlockAndUpdate(pos(at), Blocks.CHEST.defaultBlockState());
            case "fluid" -> t.install(at.getX(), at.getY(), at.getZ(), "mekanism:basic_fluid_tank");
            default -> battery(at, out);
        }
    }
    net.minecraftforge.items.IItemHandler items(BlockPos at) { return Caps.at(level(at), ForgeCapabilities.ITEM_HANDLER, pos(at), Direction.UP); }
    net.minecraftforge.fluids.capability.IFluidHandler fluid(BlockPos at) { return Caps.at(level(at), ForgeCapabilities.FLUID_HANDLER, pos(at), Direction.UP); }

    long amount(BlockPos at, String what) {
        if (what.equals("energy")) return charge(at, 0);
        if (what.equals("fluid")) return fluid(at).getFluidInTank(0).getAmount();
        long count = 0;
        for (int slot = 0; slot < items(at).getSlots(); slot++) count += items(at).getStackInSlot(slot).getCount();
        return count;
    }

    /** What went in. */
    long add(BlockPos at, String what) {
        return switch (what) {
            case "item" -> 2 - ItemHandlerHelper.insertItem(items(at), new ItemStack(Items.COBBLESTONE, 2), false).getCount();
            case "fluid" -> fluid(at).fill(new FluidStack(Fluids.WATER, 10), FluidAction.EXECUTE);
            default -> -charge(at, 0) + charge(at, 10);
        };
    }

    /** What is in all pipes of the box. */
    long sum(String what) {
        return BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(t.size).offset(-1, -1, -1)).mapToLong(at -> inside(at, what)).sum();
    }

    static final class Conduits extends Lines {
        Conduits(RealSite t) { super(t); }

        /** Those that need another mod are registered without the second half of their name. */
        static ConduitType<?> conduit(String what) {
            var all = EIOConduitTypes.REGISTRY.get();
            return Objects.requireNonNull(all.getValue(new ResourceLocation("enderio", all.containsKey(new ResourceLocation("enderio", what)) ? what : what + "_conduit")), what);
        }

        /** Into the cell itself: the first one as a block, and the others by using them on it. */
        @Override void lay(BlockPos at, String what) {
            var stack = conduit(what).getConduitItem().getDefaultInstance();
            t.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos(at)), Direction.UP, pos(at), false);
            var state = t.home.getBlockState(pos(at));
            var result = state.isAir() ? ((ConduitBlockItem) stack.getItem()).place(new BlockPlaceContext(t.player, InteractionHand.MAIN_HAND, stack, hit))
                    : state.use(t.home, t.player, InteractionHand.MAIN_HAND, hit);
            t.h.assertTrue(result.consumesAction() && tile(at, ConduitBlockEntity.class).getBundle().getTypes().contains(conduit(what)), "Cannot lay " + what + " at " + at);
        }

        @Override void end(BlockPos at, Direction side, String what, boolean pull) {
            var tile = tile(at, ConduitBlockEntity.class);
            var now = tile.getBundle().getConnectionState(side, conduit(what));
            t.h.assertTrue(now instanceof DynamicConnectionState, what + " at " + at + " does not end there: " + now);
            tile.handleConnectionStateUpdate(side, conduit(what), ((DynamicConnectionState) now).withEnabled(false, !pull).withEnabled(true, pull)
                    .withRedstoneMode(pull ? RedstoneControl.ALWAYS_ACTIVE : RedstoneControl.NEVER_ACTIVE));
        }

        @Override void battery(BlockPos at, Direction out) {
            t.install(at.getX(), at.getY(), at.getZ(), "mekanism:basic_energy_cube");
            tile(at, TileEntityEnergyCube.class).setFacing(out);
        }

        /** In FE, like what is in the conduits. */
        @Override long charge(BlockPos at, long more) {
            var store = tile(at, TileEntityEnergyCube.class).getEnergyContainers(null).get(0);
            store.setEnergy(store.getEnergy().add(EnergyUnit.FORGE_ENERGY.convertFrom(FloatingLong.create(more))));
            return EnergyUnit.FORGE_ENERGY.convertTo(store.getEnergy()).longValue();
        }

        Object data(BlockPos at, String what) { return tile(at, ConduitBlockEntity.class).getBundle().getNodeFor(conduit(what)).getConduitData(); }

        @Override long inside(BlockPos at, String what) {
            return what.equals("energy") && level(at).getBlockEntity(pos(at)) instanceof ConduitBlockEntity tile && tile.getBundle().getTypes().contains(conduit(what))
                    ? ((EnergyConduitData) data(at, what)).getStored() : 0;
        }

        /** What clicking the connection with a wrench does. */
        @Override void cut(BlockPos at, Direction side, String what) {
            var type = conduit(what);
            var one = tile(at, ConduitBlockEntity.class);
            if (one.getBundle().getConnectionState(side, type) instanceof DynamicConnectionState end) {
                one.getBundle().setConnectionState(side, type, end.withoutConnection());
                one.getBundle().getNodeFor(type).clearState(side);
            } else {
                var other = tile(at.relative(side), ConduitBlockEntity.class);
                one.getBundle().setConnectionState(side, type, StaticConnectionStates.DISABLED);
                other.getBundle().setConnectionState(side.getOpposite(), type, StaticConnectionStates.DISABLED);
                other.updateShape();
                other.updateConnectionToData(type);
                var here = one.getBundle().getNodeFor(type);
                var there = other.getBundle().getNodeFor(type);
                here.getGraph().removeSingleEdge(here, there);
                here.getGraph().removeSingleEdge(there, here);
                ConduitSavedData.addPotentialGraph(type, here.getGraph(), level(at));
                ConduitSavedData.addPotentialGraph(type, there.getGraph(), level(at));
            }
            one.updateShape();
            one.updateConnectionToData(type);
        }
        @Override boolean tied(BlockPos at, Direction side, String what) { return tile(at, ConduitBlockEntity.class).getBundle().getConnectionState(side, conduit(what)).isConnection(); }

        @Override boolean ghost(ServerLevel level, BlockPos pos, String what) {
            var networks = (Map<?, ?>) PowerCut.secret(ConduitSavedData.class, "networks", ConduitSavedData.get(level));
            return networks.values().stream().flatMap(all -> ((List<?>) all).stream()).flatMap(network -> ((Graph<?>) network).getObjects().stream())
                    .anyMatch(node -> ((ConduitGraphObject<?>) node).getPos().equals(pos));
        }

        @Override void haunt(BlockPos at, String what) { haunt(t.home, t.origin.offset(at), conduit(what)); }
        private static <T extends ConduitData<T>> void haunt(ServerLevel level, BlockPos pos, ConduitType<T> type) {
            var node = new ConduitGraphObject<>(pos, type.createConduitData(level, pos));
            Graph.integrate(node, List.of());
            ConduitSavedData.addPotentialGraph(type, node.getGraph(), level);
            ConduitSavedData.get(level).putUnloadedNodeIdentifier(type, pos, node);
        }
    }
}
