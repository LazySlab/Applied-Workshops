package dev.appliedworkshops;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/** Whatever soul surges are installed in: a machine, or one of the blocks of an installation. */
class Boost {
    /** The block they were put into. If that is a part of something, another one may do the work. Null while nobody does. */
    final BlockPos at;
    transient @Nullable BlockPos worker;
    int surges;
    /** What they worked on in the last tick, and until when the screen says that they ran short of souls. */
    transient BlockEntity boosted;
    transient long hungryUntil;

    Boost(BlockPos at) { worker = this.at = at.immutable(); }
}
