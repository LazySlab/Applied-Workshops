package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.AssetTests.Rig;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.content.tank.TankMultiblockData;
import mekanism.common.lib.multiblock.MultiblockCache;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.multiblock.TileEntityDynamicTank;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.capabilities.ICapabilityInvalidationListener;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** After a crash, chunks and index can each be from before or after a move. Whatever the mix, one machine has to come out of it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class MoveJournalTests {
    private static final Vec3i ONE = new Vec3i(1, 1, 1), SLOT = new Vec3i(3, 3, 3);

    @GameTest(template = "empty")
    public static void everyMixOfOldAndNewFiles(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        ItemStack cargo = rig.barrel();
        boolean stored = false;
        for (int mix = 0; mix < 16; mix++) {
            boolean store = mix < 8, index = (mix & 1) > 0, outside = (mix & 2) > 0, inside = (mix & 4) > 0;
            String name = (store ? "Store" : "Withdraw") + " with index " + index + ", outside " + outside + ", inside " + inside;
            if (stored == store) crash.move(() -> { if (store) rig.withdraw(rig.shop.machines.getFirst()); else rig.upload(); });
            crash.restart();
            Runnable oldIndex = crash.index(), oldTop = crash.place(rig.level, rig.top, ONE);
            BlockPos slot;
            Runnable oldSlot;
            if (store) {
                crash.move(rig::upload);
                slot = rig.shop.machines.getFirst().pos;
                oldSlot = crash.nothing(rig.storage, slot.offset(-1, -1, -1), SLOT);
            } else {
                Machine m = rig.shop.machines.getFirst();
                slot = m.pos;
                oldSlot = crash.place(rig.storage, slot.offset(-1, -1, -1), SLOT);
                crash.move(() -> rig.withdraw(m));
            }
            if (!index) oldIndex.run();
            if (!outside) oldTop.run();
            if (!inside) oldSlot.run();
            crash.restart();
            stored = store == index;
            h.assertTrue(rig.shop.machines.size() == (stored ? 1 : 0), name + ": wrong index");
            if (stored) rig.checkBarrel(rig.storage, slot, cargo);
            else rig.checkBarrel(rig.level, rig.top, cargo);
            h.assertTrue(stored ? rig.level.isEmptyBlock(rig.top) : empty(rig.storage, slot), name + ": the other end is not empty");
            crash.settled(name);
        }
        h.succeed();
    }

    /** Three machines went through the same spot, and then the index forgets all of it: only one of them can have the spot. */
    @GameTest(template = "empty")
    public static void severalThroughOneSpot(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        Runnable oldIndex = crash.index();
        for (Item cargo : List.of(Items.DIAMOND, Items.EMERALD, Items.APPLE)) {
            crash.barrel(cargo);
            crash.move(() -> rig.ok(MachineMover.upload(rig.core, rig.shop, rig.owner)));
        }
        var ids = rig.shop.machines.stream().map(m -> m.id).toList();
        oldIndex.run();
        crash.restart();
        crash.expect("All undone", Items.DIAMOND, List.of(), 2);
        h.assertTrue(MachineRecovery.holds(rig.storage, ids.get(1)) && MachineRecovery.holds(rig.storage, ids.get(2)), "Wrong ones held");
        crash.settled("All undone");
        crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "Held machines found no bay"));
        crash.expect("Back inside", Items.DIAMOND, List.of(Items.EMERALD, Items.APPLE), 0);
        crash.settled("Back inside");
        h.succeed();
    }

    /** Taken out and stored again, whichever part of that the files have seen. */
    @GameTest(template = "empty")
    public static void outAndIntoTheSameBay(GameTestHelper h) { outAndIn(h, true); }

    @GameTest(template = "empty")
    public static void outAndIntoAnotherBay(GameTestHelper h) { outAndIn(h, false); }

    private static void outAndIn(GameTestHelper h, boolean sameBay) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        Runnable store = () -> rig.ok(MachineMover.upload(rig.core, rig.shop, rig.owner));
        for (int mix = 0; mix < 27; mix++) {
            // How many of the two moves the index, the spot outside and the bays have seen.
            int index = mix % 3, outside = mix / 3 % 3, inside = mix / 9;
            String name = "Index " + index + ", outside " + outside + ", inside " + inside;
            // The room always fills its first gap. So the diamonds are in the second bay, with or without a neighbour in the first.
            crash.barrel(Items.EMERALD);
            crash.move(store);
            crash.barrel(Items.DIAMOND);
            crash.move(store);
            Machine neighbour = rig.shop.machines.getFirst(), first = rig.shop.machines.getLast();
            BlockPos bays = neighbour.pos.offset(-1, -1, -1);
            h.assertTrue(first.pos.equals(neighbour.pos.east(4)), "The bays are not side by side");
            if (!sameBay) {
                crash.move(() -> rig.ok(MachineMover.withdraw(rig.core, rig.shop, neighbour, rig.owner)));
                crash.clear();
            }
            crash.settled(name + " before");
            var states = new ArrayList<List<Runnable>>();
            for (int step = 0; step < 3; step++) {
                if (step == 1) crash.move(() -> rig.ok(MachineMover.withdraw(rig.core, rig.shop, first, rig.owner)));
                if (step == 2) crash.move(store);
                states.add(List.of(crash.index(), crash.place(rig.level, rig.top, ONE), crash.place(rig.storage, bays, new Vec3i(7, 3, 3))));
            }
            h.assertTrue(rig.shop.machines.getLast().pos.equals(first.pos) == sameBay, "It went to the wrong bay");
            states.get(inside).get(2).run();
            states.get(outside).get(1).run();
            states.get(index).get(0).run();
            crash.restart();
            var stored = new ArrayList<Item>();
            if (sameBay) stored.add(Items.EMERALD);
            if (index != 1) stored.add(Items.DIAMOND);
            crash.expect(name, index == 1 ? Items.DIAMOND : null, stored, 0);
            crash.settled(name);
            crash.clear();
            for (Machine m : List.copyOf(rig.shop.machines)) {
                crash.move(() -> rig.ok(MachineMover.withdraw(rig.core, rig.shop, m, rig.owner)));
                crash.clear();
            }
        }
        h.succeed();
    }

    /** The player took it away by hand and stored another one of the same kind: that is not the same machine. */
    @GameTest(template = "empty")
    public static void anotherOfTheSameKind(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        crash.barrel(Items.DIAMOND);
        crash.move(rig::upload);
        crash.settled("Before");
        Runnable oldIndex = crash.index();
        crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
        crash.clear();
        crash.barrel(Items.EMERALD);
        crash.move(rig::upload);
        oldIndex.run();
        crash.restart();
        crash.expect("Both undone", Items.EMERALD, List.of(Items.DIAMOND), 0);
        crash.settled("Both undone");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void somebodyBuiltThere(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        crash.barrel(Items.DIAMOND);
        Runnable oldIndex = crash.index();
        crash.move(rig::upload);
        UUID id = rig.shop.machines.getFirst().id;
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        ((FurnaceBlockEntity) rig.level.getBlockEntity(rig.top)).setItem(0, new ItemStack(Items.IRON_ORE, 3));
        oldIndex.run();
        crash.restart();
        h.assertTrue(rig.level.getBlockEntity(rig.top) instanceof FurnaceBlockEntity furnace && furnace.getItem(0).getCount() == 3, "Took the furnace away");
        h.assertTrue(MachineRecovery.holds(rig.storage, id) && rig.shop.machines.isEmpty(), "The barrel was not kept");
        crash.settled("Occupied");
        crash.clear();
        crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "The barrel found no bay"));
        crash.expect("Kept", null, List.of(Items.DIAMOND), 0);
        // The other way round: after a withdrawal the index has not seen, a furnace has taken the place of the barrel.
        crash.settled("Kept");
        oldIndex = crash.index();
        crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
        ((BarrelBlockEntity) rig.level.getBlockEntity(rig.top)).clearContent();
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        ((FurnaceBlockEntity) rig.level.getBlockEntity(rig.top)).setItem(0, new ItemStack(Items.IRON_ORE, 3));
        oldIndex.run();
        crash.restart();
        h.assertTrue(rig.level.getBlockEntity(rig.top) instanceof FurnaceBlockEntity furnace && furnace.getItem(0).getCount() == 3, "Took the other furnace away");
        crash.clear();
        crash.expect("Withdrawal undone", null, List.of(Items.DIAMOND), 0);
        crash.settled("Withdrawal undone");
        h.succeed();
    }

    /** A record that cannot be read now changes nothing and hides nothing: it is settled as soon as it can be. */
    @GameTest(template = "empty")
    public static void unreadableRecords(GameTestHelper h) throws IOException {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        crash.barrel(Items.DIAMOND);
        Runnable oldIndex = crash.index();
        crash.move(rig::upload);
        BlockPos slot = rig.shop.machines.getFirst().pos;
        oldIndex.run();
        Path file = Crash.files(crash.folder).iterator().next();
        byte[] good = Files.readAllBytes(file);
        var tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        tag.getList("Moves", Tag.TAG_COMPOUND).getCompound(0).getCompound("Set").getList("Palette", Tag.TAG_COMPOUND)
                .getCompound(0).putString("Name", "gonemod:machine");
        NbtIo.writeCompressed(tag, file);
        byte[] missing = Files.readAllBytes(file);
        for (byte[] bad : List.of(new byte[] {1, 2, 3}, Arrays.copyOf(good, good.length / 2), missing)) {
            Files.write(file, bad);
            crash.restart();
            h.assertTrue(Files.exists(file) && crash.barrel(rig.storage, slot, Items.DIAMOND) && rig.level.isEmptyBlock(rig.top)
                    && rig.shop.machines.isEmpty(), "A bad record was acted upon");
        }
        Files.write(file, good);
        crash.restart();
        crash.expect("Readable again", Items.DIAMOND, List.of(), 0);
        crash.settled("Readable again");
        h.succeed();
    }

    /** What a version without move numbers did in between is not known, so its records say nothing any more. */
    @GameTest(template = "empty")
    public static void olderVersionInBetween(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        crash.barrel(Items.DIAMOND);
        crash.move(rig::upload);
        var store = RoomStore.get(rig.level);
        var lookup = rig.level.registryAccess();
        CompoundTag saved = store.save(new CompoundTag(), lookup);
        h.assertTrue(RoomStore.read(saved, lookup).numbered && RoomStore.read(saved, lookup).moves.containsAll(crash.own), "Numbers were not saved");
        saved.remove("Moves");
        h.assertTrue(!RoomStore.read(saved, lookup).numbered, "Took an old file for a new one");
        store.moves.removeAll(crash.own);
        store.numbered = false;
        crash.restart();
        h.assertTrue(store.numbered && !store.isDirty() && Crash.files(crash.folder).isEmpty(), "Old records were kept");
        crash.expect("Old version", null, List.of(Items.DIAMOND), 0);
        h.succeed();
    }

    /** "+" pays from the bag first and then from ME. Only the latter is older than the crash, so only that part comes back. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void machinesMadeFromItems(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        rig.level.setBlockAndUpdate(rig.top.below().east(), AEBlocks.DRIVE.block().defaultBlockState());
        rig.level.setBlockAndUpdate(rig.top.below().west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        ((DriveBlockEntity) rig.level.getBlockEntity(rig.top.below().east())).getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        crash.move(rig::upload);
        rig.shop.resize(1); // Leftovers only travel while the workshop is online.
        rig.core.changed();
        Machine first = rig.shop.machines.getFirst();
        var furnace = AEItemKey.of(Items.FURNACE);
        LongSupplier stock = () -> rig.core.network().grid().getStorageService().getInventory().getAvailableStacks().get(furnace);
        Runnable check = () -> h.assertTrue(rig.shop.machines.size() == 1 && rig.shop.machines.getFirst() == first, "The copies stayed in the index");
        h.startSequence().thenWaitUntil(() -> {
            var grid = rig.core.network().grid();
            h.assertTrue(grid != null && grid.getStorageService().getInventory().insert(furnace, 5, Actionable.MODULATE, rig.core.network().source()) == 5, "No network");
        }).thenExecute(() -> {
            crash.settled("Before");
            rig.owner.getInventory().add(new ItemStack(Items.FURNACE));
            Runnable oldIndex = crash.index();
            crash.move(() -> rig.ok(MachineMover.duplicate(rig.core, rig.shop, first, rig.owner, 3)));
            h.assertTrue(rig.shop.machines.size() == 4 && stock.getAsLong() == 3 && rig.owner.getInventory().isEmpty(), "Built " + rig.shop.machines.size());
            h.assertTrue(Crash.files(crash.folder).size() == 1, "One click has to be one record");
            var copies = List.copyOf(rig.shop.machines.subList(1, 4));
            // Seen by the index alone: they are put up again and cost nothing.
            for (Machine copy : copies) crash.nothing(rig.storage, copy.pos.offset(-1, -1, -1), SLOT).run();
            crash.restart();
            for (Machine copy : copies) h.assertTrue(rig.storage.getBlockEntity(copy.pos) instanceof FurnaceBlockEntity, "A copy is missing");
            h.assertTrue(rig.shop.machines.size() == 4 && rig.shop.remainders.isEmpty(), "Paid back for machines that are there");
            // Seen by the chunks alone. That of the core must not forget what comes back.
            Runnable core = crash.core();
            oldIndex.run();
            core.run();
            long before = rig.room.edition;
            crash.restart();
            h.assertTrue(rig.core.room() == rig.room && rig.room.edition > before, "The core did not know better");
            check.run();
            for (Machine copy : copies) h.assertTrue(empty(rig.storage, copy.pos), "A copy was left in its bay");
            h.assertTrue(rig.shop.remainders.equals(List.of(new GenericStack(furnace, 1), new GenericStack(furnace, 1))), "Paid back " + rig.shop.remainders);
            crash.restart();
            h.assertTrue(rig.shop.remainders.size() == 2, "Paid back twice");
        }).thenWaitUntil(() -> h.assertTrue(rig.shop.remainders.isEmpty() && stock.getAsLong() == 5, "Not back in ME yet")).thenExecute(check).thenSucceed();
    }

    /** Shift-clicked out of the bag, which is as old as the index, and then taken out: it is in the bag, in its bay or above the core. */
    @GameTest(template = "empty")
    public static void machinesOutOfTheBag(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        for (int mix = 0; mix < 18; mix++) {
            int index = mix % 3, inside = mix / 3 % 3;
            boolean outside = mix >= 9;
            String name = "Index " + index + ", outside " + outside + ", inside " + inside;
            var item = new ItemStack(Items.BARREL);
            item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 7))));
            Runnable before = crash.index();
            crash.move(() -> rig.ok(rig.install(item)));
            Machine m = rig.shop.machines.getFirst();
            BlockPos bay = m.pos.offset(-1, -1, -1);
            h.assertTrue(item.isEmpty() && Crash.files(crash.folder).size() == 1, name + ": no record");
            Runnable installed = crash.index(), oldTop = crash.place(rig.level, rig.top, ONE), full = crash.place(rig.storage, bay, SLOT);
            crash.move(() -> rig.withdraw(m));
            if (index < 2) (index == 0 ? before : installed).run();
            if (!outside) oldTop.run();
            if (inside < 2) (inside == 0 ? crash.nothing(rig.storage, bay, SLOT) : full).run();
            crash.restart();
            // With the oldest index he still has the item.
            crash.expect(name, index == 2 ? Items.DIAMOND : null, index == 1 ? List.of(Items.DIAMOND) : List.of(), 0);
            h.assertTrue(rig.shop.remainders.isEmpty(), name + ": paid back " + rig.shop.remainders);
            crash.settled(name);
            if (index == 1) {
                crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
                crash.settled(name + " cleared");
            }
            crash.clear();
        }
        h.succeed();
    }

    /** Stored, picked up into the bag, and another one put into the same bay. Whatever each file has seen of that, the machine is where the index has it. */
    @GameTest(template = "empty")
    public static void machinesIntoTheBag(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        crash.barrel(Items.GOLD_INGOT);
        crash.move(rig::upload); // Keeps the chunk for this room.
        crash.settled("Neighbour");
        for (int mix = 0; mix < 32; mix++) {
            int index = mix % 4, inside = mix / 4 % 4;
            boolean outside = mix >= 16;
            String name = "Index " + index + ", outside " + outside + ", inside " + inside;
            crash.barrel(Items.DIAMOND);
            var indexes = new ArrayList<>(List.of(crash.index()));
            Runnable oldTop = crash.place(rig.level, rig.top, ONE);
            crash.move(() -> rig.ok(MachineMover.upload(rig.core, rig.shop, rig.owner)));
            Machine m = rig.shop.machines.getLast();
            BlockPos bay = m.pos.offset(-1, -1, -1);
            var bays = new ArrayList<>(List.of(crash.nothing(rig.storage, bay, SLOT), crash.place(rig.storage, bay, SLOT)));
            indexes.add(crash.index());
            crash.move(() -> rig.ok(MachineMover.pickUp(rig.core, rig.shop, m, rig.owner)));
            h.assertTrue(rig.owner.getInventory().countItem(Items.BARREL) == 1 && rig.owner.getInventory().countItem(Items.DIAMOND) == 7, name + ": not in the bag");
            bays.add(crash.place(rig.storage, bay, SLOT));
            indexes.add(crash.index());
            var item = new ItemStack(Items.BARREL);
            item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.EMERALD, 7))));
            crash.move(() -> rig.ok(rig.install(item)));
            h.assertTrue(rig.shop.machines.getLast().pos.equals(m.pos) && Crash.files(crash.folder).size() == 3, name + ": not what this is about");
            if (index < 3) indexes.get(index).run();
            if (!outside) oldTop.run();
            if (inside < 3) bays.get(inside).run();
            crash.restart();
            crash.expect(name, index == 0 ? Items.DIAMOND : null, switch (index) {
                case 1 -> List.of(Items.GOLD_INGOT, Items.DIAMOND);
                case 3 -> List.of(Items.GOLD_INGOT, Items.EMERALD);
                default -> List.of(Items.GOLD_INGOT);
            }, 0);
            h.assertTrue(rig.shop.remainders.isEmpty(), name + ": paid back " + rig.shop.remainders);
            crash.settled(name);
            crash.clear();
            rig.owner.getInventory().clearContent();
            if (rig.shop.machines.size() > 1) crash.move(() -> rig.ok(MachineMover.pickUp(rig.core, rig.shop, rig.shop.machines.getLast(), rig.owner)));
            crash.settled(name + " cleared");
            rig.owner.getInventory().clearContent();
        }
        h.succeed();
    }

    /** It was in pieces for a moment, and what stands there now is new. All the same it is the one that had been brought there. */
    @GameTest(template = "empty")
    public static void takenAfterItCouldNotBePickedUp(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        var items = rig.owner.getInventory().items;
        for (int mix = 0; mix < 8; mix++) {
            boolean index = (mix & 1) > 0, outside = (mix & 2) > 0, inside = (mix & 4) > 0;
            String name = "Index " + index + ", outside " + outside + ", inside " + inside;
            crash.barrel(Items.DIAMOND);
            Runnable oldIndex = crash.index(), oldTop = crash.place(rig.level, rig.top, ONE);
            crash.move(rig::upload);
            Machine m = rig.shop.machines.getFirst();
            for (int i = 0; i < items.size(); i++) items.set(i, i == 0 ? ItemStack.EMPTY : new ItemStack(Items.STONE, 64));
            crash.move(() -> h.assertTrue(AppliedWorkshops.message("inventory_full").equals(MachineMover.pickUp(rig.core, rig.shop, m, rig.owner)), name + ": it fits"));
            h.assertTrue(barrel(rig, m.pos) && items.getFirst().isEmpty() && Crash.files(crash.folder).size() == 1, name + ": it is not back in its bay");
            crash.move(() -> rig.withdraw(m));
            if (!index) oldIndex.run();
            if (!outside) oldTop.run();
            if (!inside) crash.nothing(rig.storage, m.pos.offset(-1, -1, -1), SLOT).run();
            crash.restart();
            crash.expect(name, Items.DIAMOND, List.of(), 0);
            crash.settled(name);
            crash.clear();
        }
        h.succeed();
    }

    /** The same with a whole set: just as it leaves its place out there, somebody builds in the plot that it was to get. */
    @GameTest(template = "empty")
    public static void storedAfterItCouldNotBeStored(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9));
        Vec3i size = new Vec3i(2, 1, 1), around = size.offset(2, 2, 2);
        for (int x = 0; x < 2; x++) rig.level.setBlockAndUpdate(out.east(x), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) rig.level.getBlockEntity(out)).setItem(5, new ItemStack(Items.DIAMOND, 7));
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.east()), out);
        Runnable store = () -> crash.move(() -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner)));
        Runnable putBack = () -> crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner)));
        for (int mix = 0; mix < 8; mix++) {
            boolean index = (mix & 1) > 0, outside = (mix & 2) > 0, inside = (mix & 4) > 0;
            String name = "Index " + index + ", outside " + outside + ", inside " + inside;
            store.run();
            crash.settled(name + " before");
            BlockPos first = rig.shop.machines.getFirst().pos.offset(-1, -1, -1);
            Runnable oldIndex = crash.index(), oldHome = crash.place(rig.level, out, size), oldPlot = crash.place(rig.storage, first, around);
            putBack.run();
            BlockPos plot = onlyPlot(rig, size);
            ICapabilityInvalidationListener builder = () -> {
                rig.storage.setBlockAndUpdate(plot, Blocks.OBSIDIAN.defaultBlockState());
                return false;
            };
            rig.level.registerCapabilityListener(out, builder);
            var stood = rig.level.getBlockEntity(out);
            crash.move(() -> rig.denied(AreaMover.store(rig.core, rig.shop, selection, rig.owner)));
            Reference.reachabilityFence(builder);
            h.assertTrue(rig.storage.getBlockState(plot).is(Blocks.OBSIDIAN) && stood.isRemoved(), name + ": it never left");
            h.assertTrue(crash.barrel(rig.level, out, Items.DIAMOND) && rig.shop.machines.isEmpty() && Crash.files(crash.folder).size() == 1, name + ": it is not back out there");
            rig.storage.removeBlock(plot, false);
            store.run();
            BlockPos second = rig.shop.machines.getFirst().pos.offset(-1, -1, -1);
            if (!index) oldIndex.run();
            if (!outside) oldHome.run();
            if (!inside) {
                crash.nothing(rig.storage, second, around).run();
                oldPlot.run();
            }
            crash.restart();
            h.assertTrue(rig.shop.machines.size() == 1 && rig.shop.machines.getFirst().pos.equals((index ? second : first).offset(1, 1, 1)) && barrel(rig, rig.shop.machines.getFirst().pos), name + ": it is not in its plot");
            h.assertTrue(rig.level.isEmptyBlock(out) && rig.level.isEmptyBlock(out.east()), name + ": there is one out there as well");
            var other = index ? first : second;
            h.assertTrue(first.equals(second) || BlockPos.betweenClosedStream(other, other.offset(around)).allMatch(rig.storage::isEmptyBlock), name + ": there is one in the other plot as well");
            crash.settled(name);
            putBack.run();
            crash.settled(name + " after");
        }
        h.succeed();
    }

    /** Makes sure that this is the plot that the next set gets. */
    static BlockPos onlyPlot(Rig rig, Vec3i size) { return onlyPlots(rig, size, 1).getFirst(); }

    /** So many plots are free now, whatever the other tests have left, and the next sets get them in this order. */
    static List<BlockPos> onlyPlots(Rig rig, Vec3i size, int count) {
        MachineSites.allocate(rig.storage, size); // Until somebody has asked for one, there is no list either.
        var sites = rig.storage.getDataStorage().get(new SavedData.Factory<MachineSites>(() -> null, (tag, registries) -> null), "appliedworkshops_sites");
        while (sites.save(new CompoundTag(), rig.storage.registryAccess()).getLongArray("EmptyPlots").length > 0) MachineSites.allocate(rig.storage, size);
        var plots = Stream.generate(() -> MachineSites.allocate(rig.storage, size)).limit(count).toList();
        for (BlockPos plot : plots) MachineSites.release(rig.storage, rig.room, new Machine(UUID.randomUUID(), plot, Direction.NORTH, ItemStack.EMPTY, new Area(size, 1, GlobalPos.of(rig.level.dimension(), plot), BlockPos.ZERO)));
        return plots;
    }

    private static boolean barrel(Rig rig, BlockPos pos) { return rig.storage.getBlockEntity(pos) instanceof BarrelBlockEntity barrel && barrel.countItem(Items.DIAMOND) == 7; }

    /** Another mod builds in the bay just when the machine is in pieces. It keeps its block, and the machine gets another bay. */
    @GameTest(template = "empty")
    public static void bayTakenWhilePickedUp(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        for (int mix = 0; mix < 4; mix++) {
            boolean index = (mix & 1) > 0, inside = (mix & 2) > 0;
            String name = "Index " + index + ", inside " + inside;
            crash.barrel(Items.DIAMOND);
            crash.move(rig::upload);
            crash.settled(name + " before");
            Machine m = rig.shop.machines.getFirst();
            m.surges = 3;
            Runnable oldIndex = crash.index(), oldBays = crash.place(rig.storage, m.pos.offset(-1, -1, -1), new Vec3i(7, 3, 3));
            ICapabilityInvalidationListener builder = () -> {
                rig.storage.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
                return false;
            };
            rig.storage.registerCapabilityListener(m.pos, builder);
            crash.move(() -> h.assertTrue(AppliedWorkshops.message("moved_inside").equals(MachineMover.pickUp(rig.core, rig.shop, m, rig.owner)), name + ": it had no reason to move"));
            Reference.reachabilityFence(builder);
            h.assertTrue(rig.storage.getBlockState(m.pos).is(Blocks.OBSIDIAN) && rig.owner.getInventory().isEmpty(), name + ": something is in the bag");
            if (!index) oldIndex.run();
            if (!inside) oldBays.run();
            crash.restart();
            boolean held = !index && inside; // The only place it has ever had is gone.
            crash.expect(name, null, held ? List.of() : List.of(Items.DIAMOND), held ? 1 : 0);
            if (rig.storage.getBlockState(m.pos).is(Blocks.OBSIDIAN)) rig.storage.removeBlock(m.pos, false);
            if (held) crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), name + ": found no bay"));
            crash.expect(name, null, List.of(Items.DIAMOND), 0);
            h.assertTrue(rig.shop.machines.getFirst().surges == 3 && surges(rig) == 0, name + ": surges lost or doubled");
            crash.settled(name);
            crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
            crash.settled(name + " cleared");
            crash.clear();
            rig.owner.getInventory().clearContent();
        }
        h.succeed();
    }

    /** If the disk refuses the record, nothing moves, whichever way it was meant to go. */
    @GameTest(template = "empty")
    public static void nothingMovesWithoutARecord(GameTestHelper h) throws IOException {
        var rig = new Rig(h);
        rig.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var inventory = rig.owner.getInventory();
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9)), other = out.offset(0, 0, 3);
        var row = new Vec3i(2, 1, 1);
        Consumer<BlockPos> build = at -> {
            for (int x = 0; x < 2; x++) {
                rig.level.setBlockAndUpdate(at.offset(x, 0, 0), Blocks.FURNACE.defaultBlockState());
                ((FurnaceBlockEntity) rig.level.getBlockEntity(at.offset(x, 0, 0))).setItem(0, new ItemStack(Items.IRON_ORE, 7));
            }
        };
        Function<BlockPos, Selection> select = at -> new Selection(rig.level.dimension(), BoundingBox.fromCorners(at, at.offset(1, 0, 0)), at);
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        Machine furnace = rig.upload();
        build.accept(out);
        rig.ok(AreaMover.store(rig.core, rig.shop, select.apply(out), rig.owner));
        Machine set = rig.shop.machines.getLast();
        build.accept(other);
        inventory.setItem(0, new ItemStack(Items.FURNACE, 3));
        var item = new ItemStack(Items.BARREL, 2);
        inventory.setItem(9, item);
        var ways = new LinkedHashMap<String, Supplier<Component>>();
        ways.put("take out", () -> MachineMover.withdraw(rig.core, rig.shop, furnace, rig.owner));
        ways.put("pick up", () -> MachineMover.pickUp(rig.core, rig.shop, furnace, rig.owner));
        ways.put("put back", () -> AreaMover.putBack(rig.core, rig.shop, set, rig.owner));
        ways.put("store as one", () -> AreaMover.store(rig.core, rig.shop, select.apply(other), rig.owner));
        ways.put("store each", () -> AreaMover.storeEach(rig.core, rig.shop, select.apply(other), rig.owner));
        ways.put("+", () -> MachineMover.duplicate(rig.core, rig.shop, furnace, rig.owner, 1));
        ways.put("shift-click", () -> rig.install(item));
        ways.put("store", () -> {
            rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
            return MachineMover.upload(rig.core, rig.shop, rig.owner);
        });
        var bag = inventory.items.stream().map(ItemStack::copy).toList();
        Supplier<List<Blueprint>> scene = () -> List.of(Blueprint.capture(rig.level, out, row), Blueprint.capture(rig.level, other, row),
                Blueprint.capture(rig.storage, set.pos, row), Blueprint.capture(rig.storage, furnace.pos, ONE));
        var before = scene.get();
        withoutDisk(rig.level, () -> ways.forEach((name, way) -> {
            var error = way.get();
            h.assertTrue(AppliedWorkshops.message("not_recorded").equals(error), name + ": " + error);
            h.assertTrue(rig.shop.machines.equals(List.of(furnace, set)) && ItemStack.listMatches(bag, inventory.items), name + ": index or bag has changed");
            var after = scene.get();
            for (int i = 0; i < before.size(); i++) h.assertTrue(Arrays.equals(before.get(i).states, after.get(i).states)
                    && before.get(i).tiles.equals(after.get(i).tiles), name + ": blocks have changed");
        }));
        h.assertTrue(rig.level.getBlockEntity(rig.top) instanceof FurnaceBlockEntity, "The machine above the core is gone");
        h.succeed();
    }

    /** A file in the place of their folder keeps the records from being written. */
    static void withoutDisk(ServerLevel level, Runnable moves) throws IOException {
        Path folder = MoveJournal.folder(level.getServer()), aside = folder.resolveSibling("aside");
        Files.createDirectories(folder);
        Files.move(folder, aside);
        Files.createFile(folder);
        try {
            moves.run();
        } finally {
            Files.delete(folder);
            Files.move(aside, folder);
        }
    }

    /** Surges, the clicker and its wand go back to the player together with their machine, and his bag is as old as the index. So he has them or the machine does. */
    @GameTest(template = "empty")
    public static void surgesOfAWithdrawnMachine(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        for (int mix = 0; mix < 12; mix++) {
            // Blocked: the chunk outside is from a time when something else was standing there.
            boolean index = (mix & 1) > 0, inside = (mix & 2) > 0, blocked = mix >= 8, outside = !blocked && (mix & 4) > 0, held = index && blocked;
            String name = "Index " + index + ", outside " + (blocked ? "blocked" : outside) + ", inside " + inside;
            crash.barrel(Items.DIAMOND);
            crash.move(rig::upload);
            crash.settled(name + " before");
            Machine m = rig.shop.machines.getFirst();
            m.surges = 3;
            m.clicker = ClickBoost.icon(false);
            m.hold(TimeTests.wand(5000, 50));
            var gone = new CompoundTag();
            gone.put("Clicker", new ItemStack(Items.STONE).save(h.getLevel().registryAccess()));
            gone.getCompound("Clicker").putString("id", "gone:clicker");
            m.kept.add(gone); // That goes along with the machine, although he does not get it.
            Runnable oldIndex = crash.index(), oldTop = crash.place(rig.level, rig.top, ONE), oldSlot = crash.place(rig.storage, m.pos.offset(-1, -1, -1), SLOT);
            crash.move(() -> rig.withdraw(m));
            h.assertTrue(surges(rig) == 3 && clicker(rig) == 2, name + ": not handed back");
            if (!index) {
                oldIndex.run();
                rig.owner.getInventory().clearContent();
            }
            if (!outside) oldTop.run();
            if (blocked) rig.level.setBlockAndUpdate(rig.top, Blocks.OBSIDIAN.defaultBlockState());
            if (!inside) oldSlot.run();
            crash.restart();
            if (blocked) h.assertTrue(rig.level.getBlockState(rig.top).is(Blocks.OBSIDIAN) && rig.level.removeBlock(rig.top, false), name + ": took the obsidian away");
            crash.expect(name, index && !held ? Items.DIAMOND : null, index ? List.of() : List.of(Items.DIAMOND), held ? 1 : 0);
            if (held) crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), name + ": found no bay"));
            int installed = rig.shop.machines.stream().mapToInt(machine -> machine.surges).sum();
            h.assertTrue(installed == (index ? 0 : 3) && surges(rig) == (index ? 3 : 0), name + ": " + installed + " installed, " + surges(rig) + " in the bag");
            int left = rig.shop.machines.stream().mapToInt(machine -> machine.clicker.getCount() + (ItemStack.matches(machine.wand, TimeTests.wand(5000, 50)) ? 1 : 0)).sum();
            h.assertTrue(rig.shop.machines.stream().allMatch(machine -> machine.kept.size() == (index ? 0 : 1)), name + ": one that nobody can read any more has come back");
            h.assertTrue(left == (index ? 0 : 2) && clicker(rig) == (index ? 2 : 0), name + ": of the clicker and its wand " + left + " are in there, " + clicker(rig) + " in the bag");
            crash.settled(name);
            if (!rig.shop.machines.isEmpty()) crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
            crash.clear();
            rig.owner.getInventory().clearContent();
        }
        h.succeed();
    }

    private static int surges(Rig rig) {
        return rig.owner.getInventory().items.stream().filter(SoulBoost::isSurge).mapToInt(ItemStack::getCount).sum();
    }
    private static int clicker(Rig rig) {
        return rig.owner.getInventory().items.stream().filter(stack -> ClickBoost.isClicker(stack) || ItemStack.matches(stack, TimeTests.wand(5000, 50))).mapToInt(ItemStack::getCount).sum();
    }

    /** Somebody builds at both ends of a withdrawal, so the machine goes through safekeeping into the next bay, all within one tick. */
    @GameTest(template = "empty")
    public static void takenAtBothEnds(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        for (int mix = 0; mix <= 8; mix++) {
            // Full: no other bay is free, so it stays in safekeeping. The file of that is written after the index, and here it was not.
            boolean full = mix == 8, index = full || (mix & 1) > 0, outside = full || (mix & 2) > 0, inside = full || (mix & 4) > 0;
            String name = full ? "Safekeeping lost" : "Index " + index + ", outside " + outside + ", inside " + inside;
            crash.barrel(Items.DIAMOND);
            crash.move(rig::upload);
            crash.settled(name + " before");
            Machine m = rig.shop.machines.getFirst();
            m.surges = 3;
            BlockPos bays = m.pos.offset(-1, -1, -1);
            var two = new Vec3i(7, 3, 3);
            Runnable oldIndex = crash.index(), oldTop = crash.place(rig.level, rig.top, ONE), oldBays = crash.place(rig.storage, bays, two);
            var others = Collections.nCopies(rig.room.capacity(), new Machine(BlockPos.ZERO, Direction.NORTH, ItemStack.EMPTY));
            ICapabilityInvalidationListener builder = () -> {
                rig.storage.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
                rig.level.setBlockAndUpdate(rig.top, Blocks.OBSIDIAN.defaultBlockState());
                if (full) rig.shop.machines.addAll(others);
                return false;
            };
            rig.storage.registerCapabilityListener(m.pos, builder);
            crash.move(() -> {
                rig.denied(MachineMover.withdraw(rig.core, rig.shop, m, rig.owner));
                rig.shop.machines.removeAll(others);
            });
            Reference.reachabilityFence(builder);
            h.assertTrue(MachineRecovery.holds(rig.storage, m.id) == full && Crash.files(crash.folder).size() == (full ? 1 : 2), name + ": not what this is about");
            if (full) MachineRecovery.drop(rig.storage, m.id);
            else {
                if (!index) oldIndex.run();
                if (!outside) oldTop.run();
                if (!inside) oldBays.run();
            }
            crash.restart();
            // Whoever built there keeps his blocks. If that is where the machine has to go back to, it waits.
            boolean held = full || !index && inside;
            h.assertTrue(rig.level.getBlockState(rig.top).is(Blocks.OBSIDIAN) == outside, name + ": touched the obsidian outside");
            rig.level.removeBlock(rig.top, false);
            crash.expect(name, null, held ? List.of() : List.of(Items.DIAMOND), held ? 1 : 0);
            if (rig.storage.getBlockState(m.pos).is(Blocks.OBSIDIAN)) rig.storage.removeBlock(m.pos, false);
            if (held) crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), name + ": found no bay"));
            crash.expect(name, null, List.of(Items.DIAMOND), 0);
            h.assertTrue(rig.shop.machines.getFirst().surges == 3 && surges(rig) == 0, name + ": surges lost or doubled");
            crash.settled(name);
            crash.move(() -> rig.withdraw(rig.shop.machines.getFirst()));
            crash.clear();
            rig.owner.getInventory().clearContent();
        }
        h.succeed();
    }

    /** A whole set with surges in it and ports around it, through the doors that players use. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void wholeSets(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9)), last = new BlockPos(2, 1, 1);
        Vec3i size = new Vec3i(3, 2, 2), around = size.offset(2, 2, 2);
        rig.level.setBlockAndUpdate(out, Blocks.FURNACE.defaultBlockState());
        ((FurnaceBlockEntity) rig.level.getBlockEntity(out)).setItem(0, new ItemStack(Items.IRON_ORE, 3));
        rig.level.setBlockAndUpdate(out.offset(1, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
        rig.level.setBlockAndUpdate(out.offset(last), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) rig.level.getBlockEntity(out.offset(last))).setItem(5, new ItemStack(Items.DIAMOND, 7));
        var original = Blueprint.capture(rig.level, out, size);
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.offset(last)), out);
        Runnable store = () -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner));
        Runnable putBack = () -> rig.ok(AreaMover.putBack(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner));
        for (int mix = 0; mix < 16; mix++) {
            boolean in = mix < 8, index = (mix & 1) > 0, outside = (mix & 2) > 0, inside = (mix & 4) > 0, stored = in == index;
            String name = (in ? "Store" : "Put back") + " with index " + index + ", outside " + outside + ", inside " + inside;
            if (rig.shop.machines.isEmpty() != in) crash.move(in ? putBack : store);
            crash.settled(name + " before");
            rig.owner.getInventory().clearContent();
            Runnable oldIndex = crash.index(), oldHome = crash.place(rig.level, out, size), oldPlot = null;
            if (!in) {
                said(rig.shop.machines.getFirst(), last);
                oldPlot = crash.place(rig.storage, rig.shop.machines.getFirst().pos.offset(-1, -1, -1), around);
            }
            Machine m = in ? null : rig.shop.machines.getFirst();
            crash.move(in ? store : putBack);
            if (in) {
                m = rig.shop.machines.getFirst();
                oldPlot = crash.nothing(rig.storage, m.pos.offset(-1, -1, -1), around);
            }
            h.assertTrue(Crash.files(crash.folder).size() == 1, name + ": no record");
            if (!index) {
                oldIndex.run();
                rig.owner.getInventory().clearContent();
            }
            if (!outside) oldHome.run();
            if (!inside) oldPlot.run();
            crash.restart();
            h.assertTrue(rig.shop.machines.size() == (stored ? 1 : 0), name + ": wrong index");
            var set = Blueprint.capture(stored ? rig.storage : rig.level, stored ? m.pos : out, size);
            h.assertTrue(Arrays.equals(set.states, original.states) && set.tiles.equals(original.tiles), name + ": the set has changed");
            h.assertTrue(stored ? BlockPos.betweenClosedStream(out, out.offset(last)).allMatch(rig.level::isEmptyBlock)
                    : BlockPos.betweenClosedStream(m.pos.offset(-1, -1, -1), m.pos.offset(size)).allMatch(rig.storage::isEmptyBlock),
                    name + ": something is left at the other end");
            if (!in) {
                h.assertTrue(surges(rig) == (index ? 5 : 0), name + ": surges lost or doubled");
                if (!index) said(h, rig.shop.machines.getFirst(), last, name);
            }
            crash.settled(name);
        }
        h.succeed();
    }
    /** What a player has set for single blocks of a set. */
    private static void said(Machine set, BlockPos block) {
        set.surges = 3;
        (set.boosts.size() > 1 ? set.boosts.getLast() : set.boost(set.pos.offset(block))).surges = 2;
        set.marks.set(Marks.side(block, Direction.UP), 0, 2);
    }
    private static void said(GameTestHelper h, Machine set, BlockPos block, String when) {
        h.assertTrue(set.surges == 3 && set.installed() == 5 && BoostTests.in(set, set.pos.offset(block)) == 2, when + ": surges in other blocks");
        h.assertTrue(set.marks.save().length == 1 && set.marks.names(2), when + ": forgot what comes out where");
    }

    /** It went home, says the index, but by the time that the chunk there was saved somebody else had built in it. He keeps that, the player has his surges, and the set waits for another bay. */
    @GameTest(template = "empty")
    public static void homeIsTaken(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9)), last = new BlockPos(1, 0, 0);
        var size = new Vec3i(2, 1, 1);
        for (int x = 0; x < 2; x++) rig.level.setBlockAndUpdate(out.east(x), Blocks.FURNACE.defaultBlockState());
        rig.ok(AreaMover.store(rig.core, rig.shop, new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.offset(last)), out), rig.owner));
        for (boolean inside : new boolean[] {false, true}) {
            crash.settled("Before");
            Machine set = rig.shop.machines.getFirst();
            said(set, last);
            Runnable oldHome = crash.place(rig.level, out, size), oldPlot = crash.place(rig.storage, set.pos.offset(-1, -1, -1), size.offset(2, 2, 2));
            crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, set, rig.owner)));
            oldHome.run();
            rig.level.setBlockAndUpdate(out, Blocks.OBSIDIAN.defaultBlockState());
            if (!inside) oldPlot.run();
            crash.restart();
            String name = "Inside " + inside;
            h.assertTrue(rig.shop.machines.isEmpty() && MachineRecovery.holds(rig.storage, set.id) && rig.level.getBlockState(out).is(Blocks.OBSIDIAN) && surges(rig) == 5, name + ": not held, or " + surges(rig) + " surges in the bag");
            crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), name + ": found no bay"));
            Machine back = rig.shop.machines.getFirst();
            h.assertTrue(back.id.equals(set.id) && back.installed() == 0 && surges(rig) == 5, name + ": " + back.installed() + " installed as well");
            h.assertTrue(Arrays.equals(back.marks.save(), set.marks.save()), name + ": forgot what comes out where");
            crash.settled(name);
            rig.level.removeBlock(out, false);
            rig.owner.getInventory().clearContent();
        }
        h.succeed();
    }

    /**
     * Cane above a set and a log in the chunk next to it, neither of them part of it. When it leaves, both go into the
     * index. So they are there or here, but never both, and never nowhere.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void whatGrewAroundIt(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9));
        Vec3i size = new Vec3i(1, 2, 1), around = size.offset(2, 2, 2), one = new Vec3i(1, 1, 1);
        rig.level.setBlockAndUpdate(out, Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) rig.level.getBlockEntity(out)).setItem(5, new ItemStack(Items.DIAMOND, 7));
        rig.level.setBlockAndUpdate(out.above(), Blocks.SAND.defaultBlockState());
        var original = Blueprint.capture(rig.level, out, size);
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.above()), out);
        Runnable store = () -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner));
        Runnable putBack = () -> rig.ok(AreaMover.putBack(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner));
        Function<BlockPos, Map<BlockPos, BlockState>> plants = corner -> Map.of(corner.above(2), Blocks.SUGAR_CANE.defaultBlockState(), corner.offset(-3, 1, 0), Blocks.BIRCH_LOG.defaultBlockState());
        Consumer<BlockPos> grow = corner -> plants.apply(corner).forEach((at, state) -> rig.storage.setBlock(at, state, Block.UPDATE_CLIENTS));
        var paid = Set.of(new GenericStack(AEItemKey.of(Items.SUGAR_CANE), 1), new GenericStack(AEItemKey.of(Items.BIRCH_LOG), 1));
        // Stored, put back, or put back and stored again.
        for (int way = 0; way < 3; way++) for (int mix = 0; mix < 32; mix++) {
            boolean index = (mix & 1) > 0, outside = (mix & 2) > 0, plot = (mix & 4) > 0, next = (mix & 8) > 0, core = (mix & 16) > 0;
            if (way == 0 && next != plot) continue; // By the time something has grown there, both have been saved.
            if (index && core) continue; // It cannot know better.
            String name = List.of("Store", "Put back", "Put back and store").get(way) + " with index " + index + ", outside " + outside + ", plot " + plot + ", next to it " + next + ", core " + core;
            if (rig.shop.machines.isEmpty() != (way == 0)) crash.move(way == 0 ? putBack : store);
            crash.settled(name + " before");
            rig.shop.remainders.clear();
            BlockPos before = way == 0 ? null : rig.shop.machines.getFirst().pos;
            if (before != null) grow.accept(before);
            Runnable oldIndex = crash.index(), oldHome = crash.place(rig.level, out, size);
            Runnable oldPlot = before == null ? null : crash.place(rig.storage, before.offset(-1, -1, -1), around), oldNext = before == null ? null : crash.place(rig.storage, before.offset(-3, 1, 0), one);
            if (way > 0) {
                crash.move(putBack);
                h.assertTrue(RealSite.cleared(rig.storage, before) && Set.copyOf(rig.shop.remainders).equals(paid), name + ": not collected, but " + rig.shop.remainders);
            }
            if (way != 1) crash.move(store);
            BlockPos after = way == 1 ? null : rig.shop.machines.getFirst().pos;
            if (way == 0) {
                oldPlot = crash.nothing(rig.storage, after.offset(-1, -1, -1), around);
                oldNext = crash.nothing(rig.storage, after.offset(-3, 1, 0), one);
                grow.accept(after);
            }
            Runnable newCore = crash.core();
            if (!index) oldIndex.run();
            if (core) newCore.run();
            if (!outside) oldHome.run();
            if (!plot) oldPlot.run();
            if (!next) oldNext.run();
            crash.restart();
            rig.core.room();
            BlockPos at = index ? after : before;
            h.assertTrue(rig.shop.machines.size() == (at == null ? 0 : 1), name + ": wrong index");
            var set = Blueprint.capture(at == null ? rig.level : rig.storage, at == null ? out : at, size);
            h.assertTrue(Arrays.equals(set.states, original.states) && set.tiles.equals(original.tiles), name + ": the set has changed");
            // What has grown since it was stored is as new as the plot. If the set goes home as it is now, that belongs to the network.
            boolean stands = way == 0 ? index && plot : !index, given = way == 0 ? !index && outside && plot : index;
            h.assertTrue(rig.shop.remainders.size() == (given ? 2 : 0) && (!given || Set.copyOf(rig.shop.remainders).equals(paid)), name + ": collected " + rig.shop.remainders);
            if (at != null) plants.apply(at).forEach((pos, state) -> h.assertTrue(stands ? rig.storage.getBlockState(pos) == state : rig.storage.isEmptyBlock(pos), name + ": " + rig.storage.getBlockState(pos) + " instead of " + (stands ? state : "nothing")));
            for (BlockPos ground : Arrays.asList(before, after)) if (ground != null && !ground.equals(at)) h.assertTrue(RealSite.cleared(rig.storage, ground), name + ": something is left in the rooms");
            if (core) {
                // It works on, the same as had grown there comes out of a machine, and only the core gets saved before the power fails again. That stays, whatever has been settled before.
                Runnable repaired = crash.index();
                rig.shop.remainders.clear();
                rig.shop.remainders.addAll(paid);
                rig.core.changed();
                Runnable later = crash.core();
                repaired.run();
                later.run();
                crash.restart();
                rig.core.room();
                h.assertTrue(Set.copyOf(rig.shop.remainders).equals(paid), name + ": what waits by now went with the crop, but for " + rig.shop.remainders);
            }
            crash.settled(name);
        }
        h.succeed();
    }

    /**
     * What had grown above a set is counted when that leaves, and taken back along with the move if the core had seen it. But only once: the power may fail again while the
     * record is still there, because no start has found everything in order yet, or because there is another one that nobody can read. By then the core has seen other moves.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aCropIsTakenBackOnce(GameTestHelper h) throws IOException {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9));
        Vec3i around = new Vec3i(3, 4, 3);
        rig.level.setBlockAndUpdate(out, Blocks.BARREL.defaultBlockState());
        rig.level.setBlockAndUpdate(out.above(), Blocks.SAND.defaultBlockState());
        crash.move(() -> rig.ok(AreaMover.store(rig.core, rig.shop, new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.above()), out), rig.owner)));
        Machine set = rig.shop.machines.getFirst();
        BlockPos above = set.pos.above(2);
        var cane = AEItemKey.of(Items.SUGAR_CANE);
        LongSupplier waiting = () -> rig.shop.remainders.stream().filter(stack -> stack.what().equals(cane)).mapToLong(GenericStack::amount).sum();
        Path torn = crash.folder.resolve("0.nbt");
        for (int mix = 0; mix < 4; mix++) {
            boolean counted = (mix & 1) > 0, unreadable = (mix & 2) > 0;
            String name = "Core has counted it " + counted + ", another record is torn " + unreadable;
            crash.settled(name + " before");
            rig.shop.remainders.clear();
            rig.storage.setBlock(above, Blocks.SUGAR_CANE.defaultBlockState(), Block.UPDATE_CLIENTS);
            Runnable oldIndex = crash.index(), oldCore = crash.core(), oldPlot = crash.place(rig.storage, set.pos.offset(-1, -1, -1), around);
            crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, set, rig.owner)));
            h.assertTrue(waiting.getAsLong() == 1, name + ": not collected, but " + rig.shop.remainders);
            Runnable newCore = crash.core();
            oldIndex.run();
            (counted ? newCore : oldCore).run();
            oldPlot.run();
            crash.restart();
            rig.core.room();
            h.assertTrue(waiting.getAsLong() == 0 && rig.shop.machines.equals(List.of(set)) && rig.storage.getBlockState(above).is(Blocks.SUGAR_CANE),
                    name + ": not taken back, but " + rig.shop.remainders);
            if (unreadable) {
                Files.write(torn, new byte[] {1, 2, 3});
                crash.index().run(); // The server stops and starts as it should.
                crash.restart();
            }
            // It works on, but the network has no room for what it makes. Then the power fails, and only the core has been saved since.
            crash.barrel(Items.APPLE);
            crash.move(() -> rig.ok(MachineMover.upload(rig.core, rig.shop, rig.owner)));
            Runnable index = crash.index();
            rig.shop.giveBack(cane, 5);
            rig.core.changed();
            Runnable core = crash.core();
            index.run();
            core.run();
            crash.restart();
            rig.core.room();
            h.assertTrue(waiting.getAsLong() == 5, name + ": it has made five pieces since, but " + waiting.getAsLong() + " wait");
            Files.deleteIfExists(torn);
            crash.settled(name);
            crash.move(() -> rig.ok(MachineMover.withdraw(rig.core, rig.shop, rig.shop.machines.getLast(), rig.owner)));
            crash.clear();
        }
        h.succeed();
    }

    /**
     * What flowers drop when they make way for a set is saved with the entities, right after the blocks. So a crash can cost them, but there must
     * never be more of them than before, and the set has to come back even where they are standing again.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void amongFlowers(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9)), high = out.offset(1, 1, 0);
        Vec3i size = new Vec3i(2, 1, 1), meadow = new Vec3i(2, 2, 1); // The sunflower is higher than the set.
        for (BlockPos pos : List.of(out, out.east())) rig.level.setBlockAndUpdate(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        rig.level.setBlockAndUpdate(out, Blocks.FURNACE.defaultBlockState());
        rig.level.setBlockAndUpdate(out.east(), Blocks.BARREL.defaultBlockState());
        var original = Blueprint.capture(rig.level, out, size);
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.east()), out);
        for (int mix = 0; mix < 12; mix++) {
            boolean index = (mix & 1) > 0, inside = (mix & 2) > 0, outside = mix >= 4, lying = mix >= 8;
            String name = "Index " + index + ", inside " + inside + ", outside " + outside + ", what lies there " + lying;
            if (rig.shop.machines.isEmpty()) crash.move(() -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner)));
            crash.settled(name + " before");
            rig.level.setBlockAndUpdate(out, Blocks.DANDELION.defaultBlockState());
            DoublePlantBlock.placeAt(rig.level, Blocks.SUNFLOWER.defaultBlockState(), out.east(), Block.UPDATE_ALL);
            Machine set = rig.shop.machines.getFirst();
            Runnable oldIndex = crash.index(), oldHome = crash.place(rig.level, out, meadow), oldPlot = crash.place(rig.storage, set.pos.offset(-1, -1, -1), size.offset(2, 2, 2));
            crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, set, rig.owner)));
            if (!index) oldIndex.run();
            if (!inside) oldPlot.run();
            if (!outside) oldHome.run();
            if (!lying) RealSite.drops(rig.level, out, size).forEach(ItemEntity::discard);
            crash.restart();
            h.assertTrue(rig.shop.machines.size() == (index ? 0 : 1) && !MachineRecovery.holds(rig.storage, set.id), name + ": the set is in the wrong place");
            var now = Blueprint.capture(index ? rig.level : rig.storage, index ? out : set.pos, size);
            h.assertTrue(Arrays.equals(now.states, original.states) && now.tiles.equals(original.tiles), name + ": the set has changed");
            var flowers = RealSite.lying(rig.level, out, size);
            boolean stand = !index && !outside;
            for (BlockPos pos : List.of(out, out.east(), high)) {
                BlockState state = rig.level.getBlockState(pos);
                h.assertTrue((state.getBlock() == (pos == out ? Blocks.DANDELION : Blocks.SUNFLOWER)) == stand, name + ": " + state);
                if (stand && pos != high) flowers.merge(state.getBlock().asItem(), 1, Integer::sum);
            }
            h.assertTrue(flowers.equals(stand || lying ? Map.of(Items.DANDELION, 1, Items.SUNFLOWER, 1) : Map.of()), name + ": " + flowers);
            crash.settled(name);
            RealSite.drops(rig.level, out, size).forEach(ItemEntity::discard);
            if (stand) for (BlockPos pos : List.of(high, out.east(), out)) rig.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        h.succeed();
    }

    /** Whatever is taken out of a box one by one is a single record, however many machines there are. */
    @GameTest(template = "empty")
    public static void manyAtOnce(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9));
        for (int i = 0; i < 4; i++) {
            rig.level.setBlockAndUpdate(out.offset(i, 0, 0), Blocks.FURNACE.defaultBlockState());
            ((FurnaceBlockEntity) rig.level.getBlockEntity(out.offset(i, 0, 0))).setItem(0, new ItemStack(Items.IRON_ORE, i + 1));
        }
        var row = new Vec3i(4, 1, 1);
        var original = Blueprint.capture(rig.level, out, row);
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.offset(3, 0, 0)), out);
        for (boolean index : new boolean[] {false, true}) {
            Runnable oldIndex = crash.index(), oldHome = crash.place(rig.level, out, row);
            crash.move(() -> rig.ok(AreaMover.storeEach(rig.core, rig.shop, selection, rig.owner)));
            var machines = List.copyOf(rig.shop.machines);
            h.assertTrue(machines.size() == 4 && Crash.files(crash.folder).size() == 1, machines.size() + " machines in " + Crash.files(crash.folder).size() + " files");
            if (index) {
                oldHome.run();
                for (Machine m : machines) crash.nothing(rig.storage, m.pos.offset(-1, -1, -1), SLOT).run();
            } else oldIndex.run();
            crash.restart();
            var home = Blueprint.capture(rig.level, out, row);
            h.assertTrue(rig.shop.machines.size() == (index ? 4 : 0) && (index ? Arrays.stream(home.states).allMatch(BlockState::isAir)
                    : Arrays.equals(home.states, original.states) && home.tiles.equals(original.tiles)), "Outside is wrong with index " + index);
            for (int i = 0; i < 4; i++) {
                BlockPos bay = machines.get(i).pos;
                h.assertTrue(index ? rig.storage.getBlockEntity(bay) instanceof FurnaceBlockEntity furnace && furnace.getItem(0).getCount() == i + 1
                        : empty(rig.storage, bay), "Bay " + i + " is wrong with index " + index);
            }
            crash.settled("Index " + index);
        }
        h.succeed();
    }

    /** What AreaMover does, but without its questions and to a place of our choice. */
    private static void carry(Room room, Workshop shop, ServerLevel home, Machine set, BlockPos out, BlockPos in) {
        boolean store = shop.machines.isEmpty();
        ServerLevel rooms = Machine.level(home), from = store ? home : rooms, to = store ? rooms : home;
        BlockPos start = store ? out : in, end = store ? in : out;
        var blocks = Blueprint.capture(from, start, set.area.size());
        try (var step = MoveJournal.begin(home.getServer(), new MoveJournal.Move(room, shop, set,
                GlobalPos.of(from.dimension(), start), GlobalPos.of(to.dimension(), end), blocks))) {
            var error = blocks.lift(from, start);
            if (error == null) error = blocks.place(to, end);
            if (error != null) throw new IllegalStateException(error.toString());
            if (store) shop.machines.add(set);
            else shop.machines.remove(set);
            step.done();
        }
        blocks.announce(from, start, false);
        blocks.announce(to, end, true);
    }

    /** After a normal stop everything agrees, and no chunk gets loaded just to find that out. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void loadsNothingWithoutNeed(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        var size = new Vec3i(4, 1, 1);
        BlockPos out = new BlockPos(plot + 14, 100, 5_000_000), in = new BlockPos(plot + 14, 100, 6_000_000);
        rig.level.setBlockAndUpdate(out, Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) rig.level.getBlockEntity(out)).setItem(5, new ItemStack(Items.DIAMOND, 7));
        rig.level.setBlockAndUpdate(out.offset(3, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.BARREL),
                new Area(size, 1, GlobalPos.of(rig.level.dimension(), out), BlockPos.ZERO));
        // The core keeps its rooms loaded, so it is about the chunks outside. They are out of sight some time before they are saved.
        var source = rig.level.getChunkSource();
        Runnable unloaded = () -> {
            for (int x : new int[] {0, 3}) {
                var chunk = new ChunkPos(out.offset(x, 0, 0));
                h.assertTrue(source.getChunkNow(chunk.x, chunk.z) == null && source.chunkMap.read(chunk).join()
                        .filter(saved -> MoveJournal.seen(saved).contains(Collections.max(crash.own))).isPresent(), chunk + " is loaded, or not saved yet");
            }
        };
        var old = new Runnable[1];
        crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        h.startSequence().thenWaitUntil(unloaded).thenExecute(() -> {
            crash.settled("Normal start");
            unloaded.run();
            old[0] = crash.index();
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        }).thenWaitUntil(unloaded).thenExecute(() -> {
            // This time the index has not seen it, and only the files of those chunks tell what is standing there.
            old[0].run();
            crash.restart();
            h.assertTrue(rig.shop.machines.size() == 1 && crash.barrel(rig.storage, in, Items.DIAMOND)
                    && rig.storage.getBlockState(in.offset(3, 0, 0)).is(Blocks.OAK_PLANKS)
                    && rig.level.isEmptyBlock(out) && rig.level.isEmptyBlock(out.offset(3, 0, 0)), "Not taken back");
            crash.settled("Taken back");
        }).thenSucceed();
    }

    /**
     * Vanilla also saves players without the world. Once one of them has used the rooms, the index and everybody else who
     * did must not stay behind, but on a big server there is no time for the whole world. On its own, because it saves that
     * in the middle of a tick, too.
     */
    @GameTest(template = "empty", batch = "saving")
    public static void indexIsSavedWithItsUsers(GameTestHelper h) throws IOException {
        var rig = new Rig(h);
        var store = RoomStore.get(rig.level);
        PlayerList list = rig.level.getServer().getPlayerList();
        ServerPlayer idle = rig.online("idle"), mover = rig.online("mover"), user = rig.online("user");
        user.getInventory().add(new ItemStack(Items.DIAMOND, 7));
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, list, "players");
        players.addAll(List.of(idle, mover, user));
        var saves = new int[1];
        Consumer<LevelEvent.Save> count = event -> { if (event.getLevel() == rig.level) saves[0]++; };
        NeoForge.EVENT_BUS.addListener(LevelEvent.Save.class, count);
        try {
            var core = rig.place(rig.top.offset(4, -1, 0), mover);
            var shop = new Workshop("Mover");
            core.room().workshops.add(shop);
            rig.level.setBlockAndUpdate(core.getBlockPos().above(), Blocks.BARREL.defaultBlockState());
            list.remove(idle);
            h.assertTrue(store.isDirty(), "Saved for somebody who has touched nothing");
            // Patterns and cards go straight into the index, so having the screen open is enough.
            user.containerMenu = rig.place(rig.top.offset(0, -1, 4), user).createMenu(1, user.getInventory(), user);
            user.containerMenu.broadcastChanges();
            rig.ok(MachineMover.upload(core, shop, mover));
            list.remove(mover);
            IOUtilities.waitUntilIOWorkerComplete();
            Path world = rig.level.getServer().getWorldPath(LevelResource.ROOT);
            Path index = world.resolve("data/appliedworkshops_rooms.dat"), bag = world.resolve("playerdata/" + user.getStringUUID() + ".dat");
            h.assertTrue(!store.isDirty() && NbtIo.readCompressed(index, NbtAccounter.unlimitedHeap()).toString()
                    .contains(NbtUtils.createUUID(shop.machines.getFirst().id).toString()), "The index is out of date");
            h.assertTrue(Files.exists(bag) && NbtIo.readCompressed(bag, NbtAccounter.unlimitedHeap())
                    .getList("Inventory", Tag.TAG_COMPOUND).size() == 1, "The index has seen the user, but his bag is out of date");
            user.containerMenu.broadcastChanges();
            store.setDirty();
            list.saveAll(); // What /reload does, and a server that stops.
            h.assertTrue(!store.isDirty() && store.users.isEmpty(), "Players saved without the index");
            h.assertTrue(saves[0] == 0, "Saved the whole world");
            user.containerMenu.broadcastChanges();
            rig.level.getServer().saveEverything(true, false, false);
            h.assertTrue(saves[0] == 1, "An ordinary save was doubled");
        } finally {
            NeoForge.EVENT_BUS.unregister(count);
            for (var player : List.of(idle, mover, user)) if (players.contains(player)) list.remove(player);
        }
        h.succeed();
    }

    /** Four chunks at either end, each of them from before or after the move. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void setAcrossChunks(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        var size = new Vec3i(4, 2, 4);
        BlockPos out = new BlockPos(plot + 14, 100, 2_000_014), in = new BlockPos(plot + 14, 100, 3_000_014);
        for (int i = 0; i < 4; i++) {
            BlockPos chest = out.offset(3 * (i % 2), 0, 3 * (i / 2));
            rig.level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            ((ChestBlockEntity) rig.level.getBlockEntity(chest)).setItem(i, new ItemStack(Items.DIAMOND, i + 1));
            rig.level.setBlockAndUpdate(out.offset(i, 1, i), Blocks.OAK_PLANKS.defaultBlockState());
        }
        var original = Blueprint.capture(rig.level, out, size);
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.CHEST),
                new Area(size, 2, GlobalPos.of(rig.level.dimension(), out), BlockPos.ZERO));
        var random = new Random(24);
        for (int mix = 0; mix < 60; mix++) {
            int bits = mix < 4 ? new int[] {0, 1, 510, 511}[mix] : random.nextInt(512);
            boolean store = mix % 2 == 0, inside = store == (bits & 1) > 0;
            String name = (store ? "Store" : "Put back") + " with files " + Integer.toBinaryString(bits);
            if (rig.shop.machines.isEmpty() != store) crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
            crash.settled(name + " before");
            var parts = new ArrayList<Runnable>();
            Runnable index = crash.index();
            for (BlockPos end : List.of(out, in)) for (int i = 0; i < 4; i++) {
                parts.add(crash.place(end == out ? rig.level : rig.storage, end.offset(2 * (i % 2), 0, 2 * (i / 2)), new Vec3i(2, 2, 2)));
            }
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
            for (int i = 0; i < 8; i++) if ((bits & 2 << i) == 0) parts.get(i).run();
            if ((bits & 1) == 0) index.run();
            crash.restart();
            h.assertTrue(rig.shop.machines.size() == (inside ? 1 : 0), name + ": wrong index");
            var set = Blueprint.capture(inside ? rig.storage : rig.level, inside ? in : out, size);
            h.assertTrue(Arrays.equals(set.states, original.states) && set.tiles.equals(original.tiles), name + ": the set has changed");
            h.assertTrue(BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(3, 1, 3)).allMatch(at ->
                    (inside ? rig.level : rig.storage).isEmptyBlock((inside ? out : in).offset(at))), name + ": something is left at the other end");
            crash.settled(name);
        }
        h.succeed();
    }

    /**
     * A set was put back, but in the world as it was saved, something else stood there. So it waits for a bay, and keeps what the player has said about its sides.
     * That is not for the next one in this place, which only looks the same.
     */
    @GameTest(template = "empty")
    public static void marksOfOneWithoutAPlace(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        BlockPos out = h.absolutePos(new BlockPos(8, 2, 9));
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.east()), out);
        Runnable build = () -> BlockPos.betweenClosed(out, out.east()).forEach(pos -> rig.level.setBlockAndUpdate(pos, Blocks.FURNACE.defaultBlockState())),
                store = () -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner));
        build.run();
        crash.move(store);
        Machine set = rig.shop.machines.getFirst();
        set.marks.set(Marks.side(BlockPos.ZERO, Direction.UP), 0, 1);
        int[] said = set.marks.save();
        rig.level.setBlockAndUpdate(out.east(), Blocks.OBSIDIAN.defaultBlockState());
        Runnable oldHome = crash.place(rig.level, out, new Vec3i(2, 1, 1));
        rig.level.removeBlock(out.east(), false);
        crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, set, rig.owner)));
        oldHome.run();
        crash.restart();
        h.assertTrue(MachineRecovery.holds(rig.storage, set.id), "Not kept");
        crash.settled("Kept");
        crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "The set found no bay"));
        h.assertTrue(Arrays.equals(rig.shop.machines.getFirst().marks.save(), said), "It has lost its marks");
        build.run();
        crash.move(store);
        h.assertTrue(rig.shop.machines.size() == 2 && rig.shop.machines.getLast().marks.isEmpty(), "The next one has got its marks: " + Arrays.toString(rig.shop.machines.getLast().marks.save()));
        h.succeed();
    }

    /** The power fails again while the server still puts things right. See below. */
    @GameTest(template = "empty")
    public static void putBackAndCutOffTwice(GameTestHelper h) { cutOffTwice(h, false); }
    @GameTest(template = "empty")
    public static void storedAndCutOffTwice(GameTestHelper h) { cutOffTwice(h, true); }

    /**
     * Something is in the way in one of the two chunks outside, so the set is kept until there is a bay. When just that has reached the disk, the
     * half of it in the other chunk is still there at the next start. It has to go, or there would be one and a half of them. And that chunk has to
     * reach the disk before the one with the number that says all is done.
     */
    private static void cutOffTwice(GameTestHelper h, boolean store) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        Vec3i size = new Vec3i(4, 1, 1), half = new Vec3i(2, 1, 1);
        BlockPos out = new BlockPos(plot + 14, 100, 4_000_000), in = new BlockPos(plot + 14, 100, 5_000_000);
        for (int i = 0; i < 4; i++) rig.level.setBlockAndUpdate(out.east(i), Blocks.BARREL.defaultBlockState());
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.BARREL), new Area(size, 1, GlobalPos.of(rig.level.dimension(), out), BlockPos.ZERO));
        Runnable move = () -> crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in)), index, near, far;
        if (store) {
            index = crash.index();
            far = crash.place(rig.level, out.east(2), half);
            move.run();
            rig.level.setBlockAndUpdate(out, Blocks.OBSIDIAN.defaultBlockState());
            near = crash.place(rig.level, out, half);
        } else {
            move.run();
            crash.settled("Before");
            rig.level.setBlockAndUpdate(out, Blocks.OBSIDIAN.defaultBlockState());
            near = crash.place(rig.level, out, half);
            rig.level.removeBlock(out, false);
            move.run();
            index = crash.index();
            far = crash.place(rig.level, out.east(2), half);
        }
        for (int time = 1; time < 3; time++) {
            index.run();
            near.run();
            far.run();
            var saved = saves(crash);
            h.assertTrue(!saved.isEmpty() && saved.getFirst().equals(new ChunkPos(out.east(2))) && saved.contains(new ChunkPos(out)), "At start " + time + " the chunk of the half is not saved before the other one, but " + saved);
            h.assertTrue(MachineRecovery.holds(rig.storage, machine.id) && rig.shop.machines.isEmpty() && rig.level.getBlockState(out).is(Blocks.OBSIDIAN), "Not kept at start " + time);
            for (int x = 1; x < 4; x++) h.assertTrue(rig.level.isEmptyBlock(out.east(x)), "At start " + time + " block " + x + " of it is out there as well");
        }
        crash.settled("Kept");
        crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "The set found no bay"));
        h.assertTrue(Blueprint.capture(rig.storage, rig.shop.machines.getFirst().pos, size).tiles.size() == 4, "Not all of it came in");
        h.succeed();
    }

    /**
     * The set went out, and in again, which gives it another id. The index only knows that it went out, but something is in the way there, so the set is kept.
     * Then the power fails again, and what is on disk now only shows how it went out. It must not be put down or kept a second time because of that.
     */
    @GameTest(template = "empty")
    public static void keptUnderItsNewId(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        // Above the barriers around the test, in the last row of one chunk and the first of the next.
        BlockPos corner = h.absolutePos(new BlockPos(1, 32, 9)), out = corner.east(Math.floorMod(15 - corner.getX(), 16)), one = new BlockPos(-1, -1, -1);
        var selection = new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.east()), out);
        Vec3i around = new Vec3i(4, 3, 3);
        Runnable store = () -> crash.move(() -> rig.ok(AreaMover.store(rig.core, rig.shop, selection, rig.owner)));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(Awake.running(rig.level, selection.box()), "Still asleep")).thenExecute(() -> {
            BlockPos.betweenClosed(out, out.east()).forEach(pos -> rig.level.setBlockAndUpdate(pos, Blocks.FURNACE.defaultBlockState()));
            store.run();
            crash.settled("Before");
            Machine first = rig.shop.machines.getFirst();
            rig.level.setBlockAndUpdate(out, Blocks.OBSIDIAN.defaultBlockState());
            Runnable near = crash.place(rig.level, out, ONE);
            rig.level.removeBlock(out, false);
            crash.move(() -> rig.ok(AreaMover.putBack(rig.core, rig.shop, first, rig.owner)));
            Runnable index = crash.index(), plot = crash.place(rig.storage, first.pos.offset(one), around);
            store.run();
            Machine second = rig.shop.machines.getFirst();
            index.run();
            crash.nothing(rig.storage, second.pos.offset(one), around).run();
            plot.run();
            for (int time = 1; time < 3; time++) {
                near.run(); // The second time, only this chunk has not reached the disk.
                crash.restart();
                h.assertTrue(rig.shop.machines.isEmpty() && MachineRecovery.holds(rig.storage, second.id), "Not kept at start " + time);
                h.assertTrue(!MachineRecovery.holds(rig.storage, first.id) && rig.level.getBlockState(out).is(Blocks.OBSIDIAN) && rig.level.isEmptyBlock(out.east()), "At start " + time + " there is another one");
            }
            crash.settled("Kept");
            crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "The set found no bay"));
            h.assertTrue(rig.shop.machines.size() == 1, "There are " + rig.shop.machines.size() + " of them");
            rig.level.removeBlock(out, false);
        }).thenSucceed();
    }

    /**
     * The index never heard that it was stored, so it goes home with all that it has got meanwhile. That is only in the rooms, so there it has to stay
     * until it is on disk at home. And that has to be at once: a server that went down may well go down again before it saves its chunks.
     */
    @GameTest(template = "empty")
    public static void homeBeforeItLeavesTheRooms(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        BlockPos out = new BlockPos(plot + 4, 100, 6_000_000), in = new BlockPos(plot + 4, 100, 7_000_000);
        rig.level.setBlockAndUpdate(out, Blocks.BARREL.defaultBlockState());
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.BARREL), new Area(ONE, 1, GlobalPos.of(rig.level.dimension(), out), BlockPos.ZERO));
        Runnable index = crash.index();
        crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        ((BarrelBlockEntity) rig.storage.getBlockEntity(in)).setItem(5, new ItemStack(Items.DIAMOND, 7));
        index.run();
        var saved = saves(crash);
        h.assertTrue(rig.shop.machines.isEmpty() && crash.barrel(rig.level, out, Items.DIAMOND), "Not at home as it is now");
        int home = saved.indexOf(new ChunkPos(out)), rooms = saved.indexOf(new ChunkPos(in));
        h.assertTrue(home >= 0 && home < rooms, "Saved at home as number " + home + ", and gone from the rooms as number " + rooms);
        crash.settled("Home");
        h.succeed();
    }

    /** Which chunks the next start saves, in this order. */
    static List<ChunkPos> saves(Crash crash) {
        var saved = new ArrayList<ChunkPos>();
        Consumer<ChunkDataEvent.Save> listener = event -> saved.add(event.getChunk().getPos());
        NeoForge.EVENT_BUS.addListener(listener);
        crash.restart();
        NeoForge.EVENT_BUS.unregister(listener);
        return saved;
    }

    /** The level still knows the pipes of a set that cannot return. It has to forget them, and to save that, or nobody could lay any there. */
    @GameTest(template = "empty")
    public static void pipesThatCannotReturn(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        ServerLevel nether = rig.level.getServer().getLevel(Level.NETHER);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        var size = new Vec3i(4, 2, 2);
        BlockPos out = new BlockPos(plot + 14, 200, 2_000_000), in = new BlockPos(plot + 14, 100, 7_000_000);
        rig.owner.setServerLevel(nether);
        var site = new Stay(rig, nether, out, size);
        var lines = List.of(new Lines.Industrial(site), new Lines.Conduits(site));
        for (int z = 0; z < 2; z++) for (int x = 0; x < 4; x++) lines.get(z).lay(new BlockPos(x, 0, z), "fluid");
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.HOPPER),
                new Area(size, 1, GlobalPos.of(nether.dimension(), out), BlockPos.ZERO));
        Runnable oldIndex = crash.index();
        crash.move(() -> carry(rig.room, rig.shop, nether, machine, out, in));
        rig.storage.setBlockAndUpdate(in.above(), Blocks.BARREL.defaultBlockState()); // Some machines build something themselves.
        // As if the level had been saved before that, and not since.
        for (int z = 0; z < 2; z++) for (int x = 0; x < 4; x++) lines.get(z).haunt(new BlockPos(x, 0, z), "fluid");
        oldIndex.run();
        nether.setBlockAndUpdate(out, Blocks.OBSIDIAN.defaultBlockState());
        crash.restart();
        h.assertTrue(MachineRecovery.holds(rig.storage, machine.id) && nether.getBlockState(out).is(Blocks.OBSIDIAN)
                && BlockPos.betweenClosedStream(out.east(), out.offset(3, 0, 1)).allMatch(nether::isEmptyBlock), "Not kept");
        h.assertTrue(!nether.getDataStorage().get(new SavedData.Factory<SavedData>(() -> null, (tag, lookup) -> null), "modern_industrialization_pipe_networks").isDirty(), "Not saved");
        for (int z = 0; z < 2; z++) for (int x = 1; x < 4; x++) {
            h.assertTrue(!lines.get(z).ghost(nether, out.offset(x, 0, z), "fluid"), "A ghost at " + x + " in line " + z);
            lines.get(z).lay(new BlockPos(x, 0, z), "fluid");
        }
        crash.settled("Kept");
        crash.move(() -> h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room), "The set found no bay"));
        h.assertTrue(rig.storage.getBlockState(rig.shop.machines.getFirst().pos.above()).is(Blocks.BARREL), "The barrel is lost");
        h.succeed();
    }

    /** When the server starts, nobody has loaded the chunk next door. A set that returns has to find what it was connected to there. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void connectedToTheNextChunk(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        var size = new Vec3i(1, 1, 3);
        BlockPos out = new BlockPos(plot + 15, 100, 8_000_000), in = new BlockPos(plot + 15, 100, 9_000_000);
        var site = new Stay(rig, rig.level, out, size);
        var lines = List.of(new Lines.Industrial(site), new Lines.Conduits(site), new Lines.Industrial(site));
        for (int z = 0; z < 3; z++) {
            lines.get(z).battery(new BlockPos(1, 0, z), Direction.WEST);
            lines.get(z).lay(new BlockPos(0, 0, z), "energy");
        }
        lines.get(2).cut(new BlockPos(0, 0, 2), Direction.EAST, "energy"); // By the player, so that has to stay as well.
        var first = Blueprint.capture(rig.level, out, size);
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(Items.HOPPER),
                new Area(size, 1, GlobalPos.of(rig.level.dimension(), out), BlockPos.ZERO));
        Runnable oldIndex = crash.index();
        crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        h.startSequence().thenIdle(20).thenWaitUntil(() -> {
            var next = new ChunkPos(out.east());
            h.assertTrue(rig.level.getChunkSource().getChunkNow(next.x, next.z) == null, "Still loaded");
        }).thenExecute(() -> {
            oldIndex.run();
            crash.restart();
            site.same(first, Blueprint.capture(rig.level, out, size), "Back home");
            crash.settled("Back home");
        }).thenWaitUntil(() -> {
            // Vanilla can never stop while it generates chunks again that it was just about to unload.
            for (var end : Map.of(rig.level, out, rig.storage, in).entrySet()) ChunkPos.rangeClosed(new ChunkPos(end.getValue()), 1)
                    .forEach(at -> h.assertTrue(end.getKey().getChunkSource().getChunkNow(at.x, at.z) != null, "Still generating " + at));
            var next = new ChunkPos(out.east());
            ChunkPos.rangeClosed(new ChunkPos(next.x, next.z - 1), 1).forEach(at -> h.assertTrue(rig.level.getChunkSource().getChunkNow(at.x, at.z) != null, "Still generating " + at));
        }).thenSucceed();
    }

    /** Mekanism's own file is as old as the index and names every structure anew when it forms. What is inside has to survive that. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void mekanismTank(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new Crash(rig);
        int plot = 1_000_000 + 64 * (int) (System.nanoTime() / 1000 % 100_000);
        var size = new Vec3i(3, 3, 3);
        BlockPos out = rig.top.offset(-4, 1, -4), in = new BlockPos(plot + 15, 100, 4_000_015), valve = new BlockPos(1, 1, 0);
        for (LevelChunk chunk : MoveJournal.chunks(rig.storage, in, size)) rig.storage.setChunkForced(chunk.getPos().x, chunk.getPos().z, true);
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 2, 2, 2)) {
            if (at.equals(new BlockPos(1, 1, 1))) continue;
            rig.level.setBlockAndUpdate(out.offset(at), (at.equals(valve) ? MekanismBlocks.DYNAMIC_VALVE : MekanismBlocks.DYNAMIC_TANK).defaultState());
        }
        var machine = new Machine(UUID.randomUUID(), in, Direction.NORTH, new ItemStack(MekanismBlocks.DYNAMIC_VALVE),
                new Area(size, 1, GlobalPos.of(rig.level.dimension(), out), valve));
        Supplier<TileEntityDynamicTank> tank = () -> (TileEntityDynamicTank) (rig.shop.machines.isEmpty()
                ? rig.level.getBlockEntity(out.offset(valve)) : rig.storage.getBlockEntity(in.offset(valve)));
        Runnable full = () -> {
            h.assertTrue(tank.get().getMultiblock().isFormed() && tank.get().getCacheID() != null, "Tank not formed yet");
            long amount = tank.get().getMultiblock().getChemicalTank().getStored();
            h.assertTrue(amount == 12_345, "Tank holds " + amount);
        };
        var index = new Runnable[1];
        var before = new UUID[1];
        var saved = new Object() { MultiblockCache<TankMultiblockData> old; Runnable outside, inside; };
        Runnable remember = () -> {
            crash.settled("Before");
            index[0] = crash.index();
            before[0] = tank.get().getCacheID();
            var tag = new CompoundTag();
            tank.get().getManager().getCache(before[0]).save(rig.level.registryAccess(), tag);
            saved.old = tank.get().getManager().createCache();
            saved.old.load(rig.level.registryAccess(), tag);
        };
        /** Mekanism's file as an autosave before or after the move would have left it. */
        BiConsumer<UUID, Boolean> file = (now, old) -> {
            var manager = tank.get().getManager();
            manager.replaceCaches(Set.of(now, before[0]), old ? before[0] : UUID.randomUUID(), old ? saved.old : manager.createCache());
        };
        h.startSequence().thenWaitUntil(() -> h.assertTrue(tank.get().getMultiblock().isFormed(), "Tank not formed")).thenExecute(() ->
                tank.get().getMultiblock().getChemicalTank().insert(MekanismChemicals.HYDROGEN.asStack(12_345), Action.EXECUTE, AutomationType.INTERNAL)
        ).thenIdle(5).thenExecute(() -> {
            full.run();
            remember.run();
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        }).thenIdle(40).thenExecute(() -> {
            // Only the chunks know that it is in the rooms. Mekanism still knows it by the name it had outside.
            full.run();
            h.assertTrue(!before[0].equals(tank.get().getCacheID()), "Mekanism no longer renames its structures");
            file.accept(tank.get().getCacheID(), true);
            index[0].run();
            crash.restart();
            h.assertTrue(rig.shop.machines.isEmpty() && rig.storage.isEmptyBlock(in), "Still in the rooms");
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            // The index is written last. If the power fails before that, Mekanism only knows the name it had in the rooms.
            remember.run();
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            h.assertTrue(tank.get().getManager().getCache(before[0]) == null, "Mekanism keeps the old name as well");
            index[0].run();
            crash.restart();
            h.assertTrue(rig.shop.machines.isEmpty() && rig.storage.isEmptyBlock(in), "Still in the rooms");
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            // Again, but this time the structure had formed after the last autosave, so nobody knows either name.
            remember.run();
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            file.accept(tank.get().getCacheID(), false);
            index[0].run();
            crash.restart();
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            // The other way round: the index and Mekanism know that it has moved, the chunks do not.
            remember.run();
            saved.outside = crash.place(rig.level, out, size);
            saved.inside = crash.nothing(rig.storage, in, size);
            crash.move(() -> carry(rig.room, rig.shop, rig.level, machine, out, in));
        }).thenIdle(40).thenExecute(() -> {
            full.run();
            saved.outside.run();
            saved.inside.run();
            crash.restart();
            h.assertTrue(rig.level.isEmptyBlock(out), "Still outside");
        }).thenIdle(40).thenExecute(full).thenSucceed();
    }

    /** Hammers and the like dig on when they see the event. Without a tool in the hand they have nothing to dig with. */
    @GameTest(template = "empty")
    public static void asksWithAnEmptyHand(GameTestHelper h) {
        var rig = new Rig(h);
        ItemStack cargo = rig.barrel(), pick = new ItemStack(Items.DIAMOND_PICKAXE);
        pick.setDamageValue(7);
        rig.owner.getInventory().selected = 3;
        rig.owner.setItemInHand(InteractionHand.MAIN_HAND, pick);
        var seen = new ArrayList<ItemStack>();
        Consumer<BlockEvent.BreakEvent> listener = event -> {
            if (event.getPlayer() != rig.owner) return;
            seen.add(rig.owner.getMainHandItem());
            rig.owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
            rig.owner.getInventory().selected = 5;
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, listener);
        try {
            Machine m = rig.upload();
            rig.checkBarrel(rig.storage, m.pos, cargo);
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
        }
        h.assertTrue(seen.size() == 1 && seen.getFirst().isEmpty(), "Seen in the hand: " + seen);
        h.assertTrue(rig.owner.getInventory().getItem(3) == pick && rig.owner.getInventory().countItem(Items.APPLE) == 2, "Hand is not as before");
        // And if a listener does dig, there is no machine left to store.
        rig.withdraw(rig.shop.machines.getFirst());
        listener = event -> {
            if (event.getPlayer() == rig.owner) new Crash(rig).clear();
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, listener);
        try {
            rig.denied(MachineMover.upload(rig.core, rig.shop, rig.owner));
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
        }
        h.assertTrue(rig.shop.machines.isEmpty() && rig.level.isEmptyBlock(rig.top), "Stored a machine that was gone");
        h.succeed();
    }

    /** Alpha 12 kept machines without a place in another format. */
    @GameTest(template = "empty")
    public static void heldByAnOlderVersion(GameTestHelper h) {
        var rig = new Rig(h);
        ItemStack cargo = rig.barrel();
        var old = new CompoundTag();
        var id = UUID.randomUUID();
        old.putUUID("Room", rig.room.id);
        old.putUUID("Workshop", rig.shop.id);
        old.putUUID("Machine", id);
        old.putInt("Front", Direction.WEST.get3DDataValue());
        old.put("State", NbtUtils.writeBlockState(rig.level.getBlockState(rig.top)));
        old.put("Data", rig.level.getBlockEntity(rig.top).saveWithId(rig.level.registryAccess()));
        old.putIntArray("PressLoans", new int[] {1, 2});
        new Crash(rig).clear();
        var entry = MachineRecovery.upToDate(old, rig.level.registryAccess());
        MachineRecovery.hold(rig.storage, entry.getUUID("Room"), entry.getUUID("Workshop"),
                RoomStore.readMachine(entry.getCompound("Index"), rig.level.registryAccess()), entry.getCompound("Set"));
        h.assertTrue(MachineRecovery.holds(rig.storage, id) && MachineMover.hasRecovery(rig.level, rig.room, rig.shop), "Old entry is not understood");
        h.assertTrue(MachineRecovery.retry(rig.storage, rig.core, rig.room) && !MachineRecovery.holds(rig.storage, id), "Old entry stays forever");
        Machine m = rig.shop.machines.getFirst();
        h.assertTrue(m.id.equals(id) && m.front == Direction.WEST && m.icon.is(Items.BARREL) && Arrays.equals(m.pressLoans, new int[] {1, 2}), "Entry changed");
        rig.checkBarrel(rig.storage, m.pos, cargo);
        rig.withdraw(m);
        h.succeed();
    }

    private static boolean empty(ServerLevel level, BlockPos slot) {
        return BlockPos.betweenClosedStream(slot.offset(-1, -1, -1), slot.offset(1, 1, 1)).allMatch(level::isEmptyBlock);
    }

    /** Sends chunks and index back to an earlier moment, each on its own, and starts the server again as far as the moves are concerned. */
    static final class Crash {
        final Rig rig;
        final Path folder;
        final Set<Long> own = new TreeSet<>();
        private final Set<UUID> machines = new HashSet<>();
        private final Set<LevelChunk> bays = new HashSet<>();
        private final RoomStore store;

        Crash(Rig rig) {
            this.rig = rig;
            store = RoomStore.get(rig.level);
            folder = MoveJournal.folder(rig.level.getServer()).resolve(UUID.randomUUID().toString());
            try {
                Files.createDirectories(folder);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        void barrel(Item cargo) {
            rig.level.setBlockAndUpdate(rig.top, Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) rig.level.getBlockEntity(rig.top)).setItem(5, new ItemStack(cargo, 7));
        }

        /** The player takes away what is on top. */
        void clear() {
            rig.level.removeBlockEntity(rig.top);
            rig.level.removeBlock(rig.top, false);
        }

        boolean barrel(ServerLevel level, BlockPos pos, Item cargo) {
            return level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel && barrel.countItem(cargo) == 7;
        }

        /** Exactly these barrels: one outside or none, the listed ones inside, and so many without a place. */
        void expect(String name, @Nullable Item outside, List<Item> inside, int held) {
            rig.h.assertTrue(outside == null ? rig.level.isEmptyBlock(rig.top) : barrel(rig.level, rig.top, outside), name + ": wrong outside");
            rig.h.assertTrue(rig.shop.machines.size() == inside.size(), name + ": " + rig.shop.machines.size() + " machines listed");
            for (int i = 0; i < inside.size(); i++) {
                rig.h.assertTrue(barrel(rig.storage, rig.shop.machines.get(i).pos, inside.get(i)), name + ": machine " + i + " is not in its bay");
            }
            var stray = new HashSet<BlockPos>();
            for (LevelChunk chunk : bays) for (var tile : chunk.getBlockEntities().values()) if (tile instanceof BarrelBlockEntity) stray.add(tile.getBlockPos());
            rig.shop.machines.forEach(m -> stray.remove(m.pos));
            rig.h.assertTrue(stray.isEmpty(), name + ": left in the rooms at " + stray);
            rig.h.assertTrue(machines.stream().filter(id -> MachineRecovery.holds(rig.storage, id)).count() == held, name + ": wrong number held");
        }

        private static Set<Path> files(Path folder) {
            if (!Files.isDirectory(folder)) return Set.of();
            try (var files = Files.list(folder)) {
                return new HashSet<>(files.toList());
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        /** Tests run side by side, so each keeps its own records. */
        void move(Runnable moves) {
            Path shared = MoveJournal.folder(rig.level.getServer());
            var before = files(shared);
            var known = new TreeSet<>(store.moves);
            moves.run();
            for (Path file : files(shared)) {
                if (before.contains(file)) continue;
                try {
                    Files.move(file, folder.resolve(file.getFileName()));
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            for (long move : store.moves) if (!known.contains(move)) own.add(move);
            for (Machine m : rig.shop.machines) {
                machines.add(m.id);
                bays.add(rig.storage.getChunkAt(m.pos));
            }
        }

        Runnable index() {
            var known = new TreeSet<>(store.moves);
            var machines = rig.room.workshops.stream().map(w -> List.copyOf(w.machines)).toList();
            var remainders = rig.room.workshops.stream().map(w -> List.copyOf(w.remainders)).toList();
            long edition = rig.room.edition;
            return () -> {
                rig.room.edition = edition;
                rig.room.lastMove = 0;
                store.moves.removeIf(move -> own.contains(move) && !known.contains(move));
                for (int i = 0; i < machines.size(); i++) {
                    rig.room.workshops.get(i).machines.clear();
                    rig.room.workshops.get(i).machines.addAll(machines.get(i));
                    rig.room.workshops.get(i).remainders.clear();
                    rig.room.workshops.get(i).remainders.addAll(remainders.get(i));
                }
            };
        }

        Runnable place(ServerLevel level, BlockPos min, Vec3i size) {
            var blocks = Blueprint.capture(level, min, size);
            var seen = MoveJournal.chunks(level, min, size).stream().map(chunk -> new HashSet<>(MoveJournal.seen(chunk))).toList();
            return () -> {
                nothing(level, min, size).run();
                rig.ok(blocks.place(level, min));
                var chunks = MoveJournal.chunks(level, min, size);
                for (int i = 0; i < chunks.size(); i++) see(chunks.get(i), seen.get(i));
            };
        }

        /** Before anything was ever moved there. */
        Runnable nothing(ServerLevel level, BlockPos min, Vec3i size) {
            return () -> {
                Blueprint.capture(level, min, size).clear(level, min, Blueprint.EVERYWHERE);
                for (LevelChunk chunk : MoveJournal.chunks(level, min, size)) see(chunk, Set.of());
            };
        }

        private void see(LevelChunk chunk, Set<Long> then) {
            var seen = new ArrayList<>(MoveJournal.seen(chunk));
            seen.removeAll(own);
            then.stream().filter(own::contains).forEach(seen::add);
            MoveJournal.setSeen(chunk, seen);
        }

        /** All that is on record now. */
        Map<Path, byte[]> records() {
            var records = new HashMap<Path, byte[]>();
            try {
                for (Path file : files(folder)) records.put(file, Files.readAllBytes(file));
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            return records;
        }
        void restore(Map<Path, byte[]> records) {
            try {
                for (var record : records.entrySet()) Files.write(record.getKey(), record.getValue());
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        /** The chunk of the core, as it is now, for a server that starts later. */
        Runnable core() {
            var chunk = rig.core.saveWithFullMetadata(rig.level.registryAccess());
            return () -> rig.core.loadWithComponents(chunk, rig.level.registryAccess());
        }

        void restart() {
            // Without any records, the numbers of all the other tests would be forgotten as well.
            if (!files(folder).isEmpty()) MoveJournal.start(rig.level.getServer(), folder);
        }

        /** One more start has to find everything in order and throw the records away. */
        void settled(String name) {
            restart();
            rig.h.assertTrue(files(folder).isEmpty(), name + ": records left over");
            rig.h.assertTrue(own.stream().noneMatch(store.moves::contains), name + ": numbers left over in the index");
        }
    }
}
