package dev.appliedworkshops;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One real AE2 order per machine of the smaller tech mods, always with the workshop's default sides. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AddonOrderTests {
    private static final String FLUID = "fluid ";

    /** "3 mod:item[components]" or "fluid 250 mod:fluid", as in /give. */
    static GenericStack stack(GameTestHelper h, String text) {
        boolean fluid = text.startsWith(FLUID);
        String[] parts = (fluid ? text.substring(FLUID.length()) : text).split(" ", 2);
        long amount = Long.parseLong(parts[0]);
        if (fluid) {
            var type = BuiltInRegistries.FLUID.getOptional(ResourceLocation.parse(parts[1])).orElseThrow();
            return new GenericStack(AEFluidKey.of(type), amount);
        }
        try {
            var result = new ItemParser(h.getLevel().registryAccess()).parse(new StringReader(parts[1]));
            return new GenericStack(AEItemKey.of(new ItemStack(result.item(), 1, result.components())), amount);
        } catch (CommandSyntaxException ex) {
            throw new IllegalArgumentException(parts[1], ex);
        }
    }

    private static Rig rig(GameTestHelper h, String block, List<String> in, List<String> out) {
        var rig = new Rig(h, block, in.stream().map(s -> stack(h, s)).toList(), out.stream().map(s -> stack(h, s)).toList(),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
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
        order.finish(order.start(ignored -> {}, () -> {
            rig.upload();
            var m = rig.w.machines.getFirst();
            rig.owner.getInventory().clearContent();
            rig.owner.getInventory().add(new ItemStack(m.icon.getItem()));
            var error = CoreActions.execute(rig.owner, rig.core, "clone", rig.w.id, 0, 1, m.id.toString());
            h.assertTrue(error == null, "Copy failed: " + error);
            error = MachineMover.withdraw(rig.core, rig.w, m, rig.owner);
            h.assertTrue(error == null && rig.w.machines.size() == 1, "Original stuck: " + error);
            h.setBlock(Rig.CORE.above(), Blocks.AIR);
        }), () -> {});
    }

    private static boolean skip(GameTestHelper h, String block) {
        if (ModList.get().isLoaded(block.substring(0, block.indexOf(':')))) return false;
        h.succeed();
        return true;
    }

    private static void edit(GameTestHelper h, Consumer<CompoundTag> change) {
        BlockEntity tile = h.getBlockEntity(Rig.CORE.above());
        var data = tile.saveWithoutMetadata(h.getLevel().registryAccess());
        change.accept(data);
        tile.loadCustomOnly(data, h.getLevel().registryAccess());
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mysticalFurnace(GameTestHelper h) {
        onCopy(h, "mysticalagriculture:furnace", List.of("1 minecraft:raw_iron"), List.of("1 minecraft:iron_ingot"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mysticalSeedReprocessor(GameTestHelper h) {
        onCopy(h, "mysticalagriculture:seed_reprocessor", List.of("1 mysticalagriculture:inferium_seeds"),
                List.of("2 mysticalagriculture:inferium_essence"));
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void productiveBeesCentrifuge(GameTestHelper h) {
        onCopy(h, "productivebees:powered_centrifuge",
                List.of("1 productivebees:configurable_honeycomb[productivebees:bee_type=\"productivebees:glowing\"]"),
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
    public static void oritechPulverizer(GameTestHelper h) {
        onCopy(h, "oritech:pulverizer_block", List.of("1 minecraft:bone"), List.of("6 minecraft:bone_meal"));
    }

    private static ItemStack model(GameTestHelper h) {
        var model = ((AEItemKey) stack(h, "1 hostilenetworks:data_model[hostilenetworks:data_model=\"hostilenetworks:zombie\",hostilenetworks:data=400]").what()).toStack();
        edit(h, data -> {
            var slot = (CompoundTag) model.save(h.getLevel().registryAccess());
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
        onCopy(h, "hostilenetworks:loot_fabricator", List.of("1 hostilenetworks:prediction[hostilenetworks:data_model=\"hostilenetworks:zombie\"]"),
                List.of("8 minecraft:iron_ingot"), data -> {
                    var chosen = new CompoundTag();
                    chosen.putInt("hostilenetworks:zombie", 1);
                    data.put("saved_selections", chosen);
                });
    }

    /**
     * The chamber rolls mob predictions at random. Before 6.5 they replace the general one, since then they come on
     * top. Everything it made has to arrive, and the installed data model must stay.
     */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void hostileSimulationReturnsEveryResult(GameTestHelper h) {
        if (skip(h, "hostilenetworks:sim_chamber")) return;
        var rig = rig(h, "hostilenetworks:sim_chamber", List.of("1 hostilenetworks:prediction_matrix"),
                List.of("1 hostilenetworks:overworld_prediction"));
        var model = model(h);
        var results = List.of(rig.outputs.getFirst().what(),
                stack(h, "1 hostilenetworks:prediction[hostilenetworks:data_model=\"hostilenetworks:zombie\"]").what());
        boolean onTop = ModList.get().getModContainerById("hostilenetworks").orElseThrow().getModInfo().getVersion()
                .compareTo(new org.apache.maven.artifact.versioning.DefaultArtifactVersion("6.5")) >= 0;
        int[] rolled = {0};
        h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(rig::ready).thenExecute(rig::push)
                .thenWaitUntil(() -> {
                    rig.power();
                    var save = Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.getFirst().pos).saveWithoutMetadata(h.getLevel().registryAccess());
                    if (save.getInt("runtime") > 0) rolled[0] = save.getInt("predSuccess");
                    h.assertTrue(results.stream().mapToLong(rig::count).sum() > 0, "Waiting for a simulation result");
                }).thenIdle(40).thenExecute(() -> {
                    var inside = MachineContents.inside(Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.getFirst().pos),
                            h.getLevel().registryAccess());
                    h.assertTrue(rig.count(results.getFirst()) == (onTop || rolled[0] == 0 ? 1 : 0)
                            && rig.count(results.getLast()) == rolled[0] && rig.count(rig.inputs.getFirst().what()) == 0
                            && inside.size() == 1 && inside.keySet().iterator().next() instanceof AEItemKey left
                            && left.getItem() == model.getItem(), "Rolled " + rolled[0] + ", got " + results.stream().map(rig::count).toList() + ", machine holds " + inside);
                }).thenSucceed();
    }

    /** Advanced AE has a processing pattern of its own. It is not one for the molecular assembler, whatever else may be wrong with it. */
    @GameTest(template = "empty")
    public static void directedPattern(GameTestHelper h) throws ReflectiveOperationException {
        var r = new AssetTests.Rig(h);
        var one = List.of(stack(h, "1 minecraft:stone"));
        var pattern = (ItemStack) Class.forName("net.pedroksl.advanced_ae.common.patterns.AdvPatternDetailsEncoder")
                .getMethod("encodeProcessingPattern", List.class, List.class, HashMap.class).invoke(null, one, one, new HashMap<>(Map.of(one.getFirst().what(), Direction.UP)));
        r.owner.getInventory().setItem(9, AEBlocks.PATTERN_PROVIDER.stack());
        r.act("provider", 0, 1);
        r.owner.containerMenu.setCarried(pattern.copy());
        h.assertTrue(PatternDetailsHelper.decodePattern(pattern, h.getLevel()) != null && AppliedWorkshops.message("pattern_provider", Advanced.provider().getHoverName())
                .equals(CoreActions.execute(r.owner, r.core, "pattern", r.shop.id, 0, 0, "")), "Wrong reason for " + pattern);
        h.assertTrue(ItemStack.matches(pattern, r.owner.containerMenu.getCarried()), "Took " + pattern);
        h.succeed();
    }
}
