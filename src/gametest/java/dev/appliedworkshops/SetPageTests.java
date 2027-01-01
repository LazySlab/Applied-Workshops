package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** The page about the sides of an installation: which one is on it, and what the player gets to see of it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SetPageTests {
    private static final Vec3i SIZE = new Vec3i(3, 2, 2);

    /** A click travels as one number, and both sides have to mean the same block by it. */
    @GameTest(template = "empty")
    public static void everyBlockHasItsNumber(GameTestHelper h) {
        var seen = new HashSet<Integer>();
        for (var cell : SetModel.cells(new Vec3i(Area.MAX_EDGE, Area.MAX_EDGE - 1, Area.MAX_EDGE - 2))) {
            int place = Area.place(cell);
            h.assertTrue(seen.add(place) && Area.spot(place).equals(cell), "Lost " + cell);
        }
        h.succeed();
    }

    /** Furnaces share their settings and so a page. Every installation has one of its own, and a machine that was picked leads to where it is. */
    @GameTest(template = "empty")
    public static void everySetHasItsPage(GameTestHelper h) {
        var rig = new AutoRig(h);
        for (String id : List.of("minecraft:furnace", "minecraft:smoker", "minecraft:furnace")) rig.upload(id, tile -> {});
        for (int i = 0; i < 2; i++) {
            var at = rig.ground(SIZE);
            rig.put(at, 1, 0, 0, Blocks.FURNACE.defaultBlockState());
            rig.install(at, SIZE, new BlockPos(1, 0, 0));
        }
        int[] pages = {0, 1, 0, 2, 3};
        for (int i = 0; i < pages.length; i++) {
            var machine = rig.w.machines.get(i);
            int page = CoreSnapshot.page(rig.w, machine.id.toString());
            h.assertTrue(page == pages[i], "Machine " + i + " is on page " + page);
            var view = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.FACES, rig.w.id, page, 0);
            h.assertTrue(view.getInt("last") == 3 && view.getInt("page") == page, "Other pages: " + view);
            h.assertTrue(machine.area == null ? !view.contains("setId") : view.getUUID("setId").equals(machine.id), "Another machine: " + view);
        }
        h.assertTrue(CoreSnapshot.page(rig.w, "gone") == 0, "One that is not there any more has a page");
        h.succeed();
    }

    /** With nothing to go in there is no way in missing. A pattern or a supply needs one, unless there is another machine that finds it by itself. That has to take the kind of thing: no furnace drinks. */
    @GameTest(template = "empty")
    public static void asksForAWayInOnlyIfThereIsSomethingToPutIn(GameTestHelper h) {
        var rig = new AutoRig(h);
        var at = rig.ground(SIZE);
        rig.put(at, 1, 0, 0, Blocks.FURNACE.defaultBlockState());
        var set = rig.install(at, SIZE, new BlockPos(1, 0, 0));
        for (int kind = 0; kind < 4; kind++) set.marks.reset(kind);
        rig.w.bus = ItemStack.EMPTY;
        rig.w.supplies.forEach(supply -> supply.key = null);
        shut(rig, 0, "with nothing to do");
        rig.w.supplies.get(0).key = AEItemKey.of(Items.RAW_IRON);
        shut(rig, 0, "without a bus");
        rig.w.bus = AEParts.EXPORT_BUS.stack();
        shut(rig, 1, "with ore to be supplied");
        set.marks.set(Marks.side(new BlockPos(1, 0, 0), Direction.DOWN), 0, 2);
        shut(rig, 1, "with a way out");
        set.marks.set(Marks.side(new BlockPos(1, 0, 0), Direction.UP), 0, 1);
        shut(rig, 0, "with a way in");
        rig.w.fed = Set.of(AEItemKey.of(Items.SAND), AEFluidKey.of(Fluids.WATER));
        shut(rig, 4, "with water in a pattern");
        set.marks.reset(0);
        shut(rig, 5, "with sand and water in a pattern");
        rig.upload("mekanism:metallurgic_infuser", tile -> InsideFirstTests.side((TileEntityConfigurableMachine) tile, TransmissionType.ITEM, DataType.EXTRA, Direction.values()));
        shut(rig, 4, "next to an infuser");
        rig.upload("minecraft:furnace", tile -> {});
        shut(rig, 4, "next to a furnace");
        rig.upload("mekanism:basic_fluid_tank", tile -> {});
        shut(rig, 0, "next to a tank");
        h.succeed();
    }
    private static void shut(AutoRig rig, int kinds, String when) {
        var page = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.FACES, rig.w.id, CoreSnapshot.shown(rig.w).size() - 1, 0);
        var row = CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.PATTERNS, rig.w.id, 0, 0);
        var rows = row.getList("machines", Tag.TAG_COMPOUND);
        int[] told = {page.getInt("shut"), rows.getCompound(0).getInt("shut"), row.getCompound("selected").getInt("shut")};
        if (!Arrays.equals(told, new int[] {kinds, kinds, kinds})) throw new GameTestAssertException("Says " + Arrays.toString(told) + " " + when);
        if (rows.stream().skip(1).anyMatch(other -> ((CompoundTag) other).contains("shut"))) throw new GameTestAssertException("Asks a single machine for it " + when);
    }

    /** A supply that has gone in for long is as stuck as a new one once the player has taken its side away, and the page has to say so. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void theWayInIsGoneAgain(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEKey ore = AEItemKey.of(Items.RAW_IRON);
        var at = rig.ground(SIZE);
        var furnace = at.offset(1, 0, 0);
        rig.put(at, 1, 0, 0, Blocks.FURNACE.defaultBlockState());
        var set = rig.install(at, SIZE, new BlockPos(1, 0, 0));
        MarkTests.in(h, rig.w, Direction.UP, furnace);
        MarkTests.out(h, rig.w, Direction.DOWN, furnace);
        rig.feed(0, -1, ore, 0);
        BooleanSupplier refused = () -> CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.SUPPLIES, rig.w.id, 0, 0).getList("entries", Tag.TAG_COMPOUND).getCompound(0).contains("refused");
        h.startSequence().thenWaitUntil(() -> rig.online(ore)).thenExecute(() -> rig.stock(ore, 64))
                .thenWaitUntil(() -> h.assertTrue(rig.count(ore) < 64, "Nothing goes in")).thenExecute(() -> {
                    h.assertFalse(refused.getAsBoolean(), "It goes in, and the page says that it does not");
                    rig.r.ok(MarkTests.mark(rig, set, furnace, Direction.UP, 0, 0));
                    h.assertTrue(refused.getAsBoolean(), "Nobody says that nothing goes in any more");
                    rig.r.ok(MarkTests.mark(rig, set, furnace, Direction.UP, 0, 1));
                    h.assertFalse(refused.getAsBoolean(), "It still says so");
                }).thenSucceed();
    }

    /** What has been picked up from the floor is on its way for a tick. That is not the same as having no room for it. */
    @GameTest(template = "empty")
    public static void onItsWay(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEKey sand = AEItemKey.of(Items.SAND), water = AEFluidKey.of(Fluids.WATER);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.w.giveBack(sand, 2);
            rig.w.giveBack(water, 1000);
            var stuck = Routing.stuck(rig.r.core, rig.w);
            h.assertTrue(stuck.size() == 1 && stuck.get(0).what().equals(water), "There is no cell for the water, and it says " + stuck);
        }).thenSucceed();
    }

    /** The hydrogen is taken out, and nobody has thought of the oxygen. Once that has no more room everything stops, and the page has to say that this may be why. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void theOtherProduct(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        AEKey water = AEFluidKey.of(Fluids.WATER), hydrogen = MekanismKey.of(MekanismGases.HYDROGEN.getStack(1));
        var tanks = ((TileEntityMekanism) InsideFirstTests.sideBySide(rig, "mekanism:electrolytic_separator").get(0)).getGasTanks(null);
        var oxygen = tanks.get(tanks.size() - 1);
        var set = rig.w.machines.get(0);
        h.onEachTick(rig::power);
        rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.NORTH, 1, 1));
        rig.r.ok(MarkTests.mark(rig, set, set.pos, Direction.EAST, 2, 2));
        rig.feed(0, -1, water, 0);
        h.startSequence().thenWaitUntil(() -> List.of(water, hydrogen).forEach(rig::online)).thenExecute(() -> rig.stock(water, 60_000))
                .thenWaitUntil(() -> h.assertTrue(rig.count(hydrogen) > 0, "No hydrogen")).thenExecute(() -> oxygen.setStack(MekanismGases.OXYGEN.getStack(oxygen.getCapacity() - 10)))
                .thenWaitUntil(() -> h.assertTrue(CoreSnapshot.capture(rig.r.core, rig.r.owner, Tab.PATTERNS, rig.w.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0).contains("stalled"), "Nobody says that it has stopped"))
                .thenExecute(() -> {
                    var tip = Component.translatable("gui.appliedworkshops.stalled_set").getString();
                    h.assertTrue(tip.contains(" O "), "There are " + oxygen.getStack() + " in there, but it says: " + tip);
                }).thenSucceed();
    }

    /** Every block as it stands there, and what is written on a sign. What lies in a chest is nobody's business. */
    @GameTest(template = "empty")
    public static void thePicture(GameTestHelper h) {
        var rig = new AutoRig(h);
        var at = rig.ground(SIZE);
        var furnace = Blocks.FURNACE.defaultBlockState().setValue(AbstractFurnaceBlock.FACING, Direction.EAST).setValue(AbstractFurnaceBlock.LIT, true);
        rig.put(at, 2, 0, 1, furnace);
        rig.put(at, 0, 0, 0, Blocks.CHEST.defaultBlockState());
        rig.put(at, 1, 0, 0, Blocks.STONE.defaultBlockState());
        rig.put(at, 1, 1, 0, Blocks.OAK_SIGN.defaultBlockState());
        ((SignBlockEntity) rig.r.storage.getBlockEntity(at.offset(1, 1, 0))).updateText(text -> text.setMessage(0, Component.literal("Ores")), true);
        var set = rig.install(at, SIZE, new BlockPos(2, 0, 1));
        var picture = SetModel.of(rig.r.storage, set);
        h.assertTrue(picture.getUUID("id").equals(set.id) && Area.spot(picture.getInt("main")).equals(new BlockPos(2, 0, 1)), "Of another one: " + picture);
        var palette = picture.getList("palette", Tag.TAG_COMPOUND);
        var blocks = h.getLevel().holderLookup(Registries.BLOCK);
        var cells = SetModel.cells(SIZE);
        for (int i = 0; i < cells.length; i++) {
            var shown = NbtUtils.readBlockState(blocks, palette.getCompound(picture.getIntArray("cells")[i]));
            h.assertTrue(shown == rig.r.storage.getBlockState(at.offset(cells[i])), "Shows " + shown + " at " + cells[i]);
        }
        var tiles = picture.getList("tiles", Tag.TAG_COMPOUND);
        h.assertTrue(tiles.size() == 1 && cells[tiles.getCompound(0).getInt("cell")].equals(new BlockPos(1, 1, 0)) && tiles.toString().contains("Ores"), "Tells " + tiles);

        // A furnace goes out all the time. For that nobody gets another picture.
        var before = SetModel.blocks(rig.r.storage, set);
        rig.put(at, 2, 0, 1, furnace.setValue(AbstractFurnaceBlock.LIT, false));
        h.assertTrue(List.of(before).equals(List.of(SetModel.blocks(rig.r.storage, set))), "Another picture of the same blocks");
        rig.put(at, 1, 0, 0, Blocks.DIRT.defaultBlockState());
        h.assertTrue(!List.of(before).equals(List.of(SetModel.blocks(rig.r.storage, set))), "The same picture of other blocks");
        h.succeed();
    }
}
