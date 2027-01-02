package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.AEBaseInvBlockEntity;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.blockentity.misc.InscriberRecipes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * AE2 19.2.17 and ExtendedAE 2.2.33 expose the same split inventory, repeated per lane:
 * top and bottom have one slot each, sides expose middle + result. Read the internal inventory to
 * distinguish lanes, but move items ONLY through the configured, filtered automation capabilities.
 * Without separate sides an extended press shows top, bottom, middle and result of all lanes on every side.
 * Jobs still get a lane of their own there; only the outer slots can never be handed back.
 */
final class PressRouting {
    private static final ResourceLocation EXTENDED = new ResourceLocation("expatternprovider:ex_inscriber");
    private final InternalInventory slots;
    private final IItemHandler[] inputs = new IItemHandler[3], returns = new IItemHandler[2];
    /** With separate sides, what leads to each of the three slots, whatever the workshop is set to. It is there for patterns that name a side. */
    private final IItemHandler[] named = new IItemHandler[3];
    private final int lanes;
    private final boolean split;
    private final Direction top;
    private final ServerLevel level;

    private static int lanes(BlockEntity tile) {
        if (tile instanceof InscriberBlockEntity) return 1;
        return tile instanceof AEBaseInvBlockEntity && tile instanceof IConfigurableObject
                && EXTENDED.equals(BuiltInRegistries.BLOCK.getKey(tile.getBlockState().getBlock())) ? 4 : 0;
    }

    private static boolean separateSides(BlockEntity tile) {
        return ((IConfigurableObject) tile).getConfigManager().getSetting(Settings.INSCRIBER_SEPARATE_SIDES) == YesNo.YES;
    }

    /** Only for a press stored by itself. Inside an installation it is one of many blocks that take ingredients. */
    static PressRouting split(ServerLevel level, Workshop w, Machine m) {
        var tile = m.area == null ? level.getBlockEntity(m.pos) : null;
        int lanes = lanes(tile);
        if (lanes == 0) return null;
        boolean split = separateSides(tile);
        return split || lanes > 1 ? new PressRouting(level, w, m, (AEBaseInvBlockEntity) tile, lanes, split) : null;
    }

    /** With separate sides, top and bottom lead straight to the presses the player put in. */
    static boolean toolFace(BlockEntity tile, Direction side) {
        return lanes(tile) > 0 && separateSides(tile) && ((AEBaseInvBlockEntity) tile).getTop().getAxis() == side.getAxis();
    }

    /**
     * Four presses for four lanes are one for each, and not all of them for the first. So the lanes share the number, and what there is of it.
     * Null if there are none.
     */
    static @Nullable Long share(Opening o, AEItemKey key, long number, long amount, Actionable mode) {
        int lanes = lanes(o.level.getBlockEntity(o.pos));
        var items = lanes > 1 ? Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side) : null;
        if (items == null) return null;
        int size = items.getSlots() / lanes;
        long each = number > 0 ? Math.floorDiv(number + lanes - 1, lanes) : Integer.MAX_VALUE;
        int[] held = new int[lanes], room = new int[lanes], gets = new int[lanes];
        for (int lane = 0; lane < lanes; lane++) {
            for (int slot = lane * size; slot < (lane + 1) * size; slot++) if (key.matches(items.getStackInSlot(slot))) held[lane] += items.getStackInSlot(slot).getCount();
            room[lane] = insert(items, lane * size, size, key.toStack((int) Math.max(0, Math.min(each - held[lane], amount))), true);
        }
        if (mode == Actionable.SIMULATE) return Math.min(amount, Arrays.stream(room).asLongStream().sum());
        for (long left = amount; left > 0; left--) {
            var least = IntStream.range(0, lanes).filter(lane -> gets[lane] < room[lane]).boxed().min(Comparator.comparingInt(lane -> held[lane] + gets[lane]));
            if (least.isEmpty()) break;
            gets[least.get()]++;
        }
        return IntStream.range(0, lanes).mapToLong(lane -> insert(items, lane * size, size, key.toStack(gets[lane]), false)).sum();
    }

    private static int insert(IItemHandler items, int first, int size, ItemStack stack, boolean simulate) {
        var rest = stack;
        for (int slot = first; slot < first + size && !rest.isEmpty(); slot++) rest = items.insertItem(slot, rest, simulate);
        return stack.getCount() - rest.getCount();
    }

    private PressRouting(ServerLevel level, Workshop w, Machine m, AEBaseInvBlockEntity tile, int lanes, boolean split) {
        this.level = level;
        this.split = split;
        slots = tile.getInternalInventory();
        top = tile.getTop();
        this.lanes = slots.size() == lanes * 4 ? lanes : 0;
        for (int face = 0; face < 6; face++) {
            var side = m.side(face);
            if (!split) {
                var whole = (w.faces[face] & 1) == 0 ? null : Caps.at(level, ForgeCapabilities.ITEM_HANDLER, m.pos, side);
                if (whole != null && whole.getSlots() == lanes * 4) Arrays.fill(inputs, whole);
                continue;
            }
            int part = part(side);
            boolean aimed = w.aimsAt(side) || m.whole.sides.containsValue(side); // The pattern may be gone, and some of it still in line.
            if (!aimed && ((w.faces[face] & 3) == 0 || part == 2 && (inputs[2] != null || (w.faces[face] & 1) == 0))) continue;
            var handler = Caps.at(level, ForgeCapabilities.ITEM_HANDLER, m.pos, side);
            if (handler == null || handler.getSlots() != lanes * (part == 2 ? 2 : 1)) continue;
            if (aimed) named[part] = handler;
            if ((w.faces[face] & 1) != 0 && (part != 2 || inputs[2] == null)) inputs[part] = handler;
            // Whoever brings a press in there by his pattern wants it back the same way.
            if (part != 2 && (aimed || (w.faces[face] & 2) != 0)) returns[part] = handler;
        }
    }

    private int part(Direction side) { return side == top ? 0 : side == top.getOpposite() ? 1 : 2; }

    // A pending destination is a physical slot number, not a second stack or a predicted product.
    // Do not let two simulated insertions claim the same slot, or scatter a batch across threads.
    int[] plan(Machine m, List<GenericStack> batch, Map<AEKey, Direction> sides) {
        if (batch.size() > 3 || m.pressLoans != null && m.pressLoans.length != lanes * 2) return null;
        int[] fallback = null;
        boolean waitingForTool = false;
        for (int lane = 0; lane < lanes; lane++) {
            int start = lane * 4;
            if (m.pressLoans != null && (m.pressLoans[lane * 2] > 0 || m.pressLoans[lane * 2 + 1] > 0)) continue;
            // The press head may still be down even after the previous result left. Don't
            // strand the next gold in an empty lane while its installed tool is unavailable.
            if (lanes > 1 && batch.size() == 1 && batch.get(0).what() instanceof AEItemKey key
                    && (!slots.getStackInSlot(start).isEmpty() || !slots.getStackInSlot(start + 1).isEmpty())
                    && InscriberRecipes.findRecipe(level, key.toStack(), slots.getStackInSlot(start),
                            slots.getStackInSlot(start + 1), true) != null) waitingForTool = true;
            if (!idle(lane)) continue;
            var destinations = new int[batch.size()];
            if (!assign(batch, sides, destinations, 0, start, 0)) continue;
            // An empty middle slot accepts gold even without a press. Prefer a complete recipe on
            // another lane, but do not turn recipe knowledge into a gate for custom processing.
            if (lanes == 1 || ready(batch, destinations, start)) return destinations;
            if (fallback == null) fallback = destinations;
        }
        return waitingForTool ? null : fallback;
    }

    private boolean ready(List<GenericStack> batch, int[] destinations, int start) {
        ItemStack[] parts = {slots.getStackInSlot(start), slots.getStackInSlot(start + 1), ItemStack.EMPTY};
        for (int i = 0; i < destinations.length; i++) {
            parts[destinations[i] - start] = ((AEItemKey) batch.get(i).what()).toStack();
        }
        return InscriberRecipes.findRecipe(level, parts[2], parts[0], parts[1], true) != null;
    }

    private boolean assign(List<GenericStack> batch, Map<AEKey, Direction> sides, int[] destinations, int index, int start, int used) {
        if (index == batch.size()) return (used & 4) != 0; // Every stroke needs a middle input.
        var stack = batch.get(index);
        // The outer slots are interchangeable. Prefer the one we can also extract from.
        boolean bottomFirst = returns[0] == null && returns[1] != null;
        var side = split ? sides.get(stack.what()) : null; // Without separate sides each of them leads to all slots.
        int only = side == null ? -1 : part(side);
        if (only >= 0 && slots.getStackInSlot(start + only).isEmpty() && insert(start + only, stack, side, true) == 0) only = -1; // Nothing for that slot.
        for (int i = 0; i < 3; i++) {
            int part = bottomFirst && i < 2 ? 1 - i : i;
            int slot = start + part;
            if (only >= 0 && part != only || (used & (1 << part)) != 0 || !slots.getStackInSlot(slot).isEmpty()
                    || insert(slot, stack, side, true) == 0) continue;
            destinations[index] = slot;
            if (assign(batch, sides, destinations, index + 1, start, used | (1 << part))) return true;
        }
        return false;
    }

    private int insert(int slot, GenericStack stack, @Nullable Direction side, boolean simulate) {
        int part = slot % 4, lane = slot / 4;
        if (slot < 0 || lane >= lanes || part == 3 || !(stack.what() instanceof AEItemKey key)) return 0;
        var into = split && side != null && part(side) == part ? named[part] : inputs[part];
        if (into == null) return 0;
        int count = (int) Math.min(stack.amount(), key.getReadOnlyStack().getMaxStackSize());
        return count - into.insertItem(!split ? slot : part == 2 ? lane * 2 : lane, key.toStack(count), simulate).getCount();
    }

    void deliver(CoreBlockEntity core, Workshop w, Machine m) {
        if (m.pressTargets.length != m.pending.size()) return;
        // Keep completed entries out of pending, preserving the slot of each remaining stack.
        int index = 0, remaining = 0;
        for (var it = m.pending.listIterator(); it.hasNext();) {
            int slot = m.pressTargets[index++];
            var stack = it.next();
            int sent = insert(slot, stack, m.whole.sides.get(stack.what()), false);
            if (split && slot % 4 < 2) {
                // The batch was given an empty slot, so all that is in there came with it. After a crash we may not remember that.
                if (m.pressLoans == null) m.pressLoans = new int[lanes * 2];
                m.pressLoans[slot / 4 * 2 + slot % 4] = slots.getStackInSlot(slot).getCount();
            }
            if (sent > 0) {
                m.worked(m.whole);
                core.dirty();
            }
            if (sent == stack.amount()) {
                it.remove();
            } else {
                if (sent > 0) it.set(new GenericStack(stack.what(), stack.amount() - sent));
                m.pressTargets[remaining++] = slot;
            }
        }
        if (remaining > 0 && Arrays.stream(m.pressTargets, 0, remaining).allMatch(slot -> slot % 4 < 2 && idle(slot / 4))) {
            // Nothing is left that these could press: the one that is in there has done it all.
            w.remainders.addAll(m.pending);
            m.whole.clear();
            remaining = 0;
            core.dirty();
        }
        m.pressTargets = remaining == 0 ? null : Arrays.copyOf(m.pressTargets, remaining);
        if (remaining == 0) m.whole.sides.clear();
    }

    /** Nothing in the middle, neither to press nor pressed. */
    private boolean idle(int lane) { return slots.getStackInSlot(lane * 4 + 2).isEmpty() && slots.getStackInSlot(lane * 4 + 3).isEmpty(); }

    void collect(CoreBlockEntity core, Workshop w, Machine m, MEStorage me, IActionSource source) {
        if (m.pressLoans == null || m.pressLoans.length != lanes * 2) return;
        for (int i = 0; i < m.pressLoans.length; i++) {
            int amount = m.pressLoans[i];
            if (amount == 0) continue;
            int lane = i / 2, part = i % 2, start = lane * 4;
            var item = slots.getStackInSlot(start + part);
            if (item.isEmpty()) { // A pressing recipe consumed the outer ingredient itself.
                m.pressLoans[i] = 0;
                core.dirty();
                continue;
            }
            // A previous result, a byproduct, or another lane finishing says nothing about this stroke.
            // The press consumes the middle input only on success. Its automation filter also refuses
            // extraction while the head is down. An auto-ejected result needs no extra notification.
            if (!idle(lane) || !m.pending.isEmpty() && (m.pressTargets == null || m.pressTargets[0] / 4 == lane)) continue;
            var handler = returns[part];
            if (handler == null) continue;
            var key = AEItemKey.of(item);
            int count = (int) me.insert(key, Math.min(amount, item.getCount()), Actionable.SIMULATE, source);
            if (count == 0) continue;
            var taken = handler.extractItem(lane, count, false);
            if (taken.isEmpty()) continue;
            m.pressLoans[i] -= taken.getCount();
            core.dirty();
            var actual = AEItemKey.of(taken);
            long rest = taken.getCount() - me.insert(actual, taken.getCount(), Actionable.MODULATE, source);
            if (rest > 0) {
                w.remainders.add(new GenericStack(actual, rest));
                return;
            }
        }
    }
}
