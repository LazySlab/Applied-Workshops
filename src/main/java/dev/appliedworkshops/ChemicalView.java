package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/** Loaded only with both Mekanism and Applied Mekanistics installed. */
record ChemicalView(IChemicalHandler handler) implements FedSlots.View {
    static FedSlots.View of(ServerLevel level, BlockPos pos, Direction side) {
        var handler = level.getCapability(Capabilities.CHEMICAL.block(), pos, side);
        return handler == null ? null : new ChemicalView(handler);
    }

    /** Null for anything that is not a chemical. */
    static AEKey key(Object ingredient) { return ingredient instanceof ChemicalStack stack ? MekanismKey.of(stack) : null; }

    @Override public int size() { return handler.getChemicalTanks(); }
    @Override public long amount(int slot, AEKey key) {
        var stack = handler.getChemicalInTank(slot);
        return !stack.isEmpty() && key.equals(MekanismKey.of(stack)) ? stack.getAmount() : 0;
    }
    @Override public boolean full(int slot) { return handler.getChemicalInTank(slot).getAmount() >= handler.getChemicalTankCapacity(slot); }
    @Override public long take(int slot, AEKey key, long amount) {
        return handler.extractChemical(slot, amount, Action.EXECUTE).getAmount();
    }
}
