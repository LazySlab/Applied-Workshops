package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEBlocks;
import java.lang.ref.Reference;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class MachineMoveTests {
    private static void noDrops(GameTestHelper h, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        h.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(pos).inflate(0.25)).isEmpty(), "Move dropped inventory at " + pos);
    }

    @GameTest(template = "empty")
    public static void inscriberKeepsInput(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, AEBlocks.INSCRIBER.block().defaultBlockState());
        var source = (InscriberBlockEntity) r.level.getBlockEntity(r.top);
        ItemStack input = new ItemStack(Items.GOLD_INGOT);
        source.getInternalInventory().setItemDirect(1, input.copy());
        Machine machine = r.upload();
        var inside = (InscriberBlockEntity) r.storage.getBlockEntity(machine.pos);
        h.assertTrue(ItemStack.matches(input, inside.getInternalInventory().getStackInSlot(1)), "Inscriber lost input");
        r.withdraw(machine);
        var back = (InscriberBlockEntity) r.level.getBlockEntity(r.top);
        h.assertTrue(ItemStack.matches(input, back.getInternalInventory().getStackInSlot(1)), "Inscriber returned empty");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void upgradedMachineRoundTrip(GameTestHelper h) {
        AssetMek.roundTrip(new AssetTests.Rig(h));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whatIsKeptPrivateStaysIn(GameTestHelper h) {
        AssetMek.kept(h);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void ironFurnaceKeepsInput(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var furnace = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("ironfurnaces:iron_furnace")).orElseThrow();
        r.level.setBlockAndUpdate(r.top, furnace.defaultBlockState());
        ItemStack input = new ItemStack(Items.RAW_GOLD, 7);
        ((Container) r.level.getBlockEntity(r.top)).setItem(0, input.copy());
        Machine machine = r.upload();
        h.assertTrue(ItemStack.matches(input, ((Container) r.storage.getBlockEntity(machine.pos)).getItem(0)),
                "Iron furnace lost input");
        r.withdraw(machine);
        h.assertTrue(ItemStack.matches(input, ((Container) r.level.getBlockEntity(r.top)).getItem(0)),
                "Iron furnace returned empty");
        h.succeed();
    }

    /** Redstone changes a hopper while it is being put down. That aborted the move and left an empty hopper behind, for free. */
    @GameTest(template = "empty")
    public static void poweredHopperMovesWithoutLeavingAnother(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        r.level.setBlockAndUpdate(r.top, Blocks.HOPPER.defaultBlockState());
        h.assertTrue(!r.level.getBlockState(r.top).getValue(BlockStateProperties.ENABLED), "Hopper has no signal to start with");
        ItemStack cargo = new ItemStack(Items.EMERALD, 5);
        ((Container) r.level.getBlockEntity(r.top)).setItem(2, cargo.copy());
        Machine m = r.upload();
        h.assertTrue(r.storage.getBlockState(m.pos).getValue(BlockStateProperties.ENABLED), "Hopper still sees a signal it left behind");
        h.assertTrue(ItemStack.matches(cargo, ((Container) r.storage.getBlockEntity(m.pos)).getItem(2)), "Hopper lost its items");
        r.withdraw(m);
        h.assertTrue(!r.level.getBlockState(r.top).getValue(BlockStateProperties.ENABLED), "Hopper ignores the signal it came back to");
        h.assertTrue(ItemStack.matches(cargo, ((Container) r.level.getBlockEntity(r.top)).getItem(2)), "Hopper came back empty");
        noDrops(h, r.level, r.top);
        h.succeed();
    }

    /** Pipes hear at once that the machine goes, and may look at what is there now. That must not make the level invent another one, for free. */
    @GameTest(template = "empty")
    public static void pipesBesideItGetNoOtherOne(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, AutoRig.block("mekanism:enrichment_chamber").defaultBlockState());
        r.level.getBlockEntity(r.top).applyComponentsFromItemStack(RealSite.item("mekanism:enrichment_chamber")); // Without them none of its sides takes anything.
        for (var side : List.of(Direction.EAST, Direction.WEST)) {
            r.level.setBlockAndUpdate(r.top.relative(side), AutoRig.block(side == Direction.EAST ? "mekanism:basic_universal_cable" : "mekanism:basic_logistical_transporter").defaultBlockState());
        }
        Predicate<Direction> tied = side -> ((TileEntityTransmitter) r.level.getBlockEntity(r.top.relative(side))).getTransmitter().getAllCurrentConnections() != 0;
        var data = new CompoundTag[1];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(tied.test(Direction.EAST) && tied.test(Direction.WEST), "Not connected yet")).thenExecute(() -> {
            data[0] = r.level.getBlockEntity(r.top).saveWithoutMetadata(r.level.registryAccess());
            Machine m = r.upload();
            h.assertTrue(r.level.isEmptyBlock(r.top) && r.level.getBlockEntity(r.top) == null, "Another one is there: " + r.level.getBlockState(r.top));
            h.assertTrue(!tied.test(Direction.EAST) && !tied.test(Direction.WEST), "Connected to nothing");
            r.withdraw(m);
            h.assertTrue(data[0].equals(r.level.getBlockEntity(r.top).saveWithoutMetadata(r.level.registryAccess())), "Not the one that went in");
        }).thenWaitUntil(() -> h.assertTrue(tied.test(Direction.EAST) && tied.test(Direction.WEST), "Not connected again")).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void sourceTakenDuringDetachFinishesAtDestination(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        ItemStack cargo = r.barrel();
        ICapabilityInvalidationListener listener = () -> {
            r.level.setBlockAndUpdate(r.top, Blocks.OBSIDIAN.defaultBlockState());
            return false;
        };
        r.level.registerCapabilityListener(r.top, listener);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        Reference.reachabilityFence(listener);
        h.assertTrue(r.level.getBlockState(r.top).is(Blocks.OBSIDIAN), "Move erased the replacement at the source");
        h.assertTrue(r.room.used() == 1, "Destination was not indexed after source replacement");
        Machine machine = r.shop.machines.getFirst();
        r.checkBarrel(r.storage, machine.pos, cargo);
        noDrops(h, r.level, r.top);
        r.level.removeBlock(r.top, false);
        r.withdraw(machine);
        r.checkBarrel(r.level, r.top, cargo);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void bothEndpointsTakenRecoverToNewSlot(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        ItemStack cargo = r.barrel();
        Machine m = r.upload();
        ICapabilityInvalidationListener listener = () -> {
            r.storage.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
            r.level.setBlockAndUpdate(r.top, Blocks.STONE.defaultBlockState());
            return false;
        };
        r.storage.registerCapabilityListener(m.pos, listener);
        r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        Reference.reachabilityFence(listener);
        h.assertTrue(r.storage.getBlockState(m.pos).is(Blocks.OBSIDIAN) && r.level.getBlockState(r.top).is(Blocks.STONE),
                "Recovery erased a third-party replacement");
        h.assertTrue(r.room.used() == 1 && !MachineMover.hasRecovery(r.level, r.room, r.shop), "Recovery did not settle exactly once");
        Machine replacement = r.shop.machines.getFirst();
        h.assertTrue(replacement.id.equals(m.id) && !replacement.pos.equals(m.pos), "Recovered machine identity changed");
        r.checkBarrel(r.storage, replacement.pos, cargo);
        noDrops(h, r.storage, m.pos);
        noDrops(h, r.level, r.top);
        r.storage.removeBlock(m.pos, false);
        r.level.removeBlock(r.top, false);
        r.withdraw(replacement);
        r.checkBarrel(r.level, r.top, cargo);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void cancelledPlacementLeavesForeignEntity(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        ItemStack cargo = r.barrel();
        Machine m = r.upload();
        Consumer<BlockEvent.EntityPlaceEvent> replace = event -> {
            if (event.getEntity() != r.owner || !event.getPos().equals(r.top)) return;
            r.level.removeBlock(r.top, false);
            r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
            ((Container) r.level.getBlockEntity(r.top)).setItem(0, new ItemStack(Items.EMERALD, 3));
            event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, replace);
        try {
            r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        } finally {
            NeoForge.EVENT_BUS.unregister(replace);
        }
        h.assertTrue(r.level.getBlockEntity(r.top) instanceof Container container && container.countItem(Items.EMERALD) == 3,
                "Cancelled placement erased a replacement of the same block type");
        r.checkBarrel(r.storage, m.pos, cargo);
        ((Container) r.level.getBlockEntity(r.top)).clearContent();
        r.level.removeBlock(r.top, false);
        r.withdraw(m);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void cancelledMoveLeavesAssetsAndPendingIntact(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.CHEST.defaultBlockState()
                .setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT));
        r.denied(MachineMover.upload(r.core, r.shop, r.owner));
        ItemStack cargo = r.barrel();
        Consumer<BlockEvent.BreakEvent> noBreak = event -> {
            if (event.getPlayer() == r.owner && event.getPos().equals(r.top)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, noBreak);
        try {
            r.denied(MachineMover.upload(r.core, r.shop, r.owner));
        } finally {
            NeoForge.EVENT_BUS.unregister(noBreak);
        }
        Machine m = r.upload();
        var waiting = new GenericStack(AEItemKey.of(Items.COAL), 5);
        m.pending.add(waiting);
        Consumer<BlockEvent.EntityPlaceEvent> noPlace = event -> {
            if (event.getEntity() == r.owner && event.getPos().equals(r.top)) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, noPlace);
        try {
            r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        } finally {
            NeoForge.EVENT_BUS.unregister(noPlace);
        }
        h.assertTrue(r.level.isEmptyBlock(r.top) && m.pending.equals(List.of(waiting))
                && r.shop.remainders.isEmpty(), "Cancelled placement changed pending input");
        r.withdraw(m);
        h.assertTrue(m.pending.isEmpty() && r.shop.remainders.size() == 1
                && r.shop.remainders.getFirst().equals(waiting), "Pending inputs lost or duplicated");
        h.assertTrue(((Container) r.level.getBlockEntity(r.top)).countItem(cargo.getItem()) == cargo.getCount(),
                "Cancelled placement changed cargo");
        h.succeed();
    }
}
