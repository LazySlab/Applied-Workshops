package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.stacks.AEItemKey;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.network.serverbound.SwitchGuisPacket;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import dev.appliedworkshops.CoreMenu.Tab;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Somebody clicks at random on everything that puts a part in or takes one out. However that goes, there are as many of each as before, in the game and on disk. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class OrderFuzzTests {
    private static final AEItemKey COBBLE = AEItemKey.of(Items.COBBLESTONE), INSCRIBER = AEItemKey.of(AEBlocks.INSCRIBER), SPEED = AEItemKey.of(AEItems.SPEED_CARD), MEDIUM = AEItemKey.of(AEItems.SPATIAL_16_CELL_COMPONENT);
    private static final Item SURGE = SoulBoost.items(1).getItem();

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void clicks1(GameTestHelper h) { new Clicks(h, 1).run(); }
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void clicks2(GameTestHelper h) { new Clicks(h, 2).run(); }
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void clicks3(GameTestHelper h) { new Clicks(h, 3).run(); }

    @GameTest(template = "empty", timeoutTicks = 4000, batch = "order disk 1")
    public static void disk(GameTestHelper h) { new Disk(h, 1, false, false).run(); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "order disk 2")
    public static void diskOfASlowServer(GameTestHelper h) { new Disk(h, 3, true, false).run(); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "order disk 3")
    public static void diskWithOrdinarySaves(GameTestHelper h) { new Disk(h, 5, false, true).run(); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "order disk 4")
    public static void diskOfASlowServerWithOrdinarySaves(GameTestHelper h) { new Disk(h, 6, true, true).run(); }

    /** All of these that the core has in its slots and rows. */
    private static long inside(Room room, Item item) {
        long n = 0;
        for (var stack : room.upgrades) if (stack.is(item)) n += stack.getCount();
        for (var w : room.workshops) {
            if (AEBlocks.PATTERN_PROVIDER.asItem() == item) n += w.providers;
            if (w.bus.is(item)) n += w.bus.getCount();
            for (var card : w.cards) if (card.is(item)) n += card.getCount();
            if (item == SURGE) for (var machine : w.machines) n += machine.installed();
        }
        return n;
    }

    private abstract static class Fuzz {
        final GameTestHelper h;
        final OrderTests.Site s;
        final RandomSource random;
        /** What he has done last. */
        final ArrayDeque<String> log = new ArrayDeque<>();

        Fuzz(GameTestHelper h, long seed) {
            this.h = h;
            s = new OrderTests.Site(h);
            random = RandomSource.create(seed);
        }
        void note(String what) {
            log.addLast(h.getTick() + " " + what);
            while (log.size() > 20) log.removeFirst();
        }
        void ask(UUID group, String op, int slot, int arg, String text) {
            note(op + " " + slot + " " + arg);
            s.send(group, op, slot, arg, text);
        }
        /** At hand, but for ME. */
        long carried(Item item) {
            long n = 0;
            var bag = s.user.getInventory();
            for (int i = 0; i < bag.getContainerSize(); i++) if (bag.getItem(i).is(item)) n += bag.getItem(i).getCount();
            var held = s.user.containerMenu.getCarried();
            return held.is(item) ? n + held.getCount() : n;
        }
    }

    /** In the game: with machines that are built and picked up, slots that are clicked in every way, windows that are started, cancelled and closed, and a bag that is full now and then. */
    private static final class Clicks extends Fuzz {
        private final Map<Item, Long> had = new LinkedHashMap<>();
        private final UUID furnace;
        private UUID other;
        private int windows, orders;

        Clicks(GameTestHelper h, long seed) {
            super(h, seed);
            s.rig.upload(s.r.shop, "ae2:inscriber", tile -> ((IUpgradeableObject) tile).getUpgrades().addItems(AEItems.SPEED_CARD.stack(2)));
            s.r.level.removeBlock(s.r.top, false);
            furnace = s.rig.upload(s.r.shop, "minecraft:furnace", tile -> {}).id;
            s.r.level.removeBlock(s.r.top, false);
            var second = new Workshop("B");
            s.r.room.workshops.add(second);
            other = second.id;
            var products = new ArrayList<>(s.parts().stream().map(OrderTests.Part::key).toList());
            products.addAll(List.of(INSCRIBER, SPEED, AEItemKey.of(SURGE)));
            s.maker.resize(2);
            for (int i = 0; i < products.size(); i++) s.maker.patterns.set(i, Cpu.pattern(Cpu.of(products.get(i), 1), Cpu.of(COBBLE, 1)));
            s.r.core.changed();
            for (var product : products) had.put(product.getItem(), 0L);
        }

        void run() {
            var ticks = new int[1];
            h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenIdle(10).thenExecute(() -> {
                for (Item item : had.keySet()) {
                    s.rig.stock(AEItemKey.of(item), random.nextInt(4));
                    int count = random.nextInt(4);
                    if (count > 0) s.user.getInventory().add(new ItemStack(item, count));
                }
                had.replaceAll((item, none) -> total(item));
            }).thenExecuteFor(1500, () -> {
                if (++ticks[0] % 50 == 0) { // Nothing ever gets done here, so the CPUs and the stone come back once in a while.
                    s.service().getCpus().forEach(ICraftingCPU::cancelJob);
                    s.furnace().clearContent();
                    if (s.rig.count(COBBLE) < 32) s.rig.stock(COBBLE, 64 - s.rig.count(COBBLE));
                }
                for (int i = 0; i < 4; i++) {
                    s.user.tickCount++;
                    if (s.user.containerMenu instanceof CraftConfirmMenu window) plan(window);
                    else if (s.user.containerMenu instanceof CraftAmountMenu window) amount(window);
                    else {
                        core(s.menu());
                        if (s.user.containerMenu instanceof CraftConfirmMenu) windows++;
                    }
                    check();
                }
            }).thenExecute(() -> h.assertTrue(windows > 50 && orders > 5, "Hardly anything has happened: " + windows + " windows, " + orders + " orders")).thenSucceed();
        }

        private long total(Item item) {
            long n = carried(item) + inside(s.r.room, item);
            for (var entry : s.rig.me().getAvailableStacks()) if (entry.getKey() instanceof AEItemKey key && key.getItem() == item) n += entry.getLongValue();
            // No farther than this: the next tests have their cores 21 blocks away, and drops of their own.
            for (var drop : s.r.level.getEntitiesOfClass(ItemEntity.class, new AABB(s.r.core.getBlockPos()).inflate(10))) if (drop.getItem().is(item)) n += drop.getItem().getCount();
            for (var w : s.r.room.workshops) for (var m : w.machines) {
                if (m.icon.is(item)) n++;
                if (s.r.storage.getBlockEntity(m.pos) instanceof IUpgradeableObject host) for (var card : host.getUpgrades()) if (card.is(item)) n += card.getCount();
            }
            return n;
        }
        private void check() {
            had.forEach((item, before) -> {
                long now = total(item);
                h.assertTrue(now == before, "Of " + item + " there are " + now + " and not " + before + " after " + String.join(" | ", log));
            });
            var room = s.r.room;
            int components = room.upgrades.subList(0, 3).stream().mapToInt(ItemStack::getCount).sum();
            h.assertTrue(components <= room.componentLimit() && room.used() <= room.capacity(), "Too many: " + components + " components, " + room.used() + " of " + room.capacity() + " bays");
            for (var w : room.workshops) for (var m : w.machines) for (var boost : m.boosts) h.assertTrue(boost.surges >= 0 && boost.surges <= SoulBoost.MAX, "Surges in one place: " + boost.surges);
        }

        private void arrow() {
            note("arrow");
            SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
        }
        private void escape() {
            note("escape");
            s.user.closeContainer();
        }
        private void plan(CraftConfirmMenu window) {
            window.broadcastChanges();
            if (s.user.containerMenu != window) return; // He did not want to see the plan.
            switch (random.nextInt(12)) {
                case 0, 1 -> {
                    note("start");
                    window.startJob();
                    if (s.user.containerMenu != window) orders++;
                    h.assertTrue(!(s.user.containerMenu instanceof CoreMenu) || Order.ASKED.equals(s.told), "It has been started, and he is told " + s.told);
                }
                case 2 -> {
                    note("cancel");
                    window.goBack();
                }
                case 3 -> arrow();
                case 4 -> escape();
                case 5 -> window.cycleSelectedCPU(random.nextBoolean());
                case 6 -> window.replan();
                default -> {}
            }
        }
        private void amount(CraftAmountMenu window) {
            switch (random.nextInt(5)) {
                case 0, 1 -> {
                    note("amount");
                    window.confirm(1 + random.nextInt(3), random.nextBoolean(), random.nextBoolean());
                }
                case 2 -> escape();
                default -> arrow();
            }
        }

        private UUID group() { return random.nextInt(3) == 0 ? other : s.r.shop.id; }
        private List<Machine> inscribers() { return s.r.shop.machines.stream().filter(m -> m.icon.is(INSCRIBER.getItem())).toList(); }
        private void core(CoreMenu menu) {
            var bag = s.user.getInventory();
            switch (random.nextInt(24)) {
                case 0, 1 -> ask(group(), "provider", 0, 1, "");
                case 2 -> ask(group(), "provider", 0, -1, "");
                case 3 -> ask(group(), "bus", 0, random.nextInt(4) == 0 ? -1 : 1, "");
                case 4, 5 -> ask(group(), "upgrade", random.nextInt(3), random.nextInt(4) == 0 ? -1 : 1, "");
                case 6 -> ask(group(), "component", random.nextInt(3), random.nextInt(2), "");
                case 7, 8 -> ask(group(), "card", random.nextInt(2), 0, "");
                case 9 -> ask(group(), "own_card", 0, 0, "");
                case 10, 11 -> ask(s.r.shop.id, "surge", 0, random.nextInt(5), furnace.toString());
                case 12, 13 -> ask(s.r.shop.id, "clone", 0, random.nextInt(2), inscribers().getFirst().id.toString());
                case 14 -> { if (inscribers().size() > 1) ask(s.r.shop.id, "withdraw", 0, 1, inscribers().getLast().id.toString()); }
                case 15 -> s.send(group(), "view", 0, List.of(Tab.PATTERNS, Tab.SUPPLIES, Tab.UPGRADES, Tab.FACES).get(random.nextInt(4)).ordinal(), "");
                case 16, 17, 18 -> {
                    int slot = random.nextInt(menu.slots.size());
                    var type = List.of(ClickType.PICKUP, ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.THROW, ClickType.PICKUP_ALL).get(random.nextInt(7));
                    int button = random.nextInt(type == ClickType.SWAP ? 9 : 2);
                    note(type + " " + slot + " " + button + " " + menu.getSlot(slot).getItem());
                    menu.clicked(slot, button, type, s.user);
                }
                case 19 -> { // As with a terminal, in and out.
                    int slot = random.nextInt(bag.items.size());
                    var stack = bag.getItem(slot);
                    if (stack.isEmpty() || stack.is(Items.STONE)) return;
                    note("store " + stack);
                    bag.removeItem(slot, (int) s.rig.me().insert(AEItemKey.of(stack), stack.getCount(), Actionable.MODULATE, s.r.core.network().source()));
                }
                case 20 -> {
                    var item = List.copyOf(had.keySet()).get(random.nextInt(had.size()));
                    note("fetch " + item);
                    long out = s.rig.take(AEItemKey.of(item), 1 + random.nextInt(3));
                    if (out > 0) bag.placeItemBackInInventory(new ItemStack(item, (int) out));
                }
                case 21 -> {
                    boolean full = random.nextInt(3) == 0;
                    note(full ? "full" : "roomy");
                    for (int i = 0; i < bag.items.size(); i++) {
                        if (bag.getItem(i).is(Items.STONE)) bag.setItem(i, ItemStack.EMPTY);
                        if (full && bag.getItem(i).isEmpty() && random.nextInt(12) != 0) bag.setItem(i, new ItemStack(Items.STONE, 64));
                    }
                    if (menu.getCarried().isEmpty() && random.nextInt(3) == 0) menu.setCarried(new ItemStack(Items.STONE, 1 + random.nextInt(64)));
                }
                case 22 -> {
                    ask(other, "delete", 0, 0, "");
                    if (s.r.room.workshops.stream().anyMatch(w -> w.id.equals(other))) return;
                    ask(CoreMenu.NONE, "create", 0, 0, "B");
                    other = s.r.room.workshops.getLast().id;
                }
                default -> { // Renamed ones are not what the core takes, but they are his.
                    note("rename");
                    for (var stack : bag.items) if (stack.is(AEItems.SPATIAL_2_CELL_COMPONENT.asItem())) {
                        if (random.nextBoolean()) stack.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
                        else stack.remove(DataComponents.CUSTOM_NAME);
                    }
                }
            }
        }
    }

    /** On disk: whenever the index has just been written the power might go. The drive, the index and his bag have to add up to what there was at that moment. */
    private static final class Disk extends Fuzz {
        /** Whether several clicks can reach the server in one tick, as they do when it is slow, and whether vanilla saves now and again as well. */
        private final boolean slow, ordinary;
        private final Map<Item, Long> then = new LinkedHashMap<>();
        private final Machine furnace;
        private final List<ServerPlayer> players;
        private final Path index;
        private byte[] seen = {};
        /** Vanilla does not save what hangs on the mouse along with the rest of his bag, and that is not ours to change. */
        private ItemStack hand = ItemStack.EMPTY;
        /** Vanilla counts down to its next save, which comes right after the test in that tick. If there are more left than before, it has just been. */
        private static final Field COUNTDOWN = ObfuscationReflectionHelper.findField(MinecraftServer.class, "ticksUntilAutosave");
        private int left = Integer.MAX_VALUE;
        private int written, quiet, active, away;

        Disk(GameTestHelper h, long seed, boolean slow, boolean ordinary) {
            super(h, seed);
            this.slow = slow;
            this.ordinary = ordinary;
            furnace = s.rig.upload(s.r.shop, "minecraft:furnace", tile -> {});
            s.r.level.removeBlock(s.r.top, false);
            s.patterns(MEDIUM);
            var server = s.r.level.getServer();
            players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, server.getPlayerList(), "players");
            index = RoomStore.file(server);
            for (var part : s.parts()) then.put(part.stack().getItem(), 0L);
            then.put(SURGE, 0L);
        }

        void run() {
            h.startSequence().thenWaitUntil(s.rig::online).thenExecute(() -> s.rig.stock(COBBLE, 64)).thenWaitUntil(() -> s.ready(MEDIUM)).thenExecute(() -> {
                AssetTests.Rig.connect(s.user); // Then the server can have him in its list.
                players.add(s.user);
                for (Item item : then.keySet()) if (item != MEDIUM.getItem()) s.rig.stock(AEItemKey.of(item), 3000);
                s.r.level.getServer().saveEverything(true, true, true);
                IOUtilities.waitUntilIOWorkerComplete();
                seen = bytes();
                count();
            }).thenExecuteFor(1500, () -> {
                try {
                    check();
                    act();
                    s.user.tickCount++;
                    s.user.containerMenu.broadcastChanges(); // As in every tick.
                    count();
                    if (!ordinary || random.nextInt(100) != 0) return;
                    note("an ordinary save");
                    COUNTDOWN.setInt(s.r.level.getServer(), left = 1);
                } catch (IllegalAccessException impossible) {
                    throw new IllegalStateException(impossible);
                } catch (RuntimeException | AssertionError ex) {
                    players.remove(s.user);
                    throw ex;
                }
            }).thenExecute(() -> {
                players.remove(s.user);
                h.assertTrue(written > 10, "Hardly anything was saved");
            }).thenSucceed();
        }

        /** What there really is, at the end of this tick. */
        private void count() {
            hand = ItemStack.EMPTY;
            then.replaceAll((item, before) -> s.rig.count(AEItemKey.of(item)) + inside(s.r.room, item) + carried(item));
        }
        /** Whatever was written in the last tick. */
        private void check() throws IllegalAccessException {
            IOUtilities.waitUntilIOWorkerComplete();
            int now = COUNTDOWN.getInt(s.r.level.getServer());
            if (now > left) hand = s.user.containerMenu.getCarried().copy(); // Nobody has touched it since.
            left = now;
            byte[] file = bytes();
            if (Arrays.equals(file, seen)) return;
            seen = file;
            written++;
            var level = s.r.level;
            var room = RoomStore.read(read(index).getCompound("data"), level.registryAccess()).byId(s.r.room.id);
            var chunk = level.getChunkSource().chunkMap.read(new ChunkPos(s.rig.drive.getBlockPos())).join().orElseThrow();
            var bag = read(level.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(s.user.getStringUUID() + ".dat")).getList("Inventory", Tag.TAG_COMPOUND);
            then.forEach((item, there) -> {
                String id = BuiltInRegistries.ITEM.getKey(item).toString();
                long inDrive = stored(chunk.getList("block_entities", Tag.TAG_COMPOUND), id), inCore = inside(room, item),
                        inBag = bag.stream().map(CompoundTag.class::cast).filter(tag -> tag.getString("id").equals(id)).mapToLong(tag -> tag.getInt("count")).sum(), all = inDrive + inCore + inBag;
                h.assertTrue(all == there || hand.is(item) && all == there - hand.getCount(), "Of " + id + " there were " + there + ", but on disk are " + inDrive + " in the drive, " + inCore + " in the core and " + inBag
                        + " in his bag, after " + String.join(" | ", log));
            });
        }
        /** All that the cells in there have of it. */
        private static long stored(Tag tag, String id) {
            if (tag instanceof ListTag list) return list.stream().mapToLong(each -> stored(each, id)).sum();
            if (!(tag instanceof CompoundTag all)) return 0;
            if (all.contains("#") && all.getString("id").equals(id)) return all.getLong("#");
            return all.getAllKeys().stream().mapToLong(key -> stored(all.get(key), id)).sum();
        }
        private byte[] bytes() {
            try {
                return Files.exists(index) ? Files.readAllBytes(index) : new byte[0];
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
        private static CompoundTag read(Path file) {
            try {
                return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        /** Some clicks in a row, and then a pause: we save once somebody has been quiet for a second, or after five of them. */
        private void act() {
            if (!(s.user.containerMenu instanceof CoreMenu) && s.user.containerMenu != s.user.inventoryMenu) {
                if (away-- > 0) return;
                note("back");
                SwitchGuisPacket.returnToParentMenu().handleOnServer(s.user);
                return;
            }
            if (quiet > 0) quiet--;
            else {
                for (int clicks = slow ? 1 + random.nextInt(4) : 1; clicks > 0 && s.menu() == s.user.containerMenu; clicks--) {
                    click(s.menu());
                    if (s.user.containerMenu instanceof CoreMenu) continue;
                    away = random.nextInt(60);
                    break;
                }
                if (--active <= 0) {
                    active = 1 + random.nextInt(random.nextInt(4) == 0 ? 80 : 8);
                    quiet = random.nextInt(random.nextInt(4) == 0 ? 60 : 25);
                }
            }
            var bag = s.user.getInventory();
            if (bag.items.stream().filter(stack -> !stack.isEmpty()).count() > 25 && s.user.containerMenu instanceof CoreMenu) for (int i = 0; i < 20; i++) bag.setItem(i, ItemStack.EMPTY); // He has too much of it.
        }
        private void click(CoreMenu menu) {
            var shop = s.r.shop;
            switch (random.nextInt(15)) {
                case 0, 1, 2 -> ask(shop.id, "provider", 0, 1, "");
                case 3 -> ask(shop.id, "provider", 0, -1, "");
                case 4 -> ask(shop.id, "bus", 0, shop.bus.isEmpty() ? 1 : -1, "");
                case 5, 6 -> ask(shop.id, "upgrade", random.nextBoolean() ? 0 : 2, 1, "");
                case 7 -> ask(shop.id, "upgrade", random.nextBoolean() ? 0 : 2, -1, "");
                case 8, 9 -> ask(shop.id, "card", random.nextInt(2), 0, "");
                case 10 -> { if (!CoreMenu.ownCard().isEmpty()) ask(shop.id, "own_card", 0, 0, ""); }
                case 11 -> ask(shop.id, "surge", 0, random.nextInt(5), furnace.id.toString());
                case 12 -> {
                    if (menu.getCarried().isEmpty()) return;
                    note("puts it down");
                    for (int i = 0; i < CoreMenu.PLAYER_SLOTS; i++) if (menu.getSlot(i).getItem().isEmpty()) {
                        menu.clicked(i, 0, ClickType.PICKUP, s.user);
                        return;
                    }
                }
                case 13 -> { // There is none in ME, so this leads to AE2's window.
                    if (menu.getCarried().isEmpty() && s.user.getInventory().countItem(MEDIUM.getItem()) == 0) ask(shop.id, "upgrade", 1, 1, "");
                }
                default -> {
                    int slot = CoreMenu.PLAYER_SLOTS + random.nextInt(menu.slots.size() - CoreMenu.PLAYER_SLOTS);
                    if (!menu.getSlot(slot).isActive()) return;
                    note("takes card " + slot);
                    menu.clicked(slot, 0, ClickType.QUICK_MOVE, s.user);
                }
            }
        }
    }
}
