package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.parts.IPart;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.core.network.clientbound.ClearPatternAccessTerminalPacket;
import appeng.core.network.clientbound.PatternAccessTerminalPacket;
import appeng.core.network.serverbound.InventoryActionPacket;
import appeng.core.network.serverbound.QuickMovePatternPacket;
import appeng.core.network.serverbound.SwitchGuisPacket;
import appeng.helpers.InventoryAction;
import appeng.me.helpers.BaseActionSource;
import appeng.menu.MenuOpener;
import appeng.menu.implementations.PatternAccessTermMenu;
import appeng.menu.locator.MenuLocators;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import appeng.parts.AEBasePart;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.AssetTests.Rig;
import dev.appliedworkshops.CoreMenu.Tab;
import dev.appliedworkshops.LooseItemsTests.Inside;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** Two players at one core. Whatever one of them does, what the other one is doing just then is still about what he sees. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class CrowdTests {
    private static final Logger LOG = LogUtils.getLogger();

    static CoreMenu menu(Rig r, ServerPlayer who) {
        if (who.containerMenu == who.inventoryMenu) r.core.open(who);
        r.h.assertTrue(who.containerMenu instanceof CoreMenu, name(who) + " is at " + who.containerMenu);
        return (CoreMenu) who.containerMenu;
    }
    private static String name(ServerPlayer who) { return who.getGameProfile().getName(); }
    static void send(Rig r, ServerPlayer who, String op, Workshop w, int slot, int arg, String text) {
        var menu = menu(r, who);
        who.tickCount++; // There are only so many requests in a tick.
        menu.handle(who, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, op, w.id, slot, arg, text, null));
    }
    /** What the server tells them without being asked, twice a second. */
    private static void wait(ServerPlayer... players) {
        for (var who : players) {
            who.tickCount += 10;
            who.containerMenu.broadcastChanges();
        }
    }

    /** A furnace, and a barrel beside it. */
    static Inside pair(AutoRig rig) {
        var t = new Inside(rig.h, new Vec3i(2, 1, 1), rig.r.owner);
        t.put(0, 0, 0, "minecraft:furnace");
        t.put(1, 0, 0, "minecraft:barrel");
        t.goesIn(rig.r.core, rig.w);
        return t;
    }
    private static final int INTO = Marks.side(BlockPos.ZERO, Direction.UP), OUT = Marks.side(new BlockPos(1, 0, 0), Direction.UP), FUEL = Marks.side(BlockPos.ZERO, Direction.WEST);
    /** Each of these sides, and what is said about it. */
    private static void has(Inside t, String when, int... said) {
        var marks = new Marks();
        for (int i = 0; i < said.length; i += 2) marks.set(said[i], 0, said[i + 1]);
        t.h.assertTrue(Arrays.equals(marks.save(), t.stored.marks.save()), when + " it has " + Arrays.toString(t.stored.marks.save()) + ", not " + Arrays.toString(marks.save()));
    }
    private static AutoRig pairs(GameTestHelper h) {
        var rig = new AutoRig(h);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack(4));
        return rig;
    }

    /** They all look the same. If another one was before his eyes all of a sudden, he would say the rest of it there, and neither of the two would work. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void heStaysAtTheOneThatHeIsSetting(GameTestHelper h) {
        var rig = pairs(h);
        var r = rig.r;
        Inside first = pair(rig), his = pair(rig), last = pair(rig);
        ServerPlayer one = r.online("one"), other = r.online("other");
        send(r, one, "view", rig.w, 0, Tab.FACES.ordinal(), his.stored.id.toString());
        send(r, one, "mark", rig.w, OUT, 2, his.stored.id.toString());
        send(r, other, "put_back", rig.w, 0, 0, first.stored.id.toString());
        h.assertTrue(rig.w.machines.size() == 2, "The first one is still here");
        wait(one, other);
        has(last, "Before he is done", new int[0]);
        r.level.setBlockAndUpdate(r.top, Blocks.SMOKER.defaultBlockState());
        send(r, other, "upload", rig.w, 0, 0, "");
        h.assertTrue(rig.w.machines.size() == 3, "No smoker in here");
        wait(one, other);
        has(last, "Before he is done", new int[0]);
        send(r, one, "mark", rig.w, INTO, 1, menu(r, one).view.getUUID("setId").toString());
        // The same while he is away to order something for it.
        r.core.leave(one);
        one.doCloseContainer();
        for (var t : List.of(his, last)) has(t, "When he has gone", INTO, 1, OUT, 2);
        send(r, other, "withdraw", rig.w, 0, 0, rig.w.machines.getLast().id.toString());
        h.assertTrue(rig.w.machines.size() == 2, "The smoker is still here");
        r.core.returnToMainMenu(one, null);
        h.assertTrue(sees(r, one).equals(his.stored.id), "Back from there he sees another one");
        // Where he turns to himself is another matter, and so is one that is gone.
        send(r, one, "view", rig.w, 1, Tab.FACES.ordinal(), "");
        h.assertTrue(sees(r, one).equals(last.stored.id), "Cannot turn the page");
        send(r, one, "view", rig.w, 0, Tab.FACES.ordinal(), "");
        for (var pos : List.of(his.origin, his.origin.east())) r.level.removeBlock(pos, false);
        send(r, other, "put_back", rig.w, 0, 0, his.stored.id.toString());
        h.assertTrue(rig.w.machines.size() == 1 && sees(r, one).equals(last.stored.id), "Still sees one that is gone");
        h.succeed();
    }
    private static UUID sees(Rig r, ServerPlayer who) {
        wait(who);
        return menu(r, who).view.getUUID("setId");
    }

    /** One of them says where it goes in, the other one where it comes out. The first to leave does not mean that it is done. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void bothAreSettingTheSameOne(GameTestHelper h) {
        var rig = pairs(h);
        var r = rig.r;
        Inside both = pair(rig), next = pair(rig);
        ServerPlayer one = r.online("one"), other = r.online("other");
        String id = both.stored.id.toString();
        players(r).addAll(List.of(one, other));
        try {
            for (var who : List.of(one, other)) send(r, who, "view", rig.w, 0, Tab.FACES.ordinal(), id);
            send(r, one, "mark", rig.w, OUT, 2, id);
            send(r, other, "mark", rig.w, INTO, 1, id);
            one.doCloseContainer();
            has(next, "While the other one is still at it", new int[0]);
            send(r, other, "mark", rig.w, FUEL, 1, id);
            other.doCloseContainer();
            has(next, "Once both are done", INTO, 1, OUT, 2, FUEL, 1);
            // Whoever was at it when somebody has taken the core away is not any more.
            next.stored.marks.reset(0);
            send(r, one, "mark", rig.w, FUEL, 2, id);
            BlockPos at = r.core.getBlockPos();
            var taken = Block.getDrops(r.core.getBlockState(), r.level, at, r.core).getFirst();
            r.level.removeBlock(at, false);
            one.doCloseContainer();
            r.relocate(at, other, taken).open(other);
            send(r, other, "view", rig.w, 0, Tab.FACES.ordinal(), id);
            send(r, other, "mark", rig.w, OUT, 0, id);
            other.doCloseContainer();
            has(next, "When only the second one was at the core in its new place", INTO, 1, FUEL, 2);
        } finally {
            players(r).removeAll(List.of(one, other));
        }
        h.succeed();
    }
    /** Those that the server knows of. Whoever gets in there has to get out again. */
    private static List<ServerPlayer> players(Rig r) { return ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, r.level.getServer().getPlayerList(), "players"); }

    /** Each of them comes with something of his own. A workshop that was made for that is his, and does not go under the feet of anybody else either. */
    @GameTest(template = "empty")
    public static void eachGetsAWorkshopForWhatHeBrings(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        r.upload();
        ServerPlayer one = r.online("one"), other = r.online("other"), third = r.online("third");
        bring(h, one, 4, Blocks.SMOKER);
        bring(h, other, 9, Blocks.BLAST_FURNACE);
        var his = shown(r, one);
        var theirs = shown(r, other);
        h.assertTrue(his.isBlank() && theirs.isBlank() && his != theirs && r.room.workshops.equals(List.of(r.shop, his, theirs)), "They share " + his.id + ", of " + r.room.workshops.size());
        send(r, third, "view", his, 0, Tab.PATTERNS.ordinal(), "");
        one.doCloseContainer();
        h.assertTrue(shown(r, other) == theirs, "It is gone along with the first one");
        h.assertTrue(shown(r, third) == his, "The first one has left, and all that is left of the workshop that he looks at is " + shown(r, third).label());
        send(r, other, "area", theirs, 0, 1, "");
        h.assertTrue(theirs.machines.size() == 1 && r.shop.machines.size() == 1, "The blast furnace went elsewhere");
        for (var who : List.of(other, third)) who.doCloseContainer();
        h.assertTrue(r.room.workshops.contains(theirs), "It is in use");
        h.succeed();
    }

    /** What could neither come in nor go back waits for its workshop. Without that it would wait forever. */
    @GameTest(template = "empty")
    public static void whatWaitsKeepsItsWorkshop(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var m = r.upload();
        var one = r.online("one");
        for (boolean waits : new boolean[] {true, false}) {
            bring(h, one, 4, Blocks.SMOKER);
            var his = shown(r, one);
            h.assertTrue(his != r.shop, "Nothing has been made ready");
            if (waits) MachineRecovery.hold(r.storage, r.room.id, his.id, m, Blueprint.capture(r.storage, m.pos, new Vec3i(1, 1, 1)).save());
            one.doCloseContainer();
            h.assertTrue(r.room.workshops.contains(his) == waits, waits ? "Its workshop is gone" : "Left behind");
            MachineRecovery.drop(r.storage, m.id);
            r.room.workshops.remove(his);
        }
        h.succeed();
    }
    private static void bring(GameTestHelper h, ServerPlayer who, int x, Block block) {
        BlockPos at = h.absolutePos(new BlockPos(x, 2, 10));
        who.serverLevel().setBlockAndUpdate(at, block.defaultBlockState());
        var tool = new ItemStack(AreaTool.ITEM.get());
        who.setItemInHand(InteractionHand.MAIN_HAND, tool);
        var refused = AreaTool.mark(who, tool, at);
        h.assertTrue(AreaTool.marked(who) != null, "Not marked: " + refused);
    }
    private static Workshop shown(Rig r, ServerPlayer who) {
        menu(r, who);
        wait(who);
        var id = menu(r, who).view.getCompound("selected").getUUID("id");
        return r.room.workshops.stream().filter(w -> w.id.equals(id)).findFirst().orElseThrow();
    }

    /** Both see the same slot, and only one of them can be the first. For the other one there is nothing left to do, and least of all the opposite. */
    @GameTest(template = "empty")
    public static void bothReachForTheSameSurges(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var furnace = r.upload();
        ServerPlayer one = r.online("one"), other = r.online("other");
        for (int button : new int[] {0, 1}) {
            for (var who : List.of(one, other)) who.getInventory().setItem(20, SoulBoost.items(2));
            furnace.surges = 3 - 2 * button;
            for (var who : List.of(one, other)) send(r, who, "surge", r.shop, 0, button, furnace.id.toString());
            h.assertTrue(furnace.surges == 0 && one.containerMenu.getCarried().getCount() == 3 - 2 * button && other.containerMenu.getCarried().isEmpty() && other.getInventory().getItem(20).getCount() == 2,
                    "He wanted some out of there, and has put in " + furnace.surges + " of his own");
            one.containerMenu.setCarried(ItemStack.EMPTY);
            for (var who : List.of(one, other)) send(r, who, "surge", r.shop, 0, 3 + button, furnace.id.toString());
            h.assertTrue(furnace.surges == 2 - button && one.getInventory().getItem(20).getCount() == button && other.containerMenu.getCarried().isEmpty() && other.getInventory().getItem(20).getCount() == 2,
                    "He wanted to put some in, and has taken out " + other.containerMenu.getCarried());
        }
        h.succeed();
    }

    /** Anybody can take the core along. That it is gone is saved at once, and so is the bag that it is in by now, whether or not that one has ever used it. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "crowd bag")
    public static void whoeverTakesTheCoreAlong(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = r.core.getBlockPos();
        Item core = AppliedWorkshops.CORE.get().asItem();
        BooleanSupplier stands = () -> MoveSaverTests.index(r).byId(r.room.id) instanceof Room saved && saved.core != null;
        var steps = h.startSequence();
        for (boolean wrench : new boolean[] {true, false}) {
            var taker = r.online("taker");
            steps.thenIdle(1).thenWaitUntil(() -> MoveSaverTests.await(h, stands.getAsBoolean(), "The index has never heard of it")).thenExecute(() -> {
                players(r).add(taker);
                if (wrench) wrench(taker, at);
                else {
                    taker.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                    taker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                    taker.gameMode.destroyBlock(at);
                    for (var drop : r.level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(1))) {
                        drop.setNoPickUpDelay();
                        drop.playerTouch(taker);
                    }
                }
                h.assertTrue(r.room.core == null && taker.getInventory().countItem(core) == 1, "He has not got it");
            }).thenWaitUntil(() -> MoveSaverTests.await(h, !stands.getAsBoolean(), "The index still has it there")).thenExecute(() -> {
                players(r).remove(taker);
                h.assertTrue(MoveSaverTests.bag(h, taker).toString().contains("appliedworkshops:core"), "On disk it is in there no more, and in no bag either");
                r.relocate(at, taker, taker.getInventory().items.stream().filter(stack -> stack.is(core)).findFirst().orElseThrow());
            });
        }
        steps.thenSucceed();
    }
    private static void wrench(ServerPlayer who, BlockPos at) {
        var hand = who.getMainHandItem();
        who.setItemInHand(InteractionHand.MAIN_HAND, AEItems.CERTUS_QUARTZ_WRENCH.stack());
        who.setShiftKeyDown(true);
        click(who, at);
        who.setShiftKeyDown(false);
        who.setItemInHand(InteractionHand.MAIN_HAND, hand);
    }
    /** On top of it, with what is in his hand. */
    static void click(ServerPlayer who, BlockPos at) { CommonHooks.onRightClickBlock(who, InteractionHand.MAIN_HAND, at, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false)); }

    /** The same old room is in both of their lists. Whoever is first gets it back or gets rid of it, and all that the other one gets is an answer. */
    @GameTest(template = "empty")
    public static void bothAtTheSameOldRoom(GameTestHelper h) {
        var r = new Rig(h);
        // Who both can have it back is for the team to say. The same one twice will do here.
        ServerPlayer one = r.owner, other = Rig.connect(new ServerPlayer(r.level.getServer(), r.level, r.owner.getGameProfile(), ClientInformation.createDefault()));
        other.setPos(one.position());
        BlockPos at = r.core.getBlockPos();
        var ways = List.of("recover", "abandon");
        for (boolean same : new boolean[] {true, false}) for (String first : ways) for (String second : ways) {
            r.level.removeBlock(at, false);
            var old = r.place(at, one);
            var lost = old.room();
            var shop = new Workshop("");
            lost.workshops.add(shop);
            var cargo = r.barrel();
            r.ok(MachineMover.upload(old, shop, one));
            r.level.removeBlock(at, false);
            CoreBlockEntity here = r.place(at.south(2), one), there = same ? here : r.place(at.north(2), one);
            r.ok(CoreActions.execute(one, here, first, CoreMenu.NONE, 0, 0, lost.id.toString()));
            var told = CoreActions.execute(other, there, second, CoreMenu.NONE, 0, 0, lost.id.toString());
            boolean kept = first.equals("recover");
            String when = "First " + first + ", then " + second + (same ? " at the same core" : "") + ": ";
            h.assertTrue(told != null, when + "both have got what they wanted");
            h.assertTrue((RoomStore.get(r.level).byId(lost.id) == lost) == kept && (here.room() == lost) == kept && here.room() != null && (same || there.room() != lost && there.room() != null), when + "it is somewhere else");
            if (kept) {
                r.ok(MachineMover.withdraw(here, shop, shop.machines.getFirst(), one));
                r.checkBarrel(r.level, here.getBlockPos().above(), cargo);
                r.level.removeBlock(here.getBlockPos().above(), false);
            }
            for (var core : List.of(here, there)) r.level.removeBlock(core.getBlockPos(), false);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 4000, batch = "crowd 1")
    public static void threeAtOnce1(GameTestHelper h) { threeAtOnce(h, 1); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "crowd 2")
    public static void threeAtOnce2(GameTestHelper h) { threeAtOnce(h, 2); }
    private static void threeAtOnce(GameTestHelper h, long seed) { new Crowd(h, seed).run(600, "window", "order", "terminal", "takes the core", "puts the core back"); }

    /** One of them, who always clicks on what he has seen a moment ago. */
    static final class Guest {
        final ServerPlayer player;
        /** The page that has come in last, and the one before his eyes. */
        CompoundTag sent = new CompoundTag(), seen = sent;
        List<UUID> machines = List.of();
        /** What AE2's terminal lists. */
        final List<Long> rows = new ArrayList<>();

        Guest(Rig r, String name) {
            player = r.online(name);
            var channel = new EmbeddedChannel();
            player.connection = new ServerGamePacketListenerImpl(player.server, new Connection(PacketFlow.SERVERBOUND) {
                @Override public Channel channel() { return channel; }
            }, player, CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    if (packet instanceof ClientboundCustomPayloadPacket custom) switch (custom.payload()) {
                        case CoreMenu.Update update -> sent = update.snapshot();
                        case ClearPatternAccessTerminalPacket clear -> rows.clear();
                        case PatternAccessTerminalPacket row when row.fullUpdate() -> rows.add(row.inventoryId());
                        default -> {}
                    }
                }
            };
        }
    }

    /**
     * Three of them click at random: on whatever is in the core, in the windows to order, in AE2's terminal for patterns, and on the core and the machine
     * above it. Whoever is first, and whatever the others still have before their eyes: there are as many of everything as before.
     */
    static class Crowd {
        private static final AEItemKey COBBLE = AEItemKey.of(Items.COBBLESTONE);
        private static final Item PATTERN = AEItems.PROCESSING_PATTERN.asItem(), CORE = AppliedWorkshops.CORE.get().asItem();
        /** Machines come out on top of each other. */
        private static final int TALL = 6;
        final GameTestHelper h;
        final OrderTests.Site s;
        final Rig r;
        final RandomSource random;
        final BlockPos at;
        final List<Guest> guests;
        final IPart terminal;
        final Map<Item, Long> had = new LinkedHashMap<>();
        /** What they have done last, and how often each of it. */
        final ArrayDeque<String> log = new ArrayDeque<>();
        final Map<String, Integer> done = new TreeMap<>();

        Crowd(GameTestHelper h, long seed) {
            this.h = h;
            s = new OrderTests.Site(h);
            r = s.r;
            random = RandomSource.create(seed);
            at = r.core.getBlockPos();
            guests = Stream.of("One", "Two", "Three").map(name -> new Guest(r, name)).toList();
            s.rig.upload(r.shop, "ae2:inscriber", tile -> ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack(2)));
            r.level.removeBlock(r.top, false);
            s.rig.upload(r.shop, "minecraft:furnace", tile -> {});
            r.level.removeBlock(r.top, false);
            r.room.workshops.add(new Workshop("B"));
            var products = new ArrayList<>(s.parts().stream().map(OrderTests.Part::key).toList());
            products.addAll(Stream.of(AEBlocks.INSCRIBER, AEItems.SPEED_CARD, SoulBoost.items(1).getItem(), Items.FURNACE).map(AEItemKey::of).toList());
            s.maker.resize(2);
            for (int i = 0; i < products.size(); i++) s.maker.patterns.set(i, Cpu.pattern(Cpu.of(products.get(i), 1), Cpu.of(COBBLE, 1)));
            r.core.changed();
            for (var product : products) had.put(product.getItem(), 0L);
            PartHelper.setPart(r.level, at.south(), null, r.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
            terminal = PartHelper.setPart(r.level, at.south(), Direction.SOUTH, r.owner, AEParts.PATTERN_ACCESS_TERMINAL.get());
        }

        /** Each of these kinds has to happen now and then. */
        void run(int ticks, String... kinds) {
            h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenIdle(10).thenExecute(() -> {
                r.level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(20)).forEach(ItemEntity::discard); // From the test before this one, maybe even its core.
                for (Item item : had.keySet()) {
                    s.rig.stock(AEItemKey.of(item), random.nextInt(3));
                    for (var guest : guests) guest.player.getInventory().add(new ItemStack(item, random.nextInt(2)));
                }
                for (Item item : List.of(PATTERN, CORE)) had.put(item, 0L);
                had.replaceAll((item, none) -> total(item));
                guests.forEach(guest -> players(r).add(guest.player));
            }).thenExecuteFor(ticks, () -> {
                try {
                    tick();
                } catch (RuntimeException | AssertionError ex) {
                    guests.forEach(guest -> players(r).remove(guest.player));
                    LOG.error("After {}", String.join("\n", log), ex);
                    throw ex;
                }
            }).thenExecute(() -> {
                guests.forEach(guest -> players(r).remove(guest.player));
                for (String kind : kinds) h.assertTrue(done.getOrDefault(kind, 0) > 2, "Hardly any " + kind + " in " + done);
            }).thenSucceed();
        }

        void tick() {
            for (var guest : guests) { // As in every tick of a real one.
                var player = guest.player;
                player.tickCount++;
                player.getCooldowns().tick();
                if (!player.containerMenu.stillValid(player)) player.closeContainer();
                player.containerMenu.broadcastChanges();
            }
            if (h.getTick() % 20 == 0 && grid() instanceof IGrid grid) again(grid);
            for (int i = 0; i < 10; i++) {
                var guest = any(guests);
                if (random.nextInt(3) == 0) look(guest);
                switch (guest.player.containerMenu) {
                    case CoreMenu menu -> core(guest, menu);
                    case CraftConfirmMenu window -> plan(guest, window);
                    case CraftAmountMenu window -> amount(guest, window);
                    case PatternAccessTermMenu menu -> terminal(guest, menu);
                    default -> outside(guest);
                }
                check();
            }
        }
        /** Nothing ever gets done here, so the CPUs and the stone come back once in a while, and so do the patterns. */
        private void again(IGrid grid) {
            grid.getCraftingService().getCpus().forEach(ICraftingCPU::cancelJob);
            for (var w : r.room.workshops) for (var m : w.machines) if (r.storage.getBlockEntity(m.pos) instanceof Container box) ContainerHelper.clearOrCountMatchingItems(box, stack -> stack.is(Items.COBBLESTONE), -1, false);
            long stone = me().getAvailableStacks().get(COBBLE);
            if (stone < 32) me(grid).insert(COBBLE, 64 - stone, Actionable.MODULATE, new BaseActionSource());
            if (stands() instanceof CoreBlockEntity core) for (var guest : guests) for (var stack : guest.player.getInventory().items) if (stack.is(PATTERN)) CoreActions.install(core, s.maker, stack, refusal -> {});
        }
        /** They leave the maker alone, or there would soon be nothing left to order. Only the terminal gets at its patterns. */
        private void look(Guest guest) {
            guest.seen = guest.sent;
            if (guest.seen.contains("machines")) guest.machines = ids(guest.seen.getList("machines", Tag.TAG_COMPOUND), s.maker.machines.getFirst().id);
        }
        private static List<UUID> ids(ListTag all, UUID but) { return all.stream().map(one -> ((CompoundTag) one).getUUID("id")).filter(id -> !id.equals(but)).toList(); }
        void note(Guest guest, String kind, Object... what) {
            done.merge(kind, 1, Integer::sum);
            log.addLast(h.getTick() + " " + name(guest.player) + ": " + kind + " " + Arrays.toString(what));
            while (log.size() > 40) log.removeFirst();
        }

        private @Nullable CoreBlockEntity stands() { return r.level.getBlockEntity(at) instanceof CoreBlockEntity core && core.room() == r.room ? core : null; }
        private @Nullable IGrid grid() { return s.rig.drive.getMainNode().isActive() ? s.rig.drive.getMainNode().getGrid() : null; }
        private static MEStorage me(IGrid grid) { return grid.getStorageService().getInventory(); }
        /** Also while the core is gone. */
        private MEStorage me() { return s.rig.drive.getOriginalCellInventory(0); }

        private long total(Item item) {
            long n = 0;
            for (var guest : guests) {
                var bag = guest.player.getInventory();
                for (int i = 0; i < bag.getContainerSize(); i++) n += of(bag.getItem(i), item);
                n += of(guest.player.containerMenu.getCarried(), item);
            }
            for (var entry : me().getAvailableStacks()) if (entry.getKey() instanceof AEItemKey key && key.getItem() == item) n += entry.getLongValue();
            for (var drop : r.level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(20))) n += of(drop.getItem(), item);
            for (var part : r.room.upgrades) n += of(part, item);
            for (var w : r.room.workshops) {
                if (item == AEBlocks.PATTERN_PROVIDER.asItem()) n += w.providers;
                for (var part : w.fittings()) n += of(part, item);
                for (var pattern : w.patterns) n += of(pattern, item);
                for (var left : Stream.concat(w.pending().stream(), w.remainders.stream()).toList()) if (left.what() instanceof AEItemKey key && key.getItem() == item) n += left.amount();
                for (var m : w.machines) {
                    if (item == SoulBoost.items(1).getItem()) n += m.installed();
                    for (var tile : tiles(r.storage, m.box())) n += of(tile, item);
                }
            }
            for (var tile : tiles(r.level, new BoundingBox(at).inflatedBy(8))) n += of(tile, item);
            return n;
        }
        static List<BlockEntity> tiles(ServerLevel level, BoundingBox box) {
            return ChunkPos.rangeClosed(new ChunkPos(box.minX() >> 4, box.minZ() >> 4), new ChunkPos(box.maxX() >> 4, box.maxZ() >> 4))
                    .flatMap(chunk -> level.getChunk(chunk.x, chunk.z).getBlockEntities().values().stream()).filter(tile -> box.isInside(tile.getBlockPos())).toList();
        }
        private static long of(ItemStack stack, Item item) { return stack.is(item) ? stack.getCount() : 0; }
        private static long of(BlockEntity tile, Item item) {
            long n = (tile.getBlockState().getBlock().asItem() == item ? 1 : 0) + (tile instanceof Container box ? box.countItem(item) : 0);
            if (tile instanceof IUpgradeableObject host) for (var card : host.getUpgrades()) n += of(card, item);
            return n;
        }
        void check() {
            had.forEach((item, before) -> {
                long now = total(item);
                h.assertTrue(now == before, "Of " + item + " there are " + now + " and not " + before);
            });
            var room = r.room;
            int components = room.upgrades.subList(0, 3).stream().mapToInt(ItemStack::getCount).sum();
            h.assertTrue(components <= room.componentLimit() && room.used() <= room.capacity(), "Too many: " + components + " components, " + room.used() + " of " + room.capacity() + " bays");
            for (var w : room.workshops) {
                h.assertTrue(w.patterns.size() == 9 * w.providers && (!w.bus.isEmpty() || w.cards.stream().allMatch(ItemStack::isEmpty)), "Something is left over in " + w.label());
                for (var m : w.machines) for (var boost : m.boosts) h.assertTrue(boost.surges >= 0 && boost.surges <= SoulBoost.MAX, "Surges in one place: " + boost.surges);
            }
        }

        private void send(Guest guest, CoreMenu menu, String op, UUID group, int slot, int arg, String text) { send(guest, menu, op, group, slot, arg, text, null); }
        void send(Guest guest, CoreMenu menu, String op, UUID group, int slot, int arg, String text, @Nullable AEKey key) {
            note(guest, op, slot, arg, text, key);
            menu.handle(guest.player, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, op, group, slot, arg, text, key));
        }
        private void click(Guest guest, AbstractContainerMenu menu) {
            int slot = random.nextInt(menu.slots.size());
            var type = any(List.of(ClickType.PICKUP, ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.THROW, ClickType.PICKUP_ALL, ClickType.QUICK_CRAFT));
            int button = random.nextInt(type == ClickType.SWAP ? 9 : 2);
            note(guest, "click", type, slot, button, menu.getSlot(slot).getItem());
            if (type != ClickType.QUICK_CRAFT) {
                menu.clicked(slot, button, type, guest.player);
                return;
            }
            menu.clicked(-999, AbstractContainerMenu.getQuickcraftMask(0, button), type, guest.player);
            for (int i = 0; i < 3; i++) menu.clicked(random.nextInt(menu.slots.size()), AbstractContainerMenu.getQuickcraftMask(1, button), type, guest.player);
            menu.clicked(-999, AbstractContainerMenu.getQuickcraftMask(2, button), type, guest.player);
        }
        void leave(Guest guest) {
            note(guest, "leave");
            guest.player.closeContainer();
        }
        <T> T any(List<T> all) { return all.get(random.nextInt(all.size())); }

        void core(Guest guest, CoreMenu menu) {
            if (guest.seen.isEmpty()) return; // Nothing has come in yet.
            var player = guest.player;
            var bag = player.getInventory();
            var folders = ids(guest.seen.getList("workshops", Tag.TAG_COMPOUND), s.maker.id);
            if (folders.isEmpty()) {
                send(guest, menu, "create", CoreMenu.NONE, 0, 0, "");
                return;
            }
            UUID here = guest.seen.getCompound("selected").getUUID("id"), there = any(folders);
            String machine = guest.machines.isEmpty() ? "" : any(guest.machines).toString(), revision = Long.toString(guest.seen.getLong("revision"));
            int top = 9 * guest.seen.getInt("page"), cell = top + random.nextInt(18);
            switch (here.equals(s.maker.id) ? 26 : random.nextInt(40)) {
                case 0, 1, 2 -> send(guest, menu, "provider", here, 0, random.nextInt(3) == 0 ? -1 : 1, "");
                case 3, 4 -> send(guest, menu, "bus", here, 0, random.nextInt(3) == 0 ? -1 : 1, "");
                case 5, 6 -> send(guest, menu, "upgrade", here, random.nextInt(3), random.nextInt(4) == 0 ? -1 : 1, "");
                case 7 -> send(guest, menu, "component", here, random.nextInt(3), random.nextInt(2), "");
                case 8, 9 -> send(guest, menu, "card", here, random.nextInt(2), 0, "");
                case 10 -> send(guest, menu, "own_card", here, 0, 0, "");
                case 11, 12 -> send(guest, menu, "surge", here, 0, random.nextInt(5), machine);
                case 13, 14 -> send(guest, menu, "clone", here, 0, random.nextInt(2), machine);
                case 15, 16 -> send(guest, menu, "withdraw", here, 0, random.nextInt(2), machine);
                case 17, 18 -> send(guest, menu, "upload", here, 0, 0, "");
                case 19 -> send(guest, menu, "install", here, 0, random.nextInt(2), "");
                case 20 -> send(guest, menu, "improve", here, 0, random.nextInt(2), machine);
                case 21 -> send(guest, menu, "adopt", there, 0, 0, machine);
                case 22 -> { if (folders.size() < 6) send(guest, menu, "create", CoreMenu.NONE, 0, 0, ""); }
                case 23, 24 -> send(guest, menu, "delete", there, 0, 0, "");
                case 25 -> send(guest, menu, "move", there, 0, random.nextInt(6), "");
                case 26, 27, 28 -> send(guest, menu, "view", there, random.nextInt(3), any(List.of(Tab.PATTERNS, Tab.PATTERNS, Tab.SUPPLIES, Tab.SUPPLIES, Tab.UPGRADES, Tab.FACES)).ordinal(), "");
                case 29, 30 -> send(guest, menu, "pattern", here, cell, random.nextInt(2), revision);
                case 31 -> send(guest, menu, "drag_pattern", here, cell, top + random.nextInt(18), revision);
                case 32 -> { // As with a terminal, in and out.
                    int slot = random.nextInt(bag.items.size());
                    var stack = bag.getItem(slot);
                    if (stack.isEmpty() || stack.is(Items.STONE) || stack.is(CORE) || !(grid() instanceof IGrid grid)) return;
                    note(guest, "store", stack);
                    bag.removeItem(slot, (int) me(grid).insert(AEItemKey.of(stack), stack.getCount(), Actionable.MODULATE, new BaseActionSource()));
                }
                case 33 -> {
                    var item = any(List.copyOf(had.keySet()));
                    if (!(grid() instanceof IGrid grid)) return;
                    note(guest, "fetch", item);
                    bag.placeItemBackInInventory(new ItemStack(item, (int) me(grid).extract(AEItemKey.of(item), 1 + random.nextInt(3), Actionable.MODULATE, new BaseActionSource())));
                }
                case 34 -> {
                    boolean full = random.nextInt(3) == 0;
                    note(guest, full ? "full" : "roomy");
                    for (int i = 0; i < bag.items.size(); i++) {
                        if (bag.getItem(i).is(Items.STONE)) bag.setItem(i, ItemStack.EMPTY);
                        if (full && bag.getItem(i).isEmpty() && random.nextInt(12) != 0) bag.setItem(i, new ItemStack(Items.STONE, 64));
                    }
                }
                case 35, 36 -> leave(guest);
                default -> click(guest, menu);
            }
            if (player.containerMenu instanceof CraftConfirmMenu) note(guest, "window");
        }

        private void plan(Guest guest, CraftConfirmMenu window) {
            window.broadcastChanges();
            if (guest.player.containerMenu != window || !window.stillValid(guest.player)) return; // He did not want to see the plan, or the core has just gone.
            switch (random.nextInt(8)) {
                case 0, 1 -> {
                    window.startJob();
                    if (guest.player.containerMenu != window) note(guest, "order");
                }
                case 2 -> {
                    note(guest, "cancel");
                    window.goBack();
                }
                case 3 -> back(guest);
                case 4 -> leave(guest);
                default -> {}
            }
        }
        private void amount(Guest guest, CraftAmountMenu window) {
            switch (random.nextInt(4)) {
                case 0 -> {
                    note(guest, "amount");
                    window.confirm(1 + random.nextInt(3), random.nextBoolean(), random.nextBoolean());
                }
                case 1 -> leave(guest);
                default -> back(guest);
            }
        }
        private void back(Guest guest) {
            note(guest, "back");
            SwitchGuisPacket.returnToParentMenu().handleOnServer(guest.player);
        }

        private void terminal(Guest guest, PatternAccessTermMenu menu) {
            int what = random.nextInt(24);
            if (what < 2) leave(guest);
            else if (what < 8 || guest.rows.isEmpty()) click(guest, menu);
            else if (what < 11) {
                int slot = random.nextInt(menu.slots.size());
                note(guest, "terminal", "quick", slot);
                new QuickMovePatternPacket(menu.containerId, slot, List.copyOf(guest.rows)).handleOnServer(guest.player);
            } else {
                var action = any(List.of(InventoryAction.PICKUP_OR_SET_DOWN, InventoryAction.PICKUP_OR_SET_DOWN, InventoryAction.PICKUP_OR_SET_DOWN, InventoryAction.SPLIT_OR_PLACE_SINGLE, InventoryAction.SHIFT_CLICK, InventoryAction.MOVE_REGION));
                long row = any(guest.rows);
                int slot = random.nextInt(9);
                note(guest, "terminal", action, row, slot);
                new InventoryActionPacket(action, slot, row).handleOnServer(guest.player);
            }
        }

        /** With nothing open. */
        void outside(Guest guest) {
            var player = guest.player;
            var bag = player.getInventory();
            var core = stands();
            switch (random.nextInt(24)) {
                case 0, 1, 2 -> {
                    note(guest, "terminal opens");
                    guest.rows.clear();
                    MenuOpener.open(PatternAccessTermMenu.TYPE, player, MenuLocators.forPart((AEBasePart) terminal));
                }
                case 3, 4 -> { // Puts one above the core.
                    int slot = slot(bag, stack -> stack.is(AEBlocks.INSCRIBER.asItem()) || stack.is(Items.FURNACE));
                    if (slot < 0 || !r.level.isEmptyBlock(at.above())) return;
                    var stack = bag.removeItem(slot, 1);
                    note(guest, "puts down", stack);
                    r.level.setBlockAndUpdate(at.above(), Block.byItem(stack.getItem()).defaultBlockState());
                    r.level.getBlockEntity(at.above()).applyComponentsFromItemStack(stack);
                }
                case 5 -> {
                    note(guest, "digs");
                    IntStream.rangeClosed(1, TALL).mapToObj(at::above).filter(pos -> r.level.getBlockEntity(pos) != null).findFirst().ifPresent(pos -> r.level.destroyBlock(pos, true, player));
                }
                case 6, 7 -> {
                    note(guest, "collects");
                    for (var drop : r.level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(20))) {
                        bag.add(drop.getItem());
                        if (drop.getItem().isEmpty()) drop.discard();
                    }
                }
                case 8, 9, 10 -> {
                    int slot = slot(bag, stack -> stack.is(CORE));
                    if (core != null && random.nextInt(3) == 0) {
                        note(guest, "takes the core");
                        wrench(player, at);
                        h.assertTrue(stands() == null, "The core is still there");
                    } else if (core == null && slot >= 0) {
                        note(guest, "puts the core back");
                        r.relocate(at, player, bag.removeItem(slot, 1));
                        h.assertTrue(stands() != null, "It has not found its room");
                    }
                }
                default -> open(guest);
            }
        }
        void open(Guest guest) {
            if (!(stands() instanceof CoreBlockEntity core)) return;
            note(guest, "opens");
            guest.seen = guest.sent = new CompoundTag();
            core.open(guest.player);
        }
        static int slot(Inventory bag, Predicate<ItemStack> wanted) { return IntStream.range(0, bag.items.size()).filter(i -> wanted.test(bag.getItem(i))).findFirst().orElse(-1); }
    }
}
