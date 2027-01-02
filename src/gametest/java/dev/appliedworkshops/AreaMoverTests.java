package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import mekanism.api.Action;
import mekanism.api.Upgrade;
import mekanism.api.math.FloatingLong;
import mekanism.common.content.network.transmitter.BoxedPressurizedTube;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.content.network.transmitter.UniversalCable;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.TileEntityBoundingBlock;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.machine.TileEntityElectricPump;
import mekanism.common.tile.machine.TileEntityIsotopicCentrifuge;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.UpgradeUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemHandlerHelper;
import owmii.powah.block.energizing.EnergizingRodTile;

/** Whole installations on their way through a core: stored, still working, put back, and nothing left on either side. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class AreaMoverTests {
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void productiveBees(GameTestHelper h) { works(h, RealSite.HIVE, 1, Stay::hive).thenSucceed(); }

    @GameTest(template = "empty", timeoutTicks = 12000)
    public static void industrialForegoing(GameTestHelper h) { works(h, RealSite.BEDS, 2, Stay::beds).thenSucceed(); }

    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void immersiveEngineering(GameTestHelper h) { works(h, RealSite.CRUSHER, 3, t -> t.crusher(12, true)).thenSucceed(); }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void mekanismSps(GameTestHelper h) {
        works(h, RealSite.SPS, 13, t -> {
            t.sps();
            return t.feedSps(new long[1]);
        }).thenSucceed();
    }

    /** A multiblock has no ports until its blocks have found each other. Whoever opens their page right after storing it must not read that there are none. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void portsShowWithinTwoSeconds(GameTestHelper h) {
        var t = new Stay(h, RealSite.SPS);
        t.floor();
        t.sps();
        h.startSequence().thenWaitUntil(() -> h.assertTrue(t.spsData().isFormed(), "SPS not formed")).thenExecute(() -> t.goesIn(13)).thenIdle(40).thenExecute(() -> {
            long ports = t.stored.openings(t.level()).stream().filter(o -> (o.offers & 48) != 0).count();
            h.assertTrue(ports > 0, "No port for chemicals yet, only " + t.stored.openings(t.level()).size() + " others");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void blastFurnace(GameTestHelper h) { works(h, RealSite.FURNACE, 2, Stay::blastFurnace).thenSucceed(); }

    /** Each rod knows the place of its orb. Both of them have to find it where it is now, and again when it is back. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void powahOrb(GameTestHelper h) {
        var site = new Stay[1];
        Runnable linked = () -> {
            for (int x = 1; x < 4; x += 2) {
                var rod = (EnergizingRodTile) site[0].level().getBlockEntity(site[0].at(x, 0, 0));
                h.assertTrue(rod.getOrbPos().equals(site[0].at(2, 0, 0)), "Rod " + x + " charges " + rod.getOrbPos());
            }
        };
        works(h, RealSite.ORB, 3, t -> {
            site[0] = t;
            var work = t.orb();
            return new RealSite.Work(() -> {
                linked.run();
                work.feed().run();
            }, work.made(), work.freeX(), work.freeZ());
        }).thenExecute(linked).thenSucceed();
    }

    /** Goes in and out while items, water, hydrogen and power are on their way through the pipes. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void mekanismPipes(GameTestHelper h) {
        long[] water = {0}, gas = {0};
        var site = new Stay[1];
        works(h, RealSite.LINE, 6, t -> {
            site[0] = t;
            var work = t.line();
            return new RealSite.Work(() -> {
                h.assertTrue(t.water() == water[0] && t.gas() == gas[0], "Holds " + t.water() + " of " + water[0] + " mB water and "
                        + t.gas() + " of " + gas[0] + " mB hydrogen");
                water[0] += t.cap(ForgeCapabilities.FLUID_HANDLER, 7, 0, 0, Direction.UP).fill(new FluidStack(Fluids.WATER, 5), FluidAction.EXECUTE);
                gas[0] += 5 - t.cap(mekanism.common.capabilities.Capabilities.GAS_HANDLER, 7, 1, 0, Direction.UP)
                        .insertChemical(MekanismGases.HYDROGEN.getStack(5), Action.EXECUTE).getAmount();
            }, work.made(), work.freeX(), work.freeZ());
        }).thenWaitUntil(() -> h.assertTrue(site[0].count(7, 0, 1, stack -> stack.is(RealSite.IRON_DUST)) == 48, "Waiting for the last dust"))
                .thenIdle(40).thenExecute(() -> h.assertTrue(site[0].count(7, 0, 1, stack -> true) == 48 && water[0] > 500 && gas[0] > 500,
                        "Too much dust, or hardly anything in the pipes: " + water[0] + ", " + gas[0])).thenSucceed();
    }

    /** Pipes divide up what they hold only once a tick. An autosave may ask first, and then more comes in before the move. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void mekanismPipesFilledAfterSaving(GameTestHelper h) {
        var t = new Stay(h, RealSite.LINE);
        t.line();
        h.startSequence().thenIdle(20).thenExecute(() -> {
            ((TileEntityEnergyCube) t.home.getBlockEntity(t.at(6, 2, 1))).getEnergyContainers(null).get(0).setEnergy(FloatingLong.ZERO); // Would hide what is lost.
            var pipes = (MechanicalPipe) ((TileEntityTransmitter) t.home.getBlockEntity(t.at(0, 0, 0))).getTransmitter();
            var tubes = (BoxedPressurizedTube) ((TileEntityTransmitter) t.home.getBlockEntity(t.at(0, 1, 0))).getTransmitter();
            var cables = (UniversalCable) ((TileEntityTransmitter) t.home.getBlockEntity(t.at(0, 2, 1))).getTransmitter();
            for (int amount : new int[] {100, 1000}) { // Saved with the small amounts, moved with the large ones.
                pipes.getTransmitterNetwork().fluidTank.setStack(new FluidStack(Fluids.WATER, amount));
                tubes.getTransmitterNetwork().getGasTank().setStack(MekanismGases.HYDROGEN.getStack(amount));
                cables.getTransmitterNetwork().energyContainer.setEnergy(FloatingLong.create(amount));
                if (amount == 100) for (var transmitter : List.of(pipes, tubes, cables)) transmitter.getTransmitterTile().saveWithoutMetadata();
            }
            var set = Blueprint.capture(t.home, t.origin, t.size);
            t.goesIn(6);
            long[] held = new long[3];
            var power = FloatingLong.ZERO;
            for (var tag : set.tiles.values()) {
                held[0] += tag.getCompound("fluid").getInt("Amount");
                held[1] += tag.getCompound("boxedChemical").getLong("amount");
                if (tag.getString("id").endsWith("_cable")) power = power.add(FloatingLong.parseFloatingLong(tag.getString("energy")));
            }
            held[2] = Math.round(power.doubleValue()); // Each of the six has a fraction.
            h.assertTrue(t.water() == 1000 && t.gas() == 1000 && held[2] == 1000, "Of 1000 each: " + t.water() + " water, " + t.gas() + " hydrogen, "
                    + held[2] + " power, tags " + Arrays.toString(held));
            var told = new CompoundTag();
            MachineContents.describe(told, t.level(), t.stored); // Six chambers, with none to five of them each.
            h.assertTrue(AutoTests.listed(told, "upgrades", t.level(), AEItemKey.of(UpgradeUtils.getStack(Upgrade.SPEED))) == 15, "Not all of their upgrades: " + told.get("upgrades"));
        }).thenIdle(20).thenExecute(() -> h.assertTrue(t.water() == 1000 && t.gas() == 1000, "Later " + t.water() + " and " + t.gas())).thenSucceed();
    }

    /** Held by the set, they are the same everywhere: a pump goes on taking water from below, and lava stays in its trench. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void waterAndLava(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(6, 4, 3));
        t.floor();
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 5, 1, 2)) t.set(pos.getX(), pos.getY(), pos.getZ(), RealSite.STONE);
        t.set(4, 1, 1, RealSite.AIR);
        t.set(3, 1, 1, Blocks.LAVA.defaultBlockState());
        t.set(1, 1, 1, Blocks.WATER.defaultBlockState());
        t.install(1, 2, 1, "mekanism:electric_pump");
        t.install(1, 3, 1, "mekanism:basic_fluid_tank");
        Supplier<TileEntityElectricPump> pump = () -> (TileEntityElectricPump) t.level().getBlockEntity(t.at(1, 2, 1));
        h.onEachTick(() -> pump.get().getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(100_000)));
        int[] had = {0};
        Runnable goesOn = () -> {
            int water = t.cap(ForgeCapabilities.FLUID_HANDLER, 1, 3, 1, Direction.UP).getFluidInTank(0).getAmount();
            h.assertTrue(water > had[0], "The pump stands still at " + water);
            had[0] = water;
            var nodes = pump.get().saveWithoutMetadata().getList("recurringNodes", Tag.TAG_COMPOUND);
            h.assertTrue(nodes.size() == 1 && NbtUtils.readBlockPos(nodes.getCompound(0)).equals(t.at(1, 1, 1)), "The pump looks for its water elsewhere");
            var there = IntStream.range(1, 5).mapToObj(x -> t.level().getFluidState(t.at(x, 1, 1))).toList();
            h.assertTrue(there.equals(List.of(Fluids.WATER.getSource(false), Fluids.EMPTY.defaultFluidState(), Fluids.LAVA.getSource(false), Fluids.LAVA.getFlowing(6, false))),
                    "In the trench: " + there);
            for (int x : new int[] {1, 3, 4}) t.level().scheduleTick(t.at(x, 1, 1), there.get(x - 1).getType(), 1); // Now they have to look for a way out.
        };
        h.startSequence().thenIdle(80).thenExecute(goesOn).thenIdle(80).thenExecute(goesOn).thenIdle(10).thenExecute(() -> t.goesIn(3)).thenIdle(80).thenExecute(goesOn).thenIdle(80)
                .thenExecute(goesOn).thenIdle(10).thenExecute(t::comesBack).thenIdle(80).thenExecute(goesOn).thenIdle(80).thenExecute(goesOn).thenSucceed();
    }

    /** It fills a trench from one end to the other, and keeps a list of where to go on. That is in the trench that came along. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void plenisher(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(5, 4, 3));
        t.floor();
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 4, 1, 2)) t.set(pos.getX(), pos.getY(), pos.getZ(), RealSite.STONE);
        for (int x = 1; x < 4; x++) t.set(x, 1, 1, RealSite.AIR);
        t.install(1, 2, 1, "mekanism:fluidic_plenisher");
        h.onEachTick(() -> ((TileEntityMekanism) t.level().getBlockEntity(t.at(1, 2, 1))).getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(100_000)));
        var steps = h.startSequence();
        for (int x = 1; x < 4; x++) {
            BlockPos next = new BlockPos(x, 1, 1);
            steps.thenExecute(() -> t.cap(ForgeCapabilities.FLUID_HANDLER, 1, 2, 1, Direction.UP).fill(new FluidStack(Fluids.WATER, 1000), FluidAction.EXECUTE))
                    .thenWaitUntil(() -> h.assertTrue(t.level().getFluidState(t.corner().offset(next)).isSource(), "No water at " + next + " " + t.level().dimension().location()))
                    .thenIdle(30);
            if (x == 1) steps.thenExecute(() -> t.goesIn(3));
            if (x == 2) steps.thenExecute(() -> {
                t.r.ok(AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner)); // In what order it lists them depends on where they are.
                t.stored = null;
            });
        }
        steps.thenSucceed();
    }

    /** On its own there is nothing to fill. What is below it is how it gets its water. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void plenisherInABay(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.install(1, 1, 1, "mekanism:fluidic_plenisher");
        t.r.ok(AreaMover.storeEach(t.r.core, t.r.shop, t.selection(), t.r.owner));
        BlockPos pos = t.r.shop.machines.get(0).pos;
        h.onEachTick(() -> {
            ((TileEntityMekanism) t.rooms.getBlockEntity(pos)).getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(100_000));
            t.rooms.getBlockEntity(pos).getCapability(ForgeCapabilities.FLUID_HANDLER, Direction.UP).resolve().orElseThrow().fill(new FluidStack(Fluids.WATER, 1000), FluidAction.EXECUTE);
        });
        h.startSequence().thenIdle(100).thenExecute(() -> {
            for (Direction side : Direction.values()) h.assertTrue(t.rooms.getBlockEntity(pos.relative(side)) instanceof MachinePorts.Port, side + " is " + t.rooms.getBlockState(pos.relative(side)));
            h.assertTrue(BlockPos.betweenClosedStream(pos.offset(-2, -2, -2), pos.offset(2, 2, 2)).allMatch(at -> t.rooms.getFluidState(at).isEmpty()), "It pours water around");
        }).thenSucceed();
    }

    /** Machines with stand-ins for their other half, and the one that other mods may not move. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void mekanismTallMachines(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(6, 3, 3));
        String[] ids = {"isotopic_centrifuge", "solar_neutron_activator", "pigment_mixer", "modification_station", "pressurized_reaction_chamber"};
        for (int i = 0; i < 3; i++) t.install(2 * i, 0, 0, "mekanism:" + ids[i]);
        t.install(1, 0, 2, "mekanism:" + ids[3]);
        t.install(5, 0, 2, "mekanism:" + ids[4]);
        Supplier<TileEntityIsotopicCentrifuge> centrifuge = () -> (TileEntityIsotopicCentrifuge) t.level().getBlockEntity(t.at(0, 0, 0));
        centrifuge.get().inputTank.setStack(MekanismGases.NUCLEAR_WASTE.getStack(1000));
        long[] made = {0};
        Runnable more = () -> h.assertTrue(centrifuge.get().outputTank.getStored() > made[0], "Centrifuge stands still at " + made[0]);
        h.onEachTick(() -> centrifuge.get().getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(100_000)));
        h.startSequence().thenWaitUntil(more).thenExecute(() -> {
            made[0] = centrifuge.get().outputTank.getStored();
            t.goesIn(5);
            h.assertTrue(((TileEntityBoundingBlock) t.rooms.getBlockEntity(t.at(0, 1, 0))).getMainPos().equals(t.at(0, 0, 0)), "Stand-in looks for its machine elsewhere");
        }).thenWaitUntil(more).thenExecute(() -> {
            made[0] = centrifuge.get().outputTank.getStored();
            t.comesBack();
        }).thenWaitUntil(more).thenExecute(() -> {
            // Taking away the upper half takes the lower one along, here and nowhere else.
            t.home.destroyBlock(t.at(2, 1, 0), false);
            h.assertTrue(t.home.isEmptyBlock(t.at(2, 0, 0)) && !t.home.isEmptyBlock(t.at(4, 0, 0)), "Halves no longer belong together");
        }).thenSucceed();
    }

    /** Frames the whole old line and stores its machines one by one. The plumbing stays, and so does whatever finds no bay. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void oneByOne(GameTestHelper h) {
        var t = new Stay(h, RealSite.LINE);
        t.line();
        var r = t.r;
        r.room.upgrades.clear(); // Four bays.
        for (int x = 0; x < 6; x++) t.chamber(x).getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(1000 + x));
        var before = Blueprint.capture(t.home, t.origin, t.size);
        int[] asked = {0};
        Consumer<BlockEvent.BreakEvent> count = event -> asked[0] += event.getPlayer() == r.owner ? 1 : 0;
        listening(BlockEvent.BreakEvent.class, count, () -> r.ok(AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner)));
        h.assertTrue(asked[0] == 4 && r.room.used() == 4 && r.shop.machines.size() == 4, "Four bays took " + r.room.used() + ", asked for " + asked[0]);
        h.assertTrue(AreaRules.check(t.home, t.selection(), r.owner).machines().size() == 2, "Two should be left: " + AreaRules.check(t.home, t.selection(), r.owner));
        t.expect("bays_full", AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner));
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        r.ok(AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner));
        h.assertTrue(r.shop.machines.size() == 6 && r.room.used() == 6, "Stored " + r.shop.machines.size());
        t.expect("none_to_store", AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner));
        for (int x = 0; x < 6; x++) {
            var machine = r.shop.machines.get(x);
            var data = t.rooms.getBlockEntity(machine.pos).saveWithoutMetadata();
            var was = before.tiles.get(new BlockPos(x, 1, 1)).copy();
            was.remove("id");
            h.assertTrue(was.equals(data), "Chamber " + x + " changed: " + was + " became " + data);
            h.assertTrue(t.home.isEmptyBlock(t.at(x, 1, 1)), "Chamber " + x + " is still there");
            for (int[] rest : new int[][] {{0, 0}, {0, 1}, {1, 0}, {2, 1}}) {
                BlockPos at = new BlockPos(x, rest[0], rest[1]);
                h.assertTrue(t.home.getBlockState(t.origin.offset(at)).getBlock() == t.block(before, at), "Took the plumbing at " + at);
            }
        }
        t.dry(t.home, t.origin);
        h.succeed();
    }

    /** Something new has to come out at home, inside, and at home again. */
    static GameTestSequence works(GameTestHelper h, Vec3i size, int bays, Function<Stay, RealSite.Work> build) {
        var t = new Stay(h, size);
        t.floor();
        var work = build.apply(t);
        int[] before = {0};
        Runnable more = () -> h.assertTrue(work.made().getAsInt() > before[0], "Nothing new since " + before[0]);
        h.onEachTick(work.feed());
        return h.startSequence().thenWaitUntil(more).thenExecute(() -> {
            before[0] = work.made().getAsInt();
            t.goesIn(bays);
        }).thenWaitUntil(more).thenExecute(() -> {
            before[0] = work.made().getAsInt();
            t.comesBack();
        }).thenWaitUntil(more);
    }

    /** A furnace, a full chest, a door, and a wall torch. Every refusal leaves all of it exactly as it was. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void refusals(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.cottage();
        var r = t.r;
        t.refused("workshop_gone", () -> AreaMover.store(r.core, new Workshop("elsewhere"), t.selection(), r.owner));
        t.refused("incomplete", () -> AreaMover.store(r.core, r.shop, t.selection(new Vec3i(3, 2, 3)), r.owner));
        t.refused("none_to_store", () -> AreaMover.store(r.core, r.shop, new Selection(t.home.dimension(),
                BoundingBox.fromCorners(t.at(0, 4, 0), t.at(1, 4, 1)), t.at(0, 4, 0)), r.owner));
        var small = r.shop.machines;
        while (r.room.used() < r.room.capacity()) small.add(new Machine(BlockPos.ZERO, Direction.NORTH, ItemStack.EMPTY));
        t.refused("bays_full", () -> AreaMover.store(r.core, r.shop, t.selection(), r.owner));
        t.refused("bays_full", () -> AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner));
        small.remove(small.size() - 1); // 36 blocks want two.
        t.refused("bays_short", () -> AreaMover.store(r.core, r.shop, new Selection(t.home.dimension(),
                BoundingBox.fromCorners(t.at(0, 0, 0), t.at(2, 3, 2)), t.at(0, 0, 0)), r.owner));
        small.clear();

        // Another mod says no to a single block of it, or changes one while it is asked.
        BlockPos chest = t.at(1, 0, 0);
        List<BlockPos> asked = new ArrayList<>();
        r.owner.getInventory().setItem(r.owner.getInventory().selected, new ItemStack(Items.DIAMOND_PICKAXE));
        Consumer<BlockEvent.BreakEvent> claim = event -> {
            if (event.getPlayer() != r.owner) return;
            asked.add(event.getPos());
            h.assertTrue(r.owner.getMainHandItem().isEmpty(), "Asked with a tool in hand");
            if (event.getPos().equals(chest)) event.setCanceled(true);
        };
        listening(BlockEvent.BreakEvent.class, claim, () -> t.refused("area_protected", () -> AreaMover.store(r.core, r.shop, t.selection(), r.owner)));
        h.assertTrue(asked.get(asked.size() - 1).equals(chest) && r.owner.getMainHandItem().is(Items.DIAMOND_PICKAXE), "Asked on, or lost the tool: " + asked);
        Consumer<BlockEvent.BreakEvent> meddler = event -> {
            if (event.getPlayer() == r.owner && event.getPos().equals(chest)) t.home.setBlockAndUpdate(t.at(2, 2, 2), Blocks.SPAWNER.defaultBlockState());
        };
        listening(BlockEvent.BreakEvent.class, meddler, () -> {
            var before = r.room.used();
            t.expect("changed", AreaMover.store(r.core, r.shop, t.selection(), r.owner));
            h.assertTrue(r.room.used() == before && t.home.getBlockState(chest).is(Blocks.CHEST), "Went on with a changed box");
        });
        t.home.setBlockAndUpdate(t.at(2, 2, 2), RealSite.AIR);

        t.goesIn(1);
        t.refused("workshop_gone", () -> AreaMover.putBack(r.core, new Workshop(""), t.stored, r.owner));
        t.refused("machine_gone", () -> AreaMover.putBack(r.core, r.shop, new Machine(t.stored.id, t.stored.pos, Direction.NORTH, t.stored.icon, t.stored.area), r.owner));
        t.home.setBlockAndUpdate(t.origin.offset(2, 2, 2), Blocks.GLASS.defaultBlockState()); // The one free corner counts too.
        t.refused("in_the_way", () -> AreaMover.putBack(r.core, r.shop, t.stored, r.owner));
        t.home.removeBlock(t.origin.offset(2, 2, 2), false);
        var pig = EntityType.PIG.create(t.home);
        pig.setPos(Vec3.atBottomCenterOf(t.origin.offset(1, 1, 1)));
        t.home.addFreshEntity(pig);
        t.refused("occupied", () -> AreaMover.putBack(r.core, r.shop, t.stored, r.owner));
        pig.discard();
        t.refused("in_rooms", () -> {
            r.owner.setServerLevel(t.rooms);
            try {
                return AreaMover.place(r.core, r.shop, t.stored, r.owner, new BlockPos(0, 100, 0));
            } finally {
                r.owner.setServerLevel(t.home);
            }
        });
        asked.clear();
        Consumer<BlockEvent.EntityPlaceEvent> neighbour = event -> {
            if (event.getEntity() != r.owner) return;
            asked.add(event.getPos());
            if (asked.size() == 3) event.setCanceled(true);
        };
        listening(BlockEvent.EntityPlaceEvent.class, neighbour, () -> t.refused("area_protected", () -> AreaMover.putBack(r.core, r.shop, t.stored, r.owner)));
        h.assertTrue(asked.size() == 3, "Asked for " + asked);
        // Surges installed in it come back as items, so there has to be room for them.
        var bag = r.owner.getInventory();
        t.stored.surges = 3;
        for (int slot = 0; slot < bag.items.size(); slot++) bag.setItem(slot, new ItemStack(Items.STONE, 64));
        t.refused("inventory_full", () -> AreaMover.putBack(r.core, r.shop, t.stored, r.owner));
        bag.clearContent();
        t.comesBack(() -> MachineMover.withdraw(r.core, r.shop, t.stored, r.owner)); // The button of single machines does the same.
        h.assertTrue(bag.items.stream().filter(SoulBoost::isSurge).mapToInt(ItemStack::getCount).sum() == 3, "Surges not handed back");
        h.succeed();
    }

    private static <T extends Event> void listening(Class<T> type, Consumer<T> listener, Runnable during) {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, type, listener);
        try {
            during.run();
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
    }

    /** What any block replaces when it is put down by hand does not stand in the way of a set either. A crop does. */
    @GameTest(template = "empty")
    public static void overgrown(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.cottage();
        t.goesIn(1);
        BlockState[] weeds = {Blocks.GRASS.defaultBlockState(), Blocks.SNOW.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                Fluids.FLOWING_WATER.getFlowing(3, false).createLegacyBlock(), Blocks.TALL_GRASS.defaultBlockState(), Blocks.VINE.defaultBlockState()};
        Consumer<Block> grow = last -> {
            for (int i = 0; i < 26; i++) t.home.setBlock(t.origin.offset(i % 3, i / 3 % 3, i / 9), weeds[i % weeds.length], Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            t.home.setBlock(t.origin.offset(2, 2, 2), last.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        };
        grow.accept(Blocks.WHEAT);
        t.refused("in_the_way", () -> AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner));
        grow.accept(Blocks.FIRE);
        t.comesBack();
        // Grass on the ground outside does not come along, and what stands on a block of the set does.
        t.home.setBlockAndUpdate(t.origin.offset(2, -1, 2), Blocks.GRASS_BLOCK.defaultBlockState());
        t.home.setBlockAndUpdate(t.origin.offset(2, 0, 2), Blocks.TALL_GRASS.defaultBlockState());
        t.home.setBlockAndUpdate(t.origin.offset(2, 1, 2), Blocks.TALL_GRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        t.home.setBlockAndUpdate(t.origin.offset(2, 1, 0), Blocks.SNOW.defaultBlockState()); // On the furnace.
        t.r.ok(AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
        t.stored = t.r.shop.machines.get(t.r.shop.machines.size() - 1);
        t.gone(t.home, t.origin);
        h.assertTrue(t.rooms.getBlockState(t.stored.pos.offset(2, 1, 0)).is(Blocks.SNOW) && t.rooms.isEmptyBlock(t.stored.pos.offset(2, 0, 2))
                && t.rooms.isEmptyBlock(t.stored.pos.offset(2, 1, 2)), "Took the wrong plants along");
        t.comesBack();
        h.succeed();
    }

    /** Flowers make way as well, but they are worth something: afterwards they lie beside the set, every single one. Until it stands there, nothing has happened to them. */
    @GameTest(template = "empty")
    public static void flowersMakeWay(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.cottage();
        t.goesIn(1);
        for (BlockPos ground : BlockPos.betweenClosed(t.origin.below(), t.origin.offset(2, -1, 2))) t.home.setBlockAndUpdate(ground, Blocks.GRASS_BLOCK.defaultBlockState());
        t.home.setBlockAndUpdate(t.origin, Blocks.DANDELION.defaultBlockState());
        DoublePlantBlock.placeAt(t.home, Blocks.SUNFLOWER.defaultBlockState(), t.origin.offset(1, 0, 1), Block.UPDATE_ALL);
        // Only the upper half of this one is in the way.
        BlockPos half = t.origin.offset(1, -1, 2);
        t.home.setBlockAndUpdate(half.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        DoublePlantBlock.placeAt(t.home, Blocks.SUNFLOWER.defaultBlockState(), half, Block.UPDATE_ALL);
        // And here the set has nothing but air.
        BlockPos petals = t.origin.offset(2, 0, 2), corner = t.origin.offset(2, 2, 2);
        t.home.setBlockAndUpdate(petals, Blocks.PINK_PETALS.defaultBlockState().setValue(BlockStateProperties.FLOWER_AMOUNT, 3));

        Supplier<Component> putBack = () -> AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner);
        Consumer<String> untouched = why -> {
            var meadow = Blueprint.capture(t.home, t.origin, t.size);
            t.refused(why, putBack);
            t.same(meadow, Blueprint.capture(t.home, t.origin, t.size), "Outside after " + why);
            t.dry(t.home, t.origin);
        };
        t.home.setBlockAndUpdate(corner, RealSite.STONE);
        untouched.accept("in_the_way");
        t.home.removeBlock(corner, false);
        Consumer<BlockEvent.BreakEvent> gardener = event -> { if (event.getPlayer() == t.r.owner && event.getPos().equals(petals)) event.setCanceled(true); };
        listening(BlockEvent.BreakEvent.class, gardener, () -> untouched.accept("area_protected"));
        // Someone answers the arrival of the barrel by building in the middle of the set.
        AssetTests.whenBack(t.home, t.origin, () -> t.home.setBlock(corner, RealSite.STONE, Block.UPDATE_CLIENTS));
        untouched.accept("not_moved");

        var set = Blueprint.capture(t.rooms, t.stored.pos, t.size);
        t.r.ok(putBack.get());
        t.same(set, Blueprint.capture(t.home, t.origin, t.size), "Among the flowers");
        t.left();
        var picked = RealSite.lying(t.home, t.origin, t.size);
        h.assertTrue(picked.equals(Map.of(Items.DANDELION, 1, Items.SUNFLOWER, 2, Items.PINK_PETALS, 3)) && t.home.isEmptyBlock(half), "On the ground: " + picked);
        for (var drop : RealSite.drops(t.home, t.origin, t.size)) h.assertTrue(!t.box().isInside(drop.blockPosition()), "Stuck in the set: " + drop);
        h.succeed();
    }

    /** Taken from a dimension where nobody is any more, put down in front of the player instead, and taken from there. */
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void anotherDimension(GameTestHelper h) {
        var end = h.getLevel().getServer().getLevel(Level.END);
        var r = new AssetTests.Rig(h);
        var random = h.getLevel().random;
        var t = new Stay(r, end, new BlockPos(500 + 16 * random.nextInt(8) - 1, 100, 500 + 16 * random.nextInt(8)), new Vec3i(3, 3, 3));
        t.cottage();
        Runnable unloaded = () -> h.assertTrue(!end.isLoaded(t.origin), "Still loaded");
        Runnable awake = () -> h.assertTrue(Awake.running(end, BoundingBox.fromCorners(t.origin, t.origin.offset(t.size).offset(-1, -1, -1))), "Still asleep"); // ErrandTests has what the player gets to see meanwhile.
        Consumer<BlockEvent.BreakEvent> claim = event -> h.assertTrue(event.getPlayer() != r.owner || r.owner.level() == end, "Asked in the wrong dimension");
        h.startSequence().thenWaitUntil(unloaded).thenWaitUntil(awake).thenExecute(() -> {
            listening(BlockEvent.BreakEvent.class, claim, () -> t.goesIn(1));
            h.assertTrue(r.owner.level() == h.getLevel(), "The player went along");
        }).thenWaitUntil(unloaded).thenWaitUntil(awake).thenExecute(t::comesBack).thenWaitUntil(unloaded).thenWaitUntil(awake).thenExecute(() -> {
            // One by one works from here as well: only the furnace is a machine.
            listening(BlockEvent.BreakEvent.class, claim, () -> r.ok(AreaMover.storeEach(r.core, r.shop, t.selection(), r.owner)));
            var furnace = r.shop.machines.get(0);
            h.assertTrue(r.room.used() == 1 && furnace.area == null && ((FurnaceBlockEntity) t.rooms.getBlockEntity(furnace.pos)).countItem(Items.RAW_IRON) == 64
                    && end.isEmptyBlock(t.at(2, 0, 0)) && !end.isEmptyBlock(t.at(1, 0, 0)), "Took the wrong thing");
            r.ok(MachineMover.withdraw(r.core, r.shop, furnace, r.owner));
            t.goesIn(1);
            // Its dimension gets removed. Any other place will do, even with the player out of reach of the core.
            var gone = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, AppliedWorkshops.id("removed")), t.origin);
            var m = t.stored;
            var lost = new Machine(m.id, m.pos, m.front, m.icon, new Area(m.area.size(), m.area.bays(), gone, m.area.main()));
            r.shop.machines.set(0, lost);
            t.stored = lost;
            t.refused("home_gone", () -> AreaMover.putBack(r.core, r.shop, lost, r.owner));
            BlockPos corner = h.absolutePos(new BlockPos(9, 2, 9));
            r.owner.setPos(corner.getX() + 40, corner.getY(), corner.getZ());
            var set = Blueprint.capture(t.rooms, lost.pos, t.size);
            r.ok(AreaMover.place(r.core, r.shop, lost, r.owner, corner));
            t.same(set, Blueprint.capture(h.getLevel(), corner, t.size), "Put down elsewhere");
            t.left();
        }).thenSucceed();
    }

    /** Whoever answers the removal by building at both ends keeps his blocks, and the set gets a new place inside. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void bothEndsTaken(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.cottage();
        t.goesIn(1);
        var m = t.stored;
        var set = Blueprint.capture(t.rooms, m.pos, t.size);
        var barrel = new BarrelBlockEntity(m.pos, t.rooms.getBlockState(m.pos)) {
            /** Only now are all of the blocks gone. */
            @Override public void setRemoved() {
                super.setRemoved();
                t.rooms.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
                t.home.setBlockAndUpdate(t.origin, Blocks.OBSIDIAN.defaultBlockState());
            }
        };
        t.rooms.setBlockEntity(barrel);
        t.expect("moved_inside", AreaMover.putBack(t.r.core, t.r.shop, m, t.r.owner));
        t.stored = t.r.shop.machines.get(0);
        h.assertTrue(t.stored.id.equals(m.id) && !t.stored.pos.equals(m.pos) && t.r.room.used() == 1
                && t.stored.area.equals(m.area) && ItemStack.matches(t.stored.icon, m.icon), "Not the same installation: " + t.stored.area);
        t.same(set, Blueprint.capture(t.rooms, t.stored.pos, t.size), "In its new place");
        h.assertTrue(t.rooms.getBlockState(m.pos).is(Blocks.OBSIDIAN) && t.home.getBlockState(t.origin).is(Blocks.OBSIDIAN), "Pushed someone's block aside");
        t.rooms.removeBlock(m.pos, false);
        t.home.removeBlock(t.origin, false);
        t.comesBack();
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void turnedAwayFromConduits(GameTestHelper h) {
        turnedAway(h, List.of("item", "fluid", "energy"), (pipes, what) -> {
            for (int x : PIPES) pipes.lay(new BlockPos(x, 0, row(what)), what);
            for (int x : PIPES) if (x != 0) pipes.end(new BlockPos(x, 0, row(what)), Direction.WEST, what, true);
            for (int x : PIPES) if (x >= 0) pipes.end(new BlockPos(x, 0, row(what)), Direction.EAST, what, false);
        });
    }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void turnedAwayFromMekanismPipes(GameTestHelper h) {
        var ids = Map.of("item", "mekanism:basic_logistical_transporter", "fluid", "mekanism:basic_mechanical_pipe", "energy", "mekanism:basic_universal_cable");
        turnedAway(h, List.of("item", "fluid", "energy"), (pipes, what) -> {
            for (int x : PIPES) pipes.t.install(x, 0, row(what), ids.get(what));
            for (int x : PIPES) if (x != 0) pipes.tile(new BlockPos(x, 0, row(what)), TileEntityTransmitter.class).getTransmitter().setConnectionTypeRaw(Direction.WEST, ConnectionType.PULL);
        });
    }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void turnedAwayFromPowahCables(GameTestHelper h) {
        turnedAway(h, List.of("energy"), (pipes, what) -> { for (int x : PIPES) pipes.t.install(x, 0, row(what), "powah:energy_cable_starter"); });
    }

    /** West of the box, in it, and east of it. */
    private static final int[] PIPES = {-1, 0, 3};
    private static int row(String what) { return List.of("item", "fluid", "energy").indexOf(what); }

    /**
     * There was no room for the set inside, so it is back at home, and nobody was told that it had left. One pipe outside leads to one of the set, and through that to a store
     * in there. Another one outside draws from the store next to it, into which nothing goes that could wake it up. Both have to go on, with more than all of the pipes could hold by themselves.
     */
    private static void turnedAway(GameTestHelper h, List<String> kinds, BiConsumer<Lines, String> lay) {
        var t = new Stay(h, new Vec3i(3, 2, 3));
        var pipes = new Lines.Conduits(t); // For the stores, whatever pipes there are.
        t.floor();
        t.set(1, 1, 0, Blocks.BARREL.defaultBlockState());
        var enough = Map.of("item", 10L, "fluid", 5000L, "energy", 10_000L);
        var before = new HashMap<String, long[]>();
        for (var what : kinds) {
            for (int x : new int[] {-2, 1, 2, 4}) pipes.store(new BlockPos(x, 0, row(what)), x == 1 ? Direction.UP : Direction.EAST, what);
            lay.accept(pipes, what);
        }
        Runnable fill = () -> { // Conduits bring all of the power through at once.
            for (var what : kinds) for (int x : new int[] {-2, 2}) {
                var from = new BlockPos(x, 0, row(what));
                switch (what) {
                    case "item" -> ItemHandlerHelper.insertItem(pipes.items(from), new ItemStack(Items.COBBLESTONE, 640), false);
                    case "fluid" -> pipes.fluid(from).fill(new FluidStack(Fluids.WATER, 20_000), FluidAction.EXECUTE);
                    default -> pipes.charge(from, 200_000);
                }
            }
        };
        fill.run();
        Function<String, long[]> now = what -> new long[] {pipes.amount(new BlockPos(-2, 0, row(what)), what), pipes.amount(new BlockPos(4, 0, row(what)), what)};
        h.startSequence().thenWaitUntil(() -> {
            for (var what : kinds) h.assertTrue(now.apply(what)[1] > 0, "No " + what + " has come through yet");
        }).thenExecute(() -> {
            BlockPos plot = MoveJournalTests.onlyPlot(t.r, t.size);
            AssetTests.whenGone(t.home.getBlockEntity(t.at(1, 1, 0)), () -> t.rooms.setBlockAndUpdate(plot, Blocks.OBSIDIAN.defaultBlockState()));
            t.refused("in_the_way", () -> AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
            h.assertTrue(t.rooms.getBlockState(plot).is(Blocks.OBSIDIAN) && t.r.shop.machines.isEmpty(), "Nothing was in the way");
            t.rooms.removeBlock(plot, false);
            fill.run();
            for (var what : kinds) before.put(what, now.apply(what));
        }).thenWaitUntil(() -> {
            var still = new ArrayList<String>();
            for (var what : kinds) {
                long[] was = before.get(what), is = now.apply(what);
                if (was[0] - is[0] < enough.get(what)) still.add(what + " into the set (" + (was[0] - is[0]) + ")");
                if (is[1] - was[1] < enough.get(what)) still.add(what + " out of the set (" + (is[1] - was[1]) + ")");
            }
            h.assertTrue(still.isEmpty(), "Hardly anything goes on: " + still);
        }).thenSucceed();
    }

    /** The same with drawers whose controller is outside. It has them again, for what it hands out and for what it takes. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void turnedAwayFromTheirController(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(2, 2, 1));
        t.floor();
        TiesTests.drawer(t, -1, 0, 0, "storage_controller");
        int[][] drawers = {{0, 0, 0}, {1, 0, 0}};
        for (int[] at : drawers) {
            TiesTests.drawer(t, at[0], 0, 0, "oak_1");
            TiesTests.insert(t, at, Items.COBBLESTONE, 40);
        }
        TiesTests.link(t, new int[][] {{-1, 0, 0}}, drawers);
        t.set(1, 1, 0, Blocks.BARREL.defaultBlockState());
        IntSupplier inside = () -> t.count(0, 0, 0, Items.COBBLESTONE) + t.count(1, 0, 0, Items.COBBLESTONE), seen = () -> t.count(-1, 0, 0, Items.COBBLESTONE);
        h.startSequence().thenIdle(20).thenExecute(() -> {
            h.assertTrue(inside.getAsInt() == 80 && seen.getAsInt() == 80, "Not linked: " + seen.getAsInt() + " of " + inside.getAsInt());
            BlockPos plot = MoveJournalTests.onlyPlot(t.r, t.size);
            AssetTests.whenGone(t.home.getBlockEntity(t.at(1, 1, 0)), () -> t.rooms.setBlockAndUpdate(plot, Blocks.OBSIDIAN.defaultBlockState()));
            t.refused("in_the_way", () -> AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
            t.rooms.removeBlock(plot, false);
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(inside.getAsInt() == 80 && seen.getAsInt() == 80, "The controller sees " + seen.getAsInt() + " of " + inside.getAsInt());
            var controller = t.cap(ForgeCapabilities.ITEM_HANDLER, -1, 0, 0, Direction.UP);
            h.assertTrue(ItemHandlerHelper.insertItem(controller, new ItemStack(Items.COBBLESTONE, 5), false).isEmpty() && inside.getAsInt() == 85, "It does not pass anything on: " + inside.getAsInt());
        }).thenSucceed();
    }

    /** Safekeeping survives a restart, waits for free bays, and never guesses what a missing mod's block was. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void onHold(GameTestHelper h) {
        var t = new Stay(h, new Vec3i(3, 3, 3));
        t.cottage();
        t.goesIn(1);
        var r = t.r;
        var m = t.stored;
        m.surges = 3;
        m.soulTime = 77;
        m.fed.put(7, new HashMap<>(Map.of(2, AEItemKey.of(Items.COAL))));
        var known = RoomStore.writeMachine(m);
        var set = Blueprint.capture(t.rooms, m.pos, t.size);
        h.assertTrue(set.lift(t.rooms, m.pos) == null, "Lift refused");
        r.shop.machines.clear();
        MachinePorts.remove(t.rooms, m.box());
        MachineSites.release(t.rooms, r.room, m);
        var saved = set.save();
        saved.getList("Palette", Tag.TAG_COMPOUND).getCompound(0).putString("Name", "removed_mod:machine");
        MachineRecovery.hold(t.rooms, r.room.id, r.shop.id, m, saved);
        h.assertTrue(!MachineRecovery.retry(t.rooms, r.core, r.room) && MachineMover.hasRecovery(t.home, r.room, r.shop)
                && r.shop.machines.isEmpty(), "Put down a set with an unknown block");
        t.stored = null;
        t.home.setBlockAndUpdate(t.origin, RealSite.STONE);
        t.expect("on_hold", AreaMover.store(r.core, r.shop, t.selection(), r.owner));
        t.home.removeBlock(t.origin, false);
        saved.getList("Palette", Tag.TAG_COMPOUND).getCompound(0).putString("Name", BuiltInRegistries.BLOCK
                .getKey(set.states[0].getBlock()).toString()); // The mod is back.
        var other = new Machine(BlockPos.ZERO, Direction.NORTH, ItemStack.EMPTY);
        while (r.room.used() < r.room.capacity()) r.shop.machines.add(other);
        h.assertTrue(!MachineRecovery.retry(t.rooms, r.core, r.room), "Settled without a free bay");
        r.shop.machines.clear();
        h.assertTrue(MachineRecovery.retry(t.rooms, r.core, r.room) && !MachineMover.hasRecovery(t.home, r.room, r.shop), "Did not settle");
        t.stored = r.shop.machines.get(0);
        var now = RoomStore.writeMachine(t.stored);
        now.put("Pos", known.get("Pos"));
        h.assertTrue(now.equals(known), "Forgot what belongs to it: " + now + " instead of " + known);
        t.same(set, Blueprint.capture(t.rooms, t.stored.pos, t.size), "After waiting");
        t.comesBack();
        h.succeed();
    }
}
