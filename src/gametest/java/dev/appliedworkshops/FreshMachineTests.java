package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.LooseItemsTests.Inside;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.MekanismAPI;
import mekanism.common.content.oredictionificator.OredictionificatorItemFilter;
import mekanism.common.item.ItemCraftingFormula;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.machine.TileEntityFormulaicAssemblicator;
import mekanism.common.tile.machine.TileEntityOredictionificator;
import mekanism.common.tile.machine.TileEntitySolarNeutronActivator;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** What everybody does first: a machine as it is crafted, the sides a workshop starts out with, a pattern, an order. Nobody touches a setting. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class FreshMachineTests {
    private static final int TIME = 1000;

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCrusher(GameTestHelper h) { order(h, "crusher", List.of(item("minecraft:gravel", 1)), List.of(item("minecraft:sand", 1))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshSmelter(GameTestHelper h) { order(h, "energized_smelter", List.of(item("minecraft:raw_iron", 1)), List.of(item("minecraft:iron_ingot", 1))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshSawmill(GameTestHelper h) { order(h, "precision_sawmill", List.of(item("minecraft:stick", 1)), List.of(item("mekanism:sawdust", 1))); }

    /** The second ingredient only fits in from below. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCombiner(GameTestHelper h) {
        order(h, "combiner", List.of(item("minecraft:flint", 1), item("minecraft:cobblestone", 1)), List.of(item("minecraft:gravel", 1)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshMetallurgicInfuser(GameTestHelper h) {
        order(h, "metallurgic_infuser", List.of(item("minecraft:iron_ingot", 1), item("minecraft:redstone", 1)), List.of(item("mekanism:alloy_infused", 1)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCompressor(GameTestHelper h) {
        order(h, "osmium_compressor", List.of(item("minecraft:glowstone_dust", 1), item("mekanism:ingot_osmium", 1)), List.of(item("mekanism:ingot_refined_glowstone", 1)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCompressorWithOsmium(GameTestHelper h) {
        order(h, "osmium_compressor", List.of(item("minecraft:glowstone_dust", 1), chemical("osmium", 200)), List.of(item("mekanism:ingot_refined_glowstone", 1)));
    }

    /** 200 mB would do on average. But how much these use is left to chance, and what is left stays in there. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshPurifier(GameTestHelper h) {
        order(h, "purification_chamber", List.of(item("minecraft:iron_ore", 1), chemical("oxygen", 300)), List.of(item("mekanism:clump_iron", 3)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshInjector(GameTestHelper h) {
        order(h, "chemical_injection_chamber", List.of(item("minecraft:iron_ore", 1), chemical("hydrogen_chloride", 300)), List.of(item("mekanism:shard_iron", 4)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshDissolver(GameTestHelper h) {
        order(h, "chemical_dissolution_chamber", List.of(item("minecraft:iron_ore", 1), chemical("sulfuric_acid", 200)), List.of(chemical("dirty_iron", 1000)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshWasher(GameTestHelper h) {
        order(h, "chemical_washer", List.of(chemical("dirty_iron", 100), fluid("minecraft:water", 500)), List.of(chemical("clean_iron", 100)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCrystallizer(GameTestHelper h) { order(h, "chemical_crystallizer", List.of(chemical("clean_iron", 200)), List.of(item("mekanism:crystal_iron", 1))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshOxidizer(GameTestHelper h) { order(h, "chemical_oxidizer", List.of(item("mekanism:dust_sulfur", 1)), List.of(chemical("sulfur_dioxide", 100))); }

    /** In from the left and the right, out of the front. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshChemicalInfuser(GameTestHelper h) {
        order(h, "chemical_infuser", List.of(chemical("hydrogen", 8), chemical("chlorine", 8)), List.of(chemical("hydrogen_chloride", 8)));
    }

    /** One product on the left, the other on the right. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshSeparator(GameTestHelper h) {
        order(h, "electrolytic_separator", List.of(fluid("minecraft:water", 100)), List.of(chemical("hydrogen", 100), chemical("oxygen", 50)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCondensentrator(GameTestHelper h) { order(h, "rotary_condensentrator", List.of(chemical("hydrogen", 100)), List.of(fluid("mekanism:hydrogen", 100))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshLiquifier(GameTestHelper h) { order(h, "nutritional_liquifier", List.of(item("minecraft:apple", 1)), List.of(fluid("mekanism:nutritional_paste", 200))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshPigmentExtractor(GameTestHelper h) { order(h, "pigment_extractor", List.of(item("minecraft:red_dye", 1)), List.of(chemical("red", 256))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshPainter(GameTestHelper h) {
        order(h, "painting_machine", List.of(item("mekanism:dye_base", 1), chemical("red", 256)), List.of(item("minecraft:red_dye", 1)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshNucleosynthesizer(GameTestHelper h) {
        order(h, "antiprotonic_nucleosynthesizer", List.of(item("mekanism:ingot_tin", 1), chemical("antimatter", 1)), List.of(item("minecraft:iron_ingot", 1)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCombiningFactory(GameTestHelper h) {
        order(h, "basic_combining_factory", List.of(item("minecraft:flint", 3), item("minecraft:cobblestone", 3)), List.of(item("minecraft:gravel", 3)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshInfusingFactory(GameTestHelper h) {
        order(h, "basic_infusing_factory", List.of(item("minecraft:iron_ingot", 3), item("minecraft:redstone", 3)), List.of(item("mekanism:alloy_infused", 3)));
    }

    /** Works by itself only with a formula and in automatic mode. That much the player has to set, but no side. It may keep the formula, too. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshAssemblicator(GameTestHelper h) {
        var planks = new ItemStack(Items.OAK_PLANKS);
        var grid = NonNullList.withSize(9, ItemStack.EMPTY);
        for (int slot : new int[] {0, 1, 3, 4}) grid.set(slot, planks);
        var formula = new ItemStack(AutoRig.item("mekanism:crafting_formula"));
        ((ItemCraftingFormula) formula.getItem()).setInventory(formula, grid);
        order(h, "formulaic_assemblicator", List.of(item("minecraft:oak_planks", 4)), List.of(item("minecraft:crafting_table", 1)), rig -> {
            var assemblicator = (TileEntityFormulaicAssemblicator) h.getBlockEntity(Rig.CORE.above());
            assemblicator.getFormulaSlot().setStack(formula);
            assemblicator.onLoad(); // Has a look at it.
            assemblicator.nextMode();
            h.assertTrue(assemblicator.getAutoMode(), "Not in automatic mode");
            rig.upload();
        });
    }

    /** Trades one mod's dust for another's, once the player has told it which. It needs no power, and what it was told comes along like any other setting. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshOredictionificator(GameTestHelper h) {
        var dust = item("mekanism:dust_iron", 4);
        var rig = rig(h, "mekanism:oredictionificator", List.of(item("immersiveengineering:dust_iron", 4)), List.of(dust));
        var order = new ItemCpuOrder(rig);
        order.start(() -> {
            var filter = new OredictionificatorItemFilter();
            filter.setFilter(new ResourceLocation("forge", "dusts/iron"));
            filter.setSelectedOutput(AutoRig.item("mekanism:dust_iron"));
            ((TileEntityOredictionificator) h.getBlockEntity(Rig.CORE.above())).getFilterManager().addFilter(filter);
            rig.upload();
        }).thenWaitUntil(() -> {
            order.returned();
            h.assertTrue(rig.count(dust.what()) == dust.amount(), "Waiting for " + dust);
        }).thenSucceed();
    }

    /** From here on they are two blocks high. So they come in as a set, and the player has to name what goes in and what comes out. He names all there is. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshReactor(GameTestHelper h) {
        tall(h, "pressurized_reaction_chamber", List.of(item("mekanism:bio_fuel", 2), fluid("minecraft:water", 10), chemical("hydrogen", 100)),
                List.of(item("mekanism:substrate", 1), chemical("ethene", 100)));
    }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshPigmentMixer(GameTestHelper h) { tall(h, "pigment_mixer", List.of(chemical("red", 8), chemical("white", 8)), List.of(chemical("pink", 16))); }

    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void freshCentrifuge(GameTestHelper h) { tall(h, "isotopic_centrifuge", List.of(chemical("uranium_hexafluoride", 20)), List.of(chemical("fissile_fuel", 20))); }

    /** Needs no power but the sun, which shines on the machines, too. Cells refuse anything radioactive, so there is nothing to order and what it makes stays in there. */
    @GameTest(template = "empty", timeoutTicks = TIME)
    public static void sunShinesOnNeutronActivator(GameTestHelper h) {
        var rig = rig(h, "minecraft:furnace", List.of(chemical("nuclear_waste", 10)), List.of(chemical("polonium", 1)));
        var t = new Inside(h, new Vec3i(1, 2, 1), rig.owner);
        t.install(0, 0, 0, "mekanism:solar_neutron_activator");
        h.startSequence().thenIdle(3).thenExecute(() -> {
            h.getLevel().setDayTime(6000);
            goesIn(rig, t);
            activator(t).inputTank.setStack(MekanismGases.NUCLEAR_WASTE.getStack(100));
        }).thenWaitUntil(() -> h.assertTrue(activator(t).inputTank.isEmpty() && activator(t).outputTank.getStored() == 10, "Waiting for the sun")).thenSucceed();
    }

    private static TileEntitySolarNeutronActivator activator(Inside t) { return (TileEntitySolarNeutronActivator) t.level().getBlockEntity(t.corner()); }

    private static void goesIn(Rig rig, Inside t) {
        t.goesIn(rig.core, rig.w);
        PartTests.nameAll(t.h, rig.w, t.stored);
    }

    private static void tall(GameTestHelper h, String machine, List<GenericStack> in, List<GenericStack> out) {
        var rig = rig(h, "minecraft:furnace", in, out);
        var t = new Inside(h, new Vec3i(1, 2, 1), rig.owner);
        t.install(0, 0, 0, "mekanism:" + machine);
        h.onEachTick(rig::power);
        var order = new ItemCpuOrder(rig);
        order.start(() -> goesIn(rig, t)).thenWaitUntil(() -> {
            order.returned();
            for (var product : out) h.assertTrue(rig.count(product.what()) == product.amount(), "Waiting for " + product);
        }).thenSucceed();
    }

    private static void order(GameTestHelper h, String machine, List<GenericStack> in, List<GenericStack> out) { order(h, machine, in, out, Rig::upload); }

    private static void order(GameTestHelper h, String machine, List<GenericStack> in, List<GenericStack> out, Consumer<Rig> upload) {
        new ResourceCpuTests.Order(rig(h, "mekanism:" + machine, in, out)).run(upload, () -> {});
    }

    private static Rig rig(GameTestHelper h, String above, List<GenericStack> in, List<GenericStack> out) {
        var rig = new Rig(h, above, in, out, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        return rig;
    }

    private static GenericStack item(String id, long amount) { return new GenericStack(AEItemKey.of(AutoRig.item(id)), amount); }
    private static GenericStack fluid(String id, long amount) {
        return new GenericStack(AEFluidKey.of(BuiltInRegistries.FLUID.getOptional(new ResourceLocation(id)).orElseThrow()), amount);
    }
    private static GenericStack chemical(String id, long amount) {
        var name = new ResourceLocation("mekanism", id);
        var what = Stream.of(MekanismAPI.gasRegistry(), MekanismAPI.infuseTypeRegistry(), MekanismAPI.pigmentRegistry(), MekanismAPI.slurryRegistry()).filter(all -> all.containsKey(name)).findFirst().orElseThrow().getValue(name);
        return new GenericStack(MekanismKey.of(what.getStack(1)), amount);
    }
}
