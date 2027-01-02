package dev.appliedworkshops;

import appeng.api.config.SchedulingMode;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class CoreActionsTests {
    @GameTest(template = "empty")
    public static void craftingSlotTakesOnlyOneMatchingCard(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.busPage();
        var card = AEItems.CRAFTING_CARD.asItem();
        h.assertTrue(menu.slots.size() == (ModList.get().isLoaded("appflux") ? 39 : 38), "Wrong card slot count");
        menu.setCarried(new ItemStack(Items.STONE, 3));
        r.clickCard(36, ClickType.PICKUP, card);
        h.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(Items.STONE, 3))
                && !menu.getSlot(36).hasItem() && !r.shop.crafts(), "Crafting slot accepted stone");
        menu.setCarried(new ItemStack(card, 3));
        for (int i = 0; i < 2; i++) {
            r.clickCard(36, ClickType.PICKUP, card);
            h.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(card, 2)) && r.shop.crafts()
                    && ItemStack.matches(r.shop.cards.get(Workshop.CRAFTING), new ItemStack(card)), "Crafting slot did not limit to one");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void craftingSlotPreservesComponents(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.busPage();
        var named = AEItems.CRAFTING_CARD.stack();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Workshop card"));
        menu.setCarried(named.copy());
        r.clickCard(36, ClickType.PICKUP, named.getItem());
        h.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(named, r.shop.cards.get(Workshop.CRAFTING))
                && menu.getSlot(36).getItem() == r.shop.cards.get(Workshop.CRAFTING), "Named card not stored directly in the bus");
        r.clickCard(36, ClickType.PICKUP, named.getItem());
        h.assertTrue(!r.shop.crafts() && ItemStack.matches(named, menu.getCarried()), "Named card changed on return");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shiftCardRespectsSlotAndInventoryLimits(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        var card = AEItems.CRAFTING_CARD.asItem();
        inv.setItem(9, new ItemStack(card, 3));
        r.busPage();
        r.clickCard(0, ClickType.QUICK_MOVE, card);
        h.assertTrue(ItemStack.matches(inv.getItem(9), new ItemStack(card, 2)) && r.shop.crafts(),
                "Shift did not leave two cards in original slot");
        r.clickCard(0, ClickType.QUICK_MOVE, card);
        h.assertTrue(inv.countItem(card) == 2 && ItemStack.matches(r.shop.cards.get(Workshop.CRAFTING), new ItemStack(card)),
                "Occupied slot swallowed another card");
        r.shiftCard(36, false);
        h.assertTrue(inv.countItem(card) == 3 && !r.shop.crafts(), "Shift did not return crafting card");
        r.shiftCard(36, true);
        for (int i = 0; i < inv.items.size(); i++) {
            if (inv.getItem(i).isEmpty()) inv.setItem(i, new ItemStack(Items.STONE, 64));
        }
        // Leave no merge target for the installed card, even in the original stack.
        for (var stack : inv.items) if (stack.is(card)) stack.set(DataComponents.CUSTOM_NAME, Component.literal("Other"));
        r.clickCard(36, ClickType.QUICK_MOVE, card);
        h.assertTrue(ItemStack.matches(r.shop.cards.get(Workshop.CRAFTING), new ItemStack(card)) && inv.countItem(card) == 2,
                "Full inventory did not keep crafting card installed");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void oldCardUpgradeCommandsAreInvalid(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var card = AEItems.CRAFTING_CARD.asItem();
        r.owner.getInventory().setItem(0, new ItemStack(card, 2));
        for (int arg : new int[] {1, -1}) {
            if (arg == -1) r.shiftCard(36, true);
            for (int slot : new int[] {3, 4}) {
                int before = r.cardCount(card);
                h.assertTrue(AppliedWorkshops.message("invalid").equals(r.action(r.owner, "upgrade", slot, arg)), "Old card request accepted");
                h.assertTrue(r.cardCount(card) == before && r.shop.crafts() == (arg == -1)
                        && r.room.upgrades.get(3).isEmpty() && r.menu().getCarried().isEmpty(), "Old request moved a card");
            }
        }
        h.succeed();
    }

    /** Also runs without Industrial Foregoing Souls. Surges installed before it was removed are kept for its return. */
    @GameTest(template = "empty")
    public static void surgesOnlyShowWithTheirMod(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.barrel();
        var m = r.upload();
        boolean souls = ModList.get().isLoaded("industrialforegoingsouls");
        var page = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0);
        h.assertTrue(page.getList("machines", 10).getCompound(0).contains("surges") == souls, "Wrong offer in " + page);
        if (!souls) {
            m.surges = 3;
            for (int button = 0; button < 3; button++) {
                r.denied(CoreActions.execute(r.owner, r.core, "surge", r.shop.id, 0, button, m.id.toString()));
            }
            h.assertTrue(m.surges == 3 && CoreActions.Part.of(new ItemStack(Items.STONE), CoreMenu.Tab.PATTERNS, false) == null, "Surges without their item");
            r.withdraw(m);
        }
        h.succeed();
    }

    /** Also runs with AE2 alone, where no other mod's classes may be touched. */
    @GameTest(template = "empty")
    public static void anotherMachineLikeThisNeedsRealItems(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, AEBlocks.INSCRIBER.block().defaultBlockState());
        ((appeng.api.upgrades.IUpgradeableObject) r.level.getBlockEntity(r.top)).getUpgrades().addItems(AEItems.SPEED_CARD.stack(2));
        var m = r.upload();
        var page = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0);
        h.assertTrue(page.getList("machines", 10).getCompound(0).getList("copy", 10).size() == 2, "No offer in " + page);
        var inventory = r.owner.getInventory();
        inventory.add(AEBlocks.INSCRIBER.stack());
        inventory.add(AEItems.SPEED_CARD.stack());
        r.denied(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 1, m.id.toString()));
        h.assertTrue(r.room.used() == 1 && inventory.countItem(AEBlocks.INSCRIBER.asItem()) == 1
                && inventory.countItem(AEItems.SPEED_CARD.asItem()) == 1, "Charged for nothing");
        inventory.add(AEItems.SPEED_CARD.stack());
        r.ok(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 1, m.id.toString()));
        h.assertTrue(r.room.used() == 2 && inventory.isEmpty(), "Wrong bill");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void firstStoredMachineNamesTheWorkshop(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.ok(CoreActions.execute(r.owner, r.core, "create", CoreMenu.NONE, 0, 0, "  "));
        var w = r.room.workshops.getLast();
        var unnamed = Component.translatable("gui.appliedworkshops.unnamed");
        var furnace = new ItemStack(Items.FURNACE).getHoverName();
        h.assertTrue(w.name.isEmpty() && w.label().equals(unnamed), "A new workshop needs no name");
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        r.ok(MachineMover.upload(r.core, w, r.owner));
        h.assertTrue(w.label().equals(furnace), "First machine did not name the workshop");
        r.ok(MachineMover.withdraw(r.core, w, w.machines.getFirst(), r.owner));
        h.assertTrue(w.machines.isEmpty() && w.label().equals(unnamed), "All that is left of the furnace is its name");
        r.ok(MachineMover.upload(r.core, w, r.owner));
        w.resize(1);
        r.ok(MachineMover.withdraw(r.core, w, w.machines.getFirst(), r.owner));
        h.assertTrue(w.machines.isEmpty() && w.label().equals(furnace), "Its patterns are still those of a furnace");
        r.ok(MachineMover.upload(r.core, w, r.owner));
        w.resize(0);
        r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
        r.ok(MachineMover.upload(r.core, w, r.owner));
        h.assertTrue(w.label().equals(furnace), "A second machine renamed the workshop");
        r.ok(MachineMover.withdraw(r.core, w, w.machines.getFirst(), r.owner));
        var barrel = new ItemStack(Items.BARREL).getHoverName();
        h.assertTrue(w.label().equals(barrel), "Still named after a machine that is gone: " + w.label().getString());
        r.level.removeBlock(r.top, false);
        var lookup = r.level.registryAccess();
        var copy = RoomStore.read(RoomStore.get(r.level).save(new net.minecraft.nbt.CompoundTag(), lookup), lookup)
                .byId(r.room.id).workshops.getLast();
        h.assertTrue(copy.label().equals(barrel), "Name lost on save");
        r.ok(CoreActions.execute(r.owner, r.core, "rename", w.id, 0, 0, "Glass"));
        h.assertTrue(w.label().getString().equals("Glass"), "Player name must win");
        r.ok(CoreActions.execute(r.owner, r.core, "rename", w.id, 0, 0, ""));
        h.assertTrue(w.label().equals(barrel), "Clearing did not use the current machine");
        r.ok(MachineMover.withdraw(r.core, w, w.machines.getFirst(), r.owner));
        r.ok(CoreActions.execute(r.owner, r.core, "rename", w.id, 0, 0, ""));
        h.assertTrue(w.label().equals(unnamed), "Empty workshop should wait for its next machine");
        // A player's own name is never replaced by a machine.
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(r.shop.label().getString().equals("Workshop"), "Machine overrode the player's name");
        h.assertTrue(CoreActions.execute(r.owner, r.core, "room_name", CoreMenu.NONE, 0, 0, " ") != null, "A room still needs a name");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void refundNeedsSpaceEvenInCreative(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.owner.getAbilities().instabuild = true;
        var inv = r.owner.getInventory();
        var menu = r.owner.containerMenu;
        var small = AEItems.SPATIAL_2_CELL_COMPONENT;
        var large = AEItems.SPATIAL_128_CELL_COMPONENT;
        int limit = r.room.componentLimit();
        r.room.upgrades.set(0, small.stack(limit));
        for (int i = 0; i < inv.items.size(); i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        menu.setCarried(large.stack(2));
        r.denied(r.action(r.owner, "upgrade", 2, 1));
        r.denied(r.action(r.owner, "upgrade", 0, -1));
        h.assertTrue(ItemStack.matches(r.room.upgrades.get(0), small.stack(limit)) && r.room.upgrades.get(2).isEmpty()
                && ItemStack.matches(menu.getCarried(), large.stack(2)), "Full inventory lost a component on rejection");
        menu.setCarried(ItemStack.EMPTY);
        inv.setItem(0, large.stack());
        r.act("upgrade", 2, 1);
        h.assertTrue(ItemStack.matches(inv.getItem(0), small.stack()) && r.room.upgrades.get(0).getCount() == limit - 1
                && ItemStack.matches(r.room.upgrades.get(2), large.stack()), "Refund did not reuse the source slot");
        h.succeed();
    }

    /** The row of machines takes them from the mouse: one with the right button, and with the left one as many as there is room for. */
    @GameTest(template = "empty")
    public static void machinesFromTheMouse(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.owner.containerMenu = r.menu();
        r.owner.containerMenu.setCarried(new ItemStack(Items.FURNACE, 9));
        r.act("install", 0, 1);
        h.assertTrue(r.shop.machines.size() == 1 && r.owner.containerMenu.getCarried().getCount() == 8, "One at a time: " + r.shop.machines.size());
        r.denied(CoreActions.execute(r.owner, r.core, "install", r.shop.id, 0, 0, ""));
        h.assertTrue(r.shop.machines.size() == 4 && r.owner.containerMenu.getCarried().getCount() == 5, "All there is room for: " + r.shop.machines.size());
        r.owner.containerMenu.setCarried(new ItemStack(Items.COBBLESTONE, 3));
        r.denied(CoreActions.execute(r.owner, r.core, "install", r.shop.id, 0, 0, ""));
        h.assertTrue(r.owner.containerMenu.getCarried().getCount() == 3 && r.shop.machines.size() == 4, "That is no machine");
        r.owner.containerMenu.setCarried(ItemStack.EMPTY);
        while (!r.shop.machines.isEmpty()) {
            r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.getLast(), r.owner));
            r.level.removeBlock(r.top, false);
        }
        h.succeed();
    }

    /** They are drawn as slots, so players click them with a component in hand. */
    @GameTest(template = "empty")
    public static void componentsLikeASlot(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.owner.containerMenu;
        var in = r.room.upgrades;
        var small = AEItems.SPATIAL_2_CELL_COMPONENT;
        var medium = AEItems.SPATIAL_16_CELL_COMPONENT;
        menu.setCarried(medium.stack(5));
        r.act("component", 1, 1);
        h.assertTrue(in.get(1).getCount() == 1 && menu.getCarried().getCount() == 4, "The right button puts in one");
        r.act("component", 0, 0);
        h.assertTrue(in.get(0).isEmpty() && ItemStack.matches(in.get(1), medium.stack(5)) && menu.getCarried().isEmpty(), "The left button puts in all, each where it belongs");
        menu.setCarried(new ItemStack(Items.STONE));
        r.denied(r.action(r.owner, "component", 1, 0));
        r.denied(r.action(r.owner, "component", 3, 0));
        h.assertTrue(in.get(1).getCount() == 5 && menu.getCarried().is(Items.STONE), "A stone is none");

        menu.setCarried(ItemStack.EMPTY);
        r.act("component", 0, 0);
        for (int i = 0; i < 40; i++) r.shop.machines.add(new Machine(r.top, Direction.NORTH, ItemStack.EMPTY)); // They need three, along with the one that is built in.
        r.act("component", 1, 0);
        h.assertTrue(in.get(1).getCount() == 3 && ItemStack.matches(menu.getCarried(), medium.stack(2)), "An empty hand takes what can be spared: " + menu.getCarried());
        menu.setCarried(ItemStack.EMPTY);
        r.denied(r.action(r.owner, "component", 1, 0));
        r.shop.machines.clear();
        r.act("component", 1, 1);
        h.assertTrue(in.get(1).getCount() == 2 && menu.getCarried().getCount() == 1, "The right button takes one");

        in.set(0, small.stack(r.room.componentLimit()));
        in.set(1, ItemStack.EMPTY);
        menu.setCarried(medium.stack(2));
        r.act("component", 1, 0);
        h.assertTrue(in.get(0).getCount() == r.room.componentLimit() - 1 && in.get(1).getCount() == 1 && menu.getCarried().getCount() == 1
                && r.owner.getInventory().countItem(small.asItem()) == 1, "When all places are taken, one replaces a smaller one");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void providerGuardsCargoAndMetadata(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.owner.containerMenu;
        menu.setCarried(AEParts.PATTERN_PROVIDER.stack());
        r.denied(r.action(r.owner, "provider", 0, 1));
        ItemStack named = AEBlocks.PATTERN_PROVIDER.stack();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
        menu.setCarried(named.copy());
        r.denied(r.action(r.owner, "provider", 0, 1));
        h.assertTrue(ItemStack.matches(menu.getCarried(), named) && r.shop.providers == 0, "Provider metadata lost");
        menu.setCarried(AEBlocks.PATTERN_PROVIDER.stack());
        r.act("provider", 0, 1);
        var cargo = new GenericStack(AEItemKey.of(Items.DIAMOND), 1);
        var machine = new Machine(r.top, Direction.NORTH, ItemStack.EMPTY);
        machine.pending.add(cargo);
        r.shop.machines.add(machine);
        r.denied(r.action(r.owner, "provider", 0, -1));
        r.shop.remove(machine);
        r.denied(r.action(r.owner, "provider", 0, -1));
        h.assertTrue(r.shop.providers == 1 && r.shop.remainders.getFirst().equals(cargo), "Orphaned cargo");
        h.succeed();
    }

    private static Component name(AssetTests.Rig r, String op, int slot, int arg, String text, AEKey key) {
        return CoreActions.execute(r.owner, r.core, op, r.shop.id, slot, arg, text, key);
    }

    @GameTest(template = "empty")
    public static void supplyNamesAResourceAndNothingElse(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var menu = r.owner.containerMenu;
        var coal = AEItemKey.of(Items.COAL);
        var water = AEFluidKey.of(Fluids.WATER);
        r.denied(name(r, "supply", 0, 0, "", coal)); // No bus yet.
        menu.setCarried(AEParts.EXPORT_BUS.stack());
        r.act("bus", 0, 1);
        menu.setCarried(new ItemStack(Items.WATER_BUCKET));
        r.ok(name(r, "supply", 0, 0, "", coal));
        r.ok(name(r, "supply", 0, 3, "16", null));
        var rule = r.shop.supplies.getFirst();
        h.assertTrue(coal.equals(rule.key) && rule.amount == 16, "Not set: " + rule.key + " " + rule.amount);
        r.denied(name(r, "supply", 0, 0, "", null));
        r.denied(name(r, "supply", 9, 0, "", coal));
        r.denied(name(r, "supply", 0, 2, "", null)); // Needs a crafting card.
        for (String text : List.of("", "-1", "1.5", "9223372036854775808")) r.denied(name(r, "supply", 0, 3, text, null));
        h.assertTrue(coal.equals(rule.key) && rule.amount == 16 && rule.craft, "A refused edit changed something");
        // Sixteen coal must not turn into sixteen thousandths of a bucket.
        r.ok(name(r, "supply", 0, 0, "", water));
        h.assertTrue(water.equals(rule.key) && rule.amount == 0
                && ItemStack.matches(menu.getCarried(), new ItemStack(Items.WATER_BUCKET)), "Naming water used some up");
        r.act("supply", 0, 4);
        h.assertTrue(r.shop.supplies.getFirst().key == null, "Not cleared");
        h.succeed();
    }

    /** The same three as on AE2's own bus. */
    @GameTest(template = "empty")
    public static void whichSupplyComesNext(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.denied(r.action(r.owner, "schedule", 0, 1)); // No bus yet.
        r.owner.containerMenu.setCarried(AEParts.EXPORT_BUS.stack());
        r.act("bus", 0, 1);
        for (int wrong : new int[] {-1, 3, Integer.MIN_VALUE}) r.denied(r.action(r.owner, "schedule", 0, wrong));
        h.assertTrue(r.shop.schedule == SchedulingMode.DEFAULT, "They begin with " + r.shop.schedule);
        for (var mode : List.of(SchedulingMode.ROUNDROBIN, SchedulingMode.RANDOM, SchedulingMode.DEFAULT)) {
            r.act("schedule", 0, mode.ordinal());
            var page = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.SUPPLIES, r.shop.id, 0, 0);
            h.assertTrue(r.shop.schedule == mode && page.getInt("schedule") == mode.ordinal(), mode + " became " + r.shop.schedule + ", shown as " + page.getInt("schedule"));
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void limitsAreCheckedBeforeTheyAreKept(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var wheat = AEItemKey.of(Items.WHEAT);
        var water = AEFluidKey.of(Fluids.WATER);
        r.ok(name(r, "limit", 0, 0, "1000", wheat));
        r.ok(name(r, "limit", 8, 0, Long.toString(Long.MAX_VALUE), water));
        r.ok(name(r, "limit", 0, 0, "64", null)); // Only the amount changes.
        checkLimits(h, r.shop, wheat, water);
        for (int slot : new int[] {-1, 9, Integer.MIN_VALUE}) r.denied(name(r, "limit", slot, 0, "64", wheat));
        for (String text : List.of("", "-1", "1.5", "1e9", "x", "9223372036854775808")) {
            r.denied(name(r, "limit", 0, 0, text, wheat));
            r.denied(name(r, "limit", 0, 0, text, null));
        }
        r.denied(name(r, "limit", 1, 0, "64", null)); // Of what?
        checkLimits(h, r.shop, wheat, water);
        var lookup = r.level.registryAccess();
        checkLimits(h, RoomStore.read(RoomStore.get(r.level).save(new net.minecraft.nbt.CompoundTag(), lookup), lookup)
                .byId(r.room.id).workshops.getFirst(), wheat, water);
        r.ok(name(r, "limit", 0, 0, "0", null));
        r.ok(name(r, "limit", 0, 0, "0", null)); // Clicking twice is no mistake.
        h.assertTrue(r.shop.limits.getFirst().key == null && r.shop.limits.getFirst().amount == 0
                && water.equals(r.shop.limits.getLast().key), "Zero must clear exactly this one");
        h.succeed();
    }

    private static void checkLimits(GameTestHelper h, Workshop w, AEKey first, AEKey last) {
        h.assertTrue(first.equals(w.limits.getFirst().key) && w.limits.getFirst().amount == 64
                && last.equals(w.limits.getLast().key) && w.limits.getLast().amount == Long.MAX_VALUE
                && w.limits.stream().filter(limit -> limit.key != null).count() == 2, "Wrong limits");
    }

    private static CoreMenu patternTab(AssetTests.Rig r) {
        // The menu opens on its first workshop's patterns, as it does for a player.
        var menu = r.menu();
        menu.broadcastChanges();
        r.owner.tickCount += 20;
        menu.broadcastChanges();
        r.h.assertTrue(menu.view.getString("tab").equals("PATTERNS"), "Menu did not open on patterns");
        return menu;
    }

    @GameTest(template = "empty")
    public static void reopeningReturnsToTheLastWorkshopAndTab(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.ok(CoreActions.execute(r.owner, r.core, "create", CoreMenu.NONE, 0, 0, ""));
        var second = r.room.workshops.getLast();
        r.room.visit(r.owner).tab = CoreMenu.Tab.SUPPLIES;
        r.room.visit(r.owner).workshop = second.id;
        var view = reopen(r);
        h.assertTrue(view.getString("tab").equals("SUPPLIES") && view.getCompound("selected").getUUID("id").equals(second.id),
                "Did not continue where the owner left: " + view);
        r.ok(CoreActions.execute(r.owner, r.core, "delete", second.id, 0, 0, ""));
        view = reopen(r);
        h.assertTrue(view.getCompound("selected").getUUID("id").equals(r.shop.id) && r.room.visit(r.owner).workshop.equals(r.shop.id),
                "A removed workshop was still remembered: " + view);
        h.succeed();
    }

    private static net.minecraft.nbt.CompoundTag reopen(AssetTests.Rig r) {
        r.owner.containerMenu = r.owner.inventoryMenu;
        var menu = r.menu();
        menu.broadcastChanges();
        r.owner.tickCount += 20;
        menu.broadcastChanges();
        return menu.view;
    }

    @GameTest(template = "empty")
    public static void shiftInstallsOneProviderFromTheClickedStack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        var provider = AEBlocks.PATTERN_PROVIDER.asItem();
        inv.setItem(9, new ItemStack(provider, 3));
        inv.setItem(20, new ItemStack(provider, 2));
        var menu = patternTab(r);
        menu.clicked(11, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.providers == 1 && r.shop.patterns.size() == 9 && inv.getItem(9).getCount() == 3
                && inv.getItem(20).getCount() == 1, "Shift did not install exactly one from the clicked stack");
        menu.clicked(11, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.providers == 2 && inv.getItem(20).isEmpty(), "Last provider not consumed");
        ItemStack named = new ItemStack(provider, 2);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
        inv.setItem(20, named.copy());
        menu.clicked(11, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.providers == 2 && ItemStack.matches(named, inv.getItem(20)), "Modified provider was used or moved");
        inv.setItem(20, AEParts.PATTERN_PROVIDER.stack(2));
        menu.clicked(11, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.providers == 2 && inv.getItem(20).getCount() == 2, "A flat provider was used or moved");
        r.shop.resize(256);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.providers == 256 && inv.getItem(9).getCount() == 3, "Provider limit bypassed");
        h.succeed();
    }

    /** The screen opens on the page that was shown last. Whichever that is, a pattern can only be meant for the slots of the workshop. */
    @GameTest(template = "empty")
    public static void patternsGoInFromEveryPage(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        r.shop.resize(1);
        var menu = patternTab(r);
        int in = 0;
        for (var bus : new ItemStack[] {ItemStack.EMPTY, AEParts.EXPORT_BUS.stack()}) {
            r.shop.bus = bus;
            for (var from : new CoreMenu.Tab[] {CoreMenu.Tab.PATTERNS, CoreMenu.Tab.FACES, CoreMenu.Tab.SUPPLIES}) {
                tab(r, menu, from);
                inv.setItem(9, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                        List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1))));
                menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
                h.assertTrue(!r.shop.patterns.get(in++).isEmpty() && inv.isEmpty(), "From " + from + " it went elsewhere: " + inv.items);
                h.assertTrue(menu.view.getString("tab").equals("PATTERNS"), "It does not show: " + menu.view);
            }
        }
        h.succeed();
    }

    /** Without machines there is nothing in the way: patterns, providers and the bus come back, all of them or none. */
    @GameTest(template = "empty")
    public static void removingAWorkshopHandsItsPartsBack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        var pattern = PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)));
        r.shop.resize(65);
        r.shop.patterns.set(580, pattern.copy());
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        for (int slot = 0; slot < 33; slot++) inv.setItem(slot, new ItemStack(Items.STONE, 64));
        h.assertTrue(CoreActions.execute(r.owner, r.core, "delete", r.shop.id, 0, 0, "") != null && r.shop.providers == 65 && inv.countItem(Items.STONE) == 33 * 64
                && r.room.workshops.contains(r.shop) && inv.countItem(AEBlocks.PATTERN_PROVIDER.asItem()) == 0, "Three free slots are not enough for that");
        inv.setItem(0, ItemStack.EMPTY);
        r.ok(CoreActions.execute(r.owner, r.core, "delete", r.shop.id, 0, 0, ""));
        h.assertTrue(r.room.workshops.isEmpty() && inv.countItem(AEBlocks.PATTERN_PROVIDER.asItem()) == 65 && inv.countItem(AEParts.EXPORT_BUS.asItem()) == 1
                && inv.countItem(pattern.getItem()) == 1, "Something got lost: " + inv.items);
        h.succeed();
    }

    /** One bus is all a workshop takes. It shows where it is used, whatever page it was clicked from. */
    @GameTest(template = "empty")
    public static void shiftInstallsTheExportBus(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        inv.setItem(9, AEParts.EXPORT_BUS.stack(3));
        var menu = patternTab(r);
        for (var from : new CoreMenu.Tab[] {CoreMenu.Tab.PATTERNS, CoreMenu.Tab.FACES, CoreMenu.Tab.SUPPLIES}) {
            tab(r, menu, from);
            for (int click = 0; click < 2; click++) {
                menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
                h.assertTrue(r.shop.bus.is(AEParts.EXPORT_BUS.asItem()) && r.shop.bus.getCount() == 1 && inv.getItem(9).getCount() == 2,
                        "Click " + click + " on " + from + " left " + inv.getItem(9) + " and installed " + r.shop.bus);
                h.assertTrue(menu.view.getString("tab").equals("SUPPLIES") && menu.view.getBoolean("bus"), "It does not show: " + menu.view);
            }
            r.act("bus", 0, -1);
            h.assertTrue(r.shop.bus.isEmpty() && inv.countItem(AEParts.EXPORT_BUS.asItem()) == 3, "One got lost: " + inv.countItem(AEParts.EXPORT_BUS.asItem()));
        }
        h.succeed();
    }

    /** Dragged onto another workshop. The machine stays where it is, and what is in line for it is still meant for it. */
    @GameTest(template = "empty")
    public static void machinesChangeHands(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.ok(CoreActions.execute(r.owner, r.core, "create", CoreMenu.NONE, 0, 0, ""));
        var other = r.room.workshops.getLast();
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var machine = r.upload();
        var place = machine.pos;
        machine.pending.add(new GenericStack(AEItemKey.of(Items.RAW_IRON), 3));
        String id = machine.id.toString();
        r.denied(CoreActions.execute(r.owner, r.core, "adopt", other.id, 0, 0, UUID.randomUUID().toString()));
        r.denied(CoreActions.execute(r.owner, r.core, "adopt", UUID.randomUUID(), 0, 0, id));
        r.ok(CoreActions.execute(r.owner, r.core, "adopt", r.shop.id, 0, 0, id));
        h.assertTrue(r.shop.machines.equals(List.of(machine)) && machine.pending.size() == 1, "Moved to where it was");
        r.ok(CoreActions.execute(r.owner, r.core, "adopt", other.id, 0, 0, id));
        h.assertTrue(r.shop.machines.isEmpty() && other.machines.equals(List.of(machine)) && machine.pos.equals(place), "Did not change hands");
        h.assertTrue(machine.pending.equals(List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 3))) && r.shop.remainders.isEmpty(),
                "Half a batch stays behind: " + machine.pending + r.shop.remainders);
        h.assertTrue(other.label().equals(new ItemStack(Items.FURNACE).getHoverName()), "The new workshop is called " + other.label());
        // The sides it worked with go to a workshop that has none of its own yet.
        r.ok(CoreActions.execute(r.owner, r.core, "create", CoreMenu.NONE, 0, 0, ""));
        var fresh = r.room.workshops.getLast();
        other.faces[3] = 67;
        r.ok(CoreActions.execute(r.owner, r.core, "adopt", fresh.id, 0, 0, id));
        h.assertTrue(fresh.faces[3] == 67 && other.faces[3] == 67, "The fresh workshop has " + fresh.faces[3]);
        fresh.faces[0] = 65;
        r.shop.faces[1] = 66;
        r.ok(CoreActions.execute(r.owner, r.core, "adopt", r.shop.id, 0, 0, id));
        h.assertTrue(r.shop.faces[0] == 64 && r.shop.faces[1] == 66 && r.shop.faces[3] != 67, "Overwrote what the player has set");
        r.ok(MachineMover.withdraw(r.core, r.shop, machine, r.owner));
        h.succeed();
    }

    /** With the block all the machines seem to be gone. Dug up in creative there is not even a core to pick up. */
    @GameTest(template = "empty")
    public static void whoeverDigsTheCoreIsToldThatNothingIsLost(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var heard = new ArrayList<Component>();
        var user = new FakePlayer(r.level, r.owner.getGameProfile()) {
            @Override public void displayClientMessage(Component message, boolean above) { heard.add(message); }
        };
        user.setPos(r.owner.position());
        var at = r.core.getBlockPos();
        var state = r.level.getBlockState(at);
        state.getBlock().playerWillDestroy(r.level, at, state, user);
        h.assertTrue(heard.isEmpty(), "An empty one is nothing to worry about: " + heard);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var machine = r.upload();
        for (var mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) {
            user.gameMode.changeGameModeForPlayer(mode);
            state.getBlock().playerWillDestroy(r.level, at, state, user);
        }
        h.assertTrue(heard.equals(List.of(AppliedWorkshops.message("core_dug"), AppliedWorkshops.message("core_gone"))), "Heard " + heard);
        r.withdraw(machine);
        h.succeed();
    }

    /** The terminal shows it by the machine that does the work, like a provider next to one. */
    @GameTest(template = "empty")
    public static void terminalsShowTheMachine(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var row = new WorkshopPatternRow(r.core, r.shop, false, 0);
        h.assertTrue(AEItemKey.of(AppliedWorkshops.CORE.get()).equals(row.getTerminalGroup().icon()), "Without a machine: " + row.getTerminalGroup());
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var machine = r.upload();
        h.assertTrue(AEItemKey.of(Items.FURNACE).equals(row.getTerminalGroup().icon()), "With a furnace: " + row.getTerminalGroup());
        row.destroy();
        r.withdraw(machine);
        h.succeed();
    }

    /** As many of the clicked ones as there is room for, on the page that shows them as well. With all places taken, one replaces a smaller one. */
    @GameTest(template = "empty")
    public static void shiftAddsAStackOfComponents(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        ItemStack small = AEItems.SPATIAL_2_CELL_COMPONENT.stack(), large = AEItems.SPATIAL_128_CELL_COMPONENT.stack();
        inv.setItem(9, small.copyWithCount(40));
        inv.setItem(20, small.copyWithCount(40));
        inv.setItem(21, large.copyWithCount(5));
        var menu = patternTab(r);
        int row = 0;
        for (int[] step : new int[][] {{11, 40, 0, 40, 0, 5}, {0, 64, 0, 16, 0, 5}, {0, 64, 0, 16, 0, 5}, {12, 63, 1, 17, 0, 4}}) {
            if (row++ == 1) tab(r, menu, CoreMenu.Tab.UPGRADES);
            menu.clicked(step[0], 0, ClickType.QUICK_MOVE, r.owner);
            var now = List.of(r.room.upgrades.get(0).getCount(), r.room.upgrades.get(2).getCount(),
                    inv.getItem(9).getCount(), inv.getItem(20).getCount(), inv.getItem(21).getCount());
            h.assertTrue(now.equals(List.of(step[1], step[2], step[3], step[4], step[5])), "Click " + row + " left " + now);
        }
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        tab(r, menu, CoreMenu.Tab.SUPPLIES);
        menu.clicked(12, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.room.upgrades.get(2).getCount() == 2 && inv.getItem(21).getCount() == 3, "Not from the supply page: " + inv.getItem(21));
        h.succeed();
    }

    /** Whatever goes into a workshop goes in from the page about its sides as well, and then shows. Machines all at once, but only one chest. */
    @GameTest(template = "empty")
    public static void shiftTakesAWholeStack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        int free = r.room.capacity();
        inv.setItem(9, new ItemStack(Items.FURNACE, 64));
        inv.setItem(10, new ItemStack(Items.BARREL, 5));
        inv.setItem(11, new ItemStack(Items.FURNACE, 64));
        var menu = patternTab(r);
        tab(r, menu, CoreMenu.Tab.FACES);
        long start = System.nanoTime();
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        long took = (System.nanoTime() - start) / 1_000_000;
        h.assertTrue(r.shop.machines.size() == 64 && inv.getItem(9).isEmpty() && menu.view.getString("tab").equals("PATTERNS"), "Stored " + r.shop.machines.size());
        com.mojang.logging.LogUtils.getLogger().info("64 machines took {} ms", took);
        menu.clicked(1, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 65 && inv.getItem(10).getCount() == 4, "More than one barrel");
        menu.clicked(2, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == free && inv.getItem(11).getCount() == 64 - (free - 65), "Left " + inv.getItem(11));
        h.succeed();
    }

    private static void tab(AssetTests.Rig r, CoreMenu menu, CoreMenu.Tab tab) {
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "view", r.shop.id, 0, tab.ordinal(), "", null));
        r.h.assertTrue(menu.view.getString("tab").equals(tab.name()), "Did not open " + tab);
    }

    @GameTest(template = "empty")
    public static void shiftFillsTheFirstFreePatternSlot(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        var stone = List.of(new GenericStack(AEItemKey.of(Items.STONE), 1));
        var pattern = PatternDetailsHelper.encodeProcessingPattern(stone, stone);
        inv.setItem(9, pattern.copy());
        var menu = patternTab(r);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(ItemStack.matches(pattern, inv.getItem(9)) && r.shop.patterns.isEmpty(), "Pattern left without a slot");
        give(r);
        r.act("provider", 0, 1);
        r.shop.patterns.set(0, pattern.copy());
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(inv.getItem(9).isEmpty() && ItemStack.matches(pattern, r.shop.patterns.get(1))
                && r.shop.patterns.stream().filter(s -> !s.isEmpty()).count() == 2, "Wrong slot filled");
        for (int i = 0; i < 9; i++) r.shop.patterns.set(i, pattern.copy());
        inv.setItem(9, pattern.copy());
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(ItemStack.matches(pattern, inv.getItem(9)), "Full workshop swallowed or moved a pattern");
        r.shop.patterns.set(4, ItemStack.EMPTY);
        var broken = AEItems.PROCESSING_PATTERN.stack();
        inv.setItem(9, broken.copy());
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(ItemStack.matches(broken, inv.getItem(9)) && r.shop.patterns.get(4).isEmpty(), "Invalid pattern accepted");
        var recipe = r.level.getRecipeManager().getRecipeFor(RecipeType.STONECUTTING, new SingleRecipeInput(new ItemStack(Items.STONE)), r.level).orElseThrow();
        var cut = PatternDetailsHelper.encodeStonecuttingPattern(recipe, AEItemKey.of(Items.STONE),
                AEItemKey.of(recipe.value().getResultItem(r.level.registryAccess())), false);
        for (var stack : List.of(broken, cut, pattern.copyWithCount(2))) {
            menu.setCarried(stack.copy());
            h.assertTrue(AppliedWorkshops.message(stack == cut ? "crafting_pattern" : "pattern_needed")
                    .equals(CoreActions.execute(r.owner, r.core, "pattern", r.shop.id, 4, 0, "")), "Wrong reason for " + stack);
            h.assertTrue(ItemStack.matches(stack, menu.getCarried()) && r.shop.patterns.get(4).isEmpty(), "Took " + stack);
        }
        menu.setCarried(ItemStack.EMPTY);
        h.succeed();
    }

    /** Also runs with AE2 alone. How each mod's machines arrive is up to InstallTests. */
    @GameTest(template = "empty")
    public static void shiftInstallsFromTheClickedStack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        inv.setItem(9, new ItemStack(Items.FURNACE));
        inv.setItem(18, new ItemStack(Items.FURNACE, 2));
        var full = new ItemStack(Items.BARREL);
        full.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 37))));
        inv.setItem(20, full);
        var menu = patternTab(r);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 1 && inv.getItem(9).isEmpty() && inv.countItem(Items.FURNACE) == 2,
                "Shift did not install exactly this furnace: " + r.shop.machines.size() + ", " + inv.items);
        menu.clicked(11, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 2 && inv.getItem(20).isEmpty(), "Last barrel not consumed");
        var barrel = r.shop.machines.getLast();
        var shown = menu.view.getList("machines", 10);
        h.assertTrue(shown.size() == 2 && shown.getCompound(1).getUUID("id").equals(barrel.id), "New machine not shown: " + shown);
        h.assertTrue(((net.minecraft.world.Container) r.storage.getBlockEntity(barrel.pos)).countItem(Items.DIAMOND) == 37, "Contents lost");
        r.ok(MachineMover.withdraw(r.core, r.shop, barrel, r.owner));
        h.assertTrue(((net.minecraft.world.Container) r.level.getBlockEntity(r.top)).countItem(Items.DIAMOND) == 37, "Barrel came back empty");
        // Not free in creative either, or its contents could be multiplied.
        r.owner.getAbilities().instabuild = true;
        menu.clicked(9, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 3 && inv.countItem(Items.FURNACE) == 0, "Creative install");
        // Where it could be something to supply this stays an ordinary inventory. One more of the same machine is not.
        inv.setItem(9, new ItemStack(Items.HOPPER));
        inv.setItem(10, new ItemStack(Items.FURNACE));
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        r.room.visit(r.owner).tab = CoreMenu.Tab.SUPPLIES;
        reopen(r);
        r.menu().clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 3 && inv.getItem(0).is(Items.HOPPER), "Installed from another tab");
        r.menu().clicked(1, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 4 && inv.countItem(Items.FURNACE) == 0, "Not installed: " + inv.items);
        r.shop.bus = ItemStack.EMPTY; // No slots that could name it.
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        r.room.visit(r.owner).tab = CoreMenu.Tab.SUPPLIES;
        reopen(r);
        r.menu().clicked(27, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(r.shop.machines.size() == 5 && inv.countItem(Items.HOPPER) == 0, "Not installed, although nothing else could be meant");
        h.succeed();
    }

    /** Shift-click one machine, then shift-click "+": two clicks for all of them, wherever they are. */
    @GameTest(template = "empty")
    public static void theOthersFollow(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        inv.setItem(9, new ItemStack(Items.FURNACE));
        inv.setItem(20, new ItemStack(Items.FURNACE, 3));
        patternTab(r).clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        r.ok(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 0, r.shop.machines.getLast().id.toString()));
        h.assertTrue(r.shop.machines.size() == 4 && inv.countItem(Items.FURNACE) == 0, "Installed " + r.shop.machines.size() + ", left " + inv.items);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void refusedMachinesStayInTheInventory(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var locked = new ItemStack(Items.CHEST, 2);
        locked.set(DataComponents.LOCK, new net.minecraft.world.LockCode("key"));
        var wet = new ItemStack(Items.CHEST, 2);
        wet.set(DataComponents.BLOCK_STATE, net.minecraft.world.item.component.BlockItemStateProperties.EMPTY
                .with(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true));
        var core = AppliedWorkshops.CORE.get();
        r.ok(r.install(new ItemStack(Items.FURNACE)));
        refused(r, new ItemStack(Items.RED_BED), "multiblock");
        refused(r, locked, "locked");
        refused(r, wet, "waterlogged");
        refused(r, new ItemStack(core), "stays_outside", core.getName());
        refused(r, new ItemStack(Items.RED_BANNER, 2), "needs_neighbors");
        // Without a network these would take in material and keep it.
        for (var idle : List.of(AEBlocks.INTERFACE, AEBlocks.PATTERN_PROVIDER)) refused(r, idle.stack(2), "network_needed");
        refused(r, AEBlocks.MOLECULAR_ASSEMBLER.stack(2), "crafting_outside");
        for (var works : List.of(AEBlocks.INSCRIBER, AEBlocks.CHARGER)) {
            r.ok(r.install(works.stack()));
            r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.getLast(), r.owner));
            r.level.removeBlock(r.top, false);
        }
        for (int free = r.room.capacity() - 1; free > 0; free--) r.ok(r.install(new ItemStack(Items.FURNACE)));
        refused(r, new ItemStack(Items.FURNACE, 2), "bays_full");
        h.succeed();
    }

    /** As if it were put above the core first. Some mods act when they are asked, so the item has to be there once more. */
    @GameTest(template = "empty")
    public static void shiftInstallAsksWhoeverGuardsTheCore(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        r.ok(r.install(new ItemStack(Items.FURNACE)));
        Consumer<BlockEvent.EntityPlaceEvent> guard = event -> {
            if (event.getEntity() != r.owner) return;
            h.assertTrue(event.getLevel() == r.level && event.getPos().equals(r.top), "Asked about " + event.getPos());
            if (inv.getItem(9).is(Items.FURNACE)) event.setCanceled(true);
            else inv.setItem(9, ItemStack.EMPTY);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, guard);
        try {
            refused(r, new ItemStack(Items.FURNACE, 2), "protected");
            refused(r, new ItemStack(Items.BARREL, 2), "changed");
            inv.setItem(inv.selected, new ItemStack(Items.CHEST, 2)); // The hand is empty while others are asked.
            patternTab(r).clicked(27 + inv.selected, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(r.room.used() == 2 && ItemStack.matches(inv.getSelected(), new ItemStack(Items.CHEST, 1)), "Nobody minded, but " + inv.getSelected());
        } finally {
            NeoForge.EVENT_BUS.unregister(guard);
        }
        h.succeed();
    }

    /** The other half of a refused machine may drop as an item. Beside another machine that would end up in the network. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void refusedMachinesLeaveNoDropsBehind(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.ok(r.install(new ItemStack(Items.FURNACE)));
        BlockPos other = r.shop.machines.getFirst().pos;
        Consumer<PlayLevelSoundEvent.AtPosition> half = event -> {
            BlockPos bay = BlockPos.containing(event.getPosition());
            if (event.getLevel() != r.storage || bay.distManhattan(other) > 4) return;
            BlockPos beside = bay.relative(Direction.getNearest(Vec3.atLowerCornerOf(other.subtract(bay))));
            r.storage.setBlockAndUpdate(beside, Blocks.STONE.defaultBlockState());
            Block.popResource(r.storage, beside, new ItemStack(Items.FURNACE));
        };
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.storage.isPositionEntityTicking(other), "Its chunk does not run yet")).thenExecute(() -> {
            NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, half);
            try {
                refused(r, new ItemStack(Items.FURNACE), "multiblock");
            } finally {
                NeoForge.EVENT_BUS.unregister(half);
            }
        }).thenIdle(25).thenExecute(() -> h.assertTrue(r.shop.remainders.isEmpty(), "Kept the item and got " + r.shop.remainders)).thenSucceed();
    }

    private static void refused(AssetTests.Rig r, ItemStack stack, String reason, Object... args) {
        var before = stack.copy();
        int machines = r.room.used();
        var bay = AssetTests.nextBay(r);
        var answer = r.install(stack);
        r.h.assertTrue(AppliedWorkshops.message(reason, args).equals(answer), "Expected " + reason + ", got " + answer);
        r.h.assertTrue(ItemStack.matches(before, stack) && r.room.used() == machines && bay.equals(AssetTests.nextBay(r)), reason + " left traces");
    }

    @GameTest(template = "empty")
    public static void removingAProviderReturnsItsPatterns(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        var provider = AEBlocks.PATTERN_PROVIDER.asItem();
        var stone = List.of(new GenericStack(AEItemKey.of(Items.STONE), 1));
        var pattern = PatternDetailsHelper.encodeProcessingPattern(stone, stone);
        var named = pattern.copy();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
        r.shop.resize(2);
        for (int i = 9; i < 18; i++) r.shop.patterns.set(i, (i == 13 ? named : pattern).copy());
        r.shop.patterns.set(0, pattern.copy());
        // Encoded patterns do not stack, so nine of them and the provider need ten places.
        for (int i = 0; i < 27; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
        h.assertTrue(AppliedWorkshops.message("inventory_full").equals(r.action(r.owner, "provider", 0, -1)), "Nine places for ten things");
        h.assertTrue(r.shop.providers == 2 && r.shop.patterns.stream().filter(s -> !s.isEmpty()).count() == 10
                && inv.items.stream().filter(ItemStack::isEmpty).count() == 9, "Refusal moved something");
        inv.setItem(26, ItemStack.EMPTY);
        r.act("provider", 0, -1);
        h.assertTrue(r.shop.providers == 1 && r.shop.patterns.size() == 9 && inv.countItem(provider) == 1
                && inv.countItem(pattern.getItem()) == 9 && inv.items.stream().anyMatch(s -> ItemStack.matches(s, named))
                && inv.countItem(Items.STONE) == 26 * 64, "Row not returned: " + inv.items);
        // One place is enough when the provider joins others.
        for (int i = 27; i < 36; i++) if (!inv.getItem(i).is(provider)) inv.setItem(i, ItemStack.EMPTY);
        for (int i = 0; i < 36; i++) if (inv.getItem(i).isEmpty()) inv.setItem(i, new ItemStack(Items.STONE, 64));
        int at = java.util.stream.IntStream.range(0, 36).filter(i -> !inv.getItem(i).is(Items.STONE) && !inv.getItem(i).is(provider)).findFirst().orElse(5);
        inv.setItem(at, ItemStack.EMPTY);
        r.act("provider", 0, -1);
        h.assertTrue(r.shop.providers == 0 && r.shop.patterns.isEmpty() && inv.countItem(provider) == 2, "Last row not returned: " + inv.items);
        // The second click of a double-click arrives after the last provider has left.
        r.act("provider", 0, -1);
        h.assertTrue(r.shop.providers == 0 && inv.countItem(provider) == 2, "Provider from nowhere");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shiftOnAnEmptyPatternSlotDoesNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.shop.resize(1);
        r.act("pattern", 4, 1);
        h.assertTrue(r.owner.getInventory().isEmpty() && r.shop.patterns.stream().allMatch(ItemStack::isEmpty), "Something moved");
        h.succeed();
    }

    /** On a server, the next click often leaves before the answer to the last one is back. It still means what the player saw. */
    @GameTest(template = "empty")
    public static void quickClicksOnPatterns(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inv = r.owner.getInventory();
        r.shop.resize(1);
        for (int i = 0; i < 4; i++) {
            var made = List.of(new GenericStack(AEItemKey.of(Items.STONE), i + 1));
            r.shop.patterns.set(i, PatternDetailsHelper.encodeProcessingPattern(made, made));
        }
        var menu = patternTab(r);
        r.owner.tickCount += 20;
        menu.broadcastChanges();
        long seen = menu.view.getLong("revision");
        var all = List.copyOf(r.shop.patterns);
        for (int slot : new int[] {0, 2, 1}) click(r, menu, slot, seen);
        h.assertTrue(r.shop.patterns.stream().filter(s -> !s.isEmpty()).toList().equals(all.subList(3, 4)) && inv.contains(all.get(0))
                && inv.contains(all.get(1)) && inv.contains(all.get(2)), "Quick clicks were dropped: " + r.shop.patterns);
        // Something else is there now: nobody meant to take that.
        r.shop.patterns.set(0, all.get(3).copy());
        r.owner.tickCount += 20;
        menu.broadcastChanges();
        click(r, menu, 0, seen);
        h.assertTrue(!r.shop.patterns.get(0).isEmpty(), "Took a pattern the player never saw");
        click(r, menu, 0, menu.view.getLong("revision"));
        h.assertTrue(r.shop.patterns.get(0).isEmpty(), "Refused what the player did see");
        h.succeed();
    }

    private static void click(AssetTests.Rig r, CoreMenu menu, int slot, long seen) {
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "pattern", r.shop.id, slot, 1, Long.toString(seen), null));
    }

    private static void give(AssetTests.Rig r) {
        r.owner.getInventory().setItem(30, AEBlocks.PATTERN_PROVIDER.stack());
    }

    @GameTest(template = "empty")
    public static void sidesAreSetNotFlipped(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        int[] original = r.shop.faces.clone();
        for (int side = 0; side < 6; side++) {
            for (int kind = 0; kind < 4; kind++) {
                for (int mode = 0; mode < (kind == 3 ? 2 : 4); mode++) {
                    int[] expected = r.shop.faces.clone();
                    expected[side] = expected[side] & ~(kind == 3 ? 64 : 3 << kind * 2) | mode << kind * 2;
                    r.act("face", side, kind * 4 + mode);
                    r.act("face", side, kind * 4 + mode); // Repeating a click must change nothing.
                    h.assertTrue(Arrays.equals(expected, r.shop.faces), "Wrong sides for " + side + "/" + kind + "/" + mode);
                }
            }
        }
        int[] before = r.shop.faces.clone();
        for (int arg : new int[] {-1, 14, 15, 16, 64}) r.denied(r.action(r.owner, "face", 0, arg));
        r.denied(r.action(r.owner, "face", 6, 0));
        r.denied(r.action(r.owner, "face", -1, 0));
        for (int arg : new int[] {-1, 4}) r.denied(r.action(r.owner, "faces", 0, arg));
        h.assertTrue(Arrays.equals(before, r.shop.faces), "Rejected request changed sides");
        r.act("faces", 0, 1);
        for (int i = 0; i < 6; i++) {
            h.assertTrue(r.shop.faces[i] == (before[i] & ~12 | original[i] & 12), "Reset touched another resource");
        }
        for (int kind = 0; kind < 4; kind++) r.act("faces", 0, kind);
        h.assertTrue(Arrays.equals(original, r.shop.faces), "Defaults not restored");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void sidePreviewShowsTheStoredMachine(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var empty = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.FACES, r.shop.id, 0, 0);
        h.assertTrue(!empty.contains("state") && !empty.contains("open"), "Preview without a machine");
        r.barrel();
        var machine = r.upload();
        var view = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.FACES, r.shop.id, 0, 0);
        var state = NbtUtils.readBlockState(h.getLevel().holderLookup(Registries.BLOCK), view.getCompound("state"));
        h.assertTrue(state == r.storage.getBlockState(machine.pos) && state.is(Blocks.BARREL), "Wrong preview state");
        h.assertTrue(view.getIntArray("sides")[0] == machine.side(0).ordinal()
                && Arrays.equals(view.getIntArray("open"), new int[] {3, 3, 3, 3, 3, 3}), "Wrong sides or ports");
        h.succeed();
    }

    /** Whatever page is open. The one with the components is one of them. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void theBusGoesInFromAnyPage(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        for (var page : CoreMenu.Tab.values()) {
            if (page == CoreMenu.Tab.RECOVERY) continue; // That is about another room.
            r.shop.bus = ItemStack.EMPTY;
            var menu = r.menu();
            menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "view", r.shop.id, 0, page.ordinal(), "", null));
            r.owner.getInventory().setItem(9, AEParts.EXPORT_BUS.stack());
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(!r.shop.bus.isEmpty() && r.owner.getInventory().countItem(AEParts.EXPORT_BUS.asItem()) == 0, "Not from the page " + page);
            r.owner.containerMenu = r.owner.inventoryMenu;
        }
        h.succeed();
    }
}
