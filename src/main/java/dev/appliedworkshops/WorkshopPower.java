package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.PowerUnit;
import appeng.api.networking.energy.IAEPowerStorage;
import appeng.blockentity.networking.EnergyAcceptorBlockEntity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import org.jetbrains.annotations.Nullable;

/** One shared FE buffer. Neither channel allocation nor crafting jobs gate machine power. An instance only lasts for one tick. */
public final class WorkshopPower {
    /** For so many ticks of its own the network keeps its power to itself. */
    static final int KEPT = 20;
    private final CoreBlockEntity core;
    private final Room room;
    /** All batteries that are not full, and all those of machines with soul surges, full or not. */
    private final List<Receiver> receivers = new ArrayList<>();
    private final Map<Machine, List<Receiver>> surged = new HashMap<>();
    /** Whether the ME network still has FE to spare. Once it has not, nobody asks again in this tick. */
    private boolean flux;

    private WorkshopPower(CoreBlockEntity core, Room room) {
        this.core = core;
        this.room = room;
        flux = room.hasInductionCard() && ModList.get().isLoaded("appflux");
    }

    /**
     * External cables come once a tick, and surges make a machine use up its battery several times in between. So there has to be room for all of that,
     * and as not every tick is the same, for about as much as a whole second takes.
     */
    public static long capacity(Room room) {
        return Math.max(room.energy, Math.max(1_000L, Math.max(room.powerDemand, room.powerUsed)));
    }

    public static long accept(Room room, long amount, boolean simulate) {
        if (amount <= 0) return 0;
        long received = Math.min(amount, capacity(room) - room.energy);
        if (!simulate) room.energy += received;
        return received;
    }

    /** Fills up every battery once, and returns what keeps on doing that for the machines with surges. */
    static WorkshopPower tick(CoreBlockEntity core, Room room) {
        var power = new WorkshopPower(core, room);
        room.powerDemand = 0;
        room.powerUsed -= room.powerUsed / 20;
        if (!room.workshops.isEmpty() && core.getLevel() instanceof ServerLevel host) power.fill(host);
        return power;
    }

    private void fill(ServerLevel host) {
        ServerLevel level;
        try {
            level = Machine.level(host);
        } catch (IllegalStateException unavailable) {
            return;
        }

        boolean second = level.getGameTime() % 20 == 0;
        for (Workshop workshop : room.workshops) {
            for (Machine machine : workshop.machines) {
                machine.flat = false;
                machine.lately = machine.charge;
                if (second) {
                    machine.draws = machine.drawn / 20;
                    machine.lends = machine.lent / 20;
                    machine.drawn = machine.lent = 0;
                }
                // Never load the remote chunk ourselves.
                if (!workshop.rests() && !machine.unset(level) && machine.loaded(level)) probe(level, workshop, machine);
                else machine.charge = 0;
            }
        }
        if (receivers.isEmpty()) return;
        for (Receiver receiver : receivers) room.powerDemand += receiver.demand;
        long before = room.energy;
        if (room.powerDemand > before) draw(room.powerDemand - before, 0);
        if (room.energy > 0) spend(distribute(receivers, room.energy));
        if (room.energy != before) core.dirty();
        lend(receivers.stream().filter(receiver -> receiver.networked && receiver.lacks() > 0).toList());
    }

    /** Takes FE out of the ME network, but leaves it so much, and what it needs itself. */
    private void draw(long lack, long kept) {
        if (!flux) return;
        long drawn = FluxPower.extract(core.network(), lack, kept);
        room.energy += drawn;
        flux = drawn >= lack;
    }
    /** Whether there is that much for one thing. What the core lacks for it comes out of the network, and stays here if that is not enough either. */
    boolean has(long amount) {
        long before = room.energy;
        if (amount > before) draw(amount - before, 0);
        if (room.energy != before) core.dirty();
        return room.energy >= amount;
    }
    void spend(long used) {
        room.energy -= used;
        room.powerUsed += used;
    }

    /** The batteries of a machine with surges, by the block that does the work. In a structure they belong to other blocks than that. */
    Map<BlockPos, List<Receiver>> lines(Machine machine, UnaryOperator<BlockPos> worker) {
        return surged.getOrDefault(machine, List.of()).stream().collect(Collectors.groupingBy(receiver -> Objects.requireNonNullElse(worker.apply(receiver.block), receiver.block)));
    }

    /**
     * Between two extra ticks. Whoever has used up its battery in one of them would otherwise stand still for all the others. By now everybody has been
     * filled up once, so this only shares out what is left. In the network it leaves enough for another second: other cores want to fill up once, too.
     */
    void refill(List<Receiver> line) {
        long eaten = 0;
        for (var receiver : line) eaten += Math.max(0, -receiver.look());
        if (eaten > 0) line.getFirst().machine.uses = eaten;
        for (var receiver : line) {
            if (room.energy == 0 && !flux) return;
            int lack = receiver.storage.receiveEnergy(Integer.MAX_VALUE, true);
            // Takes as much as a whole tick usually needs. Then the network is asked once or twice, and not by every machine each time.
            if (lack > room.energy) draw(Math.max(lack - room.energy, room.powerUsed / 20), room.powerUsed);
            spend(receiver.take(Math.min(lack, room.energy)));
        }
    }

    /**
     * Next to a cable, whatever AE2 and its add-ons make runs on the network. So in here it does as well, for as much as there is no FE for.
     * What the network needs itself stays there: it would be our fault if everything went dark.
     */
    private void lend(List<Receiver> to) {
        var grid = core.network().grid();
        if (to.isEmpty() || grid == null || !grid.getEnergyService().isNetworkPowered()) return;
        var energy = grid.getEnergyService();
        double kept = KEPT * energy.getIdlePowerUsage(), wanted = PowerUnit.FE.convertTo(PowerUnit.AE, to.stream().mapToLong(Receiver::lacks).sum());
        double spare = energy.extractAEPower(kept + wanted, Actionable.SIMULATE, PowerMultiplier.ONE) - kept;
        if (spare <= 0) return;
        for (var receiver : to) receiver.machine.lent -= receiver.taken;
        long lent = distribute(to, (long) PowerUnit.AE.convertTo(PowerUnit.FE, spare));
        for (var receiver : to) receiver.machine.lent += receiver.taken;
        if (lent > 0) energy.extractAEPower(PowerUnit.FE.convertTo(PowerUnit.AE, lent), Actionable.MODULATE, PowerMultiplier.ONE);
    }

    /** Not what hands power on to a network of its own, or ours would have to fill up all of its cells. */
    private static boolean networked(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof IAEPowerStorage battery && !battery.isAEPublicPowerStorage() && !(battery instanceof EnergyAcceptorBlockEntity);
    }

    // Sides often wrap the same battery with different capability instances. Pick one route,
    // never sum simulated receipts, and make only one real call per block.
    private void probe(ServerLevel level, Workshop workshop, Machine machine) {
        if (machine.installed() > 0) surged.put(machine, new ArrayList<>());
        BlockPos block = null;
        IEnergyStorage best = null;
        int demand = 0, known = receivers.size();
        boolean charged = false;
        long charge = 0, stored = 0;
        for (Opening o : machine.openings(level)) {
            if (!o.powers(workshop)) continue;
            if (!o.pos.equals(block)) {
                add(level, machine, block, best, demand);
                charge += stored;
                stored = 0;
                block = o.pos;
                best = null;
                demand = 0;
            }
            if (demand == Integer.MAX_VALUE) continue;
            var storage = level.getCapability(Capabilities.EnergyStorage.BLOCK, o.pos, o.side);
            if (storage == null || !storage.canReceive()) continue;
            charged |= 100L * storage.getEnergyStored() >= storage.getMaxEnergyStored(); // The last bit is not enough for most to go on.
            stored = Math.max(stored, storage.getEnergyStored());
            int offered = storage.receiveEnergy(Integer.MAX_VALUE, true);
            if (best == null || offered > demand) {
                best = storage;
                demand = Math.max(0, offered);
            }
        }
        add(level, machine, block, best, demand);
        charge += stored;
        if (charge < machine.charge) machine.uses = machine.charge - charge;
        machine.charge = charge;
        // With all of its upgrades one may need a quarter of its battery for a single tick, so nearly that much can be left.
        machine.flat = receivers.size() > known && (!charged || charge < machine.uses);
    }

    private void add(ServerLevel level, Machine machine, BlockPos block, @Nullable IEnergyStorage best, int demand) {
        var fast = surged.get(machine);
        if (best == null || demand == 0 && fast == null) return;
        var receiver = new Receiver(machine, block, best, demand, demand > 0 && networked(level, block));
        if (demand > 0) receivers.add(receiver);
        if (fast != null) fast.add(receiver);
    }

    static final class Receiver {
        final Machine machine;
        final BlockPos block;
        final IEnergyStorage storage;
        final int demand;
        /** Whether it would run on an ME network as well. */
        final boolean networked;
        int taken;
        /** What was in it when we last looked. */
        private int stored;

        Receiver(Machine machine, BlockPos block, IEnergyStorage storage, int demand, boolean networked) {
            this.machine = machine;
            this.block = block;
            this.storage = storage;
            this.demand = demand;
            this.networked = networked;
            stored = storage.getEnergyStored();
        }

        int lacks() { return demand - taken; }

        /** A handler may accept less than simulated. The rest stays where it is. */
        int take(long offer) {
            if (offer <= 0) return 0;
            int got = Math.clamp(storage.receiveEnergy((int) offer, false), 0, (int) offer);
            taken += got;
            machine.drawn += got;
            if (got > 0) machine.flat = false;
            look();
            return got;
        }

        /** How much more there is in it than the last time. */
        int look() {
            int before = stored;
            stored = storage.getEnergyStored();
            machine.charge += stored - before;
            return stored - before;
        }
    }

    /** Shares out so many FE, and returns how much of it has been used. */
    private long distribute(List<Receiver> to, long energy) {
        int count = to.size();
        int share = Integer.MAX_VALUE;
        long extras = 0, left = energy;
        if (energy < to.stream().mapToLong(Receiver::lacks).sum()) {
            // Satisfy small requests first when computing equal shares. Allocate indivisible
            // leftovers in rotating machine order, not sorted order (even for 1 FE/t).
            int[] needs = new int[count];
            for (int i = 0; i < count; i++) needs[i] = to.get(i).lacks();
            Arrays.sort(needs);
            long remaining = energy;
            for (int i = 0; i < count; i++) {
                int others = count - i;
                if (needs[i] > remaining / others) {
                    share = (int) (remaining / others);
                    extras = remaining % others;
                    break;
                }
                remaining -= needs[i];
            }
        }
        int start = Math.floorMod(room.powerCursor, count);
        for (int i = 0; i < count && left > 0; i++) {
            int index = (start + i) % count;
            Receiver receiver = to.get(index);
            int offer = Math.min(receiver.lacks(), share);
            if (receiver.lacks() > share && extras > 0) {
                offer++;
                extras--;
                room.powerCursor = (index + 1) % count;
            }
            left -= receiver.take(offer);
        }
        return energy - left;
    }
}
