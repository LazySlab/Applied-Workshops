package dev.appliedworkshops;

import appeng.api.stacks.AEKey;
import org.jetbrains.annotations.Nullable;

/** One product a workshop stops making of its supplies once the network holds this many. Unset means never. */
public final class Limit {
    public @Nullable AEKey key;
    public long amount;
}
