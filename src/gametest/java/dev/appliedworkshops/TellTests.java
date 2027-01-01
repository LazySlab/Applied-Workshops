package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEItems;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Upgrade;
import mekanism.api.math.FloatingLong;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** What the list and the machines say about themselves has to be true: at work, out of power, waiting for something, or nothing at all. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class TellTests {
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), IRON = AEItemKey.of(Items.IRON_INGOT), SAND = AEItemKey.of(Items.SAND), DUST = AEItemKey.of(AutoRig.item("mekanism:dust_iron"));

    private static CompoundTag page(AutoRig rig) { return CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0); }
    private static CompoundTag listed(AutoRig rig) { return page(rig).getCompound("selected"); }
    private static CompoundTag shown(AutoRig rig, int machine) { return page(rig).getList("machines", Tag.TAG_COMPOUND).getCompound(machine); }
    private static TileEntityMekanism mek(AutoRig rig) { return (TileEntityMekanism) rig.tile(0); }

    private static AutoRig rig(GameTestHelper h, ItemStack... patterns) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        if (patterns.length > 0) rig.w.resize(1);
        for (int i = 0; i < patterns.length; i++) rig.w.patterns.set(i, patterns[i]);
        rig.r.core.network().patternsChanged();
        return rig;
    }

    /** It has some left, but too little for a single tick. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aTinyRestIsNoPower(GameTestHelper h) { rest(h, 0, 50); }
    /** With all of its upgrades it takes a quarter of its battery each time, so nearly that much can be left. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aTenthIsNoPowerEither(GameTestHelper h) { rest(h, 8, 5000); }

    private static void rest(GameTestHelper h, int speed, long needs) {
        var rig = rig(h);
        rig.feed(0, 4, SAND, 0);
        boolean[] on = {true};
        long[] last = {0, 0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SAND, 1000);
            rig.upload("mekanism:enrichment_chamber", tile -> ((TileEntityMekanism) tile).getComponent().addUpgrades(Upgrade.SPEED, speed));
            h.onEachTick(() -> {
                if (on[0]) rig.power();
                long now = mek(rig).getEnergyContainers(null).get(0).getEnergy().longValue();
                if (now != last[0]) last[1] = h.getTick();
                last[0] = now;
            });
        }).thenWaitUntil(() -> h.assertTrue(rig.w.machines.get(0).draws > 0, "Waiting for the chamber")).thenIdle(60).thenExecute(() -> {
            on[0] = false;
            rig.r.room.energy = 7;
            mek(rig).getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(needs * 7 / 2));
        }).thenWaitUntil(() -> h.assertTrue(h.getTick() - last[1] > 40, "Still running with " + last[0])).thenIdle(1300).thenExecute(() -> {
            h.assertTrue(last[0] > 0 && last[0] < needs, "It should have stopped with something left, and has " + last[0]);
            h.assertTrue(listed(rig).contains("flat"), "It stopped a minute ago with " + last[0] + " J of the " + needs + " that it needs, and the list says " + listed(rig));
        }).thenSucceed();
    }

    /** The power is cut with a long queue. That it waits for more is not news then. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void noPowerOnBothSides(GameTestHelper h) {
        var rig = rig(h, pattern(of(DUST, 1), of(IRON, 1)));
        var order = new Cpu(rig.r.core, DUST, 1000, 3, of(IRON, 1));
        boolean[] on = {true};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("mekanism:crusher", tile -> {});
            h.onEachTick(() -> {
                if (on[0]) rig.power();
                order.tick();
            });
        }).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) >= 2, "Waiting for the second dust")).thenExecute(() -> {
            on[0] = false;
            rig.r.room.energy = 0;
            mek(rig).getEnergyContainers(null).get(0).setEnergy(FloatingLong.ZERO);
        }).thenIdle(700).thenExecute(() -> h.assertTrue(listed(rig).contains("flat") && !shown(rig, 0).getBoolean("busy"),
                "Without any power the list says " + listed(rig) + ", and the machine busy=" + shown(rig, 0).getBoolean("busy"))).thenSucceed();
    }

    /** The chamber cannot do that recipe, and the stand has not done anything yet. Both have nothing to do, and do not wait for what the crusher has no room for. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void whoCannotDoItDoesNotWaitForIt(GameTestHelper h) {
        AEItemKey redstone = AEItemKey.of(Items.REDSTONE), enriched = AEItemKey.of(AutoRig.item("mekanism:enriched_redstone"));
        var rig = rig(h, pattern(of(DUST, 1), of(IRON, 1)), pattern(of(enriched, 1), of(redstone, 1)));
        Cpu small = new Cpu(rig.r.core, enriched, 1, 0, of(redstone, 1)), order = new Cpu(rig.r.core, DUST, 1000, 3, of(IRON, 1));
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("mekanism:crusher", tile -> {});
            rig.upload("mekanism:enrichment_chamber", tile -> {});
            rig.upload("minecraft:brewing_stand", tile -> ((Container) tile).setItem(4, new ItemStack(Items.BLAZE_POWDER)));
            small.tick();
        }).thenWaitUntil(() -> h.assertTrue(rig.count(enriched) == 1, "Waiting for the small order")).thenExecute(() -> h.onEachTick(order::tick)).thenIdle(700).thenExecute(() -> {
            for (int i : new int[] {1, 2}) h.assertTrue(!shown(rig, i).getBoolean("busy") && !shown(rig, i).contains("refused"), "Machine " + i + " has nothing to do, and says " + shown(rig, i));
        }).thenIdle(700).thenExecute(() -> h.assertTrue(rig.count(DUST) >= 4 && shown(rig, 0).getBoolean("busy") && !listed(rig).contains("waiting"),
                "All is well, " + rig.count(DUST) + " are done, and the list says " + listed(rig))).thenSucceed();
    }

    /** One furnace makes stone on demand, the other one uses it up. Whatever has just come is not missing. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void whatHasJustBeenMadeIsNotMissing(GameTestHelper h) {
        var rig = rig(h);
        new RealCpu(rig);
        AEItemKey stone = AEItemKey.of(Items.STONE), cobble = AEItemKey.of(Items.COBBLESTONE), smooth = AEItemKey.of(Items.SMOOTH_STONE);
        var maker = new Workshop("Maker");
        rig.r.room.workshops.add(maker);
        maker.resize(1);
        maker.patterns.set(0, pattern(of(stone, 1), of(cobble, 1)));
        rig.w.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        rig.feed(0, 4, stone, 1);
        rig.r.core.changed();
        int[] ticks = {0, 0};
        h.startSequence().thenWaitUntil(() -> rig.online(stone)).thenExecute(() -> {
            rig.stock(cobble, 64);
            for (var w : new Workshop[] {rig.w, maker}) rig.upload(w, "minecraft:furnace", tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL, 8)));
            h.onEachTick(() -> {
                if (((Container) rig.tile(0)).getItem(0).isEmpty()) return;
                ticks[0]++;
                if (listed(rig).contains("missing")) ticks[1]++;
            });
        }).thenWaitUntil(() -> h.assertTrue(rig.count(smooth) >= 3, "Waiting for three of them: " + rig.count(smooth))).thenExecute(() ->
                h.assertTrue(ticks[1] == 0, "Of " + ticks[0] + " ticks that it had its stone, the list said for " + ticks[1] + " that there is none")).thenSucceed();
    }

    /** One piece for two furnaces leaves room for more. A thousand do not, and there another furnace would help. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void howMuchThereIsToDo(GameTestHelper h) {
        var rig = rig(h, pattern(of(IRON, 1), of(RAW, 1)));
        Cpu small = new Cpu(rig.r.core, IRON, 1, 0, of(RAW, 1)), big = new Cpu(rig.r.core, IRON, 1000, 3, of(RAW, 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 0; i < 2; i++) rig.upload("minecraft:furnace", tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL, 20)));
            h.assertTrue(listed(rig).getInt("busy") == 0, "Nothing to do yet, and the list says " + listed(rig));
            small.tick();
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(listed(rig).getInt("busy") == 1, "One piece for two furnaces, and the list says " + listed(rig));
            h.onEachTick(big::tick);
        }).thenWaitUntil(() -> h.assertTrue(listed(rig).getInt("busy") == 2, "Waiting until both are full, and the list says " + listed(rig))).thenExecute(() -> h.assertTrue(big.done >= 120,
                "There was room for more after " + big.done)).thenIdle(100).thenExecute(() -> h.assertTrue(listed(rig).getInt("busy") == 2, "Both are full, and the list says " + listed(rig))).thenSucceed();
    }

    /** Nobody feeds it and nobody orders anything. Only of a whole installation we know that it might work all by itself. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void whatNobodyFeedsRests(GameTestHelper h) {
        var rig = rig(h);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.upload("minecraft:furnace", tile -> ((Container) tile).setItem(2, new ItemStack(Items.IRON_INGOT, 5))))
                .thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 5 && listed(rig).getInt("busy") == 2, "Waiting for what lay in there")).thenIdle(1250)
                .thenExecute(() -> h.assertTrue(!listed(rig).contains("busy"), "Nothing has moved for a minute, and the list says " + listed(rig))).thenSucceed();
    }

    /** One batch and nothing else to do. Some use it up at once, and then take their time. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void busyUntilItIsDone(GameTestHelper h) {
        var model = new ItemStack(AutoRig.item("hostilenetworks:data_model"));
        model.getOrCreateTagElement("data_model").putString("id", "hostilenetworks:zombie");
        model.getOrCreateTagElement("data_model").putInt("data", 400);
        busy(h, "hostilenetworks:sim_chamber", tile -> tile.getCapability(ForgeCapabilities.ITEM_HANDLER).orElseThrow(IllegalStateException::new).insertItem(0, model, false), of(AEItemKey.of(AutoRig.item("hostilenetworks:overworld_prediction")), 1), (rig, tick) -> rig.power(),
                of(AEItemKey.of(AutoRig.item("hostilenetworks:prediction_matrix")), 1));
    }
    /** A thousand ticks for a single one, whatever the upgrades. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void busyForAThousandTicks(GameTestHelper h) {
        AEKey antimatter = MekanismKey.of(MekanismGases.ANTIMATTER.getStack(1));
        busy(h, "mekanism:antiprotonic_nucleosynthesizer", tile -> {}, of(AEItemKey.of(Items.WITHER_SKELETON_SKULL), 1), (rig, tick) -> rig.r.core.receiveEnergy(45_000, false), // It takes 40 000 a tick.
                of(AEItemKey.of(Items.SKELETON_SKULL), 1), of(antimatter, 5));
    }

    private static void busy(GameTestHelper h, String id, Consumer<BlockEntity> prepare, appeng.api.stacks.GenericStack out, ObjLongConsumer<AutoRig> power, appeng.api.stacks.GenericStack... in) {
        var rig = rig(h, pattern(out, in));
        rig.drive.getInternalInventory().setItemDirect(1, new ItemStack(AMItems.CHEMICAL_CELL_1K.get()));
        var order = new Cpu(rig.r.core, out.what(), 1, 0, in);
        long[] at = {0, -1, -1};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload(id, prepare);
            h.onEachTick(() -> power.accept(rig, h.getTick()));
        }).thenIdle(150).thenExecute(() -> {
            order.tick();
            h.assertTrue(order.done == 1, "It did not take it");
            at[0] = h.getTick();
        }).thenWaitUntil(() -> {
            if (rig.count(out.what()) == 0) {
                if (at[1] < 0 && !shown(rig, 0).getBoolean("busy")) at[1] = h.getTick() - at[0];
                if (at[2] < 0 && !listed(rig).contains("busy")) at[2] = h.getTick() - at[0];
            }
            h.assertTrue(rig.count(out.what()) == out.amount(), "Waiting for the product");
        }).thenExecute(() -> h.assertTrue(at[1] < 0 && at[2] < 0, "It took " + (h.getTick() - at[0]) + " ticks. The machine went dark after " + at[1] + ", and the list after " + at[2])).thenSucceed();
    }

    /** Somebody has put a pattern for a furnace into the workshop of the dissolution chambers. They take the dust, and nothing ever comes of it. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aPatternInTheWrongWorkshop(GameTestHelper h) {
        var rig = rig(h, pattern(of(IRON, 1), of(DUST, 1)));
        var order = new Cpu(rig.r.core, IRON, 64, 3, of(DUST, 1));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            for (int i = 0; i < 2; i++) rig.upload("industrialforegoing:dissolution_chamber", tile -> {});
            h.onEachTick(() -> {
                rig.power();
                order.tick();
            });
        }).thenWaitUntil(() -> {
            h.assertTrue(listed(rig).contains("stalled"), "The list does not say which workshop it is: " + listed(rig));
            for (int i = 0; i < 2; i++) h.assertTrue(shown(rig, i).contains("stalled"), "Machine " + i + " does not say that it does nothing: " + shown(rig, i));
        }).thenSucceed();
    }

    /** Something to smelt, but nothing to burn. Nobody could tell from a green light, and once there is some coal it is over. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void noCoalForTheSupply(GameTestHelper h) { cold(h, rig(h)); }
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void noCoalForAnOrder(GameTestHelper h) { cold(h, rig(h, pattern(of(IRON, 1), of(RAW, 1)))); }

    private static void cold(GameTestHelper h, AutoRig rig) {
        long[] at = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("minecraft:furnace", tile -> {});
            rig.stock(RAW, 500);
            if (rig.w.automatic()) rig.feed(0, -1, RAW, 0);
            else new Cpu(rig.r.core, IRON, 1, 0, of(RAW, 1)).tick();
            at[0] = h.getTick();
        }).thenWaitUntil(() -> h.assertTrue(shown(rig, 0).contains("stalled") && listed(rig).contains("stalled"), "Nobody says that it does nothing: " + shown(rig, 0))).thenExecute(() -> {
            h.assertTrue(h.getTick() - at[0] >= 1200 && !shown(rig, 0).contains("busy"), "Too soon, after " + (h.getTick() - at[0]) + " ticks");
            ((Container) rig.tile(0)).setItem(1, new ItemStack(Items.COAL));
        }).thenIdle(110).thenExecute(() -> h.assertTrue(!shown(rig, 0).contains("stalled") && !listed(rig).contains("stalled"), "It is burning now")).thenSucceed();
    }

    /** Coal is no work, and if there is no ore for anybody the page already says so. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void onlyCoalIsNothingToDo(GameTestHelper h) {
        var rig = rig(h);
        rig.feed(0, -1, RAW, 0);
        rig.feed(1, -1, AEItemKey.of(Items.COAL), 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("minecraft:furnace", tile -> {});
            rig.stock(AEItemKey.of(Items.COAL), 100);
        }).thenIdle(1600).thenExecute(() -> h.assertTrue(((Container) rig.tile(0)).getItem(1).getCount() > 1 && !shown(rig, 0).contains("stalled") && listed(rig).contains("missing"),
                "Waits for ore: " + listed(rig))).thenSucceed();
    }

    /**
     * One ore if it takes three, and a press that nobody has brought any gold for. There is no reason to go and look at those. The sand that a
     * furnace has left when its coal runs out is less than the pattern sends as well, but still enough for something.
     */
    @GameTest(template = "empty", timeoutTicks = 5000)
    public static void tooLittleIsNothingToDo(GameTestHelper h) {
        AEItemKey press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.asItem()), print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT.asItem()), glass = AEItemKey.of(Items.GLASS);
        var rig = rig(h, pattern(of(DUST, 4), of(RAW, 3)), pattern(of(print, 1), of(press, 1), of(AEItemKey.of(Items.GOLD_INGOT), 1)), pattern(of(glass, 64), of(SAND, 64)));
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("mekanism:enrichment_chamber", tile -> ((TileEntityMekanism) tile).getInventorySlots(null).get(0).setStack(new ItemStack(Items.RAW_IRON)));
            rig.upload("ae2:inscriber", tile -> ((InscriberBlockEntity) tile).getInternalInventory().setItemDirect(0, press.toStack()));
        }).thenIdle(1700).thenExecute(() -> {
            for (int i : new int[] {0, 1}) h.assertTrue(!shown(rig, i).contains("stalled"), "Machine " + i + " is said to be stuck: " + shown(rig, i));
            h.assertTrue(!listed(rig).contains("stalled") && mek(rig).getInventorySlots(null).get(0).getStack().getCount() == 1, "The list says " + listed(rig));
            rig.upload("minecraft:furnace", tile -> ((Container) tile).setItem(0, new ItemStack(Items.SAND, 30)));
        }).thenWaitUntil(() -> h.assertTrue(shown(rig, 2).contains("stalled") && listed(rig).contains("stalled"), "Nobody says that the furnace has no coal: " + shown(rig, 2))).thenSucceed();
    }

    /** One and a half minutes for a single piece of coal. What is going on in there is known to only one of its twenty-seven blocks. */
    @GameTest(template = "empty", timeoutTicks = 9000)
    public static void anOvenTakesItsTime(GameTestHelper h) {
        AEItemKey coal = AEItemKey.of(Items.COAL), coke = AEItemKey.of(AutoRig.item("immersiveengineering:coal_coke"));
        var rig = rig(h);
        var plan = MultiblockHandler.getByUniqueName(new ResourceLocation("immersiveengineering:multiblocks/coke_oven"));
        var at = rig.ground(new Vec3i(3, 3, 3));
        for (var part : plan.getStructure(rig.r.storage)) rig.put(at, part.pos().getX(), part.pos().getY(), part.pos().getZ(), part.state());
        h.assertTrue(plan.createStructure(rig.r.storage, at.offset(plan.getTriggerOffset()), Direction.SOUTH, h.makeMockPlayer()), "The oven did not form");
        var set = rig.install(at, new Vec3i(3, 3, 3), new BlockPos(1, 1, 1));
        MarkTests.in(h, rig.w, Direction.UP, at.offset(1, 2, 1));
        // Only the coke. There is no cell for creosote, and while ME has no room for something nobody says that the oven is stuck.
        rig.r.ok(MarkTests.mark(rig, set, at.offset(1, 0, 1), Direction.DOWN, 0, 2));
        rig.feed(0, -1, coal, 0);
        long[] longest = {0, 0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(coal, 64);
            h.onEachTick(() -> {
                longest[0] = Math.max(longest[0], rig.w.machines.get(0).idle(rig.r.storage));
                if (rig.count(coke) < 4 && shown(rig, 0).contains("stalled")) longest[1]++;
            });
        }).thenWaitUntil(() -> h.assertTrue(rig.count(coke) >= 4, "Waiting for coke: " + rig.count(coke)))
                .thenExecute(() -> h.assertTrue(longest[0] > 1300 && longest[1] == 0, "Said to be stuck for " + longest[1] + " ticks, and nothing moved for " + longest[0])).thenSucceed();
    }

    /** A server that has just started knows nothing of what was before, and must not say that nobody has done anything for a minute. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void aFullFurnaceAfterARestart(GameTestHelper h) {
        var rig = rig(h, pattern(of(IRON, 1), of(RAW, 1)));
        var order = new Cpu(rig.r.core, IRON, 1000, 3, of(RAW, 1));
        long[] at = {0, 0, 0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.upload("minecraft:furnace", tile -> ((Container) tile).setItem(1, new ItemStack(Items.COAL, 20)));
            h.onEachTick(order::tick);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= 2 && rig.w.machines.get(0).idle(rig.r.storage) == 20, "Waiting for the second one")).thenExecute(() -> {
            rig.w.machines.set(0, RoomStore.readMachine(RoomStore.writeMachine(rig.w.machines.get(0))));
            at[0] = rig.count(IRON);
        }).thenIdle(3).thenExecute(() -> h.onEachTick(() -> {
            if (rig.count(IRON) > at[0]) return;
            at[1]++;
            if (listed(rig).contains("waiting") && !shown(rig, 0).getBoolean("busy")) at[2]++;
        })).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) > at[0], "Waiting for the next one")).thenExecute(() ->
                h.assertTrue(at[2] == 0, "It goes on smelting, but for " + at[2] + " of " + at[1] + " ticks the list said that it waits")).thenSucceed();
    }
}
