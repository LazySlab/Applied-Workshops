package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;

final class VanillaReturns {
    private VanillaReturns() {}

    static boolean protect(BlockEntity tile, Direction face, AEKey key) {
        if (tile == null || !(key instanceof AEItemKey item)) return false;
        var type = tile.getType();
        if (type == BlockEntityType.FURNACE || type == BlockEntityType.BLAST_FURNACE || type == BlockEntityType.SMOKER) {
            // Top exposes only input. Horizontal faces expose fuel, including spent buckets.
            // The bottom handler already restricts fuel-slot extraction to both bucket returns.
            return face == Direction.UP || (face != Direction.DOWN
                    && item.getItem() != Items.BUCKET && item.getItem() != Items.WATER_BUCKET);
        }
        if (type != BlockEntityType.BREWING_STAND || !(tile instanceof BrewingStandBlockEntity stand)) return false;
        if (item.matches(stand.getItem(4))) return true;
        // Bottles share their input/output slots. Without a matching ingredient, no machine
        // state distinguishes a finished bottle from one waiting for a future ingredient.
        var ingredient = stand.getItem(3);
        if (ingredient.isEmpty() || stand.getLevel() == null) return false;
        var brewing = stand.getLevel().potionBrewing();
        for (int slot = 0; slot < 3; slot++) {
            var bottle = stand.getItem(slot);
            if (item.matches(bottle) && brewing.hasMix(bottle, ingredient)) return true;
        }
        return false;
    }
}
