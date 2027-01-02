package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import dev.appliedworkshops.AssetTests.Rig;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import mekanism.api.Action;
import mekanism.api.AutomationType;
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
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/**
 * Soon after a move all it has changed is on disk, and its record is gone: whatever happens to the machine after that, no
 * start will take it back. This looks into the files as they are, like a server that starts after a power cut.
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class MoveSaverTests {
    private static final int LONG = 6000;

    @GameTest(template = "empty", timeoutTicks = LONG)
    public static void storedAndTakenOut(GameTestHelper h) {
        var rig = new Rig(h);
        String cargo = barrel(rig);
        var record = new Path[1];
        var slot = new BlockPos[1];
        h.startSequence().thenExecute(() -> {
            record[0] = record(rig, rig::upload);
            slot[0] = rig.shop.machines.getFirst().pos;
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            disk(rig, cargo, 0, slot[0], 7);
            record[0] = record(rig, () -> rig.withdraw(rig.shop.machines.getFirst()));
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> disk(rig, cargo, 7, slot[0], 0)).thenSucceed();
    }

    /** Shift-clicked out of his bag, and back into it. If one of the two were older than the other, the machine would be there twice, or not at all. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver bag")
    public static void bagAndIndexTogether(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        var core = rig.place(rig.top.offset(4, -1, 0), user);
        var shop = new Workshop("User");
        core.room().workshops.add(shop);
        var machine = new ItemStack(Items.FURNACE);
        user.getInventory().setItem(9, machine);
        user.getInventory().setItem(10, new ItemStack(Items.APPLE, 3));
        var held = new ItemStack(Items.DIAMOND, 5); // On the mouse.
        user.containerMenu.setCarried(held);
        players.add(user);
        var record = new Path[1];
        var slot = new BlockPos[1];
        h.startSequence().thenExecute(() -> {
            record[0] = record(rig, () -> rig.ok(MachineInstall.install(core, shop, machine, user, 1)));
            RoomStore.get(rig.level).save(new CompoundTag(), rig.level.registryAccess()); // Nothing has been written by that.
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            var saved = bag(h, user);
            h.assertTrue(saved.size() == 2 && saved.toString().contains("minecraft:apple") && saved.toString().contains("minecraft:diamond"), "In his bag on disk there is " + saved);
            h.assertTrue(user.containerMenu.getCarried() == held && user.getInventory().countItem(Items.DIAMOND) == 0, "He has them twice now");
            slot[0] = shop.machines.getFirst().pos;
            h.assertTrue(listed(rig, slot[0]), "On disk the index does not have it");
            ((FurnaceBlockEntity) rig.storage.getBlockEntity(slot[0])).setItem(0, new ItemStack(Items.RAW_IRON, 9));
            record[0] = record(rig, () -> rig.ok(MachineMover.pickUp(core, shop, shop.machines.getFirst(), user)));
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            players.remove(user);
            var saved = bag(h, user);
            h.assertTrue(saved.size() == 4 && saved.toString().contains("minecraft:furnace") && saved.toString().contains("minecraft:raw_iron"), "In his bag on disk there is " + saved);
            h.assertTrue(!listed(rig, slot[0]) && chunk(rig.storage, slot[0]).getList("block_entities", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                    .noneMatch(tag -> tag.getInt("x") == slot[0].getX() && tag.getInt("y") == slot[0].getY() && tag.getInt("z") == slot[0].getZ()), "On disk it is in the rooms as well");
        }).thenSucceed();
    }

    /**
     * Somebody is gone with something on the mouse, and more of it in his crafting grid. Vanilla throws that on the ground, or puts it into his bag if
     * he was a guest in a world that is closed. Whichever it is, on disk it must not be in both places. This let anybody double whatever he held.
     */
    @GameTest(template = "empty", batch = "saver leaving")
    public static void leavesWithFullHands(GameTestHelper h) {
        var rig = new Rig(h);
        PlayerList list = rig.level.getServer().getPlayerList();
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, list, "players");
        int cores = 0;
        for (boolean quits : new boolean[] {true, false}) for (String screen : List.of("the core", "a chest", "his own bag")) {
            var user = rig.online("user");
            players.add(user);
            var core = rig.place(rig.top.offset(4, -1, 2 - cores++), user).createMenu(1, user.getInventory(), user);
            user.containerMenu = core;
            core.broadcastChanges(); // Now he is one of those who are saved with the index.
            if (!screen.equals("the core")) user.containerMenu = screen.equals("a chest") ? ChestMenu.threeRows(2, user.getInventory()) : user.inventoryMenu;
            user.containerMenu.setCarried(new ItemStack(Items.NETHERITE_BLOCK, 64));
            user.inventoryMenu.getCraftSlots().setItem(0, new ItemStack(Items.NETHERITE_BLOCK, 3));
            if (quits) user.disconnect();
            list.remove(user);
            IOUtilities.waitUntilIOWorkerComplete();
            int held = bag(h, user).stream().map(CompoundTag.class::cast).filter(stack -> stack.getString("id").equals("minecraft:netherite_block")).mapToInt(stack -> stack.getInt("count")).sum();
            var fallen = rig.level.getEntitiesOfClass(ItemEntity.class, new AABB(user.blockPosition()).inflate(8), drop -> drop.getItem().is(Items.NETHERITE_BLOCK));
            int dropped = fallen.stream().mapToInt(drop -> drop.getItem().getCount()).sum();
            fallen.forEach(ItemEntity::discard);
            h.assertTrue(held + dropped == 67, "He looked at " + screen + (quits ? " and quit" : " when the world was closed") + ": of 67 there are " + held + " in his bag on disk and " + dropped + " on the ground");
        }
        h.succeed();
    }

    /** Two of them hold something over an open core when the server stops. Vanilla would only take one of them seriously. */
    @GameTest(template = "empty", batch = "saver leaving")
    public static void stoppedWithFullHands(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var users = List.of(rig.online("one"), rig.online("two"));
        for (var user : users) {
            user.containerMenu = rig.place(rig.top.offset(-4, -1, users.indexOf(user)), user).createMenu(1, user.getInventory(), user);
            user.containerMenu.setCarried(new ItemStack(Items.NETHERITE_BLOCK, 64));
        }
        players.addAll(users);
        RoomStore.serverStops(rig.level.getServer());
        players.removeAll(users);
        for (var user : users) h.assertTrue(user.containerMenu == user.inventoryMenu && user.getInventory().countItem(Items.NETHERITE_BLOCK) == 64, "Not back in the bag");
        h.succeed();
    }

    /** The next move saves his bag. What he has put into another machine meanwhile must not be in neither. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver upgrades")
    public static void upgradesAndBagTogether(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        rig.level.setBlockAndUpdate(rig.top, AEBlocks.INSCRIBER.block().defaultBlockState());
        rig.upload();
        BlockPos slot = rig.shop.machines.getFirst().pos;
        players.add(user);
        h.startSequence().thenIdle(40).thenExecute(() -> {
            // Vanilla has just saved both, and will not do so again for a while.
            rig.storage.getChunkSource().save(true);
            user.getInventory().setItem(9, AEItems.SPEED_CARD.stack(3));
            rig.ok(MachineCopy.improve(user, rig.shop.machines, user.getInventory().getItem(9), 2));
        }).thenWaitUntil(() -> await(h, tile(chunk(rig.storage, slot), slot).toString().contains("ae2:speed_card"), "On disk there are none in the machine")).thenWaitUntil(() -> {
            var held = Files.exists(rig.level.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(user.getStringUUID() + ".dat")) ? bag(h, user) : new ListTag();
            await(h, held.size() == 1 && held.getCompound(0).getInt("count") == 1, "In his bag on disk there is " + held);
        }).thenExecute(() -> players.remove(user)).thenSucceed();
    }

    /** AE2's own terminals reach into the core as well. Vanilla saves whoever leaves alone, and the index would know nothing of his pattern. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver terminal")
    public static void patternsThroughATerminal(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        rig.level.setBlockAndUpdate(rig.top.below().west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        rig.shop.resize(1);
        rig.core.changed();
        players.add(user);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.core.network().grid() != null
                && rig.core.network().grid().getMachines(WorkshopPatternRow.class).stream().anyMatch(WorkshopPatternRow::isVisibleInTerminal), "Not in any terminal")).thenIdle(40).thenExecute(() -> {
            rig.level.getServer().saveEverything(true, true, true);
            user.containerMenu = ChestMenu.threeRows(7, user.getInventory());
            rig.core.network().grid().getMachines(WorkshopPatternRow.class).iterator().next().getTerminalPatternInventory().setItemDirect(0,
                    PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(Items.SAND), 1)), List.of(new GenericStack(AEItemKey.of(Items.GLASS), 1))));
            h.assertTrue(!rig.shop.patterns.getFirst().isEmpty(), "Not installed");
            PlayerDataStorage bags = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "playerIo");
            bags.save(user);
            IOUtilities.waitUntilIOWorkerComplete();
            players.remove(user);
            h.assertTrue(!index(rig).byId(rig.room.id).workshops.getFirst().patterns.getFirst().isEmpty(), "It is in his bag no more, and not in the index either");
        }).thenSucceed();
    }

    /** A core only knows the number of its room. Where that one has its core is in the index, and the key is in a bag. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver cores")
    public static void coresOnTheMove(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        players.add(user);
        BlockPos at = rig.top.offset(4, -1, 0), next = at.west();
        Room room = rig.relocate(at, user, new ItemStack(AppliedWorkshops.CORE.get())).room();
        Supplier<Room> saved = () -> index(rig).byId(room.id);
        h.startSequence().thenWaitUntil(() -> await(h, saved.get() != null, "The index has never heard of the new core")).thenExecute(() -> {
            h.assertTrue(room.core.equals(saved.get().core), "The index has it somewhere else");
            user.getInventory().setItem(9, Block.getDrops(rig.level.getBlockState(at), rig.level, at, rig.level.getBlockEntity(at)).getFirst());
            rig.level.removeBlock(at, false);
        }).thenWaitUntil(() -> await(h, saved.get().core == null, "The index still has it there")).thenExecute(() -> {
            h.assertTrue(bag(h, user).toString().contains("custom_data"), "The key is not in his bag: " + bag(h, user));
            rig.relocate(next, user, user.getInventory().removeItem(9, 1));
        }).thenWaitUntil(() -> await(h, GlobalPos.of(rig.level.dimension(), next).equals(saved.get().core), "The index does not have it in its new place")).thenExecute(() -> {
            players.remove(user);
            CompoundTag chunk = chunk(rig.level, next);
            h.assertTrue(saved.get().binding.equals(tile(chunk, next).getUUID("Binding")), "The core and the index do not agree");
            h.assertTrue(bag(h, user).isEmpty(), "He still has the key: " + bag(h, user));
        }).thenSucceed();
    }

    /** Dug up, but not picked up yet. Without the place it lies in, it would be neither in the ground nor on it. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver drops")
    public static void whatLiesAround(GameTestHelper h) {
        var rig = new Rig(h);
        BlockPos at = rig.top.offset(4, -1, 0);
        var room = rig.relocate(at, rig.owner, new ItemStack(AppliedWorkshops.CORE.get())).room();
        h.startSequence().thenIdle(60).thenExecute(() -> {
            // Vanilla has just saved everything, and will not do so again for a while.
            rig.level.getServer().saveEverything(true, true, true);
            h.assertTrue(lying(rig, at) == 0 && tile(chunk(rig.level, at), at) != null, "It is on the ground already");
            rig.level.destroyBlock(at, true);
        }).thenIdle(80).thenExecute(() -> {
            // Vanilla may well have saved the chunk before us, but not what lies on the ground.
            h.assertTrue(chunk(rig.level, at).getList("block_entities", Tag.TAG_COMPOUND).stream()
                    .noneMatch(tag -> ((CompoundTag) tag).getInt("x") == at.getX() && ((CompoundTag) tag).getInt("z") == at.getZ()), "On disk it still stands there");
            h.assertTrue(lying(rig, at) == 1, "On disk " + lying(rig, at) + " of it are on the ground");
            h.assertTrue(room.core == null, "It still has its core");
        }).thenSucceed();
    }

    /** His bag is saved long before its time. What he has just taken out of a chest, or thrown away far from here, must not be there twice or not at all. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver around")
    public static void whereHisThingsCameFrom(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        var core = rig.place(rig.top.offset(4, -1, 0), user);
        var shop = new Workshop("User");
        core.room().workshops.add(shop);
        user.setPos(rig.top.getCenter());
        BlockPos chest = rig.top.offset(16, 0, 0), far = new ChunkPos(rig.top.offset(0, 0, 320)).getMiddleBlockPosition(rig.top.getY()); // Its neighbours are not at work.
        rig.level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true);
        rig.level.setBlockAndUpdate(chest, Blocks.BARREL.defaultBlockState());
        box(rig.level, chest).setItem(0, new ItemStack(Items.DIAMOND, 64));
        players.add(user);
        h.startSequence().thenWaitUntil(() -> await(h, rig.level.areEntitiesLoaded(ChunkPos.asLong(far)), "Too far away")).thenIdle(60).thenWaitUntil(() -> calm(h)).thenExecute(() -> {
            rig.level.getServer().saveEverything(true, true, true);
            h.assertTrue(lying(rig, far) == 0 && tile(chunk(rig.level, chest), chest).toString().contains("minecraft:diamond"), "Not the state to start from");
            user.getInventory().setItem(10, box(rig.level, chest).removeItem(0, 64));
            rig.level.addFreshEntity(new ItemEntity(rig.level, far.getX() + 0.5, far.getY(), far.getZ() + 0.5, new ItemStack(AppliedWorkshops.CORE.get())));
            var machine = new ItemStack(Items.FURNACE);
            user.getInventory().setItem(9, machine);
            rig.ok(MachineInstall.install(core, shop, machine, user, 1));
        }).thenWaitUntil(() -> await(h, Files.exists(rig.level.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(user.getStringUUID() + ".dat"))
                && bag(h, user).toString().contains("minecraft:diamond"), "His bag has not been saved")).thenIdle(20).thenExecute(() -> {
            players.remove(user);
            rig.level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, false);
            h.assertTrue(!tile(chunk(rig.level, chest), chest).toString().contains("minecraft:diamond"), "On disk the diamonds are in the chest as well");
            h.assertTrue(lying(rig, far) == 1, "On disk nothing lies where he threw it");
        }).thenSucceed();
    }

    /** The disk may take its time between the chests and the bags. What he takes out of a chest meanwhile is in his bag, and must not be in the chest as well. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver meanwhile")
    public static void whatHeTakesMeanwhile(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        rig.place(rig.top.offset(4, -1, 0), user);
        user.setPos(rig.top.getCenter());
        BlockPos chest = rig.top.offset(16, 0, 0);
        rig.level.setBlockAndUpdate(chest, Blocks.BARREL.defaultBlockState());
        box(rig.level, chest).setItem(0, new ItemStack(Items.DIAMOND, 64));
        players.add(user);
        var disk = new CountDownLatch(1);
        MoveSaver saver = ObfuscationReflectionHelper.getPrivateValue(MoveSaver.class, null, "running");
        BooleanSupplier busy = () -> ObfuscationReflectionHelper.<Boolean, MoveSaver>getPrivateValue(MoveSaver.class, saver, "busy");
        h.startSequence().thenIdle(60).thenWaitUntil(() -> {
            calm(h);
            await(h, !busy.getAsBoolean() && ObfuscationReflectionHelper.<List<?>, MoveSaver>getPrivateValue(MoveSaver.class, saver, "waiting").isEmpty(), "It is still about the core");
        }).thenExecute(() -> {
            rig.level.getServer().saveEverything(true, true, true);
            h.assertTrue(tile(chunk(rig.level, chest), chest).toString().contains("minecraft:diamond"), "Not the state to start from");
            IOUtilities.withIOWorker(() -> {
                try {
                    disk.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException stopped) {
                    throw new IllegalStateException(stopped);
                }
            });
            MoveSaver.filled(rig.storage, user, Set.of());
        }).thenWaitUntil(() -> await(h, busy.getAsBoolean(), "Nobody saves anything")).thenExecute(() -> {
            user.getInventory().setItem(10, box(rig.level, chest).removeItem(0, 64));
            disk.countDown();
        }).thenWaitUntil(() -> await(h, bag(h, user).toString().contains("minecraft:diamond"), "His bag has not been saved")).thenExecute(() -> {
            players.remove(user);
            h.assertTrue(!tile(chunk(rig.level, chest), chest).toString().contains("minecraft:diamond"), "On disk the diamonds are in the chest as well");
        }).thenSucceed();
    }

    /** So are the bags of whoever is around, or what he has just thrown to a friend would be in both, or in neither. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver friends")
    public static void whatHeHasGivenAFriend(GameTestHelper h) {
        var rig = new Rig(h);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "players");
        var user = rig.online("user");
        var friend = rig.online("friend");
        var stranger = rig.online("stranger");
        var core = rig.place(rig.top.offset(4, -1, 0), user);
        var shop = new Workshop("User");
        core.room().workshops.add(shop);
        user.setPos(rig.top.getCenter());
        friend.setPos(user.position().add(50, 0, 0)); // He has walked on.
        stranger.setPos(user.position().add(500, 0, 0));
        var all = List.of(user, friend, stranger);
        players.addAll(all);
        h.startSequence().thenIdle(60).thenWaitUntil(() -> calm(h)).thenExecute(() -> {
            user.getInventory().setItem(10, new ItemStack(Items.DIAMOND, 64));
            rig.level.getServer().saveEverything(true, true, true);
            friend.getInventory().setItem(10, user.getInventory().removeItemNoUpdate(10));
            stranger.getInventory().setItem(10, new ItemStack(Items.EMERALD));
            var machine = new ItemStack(Items.FURNACE);
            user.getInventory().setItem(9, machine);
            rig.ok(MachineInstall.install(core, shop, machine, user, 1));
        }).thenWaitUntil(() -> await(h, !bag(h, user).toString().contains("minecraft:diamond"), "His bag has not been saved")).thenExecute(() -> {
            players.removeAll(all);
            h.assertTrue(bag(h, friend).toString().contains("minecraft:diamond"), "On disk neither of them has it");
            h.assertTrue(!bag(h, stranger).toString().contains("minecraft:emerald"), "On a full server this would take long");
        }).thenSucceed();
    }

    /** Cores among the entities on disk. What falls down rolls a little, maybe into the next chunk. */
    private static long lying(Rig rig, BlockPos pos) {
        try {
            var storage = ObfuscationReflectionHelper.getPrivateValue(PersistentEntitySectionManager.class, (PersistentEntitySectionManager<?>) AreaRules.ENTITIES.get(rig.level), "permanentStorage");
            SimpleRegionStorage files = ObfuscationReflectionHelper.getPrivateValue(EntityStorage.class, (EntityStorage) storage, "simpleRegionStorage");
            return ChunkPos.rangeClosed(new ChunkPos(pos), 1).flatMap(chunk -> files.read(chunk).join().stream()).flatMap(tag -> tag.getList("Entities", Tag.TAG_COMPOUND).stream())
                    .filter(entity -> ((CompoundTag) entity).getCompound("Item").getString("id").equals("appliedworkshops:core")).count();
        } catch (IllegalAccessException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Both have been at work for a while when the power fails: a set at home between hoppers, and one more machine. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver crash")
    public static void atWorkBeforeACrash(GameTestHelper h) {
        var rig = new Rig(h);
        BlockPos home = h.absolutePos(new BlockPos(9, 3, 9));
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        rig.upload();
        rig.level.setBlockAndUpdate(home, Blocks.BARREL.defaultBlockState());
        box(rig.level, home).setItem(0, new ItemStack(Items.DIAMOND, 64));
        rig.ok(AreaMover.store(rig.core, rig.shop, box(rig, home, new Vec3i(1, 1, 1)), rig.owner));
        for (BlockPos hopper : List.of(home.above(), home.below())) rig.level.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState());
        box(rig.level, home.above()).setItem(0, new ItemStack(Items.GOLD_INGOT, 5));
        rig.owner.getInventory().add(new ItemStack(Items.FURNACE));
        var moves = List.of(record(rig, () -> rig.ok(AreaMover.putBack(rig.core, rig.shop, rig.shop.machines.getLast(), rig.owner))),
                record(rig, () -> rig.ok(MachineMover.duplicate(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner, 1))));
        BlockPos more = rig.shop.machines.getLast().pos;
        h.startSequence().thenWaitUntil(() -> moves.forEach(record -> gone(h, record)))
                .thenExecute(() -> box(rig.storage, more).setItem(0, new ItemStack(Items.RAW_IRON, 64)))
                .thenIdle(80).thenExecute(() -> {
                    // Every chunk was saved seconds ago. The index is as old as its file.
                    RoomStore store = RoomStore.get(rig.level), saved = index(rig);
                    store.moves.clear();
                    store.moves.addAll(saved.moves);
                    rig.shop.machines.clear();
                    rig.shop.machines.addAll(saved.byId(rig.room.id).workshops.getFirst().machines);
                    MoveJournal.start(rig.level.getServer(), MoveJournal.folder(rig.level.getServer()));
                    var boxes = Stream.of(home.above(), home, home.below()).map(at -> box(rig.level, at)).toList();
                    int diamonds = boxes.stream().mapToInt(box -> box.countItem(Items.DIAMOND)).sum(), gold = boxes.stream().mapToInt(box -> box.countItem(Items.GOLD_INGOT)).sum();
                    h.assertTrue(rig.shop.machines.size() == 2 && diamonds == 64 && gold == 5, "64 diamonds became " + diamonds + ", 5 gold ingots became " + gold);
                    h.assertTrue(rig.shop.machines.getLast().pos.equals(more) && box(rig.storage, more).countItem(Items.RAW_IRON) == 64, "The new furnace is not as it was");
                }).thenSucceed();
    }
    private static Container box(ServerLevel level, BlockPos pos) { return (Container) level.getBlockEntity(pos); }

    /** Mekanism gives a structure a new name each time it forms, also after a move. If its own file does not know that one, what is inside is lost. */
    @GameTest(template = "empty", timeoutTicks = LONG)
    public static void tankUnderItsNewName(GameTestHelper h) { tank(h, 0); }

    /** The rooms are loaded while the server goes on. One that has a lot to load takes longer than usual before anything in there has its turn. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver tank") // Every other move would save that file as well.
    public static void tankOnABusyServer(GameTestHelper h) { tank(h, 60); }

    /** So does one that the server has put back at its start, because the index had never heard that it was stored. Nor is that the last time that a server may go down. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver repair")
    public static void tankPutBackAfterACrash(GameTestHelper h) {
        var rig = new Rig(h);
        var crash = new MoveJournalTests.Crash(rig);
        BlockPos out = rig.top.offset(-4, 1, -4);
        var tank = tank(rig, out);
        var index = new Runnable[1];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(tank.getMultiblock().isFormed(), "Tank not formed")).thenExecute(() -> {
            tank.getMultiblock().getChemicalTank().insert(MekanismChemicals.HYDROGEN.asStack(12_345), Action.EXECUTE, AutomationType.INTERNAL);
            index[0] = crash.index();
        }).thenIdle(5).thenExecute(() -> crash.move(() -> rig.ok(AreaMover.store(rig.core, rig.shop, box(rig, out, TANK), rig.owner)))).thenIdle(200).thenExecute(() -> {
            index[0].run();
            crash.restart();
            h.assertTrue(rig.shop.machines.isEmpty() && rig.level.getBlockEntity(out.offset(VALVE)) instanceof TileEntityDynamicTank, "Not at home");
        }).thenIdle(200).thenExecute(() -> {
            rig.level.getChunkAt(out).setUnsaved(true);
            rig.level.getChunkSource().save(true);
            IOUtilities.waitUntilIOWorkerComplete();
            named(rig, rig.level, out);
        }).thenSucceed();
    }

    private static final Vec3i TANK = new Vec3i(3, 3, 3);
    private static final BlockPos VALVE = new BlockPos(1, 1, 0);
    private static TileEntityDynamicTank tank(Rig rig, BlockPos out) {
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 2, 2, 2)) {
            if (at.equals(new BlockPos(1, 1, 1))) continue;
            rig.level.setBlockAndUpdate(out.offset(at), (at.equals(VALVE) ? MekanismBlocks.DYNAMIC_VALVE : MekanismBlocks.DYNAMIC_TANK).defaultState());
        }
        return (TileEntityDynamicTank) rig.level.getBlockEntity(out.offset(VALVE));
    }
    /** On disk, both in its chunk and in Mekanism's own file. */
    private static void named(Rig rig, ServerLevel level, BlockPos corner) {
        CompoundTag part = tile(chunk(level, corner.offset(VALVE)), corner.offset(VALVE));
        rig.h.assertTrue(part.hasUUID("inventory_id"), "The tank has no name: " + part);
        var known = file(rig.level, "mekanism_dynamictank").getList("cache", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .filter(tag -> tag.getUUID("inventory_id").equals(part.getUUID("inventory_id"))).toList();
        rig.h.assertTrue(known.size() == 1 && known.getFirst().toString().contains("12345"), "Mekanism's file does not know it: " + known);
    }

    private static void tank(GameTestHelper h, int late) {
        var rig = new Rig(h);
        BlockPos out = rig.top.offset(-4, 1, -4);
        var tank = tank(rig, out);
        var record = new Path[1];
        Runnable check = () -> named(rig, rig.storage, rig.shop.machines.getFirst().pos);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(tank.getMultiblock().isFormed(), "Tank not formed")).thenExecute(() ->
                tank.getMultiblock().getChemicalTank().insert(MekanismChemicals.HYDROGEN.asStack(12_345), Action.EXECUTE, AutomationType.INTERNAL)
        ).thenIdle(5).thenExecute(() -> record[0] = record(rig, () -> rig.ok(AreaMover.store(rig.core, rig.shop, box(rig, out, TANK), rig.owner))))
                .thenExecuteFor(late, () -> entities(rig.storage, rig.shop.machines.getFirst(), "PENDING"))
                .thenExecute(() -> { if (late > 0) entities(rig.storage, rig.shop.machines.getFirst(), "LOADED"); })
                .thenWaitUntil(() -> gone(h, record[0])).thenExecute(check)
                // The chunk is saved again and again from now on, and Mekanism's file only with the next autosave.
                .thenIdle(40).thenExecute(() -> {
                    rig.storage.getChunkAt(rig.shop.machines.getFirst().pos).setUnsaved(true);
                    rig.storage.getChunkSource().save(true);
                    check.run();
                }).thenSucceed();
    }

    /** As long as those of a chunk are not there, vanilla lets nothing in it have its turn. */
    private static void entities(ServerLevel rooms, Machine machine, String state) {
        Object all = ObfuscationReflectionHelper.getPrivateValue(ServerLevel.class, rooms, "entityManager");
        Long2ObjectMap<Object> states = ObfuscationReflectionHelper.getPrivateValue(PersistentEntitySectionManager.class, (PersistentEntitySectionManager<?>) all, "chunkLoadStatuses");
        Object wanted = Stream.of(states.defaultReturnValue().getClass().getEnumConstants()).filter(any -> any.toString().equals(state)).findAny().orElseThrow();
        for (ChunkPos chunk : machine.chunks()) states.put(chunk.toLong(), wanted);
    }

    /** Which pipe belongs to which others is in files of the levels. Both ends have to be up to date, or there are ghosts at one and nothing at the other. */
    @GameTest(template = "empty", timeoutTicks = LONG)
    public static void pipesAtBothEnds(GameTestHelper h) {
        var site = new Stay(h, new Vec3i(3, 1, 2));
        var rig = site.r;
        var lines = List.of(new Lines.Industrial(site), new Lines.Conduits(site));
        for (int z = 0; z < 2; z++) for (int x = 0; x < 3; x++) lines.get(z).lay(new BlockPos(x, 0, z), "fluid");
        var record = new Path[1];
        var corner = new BlockPos[1];
        var files = List.of("modern_industrialization_pipe_networks", "enderio_conduit_network");
        h.startSequence().thenIdle(10).thenExecute(() -> {
            rig.level.getServer().saveEverything(true, true, true); // Now the files know them outside.
            for (int z = 0; z < 2; z++) h.assertTrue(knows(file(rig.level, files.get(z)), site.origin.south(z)), files.get(z) + " does not know them outside");
            record[0] = record(rig, () -> rig.ok(AreaMover.store(rig.core, rig.shop, site.selection(), rig.owner)));
            corner[0] = rig.shop.machines.getFirst().pos;
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            for (int z = 0; z < 2; z++) {
                h.assertTrue(!knows(file(rig.level, files.get(z)), site.origin.south(z)), files.get(z) + " still has them outside");
                h.assertTrue(knows(file(rig.storage, files.get(z)), corner[0].south(z)), files.get(z) + " does not have them in the rooms");
            }
        }).thenSucceed();
    }

    /**
     * What "+" takes out of ME is in the chunk of a drive, which is no end of the move. If that stayed behind, the machine
     * would be free. The same goes for somebody who leaves at once: vanilla saves him alone, and the index goes with him.
     */
    @GameTest(template = "empty", timeoutTicks = LONG)
    public static void paidFromStorage(GameTestHelper h) {
        var rig = new Rig(h);
        BlockPos drive = rig.top.below().east();
        rig.level.setBlockAndUpdate(drive, AEBlocks.DRIVE.block().defaultBlockState());
        rig.level.setBlockAndUpdate(rig.top.below().west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        ((DriveBlockEntity) rig.level.getBlockEntity(drive)).getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_1K.stack());
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        rig.upload();
        rig.shop.resize(1);
        rig.core.changed();
        var furnace = AEItemKey.of(Items.FURNACE);
        var record = new Path[1];
        h.startSequence().thenWaitUntil(() -> {
            var grid = rig.core.network().grid();
            h.assertTrue(grid != null && grid.getStorageService().getInventory().insert(furnace, 5, Actionable.MODULATE, rig.core.network().source()) == 5, "No network");
        }).thenExecute(() -> {
            // Vanilla has just saved it and will not do so again for ten seconds.
            rig.level.getChunkSource().save(true);
            h.assertTrue(stock(rig, drive) == 5, "The drive holds " + stock(rig, drive));
            record[0] = record(rig, () -> rig.ok(MachineMover.duplicate(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner, 2)));
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            h.assertTrue(stock(rig, drive) == 3, "On disk the drive still holds " + stock(rig, drive));
            rig.ok(MachineMover.duplicate(rig.core, rig.shop, rig.shop.machines.getFirst(), rig.owner, 1));
            PlayerDataStorage bags = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, rig.level.getServer().getPlayerList(), "playerIo");
            bags.save(rig.owner);
            IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(listed(rig, rig.shop.machines.getLast().pos), "The index did not go with him");
            h.assertTrue(stock(rig, drive) == 2, "He has left, and on disk the drive still holds " + stock(rig, drive));
        }).thenSucceed();
    }

    /** What an older version has left in the core goes back into ME, and is in a drive from then on. Vanilla saves one of them minutes after the other. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver cards")
    public static void cardsBackInStorage(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        BlockPos drive = rig.drive.getBlockPos();
        BooleanSupplier stored = () -> tile(chunk(r.level, drive), drive).toString().contains("ae2:crafting_card"), left = () -> !index(r).byId(r.room.id).upgrades.get(Room.CARDS).isEmpty();
        // The index is saved whenever somebody has moved something. Whatever others have done is final by then.
        h.startSequence().thenWaitUntil(rig::online).thenIdle(300).thenExecute(() -> {
            r.room.upgrades.set(Room.CARDS, AEItems.CRAFTING_CARD.stack());
            r.core.changed();
            r.level.getServer().saveEverything(true, true, true);
            h.assertTrue(left.getAsBoolean() && !stored.getAsBoolean(), "Not what an older version leaves");
        }).thenWaitUntil(() -> await(h, !left.getAsBoolean(), "On disk the core still has it")).thenExecute(() -> h.assertTrue(stored.getAsBoolean(), "On disk it is in neither")).thenSucceed();
    }

    /** A part out of ME is only in the index from then on. Vanilla saves one of them minutes after the other. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver parts")
    public static void partsFromStorage(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        BlockPos drive = rig.drive.getBlockPos();
        BooleanSupplier stored = () -> tile(chunk(r.level, drive), drive).toString().contains("ae2:pattern_provider");
        Supplier<Room> saved = () -> index(r).byId(r.room.id);
        h.startSequence().thenWaitUntil(rig::online).thenIdle(300).thenExecute(() -> {
            rig.stock(AEItemKey.of(AEBlocks.PATTERN_PROVIDER), 1);
            r.level.getServer().saveEverything(true, true, true);
            h.assertTrue(stored.getAsBoolean() && saved.get().workshops.getFirst().providers == 0, "Not the state to start from");
            r.ok(CoreActions.execute(r.owner, r.core, "provider", r.shop.id, 0, 1, ""));
        }).thenWaitUntil(() -> await(h, saved.get().workshops.getFirst().providers == 1, "It has gone out of the drive, and the index has never heard of it"))
                .thenExecute(() -> h.assertTrue(!stored.getAsBoolean(), "On disk it is in the drive as well")).thenSucceed();
    }

    /**
     * Whenever somebody pauses the game in his own world, vanilla saves the index, but no chunk that it has saved within the last ten seconds. Drives in use always have been.
     * Then nothing happens until he goes on, and by then his computer may be out of power.
     */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver paused")
    public static void pausedRightAfterAClick(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        BlockPos drive = rig.drive.getBlockPos(), slot = rig.upload(r.shop, "ae2:inscriber", tile -> {}).pos;
        h.startSequence().thenWaitUntil(rig::online).thenIdle(300).thenExecute(() -> {
            rig.stock(AEItemKey.of(AEBlocks.PATTERN_PROVIDER), 1);
            r.level.getServer().saveEverything(true, true, true);
            cooldowns(r.level).put(ChunkPos.asLong(drive), System.currentTimeMillis() + 60_000);
            cooldowns(r.storage).put(ChunkPos.asLong(slot), System.currentTimeMillis() + 60_000);
            Runnable pause = () -> {
                r.level.getServer().saveEverything(true, false, false); // Just what vanilla does.
                IOUtilities.waitUntilIOWorkerComplete();
            };
            r.ok(MachineCopy.improve(r.owner, r.shop.machines, AEItems.SPEED_CARD.stack(2), 2));
            pause.run();
            h.assertTrue(tile(chunk(r.storage, slot), slot).toString().contains("ae2:speed_card"), "On disk the upgrades are gone from his bag, but not in the machine");
            r.ok(CoreActions.execute(r.owner, r.core, "provider", r.shop.id, 0, 1, ""));
            pause.run();
            h.assertTrue(index(r).byId(r.room.id).workshops.getFirst().providers == 1, "The index was not written");
            h.assertTrue(!tile(chunk(r.level, drive), drive).toString().contains("ae2:pattern_provider"), "On disk it is in the core, and in the drive as well");
            cooldowns(r.level).remove(ChunkPos.asLong(drive));
            cooldowns(r.storage).remove(ChunkPos.asLong(slot));
        }).thenSucceed();
    }
    /** Until when vanilla leaves a chunk alone. */
    private static Long2LongMap cooldowns(ServerLevel level) { return ObfuscationReflectionHelper.getPrivateValue(ChunkMap.class, level.getChunkSource().chunkMap, "chunkSaveCooldowns"); }

    /** Storage on a bus just across the border of a chunk, a wall of drawers maybe. The bus has nothing itself. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver border")
    public static void chestAcrossTheBorder(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var provider = AEItemKey.of(AEBlocks.PATTERN_PROVIDER);
        var cable = AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT);
        BlockPos at = rig.drive.getBlockPos().east();
        for (; (at.getX() & 15) != 15; at = at.east()) PartHelper.setPart(r.level, at, null, r.owner, cable);
        PartHelper.setPart(r.level, at, null, r.owner, cable);
        PartHelper.setPart(r.level, at, Direction.EAST, r.owner, AEParts.STORAGE_BUS.get());
        BlockPos chest = at.east();
        var there = new ChunkPos(chest);
        r.level.setChunkForced(there.x, there.z, true);
        r.level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        ((Container) r.level.getBlockEntity(chest)).setItem(0, provider.toStack());
        BooleanSupplier stored = () -> tile(chunk(r.level, chest), chest).toString().contains("ae2:pattern_provider");
        h.startSequence().thenWaitUntil(rig::online).thenIdle(300).thenWaitUntil(() -> h.assertTrue(rig.count(provider) == 1, "The bus does not see the chest")).thenExecute(() -> {
            r.level.getServer().saveEverything(true, true, true);
            h.assertTrue(stored.getAsBoolean() && index(r).byId(r.room.id).workshops.getFirst().providers == 0, "Not the state to start from");
            cooldowns(r.level).put(there.toLong(), System.currentTimeMillis() + 60_000);
            r.ok(CoreActions.execute(r.owner, r.core, "provider", r.shop.id, 0, 1, ""));
        }).thenWaitUntil(() -> await(h, index(r).byId(r.room.id).workshops.getFirst().providers == 1, "The index has never heard of it")).thenExecute(() -> {
            cooldowns(r.level).remove(there.toLong());
            r.level.setChunkForced(there.x, there.z, false);
            h.assertTrue(!stored.getAsBoolean(), "On disk it is in the core, and in the chest as well");
        }).thenSucceed();
    }

    /** The server was slow, so all this comes in one tick: one part out of ME, another one back into his bag, and he is in AE2's window, where nobody asks for that bag. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver one tick")
    public static void outAndAwayInOneTick(GameTestHelper h) {
        var s = new OrderTests.Site(h);
        var r = s.r;
        var medium = AEItemKey.of(AEItems.SPATIAL_16_CELL_COMPONENT);
        s.patterns(medium);
        List<ServerPlayer> players = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, r.level.getServer().getPlayerList(), "players");
        h.startSequence().thenWaitUntil(s.rig::online).thenIdle(300).thenExecute(() -> s.rig.stock(AEItemKey.of(Items.COBBLESTONE), 64)).thenWaitUntil(() -> s.ready(medium)).thenExecute(() -> {
            r.shop.resize(2);
            s.rig.stock(AEItemKey.of(AEItems.SPATIAL_2_CELL_COMPONENT), 1);
            Rig.connect(s.user); // Then the server can have him in its list.
            players.add(s.user);
            s.menu();
            r.level.getServer().saveEverything(true, true, true);
            s.send("upgrade", 0, 1, "");
            s.send("provider", 0, -1, "");
            s.send("upgrade", 1, 1, "");
            s.window();
            h.assertTrue(s.user.getInventory().countItem(AEBlocks.PATTERN_PROVIDER.asItem()) == 1, "Not in his bag, " + s.told);
        }).thenWaitUntil(() -> await(h, index(r).byId(r.room.id).workshops.getFirst().providers == 1, "The index has never heard of it")).thenExecute(() -> {
            players.remove(s.user);
            h.assertTrue(bag(h, s.user).toString().contains("ae2:pattern_provider"), "On disk it is in neither, and in his bag there is " + bag(h, s.user));
        }).thenSucceed();
    }

    /** Nobody waits for the disk before he clicks again. Whatever the index knows there has to be out of the drive there. */
    @GameTest(template = "empty", timeoutTicks = 1500, batch = "saver clicks")
    public static void clicksWhileSaving(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var seen = new int[1];
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(AEItemKey.of(AEBlocks.PATTERN_PROVIDER), 200);
            r.level.getServer().saveEverything(true, true, true);
        }).thenExecuteFor(150, () -> {
            IOUtilities.waitUntilIOWorkerComplete();
            int known = index(r).byId(r.room.id).workshops.getFirst().providers;
            if (known > seen[0]) h.assertTrue(stock(r, rig.drive.getBlockPos(), "pattern_provider") == 200 - known,
                    "Of 200 the index on disk has " + known + " and the drive " + stock(r, rig.drive.getBlockPos(), "pattern_provider"));
            seen[0] = known;
            r.ok(CoreActions.execute(r.owner, r.core, "provider", r.shop.id, 0, 1, ""));
        }).thenExecute(() -> h.assertTrue(seen[0] > 0, "Nothing has been saved")).thenSucceed();
    }

    /**
     * An order takes all it needs out of the drives, keeps it in its CPU, and hands it to the machines bit by bit. If only some of them were saved,
     * that would be in two of them, or gone.
     */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver cpu")
    public static void whereOrdersAre(GameTestHelper h) {
        var rig = new Rig(h);
        BlockPos core = rig.top.below(), cpu = core.east(16), above = cpu.above();
        rig.level.setBlockAndUpdate(core.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        for (int i = 1; i < 16; i++) rig.level.setBlockAndUpdate(core.east(i), AEBlocks.ENERGY_CELL.block().defaultBlockState());
        rig.level.setBlockAndUpdate(cpu, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        var record = new Path[] {record(rig, () -> rig.ok(AreaMover.store(rig.core, rig.shop, box(rig, rig.top, new Vec3i(1, 1, 1)), rig.owner)))};
        BlockPos busy = rig.shop.machines.getFirst().pos; // On ground of its own.
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        Long2LongMap pauses = ObfuscationReflectionHelper.getPrivateValue(ChunkMap.class, rig.level.getChunkSource().chunkMap, "chunkSaveCooldowns"),
                inside = ObfuscationReflectionHelper.getPrivateValue(ChunkMap.class, rig.storage.getChunkSource().chunkMap, "chunkSaveCooldowns");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.core.network().grid() != null
                && !rig.core.network().grid().getCraftingService().getCpus().isEmpty(), "No CPU")).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            // Vanilla has just saved it, and will not do so again for a while.
            pauses.put(new ChunkPos(cpu).toLong(), System.currentTimeMillis() + 60_000);
            inside.put(new ChunkPos(busy).toLong(), System.currentTimeMillis() + 60_000);
            rig.level.setBlockAndUpdate(above, Blocks.BARREL.defaultBlockState());
            rig.storage.setBlockAndUpdate(busy.above(4), Blocks.BARREL.defaultBlockState()); // Out of reach. Whatever is in the furnace may go to the network.
            record[0] = record(rig, () -> rig.ok(MachineMover.upload(rig.core, rig.shop, rig.owner)));
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> {
            pauses.remove(new ChunkPos(cpu).toLong());
            inside.remove(new ChunkPos(busy).toLong());
            boolean saved = barrel(chunk(rig.storage, busy));
            rig.storage.removeBlock(busy.above(4), false);
            h.assertTrue(barrel(chunk(rig.level, above)), "The CPU was not saved");
            h.assertTrue(saved, "The other machines were not saved");
        }).thenSucceed();
    }
    private static boolean barrel(CompoundTag chunk) {
        return chunk.getList("block_entities", Tag.TAG_COMPOUND).stream().anyMatch(tag -> ((CompoundTag) tag).getString("id").equals("minecraft:barrel"));
    }

    private static long stock(Rig rig, BlockPos drive) { return stock(rig, drive, "furnace"); }
    private static long stock(Rig rig, BlockPos drive, String what) {
        String cell = tile(chunk(rig.level, drive), drive).toString();
        var found = Pattern.compile("\\{[^{}]*" + what + "[^{}]*}").matcher(cell);
        rig.h.assertTrue(found.find(), "No " + what + " in " + cell);
        var amount = Pattern.compile("\"#\":(\\d+)L").matcher(found.group());
        rig.h.assertTrue(amount.find(), "No amount in " + found.group());
        return Long.parseLong(amount.group(1));
    }

    /** Whoever moves one thing after the other is not left with all of it open. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver burst")
    public static void inTheMiddleOfABurst(GameTestHelper h) {
        var rig = new Rig(h);
        barrel(rig);
        var records = new ArrayList<Path>();
        h.onEachTick(() -> {
            if (h.getTick() % 5 != 0 || !records.isEmpty() && !Files.exists(records.getFirst())) return;
            records.add(record(rig, () -> { if (rig.shop.machines.isEmpty()) rig.upload(); else rig.withdraw(rig.shop.machines.getFirst()); }));
        });
        h.startSequence().thenWaitUntil(() -> h.assertTrue(!records.isEmpty() && !Files.exists(records.getFirst()), "Nothing is final yet"))
                .thenExecute(() -> h.assertTrue(records.size() > 10 && Files.exists(records.getLast()), "Too soon, after " + records.size() + " moves"))
                .thenWaitUntil(() -> records.forEach(record -> gone(h, record))).thenSucceed();
    }

    /** For backups. Nothing may be written until it is over. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver off")
    public static void whileSavingIsOff(GameTestHelper h) {
        var rig = new Rig(h);
        String cargo = barrel(rig);
        var server = rig.level.getServer();
        var record = new Path[1];
        var before = new long[1];
        h.startSequence().thenExecute(() -> {
            server.saveEverything(true, true, true);
            server.getAllLevels().forEach(level -> level.noSave = true);
            before[0] = written(rig.level);
            record[0] = record(rig, rig::upload);
        }).thenIdle(200).thenExecute(() -> {
            server.getAllLevels().forEach(level -> level.noSave = false);
            h.assertTrue(Files.exists(record[0]) && written(rig.level) == before[0], "Something was written");
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> disk(rig, cargo, 0, rig.shop.machines.getFirst().pos, 7)).thenSucceed();
    }

    /** Vanilla only logs what could not be written. The record has to stay until it really is. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver disk")
    public static void indexCannotBeWritten(GameTestHelper h) {
        var rig = new Rig(h);
        String cargo = barrel(rig);
        Path index = data(rig.level, "appliedworkshops_rooms"), aside = index.resolveSibling("aside.dat");
        var record = new Path[1];
        var since = new long[1];
        Runnable back = () -> {
            if (!Files.exists(aside)) return;
            try {
                Files.delete(index.resolve("in the way"));
                Files.delete(index);
                Files.move(aside, index);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        };
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> back.run()); // If this fails halfway, the next run could not start in this world.
        h.startSequence().thenExecute(() -> {
            try {
                rig.level.getServer().saveEverything(true, true, true);
                Files.move(index, aside);
                Files.createDirectories(index.resolve("in the way"));
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            record[0] = record(rig, rig::upload);
            since[0] = System.nanoTime();
        }).thenIdle(60).thenWaitUntil(() -> await(h, System.nanoTime() - since[0] > 2_000_000_000L, "Too soon to tell")).thenExecute(() -> {
            IOUtilities.waitUntilIOWorkerComplete();
            boolean kept = Files.exists(record[0]);
            back.run();
            h.assertTrue(kept, "The record went before the index was written");
        }).thenWaitUntil(() -> gone(h, record[0])).thenExecute(() -> disk(rig, cargo, 0, rig.shop.machines.getFirst().pos, 7)).thenSucceed();
    }

    /** Whether a machine in safekeeping has left it since can only be told from a later record. So that one must not go first. */
    @GameTest(template = "empty", timeoutTicks = LONG, batch = "saver order")
    public static void neverBeforeAnOlderRecord(GameTestHelper h) {
        var rig = new Rig(h);
        String cargo = barrel(rig);
        var records = new Path[3];
        records[0] = MoveJournal.folder(rig.level.getServer()).resolve("1.nbt");
        var since = new long[1];
        h.startSequence().thenExecute(() -> {
            records[1] = record(rig, rig::upload);
            try {
                Files.write(records[0], new byte[] {1, 2, 3}); // Left over from an earlier start, which could not read it.
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }).thenWaitUntil(() -> await(h, records[1] != null && count(chunk(rig.storage, rig.shop.machines.getFirst().pos), cargo) == 7
                && listed(rig, rig.shop.machines.getFirst().pos), "Not on disk")).thenExecute(() -> since[0] = System.nanoTime())
                .thenWaitUntil(() -> await(h, System.nanoTime() - since[0] > 500_000_000L, "Too soon to tell")).thenExecute(() -> {
                    boolean both = Files.exists(records[0]) && Files.exists(records[1]);
                    MoveJournal.delete(records[0]);
                    h.assertTrue(both, "Did not wait for the older one");
                    records[2] = record(rig, () -> rig.withdraw(rig.shop.machines.getFirst()));
                }).thenWaitUntil(() -> gone(h, records[2])).thenExecute(() -> gone(h, records[1])).thenSucceed();
    }

    /** Seven diamonds in a barrel above the core, under a name nobody else has. */
    private static String barrel(Rig rig) {
        String name = UUID.randomUUID().toString();
        var cargo = new ItemStack(Items.DIAMOND, 7);
        cargo.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        rig.level.setBlockAndUpdate(rig.top, Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) rig.level.getBlockEntity(rig.top)).setItem(5, cargo);
        return name;
    }

    private static Selection box(Rig rig, BlockPos out, Vec3i size) {
        return new Selection(rig.level.dimension(), BoundingBox.fromCorners(out, out.offset(size).offset(-1, -1, -1)), out);
    }

    /** Makes one move and returns what it was written down in. */
    private static Path record(Rig rig, Runnable move) {
        Path folder = MoveJournal.folder(rig.level.getServer());
        var before = files(folder);
        move.run();
        var after = files(folder);
        after.removeAll(before);
        rig.h.assertTrue(after.size() == 1, after.size() + " records");
        return after.iterator().next();
    }

    private static Set<Path> files(Path folder) {
        if (!Files.isDirectory(folder)) return new HashSet<>();
        try (var files = Files.list(folder)) {
            return new HashSet<>(files.toList());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void gone(GameTestHelper h, @Nullable Path record) { await(h, record != null && !Files.exists(record), "Still on record"); }
    /** Every five minutes vanilla saves all bags at once, and the chests only within the next ten seconds. Whoever tells from a bag that we have saved must not run into that. */
    private static void calm(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(ObfuscationReflectionHelper.<Integer, MinecraftServer>getPrivateValue(MinecraftServer.class, level.getServer(), "ticksUntilAutosave") > 500, "Vanilla is about to save");
    }
    /** Test servers do not wait between ticks, but the disk needs its time. */
    static void await(GameTestHelper h, boolean done, String what) {
        if (!done) LockSupport.parkNanos(2_000_000);
        h.assertTrue(done, what);
    }

    /** So many of them above the core, so many in that bay, and the machine is in the index if it is not outside. */
    private static void disk(Rig rig, String cargo, int outside, BlockPos slot, int inside) {
        int out = count(chunk(rig.level, rig.top), cargo), in = count(chunk(rig.storage, slot), cargo);
        rig.h.assertTrue(out == outside && in == inside, "On disk there are " + out + " outside and " + in + " inside");
        rig.h.assertTrue(listed(rig, slot) == inside > 0, "On disk the index is wrong");
    }
    private static boolean listed(Rig rig, BlockPos slot) {
        return index(rig).all().stream().flatMap(room -> room.workshops.stream()).flatMap(shop -> shop.machines.stream()).anyMatch(machine -> machine.pos.equals(slot));
    }

    private static int count(Tag tag, String name) {
        if (tag instanceof ListTag list) return list.stream().mapToInt(each -> count(each, name)).sum();
        if (!(tag instanceof CompoundTag all)) return 0;
        if (all.getCompound("components").getString("minecraft:custom_name").contains(name)) return all.getInt("count");
        return all.getAllKeys().stream().mapToInt(key -> count(all.get(key), name)).sum();
    }

    /** With nothing in it if it was never saved. */
    private static CompoundTag chunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().chunkMap.read(new ChunkPos(pos)).join().orElseGet(CompoundTag::new);
    }
    private static CompoundTag tile(CompoundTag chunk, BlockPos pos) {
        return chunk.getList("block_entities", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .filter(tag -> tag.getInt("x") == pos.getX() && tag.getInt("y") == pos.getY() && tag.getInt("z") == pos.getZ()).findFirst().orElseThrow();
    }

    private static Path data(ServerLevel level, String name) {
        return DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("data/" + name + ".dat");
    }
    static ListTag bag(GameTestHelper h, ServerPlayer player) {
        Path bag = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
        h.assertTrue(Files.exists(bag), "His bag was not saved");
        return read(bag).getList("Inventory", Tag.TAG_COMPOUND);
    }
    private static CompoundTag file(ServerLevel level, String name) { return read(data(level, name)).getCompound("data"); }
    static RoomStore index(Rig rig) {
        // A new world has none at first.
        return Files.exists(data(rig.level, "appliedworkshops_rooms")) ? RoomStore.read(file(rig.level, "appliedworkshops_rooms"), rig.level.registryAccess()) : new RoomStore();
    }
    private static CompoundTag read(Path file) {
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
    private static long written(ServerLevel level) {
        try {
            return Files.getLastModifiedTime(data(level, "appliedworkshops_rooms")).toMillis();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** Both mods write places as three numbers in a row. */
    private static boolean knows(CompoundTag file, BlockPos pos) {
        return Pattern.compile("[;,]" + pos.getX() + "," + pos.getY() + "," + pos.getZ() + "[,\\]]").matcher(file.toString()).find();
    }
}
