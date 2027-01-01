package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/** Where a machine takes in what a standing supply brings, for rules that name no side. */
final class Intake {
    /** Full: there is something else in the way, so nobody can tell. In the order of who gets it. */
    enum Answer { YES, FULL, NO }

    /** In place of a side. */
    static final int NOWHERE = -1, UNKNOWN = -2;
    private static final int COAL = 1600;
    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    private static final ItemStack LAVA = new ItemStack(Items.LAVA_BUCKET);
    static final Map<BlockEntityType<?>, RecipeType<? extends AbstractCookingRecipe>> FURNACES = Map.of(BlockEntityType.FURNACE, RecipeType.SMELTING,
            BlockEntityType.BLAST_FURNACE, RecipeType.BLASTING, BlockEntityType.SMOKER, RecipeType.SMOKING);

    private Intake() {}

    /** The first side that takes it, for {@link Machine#entrance} to stick to. Furnaces are fed from above and fired from the sides. */
    static int find(Machine machine, List<Opening> sides, AEKey key) {
        var first = sides.get(0);
        // Most of what is listed may be for somebody else, and it takes about ten times as long to ask about that on six sides.
        if (MEKANISM && key instanceof AEItemKey item && MekanismReturns.useless(first.level.getBlockEntity(first.pos), item.toStack())) return NOWHERE;
        boolean fuel = key instanceof AEItemKey item && fuel(first, item.toStack());
        var order = IntStream.of(fuel ? new int[] {0, 1, 2, 3, 4, 5} : new int[] {4, 0, 1, 2, 3, 5}).mapToObj(sides::get)
                .sorted(Comparator.comparing(o -> (o.open[o.face] & Opening.CHARGES) != 0)).toList(); // Redstone is for infusing first.
        int none = NOWHERE;
        for (var o : order) {
            var answer = takes(machine, o, key);
            // An infuser would burn redstone for power, too. While the slot that it is brought for refuses it, that only means that something else is being made.
            if (answer == Answer.YES) return (o.open[o.face] & Opening.CHARGES) != 0 && order.stream().anyMatch(Opening::extra) ? UNKNOWN : o.face;
            if (answer == Answer.FULL) none = UNKNOWN;
            if (waits(answer, key)) break;
        }
        return none;
    }

    /** Whether that is still the right side. */
    static boolean stays(Machine machine, Opening o, AEKey key) {
        var answer = takes(machine, o, key);
        return answer == Answer.YES || waits(answer, key);
    }

    /** The next slot may well take logs, only to burn them. But one tank is as good as another. */
    private static boolean waits(Answer answer, AEKey key) { return answer == Answer.FULL && key instanceof AEItemKey; }

    /** What burns for as long as coal is fuel, even with a recipe for it: Extreme Reactors makes graphite out of coal. */
    static boolean fuel(Opening o, ItemStack stack) {
        if (stack.is(Items.BLAZE_POWDER)) return true; // A brewing stand runs on it, and would brew it as well.
        var tile = o.level.getBlockEntity(o.pos);
        var kind = tile instanceof BlastFurnaceBlockEntity ? RecipeType.BLASTING : tile instanceof SmokerBlockEntity ? RecipeType.SMOKING : RecipeType.SMELTING;
        int time = ForgeHooks.getBurnTime(stack, kind); // The stack itself only knows what its own class says.
        return time >= COAL || time > 0 && !cooks(o.level, kind, stack);
    }

    /** Those that lead to a slot for fuel and nothing else. None if it is no fuel here, or goes in anywhere. */
    static List<Opening> fires(List<Opening> openings, ItemStack stack) {
        if (openings.isEmpty() || !fuel(openings.get(0), stack)) return List.of();
        return openings.stream().filter(o -> {
            var items = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
            return items != null && IntStream.range(0, items.getSlots()).anyMatch(slot -> items.isItemValid(slot, stack) && !items.isItemValid(slot, Routing.NONSENSE));
        }).toList();
    }

    /** Whether any machine of this workshop takes what the rule brings, room or not. */
    static boolean fits(ServerLevel level, Workshop w, Supply rule) {
        return w.machines.isEmpty() || w.machines.stream().anyMatch(machine -> {
            if (!machine.loaded(level)) return true;
            if (machine.area == null && rule.face < 0) return machine.entrance(level, rule.key) != NOWHERE;
            var served = Routing.served(level, w, machine, rule.key);
            return machine.openings(level).stream().anyMatch(o -> o.serves(machine, rule.key, rule.face) && served.test(o) && takes(machine, o, rule.key) != Answer.NO);
        });
    }

    /** Whether this ever goes in here. */
    static Answer takes(Machine machine, Opening o, AEKey key) {
        if (key instanceof AEItemKey item) return Routing.strays(o, item) ? Answer.NO : Routing.takes(machine, o, item) ? Answer.YES : behind(o, item);
        var into = o.storage(key.getType());
        if (into == null) return Answer.NO;
        if (into.insert(key, Routing.portion(key), Actionable.SIMULATE, IActionSource.empty()) > 0 || FedSlots.full(o, key)) return Answer.YES;
        return into.getAvailableStacks().isEmpty() ? Answer.NO : Answer.FULL;
    }

    /** What the slots say that have something else in them. */
    private static Answer behind(Opening o, AEItemKey key) {
        var items = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
        var inside = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, null);
        var some = Routing.some(key);
        var answer = Answer.NO;
        for (int slot = 0; items != null && slot < items.getSlots(); slot++) {
            var held = items.getStackInSlot(slot);
            if (held.isEmpty() || refuses(items, inside, slot, some)) continue;
            // Where a bottle stands in a brewing stand no bottle is valid, not even that one.
            if (!items.isItemValid(slot, some) || held.getCount() >= Math.min(held.getMaxStackSize(), items.getSlotLimit(slot))) answer = Answer.FULL;
            // Some call anything valid, even where their product lies. But nobody can add to that.
            else if (Routing.adds(items, slot, held.copyWithCount(held.getMaxStackSize()))) return Answer.YES;
        }
        return answer;
    }

    /** Whether there is an empty slot that takes just anything, so nobody can tell what it is for. */
    static boolean anything(Opening o) {
        var items = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
        return items != null && IntStream.range(0, items.getSlots()).anyMatch(slot -> items.getStackInSlot(slot).isEmpty() && Routing.adds(items, slot, Routing.NONSENSE.copy()));
    }

    /** Whether one of them sits in a slot where the other would go as well. */
    static boolean shares(Opening o, AEKey held, AEKey other) {
        if (held.getType() != other.getType()) return false;
        if (!(held instanceof AEItemKey mine) || !(other instanceof AEItemKey wanted)) return FedSlots.stored(o, held) > 0;
        var items = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
        var inside = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, null);
        var some = Routing.some(wanted);
        for (int slot = 0; items != null && slot < items.getSlots(); slot++) {
            var stack = items.getStackInSlot(slot);
            if (!mine.matches(stack)) continue;
            if (items.isItemValid(slot, some)) return true;
            for (int same = 0; inside != null && same < inside.getSlots(); same++) if (inside.getStackInSlot(same) == stack && inside.isItemValid(same, some)) return true;
        }
        return false;
    }

    /** Whether one side leads to a slot for this that the other one leads to as well. What burns tries the front first and all else the top, even where there is no fire at all. */
    static boolean meet(Opening one, Opening other, AEItemKey key) {
        if (!one.pos.equals(other.pos)) return false;
        var here = Caps.at(one.level, ForgeCapabilities.ITEM_HANDLER, one.pos, one.side);
        var there = Caps.at(other.level, ForgeCapabilities.ITEM_HANDLER, other.pos, other.side);
        var some = Routing.some(key);
        return here != null && there != null && IntStream.range(0, here.getSlots()).anyMatch(slot -> here.isItemValid(slot, some) && IntStream.range(0, there.getSlots())
                .anyMatch(same -> ItemStack.matches(here.getStackInSlot(slot), there.getStackInSlot(same))
                        && Stream.of(some, LAVA, Routing.NONSENSE).allMatch(stack -> here.isItemValid(slot, stack) == there.isItemValid(same, stack))));
    }

    /** Whether it goes into a fire there: into a slot that takes lava as well. */
    static boolean burns(Opening o, AEItemKey key) {
        var items = Caps.at(o.level, ForgeCapabilities.ITEM_HANDLER, o.pos, o.side);
        var some = key.toStack();
        return items != null && fuel(o, some) && IntStream.range(0, items.getSlots())
                .anyMatch(slot -> items.isItemValid(slot, LAVA) && !items.isItemValid(slot, Routing.NONSENSE) && items.isItemValid(slot, some));
    }

    static boolean cooks(ServerLevel level, RecipeType<? extends AbstractCookingRecipe> kind, ItemStack stack) {
        return level.getRecipeManager().getRecipeFor(kind, new SimpleContainer(stack), level).isPresent();
    }

    /** Whether a slot with something in it is not meant for this. Mekanism calls just anything valid on each of its sides, and only tells the truth to whoever asks for none of them. */
    static boolean refuses(IItemHandler items, @Nullable IItemHandler inside, int slot, ItemStack some) {
        var held = items.getStackInSlot(slot);
        return items.isItemValid(slot, held) && !items.isItemValid(slot, some)
                || inside != null && IntStream.range(0, inside.getSlots()).anyMatch(same -> inside.getStackInSlot(same) == held && inside.isItemValid(same, held) && !inside.isItemValid(same, some));
    }
}
