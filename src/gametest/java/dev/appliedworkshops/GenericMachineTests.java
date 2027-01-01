package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.ResourceTests.Rig;
import com.enderio.machines.common.blockentity.SagMillBlockEntity;
import java.util.ArrayList;
import java.util.List;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.text.EnumColor;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.registries.MekanismInfuseTypes;
import mekanism.common.registries.MekanismPigments;
import mekanism.common.registries.MekanismSlurries;
import mekanism.common.resource.PrimaryResource;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;

/** Machines nobody adapted by name: they move, work, and never hand unprocessed ingredients back. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class GenericMachineTests {
    /** Advanced AE's reaction chamber, with the workshop's default sides and its exact recipe amounts. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void reactionChamberCompletesAFluidOrder(GameTestHelper h) {
        var rig = new Rig(h, "advanced_ae:reaction_chamber", List.of(
                new GenericStack(AEItemKey.of(AEItems.CERTUS_QUARTZ_CRYSTAL_CHARGED), 16),
                new GenericStack(AEItemKey.of(Items.REDSTONE), 16), new GenericStack(AEItemKey.of(Items.QUARTZ), 16),
                new GenericStack(AEFluidKey.of(Fluids.WATER), 500)),
                List.of(new GenericStack(AEItemKey.of(AEItems.FLUIX_CRYSTAL), 64)),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        new ResourceCpuTests.Order(rig).run(Rig::upload, () -> {
            var machine = rig.w.machines.get(0);
            h.assertTrue(!machine.reviewed && (machine.openings(Machine.level(h.getLevel())).get(0).open[0] & 64) != 0,
                    "Chamber should be generic and accept FE");
        });
    }

    /** A dropper gives everything back from any side, like a machine without separate input and output slots. */
    @GameTest(template = "empty")
    public static void ingredientsStayInsideAnUnknownMachine(GameTestHelper h) {
        var rig = new Rig(h, "minecraft:dropper", List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)), AEItems.ITEM_CELL_1K.stack());
        rig.w.faces[4] = 1;
        rig.w.faces[5] = 2;
        h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(rig::ready).thenExecute(rig::push)
                .thenIdle(40).thenExecute(() -> {
                    var dropper = (DispenserBlockEntity) Machine.level(h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos);
                    h.assertTrue(dropper.countItem(Items.RAW_IRON) == 1 && rig.count(AEItemKey.of(Items.RAW_IRON)) == 0,
                            "Ingredient was pulled back out");
                    dropper.clearContent();
                    dropper.setItem(0, new ItemStack(Items.IRON_INGOT));
                    dropper.setItem(1, new ItemStack(Items.FLINT)); // An unlisted by-product still comes home.
                }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.IRON_INGOT)) == 1
                        && rig.count(AEItemKey.of(Items.FLINT)) == 1, "Waiting for product and by-product"))
                .thenExecute(() -> {
                    var error = MachineMover.withdraw(rig.core, rig.w, rig.w.machines.get(0), rig.owner);
                    h.assertTrue(error == null, "Withdraw failed: " + error);
                }).thenSucceed();
    }

    private static DispenserBlockEntity dropper(Rig rig) {
        return (DispenserBlockEntity) Machine.level(rig.h.getLevel()).getBlockEntity(rig.w.machines.get(0).pos);
    }

    /** A -> B and B -> C share one workshop: B in the slot we filled is an ingredient, B anywhere else a product. */
    @GameTest(template = "empty")
    public static void sameItemIsToldApartByItsSlot(GameTestHelper h) {
        var b = AEItemKey.of(Items.IRON_INGOT);
        var rig = new Rig(h, "minecraft:dropper", List.of(new GenericStack(b, 2)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_NUGGET), 1)), AEItems.ITEM_CELL_1K.stack());
        rig.w.patterns.set(1, PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)}, new GenericStack[] {new GenericStack(b, 1)}));
        rig.w.faces[4] = 1;
        rig.w.faces[5] = 2;
        h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(rig::ready).thenExecute(rig::push)
                .thenIdle(20).thenExecute(() -> {
                    h.assertTrue(dropper(rig).getItem(0).getCount() == 2 && rig.count(b) == 0, "Undelivered or returned ingredient");
                    dropper(rig).setItem(3, new ItemStack(Items.IRON_INGOT, 5)); // The other job finishes meanwhile.
                }).thenIdle(20).thenExecute(() -> {
                    h.assertTrue(dropper(rig).getItem(0).getCount() == 2 && dropper(rig).getItem(3).isEmpty()
                            && rig.count(b) == 5, "Product kept or ingredient taken, ME=" + rig.count(b));
                    // The knowledge has to survive a save, or a restart would pull the ingredient out.
                    var saved = RoomStore.get(h.getLevel()).save(new CompoundTag());
                    var copy = RoomStore.read(saved).byId(rig.core.room().id).workshops.get(0).machines.get(0);
                    h.assertTrue(!copy.fed.isEmpty() && copy.fed.equals(rig.w.machines.get(0).fed), "Fed slots lost on save");
                    dropper(rig).setItem(0, ItemStack.EMPTY); // Consumed. The same slot may now hold a product.
                }).thenIdle(5).thenExecute(() -> dropper(rig).setItem(0, new ItemStack(Items.IRON_INGOT)))
                .thenIdle(20).thenExecute(() -> h.assertTrue(rig.count(b) == 6 && dropper(rig).isEmpty()
                        && rig.w.machines.get(0).fed.isEmpty(), "Emptied slot still treated as ingredient"))
                .thenSucceed();
    }

    /** Same question for tanks that fill and drain through one opening. */
    @GameTest(template = "empty")
    public static void sameFluidStaysInTheTankWeFilled(GameTestHelper h) {
        tank(h, "mekanism:basic_fluid_tank", AEFluidKey.of(Fluids.WATER), 12, AEItems.FLUID_CELL_1K.stack());
    }

    @GameTest(template = "empty")
    public static void sameGasStaysInTheTankWeFilled(GameTestHelper h) { chemical(h, OXYGEN); }
    @GameTest(template = "empty")
    public static void sameInfusionStaysInTheTankWeFilled(GameTestHelper h) { chemical(h, CARBON); }
    @GameTest(template = "empty")
    public static void samePigmentStaysInTheTankWeFilled(GameTestHelper h) { chemical(h, RED); }
    @GameTest(template = "empty")
    public static void sameSlurryStaysInTheTankWeFilled(GameTestHelper h) { chemical(h, SLURRY); }
    private static void chemical(GameTestHelper h, AEKey key) { tank(h, "mekanism:basic_chemical_tank", key, 48, AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance()); }

    /** One of each kind of chemicals. Mekanism has tanks, pipes and side settings of their own for each of them. */
    static final AEKey OXYGEN = MekanismKey.of(MekanismGases.OXYGEN.getStack(1)), CARBON = MekanismKey.of(MekanismInfuseTypes.CARBON.getStack(1)),
            RED = MekanismKey.of(MekanismPigments.PIGMENT_COLOR_LOOKUP.get(EnumColor.RED).getStack(1)),
            SLURRY = MekanismKey.of(MekanismSlurries.PROCESSED_RESOURCES.get(PrimaryResource.IRON).getCleanSlurry().getStack(1));
    static final TransmissionType[] CHEMICALS = {TransmissionType.GAS, TransmissionType.INFUSION, TransmissionType.PIGMENT, TransmissionType.SLURRY};

    private static void tank(GameTestHelper h, String id, AEKey key, int bits, ItemStack cell) {
        var rig = new Rig(h, id, List.of(new GenericStack(key, 500)),
                List.of(new GenericStack(AEItemKey.of(Items.CLAY), 1)), AEItems.ITEM_CELL_1K.stack(), cell);
        rig.w.patterns.set(1, PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.ICE), 1)}, new GenericStack[] {new GenericStack(key, 1000)}));
        java.util.Arrays.fill(rig.w.faces, bits);
        // A chemical tank pushes its content out by itself; this test is only about what we pull.
        if (h.getBlockEntity(Rig.CORE.above()) instanceof ISideConfiguration sides) {
            for (var kind : CHEMICALS) sides.getConfig().getConfig(kind).setEjecting(false);
        }
        h.startSequence().thenIdle(3).thenExecute(rig::upload).thenWaitUntil(rig::ready).thenExecute(rig::push)
                .thenIdle(40).thenExecute(() -> {
                    var machine = rig.w.machines.get(0);
                    h.assertTrue(rig.count(key) == 0 && !machine.fed.isEmpty(), "Ingredient came back: ME=" + rig.count(key) + " fed=" + machine.fed);
                    machine.fed.clear(); // Prove the tank really is drainable, so only the memory protected it.
                }).thenWaitUntil(() -> h.assertTrue(rig.count(key) == 500, "Tank is not drainable; test proves nothing"))
                .thenSucceed();
    }

    @GameTest(template = "empty")
    public static void structuresAndCoresStayPut(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        for (String[] c : new String[][] {{"ae2:quantum_ring", "multiblock"}, {"ae2:1k_crafting_storage", "multiblock"},
                {"mekanism:dynamic_tank", "multiblock"}, {"mekanism:digital_miner", "stays_outside"},
                {"mekanism:isotopic_centrifuge", "multiblock"},
                {"appliedworkshops:core", "stays_outside"}}) {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(
                    new ResourceLocation(c[0])).orElseThrow();
            r.level.setBlockAndUpdate(r.top, block.defaultBlockState());
            var reason = c[1].equals("multiblock") ? AppliedWorkshops.message(c[1]) : AppliedWorkshops.message(c[1], block.getName());
            var refusal = MachineMover.upload(r.core, r.shop, r.owner);
            h.assertTrue(reason.equals(refusal), "Wrong reason for " + c[0] + ": " + refusal);
            h.assertTrue(r.level.getBlockState(r.top).is(block) && r.room.used() == 0, "Refused block changed: " + c[0]);
            r.level.removeBlock(r.top, false);
        }
        r.level.setBlockAndUpdate(r.top, Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
        var wet = MachineMover.upload(r.core, r.shop, r.owner);
        r.level.setBlockAndUpdate(r.top, Blocks.AIR.defaultBlockState());
        h.assertTrue(AppliedWorkshops.message("waterlogged").equals(wet), "Wet chest not refused for its water: " + wet);
        h.succeed();
    }

    /** Whoever has named a machine on an anvil goes by that name in the core as well. */
    @GameTest(template = "empty")
    public static void namedOnAnAnvil(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var ids = List.of("minecraft:furnace", "mekanism:crusher", "ae2:inscriber", "minecraft:smoker");
        for (String id : ids) {
            var block = AutoRig.block(id);
            var item = new ItemStack(block);
            if (!id.equals(ids.get(0))) item.setHoverName(Component.literal("My " + id));
            r.level.setBlockAndUpdate(r.top, block.defaultBlockState());
            block.setPlacedBy(r.level, r.top, r.level.getBlockState(r.top), null, item);
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        }
        var shown = CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND);
        for (int i = 0; i < ids.size(); i++) {
            var machine = shown.getCompound(i);
            h.assertTrue(i == 0 ? !machine.contains("called") : machine.getString("called").equals("My " + ids.get(i)), "Instead of " + ids.get(i) + " it shows " + machine);
        }
        h.succeed();
    }

    /** Every mod family keeps upgrades somewhere else; the tooltip has to find them all and invent nothing. */
    @GameTest(template = "empty")
    public static void tooltipListsUpgradesAndContents(GameTestHelper h) {
        var iron = AEItemKey.of(Items.IRON_ORE);
        for (String[] c : new String[][] {{"mekanism:enrichment_chamber", "mekanism:upgrade_speed"},
                {"ae2:inscriber", "ae2:speed_card"}, {"advanced_ae:reaction_chamber", "ae2:speed_card"},
                {"enderio:sag_mill", "enderio:basic_capacitor"}, {"ironfurnaces:iron_furnace", "ironfurnaces:augment_speed"},
                {"minecraft:furnace", ""}}) {
            var pos = h.absolutePos(new net.minecraft.core.BlockPos(3, 2, 3));
            var level = h.getLevel();
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(new ResourceLocation(c[0]));
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            var tile = level.getBlockEntity(pos);
            var upgrade = c[1].isEmpty() ? ItemStack.EMPTY : new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .get(new ResourceLocation(c[1])));
            h.assertTrue(c[1].isEmpty() || !upgrade.isEmpty(), "No such upgrade " + c[1]);
            var items = Caps.at(level, ForgeCapabilities.ITEM_HANDLER, pos, null);
            if (tile instanceof appeng.api.upgrades.IUpgradeableObject ae) ae.getUpgrades().addItems(upgrade.copy());
            else if (tile instanceof mekanism.common.tile.interfaces.IUpgradeTile mek) mek.getComponent().addUpgrades(mekanism.api.Upgrade.SPEED, 1);
            else if (tile instanceof net.minecraft.world.Container furnace && !upgrade.isEmpty()) furnace.setItem(3, upgrade.copy());
            else if (tile instanceof SagMillBlockEntity mill) mill.getInventory().setStackInSlot(mill.getInventory().getLayout().getCapacitorSlot(), upgrade.copy()); // Only by hand.
            else if (!upgrade.isEmpty()) for (int i = items.getSlots() - 1; i >= 0; i--) if (items.insertItem(i, upgrade.copy(), false).isEmpty()) break;
            boolean filled = false;
            for (var side : net.minecraft.core.Direction.values()) {
                var port = Caps.at(level, ForgeCapabilities.ITEM_HANDLER, pos, side);
                for (int i = 0; port != null && !filled && i < port.getSlots(); i++) filled = port.insertItem(i, new ItemStack(Items.IRON_ORE), false).isEmpty();
            }
            if (!filled && tile instanceof net.minecraft.world.Container furnace) { furnace.setItem(0, new ItemStack(Items.IRON_ORE)); filled = true; }
            if (!filled && tile instanceof appeng.blockentity.AEBaseInvBlockEntity ae) ae.getInternalInventory().setItemDirect(0, new ItemStack(Items.IRON_ORE));
            var entry = new CompoundTag();
            MachineContents.describe(entry, level, new Machine(pos, net.minecraft.core.Direction.NORTH, new ItemStack(block)));
            h.assertTrue(names(h, entry, "upgrades").equals(upgrade.isEmpty() ? List.of() : List.of(AEItemKey.of(upgrade)))
                    && names(h, entry, "stored").equals(List.of(iron)) && entry.getInt("hidden") == 0, c[0] + " described as " + entry);
        }
        h.succeed();
    }

    private static List<AEKey> names(GameTestHelper h, CompoundTag entry, String list) {
        return entry.getList(list, net.minecraft.nbt.Tag.TAG_COMPOUND).stream()
                .map(t -> AEKey.fromTagGeneric(((CompoundTag) t).getCompound("key"))).toList();
    }

    /** What makes a mob stronger is saved with a name and an amount as well. It is nothing that is in there, and with an open core the log would hear about it twice a second. */
    @GameTest(template = "empty")
    public static void nothingUnknownInTheLog(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, Blocks.BEEHIVE.defaultBlockState());
        var hive = (BeehiveBlockEntity) level.getBlockEntity(pos);
        var bee = EntityType.BEE.create(level);
        bee.getAttribute(Attributes.ARMOR).addPermanentModifier(new AttributeModifier(AppliedWorkshops.id("strong").toString(), 5, AttributeModifier.Operation.ADDITION));
        hive.addOccupant(bee, false);
        int more = 0;
        for (String id : List.of("gone:thing", "minecraft:air", "minecraft:empty", "mekanism:empty")) for (String kind : List.of("id", "FluidName", "gasName", "infuseTypeName", "pigmentName", "slurryName"))
                for (String amount : List.of("Count", "Amount", "amount")) {
            CompoundTag stack = new CompoundTag(), slot = new CompoundTag();
            stack.putString(kind, id);
            stack.putInt(amount, 5);
            slot.put("in", stack);
            slot.putInt(amount, 5);
            hive.getPersistentData().put("slot" + more++, slot);
        }
        var machine = new Machine(pos, Direction.NORTH, new ItemStack(Items.BEEHIVE));
        var entry = new CompoundTag();
        var said = heard(() -> MachineContents.describe(entry, level, machine));
        h.assertTrue(MachineContents.data(hive).toString().contains(AppliedWorkshops.id("strong").toString()), "No bee of that kind in " + MachineContents.data(hive));
        h.assertTrue(entry.getList("bees", Tag.TAG_COMPOUND).size() == 1 && names(h, entry, "stored").isEmpty() && names(h, entry, "upgrades").isEmpty(), "Described as " + entry);
        h.assertTrue(said.isEmpty(), "The log now has " + said);
        h.succeed();
    }
    /** The warnings and errors that somebody writes to the log meanwhile. */
    private static List<String> heard(Runnable work) {
        var said = new ArrayList<String>();
        var here = Thread.currentThread();
        var ear = new AbstractAppender("aw-ear", null, null, false) {
            @Override public void append(LogEvent event) {
                if (Thread.currentThread() == here && event.getLevel().isMoreSpecificThan(Level.WARN)) said.add(event.getMessage().getFormattedMessage());
            }
        };
        ear.start();
        var log = (org.apache.logging.log4j.core.Logger) LogManager.getRootLogger();
        log.addAppender(ear);
        try {
            work.run();
        } finally {
            log.removeAppender(ear);
        }
        return said;
    }

    /** Fluids and chemicals are saved in several shapes. */
    @GameTest(template = "empty")
    public static void tooltipListsTanks(GameTestHelper h) {
        for (var c : new Object[][] {{"mekanism:basic_fluid_tank", AEFluidKey.of(Fluids.WATER)}, {"advanced_ae:reaction_chamber", AEFluidKey.of(Fluids.WATER)},
                {"industrialforegoing:dissolution_chamber", AEFluidKey.of(Fluids.WATER)},
                {"mekanism:basic_chemical_tank", OXYGEN}, {"mekanism:basic_chemical_tank", CARBON},
                {"mekanism:basic_chemical_tank", RED}, {"mekanism:basic_chemical_tank", SLURRY}}) {
            var pos = h.absolutePos(new net.minecraft.core.BlockPos(3, 2, 3));
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(new ResourceLocation((String) c[0]));
            h.getLevel().removeBlock(pos, false);
            h.getLevel().setBlockAndUpdate(pos, block.defaultBlockState());
            var machine = new Machine(pos, net.minecraft.core.Direction.NORTH, new ItemStack(block));
            var key = (AEKey) c[1];
            long sent = 0;
            for (int face = 0; face < 6 && sent == 0; face++) {
                for (var port : appeng.parts.automation.StackWorldBehaviors.createExternalStorageStrategies(h.getLevel(), pos, machine.side(face)).entrySet()) {
                    var storage = port.getKey() == key.getType() ? port.getValue().createWrapper(false, () -> {}) : null;
                    if (storage != null) sent = storage.insert(key, 250, appeng.api.config.Actionable.MODULATE, appeng.api.networking.security.IActionSource.empty());
                }
            }
            var entry = new CompoundTag();
            MachineContents.describe(entry, h.getLevel(), machine);
            var stored = entry.getList("stored", net.minecraft.nbt.Tag.TAG_COMPOUND);
            h.assertTrue(sent > 0 && names(h, entry, "stored").equals(List.of(key)) && stored.getCompound(0).getLong("amount") == sent,
                    c[0] + " holding " + sent + " described as " + entry);
        }
        h.succeed();
    }
}
