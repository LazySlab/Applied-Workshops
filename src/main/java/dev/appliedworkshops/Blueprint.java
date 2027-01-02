package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.lib.transmitter.DynamicBufferedNetwork;
import mekanism.common.tile.prefab.TileEntityMultiblock;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PinkPetalsBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickContainerAccess;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A box of blocks that moves as if its chunks were unloaded here and loaded there. Nothing is broken or placed, so no
 * machine drops or resets anything and no multiblock hears that a part is missing. Server thread only.
 * <p>One tick has to cover it all: capture, lift, place at the target or else at the origin again, and only then
 * announce both ends. Until that call no neighbour knows, so a move that fails leaves no trace outside the box either.
 */
final class Blueprint {
    static final Predicate<ChunkPos> EVERYWHERE = chunk -> true;
    private static final Logger LOG = LogUtils.getLogger();
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    /** Block entities of chunks that have just been loaded. Forge wakes them up in the next tick, even those that are gone by then. */
    private static final List<Field> FRESH = Stream.of("freshBlockEntities", "pendingFreshBlockEntities").map(name -> ObfuscationReflectionHelper.findField(Level.class, name)).toList();
    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    private static final Pattern SHIFTED = Pattern.compile("mekanism:(bounding_block|electric_pump|fluidic_plenisher|\\w+_transporter)|powah:energizing_rod\\w*"),
            /** These hold on to whatever gives them power, and ask the level itself for that. So on their own they would seem to fall wherever they are. */
            POWERED = Pattern.compile("powah:(energizing_rod|ender_gate)_\\w+");

    final Vec3i size;
    /** x first, then y, then z. */
    final BlockState[] states;
    /** By offset, with the id but without coordinates: the same set has the same data wherever it stands. */
    final Map<BlockPos, CompoundTag> tiles = new LinkedHashMap<>();
    final List<SavedTick<Block>> blockTicks;
    final List<SavedTick<Fluid>> fluidTicks;
    private @Nullable Unsaved unsaved;

    /** Moving a machine that cannot be saved would lose what is in there, so it has to stay where it is. */
    static final class Unsaved extends RuntimeException {
        final Component reason;

        private Unsaved(BlockState state, RuntimeException cause) {
            super(state + " cannot be saved", cause);
            reason = AppliedWorkshops.message("unreadable", AppliedWorkshops.name(state));
        }
    }

    /** Throws {@link Unsaved}. */
    static Blueprint capture(ServerLevel level, BlockPos min, Vec3i size) {
        var set = look(level, min, size);
        if (set.unsaved != null) throw set.unsaved;
        return set;
    }

    /** Only to look at: whatever cannot be saved is missing among the tiles. */
    static Blueprint look(ServerLevel level, BlockPos min, Vec3i size) { return new Blueprint(level, min, size); }

    private Blueprint(ServerLevel level, BlockPos min, Vec3i size) {
        this.size = size;
        states = new BlockState[size.getX() * size.getY() * size.getZ()];
        if (MEKANISM) Mek.divide(cells(min, EVERYWHERE).stream().map(level::getBlockEntity));
        for (BlockPos pos : cells(min, EVERYWHERE)) {
            LevelChunk chunk = level.getChunkAt(pos);
            BlockState state = chunk.getBlockState(pos);
            states[index(min, pos)] = state.isAir() ? AIR : state;
            BlockEntity tile = chunk.getBlockEntity(pos);
            if (tile == null) continue;
            CompoundTag tag;
            try {
                // Copied, because a mod may hand out the very tag it keeps working with.
                tag = tile.saveWithFullMetadata().copy();
                whole(tile, tag);
            } catch (RuntimeException ex) {
                unsaved = new Unsaved(state, ex);
                continue;
            }
            for (String axis : List.of("x", "y", "z")) tag.remove(axis);
            shift(tag, BlockPos.ZERO.subtract(min));
            tiles.put(pos.subtract(min), tag);
        }
        Ties.save(level, box(min), tiles);
        blockTicks = ticks(level, min, LevelChunk::getBlockTicks);
        fluidTicks = ticks(level, min, LevelChunk::getFluidTicks);
    }

    /** Refined Storage writes down by itself what its devices hold, next to their place in the world. Those of its add-ons know nothing of the tag that keeps them where they are. */
    private static final ClassValue<Boolean> ELSEWHERE = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            return type.getName().equals("com.refinedmods.refinedstorage.blockentity.NetworkNodeBlockEntity") || type.getSuperclass() != null && get(type.getSuperclass());
        }
    };

    /** Throws if there is more to it than what is written there. */
    static void whole(BlockEntity tile, CompoundTag data) {
        if (ELSEWHERE.get(tile.getClass())) throw new IllegalStateException("What it holds is kept somewhere else");
        if (cut(tile, data)) throw new IllegalStateException("More of one item than the game can write down");
    }

    /**
     * The game writes down in a single byte how many there are of an item. If there are more, the rest is gone once that is read again, and nobody says so.
     * Whoever makes room for so many writes the number down once more, next to the item or one step above.
     */
    private static boolean cut(BlockEntity tile, CompoundTag data) {
        if (cut(data, List.of(), (id, count) -> count <= 0 && !id.equals("minecraft:air"))) return true;
        // From 257 on it looks like any other number.
        return (Object) Caps.of(tile, ForgeCapabilities.ITEM_HANDLER, null) instanceof IItemHandler items && IntStream.range(0, items.getSlots()).mapToObj(items::getStackInSlot)
                .anyMatch(stack -> stack.getCount() > 256 && cut(data, List.of(), (id, count) -> count == (byte) stack.getCount() && id.equals(AEItemKey.of(stack).getId().toString())));
    }
    private static boolean cut(Tag tag, List<Integer> above, BiPredicate<String, Byte> suspicious) {
        if (tag instanceof ListTag list) return list.stream().anyMatch(entry -> cut(entry, above, suspicious));
        if (!(tag instanceof CompoundTag data)) return false;
        var numbers = data.getAllKeys().stream().map(data::get).filter(NumericTag.class::isInstance).map(number -> ((NumericTag) number).getAsInt()).filter(number -> number > 127).toList();
        if (data.contains("id", Tag.TAG_STRING) && data.get("Count") instanceof ByteTag count && suspicious.test(data.getString("id"), count.getAsByte())
                && Stream.concat(above.stream(), numbers.stream()).noneMatch(number -> number.byteValue() == count.getAsByte())) return true;
        return data.getAllKeys().stream().anyMatch(name -> cut(data.get(name), numbers, suspicious));
    }

    private <T> List<SavedTick<T>> ticks(ServerLevel level, BlockPos min, Function<LevelChunk, TickContainerAccess<T>> kind) {
        long now = level.getGameTime();
        List<ScheduledTick<T>> found = new ArrayList<>();
        for (BoundingBox part : parts(min, EVERYWHERE)) {
            LevelChunk chunk = level.getChunkAt(new BlockPos(part.minX(), part.minY(), part.minZ()));
            chunk.unpackTicks(now); // Until its first tick, a loaded chunk keeps the saved ones out of getAll.
            ((LevelChunkTicks<T>) kind.apply(chunk)).getAll().filter(tick -> part.isInside(tick.pos())).forEach(found::add);
        }
        found.sort(ScheduledTick.DRAIN_ORDER);
        return found.stream().map(tick -> new SavedTick<>(tick.type(), tick.pos().subtract(min),
                (int) (tick.triggerTick() - now), tick.priority())).toList();
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putIntArray("Size", new int[] {size.getX(), size.getY(), size.getZ()});
        Map<BlockState, Integer> known = new HashMap<>();
        var palette = new ListTag();
        int[] blocks = new int[states.length];
        for (int i = 0; i < blocks.length; i++) {
            Integer number = known.putIfAbsent(states[i], known.size());
            if (number == null) palette.add(BlockState.CODEC.encodeStart(NbtOps.INSTANCE, states[i]).getOrThrow(false, any -> {}));
            blocks[i] = number == null ? palette.size() - 1 : number;
        }
        tag.put("Palette", palette);
        tag.putIntArray("Blocks", blocks);
        var entities = new ListTag();
        tiles.forEach((at, data) -> {
            var tile = new CompoundTag();
            tile.put("At", NbtUtils.writeBlockPos(at));
            tile.put("Data", data.copy());
            entities.add(tile);
        });
        tag.put("Tiles", entities);
        var ticks = new ListTag();
        for (var tick : blockTicks) ticks.add(tick.save(block -> BuiltInRegistries.BLOCK.getKey(block).toString()));
        tag.put("BlockTicks", ticks);
        ticks = new ListTag();
        for (var tick : fluidTicks) ticks.add(tick.save(fluid -> BuiltInRegistries.FLUID.getKey(fluid).toString()));
        tag.put("FluidTicks", ticks);
        return tag;
    }

    /** Throws if a block no longer exists. Vanilla would read it as air, and the set would come back with holes. */
    static Blueprint load(CompoundTag tag) { return new Blueprint(tag); }

    private Blueprint(CompoundTag tag) {
        int[] edges = tag.getIntArray("Size"), blocks = tag.getIntArray("Blocks");
        size = new Vec3i(edges[0], edges[1], edges[2]);
        if (blocks.length != size.getX() * size.getY() * size.getZ()) throw new IllegalArgumentException(blocks.length + " blocks in " + size);
        var palette = tag.getList("Palette", Tag.TAG_COMPOUND).stream().map(state -> {
            var name = new ResourceLocation(((CompoundTag) state).getString("Name"));
            if (!BuiltInRegistries.BLOCK.containsKey(name)) throw new IllegalArgumentException("There is no block " + name);
            return BlockState.CODEC.parse(NbtOps.INSTANCE, state).getOrThrow(false, any -> {});
        }).toList();
        states = Arrays.stream(blocks).mapToObj(palette::get).toArray(BlockState[]::new);
        for (Tag entry : tag.getList("Tiles", Tag.TAG_COMPOUND)) {
            var tile = (CompoundTag) entry;
            BlockPos at = NbtUtils.readBlockPos(tile.getCompound("At"));
            tiles.put(at, tile.getCompound("Data").copy());
        }
        blockTicks = ticks(tag.getList("BlockTicks", Tag.TAG_COMPOUND), BuiltInRegistries.BLOCK);
        fluidTicks = ticks(tag.getList("FluidTicks", Tag.TAG_COMPOUND), BuiltInRegistries.FLUID);
    }

    private static <T> List<SavedTick<T>> ticks(ListTag list, Registry<T> kind) {
        return list.stream().flatMap(tick -> SavedTick.loadTick((CompoundTag) tick, id -> kind.getOptional(new ResourceLocation(id))).stream()).toList();
    }

    /** Takes the set off the world, or says why not before touching anything. From then on this object is the set. */
    @Nullable Component lift(ServerLevel level, BlockPos min) {
        if (!stands(level, min, EVERYWHERE)) return AppliedWorkshops.message("changed");
        BoundingBox box = box(min);
        for (BlockPos pos : cells(min, EVERYWHERE)) {
            if (leans(level, pos, box::isInside)) return AppliedWorkshops.message("leans", AppliedWorkshops.name(level.getBlockState(pos)));
        }
        Component error = unreadable(level, min, EVERYWHERE);
        if (error != null) return error;
        if (MEKANISM) {
            for (BlockPos pos : tiles(min, EVERYWHERE).keySet()) Mek.save(level.getBlockEntity(pos));
        }
        clear(level, min, EVERYWHERE);
        return null;
    }

    /** Whether the blocks and block entities of the set are at this place. Says nothing about their contents. */
    boolean stands(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        var tiles = tiles(min, where);
        return cells(min, where).stream().allMatch(pos -> {
            BlockState state = states[index(min, pos)], now = level.getBlockState(pos);
            return (now == state || now.isAir() && state.isAir()) && holds(level, pos, tiles.get(pos));
        });
    }

    private static boolean holds(ServerLevel level, BlockPos pos, @Nullable CompoundTag tag) {
        BlockEntity tile = level.getChunkAt(pos).getBlockEntity(pos);
        return tile == null ? tag == null : tag != null
                && tag.getString("id").equals(String.valueOf(BlockEntityType.getKey(tile.getType())));
    }

    /**
     * Whether a block would fall off if nothing was there but those. To be asked where it stands now: at the target,
     * crops lit by a lamp of the same set would seem to fail, because light only follows some ticks later.
     */
    static boolean leans(ServerLevel level, BlockPos pos, Predicate<BlockPos> those) {
        BlockState state = level.getBlockState(pos);
        if (state.hasBlockEntity() && POWERED.matcher(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()).matches()) return !those.test(pos.relative(state.getValue(BlockStateProperties.FACING)));
        try {
            return state.canSurvive(level, pos) && !state.canSurvive(new Alone(level, those), pos);
        } catch (RuntimeException ex) {
            LOG.debug("{} cannot tell what holds it at {}", state, pos, ex);
            return false;
        }
    }

    /**
     * Grass and snow on the ground outside. Out in the open they are everywhere, and nobody wants to take the ground along
     * for them, so they go like under any block that is put down there. A fire is replaced as well, but may heat something.
     */
    static boolean weed(ServerLevel level, BoundingBox box, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.canBeReplaced() || state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty() || state.getBlock() instanceof BaseFireBlock) return false;
        try {
            return !state.canSurvive(new Alone(level, box::isInside), pos);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    static void mow(ServerLevel level, BoundingBox box) {
        Map<BlockPos, BlockState> gone = new LinkedHashMap<>();
        for (int before = -1; before < gone.size(); ) { // The upper half of a tall one goes after the lower.
            before = gone.size();
            BlockPos.betweenClosedStream(box).filter(pos -> weed(level, box, pos)).map(BlockPos::immutable).toList().forEach(pos -> {
                gone.put(pos, level.getBlockState(pos));
                write(level, pos, AIR);
            });
        }
        gone.forEach((pos, state) -> quietly(pos, () -> announce(level, box, pos, state, AIR)));
    }

    /** Those that do something, as in some mods, have a block entity. They are machines like any other. */
    static boolean flower(BlockState state) {
        return (state.is(BlockTags.SMALL_FLOWERS) || state.is(BlockTags.TALL_FLOWERS) || state.getBlock() instanceof PinkPetalsBlock) && !state.hasBlockEntity();
    }

    /** Whether it makes way for what is put there. In some places flowers are as common as grass. */
    static boolean yields(BlockState state) { return state.canBeReplaced() || flower(state); }

    static boolean upper(BlockState state) { return state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF).orElse(null) == DoubleBlockHalf.UPPER; }

    /** Unlike grass, flowers must not get lost. To be asked right before they make way. The answer drops them, once nothing can go wrong any more. */
    static Runnable pick(ServerLevel level, BoundingBox box) {
        List<Runnable> drops = new ArrayList<>();
        BlockPos.betweenClosedStream(box).map(BlockPos::immutable).forEach(pos -> {
            BlockState state = level.getBlockState(pos);
            if (!flower(state) || upper(state) && box.isInside(pos.below())) return; // Some mods would count both halves.
            // Some only come off whole with shears.
            quietly(pos, () -> Block.getDrops(state, level, pos, null, null, new ItemStack(Items.SHEARS)).forEach(stack ->
                    drops.add(() -> quietly(pos, () -> Block.popResource(level, beside(level, box, pos), stack)))));
        });
        return () -> drops.forEach(Runnable::run);
    }

    /** As near as can be. In the box, the walls or the hoppers of a set would get hold of what is dropped. */
    private static BlockPos beside(ServerLevel level, BoundingBox box, BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        return Stream.of(new BlockPos(box.minX() - 1, y, z), new BlockPos(box.maxX() + 1, y, z), new BlockPos(x, y, box.minZ() - 1), new BlockPos(x, y, box.maxZ() + 1),
                pos.atY(box.maxY() + 1)).filter(at -> level.getBlockState(at).getCollisionShape(level, at).isEmpty()).min(Comparator.comparingDouble(pos::distSqr)).orElse(pos);
    }

    /** What is in the way. Grass, snow and water are not, just as when a block is put down by hand. */
    static @Nullable Component obstacle(ServerLevel level, Iterable<BlockPos> cells) {
        for (BlockPos pos : cells) {
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) return AppliedWorkshops.message("outside_world");
            BlockState state = level.getBlockState(pos);
            if (!yields(state)) return AppliedWorkshops.message("in_the_way", AppliedWorkshops.name(state), pos.toShortString());
        }
        return null;
    }

    @Nullable Component place(ServerLevel level, BlockPos min) { return place(level, min, EVERYWHERE); }

    /** Puts the set down where nothing is in the way. With a reason instead of null, nothing of it is there, and all is as before. */
    @Nullable Component place(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        Component error = obstacle(level, cells(min, where));
        if (error == null) error = unreadable(level, min, where);
        if (error != null) return error;
        Map<BlockPos, BlockState> gone = new HashMap<>();
        for (BlockPos pos : cells(min, where)) if (!level.isEmptyBlock(pos)) gone.put(pos, level.getBlockState(pos));
        try {
            if (!gone.isEmpty()) clear(level, min, where);
            build(level, min, where);
            if (stands(level, min, where)) {
                gone.forEach((pos, state) -> quietly(pos, () -> announce(level, box(min), pos, state, level.getBlockState(pos))));
                return null;
            }
            LOG.error("Another mod changed a set of {} while it was put down at {}", size, min);
        } catch (RuntimeException | LinkageError ex) {
            LOG.error("Could not put down a set of {} at {}", size, min, ex);
        }
        clear(level, min, where);
        gone.forEach((pos, state) -> write(level, pos, state));
        return AppliedWorkshops.message("not_moved");
    }

    /** Data that cannot be read back must stay where it is. Later on, a blank entity could quietly take its seat. */
    @Nullable Component unreadable(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        for (var tile : tiles(min, where).entrySet()) {
            BlockState state = states[index(min, tile.getKey())];
            if (BlockEntity.loadStatic(tile.getKey(), state, tile.getValue()) == null) {
                return AppliedWorkshops.message("unreadable", AppliedWorkshops.name(state));
            }
        }
        return null;
    }

    private void build(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        forget(level, min, where); // Of a tree that stood here once, or whatever else.
        for (BlockPos pos : cells(min, where)) {
            BlockState state = states[index(min, pos)];
            if (!state.isAir()) write(level, pos, state);
        }
        // The chunk gets everyone's data before anyone wakes up: whoever looks for a partner finds it, not a blank one.
        var tiles = tiles(min, where);
        tiles.forEach((pos, tag) -> level.getChunkAt(pos).setBlockEntityNbt(tag));
        Ties.load(level, box(min), tiles);
        for (BlockPos pos : tiles.keySet()) {
            LevelChunk chunk = level.getChunkAt(pos);
            chunk.getBlockEntity(pos);
            level.getLightEngine().checkBlock(pos); // Some only shine because of what they hold.
        }
        for (BlockPos pos : cells(min, where)) {
            BlockState state = states[index(min, pos)]; // As if it had been one of its own before, or it would start all over.
            if (Ties.listed(state)) state.onPlace(level, pos, state, false);
        }
        for (var tick : blockTicks) {
            BlockPos pos = min.offset(tick.pos());
            if (where.test(new ChunkPos(pos))) level.scheduleTick(pos, tick.type(), tick.delay(), tick.priority());
        }
        for (var tick : fluidTicks) {
            BlockPos pos = min.offset(tick.pos());
            if (where.test(new ChunkPos(pos))) level.scheduleTick(pos, tick.type(), tick.delay(), tick.priority());
        }
    }

    /** Empties the part of the box in these chunks, whatever is in there. Nothing drops. */
    void clear(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        List<BlockPos> cells = cells(min, where);
        List<BlockEntity> gone = new ArrayList<>();
        for (BlockPos pos : cells) {
            LevelChunk chunk = level.getChunkAt(pos);
            quietly(pos, () -> chunk.getBlockEntity(pos)); // After an interrupted build, some are still only data.
            BlockEntity tile = chunk.getBlockEntities().get(pos);
            if (tile != null) gone.add(tile);
        }
        Runnable parted = Ties.part(level, box(min), gone);
        // What an unloading chunk tells everyone first. Without it, wires drop as if someone had cut them.
        for (BlockEntity tile : gone) {
            if (!Ties.breaks(tile.getBlockState())) quietly(tile.getBlockPos(), tile::onChunkUnloaded);
        }
        // Blocks before their entities: if a mod asks while the block still stands, the level invents a blank entity.
        for (BlockPos pos : cells) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            write(level, pos, AIR);
            if (!state.hasBlockEntity() && Ties.breaks(state)) quietly(pos, () -> state.onRemove(level, pos, AIR, false));
        }
        for (BlockEntity tile : gone) {
            BlockPos pos = tile.getBlockPos();
            if (Ties.breaks(tile.getBlockState())) quietly(pos, () -> tile.getBlockState().onRemove(level, pos, AIR, false));
            quietly(pos, () -> level.getChunkAt(pos).removeBlockEntity(pos));
            level.getChunkAt(pos).removeBlockEntity(pos); // Stops its ticker even if the mod threw the first time.
        }
        for (Field fresh : FRESH) {
            try {
                ((List<?>) fresh.get(level)).removeAll(gone);
            } catch (IllegalAccessException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        quietly(min, parted);
        forget(level, min, where);
    }

    /** What somebody has planned to do there. */
    private void forget(ServerLevel level, BlockPos min, Predicate<ChunkPos> where) {
        for (BoundingBox part : parts(min, where)) {
            level.getBlockTicks().clearArea(part);
            level.getFluidTicks().clearArea(part);
            level.clearBlockEvents(part);
        }
    }

    /** LevelChunk.setBlockState without onRemove, onPlace and the blank new block entity. */
    static void write(ServerLevel level, BlockPos pos, BlockState state) {
        LevelChunk chunk = level.getChunkAt(pos);
        var section = chunk.getSection(chunk.getSectionIndex(pos.getY()));
        int x = SectionPos.sectionRelative(pos.getX()), y = pos.getY(), z = SectionPos.sectionRelative(pos.getZ());
        boolean empty = section.hasOnlyAir();
        section.setBlockState(x, SectionPos.sectionRelative(y), z, state);
        for (var heights : chunk.getHeightmaps()) heights.getValue().update(x, y, z, state);
        var light = level.getLightEngine();
        if (empty != section.hasOnlyAir()) light.updateSectionStatus(pos, !empty);
        chunk.getSkyLightSources().update(chunk, x, y, z);
        light.checkBlock(pos);
        chunk.setUnsaved(true);
    }

    void announce(ServerLevel level, BlockPos min, boolean placed) { announce(level, min, placed, EVERYWHERE); }

    /** Tells the world outside, once the move is final. The set itself gets no updates and stays exactly as captured. */
    void announce(ServerLevel level, BlockPos min, boolean placed, Predicate<ChunkPos> where) {
        BoundingBox box = box(min);
        var tiles = tiles(min, where);
        if (placed) for (BlockPos pos : tiles.keySet()) quietly(pos, () -> Ties.join(level, box, pos, tiles));
        for (BlockPos pos : cells(min, where)) {
            BlockState state = states[index(min, pos)];
            // The move is done, so no neighbour's bug may look like a failure any more.
            if (!state.isAir()) quietly(pos, () -> announce(level, box, pos, placed ? AIR : state, placed ? state : AIR));
        }
    }

    private static void announce(ServerLevel level, BoundingBox box, BlockPos pos, BlockState before, BlockState after) {
        level.onBlockStateChange(pos, before, after);
        level.sendBlockUpdated(pos, before, after, Block.UPDATE_ALL);
        // For every block, not just the outer ones: multiblocks that share or lost parts listen to this event alone.
        ForgeEventFactory.onNeighborNotify(level, pos, after, EnumSet.allOf(Direction.class), false);
        for (Direction side : Direction.values()) {
            BlockPos out = pos.relative(side);
            if (box.isInside(out) || !level.isLoaded(out)) continue;
            level.neighborChanged(out, before.getBlock(), pos);
            level.neighborShapeChanged(side.getOpposite(), after, out, pos, Block.UPDATE_CLIENTS, Block.UPDATE_LIMIT);
            // Repeaters and the like also power whatever is behind the block they point at.
            if (before.isSignalSource() || after.isSignalSource()) {
                level.updateNeighborsAtExceptFromFacing(out, before.getBlock(), side.getOpposite());
            }
        }
        before.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        after.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        if (before.hasBlockEntity() || after.hasBlockEntity() || before.hasAnalogOutputSignal() || after.hasAnalogOutputSignal()) {
            level.updateNeighbourForOutputSignal(pos, after.getBlock());
        }
    }

    private static void quietly(BlockPos pos, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | LinkageError ex) {
            LOG.warn("A mod complained about a set moving at {}", pos, ex);
        }
    }

    /** What a single block takes along to this place. */
    CompoundTag tile(BlockPos pos) { return tiles(pos, EVERYWHERE).getOrDefault(pos, new CompoundTag()); }

    /** Ready to load at the new place. Always copies, because loading may eat the tag. */
    private Map<BlockPos, CompoundTag> tiles(BlockPos min, Predicate<ChunkPos> where) {
        Map<BlockPos, CompoundTag> found = new LinkedHashMap<>();
        tiles.forEach((at, saved) -> {
            BlockPos pos = min.offset(at);
            if (!where.test(new ChunkPos(pos))) return;
            CompoundTag tag = saved.copy();
            tag.putInt("x", pos.getX());
            tag.putInt("y", pos.getY());
            tag.putInt("z", pos.getZ());
            shift(tag, min);
            found.put(pos, tag);
        });
        return found;
    }

    /**
     * Mekanism machines larger than one block fill the rest with stand-ins, and those know their machine by its place in
     * the world. Left alone, breaking one would later remove whatever is at the old place by then. Items on their way
     * through a transporter remember where they came from, and go back there if nobody takes them. A pump goes back to
     * where it has found something before, however far that is, and a plenisher goes on where it has left off. And each of
     * Powah's rods charges one orb that it has picked.
     */
    private static void shift(CompoundTag tag, BlockPos by) {
        if (!shifts(tag.getString("id"))) return;
        shift(tag, by, "main", "OrbPos");
        for (String key : List.of("recurringNodes", "activeNodes", "usedNodes")) {
            tag.getList(key, Tag.TAG_COMPOUND).replaceAll(node -> NbtUtils.writeBlockPos(NbtUtils.readBlockPos((CompoundTag) node).offset(by)));
        }
        for (Tag item : tag.getList("Items", Tag.TAG_COMPOUND)) shift((CompoundTag) item, by, "originalLocation", "homeLocation");
    }
    private static void shift(CompoundTag tag, BlockPos by, String... places) {
        for (String key : places) if (tag.contains(key, Tag.TAG_COMPOUND)) tag.put(key, NbtUtils.writeBlockPos(NbtUtils.readBlockPos(tag.getCompound(key)).offset(by)));
    }

    /** Whose places in the world are counted from the corner of the box as long as the set is not in one. */
    static boolean shifts(String id) { return SHIFTED.matcher(id).matches(); }

    BoundingBox box(BlockPos min) { return BoundingBox.fromCorners(min, min.offset(size).offset(-1, -1, -1)); }

    /** The box cut along chunk borders, without the chunks nobody asked for. */
    private List<BoundingBox> parts(BlockPos min, Predicate<ChunkPos> where) {
        BlockPos max = min.offset(size).offset(-1, -1, -1);
        return ChunkPos.rangeClosed(new ChunkPos(min), new ChunkPos(max)).filter(where).map(chunk -> new BoundingBox(
                Math.max(min.getX(), chunk.getMinBlockX()), min.getY(), Math.max(min.getZ(), chunk.getMinBlockZ()),
                Math.min(max.getX(), chunk.getMaxBlockX()), max.getY(), Math.min(max.getZ(), chunk.getMaxBlockZ()))).toList();
    }

    private List<BlockPos> cells(BlockPos min, Predicate<ChunkPos> where) {
        return parts(min, where).stream().flatMap(BlockPos::betweenClosedStream).map(BlockPos::immutable).toList();
    }

    private int index(BlockPos min, BlockPos pos) {
        return pos.getX() - min.getX() + size.getX() * (pos.getY() - min.getY() + size.getY() * (pos.getZ() - min.getZ()));
    }

    /** Mekanism keeps the contents of a structure in its own world data and brings that up to date only once per tick. */
    private static final class Mek {
        private static final @Nullable Field DIVIDED = divided();

        private static @Nullable Field divided() {
            try {
                Field field = DynamicBufferedNetwork.class.getDeclaredField("lastSaveShareWriteTime");
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                LOG.error("Cannot make Mekanism's pipes count again. Moving them could lose or double what passed through in that tick", ex);
                return null;
            }
        }

        /** Pipes divide up what they hold only once a tick, however often they are saved. They have to do it again now. */
        static void divide(Stream<BlockEntity> tiles) {
            if (DIVIDED == null) return;
            tiles.forEach(tile -> {
                if (!(tile instanceof TileEntityTransmitter pipe && pipe.getTransmitter().getTransmitterNetwork() instanceof DynamicBufferedNetwork<?, ?, ?, ?> network)) return;
                try {
                    DIVIDED.setLong(network, -1);
                } catch (IllegalAccessException ex) {
                    throw new IllegalStateException(ex);
                }
            });
        }

        static void save(@Nullable BlockEntity tile) {
            if (tile instanceof TileEntityMultiblock<?> part) save(part);
        }

        private static <T extends MultiblockData> void save(TileEntityMultiblock<T> part) {
            part.getManager().handleDirtyMultiblock(part.getMultiblock());
        }
    }

    /** The world with nothing in it but some blocks. */
    private record Alone(ServerLevel level, Predicate<BlockPos> those) implements LevelReader {
        @Override public BlockState getBlockState(BlockPos pos) { return those.test(pos) ? level.getBlockState(pos) : AIR; }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return those.test(pos) ? level.getBlockEntity(pos) : null; }
        @Override public @Nullable ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) { return level.getChunk(x, z, status, load); }
        @Override public @Nullable BlockGetter getChunkForCollisions(int x, int z) { return level.getChunkForCollisions(x, z); }
        @Override public List<VoxelShape> getEntityCollisions(@Nullable Entity entity, AABB area) { return level.getEntityCollisions(entity, area); }
        @Override public boolean hasChunk(int x, int z) { return level.hasChunk(x, z); }
        @Override public int getHeight(Heightmap.Types type, int x, int z) { return level.getHeight(type, x, z); }
        @Override public int getSkyDarken() { return level.getSkyDarken(); }
        @Override public BiomeManager getBiomeManager() { return level.getBiomeManager(); }
        @Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) { return level.getUncachedNoiseBiome(x, y, z); }
        @Override public boolean isClientSide() { return false; }
        @Override public int getSeaLevel() { return level.getSeaLevel(); }
        @Override public DimensionType dimensionType() { return level.dimensionType(); }
        @Override public RegistryAccess registryAccess() { return level.registryAccess(); }
        @Override public FeatureFlagSet enabledFeatures() { return level.enabledFeatures(); }
        @Override public float getShade(Direction side, boolean shade) { return level.getShade(side, shade); }
        @Override public LevelLightEngine getLightEngine() { return level.getLightEngine(); }
        @Override public WorldBorder getWorldBorder() { return level.getWorldBorder(); }
    }
}
