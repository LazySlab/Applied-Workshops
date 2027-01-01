package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.stacks.AEItemKey;
import com.google.common.base.Suppliers;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Soul surges installed in machines. One in here is worth exactly one standing next to its machine: the same extra
 * ticks for the same souls, burnt all the time, whether or not there is work.
 */
final class SoulBoost {
    static final boolean SOULS = ModList.get().isLoaded("industrialforegoingsouls") && fits();
    /** As many as fit around a block in the world. */
    static final int MAX = 6;
    /** So many blocks of an installation are listed. The client refuses a page of more than two megabytes. */
    private static final int NAMED = 48, LISTED = 1024;
    private static final Comparator<Boost> FEWEST = Comparator.comparingInt(boost -> boost.surges);
    private static final ResourceLocation SURGE = new ResourceLocation("industrialforegoingsouls", "soul_surge");
    private static final TagKey<Block> FORBIDDEN = tag("industrialforegoingsouls:cant_accelerate"),
            FORBIDDEN_TO_ALL = tag("forge:tick_acceleration_disallowed");

    /** Nothing went wrong, that is just how it goes on. */
    static final Component AIM = Component.translatable("gui.appliedworkshops.surge_blocks");

    private SoulBoost() {}

    /** There is another mod that goes by the same name and does all of this in a way of its own. */
    private static boolean fits() {
        try {
            var loader = SoulBoost.class.getClassLoader();
            Class.forName("com.buuz135.industrialforegoingsouls.block_network.SoulNetwork", false, loader).getMethod("getSoulLaserDrills");
            var base = Class.forName("com.buuz135.industrialforegoingsouls.block.tile.SoulLaserBaseBlockEntity", false, loader);
            base.getMethod("getSoulAmount");
            base.getMethod("useSoul");
            var config = Class.forName("com.buuz135.industrialforegoingsouls.config.ConfigSoulSurge", false, loader);
            config.getField("ACCELERATION_TICK");
            config.getField("SOUL_TIME");
            Class.forName("com.hrznstudio.titanium.block_network.INetworkDirectionalConnection", false, loader);
            return true;
        } catch (ReflectiveOperationException | LinkageError other) {
            LogUtils.getLogger().warn("This is not the Industrial Foregoing Souls that we know. Soul surges cannot be put into machines: {}", other.toString());
            return false;
        }
    }

    private static TagKey<Block> tag(String id) { return TagKey.create(Registries.BLOCK, new ResourceLocation(id)); }

    static void tick(CoreBlockEntity core, Room room, WorkshopPower power) {
        var level = SOULS ? core.getLevel().getServer().getLevel(Machine.ROOMS) : null;
        if (level == null) return;
        // As many as there are surges, which is also what a placed one takes at a time.
        while (room.souls < room.surges && SoulPort.take(core)) {
            room.souls++;
            core.dirty();
        }
        int installed = 0;
        boolean dry = false;
        var runs = new ArrayList<Run>();
        for (var w : room.workshops) for (var m : w.machines) {
            Map<BlockPos, List<WorkshopPower.Receiver>> lines = null;
            for (var boost : m.boosts) {
                if (boost.surges == 0) continue;
                installed += boost.surges;
                look(level, m);
                var tile = target(level, boost.worker);
                boolean arrived = tile != boost.boosted;
                boost.boosted = tile;
                // A machine that was only just put there has not been loaded by its own level yet, let alone ticked.
                if (tile == null || arrived || m.unset(level) || !level.shouldTickBlocksAt(ChunkPos.asLong(tile.getBlockPos()))) continue;
                while (!dry && m.soulTime < boost.surges) {
                    if (room.souls > 0) room.souls--;
                    else dry = !SoulPort.take(core); // Once it says no, nobody else asks in this tick.
                    if (!dry) m.soulTime += SoulPort.soulTime();
                }
                int paid = Math.min(boost.surges, m.soulTime);
                if (paid < boost.surges) boost.hungryUntil = level.getGameTime() + 60;
                if (paid == 0) continue;
                m.soulTime -= paid;
                core.dirty();
                if (lines == null) lines = power.lines(m, at -> worker(level, m, at));
                runs.add(new Run(tile, paid * SoulPort.extraTicks(), lines.getOrDefault(tile.getBlockPos(), List.of())));
            }
        }
        room.surges = installed;
        // If power is short, the first one gets the most of it. So that is another one in every tick.
        Collections.rotate(runs, (int) level.getGameTime());
        for (var run : runs) run.go(level, power);
    }

    /** Extra ticks for one block that have been paid for, and the batteries that it works with. */
    private record Run(BlockEntity tile, int times, List<WorkshopPower.Receiver> line) {
        void go(ServerLevel level, WorkshopPower power) {
            BlockPos pos = tile.getBlockPos();
            for (int i = 0; i < times && !tile.isRemoved(); i++) {
                // Look again every time: some machines go by the state they are handed. On an old one they lose time or finish twice.
                var state = level.getBlockState(pos);
                var ticker = ticker(level, state, tile);
                if (ticker == null) return;
                power.refill(line);
                ticker.tick(level, pos, state, tile);
            }
            if (!tile.isRemoved()) power.refill(line); // Its own tick comes before the next filling.
        }
    }

    @SuppressWarnings("unchecked")
    static @Nullable BlockEntityTicker<BlockEntity> ticker(ServerLevel level, BlockState state, BlockEntity tile) {
        return state.getTicker(level, (BlockEntityType<BlockEntity>) tile.getType());
    }

    /** What surges speed up that are for the machine itself, or for the block that an installation was picked by. */
    static @Nullable BlockEntity target(ServerLevel level, Machine m) {
        look(level, m);
        return target(level, m.worker);
    }

    /** Null if they cannot: no ticker (AE2 ticks its machines through the grid), or forbidden by a tag. */
    private static @Nullable BlockEntity target(ServerLevel level, @Nullable BlockPos pos) {
        var tile = pos == null || !level.isLoaded(pos) ? null : level.getBlockEntity(pos);
        if (tile == null) return null;
        var state = tile.getBlockState();
        return state.is(FORBIDDEN) || state.is(FORBIDDEN_TO_ALL) || ticker(level, state, tile) == null ? null : tile;
    }

    /** Structures form a few ticks after they were put down, and may choose another block to do the work then. So that is found out again every second. */
    private static void look(ServerLevel level, Machine m) {
        long now = level.getGameTime();
        if (m.area == null || now < m.wholesUntil) return;
        m.wholesUntil = now + 20 - Math.floorMod(now + m.id.hashCode(), 20); // Not all of them in the same tick.
        m.wholes = m.loaded(level) ? Suppliers.memoize(() -> Structures.wholes(level, m.box())) : null;
        for (var boost : m.boosts) boost.worker = worker(level, m, boost.at);
        // Two of them may turn out to be the same machine. That has room for six, and the rest stays where it was put.
        var first = new HashMap<BlockPos, Boost>();
        m.boosts.stream().filter(boost -> boost.worker != null).sorted(Comparator.comparing(boost -> !boost.at.equals(boost.worker))).forEach(boost -> {
            var one = first.putIfAbsent(boost.worker, boost);
            if (one == null) return;
            int more = Math.min(boost.surges, MAX - one.surges);
            one.surges += more;
            boost.surges -= more;
            boost.worker = null;
        });
    }
    /** The one block that does the work of all that this one belongs to. */
    static @Nullable BlockPos worker(ServerLevel level, Machine m, BlockPos pos) {
        if (m.area == null) return pos;
        look(level, m);
        return m.wholes == null ? null : Structures.worker(level, m.wholes, pos);
    }

    /** What has got surges, by the block that does the work now. Where none does, by the one that they were put into. */
    private static Map<BlockPos, Boost> known(ServerLevel level, Machine m) {
        look(level, m);
        var known = new LinkedHashMap<BlockPos, Boost>();
        for (var boost : m.boosts) known.putIfAbsent(boost.worker == null ? boost.at : boost.worker, boost);
        return known;
    }

    /** Every block of an installation that can be sped up. */
    private static Stream<BlockPos> spots(ServerLevel level, Machine m) {
        var box = m.box();
        return m.chunks().stream().flatMap(chunk -> level.getChunk(chunk.x, chunk.z).getBlockEntitiesPos().stream())
                .filter(pos -> box.isInside(pos) && target(level, pos) != null && pos.equals(worker(level, m, pos)));
    }

    /** What the screen needs to know about one machine. Of an installation only those blocks are named that have got some. */
    static void describe(CompoundTag entry, ServerLevel level, Machine m) {
        rates(entry);
        entry.putInt("surges", m.installed());
        if (m.area == null) {
            entry.putBoolean("boostable", target(level, m) != null);
            entry.putBoolean("hungry", level.getGameTime() < m.hungryUntil);
            return;
        }
        var list = new ListTag();
        var names = new HashMap<BlockState, String>();
        boolean boostable = false, hungry = false;
        for (var found : known(level, m).entrySet()) {
            if (found.getValue().surges == 0) continue;
            var at = found.getKey();
            var one = state(level, at, found.getValue());
            boostable |= one.getBoolean("boostable");
            hungry |= one.getBoolean("hungry");
            if (list.size() == NAMED || !level.isLoaded(at)) continue;
            one.putString("name", names.computeIfAbsent(level.getBlockState(at), state -> Component.Serializer.toJson(AppliedWorkshops.name(state))));
            list.add(one);
        }
        entry.putBoolean("boostable", boostable);
        entry.putBoolean("hungry", hungry);
        entry.put("boosts", list);
    }
    static void rates(CompoundTag entry) {
        entry.putInt("extraTicks", SoulPort.extraTicks());
        entry.putInt("soulTime", SoulPort.soulTime());
    }
    private static CompoundTag state(ServerLevel level, BlockPos at, @Nullable Boost boost) {
        var one = new CompoundTag();
        one.putInt("surges", boost == null ? 0 : boost.surges);
        one.putBoolean("boostable", (boost == null || boost.worker != null) && target(level, at) != null);
        one.putBoolean("hungry", boost != null && level.getGameTime() < boost.hungryUntil);
        return one;
    }

    /** Every block of an installation that surges can be put into, and those that have some although they cannot be sped up any more. */
    static ListTag blocks(ServerLevel level, Machine m) {
        var known = known(level, m);
        var all = new HashSet<BlockPos>();
        known.forEach((at, boost) -> { if (boost.surges > 0) all.add(at); });
        if (m.loaded(level)) spots(level, m).forEach(all::add);
        var list = new ListTag();
        // Pipes matter least, if there are too many.
        all.stream().sorted(Comparator.<BlockPos, Boolean>comparing(at -> !known.containsKey(at) && AreaRules.carries(level.getBlockState(at))).thenComparing(Comparator.naturalOrder())).limit(LISTED).forEach(at -> {
            var one = state(level, at, known.get(at));
            var spot = at.subtract(m.pos);
            one.putInt("at", Area.place(spot));
            one.putIntArray("box", new int[] {spot.getX(), spot.getY(), spot.getZ(), spot.getX(), spot.getY(), spot.getZ()});
            list.add(one);
        });
        return list;
    }

    /** Only plain ones: we remember how many there are, not what somebody wrote on them. */
    static boolean isSurge(ItemStack stack) { return SOULS && ItemStack.isSameItemSameTags(stack, items(1)); }
    static ItemStack items(int count) { return new ItemStack(BuiltInRegistries.ITEM.get(SURGE), count); }

    static boolean fits(ServerPlayer player, int surges) {
        if (!SOULS) return true; // Without the mod there is nothing to hand out.
        for (ItemStack stack : player.getInventory().items) {
            surges -= stack.isEmpty() ? items(1).getMaxStackSize() : isSurge(stack) ? stack.getMaxStackSize() - stack.getCount() : 0;
        }
        return surges <= 0;
    }
    static void give(ServerPlayer player, int surges) {
        if (SOULS && surges > 0) player.getInventory().placeItemBackInInventory(items(surges));
    }

    /**
     * Like a click on a real slot: 0 for the left button, 1 for the right one, 2 for a shift-click. 3 and 4 are for the first two on one that he has seen
     * empty, with nothing in his hand: that fills it. Somebody else may have been faster, and a click must never do the opposite of what it was meant for.
     * The slot is 0, or in an installation the {@link Area#place} of a block and one more: each of them has its own, as in the world, and that has to be
     * the one that does the work, and no casing or hatch.
     */
    static @Nullable Component click(ServerPlayer player, CoreBlockEntity core, Machine m, int slot, int button) {
        if (!SOULS || button < 0 || button > 4 || (m.area == null ? slot != 0 : slot == 0 || !m.area.holds(slot - 1))) return message("invalid");
        var level = Machine.level(player.serverLevel());
        BlockPos spot = m.area == null ? m.pos : m.pos.offset(Area.spot(slot - 1));
        var known = known(level, m);
        boolean works = spot.equals(worker(level, m, spot));
        // What was put somewhere before another block took over the work can still be had there.
        var there = works ? known.get(spot) : m.boosts.stream().filter(boost -> boost.surges > 0 && boost.at.equals(spot)).findFirst().orElse(null);
        if (!works && there == null) return message("surge_never");
        var menu = player.containerMenu;
        ItemStack held = menu.getCarried();
        Component refusal = null;
        int count = there == null ? 0 : there.surges;
        if (button == 2 || button < 2 && held.isEmpty()) {
            if (button == 1) count = Math.min(count, 1);
            if (button < 2) menu.setCarried(items(count));
            else if (fits(player, count)) give(player, count);
            else return message("inventory_full");
            if (count > 0) there.surges -= count;
        } else if (button < 2 ? isSurge(held) : held.isEmpty() && count == 0) {
            var to = !works || target(level, spot) == null ? null : known.computeIfAbsent(spot, m::boost);
            if (!held.isEmpty()) refusal = to == null ? message("surge_never") : hand(List.of(to), held, button == 1 ? 1 : held.getCount());
            else if (to != null) refusal = fetch(player, core, to, button == 4 ? 1 : MAX);
        }
        m.tidy();
        return refusal;
    }

    /** From the bag and from ME, as many as there are. Only if that is none does he get to order them. */
    private static @Nullable Component fetch(ServerPlayer player, CoreBlockEntity core, Boost to, int most) {
        var bag = player.getInventory();
        int own = Math.min(most, bag.items.stream().filter(SoulBoost::isSurge).mapToInt(ItemStack::getCount).sum());
        var surge = AEItemKey.of(items(1));
        int found = own + (own < most ? Order.fetch(core, player, surge, most - own) : 0); // First, so that his own are still in the bag if some storage breaks down.
        for (int i = 0; i < bag.items.size() && own > 0; i++) if (isSurge(bag.items.get(i))) own -= bag.removeItem(i, own).getCount();
        return found == 0 ? Order.ask(core, player, Map.of(surge, most)) : hand(List.of(to), items(found), found);
    }

    /** For all machines of the workshop that stand alone. What nobody can take stays in the stack. */
    static @Nullable Component share(ServerLevel level, Workshop w, ItemStack stack) {
        var machines = w.machines.stream().filter(m -> m.area == null && target(level, m) != null).toList();
        return machines.isEmpty() ? message("surges_none") : hand(machines, stack, stack.getCount());
    }

    /**
     * In an installation the player has to say which block they are for. This is the page where he can: the one before his eyes, or else that of the
     * first one with something to speed up. -1 if there is none, or if he can {@link #share} them out instead.
     */
    static int aim(ServerLevel level, Workshop w, int open) {
        var pages = CoreSnapshot.shown(w);
        int now = Math.min(open, pages.size() - 1);
        if (now >= 0 && pages.get(now).area != null) return now;
        if (w.machines.stream().anyMatch(m -> m.area == null && target(level, m) != null)) return -1;
        return IntStream.range(0, pages.size()).filter(i -> pages.get(i).area != null && pages.get(i).loaded(level) && spots(level, pages.get(i)).findAny().isPresent()).findFirst().orElse(-1);
    }

    /** One by one, always to the one that has the fewest. */
    private static @Nullable Component hand(List<? extends Boost> to, ItemStack stack, int most) {
        for (int given = 0; given < most; given++) {
            var poorest = Collections.min(to, FEWEST);
            if (poorest.surges >= MAX) return given == 0 ? message("surges_full") : null;
            poorest.surges++;
            stack.shrink(1);
        }
        return null;
    }
}
