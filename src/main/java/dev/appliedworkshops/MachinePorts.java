package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/** One-way receivers for machines that eject into a neighbouring capability. Never own inventory. */
public final class MachinePorts {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, AppliedWorkshops.ID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, AppliedWorkshops.ID);
    private static final Supplier<Block> PORT = BLOCKS.register("machine_port", PortBlock::new);
    private static final Supplier<BlockEntityType<Port>> TYPE = TYPES.register("machine_port",
            () -> BlockEntityType.Builder.of(Port::new, PORT.get()).build(null));

    private MachinePorts() {}

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        TYPES.register(bus);
    }

    private static final boolean CHEMICALS = ModList.get().isLoaded("mekanism") && ModList.get().isLoaded("appmek");

    /** Every cell next to the box, and the way to it from the one block it touches. */
    private static Map<BlockPos, Direction> around(BoundingBox box) {
        var cells = new LinkedHashMap<BlockPos, Direction>();
        for (BlockPos in : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            for (Direction out : Direction.values()) {
                BlockPos at = in.relative(out);
                if (!box.isInside(at)) cells.put(at, out);
            }
        }
        return cells;
    }

    /**
     * Before a single machine is put down, but after an installation is: only blocks with a block entity can eject, and
     * whatever already stands next to the others stays as it is. Pipes get none, or they would send everything on its way
     * from one machine to the next into the network instead.
     */
    public static boolean install(ServerLevel level, BlockPos pos, CoreBlockEntity core, Workshop workshop, Machine machine) {
        Room room = core.room();
        if (room == null || !pos.equals(machine.pos) || level != Machine.level(level)) return false;
        var cells = around(machine.box());
        if (machine.area != null) cells.entrySet().removeIf(cell -> {
            BlockPos in = cell.getKey().relative(cell.getValue().getOpposite());
            return level.getBlockEntity(in) == null || AreaRules.carries(level.getBlockState(in));
        });
        for (var cell : cells.entrySet()) {
            BlockPos at = cell.getKey();
            if (!level.isEmptyBlock(at) && !(level.getBlockEntity(at) instanceof Port port
                    && port.facesMachine(cell.getValue().getOpposite()) && room.id.equals(port.roomId)
                    && machine.id.equals(port.machineId))) return false;
        }
        var placed = new java.util.ArrayList<BlockPos>(6);
        for (var cell : cells.entrySet()) {
            BlockPos at = cell.getKey();
            if (level.getBlockEntity(at) instanceof Port) continue;
            if (level.isEmptyBlock(at) && level.setBlock(at, PORT.get().defaultBlockState(), Block.UPDATE_CLIENTS)) {
                placed.add(at);
            } else {
                rollback(level, placed);
                return false;
            }
            if (!(level.getBlockEntity(at) instanceof Port port)) {
                rollback(level, placed);
                return false;
            }
            port.roomId = room.id;
            port.workshopId = workshop.id;
            port.machineId = machine.id;
            port.inward = cell.getValue().getOpposite();
            port.setChanged();
        }
        for (BlockPos at : placed) level.updateNeighborsAt(at, PORT.get());
        return true;
    }

    private static void rollback(ServerLevel level, Iterable<BlockPos> placed) {
        for (BlockPos at : placed) {
            if (level.getBlockState(at).is(PORT.get())) level.removeBlock(at, false);
        }
    }

    public static void remove(ServerLevel level, BlockPos pos) { remove(level, new BoundingBox(pos)); }

    static void remove(ServerLevel level, BoundingBox box) {
        around(box).forEach((at, out) -> {
            if (level.getBlockState(at).is(PORT.get()) && (!(level.getBlockEntity(at) instanceof Port port)
                    || port.inward == null || port.inward == out.getOpposite())) {
                level.removeBlock(at, false);
            }
        });
    }

    private static final class PortBlock extends Block implements EntityBlock {
        PortBlock() {
            super(Properties.of().noCollission().noOcclusion().noLootTable()
                    .strength(-1, 3600000).pushReaction(PushReaction.BLOCK));
        }

        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Port(pos, state); }
        @Override public boolean canBeReplaced(BlockState state, Fluid fluid) { return false; } // A plenisher would pour its water right into it.
        @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }
        @Override public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
            return Shapes.block(); // It stops the beam of a laser, which would dig through the next machine.
        }
        @Override public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) { return Shapes.empty(); }
        @Override public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) { return true; }
    }

    static final class Port extends BlockEntity implements IItemHandler, IFluidHandler {
        // A storage callback can come back through a different port on the same server thread.
        private static final ThreadLocal<Boolean> INSERTING = new ThreadLocal<>();
        private UUID roomId, workshopId, machineId;
        private Direction inward;

        Port(BlockPos pos, BlockState state) {
            super(TYPE.get(), pos, state);
        }

        private final LazyOptional<Port> self = LazyOptional.of(() -> this);
        private final LazyOptional<?>[] chemicals = CHEMICALS ? ChemicalPort.all(this) : new LazyOptional<?>[0];

        @Override public <T> LazyOptional<T> getCapability(Capability<T> kind, @Nullable Direction side) {
            if (isRemoved() || !facesMachine(side)) return LazyOptional.empty();
            if (kind == ForgeCapabilities.ITEM_HANDLER || kind == ForgeCapabilities.FLUID_HANDLER) return self.cast();
            int chemical = CHEMICALS ? ChemicalView.KINDS.indexOf(kind) : -1;
            return chemical < 0 ? super.getCapability(kind, side) : chemicals[chemical].cast();
        }

        @Override public void invalidateCaps() {
            super.invalidateCaps();
            self.invalidate();
            for (var chemical : chemicals) chemical.invalidate();
        }

        boolean facesMachine(Direction side) { return side != null && side == inward; }

        @Override
        protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            if (inward == null) return;
            tag.putUUID("Room", roomId);
            tag.putUUID("Workshop", workshopId);
            tag.putUUID("Machine", machineId);
            tag.putString("Inward", inward.getName());
        }

        @Override
        public void load(CompoundTag tag) {
            super.load(tag);
            inward = null;
            if (!tag.hasUUID("Room") || !tag.hasUUID("Workshop") || !tag.hasUUID("Machine")) return;
            roomId = tag.getUUID("Room");
            workshopId = tag.getUUID("Workshop");
            machineId = tag.getUUID("Machine");
            inward = Direction.byName(tag.getString("Inward"));
        }

        private record Destination(CoreBlockEntity core, Workshop workshop, Machine machine) {}

        // Resolve the current core and routing on every call: cached handlers outlive channel and face changes.
        private Destination destination(int output) {
            if (!(level instanceof ServerLevel storage) || !storage.getServer().isSameThread()
                    || isRemoved() || inward == null || INSERTING.get() != null
                    || !storage.isLoaded(worldPosition) || storage.getBlockEntity(worldPosition) != this) return null;
            Room room = RoomStore.get(storage).byId(roomId);
            if (room == null || room.core == null) return null;
            ServerLevel home = storage.getServer().getLevel(room.core.dimension());
            BlockPos at = room.core.pos();
            // Asking the level would keep that chunk for another tick, and with a machine that asks every tick it would never be let go.
            LevelChunk around = home == null ? null : home.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4);
            if (around == null || !(around.getBlockEntity(at, LevelChunk.EntityCreationType.IMMEDIATE) instanceof CoreBlockEntity core)
                    || core.isRemoved() || core.room() != room) return null;
            var destination = served(core, room, true);
            if (destination == null) destination = served(core, room, false);
            if (destination == null || !destination.workshop.online) return null;
            Workshop workshop = destination.workshop;
            Machine machine = destination.machine;
            workshopId = workshop.id;
            BlockPos source = worldPosition.relative(inward);
            if (workshop.rests() || !machine.box().isInside(source) || Machine.level(storage) != storage
                    || !storage.isLoaded(source) || storage.isEmptyBlock(source)) return null;
            if (machine.area != null) return machine.paused(storage) || (machine.marks.allows(Marks.side(source.subtract(machine.pos), inward.getOpposite())) & output) == 0 ? null : destination;
            for (var opening : machine.openings(storage)) {
                if (opening.side == inward.getOpposite()) return (opening.bits(workshop) & output) != 0 ? destination : null;
            }
            return null;
        }

        /** The machine next to this, in the workshop it was in last, or else in any other: it may have changed hands. */
        private Destination served(CoreBlockEntity core, Room room, boolean known) {
            for (Workshop workshop : room.workshops) {
                if (known != workshop.id.equals(workshopId)) continue;
                for (Machine machine : workshop.machines) if (machine.id.equals(machineId)) return new Destination(core, workshop, machine);
            }
            return null;
        }

        boolean enabled(int output) { return destination(output) != null; }

        long insert(int output, AEKey key, long amount, boolean simulate) {
            if (key == null || amount <= 0) return 0;
            var destination = destination(output);
            if (destination == null) return 0;
            INSERTING.set(true);
            try {
                var network = destination.core.network();
                var grid = network.grid();
                if (grid == null) return 0;
                long accepted = grid.getStorageService().getInventory().insert(key, amount,
                        simulate ? Actionable.SIMULATE : Actionable.MODULATE, network.source());
                if (accepted > 0 && !simulate) destination.machine.made(destination.machine.part(worldPosition.relative(inward)));
                return accepted;
            } finally {
                INSERTING.remove();
            }
        }

        @Override public int getSlots() { return 1; }
        @Override public int getSlotLimit(int slot) { return slot == 0 ? 64 : 0; }
        @Override public ItemStack getStackInSlot(int slot) { return ItemStack.EMPTY; }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return slot == 0 && !stack.isEmpty() && enabled(2); }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (slot != 0 || stack.isEmpty()) return stack;
            int accepted = (int) insert(2, AEItemKey.of(stack), stack.getCount(), simulate);
            return accepted == 0 ? stack : stack.copyWithCount(stack.getCount() - accepted);
        }

        @Override public int getTanks() { return 1; }
        @Override public int getTankCapacity(int tank) { return tank == 0 ? Integer.MAX_VALUE : 0; }
        @Override public FluidStack getFluidInTank(int tank) { return FluidStack.EMPTY; }
        @Override public FluidStack drain(FluidStack stack, FluidAction action) { return FluidStack.EMPTY; }
        @Override public FluidStack drain(int maxDrain, FluidAction action) { return FluidStack.EMPTY; }
        @Override public boolean isFluidValid(int tank, FluidStack stack) { return tank == 0 && !stack.isEmpty() && enabled(8); }

        @Override
        public int fill(FluidStack stack, FluidAction action) {
            return stack.isEmpty() ? 0 : (int) insert(8, AEFluidKey.of(stack), stack.getAmount(), action.simulate());
        }
    }
}
