package dev.appliedworkshops;
import appeng.api.stacks.AEKey;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.capabilities.Capability;

/**
 * Loaded only with both Mekanism and Applied Mekanistics installed. For ME there is one sort of chemicals, for Mekanism there are four, each with tanks of
 * its own. They take turns in here, so the number of a tank stays the same whatever else the machine has.
 */
record ChemicalView(IChemicalHandler<?, ?>[] handlers, int size) implements FedSlots.View {
    /** As {@link MekanismKey#getForm} counts them. */
    static final List<Capability<? extends IChemicalHandler<?, ?>>> KINDS = List.of(Capabilities.GAS_HANDLER, Capabilities.INFUSION_HANDLER, Capabilities.PIGMENT_HANDLER, Capabilities.SLURRY_HANDLER);

    static FedSlots.View of(ServerLevel level, BlockPos pos, Direction side) {
        var tile = level.getBlockEntity(pos);
        var handlers = new IChemicalHandler<?, ?>[KINDS.size()];
        for (int kind = 0; kind < handlers.length; kind++) handlers[kind] = Caps.of(tile, KINDS.get(kind), side);
        if (Arrays.stream(handlers).allMatch(Objects::isNull)) return null;
        return new ChemicalView(handlers, handlers.length * Arrays.stream(handlers).mapToInt(handler -> handler == null ? 0 : handler.getTanks()).max().orElse(0));
    }

    /** Null for anything that is not a chemical. */
    static AEKey key(Object ingredient) { return ingredient instanceof ChemicalStack<?> stack ? MekanismKey.of(stack) : null; }

    private int kind(int slot) { return slot % handlers.length; }
    private int tank(int slot) { return slot / handlers.length; }

    @Override public long amount(int slot, AEKey key) {
        var handler = handlers[kind(slot)];
        if (handler == null || ((MekanismKey) key).getForm() != kind(slot) || tank(slot) >= handler.getTanks()) return 0;
        var stack = handler.getChemicalInTank(tank(slot));
        return !stack.isEmpty() && key.equals(MekanismKey.of(stack)) ? stack.getAmount() : 0;
    }
    @Override public boolean full(int slot) {
        var handler = handlers[kind(slot)];
        return handler == null || tank(slot) >= handler.getTanks() || handler.getChemicalInTank(tank(slot)).getAmount() >= handler.getTankCapacity(tank(slot));
    }
    @Override public long take(int slot, AEKey key, long amount) {
        var handler = handlers[kind(slot)];
        return handler == null || tank(slot) >= handler.getTanks() ? 0 : handler.extractChemical(tank(slot), amount, Action.EXECUTE).getAmount();
    }
}
