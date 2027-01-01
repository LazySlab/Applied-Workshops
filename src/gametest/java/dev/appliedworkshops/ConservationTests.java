package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ConservationTests {
    private static final AEItemKey SAND = AEItemKey.of(Items.SAND);
    private static final AEItemKey GLASS = AEItemKey.of(Items.GLASS);

    private static FurnaceBlockEntity furnace(ServerLevel level, BlockPos pos) {
        return (FurnaceBlockEntity) level.getBlockEntity(pos);
    }

    // Produce one actual glass and start the next operation. No world tick runs during the checks.
    private static void smelt(GameTestHelper h, ServerLevel level, BlockPos pos) {
        var tile = furnace(level, pos);
        tile.setItem(0, new ItemStack(Items.SAND, 13));
        tile.setItem(1, new ItemStack(Items.COAL, 3));
        for (int i = 0; i < 211; i++) AbstractFurnaceBlockEntity.serverTick(level, pos, tile.getBlockState(), tile);
        h.assertTrue(tile.countItem(Items.GLASS) == 1 && tile.countItem(Items.SAND) == 12
                && tile.countItem(Items.COAL) == 2 && tile.saveWithoutMetadata(level.registryAccess()).getShort("CookTime") > 0,
                "Expected a working furnace with one real output");
    }

    private static void noDrops(GameTestHelper h, ServerLevel level, BlockPos pos) {
        h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.25)).isEmpty(),
                "Spilled inventory at " + pos);
    }

    private static void checkFurnace(AssetTests.Rig r, Machine m, BlockPos home, boolean stored, CompoundTag before) {
        var here = stored ? r.storage : r.level;
        var at = stored ? m.pos : home;
        var empty = stored ? r.level : r.storage;
        var other = stored ? home : m.pos;
        r.h.assertTrue(empty.isEmptyBlock(other) && empty.getBlockEntity(other) == null
                && r.room.used() == (stored ? 1 : 0) && r.shop.machines.contains(m) == stored,
                "Duplicate block or incorrect index at " + other);
        var tile = furnace(here, at);
        r.h.assertTrue(tile != null && tile.countItem(Items.GLASS) == 1 && tile.countItem(Items.SAND) == 12
                && tile.countItem(Items.COAL) == 2 && before.equals(tile.saveWithoutMetadata(here.registryAccess())),
                "Inventory or progress changed at " + at);
        noDrops(r.h, here, at);
        noDrops(r.h, empty, other);
    }

    @GameTest(template = "empty")
    public static void runningFurnaceSurvivesFortyMovesAndRebindings(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        smelt(h, r.level, r.top);
        var before = furnace(r.level, r.top).saveWithoutMetadata(r.level.registryAccess());
        var core = r.core;
        Machine previous = null;
        for (int i = 0; i < 40; i++) {
            var pos = core.getBlockPos();
            r.ok(MachineMover.upload(core, r.shop, r.owner));
            var m = r.shop.machines.getFirst();
            checkFurnace(r, m, pos.above(), true, before);
            if (previous != null) {
                r.denied(MachineMover.withdraw(core, r.shop, previous, r.owner));
                checkFurnace(r, m, pos.above(), true, before);
            }
            if (i % 5 == 0) {
                var old = core;
                var binding = r.room.binding;
                var next = pos.equals(r.top.below()) ? pos.east(2) : r.top.below();
                var drops = Block.getDrops(core.getBlockState(), r.level, pos, core, r.owner, new ItemStack(Items.DIAMOND_PICKAXE));
                h.assertTrue(drops.size() == 1 && drops.getFirst().is(AppliedWorkshops.CORE.get().asItem()), "Bad core loot");
                r.level.removeBlock(pos, false);
                h.assertTrue(r.room.core == null, "Original core still attached");
                checkFurnace(r, m, pos.above(), true, before);
                if (i % 10 == 0) {
                    core = r.relocate(next, r.owner, drops.getFirst());
                } else {
                    core = r.place(next, r.owner);
                    r.ok(core.recover(r.owner, r.room.id));
                    var stale = r.relocate(pos, r.owner, drops.getFirst());
                    h.assertTrue(stale.room() == null, "Lost core regained access");
                    r.denied(MachineMover.withdraw(stale, r.shop, m, r.owner));
                    r.level.removeBlock(pos, false);
                }
                h.assertTrue(core.room() == r.room && !binding.equals(r.room.binding) && !old.canManage(r.owner),
                        "Core binding did not rotate");
                r.denied(MachineMover.withdraw(old, r.shop, m, r.owner));
                checkFurnace(r, m, pos.above(), true, before);
            }
            var top = core.getBlockPos().above();
            checkFurnace(r, m, top, true, before);
            r.ok(MachineMover.withdraw(core, r.shop, m, r.owner));
            checkFurnace(r, m, top, false, before);
            previous = m;
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void fullCellKeepsInterruptedBatchUntilSpaceReturns(GameTestHelper h) {
        var line = new Line(h);
        var r = line.r;
        var m = r.upload();
        // More than a furnace holds goes in bit by bit.
        var big = PatternDetailsHelper.decodePattern(PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(SAND, 67)), List.of(new GenericStack(GLASS, 67))), h.getLevel());
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            var me = line.me();
            var network = r.core.network();
            var source = network.source();
            long full = me.insert(SAND, 100_000, Actionable.MODULATE, source);
            h.assertTrue(full > 67 && full < 100_000 && me.insert(SAND, 1, Actionable.SIMULATE, source) == 0,
                    "Cell did not fill");
            line.balance(m, true, full, 0, 0, 0);
            // Debit the actual cell before handing the inputs to the provider, not an invented CPU result.
            long taken = me.extract(SAND, 67, Actionable.MODULATE, source);
            h.assertTrue(taken == 67, "Missing batch");
            line.balance(m, true, full - taken, 0, 0, 0);
            var inputs = new KeyCounter();
            inputs.add(SAND, taken);
            h.assertTrue(Routing.push(r.core, r.shop, big, new KeyCounter[] { inputs }), "Partial order refused");
            line.balance(m, true, full - 67, 64, 3, 0);
            h.assertTrue(me.insert(SAND, 67, Actionable.MODULATE, source) == 67, "Could not refill cell");
            line.balance(m, true, full, 64, 3, 0);
            r.level.setBlockAndUpdate(r.top, Blocks.STONE.defaultBlockState());
            r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
            line.balance(m, true, full, 64, 3, 0);
            r.level.removeBlock(r.top, false);
            r.withdraw(m);
            line.balance(m, false, full, 64, 0, 3);
            for (int remaining = 3; remaining >= 0; remaining--) {
                for (int retry = 0; retry < 3; retry++) {
                    Routing.tick(r.core);
                    line.balance(m, false, full, 64, 0, remaining);
                }
                if (remaining > 0) {
                    h.assertTrue(me.extract(SAND, 1, Actionable.MODULATE, source) == 1, "No room freed");
                    line.balance(m, false, full - 1, 64, 0, remaining);
                }
            }
        }).thenSucceed();
    }

    /** With the network full, another order would only make more of what it has no room for. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void leftoversGoBeforeTheNextOrder(GameTestHelper h) {
        var line = new Line(h);
        var r = line.r;
        var m = r.upload();
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            var me = line.me();
            var network = r.core.network();
            long full = me.insert(SAND, 100_000, Actionable.MODULATE, network.source());
            var inputs = new KeyCounter();
            inputs.add(SAND, 4);
            BooleanSupplier order = () -> network.pushPattern(network.getAvailablePatterns().getFirst(), new KeyCounter[] { inputs });
            r.shop.giveBack(SAND, 1);
            Routing.tick(r.core);
            h.assertTrue(!order.getAsBoolean(), "Took an order with leftovers still waiting");
            line.balance(m, true, full, 0, 0, 1);
            h.assertTrue(me.extract(SAND, 1, Actionable.MODULATE, network.source()) == 1, "No room freed");
            Routing.tick(r.core);
            line.balance(m, true, full, 0, 0, 0);
            h.assertTrue(order.getAsBoolean(), "Order refused for good");
            line.balance(m, true, full, 4, 0, 0);
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void cachedPortRejectsRealOutputAfterSlotReuse(GameTestHelper h) {
        var line = new Line(h);
        var r = line.r;
        var first = r.upload();
        // Keep this chunk assigned to the room while the first slot is free.
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        var anchor = r.shop.machines.getLast();
        h.startSequence().thenWaitUntil(line::ready).thenExecute(() -> {
            smelt(h, r.storage, first.pos);
            var tile = furnace(r.storage, first.pos);
            var output = tile.removeItem(2, 1);
            var cached = line.port(first);
            h.assertTrue(cached.insertItem(0, output, true).isEmpty(), "Live port rejected simulation");
            line.glass(first.pos, first, anchor, output, 0);
            r.shop.faces[5] = 0;
            line.reject(cached, output);
            line.glass(first.pos, first, anchor, output, 0);
            r.shop.faces[5] = 2;
            r.ok(MachineMover.withdraw(r.core, r.shop, first, r.owner));
            line.reject(cached, output);
            line.glass(first.pos, null, anchor, output, 0);
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
            var replacement = r.shop.machines.getLast();
            h.assertTrue(replacement.pos.equals(first.pos) && !replacement.id.equals(first.id), "Slot not reused");
            var live = line.port(replacement);
            h.assertTrue(live != cached && live.insertItem(0, output, true).isEmpty(), "Replacement port not live");
            line.reject(cached, output);
            line.glass(first.pos, replacement, anchor, output, 0);
            output = live.insertItem(0, output, false);
            line.glass(first.pos, replacement, anchor, output, 1);
            Routing.tick(r.core);
            line.glass(first.pos, replacement, anchor, output, 1);
            r.ok(MachineMover.withdraw(r.core, r.shop, anchor, r.owner));
            h.assertTrue(furnace(r.level, r.top).isEmpty(), "Anchor received resources");
            r.level.removeBlock(r.top, false);
            r.withdraw(replacement);
        }).thenSucceed();
    }

    private static final class Line {
        final AssetTests.Rig r;
        final DriveBlockEntity drive;

        Line(GameTestHelper h) {
            r = new AssetTests.Rig(h);
            r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem()));
            r.act("provider", 0, 1);
            r.owner.containerMenu.setCarried(PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(SAND, 4)), List.of(new GenericStack(GLASS, 4))));
            r.act("pattern", 0, 0);
            Arrays.fill(r.shop.faces, 0);
            r.shop.faces[4] = 1;
            r.shop.faces[5] = 2;
            var pos = r.core.getBlockPos().east();
            r.level.setBlockAndUpdate(pos.south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            r.level.setBlockAndUpdate(pos, AEBlocks.DRIVE.block().defaultBlockState());
            drive = (DriveBlockEntity) r.level.getBlockEntity(pos);
            drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
            r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        }

        MEStorage me() {
            var grid = r.core.network().grid();
            r.h.assertTrue(grid != null && drive.getMainNode().isActive() && drive.getMainNode().getGrid() == grid,
                    "Waiting for drive");
            return grid.getStorageService().getInventory();
        }

        void ready() {
            var network = r.core.network();
            r.h.assertTrue(r.shop.online && !network.isBusy() && network.getAvailablePatterns().size() == 1
                    && me().insert(SAND, 4, Actionable.SIMULATE, network.source()) == 4, "Waiting for network");
        }

        void balance(Machine m, boolean stored, long cell, int input, int pending, int refund) {
            var w = r.shop;
            var tile = stored ? furnace(r.storage, m.pos) : furnace(r.level, r.top);
            r.h.assertTrue(r.room.used() == (stored ? 1 : 0) && w.machines.contains(m) == stored
                    && (stored ? r.level.getBlockEntity(r.top) == null : r.storage.isEmptyBlock(m.pos))
                    && tile.countItem(Items.SAND) == input && tile.getItem(1).isEmpty() && tile.getItem(2).isEmpty()
                    && me().getAvailableStacks().get(SAND) == cell && me().getAvailableStacks().get(GLASS) == 0
                    && m.pending.equals(pending == 0 ? List.of() : List.of(new GenericStack(SAND, pending)))
                    && (refund == 0 ? w.remainders.isEmpty() : w.remainders.equals(List.of(new GenericStack(SAND, refund)))),
                    "Expected ME=" + cell + ", input=" + input + ", pending=" + pending + ", refund=" + refund);
            noDrops(r.h, r.storage, m.pos);
            noDrops(r.h, r.level, r.top);
        }

        IItemHandler port(Machine m) {
            var port = r.storage.getCapability(Capabilities.ItemHandler.BLOCK, m.pos.below(), Direction.UP);
            r.h.assertTrue(port != null, "No bottom port");
            return port;
        }

        void reject(IItemHandler port, ItemStack output) {
            r.h.assertTrue(ItemStack.matches(output, port.insertItem(0, output, true))
                    && ItemStack.matches(output, port.insertItem(0, output, false)), "Stale or disabled port accepted glass");
        }

        void glass(BlockPos firstSlot, Machine m, Machine anchor, ItemStack held, int cell) {
            var tile = m == null ? furnace(r.level, r.top) : furnace(r.storage, m.pos);
            var stacks = me().getAvailableStacks();
            r.h.assertTrue(r.room.used() == (m == null ? 1 : 2) && r.shop.machines.contains(anchor)
                    && (m == null ? r.storage.isEmptyBlock(firstSlot) : r.level.isEmptyBlock(r.top) && r.shop.machines.contains(m))
                    && furnace(r.storage, anchor.pos).isEmpty() && tile.countItem(Items.SAND) == 12
                    && tile.countItem(Items.COAL) == 2 && tile.getItem(2).isEmpty()
                    && stacks.get(GLASS) == cell && stacks.get(SAND) == 0 && stacks.get(AEItemKey.of(Items.COAL)) == 0
                    && (cell == 0 ? held.is(Items.GLASS) && held.getCount() == 1 : held.isEmpty())
                    && r.shop.pending().isEmpty() && r.shop.remainders.isEmpty(), "Glass lost or duplicated; expected ME=" + cell);
            noDrops(r.h, r.storage, firstSlot);
            noDrops(r.h, r.level, r.top);
        }
    }
}
