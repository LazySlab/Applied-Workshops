package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.PowerUnits;
import com.glodblock.github.appflux.common.me.key.FluxKey;
import com.glodblock.github.appflux.common.me.key.type.EnergyType;

/** Loaded only after the optional Applied Flux mod and induction card checks. */
final class FluxPower {
    private FluxPower() {}

    /** Leaves so much there, and also what the network needs itself: it may well run on this, and once it is dark no more FE gets in. */
    static long extract(WorkshopNetwork network, long deficit, long kept) {
        var grid = network.grid();
        if (grid == null || !grid.getEnergyService().isNetworkPowered()) return 0;
        var inventory = grid.getStorageService().getInventory();
        var fe = FluxKey.of(EnergyType.FE);
        kept += (long) PowerUnits.AE.convertTo(PowerUnits.FE, WorkshopPower.KEPT * grid.getEnergyService().getIdlePowerUsage());
        long spare = inventory.extract(fe, deficit + kept, Actionable.SIMULATE, network.source()) - kept;
        return spare <= 0 ? 0 : inventory.extract(fe, Math.min(deficit, spare), Actionable.MODULATE, network.source());
    }
}
