package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEItemKey;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Advanced Clickers of Just Dire Things, installed in machines, and the wand of time that each of them holds. Out in the world one of them goes on clicking
 * the machine in front of it, and charges its wand as well. One in here does the same for the one machine that it is in, at the same price: its FE comes
 * from the core, and the Time Fluid from ME.
 */
final class ClickBoost {
    private static final boolean DIRE = ModList.get().isLoaded("justdirethings");
    /** What a click can be short of. */
    static final int POWER = 1, FLUID = 2;
    /** As with {@link SoulBoost}. */
    private static final int NAMED = 48, LISTED = 1024;

    private ClickBoost() {}

    /** A pack may keep the wand for real players. Then this is not offered: a clicker is a machine like any other, and the wand is only for clicks by hand. */
    private static boolean on() { return DIRE && TimeClicker.allowed(); }
    static boolean isClicker(ItemStack stack) { return on() && is(stack, false); }
    static boolean isWand(ItemStack stack) { return on() && is(stack, true); }
    private static boolean is(ItemStack stack, boolean wand) { return stack.is(TimeClicker.item(wand)); }
    static ItemStack icon(boolean wand) { return new ItemStack(TimeClicker.item(wand)); }

    static void tick(CoreBlockEntity core, Room room, WorkshopPower power) {
        var level = DIRE ? core.getLevel().getServer().getLevel(Machine.ROOMS) : null;
        if (level == null) return;
        boolean on = on();
        for (var w : room.workshops) for (var m : w.machines) for (var boost : m.boosts) {
            if (boost.wand.isEmpty()) continue;
            SoulBoost.look(level, m);
            BlockPos pos = boost.worker;
            var tile = pos == null || !level.isLoaded(pos) ? null : level.getBlockEntity(pos);
            // As with surges, a machine that was only just put there has to come first itself.
            boolean arrived = tile != boost.clicked;
            boost.clicked = tile;
            if (!on || pos == null || arrived || !level.shouldTickBlocksAt(ChunkPos.asLong(pos)) || !level.areEntitiesLoaded(ChunkPos.asLong(pos)) || m.unset(level) || !TimeClicker.works(level, pos)) {
                boost.lacks = boost.wants = 0;
                continue;
            }
            // Not all of them in the same tick.
            if (Math.floorMod(level.getGameTime() + m.id.hashCode() + boost.at.hashCode(), TimeClicker.PERIOD) == 0) TimeClicker.click(core, power, level, pos, boost);
            room.powerDemand += boost.wants;
        }
    }

    private static boolean works(ServerLevel level, Machine m, BlockPos pos) {
        return level.isLoaded(pos) && TimeClicker.works(level, pos) && pos.equals(SoulBoost.worker(level, m, pos));
    }
    /** Every block of an installation that can be sped up. */
    private static Stream<BlockPos> spots(ServerLevel level, Machine m) {
        return m.loaded(level) ? BlockPos.betweenClosedStream(m.box()).filter(pos -> works(level, m, pos)).map(BlockPos::immutable) : Stream.empty();
    }

    private static boolean takes(Boost boost) { return !boost.clicker.isEmpty() && boost.wand.isEmpty(); }
    /** Whether some clicker in there still has no wand. */
    static boolean takes(Machine m) { return m.boosts.stream().anyMatch(ClickBoost::takes); }
    /** Whether what he has in his hand is a wand that the clicker there still has to get. */
    static boolean takes(ServerLevel level, Machine m, BlockPos pos, ItemStack held) {
        return isWand(held) && SoulBoost.known(level, m).get(pos) instanceof Boost boost && takes(boost);
    }
    static Component first() { return message("required", TimeClicker.item(false).getDescription()); }

    /** Null if there is a place for it. */
    private static @Nullable Component refusal(ServerLevel level, Machine m, BlockPos spot, @Nullable Boost there, boolean wand) {
        if (!on()) return message("clicks_off");
        if (wand && (there == null || there.clicker.isEmpty())) return first();
        return works(level, m, spot) ? null : message(level.isLoaded(spot) ? "time_never" : "still_loading");
    }
    private static void put(Boost to, ItemStack one, boolean wand) {
        if (wand) to.hold(one);
        else to.clicker = one;
    }

    /** Like a click on a real slot, with the same buttons and places as in {@link SoulBoost#click}. */
    static @Nullable Component click(ServerPlayer player, CoreBlockEntity core, Machine m, int slot, int button, boolean wand) {
        if (!DIRE || button < 0 || button > 4 || (m.area == null ? slot != 0 : slot == 0 || !m.area.holds(slot - 1))) return message("invalid");
        var level = Machine.level(player.serverLevel());
        BlockPos spot = m.area == null ? m.pos : m.pos.offset(Area.spot(slot - 1));
        var there = SoulBoost.known(level, m).get(spot);
        ItemStack in = there == null ? ItemStack.EMPTY : wand ? there.wand : there.clicker;
        var menu = player.containerMenu;
        ItemStack held = menu.getCarried();
        if (button == 2 || button < 2 && held.isEmpty()) {
            if (in.isEmpty()) return null;
            // Without its clicker the wand would do nothing in there, so it comes along.
            var bag = Stream.of(button == 2 ? in : ItemStack.EMPTY, wand ? ItemStack.EMPTY : there.wand).filter(stack -> !stack.isEmpty()).toList();
            if (CoreActions.give(player, bag) instanceof Component full) return full;
            if (button < 2) menu.setCarried(in);
            if (!wand) there.clicker = ItemStack.EMPTY;
            there.hold(ItemStack.EMPTY);
        } else if (button < 2 ? is(held, wand) : held.isEmpty() && in.isEmpty()) {
            if (!in.isEmpty() && held.getCount() > 1) return message("clicker_full");
            if (refusal(level, m, spot, there, wand) instanceof Component why) return why;
            ItemStack one = held.isEmpty() ? fetch(player, core, wand) : held.split(1);
            if (one.isEmpty()) return Order.ask(core, player, Map.of(AEItemKey.of(TimeClicker.item(wand)), 1));
            put(there == null ? m.boost(spot) : there, one, wand);
            if (!in.isEmpty()) menu.setCarried(in);
        }
        m.tidy();
        return null;
    }

    /** From the bag, or out of ME. Hardly any two of them are the same: one of them has more left in it, and another one has got a name. */
    private static ItemStack fetch(ServerPlayer player, CoreBlockEntity core, boolean wand) {
        for (ItemStack stack : player.getInventory().items) if (is(stack, wand)) return stack.split(1);
        var grid = core.network().grid();
        if (grid != null) for (var stored : List.copyOf(grid.getStorageService().getCachedInventory().findFuzzy(AEItemKey.of(TimeClicker.item(wand)), FuzzyMode.IGNORE_ALL))) {
            if (stored.getKey() instanceof AEItemKey key && Order.fetch(core, player, key, 1) > 0) return key.toStack();
        }
        return ItemStack.EMPTY;
    }

    /** One for each machine of the workshop that stands alone and has none, and a wand for each clicker without one. What nobody needs stays in the stack. */
    static @Nullable Component share(ServerLevel level, Workshop w, ItemStack stack) {
        boolean wand = is(stack, true);
        var free = w.machines.stream().filter(m -> m.area == null && free(level, m, wand)).toList();
        if (free.isEmpty()) return wand ? first() : message(w.machines.stream().anyMatch(m -> m.area == null && !m.clicker.isEmpty()) ? "clicker_full" : "surges_none");
        for (var m : free) if (!stack.isEmpty()) put(m, stack.split(1), wand);
        return null;
    }
    private static boolean free(ServerLevel level, Machine m, boolean wand) {
        if (wand) return takes(m);
        if (m.area == null) return m.clicker.isEmpty() && works(level, m, m.pos);
        var known = SoulBoost.known(level, m);
        return spots(level, m).anyMatch(pos -> !(known.get(pos) instanceof Boost boost) || boost.clicker.isEmpty());
    }

    /** The page where he can say which block of an installation it is for, as with {@link SoulBoost#aim}. -1 if there is none, or if he can {@link #share} them out first. */
    static int aim(ServerLevel level, Workshop w, int open, ItemStack stack) {
        boolean wand = is(stack, true);
        var pages = CoreSnapshot.shown(w);
        int now = Math.min(open, pages.size() - 1);
        if (now >= 0 && pages.get(now).area != null && (!wand || takes(pages.get(now)))) return now;
        if (w.machines.stream().anyMatch(m -> m.area == null && free(level, m, wand))) return -1;
        return IntStream.range(0, pages.size()).filter(i -> pages.get(i).area != null && free(level, pages.get(i), wand)).findFirst().orElse(-1);
    }

    /** What the screen needs to know: for a single machine what is in its slots, and of an installation those blocks that have got a clicker. */
    static void describe(CompoundTag entry, ServerLevel level, Machine m) {
        if (!DIRE || m.area == null && !on() && m.clicker.isEmpty()) return;
        var list = new ListTag();
        if (m.area == null) list.add(state(level, m, m.pos, m));
        else SoulBoost.known(level, m).forEach((at, boost) -> {
            if (boost.clicker.isEmpty() || list.size() == NAMED || !level.isLoaded(at)) return;
            var one = state(level, m, at, boost);
            one.putString("name", Component.Serializer.toJson(AppliedWorkshops.name(level.getBlockState(at)), level.registryAccess()));
            list.add(one);
        });
        if (!list.isEmpty()) entry.put("clicks", list);
    }
    /** For the page of an installation: every block that can have one, and those that have got one although it is of no use there any more. */
    static void blocks(CompoundTag data, ServerLevel level, Machine m) {
        if (!DIRE || !on() && m.boosts.stream().allMatch(boost -> boost.clicker.isEmpty())) return;
        var known = SoulBoost.known(level, m);
        var all = new TreeSet<BlockPos>();
        known.forEach((at, boost) -> { if (!boost.clicker.isEmpty()) all.add(at); });
        if (on()) spots(level, m).limit(LISTED).forEach(all::add);
        var list = new ListTag();
        for (var at : all) list.add(state(level, m, at, known.get(at)));
        data.put("clicks", list);
    }
    private static CompoundTag state(ServerLevel level, Machine m, BlockPos at, @Nullable Boost boost) {
        var one = new CompoundTag();
        one.putInt("at", Area.place(at.subtract(m.pos)));
        if (works(level, m, at)) one.putBoolean("works", true);
        if (!on()) one.putBoolean("off", true);
        if (boost == null || boost.clicker.isEmpty()) return one;
        for (boolean wand : new boolean[] {false, true}) {
            var item = new CompoundTag();
            CoreSnapshot.icon(item, wand ? boost.wand : boost.clicker, level.registryAccess());
            if (item.contains("icon")) one.put(wand ? "wand" : "clicker", item);
        }
        if (boost.lacks != 0) one.putInt("lacks", boost.lacks);
        return one;
    }
}
