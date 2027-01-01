package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;
import static dev.appliedworkshops.CoreMenu.NONE;

import com.mojang.authlib.GameProfile;
import dev.appliedworkshops.AssetTests.Rig;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Anybody may use a core, and several at once. Whose room it is only matters once its core is gone. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class AccessTests {
    /** Remembers what he was told. */
    static final class Listener extends FakePlayer {
        final List<Component> told = new ArrayList<>();
        Listener(Rig r, String name) {
            super(r.level, new GameProfile(UUID.randomUUID(), name));
            setPos(r.owner.position());
        }
        @Override public void displayClientMessage(Component message, boolean bar) { told.add(message); }
        /** With an empty hand. Nobody opens anything for this kind of player, but he would not be told anything either. */
        List<Component> click(CoreBlockEntity core) {
            told.clear();
            BlockPos at = core.getBlockPos();
            core.getBlockState().useWithoutItem(level(), this, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
            return List.copyOf(told);
        }
    }

    @GameTest(template = "empty")
    public static void anybodyMayUseIt(GameTestHelper h) {
        var r = new Rig(h);
        var friend = new Listener(r, "friend");
        ItemStack cargo = r.barrel();
        var menu = r.core.createMenu(1, friend.getInventory(), friend);
        h.assertTrue(menu != null && menu.stillValid(friend) && friend.click(r.core).isEmpty(), "Shut: " + friend.told);
        r.ok(CoreActions.execute(friend, r.core, "create", NONE, 0, 0, "His"));
        h.assertTrue(r.room.workshops.getLast().name.equals("His"), "He cannot make a workshop");
        r.ok(CoreActions.execute(friend, r.core, "upload", r.shop.id, 0, 0, ""));
        var m = r.shop.machines.getFirst();
        r.checkBarrel(r.storage, m.pos, cargo);
        r.ok(CoreActions.execute(friend, r.core, "withdraw", r.shop.id, 0, 0, m.id.toString()));
        r.checkBarrel(r.level, r.top, cargo);
        friend.setPos(friend.position().add(40, 0, 0));
        h.assertTrue(!menu.stillValid(friend) && r.core.createMenu(1, friend.getInventory(), friend) == null, "From so far away he uses it");
        h.succeed();
    }

    /** One that nobody has ever put anything into looks like a new one. So it is like a new one for whoever sets it down next, or he could not have his machines back. */
    @GameTest(template = "empty")
    public static void unusedItIsWhoeverSetsItDown(GameTestHelper h) {
        var r = new Rig(h);
        ServerPlayer giver = r.player("giver"), taker = r.player("taker");
        BlockPos there = r.top.below().west(3), base = r.top.below().east(3);
        var once = r.relocate(there, giver, new ItemStack(AppliedWorkshops.CORE.get()));
        var his = r.relocate(base, taker, drop(once));
        var room = his.room();
        r.level.setBlockAndUpdate(base.above(), Blocks.BARREL.defaultBlockState());
        r.ok(CoreActions.execute(taker, his, "upload", room.workshops.getFirst().id, 0, 0, ""));
        r.level.removeBlock(base, false); // Lost, with the item.
        var desk = r.relocate(there, giver, new ItemStack(AppliedWorkshops.CORE.get()));
        h.assertTrue(rooms(desk, giver).isEmpty() && message("not_your_room").equals(CoreActions.execute(giver, desk, "abandon", NONE, 0, 0, room.id.toString())), "It is still his who has given it away");
        var fresh = r.relocate(base.south(2), taker, new ItemStack(AppliedWorkshops.CORE.get()));
        h.assertTrue(rooms(fresh, taker).size() == 1, "He is not offered what he has put in there");
        r.ok(CoreActions.execute(taker, fresh, "recover", NONE, 0, 0, room.id.toString()));
        h.assertTrue(fresh.room() == room && room.used() == 1, "He has not got it back");
        h.succeed();
    }

    /** Whoever digs it up may carry it to another place. The room stays whose it was. */
    @GameTest(template = "empty")
    public static void aFriendMovesTheCore(GameTestHelper h) {
        var r = new Rig(h);
        var friend = new Listener(r, "friend");
        var cargo = r.barrel();
        var m = r.upload();
        BlockPos at = r.core.getBlockPos();
        var state = r.level.getBlockState(at);
        for (var mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) {
            friend.gameMode.changeGameModeForPlayer(mode);
            state.getBlock().playerWillDestroy(r.level, at, state, friend);
        }
        h.assertTrue(friend.told.equals(List.of(message("core_dug"), message("core_gone"))), "Told " + friend.told);
        ItemStack key = drop(r.core);
        var store = RoomStore.get(r.level);
        store.users.remove(friend.getUUID());
        var moved = r.relocate(at.east(2), friend, key);
        h.assertTrue(moved.room() == r.room && r.room.owner.equals(r.owner.getUUID()) && store.users.contains(friend.getUUID()), "Not set down, or not the owner's any more");
        h.assertTrue(moved.canManage(friend) && moved.canManage(r.owner), "Somebody is shut out");
        r.ok(MachineMover.withdraw(moved, r.shop, m, friend));
        r.checkBarrel(r.level, moved.getBlockPos().above(), cargo);
        h.succeed();
    }
    /** What lies there once it has been dug up. */
    private static ItemStack drop(CoreBlockEntity core) {
        var level = (ServerLevel) core.getLevel();
        ItemStack key = Block.getDrops(core.getBlockState(), level, core.getBlockPos(), core).getFirst();
        level.removeBlock(core.getBlockPos(), false);
        return key;
    }

    /** Any empty core will do, also one that somebody else has set down. But what is in a room only comes back to whom it belongs. */
    @GameTest(template = "empty")
    public static void onlyItsOwnerGetsItBack(GameTestHelper h) {
        var r = new Rig(h);
        var friend = r.player("friend");
        r.barrel();
        r.upload();
        BlockPos at = r.core.getBlockPos();
        drop(r.core);
        var blank = r.place(at.south(2), friend);
        String lost = r.room.id.toString();
        for (String op : List.of("recover", "abandon"))
            h.assertTrue(message("not_your_room").equals(CoreActions.execute(friend, blank, op, NONE, 0, 0, lost)) && RoomStore.get(r.level).byId(r.room.id) == r.room, op + " by a stranger");
        h.assertTrue(rooms(blank, friend).isEmpty() && rooms(blank, r.owner).size() == 1 && !rooms(blank, r.owner).getCompound(0).contains("owner"), "Not listed for him alone");
        r.ok(CoreActions.execute(r.owner, blank, "recover", NONE, 0, 0, lost));
        h.assertTrue(blank.room() == r.room && r.room.used() == 1, "Not back");
        h.succeed();
    }
    static ListTag rooms(CoreBlockEntity core, ServerPlayer who) { return CoreSnapshot.capture(core, who, Tab.RECOVERY, NONE, 0, 0).getList("entries", Tag.TAG_COMPOUND); }

    /** What nobody wants any more can be deleted, from any core. The machines stay behind where nobody gets to, and another room must not be put on top of them. */
    @GameTest(template = "empty")
    public static void deletedForGood(GameTestHelper h) {
        var r = new Rig(h);
        var store = RoomStore.get(r.level);
        var cargo = r.barrel();
        var m = r.upload();
        var desk = r.place(r.core.getBlockPos().south(2), r.owner);
        var shop = new Workshop("");
        desk.room().workshops.add(shop);
        Supplier<Component> delete = () -> CoreActions.execute(r.owner, desk, "abandon", NONE, 0, 0, r.room.id.toString());
        h.assertTrue(message("old_core").equals(delete.get()) && r.core.room() == r.room, "Its core still stands");
        r.room.energy = 5000;
        ItemStack key = drop(r.core);
        for (String text : List.of("", "x", NONE.toString(), desk.room().id.toString()))
            h.assertTrue(CoreActions.execute(r.owner, desk, "abandon", NONE, 0, 0, text) != null, "Deleted '" + text + "'");
        h.assertTrue(rooms(desk, r.owner).size() == 1, "Not listed");
        r.ok(delete.get());
        h.assertTrue(store.byId(r.room.id) == null && rooms(desk, r.owner).isEmpty() && desk.room() != null, "Still there, or more than that is gone");
        h.assertTrue(message("not_your_room").equals(delete.get()), "Deleted twice");
        // What comes next gets a place of its own.
        r.checkBarrel(r.storage, m.pos, cargo);
        r.level.setBlockAndUpdate(desk.getBlockPos().above(), Blocks.FURNACE.defaultBlockState());
        r.ok(MachineMover.upload(desk, shop, r.owner));
        h.assertTrue(!new ChunkPos(shop.machines.getFirst().pos).equals(new ChunkPos(m.pos)), "In the middle of what was left behind");
        // Its old core is as good as a new one.
        r.owner.tickCount = 20;
        ItemStack held = key.copy();
        held.inventoryTick(r.level, r.owner, 0, false);
        h.assertTrue(!held.has(DataComponents.CUSTOM_DATA), "It still tells of machines: " + held.get(DataComponents.CUSTOM_DATA));
        var fresh = r.relocate(r.core.getBlockPos(), r.owner, key);
        h.assertTrue(fresh.room() != null && !fresh.room().id.equals(r.room.id) && fresh.room().used() == 0, "It does not work any more");
        h.succeed();
    }

    /** Each has his own place in there, and finds it again. */
    @GameTest(template = "empty")
    public static void eachWhereHeWas(GameTestHelper h) {
        var r = new Rig(h);
        r.ok(CoreActions.execute(r.owner, r.core, "create", NONE, 0, 0, "Second"));
        var second = r.room.workshops.getLast();
        ServerPlayer one = r.online("one"), other = r.online("other");
        r.core.open(one);
        r.core.open(other);
        go(r, one, Tab.SUPPLIES, second);
        go(r, other, Tab.FACES, r.shop);
        Runnable both = () -> {
            for (int i = 0; i < 25; i++) for (var player : List.of(one, other)) {
                player.tickCount++;
                player.containerMenu.broadcastChanges();
            }
            is(r, one, Tab.SUPPLIES, second);
            is(r, other, Tab.FACES, r.shop);
        };
        both.run();
        for (var player : List.of(one, other)) player.doCloseContainer();
        for (var player : List.of(one, other)) r.core.open(player);
        both.run();
        // To the window where AE2 orders something, and back.
        for (var player : List.of(one, other)) {
            go(r, player, Tab.UPGRADES, player == one ? second : r.shop);
            r.core.leave(player);
            player.doCloseContainer();
        }
        for (var player : List.of(one, other)) r.core.returnToMainMenu(player, null);
        for (var player : List.of(one, other)) {
            player.tickCount += 20;
            player.containerMenu.broadcastChanges();
            is(r, player, Tab.UPGRADES, player == one ? second : r.shop);
        }
        for (var player : List.of(one, other)) player.doCloseContainer();
        h.succeed();
    }
    static void go(Rig r, ServerPlayer player, Tab tab, Workshop w) {
        var menu = (CoreMenu) player.containerMenu;
        player.tickCount++;
        menu.handle(player, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "view", w.id, 0, tab.ordinal(), "", null));
        is(r, player, tab, w);
    }
    private static void is(Rig r, ServerPlayer player, Tab tab, Workshop w) {
        var view = ((CoreMenu) player.containerMenu).view;
        r.h.assertTrue(view.getString("tab").equals(tab.name()) && view.getCompound("selected").getUUID("id").equals(w.id),
                player.getGameProfile().getName() + " sees " + view.getString("tab") + " of " + view.getCompound("selected").getString("name"));
    }
}
