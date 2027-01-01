package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.AssetTests.Rig;
import dev.ftb.mods.ftbteams.data.TeamManagerImpl;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** With FTB Teams. A party is a team, and everybody is one by himself. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class TeamTests {
    /** As if they had been online once. */
    private static TeamManagerImpl teams(ServerPlayer... players) {
        for (var player : players) TeamManagerImpl.INSTANCE.playerLoggedIn(player, player.getUUID(), player.getGameProfile().getName());
        return TeamManagerImpl.INSTANCE;
    }
    /** The same player, but one that things can be sent to. */
    private static ServerPlayer owner(Rig r) {
        var owner = Rig.connect(new ServerPlayer(r.level.getServer(), r.level, r.owner.getGameProfile(), ClientInformation.createDefault()));
        owner.setPos(r.owner.position());
        return owner;
    }
    private static String name(ServerPlayer player) { return "team" + player.getUUID().toString().substring(0, 8); }

    /** Who plays together can go on with what one of them has left behind, whoever is there. It is told whose it was, and it stays his. */
    @GameTest(template = "empty")
    public static void theirOldRooms(GameTestHelper h) throws CommandSyntaxException {
        var r = new Rig(h);
        // The owner is not online. FTB Teams still knows about him.
        ServerPlayer friend = r.online("friend"), rival = r.online("rival"), never = r.online("never");
        BlockPos at = r.core.getBlockPos();
        r.barrel();
        r.upload();
        r.level.removeBlock(at, false);
        var his = r.place(at.north(2), friend);
        var mine = his.room();
        mine.workshops.add(new Workshop("Mine"));
        mine.workshops.getLast().resize(1);
        r.level.removeBlock(his.getBlockPos(), false);
        var blank = r.place(at.south(2), rival);
        lists(blank, friend, mine);
        for (var other : List.of(rival, never)) lists(blank, other);
        var owner = owner(r);
        var teams = teams(owner, friend, rival);
        var party = teams.createParty(owner, name(owner));
        var others = teams.createParty(rival, name(rival));
        lists(blank, friend, mine); // Each is still in a team of his own.
        party.join(friend);
        lists(blank, friend, mine, r.room); // His own come first.
        lists(blank, owner, r.room, mine);
        for (var other : List.of(rival, never)) lists(blank, other);
        var entries = AccessTests.rooms(blank, friend);
        h.assertTrue(!entries.getCompound(0).contains("owner") && entries.getCompound(1).getString("owner").equals(owner.getGameProfile().getName()), "It is told to be of " + entries.getCompound(1).getString("owner"));
        // He may be on his way with the core. So nobody else throws it away.
        for (var other : List.of(rival, owner))
            h.assertTrue(message("not_your_room").equals(CoreActions.execute(other, blank, "abandon", CoreMenu.NONE, 0, 0, mine.id.toString())), "Deleted by " + other.getGameProfile().getName());
        r.ok(CoreActions.execute(friend, blank, "abandon", CoreMenu.NONE, 0, 0, mine.id.toString()));
        party.leave(friend.getUUID());
        lists(blank, friend);
        h.assertTrue(message("not_your_room").equals(CoreActions.execute(friend, blank, "recover", CoreMenu.NONE, 0, 0, r.room.id.toString())), "He has left them");
        others.join(friend);
        lists(blank, friend);
        others.leave(friend.getUUID());
        party.join(friend);
        r.ok(CoreActions.execute(friend, blank, "recover", CoreMenu.NONE, 0, 0, r.room.id.toString()));
        h.assertTrue(blank.room() == r.room && r.room.owner.equals(owner.getUUID()), "Not back, or it has changed hands");
        h.succeed();
    }
    private static void lists(CoreBlockEntity core, ServerPlayer who, Room... rooms) {
        var ids = AccessTests.rooms(core, who).stream().map(entry -> ((CompoundTag) entry).getUUID("id")).toList();
        if (!ids.equals(Stream.of(rooms).map(room -> room.id).toList())) throw new GameTestAssertException(who.getGameProfile().getName() + " is offered " + ids.size() + " rooms, not " + rooms.length);
    }

    /** The one who moves an installation may stand anywhere, and it is his bag that changes. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aFriendMovesAnInstallation(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), r.owner);
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.goesIn(r.core, rig.w);
        t.stored.surges = 3;
        var friend = r.online("friend");
        friend.setPos(Vec3.atBottomCenterOf(r.top.east(30)));
        var tool = new ItemStack(AreaTool.ITEM.get());
        tool.set(AreaTool.PLACING.get(), new AreaTool.Placing(r.room.id, t.stored.id, t.stored.area.size()));
        var store = RoomStore.get(r.level);
        var there = t.origin.above(3);
        AreaTool.refresh(friend, tool);
        h.assertTrue(tool.has(AreaTool.PLACING.get()), "His tool has let go of it");
        store.users.remove(friend.getUUID());
        r.ok(AreaMover.place(r.core, rig.w, t.stored, friend, there));
        h.assertTrue(store.users.contains(friend.getUUID()) && friend.getInventory().countItem(SoulBoost.items(1).getItem()) == 3, "His bag has " + friend.getInventory().items);
        h.assertTrue(rig.w.machines.isEmpty() && r.level.getBlockState(there).is(Blocks.FURNACE) && r.level.getBlockState(there.east()).is(Blocks.FURNACE), "It does not stand there");
        h.succeed();
    }
}
