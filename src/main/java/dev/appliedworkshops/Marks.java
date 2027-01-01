package dev.appliedworkshops;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

/**
 * What the player has said about the sides of the blocks in an installation: goods of a kind go in here, come out here, or both. None of them pass
 * where he has said nothing. Power goes in anywhere, unless he has shut that side. And where goods go in he may have written which ones.
 */
final class Marks {
    /** Next to 1 for in, 2 for out and 3 for both. With 0 nothing is said. Only for power there is any need of it. */
    static final int NEVER = 4;
    /** Added to that in a click if all blocks of the same kind are to follow. */
    static final int ALIKE = 64;
    /** So many goods can be written on one side. */
    static final int MOST = 9;
    /** By {@link #side}, three bits for each kind of {@link Workshop#faceMask}. */
    private final Map<Integer, Integer> sides = new TreeMap<>();
    /** The ways that some side is named for, in the bits of {@link Workshop#faces}. */
    private int named;
    /** What is written on a side goes in there and nowhere else, and nothing else of its type goes in there. */
    private final Map<Integer, List<AEKey>> only = new TreeMap<>();

    /** One number for a side of a block, by its place in the installation. */
    static int side(BlockPos spot, Direction side) { return Area.place(spot) << 3 | side.ordinal(); }

    boolean isEmpty() { return sides.isEmpty(); }
    boolean names(int ways) { return (named & ways) != 0; }
    void forEach(BiConsumer<Integer, Integer> action) { sides.forEach(action); }

    void set(int side, int kind, int mark) {
        put(side, sides.getOrDefault(side, 0) & ~(7 << kind * 3) | mark << kind * 3);
        count();
        if ((mark & 1) == 0) erase(side, key -> kind(key) == kind);
    }
    void reset(int kind) { for (int side : List.copyOf(sides.keySet())) set(side, kind, 0); }

    private void put(int side, int marks) {
        marks &= ~(NEVER | NEVER << 3 | NEVER << 6);
        if (marks == 0) sides.remove(side);
        else sides.put(side, marks);
    }
    private void count() {
        named = 0;
        for (int marks : sides.values()) named |= ways(marks);
    }
    private static int ways(int marks) {
        int ways = 0;
        for (int kind = 0; kind < 4; kind++) ways |= (marks >> kind * 3 & 3) << kind * 2;
        return ways;
    }

    /** What may pass there if there is a port for it, in the bits of {@link Workshop#faces}. */
    int allows(int side) {
        int marks = sides.getOrDefault(side, 0);
        return marks >> 9 == NEVER ? ways(marks) : ways(marks) | 64;
    }

    List<AEKey> only(int side) { return only.getOrDefault(side, List.of()); }
    /** Whatever is written on a side goes in there, so that side is for goods of its kind to go in from now on. */
    void write(int side, AEKey key) {
        set(side, kind(key), sides.getOrDefault(side, 0) >> kind(key) * 3 & 3 | 1);
        only.merge(side, List.of(key), (all, one) -> Stream.concat(all.stream(), one.stream()).toList());
    }
    /** False if there was nothing like that. */
    boolean erase(int side, Predicate<AEKey> which) {
        var mine = only(side);
        var left = mine.stream().filter(which.negate()).toList();
        if (left.isEmpty()) only.remove(side);
        else only.put(side, left);
        return left.size() < mine.size();
    }
    static int kind(AEKey key) { return Integer.numberOfTrailingZeros(Routing.inputBit(key.getType())) / 2; }

    /** Whether only what is written there goes in by this side, of all goods of this type. */
    boolean picks(int side, AEKeyType type) { return only(side).stream().anyMatch(key -> key.getType() == type); }
    /** Whether this is written on any side. With a fuzzy card in the bus that brings it the same item will do, see {@link Workshop#brings}. */
    boolean writes(AEKey key, boolean fuzzy) { return like(key, fuzzy) != null; }
    /** What it has to be on a side to go in there, or null if it is written on none. */
    private @Nullable Predicate<AEKey> like(AEKey key, boolean fuzzy) {
        if (only.values().stream().anyMatch(keys -> keys.contains(key))) return key::equals;
        Predicate<AEKey> same = other -> other.fuzzyEquals(key, FuzzyMode.IGNORE_ALL);
        return fuzzy && key instanceof AEItemKey && only.values().stream().flatMap(List::stream).anyMatch(same) ? same : null;
    }
    /** Whether this may go in by a side where goods of its kind go in, as far as it is up to what is written there and on all others. */
    boolean takes(int side, AEKey key, boolean fuzzy) {
        if (only.isEmpty()) return true;
        var like = like(key, fuzzy);
        return like == null ? !picks(side, key.getType()) : only(side).stream().anyMatch(like);
    }

    ListTag save(Provider lookup) {
        var saved = new ListTag();
        only.forEach((side, keys) -> keys.forEach(key -> {
            var entry = new CompoundTag();
            entry.putInt("Side", side);
            entry.put("Key", key.toTagGeneric(lookup));
            saved.add(entry);
        }));
        return saved;
    }
    /** After the sides, and only for those that something of its kind goes in by. Items that no longer exist stay written there as well, or that side would take just anything. */
    void load(ListTag saved, Provider lookup) { load(saved, side -> side, lookup); }
    private void load(ListTag saved, IntUnaryOperator turn, Provider lookup) {
        for (var raw : saved) {
            var entry = (CompoundTag) raw;
            int side = turn.applyAsInt(entry.getInt("Side"));
            var type = entry.getCompound("Key").getString(AEKey.TYPE_FIELD);
            int kind = type.equals(AEKeyType.items().getId().toString()) ? 0 : type.equals(AEKeyType.fluids().getId().toString()) ? 1 : 2, mark = sides.getOrDefault(side, 0) >> kind * 3;
            if ((mark & 1) == 0) continue;
            // Of anything else that is gone AE2 makes an item. So nothing of its type goes in there any more.
            if (!(AEKey.fromTagGeneric(lookup, entry.getCompound("Key")) instanceof AEKey key) || kind(key) != kind) set(side, kind, mark & 2);
            else if (only(side).size() < MOST && !only(side).contains(key)) write(side, key);
        }
    }

    int[] save() { return sides.entrySet().stream().mapToInt(entry -> entry.getKey() << 12 | entry.getValue()).toArray(); }
    /** Those of an installation that stands in the world again. Its main block comes first, and after each side the name of the block. That tells later whether it is still there. */
    record Left(int[] sides, ListTag only) {}
    Left save(BlockPos main, ServerLevel level, BlockPos corner) {
        return new Left(IntStream.concat(IntStream.of(Area.place(main)), Arrays.stream(save()).flatMap(entry -> IntStream.of(entry, name(level, corner.offset(Area.spot(entry >> 15)))))).toArray(),
                save(level.registryAccess()));
    }
    /** It is back, with its main block there now, and maybe in another box. What was said about blocks that are gone meanwhile, or others now, would only be in the way. */
    void recall(Left left, BlockPos main, ServerLevel level, BoundingBox box) {
        int[] saved = left.sides;
        var here = new HashMap<Integer, Integer>();
        for (int i = 1; i + 1 < saved.length; i += 2) {
            BlockPos pos = there(saved, i, main);
            int side = saved[i] >> 12 & 7;
            if (side > 5 || !box.isInside(pos) || name(level, pos) != saved[i + 1]) continue;
            int now = side(pos.subtract(AreaRules.min(box)), Direction.values()[side]);
            here.put(saved[i] >> 12, now);
            put(now, saved[i] & 4095);
        }
        count();
        load(left.only, side -> here.getOrDefault(side, -1), level.registryAccess());
    }
    /** The same without the blocks in this box. */
    static Left outside(Left left, BlockPos main, BoundingBox box) {
        int[] saved = left.sides;
        return new Left(IntStream.range(0, saved.length).filter(i -> i == 0 || !box.isInside(there(saved, (i - 1) / 2 * 2 + 1, main))).map(i -> saved[i]).toArray(), left.only);
    }
    private static BlockPos there(int[] saved, int entry, BlockPos main) { return main.offset(Area.spot(saved[entry] >> 15)).subtract(Area.spot(saved[0])); }
    private static int name(ServerLevel level, BlockPos pos) { return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString().hashCode(); }
    /** What was said about another one is for this one now. Turn finds out which side here is meant, negative for none. Of what was said before, only this stays. */
    void copy(Marks from, IntUnaryOperator turn, IntPredicate stays) {
        copy(from.sides, sides, turn, stays);
        copy(from.only, only, turn, stays);
        count();
    }
    private static <T> void copy(Map<Integer, T> from, Map<Integer, T> to, IntUnaryOperator turn, IntPredicate stays) {
        to.keySet().removeIf(side -> !stays.test(side));
        from.forEach((there, said) -> {
            int side = turn.applyAsInt(there);
            if (side >= 0) to.put(side, said);
        });
    }
    void load(int[] saved) {
        for (int entry : saved) if ((entry >> 12 & 7) < 6) put(entry >> 12, entry & 4095);
        count();
    }
}
