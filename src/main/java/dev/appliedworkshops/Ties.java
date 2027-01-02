package dev.appliedworkshops;

import aztech.modern_industrialization.api.energy.EnergyApi;
import aztech.modern_industrialization.pipes.MIPipes;
import aztech.modern_industrialization.pipes.api.PipeNetworkData;
import aztech.modern_industrialization.pipes.api.PipeNetworkManager;
import aztech.modern_industrialization.pipes.api.PipeNetworkType;
import aztech.modern_industrialization.pipes.impl.PipeNetworks;
import com.enderio.enderio.api.conduits.Conduit;
import com.enderio.enderio.content.conduits.network.ConduitNetworkSavedData;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

/**
 * What blocks have outside of themselves. Conduits and pipes keep their networks in data of the level, by position. None
 * of that moves along with a block: at the old place it would go on working for nobody, and whoever comes next would
 * inherit it. Drawers and their controllers know each other by position too, but each in its own data. XyCraft has lists of
 * places in the level, and only what is on them works. Flux Networks lists every point it has seen and not seen go. The
 * machines of Masterful Machinery may know a network to send to what they make. And the dragon hive of Modular Bees has
 * bottles that it does not save at all.
 */
final class Ties {
    private static final String CONDUIT = "enderio:conduit", PIPE = "modern_industrialization:pipe", DRAWERS = "functionalstorage:",
            FLUX_POINT = "fluxnetworks:flux_point", DRAGON_HIVE = "modularbees:modular_dragon_hive", BOTTLES = AppliedWorkshops.ID + ":bottles";
    static final String MASTERFUL = "mm:";
    /** They get onto the lists of XyCraft when they are placed, and off again when they are broken. */
    private static final Set<String> LISTED = Set.of("xycraft_machines:extractor", "xycraft_machines:hydro_pump", "xycraft_machines:water_block");
    private static final boolean CONDUITS = ModList.get().isLoaded("enderio"), PIPES = ModList.get().isLoaded("modern_industrialization");
    /** In the data of a tile: the networks it belongs to. */
    static final String NETWORKS = AppliedWorkshops.ID + ":networks";
    /** Above any world. Among the rooms, a place outside of the box belongs to someone else, so it waits up there until the set is home. */
    private static final int AWAY = 1024;

    /** In the data of a hatch of Masterful Machinery that takes its rotation from Create: where that comes from. */
    private static final String TURNED_BY = "Source";
    /** Instead of a dimension: in the set itself, wherever that is. */
    private static final String HERE = AppliedWorkshops.ID + ":set";

    private Ties() {}

    /** These tidy up when they hear that they were broken, and drop nothing by that. For them, unloading is not enough. */
    static boolean breaks(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return id.equals(CONDUIT) || id.equals(PIPE) || id.equals(FLUX_POINT) || listed(state);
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

    /** Adds to the data of the tiles, listed by offset, what they have elsewhere. */
    static void save(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles) {
        BlockPos min = AreaRules.min(box);
        boolean stored = level.dimension() == Machine.ROOMS;
        if (PIPES) Pipes.save(level, min, tiles);
        tiles.forEach((at, tile) -> {
            if (bottles(level, at.offset(min), tile) instanceof ItemStackHandler bottles) tile.put(BOTTLES, bottles.serializeNBT(level.registryAccess()));
        });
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
        if (PIPES) Pipes.load(level, box, tiles, false);
        tiles.forEach((pos, tile) -> {
            if (bottles(level, pos, tile) instanceof ItemStackHandler bottles) bottles.deserializeNBT(level.registryAccess(), tile.getCompound(BOTTLES));
        });
        places(tiles, at -> box.isInside(at.offset(min)) ? at.offset(min) : stored ? at : at.below(AWAY));
        links(tiles, (network, at) -> {
            if (!network.getString("Dim").equals(HERE)) return;
            network.putString("Dim", level.dimension().location().toString());
            network.putLong("Pos", at.offset(min).asLong());
        });
    }

    /**
     * For a set that is back where it was recorded, or has never left. The level may be older than its latest pipes and
     * what is in them. Conduits do not mind, they find each other again.
     */
    static void restore(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles) {
        if (PIPES) Pipes.load(level, box, tiles, true);
    }

    /** For a set that will not be back, although the level still knows it. Nobody could lay a pipe there, and conduits would go on without being there. */
    static void forget(ServerLevel level, Map<BlockPos, CompoundTag> tiles) {
        if (PIPES) Pipes.visit(level, tiles, (pos, manager, network) -> Pipes.forget(pos, manager));
        if (CONDUITS) tiles.forEach((pos, tile) -> { if (tile.getString("id").equals(CONDUIT)) Conduits.forget(level, pos, tile); });
    }

    /**
     * On which sides pipes and cables are connected to something outside, by offset and type. In the rooms there is
     * nothing, so they forget it.
     */
    static CompoundTag outside(Vec3i size, Map<BlockPos, CompoundTag> tiles) {
        var box = BoundingBox.fromCorners(BlockPos.ZERO, new BlockPos(size).offset(-1, -1, -1));
        var found = new CompoundTag();
        pipes(tiles, (at, type, pipe, network) -> {
            int sides = network.getByte("Links") | (pipe.contains("eu") ? pipe.getByte("connections") : 0);
            for (Direction side : Direction.values()) if (box.isInside(at.relative(side))) sides &= ~bit(side);
            if (sides == 0) return;
            var all = found.getCompound(Long.toString(at.asLong()));
            all.putByte(type, (byte) sides);
            found.put(Long.toString(at.asLong()), all);
        });
        return found;
    }

    /** At home they get that back, and whatever the player has cut there stays cut. Elsewhere they look around like pipes that have just been laid. */
    static void recall(Map<BlockPos, CompoundTag> tiles, CompoundTag outside, boolean home) {
        pipes(tiles, (at, type, pipe, network) -> {
            if (!home) {
                network.putBoolean("New", true);
                return;
            }
            byte sides = outside.getCompound(Long.toString(at.asLong())).getByte(type);
            network.putByte("Links", (byte) (network.getByte("Links") | sides));
            if (pipe.contains("eu")) pipe.putByte("connections", (byte) (pipe.getByte("connections") | sides));
        });
    }

    @FunctionalInterface private interface Pipe { void visit(BlockPos at, String type, CompoundTag pipe, CompoundTag network); }

    private static void pipes(Map<BlockPos, CompoundTag> tiles, Pipe visitor) {
        tiles.forEach((at, tile) -> {
            for (int i = 0; tile.getString("id").equals(PIPE) && tile.contains("pipe_type_" + i); i++) {
                String type = tile.getString("pipe_type_" + i);
                visitor.visit(at, type, tile.getCompound("pipe_data_" + i), tile.getCompound(NETWORKS).getCompound(type));
            }
        });
    }

    private static int bit(Direction side) { return 1 << side.get3DDataValue(); }

    /** Ties the set to what is around it, now that it stays. Conduits do that on their own. */
    static void join(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles) {
        if (PIPES) Pipes.join(box, level, tiles);
    }

    private static @Nullable IItemHandler bottles(ServerLevel level, BlockPos pos, CompoundTag tile) {
        return tile.getString("id").equals(DRAGON_HIVE) ? level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) : null;
    }

    /** The network that the products of a machine go to. If that is in the set, it stays with it. Any other is where it was, whatever level the machine is in: the player has chosen it. */
    private static void links(Map<BlockPos, CompoundTag> tiles, BiConsumer<CompoundTag, BlockPos> network) {
        for (CompoundTag tile : tiles.values()) {
            if (!tile.getString("id").startsWith(MASTERFUL) || !tile.contains("NetworkLink")) continue;
            CompoundTag there = tile.getCompound("NetworkLink").getCompound("Network");
            network.accept(there, BlockPos.of(there.getLong("Pos")));
        }
    }

    /** Where a drawer has its controller, and a controller its drawers. */
    private static void places(Map<BlockPos, CompoundTag> tiles, UnaryOperator<BlockPos> to) {
        for (CompoundTag tile : tiles.values()) {
            if (!tile.getString("id").startsWith(DRAWERS)) continue;
            if (tile.contains("controllerPos")) place(tile, "controllerPos", to);
            CompoundTag drawers = tile.getCompound("connectedDrawers");
            for (String key : drawers.getAllKeys()) place(drawers, key, to);
        }
    }

    private static void place(CompoundTag tag, String key, UnaryOperator<BlockPos> to) { tag.putLong(key, to.apply(BlockPos.of(tag.getLong(key))).asLong()); }

    private static final class Conduits {
        static void forget(ServerLevel level, BlockPos pos, CompoundTag tile) {
            var networks = ConduitNetworkSavedData.get(level);
            var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            for (Tag conduit : (ListTag) tile.get("Conduits")) {
                var node = networks.claimNode(Conduit.CODEC.parse(ops, conduit).getOrThrow(), pos);
                if (node != null) node.getNetwork().remove(node, rest -> ConduitNetworkSavedData.onNetworkCreated(level, rest));
            }
        }
    }

    /**
     * Pipes find each other when they are laid and never again, so a pipe on its own does not know which others it
     * belongs to, or what fluid it holds. Without its network, it would join every neighbour and lose the fluid.
     */
    private static final class Pipes {
        @FunctionalInterface private interface Visitor { void visit(BlockPos pos, PipeNetworkManager manager, CompoundTag network); }

        static void save(ServerLevel level, BlockPos min, Map<BlockPos, CompoundTag> tiles) {
            Set<PipeNetworkType> types = new HashSet<>();
            pipes(tiles, (at, type, pipe, network) -> types.add(PipeNetworkType.get(ResourceLocation.parse(type))));
            for (PipeNetworkType type : types) {
                // Asking the pipes themselves would wake those up that are not ready yet.
                CompoundTag all = PipeNetworks.get(level).getManager(type).toTag(new CompoundTag(), level.registryAccess());
                Map<Integer, Tag> data = new HashMap<>();
                for (Tag network : all.getList("networks", Tag.TAG_COMPOUND)) data.put(((CompoundTag) network).getInt("id"), ((CompoundTag) network).get("data"));
                int[] nodes = all.getIntArray("networkByBlock");
                for (int i = 0; i < nodes.length; i += 5) {
                    CompoundTag tile = tiles.get(new BlockPos(nodes[i], nodes[i + 1], nodes[i + 2]).subtract(min));
                    if (tile == null || !tile.getString("id").equals(PIPE)) continue;
                    var network = new CompoundTag();
                    network.put("Data", data.get(nodes[i + 3]).copy());
                    network.putByte("Links", (byte) nodes[i + 4]);
                    var networks = tile.getCompound(NETWORKS);
                    networks.put(type.getIdentifier().toString(), network);
                    tile.put(NETWORKS, networks);
                }
            }
        }

        /** With {@code home}, that is for good, so it may as well be tied to what is outside, whatever is in the pipes there by now. */
        static void load(ServerLevel level, BoundingBox box, Map<BlockPos, CompoundTag> tiles, boolean home) {
            // Only pipes with the very same fluid object join, so equal ones are read just once.
            Map<List<Object>, PipeNetworkData> known = new HashMap<>();
            visit(level, tiles, (pos, manager, network) -> {
                forget(pos, manager); // Nothing here is awake yet, so what the level knows is from before a crash.
                manager.addNode(null, pos, known.computeIfAbsent(List.of(manager.getType(), network.getCompound("Data")), key -> {
                    PipeNetworkData data = MIPipes.INSTANCE.getPipeItem(manager.getType()).defaultData.clone();
                    data.fromTag(network.getCompound("Data"), level.registryAccess());
                    return data;
                }));
            });
            visit(level, tiles, (pos, manager, network) -> {
                for (Direction side : Direction.values()) {
                    if ((network.getByte("Links") & bit(side)) != 0 && (home || box.isInside(pos.relative(side))) && manager.hasNode(pos.relative(side))) manager.addLink(pos, side, home);
                }
            });
            // Cables connect to machines when they are laid. They check again whatever they are told.
            pipes(tiles, (pos, type, pipe, network) -> {
                if (!pipe.contains("eu") || !network.getBoolean("New")) return;
                for (Direction side : Direction.values()) {
                    BlockPos out = pos.relative(side);
                    if (!box.isInside(out) && level.isLoaded(out) && level.getCapability(EnergyApi.SIDED, out, side.getOpposite()) != null) {
                        pipe.putByte("connections", (byte) (pipe.getByte("connections") | bit(side)));
                    }
                }
            });
        }

        static void forget(BlockPos pos, PipeNetworkManager manager) {
            if (!manager.hasNode(pos)) return;
            manager.nodeLoaded(manager.getType().getNodeCtor().get(), pos); // It cannot remove one that was never loaded.
            manager.removeNode(pos);
        }

        static void join(BoundingBox box, ServerLevel level, Map<BlockPos, CompoundTag> tiles) {
            visit(level, tiles, (pos, manager, network) -> {
                for (Direction side : Direction.values()) {
                    boolean before = (network.getByte("Links") & bit(side)) != 0;
                    if (!box.isInside(pos.relative(side)) && manager.hasNode(pos.relative(side)) && (before || network.getBoolean("New"))) manager.addLink(pos, side, before);
                }
            });
        }

        private static void visit(ServerLevel level, Map<BlockPos, CompoundTag> tiles, Visitor visitor) {
            tiles.forEach((pos, tile) -> {
                CompoundTag networks = tile.getCompound(NETWORKS);
                for (String type : networks.getAllKeys()) {
                    visitor.visit(pos, PipeNetworks.get(level).getManager(PipeNetworkType.get(ResourceLocation.parse(type))), networks.getCompound(type));
                }
            });
        }
    }
}
