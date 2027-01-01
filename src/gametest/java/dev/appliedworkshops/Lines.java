package dev.appliedworkshops;

import aztech.modern_industrialization.machines.blockentities.AbstractStorageMachineBlockEntity;
import aztech.modern_industrialization.pipes.api.PipeNetworkNode;
import aztech.modern_industrialization.pipes.api.PipeNetworkType;
import aztech.modern_industrialization.pipes.fluid.FluidNetworkData;
import aztech.modern_industrialization.pipes.fluid.FluidPipeScreenHandler;
import aztech.modern_industrialization.pipes.impl.PipeBlockEntity;
import aztech.modern_industrialization.pipes.impl.PipeNetworks;
import aztech.modern_industrialization.pipes.item.ItemPipeScreenHandler;
import aztech.modern_industrialization.thirdparty.fabrictransfer.api.fluid.FluidVariant;
import aztech.modern_industrialization.util.Simulation;
import com.enderio.enderio.api.EnderIORegistries;
import com.enderio.enderio.api.conduits.Conduit;
import com.enderio.enderio.api.io.RedstoneControl;
import com.enderio.enderio.content.conduits.ConduitBlockItem;
import com.enderio.enderio.content.conduits.bundle.ConduitBundleBlockEntity;
import com.enderio.enderio.content.conduits.network.ConduitNetworkSavedData;
import com.enderio.enderio.content.conduits.network.ConduitNodeImpl;
import com.enderio.enderio.content.conduits.type.energy.EnergyConduitConnectionConfig;
import com.enderio.enderio.content.conduits.type.fluid.FluidConduitConnectionConfig;
import com.enderio.enderio.content.conduits.type.item.ItemConduitConnectionConfig;
import com.mojang.datafixers.util.Pair;
import mekanism.common.tile.TileEntityEnergyCube;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** The pipes of one mod with something at their ends. Places count from the corner of the box, and those outside stay at home. */
abstract class Lines {
    final RealSite t;

    Lines(RealSite t) { this.t = t; }

    abstract void lay(BlockPos at, String what);
    abstract void end(BlockPos at, Direction side, String what, boolean pull, int priority);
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
    net.neoforged.neoforge.items.IItemHandler items(BlockPos at) { return level(at).getCapability(Capabilities.ItemHandler.BLOCK, pos(at), Direction.UP); }
    net.neoforged.neoforge.fluids.capability.IFluidHandler fluid(BlockPos at) { return level(at).getCapability(Capabilities.FluidHandler.BLOCK, pos(at), Direction.UP); }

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

        private Holder<Conduit<?, ?>> conduit(String what) {
            return t.home.registryAccess().holderOrThrow(ResourceKey.create(EnderIORegistries.Keys.CONDUIT, ResourceLocation.fromNamespaceAndPath("enderio", what)));
        }

        /** Into the cell itself: the first one as a block, and the others by using them on it. */
        @Override void lay(BlockPos at, String what) {
            var stack = ConduitBlockItem.getStackFor(conduit(what), 1);
            t.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos(at)), Direction.UP, pos(at), false);
            var state = t.home.getBlockState(pos(at));
            var result = state.isAir() ? ((ConduitBlockItem) stack.getItem()).place(new BlockPlaceContext(t.player, InteractionHand.MAIN_HAND, stack, hit))
                    : state.useItemOn(stack, t.home, t.player, InteractionHand.MAIN_HAND, hit).result();
            t.h.assertTrue(result.consumesAction() && tile(at, ConduitBundleBlockEntity.class).hasConduitStrict(conduit(what)), "Cannot lay " + what + " at " + at);
        }

        @Override void end(BlockPos at, Direction side, String what, boolean pull, int priority) {
            var control = pull ? RedstoneControl.ALWAYS_ACTIVE : RedstoneControl.NEVER_ACTIVE;
            tile(at, ConduitBundleBlockEntity.class).setConnectionConfig(conduit(what), side, switch (what) {
                case "item" -> ItemConduitConnectionConfig.DEFAULT.withIsExtract(pull).withIsInsert(!pull).withExtractRedstoneControl(control).withPriority(priority);
                case "fluid" -> FluidConduitConnectionConfig.DEFAULT.withIsExtract(pull).withIsInsert(!pull).withExtractRedstoneControl(control).withPriority(priority);
                default -> EnergyConduitConnectionConfig.DEFAULT.withPriority(priority);
            });
        }

        @Override void battery(BlockPos at, Direction out) {
            t.install(at.getX(), at.getY(), at.getZ(), "mekanism:basic_energy_cube");
            tile(at, TileEntityEnergyCube.class).setFacing(out);
        }

        @Override long charge(BlockPos at, long more) {
            var store = tile(at, TileEntityEnergyCube.class).getEnergyContainers(null).getFirst();
            store.setEnergy(store.getEnergy() + more);
            return store.getEnergy();
        }

        @Override long inside(BlockPos at, String what) { return 0; }
        @Override void cut(BlockPos at, Direction side, String what) { tile(at, ConduitBundleBlockEntity.class).disableNeighborConnection(Pair.of(side, conduit(what))); }
        @Override boolean tied(BlockPos at, Direction side, String what) { return tile(at, ConduitBundleBlockEntity.class).getConnectionStatus(conduit(what), side).isConnected(); }

        @Override boolean ghost(ServerLevel level, BlockPos pos, String what) {
            return ConduitNetworkSavedData.get(level).save(new CompoundTag(), level.registryAccess()).toString()
                    .contains("[I;" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + "]");
        }

        @Override void haunt(BlockPos at, String what) {
            var node = new ConduitNodeImpl(conduit(what), t.origin.offset(at));
            ConduitNetworkSavedData.onNetworkCreated(t.home, node.getNetwork());
            ConduitNetworkSavedData.get(t.home).returnNode(conduit(what), node.pos(), node);
        }
    }

    /** Laid with the pipe in hand, connected by clicking the machine with it, and set in the window of that connection. */
    static final class Industrial extends Lines {
        Industrial(RealSite t) { super(t); }

        private static String id(String what) { return "modern_industrialization:" + (what.equals("energy") ? "tin_cable" : what.equals("me_wire") ? what : what + "_pipe"); }
        static PipeNetworkType type(String what) { return PipeNetworkType.get(ResourceLocation.parse(id(what))); }

        void click(BlockPos pos, Direction face, String what) {
            var stack = RealSite.item(id(what));
            t.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            t.h.assertTrue(stack.useOn(new UseOnContext(t.player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false))).consumesAction(), "Cannot use " + what + " at " + pos);
        }

        @Override void lay(BlockPos at, String what) {
            click(pos(at), Direction.UP, what);
            t.h.assertTrue(tile(at, PipeBlockEntity.class).getNodes().stream().anyMatch(node -> node.getType() == type(what)), "Did not lay " + what + " at " + at);
        }

        @Override void end(BlockPos at, Direction side, String what, boolean pull, int priority) {
            if (what.equals("energy")) return; // Cables find their machines when they are laid.
            click(pos(at).relative(side), side.getOpposite(), what);
            var menu = tile(at, PipeBlockEntity.class).getGui(type(what), side).createMenu(1, t.player.getInventory(), t.player);
            if (menu instanceof ItemPipeScreenHandler items) {
                items.pipeInterface.setWhitelist(false);
                items.pipeInterface.setConnectionType(pull ? 2 : 0);
                items.pipeInterface.setPriority(0, priority);
            } else if (menu instanceof FluidPipeScreenHandler fluids) {
                fluids.iface.setConnectionType(pull ? 2 : 0);
                fluids.iface.setPriority(0, priority);
            }
        }

        @Override void battery(BlockPos at, Direction out) {
            t.put(at.getX(), at.getY(), at.getZ(), "modern_industrialization:lv_storage_unit");
            tile(at, AbstractStorageMachineBlockEntity.class).orientation.outputDirection = out;
        }

        @Override long charge(BlockPos at, long more) {
            var store = tile(at, AbstractStorageMachineBlockEntity.class).getEnergyComponent();
            store.insertEu(more, Simulation.ACT);
            return store.getEu();
        }

        @Override long inside(BlockPos at, String what) {
            if (!(level(at).getBlockEntity(pos(at)) instanceof PipeBlockEntity pipe)) return 0;
            var tag = pipe.saveWithoutMetadata(t.home.registryAccess());
            long sum = 0;
            for (int i = 0; i < 3; i++) sum += tag.getCompound("pipe_data_" + i).getLong(what.equals("fluid") ? "amount_ftl" : what.equals("energy") ? "eu" : "");
            return sum;
        }

        @Override void cut(BlockPos at, Direction side, String what) { tile(at, PipeBlockEntity.class).removeConnection(type(what), side); }

        @Override boolean tied(BlockPos at, Direction side, String what) {
            for (PipeNetworkNode node : tile(at, PipeBlockEntity.class).getNodes()) {
                if (node.getType() == type(what)) return node.getConnections(pos(at))[side.get3DDataValue()] != null;
            }
            return false;
        }

        @Override boolean ghost(ServerLevel level, BlockPos pos, String what) { return PipeNetworks.get(level).getManager(type(what)).hasNode(pos); }

        @Override void haunt(BlockPos at, String what) {
            PipeNetworks.get(t.home).getManager(type(what)).addNode(null, t.origin.offset(at), new FluidNetworkData(FluidVariant.blank()));
        }
    }
}
