package dev.appliedworkshops;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Action;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.chemical.gas.Gas;
import mekanism.api.chemical.gas.GasStack;
import mekanism.api.chemical.gas.IGasHandler;
import mekanism.api.chemical.infuse.IInfusionHandler;
import mekanism.api.chemical.infuse.InfuseType;
import mekanism.api.chemical.infuse.InfusionStack;
import mekanism.api.chemical.pigment.IPigmentHandler;
import mekanism.api.chemical.pigment.Pigment;
import mekanism.api.chemical.pigment.PigmentStack;
import mekanism.api.chemical.slurry.ISlurryHandler;
import mekanism.api.chemical.slurry.Slurry;
import mekanism.api.chemical.slurry.SlurryStack;
import net.minecraftforge.common.util.LazyOptional;

/** Loaded only with both Mekanism and Applied Mekanistics installed. Each of the four kinds of chemicals has pipes of its own, and those look for a tank of their kind. */
abstract sealed class ChemicalPort<C extends Chemical<C>, S extends ChemicalStack<C>> implements IChemicalHandler<C, S> {
    private final MachinePorts.Port port;

    private ChemicalPort(MachinePorts.Port port) { this.port = port; }

    /** In the order of {@link ChemicalView#KINDS}. */
    static LazyOptional<?>[] all(MachinePorts.Port port) {
        return new LazyOptional<?>[] {LazyOptional.of(() -> new OfGas(port)), LazyOptional.of(() -> new OfInfusion(port)), LazyOptional.of(() -> new OfPigment(port)), LazyOptional.of(() -> new OfSlurry(port))};
    }

    @Override public int getTanks() { return 1; }
    @Override public long getTankCapacity(int tank) { return tank == 0 ? Long.MAX_VALUE : 0; }
    @Override public S getChemicalInTank(int tank) { return getEmptyStack(); }
    @Override public void setChemicalInTank(int tank, S stack) { /* no mutable tank */ }
    @Override public S extractChemical(int tank, long amount, Action action) { return getEmptyStack(); }
    @Override public boolean isValid(int tank, S stack) { return tank == 0 && !stack.isEmpty() && port.enabled(32); }

    @Override
    @SuppressWarnings("unchecked")
    public S insertChemical(int tank, S stack, Action action) {
        if (tank != 0 || stack.isEmpty()) return stack;
        long accepted = port.insert(32, MekanismKey.of(stack), stack.getAmount(), !action.execute());
        if (accepted == 0) return stack;
        if (accepted >= stack.getAmount()) return getEmptyStack();
        var rest = (S) stack.copy();
        rest.setAmount(stack.getAmount() - accepted);
        return rest;
    }

    private static final class OfGas extends ChemicalPort<Gas, GasStack> implements IGasHandler {
        OfGas(MachinePorts.Port port) { super(port); }
    }
    private static final class OfInfusion extends ChemicalPort<InfuseType, InfusionStack> implements IInfusionHandler {
        OfInfusion(MachinePorts.Port port) { super(port); }
    }
    private static final class OfPigment extends ChemicalPort<Pigment, PigmentStack> implements IPigmentHandler {
        OfPigment(MachinePorts.Port port) { super(port); }
    }
    private static final class OfSlurry extends ChemicalPort<Slurry, SlurryStack> implements ISlurryHandler {
        OfSlurry(MachinePorts.Port port) { super(port); }
    }
}
