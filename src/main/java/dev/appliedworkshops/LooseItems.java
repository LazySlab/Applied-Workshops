package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * What machines throw out. In the rooms there is no floor under them and nobody to pick it up, so it goes to the network
 * of their workshop. Inside an installation belts and hoppers live on such items, so there it has to lie about first.
 */
final class LooseItems {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int REACH = 3, PATIENCE = 5, SECOND = 20;
    private static final List<LooseItems> FOUND = new ArrayList<>();
    /** Gets everything that comes to light while something is taken apart, and says whether it keeps it. */
    private static @Nullable Predicate<Entity> basket;
    private final ItemEntity item;
    private final Room room;
    private final Workshop workshop;
    private final Machine machine;
    private final Vec3 from;
    private @Nullable Vec3 last;
    private int still;

    private LooseItems(ItemEntity item, Room room, Workshop workshop, Machine machine) {
        this.item = item;
        this.room = room;
        this.workshop = workshop;
        this.machine = machine;
        this.from = item.position();
    }

    static void register() {
        // Last, because whoever cancels this has taken the item, and it must not be given out a second time.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, LooseItems::joined);
        MinecraftForge.EVENT_BUS.addListener(LooseItems::tick);
    }

    /** Also for those that were still falling when the server stopped. */
    private static void joined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Machine.ROOMS) return;
        if (basket != null && basket.test(event.getEntity())) event.setCanceled(true);
        if (event.isCanceled() || !(event.getEntity() instanceof ItemEntity item)) return;
        LooseItems nearest = null;
        double least = Double.MAX_VALUE;
        for (Room room : RoomStore.get(level).all()) {
            for (Workshop w : room.workshops) {
                for (Machine m : w.machines) {
                    double distance = distance(item.position(), m.box());
                    if (distance >= least) continue;
                    least = distance;
                    nearest = new LooseItems(item, room, w, m);
                }
            }
        }
        if (nearest != null) FOUND.add(nearest);
    }

    static void collecting(Predicate<Entity> into, Runnable work) {
        basket = into;
        try {
            work.run();
        } finally {
            basket = null;
        }
    }

    /** Height does not limit it: whatever leaves a machine falls until something is done about it. */
    static double distance(Vec3 at, BoundingBox box) {
        double x = outside(at.x, box.minX(), box.maxX()), z = outside(at.z, box.minZ(), box.maxZ());
        return x > REACH || z > REACH ? Double.MAX_VALUE : x + z + outside(at.y, box.minY(), box.maxY());
    }

    private static double outside(double at, int min, int max) { return Math.max(0, Math.max(min - at, at - max - 1)); }

    private static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || FOUND.isEmpty() || !(event.level instanceof ServerLevel level) || level.dimension() != Machine.ROOMS
                || level.getGameTime() % SECOND != 0) return;
        FOUND.removeIf(found -> found.item.isRemoved() || !found.stays(level) && found.collect(level, null));
    }

    /** When a machine leaves, its chunks may be let go at once, along with whatever still lies there. */
    static void collect(ServerLevel level, Workshop holder, Machine machine) {
        FOUND.removeIf(found -> found.machine == machine && (found.item.isRemoved() || found.collect(level, holder)));
    }

    /**
     * Clears the ground of an installation that has left. Cane and trees grow out of its box, and what stands there is no
     * part of it, so all that drops goes to the network of its workshop, or to nobody. Returns what stood there, by lowest corner.
     */
    static Map<BlockPos, Blueprint> harvest(ServerLevel rooms, BlockPos corner, @Nullable Workshop workshop) {
        var grown = new LinkedHashMap<BlockPos, Blueprint>();
        Predicate<Entity> crop = found -> {
            if (!(found instanceof ItemEntity item)) return false;
            if (workshop != null && !item.getItem().isEmpty()) workshop.giveBack(AEItemKey.of(item.getItem()), item.getItem().getCount());
            return true;
        };
        try {
            collecting(crop, () -> MachineSites.ground(corner).forEach(at -> {
                var found = new ArrayList<BlockPos>();
                rooms.getChunk(at.x, at.z).findBlocks(state -> !state.isAir(), (pos, state) -> found.add(pos.immutable()));
                if (found.isEmpty()) return;
                var box = BoundingBox.encapsulatingPositions(found).orElseThrow();
                grown.put(AreaRules.min(box), Blueprint.look(rooms, AreaRules.min(box), Selection.size(box)));
                for (BlockPos pos : found) {
                    Block.dropResources(rooms.getBlockState(pos), rooms, pos, rooms.getBlockEntity(pos));
                    rooms.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }));
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Not everything that grew around the installation at {} could be removed", corner, ex); // It has left all the same.
        }
        return grown;
    }

    /** Lying on a belt or in a hopper it waits its turn, unless it is about to vanish. */
    private boolean stays(ServerLevel level) {
        if (machine.area == null || distance(item.position(), machine.box()) > 0 || item.getAge() + SECOND >= item.lifespan) return false;
        boolean moved = last == null || last.distanceToSqr(item.position()) > 0.001;
        last = item.position();
        still = moved || awaited(level) ? 0 : still + 1;
        return still < PATIENCE;
    }

    /** Whether it lies where somebody could take it in. On a closed chest nobody will, nor wherever it has got to after it was thrown into one that had no room. */
    private boolean awaited(ServerLevel level) {
        return !AreaRules.closed(level.getBlockState(BlockPos.containing(from))) && Stream.of(item.blockPosition(), item.getOnPos())
                .anyMatch(at -> level.getBlockEntity(at) != null && !AreaRules.closed(level.getBlockState(at)));
    }

    /** The next tick of the core brings it to the network. Without room there, it stops the workshop until there is. */
    private boolean collect(ServerLevel level, @Nullable Workshop holder) {
        var key = AEItemKey.of(item.getItem());
        if (key != null) {
            // The machine may have changed hands since, and the workshop it was in may be gone.
            var now = holder != null ? holder : room.workshops.stream().filter(w -> w.machines.contains(machine)).findFirst().orElse(workshop);
            machine.made(null);
            now.giveBack(key, item.getItem().getCount());
        }
        room.stir(level);
        item.discard();
        return true;
    }
}
