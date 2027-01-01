package dev.appliedworkshops;

import appeng.api.orientation.BlockOrientation;
import appeng.api.orientation.IOrientationStrategy;
import appeng.api.orientation.RelativeSide;
import com.google.common.hash.Hashing;
import dev.appliedworkshops.Room.Known;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Direction.AxisDirection;
import net.minecraft.core.FrontAndTop;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.WorldlyContainerHolder;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.fluids.CauldronFluidContent;
import org.jetbrains.annotations.Nullable;

/**
 * How an installation is built: which machines and chests stand where in there and which way they look, whichever of the four ways all of it was turned.
 * Two that are built alike have the same id. What the player has set last for one of them is what the next one begins with.
 *
 * @param blocks what counts, by {@link Area#place}
 * @param corner the lowest one of the box around those, and next to it how large that is
 * @param turn how all of it has to be turned to stand the standard way
 */
record Shape(Machine set, UUID id, BitSet blocks, BlockPos corner, Vec3i size, Rotation turn) {
    /** A number for what stands there, for each of the ways to turn it. There is none for what does not count. */
    private static final Function<BlockState, long[]> LOOKS = Util.memoize(state -> !counts(state) ? new long[0]
            : Arrays.stream(Rotation.values()).mapToLong(turn -> Hashing.sha256().hashUnencodedChars(look(state, turn)).asLong()).toArray());

    /** What goods go into and come out of. Pipes may run any way, a floor may be made of anything, whatever hangs on the walls, and in a moment a piston is where it was before. */
    private static boolean counts(BlockState state) {
        var block = state.getBlock();
        return (state.hasBlockEntity() || block instanceof WorldlyContainerHolder || cauldron(state)) && !AreaRules.carries(state) && !state.is(Blocks.MOVING_PISTON)
                && !(block instanceof SignBlock || block instanceof AbstractBannerBlock || block instanceof AbstractSkullBlock || block instanceof BedBlock);
    }
    private static boolean cauldron(BlockState state) { return CauldronFluidContent.getForBlock(state.getBlock()) != null; }

    /** What its mod takes for the same machine: hives of any wood, boxes of any colour. A composter is nothing but a block, and a cauldron is another one with each fluid. */
    private static String kind(BlockState state) {
        return BuiltInRegistries.BLOCK_ENTITY_TYPE.stream().filter(type -> type.isValid(state)).map(type -> BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString())
                .min(Comparator.naturalOrder()).orElseGet(() -> cauldron(state) ? "cauldron" : BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
    }

    /**
     * And which way it looks. A chest or tank is the same on all sides, and all else may be different while it works. Hives, all that AE2 has and many others stay
     * as they are when they are asked to turn, so we do that ourselves.
     */
    private static String look(BlockState state, Rotation turn) {
        var look = new StringBuilder(kind(state));
        if (!AreaRules.closed(state)) for (var property : state.getProperties()) {
            Object way = switch ((Object) state.getValue(property)) {
                case Direction side -> turn.rotate(side);
                case Direction.Axis axis -> turn.rotate(Direction.get(AxisDirection.POSITIVE, axis)).getAxis();
                case FrontAndTop both -> turn.rotate(both.front()) + "_" + turn.rotate(both.top());
                case Integer spin when property == IOrientationStrategy.SPIN -> turn.rotate(BlockOrientation.get(state).getSide(RelativeSide.TOP));
                // Such a structure of Immersive Engineering has its ports on the other side.
                case Boolean mirrored when property.getName().equals("mirrored") -> mirrored;
                default -> null;
            };
            if (way != null) look.append(' ').append(property.getName()).append('=').append(way);
        }
        return look.toString();
    }

    /** As it stands in the rooms. */
    static @Nullable Shape of(Machine set, ServerLevel rooms) {
        return of(set, BlockPos.betweenClosedStream(set.box()).map(rooms::getBlockState).toArray(BlockState[]::new));
    }

    /** In the order of a {@link Blueprint}. Null if nothing in there counts. */
    static @Nullable Shape of(Machine set, BlockState[] states) {
        Vec3i box = set.area.size();
        var blocks = new BitSet();
        var spots = new ArrayList<BlockPos>();
        var looks = new ArrayList<long[]>();
        for (int i = 0; i < states.length; i++) {
            long[] look = LOOKS.apply(states[i]);
            if (look.length == 0) continue;
            spots.add(new BlockPos(i % box.getX(), i / box.getX() % box.getY(), i / box.getX() / box.getY()));
            looks.add(look);
            blocks.set(Area.place(spots.getLast()));
        }
        var part = BoundingBox.encapsulatingPositions(spots).orElse(null);
        if (part == null) return null;
        BlockPos corner = AreaRules.min(part);
        Vec3i size = Selection.size(part);
        // Turned every way, they are written down in the same order. The one that comes first of these is the standard.
        long[] least = null;
        Rotation standard = null;
        for (var turn : Rotation.values()) {
            Vec3i turned = turned(size, turn);
            var cells = new long[1 + AreaRules.volume(part)];
            cells[0] = turned.getX();
            for (int i = 0; i < spots.size(); i++) {
                BlockPos at = turned(spots.get(i).subtract(corner), size, turn);
                cells[1 + at.getX() + turned.getX() * (at.getZ() + turned.getZ() * at.getY())] = looks.get(i)[turn.ordinal()];
            }
            if (least != null && Arrays.compare(cells, least) >= 0) continue;
            least = cells;
            standard = turn;
        }
        var all = Hashing.sha256().newHasher().putInt(size.getY());
        for (long cell : least) all.putLong(cell);
        var id = ByteBuffer.wrap(all.hash().asBytes());
        return new Shape(set, new UUID(id.getLong(), id.getLong()), blocks, corner, size, standard);
    }

    private static Vec3i turned(Vec3i size, Rotation turn) {
        return turn == Rotation.NONE || turn == Rotation.CLOCKWISE_180 ? size : new Vec3i(size.getZ(), size.getY(), size.getX());
    }
    /** Where a spot is once a box of this size was turned and put back into its corner. */
    private static BlockPos turned(BlockPos spot, Vec3i size, Rotation turn) {
        return StructureTemplate.getZeroPositionWithTransform(spot.rotate(turn), Mirror.NONE, turn, size.getX(), size.getZ());
    }

    /** The number that a side in here has the standard way. Negative if its block does not count. */
    private int standard(int side) {
        if (side < 0 || !blocks.get(side >> 3)) return -1;
        return Marks.side(turned(Area.spot(side >> 3).subtract(corner), size, turn), turn.rotate(Direction.values()[side & 7]));
    }
    /** And back again. */
    private int here(int side) {
        var back = Rotation.values()[-turn.ordinal() & 3];
        int here = Marks.side(turned(Area.spot(side >> 3), turned(size, turn), back).offset(corner), back.rotate(Direction.values()[side & 7]));
        return here < 0 || !blocks.get(here >> 3) ? -1 : here;
    }

    /** What the player has set in here, as if it stood the standard way. That of its pipes is of no use to anybody else. */
    Marks said() {
        var said = new Marks();
        said.copy(set.marks, this::standard, side -> false);
        return said;
    }
    /** That of another one like it is for this one now. */
    void follow(Marks said) { set.marks.copy(said, this::here, side -> !blocks.get(side >> 3)); }

    /** It has just come in, or changed hands without anything set. It begins with the latest that was set here for one like it, or else in any other workshop. */
    void begin(Room room, Workshop w) {
        var said = room.known.get(new Known(w.id, id));
        if (said == null) for (var other : room.known.entrySet()) if (other.getKey().shape().equals(id)) said = other.getValue();
        if (said != null) follow(said);
    }

    /** The player has changed something about this one, and it is for this one alone. On the way to what he wants there are others, so nothing moves until he has stopped clicking for a second. */
    static void changed(Room room, Workshop w, Machine set, ServerPlayer player) {
        ServerLevel rooms = Machine.level(player.serverLevel());
        set.pausedUntil = rooms.getGameTime() + 20;
        w.marked(set);
        room.visit(player).marked = set;
        if (of(set, rooms) instanceof Shape shape) room.remember(new Known(w.id, shape.id), shape.said());
    }

    /**
     * He has turned away from it. Now those like it in the same workshop follow if nothing is set in them. Any sooner, and they would begin with half of it.
     * That is also why they wait until this one can go to work itself.
     */
    static void leave(Room room, ServerPlayer player) {
        ServerLevel rooms = Machine.level(player.serverLevel());
        var set = room.visit(player).marked;
        room.visit(player).marked = null;
        if (player.server.getPlayerList().getPlayers().stream().anyMatch(other -> other.containerMenu instanceof CoreMenu && room.visit(other).marked == set)) return; // Somebody else is still at it.
        var w = room.workshops.stream().filter(any -> any.machines.contains(set)).findFirst().orElse(null);
        if (w == null || set.unset(rooms) || !(of(set, rooms) instanceof Shape shape)) return;
        var said = shape.said();
        if (said.isEmpty()) return;
        for (var other : w.machines) {
            if (other.area == null || !other.marks.isEmpty() || !(of(other, rooms) instanceof Shape its) || !its.id.equals(shape.id)) continue;
            its.follow(said);
            w.marked(other);
        }
    }
}
