package dev.appliedworkshops;

import appeng.api.config.Actionable;
import com.buuz135.soulplied_energistics.applied.SoulKey;

/** Loaded only with Soulplied Energistics, which lets an ME network hold souls. */
final class SoulStock {
    private SoulStock() {}

    static boolean take(WorkshopNetwork network) {
        var grid = network.grid();
        return grid != null && grid.getEnergyService().isNetworkPowered()
                && grid.getStorageService().getInventory().extract(SoulKey.INSTANCE, 1, Actionable.MODULATE, network.source()) > 0;
    }
}
