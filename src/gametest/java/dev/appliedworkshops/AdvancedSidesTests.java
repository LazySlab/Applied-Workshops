package dev.appliedworkshops;
import static dev.appliedworkshops.AdvancedRowsTests.COAL;
import static dev.appliedworkshops.AdvancedRowsTests.INGOT;
import static dev.appliedworkshops.AdvancedRowsTests.IRON;
import static dev.appliedworkshops.AdvancedRowsTests.pattern;
import static dev.appliedworkshops.Cpu.of;

import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEItems;
import ironfurnaces.tileentity.furnaces.BlockIronFurnaceTile;
import ironfurnaces.util.DirectionUtil;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import mekanism.api.RelativeSide;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** What a pattern of Advanced AE says about sides. A furnace smelts what comes in from above, and burns what comes in from beside it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AdvancedSidesTests {
    private static final Map<AEKey, Direction> FIRED = Map.of(IRON, Direction.UP, COAL, Direction.NORTH);

    /** A workshop as it comes, with one row for patterns like that, and a machine. */
    private static AutoRig rig(GameTestHelper h, String machine, ItemStack... patterns) { return rig(h, machine, tile -> {}, patterns); }
    private static AutoRig rig(GameTestHelper h, String machine, Consumer<BlockEntity> prepare, ItemStack... patterns) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.w.add(true);
        for (int i = 0; i < patterns.length; i++) rig.w.patterns.set(i, patterns[i]);
        rig.upload(machine, prepare);
        rig.r.core.changed();
        return rig;
    }
    private static boolean push(AutoRig rig, int slot) {
        var pattern = PatternDetailsHelper.decodePattern(rig.w.patterns.get(slot), rig.r.level);
        var inputs = Arrays.stream(pattern.getInputs()).map(input -> {
            var counter = new KeyCounter();
            counter.add(input.getPossibleInputs()[0].what(), input.getMultiplier());
            return counter;
        }).toArray(KeyCounter[]::new);
        return Routing.push(rig.r.core, rig.w, pattern, inputs);
    }
    private static String in(BlockEntity tile) {
        var box = (Container) tile;
        return java.util.stream.IntStream.range(0, 3).mapToObj(box::getItem).map(stack -> stack.isEmpty() ? "-" : stack.getCount() + " " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())).toList().toString();
    }

    private static List<GenericStack> me(AutoRig rig) { return rig.me().getAvailableStacks().keySet().stream().map(key -> of(key, rig.count(key))).toList(); }

    private static void smelts(GameTestHelper h, String furnace, Consumer<BlockEntity> sides) {
        var rig = rig(h, furnace, sides, pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 1)));
        var cpu = new RealCpu(rig);
        cpu.order(h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenExecute(() -> {
            rig.stock(IRON, 4);
            rig.stock(COAL, 2);
        }), INGOT, 4).thenWaitUntil(() -> h.assertTrue(rig.count(INGOT) == 4, "In the furnace: " + in(rig.tile(0)) + ", in line: " + rig.w.pending() + ", in ME: " + me(rig))).thenIdle(20).thenExecute(() -> {
            h.assertTrue(rig.count(INGOT) == 4 && rig.count(IRON) == 0 && rig.count(COAL) + ((Container) rig.tile(0)).countItem(Items.COAL) <= 1 && rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(),
                    "More or less than that in ME, or left behind: " + me(rig));
            h.assertTrue(rig.r.core.network().grid().getCraftingService().getCpus().stream().noneMatch(one -> one.isBusy()), "The order is not done");
        }).thenSucceed();
    }
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void aFurnaceWithItsCoal(GameTestHelper h) { smelts(h, "minecraft:furnace", tile -> {}); }
    /** One of a mod, which has the same sides and goes by other rules. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void anIronFurnaceWithItsCoal(GameTestHelper h) {
        smelts(h, "ironfurnaces:iron_furnace", tile -> {
            var settings = ((BlockIronFurnaceTile) tile).furnaceSettings;
            settings.set(DirectionUtil.getId(Direction.UP), 1);
            settings.set(DirectionUtil.getId(Direction.NORTH), 4); // For fuel, and nothing else.
            settings.set(DirectionUtil.getId(Direction.DOWN), 2);
        });
    }

    /**
     * Before they had rows of their own, patterns like that went in with all others here, and nobody looked at their sides. Whoever has some there
     * keeps them where they are. They go on working, and by their sides. Only what he takes out is to go in the other rows.
     */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void fromBeforeAmongThoseOfAe2(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var iron = pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 1));
        rig.w.resize(1);
        rig.w.patterns.set(4, iron.copy());
        rig.upload("minecraft:furnace", tile -> {});
        var saved = RoomStore.get(rig.r.level).save(new net.minecraft.nbt.CompoundTag());
        var tag = AdvancedRowsTests.shop(saved, rig.r);
        h.assertTrue(!tag.contains("Advanced") && tag.toString().contains("advanced_ae:"), "An older version would not have saved it like that: " + tag);
        var read = RoomStore.read(saved).byId(rig.r.room.id).workshops.get(0);
        h.assertTrue(read.providers == 1 && read.advanced == 0 && ItemStack.matches(read.patterns.get(4), iron), "Read as " + read.patterns);
        rig.r.room.workshops.get(0).patterns.set(4, read.patterns.get(4));
        rig.r.core.changed();
        var cpu = new RealCpu(rig);
        cpu.order(h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenExecute(() -> {
            rig.stock(IRON, 4);
            rig.stock(COAL, 2);
        }), INGOT, 4).thenWaitUntil(() -> h.assertTrue(rig.count(INGOT) == 4, "In the furnace: " + in(rig.tile(0)) + ", in line: " + rig.w.pending() + ", in ME: " + me(rig))).thenExecute(() -> {
            var r = rig.r;
            r.menu();
            r.ok(CoreActions.execute(r.owner, r.core, "pattern", rig.w.id, 4, 0, ""));
            h.assertTrue(ItemStack.matches(r.menu().getCarried(), iron) && rig.w.patterns.get(4).isEmpty(), "He holds " + r.menu().getCarried());
            var said = CoreActions.execute(r.owner, r.core, "pattern", rig.w.id, 4, 0, "");
            h.assertTrue(AppliedWorkshops.message("pattern_provider", Advanced.provider().getHoverName()).equals(said) && ItemStack.matches(r.menu().getCarried(), iron), "Back in the same row: " + said);
        }).thenSucceed();
    }

    /** The same order without a word about sides, by both kinds of pattern: all of it comes from above, and the coal never gets to the fire. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void withoutSidesTheCoalStaysOut(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", pattern(of(INGOT, 2), Map.of(), of(IRON, 2), of(COAL, 1)), Cpu.pattern(of(INGOT, 2), of(IRON, 2), of(COAL, 1)));
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            for (int slot = 0; slot < 2; slot++) {
                h.assertTrue(push(rig, slot), "Refused");
                h.assertTrue(in(rig.tile(0)).equals("[2 minecraft:raw_iron, -, -]") && rig.w.pending().equals(List.of(of(COAL, 1))), slot + ": " + in(rig.tile(0)) + ", in line: " + rig.w.pending());
                ((Container) rig.tile(0)).clearContent();
                rig.w.machines.get(0).dismiss();
            }
        }).thenSucceed();
    }

    /** Nothing smelts from below, so it goes in where it would without a side. What may go in anywhere does as well. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aSideThatTakesNoneOfIt(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", pattern(of(INGOT, 2), Map.of(IRON, Direction.DOWN, COAL, Direction.EAST), of(IRON, 2), of(COAL, 1)), pattern(of(INGOT, 2), Map.of(COAL, Direction.WEST), of(IRON, 2), of(COAL, 1)));
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            for (int slot = 0; slot < 2; slot++) {
                h.assertTrue(push(rig, slot) && in(rig.tile(0)).equals("[2 minecraft:raw_iron, 1 minecraft:coal, -]") && rig.w.pending().isEmpty(), slot + ": " + in(rig.tile(0)) + ", in line: " + rig.w.pending());
                ((Container) rig.tile(0)).clearContent();
            }
        }).thenSucceed();
    }

    /**
     * Logs are fuel as well. Those that are to be charcoal must not end up in the fire when there is no room above, and those for the fire not among
     * them. So each waits for its own slot, and whole batches as ever.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aFullSideIsWaitedFor(GameTestHelper h) {
        var log = AEItemKey.of(Items.OAK_LOG);
        var charcoal = AEItemKey.of(Items.CHARCOAL);
        var rig = rig(h, "minecraft:furnace", pattern(of(charcoal, 5), Map.of(log, Direction.UP), of(log, 5)), pattern(of(charcoal, 7), Map.of(log, Direction.SOUTH), of(log, 7)));
        var furnace = (Container) rig.tile(0);
        h.startSequence().thenWaitUntil(() -> rig.online(log)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            furnace.setItem(0, new ItemStack(Items.OAK_LOG, 60));
            h.assertTrue(!push(rig, 0) && in(rig.tile(0)).equals("[60 minecraft:oak_log, -, -]"), "No room for all of it, and still: " + in(rig.tile(0)));
            h.assertTrue(log.equals(Routing.refused(rig.r.core, rig.w, rig.w.machines.get(0), 0)), "The page does not say what waits");
            h.assertTrue(push(rig, 1) && in(rig.tile(0)).equals("[60 minecraft:oak_log, 7 minecraft:oak_log, -]"), "The fire has room for it: " + in(rig.tile(0)));
            furnace.setItem(0, new ItemStack(Items.COBBLESTONE, 3));
            h.assertTrue(!push(rig, 0) && in(rig.tile(0)).equals("[3 minecraft:cobblestone, 7 minecraft:oak_log, -]"), "Something else is in the way, and still: " + in(rig.tile(0)));
            furnace.setItem(0, ItemStack.EMPTY);
            h.assertTrue(push(rig, 0) && in(rig.tile(0)).equals("[5 minecraft:oak_log, 7 minecraft:oak_log, -]"), "Now there is room: " + in(rig.tile(0)));
            furnace.setItem(0, ItemStack.EMPTY);
            for (var fuel : List.of(new ItemStack(Items.OAK_LOG, 64), new ItemStack(Items.STICK, 3))) {
                furnace.setItem(1, fuel.copy());
                h.assertTrue(!push(rig, 1) && furnace.getItem(0).isEmpty() && ItemStack.matches(furnace.getItem(1), fuel), "Meant for the fire, and now: " + in(rig.tile(0)));
            }
        }).thenSucceed();
    }

    /** What did not go in at once still knows by which side it is to go, also after a restart, and after the pattern has been taken out. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void inLineForItsSide(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 70)));
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            var part = rig.w.machines.get(0).whole;
            part.queue(List.of(of(IRON, 2), of(COAL, 70)), FIRED); // No batch ever gets in that large before a minute is over.
            rig.r.core.changed();
        }).thenExecuteAfter(4, () -> {
            h.assertTrue(in(rig.tile(0)).contains("minecraft:coal") && rig.w.pending().size() == 1 && rig.w.pending().get(0).what().equals(COAL), in(rig.tile(0)) + ", in line: " + rig.w.pending());
            var saved = RoomStore.get(rig.r.level).save(new net.minecraft.nbt.CompoundTag());
            rig.w.patterns.set(0, ItemStack.EMPTY);
            rig.w.drop(true);
            h.assertTrue(saved.getInt("Format") == 5 && RoomStore.get(rig.r.level).save(new net.minecraft.nbt.CompoundTag()).getInt("Format") == 5, "An older version would bring it in anywhere");
            ((Container) rig.tile(0)).clearContent();
            rig.restart();
            var now = rig.r.room.workshops.get(0).machines.get(0);
            h.assertTrue(now.whole.sides.equals(Map.of(COAL, Direction.NORTH)), "After the restart it knows of " + now.whole.sides);
            // The core has a copy of its own, which may be the newer one.
            rig.r.room.edition = 0;
            var copy = rig.r.core.saveWithFullMetadata();
            copy.getCompound("Transit").putLong("Edition", 5);
            now.dismiss();
            rig.r.core.load(copy);
            h.assertTrue(rig.r.core.room() == rig.r.room, "Another room");
            h.assertTrue(now.whole.sides.equals(Map.of(COAL, Direction.NORTH)) && !now.whole.pending.isEmpty(), "The copy of the core knows of " + now.whole.sides);
        }).thenWaitUntil(() -> {
            var w = rig.r.room.workshops.get(0);
            h.assertTrue(w.pending().isEmpty(), "Still in line: " + w.pending());
            h.assertTrue(((Container) rig.r.storage.getBlockEntity(w.machines.get(0).pos)).getItem(0).isEmpty(), "It went in from above");
        }).thenExecute(() -> h.assertTrue(rig.r.room.workshops.get(0).machines.get(0).whole.sides.isEmpty(), "It remembers that for good")).thenSucceed();
    }

    /** With nothing set for that side, blocking mode would not see what has come in by it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void blockingSeesThatSide(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 2)));
        rig.w.blocking = true;
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            var furnace = (Container) rig.tile(0);
            furnace.setItem(1, new ItemStack(Items.COAL));
            h.assertTrue(!push(rig, 0), "There is still coal of the last one in there");
            furnace.setItem(1, new ItemStack(Items.STICK));
            h.assertTrue(!push(rig, 0), "The fire has no room");
            furnace.setItem(1, ItemStack.EMPTY);
            h.assertTrue(push(rig, 0) && !push(rig, 0) && in(rig.tile(0)).equals("[2 minecraft:raw_iron, 2 minecraft:coal, -]"), in(rig.tile(0)));
        }).thenSucceed();
    }

    /** Redstone is an ingredient on one side of an infuser, and power on another one. Nobody but the player knows which of them he means. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void anInfuserTakesThePlayerAtHisWord(GameTestHelper h) {
        AEItemKey redstone = AEItemKey.of(Items.REDSTONE), alloy = AEItemKey.of(AutoRig.item("mekanism:alloy_infused"));
        var rig = rig(h, "mekanism:metallurgic_infuser");
        var tile = (ISideConfiguration) rig.tile(0);
        var config = tile.getConfig().getConfig(TransmissionType.ITEM);
        Function<DataType, Direction> side = type -> Arrays.stream(RelativeSide.values()).filter(one -> config.getDataType(one) == type).findFirst().orElseThrow().getDirection(tile.getDirection());
        Direction extra = side.apply(DataType.EXTRA), input = side.apply(DataType.INPUT);
        // One more side for power, as he would set it up himself.
        Direction energy = List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST).stream().filter(one -> one != extra && one != input).findFirst().orElseThrow();
        config.setDataType(DataType.ENERGY, RelativeSide.fromDirections(tile.getDirection(), energy));
        rig.w.patterns.set(0, pattern(of(alloy, 1), Map.of(redstone, energy, INGOT, input), of(INGOT, 1), of(redstone, 1)));
        rig.w.patterns.set(1, pattern(of(alloy, 2), Map.of(redstone, extra, INGOT, input), of(INGOT, 2), of(redstone, 2)));
        rig.r.core.changed();
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            var inside = MachineContents.of(rig.r.storage, rig.w.machines.get(0)).stored;
            h.assertTrue(push(rig, 0) && rig.w.pending().isEmpty(), "Refused, or still in line: " + rig.w.pending());
            h.assertTrue(Caps.at(rig.r.storage, net.minecraftforge.common.capabilities.ForgeCapabilities.ITEM_HANDLER, rig.w.machines.get(0).pos, energy).getStackInSlot(0).is(Items.REDSTONE), "Not in the slot for power, before: " + inside);
        }).thenIdle(30).thenExecute(() -> h.assertTrue(rig.count(alloy) == 0, "It was made from nothing")).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(push(rig, 1), "Refused, with " + MachineContents.of(rig.r.storage, rig.w.machines.get(0)).stored + " inside. Waits for " + Routing.refused(rig.r.core, rig.w, rig.w.machines.get(0), 0) + ", sides " + energy + extra + input);
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(alloy) >= 2, "Made so far: " + rig.count(alloy));
        }).thenSucceed();
    }

    /**
     * An inscriber with separate sides has one for each slot. With nothing set for them in the workshop a pattern that names them is enough, and the
     * press comes back the way it went in.
     */
    private static void press(GameTestHelper h, String inscriber, Direction at, int slot) {
        AEItemKey press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS), gold = AEItemKey.of(Items.GOLD_INGOT), print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT);
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.w.add(true);
        rig.w.patterns.set(0, pattern(of(print, 1), Map.of(press, at, gold, Direction.NORTH), of(press, 1), of(gold, 1)));
        rig.upload(inscriber, tile -> ((IConfigurableObject) tile).getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES));
        rig.r.core.changed();
        var cpu = new RealCpu(rig);
        cpu.order(h.startSequence().thenWaitUntil(() -> rig.online(gold)).thenExecute(() -> {
            rig.stock(press, 1);
            rig.stock(gold, 2);
        }), print, 1).thenWaitUntil(() -> h.assertTrue(rig.count(press) == 0 && in(rig, 0, slot).is(press.getItem()) && in(rig, 0, 2).is(Items.GOLD_INGOT), "Not in its slot")).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(print) == 1 && rig.count(press) == 1, "Made " + rig.count(print) + ", and back is " + rig.count(press));
        }).thenExecute(() -> h.assertTrue(rig.count(gold) == 1 && rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(), "Something is left behind")).thenSucceed();
    }
    private static ItemStack in(AutoRig rig, int machine, int slot) { return ((appeng.blockentity.AEBaseInvBlockEntity) rig.tile(machine)).getInternalInventory().getStackInSlot(slot); }
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aPressFromAbove(GameTestHelper h) { press(h, "ae2:inscriber", Direction.UP, 0); }
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aPressFromBelow(GameTestHelper h) { press(h, "ae2:inscriber", Direction.DOWN, 1); }
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aPressOfFour(GameTestHelper h) { press(h, "expatternprovider:ex_inscriber", Direction.DOWN, 1); }

    /** Gold is nothing for the slot of a press. It goes to the middle all the same, by a side that the workshop has for it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void goldIsNoPress(GameTestHelper h) {
        AEItemKey press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS), gold = AEItemKey.of(Items.GOLD_INGOT), print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT);
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.w.add(true);
        rig.w.setFace(0, 0, 1);
        rig.w.patterns.set(0, pattern(of(print, 1), Map.of(press, Direction.UP, gold, Direction.DOWN), of(press, 1), of(gold, 1)));
        rig.upload("ae2:inscriber", tile -> ((IConfigurableObject) tile).getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES));
        rig.r.core.changed();
        h.startSequence().thenWaitUntil(() -> rig.online(gold)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            var inside = ((InscriberBlockEntity) rig.tile(0)).getInternalInventory();
            inside.setItemDirect(0, AEItems.SILICON_PRESS.stack());
            h.assertTrue(!push(rig, 0), "The slot above is taken, so it has to wait and not to go below");
            inside.setItemDirect(0, ItemStack.EMPTY);
            h.assertTrue(push(rig, 0) && press.matches(inside.getStackInSlot(0)) && gold.matches(inside.getStackInSlot(2)) && inside.getStackInSlot(1).isEmpty(), "Instead of that: " + inside.getStackInSlot(0) + inside.getStackInSlot(1) + inside.getStackInSlot(2));
        }).thenSucceed();
    }

    /** In an installation the player has said where things go in. Only among those sides does the pattern have a say. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void onlyWhereAnInstallationLetsItIn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.w.add(true);
        rig.w.patterns.set(0, pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 1)));
        var corner = rig.ground(new Vec3i(1, 1, 1));
        rig.put(corner, 0, 0, 0, Blocks.FURNACE.defaultBlockState());
        var set = rig.install(corner, new Vec3i(1, 1, 1), BlockPos.ZERO);
        set.marks.set(Marks.side(BlockPos.ZERO, Direction.DOWN), 0, 2);
        set.marks.set(Marks.side(BlockPos.ZERO, Direction.UP), 0, 1);
        rig.w.marked(set);
        rig.r.core.changed();
        Runnable empty = () -> {
            ((Container) rig.r.storage.getBlockEntity(corner)).clearContent();
            set.dismiss();
        };
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online && !set.unset(rig.r.storage), "Offline")).thenExecute(() -> {
            push(rig, 0);
            h.assertTrue(((Container) rig.r.storage.getBlockEntity(corner)).getItem(1).isEmpty(), "It went in by a side that is closed: " + in(rig.r.storage.getBlockEntity(corner)));
            empty.run();
            for (var side : List.of(Direction.NORTH, Direction.SOUTH)) set.marks.set(Marks.side(BlockPos.ZERO, side), 0, 1);
            rig.w.marked(set);
        }).thenIdle(25).thenExecute(() -> h.assertTrue(push(rig, 0) && in(rig.r.storage.getBlockEntity(corner)).equals("[2 minecraft:raw_iron, 1 minecraft:coal, -]"), in(rig.r.storage.getBlockEntity(corner)))).thenSucceed();
    }

    /** Two furnaces take turns, and each batch goes into one of them by the sides of its own. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void theyTakeTurns(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", pattern(of(INGOT, 2), FIRED, of(IRON, 2), of(COAL, 1)));
        rig.upload("minecraft:furnace", tile -> {});
        h.startSequence().thenWaitUntil(() -> rig.online(IRON)).thenWaitUntil(() -> h.assertTrue(rig.w.online, "Offline")).thenExecute(() -> {
            h.assertTrue(push(rig, 0) && push(rig, 0), "Refused");
            for (int i = 0; i < 2; i++) h.assertTrue(in(rig.tile(i)).equals("[2 minecraft:raw_iron, 1 minecraft:coal, -]"), i + ": " + in(rig.tile(i)));
        }).thenSucceed();
    }
}
