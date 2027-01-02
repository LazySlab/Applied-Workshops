package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEItems;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Items that machines throw out in the rooms, where there is no floor and nobody to pick them up. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class LooseItemsTests {
    /** A crusher with nothing in front of it. Every dust reaches the network, once, even if that is full for a while. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void crusherWithoutContainer(GameTestHelper h) {
        var rig = new ResourceTests.Rig(h, "minecraft:furnace", List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)), AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(5, 3, 3), rig.owner);
        var work = t.crusher(12, false);
        DriveBlockEntity drive = (DriveBlockEntity) h.getBlockEntity(ResourceTests.Rig.DRIVE);
        var cell = new ItemStack[1];
        Runnable nothingLost = () -> h.assertTrue(dust(rig) + waiting(rig.w) + t.lying(stack -> true) <= 12, "More dust than iron went in");
        h.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            t.goesIn(rig.core, rig.w);
            h.onEachTick(work.feed());
            h.onEachTick(nothingLost);
        }).thenWaitUntil(() -> h.assertTrue(dust(rig) >= 4, "Waiting for dust in the network")).thenExecute(() -> {
            cell[0] = drive.getInternalInventory().extractItem(0, 1, false);
            h.assertTrue(!cell[0].isEmpty(), "No cell to take away");
        }).thenWaitUntil(() -> h.assertTrue(waiting(rig.w) >= 3 && rig.w.remainders.size() == 1, "Waiting for dust that finds no room: " + rig.w.remainders))
                .thenExecute(() -> drive.getInternalInventory().setItemDirect(0, cell[0]))
                .thenWaitUntil(() -> h.assertTrue(dust(rig) == 12, "Only " + dust(rig) + " of 12 in the network"))
                .thenIdle(100).thenExecute(() -> h.assertTrue(dust(rig) == 12 && rig.w.remainders.isEmpty() && t.lying(stack -> true) == 0,
                        "Dust lost or doubled: " + dust(rig) + ", " + rig.w.remainders)).thenSucceed();
    }

    private static long dust(ResourceTests.Rig rig) {
        long found = 0;
        for (var stack : rig.storage().getAvailableStacks()) if (dust(stack.getKey())) found += stack.getLongValue();
        return found;
    }
    private static long waiting(Workshop w) { return w.remainders.stream().filter(stack -> dust(stack.what())).mapToLong(GenericStack::amount).sum(); }
    private static boolean dust(AEKey key) { return key instanceof AEItemKey item && item.toStack().is(RealSite.IRON_DUST); }

    /** Belts carry real items, so those stay. What lies on the floor or on a chest or falls out of the installation does not. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void beltsKeepTheirs(GameTestHelper h) throws CommandSyntaxException {
        var r = new AssetTests.Rig(h);
        var t = new Inside(h, new Vec3i(5, 2, 1), r.owner);
        var belt = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), "immersiveengineering:conveyor_basic[facing=east]", false).blockState();
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, belt);
        t.set(2, 0, 0, RealSite.STONE); // Where the belt ends and jams.
        t.set(3, 0, 0, RealSite.STONE);
        t.set(4, 0, 0, Blocks.CHEST.defaultBlockState());
        t.goesIn(r.core, r.shop);
        Runnable belted = () -> h.assertTrue(t.lying(stack -> stack.is(Items.APPLE)) == 1 && t.given(r.shop, Items.APPLE) == 0, "Took the apple off the belt at " + h.getTick() + ", given " + r.shop.remainders + ", still there " + t.rooms.getEntitiesOfClass(ItemEntity.class, AABB.of(t.stored.box()).inflate(8, 200, 8)));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(t.rooms.isPositionEntityTicking(t.stored.pos), "Its chunk does not run yet")).thenExecute(() -> {
            t.drop(0.5, 0.5, Items.APPLE);
            t.drop(3.5, 1.1, Items.BREAD);
            t.drop(-0.5, 0.5, Items.CARROT);
            t.drop(2.5, -1.5, Items.CARROT);
            t.drop(4.5, 0.9, Items.POTATO).lifespan = 100; // Belts make their items last longer by themselves.
            t.drop(4.5, 1.2, Items.BEETROOT); // Onto the lid.
        }).thenIdle(45).thenExecute(() -> {
            belted.run();
            h.assertTrue(t.given(r.shop, Items.CARROT) == 2 && r.shop.remainders.size() == 1, "Lost what fell out: " + r.shop.remainders);
            for (Item item : List.of(Items.BREAD, Items.POTATO, Items.BEETROOT)) h.assertTrue(t.lying(stack -> stack.is(item)) == 1, "Gave belts and hoppers no time for the " + item);
        }).thenIdle(120).thenExecute(() -> {
            belted.run();
            for (Item item : List.of(Items.BREAD, Items.POTATO, Items.BEETROOT)) h.assertTrue(t.given(r.shop, item) == 1, "Let it rot: " + item + ", given " + r.shop.remainders);
            r.ok(AreaMover.putBack(r.core, r.shop, t.stored, r.owner));
            h.assertTrue(t.given(r.shop, Items.APPLE) == 1 && t.lying(stack -> true) == 0, "Left the apple behind");
        }).thenSucceed();
    }

    /** Single machines have no floor either. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nextToASingleMachine(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.barrel();
        var m = r.upload();
        var item = new ItemEntity(r.storage, m.pos.getX() + 0.5, m.pos.getY() + 1.5, m.pos.getZ() + 0.5, new ItemStack(Items.EMERALD, 7));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.storage.isPositionEntityTicking(m.pos), "Its chunk does not run yet"))
                .thenExecute(() -> r.storage.addFreshEntity(item)).thenIdle(25).thenExecute(() -> h.assertTrue(item.isRemoved()
                && r.shop.remainders.equals(List.of(new GenericStack(AEItemKey.of(Items.EMERALD), 7))), "Not collected: " + r.shop.remainders)).thenSucceed();
    }

    /** For a few seconds, cane is two high, and the upper one is outside of the box. It reaches the network once, wherever the bed goes. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void caneAboveTheBox(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var cane = AEItemKey.of(Items.SUGAR_CANE);
        var t = new Inside(h, new Vec3i(1, 2, 1), r.owner);
        t.put(0, 0, 0, "industrialforegoing:hydroponic_bed");
        t.put(0, 1, 0, "minecraft:sugar_cane");
        Runnable grow = () -> t.set(0, 2, 0, Blocks.SUGAR_CANE.defaultBlockState());
        h.startSequence().thenWaitUntil(() -> rig.online(cane)).thenExecute(() -> {
            t.goesIn(r.core, rig.w);
            grow.run();
            t.home.setBlockAndUpdate(t.origin, RealSite.STONE);
            h.assertTrue(AreaMover.putBack(r.core, rig.w, t.stored, r.owner) != null && t.level().getBlockState(t.at(0, 2, 0)).is(Blocks.SUGAR_CANE), "Cut it although the bed stays");
            t.home.removeBlock(t.origin, false);
            t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
            h.assertTrue(t.home.getBlockState(t.origin.above()).is(Blocks.SUGAR_CANE) && t.home.isEmptyBlock(t.origin.above(2)), "The bed came home without its cane, or with more");
        }).thenWaitUntil(() -> h.assertTrue(rig.count(cane) == 1, "Waiting for the cane")).thenExecute(() -> {
            t.goesIn(r.core, rig.w);
            grow.run();
            t.leaves(rig.w, () -> AreaMover.place(r.core, rig.w, t.stored, r.owner, t.origin.east(3)));
            h.assertTrue(t.home.getBlockState(t.origin.offset(3, 1, 0)).is(Blocks.SUGAR_CANE) && t.home.isEmptyBlock(t.origin.offset(3, 2, 0)), "Not at the new place");
        }).thenWaitUntil(() -> h.assertTrue(rig.count(cane) == 2, "Waiting for the cane")).thenIdle(40)
                .thenExecute(() -> h.assertTrue(rig.count(cane) == 2 && rig.w.remainders.isEmpty(), "Doubled: " + rig.count(cane) + ", " + rig.w.remainders)).thenSucceed();
    }

    /** A sapling that became a tree in there. Its lowest log is in the box and goes home. The rest waits until the network has room for it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void treeAroundTheBox(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var log = AEItemKey.of(Items.BIRCH_LOG);
        var t = new Inside(h, new Vec3i(1, 2, 1), r.owner);
        t.set(0, 0, 0, Blocks.DIRT.defaultBlockState());
        t.set(0, 1, 0, Blocks.BIRCH_SAPLING.defaultBlockState().setValue(SaplingBlock.STAGE, 1));
        var cell = new ItemStack[1];
        var logs = new AtomicLong();
        h.startSequence().thenWaitUntil(() -> rig.online(log)).thenExecute(() -> {
            t.goesIn(r.core, rig.w);
            BlockPos at = t.at(0, 1, 0);
            ((SaplingBlock) Blocks.BIRCH_SAPLING).advanceTree(t.rooms, at, t.rooms.getBlockState(at), t.rooms.random);
            logs.set(BlockPos.betweenClosedStream(at.offset(-8, 1, -8), at.offset(8, 16, 8)).filter(pos -> t.rooms.getBlockState(pos).is(Blocks.BIRCH_LOG)).count());
            h.assertTrue(t.rooms.getBlockState(at).is(Blocks.BIRCH_LOG) && logs.get() > 2, "No tree: " + logs);
            cell[0] = rig.drive.getInternalInventory().extractItem(0, 1, false);
        }).thenIdle(2).thenExecute(() -> {
            t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
            h.assertTrue(t.home.getBlockState(t.origin.above()).is(Blocks.BIRCH_LOG), "Its lowest log did not go home");
        }).thenIdle(40).thenExecute(() -> {
            h.assertTrue(t.given(rig.w, Items.BIRCH_LOG) == logs.get(), logs + " logs, but kept " + rig.w.remainders);
            rig.drive.getInternalInventory().setItemDirect(0, cell[0]);
        }).thenWaitUntil(() -> h.assertTrue(rig.w.remainders.isEmpty(), "Waiting for " + rig.w.remainders)).thenIdle(40)
                .thenExecute(() -> h.assertTrue(rig.count(log) == logs.get() && rig.w.remainders.isEmpty(), logs + " logs became " + rig.count(log))).thenSucceed();
    }

    /** It is on its way to the network by way of the workshop that its set is in now. The old one, empty since then, may be gone. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void theBeltHasGoneToAnotherWorkshop(GameTestHelper h) throws CommandSyntaxException {
        var r = new AssetTests.Rig(h);
        var t = new Inside(h, new Vec3i(5, 2, 1), r.owner);
        var belt = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), "immersiveengineering:conveyor_basic[facing=east]", false).blockState();
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, belt);
        for (int x = 2; x < 4; x++) t.set(x, 0, 0, RealSite.STONE);
        t.set(4, 0, 0, Blocks.CHEST.defaultBlockState());
        t.goesIn(r.core, r.shop);
        var second = new Workshop("Second");
        r.room.workshops.add(second);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(t.rooms.isPositionEntityTicking(t.stored.pos), "Its chunk does not run yet"))
                .thenExecute(() -> t.drop(0.5, 0.5, Items.APPLE)).thenIdle(60).thenExecute(() -> {
            h.assertTrue(t.lying(stack -> stack.is(Items.APPLE)) == 1 && r.shop.remainders.isEmpty(), "The apple should lie on the belt");
            r.ok(CoreActions.execute(r.owner, r.core, "adopt", second.id, 0, 0, t.stored.id.toString()));
            r.ok(CoreActions.execute(r.owner, r.core, "delete", r.shop.id, 0, 0, ""));
        }).thenIdle(20).thenExecute(() -> {
            r.ok(AreaMover.putBack(r.core, second, t.stored, r.owner));
            long given = t.given(second, Items.APPLE), lying = t.lying(stack -> true);
            h.assertTrue(given + lying == 1, given + " on the way to the network, " + lying + " lying about, " + t.given(r.shop, Items.APPLE) + " with the workshop that is gone");
        }).thenSucceed();
    }

    static final class Inside extends RealSite {
        Machine stored;

        Inside(GameTestHelper h, Vec3i size, ServerPlayer owner) { super(h, h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), size, owner); }

        @Override ServerLevel level() { return stored == null ? home : rooms; }
        @Override BlockPos corner() { return stored == null ? origin : stored.pos; }

        void goesIn(CoreBlockEntity core, Workshop w) { goesIn(core, w, origin); }

        void goesIn(CoreBlockEntity core, Workshop w, BlockPos main) {
            Component error = AreaMover.store(core, w, new Selection(home.dimension(), box(), main), player);
            h.assertTrue(error == null, "Not stored: " + error);
            stored = w.machines.get(w.machines.size() - 1);
            // A tick here can be far shorter than it takes to load what is around it, and a set only has so many of them to come together.
            for (var chunk : stored.chunks()) ChunkPos.rangeClosed(chunk, 2).forEach(near -> rooms.getChunk(near.x, near.z));
        }

        void leaves(Workshop w, Supplier<Component> way) {
            BlockPos was = stored.pos;
            Component error = way.get();
            h.assertTrue(error == null && w.machines.isEmpty(), "Still there: " + error);
            stored = null;
            h.assertTrue(cleared(rooms, was), "Something is left around " + was);
        }

        ItemEntity drop(double x, double y, Item item) {
            var entity = new ItemEntity(rooms, stored.pos.getX() + x, stored.pos.getY() + y, stored.pos.getZ() + 0.5, new ItemStack(item), 0, 0, 0);
            rooms.addFreshEntity(entity);
            return entity;
        }

        /** Anywhere below or around it. */
        int lying(Predicate<ItemStack> wanted) {
            if (stored == null) return 0;
            var all = AABB.of(stored.box()).inflate(8, 200, 8);
            return rooms.getEntitiesOfClass(ItemEntity.class, all, item -> wanted.test(item.getItem())).stream().mapToInt(item -> item.getItem().getCount()).sum();
        }

        long given(Workshop w, Item item) {
            return w.remainders.stream().filter(stack -> stack.what().equals(AEItemKey.of(item))).mapToLong(GenericStack::amount).sum();
        }
    }
}
