package dev.appliedworkshops;

import appeng.api.parts.PartHelper;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEParts;
import aztech.modern_industrialization.machines.blockentities.ElectricCraftingMachineBlockEntity;
import aztech.modern_industrialization.machines.multiblocks.MultiblockMachineBlockEntity;
import aztech.modern_industrialization.util.Simulation;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import com.buuz135.industrialforegoingsouls.block.tile.NetworkBlockEntity;
import com.buuz135.industrialforegoingsouls.block.tile.SoulLaserBaseBlockEntity;
import com.buuz135.industrialforegoingsouls.block.tile.SoulSurgeBlockEntity;
import com.buuz135.industrialforegoingsouls.block_network.SoulNetwork;
import com.buuz135.industrialforegoingsouls.capabilities.ISoulHandler.Action;
import com.buuz135.industrialforegoingsouls.capabilities.SoulCapabilities;
import com.buuz135.soulplied_energistics.applied.SoulKey;
import com.hrznstudio.titanium.block.RotatableBlock;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.IntConsumer;
import mekanism.common.lib.multiblock.IMultiblock;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Installed surges do the same work for the same souls as surges placed around a machine, and none is ever lost. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SurgeTests {
    private static ResourceLocation id(String id) { return ResourceLocation.parse(id); }
    private static Block block(String id) { return BuiltInRegistries.BLOCK.getOptional(id(id)).orElseThrow(); }
    private static Item item(String id) { return BuiltInRegistries.ITEM.getOptional(id(id)).orElseThrow(); }

    private static void put(ServerLevel level, BlockPos pos, String block) {
        level.setBlockAndUpdate(pos, block(block).defaultBlockState());
        level.getBlockEntity(pos).applyComponentsFromItemStack(new ItemStack(block(block)));
    }
    private static Machine store(AssetTests.Rig r, String block) {
        put(r.level, r.top, block);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        return r.shop.machines.getLast();
    }
    /** Blocks run once the entities of their chunk have been read, too, which happens on another thread. */
    private static boolean ticks(AssetTests.Rig r, Machine m) {
        long chunk = ChunkPos.asLong(m.pos);
        return r.storage.shouldTickBlocksAt(chunk) && r.storage.areEntitiesLoaded(chunk);
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void furnaceWorksAsWithSixSurgesAroundIt(GameTestHelper h) {
        compare(h, "minecraft:furnace", "minecraft:raw_iron", "minecraft:iron_ingot");
    }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void mekanismWorksAsWithSixSurgesAroundIt(GameTestHelper h) {
        compare(h, "mekanism:enrichment_chamber", "minecraft:sand", "minecraft:gravel");
    }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void industrializationWorksAsWithSixSurgesAroundIt(GameTestHelper h) {
        compare(h, "modern_industrialization:electric_compressor", "minecraft:iron_ingot", "modern_industrialization:iron_plate");
    }

    /** The same machine twice, for as long as one soul lasts: in the world with six real surges, and stored with six installed. */
    private static void compare(GameTestHelper h, String block, String input, String output) {
        var r = new AssetTests.Rig(h);
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, block);
        var placed = new ArrayList<SoulSurgeBlockEntity>();
        for (var side : Direction.values()) {
            r.level.setBlockAndUpdate(outside.relative(side), block("industrialforegoingsouls:soul_surge").defaultBlockState()
                    .setValue(RotatableBlock.FACING_ALL, side));
            placed.add((SoulSurgeBlockEntity) r.level.getBlockEntity(outside.relative(side)));
        }
        put(r.level, r.top, block);
        var m = r.upload();
        m.surges = 6;
        var regs = r.level.registryAccess();
        int period = SoulPort.soulTime(), first = period / 3;
        int[] made = new int[2];
        Runnable serve = () -> {
            made[0] += serve(r.level, outside, item(input), item(output));
            made[1] += serve(r.storage, m.pos, item(input), item(output));
        };
        IntConsumer check = ticks -> {
            int ours = 50 - r.room.souls, theirs = 0, prepaid = 0;
            for (var surge : placed) {
                theirs += 4 - surge.getNetwork().getSoulAmount();
                prepaid += surge.saveWithoutMetadata(regs).getInt("tickingTime");
            }
            // Six placed surges each take a soul at once, ours take one after the other. What was used up of them is the same.
            h.assertTrue(theirs * period - prepaid == 6 * ticks && ours * period - m.soulTime == 6 * ticks, "After " + ticks
                    + " ticks they burnt " + theirs + " souls with " + prepaid + " left, we " + ours + " with " + m.soulTime + " left");
            if (ticks == period) h.assertTrue(theirs == 6 && ours == 6, "Burnt " + theirs + " and " + ours + " souls");
            // Once in some five hundred runs, one of two compressors had just finished an item the other was still working on.
            h.assertTrue(Math.abs(made[0] - made[1]) <= 1 && made[0] > ticks / 10, "Finished " + made[0] + " in the world, " + made[1] + " stored");
            if (made[0] != made[1]) return;
            var there = r.level.getBlockEntity(outside).saveWithoutMetadata(regs);
            var here = r.storage.getBlockEntity(m.pos).saveWithoutMetadata(regs);
            h.assertTrue(there.equals(here), "Different progress: " + there + " and " + here);
        };
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            h.onEachTick(serve);
            serve.run();
            r.room.souls = 50;
            for (var surge : placed) h.assertTrue(surge.getNetwork().addSouls(r.level, 4) == 4, "Surge takes no souls");
        }).thenIdle(first).thenExecute(() -> check.accept(first))
                .thenIdle(period - first).thenExecute(() -> check.accept(period)).thenSucceed();
    }

    /** Takes out what is finished, then fills it up with ingredients and power. */
    static int serve(ServerLevel level, BlockPos pos, Item input, Item output) {
        var tile = level.getBlockEntity(pos);
        if (tile instanceof ElectricCraftingMachineBlockEntity machine) machine.getEnergyComponent().insertEu(1_000_000, Simulation.ACT);
        if (tile instanceof TileEntityMekanism machine) machine.getEnergyContainers(null).forEach(c -> c.setEnergy(c.getMaxEnergy()));
        int made = 0;
        for (var side : Direction.values()) {
            var items = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, side);
            if (items == null) continue;
            for (int i = 0; i < items.getSlots(); i++) {
                if (items.getStackInSlot(i).is(output)) made += items.extractItem(i, 64, false).getCount();
            }
            ItemHandlerHelper.insertItem(items, new ItemStack(input, 64), false);
            if (tile instanceof FurnaceBlockEntity) ItemHandlerHelper.insertItem(items, new ItemStack(Items.COAL, 64), false);
        }
        return made;
    }

    /**
     * This one goes by the block state it is handed. With one from before the last comb was finished, every further
     * extra tick would finish another. Also shows that the core delivers enough power for a machine this fast.
     */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void centrifugeFinishesNothingForFree(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        put(r.level, r.top, "productivebees:powered_centrifuge");
        var regs = r.level.registryAccess();
        var saved = r.level.getBlockEntity(r.top).saveWithoutMetadata(regs);
        var upgrade = (CompoundTag) new ItemStack(item("productivelib:upgrade_time")).save(regs);
        upgrade.putInt("Slot", 0);
        saved.getCompound("upgrades").getList("Items", Tag.TAG_COMPOUND).add(upgrade);
        r.level.getBlockEntity(r.top).loadWithComponents(saved, regs);
        int comb = 85, ticks = 130 * (1 + 6 * SoulPort.extraTicks()); // 100 without the upgrade.
        var m = r.upload();
        m.surges = 6;
        h.onEachTick(() -> r.core.receiveEnergy(100_000, false));
        h.startSequence().thenIdle(20).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            serve(r.storage, m.pos, Items.HONEYCOMB, item("productivebees:wax"));
            r.room.souls = 50;
        }).thenIdle(130).thenExecute(() -> {
            int wax = serve(r.storage, m.pos, Items.HONEYCOMB, item("productivebees:wax"));
            // One more tick between two combs, to start the next one.
            h.assertTrue(wax <= ticks / comb && wax >= ticks / (comb + 1) - 1, "Finished " + wax + " combs of " + comb + " ticks in " + ticks);
        }).thenSucceed();
    }

    /** What was only just put down has not been loaded by its own level yet, let alone ticked. Nobody else may do that first. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void arrivingMachinesStartByThemselves(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var first = store(r, "minecraft:furnace");
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, first), "Room not ticking")).thenExecute(() -> {
            var m = store(r, "minecraft:furnace");
            light(r, m);
            m.surges = 6;
            r.room.souls = 1;
            SoulBoost.tick(r.core, r.room, WorkshopPower.tick(r.core, r.room));
            h.assertTrue(ticks(r, m) && r.room.souls == 1 && furnace(r, m).getItem(1).getCount() == 64, "Sped up at once");
        }).thenIdle(60).thenExecute(() -> h.assertTrue(r.room.souls == 0 && worked(r, r.shop.machines.getLast()) > 1000, "Never sped up"))
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void soulsRunOutAndComeBack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        light(r, m);
        m.surges = 6;
        int[] before = new int[1];
        int soul = SoulPort.soulTime() * SoulPort.extraTicks();
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking"))
                .thenExecute(() -> before[0] = worked(r, m)).thenIdle(20).thenExecute(() -> {
            h.assertTrue(worked(r, m) - before[0] == 20 && m.soulTime == 0, "Sped up without souls");
            h.assertTrue(described(r, m).getBoolean("hungry") && described(r, m).getBoolean("boostable"), "Nobody says that souls are missing");
            r.room.souls = 1;
            before[0] = worked(r, m);
        }).thenIdle(60).thenExecute(() -> {
            h.assertTrue(r.room.souls == 0 && m.soulTime == 0 && worked(r, m) - before[0] == 60 + soul,
                    "One soul was worth " + (worked(r, m) - before[0] - 60) + " ticks, not " + soul);
            // Surges burn on, no matter whether the machine has anything to do.
            furnace(r, m).setItem(0, ItemStack.EMPTY);
            r.room.souls = 2;
        }).thenIdle(70).thenExecute(() -> {
            h.assertTrue((2 - r.room.souls) * SoulPort.soulTime() - m.soulTime == 6 * 70, "An idle machine burnt something else");
            h.assertTrue(!described(r, m).getBoolean("hungry"), "Still complains after souls came back");
        }).thenSucceed();
    }

    private static void light(AssetTests.Rig r, Machine m) {
        furnace(r, m).setItem(0, new ItemStack(Items.RAW_IRON, 64));
        furnace(r, m).setItem(1, new ItemStack(Items.COAL, 64));
    }
    /** How many times a furnace that started with 64 coal has ticked since it was lit. */
    private static int worked(AssetTests.Rig r, Machine m) {
        return (64 - furnace(r, m).getItem(1).getCount()) * 1600
                - furnace(r, m).saveWithoutMetadata(r.storage.registryAccess()).getInt("BurnTime");
    }
    private static FurnaceBlockEntity furnace(AssetTests.Rig r, Machine m) { return (FurnaceBlockEntity) r.storage.getBlockEntity(m.pos); }
    private static CompoundTag described(AssetTests.Rig r, Machine m) {
        var entry = new CompoundTag();
        SoulBoost.describe(entry, r.storage, m);
        return entry;
    }

    @GameTest(template = "empty")
    public static void soulPipeFillsTheCoreAndCannotDrainIt(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 3;
        var pos = r.core.getBlockPos();
        for (int i = 1; i <= 2; i++) {
            r.level.setBlockAndUpdate(pos.west(i), block("industrialforegoingsouls:soul_network_pipe").defaultBlockState());
        }
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            h.assertTrue(network(r, pos.west()) == network(r, pos.west(2)) && network(r, pos.west()).addSouls(r.level, 8) == 8, "Pipes not connected");
        }).thenIdle(10).thenExecute(() -> {
            h.assertTrue(r.room.souls == 3 && m.soulTime > 0 && network(r, pos.west()).getSoulAmount() == 4,
                    "Expected 3 souls waiting, 1 burning and 4 in the pipes, not " + r.room.souls + "/" + network(r, pos.west()).getSoulAmount());
            m.surges = 0;
            network(r, pos.west()).drainSouls(r.level, 8);
        }).thenIdle(10).thenExecute(() -> {
            h.assertTrue(r.room.souls == 3 && network(r, pos.west()).getSoulAmount() == 0, "Pipes took souls out of the core");
            for (var side : Direction.values()) {
                var port = r.level.getCapability(SoulCapabilities.BLOCK, pos, side);
                h.assertTrue(port != null && port.drain(4, Action.EXECUTE) == 0 && port.fill(4, Action.EXECUTE) == 0
                        && port.getSoulInTank(0) == 3, "Wrong port on side " + side);
            }
        }).thenSucceed();
    }
    private static SoulNetwork network(AssetTests.Rig r, BlockPos pos) {
        return ((NetworkBlockEntity<?>) r.level.getBlockEntity(pos)).getNetwork();
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void soulsInMeComeAfterThoseInTheCore(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        var cell = r.core.getBlockPos().east();
        r.level.setBlockAndUpdate(cell, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        var laser = cell.east().below();
        r.level.setBlockAndUpdate(laser, block("industrialforegoingsouls:soul_laser_base").defaultBlockState());
        var base = (SoulLaserBaseBlockEntity) r.level.getBlockEntity(laser);
        var tag = base.saveWithoutMetadata(r.level.registryAccess());
        tag.putInt("soulAmount", 10);
        base.loadWithComponents(tag, r.level.registryAccess());
        PartHelper.setPart(r.level, cell.east(), null, r.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        PartHelper.setPart(r.level, cell.east(), Direction.DOWN, r.owner, AEParts.STORAGE_BUS.get());
        h.startSequence().thenWaitUntil(() -> {
            var grid = r.core.network().grid();
            h.assertTrue(ticks(r, m) && grid != null && grid.getEnergyService().isNetworkPowered()
                    && grid.getStorageService().getInventory().getAvailableStacks().get(SoulKey.INSTANCE) == 10, "ME does not see the souls yet");
        }).thenExecute(() -> {
            r.room.souls = 1;
            m.surges = 1;
        }).thenIdle(10).thenExecute(() -> h.assertTrue(r.room.souls == 0 && base.getSoulAmount() == 10 && m.soulTime > 0,
                "The soul in the core did not go first")).thenIdle(SoulPort.soulTime()).thenExecute(() -> {
            h.assertTrue(base.getSoulAmount() == 9 && m.soulTime > SoulPort.soulTime() - 20, "No soul came from ME: " + base.getSoulAmount());
            h.assertTrue(described(r, m).getBoolean("soulStock") && !described(r, m).getBoolean("hungry"), "Complains with souls in ME");
        }).thenSucceed();
    }

    /** Every surge the test owner has, wherever it is. No click may ever change this. */
    private static int all(AssetTests.Rig r) {
        var held = r.owner.containerMenu.getCarried();
        return r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) + (SoulBoost.isSurge(held) ? held.getCount() : 0)
                + r.shop.machines.stream().mapToInt(m -> m.surges).sum();
    }
    private static Component click(AssetTests.Rig r, Machine m, int button) {
        int before = all(r);
        var error = CoreActions.execute(r.owner, r.core, "surge", r.shop.id, 0, button, m.id.toString());
        r.h.assertTrue(all(r) == before, "Button " + button + " made " + before + " surges into " + all(r));
        return error;
    }

    @GameTest(template = "empty")
    public static void clicksWorkLikeOnASlotForSix(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var furnace = store(r, "minecraft:furnace");
        var inscriber = store(r, "ae2:inscriber");
        var menu = r.menu();
        menu.setCarried(SoulBoost.items(10));
        r.ok(click(r, furnace, 1));
        h.assertTrue(furnace.surges == 1 && menu.getCarried().getCount() == 9, "Right click puts in one");
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 6 && menu.getCarried().getCount() == 4, "Left click fills up to six");
        h.assertTrue(AppliedWorkshops.message("surges_full").equals(click(r, furnace, 0)) && furnace.surges == 6, "Seventh surge accepted");
        h.assertTrue(AppliedWorkshops.message("surge_never").equals(click(r, inscriber, 0)) && inscriber.surges == 0,
                "AE2 machines do not tick, so there is nothing to speed up");
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, furnace, 1));
        h.assertTrue(furnace.surges == 5 && menu.getCarried().getCount() == 1, "Right click takes one");
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 0 && menu.getCarried().getCount() == 5, "Left click takes them all");
        ItemStack named = SoulBoost.items(2);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keep"));
        menu.setCarried(named.copy());
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 0 && ItemStack.matches(named, menu.getCarried()), "A renamed surge would come back as a plain one");
        // Whatever got in there must come out again, even if the machine cannot be sped up any more.
        menu.setCarried(ItemStack.EMPTY);
        inscriber.surges = 4;
        r.ok(click(r, inscriber, 2));
        h.assertTrue(inscriber.surges == 0 && r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) == 4, "Shift click moves them to the inventory");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shiftClickSharesThemEvenly(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var first = store(r, "ae2:inscriber");
        var inv = r.owner.getInventory();
        var menu = r.menu();
        menu.broadcastChanges();
        inv.setItem(9, SoulBoost.items(7));
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(inv.getItem(9).getCount() == 7 && first.surges == 0, "Nothing here takes them, so they stay where they are");
        var rich = store(r, "minecraft:furnace");
        var poor = store(r, "minecraft:blast_furnace");
        rich.surges = 3;
        int before = all(r);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 5 && poor.surges == 5 && first.surges == 0 && inv.getItem(9).isEmpty() && all(r) == before,
                "Seven more on 3 and 0 gave " + rich.surges + " and " + poor.surges);
        inv.setItem(9, SoulBoost.items(64));
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 6 && poor.surges == 6 && inv.getItem(9).getCount() == 62, "More than six fit, or some got lost");
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 6 && poor.surges == 6 && inv.getItem(9).getCount() == 62, "A full workshop took more");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void takingAMachineBackReturnsItsSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        var items = r.owner.getInventory().items;
        for (int i = 0; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
        items.set(3, SoulBoost.items(60)); // Room for four.
        h.assertTrue(AppliedWorkshops.message("inventory_full").equals(MachineMover.withdraw(r.core, r.shop, m, r.owner)), "No warning");
        h.assertTrue(m.surges == 5 && r.shop.machines.contains(m) && r.level.isEmptyBlock(r.top)
                && r.storage.getBlockEntity(m.pos) instanceof FurnaceBlockEntity && items.get(3).getCount() == 60, "It moved all the same");
        items.set(7, SoulBoost.items(63));
        r.withdraw(m);
        h.assertTrue(r.level.getBlockEntity(r.top) instanceof FurnaceBlockEntity && items.get(3).getCount() + items.get(7).getCount() == 128,
                "Surges did not come back with their machine");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void pickingAMachineUpBringsItsSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        var items = r.owner.getInventory().items;
        for (int i = 1; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
        h.assertTrue(AppliedWorkshops.message("inventory_full").equals(MachineMover.pickUp(r.core, r.shop, m, r.owner)), "Room for the furnace, but not for its surges");
        h.assertTrue(m.surges == 5 && r.shop.machines.contains(m) && r.storage.getBlockEntity(m.pos) instanceof FurnaceBlockEntity && items.getFirst().isEmpty(), "It moved all the same");
        items.set(3, SoulBoost.items(59));
        r.ok(MachineMover.pickUp(r.core, r.shop, m, r.owner));
        h.assertTrue(items.getFirst().is(Items.FURNACE) && items.get(3).getCount() == 64 && r.shop.machines.isEmpty(), "Surges did not come along with their machine");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void anotherMachineLikeThisComesWithoutSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 4;
        r.owner.getInventory().add(new ItemStack(Items.FURNACE));
        r.owner.getInventory().add(SoulBoost.items(3));
        r.ok(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 1, m.id.toString()));
        h.assertTrue(r.shop.machines.size() == 2 && r.shop.machines.getLast().surges == 0 && m.surges == 4 && all(r) == 7,
                "Copied or charged surges: " + r.shop.machines.getLast().surges);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surgesAndSoulsStayWithTheirRoom(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        r.room.souls = 7;
        // Both ends of the way back get taken, so the machine is sealed and then finds another bay by itself.
        ICapabilityInvalidationListener listener = () -> {
            r.storage.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
            r.level.setBlockAndUpdate(r.top, Blocks.STONE.defaultBlockState());
            return false;
        };
        r.storage.registerCapabilityListener(m.pos, listener);
        r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        Reference.reachabilityFence(listener);
        r.storage.removeBlock(m.pos, false);
        var back = r.shop.machines.getFirst();
        h.assertTrue(back != m && back.surges == 5 && r.owner.getInventory().isEmpty(), "Sealing lost or doubled surges: " + back.surges);
        var lookup = r.level.registryAccess();
        var read = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag(), lookup), lookup).byId(r.room.id);
        h.assertTrue(read.souls == 7 && read.workshops.getFirst().machines.getFirst().surges == 5, "Not saved: " + read.souls);
        r.level.removeBlock(r.core.getBlockPos(), false);
        var core = r.place(r.core.getBlockPos().south(2), r.owner);
        core.room().souls = 2;
        r.ok(core.recover(r.owner, r.room.id));
        h.assertTrue(core.room() == r.room && r.room.souls == 9 && back.surges == 5, "Another core did not find everything again");
        r.ok(MachineMover.withdraw(core, r.shop, back, r.owner));
        h.assertTrue(all(r) == 5, "Expected five surges back, got " + all(r));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whatCannotBeSpedUpBurnsNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "ae2:inscriber");
        m.surges = 6;
        r.room.souls = 5;
        h.assertTrue(!described(r, m).getBoolean("boostable"), "AE2 machines have no ticker");
        var corner = h.absolutePos(new BlockPos(12, 5, 12));
        for (var id : new String[] {"industrialforegoingsouls:soul_surge", "appliedworkshops:core"}) {
            r.level.setBlockAndUpdate(corner, block(id).defaultBlockState());
            var state = r.level.getBlockState(corner);
            h.assertTrue(state.getTicker(r.level, r.level.getBlockEntity(corner).getType()) != null
                    && SoulBoost.target(r.level, new Machine(corner, Direction.NORTH, new ItemStack(state.getBlock()))) == null, id + " must stay as it is");
        }
        // Each list alone has to be enough to keep other mods' accelerators off the core.
        var tags = AppliedWorkshops.CORE.get().builtInRegistryHolder().tags().map(tag -> tag.location().toString()).toList();
        h.assertTrue(tags.contains("industrialforegoingsouls:cant_accelerate") && tags.contains("c:tick_acceleration_disallowed"), "Core only in " + tags);
        h.startSequence().thenIdle(20).thenExecute(() -> h.assertTrue(r.room.souls == 5 && m.soulTime == 0, "Burnt souls for nothing")).thenSucceed();
    }

    /** One part of an installation does all the work. It has to be found from wherever the player clicked first. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void installationsRunTheirOneWorkingBlock(GameTestHelper h) {
        var level = h.getLevel();
        // Immersive Engineering: every part belongs to one master.
        var oven = MultiblockHandler.getByUniqueName(id("immersiveengineering:multiblocks/coke_oven"));
        var ie = h.absolutePos(new BlockPos(1, 2, 1));
        for (var part : oven.getStructure(level)) level.setBlockAndUpdate(ie.offset(part.pos()), part.state());
        h.assertTrue(oven.createStructure(level, ie.offset(oven.getTriggerOffset()), Direction.SOUTH, h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL)),
                "Coke oven did not form");
        // Mekanism: whichever part noticed that the tank is complete.
        var mek = h.absolutePos(new BlockPos(1, 2, 8));
        for (var at : BlockPos.betweenClosed(mek, mek.offset(2, 2, 2))) {
            if (!at.equals(mek.offset(1, 1, 1))) level.setBlockAndUpdate(at, block("mekanism:dynamic_tank").defaultBlockState());
        }
        // Modern Industrialization: the controller, which its walls and hatches know nothing about.
        var controller = h.absolutePos(new BlockPos(10, 3, 5));
        put(level, controller, "modern_industrialization:coke_oven");
        var shape = ((MultiblockMachineBlockEntity) level.getBlockEntity(controller)).createShapeMatcher();
        BlockPos wall = null, hatch = null;
        for (var at : shape.getPositions()) {
            if (hatch == null && shape.getHatchFlags(at) != null) {
                put(level, hatch = at, "modern_industrialization:bronze_item_input_hatch");
            } else level.setBlockAndUpdate(wall = at, shape.getSimpleMember(at).getPreviewState());
        }
        var stray = h.absolutePos(new BlockPos(14, 8, 14));
        put(level, stray, "modern_industrialization:bronze_item_input_hatch");
        var parts = new BlockPos[] {wall, hatch, controller};
        h.startSequence().thenIdle(30).thenExecute(() -> {
            BlockPos master = null;
            for (var at : BlockPos.betweenClosed(ie, ie.offset(2, 2, 2))) {
                var found = target(h, ie, at);
                h.assertTrue(found != null && (master == null || master.equals(found)), "Coke oven part " + at + " led to " + found);
                master = found;
            }
            for (var at : BlockPos.betweenClosed(mek, mek.offset(2, 2, 2))) {
                if (at.equals(mek.offset(1, 1, 1))) continue;
                var found = target(h, mek, at);
                h.assertTrue(found != null && ((IMultiblock<?>) level.getBlockEntity(found)).isMaster(), "Tank part " + at + " led to " + found);
            }
            for (var at : parts) {
                h.assertTrue(controller.equals(target(h, h.absolutePos(BlockPos.ZERO), at)), "Industrial oven part " + at + " led elsewhere");
            }
            h.assertTrue(target(h, h.absolutePos(BlockPos.ZERO), stray) == null, "A hatch of nothing has no work to do");
            h.assertTrue(target(h, h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(7, 10, 7))) == null, "Sped up thin air");
            level.removeBlock(mek, false); // The tank falls apart.
        }).thenIdle(30).thenExecute(() -> h.assertTrue(target(h, mek, mek.offset(2, 2, 2)) == null, "A broken tank still has a master")).thenSucceed();
    }
    private static BlockPos target(GameTestHelper h, BlockPos corner, BlockPos main) {
        var size = new BlockPos(16, 12, 16);
        var set = new Machine(UUID.randomUUID(), corner, Direction.NORTH, ItemStack.EMPTY,
                new Area(size, 1, null, new BlockPos(main.subtract(corner))));
        var tile = SoulBoost.target(h.getLevel(), set);
        return tile == null ? null : tile.getBlockPos();
    }
}
