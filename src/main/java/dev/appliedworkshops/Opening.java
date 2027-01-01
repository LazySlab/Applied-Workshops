package dev.appliedworkshops;
import appeng.api.behaviors.ExternalStorageStrategy;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.parts.automation.StackWorldBehaviors;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.api.RelativeSide;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.component.config.ConfigInfo;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.component.config.slot.ISlotInfo;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

/** One side of a block that goods and power pass through: six for a single machine, any number for an installation. */
final class Opening {
    /** Blocks that hand out upgrades, or more than there is, or take in what they never give back. */
    static final TagKey<Block> CLOSED = TagKey.create(Registries.BLOCK, AppliedWorkshops.id("no_transfer"));
    /** Machines that throw out what they make, and have nothing there that anybody could take it from. */
    private static final TagKey<Block> THROWS = TagKey.create(Registries.BLOCK, AppliedWorkshops.id("throws_out"));
    private static final Runnable NO_CHANGE_LISTENER = () -> {};
    private static final boolean MEKANISM = ModList.get().isLoaded("mekanism");
    /**
     * Next to the bits of {@link Workshop#faces}: a slot for tablets that charge the machine, and one for its second ingredient,
     * which fits in nowhere else.
     */
    static final int CHARGES = 128, EXTRA = 256;

    final ServerLevel level;
    final BlockPos pos;
    final Direction side;
    /** Relative side, ruled by the workshop's settings. An installation has none: -1, and there it is up to its {@link Marks}. */
    final int face;
    /** Sides where something put in here shows up as well: valves of one tank, halves of a chest. See {@link FedSlots#watch}. */
    final Map<AEKey, List<Opening>> shared = new HashMap<>();
    /** What was there to see once we had put it in. Everything else may be {@link Unseen}. */
    final Set<AEKey> shown = new HashSet<>();
    /** What each side of a single machine has a port for. All six of them share it. */
    final int[] open;
    /** A chest or tank inside an installation, or a pedestal. */
    boolean stores, shows;
    /** The hatch of a structure that has not come together yet. By itself it takes anything, and nobody can tell what belongs in there. */
    boolean loose;
    /** Whose it is. Pipes belong to nobody. */
    @Nullable Part part;
    /** What an installation has a port for here, and what of that may pass. */
    int offers, passes;
    /** Which side of the installation this is, see {@link Marks#side}. */
    int spot;
    /** Whether this side of a single machine has to do with power at all. Most have not, and to ask all of them in every tick would cost more than all else. */
    private boolean wired = true;
    private Map<AEKeyType, ExternalStorageStrategy> strategies;

    private Opening(ServerLevel level, BlockPos pos, Direction side, int face, int[] open) {
        this.level = level;
        this.pos = pos;
        this.side = side;
        this.face = face;
        this.open = open;
    }

    /** What may pass, in the bits of {@link Workshop#faces}. */
    int bits(Workshop w) { return face < 0 ? loose ? passes & ~21 : passes : w.faces[face] | Workshop.spare(w.faces, open, face); }

    /** Whether power may go in here, if there is any use for it right now. */
    boolean powers(Workshop w) { return (bits(w) & 64) != 0 && wired; }

    /** Whether a second ingredient has a slot of its own here. */
    boolean extra() { return face >= 0 && (open[face] & EXTRA) != 0; }

    /** Whether any of it would come out here. */
    boolean gives(Workshop w, AEKey key) {
        return (bits(w) & 2 * Routing.inputBit(key.getType())) != 0 && (Object) storage(key.getType()) instanceof MEStorage from && from.extract(key, 1, Actionable.SIMULATE, IActionSource.empty()) > 0;
    }

    /** Whether it can hold what we put in. The sides of a single machine always might: nobody looked at them before. */
    boolean offers(AEKeyType type) { return face >= 0 || (offers & Routing.inputBit(type)) != 0; }

    /** A rule may name a side of a single machine. If that is closed, any other will do. An installation has none to name. */
    boolean serves(Machine machine, AEKey key, int named) {
        int in = Routing.inputBit(key.getType());
        if (face < 0) return !loose && (passes & in) != 0;
        if (named < 0) return face == machine.entrance(level, key);
        if (face == named) return true;
        // Whoever names one of the special slots means just that.
        int there = open[named] & (in == 1 ? 1 | CHARGES | EXTRA : in);
        return there == 0 && (open[face] & in) != 0 || in == 1 && there <= 1 && (open[face] & EXTRA) != 0;
    }

    /** What there is a port for on this side of a single machine. Industrial Foregoing leaves one without any slots where it is closed. */
    private int look() {
        var tile = level.getBlockEntity(pos);
        int found = 0;
        for (var type : AEKeyTypes.getAll()) {
            int in = Routing.inputBit(type);
            var view = in == 0 ? null : FedSlots.view(this, type);
            if (view != null && view.size() > 0) found |= ways(tile, side, in);
        }
        var power = Caps.at(level, ForgeCapabilities.ENERGY, pos, side);
        wired = power != null;
        return power != null && power.canReceive() ? found | 64 : found;
    }

    /** What a port for goods of a kind is there for. */
    private static int ways(@Nullable BlockEntity tile, Direction side, int in) { return MEKANISM ? Mekanism.ways(tile, side, in) : 3 * in; }

    /** Strategies ask the block again each time. Never retain the raw handler/wrapper. */
    Map<AEKeyType, ExternalStorageStrategy> strategies() {
        if (strategies == null) strategies = StackWorldBehaviors.createExternalStorageStrategies(level, pos, side);
        return strategies;
    }

    MEStorage storage(AEKeyType type) {
        var strategy = strategies().get(type);
        return strategy == null ? null : strategy.createWrapper(false, NO_CHANGE_LISTENER);
    }

    /** The main block first, then the others in a fixed order, all sides of a block together. Known ones keep their caches. */
    static List<Opening> find(ServerLevel level, Machine machine, List<Opening> known) {
        if (machine.area == null) {
            machine.holders = List.of(machine.pos);
            if (known.isEmpty()) {
                var open = new int[6];
                known = IntStream.range(0, 6).mapToObj(face -> new Opening(level, machine.pos, machine.side(face), face, open)).toList();
            }
            if (machine.loaded(level)) for (var o : known) o.open[o.face] = o.look();
            return known;
        }
        var old = known.stream().collect(Collectors.toMap(o -> Map.entry(o.pos, o.side), Function.identity()));
        var found = new ArrayList<Opening>();
        var holders = new ArrayList<BlockPos>();
        var box = machine.box();
        boolean changed = find(level, box, machine.main(), old, found, holders);
        for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            if (!pos.equals(machine.main())) changed |= find(level, box, pos.immutable(), old, found, holders);
        }
        machine.holders = holders;
        if (changed || !found.equals(known)) for (var opening : found) opening.shared.clear();
        return found;
    }

    /**
     * Whether we leave that side alone because of what is in front of it. Its old pipes may lead to nobody any more, and nothing may ever get
     * into a hopper. So where one of those is plugged into a machine, the player may let us feed and empty that as well.
     */
    static boolean blocked(BlockState state, BlockState beside) {
        return !beside.isAir() && (AreaRules.carries(state) || !AreaRules.carries(beside) && (AreaRules.stores(state) || !AreaRules.stores(beside)));
    }

    private static boolean find(ServerLevel level, BoundingBox box, BlockPos pos, Map<Map.Entry<BlockPos, Direction>, Opening> old, List<Opening> found, List<BlockPos> holders) {
        var state = level.getBlockState(pos);
        if (state.isAir()) return false;
        var tile = level.getBlockEntity(pos);
        boolean closed = state.is(CLOSED);
        if (tile != null && (closed || AreaRules.shows(state) || MachineContents.hive(tile))) holders.add(pos);
        if (closed || tile instanceof DriveBlockEntity) return false; // The cells of a drive are no products, and it does not need any of ours.
        boolean changed = false;
        for (var side : Direction.values()) {
            var next = pos.relative(side);
            var beside = level.getBlockState(next);
            if (box.isInside(next) && !beside.isAir() && (tile == null || blocked(state, beside))) continue;
            int offers = 0;
            // A belt takes anything, and what is on its way through a pipe is not a product yet. Power does no harm.
            if (!AreaRules.carries(state)) {
                if (Caps.at(level, ForgeCapabilities.ITEM_HANDLER, pos, state, tile, side) != null) offers |= ways(tile, side, 1);
                if (Caps.at(level, ForgeCapabilities.FLUID_HANDLER, pos, state, tile, side) != null) offers |= ways(tile, side, 4);
                if (FedSlots.CHEMICALS && ChemicalView.of(level, pos, side) != null) offers |= ways(tile, side, 16);
                // Here a second ingredient goes in like any other. Tablets do not: that slot burns redstone as well, while another one may be waiting for it.
                offers = offers & 63 | offers / EXTRA;
                if (tile != null && state.is(THROWS) && !box.isInside(next)) offers |= 2; // There it is one of our ports that catches it.
            }
            if (Caps.at(level, ForgeCapabilities.ENERGY, pos, state, tile, side) != null) offers |= 64;
            if (offers == 0) continue;
            var opening = old.computeIfAbsent(Map.entry(pos, side), spot -> new Opening(level, pos, side, -1, null));
            changed |= opening.offers != offers;
            opening.offers = offers;
            opening.stores = AreaRules.stores(state);
            opening.shows = AreaRules.shows(state);
            found.add(opening);
        }
        return changed;
    }

    private static final class Mekanism {
        /** The only one to tell the way in from the way out. */
        static int ways(BlockEntity tile, Direction side, int in) {
            if (in != 16 || !(tile instanceof ISideConfiguration machine)) return ways(tile, side, in, in == 1 ? TransmissionType.ITEM : TransmissionType.FLUID);
            // Each of the four kinds of chemicals has settings of its own. Those that this machine has nothing to do with do not count.
            var kinds = Stream.of(TransmissionType.GAS, TransmissionType.INFUSION, TransmissionType.PIGMENT, TransmissionType.SLURRY).filter(kind -> machine.getConfig().getConfig(kind) != null).toList();
            return kinds.isEmpty() ? 3 * in : kinds.stream().mapToInt(kind -> ways(tile, side, in, kind)).reduce(0, (one, other) -> one | other);
        }
        private static int ways(BlockEntity tile, Direction side, int in, TransmissionType what) {
            if (!(tile instanceof ISideConfiguration machine) || !((Object) machine.getConfig().getConfig(what) instanceof ConfigInfo config)) return 3 * in;
            var type = config.getDataType(RelativeSide.fromDirections(machine.getDirection(), side));
            if (type == DataType.ENERGY) return CHARGES;
            if (type == DataType.EXTRA) return EXTRA;
            return ((Object) config.getSlotInfo(type) instanceof ISlotInfo slots && slots.canInput() ? in : 0) | (type.canOutput() && ejects(tile, what) ? 2 * in : 0);
        }

        /** Or else there is no product of that kind. What comes out all the same is an ingredient, for players who want to get rid of it. */
        private static boolean ejects(BlockEntity tile, TransmissionType what) {
            return !(tile instanceof ISideConfiguration machine) || !((Object) machine.getConfig().getConfig(what) instanceof ConfigInfo config) || config.canEject();
        }
    }
}
