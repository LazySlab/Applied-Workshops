package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import cy.jdkdigital.productivelib.common.block.entity.UpgradeableBlockEntity;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Upgrades go straight into machines that are in a core, as if their own screen was open. What does not fit stays with the player. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class UpgradeTests {
    /** A machine, what it takes, and how many of that. */
    private static final String[][] KINDS = {{"ae2:inscriber", "ae2:speed_card", "4"}, {"mekanism:enrichment_chamber", "mekanism:upgrade_speed", "8"},
            {"mekanism:basic_smelting_factory", "mekanism:upgrade_energy", "8"},
            {"industrialforegoing:dissolution_chamber", "industrialforegoing:speed_addon_1", "1"}, {"enderio:sag_mill", "enderio:basic_capacitor", "1"},
            {"ironfurnaces:iron_furnace", "ironfurnaces:augment_speed", "1"},
            {"productivebees:heated_centrifuge", "productivebees:upgrade_time", "4"}, {"mysticalagriculture:seed_reprocessor", "mysticalagriculture:inferium_upgrade", "1"}};

    private static Block block(String id) { return BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No block " + id)); }
    private static Item item(String id) { return BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No item " + id)); }

    private static void put(ServerLevel level, BlockPos pos, String id) {
        level.setBlockAndUpdate(pos, block(id).defaultBlockState());
    }
    private static Machine store(AssetTests.Rig r, String id) {
        put(r.level, r.top, id);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        return r.shop.machines.get(r.shop.machines.size() - 1);
    }
    private static int inside(AssetTests.Rig r, ServerLevel level, BlockPos pos, Item item) { return inside(level, pos, new ItemStack(item)); }
    private static int inside(ServerLevel level, BlockPos pos, ItemStack one) {
        return Math.toIntExact(MachineContents.inside(level.getBlockEntity(pos)).getOrDefault(AEItemKey.of(one), 0L));
    }
    /** The addons of Industrial Foregoing are only worth something once somebody has made them. */
    private static ItemStack made(AssetTests.Rig r, Item item, int count) {
        var stack = new ItemStack(item, count);
        item.onCraftedBy(stack, r.level, r.owner);
        return stack;
    }
    private static void shiftClick(AssetTests.Rig r) { r.menu().clicked(0, 0, ClickType.QUICK_MOVE, r.owner); } // The first slot of the inventory.
    private static Component click(AssetTests.Rig r, Machine m, int button) {
        return CoreActions.execute(r.owner, r.core, "improve", r.shop.id, 0, button, m.id.toString());
    }

    @GameTest(template = "empty")
    public static void shiftClickSharesThemOut(GameTestHelper h) {
        for (String[] kind : KINDS) {
            if (!ModList.get().isLoaded(kind[0].substring(0, kind[0].indexOf(':')))) continue;
            var r = new AssetTests.Rig(h);
            var plain = store(r, "minecraft:furnace");
            var first = store(r, kind[0]);
            var second = store(r, kind[0]);
            Item upgrade = item(kind[1]);
            var single = made(r, upgrade, 1);
            int most = Integer.parseInt(kind[2]), left = 2 * most + 3;
            var inv = r.owner.getInventory();
            r.menu().broadcastChanges();
            for (int given = 0; left > 0; ) {
                int stack = Math.min(left, new ItemStack(upgrade).getMaxStackSize());
                inv.setItem(9, made(r, upgrade, stack));
                shiftClick(r);
                int one = inside(r.storage, first.pos, single), two = inside(r.storage, second.pos, single), kept = inv.countItem(upgrade);
                h.assertTrue(one + two + kept == given + stack, "Of " + (given + stack) + " " + kind[1] + " there are " + one + " and " + two + " installed and " + kept + " left");
                h.assertTrue(Math.abs(one - two) <= 1 && one + two == Math.min(given + stack, 2 * most), kind[0] + " got " + one + " and " + two);
                h.assertTrue(inv.getItem(9).getCount() == kept, "The rest is not where it was");
                for (var m : r.shop.machines) { // Only as long as one more goes in is the player told how.
                    int has = m == first ? one : m == second ? two : most;
                    h.assertTrue(MachineCopy.improves(r.storage, m, List.of(single)) == has < most, "With " + has + " of " + most + " it is wrong about " + kind[1]);
                }
                given = one + two;
                left -= stack;
                inv.clearContent();
            }
            h.assertTrue(inside(r.storage, plain.pos, single) == 0, "A furnace took " + kind[1]);
            h.assertTrue(AppliedWorkshops.message("upgrade_none").equals(MachineCopy.improve(r.owner, r.shop.machines, single.copy(), 1)), "Full ones take more " + kind[1]);
            // Outside again they are still in there.
            r.level.removeBlock(r.top, false);
            r.ok(MachineMover.withdraw(r.core, r.shop, first, r.owner));
            h.assertTrue(inside(r.level, r.top, single) == most, "Lost " + kind[1] + " on the way out");
            r.level.removeBlockEntity(r.top);
            r.level.removeBlock(r.top, false);
            r.level.removeBlock(r.top.below(), false);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void clicksWorkLikeOnASlot(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var inscriber = store(r, "ae2:inscriber");
        var furnace = store(r, "minecraft:furnace");
        Item card = AEItems.SPEED_CARD.asItem();
        var menu = r.menu();
        menu.setCarried(new ItemStack(card, 10));
        r.ok(click(r, inscriber, 1));
        h.assertTrue(inside(r, r.storage, inscriber.pos, card) == 1 && menu.getCarried().getCount() == 9, "Right click puts in one");
        r.ok(click(r, inscriber, 0));
        h.assertTrue(inside(r, r.storage, inscriber.pos, card) == 4 && menu.getCarried().getCount() == 6, "Left click puts in what fits");
        for (var full : List.of(inscriber, furnace)) {
            h.assertTrue(AppliedWorkshops.message("upgrade_none").equals(click(r, full, 0)), "Nothing was said");
        }
        h.assertTrue(inside(r, r.storage, inscriber.pos, card) == 4 && menu.getCarried().getCount() == 6, "A refused card is gone");
        menu.setCarried(new ItemStack(Items.DIAMOND, 3));
        r.denied(click(r, inscriber, 0));
        menu.setCarried(new ItemStack(card, 10));
        r.denied(click(r, inscriber, 2));
        r.denied(CoreActions.execute(r.owner, r.core, "improve", r.shop.id, 0, 0, "elsewhere"));
        h.assertTrue(menu.getCarried().getCount() == 10, "A refused click costs something");
        h.succeed();
    }

    /** Every machine of a set counts for itself. */
    @GameTest(template = "empty")
    public static void setsTakeThemToo(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        Item card = AEItems.SPEED_CARD.asItem();
        BlockPos home = h.absolutePos(new BlockPos(9, 3, 9)), other = home.east(2);
        put(r.level, home, "ae2:inscriber");
        r.level.setBlockAndUpdate(home.east(), Blocks.BARREL.defaultBlockState());
        put(r.level, other, "ae2:inscriber");
        r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(home, other), home), r.owner));
        var set = r.shop.machines.get(0);
        r.menu().broadcastChanges();
        r.owner.getInventory().setItem(9, new ItemStack(card, 11));
        shiftClick(r);
        h.assertTrue(r.owner.getInventory().getItem(9).getCount() == 3, "Eight fit, but " + r.owner.getInventory().getItem(9).getCount() + " are left");
        r.ok(AreaMover.putBack(r.core, r.shop, set, r.owner));
        h.assertTrue(inside(r, r.level, home, card) == 4 && inside(r, r.level, other, card) == 4, "Back at home they are gone");
        h.succeed();
    }

    /** Each of these says itself what is of any use to it. */
    @GameTest(template = "empty")
    public static void beesHaveTheirOwnRules(GameTestHelper h) {
        if (!ModList.get().isLoaded("productivebees")) {
            h.succeed();
            return;
        }
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        var centrifuge = store(r, "productivebees:heated_centrifuge");
        Item time = item("productivebees:upgrade_time");
        h.assertFalse(MachineCopy.isUpgrade(new ItemStack(item("productivebees:upgrade_base"))), "Half an upgrade is one already");
        // One that has been told which bees it is for has to stay what it is.
        var filter = new ItemStack(item("productivebees:upgrade_filter"));
        filter.setHoverName(Component.literal("only these"));
        var key = AEItemKey.of(filter);
        r.ok(MachineCopy.improve(r.owner, r.shop.machines, filter, 1));
        h.assertTrue(filter.isEmpty() && MachineContents.inside(r.storage.getBlockEntity(centrifuge.pos)).getOrDefault(key, 0L) == 1, "The filter forgot what it is for");

        BlockPos hive = h.absolutePos(new BlockPos(9, 3, 9));
        r.level.setBlock(hive, AutoTests.with(block("productivebees:advanced_oak_beehive").defaultBlockState(), "expanded", "up"), 2);
        r.level.setBlock(hive.above(), AutoTests.with(block("productivebees:expansion_box_oak").defaultBlockState(), "expanded", "up"), 2);
        var slots = ((UpgradeableBlockEntity) r.level.getBlockEntity(hive)).getUpgradeHandler().orElseThrow(IllegalStateException::new);
        h.assertTrue(slots.insertItem(0, new ItemStack(item("productivebees:upgrade_simulator")), false).isEmpty(), "The bees fly off");
        r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(hive, hive.above()), hive), r.owner));
        var set = r.shop.machines.get(r.shop.machines.size() - 1);
        var stack = new ItemStack(time, 9);
        r.ok(MachineCopy.improve(r.owner, List.of(set), stack, 9));
        h.assertTrue(stack.getCount() == 6, "There was room for three, but " + stack.getCount() + " of nine are left");
        r.ok(AreaMover.putBack(r.core, r.shop, set, r.owner));
        h.assertTrue(inside(r, r.level, hive, time) == 3, "They are gone");
        h.succeed();
    }

    /** Only with something in his bag that goes in there is the player told how. */
    @GameTest(template = "empty")
    public static void onlyWhatFitsIsOffered(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        for (String id : new String[] {"minecraft:furnace", "ae2:inscriber", "mekanism:enrichment_chamber"}) store(r, id);
        for (String[] c : new String[][] {{"minecraft:coal", ""}, {"ae2:speed_card", "1"}, {"mekanism:upgrade_speed", "2"}}) {
            r.owner.getInventory().setItem(9, new ItemStack(item(c[0])));
            var machines = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND);
            var offered = IntStream.range(0, machines.size()).filter(i -> machines.getCompound(i).getBoolean("improves")).mapToObj(Integer::toString).collect(Collectors.joining());
            h.assertTrue(offered.equals(c[1]), "With " + c[0] + " in the bag it is offered for " + offered);
        }
        h.succeed();
    }

    /** The bus has slots for some cards that machines take as well. */
    @GameTest(template = "empty")
    public static void theBusComesFirst(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        store(r, "ae2:inscriber");
        Item card = AEItems.CRAFTING_CARD.asItem();
        h.assertTrue(MachineCopy.isUpgrade(new ItemStack(card)) && CoreActions.Part.of(new ItemStack(card), CoreMenu.Tab.PATTERNS, true) == CoreActions.Part.CARD, "The bus does not get its card");
        for (var tab : CoreMenu.Tab.values()) {
            var part = CoreActions.Part.of(AEItems.SPEED_CARD.stack(), tab, true);
            boolean goesIn = tab.ordinal() >= CoreMenu.Tab.PATTERNS.ordinal() || tab == CoreMenu.Tab.UPGRADES; // Elsewhere it is an item like any other.
            h.assertTrue(part == (goesIn ? CoreActions.Part.UPGRADE : null), "On page " + tab + " a card is " + part);
        }
        r.owner.getInventory().setItem(9, new ItemStack(card, 2));
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        r.page(CoreMenu.Tab.PATTERNS);
        shiftClick(r);
        h.assertTrue(r.shop.crafts() && r.owner.getInventory().countItem(card) == 1, "The card did not go into the bus");
        h.succeed();
    }
}
