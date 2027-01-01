package dev.appliedworkshops;

import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.config.CondenserOutput;
import appeng.api.config.Settings;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.misc.CondenserBlockEntity;
import appeng.core.definitions.AEItems;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import blusunrize.immersiveengineering.common.blocks.multiblocks.logic.CrusherLogic;
import blusunrize.immersiveengineering.common.blocks.multiblocks.process.MultiblockProcessInWorld;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

/** Some machines take whatever they get and never show it again: into a long queue, or into nothing. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class UnseenTests {
    private static final AEItemKey STONE = AEItemKey.of(Items.COBBLESTONE), GRAVEL = AEItemKey.of(Items.GRAVEL);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);

    /** The queue has room for all there is. It used to go in as a single stack, which nobody could save or even look at. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void longQueue(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var t = crusher(rig, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(STONE, 200_000);
            goesIn(t, rig.r.core, rig.w);
        }).thenIdle(100).thenExecute(() -> {
            h.assertTrue(rig.count(STONE) == 200_000 - 64 && queue(t).equals(List.of(64)), "Left " + rig.count(STONE) + ", queue " + queue(t));
            rig.r.ok(AreaMover.putBack(rig.r.core, rig.w, t.stored, t.player));
            t.stored = null;
            h.assertTrue(queue(t).equals(List.of(64)), "Came back with " + queue(t));
        }).thenSucceed();
    }

    /** Counts what is in there. After a restart nobody remembers why, and finds out with one more. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void keepsWhatItIsTold(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var t = crusher(rig, 100);
        int[] restarts = {0};
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(STONE, 10_000);
            goesIn(t, rig.r.core, rig.w);
            h.onEachTick(() -> h.assertTrue(sum(t) <= 100 + restarts[0], "Holds " + sum(t)));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(GRAVEL) >= 4, "Waiting for gravel")).thenExecute(() -> {
            t.stored.unseen.clear();
            restarts[0]++;
        })
                .thenWaitUntil(() -> h.assertTrue(rig.count(GRAVEL) >= 8 && sum(t) >= 98, "Not filled up again: " + sum(t))).thenSucceed();
    }

    /** Never full. After one to find that out it gets a stack, or as many buckets, and more only as it keeps eating. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void trashCan(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        rig.feed(0, 0, STONE, 0);
        rig.feed(1, 0, WATER, 0);
        var can = InsideFirstTests.sideBySide(rig, "ae2:condenser").get(0).getBlockPos();
        in(h, rig.w, can);
        out(h, rig.w, can);
        h.startSequence().thenWaitUntil(() -> rig.online(WATER)).thenExecute(() -> {
            rig.stock(STONE, 100_000);
            rig.stock(WATER, 100_000_000);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(STONE) < 100_000 && rig.count(WATER) < 100_000_000, "Waiting for the first one")).thenIdle(15).thenExecute(() -> h.assertTrue(rig.count(STONE) == 100_000 - 65 && rig.count(WATER) == 100_000_000 - 64_001,
                "Gone at once: " + (100_000 - rig.count(STONE)) + " stones and " + (100_000_000 - rig.count(WATER)) + " mB")).thenSucceed();
    }

    /** A condenser needs a quarter of a million items. At a stack a second that would take more than an hour. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void singularity(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        rig.feed(0, 0, STONE, 0);
        var condenser = (CondenserBlockEntity) InsideFirstTests.sideBySide(rig, "ae2:condenser").get(0);
        condenser.getInternalInventory().setItemDirect(2, AEItems.CELL_COMPONENT_64K.stack());
        condenser.getConfigManager().putSetting(Settings.CONDENSER_OUTPUT, CondenserOutput.SINGULARITY);
        in(h, rig.w, condenser.getBlockPos());
        out(h, rig.w, condenser.getBlockPos());
        long[] since = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(STONE, 256_000);
            since[0] = h.getTick();
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(AEItems.SINGULARITY)) == 1, "Waiting for the singularity, stones left: " + rig.count(STONE)))
                .thenExecute(() -> h.assertTrue(h.getTick() - since[0] < 2400, "Took " + (h.getTick() - since[0]) + " ticks")).thenSucceed();
    }

    /** Eats everything at once for some seconds, and then no more. From there on, one stack is enough again. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void slowsDown(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var one = new Vec3i(1, 1, 1);
        var at = rig.ground(one);
        rig.put(at, 0, 0, 0, Blocks.ENCHANTING_TABLE.defaultBlockState());
        var pit = new Pit(rig.r.storage.getBlockEntity(at));
        Tanks.lend(at, pit);
        rig.feed(0, 0, STONE, 0);
        boolean[] fast = {true};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(STONE, 200_000);
            rig.install(at, one, BlockPos.ZERO);
            in(h, rig.w, at);
            out(h, rig.w, at);
            h.onEachTick(() -> {
                if (fast[0]) pit.clear();
            });
        }).thenIdle(100).thenExecute(() -> fast[0] = false).thenIdle(45).thenExecute(() -> {
            h.assertTrue(pit.sum() >= 512, "Never got more than " + pit.sum());
            pit.clear();
            pit.insertItem(0, STONE.toStack(10), false);
        }).thenIdle(45).thenExecute(() -> h.assertTrue(pit.sum() == 64, "Filled up to " + pit.sum())).thenSucceed();
    }

    /** Takes any stack, shows nothing, and only writes down what waits in there. */
    private record Pit(BlockEntity table) implements IItemHandler {
        private ListTag queue() { return table.getPersistentData().getList("queue", Tag.TAG_COMPOUND); }
        int sum() { return queue().stream().mapToInt(stack -> ItemStack.of((CompoundTag) stack).getCount()).sum(); }
        void clear() { table.getPersistentData().remove("queue"); }
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int slot) { return ItemStack.EMPTY; }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (simulate) return ItemStack.EMPTY;
            var queue = queue();
            queue.add(stack.save(new CompoundTag()));
            table.getPersistentData().put("queue", queue);
            return ItemStack.EMPTY;
        }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int slot) { return 64; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return true; }
    }

    /** Shows what it holds, but when it is full, all the rest is gone. That has to show before there is nothing left. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void overflows(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        var one = new Vec3i(1, 1, 1);
        var at = rig.ground(one);
        rig.put(at, 0, 0, 0, Blocks.ENCHANTING_TABLE.defaultBlockState());
        new Tanks(drained -> Tanks.IN) {
            @Override public int fill(FluidStack stack, FluidAction action) {
                super.fill(stack, action);
                return stack.getAmount();
            }
        }.connect(rig.r.storage, at);
        rig.feed(0, 0, WATER, 0);
        rig.install(at, one, BlockPos.ZERO);
        in(h, rig.w, at);
        out(h, rig.w, at);
        h.startSequence().thenWaitUntil(() -> rig.online(WATER)).thenExecute(() -> rig.stock(WATER, 100_000_000)).thenWaitUntil(() -> h.assertTrue(rig.count(WATER) < 100_000_000, "Waiting for the first one")).thenIdle(10).thenExecute(() -> {
            long lost = 100_000_000 - rig.count(WATER);
            h.assertTrue(lost > 1000 && lost < 4 * 64_000, "Lost " + lost + " mB");
        }).thenSucceed();
    }

    /** Nobody gets to see first what becomes of a single drop. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void itTakesWholeBuckets(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.FLUID_CELL_64K.stack());
        var two = new Vec3i(2, 1, 1);
        var at = rig.ground(two);
        rig.put(at, 0, 0, 0, Blocks.ENCHANTING_TABLE.defaultBlockState());
        rig.put(at, 1, 0, 0, Blocks.CHEST.defaultBlockState());
        var pot = new Tanks(drained -> Tanks.IN) {
            @Override public int fill(FluidStack stack, FluidAction action) { return stack.getAmount() < 1000 ? 0 : super.fill(new FluidStack(stack, 1000), action); }
        };
        pot.connect(rig.r.storage, at);
        rig.install(at, two, BlockPos.ZERO);
        in(h, rig.w, at);
        out(h, rig.w, at.east());
        rig.feed(0, -1, WATER, 0);
        h.startSequence().thenWaitUntil(() -> rig.online(WATER)).thenExecute(() -> rig.stock(WATER, 5000))
                .thenWaitUntil(() -> h.assertTrue(pot.amount(Tanks.IN) == 1000 && rig.count(WATER) == 4000, "It is still empty, with " + rig.count(WATER) + " mB in the network")).thenSucceed();
    }

    /** What the processor hands over at once is two stacks for the machine all the same. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void ordersComeInStacks(GameTestHelper h) {
        var rig = new ResourceTests.Rig(h, "minecraft:furnace", List.of(new GenericStack(STONE, 128)), List.of(new GenericStack(GRAVEL, 128)), AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, RealSite.CRUSHER, rig.owner);
        t.crusher(0, false);
        new ItemCpuOrder(rig).start(() -> goesIn(t, rig.core, rig.w)).thenWaitUntil(() -> h.assertTrue(!queue(t).isEmpty(), "Waiting for the stone"))
                .thenExecute(() -> h.assertTrue(queue(t).equals(List.of(64, 64)), "Got " + queue(t))).thenSucceed();
    }

    /** Contents that cannot be written down would be gone if we moved them. So the machine stays, and says why. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void tooMuchToSave(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.barrel();
        var barrel = (Container) r.level.getBlockEntity(r.top);
        barrel.setItem(0, new ItemStack(Items.APPLE, 9));
        barrel.getItem(0).setCount(200);
        refused(h, MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(barrel == r.level.getBlockEntity(r.top) && barrel.getItem(0).getCount() == 200 && r.room.used() == 0, "It did not stay outside");
        barrel.getItem(0).setCount(9);
        var m = r.upload();
        var inside = (Container) r.storage.getBlockEntity(m.pos);
        inside.getItem(0).setCount(200);
        MachineContents.describe(new CompoundTag(), r.storage, m);
        refused(h, MachineMover.withdraw(r.core, r.shop, m, r.owner));
        h.assertTrue(inside == r.storage.getBlockEntity(m.pos) && inside.getItem(0).getCount() == 200 && r.shop.machines.contains(m), "It did not stay inside");
        // Nor may one of them take the "+" away from all others.
        r.level.setBlockAndUpdate(r.top, AutoRig.block("productivebees:centrifuge").defaultBlockState());
        var centrifuge = r.level.getBlockEntity(r.top);
        var icon = new ItemStack(centrifuge.getBlockState().getBlock());
        var slots = Caps.at(r.level, ForgeCapabilities.ITEM_HANDLER, r.top, Direction.UP);
        ItemHandlerHelper.insertItem(slots, new ItemStack(Items.HONEYCOMB, 9), false);
        var combs = IntStream.range(0, slots.getSlots()).mapToObj(slots::getStackInSlot).filter(stack -> !stack.isEmpty()).findFirst().orElseThrow();
        combs.setCount(200);
        h.assertTrue(MachineCopy.of(centrifuge, icon) == null, "Would copy what it cannot read");
        combs.setCount(9);
        h.assertTrue(MachineCopy.of(centrifuge, icon) != null, "Does not know any centrifuge any more");
        // This one never has anything in it that a second one would need as well.
        r.level.setBlockAndUpdate(r.top, AutoRig.block("productivebees:bottler").defaultBlockState());
        h.assertTrue(MachineCopy.of(r.level.getBlockEntity(r.top), new ItemStack(AutoRig.block("productivebees:bottler"))) != null, "Does not know any bottler");
        r.level.removeBlock(r.top, false);
        inside.getItem(0).setCount(9);
        r.withdraw(m);
        h.assertTrue(((Container) r.level.getBlockEntity(r.top)).getItem(0).getCount() == 9, "Lost some in the end");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void tooMuchToSaveInASet(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        var t = new Inside(h, RealSite.CRUSHER, r.owner);
        t.crusher(0, false);
        var all = new Selection(t.home.dimension(), t.box(), t.origin);
        overfill(t);
        var verdict = AreaRules.check(t.home, all, t.player);
        h.assertTrue(verdict.bad().equals(List.of(t.at(2, 1, 1))), "Does not point at the crusher: " + verdict);
        refused(h, verdict.reason());
        refused(h, AreaMover.store(r.core, r.shop, all, t.player));
        h.assertTrue(sum(t) == 200 && r.room.used() == 0, "It did not stay outside: " + queue(t));
        waiting(t).forEach(stack -> stack.setCount(1));
        t.goesIn(r.core, r.shop);
        overfill(t);
        MachineContents.describe(new CompoundTag(), t.rooms, t.stored);
        refused(h, AreaMover.putBack(r.core, r.shop, t.stored, t.player));
        h.assertTrue(sum(t) == 200 && r.shop.machines.contains(t.stored)
                && Caps.at(t.rooms, ForgeCapabilities.ITEM_HANDLER, t.at(2, 3, 1), Direction.DOWN) != null, "It did not stay inside, ports and all: " + queue(t));
        h.succeed();
    }

    private static void refused(GameTestHelper h, Component reason) {
        h.assertTrue(reason != null && reason.toString().contains("message.appliedworkshops.unreadable"), "Not refused for that reason: " + reason);
    }

    /** Taken in through the core, and told to keep some stone. */
    private static Inside crusher(AutoRig rig, long amount) {
        var t = new Inside(rig.h, RealSite.CRUSHER, rig.r.owner);
        t.crusher(0, false);
        rig.feed(0, 0, STONE, amount);
        return t;
    }

    /** The stone goes in on top. What comes of it falls on the ground, but the player has to name a side for it all the same. */
    private static void goesIn(Inside t, CoreBlockEntity core, Workshop w) {
        t.goesIn(core, w);
        in(t.h, w, t.at(2, 2, 1));
        out(t.h, w, t.at(2, 0, 2));
    }

    /** It never puts that many together by itself. */
    private static void overfill(RealSite t) {
        t.h.assertTrue(t.cap(ForgeCapabilities.ITEM_HANDLER, 2, 2, 1, Direction.UP).insertItem(0, STONE.toStack(), false).isEmpty(), "It takes no stone");
        waiting(t).get(0).setCount(200);
    }

    private static int sum(RealSite t) { return queue(t).stream().mapToInt(Integer::intValue).sum(); }
    private static List<Integer> queue(RealSite t) { return waiting(t).stream().map(ItemStack::getCount).toList(); }

    /** What waits to be crushed, stack by stack. */
    private static List<ItemStack> waiting(RealSite t) {
        return state(t).getProcessQueue().stream().flatMap(process -> ((MultiblockProcessInWorld<?>) process).inputItems.stream()).toList();
    }

    private static CrusherLogic.State state(RealSite t) {
        return (CrusherLogic.State) ((IMultiblockBE<?>) t.level().getBlockEntity(t.at(2, 1, 1))).getHelper().getState();
    }
}
