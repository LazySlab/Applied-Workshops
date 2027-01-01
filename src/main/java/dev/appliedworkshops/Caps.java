package dev.appliedworkshops;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.Capability;
import org.jetbrains.annotations.Nullable;

/** What a block has to offer on one of its sides. Forge only ever asks block entities, and so does AE2: composters and cauldrons have nothing here. */
final class Caps {
    private Caps() {}

    static <T> @Nullable T at(Level level, Capability<T> kind, BlockPos pos, @Nullable Direction side) { return of(level.getBlockEntity(pos), kind, side); }
    static <T> @Nullable T at(Level level, Capability<T> kind, BlockPos pos, BlockState state, @Nullable BlockEntity tile, @Nullable Direction side) { return of(tile, kind, side); }

    static <T> @Nullable T of(@Nullable BlockEntity tile, Capability<T> kind, @Nullable Direction side) {
        return tile == null ? null : tile.getCapability(kind, side).orElse(null);
    }
}
