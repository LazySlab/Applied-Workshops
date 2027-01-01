package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ResourceTests.Rig;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.RelativeSide;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tier.FactoryTier;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One real CPU order per factory, including the last enrichment step of Mek's ore chain. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class FactoryTests {
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void basicEnrichingFactory(GameTestHelper h) { enrich(h, FactoryTier.BASIC); }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void advancedEnrichingFactory(GameTestHelper h) { enrich(h, FactoryTier.ADVANCED); }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void eliteEnrichingFactory(GameTestHelper h) { enrich(h, FactoryTier.ELITE); }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void ultimateEnrichingFactory(GameTestHelper h) { enrich(h, FactoryTier.ULTIMATE); }

    private static void enrich(GameTestHelper h, FactoryTier tier) {
        var block = "mekanism:" + tier.name().toLowerCase(Locale.ROOT) + "_enriching_factory";
        run(new Rig(h, block, List.of(item("dirty_dust_iron")), List.of(item("dust_iron")),
                AEItems.ITEM_CELL_1K.stack()), tier);
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void purifyingFactoryShardAndOxygen(GameTestHelper h) {
        // Default Mek consumption is randomized per tick. A basic factory can hold 630 mB;
        // give it ample headroom for one shard and account for the actual remainder on withdrawal.
        var oxygen = MekanismKey.of(new ChemicalStack(MekanismChemicals.OXYGEN, 1));
        run(new Rig(h, "mekanism:basic_purifying_factory",
                List.of(item("shard_iron"), new GenericStack(oxygen, 500)), List.of(item("clump_iron")),
                AEItems.ITEM_CELL_1K.stack(), new ItemStack(AMItems.CHEMICAL_CELL_1K.get())), FactoryTier.BASIC);
    }

    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void crystalToIngotAcrossFiveWorkshops(GameTestHelper h) {
        var hcl = new GenericStack(MekanismKey.of(new ChemicalStack(MekanismChemicals.HYDROGEN_CHLORIDE, 1)), 500);
        var oxygen = new GenericStack(MekanismKey.of(new ChemicalStack(MekanismChemicals.OXYGEN, 1)), 500);
        var materials = List.of(item("crystal_iron"), item("shard_iron"), item("clump_iron"), item("dirty_dust_iron"),
                item("dust_iron"), new GenericStack(AEItemKey.of(net.minecraft.world.item.Items.IRON_INGOT), 1));
        var names = List.of("injecting", "purifying", "crushing", "enriching", "smelting");
        var rig = new Rig(h, "mekanism:basic_injecting_factory", List.of(materials.getFirst(), hcl, oxygen),
                List.of(materials.getLast()), AEItems.ITEM_CELL_1K.stack(), new ItemStack(AMItems.CHEMICAL_CELL_1K.get()));
        rig.w.patterns.set(0, ItemStack.EMPTY);
        rig.core.changed();
        var room = rig.core.room();
        room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        boolean[] ran = new boolean[names.size()];
        var order = new ResourceCpuTests.Order(rig);
        var sequence = order.start(r -> {
            for (int i = 0; i < names.size(); i++) {
                var group = i == 0 ? r.w : new Workshop(names.get(i));
                if (i > 0) {
                    room.workshops.add(group);
                    group.resize(1);
                    var block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(
                            "mekanism:basic_" + names.get(i) + "_factory")).orElseThrow();
                    h.setBlock(Rig.CORE.above(), block);
                    h.getBlockEntity(Rig.CORE.above()).applyComponentsFromItemStack(new ItemStack(block));
                }
                // Publish only the five individual recipes. The CPU must plan every intermediate.
                var inputs = i < 2 ? List.of(materials.get(i), i == 0 ? hcl : oxygen) : List.of(materials.get(i));
                group.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(inputs, List.of(materials.get(i + 1))));
                Arrays.fill(group.faces, 64);
                group.faces[4] |= i < 2 ? 17 : 1;
                group.faces[5] |= 2;
                var tile = (TileEntityFactory<?>) h.getBlockEntity(Rig.CORE.above());
                configure(tile, i < 2);
                var error = MachineMover.upload(r.core, group, r.owner);
                h.assertTrue(error == null, "Cannot upload " + names.get(i) + ": " + error);
            }
            r.core.changed();
        });
        h.onEachTick(() -> {
            if (room.used() != names.size()) return;
            for (int i = 0; i < names.size(); i++) {
                var machine = room.workshops.get(i).machines.getFirst();
                var tile = (TileEntityFactory<?>) Machine.level(h.getLevel()).getBlockEntity(machine.pos);
                if (tile != null && Arrays.stream(tile.progress).anyMatch(t -> t > 0)) ran[i] = true;
            }
        });
        order.finish(sequence, () -> {
            for (var material : materials) {
                h.assertTrue(rig.count(material.what()) == (material == materials.getLast() ? 1 : 0),
                        "Unexpected intermediate or final stock: " + material);
            }
            for (int i = names.size() - 1; i >= 0; i--) {
                var group = room.workshops.get(i);
                var machine = group.machines.getFirst();
                var tile = (TileEntityFactory<?>) Machine.level(h.getLevel()).getBlockEntity(machine.pos);
                h.assertTrue(ran[i] && group.pending().isEmpty() && group.remainders.isEmpty()
                        && tile.getInventorySlots(null).stream().allMatch(slot -> slot.getStack().isEmpty()),
                        "Stage skipped or retained material: " + names.get(i));
                if (i < 2) {
                    var tank = ((TileEntityItemStackChemicalToItemStackFactory) tile).getChemicalTank();
                    h.assertTrue(tank.getStored() > 0 && tank.getStored() < 500
                            && (i == 0 ? hcl : oxygen).what().equals(MekanismKey.of(tank.getStack())), "Wrong gas use");
                }
                if (i == 0) break; // Order.finish withdraws the first stage itself.
                var error = MachineMover.withdraw(rig.core, group, machine, rig.owner);
                h.assertTrue(error == null && Machine.level(h.getLevel()).isEmptyBlock(machine.pos), "Failed retrieval");
                h.setBlock(Rig.CORE.above(), net.minecraft.world.level.block.Blocks.AIR);
            }
        });
    }

    private static void configure(TileEntityFactory<?> factory, boolean chemical) {
        var config = factory.getConfig();
        config.getConfig(TransmissionType.ITEM).setDataType(DataType.INPUT, RelativeSide.TOP);
        config.getConfig(TransmissionType.ITEM).setDataType(DataType.OUTPUT, RelativeSide.BOTTOM);
        config.sideChanged(TransmissionType.ITEM, RelativeSide.TOP);
        config.sideChanged(TransmissionType.ITEM, RelativeSide.BOTTOM);
        if (chemical) {
            config.getConfig(TransmissionType.CHEMICAL).setDataType(DataType.INPUT, RelativeSide.TOP);
            config.sideChanged(TransmissionType.CHEMICAL, RelativeSide.TOP);
        }
    }

    private static GenericStack item(String id) {
        var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("mekanism", id)).orElseThrow();
        return new GenericStack(AEItemKey.of(item), 1);
    }

    private static void run(Rig rig, FactoryTier tier) {
        var h = rig.h;
        var block = h.getBlockState(Rig.CORE.above()).getBlock();
        var chemical = rig.inputs.size() == 2;
        rig.w.faces[4] |= chemical ? 1 | 16 : 1;
        rig.w.faces[5] |= 2;
        new ResourceCpuTests.Order(rig).start(r -> {
            var factory = (TileEntityFactory<?>) r.upload();
            h.assertTrue(factory.tier == tier && r.core.room().used() == 1, "Wrong factory tier or machine count");
            configure(factory, chemical);
        }).thenWaitUntil(() -> {
            // No FE until the whole processing pattern has actually reached this machine.
            var factory = stored(rig);
            var input = (AEItemKey) rig.inputs.getFirst().what();
            h.assertTrue(busy(rig) && rig.w.pending().isEmpty() && factory.getInventorySlots(null).stream()
                    .map(slot -> slot.getStack()).filter(input::matches).mapToInt(ItemStack::getCount).sum() == 1,
                    "Waiting for CPU to deliver " + input);
            if (chemical) checkOxygen(rig, factory, rig.inputs.getLast().amount());
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(busy(rig) && Arrays.stream(stored(rig).progress).anyMatch(ticks -> ticks > 0),
                    "No factory process running while CPU waits");
        }).thenWaitUntil(() -> {
            rig.power();
            delivered(rig);
        }).thenIdle(20).thenExecute(() -> {
            delivered(rig);
            var pos = rig.w.machines.getFirst().pos;
            var factory = stored(rig);
            long remaining = 0;
            if (chemical) {
                remaining = ((TileEntityItemStackChemicalToItemStackFactory) factory).getChemicalTank().getStored();
                h.assertTrue(remaining > 0 && remaining < rig.inputs.getLast().amount(), "Expected partial oxygen use");
                checkOxygen(rig, factory, remaining);
            }
            rig.finish();
            h.assertTrue(rig.w.machines.isEmpty() && rig.core.room().used() == 0
                    && Machine.level(h.getLevel()).getBlockEntity(pos) == null, "Factory still in workshop");
            var returned = (TileEntityFactory<?>) h.getBlockEntity(Rig.CORE.above());
            h.assertTrue(returned.getBlockState().is(block) && returned.tier == tier
                    && returned.getInventorySlots(null).stream().allMatch(slot -> slot.getStack().isEmpty()),
                    "Wrong factory or residual items after withdrawal");
            if (chemical) checkOxygen(rig, returned, remaining);
        }).thenSucceed();
    }

    private static TileEntityFactory<?> stored(Rig rig) {
        return (TileEntityFactory<?>) Machine.level(rig.h.getLevel()).getBlockEntity(rig.w.machines.getFirst().pos);
    }

    private static boolean busy(Rig rig) {
        return rig.core.network().grid().getCraftingService().getCpus().iterator().next().isBusy();
    }

    private static void delivered(Rig rig) {
        var product = rig.outputs.getFirst();
        rig.h.assertTrue(!busy(rig) && rig.count(product.what()) == product.amount(),
                "Expected completed CPU order for " + product + ", ME=" + rig.storage().getAvailableStacks());
    }

    private static void checkOxygen(Rig rig, TileEntityFactory<?> factory, long expected) {
        var tank = ((TileEntityItemStackChemicalToItemStackFactory) factory).getChemicalTank();
        rig.h.assertTrue(tank.getStored() == expected && rig.inputs.getLast().what().equals(MekanismKey.of(tank.getStack())),
                "Expected " + expected + " oxygen in factory, got " + tank.getStack());
    }
}
