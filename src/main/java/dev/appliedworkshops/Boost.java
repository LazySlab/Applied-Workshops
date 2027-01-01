package dev.appliedworkshops;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/** Whatever soul surges or a clicker are installed in: a machine, or one of the blocks of an installation. */
class Boost {
    /** The block they were put into. If that is a part of something, another one may do the work. Null while nobody does. */
    final BlockPos at;
    transient @Nullable BlockPos worker;
    int surges;
    /** The clicker, and the wand of time that it holds: the very items that were put in, see {@link ClickBoost}. There is no wand without a clicker. */
    ItemStack clicker = ItemStack.EMPTY, wand = ItemStack.EMPTY;
    /** Another one each time that a wand is put in. By that the core knows after a crash whether what it has written down is about this one. */
    @Nullable UUID put;
    /** What they worked on in the last tick, and until when the screen says that they ran short of souls. */
    transient BlockEntity boosted;
    transient long hungryUntil;
    /** The same for the clicker, what its last click was short of, and how much FE the next one takes. */
    transient @Nullable BlockEntity clicked;
    transient int lacks, wants;

    Boost(BlockPos at) { worker = this.at = at.immutable(); }

    void hold(ItemStack wand) {
        this.wand = wand;
        put = wand.isEmpty() ? null : UUID.randomUUID();
        lacks = wants = 0;
    }
    /** The player has all of it back. */
    void clear() {
        surges = 0;
        clicker = ItemStack.EMPTY;
        hold(ItemStack.EMPTY);
    }
}
