package dev.appliedworkshops;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A larger window shows more rows. Whatever its size, everything can be got to, and there is always a place to store one more. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class RowsTests {
    @GameTest(template = "empty")
    public static void everyMachineCanBeSeen(GameTestHelper h) {
        for (int extra = 0; extra <= Rows.MOST; extra++) for (int providers = 0; providers < 25; providers++) for (int machines = 0; machines < 250; machines++) {
            var rows = Rows.of(extra, machines, providers);
            String what = rows + " of " + (Rows.PAGE + extra) + " for " + machines + " machines, " + providers + " providers";
            h.assertTrue(rows.machines() > 0 && rows.patterns() >= Rows.PATTERNS && rows.machines() + rows.patterns() == Rows.PAGE + extra, "Not shared out: " + what);
            int next = 0, last = rows.last(machines);
            for (int row = 0; row <= last; row++) {
                int start = rows.start(row), end = rows.end(row, machines), shown = end - start;
                h.assertTrue(start <= next && (shown > 0 || machines == 0), "None gets to see machine " + next + " in row " + row + ": " + what);
                h.assertTrue(shown < rows.machines() * Rows.WIDE, "No place to store one behind row " + row + ": " + what);
                next = Math.max(next, end);
                for (int i = start; i < Math.min(start + Rows.WIDE, end); i++) h.assertTrue(rows.row(i) >= row && rows.row(i) <= row + 1, "Machine " + i + " is in another row: " + what);
            }
            h.assertTrue(next == machines && (last == 0 || rows.end(last - 1, machines) < machines), "The last row is " + last + ": " + what);
            // Nobody has to scroll where there is room for everything.
            if (Rows.needs(machines, providers) <= Rows.PAGE + extra) h.assertTrue(last == 0 && rows.patterns() >= providers, "It scrolls: " + what);
        }
        var small = Rows.of(0, 40, 9);
        h.assertTrue(small.machines() == 1 && small.patterns() == 3 && small.end(0, 40) == 8, "In the smallest window there are " + small);
        h.succeed();
    }

    /** That goes by the list of workshops, or by the one that needs most for itself. */
    @GameTest(template = "empty")
    public static void asHighAsThereIsSomethingToShow(GameTestHelper h) {
        h.assertTrue(Rows.wanted(IntStream.empty()) == Rows.SPARE && Rows.wanted(IntStream.of(Rows.needs(1, 1))) == Rows.SPARE, "A new core");
        h.assertTrue(Rows.wanted(IntStream.generate(() -> Rows.needs(1, 1)).limit(18)) == 9, "18 workshops");
        h.assertTrue(Rows.wanted(IntStream.of(Rows.needs(1, 1), Rows.needs(26, 5), Rows.needs(8, 0))) == 4, "Three rows of machines, five of patterns");
        h.assertTrue(Rows.needs(26, 0) == 6 && Rows.needs(27, 0) == 7, "The place behind the last one counts as well");
        h.succeed();
    }

    /** The first page comes before the server knows how high the screen is. After that it sends what there is room for, and knows no other rows. */
    @GameTest(template = "empty")
    public static void theScreenGetsWhatItShows(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        for (int i = 0; i < 21; i++) r.ok(r.install(new ItemStack(Items.FURNACE)));
        r.owner.getInventory().setItem(20, AEBlocks.PATTERN_PROVIDER.stack(6));
        for (int i = 0; i < 6; i++) r.act("provider", 0, 1);
        r.menu().broadcastChanges();
        shows(r, 0, 21, 6);
        ask(r, "rows", 3);
        shows(r, 0, 21, 4);
        var item = AEItemKey.of(Items.STONE);
        var pattern = PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(item, 1)), List.of(new GenericStack(item, 1)));
        for (int slot : new int[] {36, 35}) {
            r.menu().setCarried(pattern.copy());
            ask(r, "pattern", slot, Long.toString(r.menu().view.getLong("revision")));
            h.assertTrue(r.menu().getCarried().isEmpty() == (slot == 35) && r.shop.patterns.get(slot).isEmpty() == (slot == 36), "Slot " + slot + " has " + r.shop.patterns.get(slot));
        }
        r.menu().setCarried(ItemStack.EMPTY);
        ask(r, "rows", 1);
        shows(r, 0, 17, 3);
        ask(r, "machines", 7);
        shows(r, 9, 21, 3);
        ask(r, "rows", 0);
        shows(r, 8, 16, 3);
        ask(r, "rows", 1);
        ask(r, "machines", 0);
        // Whatever goes in now is what somebody wants to see.
        r.owner.getInventory().setItem(9, new ItemStack(Items.FURNACE));
        r.menu().clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        shows(r, 9, 22, 3);
        h.succeed();
    }
    private static void ask(AssetTests.Rig r, String op, int slot) { ask(r, op, slot, ""); }
    private static void ask(AssetTests.Rig r, String op, int slot, String text) {
        r.menu().handle(r.owner, new CoreMenu.Request(r.menu().containerId, r.menu().session, r.room.id, op, r.shop.id, slot, 0, text, null));
    }
    private static void shows(AssetTests.Rig r, int first, int end, int patterns) {
        var view = r.menu().view;
        var ids = view.getList("machines", Tag.TAG_COMPOUND).stream().map(entry -> ((CompoundTag) entry).getUUID("id")).toList();
        r.h.assertTrue(ids.equals(r.shop.machines.subList(first, end).stream().map(machine -> machine.id).toList()), "Not the machines from " + first + " to " + end + ", but " + ids.size()
                + " from row " + view.getInt("machinePage"));
        r.h.assertTrue(view.getList("entries", Tag.TAG_COMPOUND).size() == patterns * 9 && view.getInt("last") == r.shop.providers - patterns, "Not " + patterns + " rows of patterns: " + view);
    }

    /** One machine may only list so much, but there are many on the page. A client that is sent more than it accepts leaves the game. */
    @GameTest(template = "empty")
    public static void aFullPageStillArrives(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        var barrel = new ItemStack(Items.BARREL);
        barrel.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(IntStream.range(0, 12).mapToObj(i -> {
            var named = new ItemStack(Items.STICK);
            named.set(DataComponents.CUSTOM_NAME, Component.literal(Integer.toString(i).repeat(1600 / Integer.toString(i).length())));
            return named;
        }).toList()));
        for (int i = 0; i < 70; i++) r.ok(r.install(barrel.copy()));
        r.menu().broadcastChanges();
        var machines = r.menu().view.getList("machines", Tag.TAG_COMPOUND);
        h.assertTrue(machines.size() == 70 && machines.getCompound(0).getList("stored", Tag.TAG_COMPOUND).size() == 10, "Not all of it: " + machines.size());
        h.assertTrue(!machines.getCompound(69).contains("stored") && machines.getCompound(69).getCompound("icon").getString("id").equals("minecraft:barrel"), "The last one is " + machines.getCompound(69));
        var sent = new FriendlyByteBuf(Unpooled.buffer());
        sent.writeNbt(r.menu().view);
        h.assertTrue(r.menu().view.equals(sent.readNbt()), "Something else arrives");
        h.succeed();
    }
}
