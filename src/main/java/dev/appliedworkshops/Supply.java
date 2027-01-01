package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

public final class Supply {
    public @Nullable AEKey key;
    /** Relative side, or -1 to go wherever each machine takes it. */
    public int face = -1;
    public long amount;
    /** Whether it may be made to order. Only while there is a card for that in the bus. */
    public boolean craft = true;
    /** Until then it was the turn of this one, and the network had none. */
    transient long askedUntil;
    /** Until then the screen says so, as a machine still has room for it. */
    transient long missingUntil;
}
