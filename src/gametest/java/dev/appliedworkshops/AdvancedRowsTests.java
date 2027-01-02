package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;
import static dev.appliedworkshops.Cpu.of;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.core.network.clientbound.PatternAccessTerminalPacket;
import appeng.core.network.serverbound.InventoryActionPacket;
import appeng.helpers.InventoryAction;
import appeng.menu.implementations.PatternAccessTermMenu;
import com.mojang.authlib.GameProfile;
import dev.appliedworkshops.AssetTests.Rig;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.pedroksl.advanced_ae.common.patterns.AdvPatternDetailsEncoder;
import net.pedroksl.advanced_ae.common.patterns.IAdvPatternDetails;

/** Providers of Advanced AE bring rows of their own, below those of AE2's. Whatever happens to the rows, each pattern stays in the one that it was put in. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AdvancedRowsTests {
    static final AEItemKey IRON = AEItemKey.of(Items.RAW_IRON), COAL = AEItemKey.of(Items.COAL), INGOT = AEItemKey.of(Items.IRON_INGOT);
    private static final Component OWN = Component.translatable("block.advanced_ae.small_adv_pattern_provider");

    static ItemStack pattern(GenericStack out, Map<AEKey, Direction> sides, GenericStack... in) { return AdvPatternDetailsEncoder.encodeProcessingPattern(List.of(in), List.of(out), new HashMap<>(sides)); }
    static ItemStack provider(int count) { return new ItemStack(AutoRig.item("advanced_ae:small_adv_pattern_provider"), count); }
    /** So many iron ingots, to tell them apart. */
    private static ItemStack advanced(int number) { return pattern(of(INGOT, number), Map.of(IRON, Direction.UP), of(IRON, number)); }
    private static ItemStack plain(int number) { return Cpu.pattern(of(INGOT, number), of(IRON, number)); }

    /** A shift-click on that in the bag. Returns what he is told. */
    private static Component shift(Rig r, ItemStack stack) {
        r.owner.getInventory().setItem(9, stack);
        return shift(r, 0);
    }
    private static Component shift(Rig r, int slot) {
        var told = new Component[1];
        var stack = r.menu().getSlot(slot).getItem();
        CoreActions.install(r.core, r.shop, stack, message -> told[0] = message);
        return told[0];
    }
    /** What is in each of the rows, one letter for each: a number of its own, or none. */
    private static List<Integer> rows(Workshop w) {
        return IntStream.range(0, w.patterns.size()).filter(i -> i % 9 == 0).map(i -> w.patterns.subList(i, i + 9).stream().filter(stack -> !stack.isEmpty())
                .mapToInt(stack -> (int) PatternDetailsHelper.decodePattern(stack, net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().overworld()).getPrimaryOutput().amount()).sum()).boxed().toList();
    }
    private static void has(Rig r, int plain, int advanced, Integer... rows) {
        r.h.assertTrue(r.shop.providers == plain + advanced && r.shop.advanced == advanced && r.shop.patterns.size() == 9 * (plain + advanced) && rows(r.shop).equals(List.of(rows)),
                "Instead of " + plain + " and " + advanced + " rows with " + List.of(rows) + " there are " + r.shop.providers + ", " + r.shop.advanced + " of them advanced, with " + rows(r.shop));
    }
    private static void is(Rig r, Component told, Component expected) { r.h.assertTrue(expected == null ? told == null : expected.equals(told), "Instead of " + expected + " he is told " + told); }

    @GameTest(template = "empty")
    public static void eachKindStaysTogether(GameTestHelper h) {
        var r = new Rig(h);
        is(r, shift(r, provider(2)), null);
        h.assertTrue(r.owner.getInventory().getItem(9).getCount() == 1, "It took all of them");
        has(r, 0, 1, 0);
        r.shop.patterns.set(0, advanced(1));
        is(r, shift(r, AEBlocks.PATTERN_PROVIDER.stack()), null);
        has(r, 1, 1, 0, 1);
        r.shop.patterns.set(8, plain(2));
        is(r, shift(r, provider(1)), null);
        r.shop.patterns.set(26, advanced(3));
        has(r, 1, 2, 2, 1, 3);
        // The same with the buttons.
        r.owner.getInventory().setItem(0, AEBlocks.PATTERN_PROVIDER.stack());
        r.owner.getInventory().setItem(1, provider(1));
        r.act("provider", 0, 1);
        has(r, 2, 2, 2, 0, 1, 3);
        r.shop.patterns.set(9, plain(4));
        r.act("provider", 1, 1);
        has(r, 2, 3, 2, 4, 1, 3, 0);
        h.assertTrue(r.owner.getInventory().isEmpty(), "He still has one of those that he has put in");
        r.act("provider", 0, -1);
        has(r, 1, 3, 2, 1, 3, 0);
        r.act("provider", 1, -1);
        r.act("provider", 1, -1);
        has(r, 1, 1, 2, 1);
        var bag = r.owner.getInventory();
        h.assertTrue(bag.countItem(AEBlocks.PATTERN_PROVIDER.asItem()) == 1 && bag.countItem(provider(1).getItem()) == 2 && bag.items.stream().filter(stack -> !stack.isEmpty()).count() == 4, "He got back " + bag.items);
        h.assertTrue(bag.items.stream().anyMatch(stack -> ItemStack.matches(stack, plain(4))) && bag.items.stream().anyMatch(stack -> ItemStack.matches(stack, advanced(3))), "Not the patterns of those rows: " + bag.items);
        r.act("provider", 0, -1);
        has(r, 0, 1, 1);
        r.act("provider", 0, -1); // There is none left of that kind.
        has(r, 0, 1, 1);
        r.act("provider", 1, -1);
        has(r, 0, 0);
        h.succeed();
    }

    /** With none of them in there is no button for it. What is in hand says what he means. */
    @GameTest(template = "empty")
    public static void theFirstOneOutOfTheHand(GameTestHelper h) {
        var r = new Rig(h);
        r.menu().setCarried(provider(1));
        r.act("provider", 0, 1);
        has(r, 0, 1, 0);
        h.assertTrue(r.menu().getCarried().isEmpty(), "He has it, too");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void nothingIsHandedOutWithoutRoom(GameTestHelper h) {
        var r = new Rig(h);
        r.shop.add(false);
        r.shop.add(true);
        r.shop.patterns.set(0, plain(1));
        r.shop.patterns.set(9, advanced(2));
        var bag = r.owner.getInventory();
        for (int i = 1; i < 36; i++) bag.setItem(i, new ItemStack(Items.DIRT, 64));
        for (int slot : new int[] {0, 1}) is(r, r.action(r.owner, "provider", slot, -1), message("inventory_full"));
        is(r, r.action(r.owner, "delete", 0, 0), message("inventory_full"));
        has(r, 1, 1, 1, 2);
        h.assertTrue(bag.getItem(0).isEmpty(), "He has got something all the same: " + bag.getItem(0));
        r.act("pattern", 9, 1);
        h.assertTrue(ItemStack.matches(bag.getItem(0), advanced(2)), "Not that pattern: " + bag.getItem(0));
        is(r, r.action(r.owner, "pattern", 0, 1), message("inventory_full"));
        has(r, 1, 1, 1, 0);
        for (int i = 1; i < 5; i++) bag.setItem(i, ItemStack.EMPTY);
        r.act("delete", 0, 0);
        h.assertTrue(r.room.workshops.isEmpty() && bag.countItem(AEBlocks.PATTERN_PROVIDER.asItem()) == 1 && bag.countItem(provider(1).getItem()) == 1 && bag.items.stream().anyMatch(stack -> ItemStack.matches(stack, plain(1))), "He got back " + bag.items);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whichPatternGoesWhere(GameTestHelper h) {
        var r = new Rig(h);
        is(r, shift(r, advanced(1)), message("pattern_provider", OWN));
        r.shop.add(false);
        is(r, shift(r, advanced(1)), message("pattern_provider", OWN));
        r.menu().setCarried(advanced(1));
        is(r, r.action(r.owner, "pattern", 3, 0), message("pattern_provider", OWN));
        r.shop.add(true);
        is(r, r.action(r.owner, "pattern", 3, 0), message("pattern_row"));
        h.assertTrue(ItemStack.matches(r.menu().getCarried(), advanced(1)), "Gone from his hand");
        r.act("pattern", 12, 0);
        h.assertTrue(r.menu().getCarried().isEmpty() && ItemStack.matches(r.shop.patterns.get(12), advanced(1)), "Not in there");
        for (int i = 0; i < 8; i++) is(r, shift(r, advanced(1)), null);
        has(r, 1, 1, 0, 9);
        is(r, shift(r, advanced(1)), message("pattern_full"));
        for (int i = 0; i < 9; i++) is(r, shift(r, plain(1)), null);
        has(r, 1, 1, 9, 9);
        is(r, shift(r, plain(1)), message("no_slot"));
        r.shop.add(true);
        is(r, shift(r, plain(3)), null); // Those rows take any of them.
        has(r, 1, 2, 9, 9, 3);
        // One takes the place of the other, but not the other way round.
        r.menu().setCarried(plain(5));
        r.act("pattern", 12, 0);
        h.assertTrue(ItemStack.matches(r.menu().getCarried(), advanced(1)) && ItemStack.matches(r.shop.patterns.get(12), plain(5)), "Not exchanged");
        is(r, r.action(r.owner, "pattern", 0, 0), message("pattern_row"));
        h.assertTrue(ItemStack.matches(r.menu().getCarried(), advanced(1)) && ItemStack.matches(r.shop.patterns.getFirst(), plain(1)), "Exchanged");
        h.succeed();
    }

    private static Component drag(Rig r, int from, int to) {
        var menu = r.menu();
        r.owner.tickCount++;
        menu.broadcastChanges();
        menu.tell(r.owner, null);
        var told = new Component[1];
        r.owner.connection = new ServerGamePacketListenerImpl(r.level.getServer(), new Connection(PacketFlow.SERVERBOUND), r.owner, CommonListenerCookie.createInitial(r.owner.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet, net.minecraft.network.PacketSendListener listener) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof CoreMenu.Update update && update.error() != null) told[0] = update.error();
            }
        };
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "drag_pattern", r.shop.id, from, to, Long.toString(menu.view.getLong("revision")), null));
        return told[0];
    }

    @GameTest(template = "empty")
    public static void draggedToAnotherPlace(GameTestHelper h) {
        var r = new Rig(h);
        r.shop.add(false);
        r.shop.add(true);
        r.shop.patterns.set(0, plain(1));
        r.shop.patterns.set(9, advanced(2));
        r.page(CoreMenu.Tab.PATTERNS);
        is(r, drag(r, 9, 5), message("pattern_row"));
        h.assertTrue(r.menu().getCarried().isEmpty() && ItemStack.matches(r.shop.patterns.get(9), advanced(2)), "It has left its place, and he holds " + r.menu().getCarried());
        is(r, drag(r, 9, 17), null);
        is(r, drag(r, 0, 9), null);
        has(r, 1, 1, 0, 3);
        is(r, drag(r, 9, 4), null);
        has(r, 1, 1, 1, 2);
        // Onto another one: that is what he holds then.
        is(r, drag(r, 4, 17), null);
        h.assertTrue(ItemStack.matches(r.menu().getCarried(), advanced(2)), "He holds " + r.menu().getCarried());
        has(r, 1, 1, 0, 1);
        // And off with it to another workshop.
        r.ok(CoreActions.execute(r.owner, r.core, "create", UUID.randomUUID(), 0, 0, "Other"));
        var other = r.room.workshops.getLast();
        other.add(false);
        is(r, CoreActions.execute(r.owner, r.core, "pattern", other.id, 0, 0, ""), message("pattern_provider", OWN));
        other.add(true);
        r.ok(CoreActions.execute(r.owner, r.core, "pattern", other.id, 9, 0, ""));
        h.assertTrue(r.menu().getCarried().isEmpty() && ItemStack.matches(other.patterns.get(9), advanced(2)), "Not in the other one");
        r.ok(CoreActions.execute(r.owner, r.core, "move", other.id, 0, 0, ""));
        h.assertTrue(r.room.workshops.getFirst() == other && other.providers == 2 && other.advanced == 1 && ItemStack.matches(other.patterns.get(9), advanced(2)), "Something has changed on the way");
        h.succeed();
    }

    /** The larger one brings 36 patterns, so it would have to be four rows. The flat ones are out as AE2's is. */
    @GameTest(template = "empty")
    public static void otherProvidersSayWhatTheyAre(GameTestHelper h) {
        var r = new Rig(h);
        var renamed = provider(1);
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
        var flat = new ItemStack(AutoRig.item("advanced_ae:small_adv_pattern_provider_part"));
        for (var stack : List.of(renamed, flat)) is(r, shift(r, stack), message("provider_plain"));
        for (String id : List.of("adv_pattern_provider", "adv_pattern_provider_part")) is(r, shift(r, new ItemStack(AutoRig.item("advanced_ae:" + id))), message("provider_large"));
        for (Item item : List.of(AEParts.PATTERN_PROVIDER.asItem(), AutoRig.item("extendedae:ex_pattern_provider"))) is(r, shift(r, new ItemStack(item)), message("provider_needed"));
        has(r, 0, 0);
        // The button as well, if that is all he has.
        r.owner.getInventory().clearContent();
        r.shop.add(true);
        r.owner.getInventory().setItem(5, flat);
        is(r, r.action(r.owner, "provider", 1, 1), message("provider_plain"));
        r.owner.getInventory().setItem(5, AEParts.PATTERN_PROVIDER.stack());
        is(r, r.action(r.owner, "provider", 0, 1), message("provider_needed"));
        has(r, 0, 1, 0);
        h.succeed();
    }

    private static CompoundTag room(CompoundTag saved, Rig r) {
        return saved.getList("Rooms", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(room -> room.getUUID("Id").equals(r.room.id)).findFirst().orElseThrow();
    }
    private static CompoundTag shop(CompoundTag saved, Rig r) { return room(saved, r).getList("Workshops", Tag.TAG_COMPOUND).getCompound(0); }

    @GameTest(template = "empty")
    public static void savedAndReadAgain(GameTestHelper h) {
        var r = new Rig(h);
        var lookup = r.level.registryAccess();
        var store = RoomStore.get(r.level);
        r.shop.resize(2);
        r.shop.patterns.set(9, plain(2));
        var old = store.save(new CompoundTag(), lookup);
        h.assertTrue(!room(old, r).toString().contains("Advanced"), "A room without any of them is not saved as before");
        var then = RoomStore.read(old, lookup).byId(r.room.id).workshops.getFirst();
        h.assertTrue(then.providers == 2 && then.advanced == 0, "From an older version there are " + then.providers + " rows, " + then.advanced + " of them advanced");
        r.shop.add(true);
        r.shop.patterns.set(0, plain(1));
        r.shop.patterns.set(18, advanced(3));
        r.shop.patterns.set(26, plain(4));
        var saved = store.save(new CompoundTag(), lookup);
        h.assertTrue(saved.getInt("Format") == 5, "An older version would take all of them for AE2's: " + saved.getInt("Format"));
        then = RoomStore.read(saved, lookup).byId(r.room.id).workshops.getFirst();
        h.assertTrue(then.providers == 3 && then.advanced == 1 && rows(then).equals(List.of(1, 2, 7)) && ItemStack.matches(then.patterns.get(18), advanced(3)), "Read again: " + rows(then));
        r.shop.patterns.set(18, ItemStack.EMPTY);
        r.shop.patterns.set(26, ItemStack.EMPTY);
        r.shop.drop(true);
        h.assertTrue(room(store.save(new CompoundTag(), lookup), r).equals(room(old, r)) || rows(r.shop).equals(List.of(1, 2)), "Something of them has stayed");
        h.succeed();
    }

    /** As if Advanced AE had been taken out: nobody knows its items any more. */
    private static void rename(Tag tag, String from, String to) {
        if (tag instanceof ListTag list) list.forEach(inner -> rename(inner, from, to));
        if (!(tag instanceof CompoundTag all)) return;
        for (String key : List.copyOf(all.getAllKeys())) {
            if (key.startsWith(from)) all.put(to + key.substring(from.length()), all.get(key));
            if (key.startsWith(from)) all.remove(key);
            else if (all.get(key).getAsString().startsWith(from)) all.putString(key, to + all.getString(key).substring(from.length()));
            else rename(all.get(key), from, to);
        }
    }

    @GameTest(template = "empty")
    public static void withoutTheModTheyWait(GameTestHelper h) {
        var r = new Rig(h);
        var lookup = r.level.registryAccess();
        r.shop.add(false);
        r.shop.add(true);
        r.shop.patterns.set(0, plain(1));
        r.shop.patterns.set(9, advanced(2));
        r.shop.patterns.set(10, plain(3));
        var saved = RoomStore.get(r.level).save(new CompoundTag(), lookup);
        rename(saved, "advanced_ae:", "gone_ae:");
        var before = shop(saved, r).copy();
        h.assertTrue(before.toString().contains("gone_ae:encoded_adv_processing_pattern"), "Nothing is gone: " + before);
        var room = RoomStore.read(saved, lookup).byId(r.room.id);
        h.assertTrue(room != null, "The whole room is gone along with them");
        r.room.workshops.clear();
        r.room.workshops.addAll(room.workshops);
        var w = r.room.workshops.getFirst();
        h.assertTrue(w.providers == 2 && w.advanced == 1 && ItemStack.matches(w.patterns.getFirst(), plain(1)) && ItemStack.matches(w.patterns.get(10), plain(3)), "The others are not as they were: " + w.patterns);
        h.assertTrue(Workshop.lost(w.patterns.get(9)) != null && WorkshopNetwork.decode(r.core, w.patterns.get(9)) == null, "Instead of it there is " + w.patterns.get(9));
        for (int arg : new int[] {0, 1}) is(r, CoreActions.execute(r.owner, r.core, "pattern", w.id, 9, arg, ""), message("pattern_lost"));
        r.menu().setCarried(plain(4));
        is(r, CoreActions.execute(r.owner, r.core, "pattern", w.id, 9, 0, ""), message("pattern_lost"));
        r.menu().setCarried(ItemStack.EMPTY);
        is(r, CoreActions.execute(r.owner, r.core, "provider", w.id, 1, -1, ""), message("pattern_lost"));
        is(r, CoreActions.execute(r.owner, r.core, "delete", w.id, 0, 0, ""), message("pattern_lost"));
        h.assertTrue(r.owner.getInventory().isEmpty(), "He has got something: " + r.owner.getInventory().items);
        // Everything else goes on, and new ones go around it.
        CoreActions.install(r.core, w, plain(5), error -> h.fail("Refused: " + error));
        h.assertTrue(ItemStack.matches(w.patterns.get(1), plain(5)), "Not in the next slot");
        r.ok(CoreActions.execute(r.owner, r.core, "pattern", w.id, 1, 1, ""));
        r.owner.getInventory().clearContent();
        var page = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, w.id, 0, 0);
        h.assertTrue(page.getList("entries", Tag.TAG_COMPOUND).getCompound(9).getCompound("icon").getString("id").equals("ae2:missing_content"), "The page shows " + page.getList("entries", Tag.TAG_COMPOUND).get(9));

        var again = RoomStore.get(r.level).save(new CompoundTag(), lookup);
        h.assertTrue(shop(again, r).getList("Patterns", Tag.TAG_COMPOUND).equals(before.getList("Patterns", Tag.TAG_COMPOUND)) && shop(again, r).getInt("Advanced") == 1, "Not saved as it was: " + shop(again, r));
        rename(again, "gone_ae:", "advanced_ae:");
        var back = RoomStore.read(again, lookup).byId(r.room.id).workshops.getFirst();
        h.assertTrue(ItemStack.matches(back.patterns.get(9), advanced(2)) && rows(back).equals(List.of(1, 5)), "With the mod back in there is " + back.patterns);
        h.succeed();
    }

    /** An Advanced AE that has not got what we ask it for is as good as none, and nobody trips over it. */
    @GameTest(template = "empty")
    public static void withoutWhatWeAskItFor(GameTestHelper h) throws ReflectiveOperationException {
        var other = new ClassLoader(Advanced.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals(IAdvPatternDetails.class.getName())) throw new ClassNotFoundException(name);
                if (!name.startsWith(Advanced.class.getName())) return super.loadClass(name, resolve);
                if (findLoadedClass(name) != null) return findLoadedClass(name);
                try (var file = Advanced.class.getResourceAsStream(name.substring(name.lastIndexOf('.') + 1) + ".class")) {
                    byte[] code = file.readAllBytes();
                    return defineClass(name, code, 0, code.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        };
        var details = PatternDetailsHelper.decodePattern(advanced(1), h.getLevel());
        h.assertTrue(!Advanced.provider().isEmpty() && Advanced.is(details) && Advanced.sides(details).equals(Map.of(IRON, Direction.UP)), "With all of it there: " + Advanced.sides(details));
        var advanced = other.loadClass(Advanced.class.getName());
        h.assertTrue(advanced != Advanced.class, "The same one");
        var found = new ArrayList<Object>();
        for (String name : List.of("provider", "is", "sides")) {
            var method = Arrays.stream(advanced.getDeclaredMethods()).filter(one -> one.getName().equals(name)).findFirst().orElseThrow();
            method.setAccessible(true);
            found.add(method.getParameterCount() == 0 ? method.invoke(null) : method.invoke(null, details));
        }
        h.assertTrue(((ItemStack) found.getFirst()).isEmpty() && found.get(1).equals(false) && found.get(2).equals(Map.of()), "Without the interface: " + found);
        h.succeed();
    }

    /** One row is one channel, from the top down. Each costs the same, whoever made the provider. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void channelsGoByTheRows(GameTestHelper h) {
        var r = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        int mode = r.r.room.channelMode();
        r.w.add(true);
        r.w.add(true);
        AEItemKey gold = AEItemKey.of(Items.GOLD_INGOT), copper = AEItemKey.of(Items.COPPER_INGOT);
        r.w.patterns.set(0, pattern(of(gold, 1), Map.of(), of(IRON, 1)));
        r.w.patterns.set(9, pattern(of(copper, 1), Map.of(), of(IRON, 1)));
        // Without a controller there are eight, and the drive has one of them.
        for (int i = 0; i < 5; i++) {
            var other = new Workshop("Before it " + i);
            other.resize(1);
            r.r.room.workshops.add(i, other);
        }
        r.r.core.changed();
        h.startSequence().thenWaitUntil(() -> {
            r.online(IRON);
            h.assertTrue(r.w.onlineRows == 2 && r.r.core.network().getGridNode(null).getIdlePowerUsage() == 7, "Rows online: " + r.w.onlineRows);
            var service = r.r.core.network().grid().getCraftingService();
            h.assertTrue(service.isCraftable(gold) && service.isCraftable(copper), "Patterns of online rows are not on offer");
        }).thenExecute(() -> {
            r.w.add(false);
            r.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(IRON, 1)));
            r.r.core.changed();
        }).thenIdle(20).thenWaitUntil(() -> {
            var service = r.r.core.network().grid().getCraftingService();
            h.assertTrue(r.w.onlineRows == (mode == 2 ? 2 : 3) && r.r.core.network().getGridNode(null).getIdlePowerUsage() == 8, "Rows online: " + r.w.onlineRows);
            h.assertTrue(service.isCraftable(INGOT) && service.isCraftable(gold) && service.isCraftable(copper) == (mode != 2), "The last row has to go without one, and no other");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 350)
    public static void fromTheTerminal(GameTestHelper h) {
        var r = new Rig(h);
        r.shop.add(false);
        r.shop.add(true);
        r.shop.patterns.set(9, advanced(2));
        r.core.changed();
        var pos = r.core.getBlockPos();
        r.level.setBlockAndUpdate(pos.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        PartHelper.setPart(r.level, pos.east(), null, r.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        var terminal = PartHelper.setPart(r.level, pos.east(), Direction.NORTH, r.owner, AEParts.PATTERN_ACCESS_TERMINAL.get());
        var visitor = new ServerPlayer(r.level.getServer(), r.level, new GameProfile(UUID.randomUUID(), "Visitor"), ClientInformation.createDefault());
        // The rows as they are listed.
        var rows = new ArrayList<PatternAccessTerminalPacket>();
        visitor.connection = new ServerGamePacketListenerImpl(r.level.getServer(), new Connection(PacketFlow.SERVERBOUND), visitor, CommonListenerCookie.createInitial(visitor.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof PatternAccessTerminalPacket row && row.fullUpdate()) rows.add(row);
            }
        };
        visitor.setPos(pos.getX() + 1.5, pos.getY(), pos.getZ() - 1.5);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(terminal.isActive() && r.shop.onlineRows == 2 && terminal.getGridNode().getGrid() == r.core.network().grid(), "Waiting for the terminal")).thenExecute(() -> {
            terminal.onUseWithoutItem(visitor, Vec3.atCenterOf(pos.east()));
            var menu = (PatternAccessTermMenu) visitor.containerMenu;
            menu.broadcastChanges();
            h.assertTrue(rows.size() == 2 && rows.get(0).group().equals(rows.get(1).group()), "Listed: " + rows);
            rows.sort(java.util.Comparator.comparingLong(PatternAccessTerminalPacket::sortBy));
            h.assertTrue(rows.get(0).slots().isEmpty() && ItemStack.matches(rows.get(1).slots().get(0), advanced(2)), "Not in that order: " + rows);
            long upper = rows.get(0).inventoryId(), lower = rows.get(1).inventoryId();
            menu.setCarried(advanced(3));
            click(visitor, upper, 4);
            h.assertTrue(ItemStack.matches(menu.getCarried(), advanced(3)), "It went in a row of AE2's, or is gone");
            click(visitor, lower, 4);
            h.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(r.shop.patterns.get(13), advanced(3)), "It did not go in: " + r.shop.patterns);
            menu.setCarried(plain(1));
            click(visitor, upper, 4);
            menu.setCarried(advanced(5));
            click(visitor, upper, 4);
            h.assertTrue(ItemStack.matches(menu.getCarried(), advanced(5)) && ItemStack.matches(r.shop.patterns.get(4), plain(1)), "One of them has taken the place of the other, or is gone");
            menu.setCarried(ItemStack.EMPTY);
            // Out of the bag it finds its own row.
            visitor.getInventory().setItem(0, advanced(6));
            int slot = menu.slots.stream().filter(one -> one.container == visitor.getInventory() && one.getContainerSlot() == 0).findFirst().orElseThrow().index;
            menu.quickMovePattern(visitor, slot, List.of(upper, lower));
            h.assertTrue(visitor.getInventory().getItem(0).isEmpty() && ItemStack.matches(r.shop.patterns.get(10), advanced(6)), "Not in the next free slot of its own row: " + r.shop.patterns);
            // While he looks at it somebody puts one more in above it. The same line is still the same row.
            r.shop.add(false);
            r.core.changed();
        }).thenWaitUntil(() -> h.assertTrue(r.shop.onlineRows == 3, "Waiting for the third row")).thenExecute(() -> {
            var menu = (PatternAccessTermMenu) visitor.containerMenu;
            long lower = rows.get(1).inventoryId();
            click(visitor, lower, 4);
            h.assertTrue(ItemStack.matches(menu.getCarried(), advanced(3)) && r.shop.patterns.get(22).isEmpty(), "He took " + menu.getCarried() + " out of another row");
            menu.setCarried(ItemStack.EMPTY);
            r.shop.patterns.set(19, Workshop.lost(new CompoundTag()));
            click(visitor, lower, 1);
            h.assertTrue(menu.getCarried().isEmpty(), "He took what nobody can read");
            menu.setCarried(plain(7));
            click(visitor, lower, 1);
            h.assertTrue(ItemStack.matches(menu.getCarried(), plain(7)) && Workshop.lost(r.shop.patterns.get(19)) != null, "It was overwritten");
            menu.setCarried(ItemStack.EMPTY);
            visitor.closeContainer();
        }).thenSucceed();
    }
    private static void click(ServerPlayer player, long id, int slot) { new InventoryActionPacket(InventoryAction.PICKUP_OR_SET_DOWN, slot, id).handleOnServer(player); }

    /** By what it makes and by what goes in, as with any other pattern. */
    @GameTest(template = "empty")
    public static void theSearchKnowsThem(GameTestHelper h) {
        var r = new Rig(h);
        r.shop.add(false);
        r.shop.add(true);
        r.shop.patterns.set(11, pattern(of(INGOT, 1), Map.of(IRON, Direction.UP), of(IRON, 1), of(COAL, 1)));
        var found = CoreSnapshot.scan(r.core, r.owner, 0).getList("entries", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(entry -> entry.contains("slot")).toList();
        h.assertTrue(found.size() == 1 && found.getFirst().getInt("slot") == 11, "Found " + found);
        for (var list : Map.of("makes", List.of(INGOT), "uses", List.of(IRON, COAL)).entrySet()) {
            var keys = found.getFirst().getList(list.getKey(), Tag.TAG_COMPOUND).stream().map(key -> AEKey.fromTagGeneric(r.level.registryAccess(), (CompoundTag) key)).toList();
            h.assertTrue(keys.equals(list.getValue()), list.getKey() + " " + keys);
        }
        var page = r.page(CoreMenu.Tab.PATTERNS).view;
        h.assertTrue(page.getCompound("selected").getInt("rows") == 2 && page.getCompound("selected").getInt("advanced") == 1, "The page knows of " + page.getCompound("selected"));
        h.succeed();
    }

    /** The real click, through the menu: what goes in is gone from the bag, and the page turns to where it went. */
    @GameTest(template = "empty")
    public static void shiftClicksThroughTheMenu(GameTestHelper h) {
        var r = new Rig(h);
        r.page(CoreMenu.Tab.PATTERNS);
        var bag = r.owner.getInventory();
        var all = Stream.of(provider(1), AEBlocks.PATTERN_PROVIDER.stack(), advanced(2), plain(1)).toList();
        for (int i = 0; i < all.size(); i++) bag.setItem(9 + i, all.get(i));
        for (int i = 0; i < all.size(); i++) r.menu().clicked(i, 0, ClickType.QUICK_MOVE, r.owner);
        has(r, 1, 1, 1, 2);
        h.assertTrue(bag.isEmpty(), "Still in the bag: " + bag.items);
        h.succeed();
    }
}
