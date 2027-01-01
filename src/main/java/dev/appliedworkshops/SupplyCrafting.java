package dev.appliedworkshops;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.google.common.collect.ImmutableSet;

import appeng.api.config.Actionable;
import appeng.api.config.SchedulingMode;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageHelper;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** One outstanding ME supply job per workshop rule, independent of workshop display order. */
public final class SupplyCrafting implements ICraftingRequester {
    private record Rule(UUID workshop, int slot) {}
    private record Calculation(AEKey key, IGrid grid, Future<ICraftingPlan> future) {}
    private record Order(AEKey key, ICraftingLink link) {}

    private final CoreBlockEntity core;
    private final Map<Rule, Calculation> calculations = new HashMap<>();
    private final Map<Rule, Order> orders = new HashMap<>();
    private final Map<Rule, Long> retryAfter = new HashMap<>();
    private long ticks;

    public SupplyCrafting(CoreBlockEntity core) {
        this.core = core;
    }

    @Override
    public IGridNode getActionableNode() {
        return core.network().getActionableNode();
    }

    private Workshop target(Rule rule, AEKey key) {
        var room = core.room();
        if (room == null) return null;
        for (var w : room.workshops) {
            if (!w.id.equals(rule.workshop)) continue;
            if (w.bus.isEmpty() || w.machines.isEmpty() || rule.slot < 0 || rule.slot >= w.supplies.size()) return null;
            var supply = w.supplies.get(rule.slot);
            return w.crafts() && supply.craft && key.equals(supply.key) ? w : null;
        }
        return null;
    }

    private long demand(IGrid grid, Workshop w, int slot, AEKey key, long amount) {
        if (!w.online || !w.busOnline) return 0;
        // A bit of raw ore is of no use to a machine that takes three at once.
        long there = Math.min(amount, grid.getStorageService().getInventory().extract(key, amount, Actionable.SIMULATE, core.network().source()));
        if (there > 0 && Routing.insertSupply(core, w, slot, key, there, Actionable.SIMULATE) > 0) return 0;
        long fits = Routing.insertSupply(core, w, slot, key, amount, Actionable.SIMULATE);
        // It was its turn, but nobody waits until it is there.
        return fits <= 0 && w.schedule != SchedulingMode.DEFAULT && core.getLevel().getGameTime() < w.supplies.get(slot).askedUntil ? amount : fits;
    }

    boolean ordered(Workshop w, int slot) {
        var rule = new Rule(w.id, slot);
        return orders.containsKey(rule) || calculations.containsKey(rule);
    }

    /** Returns the amount sent for planning, never an amount to credit as delivered. */
    public long requestSupply(Workshop w, int slot, AEKey key, long amount) {
        if (amount <= 0 || key == null || core.getLevel() == null) return 0;
        var rule = new Rule(w.id, slot);
        if (orders.containsKey(rule) || calculations.containsKey(rule) || retryAfter.containsKey(rule)
                || target(rule, key) != w) return 0;
        var grid = core.network().grid();
        if (grid == null || !grid.getCraftingService().isCraftable(key)) return 0;
        long needed = demand(grid, w, slot, key, amount);
        if (needed <= 0) return 0;
        var source = core.network().source();
        calculations.put(rule, new Calculation(key, grid, grid.getCraftingService().beginCraftingCalculation(core.getLevel(), () -> source, key, needed, CalculationStrategy.CRAFT_LESS)));
        return needed;
    }

    public void tick() {
        ticks++;
        retryAfter.values().removeIf(deadline -> deadline <= ticks);
        // Cancel only our automatic orders for removed rules. A lost channel is temporary.
        for (var rule : List.copyOf(orders.keySet())) {
            var order = orders.get(rule);
            if (order == null) continue;
            if (order.link.isDone() || order.link.isCanceled()) {
                jobStateChange(order.link);
            } else if (target(rule, order.key) == null) {
                orders.remove(rule); // cancel can synchronously call jobStateChange
                order.link.cancel();
                core.setChanged();
            }
        }
        for (var it = calculations.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var rule = entry.getKey();
            var calc = entry.getValue();
            var w = target(rule, calc.key);
            if (w == null || !w.online || !w.busOnline || core.network().grid() != calc.grid) {
                it.remove();
                calc.future.cancel(true);
            } else if (calc.future.isDone()) {
                it.remove();
                if (!submit(rule, w, calc)) retryAfter.put(rule, ticks + 20);
            }
        }
    }

    private boolean submit(Rule rule, Workshop w, Calculation calc) {
        ICraftingPlan plan;
        try {
            plan = calc.future.get(); // only called after isDone()
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (CancellationException | ExecutionException e) {
            return false;
        }
        if (plan == null || plan.simulation() || !calc.key.matches(plan.finalOutput())) return false;
        // Machines, quotas and ME stock may have changed during the calculation.
        long amount = plan.finalOutput().amount();
        if (amount <= 0 || demand(calc.grid, w, rule.slot, calc.key, amount) < amount) return false;
        var result = calc.grid.getCraftingService().submitJob(plan, this, null, false, core.network().source());
        if (!result.successful()) return false;
        orders.put(rule, new Order(calc.key, result.link()));
        core.setChanged();
        return true;
    }

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        var links = ImmutableSet.<ICraftingLink>builder();
        for (var order : orders.values()) links.add(order.link);
        return links.build();
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey key, long amount, Actionable mode) {
        if (amount <= 0 || core.isRemoved() || link.isCanceled() || link.isDone()) return 0;
        for (var entry : orders.entrySet()) {
            var order = entry.getValue();
            if (order.link != link || !order.key.equals(key)) continue;
            var rule = entry.getKey();
            var w = target(rule, key);
            if (w == null || !w.online || !w.busOnline) return 0;
            return Routing.insertSupply(core, w, rule.slot, key, amount, mode);
        }
        return 0;
    }

    @Override
    public void jobStateChange(ICraftingLink link) {
        if (!link.isDone() && !link.isCanceled()) return;
        if (orders.values().removeIf(order -> order.link == link)) core.setChanged();
    }

    // Calculations reserve no inventory. Only submitted links must be restored before node creation.
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        var jobs = new ListTag();
        orders.forEach((rule, order) -> {
            var job = new CompoundTag();
            job.putUUID("workshop", rule.workshop);
            job.putInt("slot", rule.slot);
            job.put("key", order.key.toTagGeneric(registries));
            var link = new CompoundTag();
            order.link.writeToNBT(link);
            job.put("link", link);
            jobs.add(job);
        });
        tag.put("supplyJobs", jobs);
    }

    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        calculations.values().forEach(calc -> calc.future.cancel(true));
        calculations.clear();
        retryAfter.clear();
        orders.clear();
        var jobs = tag.getList("supplyJobs", Tag.TAG_COMPOUND);
        for (int i = 0; i < jobs.size(); i++) {
            var job = jobs.getCompound(i);
            if (!job.hasUUID("workshop") || !job.contains("slot", Tag.TAG_INT)) continue;
            var key = AEKey.fromTagGeneric(registries, job.getCompound("key"));
            if (key == null) continue;
            try {
                var link = StorageHelper.loadCraftingLink(job.getCompound("link"), this);
                if (!link.isDone() && !link.isCanceled()) {
                    orders.put(new Rule(job.getUUID("workshop"), job.getInt("slot")), new Order(key, link));
                }
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // A malformed AE link cannot be associated with a CPU.
            }
        }
    }
}
