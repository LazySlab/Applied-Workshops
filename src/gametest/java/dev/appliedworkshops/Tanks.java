package dev.appliedworkshops;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnchantmentTableBlockEntity;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * A machine with one tank for ingredients and one for products, which keeps to the letter of IFluidHandler: it alone
 * decides which of them a drain comes out of. Every side shows both. Enchanting tables in the rooms borrow it.
 */
class Tanks implements IFluidHandler {
    static final int IN = 0, OUT = 1;
    private static final Map<BlockPos, Function<Direction, Object>> AT = new HashMap<>();
    private final FluidStack[] tanks = {FluidStack.EMPTY, FluidStack.EMPTY};
    private final IntUnaryOperator choice;
    private int drained;
    /** How much more it takes. A machine may lock its ingredients while it works. */
    int room = Integer.MAX_VALUE;

    /** Which tank the n-th unit ever drained comes from, unless it is empty and the other one is not. */
    Tanks(IntUnaryOperator choice) { this.choice = choice; }

    @Mod.EventBusSubscriber(modid = AppliedWorkshops.ID)
    static final class Registration {
        @SubscribeEvent
        static void capabilities(AttachCapabilitiesEvent<BlockEntity> event) {
            if (!(event.getObject() instanceof EnchantmentTableBlockEntity tile)) return;
            event.addCapability(AppliedWorkshops.id("tanks"), new ICapabilityProvider() {
                @Override public <T> LazyOptional<T> getCapability(Capability<T> kind, @Nullable Direction side) {
                    var lent = tile.getLevel() != null && tile.getLevel().dimension() == Machine.ROOMS ? AT.get(tile.getBlockPos()) : null;
                    var here = lent == null ? null : lent.apply(side);
                    return kind == ForgeCapabilities.FLUID_HANDLER && here instanceof IFluidHandler fluids && fluids.getTanks() > 0
                            || kind == ForgeCapabilities.ITEM_HANDLER && here instanceof IItemHandler items && items.getSlots() > 0 ? LazyOptional.of(() -> here).cast() : LazyOptional.empty();
                }
            });
        }
    }

    void connect(ServerLevel storage, BlockPos pos) { lend(pos, this); }
    static void lend(BlockPos pos, Object machine) { lend(pos, side -> machine); }
    /** One that has something else on each side, or nothing at all. */
    static void lend(BlockPos pos, Function<Direction, Object> machine) { AT.put(pos, machine); }

    static void disconnect(ServerLevel storage, BlockPos pos) {
        AT.remove(pos);
    }

    int amount(int tank) { return tanks[tank].getAmount(); }
    void set(int tank, FluidStack fluid) { tanks[tank] = fluid; }

    @Override public int getTanks() { return tanks.length; }
    @Override public FluidStack getFluidInTank(int tank) { return tanks[tank].copy(); }
    @Override public int getTankCapacity(int tank) { return 1000; }
    @Override public boolean isFluidValid(int tank, FluidStack stack) { return tank == IN; }

    @Override
    public int fill(FluidStack stack, FluidAction action) {
        var tank = tanks[IN];
        if (!tank.isEmpty() && !tank.isFluidEqual(stack)) return 0;
        int moved = Math.min(room, Math.min(stack.getAmount(), getTankCapacity(IN) - tank.getAmount()));
        if (action.execute() && moved > 0) {
            tanks[IN] = new FluidStack(stack, tank.getAmount() + moved);
            room -= moved;
        }
        return moved;
    }

    @Override
    public FluidStack drain(FluidStack stack, FluidAction action) {
        int[] left = Arrays.stream(tanks).mapToInt(tank -> tank.isFluidEqual(stack) ? tank.getAmount() : 0).toArray();
        int moved = 0;
        for (; moved < stack.getAmount() && left[IN] + left[OUT] > 0; moved++) {
            int tank = choice.applyAsInt(drained + moved);
            left[left[tank] > 0 ? tank : 1 - tank]--;
        }
        if (action.execute() && moved > 0) {
            drained += moved;
            for (int i = 0; i < tanks.length; i++) {
                if (tanks[i].isFluidEqual(stack)) tanks[i] = new FluidStack(stack, left[i]);
            }
        }
        return moved == 0 ? FluidStack.EMPTY : new FluidStack(stack, moved);
    }

    @Override
    public FluidStack drain(int amount, FluidAction action) {
        int tank = choice.applyAsInt(drained);
        if (tanks[tank].isEmpty()) tank = 1 - tank;
        return tanks[tank].isEmpty() ? FluidStack.EMPTY : drain(new FluidStack(tanks[tank], amount), action);
    }
}
