package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The crafting card and the fuzzy one are part of a bus, so each workshop has its own. They used to be in the core, one for all. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class CardTests {
    private static final Item CRAFTING = AEItems.CRAFTING_CARD.asItem(), FUZZY = AEItems.FUZZY_CARD.asItem(), BUS = AEParts.EXPORT_BUS.asItem();
    private static final AEItemKey SWORD = AEItemKey.of(Items.IRON_SWORD), NUGGET = AEItemKey.of(Items.IRON_NUGGET), STONE = AEItemKey.of(Items.STONE), COBBLE = AEItemKey.of(Items.COBBLESTONE),
            SMOOTH = AEItemKey.of(Items.SMOOTH_STONE), GRAVEL = AEItemKey.of(Items.GRAVEL), DIRT = AEItemKey.of(Items.DIRT);
    static final Consumer<BlockEntity> COAL = tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL_BLOCK, 64));

    private static AEItemKey worn(int by) {
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(by);
        return AEItemKey.of(sword);
    }
    private static ItemStack in(AutoRig rig, Workshop w) { return ((Container) rig.r.storage.getBlockEntity(w.machines.getFirst().main())).getItem(0); }
    private static CompoundTag shown(AutoRig rig, Workshop w) { return CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.SUPPLIES, w.id, 0, 0); }
    private static CompoundTag shown(AutoRig rig, Workshop w, int slot) { return shown(rig, w).getList("entries", Tag.TAG_COMPOUND).getCompound(slot); }
    static Workshop second(AutoRig rig) {
        var other = new Workshop("Next door");
        rig.r.room.workshops.add(other);
        other.bus = AEParts.EXPORT_BUS.stack();
        return other;
    }

    /** What the player has complained about: one card made all workshops fuzzy. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void fuzzyInOneWorkshopOnly(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var plain = second(rig);
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        for (var w : List.of(rig.w, plain)) {
            rig.upload(w, "minecraft:furnace", COAL);
            w.supplies.getFirst().key = SWORD;
        }
        rig.feed(0, -1, SWORD, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 1; i <= 20; i++) rig.stock(worn(i), 1);
            h.onEachTick(() -> h.assertTrue(in(rig, plain).isEmpty(), "Next door it takes worn ones as well"));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) >= 2, "Waiting for two nuggets")).thenExecute(() -> {
            h.assertTrue(shown(rig, rig.w, 0).getInt("kinds") > 1 && !shown(rig, rig.w, 0).contains("missing"), "The page says " + shown(rig, rig.w, 0));
            h.assertTrue(!shown(rig, plain, 0).contains("kinds") && shown(rig, plain, 0).getBoolean("missing"), "Next door it says " + shown(rig, plain, 0));
        }).thenSucceed();
    }

    /** The other one would like to have some stone as well, but nobody makes any for it. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void craftsForOneWorkshopOnly(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack());
        var r = rig.r;
        r.level.setBlockAndUpdate(r.core.getBlockPos().east(2), AEBlocks.CRAFTING_STORAGE_16K.block().defaultBlockState());
        var without = second(rig);
        var producer = second(rig);
        producer.bus = ItemStack.EMPTY;
        producer.resize(1);
        producer.patterns.set(0, pattern(of(STONE, 1), of(COBBLE, 1)));
        for (var w : List.of(producer, rig.w, without)) rig.upload(w, "minecraft:furnace", COAL);
        rig.feed(0, -1, STONE, 0);
        without.supplies.getFirst().key = STONE;
        without.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack()); // That is another matter.
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COBBLE, 10)).thenIdle(100)
                .thenExecute(() -> {
                    h.assertTrue(rig.count(COBBLE) == 10, "Without a card it makes some");
                    rig.w.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
                    h.onEachTick(() -> h.assertTrue(in(rig, without).isEmpty(), "The other one gets some"));
                }).thenWaitUntil(() -> h.assertTrue(rig.count(SMOOTH) >= 3, "Waiting for smooth stone: " + rig.count(SMOOTH) + ", cobblestone left " + rig.count(COBBLE)))
                .thenExecute(() -> h.assertTrue(shown(rig, rig.w).getBoolean("crafts") && !shown(rig, without).getBoolean("crafts"), "The pages do not say so")).thenSucceed();
    }

    /** All or nothing, and nothing is left behind. */
    @GameTest(template = "empty")
    public static void theyLeaveWithTheBus(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        for (String op : List.of("bus", "delete")) {
            var w = new Workshop("");
            r.room.workshops.add(w);
            w.bus = AEParts.EXPORT_BUS.stack();
            for (int i = 0; i < 2; i++) w.cards.set(i, new ItemStack(Workshop.CARDS.get(i)));
            for (int i = 0; i < inv.items.size(); i++) inv.setItem(i, i < 2 ? ItemStack.EMPTY : new ItemStack(Items.STONE, 64));
            r.denied(CoreActions.execute(r.owner, r.core, op, w.id, 0, -1, ""));
            h.assertTrue(w.bus.is(BUS) && w.crafts() && w.fuzzy() && inv.getItem(0).isEmpty() && inv.getItem(1).isEmpty() && r.room.workshops.contains(w), op + ": some of it came out although there was no room for all");
            inv.setItem(2, ItemStack.EMPTY);
            r.ok(CoreActions.execute(r.owner, r.core, op, w.id, 0, -1, ""));
            h.assertTrue(inv.countItem(BUS) == 1 && inv.countItem(CRAFTING) == 1 && inv.countItem(FUZZY) == 1, op + ": something is missing");
            h.assertTrue(w.isBlank() && !w.crafts() && !w.fuzzy() || !r.room.workshops.contains(w), op + ": something is still in there");
        }
        h.succeed();
    }

    /** From wherever he is, and to where he can see it. Without a bus there is no place for it. */
    @GameTest(template = "empty")
    public static void shiftPutsThemIn(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        for (var from : List.of(CoreMenu.Tab.PATTERNS, CoreMenu.Tab.FACES, CoreMenu.Tab.SUPPLIES, CoreMenu.Tab.UPGRADES)) for (int kind = 0; kind < 2; kind++) {
            Item card = Workshop.CARDS.get(kind).asItem();
            r.shop.bus = ItemStack.EMPTY;
            r.shop.cards.set(kind, ItemStack.EMPTY);
            r.page(from);
            inv.clearContent();
            inv.setItem(9, new ItemStack(card, 3));
            r.clickCard(0, ClickType.QUICK_MOVE, card);
            h.assertTrue(inv.getItem(9).getCount() == 3 && r.shop.cards.get(kind).isEmpty(), "There is no bus for " + card);
            h.assertTrue(r.menu().view.getString("tab").equals("SUPPLIES"), "He does not see what is missing");
            r.shop.bus = AEParts.EXPORT_BUS.stack();
            r.page(from);
            r.clickCard(0, ClickType.QUICK_MOVE, card);
            h.assertTrue(inv.getItem(9).getCount() == 2 && r.shop.cards.get(kind).is(card) && r.menu().view.getString("tab").equals("SUPPLIES"), card + " did not go in from " + from);
            r.clickCard(0, ClickType.QUICK_MOVE, card);
            h.assertTrue(inv.getItem(9).getCount() == 2 && r.shop.cards.get(kind).getCount() == 1, "Another " + card + " went in");
            h.assertTrue(r.room.upgrades.stream().allMatch(ItemStack::isEmpty), "The core has got one");
        }
        h.succeed();
    }

    /** The slots are there on every page, but nobody can see them. */
    @GameTest(template = "empty")
    public static void outOfReachFromAnywhereElse(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.busPage();
        var slot = menu.getSlot(CoreMenu.PLAYER_SLOTS + Workshop.FUZZY);
        r.shop.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        h.assertTrue(slot.isActive() && slot.getItem().is(FUZZY) && slot.mayPickup(r.owner), "Not there on its own page");
        for (var tab : List.of(CoreMenu.Tab.PATTERNS, CoreMenu.Tab.FACES, CoreMenu.Tab.UPGRADES)) {
            r.page(tab);
            r.clickCard(slot.index, ClickType.PICKUP, FUZZY);
            r.clickCard(slot.index, ClickType.QUICK_MOVE, FUZZY);
            menu.setCarried(AEItems.FUZZY_CARD.stack());
            r.clickCard(9, ClickType.PICKUP_ALL, FUZZY);
            h.assertTrue(!slot.isActive() && r.shop.fuzzy() && menu.getCarried().getCount() == 1, "Taken from the page " + tab);
            menu.setCarried(ItemStack.EMPTY);
            r.shop.cards.set(Workshop.FUZZY, ItemStack.EMPTY);
            menu.setCarried(AEItems.FUZZY_CARD.stack());
            r.clickCard(slot.index, ClickType.PICKUP, FUZZY);
            h.assertTrue(!r.shop.fuzzy() && menu.getCarried().is(FUZZY), "Put in from the page " + tab);
            menu.setCarried(ItemStack.EMPTY);
            r.shop.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        }
        // Each workshop shows its own, and there are none without a bus.
        r.busPage();
        var other = new Workshop("");
        r.room.workshops.add(other);
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "view", other.id, 0, CoreMenu.Tab.SUPPLIES.ordinal(), "", null));
        menu.setCarried(AEItems.FUZZY_CARD.stack());
        r.clickCard(slot.index, ClickType.PICKUP, FUZZY);
        h.assertTrue(!slot.isActive() && !slot.hasItem() && !other.fuzzy() && menu.getCarried().is(FUZZY), "A card without a bus");
        other.bus = AEParts.EXPORT_BUS.stack();
        r.clickCard(slot.index, ClickType.PICKUP, FUZZY);
        h.assertTrue(slot.isActive() && other.fuzzy() && menu.getCarried().isEmpty(), "It does not go in");
        h.succeed();
    }

    /** With the card in, everything is made to order unless he says otherwise. */
    @GameTest(template = "empty")
    public static void madeToOrderUnlessTold(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.busPage();
        r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, 0, 0, "", STONE));
        r.denied(r.action(r.owner, "supply", 0, 2)); // Without a card there is no such button.
        r.shop.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        h.assertTrue(r.shop.supplies.getFirst().craft, "Another click for each of them");
        r.act("supply", 0, 2);
        r.ok(CoreActions.execute(r.owner, r.core, "supply", r.shop.id, 0, 0, "", COBBLE));
        h.assertTrue(!r.shop.supplies.getFirst().craft, "He has said no to this slot");
        r.act("supply", 0, 4);
        h.assertTrue(r.shop.supplies.getFirst().craft, "Still off after it was cleared");
        r.shop.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        r.denied(r.action(r.owner, "supply", 0, 6)); // It goes for all of them.
        h.succeed();
    }

    private static CompoundTag saved(AssetTests.Rig r) {
        return RoomStore.get(r.level).save(new CompoundTag(), r.level.registryAccess()).getList("Rooms", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .filter(tag -> tag.getUUID("Id").equals(r.room.id)).findFirst().orElseThrow().copy();
    }
    private static RoomStore read(AssetTests.Rig r, CompoundTag room) {
        var all = new CompoundTag();
        all.putInt("Format", 3);
        var rooms = new ListTag();
        rooms.add(room);
        all.put("Rooms", rooms);
        return RoomStore.read(all, r.level.registryAccess());
    }
    /** As beta 6 has written it: the cards in the core, and a mark on each supply that makes use of them. */
    private static CompoundTag older(AssetTests.Rig r, List<ItemStack> cards, int[]... marks) {
        var room = saved(r);
        var slots = room.getList("Upgrades", Tag.TAG_COMPOUND);
        while (slots.size() > 4) slots.removeLast();
        for (var card : cards) {
            var entry = new CompoundTag();
            if (!card.isEmpty()) {
                entry.put("Kind", card.save(r.level.registryAccess()));
                entry.putInt("Installed", 1);
            }
            slots.add(entry);
        }
        var groups = room.getList("Workshops", Tag.TAG_COMPOUND);
        for (int i = 0; i < groups.size(); i++) {
            groups.getCompound(i).remove("Cards");
            var supplies = groups.getCompound(i).getList("Supplies", Tag.TAG_COMPOUND);
            for (int slot = 0; slot < supplies.size(); slot++) {
                supplies.getCompound(slot).putBoolean("Craft", (marks[i][slot] & 1) != 0);
                if ((marks[i][slot] & 2) != 0) supplies.getCompound(slot).putBoolean("Fuzzy", true);
            }
        }
        return room;
    }

    /** A core from before this keeps working as it did: its cards end up in the first bus that has made use of them. */
    @GameTest(template = "empty")
    public static void olderCoresHandThemDown(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        for (int i = 0; i < 3; i++) r.room.workshops.add(new Workshop("" + i));
        var all = r.room.workshops;
        for (int i = 1; i < 4; i++) {
            all.get(i).bus = AEParts.EXPORT_BUS.stack();
            all.get(i).supplies.get(0).key = STONE;
            all.get(i).supplies.get(1).key = COBBLE;
        }
        all.get(0).supplies.get(0).key = STONE; // The bus was taken out again.
        int[] none = new int[9];
        var named = AEItems.CRAFTING_CARD.stack();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
        var room = read(r, older(r, List.of(named, AEItems.FUZZY_CARD.stack()), new int[] {3, 0, 0, 0, 0, 0, 0, 0, 0}, none, new int[] {1, 0, 0, 0, 0, 0, 0, 0, 0}, new int[] {1, 3, 3, 0, 0, 0, 0, 0, 0}))
                .byId(r.room.id);
        var now = room.workshops;
        h.assertTrue(room.upgrades.stream().allMatch(ItemStack::isEmpty), "Still in the core: " + room.upgrades);
        h.assertTrue(ItemStack.matches(now.get(2).cards.get(Workshop.CRAFTING), named) && now.stream().filter(Workshop::crafts).count() == 1, "The crafting card is not in the first bus that has used it");
        h.assertTrue(now.get(3).fuzzy() && now.stream().filter(Workshop::fuzzy).count() == 1, "The fuzzy card is not in the only bus that has used it");
        h.assertTrue(now.get(2).supplies.get(0).craft && !now.get(2).supplies.get(1).craft && now.get(2).supplies.get(2).craft, "What he had picked is not picked any more, or an empty slot is off");
        h.assertTrue(now.get(3).supplies.get(0).craft && now.get(3).supplies.get(1).craft, "The next one has forgotten what he had picked");
        h.assertTrue(now.get(1).supplies.stream().allMatch(rule -> rule.craft), "He never could say no to those");
        // Once saved it stays like that.
        var again = saved(r);
        h.assertTrue(again.getList("Upgrades", Tag.TAG_COMPOUND).size() == 5, "Older versions could not read a room without any cards");
        h.succeed();
    }

    /** Nobody has used them, so they come back through the network. Until that has room for them they stay where they are. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void unusedOnesComeBack(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        rig.feed(0, -1, STONE, 0);
        var room = read(r, older(r, List.of(AEItems.CRAFTING_CARD.stack(), AEItems.FUZZY_CARD.stack()), new int[9])).byId(r.room.id);
        h.assertTrue(room.upgrades.get(4).is(CRAFTING) && room.upgrades.get(5).is(FUZZY) && !room.workshops.getFirst().crafts() && !room.workshops.getFirst().fuzzy(), "Where are they?");
        for (int i = 4; i < 6; i++) r.room.upgrades.set(i, room.upgrades.get(i));
        h.assertTrue(saved(r).getList("Upgrades", Tag.TAG_COMPOUND).size() == 6, "Not saved until then");
        h.assertTrue(read(r, saved(r)).byId(r.room.id).upgrades.get(5).is(FUZZY), "Once saved, the next start gives it to somebody after all");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.core.network().grid() != null && rig.drive.getMainNode().isActive(), "Waiting for the network")).thenIdle(50).thenExecute(() -> {
            h.assertTrue(r.room.upgrades.get(4).is(CRAFTING) && r.room.upgrades.get(5).is(FUZZY), "Gone, and there is no cell");
            rig.drive.getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        }).thenWaitUntil(() -> h.assertTrue(r.room.upgrades.stream().allMatch(ItemStack::isEmpty), "Still in there")).thenExecute(() -> {
            h.assertTrue(rig.count(AEItemKey.of(CRAFTING)) == 1 && rig.count(AEItemKey.of(FUZZY)) == 1, "Not one of each: " + rig.me().getAvailableStacks());
            h.assertTrue(saved(r).getList("Upgrades", Tag.TAG_COMPOUND).size() == 5, "Older versions would refuse this");
        }).thenSucceed();
    }

    /** Older versions know nothing of them, and would lose them. So they must not touch such a room. */
    @GameTest(template = "empty")
    public static void savedWithTheirBus(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.busPage();
        for (int kind = 0; kind < 2; kind++) {
            for (int i = 0; i < 2; i++) r.shop.cards.set(i, i == kind ? new ItemStack(Workshop.CARDS.get(i)) : ItemStack.EMPTY);
            r.shop.supplies.get(3).key = STONE;
            r.shop.supplies.get(3).craft = false;
            var tag = saved(r);
            h.assertTrue(tag.getList("Upgrades", Tag.TAG_COMPOUND).size() == 7, "An older version would read this, and lose the card");
            var back = read(r, tag).byId(r.room.id).workshops.getFirst();
            int one = kind;
            h.assertTrue(IntStream.range(0, 2).allMatch(i -> ItemStack.matches(back.cards.get(i), r.shop.cards.get(i)) && back.cards.get(i).isEmpty() == (i != one)), "Came back as " + back.cards);
            h.assertTrue(!back.supplies.get(3).craft && back.supplies.get(2).craft, "The marks are gone");
        }
        // And neither do we touch one that has more than we know of.
        var newer = saved(r);
        newer.getList("Upgrades", Tag.TAG_COMPOUND).add(new CompoundTag());
        var store = read(r, newer);
        h.assertTrue(store.byId(r.room.id) == null && store.save(new CompoundTag(), r.level.registryAccess()).getList("Rooms", Tag.TAG_COMPOUND).getCompound(0).equals(newer), "It is not left as it was");
        h.succeed();
    }

    /** The same thing for two sides. The card must not make one of them forget about it, only because it already waits for the other. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void listedTwiceForTwoSides(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.w.setFace(5, 0, 1);
        rig.upload("ae2:inscriber", tile -> ((InscriberBlockEntity) tile).getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES));
        var press = AEItemKey.of(AEItems.NAME_PRESS);
        var named = AEItems.NAME_PRESS.stack();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
        rig.feed(0, 4, press, 1);
        rig.feed(1, 5, press, 1);
        var slots = ((InscriberBlockEntity) rig.tile(0)).getInternalInventory();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(AEItemKey.of(named), 1))
                .thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(named)) == 0, "Waiting for the first one to go in")).thenIdle(30).thenExecute(() -> rig.stock(press, 1))
                .thenWaitUntil(() -> h.assertTrue(rig.count(press) == 0, "Nobody brings the other one: " + slots.getStackInSlot(0) + ", " + slots.getStackInSlot(1)))
                .thenExecute(() -> h.assertTrue(slots.getStackInSlot(0).getCount() == 1 && slots.getStackInSlot(1).getCount() == 1, "Not one on each side: " + slots.getStackInSlot(0) + ", " + slots.getStackInSlot(1))).thenSucceed();
    }

    /** A furnace takes no swords from the front, but it does from above. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void refusedOnOneSideOnly(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.w.cards.set(Workshop.FUZZY, AEItems.FUZZY_CARD.stack());
        rig.upload("minecraft:furnace", COAL);
        rig.feed(0, 0, SWORD, 0);
        rig.feed(1, 4, SWORD, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SWORD, 4);
            rig.stock(worn(1), 1);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(NUGGET) >= 5, rig.count(NUGGET) + " of 5 nuggets")).thenSucceed();
    }
}
