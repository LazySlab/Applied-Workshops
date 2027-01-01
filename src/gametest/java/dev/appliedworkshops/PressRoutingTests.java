package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEItems;
import com.glodblock.github.extendedae.common.tileentities.TileExInscriber;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Direct handoffs let us check individual ticks, including the period before the first FE arrives. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PressRoutingTests {
    private static final AEItemKey PRESS = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.stack());
    private static final AEItemKey GOLD = AEItemKey.of(Items.GOLD_INGOT);
    private static final AEItemKey PRINT = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.stack());

    private static Rig setup(GameTestHelper h, String id) {
        var r = new Rig(h, id, List.of(new GenericStack(PRESS, 1), new GenericStack(GOLD, 1)),
                List.of(new GenericStack(PRINT, 1)), AEItems.ITEM_CELL_1K.stack());
        for (int side : new int[] {3, 4, 5}) r.w.faces[side] |= 3;
        appeng.api.util.IConfigurableObject tile = (appeng.api.util.IConfigurableObject) h.getBlockEntity(Rig.CORE.above());
        tile.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
        return r;
    }

    private static boolean offer(Rig r) {
        var keys = new KeyCounter[] {new KeyCounter(), new KeyCounter()};
        keys[0].add(PRESS, 1);
        keys[1].add(GOLD, 1);
        return Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(r.w.patterns.get(0), r.h.getLevel()), keys);
    }

    private static String refused(Rig r) {
        var view = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.w.id, 0, 0);
        return view.getList("machines", Tag.TAG_COMPOUND).getCompound(0).getCompound("refused").getString("id");
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void missingSideRejectsGoldThenClearsWithoutResubmission(GameTestHelper h) {
        var r = setup(h, "ae2:inscriber");
        r.w.faces[3] &= ~1;
        var press = (InscriberBlockEntity) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            h.assertTrue(!offer(r) && r.w.pending().isEmpty() && press.getInternalInventory().isEmpty(), "Partial debit on refusal");
            h.assertTrue(refused(r).equals("minecraft:gold_ingot"), "Missing current gold refusal");
            r.w.faces[3] |= 1;
            h.assertTrue(refused(r).isEmpty(), "Refusal outlived repaired input face");
            r.push();
            h.assertTrue(!offer(r), "Admitted a second order onto an occupied lane");
        }).thenIdle(25).thenExecute(() -> {
            h.assertTrue(PRESS.matches(press.getInternalInventory().getStackInSlot(0)) && r.count(PRESS) == 0
                    && GOLD.matches(press.getInternalInventory().getStackInSlot(2)), "Stalled inputs pulled from press");
            h.assertTrue(refused(r).isEmpty(), "Old failed dispatch still shown");
            r.capacity = r.storage().insert(AEItemKey.of(Items.STONE), 100_000, Actionable.MODULATE, r.core.network().source());
            h.assertTrue(r.capacity > 0, "Failed to fill cell");
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(PRINT.matches(press.getInternalInventory().getStackInSlot(3)) && !press.isSmash(), "No real print under backpressure");
        }).thenIdle(12).thenExecute(() -> {
            h.assertTrue(r.count(PRINT) == 0 && r.count(PRESS) == 0 && !offer(r), "Full drive released press or accepted next batch");
            h.assertTrue(r.take(AEItemKey.of(Items.STONE), r.capacity) == r.capacity, "Failed to free cell");
        }).thenWaitUntil(() -> h.assertTrue(r.count(PRESS) == 1 && r.count(PRINT) == 1, "Did not drain tool and output"))
                .thenIdle(20).thenExecute(() -> h.assertTrue(r.count(PRESS) == 1 && r.count(PRINT) == 1
                        && press.getInternalInventory().isEmpty() && r.w.remainders.isEmpty(), "Duplicated return"))
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void singleCapacityPressWaitsForLastGoldAndReturnFace(GameTestHelper h) {
        var r = setup(h, "ae2:inscriber");
        InscriberBlockEntity source = (InscriberBlockEntity) h.getBlockEntity(Rig.CORE.above());
        source.getConfigManager().putSetting(Settings.INSCRIBER_BUFFER_SIZE, YesNo.NO);
        source.getConfigManager().putSetting(Settings.AUTO_EXPORT, YesNo.YES);
        var press = (InscriberBlockEntity) r.upload();
        var pattern = PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(PRESS, 1),
                new GenericStack(GOLD, 5)}, new GenericStack[] {new GenericStack(PRINT, 5)});
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            var keys = new KeyCounter[] {new KeyCounter(), new KeyCounter()};
            keys[0].add(PRESS, 1);
            keys[1].add(GOLD, 5);
            h.assertTrue(Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(pattern, h.getLevel()), keys)
                    && r.w.pending().equals(List.of(new GenericStack(GOLD, 1))), "Expected partial gold handoff");
            r.w.faces[3] &= ~1; // The first prints can leave. The last gold cannot enter yet.
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 4 && !press.isSmash(), "First prints never arrived");
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(PRESS.matches(press.getInternalInventory().getStackInSlot(0)) && r.count(PRESS) == 0
                    && refused(r).equals("minecraft:gold_ingot"), "Returned tool before final gold");
            r.w.faces[4] &= ~2;
            r.w.faces[3] |= 1;
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 5 && !press.isSmash(), "Last print never arrived");
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(r.count(PRESS) == 0 && !offer(r) && r.w.pending().isEmpty(), "Bypassed disabled return face");
            r.w.faces[4] |= 2;
        }).thenWaitUntil(() -> h.assertTrue(r.count(PRESS) == 1 && press.getInternalInventory().isEmpty(), "Tool stranded"))
                .thenIdle(20).thenExecute(() -> h.assertTrue(r.count(PRINT) == 5 && r.count(PRESS) == 1
                        && r.count(GOLD) == 0 && r.w.remainders.isEmpty(), "Partial batch lost or duplicated"))
                .thenSucceed();
    }

    /** Multiplied in the terminal, a pattern brings five presses. With room for four at a time, those do all the work. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void multipliedPatternBringsAPressTooMany(GameTestHelper h) {
        var r = setup(h, "ae2:inscriber");
        InscriberBlockEntity source = (InscriberBlockEntity) h.getBlockEntity(Rig.CORE.above());
        source.getConfigManager().putSetting(Settings.INSCRIBER_BUFFER_SIZE, YesNo.NO);
        var press = (InscriberBlockEntity) r.upload();
        var pattern = PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(PRESS, 5),
                new GenericStack(GOLD, 5)}, new GenericStack[] {new GenericStack(PRINT, 5)});
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            var keys = new KeyCounter[] {new KeyCounter(), new KeyCounter()};
            keys[0].add(PRESS, 5);
            keys[1].add(GOLD, 5);
            h.assertTrue(Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(pattern, h.getLevel()), keys)
                    && r.w.pending().equals(List.of(new GenericStack(PRESS, 1), new GenericStack(GOLD, 1))), "Not four of each: " + r.w.pending());
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 5 && r.count(PRESS) == 5 && press.getInternalInventory().isEmpty(), "Still waiting, with " + r.w.pending() + " on the way");
        }).thenIdle(20).thenExecute(() -> h.assertTrue(r.count(PRINT) == 5 && r.count(PRESS) == 5 && r.w.pending().isEmpty() && r.w.remainders.isEmpty()
                && offer(r), "The workshop did not go on")).thenSucceed();
    }

    /** After a crash the press can be a few seconds ahead of the core: the batch is in there, and on its way as well. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void bothInsideAndOnItsWay(GameTestHelper h) {
        var r = setup(h, "ae2:inscriber");
        var press = (InscriberBlockEntity) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            h.assertTrue(offer(r) && r.w.pending().isEmpty(), "Refused");
            var machine = r.w.machines.get(0);
            machine.pressLoans = null;
            machine.pending.addAll(List.of(new GenericStack(PRESS, 1), new GenericStack(GOLD, 1)));
            machine.pressTargets = new int[] {press.getInternalInventory().getStackInSlot(0).isEmpty() ? 1 : 0, 2};
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 2 && r.count(PRESS) == 2 && press.getInternalInventory().isEmpty(), "Still waiting, with " + r.w.pending() + " on the way");
        }).thenIdle(20).thenExecute(() -> h.assertTrue(r.count(PRINT) == 2 && r.count(PRESS) == 2 && r.w.pending().isEmpty() && r.w.remainders.isEmpty()
                && offer(r), "The workshop did not go on")).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void preferOuterSlotWithReturnPath(GameTestHelper h) {
        var r = setup(h, "ae2:inscriber");
        r.w.faces[4] &= ~2;
        var press = (InscriberBlockEntity) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            r.push();
            h.assertTrue(PRESS.matches(press.getInternalInventory().getStackInSlot(1)), "Ignored lower return path");
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 1 && r.count(PRESS) == 1 && press.getInternalInventory().isEmpty(),
                    "Failed to return press below");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void useInstalledPressEvenWhenEarlierLanesAreEmpty(GameTestHelper h) {
        var r = setup(h, "expatternprovider:ex_inscriber");
        TileExInscriber before = (TileExInscriber) h.getBlockEntity(Rig.CORE.above());
        before.getIndexInventory(3).setItemDirect(0, PRESS.toStack());
        var press = (TileExInscriber) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            var gold = PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(GOLD, 1)}, r.outputs.toArray(GenericStack[]::new));
            var inputs = new KeyCounter();
            inputs.add(GOLD, 1);
            h.assertTrue(Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(gold, h.getLevel()),
                    new KeyCounter[]{inputs}), "Gold not admitted");
            h.assertTrue(GOLD.matches(press.getIndexInventory(3).getStackInSlot(2)), "Gold went to an empty lane");
            var next = new KeyCounter();
            next.add(GOLD, 1);
            h.assertTrue(!Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(gold, h.getLevel()),
                    new KeyCounter[]{next}), "Dispatched second gold to a lane without the required installed tool");
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 1 && r.count(PRESS) == 0
                    && PRESS.matches(press.getIndexInventory(3).getStackInSlot(0)), "Fixed press lost");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1100)
    public static void fourIndependentLanesDoNotExtractAnInstalledTwin(GameTestHelper h) {
        var r = setup(h, "expatternprovider:ex_inscriber");
        TileExInscriber before = (TileExInscriber) h.getBlockEntity(Rig.CORE.above());
        before.getIndexInventory(0).setItemDirect(0, PRESS.toStack());
        var press = (TileExInscriber) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            // Three loans must land in three distinct lanes. The installed tool in lane zero isn't one of them.
            for (int i = 1; i < 4; i++) r.push();
            var gold = PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(GOLD, 1)}, r.outputs.toArray(GenericStack[]::new));
            var inputs = new KeyCounter();
            inputs.add(GOLD, 1);
            h.assertTrue(Routing.push(r.core, r.w, PatternDetailsHelper.decodePattern(gold, h.getLevel()),
                    new KeyCounter[]{inputs}), "Fourth lane unavailable");
            h.assertTrue(!offer(r), "Fifth job overfilled a lane");
        }).thenIdle(15).thenExecute(() -> {
            for (int i = 0; i < 4; i++) {
                var lane = press.getIndexInventory(i);
                h.assertTrue(PRESS.matches(lane.getStackInSlot(0)) && lane.getStackInSlot(0).getCount() == 1
                        && GOLD.matches(lane.getStackInSlot(2)) && lane.getStackInSlot(2).getCount() == 1,
                        "Split or prematurely extracted inputs in lane " + i);
            }
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(PRINT) == 4 && r.count(PRESS) == 3, "Waiting for four prints and three loans");
        }).thenIdle(30).thenExecute(() -> {
            h.assertTrue(PRESS.matches(press.getIndexInventory(0).getStackInSlot(0)) && r.count(PRINT) == 4
                    && r.count(PRESS) == 3 && r.count(GOLD) == 0, "Extracted a fixed press or duplicated a loan");
            for (int i = 1; i < 4; i++) h.assertTrue(press.getIndexInventory(i).isEmpty(), "Occupied lane after delivery");
        }).thenSucceed();
    }

    /** With separate sides off the machine shows all lanes at once; one job must still stay in one lane. */
    @GameTest(template = "empty")
    public static void unsplitLanesNeverShareAJob(GameTestHelper h) {
        var r = setup(h, "expatternprovider:ex_inscriber");
        appeng.api.util.IConfigurableObject tile = (appeng.api.util.IConfigurableObject) h.getBlockEntity(Rig.CORE.above());
        tile.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.NO);
        var press = (TileExInscriber) r.upload();
        var siliconPress = AEItemKey.of(AEItems.SILICON_PRESS.stack());
        var silicon = AEItemKey.of(AEItems.SILICON.stack());
        var other = PatternDetailsHelper.decodePattern(PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(siliconPress, 1), new GenericStack(silicon, 1)},
                new GenericStack[] {new GenericStack(AEItemKey.of(AEItems.SILICON_PRINT.stack()), 1)}), h.getLevel());
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            int sent = 0;
            for (int i = 0; i < 4; i++) {
                var keys = new KeyCounter[] {new KeyCounter(), new KeyCounter()};
                keys[0].add(siliconPress, 1);
                keys[1].add(silicon, 1);
                if (i % 2 == 0 ? offer(r) : Routing.push(r.core, r.w, other, keys)) sent++;
            }
            var seen = new StringBuilder("sent=" + sent + " pending=" + r.w.pending());
            boolean good = sent > 0 && r.w.pending().isEmpty();
            for (int i = 0; i < 4; i++) {
                var lane = press.getIndexInventory(i);
                int[] count = new int[4];
                for (int slot = 0; slot < lane.size(); slot++) {
                    var stack = lane.getStackInSlot(slot);
                    var kinds = List.of(PRESS, GOLD, siliconPress, silicon);
                    for (int k = 0; k < 4; k++) if (kinds.get(k).matches(stack)) count[k] += stack.getCount();
                    seen.append(' ').append(stack);
                }
                seen.append(" |");
                good &= count[0] == count[1] && count[2] == count[3] && (count[0] == 0 || count[2] == 0);
            }
            h.assertTrue(good, "Job split across lanes: " + seen);
        }).thenSucceed();
    }

    /** Redstone and printed silicon fit every processor, so only the lane tells which job they belong to. */
    @GameTest(template = "empty", timeoutTicks = 1100)
    public static void unsplitLanesKeepTwoProcessorsApart(GameTestHelper h) {
        var r = setup(h, "expatternprovider:ex_inscriber");
        appeng.api.util.IConfigurableObject tile = (appeng.api.util.IConfigurableObject) h.getBlockEntity(Rig.CORE.above());
        tile.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.NO);
        var press = (TileExInscriber) r.upload();
        var engineering = AEItemKey.of(AEItems.ENGINEERING_PROCESSOR_PRINT.stack());
        var redstone = AEItemKey.of(Items.REDSTONE);
        var silicon = AEItemKey.of(AEItems.SILICON_PRINT.stack());
        var products = List.of(AEItemKey.of(AEItems.LOGIC_PROCESSOR.stack()), AEItemKey.of(AEItems.ENGINEERING_PROCESSOR.stack()));
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            for (int i = 0; i < 4; i++) {
                var parts = List.of(i % 2 == 0 ? PRINT : engineering, redstone, silicon);
                var pattern = PatternDetailsHelper.decodePattern(PatternDetailsHelper.encodeProcessingPattern(
                        parts.stream().map(k -> new GenericStack(k, 1)).toArray(GenericStack[]::new),
                        new GenericStack[] {new GenericStack(products.get(i % 2), 1)}), h.getLevel());
                var keys = new KeyCounter[3];
                for (int k = 0; k < 3; k++) (keys[k] = new KeyCounter()).add(parts.get(k), 1);
                h.assertTrue(Routing.push(r.core, r.w, pattern, keys) && r.w.pending().isEmpty(), "Job " + i + " not accepted");
            }
            var seen = new StringBuilder();
            boolean good = true;
            for (int i = 0; i < 4; i++) {
                var lane = press.getIndexInventory(i);
                good &= lane.getStackInSlot(0).getCount() == 1 && lane.getStackInSlot(1).getCount() == 1
                        && lane.getStackInSlot(2).getCount() == 1;
                for (int slot = 0; slot < 4; slot++) seen.append(' ').append(lane.getStackInSlot(slot));
                seen.append(" |");
            }
            h.assertTrue(good, "Jobs mixed across lanes: " + seen);
        }).thenWaitUntil(() -> {
            r.power();
            h.assertTrue(r.count(products.get(0)) == 2 && r.count(products.get(1)) == 2, "Waiting for both processors");
        }).thenSucceed();
    }
}
