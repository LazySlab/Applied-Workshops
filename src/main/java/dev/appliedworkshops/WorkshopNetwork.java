package dev.appliedworkshops;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridMultiblock;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.pathing.ChannelMode;
import appeng.api.networking.pathing.ControllerState;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.util.AECableType;
import appeng.crafting.pattern.AEProcessingPattern;
import com.google.common.math.LongMath;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/** A dense connection, real channel consumers, and a single index of the online recipes. */
public final class WorkshopNetwork implements IInWorldGridNodeHost, IActionHost, ICraftingProvider {
    private final CoreBlockEntity core;
    private final SupplyCrafting supply;
    private final IActionSource source = IActionSource.ofMachine(this);
    private final List<IManagedGridNode> channels = new ArrayList<>();
    private final Map<Workshop, List<WorkshopPatternRow>> rows = new LinkedHashMap<>();
    private final Map<IPatternDetails, List<Workshop>> routes = new LinkedHashMap<>();
    private List<IPatternDetails> advertised = List.of();
    private CompoundTag savedNode = new CompoundTag();
    private IManagedGridNode main;
    private Room bound;
    private boolean loaded, dirty = true;
    private int mode = -1;
    private int nextWorkshop;
    private int demand;
    private boolean rebalance = true;
    /** When the last channel was asked for. */
    private long grown = -100;

    private static final IGridNodeListener<WorkshopNetwork> LISTENER = new IGridNodeListener<>() {
        @Override public void onSaveChanges(WorkshopNetwork host, IGridNode node) { host.core.setChanged(); }
        @Override public void onGridChanged(WorkshopNetwork host, IGridNode node) { host.rebalance = true; }
        @Override public void onStateChanged(WorkshopNetwork host, IGridNode node, State state) {
            // Never mutate a grid in a node callback. AE2 notifies all nodes on pathing changes,
            // including reboots where this root, which needs no channel, stays connected.
            if (state == State.GRID_BOOT) host.rebalance = true;
        }
    };

    public WorkshopNetwork(CoreBlockEntity core) {
        this.core = core;
        this.supply = new SupplyCrafting(core);
    }

    public void onLoad() {
        // The first server tick runs after placement/binding and chunk deserialization.
        loaded = true;
        dirty = true;
    }

    private void connect(ServerLevel level, Room room) {
        bound = room;
        main = GridHelper.createManagedNode(this, LISTENER)
                .setInWorldNode(true).setFlags(GridFlags.DENSE_CAPACITY).setIdlePowerUsage(0)
                .setVisualRepresentation(AppliedWorkshops.CORE.get())
                .addService(ICraftingProvider.class, this).addService(ICraftingRequester.class, supply);
        main.loadFromNBT(savedNode);
        main.create(level, core.getBlockPos());
        main.setOwningPlayerId(IPlayerRegistry.getMapping(level).getPlayerId(room.owner));
        dirty = true;
    }

    public void onUnload() {
        loaded = false;
        disconnect();
    }

    private void disconnect() {
        if (main == null) return;
        savedNode = new CompoundTag();
        main.saveToNBT(savedNode);
        bound = null;
        demand = 0;
        advertised = List.of();
        routes.clear();
        for (var entry : rows.entrySet()) {
            setOnline(entry.getKey(), 0, false);
            entry.getValue().forEach(WorkshopPatternRow::destroy);
        }
        rows.clear();
        channels.forEach(IManagedGridNode::destroy);
        channels.clear();
        main.destroy();
        // AE2's managed node consumes its initialization data in create(); do not reuse it.
        main = null;
    }

    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        savedNode = tag.getCompound("Network").copy();
        supply.load(tag, registries);
        dirty = true;
    }

    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        var data = savedNode.copy();
        if (main != null) main.saveToNBT(data);
        tag.put("Network", data);
        supply.save(tag, registries);
    }

    @Override public @Nullable IGridNode getGridNode(Direction side) { return getActionableNode(); }
    @Override public AECableType getCableConnectionType(Direction side) { return AECableType.DENSE_COVERED; }
    @Override public @Nullable IGridNode getActionableNode() { return main == null ? null : main.getNode(); }
    public IActionSource source() { return source; }
    public @Nullable IGrid grid() {
        return loaded && bound != null && !core.isRemoved() && main.isActive() && core.room() == bound
                ? main.getGrid() : null;
    }

    public long requestSupply(Workshop w, int slot, AEKey key, long amount) {
        return supply.requestSupply(w, slot, key, amount);
    }

    /** AE2 is making some for this rule. */
    boolean supplyOrdered(Workshop w, int slot) { return supply.ordered(w, slot); }

    /** Menu operations and AE callbacks may re-enter; never edit a provider list during dispatch. */
    public void patternsChanged() { dirty = true; }

    public void tick() {
        if (!loaded || core.isRemoved() || !(core.getLevel() instanceof ServerLevel level)) return;
        var room = core.room();
        if (room != bound) disconnect();
        if (room == null) return;
        if (main == null) connect(level, room);
        int currentMode = room.channelMode();
        boolean rebuild = dirty || mode != currentMode;
        dirty = false;
        mode = currentMode;
        if (rebuild) reconcile(room, level);
        int wanted = demand(room); // Machines come and go without a rebuild.
        if (demand != wanted) rebalance = true;
        demand = wanted;
        if (rebalance) balanceChannels();
        if (allocate(room, activeChannels()) || rebuild) refresh(room);
        supply.tick();
    }

    private void reconcile(Room room, ServerLevel level) {
        rows.entrySet().removeIf(entry -> {
            if (room.workshops.contains(entry.getKey())) return false;
            setOnline(entry.getKey(), 0, false);
            entry.getValue().forEach(WorkshopPatternRow::destroy);
            return true;
        });
        int providers = 0;
        for (var w : room.workshops) {
            providers += w.providers;
            var views = rows.computeIfAbsent(w, ignored -> new ArrayList<>());
            for (boolean advanced : new boolean[] {false, true}) {
                int rows = w.rows(advanced);
                views.removeIf(row -> {
                    if (row.advanced != advanced || row.number < rows) return false;
                    row.destroy();
                    return true;
                });
                for (int number = (int) views.stream().filter(row -> row.advanced == advanced).count(); number < rows; number++) {
                    var row = new WorkshopPatternRow(core, w, advanced, number);
                    views.add(row);
                    attach(row.node, level);
                }
            }
        }
        main.setIdlePowerUsage(providers);
    }

    /** Rows of patterns, or the one connection it takes to collect without any. Leftovers still have to get home. */
    private static int rows(Workshop w) {
        return w.providers > 0 ? w.providers : w.machines.isEmpty() && w.remainders.isEmpty() ? 0 : 1;
    }

    private int demand(Room room) {
        int demand = 0;
        for (var w : room.workshops) {
            int rows = rows(w);
            demand += mode != 2 ? Math.min(1, rows) : rows == 0 || w.bus.isEmpty() ? rows : rows + 1;
        }
        return mode == 0 ? Math.min(1, demand) : demand;
    }

    /** AE2 shuts down every channel on an oversubscribed controller-less network. Budget
     * from actual demand, never from online status (which would oscillate between 0 and full).
     * No persistent grid references: a split, merge, or reloaded core gets a new snapshot. */
    private void balanceChannels() {
        var grid = main.getGrid(); // Also works while booting, unpowered, or already overloaded.
        var path = grid.getPathingService();
        if (path.getControllerState() != ControllerState.NO_CONTROLLER || path.getChannelMode() == ChannelMode.INFINITE) {
            rebalance = false;
            resizeChannels(demand);
            return;
        }

        var peers = new ArrayList<>(grid.getMachines(WorkshopNetwork.class));
        peers.removeIf(peer -> !peer.loaded || peer.bound == null || peer.core.isRemoved());
        // Equal turns, with a stable tie-break independent of node iteration order or tick order.
        peers.sort(Comparator.comparing(peer -> peer.bound.id));
        int free = path.getChannelMode().getAdHocNetworkChannels();
        var shared = new HashSet<IGridNode>();
        for (var node : grid.getNodes()) {
            if (!node.hasFlag(GridFlags.REQUIRE_CHANNEL) || node.getOwner() instanceof Channel || shared.contains(node)) continue;
            if (--free == 0) break;
            if (node.hasFlag(GridFlags.MULTIBLOCK)) {
                var multi = node.getService(IGridMultiblock.class);
                if (multi != null) multi.getMultiblockNodes().forEachRemaining(shared::add);
            }
        }
        int[] grants = new int[peers.size()];
        int round = 0;
        while (free > 0) {
            int before = free;
            for (int i = 0; i < peers.size() && free > 0; i++) {
                if (peers.get(i).demand > round) {
                    grants[i]++;
                    free--;
                }
            }
            if (free == before) break;
            round++;
        }
        // Shrink first, then grow. A second core cannot grab a channel still held by a peer.
        for (int i = 0; i < peers.size(); i++) {
            var peer = peers.get(i);
            peer.rebalance = false;
            if (peer.channels.size() > grants[i]) peer.resizeChannels(grants[i]);
        }
        for (int i = 0; i < peers.size(); i++) {
            var peer = peers.get(i);
            if (peer.channels.size() < grants[i]) peer.resizeChannels(grants[i]);
        }
    }

    private void resizeChannels(int target) {
        var level = (ServerLevel) core.getLevel();
        while (channels.size() > target) channels.removeLast().destroy();
        while (channels.size() < target) {
            var node = GridHelper.createManagedNode(new Channel(), (owner, changed) -> {})
                    .setFlags(GridFlags.REQUIRE_CHANNEL)
                    .setIdlePowerUsage(0).setVisualRepresentation(AppliedWorkshops.CORE.get());
            channels.add(node);
            attach(node, level);
            grown = level.getGameTime();
        }
    }

    /** AE2 takes a moment to find a route for a new device. Until then nobody can tell that there is none. */
    boolean connecting() {
        if (bound == null || core.getLevel() == null) return false;
        if (dirty || demand(bound) != demand) return true; // Not even asked yet.
        return core.getLevel().getGameTime() - grown < 40 && activeChannels() < channels.size();
    }

    private static final class Channel {}

    private void attach(IManagedGridNode child, ServerLevel level) {
        child.setOwningPlayerId(main.getNode().getOwningPlayerId());
        child.create(level, core.getBlockPos());
        GridHelper.createConnection(main.getNode(), child.getNode());
    }

    private int activeChannels() {
        var grid = grid();
        if (grid == null) return 0;
        int active = 0;
        for (var node : channels) if (node.isActive() && node.getGrid() == grid) active++;
        return active;
    }

    // AE2 chooses which physical endpoints get a route. Assign that exact budget in directory order.
    private boolean allocate(Room room, int left) {
        if (core.getLevel().getGameTime() == grown) return false; // AE2 looks for the new routes at the end of this tick. Nobody hands over a route until then.
        boolean changed = false;
        for (var w : room.workshops) {
            int rows = rows(w), count = 0;
            boolean bus = false;
            if (mode == 2) {
                if (left > 0 && rows > 0) { count++; left--; }
                if (left > 0 && count > 0 && !w.bus.isEmpty()) { bus = true; left--; }
                int more = Math.min(left, rows - count);
                count += more;
                left -= more;
            } else if (left > 0 && rows > 0) {
                count = rows;
                bus = !w.bus.isEmpty();
                if (mode == 1) left--;
            }
            changed |= setOnline(w, count, bus);
        }
        return changed;
    }

    private static boolean setOnline(Workshop w, int count, boolean bus) {
        int rows = Math.min(count, w.providers);
        boolean changed = w.onlineRows != rows || w.busOnline != bus;
        w.onlineRows = rows;
        w.online = count > 0;
        w.busOnline = bus;
        return changed;
    }

    static @Nullable IPatternDetails decode(CoreBlockEntity core, ItemStack stack) {
        if (stack.isEmpty()) return null;
        var details = PatternDetailsHelper.decodePattern(stack, core.getLevel());
        return details instanceof AEProcessingPattern || Advanced.is(details) ? details : null;
    }
    /** Advanced AE's own patterns only go in the rows of its providers. Those of AE2 go in both, as they do in the world. */
    static boolean fits(CoreBlockEntity core, ItemStack stack, boolean advanced) { return decode(core, stack) instanceof IPatternDetails details && (advanced || !Advanced.is(details)); }

    private void refresh(Room room) {
        routes.clear();
        for (var w : room.workshops) {
            var fed = new HashSet<AEKey>();
            var made = new HashSet<AEKey>();
            var known = new HashSet<AEItemKey>();
            var batches = new ArrayList<Map<AEKey, Long>>();
            var aims = new HashMap<AEKey, Set<Direction>>();
            for (int i = 0; i < w.patterns.size(); i++) {
                var pattern = decode(core, w.patterns.get(i));
                if (pattern == null) continue;
                known.add(pattern.getDefinition());
                // Offline rows count too: their last batch may still be inside a machine.
                for (var input : pattern.getInputs()) for (var stack : input.getPossibleInputs()) fed.add(stack.what());
                for (var output : pattern.getOutputs()) made.add(output.what());
                batches.add(batch(pattern));
                Advanced.sides(pattern).forEach((key, side) -> { if (side != null) aims.computeIfAbsent(key, any -> EnumSet.noneOf(Direction.class)).add(side); });
                if (i >= w.onlineRows * 9) continue;
                var targets = routes.computeIfAbsent(pattern, ignored -> new ArrayList<>());
                if (targets.isEmpty() || targets.getLast() != w) targets.add(w);
            }
            w.fed = fed;
            w.made = made;
            w.batches = batches;
            w.aims = aims;
            w.turns.only(known);
        }
        var updated = List.copyOf(routes.keySet());
        if (!advertised.equals(updated)) {
            advertised = updated;
            ICraftingProvider.requestUpdate(main);
        }
    }

    /** What a pattern sends in, divided by the largest number that leaves everything whole: three ore for four dust stay three, but 64 sand for 64 glass are one. */
    private static Map<AEKey, Long> batch(IPatternDetails pattern) {
        var batch = new HashMap<AEKey, Long>();
        for (var input : pattern.getInputs()) {
            var stack = input.getPossibleInputs()[0];
            batch.merge(stack.what(), stack.amount() * input.getMultiplier(), Long::sum);
        }
        long parts = 0;
        for (long amount : batch.values()) parts = LongMath.gcd(parts, amount);
        for (var output : pattern.getOutputs()) parts = LongMath.gcd(parts, output.amount());
        long divisor = Math.max(1, parts);
        batch.replaceAll((key, amount) -> amount / divisor);
        return batch;
    }

    @Override public List<IPatternDetails> getAvailablePatterns() { return advertised; }

    @Override public boolean isBusy() {
        // Machines that are full must not block other ones on this same node.
        return dirty || advertised.isEmpty() || grid() == null;
    }

    @Override public boolean pushPattern(IPatternDetails pattern, KeyCounter[] inputs) {
        if (isBusy()) return false;
        var targets = routes.get(pattern);
        if (targets == null) return false;
        // CPU dispatch may happen before the next block tick following a grid transition.
        if (allocate(bound, activeChannels())) {
            patternsChanged();
            return false;
        }
        for (int i = 0; i < targets.size(); i++) {
            int idx = (nextWorkshop + i) % targets.size();
            var w = targets.get(idx);
            if (Routing.push(core, w, pattern, inputs)) {
                nextWorkshop = (idx + 1) % targets.size();
                return true;
            }
        }
        return false;
    }
}
