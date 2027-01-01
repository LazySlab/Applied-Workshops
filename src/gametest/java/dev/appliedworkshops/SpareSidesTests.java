package dev.appliedworkshops;

import static mekanism.api.RelativeSide.BACK;
import static mekanism.api.RelativeSide.BOTTOM;
import static mekanism.api.RelativeSide.FRONT;
import static mekanism.api.RelativeSide.LEFT;
import static mekanism.api.RelativeSide.RIGHT;
import static mekanism.api.RelativeSide.TOP;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import com.buuz135.industrial.block.core.tile.DissolutionChamberTile;
import com.hrznstudio.titanium.component.sideness.IFacingComponent.FaceMode;
import com.hrznstudio.titanium.util.FacingUtil.Sideness;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.common.inventory.slot.EnergyInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A machine out of an old line may have none of the sides open that a workshop goes by. Then it goes by those that are. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SpareSidesTests {
    private static final AEItemKey ORE = AEItemKey.of(Items.IRON_ORE), DUST = AEItemKey.of(AutoRig.item("mekanism:dust_iron"));

    /** Pipes went in from above and out at the back, and everything else was closed. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void inOnTopOutAtTheBack(GameTestHelper h) { order(h, DataType.NONE, Map.of(TOP, DataType.INPUT, BACK, DataType.OUTPUT)); }

    /** All sides take something, but where the workshop looks for the products there are none. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void inEverywhereOutAtTheBack(GameTestHelper h) { order(h, DataType.INPUT, Map.of(BACK, DataType.OUTPUT)); }

    /** It stood below a pattern provider, which handed over the ingredients and got the products back through the same side. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void inAndOutOnTop(GameTestHelper h) { order(h, DataType.NONE, Map.of(TOP, DataType.INPUT_OUTPUT)); }

    /** A slot for tablets is no way in, and no way out either. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void notByTheTablets(GameTestHelper h) {
        order(h, DataType.NONE, Map.of(TOP, DataType.ENERGY, RIGHT, DataType.ENERGY, LEFT, DataType.INPUT, BACK, DataType.OUTPUT));
    }

    private static void order(GameTestHelper h, DataType others, Map<RelativeSide, DataType> sides) {
        var rig = new Rig(h, "mekanism:enrichment_chamber", List.of(new GenericStack(ORE, 32)), List.of(new GenericStack(DUST, 64)), AEItems.ITEM_CELL_1K.stack());
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        var chamber = (TileEntityConfigurableMachine) h.getBlockEntity(Rig.CORE.above());
        chamber.getComponent().addUpgrades(Upgrade.SPEED, 8);
        set(chamber, TransmissionType.ITEM, others, sides);
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> h.assertTrue(rig.count(ORE) == 0, "Waiting for the CPU to take the ore")).thenExecute(() ->
                h.onEachTick(() -> h.assertTrue(rig.count(ORE) == 0, "Got " + rig.count(ORE) + " of the ore back"))).thenWaitUntil(() -> {
            rig.power();
            order.returned();
        }).thenSucceed();
    }

    /** The slot below holds what is infused. It gives that back, but never a product. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void notByWhatIsInfused(GameTestHelper h) {
        var rig = new Rig(h, "mekanism:metallurgic_infuser", List.of(new GenericStack(AEItemKey.of(Items.COPPER_INGOT), 1), new GenericStack(AEItemKey.of(Items.REDSTONE), 1)),
                List.of(new GenericStack(AEItemKey.of(AutoRig.item("mekanism:alloy_infused")), 1)), AEItems.ITEM_CELL_1K.stack());
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        rig.w.faces[5] |= 1;
        set(h.getBlockEntity(Rig.CORE.above()), TransmissionType.ITEM, DataType.INPUT, Map.of(BOTTOM, DataType.EXTRA, BACK, DataType.OUTPUT));
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> {
            rig.power();
            order.returned();
        }).thenSucceed();
    }

    /** Of other mods we only know whether there is a port, and this one leaves one without any tank behind. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void noFluidOnTop(GameTestHelper h) {
        var rig = ResourceTests.dissolution(h);
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, 6);
        new ResourceCpuTests.Order(rig).run(r -> {
            var chamber = (DissolutionChamberTile) r.upload();
            for (var tank : chamber.getMultiTankComponent().getTanks()) chamber.getMultiTankComponent().handleFacingChange(tank.getName(), Sideness.TOP, FaceMode.NONE.ordinal());
        }, () -> h.assertTrue(rig.tank("input_fluid") == 0 && rig.tank("output_fluid") == 0, "Some of it is still in there"));
    }

    /** A standing supply goes to the front unless told otherwise, and power may be set to come from there alone. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void suppliesAndPower(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, 0, ORE, 4);
        for (int side = 1; side < 6; side++) rig.w.setFace(side, 3, 0);
        rig.upload("mekanism:enrichment_chamber", tile -> {
            set(tile, TransmissionType.ITEM, DataType.NONE, Map.of(TOP, DataType.INPUT, BACK, DataType.OUTPUT));
            set(tile, TransmissionType.ENERGY, DataType.INPUT, Map.of(FRONT, DataType.NONE));
        });
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(ORE, 4))
                .thenWaitUntil(() -> h.assertTrue(rig.count(DUST) == 8, "Only " + rig.count(DUST) + " of 8 dusts")).thenSucceed();
    }

    /** Both go to the front, where only one of them fits in. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void suppliesForAnInfuser(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var wanted = List.of(AEItemKey.of(Items.COPPER_INGOT), AEItemKey.of(Items.REDSTONE));
        for (int i = 0; i < 2; i++) rig.feed(i, 0, wanted.get(i), 1);
        rig.upload("mekanism:metallurgic_infuser", tile -> {});
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> wanted.forEach(key -> rig.stock(key, 1)))
                .thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(AutoRig.item("mekanism:alloy_infused"))) == 1, "Waiting for the alloy")).thenSucceed();
    }

    /** Whoever names the slot for tablets means just that. An enrichment chamber would take redstone on every other side as well. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void tabletsWhereTheyAreSent(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, 1, AEItemKey.of(Items.REDSTONE), 0);
        rig.upload("mekanism:enrichment_chamber", tile -> {});
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(AEItemKey.of(Items.REDSTONE), 256)).thenIdle(40).thenExecute(() -> {
            h.assertTrue(rig.count(AEItemKey.of(Items.REDSTONE)) < 256, "Not even the slot for tablets got any");
            for (var slot : ((TileEntityConfigurableMachine) rig.tile(0)).getInventorySlots(null)) {
                h.assertTrue(slot instanceof EnergyInventorySlot || slot.isEmpty(), "Redstone went elsewhere: " + slot.getStack());
            }
        }).thenSucceed();
    }

    /** No side at all is what the player wants. With one that is open nothing changes, and what we feed from is not emptied. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void onlyIfThereIsNoOther(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.upload("mekanism:enrichment_chamber", tile -> set(tile, TransmissionType.ITEM, DataType.NONE,
                Map.of(TOP, DataType.INPUT_OUTPUT, LEFT, DataType.INPUT, BACK, DataType.OUTPUT)));
        h.startSequence().thenWaitUntil(rig::online).thenWaitUntil(() -> takes(rig, 1, 3, 5)).thenExecute(() -> {
            for (int side = 0; side < 6; side++) rig.w.setFace(side, 0, 0);
            takes(rig);
            rig.w.setFace(4, 0, 1);
            takes(rig);
            rig.w.setFace(3, 0, 2);
            takes(rig, 1, 3);
            rig.w.setFace(4, 0, 3);
            takes(rig, 3, 4);
            // The machine's own screen can be opened from the core.
            set(rig.tile(0), TransmissionType.ITEM, DataType.INPUT, Map.of(FRONT, DataType.OUTPUT));
        }).thenWaitUntil(() -> takes(rig, 0, 3, 4)).thenSucceed();
    }

    /** The sides on which the machine may hand us something, open on the machine or not. */
    private static void takes(AutoRig rig, Integer... sides) {
        var machine = rig.w.machines.getFirst();
        var taking = IntStream.range(0, 6).filter(side -> rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, machine.pos.relative(machine.side(side)),
                machine.side(side).getOpposite()).insertItem(0, new ItemStack(Items.GRAVEL), true).isEmpty()).boxed().toList();
        rig.h.assertTrue(taking.equals(List.of(sides)), "Takes products at " + taking + " instead of " + List.of(sides));
    }

    static void set(BlockEntity tile, TransmissionType what, DataType others, Map<RelativeSide, DataType> sides) {
        var config = ((TileEntityConfigurableMachine) tile).getConfig();
        for (var side : RelativeSide.values()) {
            config.getConfig(what).setDataType(sides.getOrDefault(side, others), side);
            config.sideChanged(what, side);
        }
    }
}
