package dev.appliedworkshops;

import blusunrize.immersiveengineering.common.blocks.metal.ClocheBlockEntity;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.math.FloatingLong;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import sonar.fluxnetworks.api.device.IFluxDevice;
import sonar.fluxnetworks.api.network.SecurityLevel;
import sonar.fluxnetworks.common.connection.FluxNetworkData;
import sonar.fluxnetworks.common.device.TileFluxDevice;

/** What other mods ask everybody not to move. In a set it can come along all the same, and goes on working. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class MarkedTests {
    /** One click marks all of it, none of its parts can go without the others, and it is not offered as a machine of its own. */
    private static void whole(Stay t, int x, int high) {
        BlockPos foot = t.at(x, 0, 0);
        var all = BoundingBox.fromCorners(foot, foot.above(high - 1));
        for (int y = 0; y < high; y++) {
            BlockPos at = foot.above(y);
            var marked = Structures.at(t.home, at).box();
            t.h.assertTrue(marked.equals(all), "A click on " + t.home.getBlockState(at) + " marks " + marked + " instead of " + all);
            t.expect("incomplete", AreaRules.check(t.home, new Selection(t.home.dimension(), new BoundingBox(at), at), t.player).reason());
            t.expect("multiblock", MachinePolicy.check(t.home, at, t.home.getBlockState(at), t.home.getBlockEntity(at), t.player));
        }
    }

    /** A cloche with wheat in it. Each of its blocks only knows how far up it is, and so it is with the preheater and the pump. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void gardenCloche(GameTestHelper h) {
        AreaMoverTests.works(h, new Vec3i(4, 3, 1), 1, t -> {
            t.put(0, 0, 0, "immersiveengineering:cloche");
            t.put(1, 0, 0, "immersiveengineering:blastfurnace_preheater");
            t.put(2, 0, 0, "immersiveengineering:fluid_pump");
            whole(t, 0, 3);
            whole(t, 1, 3);
            whole(t, 2, 2);
            Supplier<ClocheBlockEntity> cloche = () -> (ClocheBlockEntity) t.level().getBlockEntity(t.at(0, 0, 0));
            cloche.get().getInventory().set(ClocheBlockEntity.SLOT_SOIL, new ItemStack(Items.DIRT));
            cloche.get().getInventory().set(ClocheBlockEntity.SLOT_SEED, new ItemStack(Items.WHEAT_SEEDS));
            cloche.get().getInventory().set(ClocheBlockEntity.SLOT_FERTILIZER, new ItemStack(Items.BONE_MEAL, 64));
            return new RealSite.Work(() -> {
                cloche.get().energyStorage.receiveEnergy(16_000, false);
                cloche.get().tank.fill(new FluidStack(Fluids.WATER, 4000), FluidAction.EXECUTE);
            }, () -> cloche.get().getInventory().stream().filter(stack -> stack.is(Items.WHEAT)).mapToInt(ItemStack::getCount).sum(), 3, 0);
        }).thenSucceed();
    }

    /** Factories of an add-on. One is as tall as the machine of Mekanism it is made from, the other is listed along with it for no reason. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void tallFactories(GameTestHelper h) {
        AreaMoverTests.works(h, new Vec3i(4, 2, 1), 2, t -> {
            t.install(0, 0, 0, "mekmm:ultimate_pressurised_reacting_factory");
            t.install(2, 0, 0, "mekmm:basic_centrifuging_factory");
            whole(t, 2, 2);
            var alone = MachinePolicy.check(t.home, t.at(0, 0, 0), t.home.getBlockState(t.at(0, 0, 0)), t.home.getBlockEntity(t.at(0, 0, 0)), t.player);
            h.assertTrue(alone == null, "It is only one block, but " + alone);
            Supplier<TileEntityMekanism> reactors = () -> (TileEntityMekanism) t.level().getBlockEntity(t.at(0, 0, 0)),
                    centrifuges = () -> (TileEntityMekanism) t.level().getBlockEntity(t.at(2, 0, 0));
            for (var slot : reactors.get().getInventorySlots(null)) slot.insertItem(RealSite.item("mekanism:bio_fuel").copyWithCount(64), Action.EXECUTE, AutomationType.MANUAL);
            reactors.get().getFluidTanks(null).get(0).insert(new FluidStack(Fluids.WATER, 8000), Action.EXECUTE, AutomationType.MANUAL);
            for (var tank : reactors.get().getGasTanks(null)) tank.insert(MekanismGases.HYDROGEN.getStack(8000), Action.EXECUTE, AutomationType.MANUAL);
            for (var tank : centrifuges.get().getGasTanks(null)) tank.insert(MekanismGases.NUCLEAR_WASTE.getStack(4000), Action.EXECUTE, AutomationType.MANUAL);
            return new RealSite.Work(() -> {
                for (var factory : Set.of(reactors.get(), centrifuges.get())) factory.getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(1_000_000));
            }, () -> {
                int substrate = reactors.get().getInventorySlots(null).stream().filter(slot -> slot.getStack().is(RealSite.item("mekanism:substrate").getItem())).mapToInt(slot -> slot.getStack().getCount()).sum();
                long plutonium = centrifuges.get().getGasTanks(null).stream().filter(tank -> tank.getType() == MekanismGases.PLUTONIUM.get()).mapToLong(tank -> tank.getStored()).sum();
                return (int) Math.min(substrate, plutonium);
            }, 1, 0);
        }).thenSucceed();
    }

    /** A point has the power of its network wherever it is, and the network knows of it only in one place. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void fluxPoint(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(2, 1, 1));
        t.floor();
        var network = FluxNetworkData.getInstance().createNetwork(t.r.owner, "Test", 0, SecurityLevel.PUBLIC, "");
        BlockPos plug = t.origin.offset(0, 0, 3);
        t.install(1, 0, 0, "mekanism:enrichment_chamber");
        t.put(0, 0, 3, "fluxnetworks:flux_plug");
        t.put(0, 0, 0, "fluxnetworks:flux_point");
        for (BlockPos device : Set.of(plug, t.origin)) ((TileFluxDevice) t.home.getBlockEntity(device)).connect(network);
        h.assertTrue(AreaRules.check(t.home, t.selection(), t.r.player("neighbour")).reason() == null, "Only for its owner");
        Supplier<TileEntityMekanism> chamber = () -> (TileEntityMekanism) t.level().getBlockEntity(t.at(1, 0, 0));
        h.onEachTick(() -> Caps.at(t.home, ForgeCapabilities.ENERGY, plug, Direction.UP).receiveEnergy(100_000, false));
        Runnable powered = () -> {
            h.assertTrue(!chamber.get().getEnergyContainers(null).get(0).getEnergy().isZero(), "No power for the chamber");
            var known = network.getAllConnections().stream().map(IFluxDevice::getGlobalPos).collect(Collectors.toSet());
            h.assertTrue(known.equals(Set.of(GlobalPos.of(t.home.dimension(), plug), GlobalPos.of(t.level().dimension(), t.at(0, 0, 0)))), "The network knows " + known);
        };
        h.startSequence().thenWaitUntil(powered).thenExecute(() -> {
            chamber.get().getEnergyContainers(null).get(0).setEnergy(FloatingLong.ZERO);
            t.goesIn(1);
        }).thenWaitUntil(powered).thenExecute(() -> {
            chamber.get().getEnergyContainers(null).get(0).setEnergy(FloatingLong.ZERO);
            t.comesBack();
        }).thenWaitUntil(powered).thenExecute(() -> FluxNetworkData.getInstance().deleteNetwork(network)).thenSucceed();
    }
}
