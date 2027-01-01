package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import com.buuz135.industrial.block.core.tile.DissolutionChamberTile;
import com.buuz135.industrial.block.core.tile.LatexProcessingUnitTile;
import com.buuz135.industrial.block.resourceproduction.tile.ResourcefulFurnaceTile;
import com.buuz135.industrial.block.tile.IndustrialProcessingTile;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Optional IF 3.6.38 integration. A drainable face can expose inputs as well as products. */
final class IndustrialReturns {
    private IndustrialReturns() {}

    static boolean protect(BlockEntity tile, AEKey key) {
        if (!(tile instanceof IndustrialProcessingTile<?> machine)) return false;
        // The chamber already rejects item extraction from its input; only its tank needs guarding.
        if (key instanceof AEItemKey item && tile instanceof ResourcefulFurnaceTile) {
            for (var inv : machine.getMultiInventoryComponent().getInventoryHandlers()) {
                if (!"input".equals(inv.getName())) continue;
                for (int i = 0; i < inv.getSlots(); i++) {
                    if (item.matches(inv.getStackInSlot(i))) return true;
                }
            }
        } else if (key instanceof AEFluidKey fluid
                && (tile instanceof DissolutionChamberTile || tile instanceof LatexProcessingUnitTile)) {
            for (var tank : machine.getMultiTankComponent().getTanks()) {
                var name = tank.getName();
                boolean input = tile instanceof DissolutionChamberTile ? "input_fluid".equals(name)
                        : "latex".equals(name) || "water".equals(name);
                if (input && fluid.matches(tank.getFluid())) return true;
            }
        }
        return false;
    }
}
