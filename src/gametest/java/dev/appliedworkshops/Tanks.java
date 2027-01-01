package dev.appliedworkshops;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/**
 * A machine with one tank for ingredients and one for products, which keeps to the letter of IFluidHandler: it alone
 * decides which of them a drain comes out of. Every side shows both. Enchanting tables in the rooms borrow it.
 */
class Tanks implements IFluidHandler {
    static final int IN = 0, OUT = 1;
    private static final Map<BlockPos, Tanks> AT = new HashMap<>();
    private final FluidStack[] tanks = {FluidStack.EMPTY, FluidStack.EMPTY};
    private final IntUnaryOperator choice;
    private int drained;
    /** How much more it takes. A machine may lock its ingredients while it works. */
    int room = Integer.MAX_VALUE;

    /** Which tank the n-th unit ever drained comes from, unless it is empty and the other one is not. */
    Tanks(IntUnaryOperator choice) { this.choice = choice; }

    @EventBusSubscriber(modid = AppliedWorkshops.ID)
    static final class Registration {
        @SubscribeEvent
        static void capabilities(RegisterCapabilitiesEvent event) {
            event.registerBlock(Capabilities.FluidHandler.BLOCK, (level, pos, state, tile, side) ->
                    level.dimension() == Machine.ROOMS ? AT.get(pos) : null, Blocks.ENCHANTING_TABLE);
        }
    }

    void connect(ServerLevel storage, BlockPos pos) {
        AT.put(pos, this);
        storage.invalidateCapabilities(pos);
    }

    static void disconnect(ServerLevel storage, BlockPos pos) {
        AT.remove(pos);
        storage.invalidateCapabilities(pos);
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
        if (!tank.isEmpty() && !FluidStack.isSameFluidSameComponents(tank, stack)) return 0;
        int moved = Math.min(room, Math.min(stack.getAmount(), getTankCapacity(IN) - tank.getAmount()));
        if (action.execute() && moved > 0) {
            tanks[IN] = stack.copyWithAmount(tank.getAmount() + moved);
            room -= moved;
        }
        return moved;
    }

    @Override
    public FluidStack drain(FluidStack stack, FluidAction action) {
        int[] left = Arrays.stream(tanks).mapToInt(tank -> FluidStack.isSameFluidSameComponents(tank, stack) ? tank.getAmount() : 0).toArray();
        int moved = 0;
        for (; moved < stack.getAmount() && left[IN] + left[OUT] > 0; moved++) {
            int tank = choice.applyAsInt(drained + moved);
            left[left[tank] > 0 ? tank : 1 - tank]--;
        }
        if (action.execute() && moved > 0) {
            drained += moved;
            for (int i = 0; i < tanks.length; i++) {
                if (FluidStack.isSameFluidSameComponents(tanks[i], stack)) tanks[i] = stack.copyWithAmount(left[i]);
            }
        }
        return moved == 0 ? FluidStack.EMPTY : stack.copyWithAmount(moved);
    }

    @Override
    public FluidStack drain(int amount, FluidAction action) {
        int tank = choice.applyAsInt(drained);
        if (tanks[tank].isEmpty()) tank = 1 - tank;
        return tanks[tank].isEmpty() ? FluidStack.EMPTY : drain(tanks[tank].copyWithAmount(amount), action);
    }
}
