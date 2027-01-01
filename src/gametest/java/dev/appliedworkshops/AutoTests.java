package dev.appliedworkshops;

import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.buuz135.industrial.item.HydroponicSimulationProcessorItem;
import com.buuz135.industrial.utils.IFAttachments;
import com.glodblock.github.extendedae.common.tileentities.TileExInscriber;
import com.hrznstudio.titanium.block.tile.ActiveTile;
import com.hrznstudio.titanium.block.tile.PoweredTile;
import com.hrznstudio.titanium.component.inventory.InventoryComponent;
import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

/** Machines in a workshop without a provider run by themselves for as long as they are fed. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AutoTests {
    private static final AEItemKey WHEAT = AEItemKey.of(Items.WHEAT), SEEDS = AEItemKey.of(Items.WHEAT_SEEDS);
    private static final AEItemKey IRON = AEItemKey.of(Items.IRON_INGOT);

    /** The player's processor and seed stay, although the seeds it grows are the very kind it is also being fed. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void simulatedBedShipsWithoutAProvider(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, 4, SEEDS, 1);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SEEDS, 1); // Only for the seed slot. Everything beyond it was grown.
            simulatedBed(rig);
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(WHEAT) >= 2 && rig.count(SEEDS) >= 2, "Waiting for two harvests");
        }).thenExecute(() -> {
            var tile = rig.tile(0);
            h.assertTrue(slots(tile, "simulation").getStackInSlot(0).is(AutoRig.item("industrialforegoing:hydroponic_simulation_processor"))
                    && slots(tile, "augments").getStackInSlot(0).is(AutoRig.item("industrialforegoing:speed_addon_tier_2"))
                    && slots(tile, "seed").getStackInSlot(0).is(Items.WHEAT_SEEDS), "The player's own things were taken out");
            rig.withdraw();
        }).thenSucceed();
    }

    private static Machine simulatedBed(AutoRig rig) {
        rig.h.assertTrue(HydroponicSimulationProcessorItem.calculateEfficiency(200) == 1, "The bed grows less than one of each");
        return rig.upload("industrialforegoing:simulated_hydroponic_bed", AutoTests::growsWheat);
    }

    static void growsWheat(BlockEntity bed) {
        var lookup = bed.getLevel().registryAccess();
        var processor = new ItemStack(AutoRig.item("industrialforegoing:hydroponic_simulation_processor"));
        var simulation = new CompoundTag();
        simulation.put("Crop", SEEDS.toStack().save(lookup));
        simulation.putLong("Executions", 200);
        var stats = new CompoundTag();
        for (var drop : new Item[] {Items.WHEAT, Items.WHEAT_SEEDS}) {
            var stat = new CompoundTag();
            stat.put("Stack", new ItemStack(drop).save(lookup));
            stat.putLong("Count", 200);
            stats.put(Integer.toString(stats.size()), stat);
        }
        simulation.put("Stats", stats);
        processor.set(IFAttachments.HYDROPONIC_SIMULATION_PROCESSOR, simulation);
        slots(bed, "simulation").setStackInSlot(0, processor);
        slots(bed, "augments").setStackInSlot(0, new ItemStack(AutoRig.item("industrialforegoing:speed_addon_tier_2")));
    }

    /** A dozen presses for eight inscribers must not all end up in the first one. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void whatIsScarceIsShared(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        AEItemKey coal = AEItemKey.of(Items.COAL);
        for (int i = 0; i < 8; i++) rig.upload("minecraft:furnace", tile -> {});
        h.startSequence().thenWaitUntil(() -> rig.online(coal)).thenExecute(() -> {
            rig.stock(coal, 12);
            rig.feed(0, -1, coal, 0);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(coal) == 0, "Still in stock: " + rig.count(coal))).thenExecute(() -> {
            var got = rig.w.machines.stream().mapToInt(m -> ((FurnaceBlockEntity) rig.r.storage.getBlockEntity(m.pos)).getItem(1).getCount()).sorted().boxed().toList();
            h.assertTrue(got.equals(List.of(1, 1, 1, 1, 2, 2, 2, 2)), "They got " + got);
        }).thenWaitUntil(() -> h.assertTrue(CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0)
                .getCompound("selected").contains("missing"), "Nobody hears that the coal is used up")).thenExecute(() -> {
            while (!rig.w.machines.isEmpty()) rig.withdraw();
        }).thenSucceed();
    }

    /** What the guide says about being quick: every inscriber, just as it comes, keeps a press of its own, and the pattern does not mention it. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void pressesThatStayAllWorkAtOnce(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS), gold = AEItemKey.of(Items.GOLD_INGOT), print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT);
        AEItemKey redstone = AEItemKey.of(Items.REDSTONE), silicon = AEItemKey.of(AEItems.SILICON_PRINT), processor = AEItemKey.of(AEItems.LOGIC_PROCESSOR);
        var last = new Workshop("Last");
        rig.r.room.workshops.add(last);
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        for (var w : List.of(rig.w, last)) w.resize(1);
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(gold, 1)), List.of(new GenericStack(print, 1))));
        last.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(Stream.of(print, redstone, silicon).map(part -> new GenericStack(part, 1)).toList(),
                List.of(new GenericStack(processor, 1))));
        rig.r.core.network().patternsChanged();
        for (int i = 0; i < 4; i++) rig.upload("ae2:inscriber", tile -> {});
        for (int i = 0; i < 2; i++) rig.upload(last, "ae2:inscriber", tile -> {});
        long[] start = {0};
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> rig.online(press)).thenExecute(() -> {
            rig.stock(press, 6);
            rig.feed(0, -1, press, 1);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(press) == 2, "Presses left: " + rig.count(press))).thenIdle(40).thenExecute(() -> {
            h.assertTrue(rig.count(press) == 2, "Took more than one each");
            for (int i = 0; i < 8; i++) h.assertTrue(order(rig, print, gold), "Did not take piece " + i);
            start[0] = rig.r.level.getGameTime();
        }).thenWaitUntil(() -> h.assertTrue(rig.count(print) == 8, "Printed " + rig.count(print))).thenExecute(() -> {
            long took = rig.r.level.getGameTime() - start[0];
            LogUtils.getLogger().info("AW_PRESSES 8 prints in 4 inscribers took {} ticks", took);
            h.assertTrue(took < 420, "One after the other: " + took);
            h.assertTrue(rig.count(press) == 2, "A press came back: " + rig.count(press));
            rig.take(print, 8);
            for (int i = 0; i < 4; i++) h.assertTrue(order(rig, processor, print, redstone, silicon), "Did not take set " + i);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(processor) == 4, "Finished " + rig.count(processor))).thenExecute(() -> {
            while (!rig.w.machines.isEmpty()) rig.withdraw();
            while (!last.machines.isEmpty()) rig.withdraw(last);
        }).thenSucceed();
    }

    /** An extended one has four lanes. The guide says four presses, and that is one for each, or three of them would stand still. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void everyLaneGetsItsPress(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey press = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS), gold = AEItemKey.of(Items.GOLD_INGOT), print = AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRINT);
        rig.w.resize(1);
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(gold, 1)), List.of(new GenericStack(print, 1))));
        rig.r.core.network().patternsChanged();
        int[] pieces = {0};
        rig.upload("extendedae:ex_inscriber", tile -> {});
        rig.upload("extendedae:ex_inscriber", tile -> ((TileExInscriber) tile).getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES));
        Arrays.fill(rig.w.faces, 1 | 2 | 64); // The gold goes in from beside.
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> rig.online(press)).thenExecute(() -> {
            rig.stock(press, 10);
            rig.feed(0, -1, press, 4);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(press) == 2, "Presses left: " + rig.count(press))).thenIdle(40).thenExecute(() -> {
            h.assertTrue(rig.count(press) == 2, "Took more than one for each lane");
            for (int machine = 0; machine < 2; machine++) for (int lane = 0; lane < TileExInscriber.MAX_THREAD; lane++) {
                var top = ((TileExInscriber) rig.tile(machine)).getIndexInventory(lane).getStackInSlot(0);
                h.assertTrue(press.matches(top) && top.getCount() == 1, "Machine " + machine + ", lane " + lane + ": " + top);
            }
        }).thenWaitUntil(() -> {
            if (pieces[0] < 8 && order(rig, print, gold)) pieces[0]++;
            h.assertTrue(pieces[0] == 8, "Took " + pieces[0] + " pieces");
        }).thenWaitUntil(() -> {
            for (int machine = 0; machine < 2; machine++) for (int lane = 0; lane < TileExInscriber.MAX_THREAD; lane++) {
                h.assertTrue(((TileExInscriber) rig.tile(machine)).getProcessingTime(lane) > 0, "Machine " + machine + ", lane " + lane + " stands still");
            }
        }).thenWaitUntil(() -> h.assertTrue(rig.count(print) == 8, "Printed " + rig.count(print))).thenExecute(() -> {
            // One that was taken out by hand is put back where it is missing.
            var lanes = (TileExInscriber) rig.tile(0);
            lanes.getIndexInventory(2).setItemDirect(0, ItemStack.EMPTY);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(press) == 1, "Presses left: " + rig.count(press))).thenExecute(() -> {
            for (int lane = 0; lane < TileExInscriber.MAX_THREAD; lane++) {
                var top = ((TileExInscriber) rig.tile(0)).getIndexInventory(lane).getStackInSlot(0);
                h.assertTrue(press.matches(top) && top.getCount() == 1, "Lane " + lane + " after one was taken: " + top);
            }
            while (!rig.w.machines.isEmpty()) rig.withdraw();
        }).thenSucceed();
    }

    /** Half of one would be in the way for good once its machine is taken elsewhere. Only what is larger than the machine goes in bit by bit. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void batchesGoInWhole(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        AEItemKey raw = AEItemKey.of(Items.RAW_IRON), many = AEItemKey.of(Items.IRON_BLOCK);
        rig.w.resize(1);
        rig.w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(raw, 3)), List.of(new GenericStack(IRON, 3))));
        rig.w.patterns.set(1, PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(raw, 40), new GenericStack(raw, 60)), List.of(new GenericStack(many, 11))));
        var network = rig.r.core.network();
        network.patternsChanged();
        // Without any coal they keep what they get.
        for (int i = 0; i < 2; i++) rig.upload("minecraft:furnace", tile -> {});
        ToIntFunction<AEItemKey> push = product -> {
            var pattern = network.getAvailablePatterns().stream().filter(known -> known.getPrimaryOutput().what().equals(product)).findFirst().orElseThrow();
            for (int taken = 0; ; taken++) {
                var poured = new KeyCounter();
                poured.add(raw, product.equals(many) ? 100 : 3);
                if (!network.pushPattern(pattern, new KeyCounter[] {poured})) return taken;
            }
        };
        IntUnaryOperator inside = i -> ((FurnaceBlockEntity) rig.tile(i)).getItem(0).getCount();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(push.applyAsInt(IRON) == 42 && inside.applyAsInt(0) == 63 && inside.applyAsInt(1) == 63 && rig.w.pending().isEmpty(),
                    "They hold " + inside.applyAsInt(0) + " and " + inside.applyAsInt(1) + ", with " + rig.w.pending() + " in line");
            h.assertTrue(push.applyAsInt(many) == 0, "There is no room for all of it, and no need for a bit of it");
            ((FurnaceBlockEntity) rig.tile(1)).setItem(0, ItemStack.EMPTY);
            h.assertTrue(push.applyAsInt(many) == 1 && inside.applyAsInt(1) == 64 && rig.w.pending().stream().mapToLong(GenericStack::amount).sum() == 36,
                    "It holds " + inside.applyAsInt(1) + ", with " + rig.w.pending() + " in line");
        }).thenExecute(() -> {
            while (!rig.w.machines.isEmpty()) rig.withdraw();
        }).thenSucceed();
    }

    /** One of it, as a crafting CPU sends it. */
    private static boolean order(AutoRig rig, AEItemKey product, AEItemKey... parts) {
        var network = rig.r.core.network();
        var pattern = network.getAvailablePatterns().stream().filter(known -> known.getPrimaryOutput().what().equals(product)).findFirst().orElseThrow();
        var keys = Arrays.stream(parts).map(part -> {
            var counter = new KeyCounter();
            counter.add(part, 1);
            return counter;
        }).toArray(KeyCounter[]::new);
        return network.pushPattern(pattern, keys);
    }

    static InventoryComponent<?> slots(BlockEntity tile, String name) {
        return ((ActiveTile<?>) tile).getMultiInventoryComponent().getInventoryHandlers().stream()
                .filter(inv -> inv.getName().equals(name)).findFirst().orElseThrow();
    }

    /** The bed with the crop on top of it, fed with water and ether. The seeds it does not plant again come along. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void bedShipsItsHarvest(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var level = rig.r.storage;
        var size = new Vec3i(1, 2, 1);
        var at = rig.ground(size);
        AEKey water = AEFluidKey.of(Fluids.WATER);
        AEKey ether = AEFluidKey.of(BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse("industrialforegoing:ether_gas")).orElseThrow());
        level.setBlockAndUpdate(at, AutoRig.block("industrialforegoing:hydroponic_bed").defaultBlockState());
        level.setBlockAndUpdate(at.above(), Blocks.WHEAT.defaultBlockState());
        var bed = level.getBlockEntity(at);
        var processor = new ItemStack(AutoRig.item("industrialforegoing:hydroponic_simulation_processor"));
        slots(bed, "simulation").setStackInSlot(0, processor);
        slots(bed, "augments").setStackInSlot(0, new ItemStack(AutoRig.item("industrialforegoing:speed_addon_tier_2")));
        PartTests.nameAll(h, rig.w, rig.install(at, size, BlockPos.ZERO));
        rig.feed(0, 4, water, 0);
        rig.feed(1, 4, ether, 0);
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenExecute(() -> {
            rig.stock(water, 10_000);
            rig.stock(ether, 100);
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(WHEAT) >= 2 && rig.count(SEEDS) >= 2, "Waiting for the harvest, on top is " + level.getBlockState(at.above()));
        }).thenExecute(() -> h.assertTrue(slots(bed, "simulation").getStackInSlot(0).is(processor.getItem())
                && !slots(bed, "augments").getStackInSlot(0).isEmpty() && level.getBlockState(at.above()).is(Blocks.WHEAT),
                "The player's own things were taken out")).thenSucceed();
    }

    /** With its expansion box, whose top and bottom hand out the hive's upgrades, and a feeder that swallows anything. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void hiveShipsItsCombs(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var level = rig.r.storage;
        var size = new Vec3i(1, 3, 2);
        var at = rig.ground(size);
        BlockPos feeder = at, hive = at.offset(0, 1, 1);
        level.setBlockAndUpdate(feeder, AutoRig.block("productivebees:feeder").defaultBlockState());
        items(rig, feeder).insertItem(0, new ItemStack(Items.POPPY), false);
        // North is where it looks for flowers, one block down.
        level.setBlock(hive, with(AutoRig.block("productivebees:advanced_oak_beehive").defaultBlockState(), "expanded", "up"), 2);
        level.setBlock(hive.above(), with(AutoRig.block("productivebees:expansion_box_oak").defaultBlockState(), "expanded", "up"), 2);
        var simulator = new ItemStack(AutoRig.item("productivelib:upgrade_simulator"));
        var upgrades = level.getCapability(Capabilities.ItemHandler.BLOCK, hive.above(), Direction.UP);
        h.assertTrue(upgrades != null && upgrades.insertItem(0, simulator, false).isEmpty(), "The box does not lead to the hive's upgrades");
        var bees = new ListTag();
        for (int i = 0; i < 3; i++) {
            var bee = new CompoundTag();
            var data = new CompoundTag();
            data.putString("id", i == 1 ? "productivebees:configurable_bee" : "minecraft:bee"); // That one is not from here, and finds no iron to land on.
            if (i == 1) data.putString("type", "productivebees:iron");
            if (i == 2) data.putString("CustomName", "\"Maja\""); // On the screen of the hive she is a bee like any other, too.
            bee.put("entity_data", data);
            bee.putInt("ticks_in_hive", 1000);
            bee.putInt("min_ticks_in_hive", 100);
            bees.add(bee);
        }
        var tile = level.getBlockEntity(hive);
        var saved = tile.saveWithoutMetadata(level.registryAccess());
        saved.put("bees", bees);
        tile.loadWithComponents(saved, level.registryAccess());
        var set = rig.install(at, size, BlockPos.ZERO); // Whoever clicked the feeder first still wants to know about the hive.
        PartTests.nameAll(h, rig.w, set); // That is only the hive. There is nothing to name on the other two.
        var bottle = AEItemKey.of(Items.GLASS_BOTTLE);
        rig.feed(0, 4, bottle, 1);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(bottle, 9)).thenWaitUntil(() ->
                h.assertTrue(rig.count(AEItemKey.of(Items.HONEYCOMB)) >= 2, "Waiting for the combs")).thenIdle(20).thenExecute(() -> {
            h.assertTrue(upgrades.getStackInSlot(0).is(simulator.getItem()), "The upgrade was taken out");
            h.assertTrue(items(rig, hive).getStackInSlot(0).getCount() == 1 && rig.count(bottle) == 8, "The feeder got a bottle as well");
            h.assertTrue(items(rig, feeder).getStackInSlot(0).is(Items.POPPY), "The bees' flower is gone");
            var told = new CompoundTag();
            var machine = rig.w.machines.getFirst();
            MachineContents.describe(told, level, machine);
            h.assertTrue(bees(told, level).equals(Map.of(EntityType.BEE.getDescription(), 2, Component.translatable("entity.productivebees.iron_bee"), 1)),
                    "It says that these are in there: " + told.get("bees"));
            h.assertTrue(listed(told, "stored", level, AEItemKey.of(Items.POPPY)) == 1, "Not a word about what lies in the feeder: " + told.get("stored"));
            // The box leads to the hive, and has nothing of its own.
            h.assertTrue(listed(told, "upgrades", level, AEItemKey.of(simulator)) == 1 && listed(told, "stored", level, AEItemKey.of(simulator)) == 0,
                    "One upgrade, but it says " + told.get("upgrades") + " and " + told.get("stored"));
            var stands = SetModel.stands(level, machine);
            h.assertTrue(stands.size() == 1 && stands.getCompound(0).getInt("at") == Area.place(Vec3i.ZERO) && stands.getCompound(0).getCompound("told").toString().contains("minecraft:poppy"),
                    "The model does not show the flower: " + stands);
            ((IItemHandlerModifiable) items(rig, feeder)).setStackInSlot(0, ItemStack.EMPTY); // It hands nothing out.
            h.assertTrue(!SetModel.stands(level, machine).toString().contains("minecraft:poppy"), "The model still shows the flower");
        }).thenSucceed();
    }

    /** Who lives in there, as the tooltip names them. */
    static Map<Component, Integer> bees(CompoundTag told, ServerLevel level) {
        return told.getList("bees", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .collect(Collectors.toMap(kind -> Component.Serializer.fromJson(kind.getString("name"), level.registryAccess()), kind -> kind.getInt("count")));
    }
    /** How much of it the tooltip says is in there: among the "upgrades", or "stored". */
    static long listed(CompoundTag told, String where, ServerLevel level, AEKey what) {
        return told.getList(where, Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .filter(line -> what.equals(AEKey.fromTagGeneric(level.registryAccess(), line.getCompound("key")))).mapToLong(line -> line.getLong("amount")).sum();
    }

    private static IItemHandler items(AutoRig rig, BlockPos pos) {
        return rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.NORTH);
    }

    static BlockState with(BlockState state, String name, String value) {
        for (var property : state.getProperties()) if (property.getName().equals(name)) return with(state, property, value);
        throw new IllegalArgumentException(state + " has no " + name);
    }
    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return state.setValue(property, property.getValue(value).orElseThrow());
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void maceratorShipsWithoutAProvider(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var bone = AEItemKey.of(Items.BONE);
        rig.feed(0, 4, bone, 1);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(bone, 2);
            rig.upload("modern_industrialization:electric_macerator", tile -> {});
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(AEItemKey.of(Items.BONE_MEAL)) == 12 && rig.count(bone) == 0, "Waiting for both bones");
        }).thenExecute(rig::withdraw).thenSucceed();
    }

    /** Six surges make either machine work twenty-five times as fast. Neither may ever wait for us, however many others there are. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void collectingKeepsUpWithSurges(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var room = rig.r.room;
        room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        AEItemKey ore = AEItemKey.of(Items.RAW_IRON), coal = AEItemKey.of(Items.COAL);
        var plate = AEItemKey.of(AutoRig.item("modern_industrialization:iron_plate"));
        Workshop smelting = new Workshop("Smelting"), others = new Workshop("Others");
        room.workshops.add(smelting);
        room.workshops.add(others);
        rig.w.bus = AEParts.EXPORT_BUS.stack();
        smelting.bus = AEParts.EXPORT_BUS.stack();
        rig.w.supplies.getFirst().key = IRON;
        rig.w.supplies.getFirst().face = 4;
        smelting.supplies.getFirst().key = ore;
        smelting.supplies.getFirst().face = 4;
        smelting.supplies.get(1).key = coal;
        smelting.supplies.get(1).face = 1;
        long[] before = new long[2];
        int ticks = 160;
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(IRON, 2000);
            rig.stock(ore, 1000);
            rig.stock(coal, 1000);
            room.souls = 50;
            rig.upload("modern_industrialization:electric_compressor", tile -> {}).surges = 6;
            rig.upload(smelting, "minecraft:furnace", tile -> {}).surges = 6;
            for (int i = 0; i < 60; i++) rig.upload(others, "minecraft:dropper", tile -> {});
            h.onEachTick(rig::power);
        }).thenIdle(100).thenExecute(() -> { // It takes a while to reach full speed, as it does outside.
            before[0] = rig.count(plate);
            before[1] = rig.count(ore);
        }).thenIdle(ticks).thenExecute(() -> {
            // 400 EU at 32 a tick for a plate, 200 ticks for an ingot.
            long plates = rig.count(plate) - before[0], ores = before[1] - rig.count(ore);
            h.assertTrue(plates >= ticks * 25 / 13 - 4 && ores >= ticks * 25 / 200 - 1, "Only " + plates + " plates and " + ores + " ores in " + ticks + " ticks");
        }).thenSucceed();
    }

    /** Every side but the bottom shows the miner, and hands it out. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mineshaftKeepsItsMiner(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var miner = new ItemStack(AutoRig.item("occultism:miner_foliot_unspecialized"));
        for (int face = 0; face < 6; face++) rig.w.faces[face] |= 2;
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.upload("occultism:dimensional_mineshaft", tile -> {
            var top = rig.r.level.getCapability(Capabilities.ItemHandler.BLOCK, rig.r.top, Direction.UP);
            h.assertTrue(top.insertItem(0, miner, false).isEmpty() && !top.extractItem(0, 1, true).isEmpty(), "The miner is safe by itself");
        })).thenWaitUntil(() -> h.assertTrue(!rig.me().getAvailableStacks().isEmpty(), "Waiting for the first find")).thenExecute(() -> {
            for (var found : rig.me().getAvailableStacks()) h.assertTrue(((AEItemKey) found.getKey()).getItem() != miner.getItem(), "The miner was taken out");
            h.assertTrue(rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, rig.w.machines.getFirst().pos, Direction.UP)
                    .getStackInSlot(0).is(miner.getItem()), "The miner is gone");
            rig.withdraw();
        }).thenSucceed();
    }

    /** What we keep an unknown machine stocked with is told apart by its slot here; with orders it must not come back at all. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void providerSwitchesBetweenRunningAloneAndOrders(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, 4, IRON, 2);
        var provider = new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(IRON, 2);
            rig.upload("minecraft:dropper", tile -> {});
        }).thenWaitUntil(() -> h.assertTrue(dropper(rig).getItem(0).getCount() == 2, "Waiting for the supply"))
                .thenExecute(() -> rig.feed(0, 4, null, 0)) // Or it would replace whatever came back before anybody notices.
                .thenIdle(10).thenExecute(() -> {
                    h.assertTrue(rig.w.automatic() && rig.w.online && rig.w.busOnline && rig.w.onlineRows == 0
                            && dropper(rig).getItem(0).getCount() == 2, "Unused ingredient came back");
                    dropper(rig).setItem(5, new ItemStack(Items.IRON_INGOT, 3)); // It made some of the same kind.
                }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 3 && dropper(rig).getItem(5).isEmpty(), "Waiting for the product"))
                .thenExecute(() -> {
                    h.assertTrue(dropper(rig).getItem(0).getCount() == 2, "Took the ingredient, too");
                    rig.feed(0, 4, IRON, 2);
                    rig.r.owner.getInventory().setItem(0, provider.copy());
                    rig.r.act("provider", 0, 1);
                    h.assertTrue(rig.w.automatic(), "There is nothing to order yet");
                    rig.w.patterns.set(0, Cpu.pattern(Cpu.of(WHEAT, 1), Cpu.of(AEItemKey.of(Items.STICK), 1)));
                    rig.r.core.network().patternsChanged();
                    dropper(rig).setItem(5, new ItemStack(Items.IRON_INGOT, 3));
                }).thenIdle(20).thenExecute(() -> {
                    h.assertTrue(!rig.w.automatic() && rig.w.online && rig.w.onlineRows == 1
                            && dropper(rig).getItem(5).getCount() == 3 && rig.count(IRON) == 3, "Orders changed the old rule");
                    rig.r.act("provider", 0, -1);
                    rig.feed(0, 4, null, 0);
                }).thenWaitUntil(() -> h.assertTrue(rig.w.automatic() && rig.count(IRON) == 6, "Taking the provider out did not switch back"))
                .thenExecute(() -> h.assertTrue(dropper(rig).getItem(0).getCount() == 2, "Unused ingredient came back"))
                .thenSucceed();
    }

    /** Nobody is fed, powered or emptied any more, whoever makes what there is enough of, and all go on once that runs short again. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void enoughIsEnough(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, 4, SEEDS, 1);
        rig.limit(0, WHEAT, 3);
        var before = new long[3];
        Runnable rest = () -> {
            rig.power();
            h.assertTrue(rig.w.rests() && rig.count(WHEAT) >= 3, "Waiting for enough wheat");
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(SEEDS, 1);
            simulatedBed(rig);
            rig.upload("minecraft:dropper", tile -> {});
        }).thenWaitUntil(rest).thenExecute(() -> {
            before[0] = rig.count(WHEAT);
            before[1] = rig.count(SEEDS);
            slots(rig.tile(0), "seed").setStackInSlot(0, ItemStack.EMPTY);
            slots(rig.tile(0), "output").setStackInSlot(0, new ItemStack(Items.WHEAT, 5));
            ((PoweredTile<?>) rig.tile(0)).getEnergyStorage().setEnergyStored(500);
            ((DispenserBlockEntity) rig.tile(1)).setItem(8, new ItemStack(Items.IRON_INGOT)); // It keeps a seed in the first one.
        }).thenIdle(60).thenExecute(() -> {
            h.assertTrue(rig.count(WHEAT) == before[0] && rig.count(SEEDS) == before[1]
                    && slots(rig.tile(0), "seed").getStackInSlot(0).isEmpty(), "Still fed or emptied");
            h.assertTrue(rig.r.room.energy > 0 && rig.r.room.powerDemand == 0
                    && ((PoweredTile<?>) rig.tile(0)).getEnergyStorage().getEnergyStored() <= 500, "Still powered");
            h.assertTrue(rig.count(IRON) == 0, "The other machine goes on");
            rig.take(WHEAT, before[0]);
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(WHEAT) >= 5 && rig.count(IRON) == 1 && !slots(rig.tile(0), "seed").getStackInSlot(0).isEmpty(), "Waiting for it to go on");
        }).thenWaitUntil(rest).thenExecute(() -> {
            // It has been making seeds all along, but nobody asked for them so far.
            rig.limit(1, SEEDS, rig.count(SEEDS) + 3);
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(SEEDS) >= rig.w.limits.get(1).amount, "Waiting for enough seeds");
        }).thenWaitUntil(rest).thenExecute(() -> {
            rig.r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem()));
            rig.r.act("provider", 0, 1);
            rig.w.patterns.set(0, Cpu.pattern(Cpu.of(WHEAT, 1), Cpu.of(SEEDS, 1)));
            rig.r.core.network().patternsChanged();
            slots(rig.tile(0), "output").setStackInSlot(0, new ItemStack(Items.WHEAT, 5));
            before[2] = rig.count(WHEAT);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(WHEAT) >= before[2] + 5, "Orders are held back by a limit")).thenSucceed();
    }

    private static DispenserBlockEntity dropper(AutoRig rig) { return (DispenserBlockEntity) rig.tile(0); }
}
