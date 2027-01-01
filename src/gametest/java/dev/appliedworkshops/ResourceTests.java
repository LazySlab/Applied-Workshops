package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import com.buuz135.industrial.block.core.tile.DissolutionChamberTile;
import com.hrznstudio.titanium.component.sideness.IFacingComponent.FaceMode;
import com.hrznstudio.titanium.util.FacingUtil.Sideness;
import com.mojang.authlib.GameProfile;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.RelativeSide;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.machine.TileEntityChemicalInfuser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real processing machines and ME storage. Only the CPU's handoff is supplied by the test. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class ResourceTests {
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void dissolutionMixedBatch(GameTestHelper h) {
        var rig = dissolution(h);
        var slime = rig.outputs.getFirst().what();
        var water = rig.outputs.getLast().what();
        h.startSequence().thenIdle(3).thenExecute(() -> dissolutionUpload(rig))
                .thenWaitUntil(rig::ready).thenExecute(() -> {
            // Leave exactly 67 mB free, then make the chamber hold the remaining 83 mB.
            rig.capacity = rig.storage().insert(water, 100_000_000, Actionable.MODULATE, rig.core.network().source());
            h.assertTrue(rig.capacity > 150 && rig.take(water, 67) == 67, "Fluid cell not mounted or not writable");
            rig.push();
            h.assertTrue(rig.tank("input_fluid") == 300, "Chamber did not receive 300 mB pink slime");
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(rig.count(slime) == 1 && rig.count(water) == rig.capacity,
                    "Waiting for pink slime + 67 mB water; item=" + rig.count(slime) + ", water=" + rig.count(water)
                            + "/" + rig.capacity + ", input=" + rig.tank("input_fluid") + ", output=" + rig.tank("output_fluid"));
        }).thenIdle(10).thenExecute(() -> {
            h.assertTrue(rig.tank("output_fluid") == 83, "Full ME cell must leave 83 mB in the chamber");
            h.assertTrue(rig.take(water, rig.capacity) == rig.capacity, "Could not empty water cell");
        }).thenWaitUntil(() -> h.assertTrue(rig.count(water) == 83, "Remaining 83 mB not delivered"))
                .thenIdle(20).thenExecute(() -> {
                    h.assertTrue(rig.count(water) == 83 && rig.count(slime) == 1, "Duplicate chamber products");
                    h.assertTrue(rig.tank("output_fluid") == 0 && rig.tank("input_fluid") == 0, "Residual chamber fluid");
                    rig.finish();
                }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void chemicalInfuserSplitInputs(GameTestHelper h) {
        var rig = infusion(h);
        var hydrogen = rig.inputs.getFirst().what();
        var chlorine = rig.inputs.getLast().what();
        var acid = rig.outputs.getFirst().what();
        h.startSequence().thenIdle(3).thenExecute(() -> infusionUpload(rig))
                .thenWaitUntil(() -> {
                    rig.ready();
                    var level = Machine.level(h.getLevel());
                    var pos = rig.w.machines.getFirst().pos;
                    h.assertTrue(level.shouldTickBlocksAt(net.minecraft.world.level.ChunkPos.asLong(pos)),
                            "Waiting for the infuser's remote chunk to start ticking");
                }).thenExecute(() -> {
            rig.push();
            var infuser = rig.infuser();
            h.assertTrue(infuser.leftTank.getStored() == 8 && infuser.rightTank.getStored() == 8
                    && hydrogen.equals(MekanismKey.of(infuser.leftTank.getStack()))
                    && chlorine.equals(MekanismKey.of(infuser.rightTank.getStack())), "Wrong chemical input tanks");
        }).thenWaitUntil(() -> {
            rig.power();
            var infuser = rig.infuser();
            h.assertTrue(rig.count(acid) == 8, "Expected 8 hydrogen chloride, ME=" + rig.count(acid)
                    + ", tanks=" + infuser.leftTank.getStored() + "/" + infuser.rightTank.getStored() + "/"
                    + infuser.centerTank.getStored() + ", FE supplied=" + rig.supplied);
        }).thenIdle(20).thenExecute(() -> {
            var infuser = rig.infuser();
            h.assertTrue(infuser.leftTank.isEmpty() && infuser.rightTank.isEmpty() && infuser.centerTank.isEmpty(),
                    "Residual infuser contents");
            h.assertTrue(rig.count(acid) == 8, "Duplicate hydrogen chloride");
            rig.finish();
        }).thenSucceed();
    }

    static Rig dissolution(GameTestHelper h) {
        var pink = ResourceLocation.parse("industrialforegoing:pink_slime");
        var pane = AEItemKey.of(Items.GLASS_PANE);
        var slime = AEItemKey.of(BuiltInRegistries.ITEM.getOptional(pink).orElseThrow());
        var fluid = AEFluidKey.of(BuiltInRegistries.FLUID.getOptional(pink).orElseThrow());
        var water = AEFluidKey.of(Fluids.WATER);
        var rig = new Rig(h, "industrialforegoing:dissolution_chamber",
                List.of(new GenericStack(pane, 1), new GenericStack(fluid, 300)),
                List.of(new GenericStack(slime, 1), new GenericStack(water, 150)),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.w.faces[4] |= 1 | 4;
        rig.w.faces[5] |= 2 | 8;
        return rig;
    }

    static void dissolutionUpload(Rig rig) {
        var chamber = (DissolutionChamberTile) rig.upload();
        // The chamber's input tank is drainable by default. Expose only products below.
        chamber.getMultiTankComponent().handleFacingChange("input_fluid", Sideness.BOTTOM, FaceMode.NONE.ordinal());
        chamber.getMultiInventoryComponent().handleFacingChange("input", Sideness.BOTTOM, FaceMode.NONE.ordinal());
    }

    static Rig infusion(GameTestHelper h) {
        var hydrogen = MekanismKey.of(new ChemicalStack(MekanismChemicals.HYDROGEN, 1));
        var chlorine = MekanismKey.of(new ChemicalStack(MekanismChemicals.CHLORINE, 1));
        var acid = MekanismKey.of(new ChemicalStack(MekanismChemicals.HYDROGEN_CHLORIDE, 1));
        var rig = new Rig(h, "mekanism:chemical_infuser",
                List.of(new GenericStack(hydrogen, 8), new GenericStack(chlorine, 8)),
                List.of(new GenericStack(acid, 8)), new ItemStack(AMItems.CHEMICAL_CELL_1K.get()));
        rig.w.faces[4] |= 16;
        rig.w.faces[5] |= 16;
        rig.w.faces[0] |= 32;
        return rig;
    }

    static void infusionUpload(Rig rig) {
        var infuser = (TileEntityChemicalInfuser) rig.upload();
        var config = infuser.getConfig().getConfig(TransmissionType.CHEMICAL);
        config.setDataType(DataType.INPUT_1, RelativeSide.TOP);
        config.setDataType(DataType.INPUT_2, RelativeSide.BOTTOM);
        config.setDataType(DataType.OUTPUT, RelativeSide.FRONT);
        for (var side : List.of(RelativeSide.TOP, RelativeSide.BOTTOM, RelativeSide.FRONT)) {
            infuser.getConfig().sideChanged(TransmissionType.CHEMICAL, side);
        }
    }

    static Rig reaction(GameTestHelper h) {
        var hydrogen = MekanismKey.of(new ChemicalStack(MekanismChemicals.HYDROGEN, 1));
        var ethene = MekanismKey.of(new ChemicalStack(MekanismChemicals.ETHENE, 1));
        var rig = new Rig(h, "mekanism:pressurized_reaction_chamber",
                List.of(new GenericStack(AEItemKey.of(RealSite.item("mekanism:bio_fuel")), 4), new GenericStack(AEFluidKey.of(Fluids.WATER), 20), new GenericStack(hydrogen, 200)),
                List.of(new GenericStack(AEItemKey.of(RealSite.item("mekanism:substrate")), 2), new GenericStack(ethene, 200)),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), new ItemStack(AMItems.CHEMICAL_CELL_1K.get()));
        System.arraycopy(new Workshop("").faces, 0, rig.w.faces, 0, rig.w.faces.length);
        return rig;
    }

    static final class Rig {
        static final BlockPos CORE = new BlockPos(5, 3, 5);
        static final BlockPos BRIDGE = CORE.east();
        // The drive's default front (north) has no grid connection. Keep the bridge on its back
        // so the two direct handoff tests do not depend on an optional CPU to complete the path.
        static final BlockPos DRIVE = BRIDGE.north();
        final GameTestHelper h;
        final ServerPlayer owner;
        final CoreBlockEntity core;
        final Workshop w = new Workshop("Resource test");
        final List<GenericStack> inputs, outputs;
        long supplied, capacity;

        Rig(GameTestHelper h, String block, List<GenericStack> inputs, List<GenericStack> outputs, ItemStack... cells) {
            this.h = h;
            this.inputs = inputs;
            this.outputs = outputs;
            owner = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "ResourceTest"));
            owner.setPos(h.absolutePos(CORE.south(2)).getCenter());
            h.setBlock(CORE, AppliedWorkshops.CORE.get());
            core = h.getBlockEntity(CORE);
            core.place(owner, new ItemStack(AppliedWorkshops.CORE.get()));
            core.room().workshops.clear(); // These tests add their own.
            w.resize(1);
            Arrays.fill(w.faces, 64);
            w.patterns.set(0, PatternDetailsHelper.encodeProcessingPattern(inputs, outputs));
            core.room().workshops.add(w);
            core.changed();
            var machineBlock = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(block)).orElseThrow();
            h.setBlock(CORE.above(), machineBlock);
            // setBlock alone skips the item components that initialize Mekanism side settings.
            h.getBlockEntity(CORE.above()).applyComponentsFromItemStack(new ItemStack(machineBlock));
            // Removable bridge: the drive and CPU (east twice) keep power when the core disconnects.
            h.setBlock(BRIDGE, AEBlocks.ENERGY_CELL.block());
            h.setBlock(DRIVE.east(), AEBlocks.CREATIVE_ENERGY_CELL.block());
            h.setBlock(DRIVE, AEBlocks.DRIVE.block());
            DriveBlockEntity drive = h.getBlockEntity(DRIVE);
            for (int i = 0; i < cells.length; i++) drive.getInternalInventory().setItemDirect(i, cells[i]);
        }

        Object upload() {
            var error = MachineMover.upload(core, w, owner);
            h.assertTrue(error == null, "Upload failed: " + error);
            return machine();
        }

        private Object machine() {
            return Machine.level(h.getLevel()).getBlockEntity(w.machines.getFirst().pos);
        }

        TileEntityChemicalInfuser infuser() { return (TileEntityChemicalInfuser) machine(); }

        int tank(String name) {
            var chamber = (DissolutionChamberTile) machine();
            return chamber.getMultiTankComponent().getTanks().stream().filter(t -> name.equals(t.getName()))
                    .findFirst().orElseThrow().getFluidAmount();
        }

        MEStorage storage() { return core.network().grid().getStorageService().getInventory(); }
        long count(AEKey key) { return storage().getAvailableStacks().get(key); }
        long take(AEKey key, long amount) { return storage().extract(key, amount, Actionable.MODULATE, core.network().source()); }

        void ready() {
            h.assertTrue(w.online && core.network().grid() != null, "ME provider offline");
            for (var input : inputs) {
                h.assertTrue(storage().insert(input.what(), input.amount(), Actionable.SIMULATE, core.network().source())
                        == input.amount(), "ME cell not ready for " + input.what());
            }
        }

        void push() {
            var pattern = PatternDetailsHelper.decodePattern(w.patterns.getFirst(), h.getLevel());
            h.assertTrue(pattern != null, "Cannot decode processing pattern");
            var counters = new KeyCounter[inputs.size()];
            for (int i = 0; i < inputs.size(); i++) {
                var stack = inputs.get(i);
                counters[i] = new KeyCounter();
                counters[i].add(stack.what(), stack.amount());
            }
            h.assertTrue(Routing.push(core, w, pattern, counters), "Processing handoff rejected: " + inputs);
            h.assertTrue(w.pending().isEmpty(), "Partial processing handoff: " + w.pending());
        }

        void power() {
            var port = h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, core.getBlockPos(), Direction.DOWN);
            h.assertTrue(port != null, "No FE input at core");
            supplied += port.receiveEnergy(100_000, false);
        }

        void finish() {
            h.assertTrue(supplied > core.room().energy, "No FE transferred from core to machine");
            for (var input : inputs) h.assertTrue(count(input.what()) == 0, "Input returned unprocessed: " + input.what());
            h.assertTrue(w.pending().isEmpty() && w.remainders.isEmpty(), "Resources left in routing buffers");
            var error = MachineMover.withdraw(core, w, w.machines.getFirst(), owner);
            h.assertTrue(error == null, "Withdraw failed: " + error);
        }
    }
}
