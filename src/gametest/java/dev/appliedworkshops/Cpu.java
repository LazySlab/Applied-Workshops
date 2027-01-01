package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import java.util.List;
import net.minecraft.world.item.ItemStack;

/** AE2's CraftingCpuLogic.tickCraftingLogic for a job with one task: co-processors + 1 pushes in any three ticks, and every tick again while nobody takes it. */
final class Cpu {
    final CoreBlockEntity core;
    final AEKey product;
    final List<GenericStack> parts;
    final int more;
    long left, done;
    long first = -1, last = -1;
    private final int[] used = new int[3];

    Cpu(CoreBlockEntity core, AEKey product, long batches, int coprocessors, GenericStack... parts) {
        this.core = core;
        this.product = product;
        this.left = batches;
        this.more = coprocessors;
        this.parts = List.of(parts);
    }

    boolean push() {
        var network = core.network();
        var pattern = network.getAvailablePatterns().stream().filter(known -> known.getPrimaryOutput().what().equals(product)).findFirst().orElse(null);
        if (pattern == null || network.isBusy()) return false;
        var keys = parts.stream().map(part -> {
            var counter = new KeyCounter();
            counter.add(part.what(), part.amount());
            return counter;
        }).toArray(KeyCounter[]::new);
        return network.pushPattern(pattern, keys);
    }

    void tick() {
        int remaining = more + 1 - used[0] - used[1] - used[2], started = remaining;
        while (remaining > 0 && left > 0 && push()) {
            remaining--;
            left--;
            done++;
            last = core.getLevel().getGameTime();
            if (first < 0) first = last;
        }
        used[2] = used[1];
        used[1] = used[0];
        used[0] = started - remaining;
    }

    static GenericStack of(AEKey key, long amount) { return new GenericStack(key, amount); }
    static ItemStack pattern(GenericStack out, GenericStack... in) { return PatternDetailsHelper.encodeProcessingPattern(in, new GenericStack[] {out}); }
}
