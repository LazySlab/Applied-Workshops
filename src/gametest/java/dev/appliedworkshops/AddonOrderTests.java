package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import java.util.function.Consumer;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.chemical.gas.Gas;
import mekanism.api.chemical.infuse.InfuseType;
import mekanism.api.chemical.pigment.Pigment;
import mekanism.api.chemical.slurry.Slurry;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** One real AE2 order per machine of the smaller tech mods, always with the workshop's default sides. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AddonOrderTests {
    /** "3 mod:item{tag}" as in /give, or "fluid 250 mod:fluid", and the same with each of the four kinds of chemicals. */
    static GenericStack stack(GameTestHelper h, String text) {
        if (!Character.isDigit(text.charAt(0))) {
            String[] parts = text.split(" ");
            var id = new ResourceLocation(parts[2]);
            var key = switch (parts[0]) {
                case "fluid" -> AEFluidKey.of(BuiltInRegistries.FLUID.getOptional(id).orElseThrow());
                case "gas" -> MekanismKey.of(Gas.getFromRegistry(id).getStack(1));
                case "infusion" -> MekanismKey.of(InfuseType.getFromRegistry(id).getStack(1));
                case "pigment" -> MekanismKey.of(Pigment.getFromRegistry(id).getStack(1));
                case "slurry" -> MekanismKey.of(Slurry.getFromRegistry(id).getStack(1));
                default -> throw new IllegalArgumentException(text);
            };
            h.assertTrue(key != null, "There is no " + text);
            return new GenericStack(key, Long.parseLong(parts[1]));
        }
        String[] parts = text.split(" ", 2);
        long amount = Long.parseLong(parts[0]);
        try {
            var result = ItemParser.parseForItem(BuiltInRegistries.ITEM.asLookup(), new StringReader(parts[1]));
            return new GenericStack(AEItemKey.of(result.item().value(), result.nbt()), amount);
        } catch (CommandSyntaxException ex) {
            throw new IllegalArgumentException(parts[1], ex);
        }
    }

    private static Rig rig(GameTestHelper h, String block, List<String> in, List<String> out) {
        var rig = new Rig(h, block, in.stream().map(s -> stack(h, s)).toList(), out.stream().map(s -> stack(h, s)).toList(),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), new ItemStack(AMItems.CHEMICAL_CELL_1K.get()));
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        return rig;
    }

    /** Runs the order on a copy made with the "+" button, after the original has left. */
    private static void onCopy(GameTestHelper h, String block, List<String> in, List<String> out) { onCopy(h, block, in, out, data -> {}); }
    private static void onCopy(GameTestHelper h, String block, List<String> in, List<String> out, Consumer<CompoundTag> setup) {
        if (skip(h, block)) return;
        var rig = rig(h, block, in, out);
        edit(h, setup);
        var order = new ResourceCpuTests.Order(rig);
        order.finish(order.start(ignored -> {}, () -> replace(rig)), () -> {});
    }
    private static void replace(Rig rig) {
        var h = rig.h;
        AssetTests.remember(rig.owner);
        rig.upload();
        var m = rig.w.machines.get(0);
        rig.owner.getInventory().clearContent();
        rig.owner.getInventory().add(new ItemStack(m.icon.getItem()));
        var error = CoreActions.execute(rig.owner, rig.core, "clone", rig.w.id, 0, 1, m.id.toString());
        h.assertTrue(error == null, "Copy failed: " + error);
        error = MachineMover.withdraw(rig.core, rig.w, m, rig.owner);
        h.assertTrue(error == null && rig.w.machines.size() == 1, "Original stuck: " + error);
        h.setBlock(Rig.CORE.above(), Blocks.AIR);
    }

    private static boolean skip(GameTestHelper h, String block) {
        if (ModList.get().isLoaded(block.substring(0, block.indexOf(':')))) return false;
        h.succeed();
        return true;
    }

    private static void edit(GameTestHelper h, Consumer<CompoundTag> change) {
        var tile = h.getBlockEntity(Rig.CORE.above());
        var data = tile.saveWithoutMetadata();
        change.accept(data);
        tile.load(data);
    }

    /** Those of this version burn coal, and the player lets that in by the side. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mysticalFurnace(GameTestHelper h) {
        var rig = rig(h, "mysticalagriculture:inferium_furnace", List.of("1 minecraft:raw_iron", "1 minecraft:coal"), List.of("1 minecraft:iron_ingot"));
        rig.w.faces[1] |= 1;
        var order = new ItemCpuOrder(rig);
        order.start(() -> replace(rig)).thenWaitUntil(order::returned).thenIdle(20).thenExecute(order::returned).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mysticalSeedReprocessor(GameTestHelper h) {
        onCopy(h, "mysticalagriculture:seed_reprocessor", List.of("1 mysticalagriculture:inferium_seeds"),
                List.of("2 mysticalagriculture:inferium_essence"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void productiveBeesCentrifuge(GameTestHelper h) {
        onCopy(h, "productivebees:powered_centrifuge",
                List.of("1 productivebees:configurable_honeycomb{EntityTag:{type:\"productivebees:glowing\"}}"),
                List.of("1 minecraft:glowstone_dust", "1 productivebees:wax"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void actuallyCrusher(GameTestHelper h) {
        onCopy(h, "actuallyadditions:crusher", List.of("1 minecraft:blaze_rod"), List.of("3 minecraft:blaze_powder"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void actuallyPoweredFurnace(GameTestHelper h) {
        onCopy(h, "actuallyadditions:powered_furnace", List.of("1 minecraft:raw_iron"), List.of("1 minecraft:iron_ingot"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void integratedSqueezer(GameTestHelper h) {
        onCopy(h, "integrateddynamics:mechanical_squeezer", List.of("1 minecraft:mud"),
                List.of("1 minecraft:dirt", "fluid 250 minecraft:water"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void integratedDryingBasin(GameTestHelper h) {
        onCopy(h, "integrateddynamics:mechanical_drying_basin",
                List.of("1 minecraft:blue_terracotta", "fluid 250 minecraft:water"), List.of("1 minecraft:terracotta"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void actuallyDoubleCrusher(GameTestHelper h) {
        onCopy(h, "actuallyadditions:crusher_double", List.of("1 minecraft:bone"), List.of("6 minecraft:bone_meal"));
    }

    // Mekanism has four kinds of chemicals here, each with tanks of its own. The order with a gas for a gas is in ResourceCpuTests.

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void gasForSlurry(GameTestHelper h) {
        // It takes one a tick, but only on average. With no more than a hundred it runs dry just before the end, one time in eight.
        onCopy(h, "mekanism:chemical_dissolution_chamber", List.of("3 minecraft:raw_iron", "gas 200 mekanism:sulfuric_acid"), List.of("slurry 2000 mekanism:dirty_iron"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void slurryForSlurry(GameTestHelper h) {
        onCopy(h, "mekanism:chemical_washer", List.of("slurry 200 mekanism:dirty_iron", "fluid 1000 minecraft:water"), List.of("slurry 200 mekanism:clean_iron"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void dyeForPigment(GameTestHelper h) {
        onCopy(h, "mekanism:pigment_extractor", List.of("1 minecraft:red_dye"), List.of("pigment 256 mekanism:red"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void pigmentForConcrete(GameTestHelper h) {
        onCopy(h, "mekanism:painting_machine", List.of("1 minecraft:white_concrete", "pigment 32 mekanism:red"), List.of("1 minecraft:red_concrete"));
    }

    /** Nothing makes these but the slot of the infuser itself. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void infusionForAlloy(GameTestHelper h) {
        onCopy(h, "mekanism:metallurgic_infuser", List.of("1 minecraft:iron_ingot", "infusion 10 mekanism:redstone"), List.of("1 mekanism:alloy_infused"));
    }

    private static ItemStack model(GameTestHelper h) {
        var model = ((AEItemKey) stack(h, "1 hostilenetworks:data_model{data_model:{id:\"hostilenetworks:zombie\",data:400}}").what()).toStack();
        edit(h, data -> {
            var slot = model.save(new CompoundTag());
            slot.putInt("Slot", 0);
            var items = new net.minecraft.nbt.ListTag();
            items.add(slot);
            data.getCompound("inventory").put("Items", items);
        });
        return model;
    }

    /** The chosen drop is a setting, so only a faithful copy makes iron instead of the first entry. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void hostileLootFabricator(GameTestHelper h) {
        onCopy(h, "hostilenetworks:loot_fabricator", List.of("1 hostilenetworks:prediction{data_model:{id:\"hostilenetworks:zombie\"}}"),
                List.of("8 minecraft:iron_ingot"), data -> {
                    var chosen = new CompoundTag();
                    chosen.putInt("hostilenetworks:zombie", 1);
                    data.put("saved_selections", chosen);
                });
    }

    /**
     * The chamber rolls mob predictions at random, and they come on top of the general one. Everything it made has to
     * arrive, and the installed data model must stay.
     */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void hostileSimulationReturnsEveryResult(GameTestHelper h) {
        if (skip(h, "hostilenetworks:sim_chamber")) return;
        var rig = rig(h, "hostilenetworks:sim_chamber", List.of("1 hostilenetworks:prediction_matrix"),
                List.of("1 hostilenetworks:overworld_prediction"));
        var model = model(h);
        var results = List.of(rig.outputs.get(0).what(),
                stack(h, "1 hostilenetworks:prediction{data_model:{id:\"hostilenetworks:zombie\"}}").what());
        int[] rolled = {0};
        h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(rig::ready).thenExecute(rig::push)
                .thenWaitUntil(() -> {
                    rig.power();
                    var save = Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos).saveWithoutMetadata();
                    if (save.getInt("runtime") > 0) rolled[0] = save.getBoolean("predSuccess") ? 1 : 0;
                    h.assertTrue(results.stream().mapToLong(rig::count).sum() > 0, "Waiting for a simulation result");
                }).thenIdle(40).thenExecute(() -> {
                    var inside = MachineContents.inside(Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos));
                    h.assertTrue(rig.count(results.get(0)) == 1
                            && rig.count(results.get(results.size() - 1)) == rolled[0] && rig.count(rig.inputs.get(0).what()) == 0
                            && inside.size() == 1 && inside.keySet().iterator().next() instanceof AEItemKey left
                            && left.getItem() == model.getItem(), "Rolled " + rolled[0] + ", got " + results.stream().map(rig::count).toList() + ", machine holds " + inside);
                }).thenSucceed();
    }
}
