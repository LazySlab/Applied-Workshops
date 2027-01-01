package dev.appliedworkshops;
import static dev.appliedworkshops.MishapTests.cpu;
import static dev.appliedworkshops.MishapTests.far;
import static dev.appliedworkshops.MishapTests.held;
import static dev.appliedworkshops.MishapTests.refused;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.AssetTests.Rig;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Places that are asleep. The player clicks once and is told what is going on, and nothing gets lost on the way. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class ErrandTests {
    /** The owner of a core in front of its screen. He has a real connection, so everything he is told can be read here. */
    private static final class Visit {
        final GameTestHelper h;
        final Rig r;
        final ServerPlayer player;
        final ItemStack tool = new ItemStack(AreaTool.ITEM.get());
        /** What his screen shows as a message, or null for none, and what appears above his hotbar. */
        final List<Component> screen = new ArrayList<>(), bar = new ArrayList<>();
        CoreMenu menu;

        Visit(GameTestHelper h) {
            this.h = h;
            r = new Rig(h);
            r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
            player = Rig.connect(new ServerPlayer(r.level.getServer(), r.level, r.owner.getGameProfile()));
            player.connection = new ServerGamePacketListenerImpl(player.server, player.connection.connection, player) {
                @Override public void send(Packet<?> packet) { hears(packet); }
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) { hears(packet); }
            };
            player.setPos(r.owner.position());
            player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        }
        private void hears(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.getIdentifier().getNamespace().equals(AppliedWorkshops.ID)) {
                var data = custom.getData();
                if (data.readByte() == 1) screen.add(new CoreMenu.Update(data).error());
            }
            if (packet instanceof ClientboundSystemChatPacket text) bar.add(text.content());
        }

        void mark(BlockPos at) {
            AreaTool.FRAME.set(tool, new AreaTool.Frame(new Selection(r.level.dimension(), new BoundingBox(at), at), new AreaRules.Verdict(1, List.of(), List.of(), null)));
        }
        void open() {
            menu = r.core.createMenu(7, player.getInventory(), player);
            player.containerMenu = menu;
            looksOn();
        }
        /** Half a second, as far as his screen is concerned. */
        void looksOn() {
            player.tickCount += 10;
            menu.broadcastChanges();
        }
        void click(String op, String text) {
            player.tickCount++;
            menu.handle(player, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, op, r.shop.id, 0, 0, text, null));
        }
        void clickSet(String op) { click(op, r.shop.machines.get(0).id.toString()); }
        void clickTool(BlockPos floor) {
            player.gameMode.useItemOn(player, r.level, tool, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(floor), Direction.UP, floor, false));
        }
        void waits(Component why, List<Component> where) {
            h.assertTrue(why.equals(Errand.pending(player)) && !where.isEmpty() && why.equals(where.get(where.size() - 1)), "Waits for " + Errand.pending(player) + " and is told " + where);
        }
        void done() { h.assertTrue(Errand.pending(player) == null, "Not done yet"); }
        void gone(BlockPos at, @Nullable BlockEntity old) { h.assertTrue(!r.level.isLoaded(at) && (old == null || old.isRemoved()), "Still loaded"); }
    }

    /** Bays at work keep the ones next to them in memory. Whatever moves in here gets one that is far from all others. */
    private static @Nullable Component secluded(ServerLevel rooms, Supplier<@Nullable Component> move) {
        Map<String, SavedData> files = ObfuscationReflectionHelper.getPrivateValue(DimensionDataStorage.class, rooms.getDataStorage(), "cache");
        var far = new MachineSites();
        ObfuscationReflectionHelper.setPrivateValue(MachineSites.class, far, 1_000_000, "next");
        var sites = files.put("appliedworkshops_sites", far);
        try {
            return move.get();
        } finally {
            if (sites == null) files.remove("appliedworkshops_sites");
            else files.put("appliedworkshops_sites", sites);
        }
    }

    private static void force(ServerLevel level, BlockPos at, boolean on) {
        var chunk = new ChunkPos(at);
        level.setChunkForced(chunk.x, chunk.z, on);
    }

    /** What would be lost if anybody looked too early: a crafting CPU says that it is empty until it has come together. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void oneClickEachWay(GameTestHelper h) {
        var v = new Visit(h);
        var level = v.r.level;
        BlockPos at = far();
        var last = new BlockEntity[1];
        Runnable formed = () -> h.assertTrue(level.isLoaded(at) && cpu(level, at).getCluster() != null, "Not formed");
        force(level, at, true);
        level.setBlockAndUpdate(at, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        h.startSequence().thenWaitUntil(formed).thenExecute(() -> {
            cpu(level, at).getCluster().craftingLogic.getInventory().insert(AEItemKey.of(Items.DIAMOND), 40, Actionable.MODULATE);
            last[0] = cpu(level, at);
            last[0].setChanged();
            force(level, at, false);
        }).thenWaitUntil(() -> v.gone(at, last[0])).thenExecute(() -> {
            v.mark(at);
            v.open();
            v.click("area", "");
            v.waits(Awake.TO_STORE, v.screen);
            h.assertTrue(v.r.shop.machines.isEmpty() && AreaTool.selection(v.player) != null, "Did not wait");
        }).thenWaitUntil(v::done).thenExecute(() -> {
            h.assertTrue(v.r.shop.machines.size() == 1 && v.screen.get(v.screen.size() - 1) == null && AreaTool.selection(v.player) == null && v.bar.isEmpty(), "Not stored, or not told so: " + v.screen.get(v.screen.size() - 1));
        }).thenIdle(20).thenExecute(() -> h.assertTrue(held(v.r.storage, v.r.shop.machines.get(0).pos, Items.DIAMOND) == 40, "Lost on the way in"))
                .thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> {
            v.clickSet("put_back");
            v.waits(Awake.TO_RETURN, v.screen);
            h.assertTrue(v.r.shop.machines.size() == 1, "Did not wait");
        }).thenWaitUntil(v::done).thenExecute(() -> {
            h.assertTrue(v.r.shop.machines.isEmpty() && v.screen.get(v.screen.size() - 1) == null && v.bar.isEmpty(), "Not put back, or not told so: " + v.screen.get(v.screen.size() - 1));
            last[0] = cpu(level, at);
        }).thenIdle(190).thenExecute(() -> h.assertTrue(level.shouldTickBlocksAt(at) && cpu(level, at).getCluster() != null, "Did not stay awake"))
                .thenWaitUntil(() -> v.gone(at, last[0])).thenExecute(() -> force(level, at, true)).thenWaitUntil(formed).thenIdle(5).thenExecute(() -> {
            force(level, at, false);
            h.assertTrue(held(level, at, Items.DIAMOND) == 40, "Lost on the way back");
        }).thenSucceed();
    }

    /** Somebody else looks in for a moment, as pipes do when the server starts. Written down like that, a CPU was empty, and all that an order had taken was gone. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void aGlanceInPassing(GameTestHelper h) {
        var v = new Visit(h);
        var level = v.r.level;
        BlockPos at = far();
        var last = new BlockEntity[1];
        Runnable formed = () -> h.assertTrue(level.isLoaded(at) && cpu(level, at).getCluster() != null, "Not formed");
        force(level, at, true);
        level.setBlockAndUpdate(at, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        h.startSequence().thenWaitUntil(formed).thenExecute(() -> {
            cpu(level, at).getCluster().craftingLogic.getInventory().insert(AEItemKey.of(Items.DIAMOND), 40, Actionable.MODULATE);
            last[0] = cpu(level, at);
            last[0].setChanged();
            force(level, at, false);
        }).thenWaitUntil(() -> v.gone(at, last[0])).thenExecute(() -> {
            last[0] = cpu(level, at);
            h.assertTrue(cpu(level, at).getCluster() == null, "It is awake already");
            level.getChunkAt(at).setUnsaved(true);
        }).thenWaitUntil(() -> v.gone(at, last[0])).thenExecute(() -> force(level, at, true)).thenWaitUntil(formed).thenIdle(5).thenExecute(() -> {
            force(level, at, false);
            h.assertTrue(held(level, at, Items.DIAMOND) == 40, "Of 40 diamonds there are " + held(level, at, Items.DIAMOND));
        }).thenSucceed();
    }

    /** Where everything is at work already, each click is done before the next one, and nobody hears of waiting. */
    @GameTest(template = "empty")
    public static void nobodyWaitsAtHome(GameTestHelper h) {
        var v = new Visit(h);
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        v.r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        v.r.level.setBlockAndUpdate(v.r.top, Blocks.BARREL.defaultBlockState());
        v.mark(at);
        v.open();
        for (var step : List.of(List.of("area", "put_back"), List.of("upload", "withdraw"))) {
            v.click(step.get(0), "");
            h.assertTrue(v.r.shop.machines.size() == 1, step.get(0) + " is not done: " + v.screen.get(v.screen.size() - 1));
            v.clickSet(step.get(step.size() - 1));
            h.assertTrue(v.r.shop.machines.isEmpty(), step.get(step.size() - 1) + " is not done: " + v.screen.get(v.screen.size() - 1));
        }
        h.assertTrue(v.screen.stream().allMatch(message -> message == null) && v.bar.stream().noneMatch(Awake::waits), "Was told " + v.screen + v.bar);
        h.succeed();
    }

    /** What he does meanwhile counts. Without the screen it goes on, but not without him, and not with another box. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void thingsChangeMeanwhile(GameTestHelper h) {
        var v = new Visit(h);
        Vec3 here = v.player.position();
        BlockPos near = h.absolutePos(new BlockPos(9, 3, 9));
        v.r.level.setBlockAndUpdate(near, Blocks.BARREL.defaultBlockState());
        var steps = h.startSequence();
        for (String what : List.of("marks another one", "walks away", "closes the screen", "logs off")) {
            BlockPos at = far();
            v.r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
            steps.thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> {
                v.r.shop.machines.clear();
                v.player.setPos(here);
                v.bar.clear();
                v.mark(at);
                v.open();
                v.click("area", "");
                v.waits(Awake.TO_STORE, v.screen);
                switch (what) {
                    case "closes the screen" -> v.player.containerMenu = v.player.inventoryMenu;
                    case "marks another one" -> v.mark(near);
                    case "walks away" -> v.player.setPos(v.player.getX() + 40, v.player.getY(), v.player.getZ());
                    default -> v.player.disconnect();
                }
            }).thenWaitUntil(v::done).thenExecute(() -> {
                h.assertTrue(v.r.shop.machines.size() == (what.equals("closes the screen") ? 1 : 0), "Wrong when he " + what + ": " + v.r.shop.machines);
                switch (what) {
                    case "closes the screen" -> {} // Whatever he was told is about having to wait, or that it is done.
                    case "marks another one" -> refused(h, "changed", v.screen.get(v.screen.size() - 1));
                    case "walks away" -> refused(h, "still_loading", v.bar.get(v.bar.size() - 1));
                    default -> h.assertTrue(v.bar.isEmpty(), "Was told " + v.bar);
                }
            });
        }
        steps.thenSucceed();
    }

    /** The click was about the box that was in his hand. While it has to wait he may do what he likes with the tool, as long as he keeps it. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void theClickNamesTheBox(GameTestHelper h) {
        var v = new Visit(h);
        var bag = v.player.getInventory();
        BlockPos near = h.absolutePos(new BlockPos(9, 3, 9));
        v.r.level.setBlockAndUpdate(near, Blocks.BARREL.defaultBlockState());
        var other = new ItemStack(AreaTool.ITEM.get());
        v.r.ok(AreaTool.mark(v.player, other, near));
        var untouched = AreaTool.frame(other);
        var steps = h.startSequence();
        for (String what : List.of("puts it away", "takes the other one in his hand", "holds it with the mouse", "gives it away")) {
            BlockPos at = far();
            v.r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
            steps.thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> {
                v.r.shop.machines.clear();
                v.player.inventoryMenu.setCarried(ItemStack.EMPTY);
                bag.clearContent();
                bag.setItem(bag.selected, v.tool);
                bag.setItem(20, other);
                v.mark(at);
                v.open();
                v.click("area", "");
                v.waits(Awake.TO_STORE, v.screen);
                v.player.containerMenu = v.player.inventoryMenu;
                bag.setItem(bag.selected, what.equals("puts it away") ? new ItemStack(Items.STONE) : ItemStack.EMPTY);
                switch (what) {
                    case "puts it away" -> bag.setItem(30, v.tool);
                    case "takes the other one in his hand" -> {
                        bag.setItem(bag.selected, other);
                        bag.setItem(20, v.tool);
                    }
                    case "holds it with the mouse" -> v.player.inventoryMenu.setCarried(v.tool);
                    default -> {}
                }
            }).thenWaitUntil(v::done).thenExecute(() -> {
                boolean kept = !what.equals("gives it away");
                h.assertTrue(v.r.shop.machines.size() == (kept ? 1 : 0) && v.r.level.isEmptyBlock(at) == kept, "Wrong when he " + what + ", told " + v.bar);
                h.assertTrue(AreaTool.frame(v.tool) == null == kept, "Still marked, or not any more, when he " + what);
                h.assertTrue(untouched.equals(AreaTool.frame(other)) && v.r.level.getBlockState(near).is(Blocks.BARREL), "The other box suffers when he " + what);
                if (!kept) refused(h, "changed", v.bar.get(v.bar.size() - 1));
            });
        }
        steps.thenSucceed();
    }

    /** Some places never wake up, for example while the game is frozen. */
    @GameTest(template = "empty", timeoutTicks = 1_000_000)
    public static void tenSecondsAreEnough(GameTestHelper h) {
        var v = new Visit(h);
        var answers = new ArrayList<Component>();
        long start = Util.getMillis();
        int[] ticks = {0};
        h.onEachTick(() -> ticks[0]++);
        Errand.run(v.player, () -> Awake.TO_STORE, answers::add);
        v.waits(Awake.TO_STORE, v.bar);
        h.startSequence().thenWaitUntil(v::done).thenExecute(() -> {
            long took = Util.getMillis() - start;
            // The others may well slow this server down. Two hundred ticks take longer then.
            h.assertTrue(took >= 10_000 && ticks[0] > 190 && (took < 20_000 || ticks[0] < 260) && answers.equals(List.of(AppliedWorkshops.message("still_loading"))),
                    "After " + took + " ms and " + ticks[0] + " ticks he was told " + answers);
            h.assertTrue(v.bar.size() > 4, "The words above the hotbar went away");
        }).thenSucceed();
    }

    /** Whoever opens a core with something marked is about to store it, so its place wakes up then. It goes to sleep again, even if he never comes back to that screen. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void theScreenWakesTheBox(GameTestHelper h) {
        var v = new Visit(h);
        BlockPos at = far();
        v.r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        h.startSequence().thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> {
            v.mark(at);
            v.open();
        }).thenWaitUntil(() -> h.assertTrue(Awake.running(v.r.level, new BoundingBox(at)), "Still asleep")).thenExecute(() -> {
            v.click("area", "");
            h.assertTrue(v.r.shop.machines.size() == 1 && v.screen.stream().allMatch(message -> message == null), "Had to wait all the same: " + v.screen);
            v.clickSet("put_back");
            h.assertTrue(v.r.shop.machines.isEmpty(), "It has only just been there: " + v.screen.get(v.screen.size() - 1));
        }).thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> v.mark(at)).thenWaitUntil(() -> {
            v.looksOn();
            h.assertTrue(v.r.level.isLoaded(at), "Not woken up");
        }).thenWaitUntil(() -> {
            v.looksOn();
            v.gone(at, null);
        }).thenSucceed();
    }

    /** Next to others at work a chunk stays in memory, but whoever lives in it has to be read again. The server must not stand still until then. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void theServerGoesOn(GameTestHelper h) {
        var v = new Visit(h);
        var level = v.r.level;
        BlockPos at = far(), next = at.east(48);
        long chunk = ChunkPos.asLong(at);
        level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        force(level, next, true);
        boolean[] held = {false};
        h.startSequence().thenWaitUntil(() -> h.assertTrue(!level.isLoaded(at) && !level.areEntitiesLoaded(chunk), "Still loaded")).thenExecute(() -> v.mark(at)).thenWaitUntil(() -> {
            boolean seen = level.areEntitiesLoaded(chunk);
            if (!Awake.waits(AreaMover.store(v.r.core, v.r.shop, AreaTool.selection(v.player), v.player)) && !seen) held[0] = true;
            h.assertTrue(v.r.shop.machines.size() == 1, "Not stored");
        }).thenExecute(() -> {
            force(level, next, false);
            h.assertTrue(!held[0], "The server stood still for a click");
        }).thenSucceed();
    }

    /** Somebody has moved in where the set came from. Whoever lives in a place is there some moments after its blocks. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void somebodyLivesThere(GameTestHelper h) {
        var v = new Visit(h);
        BlockPos at = far();
        v.r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        v.mark(at);
        v.open();
        v.click("area", "");
        h.startSequence().thenWaitUntil(v::done).thenExecute(() -> {
            h.assertTrue(v.r.shop.machines.size() == 1, "Not stored: " + v.screen.get(v.screen.size() - 1));
            var stand = new ArmorStand(v.r.level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            stand.setNoGravity(true);
            v.r.level.addFreshEntity(stand);
        }).thenWaitUntil(() -> v.gone(at, null)).thenExecute(() -> {
            v.clickSet("put_back");
            v.waits(Awake.TO_RETURN, v.screen);
        }).thenWaitUntil(v::done).thenExecute(() -> {
            refused(h, "occupied", v.screen.get(v.screen.size() - 1));
            h.assertTrue(v.r.shop.machines.size() == 1 && v.r.level.isEmptyBlock(at), "Put down on top of somebody");
        }).thenSucceed();
    }

    /** The tool is far away from its core, and that is not loaded. Until it is, the player may still think better of it. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void theToolWaitsForItsCore(GameTestHelper h) {
        var v = new Visit(h);
        BlockPos at = far(), barrel = h.absolutePos(new BlockPos(8, 2, 9)), floor = h.absolutePos(new BlockPos(10, 2, 5));
        v.r.level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        v.r.level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
        force(v.r.level, at, true);
        var core = v.r.relocate(at, v.r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        var room = core.room();
        room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var shop = room.workshops.get(0);
        Vec3 here = v.player.position();
        Runnable asleep = () -> {
            v.gone(at, core);
            h.assertTrue(shop.machines.stream().noneMatch(m -> v.r.storage.isLoaded(m.pos)), "Its room is still loaded");
        };
        h.startSequence().thenWaitUntil(() -> h.assertTrue(v.r.level.shouldTickBlocksAt(at), "Core not there")).thenExecute(() -> {
            v.player.setPos(at.getX() + 0.5, at.getY(), at.getZ() - 1.5);
            v.r.ok(AreaMover.store(core, shop, new Selection(v.r.level.dimension(), new BoundingBox(barrel), barrel), v.player));
            v.player.setPos(here);
            force(v.r.level, at, false);
        }).thenWaitUntil(asleep).thenExecute(() -> {
            v.r.ok(AreaTool.carry(room, shop.machines.get(0), v.player));
            v.clickTool(floor);
            v.waits(Awake.TO_RETURN, v.bar);
            v.player.setShiftKeyDown(true);
            v.clickTool(floor);
            v.player.setShiftKeyDown(false);
            h.assertTrue(AreaTool.PLACING.get(v.tool) == null, "Not called off");
        }).thenWaitUntil(v::done).thenIdle(5).thenExecute(() -> h.assertTrue(shop.machines.size() == 1 && v.r.level.isEmptyBlock(floor.above()) && Awake.waits(v.bar.get(v.bar.size() - 1)), "Put down all the same: " + v.bar.get(v.bar.size() - 1)))
                .thenWaitUntil(asleep).thenExecute(() -> {
            h.assertTrue(shop.machines.size() == 1, "It is out there already"); // A test goes on after it has failed.
            v.player.getCooldowns().removeCooldown(v.tool.getItem());
            v.r.ok(AreaTool.carry(room, shop.machines.get(0), v.player));
            v.clickTool(floor);
            v.waits(Awake.TO_RETURN, v.bar);
        }).thenWaitUntil(v::done).thenExecute(() -> h.assertTrue(shop.machines.isEmpty() && v.r.level.getBlockState(floor.above()).is(Blocks.BARREL)
                && AreaTool.PLACING.get(v.tool) == null && !Awake.waits(v.bar.get(v.bar.size() - 1)), "Not put down, or not told so: " + v.bar.get(v.bar.size() - 1))).thenSucceed();
    }

    /** A core and what is on top of it, as soon as they have come from the disk. */
    @GameTest(template = "empty", timeoutTicks = 20_000)
    public static void onlyJustLoaded(GameTestHelper h) {
        var v = new Visit(h);
        BlockPos at = far();
        force(v.r.level, at, true);
        var core = new CoreBlockEntity[] {v.r.relocate(at, v.r.owner, new ItemStack(AppliedWorkshops.CORE.get()))};
        var room = core[0].room();
        var shop = room.workshops.get(0);
        v.r.level.setBlockAndUpdate(at.above(), Blocks.BARREL.defaultBlockState());
        v.player.setPos(at.getX() + 0.5, at.getY(), at.getZ() - 1.5);
        var turns = new int[1];
        var barrel = new BlockEntity[1];
        var steps = h.startSequence().thenIdle(1);
        for (boolean in : new boolean[] {true, false}) {
            steps.thenExecute(() -> {
                force(v.r.level, at, false);
                turns[0] = 0;
                barrel[0] = in ? v.r.level.getBlockEntity(at.above()) : v.r.storage.getBlockEntity(shop.machines.get(0).pos);
            }).thenWaitUntil(() -> {
                v.gone(at, core[0]);
                h.assertTrue(barrel[0].isRemoved(), "The barrel is still loaded");
            }).thenExecute(() -> force(v.r.level, at, true)).thenWaitUntil(() -> h.assertTrue(v.r.level.isLoaded(at), "Not loaded")).thenWaitUntil(() -> {
                core[0] = (CoreBlockEntity) v.r.level.getBlockEntity(at);
                Component answer = in ? secluded(v.r.storage, () -> MachineMover.upload(core[0], shop, v.player)) : MachineMover.withdraw(core[0], shop, shop.machines.get(0), v.player);
                turns[0]++;
                h.assertTrue(answer == null || (in ? Awake.TO_STORE : Awake.TO_RETURN).equals(answer), "Unexpected: " + answer);
                h.assertTrue(answer == null, "Not yet");
            }).thenExecute(() -> h.assertTrue(turns[0] > 20 && shop.machines.isEmpty() != in, (in ? "In" : "Out") + " without waiting for a second: " + turns[0]));
        }
        steps.thenExecute(() -> force(v.r.level, at, false)).thenSucceed();
    }
}
