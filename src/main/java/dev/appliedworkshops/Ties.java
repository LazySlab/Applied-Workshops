package dev.appliedworkshops;
import com.buuz135.functionalstorage.block.tile.ControllableDrawerTile;
import com.buuz135.functionalstorage.block.tile.StorageControllerTile;
import com.enderio.api.conduit.ConduitData;
import com.enderio.api.conduit.ConduitType;
import com.enderio.conduits.common.conduit.ConduitGraphObject;
import com.enderio.conduits.common.conduit.block.ConduitBlockEntity;
import com.enderio.conduits.common.conduit.connection.DynamicConnectionState;
import com.enderio.conduits.common.conduit.connection.StaticConnectionStates;
import com.enderio.conduits.common.init.EIOConduitTypes;
import com.enderio.conduits.common.network.ConduitSavedData;
import dev.gigaherz.graph3.Graph;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.fml.ModList;

/**
 * What blocks have outside of themselves. Conduits keep their networks in data of the level, by position. None
 * of that moves along with a block: at the old place it would go on working for nobody, and whoever comes next would
 * inherit it. Drawers and their controllers know each other by position too, but each in its own data. XyCraft has lists of
 * places in the level, and only what is on them works. Flux Networks lists every point it has seen and not seen go. The
 * controllers of Masterful Machinery know their hatches, and where to send what they make.
 */
final class Ties {
    private static final String CONDUIT = "enderio:conduit", DRAWERS = "functionalstorage:", FLUX_POINT = "fluxnetworks:flux_point";
    static final String MASTERFUL = "mm:";
    /** They get onto the lists of XyCraft when they are placed, and off again when they are broken. */
    private static final Set<String> LISTED = Set.of("xycraft_machines:extractor", "xycraft_machines:hydro_pump", "xycraft_machines:water_block");
    private static final boolean CONDUITS = ModList.get().isLoaded("enderio"), CABINETS = ModList.get().isLoaded("functionalstorage");
    /** Above any world. Among the rooms, a place outside of the box belongs to someone else, so it waits up there until the set is home. */
    private static final int AWAY = 1024;

    /** In the data of machines of Masterful Machinery. The last one is from Create, for a hatch that takes its rotation: where that comes from. */
    private static final String LIT = "litPorts", RETURN = "ReturnPos", TURNED_BY = "Source";
    /** Instead of a dimension: in the set itself, wherever that is. */
    private static final String HERE = AppliedWorkshops.ID + ":set";

    private Ties() {}

    /** These tidy up when they hear that they were broken, and drop nothing by that. For them, unloading is not enough. */
    static boolean breaks(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return id.equals(CONDUIT) || id.equals(FLUX_POINT) || listed(state);
    }
    /** These have to hear that they were placed as well, once all of the set is there. */
    static boolean listed(BlockState state) { return LISTED.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()); }

    /** Whether the places in its data are taken care of here. */
    static boolean covers(BlockState state, CompoundTag tile) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return breaks(state) || id.startsWith(DRAWERS) || id.startsWith(MASTERFUL) && Structures.masterful() && !tile.contains(TURNED_BY);
    }

    /** Whether some drawers of this controller are outside of the box. It would forget them, and not find them again at home. */
    static boolean parted(CompoundTag tile) {
        CompoundTag drawers = tile.getCompound("connectedDrawers");
        return tile.getString("id").startsWith(DRAWERS)
                && drawers.getAllKeys().stream().anyMatch(key -> BlockPos.getY(drawers.getLong(key)) >= Area.MAX_EDGE);
    }

    /** Whether it is at something that somebody outside of the box waits for. In the rooms it would have nobody to give it to, and he would wait for good. */
    static boolean promised(CompoundTag tile) {
        return tile.getString("id").startsWith(MASTERFUL)
                && runs(tile).anyMatch(run -> NbtUtils.readBlockPos(run.getCompound(RETURN)).getY() >= Area.MAX_EDGE);
    }
    private static Stream<CompoundTag> runs(CompoundTag tile) { return tile.getList("PatternRuns", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast); }

    /** Adds to the data of the tiles, listed by offset, what they have elsewhere. */
    static void save(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles) {
        BlockPos min = AreaRules.min(box);
        boolean stored = level.dimension() == Machine.ROOMS;
        places(tiles, at -> box.isInside(at) ? at.subtract(min) : stored ? at : at.above(AWAY));
        links(tiles, (network, at) -> {
            if (!network.getString("Dim").equals(level.dimension().location().toString()) || !box.isInside(at)) return;
            network.putString("Dim", HERE);
            network.putLong("Pos", at.subtract(min).asLong());
        });
    }

    /** Puts it where the tiles, listed by position, will look for it once they wake up. */
    static void load(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles) {
        BlockPos min = AreaRules.min(box);
        boolean stored = level.dimension() == Machine.ROOMS;
        if (CONDUITS) Conduits.load(level, box, tiles, stored);
        places(tiles, at -> box.isInside(at.offset(min)) ? at.offset(min) : stored ? at : at.below(AWAY));
        links(tiles, (network, at) -> {
            if (!network.getString("Dim").equals(HERE)) return;
            network.putString("Dim", level.dimension().location().toString());
            network.putLong("Pos", at.offset(min).asLong());
        });
    }

    /** Ties the one at this place to what is around the set, now that it stays. */
    static void join(ServerLevel level, BoundingBox box, BlockPos pos, Map<BlockPos, CompoundTag> tiles) {
        String id = tiles.get(pos).getString("id");
        if (CONDUITS && id.equals(CONDUIT)) Conduits.join(level, box, pos, tiles);
        if (CABINETS && id.startsWith(DRAWERS)) Drawers.join(level, box, pos);
    }

    /** To be asked before these are taken away, and run once they are. */
    static Runnable part(ServerLevel level, BoundingBox box, List<BlockEntity> tiles) { return CABINETS ? Drawers.part(level, box, tiles) : () -> {}; }

    /** For a set that will not be back, although the level still knows it. Its conduits would go on without being there. */
    static void forget(ServerLevel level, Map<BlockPos, CompoundTag> tiles) {
        if (CONDUITS) tiles.forEach((pos, tile) -> { if (tile.getString("id").equals(CONDUIT)) Conduits.forget(level, pos, tile); });
    }

    /** The network that the products of a machine go to. If that is in the set, it stays with it. Any other is where it was, whatever level the machine is in: the player has chosen it. */
    private static void links(Map<BlockPos, CompoundTag> tiles, BiConsumer<CompoundTag, BlockPos> network) {
        for (CompoundTag tile : tiles.values()) {
            if (!tile.getString("id").startsWith(MASTERFUL) || !tile.contains("NetworkLink")) continue;
            CompoundTag there = tile.getCompound("NetworkLink").getCompound("Network");
            network.accept(there, BlockPos.of(there.getLong("Pos")));
        }
    }

    /** Where a drawer has its controller, and a controller its drawers. Or the hatches whose lights it has turned on, and those that wait for a batch. */
    private static void places(Map<BlockPos, CompoundTag> tiles, UnaryOperator<BlockPos> to) {
        for (CompoundTag tile : tiles.values()) {
            if (tile.getString("id").startsWith(MASTERFUL)) {
                if (tile.contains(LIT)) tile.putLongArray(LIT, Arrays.stream(tile.getLongArray(LIT)).map(at -> to.apply(BlockPos.of(at)).asLong()).toArray());
                runs(tile).forEach(run -> run.put(RETURN, NbtUtils.writeBlockPos(to.apply(NbtUtils.readBlockPos(run.getCompound(RETURN))))));
            }
            if (!tile.getString("id").startsWith(DRAWERS)) continue;
            if (tile.contains("controllerPos")) place(tile, "controllerPos", to);
            CompoundTag drawers = tile.getCompound("connectedDrawers");
            for (String key : drawers.getAllKeys()) place(drawers, key, to);
        }
    }

    private static void place(CompoundTag tag, String key, UnaryOperator<BlockPos> to) { tag.putLong(key, to.apply(BlockPos.of(tag.getLong(key))).asLong()); }

    /** A controller holds on to the drawers themselves. If they left without a word, it would go on handing out what is in them, and then forget them. */
    private static final class Drawers {
        static Runnable part(ServerLevel level, BoundingBox box, List<BlockEntity> tiles) {
            var outside = tiles.stream().map(tile -> tile instanceof ControllableDrawerTile<?> drawer ? drawer.getControllerPos() : null)
                    .filter(pos -> pos != null && !box.isInside(pos)).collect(Collectors.toSet());
            return () -> outside.forEach(pos -> {
                if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof StorageControllerTile<?> controller) controller.getConnectedDrawers().rebuild();
            });
        }

        static void join(ServerLevel level, BoundingBox box, BlockPos pos) {
            if (!(level.getBlockEntity(pos) instanceof ControllableDrawerTile<?> drawer) || drawer.getControllerPos() == null || box.isInside(drawer.getControllerPos())
                    || !(level.getBlockEntity(drawer.getControllerPos()) instanceof StorageControllerTile<?> controller)) return;
            var drawers = controller.getConnectedDrawers();
            if (!drawers.getConnectedDrawers().contains(pos.asLong())) drawers.getConnectedDrawers().add(pos.asLong());
            drawers.setLevel(level);
            drawers.rebuild();
            controller.markForUpdate();
        }
    }

    /**
     * Left alone, they look around when they wake up as if they had just been laid: what the player has cut is connected again, and where nothing
     * is any more they forget how it was set, with the filters that were in there. So they get their networks before that, as from a saved level.
     */
    private static final class Conduits {
        /** In the data of a tile: the sides that lead out of the box, as they were at home. In the rooms nothing is there. */
        private static final String ENDS = AppliedWorkshops.ID + ":conduit_ends";

        static void load(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles, boolean stored) {
            var networks = ConduitSavedData.get(level);
            var nodes = new HashMap<BlockPos, Map<ConduitType<?>, ConduitGraphObject<?>>>();
            tiles.forEach((pos, tile) -> {
                if (!tile.getString("id").equals(CONDUIT)) return;
                for (Direction side : Direction.values()) if (!box.isInside(pos.relative(side))) end(tile, side.getName(), stored);
                forget(level, pos, tile); // Nothing here is awake yet, so what the level knows is from before a crash.
                var data = tile.getList("ConduitExtraData", Tag.TAG_COMPOUND);
                types(tile, (type, i) -> {
                    var node = node(level, pos, type, data.getCompound(i));
                    Graph.integrate(node, List.of());
                    networks.putUnloadedNodeIdentifier(type, pos, node);
                    nodes.computeIfAbsent(pos, any -> new HashMap<>()).put(type, node);
                });
            });
            nodes.forEach((pos, own) -> types(tiles.get(pos), (type, i) -> {
                for (Direction side : Direction.values()) {
                    var state = tiles.get(pos).getCompound("ConduitBundle").getCompound("Connections").getCompound(side.getName()).getCompound(Integer.toString(i));
                    if (!state.getBoolean("Static") || !StaticConnectionStates.values()[state.getInt("Index")].isConnection()) continue;
                    nodes.getOrDefault(pos.relative(side), Map.of()).forEach((other, node) -> { if (type.getTicker().canConnectTo(type, other)) Graph.connect(own.get(type), node); });
                }
            }));
            nodes.values().forEach(own -> own.forEach((type, node) -> ConduitSavedData.addPotentialGraph(type, node.getGraph(), level)));
        }

        private static <T extends ConduitData<T>> ConduitGraphObject<T> node(ServerLevel level, BlockPos pos, ConduitType<T> type, CompoundTag saved) {
            T data = type.createConduitData(level, pos);
            data.deserializeNBT(saved);
            return new ConduitGraphObject<>(pos, data);
        }

        /** Sets one side aside, or puts it back. */
        private static void end(CompoundTag tile, String side, boolean stored) {
            CompoundTag sides = tile.getCompound("ConduitBundle").getCompound("Connections"), own = tile.getCompound("ForgeData"), aside = own.getCompound(ENDS);
            if (!stored && aside.contains(side)) {
                sides.put(side, aside.getCompound(side));
                aside.remove(side);
                if (aside.isEmpty()) own.remove(ENDS);
                if (own.isEmpty()) tile.remove("ForgeData");
            } else if (stored && !aside.contains(side)) {
                CompoundTag now = sides.getCompound(side), before = now.copy();
                for (String i : before.getAllKeys()) if (!before.getCompound(i).getBoolean("Static")) {
                    var none = new CompoundTag();
                    none.putBoolean("Static", true);
                    none.putInt("Index", StaticConnectionStates.DISCONNECTED.ordinal());
                    now.put(i, none);
                }
                if (now.equals(before)) return;
                aside.put(side, before);
                own.put(ENDS, aside);
                tile.put("ForgeData", own);
            }
        }

        static void join(ServerLevel level, BoundingBox box, BlockPos pos, Map<BlockPos, CompoundTag> tiles) {
            if (!(level.getBlockEntity(pos) instanceof ConduitBlockEntity tile)) return;
            var bundle = tile.getBundle();
            for (ConduitType<?> type : List.copyOf(bundle.getTypes())) {
                for (Direction side : Direction.values()) {
                    BlockPos out = pos.relative(side);
                    var state = bundle.getConnectionState(side, type);
                    if (tiles.containsKey(out) || state == StaticConnectionStates.DISABLED) continue;
                    if (state instanceof DynamicConnectionState end) {
                        // A machine may only be ready later on. Otherwise this is what they do when a block next to them is broken.
                        var there = level.getBlockEntity(out);
                        if (box.isInside(out) || (there instanceof ConduitBlockEntity other ? !other.hasType(type) : there != null)
                                || type.getTicker().canForceConnect(level, pos, side)) continue;
                        bundle.getNodeFor(type).clearState(side);
                        tile.dropConnection(end);
                    }
                    bundle.setConnectionState(side, type, StaticConnectionStates.DISCONNECTED);
                    tile.tryConnectTo(side, type, false, true, false);
                }
                tile.updateConnectionToData(type);
            }
            tile.updateShape();
        }

        static void forget(ServerLevel level, BlockPos pos, CompoundTag tile) { types(tile, (type, i) -> forget(level, pos, type)); }
        private static void forget(ServerLevel level, BlockPos pos, ConduitType<?> type) {
            var node = ConduitSavedData.get(level).takeUnloadedNodeIdentifier(type, pos);
            if (node == null || node.getGraph() == null) return;
            var neighbours = List.copyOf(node.getGraph().getNonDirectionalNeighbours(node));
            node.getGraph().remove(node);
            // What it has held together falls apart.
            for (var rest : neighbours) if (rest.getGraph() != null) ConduitSavedData.addPotentialGraph(type, rest.getGraph(), level);
        }

        private static void types(CompoundTag tile, BiConsumer<ConduitType<?>, Integer> visitor) {
            var names = tile.getCompound("ConduitBundle").getList("Types", Tag.TAG_STRING);
            for (int i = 0; i < names.size(); i++) if ((Object) EIOConduitTypes.REGISTRY.get().getValue(new ResourceLocation(names.getString(i))) instanceof ConduitType<?> type) visitor.accept(type, i);
        }
    }
}
