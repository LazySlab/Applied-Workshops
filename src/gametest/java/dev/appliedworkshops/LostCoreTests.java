package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.AssetTests.Rig;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Chunks are on disk within seconds. If the index was older when the power failed, it knows nothing of a new core, or has one
 * where it no longer stands. Every room still has to be within reach of its owner, and of nobody else.
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class LostCoreTests {
    /** With the core in a bag, or lost along with it. */
    @GameTest(template = "empty")
    public static void takenAwayBeforeACrash(GameTestHelper h) {
        var r = new Rig(h);
        var cargo = r.barrel();
        Machine m = r.upload();
        Runnable index = index(r);
        ItemStack key = pickUp(r, r.core);
        index.run();
        var again = r.relocate(r.top.below().west(2), r.owner, key);
        h.assertTrue(again.room() == r.room, "Its key does not work any more");
        pickUp(r, again);
        index.run();
        var fresh = r.relocate(r.top.below().east(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        recover(r, fresh, r.room, true);
        r.ok(MachineMover.withdraw(fresh, r.shop, m, r.owner));
        r.checkBarrel(r.level, fresh.getBlockPos().above(), cargo);
        h.succeed();
    }

    /** As with everything from AE2: a wrench, sneaking, and it is in his bag, with nothing on the ground. */
    @GameTest(template = "empty")
    public static void takenApartWithAWrench(GameTestHelper h) {
        var r = new Rig(h);
        var cargo = r.barrel();
        Machine m = r.upload();
        BlockPos at = r.core.getBlockPos();
        var wrench = AEItems.CERTUS_QUARTZ_WRENCH.stack();
        r.owner.setItemInHand(InteractionHand.MAIN_HAND, wrench);
        r.owner.moveTo(Vec3.atBottomCenterOf(at.south(2)));
        Runnable use = () -> r.owner.gameMode.useItemOn(r.owner, r.level, r.owner.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(at), Direction.SOUTH, at, false));
        use.run();
        h.assertTrue(r.level.getBlockEntity(at) == r.core && r.room.core != null, "It is only for those who sneak");
        r.owner.setShiftKeyDown(true);
        use.run();
        h.assertTrue(r.level.isEmptyBlock(at) && r.room.core == null, "It is still there");
        var bag = r.owner.getInventory();
        int slot = IntStream.range(0, bag.getContainerSize()).filter(i -> bag.getItem(i).is(AppliedWorkshops.CORE.get().asItem())).findFirst().orElse(-1);
        h.assertTrue(slot >= 0 && r.level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(3)).isEmpty() && r.owner.getMainHandItem() == wrench, "It is not in his bag");
        var again = r.relocate(r.top.below().west(2), r.owner, bag.removeItem(slot, 1));
        h.assertTrue(again.room() == r.room, "It has forgotten its machines");
        r.ok(MachineMover.withdraw(again, r.shop, m, r.owner));
        r.checkBarrel(r.level, again.getBlockPos().above(), cargo);
        h.succeed();
    }

    /** And set down somewhere else. That one is void, but a new core can have the room. */
    @GameTest(template = "empty")
    public static void movedBeforeACrash(GameTestHelper h) {
        var r = new Rig(h);
        r.barrel();
        r.upload();
        Runnable index = index(r);
        var moved = r.relocate(r.top.below().west(2), r.owner, pickUp(r, r.core));
        h.assertTrue(moved.room() == r.room, "Its key does not work");
        index.run();
        var fresh = r.relocate(r.top.below().east(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        recover(r, fresh, r.room, true);
        stays(r, moved, fresh);
        h.succeed();
    }

    /** As long as the old core is there, it keeps the room, also while nobody is near it. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void stillStandingOutOfSight(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = new BlockPos(1_000_004 + 64 * (int) (System.nanoTime() / 1000 % 100_000), 100, 6_000_004);
        var chunk = new ChunkPos(at);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        var core = r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        var room = core.room();
        room.workshops.getFirst().resize(1);
        var fresh = r.relocate(r.top.below().east(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        h.startSequence().thenIdle(5).thenExecute(() -> r.level.setChunkForced(chunk.x, chunk.z, false))
                .thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at) && core.isRemoved(), "Still loaded")).thenExecute(() -> {
                    recover(r, fresh, room, false);
                    h.assertTrue(!r.level.isLoaded(at), "Woke it up only to see whether it is there");
                    h.assertTrue(((CoreBlockEntity) r.level.getBlockEntity(at)).room() == room, "The old core has lost its room");
                }).thenSucceed();
    }

    /** Its room was empty, so it gets another one like that. */
    @GameTest(template = "empty")
    public static void newCoreBeforeACrash(GameTestHelper h) {
        var r = new Rig(h);
        var core = r.relocate(r.top.below().west(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        BlockPos elsewhere = r.top.below().east(2);
        var visitor = r.player("visitor");
        Room first = core.room();
        crash(r, core, true);
        h.startSequence().thenIdle(2).thenExecute(() -> {
            isNew(r, core, r.owner);
            // If the index comes back from a backup, this core still belongs to its room.
            h.assertTrue(core.room().id.equals(first.id) && core.room().binding.equals(first.binding), "Under another number");
            crash(r, core, true);
            var again = r.relocate(elsewhere, visitor, pickUp(r, core));
            isNew(r, again, visitor);
            crash(r, again, false);
        }).thenIdle(2).thenExecute(() -> {
            var old = (CoreBlockEntity) r.level.getBlockEntity(elsewhere);
            h.assertTrue(old.room() == null, "It cannot tell whose it is");
            click(r, old);
            isNew(r, old, r.owner);
        }).thenSucceed();
    }

    /** The room went to another core. Whatever still names it stays void, as block and as item, and gets no new room either. */
    @GameTest(template = "empty")
    public static void replacedCoreStaysVoid(GameTestHelper h) {
        var r = new Rig(h);
        r.barrel();
        r.upload();
        BlockPos at = r.core.getBlockPos();
        var tag = r.core.saveWithoutMetadata(r.level.registryAccess());
        ItemStack key = pickUp(r, r.core);
        var fresh = r.relocate(r.top.below().east(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        recover(r, fresh, r.room, true);
        r.level.setBlockAndUpdate(at, AppliedWorkshops.CORE.get().defaultBlockState());
        var stale = (CoreBlockEntity) r.level.getBlockEntity(at);
        stale.loadWithComponents(tag, r.level.registryAccess());
        h.startSequence().thenIdle(2).thenExecute(() -> {
            stays(r, stale, fresh);
            stays(r, r.relocate(r.top.below().west(2), r.owner, key), fresh);
        }).thenSucceed();
    }

    /** Once that room has been deleted, the void one starts again with an empty one. What was on its way when it was saved has long arrived elsewhere. */
    @GameTest(template = "empty")
    public static void nothingOldComesBackWithIt(GameTestHelper h) {
        var r = new Rig(h);
        r.barrel();
        r.upload();
        r.shop.remainders.add(new GenericStack(AEItemKey.of(Items.DIAMOND), 64));
        r.room.energy = 5000;
        r.room.stir(r.level);
        BlockPos at = r.core.getBlockPos();
        var tag = r.core.saveWithoutMetadata(r.level.registryAccess());
        r.level.removeBlock(at, false);
        var fresh = r.relocate(at.east(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        recover(r, fresh, r.room, true);
        r.shop.remainders.clear();
        r.level.setBlockAndUpdate(at, AppliedWorkshops.CORE.get().defaultBlockState());
        var stale = (CoreBlockEntity) r.level.getBlockEntity(at);
        stale.loadWithComponents(tag, r.level.registryAccess());
        h.startSequence().thenIdle(2).thenExecute(() -> {
            h.assertTrue(stale.room() == null, "It is not void");
            r.level.removeBlock(fresh.getBlockPos(), false);
            var desk = r.relocate(at.west(2), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
            r.ok(CoreActions.execute(r.owner, desk, "abandon", CoreMenu.NONE, 0, 0, r.room.id.toString()));
        }).thenIdle(3).thenExecute(() -> {
            var again = stale.room();
            h.assertTrue(again != null && again.energy == 0 && again.workshops.stream().allMatch(w -> w.remainders.isEmpty()),
                    "It has come back with " + (again == null ? "nothing" : again.energy + " energy and " + again.workshops.stream().map(w -> w.remainders).toList()));
        }).thenSucceed();
    }

    /** In his bag it is as good as a new one then, and no longer speaks of machines that somebody else has. */
    @GameTest(template = "empty")
    public static void replacedKeyIsJustACore(GameTestHelper h) {
        var r = new Rig(h);
        r.barrel();
        r.upload();
        ItemStack key = pickUp(r, r.core), plain = new ItemStack(AppliedWorkshops.CORE.get());
        r.owner.tickCount = 20;
        key.inventoryTick(r.level, r.owner, 0, false);
        h.assertTrue(key.has(DataComponents.CUSTOM_DATA), "It has forgotten its room, although nobody else has that");
        var fresh = r.relocate(r.top.below().east(2), r.owner, plain.copy());
        recover(r, fresh, r.room, true);
        key.inventoryTick(r.level, r.owner, 0, false);
        h.assertTrue(ItemStack.isSameItemSameComponents(key, plain), "It still has " + key.getComponents());
        isNew(r, r.relocate(r.top.below().west(2), r.owner, key), r.owner);
        h.assertTrue(fresh.room() == r.room && r.shop.machines.size() == 1, "The room is gone from the new core");
        h.succeed();
    }

    /** It has a room, we only cannot read it. A new one in its place would overwrite it. */
    @GameTest(template = "empty")
    public static void unreadableIsNotUnknown(GameTestHelper h) {
        var lookup = h.getLevel().registryAccess();
        var store = new RoomStore();
        var room = new Room(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        store.add(room);
        var saved = store.save(new CompoundTag(), lookup);
        h.assertTrue(!store.unknown(room.id) && store.unknown(UUID.randomUUID()), "Wrong while all of it can be read");
        var raw = saved.getList("Rooms", Tag.TAG_COMPOUND).getCompound(0);
        raw.remove("Owner");
        store = RoomStore.read(saved, lookup);
        h.assertTrue(store.byId(room.id) == null && !store.unknown(room.id) && store.unknown(UUID.randomUUID()), "Lost sight of a room that cannot be read");
        raw.remove("Id");
        h.assertTrue(!RoomStore.read(saved, lookup).unknown(room.id), "It could be this one");
        h.succeed();
    }

    /** What the next start reads. */
    private static Runnable index(Rig r) {
        var core = r.room.core;
        var binding = r.room.binding;
        return () -> {
            r.room.core = core;
            r.room.binding = binding;
        };
    }

    /** The chunk was saved, and the index has never heard of the room. An older version did not write down the owner. */
    private static void crash(Rig r, CoreBlockEntity core, boolean owner) {
        var tag = core.saveWithoutMetadata(r.level.registryAccess());
        if (!owner) tag.remove("Owner");
        Room room = core.room();
        room.core = null;
        RoomStore.get(r.level).discard(room);
        core.loadWithComponents(tag, r.level.registryAccess());
    }

    private static void click(Rig r, CoreBlockEntity core) {
        core.getBlockState().useWithoutItem(r.level, r.owner, new BlockHitResult(Vec3.atCenterOf(core.getBlockPos()), Direction.UP, core.getBlockPos(), false));
    }

    private static ItemStack pickUp(Rig r, CoreBlockEntity core) {
        ItemStack key = Block.getDrops(core.getBlockState(), r.level, core.getBlockPos(), core, r.owner, new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
        r.level.removeBlock(core.getBlockPos(), false);
        return key;
    }

    /** As a player does it, on the page of a new core. */
    private static void recover(Rig r, CoreBlockEntity fresh, Room lost, boolean free) {
        var menu = fresh.createMenu(1, r.owner.getInventory(), r.owner);
        r.owner.containerMenu = menu;
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, fresh.room().id, "view", CoreMenu.NONE, 0, CoreMenu.Tab.RECOVERY.ordinal(), "", null));
        var entry = menu.view.getList("entries", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(tag -> tag.getUUID("id").equals(lost.id)).findFirst().orElseThrow();
        r.h.assertTrue(entry.getBoolean("standing") != free, "The page is wrong about the old core: " + entry);
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, fresh.room().id, "recover", CoreMenu.NONE, 0, 0, lost.id.toString(), null));
        r.h.assertTrue((fresh.room() == lost) == free, free ? "The room is out of reach" : "Took the room of a core that still stands");
        r.owner.containerMenu = r.owner.inventoryMenu;
    }

    private static void isNew(Rig r, CoreBlockEntity core, ServerPlayer owner) {
        Room room = core.room();
        r.h.assertTrue(room != null && room.owner.equals(owner.getUUID()), "Dead, or not his: " + room);
        r.h.assertTrue(room.workshops.size() == 1 && room.isUnused(r.level) && room.energy == 0 && room.capacity() == AppliedWorkshops.SMALL.get(), "Not an empty room");
    }

    private static void stays(Rig r, CoreBlockEntity stale, CoreBlockEntity fresh) {
        int rooms = RoomStore.get(r.level).all().size();
        stale.serverTick();
        click(r, stale);
        r.h.assertTrue(stale.room() == null && fresh.room() == r.room && RoomStore.get(r.level).all().size() == rooms, "A core that was replaced works again");
    }
}
