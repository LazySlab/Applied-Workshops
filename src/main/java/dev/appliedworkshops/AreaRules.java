package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.networking.IInWorldGridNodeHost;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.ChorusPlantBlock;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.jetbrains.annotations.Nullable;

/** Everything that decides whether a box may be stored. Changes nothing and tells no other mod. */
final class AreaRules {
    /** Vanilla loads the entities of a chunk some moments after its blocks, and offers no way to wait for them. */
    static final Field ENTITIES = ObfuscationReflectionHelper.findField(ServerLevel.class, "f_143244_");
    /**
     * Tanks, pipes and the like tick and have inventories just as machines do, but nothing in the code sets them apart.
     * Mods do name them alike. Etching tanks and light boxes are machines all the same, and so are pots with a hopper below.
     */
    static final Pattern CARRIES = words("cable|chute|conduit|connector|conveyor|duct|node|pipe|router|transporter|tube"),
            STORES = words("(?<!ing_|light_)(barrel|bin|box|tank)|battery|capacitor|cell|chest|crate|cube|\\w*drawer|vault|\\w*storage|\\w*hopper$"),
            /** Not chests: an altar beside them works on what we bring, or they do something with it themselves. */
            SHOWS = words("bowl|dispenser|display_(case|shelf|stand|table)|dropper|pedestal"),
            /** Of networks and structures. Such a hatch or controller may well be where a machine is fed. */
            PARTS = words("controller|drive|feeder|grid|hatch|interface|logistical|qio|relay");
    /** Remembered, because an installation asks about its blocks and their neighbours every few seconds. */
    private static final Function<Block, Boolean> CARRIERS = Util.memoize(named(CARRIES)), CONTAINERS = Util.memoize(named(STORES)), STANDS = Util.memoize(named(SHOWS));
    /** On an ME network nearly everything is infrastructure, so there the few machines are named instead. */
    private static final Pattern NETWORK_MACHINE = Pattern.compile("(inscriber|assembler|charger|cutter|fixer|caner|reaction_chamber)$");

    private AreaRules() {}

    /** With Masterful Machinery, the names are up to the pack. A tank there is where a machine takes something in. */
    private static Function<Block, Boolean> named(Pattern kind) {
        return block -> {
            String name = name(block.defaultBlockState());
            return !name.startsWith(Ties.MASTERFUL) && kind.matcher(name).find();
        };
    }

    private static Pattern words(String any) { return Pattern.compile("(^|[_:])(" + any + ")(e?s)?([_:]|$)"); }

    /** Pipes and belts, which push what they carry into whatever takes it. */
    static boolean carries(BlockState state) { return CARRIERS.apply(state.getBlock()); }

    /** Chests, tanks and hoppers, which take anything and work on nothing. */
    static boolean stores(BlockState state) { return CONTAINERS.apply(state.getBlock()); }

    /** Those that pass on what they have, and take in what falls on them. */
    static boolean hopper(BlockState state) { return name(state).endsWith("hopper"); }

    /** All the others. What falls on these just lies there. */
    static boolean closed(BlockState state) { return stores(state) && !hopper(state); }

    /** Stands and pedestals, where something may have been put to stay, and dispensers with what they were loaded with. */
    static boolean shows(BlockState state) { return STANDS.apply(state.getBlock()); }

    /** Including the mod: a drawer is just called oak_1, but comes from functionalstorage. */
    private static String name(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(); }

    /** Bays it takes as one set, the machines that could be stored one by one, and the blocks that forbid storing it as a set. */
    record Verdict(int bays, List<BlockPos> machines, List<BlockPos> bad, @Nullable Component reason) {
        /** What it says about a part of the box, as long as nobody can look there again. */
        Verdict within(BoundingBox part) {
            var some = machines.stream().filter(part::isInside).toList();
            var wrong = bad.stream().filter(part::isInside).toList();
            return new Verdict(Math.max(Mth.positiveCeilDiv(volume(part), 27), some.size()), some, wrong, wrong.isEmpty() ? null : reason);
        }
    }

    /** Any level of the server will do: the selection says which one it is in, and nobody has to be there. */
    static Verdict check(ServerLevel any, Selection selection, ServerPlayer player) {
        BoundingBox box = selection.box();
        ServerLevel level = any.getServer().getLevel(selection.dimension());
        int bays = Math.max(1, Mth.positiveCeilDiv(volume(box), 27));
        Component absent = nowhere(level, box);
        if (absent == null) absent = load(level, box);
        if (absent != null) return refused(bays, absent);

        BlockPos min = min(box);
        var tiles = Blueprint.look(level, min, Selection.size(box)).tiles;
        var structures = Structures.touching(level, box);
        Function<BoundingBox, Component> missing = Util.memoize(whole -> Structures.missing(level, box, whole)); // Asked by every block of it.
        var machines = new ArrayList<BlockPos>();
        var beds = new ArrayList<BlockPos>(); // Machines as well, but what grows on them can only come along in a set.
        Map<BlockPos, Component> bad = new LinkedHashMap<>();
        BlockPos.betweenClosedStream(box).map(BlockPos::immutable).forEach(pos -> {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) return;
            Selection whole = structures.get(pos);
            Component reason = MachinePolicy.unbreakable(level, pos, state) ? message("unbreakable", AppliedWorkshops.name(state))
                    : whole != null && !holds(box, whole.box()) ? incomplete(state, missing.apply(whole.box()))
                    : reason(level, box, pos, state, tiles.get(pos.subtract(min)), missing, player);
            if (reason != null) bad.put(pos, reason);
            if (player.mayBuild() && level.mayInteract(player, pos) && works(level, pos, state, player)) (planted(level, pos) == null ? machines : beds).add(pos);
        });
        // A set takes its share of the room, but no less than its machines would on their own.
        bays = Math.max(bays, machines.size() + beds.size() + structures.size());
        // One lone machine among things that only move as a set belongs with them. Offered by itself it would look like a wrong count.
        if (machines.size() == 1 && beds.size() + structures.size() > 0) machines.clear();
        Component reason = bad.isEmpty() ? occupied(level, box, true) : bad.values().iterator().next();
        return new Verdict(bays, List.copyOf(machines), List.copyOf(bad.keySet()), player.mayBuild() ? reason : message("area_protected"));
    }

    /** What is wrong with a place, whatever stands there. Loads nothing. */
    static @Nullable Component nowhere(@Nullable ServerLevel level, BoundingBox box) {
        if (Math.max(box.getXSpan(), Math.max(box.getYSpan(), box.getZSpan())) > Area.MAX_EDGE) return message("area_large", Area.MAX_EDGE);
        if (level == null) return message("no_level");
        if (level.dimension() == Machine.ROOMS) return message("in_rooms");
        return level.getWorldBorder().isWithinBounds(min(box)) && level.getWorldBorder().isWithinBounds(max(box)) ? null : message("outside_world");
    }

    static boolean holds(BoundingBox box, BoundingBox whole) { return box.isInside(min(whole)) && box.isInside(max(whole)); }

    /** Says what to click next. Where all parts look alike, their name would be of no help. */
    private static Component incomplete(BlockState state, @Nullable Component missing) {
        Component name = AppliedWorkshops.name(state);
        return message("incomplete", name, missing == null || missing.equals(name) ? message("rest") : missing);
    }

    private static Verdict refused(int bays, Component reason) { return new Verdict(bays, List.of(), List.of(), reason); }

    /** What keeps this block from moving along with everything else in the box. */
    private static @Nullable Component reason(ServerLevel level, BoundingBox box, BlockPos pos, BlockState state, @Nullable CompoundTag data,
                                              Function<BoundingBox, Component> missing, ServerPlayer player) {
        Component name = AppliedWorkshops.name(state);
        if (!level.mayInteract(player, pos)) return message("area_protected");
        if (MachinePolicy.surrounds(player, state)) return message("around_core");
        if (MachinePolicy.fixed(state, true)) return message("stays_outside", name);
        if (Blueprint.weed(level, box, pos)) return null;
        if (spills(level, box, pos, state)) return message("area_fluid", state.getFluidState().getFluidType().getDescription());
        BoundingBox thing = Structures.bound(level, pos);
        if (thing != null && !holds(box, thing)) return incomplete(state, missing.apply(thing));
        if (Blueprint.leans(level, pos, box::isInside) || falls(level, box, pos, state)) return message("leans", name);
        BlockEntity tile = level.getBlockEntity(pos);
        if (tile == null) return null;
        BlockPos more = planted(level, pos);
        if (more == null || box.isInside(more)) more = Structures.beyond(level, box, pos);
        if (more != null) return incomplete(state, AppliedWorkshops.name(level.getBlockState(more)));
        if (data == null) return message("unreadable", name);
        if (tile instanceof BeehiveBlockEntity hive && !simulated(hive)) return message("bees_lost", name);
        if (Ties.parted(data)) return message("drawers_left", name);
        if (Ties.promised(data)) return message("order_running", name);
        if (!relative(state, data) && points(data, box)) return message("remembers", name);
        return MachinePolicy.guarded(level, pos, state, tile, data, player);
    }

    /**
     * Whether water or lava would run out of the box. In a room there is nothing around it, so what holds them has to come along. Those
     * further inside have the same blocks around them as before, and behave the same. Nothing runs upwards.
     */
    private static boolean spills(ServerLevel level, BoundingBox box, BlockPos pos, BlockState state) {
        return !state.getFluidState().isEmpty() && Arrays.stream(Direction.values()).anyMatch(side -> side != Direction.UP
                && !box.isInside(pos.relative(side)) && !Block.isFaceFull(state.getCollisionShape(level, pos), side));
    }

    /** The plant that would fall off if this block was taken away, such as the crop on a hydroponic bed. Signs, torches and levers may. */
    static @Nullable BlockPos planted(ServerLevel level, BlockPos pos) {
        for (Direction side : Direction.values()) {
            BlockPos at = pos.relative(side);
            Block block = level.getBlockState(at).getBlock();
            if ((block instanceof BushBlock || block instanceof BonemealableBlock || block instanceof SugarCaneBlock || block instanceof CactusBlock
                    || block instanceof ChorusPlantBlock || block instanceof ChorusFlowerBlock) && Blueprint.leans(level, at, there -> !there.equals(pos))) return at;
        }
        return null;
    }

    /** Real bees leave the hive, and then the room. Productive Bees can keep them in; it is not needed to run this mod. */
    static boolean simulated(BeehiveBlockEntity hive) {
        try {
            return (boolean) hive.getClass().getMethod("isSim").invoke(hive);
        } catch (ReflectiveOperationException vanilla) {
            return false;
        }
    }

    /** Below a room there is only the void, so sand that rests on the ground outside would be gone for good. */
    private static boolean falls(ServerLevel level, BoundingBox box, BlockPos pos, BlockState state) {
        return state.getBlock() instanceof Fallable && (pos.getY() == box.minY() || FallingBlock.isFree(level.getBlockState(pos.below())));
    }

    /**
     * Hives look up the places their bees remember again and again, or never. The others count from a corner of the
     * structure, or know no places at all, though the amount in a pipe can look like one.
     */
    private static boolean relative(BlockState state, CompoundTag data) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return Set.of("productivebees", "immersiveengineering").contains(id.getNamespace()) || Blueprint.shifts(id.toString()) || Ties.covers(state, data);
    }

    /** Whether saved data names a place in this box. Once moved, the block would keep looking for it back here. */
    static boolean points(@Nullable Tag data, BoundingBox box) {
        if (data instanceof IntArrayTag ints) return ints.size() == 3 && inside(box, ints.get(0), ints.get(1), ints.get(2));
        if (data instanceof LongTag packed) return packed.getAsLong() != 0 && box.isInside(BlockPos.of(packed.getAsLong()));
        if (data instanceof LongArrayTag packed) return Arrays.stream(packed.getAsLongArray()).anyMatch(at -> at != 0 && box.isInside(BlockPos.of(at)));
        if (data instanceof ListTag list) return list.size() == 3 && inside(box, list.get(0), list.get(1), list.get(2)) || list.stream().anyMatch(entry -> points(entry, box));
        return data instanceof CompoundTag map && map.getAllKeys().stream().anyMatch(key -> points(map.get(key), box)
                || inside(box, map.get(key), map.get(axis(key, 1)), map.get(axis(key, 2))));
    }

    /** From the name of an x to that of its y or z: x, PosX and xCoord are all in use. */
    private static String axis(String key, int step) {
        int at = key.isEmpty() || "xX".indexOf(key.charAt(0)) >= 0 ? 0 : key.length() - 1;
        if (key.isEmpty() || "xX".indexOf(key.charAt(at)) < 0) return "";
        return key.substring(0, at) + (char) (key.charAt(at) + step) + key.substring(at + 1);
    }

    private static boolean inside(BoundingBox box, @Nullable Tag x, @Nullable Tag y, @Nullable Tag z) {
        return x instanceof NumericTag a && y instanceof NumericTag b && z instanceof NumericTag c
                && box.isInside(new BlockPos(a.getAsInt(), b.getAsInt(), c.getAsInt()));
    }

    /** Whether single storing would take it, and it is fed or emptied while it works: what a workshop calls a machine. */
    private static boolean works(ServerLevel level, BlockPos pos, BlockState state, ServerPlayer player) {
        BlockEntity tile = level.getBlockEntity(pos);
        if (tile == null) return false;
        boolean active = tile instanceof IInWorldGridNodeHost ? NETWORK_MACHINE.matcher(name(state)).find()
                : state.getTicker(level, tile.getType()) != null && !carries(state) && !stores(state) && !PARTS.matcher(name(state)).find();
        return active && Arrays.stream(Direction.values()).anyMatch(side -> Caps.at(level, ForgeCapabilities.ITEM_HANDLER, pos, side) != null
                || Caps.at(level, ForgeCapabilities.FLUID_HANDLER, pos, side) != null
                || Caps.at(level, ForgeCapabilities.ENERGY, pos, side) != null)
                && MachinePolicy.check(level, pos, state, tile, player) == null;
    }

    /** Whoever lives or hangs in there would be left behind or buried. Dropped items are not worth a refusal. */
    static @Nullable Component occupied(ServerLevel level, BoundingBox box, boolean leaving) {
        List<Entity> found = level.getEntities((Entity) null, AABB.of(box).deflate(0.01),
                entity -> !(entity instanceof ItemEntity || entity instanceof ExperienceOrb || TimeBoost.is(entity) || entity.isSpectator() || leaving && entity instanceof Player));
        return found.isEmpty() ? null : message("occupied", found.get(0).getDisplayName());
    }

    /**
     * Brings in the chunks of a box and those next to it, for as long as this tick lasts. The player has been there, but
     * may well manage his core from another dimension. Other work of the server can happen while this waits.
     */
    static @Nullable Component load(ServerLevel level, BoundingBox box) {
        BoundingBox near = box.inflatedBy(1);
        var chunks = ChunkPos.rangeClosed(new ChunkPos(min(near)), new ChunkPos(max(near))).toList();
        for (ChunkPos chunk : chunks) level.getChunk(chunk.x, chunk.z);
        if (chunks.stream().allMatch(chunk -> level.areEntitiesLoaded(chunk.toLong()))) return null;
        try {
            var entities = (PersistentEntitySectionManager<?>) ENTITIES.get(level);
            long deadline = Util.getMillis() + 2000;
            level.getServer().managedBlock(() -> {
                level.getChunkSource().pollTask();
                entities.tick();
                return chunks.stream().allMatch(chunk -> level.areEntitiesLoaded(chunk.toLong())) || Util.getMillis() > deadline;
            });
        } catch (IllegalAccessException impossible) {
            LogUtils.getLogger().error("Cannot wait for the entities at {}", box, impossible);
        }
        return chunks.stream().allMatch(chunk -> level.areEntitiesLoaded(chunk.toLong())) ? null : message("still_loading");
    }

    static BlockPos min(BoundingBox box) { return new BlockPos(box.minX(), box.minY(), box.minZ()); }
    static BlockPos max(BoundingBox box) { return new BlockPos(box.maxX(), box.maxY(), box.maxZ()); }
    static int volume(BoundingBox box) { return box.getXSpan() * box.getYSpan() * box.getZSpan(); }
}
