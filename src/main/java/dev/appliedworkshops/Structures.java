package dev.appliedworkshops;

import appeng.me.cluster.IAEMultiBlock;
import blusunrize.immersiveengineering.common.blocks.generic.PostBlock;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/** Finds the whole structure a block belongs to, so that one click marks all of it. Only finished ones are known to their mods. */
final class Structures {
    private static final boolean IMMERSIVE = ModList.get().isLoaded("immersiveengineering"),
            INDUSTRIAL = ModList.get().isLoaded("modern_industrialization"), MEKANISM = ModList.get().isLoaded("mekanism"),
            BEES = ModList.get().isLoaded("modularbees"), MASTERFUL = ModList.get().isLoaded("mm") && Masterful.KNOWN;

    private Structures() {}

    /** What one click marks: a finished multiblock, all of a {@link #bound thing}, whatever has the same {@link #head}, or else the block itself. What goes with a hive is for the player to say. */
    static Selection at(ServerLevel level, BlockPos pos) {
        Selection found = multiblock(level, pos);
        if (found != null) return found;
        BoundingBox thing = bound(level, pos);
        if (thing == null) return new Selection(level.dimension(), grown(level, pos), pos.immutable());
        // Of two halves, often only one knows what is inside.
        BlockPos main = level.getBlockEntity(pos) != null ? pos : BlockPos.betweenClosedStream(thing).filter(at -> level.getBlockEntity(at) != null).findFirst().orElse(pos);
        return new Selection(level.dimension(), thing, main.immutable());
    }

    private static @Nullable Selection multiblock(ServerLevel level, BlockPos pos) {
        BlockEntity tile = level.getBlockEntity(pos);
        Selection found = IMMERSIVE ? Immersive.find(level, tile) : null;
        if (found == null && MEKANISM) found = Mekanism.find(level, tile);
        if (found == null && BEES) found = Bees.find(level, tile);
        return found == null ? told(level, new BoundingBox(pos)).get(pos) : found;
    }

    /**
     * Every finished structure with a part in the box, under one of its blocks in there. A structure whose own box does
     * not fit into this one is cut. Asking {@link #at} for each block would search the same controllers over and over.
     */
    static Map<BlockPos, Selection> touching(ServerLevel level, BoundingBox box) {
        Map<BlockPos, Selection> found = told(level, box);
        for (BlockPos pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            BlockEntity tile = level.getBlockEntity(pos);
            if (tile == null || found.values().stream().anyMatch(known -> known.box().isInside(pos))) continue;
            Selection whole = IMMERSIVE ? Immersive.find(level, tile) : null;
            if (whole == null && IMMERSIVE && Immersive.orphan(tile)) whole = new Selection(level.dimension(), box.inflatedBy(1), pos.immutable());
            if (whole == null && MEKANISM) whole = Mekanism.find(level, tile);
            if (whole == null && BEES) whole = Bees.find(level, tile);
            if (whole == null) whole = hive(level, pos);
            if (whole != null) found.put(pos.immutable(), whole);
        }
        return found;
    }

    /** Most parts of some structures are plain blocks that know nothing, but every controller knows its parts. */
    private static Map<BlockPos, Selection> told(ServerLevel level, BoundingBox box) {
        var found = new LinkedHashMap<BlockPos, Selection>();
        if (!INDUSTRIAL && !MASTERFUL) return found;
        var near = box.inflatedBy(Area.MAX_EDGE - 1);
        for (int x = SectionPos.blockToSectionCoord(near.minX()); x <= SectionPos.blockToSectionCoord(near.maxX()); x++) {
            for (int z = SectionPos.blockToSectionCoord(near.minZ()); z <= SectionPos.blockToSectionCoord(near.maxZ()); z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (BlockEntity tile : List.copyOf(chunk.getBlockEntities().values())) {
                    var parts = INDUSTRIAL ? Industrial.parts(tile) : null;
                    if (parts == null && MASTERFUL) parts = Masterful.parts(tile);
                    if (parts == null) continue;
                    BlockPos main = tile.getBlockPos();
                    // Structures may share casings, so the controller is the better name where it is there.
                    var here = box.isInside(main) ? Optional.of(main) : parts.stream().filter(box::isInside).findFirst();
                    var all = Stream.concat(Stream.of(main), parts.stream()).toList();
                    here.ifPresent(part -> found.putIfAbsent(part, new Selection(level.dimension(), BoundingBox.encapsulatingPositions(all).orElseThrow(), main)));
                }
            }
        }
        return found;
    }

    private static final String GATEWAY = "mm:input_gateway"; // It shows what is in all of the hatches once more.
    private static String name(ServerLevel level, BlockPos pos) { return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString(); }
    /** All around a finished structure or a double chest there is one content to be seen. Only the hatches of some have their own. */
    static Collection<List<Opening>> together(ServerLevel level, BoundingBox box, List<Opening> openings) {
        var wholes = touching(level, box).values();
        return openings.stream().filter(opening -> !name(level, opening.pos).equals(GATEWAY)).collect(Collectors.groupingBy(opening -> {
            BlockPos pos = opening.pos;
            BlockEntity tile = level.getBlockEntity(pos);
            if (INDUSTRIAL && Industrial.hatch(tile) || masterful(tile)) return pos;
            for (var whole : wholes) if (whole.box().isInside(pos)) return whole.main();
            BoundingBox thing = bound(level, pos);
            return thing == null ? pos : AreaRules.min(thing);
        }, LinkedHashMap::new, Collectors.toList())).values();
    }

    /**
     * All of a thing that is more than one block, but no multiblock machine: a door, a bed, a double chest, a post, a
     * piston with its head, a crafting CPU. Null if this block is a thing of its own.
     */
    static @Nullable BoundingBox bound(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof IAEMultiBlock<?> part && part.getCluster() != null) {
            return BoundingBox.fromCorners(part.getCluster().getBoundsMin(), part.getCluster().getBoundsMax());
        }
        BlockState state = level.getBlockState(pos);
        BoundingBox post = IMMERSIVE ? Immersive.post(level, pos, state) : null;
        if (post != null) return post;
        BlockPos half = partner(level, pos, state);
        return half == null ? ends(level, pos, state) : BoundingBox.fromCorners(pos, half);
    }

    /**
     * Bathtubs and desks of some mods only say which end this is, and which way they lie is up to the mod. So it is any end of the other kind
     * next to this one. Where they stand in a row nobody can tell which belong together, and none goes without the others.
     */
    private static @Nullable BoundingBox ends(ServerLevel level, BlockPos pos, BlockState state) {
        Property<?> end = ENDS.apply(state.getBlock()).orElse(null);
        if (end == null) return null;
        var all = Stream.concat(Stream.of(pos), Direction.Plane.HORIZONTAL.stream().map(pos::relative).filter(at -> {
            BlockState there = level.getBlockState(at);
            return there.is(state.getBlock()) && !there.getValue(end).equals(state.getValue(end));
        })).toList();
        return all.size() == 1 ? null : BoundingBox.encapsulatingPositions(all).orElseThrow();
    }
    private static final Function<Block, Optional<Property<?>>> ENDS = Util.memoize(block -> block.getStateDefinition().getProperties().stream()
            .filter(property -> property instanceof BooleanProperty ? property.getName().equals("main") : names(property).equals(Set.of("head", "bottom")))
            .<Property<?>>map(Function.identity()).findFirst());

    /** The other half of something that is two blocks. */
    private static @Nullable BlockPos partner(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof PistonBaseBlock && state.getValue(PistonBaseBlock.EXTENDED)) {
            BlockPos head = pos.relative(state.getValue(PistonBaseBlock.FACING));
            return level.getBlockState(head).is(Blocks.PISTON_HEAD) || level.getBlockState(head).is(Blocks.MOVING_PISTON) ? head : null;
        }
        if (state.getBlock() instanceof PistonHeadBlock) return pos.relative(state.getValue(PistonHeadBlock.FACING).getOpposite());
        Property<?> half = HALVES.apply(state.getBlock()).orElse(null);
        BlockPos other = null;
        if (half != null) other = upper(state, half) ? pos.below() : pos.above();
        else if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction front = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            if (state.hasProperty(BlockStateProperties.BED_PART)) {
                other = pos.relative(state.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT ? front : front.getOpposite());
            } else other = switch (state.getOptionalValue(BlockStateProperties.CHEST_TYPE).orElse(ChestType.SINGLE)) {
                case SINGLE -> null;
                case LEFT -> pos.relative(front.getClockWise());
                case RIGHT -> pos.relative(front.getCounterClockWise());
            };
        }
        if (other == null) return null;
        BlockState there = level.getBlockState(other);
        return there.is(state.getBlock()) && (half == null || upper(there, half) != upper(state, half)) ? other : null;
    }

    /** Whether this is one half of something, and useless without the other one. */
    static boolean halved(BlockState state) { return HALVES.apply(state.getBlock()).isPresent() || state.hasProperty(BlockStateProperties.BED_PART); }

    private static final Pattern UPPER = Pattern.compile("(is_)?(top|upper)(_(half|part|block|door))?");
    /** What tells the upper half of a block from the lower one: half=upper in vanilla, top=true or part=bottom in mods. Stairs and trapdoors mean something else. */
    private static final Function<Block, Optional<Property<?>>> HALVES = Util.memoize(block -> {
        var all = block.getStateDefinition().getProperties();
        // Next to one for the other end, it says where something is connected. So it is with girders and soul surges.
        boolean connects = all.stream().anyMatch(property -> Set.of("bottom", "up", "down").contains(property.getName()));
        return all.stream().filter(property -> {
            if (property instanceof BooleanProperty) return UPPER.matcher(property.getName()).matches() && !connects;
            var values = names(property);
            return property.getValueClass() != Half.class && (values.equals(Set.of("upper", "lower")) || values.equals(Set.of("top", "bottom")));
        }).<Property<?>>map(Function.identity()).findFirst();
    });

    private static <T extends Comparable<T>> Set<String> names(Property<T> property) {
        return property.getPossibleValues().stream().map(property::getName).collect(Collectors.toSet());
    }
    private static <T extends Comparable<T>> boolean upper(BlockState state, Property<T> half) {
        return Set.of("true", "top", "upper").contains(half.getName(state.getValue(half)));
    }

    /**
     * What the methods are called by which mods find the head of a structure from any of its parts. Each part may hold what
     * belongs to all of them, the way one casing has the fuel of a whole reactor, so such a structure must not be cut either.
     */
    private static final Pattern HEAD = Pattern.compile("master|get(Multiblock|Primary)?(Controller|Core|Main|Master)(BE|Pos|BlockEntity)?");
    private static final ClassValue<List<Method>> HEADS = new ClassValue<>() {
        @Override protected List<Method> computeValue(Class<?> type) {
            try {
                return Stream.of(type.getMethods()).filter(method -> method.getParameterCount() == 0 && HEAD.matcher(method.getName()).matches() && method.trySetAccessible()).toList();
            } catch (LinkageError | RuntimeException incomplete) { // It mentions a mod that is not there, or something that only clients have.
                return List.of();
            }
        }
    };

    /** The place of the head, or something else that all parts of a structure have in common. What belongs to none is its own head. */
    private static Object head(ServerLevel level, BlockEntity tile) {
        for (Method method : HEADS.get(tile.getClass())) {
            try {
                Object head = method.invoke(tile);
                if (head instanceof Optional<?> maybe) head = maybe.orElse(null);
                if (head instanceof BlockEntity there) head = there.getBlockPos();
                // Drawers and addons name a controller as well. But that is another block, and they do without it.
                if (head != null && MachinePolicy.structural(tile) || head instanceof BlockPos at && level.isLoaded(at) && level.getBlockState(at).is(tile.getBlockState().getBlock())) return head;
            } catch (ReflectiveOperationException unknown) {
                // Then nobody knows.
            }
        }
        return tile.getBlockPos();
    }

    /** The blocks next to this one that have the same head. Asked by every machine in a box, once a second. */
    private static List<BlockPos> attached(ServerLevel level, BlockPos pos, Predicate<BlockPos> where) {
        BlockEntity tile = level.getBlockEntity(pos);
        if (tile == null) return List.of();
        var found = new ArrayList<BlockPos>();
        for (Direction side : Direction.values()) {
            BlockPos next = pos.relative(side);
            if (where.test(next) && level.isLoaded(next) && level.getBlockEntity(next) instanceof BlockEntity other && head(level, tile).equals(head(level, other))) found.add(next);
        }
        return found;
    }

    /** A block next to this one that is part of the same structure, but not in the box. Null if none is. */
    static @Nullable BlockPos beyond(ServerLevel level, BoundingBox box, BlockPos pos) {
        return attached(level, pos, next -> !box.isInside(next)).stream().findFirst().orElse(null);
    }

    /** All parts of the same structure, or more than a box can hold. */
    private static BoundingBox grown(ServerLevel level, BlockPos pos) {
        var box = new BoundingBox(pos);
        var parts = new HashSet<>(Set.of(pos.immutable()));
        var left = new ArrayDeque<>(parts);
        while (!left.isEmpty() && Math.max(box.getXSpan(), Math.max(box.getYSpan(), box.getZSpan())) <= Area.MAX_EDGE) {
            BlockPos part = left.remove();
            box.encapsulate(part);
            var more = attached(level, part, next -> !parts.contains(next));
            parts.addAll(more);
            left.addAll(more);
        }
        return box;
    }

    /** The name of the block that is missing in the box although it belongs to something that has a part in there. The closest one, or null if nobody knows. */
    static @Nullable Component missing(ServerLevel level, BoundingBox box, BoundingBox whole) {
        return BlockPos.betweenClosedStream(whole).filter(pos -> !box.isInside(pos) && !level.isEmptyBlock(pos)).map(BlockPos::immutable)
                .sorted(Comparator.comparingInt(pos -> pos.distManhattan(new BlockPos(Mth.clamp(pos.getX(), box.minX(), box.maxX()),
                        Mth.clamp(pos.getY(), box.minY(), box.maxY()), Mth.clamp(pos.getZ(), box.minZ(), box.maxZ())))))
                .filter(pos -> whole.equals(whole(level, pos))).findFirst().<Component>map(pos -> AppliedWorkshops.name(level.getBlockState(pos))).orElse(null);
    }
    private static @Nullable BoundingBox whole(ServerLevel level, BlockPos pos) {
        Selection found = multiblock(level, pos);
        if (found == null) found = hive(level, pos);
        return found == null ? bound(level, pos) : found.box();
    }

    /** Productive Bees writes into both block states where the box hangs, seen from the hive. */
    private static @Nullable Selection hive(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("productivebees")) return null;
        Direction out = null;
        for (var property : state.getProperties()) {
            if (property.getName().equals("expanded") && state.getValue(property) instanceof StringRepresentable side) {
                Direction front = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
                out = switch (side.getSerializedName()) {
                    case "up" -> Direction.UP;
                    case "down" -> Direction.DOWN;
                    case "left" -> front.getClockWise();
                    case "right" -> front.getCounterClockWise();
                    case "back" -> front.getOpposite();
                    default -> null;
                };
            }
        }
        if (out == null) return null;
        BlockPos hive = state.hasProperty(BlockStateProperties.LEVEL_HONEY) ? pos : pos.relative(out, -1);
        return new Selection(level.dimension(), BoundingBox.fromCorners(hive, hive.relative(out)), hive.immutable());
    }

    /** The block that does the work of what stands here, or null while that is a part of something unfinished. */
    static @Nullable BlockPos worker(ServerLevel level, BlockPos pos) {
        Selection whole = multiblock(level, pos);
        if (whole == null) whole = hive(level, pos);
        return whole != null ? whole.main() : part(level.getBlockEntity(pos)) ? null : pos;
    }
    /** Whether it is good for nothing without the rest of its structure. */
    static boolean part(@Nullable BlockEntity tile) {
        return IMMERSIVE && Immersive.part(tile) || MEKANISM && Mekanism.part(tile) || INDUSTRIAL && Industrial.hatch(tile) || BEES && Bees.part(tile) || masterful(tile);
    }
    /** A controller or a hatch of Masterful Machinery. Nothing in their names or their data says so to others. */
    static boolean masterful(@Nullable BlockEntity tile) { return MASTERFUL && Masterful.part(tile); }
    /** Whether it works once in a tick, no matter how often it is told to. */
    static boolean paced(BlockEntity tile) { return MASTERFUL && Masterful.CONTROLLER.isInstance(tile); }
    /** Whether they can be taken as a whole at all. */
    static boolean masterful() { return MASTERFUL; }

    /** The finished structures inside of a box, but for those that each block knows about by itself. The smallest come first. Installations with surges ask once a second. */
    static List<Selection> wholes(ServerLevel level, BoundingBox box) {
        var found = new ArrayList<Selection>();
        ChunkPos.rangeClosed(new ChunkPos(AreaRules.min(box)), new ChunkPos(AreaRules.max(box))).forEach(at -> {
            for (BlockEntity tile : List.copyOf(level.getChunk(at.x, at.z).getBlockEntities().values())) {
                boolean mekanism = MEKANISM && Mekanism.part(tile);
                if (!mekanism && !(BEES && Bees.part(tile)) || !box.isInside(tile.getBlockPos()) || found.stream().anyMatch(known -> known.box().isInside(tile.getBlockPos()))) continue;
                Selection whole = mekanism ? Mekanism.find(level, tile) : Bees.find(level, tile);
                if (whole != null) found.add(whole);
            }
        });
        found.addAll(told(level, box).values()); // Some are rings, with room for others in the middle.
        return found.stream().filter(whole -> AreaRules.holds(box, whole.box())).sorted(Comparator.comparingInt(whole -> AreaRules.volume(whole.box()))).toList();
    }

    /** The same for many blocks of a place, whose {@link #wholes} are only searched for if one of them does not know where it belongs. There may be something else inside of the box of a structure. */
    static @Nullable BlockPos worker(ServerLevel level, Supplier<List<Selection>> wholes, BlockPos pos) {
        BlockEntity tile = level.getBlockEntity(pos);
        boolean part = part(tile);
        Selection whole = IMMERSIVE ? Immersive.find(level, tile) : null; // The wheel of an excavator turns inside of its box.
        if (whole == null && (part || tile == null)) whole = wholes.get().stream().filter(one -> one.box().isInside(pos)).findFirst().orElse(null);
        if (whole == null && MEKANISM && !part) whole = Mekanism.bounding(level, tile);
        if (whole == null && !part) whole = hive(level, pos);
        return whole != null ? whole.main() : part ? null : pos;
    }

    private static final class Immersive {
        static boolean part(@Nullable BlockEntity tile) {
            return tile instanceof blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE<?>;
        }

        static @Nullable Selection find(ServerLevel level, @Nullable BlockEntity tile) {
            if (!(tile instanceof blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE<?> part)) return null;
            var context = part.getHelper().getContext();
            if (context == null) return null; // See orphan.
            var structure = part.getHelper().getMultiblock();
            Vec3i size = structure.size(level);
            var place = context.getLevel();
            return new Selection(level.dimension(), BoundingBox.fromCorners(place.toAbsolute(BlockPos.ZERO),
                    place.toAbsolute(new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1))), place.toAbsolute(structure.masterPosInMB()));
        }

        /** Four blocks high, and at the top it can have arms. Take the lowest one away, and each of the others drops a post. */
        static @Nullable BoundingBox post(ServerLevel level, BlockPos pos, BlockState state) {
            if (!(state.getBlock() instanceof PostBlock)) return null;
            BlockPos foot = pos.below(state.getValue(PostBlock.POST_SLAVE)).subtract(state.getValue(PostBlock.HORIZONTAL_OFFSET).getOffset()), top = foot.above(3);
            var box = BoundingBox.fromCorners(foot, top);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockState arm = level.getBlockState(top.relative(side));
                if (arm.is(state.getBlock()) && arm.getValue(PostBlock.HORIZONTAL_OFFSET).getOffset().equals(side.getNormal())) box.encapsulate(top.relative(side));
            }
            return box;
        }

        /** Its master is in a chunk that is not there. */
        static boolean orphan(BlockEntity tile) {
            return tile instanceof blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE<?> part
                    && part.getHelper().getContext() == null;
        }
    }

    private static final class Mekanism {
        static boolean part(@Nullable BlockEntity tile) {
            return tile instanceof mekanism.common.lib.multiblock.IMultiblock<?> || tile instanceof mekanism.common.lib.multiblock.IInternalMultiblock
                    || tile instanceof mekanism.common.lib.multiblock.IStructuralMultiblock;
        }

        static @Nullable Selection find(ServerLevel level, @Nullable BlockEntity tile) {
            mekanism.common.lib.multiblock.MultiblockData data = null;
            if (tile instanceof mekanism.common.lib.multiblock.IMultiblock<?> part) data = part.getMultiblock();
            else if (tile instanceof mekanism.common.lib.multiblock.IInternalMultiblock part) data = part.getMultiblock();
            else if (tile instanceof mekanism.common.lib.multiblock.IStructuralMultiblock part) {
                for (var structure : part.getStructureMap().values()) {
                    if (structure.getMultiblockData() != null && structure.getMultiblockData().isFormed()) data = structure.getMultiblockData();
                }
            }
            if (data == null || !data.isFormed()) return bounding(level, tile);
            BlockPos master = tile.getBlockPos();
            for (BlockPos pos : data.locations) {
                if (level.getBlockEntity(pos) instanceof mekanism.common.lib.multiblock.IMultiblock<?> part && part.isMaster()) master = pos;
            }
            return new Selection(level.dimension(), BoundingBox.fromCorners(data.getMinPos(), data.getMaxPos()), master.immutable());
        }

        /** Machines larger than one block fill the rest with stand-ins that only know where the machine is. */
        private static @Nullable Selection bounding(ServerLevel level, @Nullable BlockEntity tile) {
            if (tile == null) return null;
            BlockPos main = tile instanceof mekanism.common.tile.TileEntityBoundingBlock part ? part.getMainPos() : tile.getBlockPos();
            BlockState state = level.getBlockState(main);
            var rest = mekanism.common.block.attribute.Attribute.get(state, mekanism.common.block.attribute.AttributeHasBounding.class);
            if (rest == null) return null;
            var box = new BoundingBox(main);
            rest.handle(level, main, state, box, (where, pos, all) -> {
                all.encapsulate(pos);
                return true;
            });
            return new Selection(level.dimension(), box, main.immutable());
        }
    }

    /** The modular beehive and centrifuge of Modular Bees. Only their core knows its parts, and none of them is far from it. */
    private static final class Bees {
        static boolean part(@Nullable BlockEntity tile) {
            return tile instanceof com.glodblock.github.modularbees.common.tileentities.base.TileMBModularComponent
                    || tile instanceof com.glodblock.github.modularbees.common.tileentities.base.TileMBModularCore;
        }

        static @Nullable Selection find(ServerLevel level, @Nullable BlockEntity tile) {
            if (!part(tile)) return null;
            for (BlockPos near : around(tile.getBlockPos()).toList()) {
                if (level.getBlockEntity(near) instanceof com.glodblock.github.modularbees.common.tileentities.base.TileMBModularCore core
                        && core.isFormed() && core.isStructurePos(tile.getBlockPos())) {
                    return new Selection(level.dimension(), BoundingBox.encapsulatingPositions(around(near).filter(core::isStructurePos).toList()).orElseThrow(), near);
                }
            }
            return null;
        }

        /** They are cubes of three with the core in the middle of the front. */
        private static Stream<BlockPos> around(BlockPos pos) {
            return BlockPos.betweenClosedStream(pos.offset(-2, -1, -2), pos.offset(2, 1, 2)).map(BlockPos::immutable);
        }
    }

    private static final class Industrial {
        static boolean hatch(@Nullable BlockEntity tile) {
            return tile instanceof aztech.modern_industrialization.machines.multiblocks.HatchBlockEntity;
        }

        static @Nullable Collection<BlockPos> parts(BlockEntity tile) {
            return tile instanceof aztech.modern_industrialization.machines.multiblocks.MultiblockMachineBlockEntity controller && controller.isShapeValid()
                    ? controller.createShapeMatcher().getPositions() : null;
        }
    }

    /** The machines that packs make up themselves with Masterful Machinery. Nobody publishes what is in there for others, so it is looked up by name, and if it is not there, such a machine is nothing special. */
    private static final class Masterful {
        static final boolean KNOWN;
        private static final Class<?> CONTROLLER, PORT;
        private static final Method STRUCTURE, PARTS;

        static {
            Class<?> controller = null, port = null;
            Method structure = null, parts = null;
            try {
                controller = Class.forName("io.ticticboom.mods.mm.controller.machine.register.MachineControllerBlockEntity");
                port = Class.forName("io.ticticboom.mods.mm.port.IPortBlockEntity");
                structure = controller.getMethod("getStructure");
                parts = structure.getReturnType().getMethod("getPositions", Level.class, BlockPos.class);
            } catch (ReflectiveOperationException | LinkageError other) {
                LogUtils.getLogger().warn("This version of Masterful Machinery is not known, its machines will not be taken as a whole", other);
            }
            CONTROLLER = controller;
            PORT = port;
            STRUCTURE = structure;
            PARTS = parts;
            KNOWN = parts != null;
        }

        static boolean part(@Nullable BlockEntity tile) { return controller(tile) || PORT.isInstance(tile); }
        /** Those of one block are made from it. */
        private static boolean controller(@Nullable BlockEntity tile) { return tile != null && tile.getClass() == CONTROLLER; }

        /** Null for anything else, and while it is not finished. It looks whether all of them are there. */
        static @Nullable Collection<BlockPos> parts(BlockEntity tile) {
            if (!controller(tile)) return null;
            try {
                Object structure = STRUCTURE.invoke(tile);
                var parts = structure == null ? List.of() : (List<?>) PARTS.invoke(structure, tile.getLevel(), tile.getBlockPos());
                return parts.isEmpty() ? null : parts.stream().map(BlockPos.class::cast).toList();
            } catch (ReflectiveOperationException unknown) {
                return null;
            }
        }
    }
}
