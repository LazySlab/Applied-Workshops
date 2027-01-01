package dev.appliedworkshops;

import appeng.api.config.Actionable;
import com.buuz135.industrial.item.addon.ProcessingAddonItem;
import com.glodblock.github.appflux.common.AFSingletons;
import com.glodblock.github.appflux.common.me.key.FluxKey;
import com.glodblock.github.appflux.common.me.key.type.EnergyType;
import com.hrznstudio.titanium.api.augment.AugmentTypes;
import com.hrznstudio.titanium.api.augment.IAugmentType;
import com.hrznstudio.titanium.item.AugmentWrapper;
import java.util.List;
import java.util.function.Consumer;
import mekanism.api.Upgrade;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** With the best upgrades and six surges a machine may use up its battery more than once in a tick. It never has to wait for the next one. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SurgePowerTests {
    private static final FluxKey FE = FluxKey.of(EnergyType.FE);
    private static final String BED = "industrialforegoing:simulated_hydroponic_bed", CHAMBER = "mekanism:enrichment_chamber";

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aBedWithGoodAddons(GameTestHelper h) { bed(h, 4, false); }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aBedWithTheBestAddons(GameTestHelper h) { bed(h, 8, false); }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aBedWithTheBestAddonsOnTheNetwork(GameTestHelper h) { bed(h, 8, true); }
    /** Its battery lasts for four ticks. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aChamberThatIsOnlyFast(GameTestHelper h) {
        keepsUp(h, CHAMBER, false, SurgePowerTests::fast, Items.SAND, Items.GRAVEL);
    }
    private static void fast(BlockEntity chamber) { ((TileEntityMekanism) chamber).getComponent().addUpgrades(Upgrade.SPEED, 8); }

    private static void bed(GameTestHelper h, int tier, boolean network) { keepsUp(h, BED, network, tile -> upgrade(tile, tier), null, Items.WHEAT); }
    private static void upgrade(BlockEntity tile, int tier) {
        AutoTests.growsWheat(tile);
        AutoTests.slots(tile, "seed").setStackInSlot(0, new ItemStack(Items.WHEAT_SEEDS));
        addon(tile, 0, "speed", AugmentTypes.SPEED, 1 + tier);
        addon(tile, 1, "efficiency", AugmentTypes.EFFICIENCY, 1 - 0.1F * tier);
        addon(tile, 2, "processing", ProcessingAddonItem.PROCESSING, 1 + tier);
    }
    /** Another mod has better ones than these, which say no more than that. */
    private static void addon(BlockEntity tile, int slot, String kind, IAugmentType type, float value) {
        var addon = new ItemStack(AutoRig.item("industrialforegoing:" + kind + "_addon_tier_2"));
        AugmentWrapper.setType(addon, type, value);
        AutoTests.slots(tile, "augments").setStackInSlot(slot, addon);
    }

    /** The same machine twice, with as many ticks. Before each single one of them, somebody fills up the battery of the one in the world by hand. Nobody can do better than that. */
    private static void keepsUp(GameTestHelper h, String id, boolean network, Consumer<BlockEntity> prepare, Item input, Item output) {
        var rig = network ? new AutoRig(h, new ItemStack(AFSingletons.FE_CELL_256k)) : new AutoRig(h);
        var r = rig.r;
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        r.level.setBlockAndUpdate(outside, AutoRig.block(id).defaultBlockState());
        var twin = r.level.getBlockEntity(outside);
        twin.applyComponentsFromItemStack(new ItemStack(AutoRig.block(id)));
        prepare.accept(twin);
        var m = rig.upload(id, tile -> {});
        var battery = battery(r.level, outside);
        long[] given = new long[2], made = new long[2], from = new long[4];
        boolean[] steady = new boolean[1];
        Runnable tick = () -> {
            for (int i = 0; i < SoulBoost.MAX * SoulPort.extraTicks(); i++) {
                given[0] += battery.receiveEnergy(Integer.MAX_VALUE, false);
                tick(r.level, twin);
            }
            given[0] += battery.receiveEnergy(Integer.MAX_VALUE, false);
            given[1] += network ? rig.fill(FE) + r.core.receiveEnergy(10_000, false) : r.core.receiveEnergy(Integer.MAX_VALUE, false);
            made[0] += serve(r.level, outside, input, output);
            made[1] += serve(r.storage, m.pos, input, output);
            int shown = shown(rig, 0).getInt("power");
            h.assertTrue(!steady[0] || shown >= 99, "The page shows " + shown + "% although there is enough");
        };
        h.startSequence().thenWaitUntil(() -> {
            h.assertTrue(r.storage.shouldTickBlocksAt(m.pos), "Room not ticking");
            if (network) h.assertTrue(rig.r.core.network().grid() != null && rig.fill(FE) > 0, "Waiting for the ME network");
        }).thenExecute(() -> {
            prepare.accept(r.storage.getBlockEntity(m.pos));
            m.surges = SoulBoost.MAX;
            r.room.souls = 1000;
            if (network) r.room.upgrades.set(3, new ItemStack(AFSingletons.INDUCTION_CARD));
            h.onEachTick(tick);
        }).thenIdle(40).thenExecute(() -> {
            steady[0] = true;
            for (int i = 0; i < 2; i++) from[i] = made[i];
            from[2] = given[0];
            from[3] = given[1] - left(rig, network);
        }).thenIdle(100).thenExecute(() -> {
            long theirs = given[0] - from[2], ours = given[1] - left(rig, network) - from[3], grown = made[0] - from[0], here = made[1] - from[1];
            String told = "In 100 ticks it used " + ours + " FE and made " + here + ", where " + theirs + " and " + grown + " would have been possible";
            h.assertTrue(grown > 100 && Math.abs(theirs - ours) <= theirs / 50 && Math.abs(grown - here) <= grown / 20, told);
        }).thenSucceed();
    }
    /** There is enough to fill up both once a tick, but not for all that they could use. So they take turns with the rest. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void whatIsLeftIsSharedAsWell(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        for (int i = 0; i < 2; i++) rig.upload(BED, tile -> {});
        long[] last = new long[2], used = new long[2], given = new long[1];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.storage.shouldTickBlocksAt(rig.w.machines.getLast().pos), "Room not ticking")).thenExecute(() -> {
            for (int i = 0; i < 2; i++) {
                upgrade(rig.tile(i), 8);
                rig.w.machines.get(i).surges = SoulBoost.MAX;
            }
            r.room.souls = 1000;
            h.onEachTick(() -> {
                given[0] += r.core.receiveEnergy(45_000, false);
                for (int i = 0; i < 2; i++) {
                    long drawn = rig.w.machines.get(i).drawn;
                    used[i] += since(last[i], drawn);
                    last[i] = drawn;
                }
            });
        }).thenIdle(40).thenExecute(() -> {
            used[0] = used[1] = 0;
            given[0] = r.room.energy;
        }).thenIdle(100).thenExecute(() -> {
            long all = given[0] - r.room.energy;
            String told = "Of " + all + " FE they used " + used[0] + " and " + used[1];
            h.assertTrue(all == 100 * 45_000 && all == used[0] + used[1] && Math.abs(used[0] - used[1]) <= all / 20, told);
        }).thenWaitUntil(() -> {
            int shown = shown(rig, 1).getInt("power");
            h.assertTrue(shown < 50, "It stands still for a part of every tick, and the page shows " + shown + "%");
        }).thenSucceed();
    }
    /** How much a machine has been given since then. That starts again every second. */
    private static long since(long before, long drawn) { return drawn < before ? drawn : drawn - before; }

    /** Two cores in one network, and less FE than the first one could use. The machine in the other one has no surges and needs little. It gets as much as it would without them. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void anotherCoreIsFilledUpAsWell(GameTestHelper h) {
        var rig = new AutoRig(h, new ItemStack(AFSingletons.FE_CELL_256k));
        var r = rig.r;
        var other = r.place(r.core.getBlockPos().west(), r.owner);
        r.ok(CoreActions.execute(r.owner, other, "create", CoreMenu.NONE, 0, 0, "Other"));
        var bed = rig.upload(BED, tile -> {});
        var top = other.getBlockPos().above();
        r.level.setBlockAndUpdate(top, AutoRig.block(CHAMBER).defaultBlockState());
        r.level.getBlockEntity(top).applyComponentsFromItemStack(new ItemStack(AutoRig.block(CHAMBER)));
        r.ok(MachineMover.upload(other, other.room().workshops.getFirst(), r.owner));
        var chamber = other.room().workshops.getFirst().machines.getFirst();
        long[] last = new long[2], used = new long[2];
        h.startSequence().thenWaitUntil(() -> {
            h.assertTrue(r.storage.shouldTickBlocksAt(bed.pos) && r.storage.shouldTickBlocksAt(chamber.pos), "Room not ticking");
            h.assertTrue(r.core.network().grid() != null && r.core.network().grid() == other.network().grid() && put(rig, 1) == 1, "Waiting for the ME network");
        }).thenExecute(() -> {
            upgrade(r.storage.getBlockEntity(bed.pos), 8);
            fast(r.storage.getBlockEntity(chamber.pos));
            bed.surges = SoulBoost.MAX;
            r.room.souls = 1000;
            for (var room : List.of(r.room, other.room())) room.upgrades.set(3, new ItemStack(AFSingletons.INDUCTION_CARD));
            h.onEachTick(() -> {
                put(rig, 25_000);
                serve(r.storage, chamber.pos, Items.SAND, Items.GRAVEL);
                for (int i = 0; i < 2; i++) {
                    long drawn = (i == 0 ? bed : chamber).drawn;
                    used[i] += since(last[i], drawn);
                    last[i] = drawn;
                }
            });
        }).thenIdle(100).thenExecute(() -> used[0] = used[1] = 0).thenIdle(100).thenExecute(() ->
            // It takes 5000 J in every tick.
            h.assertTrue(used[1] >= 98 * 2000 && used[0] + used[1] >= 98 * 25_000, "In 100 ticks they used " + used[0] + " and " + used[1] + " FE")
        ).thenSucceed();
    }
    private static long put(AutoRig rig, long amount) { return rig.me().insert(FE, amount, Actionable.MODULATE, rig.r.core.network().source()); }

    /** The network runs on the FE that is stored in it. Without power it takes no more in, so if somebody took the last of it, that would be the end. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void theNetworkDoesNotGoDark(GameTestHelper h) {
        var rig = new AutoRig(h, new ItemStack(AFSingletons.FE_CELL_256k));
        var r = rig.r;
        var accessor = r.core.getBlockPos().south();
        var cable = AutoRig.block("mekanism:basic_universal_cable");
        r.level.setBlockAndUpdate(accessor, AutoRig.block("appflux:flux_accessor").defaultBlockState());
        r.level.setBlockAndUpdate(accessor.west(), AutoRig.block("ae2:energy_acceptor").defaultBlockState());
        for (var at : List.of(accessor.south(), accessor.south().west())) {
            r.level.setBlockAndUpdate(at, cable.defaultBlockState());
            cable.setPlacedBy(r.level, at, cable.defaultBlockState(), null, new ItemStack(cable));
        }
        var bed = rig.upload(BED, tile -> {});
        long[] last = new long[1], used = new long[1], taken = new long[1];
        h.startSequence().thenWaitUntil(() -> {
            h.assertTrue(r.storage.shouldTickBlocksAt(bed.pos), "Room not ticking");
            h.assertTrue(r.core.network().grid() != null && put(rig, 1) == 1, "Waiting for the ME network");
        }).thenExecute(() -> put(rig, 200_000)).thenIdle(40).thenExecute(() -> r.level.removeBlock(rig.drive.getBlockPos().south(), false)).thenIdle(20).thenExecute(() -> {
            h.assertTrue(powered(rig) && rig.count(FE) > 100_000, "It does not run by itself");
            upgrade(r.storage.getBlockEntity(bed.pos), 8);
            bed.surges = SoulBoost.MAX;
            r.room.souls = 1000;
            r.room.upgrades.set(3, new ItemStack(AFSingletons.INDUCTION_CARD));
            h.onEachTick(() -> {
                taken[0] += r.level.getCapability(Capabilities.EnergyStorage.BLOCK, accessor, Direction.UP).receiveEnergy(15_000, false);
                used[0] += since(last[0], bed.drawn);
                last[0] = bed.drawn;
            });
        }).thenIdle(100).thenExecute(() -> used[0] = taken[0] = 0).thenIdle(100).thenExecute(() -> {
            h.assertTrue(powered(rig), "It went dark");
            h.assertTrue(taken[0] == 100 * 15_000 && used[0] > 90 * 15_000, "In 100 ticks the network took " + taken[0] + " FE and the bed " + used[0] + ", with " + rig.count(FE) + " left");
        }).thenSucceed();
    }
    private static boolean powered(AutoRig rig) {
        var grid = rig.r.core.network().grid();
        return grid != null && grid.getEnergyService().isNetworkPowered();
    }

    /** What is left in it is too little for a single harvest, but far from nothing. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void whoRunsDryIsStillTold(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var m = rig.upload(BED, tile -> {});
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.storage.shouldTickBlocksAt(m.pos), "Room not ticking")).thenExecute(() -> {
            upgrade(rig.tile(0), 8);
            m.surges = SoulBoost.MAX;
            r.room.souls = 1000;
            r.room.energy = 200_000;
        }).thenIdle(3).thenExecute(() -> h.assertTrue(!m.flat && r.room.energy > 0, "It has no power, but there is some")).thenIdle(60).thenExecute(() -> {
            int left = battery(r.storage, m.pos).getEnergyStored();
            h.assertTrue(r.room.energy == 0 && left == 200_000 % 3000, "Left are " + left + " FE and " + r.room.energy);
            h.assertTrue(WorkshopPower.capacity(r.room) <= 20_000, "It would still take " + WorkshopPower.capacity(r.room) + " FE from a cable");
            h.assertTrue(m.flat && m.draws == 0 && shown(rig, 0).getInt("power") == left / 200, "Nobody hears that it has no power: " + shown(rig, 0));
        }).thenSucceed();
    }

    /** One block of a crusher does the work, and power goes in by another one. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aCrusherIsFedWhereItsCableGoes(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, RealSite.CRUSHER, r.owner);
        t.crusher(64, false);
        BlockPos[] at = new BlockPos[2];
        long[] given = new long[1];
        int[] most = new int[1];
        h.startSequence().thenIdle(3).thenExecute(() -> {
            t.goesIn(r.core, rig.w, t.at(0, 0, 0));
            MarkTests.out(h, rig.w, t.at(2, 0, 2));
        }).thenWaitUntil(() -> {
            at[0] = Structures.worker(r.storage, t.at(0, 0, 0));
            at[1] = t.at(4, 1, 1);
            h.assertTrue(at[0] != null && r.storage.shouldTickBlocksAt(at[0]), "Room not ticking");
        }).thenExecute(() -> {
            h.assertTrue(!at[0].equals(at[1]), "It is the same one");
            r.core.receiveEnergy(Integer.MAX_VALUE, false);
        }).thenWaitUntil(() -> {
            r.core.receiveEnergy(Integer.MAX_VALUE, false);
            h.assertTrue(lack(r.storage, at[1]) < 1000 && r.room.energy > 30_000, "Waiting for its battery");
        }).thenExecute(() -> {
            t.stored.boost(at[0]).surges = SoulBoost.MAX;
            r.room.souls = 1000;
            given[0] = r.room.energy;
        }).thenExecuteFor(20, () -> {
            most[0] = Math.max(most[0], lack(r.storage, at[1]));
            given[0] += r.core.receiveEnergy(Integer.MAX_VALUE, false);
        }).thenExecute(() -> {
            long used = (given[0] - r.room.energy) / 20;
            h.assertTrue(used > 1000 && most[0] <= used / 20, "It used " + used + " FE a tick, and lacked up to " + most[0] + " at the end of one");
        }).thenSucceed();
    }
    private static int lack(ServerLevel level, BlockPos pos) {
        var battery = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.UP);
        return battery.getMaxEnergyStored() - battery.getEnergyStored();
    }

    /** One of the machines on the page with the patterns. */
    private static CompoundTag shown(AutoRig rig, int machine) {
        return CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(machine);
    }
    /** What has been brought but not used. */
    private static long left(AutoRig rig, boolean network) { return rig.r.room.energy + (network ? rig.count(FE) : 0); }

    @SuppressWarnings("unchecked")
    private static void tick(ServerLevel level, BlockEntity tile) {
        var state = level.getBlockState(tile.getBlockPos());
        ((BlockEntityTicker<BlockEntity>) state.getTicker(level, (BlockEntityType<BlockEntity>) tile.getType())).tick(level, tile.getBlockPos(), state, tile);
    }
    private static IEnergyStorage battery(ServerLevel level, BlockPos pos) {
        return List.of(Direction.values()).stream().map(side -> level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side))
                .filter(side -> side != null && side.receiveEnergy(1000, true) > 0).findFirst().orElseThrow();
    }
    /** Like {@link SurgeTests#serve}, but without any power. */
    static int serve(ServerLevel level, BlockPos pos, Item input, Item output) {
        int made = 0;
        for (var side : Direction.values()) {
            var items = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, side);
            if (items == null) continue;
            for (int i = 0; i < items.getSlots(); i++) {
                var there = items.getStackInSlot(i);
                boolean wanted = there.is(output);
                if (there.isEmpty() || input != null && there.is(input)) continue;
                int taken = items.extractItem(i, 64, false).getCount();
                if (wanted) made += taken;
            }
            if (input != null) ItemHandlerHelper.insertItem(items, new ItemStack(input, 64), false);
        }
        return made;
    }
}
