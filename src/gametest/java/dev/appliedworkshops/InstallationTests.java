package dev.appliedworkshops;

import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Built outside, taken in through the core, and left to run without a provider: fed, powered and emptied by us alone. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class InstallationTests {
    /** Ingots go in on top. The dust falls on the ground in front of it, which is in the box as well, so any other side has to do for what comes out. */
    private static void crusherGoesIn(AutoRig rig, LooseItemsTests.Inside t) {
        t.goesIn(rig.r.core, rig.w);
        in(rig.h, rig.w, t.at(2, 2, 1));
        out(rig.h, rig.w, Direction.DOWN, t.at(2, 0, 2));
    }

    /**
     * Has no output slots at all: the dust is thrown on the ground in front, which was framed along with it. Even so, enough
     * is enough. The cable it used to run on is still plugged in, and covers the only side that takes power.
     */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void crusher(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.CRUSHER, rig.r.owner);
        t.crusher(0, false);
        t.install(4, 2, 1, "mekanism:basic_universal_cable");
        var iron = AEItemKey.of(Items.IRON_INGOT);
        rig.feed(0, 0, iron, 0);
        h.onEachTick(rig::power);
        long[] stopped = {0};
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(iron, 200);
            crusherGoesIn(rig, t);
        }).thenWaitUntil(() -> h.assertTrue(dust(rig).isPresent(), "Waiting for the first dust")).thenExecute(() -> {
            var shown = new CompoundTag();
            MachineContents.describe(shown, Machine.level(h.getLevel()), t.stored);
            h.assertTrue(shown.getInt("power") > 0, "It runs, but its power is not shown: " + shown);
            rig.limit(0, dust(rig).orElseThrow(), 4);
        })
                .thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Still running with " + rig.count(dust(rig).orElseThrow()))).thenIdle(800).thenExecute(() -> {
                    stopped[0] = rig.count(dust(rig).orElseThrow()); // Its battery lasts for a few more.
                }).thenIdle(200).thenExecute(() -> {
                    var dust = dust(rig).orElseThrow();
                    h.assertTrue(rig.count(dust) == stopped[0] && stopped[0] >= 4 && stopped[0] < 100, "Did not stop at " + stopped[0] + ", now " + rig.count(dust));
                    rig.take(dust, stopped[0] - 1);
                }).thenWaitUntil(() -> h.assertTrue(rig.count(dust(rig).orElseThrow()) >= 4, "Waiting for more dust")).thenSucceed();
    }

    /** Nobody can see what is in its queue. When there is no more iron it goes on with the gold. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void crusherForTwo(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.CRUSHER, rig.r.owner);
        t.crusher(0, false);
        t.install(4, 2, 1, "mekanism:basic_universal_cable");
        AEItemKey iron = AEItemKey.of(Items.IRON_INGOT), gold = AEItemKey.of(Items.GOLD_INGOT);
        AEItemKey ironDust = AEItemKey.of(AutoRig.item("immersiveengineering:dust_iron")), goldDust = AEItemKey.of(AutoRig.item("immersiveengineering:dust_gold"));
        rig.feed(0, 0, iron, 0);
        rig.feed(1, 0, gold, 0);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(iron, 20);
            rig.stock(gold, 20);
            crusherGoesIn(rig, t);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(ironDust) == 20 && rig.count(goldDust) == 20, "Only " + rig.count(ironDust) + " iron and " + rig.count(goldDust) + " gold dust")).thenSucceed();
    }

    /** The orb takes six things at once, but only makes something of the right number. One at a time is what the player asked for, and all the power comes from us. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void energizingOrb(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.ORB, rig.r.owner);
        t.orb();
        AEItemKey raw = AEItemKey.of(AutoRig.item("powah:uraninite_raw")), pure = AEItemKey.of(AutoRig.item("powah:uraninite"));
        rig.feed(0, 0, raw, 1);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(raw, 10);
            t.goesIn(rig.r.core, rig.w, t.at(2, 0, 0));
            PartTests.nameAll(h, rig.w, t.stored);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(pure) == 20 && rig.count(raw) == 0, "Of 20 there are " + rig.count(pure) + ", with " + rig.count(raw) + " raw ones left")).thenSucceed();
    }

    /** Two hatches for what goes in, and nobody has to say which of them is for what. It goes by its controller, which takes nothing itself. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void blastFurnace(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 4, 3), rig.r.owner);
        t.blastFurnace(); // Four dusts are in there already.
        var steam = AEFluidKey.of(BuiltInRegistries.FLUID.get(ResourceLocation.parse("modern_industrialization:steam")));
        var dust = AEItemKey.of(AutoRig.item("modern_industrialization:uncooked_steel_dust"));
        var steel = AEItemKey.of(AutoRig.item("modern_industrialization:steel_ingot"));
        rig.feed(0, 0, steam, 0);
        rig.feed(1, 0, dust, 0);
        h.startSequence().thenWaitUntil(() -> rig.online(steam)).thenExecute(() -> {
            rig.stock(steam, 100_000);
            rig.stock(dust, 4);
            t.goesIn(rig.r.core, rig.w, t.at(1, 1, 0));
            in(h, rig.w, t.at(0, 0, 0), t.at(1, 0, 0));
            out(h, rig.w, t.at(2, 0, 0));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(steel) == 8, "Only " + rig.count(steel) + " of 8 ingots")).thenSucceed();
    }

    /**
     * A hopper used to bring the stone, and a barrel takes the gravel. Now the crusher gets the stone right where the hopper sits. What only stores things is told
     * by name, so that must not go for hatches and the like, which are where a machine is fed.
     */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void fedWhereTheHopperSits(GameTestHelper h) {
        for (String id : List.of("minecraft:barrel", "functionalstorage:oak_1", "modern_industrialization:large_tank_hatch", "enderio:vacuum_chest")) {
            h.assertTrue(AreaRules.stores(AutoRig.block(id).defaultBlockState()), id + " only stores things");
        }
        for (String id : List.of("modern_industrialization:bronze_item_input_hatch", "productivemetalworks:black_foundry_controller", "actuallyadditions:fermenting_barrel")) {
            h.assertTrue(!AreaRules.stores(AutoRig.block(id).defaultBlockState()), id + " is where a machine is fed");
        }
        h.assertTrue(AreaRules.carries(AutoRig.block("immersiveengineering:chute_iron").defaultBlockState()), "A chute drops what it gets");
        // Not among the mods in here, and not everybody counts in ones.
        for (String id : List.of("storagedrawers:oak_full_drawers_2", "storagedrawers:controller", "somewhere:oak_barrels", "somewhere:boxes")) {
            h.assertTrue(AreaRules.STORES.matcher(id).find(), id + " only stores things");
        }
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), rig.r.owner);
        t.set(0, 0, 0, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        InsideFirstTests.machine(t, 1, 0, "mekanism:crusher", 8, Direction.WEST, true, Direction.EAST);
        t.set(2, 0, 0, Blocks.BARREL.defaultBlockState());
        var stone = AEItemKey.of(Items.COBBLESTONE);
        rig.feed(0, 0, stone, 0);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(stone, 100);
            t.goesIn(rig.r.core, rig.w);
            in(h, rig.w, Direction.WEST, t.at(1, 0, 0));
            out(h, rig.w, t.at(2, 0, 0));
            h.onEachTick(() -> h.assertTrue(t.count(0, 0, 0, Items.COBBLESTONE) == 0 && t.count(2, 0, 0, Items.COBBLESTONE) == 0, "Filled a container"));
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.GRAVEL)) >= 10, "Waiting for the gravel")).thenSucceed();
    }

    /** A drawer is no machine. But whoever has clicked that first wants to know that its upgrades came along. */
    @GameTest(template = "empty")
    public static void firstDrawerNamesItsUpgrades(GameTestHelper h) {
        var rig = new AutoRig(h);
        var level = rig.r.storage;
        var size = new Vec3i(2, 1, 1);
        var at = rig.ground(size);
        rig.put(at, 0, 0, 0, AutoRig.block("functionalstorage:oak_1").defaultBlockState());
        rig.put(at, 1, 0, 0, Blocks.FURNACE.defaultBlockState());
        var upgrade = new ItemStack(AutoRig.item("functionalstorage:copper_upgrade"));
        var saved = (CompoundTag) upgrade.save(level.registryAccess());
        saved.putInt("Slot", 0);
        var list = new ListTag();
        list.add(saved);
        var drawer = level.getBlockEntity(at);
        var data = drawer.saveWithFullMetadata(level.registryAccess());
        data.getCompound("storageUpgrades").put("Items", list);
        drawer.loadWithComponents(data, level.registryAccess());
        rig.install(at, size, BlockPos.ZERO);
        var told = new CompoundTag();
        MachineContents.describe(told, level, rig.w.machines.getFirst());
        h.assertTrue(AutoTests.listed(told, "upgrades", level, AEItemKey.of(upgrade)) == 1, "Its upgrades: " + told.get("upgrades"));
        h.succeed();
    }

    /** The chambers bring their dust to the chest at the end of the line, and only that is named. The tank and the pipes keep what is in them. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void line(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.LINE, rig.r.owner);
        t.line();
        var water = AEFluidKey.of(Fluids.WATER);
        t.cap(Capabilities.FluidHandler.BLOCK, 7, 0, 0, Direction.UP).fill(new FluidStack(Fluids.WATER, 5000), FluidAction.EXECUTE);
        rig.r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        Runnable all = () -> h.assertTrue(dust(rig).map(rig::count).orElse(0L) == 48, "Waiting for 48 dusts");
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenIdle(20).thenExecute(() -> {
            h.assertTrue(pipes(t) > 0, "Nothing in the pipes yet");
            t.goesIn(rig.r.core, rig.w);
            out(h, rig.w, t.at(7, 0, 1));
        }).thenWaitUntil(all).thenIdle(40).thenExecute(() -> {
            all.run();
            long tank = t.cap(Capabilities.FluidHandler.BLOCK, 7, 0, 0, Direction.UP).getFluidInTank(0).getAmount();
            h.assertTrue(rig.count(water) == 0 && pipes(t) > 0 && pipes(t) + tank == 5000, "Water lost or doubled: " + tank + " in the tank, "
                    + pipes(t) + " in the pipes, " + rig.count(water) + " in the network");
        }).thenSucceed();
    }

    private static long pipes(RealSite t) {
        long inside = 0;
        var seen = new HashSet<>();
        for (int x = 0; x < 7; x++) {
            var pipe = (MechanicalPipe) ((TileEntityTransmitter) t.level().getBlockEntity(t.at(x, 0, 0))).getTransmitter();
            var network = pipe.getTransmitterNetwork();
            if (network == null) inside += pipe.getShare().getAmount();
            else if (seen.add(network)) inside += network.fluidTank.getFluidAmount();
        }
        return inside;
    }

    /** Several mods make it, and each machine has its favourite. */
    private static Optional<AEItemKey> dust(AutoRig rig) {
        for (var stack : rig.me().getAvailableStacks()) {
            if (stack.getKey() instanceof AEItemKey item && item.toStack().is(RealSite.IRON_DUST)) return Optional.of(item);
        }
        return Optional.empty();
    }
}
