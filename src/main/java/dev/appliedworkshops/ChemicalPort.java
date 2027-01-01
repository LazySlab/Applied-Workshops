package dev.appliedworkshops;

import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/** Loaded only with both Mekanism and Applied Mekanistics installed. */
record ChemicalPort(MachinePorts.Port port) implements IChemicalHandler {
    static void register(RegisterCapabilitiesEvent event, BlockEntityType<MachinePorts.Port> type) {
        event.registerBlockEntity(Capabilities.CHEMICAL.block(), type,
                (port, side) -> port.facesMachine(side) ? new ChemicalPort(port) : null);
    }

    @Override public int getChemicalTanks() { return 1; }
    @Override public long getChemicalTankCapacity(int tank) { return tank == 0 ? Long.MAX_VALUE : 0; }
    @Override public ChemicalStack getChemicalInTank(int tank) { return ChemicalStack.EMPTY; }
    @Override public void setChemicalInTank(int tank, ChemicalStack stack) { /* no mutable tank */ }
    @Override public ChemicalStack extractChemical(int tank, long amount, Action action) { return ChemicalStack.EMPTY; }
    @Override public boolean isValid(int tank, ChemicalStack stack) { return tank == 0 && !stack.isEmpty() && port.enabled(32); }

    @Override
    public ChemicalStack insertChemical(int tank, ChemicalStack stack, Action action) {
        if (tank != 0 || stack.isEmpty()) return stack;
        long accepted = port.insert(32, MekanismKey.of(stack), stack.getAmount(), !action.execute());
        return accepted == 0 ? stack : stack.copyWithAmount(stack.getAmount() - accepted);
    }
}
