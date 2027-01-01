package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ClientSmoke.Act;
import dev.appliedworkshops.CoreMenu.Tab;
import guideme.internal.screen.GuideScreen;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import org.lwjgl.glfw.GLFW;

/** What takes real clicks, typing and dragging: ghost slots with their amounts, machines straight from the inventory, and recovery. */
@EventBusSubscriber(modid = AppliedWorkshops.ID, value = Dist.CLIENT)
public final class ClientSmokeSettings {
    /** Menu slots of what the clicks need. Coal lies in slot 1 already. */
    static final int COAL = 1, WHEAT = 6, WATER = 7, GOLD = 8, PATTERN = 9, BED = 10, FUZZY = 11, FURNACES = 12, SWORD = 13;
    private static final int SUPPLIES = CoreScreen.TOP + 9, MACHINES = CoreScreen.MY + 9, SCHEDULE = CoreMenu.BUS_Y + 8;
    /** Below the folder buttons, where nothing reacts. */
    private static final int ASIDE_X = 40;
    private static final int ROOM_X = 200, ROOM_Y = CoreScreen.TOP + 12;
    /** What deletes such a room. */
    private static final int CROSS_X = CoreScreen.RX + 155;
    private static volatile Workshop stopped;

    private final Minecraft mc = Minecraft.getInstance();
    private final CoreScreen screen;
    private final CoreMenu menu;
    private final List<Act> acts = new ArrayList<>();
    private String language = "";
    private ClientSmokeJei.Found grabbed;
    private long since;

    private int asideY() { return 230 + screen.down(); }
    private int limits() { return CoreScreen.PY + 35 + 9 + screen.below(); }

    private ClientSmokeSettings(CoreScreen screen) {
        this.screen = screen;
        menu = screen.getMenu();
    }

    /** The empty workshop a new core comes with. */
    static List<Act> lesson(CoreScreen screen) {
        var it = new ClientSmokeSettings(screen);
        it.both(() -> it.shot("LEARN", ASIDE_X, it::asideY));
        it.guide("index.md"); // How to begin.
        return it.acts;
    }

    static List<Act> supplies(CoreScreen screen) {
        var it = new ClientSmokeSettings(screen);
        it.act("supplies", () -> it.menu.view.getBoolean("bus"), () -> {});
        it.take(COAL, Items.COAL);
        it.act("coal in hand", () -> it.holds(Items.COAL), () -> it.click(0, SUPPLIES, 0));
        it.act("coal named", () -> AEItemKey.of(Items.COAL).equals(it.key("entries", 0)) && it.holds(Items.COAL), () -> it.press(CoreScreen.RX + 90, 98));
        it.answer("0", "16");
        // The crafting card has gone into the bus, and goes for all of its supplies until the player picks some out.
        it.act("sixteen", () -> it.entry("entries", 0).getLong("amount") == 16 && it.entry("entries", 0).getBoolean("craft"), () -> it.press(CoreScreen.RX + 150, 98));
        it.act("not this one", () -> !it.entry("entries", 0).getBoolean("craft") && it.entry("entries", 1).getBoolean("craft"), () -> it.press(CoreScreen.RX + 150, 98));
        it.act("this one as well", () -> it.entry("entries", 0).getBoolean("craft"), () -> {});
        it.put(COAL);
        it.take(WATER, Items.WATER_BUCKET);
        it.act("bucket in hand", () -> it.holds(Items.WATER_BUCKET), () -> it.click(1, SUPPLIES, 1));
        it.act("water named", () -> AEFluidKey.of(Fluids.WATER).equals(it.key("entries", 1)), () -> it.press(CoreScreen.RX + 90, 98));
        it.answer("0", "2.5");
        it.act("two and a half buckets", () -> it.entry("entries", 1).getLong("amount") == 2500, () -> {});
        it.put(WATER);
        // Which one comes next, as on AE2's own bus. The right button goes back.
        it.act("in order", () -> it.menu.getCarried().isEmpty() && it.menu.view.getInt("schedule") == 0, () -> it.click(3, SCHEDULE, 0));
        it.act("in turns", () -> it.menu.view.getInt("schedule") == 1, () -> {});
        it.both(() -> it.shot("SUPPLIES_TURNS", CoreScreen.RX + 65, SCHEDULE));
        it.act("on", () -> true, () -> it.click(3, SCHEDULE, 0));
        it.act("at random", () -> it.menu.view.getInt("schedule") == 2, () -> {});
        it.both(() -> it.shot("SUPPLIES_RANDOM", CoreScreen.RX + 65, SCHEDULE));
        it.act("back", () -> true, () -> it.click(3, SCHEDULE, 1));
        it.act("in turns again", () -> it.menu.view.getInt("schedule") == 1, () -> it.click(3, SCHEDULE, 1));
        it.act("one after the other", () -> it.menu.view.getInt("schedule") == 0, () -> {});
        it.both(() -> it.shot("SUPPLIES_ORDER", CoreScreen.RX + 65, SCHEDULE));
        // The furnace in there burns coal, but has no use for water.
        it.act("water refused", () -> it.entry("entries", 1).getBoolean("refused") && !it.entry("entries", 0).contains("refused"), () -> {});
        // A card is taken out and put back like anything else in a slot.
        int crafting = CoreMenu.PLAYER_SLOTS + Workshop.CRAFTING, any = CoreMenu.PLAYER_SLOTS + Workshop.FUZZY;
        it.act("take the card", () -> it.menu.getCarried().isEmpty(), () -> {
            it.press(it.slotX(crafting), it.slotY(crafting));
            it.since = System.nanoTime();
        });
        it.act("no crafting", () -> it.holds(AEItems.CRAFTING_CARD.asItem()) && !it.menu.getSlot(crafting).hasItem() && !it.menu.view.getBoolean("crafts"), () -> {});
        // Any sooner and it would be a double click, which gathers more of them instead.
        it.act("put it back", () -> System.nanoTime() - it.since > 500_000_000L, () -> it.press(it.slotX(crafting), it.slotY(crafting)));
        it.act("crafting again", () -> it.menu.getCarried().isEmpty() && it.menu.getSlot(crafting).hasItem() && it.menu.view.getBoolean("crafts"), () -> {});
        // One slot for all swords, however worn. That takes a card in the bus.
        it.take(SWORD, Items.IRON_SWORD);
        it.act("sword in hand", () -> it.holds(Items.IRON_SWORD), () -> it.click(2, SUPPLIES, 0));
        it.act("sword named", () -> it.key("entries", 2) != null, () -> {});
        it.put(SWORD);
        it.both(() -> it.shot("SUPPLIES_NO_CARD", it.slotX(any), () -> it.slotY(any)));
        it.act("not without a card", () -> !it.entry("entries", 2).contains("kinds"), () -> {});
        it.shift(FUZZY);
        it.act("card in the bus", () -> it.menu.getSlot(any).hasItem() && it.menu.getSlot(FUZZY).getItem().isEmpty(), () -> it.server(core -> {
            for (int worn = 10; worn < 60; worn += 10) core.network().grid().getStorageService().getInventory().insert(AEItemKey.of(worn(worn)), 1, Actionable.MODULATE, core.network().source());
        }));
        it.act("four kinds, and one in the furnace", () -> it.entry("entries", 2).getInt("kinds") == 4, () -> {});
        it.both(() -> {
            it.shot("SUPPLIES", CoreScreen.RX + 18 + 9, SUPPLIES);
            it.shot("SUPPLIES_REFUSED", CoreScreen.RX + 90, CoreMenu.BUS_Y + 8);
            it.shot("SUPPLIES_FUZZY", CoreScreen.RX + 2 * 18 + 9, SUPPLIES);
            it.shot("SUPPLIES_CRAFT", CoreScreen.RX + 150, 98);
            it.act("keep", () -> true, () -> it.press(CoreScreen.RX + 90, 98));
            it.shot("ASK_KEEP", ASIDE_X, it::asideY);
            it.escape();
        });
        return it.acts;
    }

    static List<Act> limits(CoreScreen screen, UUID workshop) {
        var it = new ClientSmokeSettings(screen);
        it.act("page", () -> it.menu.view.contains("limits"), () -> it.server(core -> core.network().grid().getStorageService().getInventory()
                .insert(AEItemKey.of(Items.WHEAT), 1024, Actionable.MODULATE, core.network().source())));
        // An item asks at once, and starts from a thousand. Here there is more than that already.
        it.take(WHEAT, Items.WHEAT);
        it.act("wheat in hand", () -> it.holds(Items.WHEAT), () -> it.click(0, it.limits(), 0));
        it.answer("10000", "1000");
        it.act("a thousand wheat", () -> it.is(0, AEItemKey.of(Items.WHEAT), 1000) && it.entry("limits", 0).getLong("have") == 1024, () -> {});
        it.put(WHEAT);
        // An empty hand changes the number; Escape does not. Sums work as in AE2.
        it.act("empty hand", () -> true, () -> it.click(0, it.limits(), 0));
        it.answer("1000", "8*64");
        it.act("changed", () -> it.is(0, AEItemKey.of(Items.WHEAT), 512), () -> it.click(0, it.limits(), 0));
        it.act("asking", it::asking, () -> it.type("5"));
        it.escape();
        // Fluids count in buckets, and nothing finer than a millibucket exists.
        it.take(WATER, Items.WATER_BUCKET);
        it.act("bucket in hand", () -> it.holds(Items.WATER_BUCKET), () -> it.click(1, it.limits(), 1));
        it.act("asking", it::asking, () -> {
            it.type("1.0005");
            screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
            if (!it.asking()) throw new IllegalStateException("Accepted half a millibucket");
            it.box().setHighlightPos(0);
        });
        it.answer("1.0005", "2.5");
        it.act("two and a half buckets", () -> it.is(1, AEFluidKey.of(Fluids.WATER), 2500) && it.is(0, AEItemKey.of(Items.WHEAT), 512)
                && it.holds(Items.WATER_BUCKET), () -> {});
        it.put(WATER);
        // Shift-click takes the next free slot, and leaves the item alone.
        it.shift(GOLD);
        it.answer("1000", "");
        it.act("gold", () -> it.is(2, AEItemKey.of(Items.GOLD_INGOT), 1000) && it.count(GOLD) == 5, () -> {});
        if (ModList.get().isLoaded("jei")) {
            it.drag(3, "ae2:f", Fluids.LAVA.getFluidType().getDescription());
            if (ModList.get().isLoaded("appmek")) it.drag(4, "appmek:chemical", Component.translatable("chemical.mekanism.oxygen"));
        }
        // Zero clears.
        it.act("clear", () -> true, () -> it.click(2, it.limits(), 0));
        it.answer("1000", "0");
        it.act("cleared", () -> it.entry("limits", 2).isEmpty(), () -> {});
        // A pattern has nowhere to go yet, and must not end up as a product either.
        it.act("pattern", () -> true, () -> ClientSmoke.pickup(it.mc, it.menu, PATTERN));
        it.act("pattern in hand", () -> !it.menu.getCarried().isEmpty(), () -> it.click(6, it.limits(), 0));
        it.act("refused", () -> AppliedWorkshops.message("no_slot").equals(it.menu.error), () -> it.menu.errorUntil = Integer.MAX_VALUE);
        it.both(() -> it.shot("AUTO_PATTERN", CoreScreen.RX + 100, 100));
        it.act("quiet again", () -> it.entry("limits", 6).isEmpty(), it::calm);
        it.put(PATTERN);
        it.act("stop", () -> true, () -> {
            it.server(core -> stopped = core.room().workshops.stream().filter(w -> w.id.equals(workshop)).findFirst().orElseThrow());
            it.menu.send("machines", workshop, 0, 0, "");
        });
        it.act("stopped", () -> it.menu.view.getList("machines", Tag.TAG_COMPOUND).getCompound(0).getBoolean("enough"), () -> {});
        it.both(() -> {
            it.shot("AUTO", CoreScreen.RX + 9, it::limits);
            it.shot("AUTO_EMPTY_SLOT", CoreScreen.RX + 6 * 18 + 9, it::limits);
            it.shot("AUTO_FOLDER", ASIDE_X, CoreScreen.LY + 28);
            it.act("pick", () -> true, () -> it.click(0, MACHINES, 0));
            it.shot("AUTO_MACHINE", CoreScreen.RX + 9, MACHINES);
            it.act("let go", () -> true, () -> it.click(0, MACHINES, 0));
            it.act("ask", () -> true, () -> it.click(1, it.limits(), 0));
            it.shot("ASK_FLUID", ASIDE_X, it::asideY);
            it.act("asking", it::asking, () -> it.type("1.0005"));
            it.shot("ASK_WRONG", ASIDE_X, it::asideY);
            it.escape();
            it.take(WATER, Items.WATER_BUCKET);
            it.shot("AUTO_BUCKET", CoreScreen.RX + 6 * 18 + 9, it::limits);
            it.put(WATER);
            it.act("ME full", () -> true, () -> it.server(core -> stopped.remainders.addAll(List.of(
                    new GenericStack(AEItemKey.of(Items.CARROT), 64), new GenericStack(AEFluidKey.of(Fluids.LAVA), 2500)))));
            it.act("stuck", () -> it.menu.view.getCompound("selected").contains("stuck"), () -> {});
            it.shot("AUTO_STUCK", CoreScreen.RX + 60, () -> CoreScreen.PY + 5 + screen.below());
            it.shot("AUTO_STUCK_FOLDER", ASIDE_X, CoreScreen.LY + 28);
            it.act("room again", () -> true, () -> it.server(core -> stopped.remainders.clear()));
            it.act("unstuck", () -> !it.menu.view.getCompound("selected").contains("stuck"), () -> {});
        });
        it.act("first", () -> true, () -> {
            stopped = null;
            it.menu.open(Tab.PATTERNS, it.menu.view.getList("workshops", Tag.TAG_COMPOUND).getCompound(0).getUUID("id"), 0);
        });
        it.act("providers", () -> it.menu.view.getCompound("selected").getInt("rows") > 0, () -> it.click(0, MACHINES, 0));
        it.both(() -> it.shot("ORDERS", CoreScreen.RX + 150, () -> CoreScreen.PROVIDERS + 7 + screen.below()));
        return it.acts;
    }

    /** The inscriber that a Shift-click has brought into the bag, together with its cards: in and out again in every way there is, next to a full row. */
    static List<Act> bag(CoreScreen screen, int slot) {
        var it = new ClientSmokeSettings(screen);
        BooleanSupplier inside = () -> it.chosen() == ClientSmoke.MACHINES && find(it.menu, AEBlocks.INSCRIBER.asItem()) < 0 && it.entry("machines", it.machines() - 1).getUUID("id").equals(screen.picked);
        int cards = find(it.menu, AEItems.SPEED_CARD.asItem());
        it.act("with its cards", () -> cards >= 0 && it.count(cards) == 3, () -> {});
        it.both(() -> it.shot("PICKED_UP", CoreScreen.RX + 9, MACHINES));
        it.shift(slot);
        it.act("inside", inside, () -> {});
        it.both(() -> it.shot("TAKE_OUT", CoreScreen.TAKE + 8, CoreScreen.BAR + 7));
        it.hold(() -> true, () -> it.press(CoreScreen.TAKE + 8, CoreScreen.BAR + 7));
        it.act("in the bag", () -> it.chosen() == ClientSmoke.MACHINES - 1 && it.menu.getSlot(slot).getItem().is(AEBlocks.INSCRIBER.asItem()) && !it.menu.view.contains("above"), () -> {});
        it.shift(slot);
        it.act("inside again", inside, () -> screen.mouseScrolled(screen.getGuiLeft() + CoreScreen.RX + 9, screen.getGuiTop() + MACHINES, 0, 1));
        it.act("first row", () -> it.menu.view.getInt("machinePage") == 0, () -> it.click(1, MACHINES, 0));
        it.act("another one picked", () -> it.entry("machines", 1).getUUID("id").equals(screen.picked), () -> it.press(CoreScreen.TAKE + 8, CoreScreen.BAR + 7));
        // The store button stays in the very last place.
        it.act("above", () -> it.chosen() == ClientSmoke.MACHINES - 1 && it.machines() == ClientSmoke.MACHINES - 1 && it.menu.view.contains("above"),
                () -> it.press(ClientSmoke.cellX(it.machines()), ClientSmoke.cellY(it.machines())));
        return it.acts;
    }

    /** The same page while the window gets smaller, and then has room for everything. */
    static List<Act> window(CoreScreen screen) {
        var it = new ClientSmokeSettings(screen);
        it.act("back at the start", () -> true, () -> it.menu.send("machines", it.menu.view.getCompound("selected").getUUID("id"), 0, 0, ""));
        it.act("some of them", () -> it.menu.view.getInt("machinePage") == 0 && it.machines() == 26, () -> ClientSmoke.scale(it.mc, 3));
        it.act("fewer", () -> it.machines() == 17 && screen.rows.last(ClientSmoke.MACHINES) == 2, () -> {});
        it.shot("MANY_SMALL", ClientSmoke.cellX(16), ClientSmoke.cellY(16));
        it.act("larger", () -> true, () -> ClientSmoke.scale(it.mc, 2));
        it.act("all of them", () -> it.machines() == ClientSmoke.MACHINES && screen.rows.last(ClientSmoke.MACHINES) == 0, () -> {});
        it.shot("MANY_LARGE", ClientSmoke.cellX(26), ClientSmoke.cellY(26));
        it.guide("core.md"); // By now he knows how to begin.
        return it.acts;
    }

    static int find(CoreMenu menu, Item item) {
        for (int i = 0; i < CoreMenu.PLAYER_SLOTS; i++) if (menu.getSlot(i).getItem().is(item)) return i;
        return -1;
    }

    /** Two furnaces at once, one like them and a bed, which never fits, into a workshop without machines. */
    static List<Act> install(CoreScreen screen, UUID workshop) {
        var it = new ClientSmokeSettings(screen);
        it.act("another", () -> true, () -> it.menu.open(Tab.PATTERNS, workshop, 0));
        it.act("no machines", () -> workshop.equals(it.menu.view.getCompound("selected").getUUID("id")) && it.machines() == 0,
                () -> it.above(Blocks.FURNACE));
        it.act("one above", () -> it.menu.view.contains("above"), () -> {});
        it.both(() -> it.shot("ABOVE", ASIDE_X, it::asideY));
        it.act("take it away", () -> true, () -> it.above(Blocks.AIR));
        it.act("nothing above", () -> !it.menu.view.contains("above"), () -> {});
        it.shift(FURNACES);
        it.act("both installed, the last one picked", () -> it.machines() == 2 && it.count(FURNACES) == 0
                && it.entry("machines", 1).getUUID("id").equals(screen.picked), () -> it.server(core -> core.getLevel().getServer().getPlayerList()
                .getPlayers().getFirst().getInventory().setItem(9 + FURNACES, new ItemStack(Items.FURNACE))));
        it.act("one more", () -> it.count(FURNACES) == 1, () -> {});
        it.both(() -> it.shot("INSTALLED", CoreScreen.PLUS + 8, CoreScreen.BAR + 9));
        it.hold(() -> true, () -> it.press(CoreScreen.PLUS + 8, CoreScreen.BAR + 9));
        it.act("installed as well", () -> it.machines() == 3 && it.count(FURNACES) == 0, () -> {});
        it.shift(BED);
        it.act("refused, and nothing covers that", () -> it.menu.error != null && screen.quiet(), () -> {});
        it.shot("REFUSED_SLOT", it.slotX(BED), () -> it.slotY(BED));
        it.act("the tooltip again elsewhere", () -> true, () -> {
            it.point(CoreScreen.RX + 90, CoreMenu.INV_Y - 6 + screen.down());
            it.since = System.nanoTime();
        });
        // Normally gone after four seconds.
        it.act("still being read", () -> System.nanoTime() - it.since > 5_000_000_000L, () -> {});
        it.both(() -> it.shot("REFUSED", CoreScreen.RX + 90, () -> CoreMenu.INV_Y - 6 + screen.down()));
        it.act("same reason", () -> !screen.quiet() && it.menu.error.equals(AppliedWorkshops.message("multiblock")) && it.mc.player.tickCount < it.menu.errorUntil
                && it.count(BED) == 1 && it.machines() == 3, it::calm);
        if (ModList.get().isLoaded("industrialforegoing")) it.full();
        return it.acts;
    }

    /** Taken apart, this one would lose its water. So it only comes out as it is. */
    private void full() {
        act("one with water", () -> true, () -> server(core -> {
            var level = (ServerLevel) core.getLevel();
            var top = core.getBlockPos().above();
            level.setBlockAndUpdate(top, BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("industrialforegoing", "latex_processing_unit")).defaultBlockState());
            int filled = 0;
            for (var side : Direction.values()) {
                var tank = level.getCapability(Capabilities.FluidHandler.BLOCK, top, side);
                if (tank != null) filled += tank.fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.EXECUTE);
            }
            var line = core.room().workshops.getLast();
            var error = MachineMover.upload(core, line, level.getServer().getPlayerList().getPlayers().getFirst());
            if (filled == 0 || error != null) throw new IllegalStateException("Not stored: " + filled + ", " + error);
        }));
        act("inside", () -> machines() == 4, () -> point(CoreScreen.RX + 3 * 18 + 9, MACHINES));
        hold(() -> true, () -> click(3, MACHINES, 0));
        act("would lose it", () -> AppliedWorkshops.message("pick_up_loses", AEFluidKey.of(Fluids.WATER).getDisplayName()).equals(menu.error) && machines() == 4, () -> menu.errorUntil = Integer.MAX_VALUE);
        both(() -> shot("PICK_UP_LOSES", CoreScreen.RX + 150, () -> CoreScreen.PROVIDERS + 7 + screen.below()));
        act("calm", () -> true, () -> {
            calm();
            if (!entry("machines", 3).getUUID("id").equals(screen.picked)) click(3, MACHINES, 0);
        });
        act("picked", () -> entry("machines", 3).getUUID("id").equals(screen.picked), () -> press(CoreScreen.TAKE + 8, CoreScreen.BAR + 7));
        act("above", () -> machines() == 3 && menu.view.contains("above"), () -> above(Blocks.AIR));
        act("nothing above", () -> !menu.view.contains("above"), () -> {});
    }

    /**
     * One workshop makes iron and another one uses it up. A third has a press in it, and a fourth is only called by what somebody looks for. The first
     * that is found opens by itself, or he would add things to the one he was at before. Two have no names, only what tells one inscriber from the other.
     */
    static List<Act> find(CoreScreen screen) {
        var it = new ClientSmokeSettings(screen);
        String iron = new ItemStack(Items.IRON_INGOT).getHoverName().getString(), press = AEItems.SILICON_PRESS.stack().getHoverName().getString();
        String written = Enchantment.getFullname(it.mc.level.registryAccess().holderOrThrow(Enchantments.UNBREAKING), 3).getString();
        var names = IntStream.of(USES, HOLDS, NAMED).mapToObj(order -> it.folder(order).getString("name")).toList();
        it.act("something to find", () -> true, () -> it.server(core -> {
            var all = core.room().workshops;
            var pattern = PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 9)), List.of(new GenericStack(AEItemKey.of(Items.IRON_BLOCK), 1)));
            for (var part : List.of(AEBlocks.PATTERN_PROVIDER.stack(), pattern)) if (CoreActions.install(core, all.get(USES), part, refused -> {}) < 0) throw new IllegalStateException("Not installed: " + part);
            core.room().upgrades.get(1).grow(1);
            all.get(USES).name = all.get(HOLDS).name = ""; // They are called after the first machine that comes in from now on.
            var top = core.getBlockPos().above();
            var book = EnchantedBookItem.createForEnchantment(new EnchantmentInstance(core.getLevel().registryAccess().holderOrThrow(Enchantments.UNBREAKING), 3));
            for (var inside : List.of(book, AEItems.LOGIC_PROCESSOR_PRESS.stack(), AEItems.SILICON_PRESS.stack(), ItemStack.EMPTY)) {
                core.getLevel().setBlockAndUpdate(top, AEBlocks.INSCRIBER.block().defaultBlockState());
                ((InscriberBlockEntity) core.getLevel().getBlockEntity(top)).getInternalInventory().setItemDirect(0, inside);
                var error = MachineMover.upload(core, all.get(inside.isEmpty() ? USES : HOLDS), core.getLevel().getServer().getPlayerList().getPlayers().getFirst());
                if (error != null) throw new IllegalStateException("Not stored: " + error);
            }
            all.get(NAMED).name = iron;
        }));
        it.act("ready", () -> it.folder(HOLDS).getInt("machines") == 3 && it.folder(NAMED).getString("name").equals(iron) && screen.label(it.folder(USES)).contains(" · "), () -> it.press(200, 8));
        it.act("typing", it::asking, () -> it.type(iron));
        // What bears that name comes first, then what makes it, and then what uses it.
        it.act("by its name", () -> it.lists(NAMED, 0, USES) && it.at(NAMED) && it.asking(), () -> {});
        it.shot("FIND_NAME", ASIDE_X, CoreScreen.LY + 28);
        it.scope(Finder.Scope.MAKES);
        it.act("what makes it", () -> it.lists(0) && it.at(0) && it.menu.view.getString("tab").equals(Tab.PATTERNS.name()), () -> {});
        it.shot("FIND_MAKES", Finder.X + 13 + 6, 9);
        it.scope(Finder.Scope.USES);
        it.act("what uses it", () -> it.lists(USES) && it.at(USES), () -> {});
        it.shot("FIND_USES", ASIDE_X, CoreScreen.LY + 10);
        it.hold(() -> true, () -> it.press(Finder.X + 13 + 6, 9));
        it.act("both", () -> it.lists(0, USES) && it.at(0), () -> {});
        it.scope(Finder.Scope.HOLDS);
        it.act("nothing holds it", () -> screen.shown.isEmpty(), () -> {});
        it.act("nobody has moved him", () -> it.at(0), () -> it.press(200, 8));
        it.act("another one", it::asking, () -> {
            it.box().setValue("");
            it.type(press);
        });
        // Another one has got such a press as well, and stands above it.
        it.act("the first of two", () -> it.lists(1, HOLDS) && it.at(1) && it.asking(), () -> it.press(ASIDE_X, CoreScreen.LY + 28));
        it.act("the third one there", () -> it.at(HOLDS) && it.inside(2).size() == 1 && it.inside(1).isEmpty() && it.pale(1) && !it.pale(2), () -> {});
        it.shot("FIND_HOLDS", CoreScreen.RX + 2 * 18 + 9, MACHINES);
        it.act("back to the field", () -> true, () -> it.press(200, 8));
        it.act("what is written on something", it::asking, () -> {
            it.box().setValue("");
            it.type(written);
        });
        it.act("the book", () -> it.lists(HOLDS) && it.at(HOLDS) && it.inside(0).stream().map(Finder.Name::text).toList().equals(List.of(written)) && it.inside(1).isEmpty(), () -> {});
        it.shot("FIND_WRITTEN", CoreScreen.RX + 9, MACHINES);
        it.act("the press again", it::asking, () -> {
            it.box().setValue("");
            it.type(press);
        });
        it.act("two of them", () -> it.lists(1, HOLDS) && it.at(1), () -> it.press(ASIDE_X, CoreScreen.LY + 28));
        it.act("the other one", () -> it.at(HOLDS) && it.inside(2).size() == 1, () -> {});
        // With the first one gone the others move up, and the frame goes along at once.
        it.hold(() -> true, () -> it.click(0, MACHINES, 0));
        it.act("one less", () -> it.at(HOLDS) && it.machines() == 2, () -> {
            if (it.inside(1).size() != 1 || !it.inside(0).isEmpty()) throw new IllegalStateException("The frame is around the wrong one");
        });
        it.scope(Finder.Scope.HOLDS);
        it.act("back at the search", () -> true, () -> it.press(200, 8));
        // With the thing itself, and by the name it has in the code.
        it.take(COAL, Items.COAL);
        it.act("coal in hand", () -> it.holds(Items.COAL), () -> it.press(200, 8));
        it.act("coal", () -> it.asking() && it.box().getValue().equals(new ItemStack(Items.COAL).getHoverName().getString()) && it.lists(0) && it.at(0)
                && it.menu.view.getString("tab").equals(Tab.SUPPLIES.name()), () -> {});
        it.put(COAL);
        it.shot("FIND_SUPPLY", CoreScreen.RX + 9, SUPPLIES);
        it.act("somewhere else in there", () -> true, () -> it.move(0, 5));
        it.act("found there", () -> it.supply() == 5, () -> it.move(5, 0));
        // Whoever asks for the same once more wants to get there once more.
        it.act("found as before", () -> it.supply() == 0, () -> it.menu.open(Tab.PATTERNS, it.folder(USES).getUUID("id"), 0));
        it.act("gone away", () -> it.at(USES), () -> screen.look(AEItemKey.of(Items.COAL)));
        it.act("back at the coal", () -> it.at(0) && it.menu.view.getString("tab").equals(Tab.SUPPLIES.name()), () -> it.press(200, 8));
        if (ModList.get().isLoaded("jei")) it.dragToSearch(press);
        it.act("clear", () -> true, () -> {
            screen.mouseClicked(screen.getGuiLeft() + 200, screen.getGuiTop() + 8, 1);
            screen.mouseReleased(screen.getGuiLeft() + 200, screen.getGuiTop() + 8, 1);
        });
        it.act("all of them", () -> screen.shown.size() == it.menu.view.getList("workshops", Tag.TAG_COMPOUND).size() && it.asking(), () -> it.type("iron_block"));
        // It is listed as the inscriber for iron blocks, but that is not its name.
        it.act("by its id", () -> it.lists(USES) && it.at(USES) && screen.finder.best(it.folder(USES).getUUID("id")).place() == Finder.Place.PATTERN, () -> {
            it.box().setValue("");
            it.type("@");
        });
        it.act("a sign is no word yet", () -> screen.shown.size() > 3 && it.at(USES), () -> it.type("minecraft iron_ingot"));
        // Two of them are called inscriber. What else it says on the list tells them apart, so that is found as well.
        it.act("nothing is called that and comes from there", () -> screen.shown.isEmpty(), () -> {
            it.box().setValue("");
            it.type(AEBlocks.INSCRIBER.stack().getHoverName().getString() + " " + new ItemStack(Items.IRON_BLOCK).getHoverName().getString());
        });
        it.act("only that one", () -> it.lists(USES) && it.at(USES), () -> {
            it.box().setValue("");
            it.type(AEBlocks.INSCRIBER.stack().getHoverName().getString());
        });
        it.act("inscribers", () -> !screen.finder.reading() && it.at(USES), () -> {
            screen.finder.stay();
            it.menu.open(Tab.PATTERNS, it.folder(HOLDS).getUUID("id"), 0);
        });
        // There is nothing else among them, so all of it stays as it is.
        it.act("nothing but inscribers", () -> it.at(HOLDS) && it.machines() == 2 && screen.finder.first(it.folder(HOLDS).getUUID("id"), Finder.Place.MACHINE) == 0 && !it.pale(0) && !it.pale(1), () -> {});
        it.shot("FIND_ALL", ASIDE_X, CoreScreen.LY + 10);
        it.act("something else", () -> true, () -> {
            it.box().setValue("");
            it.type(AEItems.SPEED_CARD.stack().getHoverName().getString());
        });
        // Whoever looks for a card and then puts one in is done with that machine.
        it.act("a card", () -> !screen.finder.reading(), () -> {
            screen.finder.stay();
            it.menu.open(Tab.PATTERNS, it.folder(HOLDS).getUUID("id"), 0);
        });
        it.act("none in there", () -> it.at(HOLDS) && it.machines() == 2 && it.inside(0).isEmpty(), () -> it.server(core -> ((InscriberBlockEntity) stored(core, 0)).getUpgrades().addItems(AEItems.SPEED_CARD.stack())));
        it.act("one in there", () -> it.inside(0).size() == 1 && it.inside(1).isEmpty(), () -> it.server(core -> {
            ((InscriberBlockEntity) stored(core, 0)).getUpgrades().clear();
            var level = core.getLevel();
            level.setBlockAndUpdate(core.getBlockPos().above(), Blocks.BARREL.defaultBlockState());
            var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            for (int i = 0; i < 14; i++) {
                var sword = new ItemStack(Items.DIAMOND_SWORD);
                sword.enchant(enchantments.getOrThrow(Enchantments.SHARPNESS), 1 + i % 5);
                sword.enchant(enchantments.getOrThrow(Enchantments.UNBREAKING), 1 + i / 5);
                ((Container) level.getBlockEntity(core.getBlockPos().above())).setItem(i, sword);
            }
            var error = MachineMover.upload(core, core.room().workshops.get(HOLDS), level.getServer().getPlayerList().getPlayers().getFirst());
            if (error != null) throw new IllegalStateException("Not stored: " + error);
        }));
        it.act("many swords", () -> it.at(HOLDS) && it.machines() == 3 && it.inside(0).isEmpty(), () -> {
            it.box().setValue("");
            it.type(it.mc.level.registryAccess().holderOrThrow(Enchantments.SHARPNESS).value().description().getString());
        });
        it.act("all of them sharp", () -> it.lists(HOLDS) && it.inside(2).size() == 14 && it.pale(1) && !it.pale(2), () -> {});
        it.shot("FIND_MANY", CoreScreen.RX + 2 * 18 + 9, MACHINES);
        it.act("not too tall", () -> true, () -> {
            if (screen.tips.size() < 14 || screen.tips.size() > 26) throw new IllegalStateException("Lines: " + screen.tips.size());
            it.box().setValue("");
            it.type("iron_ingot");
        });
        it.act("back at the first", () -> it.at(0) && it.lists(0, USES), () -> it.point(ASIDE_X, CoreScreen.LY + 10));
        // That network has eight channels. These two have taken one each, and an order that is still to come needs them.
        it.act("as before", () -> true, () -> it.server(core -> {
            var all = core.room().workshops;
            var player = core.getLevel().getServer().getPlayerList().getPlayers().getFirst();
            all.get(USES).patterns.replaceAll(pattern -> ItemStack.EMPTY);
            all.get(USES).resize(0);
            ((Container) stored(core, 2)).clearContent();
            for (int order : new int[] {USES, HOLDS}) for (var machine : List.copyOf(all.get(order).machines)) {
                var error = MachineMover.pickUp(core, all.get(order), machine, player);
                if (error != null) throw new IllegalStateException("Not taken back: " + error);
            }
            for (int order : new int[] {USES, HOLDS, NAMED}) all.get(order).name = names.get(order - USES);
            var added = Set.of(Items.BARREL, AEBlocks.INSCRIBER.asItem(), AEItems.SILICON_PRESS.asItem(), AEItems.LOGIC_PROCESSOR_PRESS.asItem(), Items.ENCHANTED_BOOK);
            player.getInventory().clearOrCountMatchingItems(stack -> added.contains(stack.getItem()), -1, player.inventoryMenu.getCraftSlots());
            core.room().upgrades.get(1).shrink(1);
            core.changed();
        }));
        return it.acts;
    }
    private static final int USES = 3, HOLDS = 4, NAMED = 5;
    private static BlockEntity stored(CoreBlockEntity core, int machine) {
        return Machine.level((ServerLevel) core.getLevel()).getBlockEntity(core.room().workshops.get(HOLDS).machines.get(machine).pos);
    }
    private CompoundTag folder(int order) { return entry("workshops", order); }
    private boolean at(int order) { return menu.view.getCompound("selected").getUUID("id").equals(folder(order).getUUID("id")); }
    private List<Finder.Name> inside(int machine) { return screen.finder.inside(entry("machines", machine).getUUID("id")); }
    private boolean pale(int machine) { return screen.finder.pale(Finder.Place.MACHINE, entry("machines", machine).getUUID("id")); }
    /** Where the coal is found, once all of it has been read again. */
    private int supply() { return screen.finder.reading() ? -1 : screen.finder.first(folder(0).getUUID("id"), Finder.Place.SUPPLY); }
    private void move(int from, int to) {
        server(core -> {
            Collections.swap(core.room().workshops.getFirst().supplies, from, to);
            core.changed();
        });
    }
    private boolean lists(Integer... orders) { return screen.shown.equals(List.of(orders)) && !screen.finder.reading(); }
    private void scope(Finder.Scope scope) { act("scope " + scope, () -> true, () -> press(Finder.X + 13 * scope.ordinal() + 6, 9)); }

    private void dragToSearch(String name) {
        act("search", () -> true, () -> ClientSmokeJei.search(name));
        act("listed", () -> (grabbed = ClientSmokeJei.find(mc, "ae2:i")) != null, () -> {
            if (!ClientHooks.onScreenMouseClickedPre(screen, grabbed.x(), grabbed.y(), 0)) throw new IllegalStateException("JEI did not take the click");
            since = System.nanoTime();
            point(200, 9);
        });
        act("dragging", () -> System.nanoTime() - since > 500_000_000L, () -> {});
        shot("FIND_DRAG", 200, 9);
        act("drop", () -> true, () -> ClientHooks.onScreenMouseReleasedPre(screen, screen.getGuiLeft() + 200, screen.getGuiTop() + 9, 0));
        act("dropped", () -> lists(1, HOLDS) && at(1), () -> ClientSmokeJei.search(""));
    }

    private void calm() {
        menu.error = null;
        menu.errorUntil = 0;
    }

    /** A new core takes over the room of one that is gone. */
    static List<Act> recover(CoreScreen screen) {
        var it = new ClientSmokeSettings(screen);
        it.act("page", () -> true, () -> it.menu.open(Tab.RECOVERY, CoreMenu.NONE, 0));
        // The three from the start and the room of the core used so far, which still stands.
        it.act("rooms", () -> it.menu.view.getBoolean("blank") && it.menu.view.getInt("last") == 0 && it.entry("entries", 0).getInt("machines") == 4 && !it.entry("entries", 3).isEmpty(), () -> {});
        it.both(() -> {
            it.shot("RECOVER", ROOM_X, ROOM_Y);
            it.act("ask", () -> true, () -> it.press(ROOM_X, ROOM_Y));
            it.shot("RECOVER_ASK", ASIDE_X, it::asideY);
            it.act("cancel", () -> true, () -> it.press(CoreScreen.RX + 40, 114));
            it.shot("ABANDON", CROSS_X, ROOM_Y + CoreScreen.ROOM);
            it.act("ask", () -> true, () -> it.press(CROSS_X, ROOM_Y + CoreScreen.ROOM));
            it.shot("ABANDON_ASK", ASIDE_X, it::asideY);
            it.act("cancel", () -> true, () -> it.press(CoreScreen.RX + 40, 114));
        });
        // Not that one any more, and there is no way back.
        it.act("still all", () -> !it.entry("entries", 3).isEmpty(), () -> it.press(CROSS_X, ROOM_Y + CoreScreen.ROOM));
        it.act("confirm", () -> true, () -> it.press(CoreScreen.RX + 130, 114));
        it.act("deleted", () -> !it.entry("entries", 2).isEmpty() && it.entry("entries", 3).isEmpty() && it.entry("entries", 0).getInt("machines") == 4, () -> {});
        it.act("ask", () -> true, () -> it.press(ROOM_X, ROOM_Y));
        it.act("confirm", () -> true, () -> it.press(CoreScreen.RX + 130, 114));
        it.act("recovered", () -> it.menu.view.getInt("used") == 4 && it.machines() == 4, () -> {});
        it.both(() -> it.shot("RECOVERED", ASIDE_X, it::asideY));
        return it.acts;
    }

    /** From JEI's list into a slot, through the events a real mouse causes. */
    private void drag(int slot, String type, Component name) {
        int x = CoreScreen.RX + slot * 18 + 9;
        act("search", () -> true, () -> ClientSmokeJei.search(name.getString()));
        act("listed " + type, () -> (grabbed = ClientSmokeJei.find(mc, type)) != null, () -> {
            if (!ClientHooks.onScreenMouseClickedPre(screen, grabbed.x(), grabbed.y(), 0)) throw new IllegalStateException("JEI did not take the click");
            since = System.nanoTime();
            point(x, limits());
        });
        act("dragging", () -> System.nanoTime() - since > 500_000_000L, () -> {});
        shot("AUTO_DRAG_" + slot, x, this::limits);
        act("drop", () -> true, () -> ClientHooks.onScreenMouseReleasedPre(screen, screen.getGuiLeft() + x, screen.getGuiTop() + limits(), 0));
        answer("1000", "64");
        act("dropped " + type, () -> is(slot, grabbed.what(), 64_000), () -> ClientSmokeJei.search(""));
    }

    /** No two of them are the same to AE2. */
    static ItemStack worn(int damage) {
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(damage);
        return sword;
    }
    private void act(String what, BooleanSupplier ready, Runnable act) { acts.add(new Act(what, ready, act)); }
    /** Everything in here once per language, last in the one the rest of the test goes on with. */
    private void both(Runnable part) {
        String home = mc.getLanguageManager().getSelected();
        for (String code : new String[] {home.equals("en_us") ? "zh_cn" : "en_us", home}) {
            language = "_" + code;
            act(code, () -> true, () -> ClientSmoke.language(mc, code));
            part.run();
        }
        language = "";
    }
    private void shot(String name, int x, int y) { shot(name, x, () -> y); }
    /** Where that is may only be known by then. */
    private void shot(String name, int x, IntSupplier y) {
        act("point", () -> true, () -> point(x, y.getAsInt()));
        act(name + language, null, null);
    }
    private void take(int slot, Item item) {
        act("empty hand", () -> menu.getCarried().isEmpty(), () -> ClientSmoke.pickup(mc, menu, slot));
        act("take " + item, () -> holds(item), () -> {});
    }
    private void put(int slot) {
        act("put back", () -> !menu.getCarried().isEmpty(), () -> ClientSmoke.pickup(mc, menu, slot));
        act("empty hand", () -> menu.getCarried().isEmpty(), () -> {});
    }
    /** The real thing: Shift held in the window system, the pointer on the slot, one click. */
    private void shift(int index) {
        act("point", () -> true, () -> point(slotX(index), slotY(index)));
        hold(() -> screen.getSlotUnderMouse() == menu.getSlot(index), () -> press(slotX(index), slotY(index)));
    }
    /** Only good until the window has another size. */
    private int slotX(int index) { return menu.getSlot(index).x + 8; }
    private int slotY(int index) { return menu.getSlot(index).y + 8; }
    private void hold(BooleanSupplier ready, Runnable click) {
        act("shift", () -> true, () -> ClientSmoke.shift(mc, true));
        act("shift held", () -> Screen.hasShiftDown() && ready.getAsBoolean(), () -> {
            click.run();
            ClientSmoke.shift(mc, false);
        });
        act("shift released", () -> !Screen.hasShiftDown(), () -> {});
    }
    /** Waits until the prompt suggests this, types something else unless that is empty, and presses Enter. */
    private void answer(String suggested, String text) {
        act("asking for " + suggested, () -> asking() && box().getValue().equals(suggested), () -> {
            type(text);
            screen.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
            if (asking()) throw new IllegalStateException("Not accepted: " + text);
        });
    }
    private void escape() { act("asking", this::asking, () -> screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0)); }

    private void point(int x, int y) { ClientSmoke.point(mc, screen.getGuiLeft() + x, screen.getGuiTop() + y); }
    private void press(int x, int y) { ClientSmoke.click(screen, x, y); }
    /** The question mark knows what he is looking at, and closing the guide leads back to that. */
    private void guide(String page) {
        act("ask about " + page, () -> true, () -> {
            int cards = menu.slots.size() - CoreMenu.BUS_SLOTS; // None at all with nothing but AE2, and then it is further up.
            press(CoreMenu.PANEL + 15, cards == 0 ? 53 : 63 + cards * 18);
            if (!(mc.screen instanceof GuideScreen guide) || !guide.getCurrentPageId().equals(AppliedWorkshops.id(page))) throw new IllegalStateException("Not " + page + ", but " + mc.screen);
            mc.screen.onClose();
        });
        act("back from " + page, () -> mc.screen == screen, () -> {});
    }
    private void click(int slot, int y, int button) {
        int x = screen.getGuiLeft() + CoreScreen.RX + slot * 18 + 9;
        screen.mouseClicked(x, screen.getGuiTop() + y, button);
        screen.mouseReleased(x, screen.getGuiTop() + y, button);
    }
    private EditBox box() { return (EditBox) screen.getFocused(); }
    private boolean asking() { return screen.getFocused() instanceof EditBox box && box.isVisible() && box.isFocused(); }
    private void type(String text) { for (char c : text.toCharArray()) screen.charTyped(c, 0); }
    private boolean holds(Item item) { return menu.getCarried().is(item); }
    private int count(int slot) { return menu.getSlot(slot).getItem().getCount(); }
    /** All in this workshop, and not only the ones that the row shows. */
    private int chosen() { return menu.view.getCompound("selected").getInt("machines"); }
    private int machines() { return menu.view.getList("machines", Tag.TAG_COMPOUND).size(); }
    private CompoundTag entry(String list, int slot) { return menu.view.getList(list, Tag.TAG_COMPOUND).getCompound(slot); }
    private AEKey key(String list, int slot) {
        var tag = entry(list, slot).getCompound("key");
        return tag.isEmpty() ? null : AEKey.fromTagGeneric(mc.level.registryAccess(), tag);
    }
    private boolean is(int slot, AEKey key, long amount) { return key.equals(key("limits", slot)) && entry("limits", slot).getLong("amount") == amount; }
    private void server(Consumer<CoreBlockEntity> work) {
        var server = mc.getSingleplayerServer();
        server.submit(() -> work.accept((CoreBlockEntity) server.overworld().getBlockEntity(ClientSmoke.placement.join()))).join();
    }

    private void above(Block block) { server(core -> core.getLevel().setBlockAndUpdate(core.getBlockPos().above(), block.defaultBlockState())); }

    /** Integrated Dynamics gives a book to everybody who is new. That would take the place of whatever is out of the bag just then. */
    @SubscribeEvent
    public static void gift(ServerTickEvent.Post event) {
        for (var player : event.getServer().getPlayerList().getPlayers()) {
            player.getInventory().clearOrCountMatchingItems(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("integrateddynamics"), -1, player.inventoryMenu.getCraftSlots());
        }
    }

    /** Only for the pictures: nothing in this world makes a product there could be enough of. */
    @SubscribeEvent
    public static void stop(ServerTickEvent.Post event) {
        var w = stopped;
        if (w == null) return;
        w.online = true;
        w.machines.forEach(machine -> machine.worked(null));
        w.enough = true;
    }
}
