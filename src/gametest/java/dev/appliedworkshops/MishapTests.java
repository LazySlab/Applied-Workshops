package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.me.cluster.IAEMultiBlock;
import appeng.menu.MenuOpener;
import appeng.menu.locator.MenuLocators;
import appeng.menu.me.common.MEStorageMenu;
import blusunrize.immersiveengineering.common.blocks.generic.PostBlock;
import com.google.common.collect.Sets;
import com.mojang.authlib.GameProfile;
import dev.appliedworkshops.AssetTests.Rig;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.registries.RegisterEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Ways to lose, double or lock up what players put into the rooms. Each of these failed when it was written.
 * To run them alone: -Ponly=MishapTests,MoveJournalTests
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class MishapTests {
    /** Somebody else has the screen of the machine open while its owner stores it. */
    @GameTest(template = "empty")
    public static void screenLeftOpen(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, block("mysticalagriculture:seed_reprocessor").defaultBlockState());
        withFriend(r, friend -> {
            use(friend, r.top);
            var menu = friend.containerMenu;
            h.assertTrue(menu != friend.inventoryMenu, "No screen");
            menu.setCarried(new ItemStack(Items.DIAMOND, 64));
            click(friend, 1, ClickType.PICKUP);
            h.assertTrue(menu.getSlot(1).getItem().getCount() == 64, "Did not take the diamonds");
            Machine m = r.upload();
            friend.tick(); // Closes screens that are not valid any more.
            click(friend, 1, ClickType.QUICK_MOVE);
            r.withdraw(m);
            use(friend, r.top);
            click(friend, 1, ClickType.QUICK_MOVE);
            int diamonds = friend.getInventory().countItem(Items.DIAMOND);
            h.assertTrue(diamonds == 64, "64 diamonds became " + diamonds);
        });
        h.succeed();
    }

    /** The same with a whole set. Whoever looks at something else, far away or at his own rooms, is left alone. */
    @GameTest(template = "empty")
    public static void screenLeftOpenOnASet(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        withFriend(r, friend -> {
            use(friend, at);
            var menu = friend.containerMenu;
            h.assertTrue(menu != friend.inventoryMenu && r.level.getBlockState(at).getValue(BarrelBlock.OPEN), "No screen");
            menu.setCarried(new ItemStack(Items.DIAMOND, 64));
            r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner));
            Machine m = r.shop.machines.get(0);
            h.assertTrue(friend.containerMenu == friend.inventoryMenu && friend.getInventory().countItem(Items.DIAMOND) == 64,
                    "Still has " + friend.containerMenu + " open, or lost what he held");
            h.assertTrue(!r.storage.getBlockState(m.pos).getValue(BarrelBlock.OPEN), "It went in with its lid open");
            r.ok(AreaMover.putBack(r.core, r.shop, m, r.owner));

            BlockPos other = at.west(4);
            r.level.setBlockAndUpdate(other, Blocks.CHEST.defaultBlockState());
            use(friend, other);
            var chest = friend.containerMenu;
            friend.setPos(at.getX() + 70, at.getY(), at.getZ());
            r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner));
            h.assertTrue(chest != friend.inventoryMenu && friend.containerMenu == chest, "Lost his screen from 70 blocks away");
            friend.setPos(r.owner.position());
            var own = r.place(r.top.west(3), friend).createMenu(7, friend.getInventory(), friend);
            friend.closeContainer();
            friend.containerMenu = own;
            r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
            h.assertTrue(friend.containerMenu == own, "Lost the screen of his own core");
        });
        h.succeed();
    }

    /** Whoever looks at something else goes on with that, however near. Only if nobody can tell what it is about, or right next to it, it is closed. */
    @GameTest(template = "empty")
    public static void othersKeepTheirScreens(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9)), other = at.west(4);
        r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        Runnable move = () -> {
            r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner));
            r.ok(AreaMover.putBack(r.core, r.shop, r.shop.machines.get(0), r.owner));
        };
        withFriend(r, friend -> {
            Consumer<String> keeps = what -> {
                var menu = friend.containerMenu;
                h.assertTrue(menu != friend.inventoryMenu, what + " has no screen");
                move.run();
                h.assertTrue(friend.containerMenu == menu, "Lost the screen of " + what);
                friend.closeContainer();
            };
            for (String id : List.of("minecraft:barrel", "minecraft:furnace", "minecraft:crafting_table", "ae2:inscriber", "mekanism:enrichment_chamber", "mysticalagriculture:seed_reprocessor",
                    "productivebees:centrifuge", "industrialforegoing:dissolution_chamber", "actuallyadditions:crusher")) {
                r.level.setBlockAndUpdate(other, block(id).defaultBlockState());
                use(friend, other);
                keeps.accept(id);
            }
            for (var half : List.of(ChestType.LEFT, ChestType.RIGHT)) {
                r.level.setBlock(half == ChestType.LEFT ? other : other.east(), Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.CHEST_TYPE, half), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
            use(friend, other);
            h.assertTrue(friend.containerMenu.slots.size() == 90, "Not a double chest");
            keeps.accept("a double chest");
            r.level.setBlockAndUpdate(other, Blocks.AIR.defaultBlockState());
            MenuOpener.open(MEStorageMenu.TYPE, friend, MenuLocators.forPart(PartHelper.setPart(r.level, other, Direction.UP, null, AEParts.TERMINAL.asItem())));
            keeps.accept("a terminal");

            friend.containerMenu = ChestMenu.threeRows(7, friend.getInventory());
            move.run();
            h.assertTrue(friend.containerMenu == friend.inventoryMenu, "Nobody knows what this is about");
            r.level.setBlockAndUpdate(at.west(), Blocks.CRAFTING_TABLE.defaultBlockState());
            use(friend, at.west());
            h.assertTrue(friend.containerMenu != friend.inventoryMenu, "No screen");
            move.run();
            h.assertTrue(friend.containerMenu == friend.inventoryMenu, "Some of these reach into what stands next to them");
        });
        h.succeed();
    }

    /** Only the one part of a crafting CPU that keeps the items is in the box. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void halfACraftingCpu(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos west = h.absolutePos(new BlockPos(8, 2, 9)), east = west.east();
        r.level.setBlockAndUpdate(west, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        r.level.setBlockAndUpdate(east, AEBlocks.CRAFTING_UNIT.block().defaultBlockState());
        var keeper = new BlockPos[1];
        Supplier<Integer> all = () -> dropped(r.level, west, Items.DIAMOND) + held(r.level, west, Items.DIAMOND);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(cpu(r.level, west).getCluster() != null && cpu(r.level, west).getCluster() == cpu(r.level, east).getCluster(), "Not formed"))
                .thenExecute(() -> {
                    // Such as the ingredients of a job that is waiting for its machines.
                    cpu(r.level, west).getCluster().craftingLogic.getInventory().insert(AEItemKey.of(Items.DIAMOND), 40, Actionable.MODULATE);
                    keeper[0] = cpu(r.level, west).isCoreBlock() ? west : east;
                    if (AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(keeper[0]), keeper[0]), r.owner) != null) h.succeed();
                }).thenIdle(20)
                .thenExecute(() -> r.ok(AreaMover.putBack(r.core, r.shop, r.shop.machines.get(0), r.owner)))
                .thenIdle(5).thenWaitUntil(() -> h.assertTrue(cpu(r.level, west).getCluster() != null && cpu(r.level, west).getCluster() == cpu(r.level, east).getCluster(), "Not formed again"))
                .thenExecute(() -> h.assertTrue(all.get() == 40, "40 diamonds became " + all.get() + ", " + dropped(r.level, west, Items.DIAMOND) + " of them on the ground"))
                .thenSucceed();
    }

    /** A crafting CPU in a place that is not loaded at the moment, as when its owner has gone to a core elsewhere. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void craftingCpuOutOfSight(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = far();
        var chunk = new ChunkPos(at);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        r.level.setBlockAndUpdate(at, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        var old = cpu(r.level, at);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.level.isLoaded(at) && cpu(r.level, at).getCluster() != null, "Not formed")).thenExecute(() -> {
            cpu(r.level, at).getCluster().craftingLogic.getInventory().insert(AEItemKey.of(Items.DIAMOND), 40, Actionable.MODULATE);
            cpu(r.level, at).saveChanges();
            r.level.setChunkForced(chunk.x, chunk.z, false);
        }).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at) && old.isRemoved(), "Still loaded")).thenWaitUntil(() -> // It may ask to wait a moment.
            r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner))
        ).thenIdle(20).thenExecute(() -> {
            int inside = held(r.storage, r.shop.machines.get(0).pos, Items.DIAMOND);
            h.assertTrue(inside == 40, "40 diamonds became " + inside);
        }).thenSucceed();
    }

    /** As a set, a hive with real bees is refused. On its own it is taken, and the bees leave it for the void. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void wildHive(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.BEE_NEST.defaultBlockState());
        r.level.setDayTime(6000); // At night they stay inside.
        var bee = new CompoundTag();
        bee.putString("id", "minecraft:bee");
        for (int i = 0; i < 3; i++) hive(r.level, r.top).storeBee(bee, 590, false);
        h.assertTrue(hive(r.level, r.top).getOccupantCount() == 3, "No bees");
        var error = MachineMover.upload(r.core, r.shop, r.owner);
        if (error != null) {
            h.succeed();
            return;
        }
        Machine m = r.shop.machines.get(0);
        h.startSequence().thenIdle(200).thenExecute(() -> {
            int left = hive(r.storage, m.pos).getOccupantCount();
            r.withdraw(m);
            int bees = hive(r.level, r.top).getOccupantCount() + r.level.getEntitiesOfClass(Bee.class, new AABB(r.top).inflate(16)).size();
            h.assertTrue(bees == 3, "3 bees became " + bees + ", in the room the hive held " + left);
        }).thenSucceed();
    }

    /** Its old screen still empties the centrifuge that has gone, and that one then writes itself back into the world. */
    @GameTest(template = "empty")
    public static void centrifugeOutOfAnOldScreen(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, block("productivebees:heated_centrifuge").defaultBlockState());
        var comb = new ItemStack(item("productivebees:honeycomb_powdery"), 16);
        var handler = (IItemHandlerModifiable) Caps.at(r.level, ForgeCapabilities.ITEM_HANDLER, r.top, null);
        h.assertTrue(handler.insertItem(1, comb.copy(), false).isEmpty(), "Did not take the combs");
        withFriend(r, friend -> {
            use(friend, r.top);
            h.assertTrue(friend.containerMenu != friend.inventoryMenu, "No screen");
            r.upload();
            friend.tick(); // Closes screens that are not valid any more.
            for (int slot = 0; slot < friend.containerMenu.slots.size(); slot++) {
                if (friend.containerMenu.getSlot(slot).getItem().is(comb.getItem())) click(friend, slot, ClickType.QUICK_MOVE);
            }
            h.assertTrue(r.level.isEmptyBlock(r.top), "There are two centrifuges now, one stored and one new: " + r.level.getBlockState(r.top));
        });
        h.succeed();
    }

    /** Breaking any part of a post takes all four blocks and drops one post. Without its foot, every part is a post of its own. */
    @GameTest(template = "empty")
    public static void postWithoutItsFoot(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos foot = h.absolutePos(new BlockPos(9, 2, 9));
        Item post = item("immersiveengineering:steel_post");
        r.level.setBlockAndUpdate(foot.below(), Blocks.STONE.defaultBlockState());
        for (boolean cut : new boolean[] {false, true}) {
            r.owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(post));
            r.owner.getMainHandItem().useOn(new UseOnContext(r.owner, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atBottomCenterOf(foot), Direction.UP, foot.below(), false)));
            h.assertTrue(r.level.getBlockState(foot.above(3)).is(r.level.getBlockState(foot).getBlock()), "No post of four blocks");
            if (cut && AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(foot), foot), r.owner) != null) break;
            for (int i = 0; i < 4; i++) r.level.destroyBlock(foot.above(i), true, r.owner);
            if (cut) {
                r.ok(AreaMover.putBack(r.core, r.shop, r.shop.machines.get(0), r.owner));
                r.level.destroyBlock(foot, true, r.owner);
            }
            int posts = dropped(r.level, foot, post);
            h.assertTrue(posts == 1, "1 post became " + posts + (cut ? ", with its foot in a room" : ""));
            r.level.getEntitiesOfClass(ItemEntity.class, new AABB(foot).inflate(6)).forEach(ItemEntity::discard);
        }
        h.succeed();
    }

    /** The base of a piston that is pushed out, without its head. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void pistonWithoutItsHead(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos base = h.absolutePos(new BlockPos(8, 2, 9)), head = base.east(), power = base.below();
        r.level.setBlockAndUpdate(base, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
        r.level.setBlockAndUpdate(power, Blocks.REDSTONE_BLOCK.defaultBlockState());
        h.startSequence().thenIdle(10).thenExecute(() -> {
            h.assertTrue(r.level.getBlockState(head).is(Blocks.PISTON_HEAD), "Not pushed out: " + r.level.getBlockState(head));
            if (AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(base), base), r.owner) != null) h.succeed();
            r.level.removeBlock(power, false);
        }).thenIdle(5).thenExecute(() -> {
            r.level.setBlockAndUpdate(head, Blocks.OBSIDIAN.defaultBlockState()); // The head has gone, and the place is free.
            r.ok(AreaMover.putBack(r.core, r.shop, r.shop.machines.get(0), r.owner));
            r.level.setBlockAndUpdate(base.west(), Blocks.STONE.defaultBlockState()); // The piston hears of something nearby and pulls back.
        }).thenIdle(20).thenExecute(() -> h.assertTrue(r.level.getBlockState(head).is(Blocks.OBSIDIAN), "The piston took the obsidian: " + r.level.getBlockState(head))).thenSucceed();
    }

    /** A crafting CPU goes home while nobody is there. Its chunk is let go before the CPU ever wakes up. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void craftingCpuGoesHomeUnseen(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = far();
        var chunk = new ChunkPos(at);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        r.level.setBlockAndUpdate(at, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        var back = new BlockEntity[1];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.level.isLoaded(at) && cpu(r.level, at).getCluster() != null, "Not formed")).thenExecute(() -> {
            cpu(r.level, at).getCluster().craftingLogic.getInventory().insert(AEItemKey.of(Items.DIAMOND), 40, Actionable.MODULATE);
        }).thenWaitUntil(() -> { // It may ask to wait a moment.
            r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner));
            r.level.setChunkForced(chunk.x, chunk.z, false);
        }).thenIdle(20).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at), "Still loaded")).thenExecute(() ->
            h.assertTrue(held(r.storage, r.shop.machines.get(0).pos, Items.DIAMOND) == 40, "Already lost on the way in")
        ).thenWaitUntil(() -> {
            r.ok(AreaMover.putBack(r.core, r.shop, r.shop.machines.get(0), r.owner));
            back[0] = r.level.getBlockEntity(at);
        }).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at) && back[0].isRemoved(), "Still loaded")).thenExecute(() -> r.level.setChunkForced(chunk.x, chunk.z, true))
                .thenWaitUntil(() -> h.assertTrue(r.level.isLoaded(at) && cpu(r.level, at).getCluster() != null, "Not formed again")).thenIdle(5).thenExecute(() -> {
            int now = held(r.level, at, Items.DIAMOND);
            r.level.setChunkForced(chunk.x, chunk.z, false);
            h.assertTrue(now == 40, "40 diamonds became " + now);
        }).thenSucceed();
    }

    /** Something lies on top of a machine inside while the core is not loaded, and the owner puts the set down with the tool. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void itemsLeftBehindInASleepingRoom(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = far(), barrel = h.absolutePos(new BlockPos(8, 2, 9)), elsewhere = h.absolutePos(new BlockPos(10, 3, 5));
        var chunk = new ChunkPos(at);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        var core = r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        var room = core.room();
        room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var shop = room.workshops.get(0);
        r.level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
        var inside = new BlockPos[1];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.level.shouldTickBlocksAt(chunk.toLong()), "Core not there")).thenIdle(20).thenExecute(() -> {
            r.owner.setPos(at.getX() + 0.5, at.getY(), at.getZ() - 1.5);
            r.ok(AreaMover.store(core, shop, new Selection(r.level.dimension(), new BoundingBox(barrel), barrel), r.owner));
            inside[0] = shop.machines.get(0).pos;
        }).thenIdle(20).thenExecute(() -> r.storage.addFreshEntity(new ItemEntity(r.storage, inside[0].getX() + 0.5, inside[0].getY() + 1, inside[0].getZ() + 0.5,
                new ItemStack(Items.DIAMOND, 5), 0, 0, 0))).thenIdle(100).thenExecute(() -> {
            // On top of something with an inside, as on a belt, they are left to wait.
            h.assertTrue(dropped(r.storage, inside[0], Items.DIAMOND) == 5 && shop.remainders.isEmpty(), "They did not stay there");
            r.level.setChunkForced(chunk.x, chunk.z, false);
            r.owner.setPos(r.top.getX(), r.top.getY(), r.top.getZ());
        }).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at) && !r.storage.isLoaded(inside[0]) && core.isRemoved(), "Still loaded")).thenWaitUntil(() -> {
            var home = (CoreBlockEntity) r.level.getBlockEntity(at); // As the tool does it. It may ask to wait a moment.
            r.ok(AreaMover.place(home, shop, shop.machines.get(0), r.owner, elsewhere));
        }).thenIdle(200).thenExecute(() -> r.level.setChunkForced(chunk.x, chunk.z, true)).thenIdle(200).thenExecute(() -> {
            r.level.setChunkForced(chunk.x, chunk.z, false);
            h.assertTrue(dropped(r.level, elsewhere, Items.DIAMOND) == 5 || !shop.remainders.isEmpty(), "5 diamonds stay behind in a place that belongs to nobody any more");
        }).thenSucceed();
    }

    /** A hopper inside that cannot get rid of something tries again every tick, and each time it asks for the core. Once nobody is there any more, that is no reason to stay. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void aFullHopperLetsTheCoreSleep(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = far(), hopper = h.absolutePos(new BlockPos(8, 2, 9));
        var chunk = new ChunkPos(at);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        var core = r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        core.room().upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var shop = core.room().workshops.get(0);
        r.level.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState());
        ((Container) r.level.getBlockEntity(hopper)).setItem(0, new ItemStack(Items.DIAMOND, 5));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.level.shouldTickBlocksAt(chunk.toLong()), "Core not there")).thenIdle(20).thenExecute(() -> {
            r.owner.setPos(at.getX() + 0.5, at.getY(), at.getZ() - 1.5);
            r.ok(AreaMover.store(core, shop, new Selection(r.level.dimension(), new BoundingBox(hopper), hopper), r.owner));
            MarkTests.out(h, shop, Direction.DOWN, shop.machines.get(0).pos);
        }).thenIdle(40).thenExecute(() -> {
            h.assertTrue(((Container) r.storage.getBlockEntity(shop.machines.get(0).pos)).countItem(Items.DIAMOND) == 5, "There is no network that could have taken them");
            r.level.setChunkForced(chunk.x, chunk.z, false);
            r.owner.setPos(r.top.getX(), r.top.getY(), r.top.getZ());
        }).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(at) && core.isRemoved() && !r.storage.isLoaded(shop.machines.get(0).pos), "Still loaded")).thenSucceed();
    }

    /** Servers often put the middle of the world border at their spawn, and the rooms used to have the border of the overworld. */
    @GameTest(template = "empty")
    public static void borderAroundAnotherPlace(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos top = far(), at = top.offset(4, 0, 4); // Among the other tests, the first rooms would be inside of it.
        var chunk = new ChunkPos(top);
        r.level.setChunkForced(chunk.x, chunk.z, true);
        var core = r.relocate(top.below(), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        core.room().upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var shop = core.room().workshops.get(0);
        r.owner.setPos(top.getX() + 0.5, top.getY(), top.getZ() - 1.5);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(r.level.shouldTickBlocksAt(chunk.toLong()) && Awake.running(r.level, BoundingBox.fromCorners(top, at)), "Core not there")).thenIdle(20).thenExecute(() -> {
            var border = r.level.getWorldBorder();
            double x = border.getCenterX(), z = border.getCenterZ(), size = border.getSize();
            try {
                // Nobody else gets a turn while it is like this.
                for (boolean shrinks : new boolean[] {false, true}) {
                    border.setCenter(top.getX(), top.getZ());
                    if (shrinks) border.lerpSizeBetween(200, 100, 100_000);
                    else border.setSize(200);
                    for (BlockPos pos : List.of(top, at)) r.level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
                    r.ok(MachineMover.upload(core, shop, r.owner));
                    r.ok(AreaMover.store(core, shop, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner));
                    for (Machine m : List.copyOf(shop.machines)) {
                        h.assertTrue(!border.isWithinBounds(m.pos) && r.storage.getWorldBorder().isWithinBounds(m.pos), "It cannot work at " + m.pos);
                        r.ok(MachineMover.withdraw(core, shop, m, r.owner));
                    }
                }
            } finally {
                border.setCenter(x, z);
                border.setSize(size);
                r.level.setChunkForced(chunk.x, chunk.z, false);
            }
        }).thenSucceed();
    }

    /**
     * A block of PneumaticCraft looks for its entity when the level asks how much light it swallows, and the level invents
     * a blank one. As it leaves the way a piston would take it, that one stays behind in thin air. In the charging station
     * it takes the whole server down a tick later.
     */
    @GameTest(template = "empty")
    public static void somethingStaysWhereTheMachineWas(GameTestHelper h) {
        var r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Camouflaged.block.defaultBlockState());
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        gone(h, r.level, r.top);
        Machine m = r.shop.machines.get(0);
        Consumer<BlockEvent.EntityPlaceEvent> claim = event -> { if (event.getPos().equals(r.top)) event.setCanceled(true); };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
        try {
            refused(h, "protected", MachineMover.withdraw(r.core, r.shop, m, r.owner));
        } finally {
            MinecraftForge.EVENT_BUS.unregister(claim);
        }
        gone(h, r.level, r.top); // It was put there to ask whether it may be.
        r.ok(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        gone(h, r.storage, m.pos);

        // The same as a set.
        r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(r.top), r.top), r.owner));
        gone(h, r.level, r.top);
        m = r.shop.machines.get(0);
        r.ok(AreaMover.putBack(r.core, r.shop, m, r.owner));
        gone(h, r.storage, m.pos);

        // This one even refuses to go when it is tried in the room, and must not stay there either.
        Camouflaged.complains = true;
        try {
            refused(h, "needs_neighbors", MachineMover.upload(r.core, r.shop, r.owner));
        } finally {
            Camouflaged.complains = false;
        }
        gone(h, r.storage, Camouflaged.last);
        h.assertTrue(r.level.getBlockEntity(r.top) instanceof Container && r.room.used() == 0, "It did not stay where it was");
        h.succeed();
    }
    private static void gone(GameTestHelper h, ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkAt(pos);
        var left = chunk.getBlockEntities().get(pos);
        Map<BlockPos, ?> tickers = ObfuscationReflectionHelper.getPrivateValue(LevelChunk.class, chunk, "tickersInLevel");
        boolean works = tickers.containsKey(pos);
        chunk.removeBlockEntity(pos);
        h.assertTrue(level.isEmptyBlock(pos) && left == null && !works, "It has gone, but there still is " + left + (works ? " at work" : "") + " in " + level.getBlockState(pos) + " in " + level.dimension().location());
    }

    /** What has gone from a room, whoever took it, is no reason to keep its bay for good. Something else in its place is. */
    @GameTest(template = "empty")
    public static void emptyBay(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        for (boolean set : new boolean[] {false, true}) {
            if (set) {
                r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
                r.level.setBlockAndUpdate(at.above(), Blocks.BARREL.defaultBlockState());
                r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.above()), at), r.owner));
            } else {
                r.barrel();
                r.ok(MachineMover.upload(r.core, r.shop, r.owner));
            }
            Machine m = r.shop.machines.get(0);
            m.surges = 3;
            for (BlockPos pos : set ? List.of(m.pos, m.pos.above()) : List.of(m.pos)) {
                r.storage.removeBlockEntity(pos);
                r.storage.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            }
            if (!set) refused(h, "machine_missing", MachineMover.withdraw(r.core, r.shop, m, r.owner));
            h.assertTrue(r.shop.machines.contains(m), "Forgot a place with something in it");
            for (BlockPos pos : List.of(m.pos, m.pos.above())) if (r.storage.getBlockState(pos).is(Blocks.STONE)) r.storage.setBlock(pos, MachineMover.AIR, 2);
            var bag = r.owner.getInventory();
            for (int slot = 0; slot < bag.items.size(); slot++) bag.items.set(slot, new ItemStack(Items.DIRT, 64));
            refused(h, "inventory_full", MachineMover.withdraw(r.core, r.shop, m, r.owner));
            h.assertTrue(r.shop.machines.contains(m) && m.surges == 3, "The surges are lost");
            bag.clearContent();
            refused(h, "nothing_left", MachineMover.withdraw(r.core, r.shop, m, r.owner));
            h.assertTrue(r.room.used() == 0 && r.shop.machines.isEmpty() && bag.countItem(SoulBoost.items(1).getItem()) == 3, "Its bay is still taken, or its surges are lost");
            h.assertTrue(BlockPos.betweenClosedStream(m.box().inflatedBy(1)).allMatch(r.storage::isEmptyBlock), "Its ports are still there");
            bag.clearContent();
        }
        h.succeed();
    }

    /** A core inside a compact machine must not take in compact machines: one of them is the way to it. The walls in there are like bedrock, and those one can build with are blocks like any other. */
    @GameTest(template = "empty")
    public static void coreInsideACompactMachine(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9)), below = new BlockPos(at.getX(), 64, at.getZ());
        var inside = r.level.getServer().getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation("compactmachines:compact_world")));
        var machine = Compact.block.defaultBlockState();
        r.level.setBlockAndUpdate(at, machine);
        inside.setBlockAndUpdate(below, AppliedWorkshops.CORE.get().defaultBlockState());
        inside.setBlockAndUpdate(below.above(), machine);
        BlockPos walls = below.east(2);
        inside.setBlockAndUpdate(walls, Compact.solid.defaultBlockState());
        inside.setBlockAndUpdate(walls.east(), Blocks.BEDROCK.defaultBlockState());
        inside.setBlockAndUpdate(walls.east(2), machine);
        inside.setBlockAndUpdate(walls.east(3), Compact.wall.defaultBlockState());
        var core = (CoreBlockEntity) inside.getBlockEntity(below);
        core.bind(Room.create(inside, below, r.owner.getUUID()));
        core.room().upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var shop = new Workshop("");
        core.room().workshops.add(shop);
        var outer = new Selection(r.level.dimension(), new BoundingBox(at), at);
        var here = r.owner.position();
        r.owner.setServerLevel(inside);
        r.owner.setPos(below.getX() + 0.5, below.getY(), below.getZ() - 1.5);
        Function<BlockPos, Component> marked = pos -> {
            var tool = new ItemStack(AreaTool.ITEM.get());
            r.ok(AreaTool.mark(r.owner, tool, pos));
            return AreaTool.frame(tool).verdict().reason();
        };
        // On a busy server either place may take a moment to wake up.
        h.startSequence().thenWaitUntil(() -> refused(h, "around_core", AreaMover.store(core, shop, outer, r.owner)))
                .thenWaitUntil(() -> refused(h, "around_core", MachineMover.upload(core, shop, r.owner)))
                .thenWaitUntil(() -> {
                    refused(h, "unbreakable", marked.apply(walls));
                    refused(h, "unbreakable", marked.apply(walls.east()));
                    refused(h, "around_core", marked.apply(walls.east(2)));
                    r.ok(marked.apply(walls.east(3)));
                }).thenExecute(() -> inside.setBlockAndUpdate(below.above(), Compact.solid.defaultBlockState()))
                .thenWaitUntil(() -> refused(h, "unbreakable", MachineMover.upload(core, shop, r.owner)))
                .thenExecute(() -> inside.setBlockAndUpdate(below.above(), Blocks.BARREL.defaultBlockState()))
                .thenWaitUntil(() -> h.assertTrue(MachineMover.upload(core, shop, r.owner) == null, "Not even a barrel goes in")).thenExecute(() -> {
                    r.owner.setServerLevel(r.level);
                    r.owner.setPos(here);
                }).thenWaitUntil(() -> h.assertTrue(AreaMover.store(r.core, r.shop, outer, r.owner) == null, "From the outside there is nothing wrong with it")).thenSucceed();
    }

    /**
     * Of a thing that is two blocks high, one click with the tool marks only the block that was clicked. Neither half stays
     * without the other, just like Powah's player transmitter, and what is not there any more keeps its bay for good.
     */
    @GameTest(template = "empty")
    public static void halfOfATower(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos foot = h.absolutePos(new BlockPos(9, 3, 9));
        r.level.setBlockAndUpdate(foot, Tower.block.defaultBlockState());
        h.assertTrue(r.level.getBlockState(foot.above()).is(Tower.block), "Not two blocks high");
        AreaMover.store(r.core, r.shop, Structures.at(r.level, foot), r.owner);
        h.startSequence().thenIdle(5).thenExecute(() -> {
            long left = Stream.of(foot, foot.above()).filter(pos -> r.level.getBlockState(pos).is(Tower.block)).count();
            for (Machine m : r.shop.machines) left += BlockPos.betweenClosedStream(m.box()).filter(pos -> r.storage.getBlockState(pos).is(Tower.block)).count();
            h.assertTrue(left == 2, "Of its two blocks there are " + left + " left, and " + r.room.used() + " bay is taken");
        }).thenSucceed();
    }

    /** Things of more than one block: whichever part is clicked, the tool marks all of it, and no part goes anywhere alone. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everyPartOfAThing(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = h.absolutePos(new BlockPos(9, 30, 9));
        var east = Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var piston = Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.UP).setValue(PistonBaseBlock.EXTENDED, true);
        var head = Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, Direction.UP).setValue(PistonHeadBlock.TYPE, PistonType.STICKY);
        var things = new LinkedHashMap<String, Map<BlockPos, BlockState>>();
        things.put("top", Map.of(at, Tower.block.defaultBlockState(), at.above(), Tower.block.defaultBlockState().setValue(Tower.TOP, true)));
        things.put("part", Map.of(at, Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.BOTTOM), at.above(), Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.TOP)));
        things.put("door", Map.of(at, Blocks.OAK_DOOR.defaultBlockState(), at.above(), Blocks.OAK_DOOR.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)));
        things.put("bed", Map.of(at, bed, at.east(), bed.setValue(BlockStateProperties.BED_PART, BedPart.HEAD)));
        things.put("chest", Map.of(at, east.setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT), at.east(), east.setValue(BlockStateProperties.CHEST_TYPE, ChestType.RIGHT)));
        things.put("piston", Map.of(at, piston, at.above(), head));
        var desk = Desk.block.defaultBlockState();
        things.put("desk", Map.of(at, desk.setValue(Desk.MAIN, true), at.east(), desk));
        for (var thing : things.entrySet()) {
            r.level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 18);
            thing.getValue().forEach((pos, state) -> r.level.setBlock(pos, state, 18));
            whole(r, thing.getKey(), thing.getValue().keySet(), at.below());
            thing.getValue().keySet().forEach(pos -> wipe(r.level, pos));
        }
        // Two in a row. Nobody can tell which of them belong together.
        for (int x = 0; x < 4; x++) r.level.setBlock(at.east(x), desk.setValue(Desk.MAIN, x % 2 == 0), 18);
        refused(h, "incomplete", AreaRules.check(r.level, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.east()), at), r.owner).reason());
        r.ok(AreaRules.check(r.level, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.east(3)), at), r.owner).reason());
        for (int x = 0; x < 4; x++) wipe(r.level, at.east(x));

        // Not all of it is there yet, or any more.
        r.level.setBlock(at, piston, 18);
        r.level.setBlock(at.above(), Blocks.MOVING_PISTON.defaultBlockState(), 18);
        refused(h, "incomplete", AreaRules.check(r.level, new Selection(r.level.dimension(), new BoundingBox(at), at), r.owner).reason());
        refused(h, "unbreakable", AreaRules.check(r.level, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.above()), at), r.owner).reason());
        wipe(r.level, at.above());
        wipe(r.level, at);

        // These only look like it.
        var stairs = Blocks.OAK_STAIRS.defaultBlockState();
        var slab = Blocks.OAK_SLAB.defaultBlockState();
        var trapdoor = Blocks.OAK_TRAPDOOR.defaultBlockState();
        var girder = Girder.block.defaultBlockState();
        for (var pair : List.of(List.of(stairs, stairs.setValue(BlockStateProperties.HALF, Half.TOP)), List.of(slab, slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP)),
                List.of(trapdoor, trapdoor.setValue(BlockStateProperties.HALF, Half.TOP)), List.of(girder, girder.setValue(Tower.TOP, true)),
                List.of(Blocks.BARREL.defaultBlockState(), Blocks.BARREL.defaultBlockState()),
                List.of(Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.BOTTOM), Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.BOTTOM)),
                List.of(Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.TOP), Pair.block.defaultBlockState().setValue(Pair.PART, Pair.Part.BOTTOM)))) {
            r.level.setBlock(at, pair.get(0), 18);
            r.level.setBlock(at.above(), pair.get(pair.size() - 1), 18);
            for (BlockPos pos : List.of(at, at.above())) {
                h.assertTrue(Structures.at(r.level, pos).box().equals(new BoundingBox(pos)), "Takes these for one: " + pair);
                r.ok(AreaRules.check(r.level, Structures.at(r.level, pos), r.owner).reason());
            }
            wipe(r.level, at.above());
            wipe(r.level, at);
        }

        // On its own it is refused as well, and the message sends the player to the tool.
        r.level.setBlockAndUpdate(r.top, Tower.block.defaultBlockState());
        refused(h, "multiblock", MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(r.level.getBlockState(r.top).is(Tower.block) && r.level.getBlockState(r.top.above()).is(Tower.block), "Took it apart");
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        r.ok(AreaMover.store(r.core, r.shop, Structures.at(r.level, r.top.above()), r.owner));
        Machine m = r.shop.machines.get(0);
        h.assertTrue(m.main().equals(m.pos), "The half without anything inside was made the main one");
        r.ok(AreaMover.putBack(r.core, r.shop, m, r.owner));
        h.startSequence().thenIdle(3).thenExecute(() -> h.assertTrue(r.level.getBlockState(r.top).is(Tower.block) && r.level.getBlockState(r.top.above()).is(Tower.block), "It fell apart at home")).thenSucceed();
    }

    /** The same with those that have to find each other first. The arms of a post are up at its top. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void everyPartOfANetworkThing(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = h.absolutePos(new BlockPos(5, 30, 9)), cpu = at.east(4), pylons = at.above(8), ring = pylons.east(4);
        var post = block("immersiveengineering:steel_post").defaultBlockState();
        r.level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 18);
        var posts = new LinkedHashSet<BlockPos>();
        for (int y = 0; y < 4; y++) {
            r.level.setBlock(at.above(y), post.setValue(PostBlock.POST_SLAVE, y), 18);
            posts.add(at.above(y));
        }
        for (Direction side : List.of(Direction.EAST, Direction.WEST)) {
            r.level.setBlock(at.above(3).relative(side), post.setValue(PostBlock.POST_SLAVE, 3).setValue(PostBlock.HORIZONTAL_OFFSET, PostBlock.HorizontalOffset.get(side)), 18);
            posts.add(at.above(3).relative(side));
        }
        r.level.setBlockAndUpdate(cpu, AEBlocks.CRAFTING_UNIT.block().defaultBlockState());
        r.level.setBlockAndUpdate(cpu.east(), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
        r.level.setBlockAndUpdate(cpu.east(2), AEBlocks.CRAFTING_ACCELERATOR.block().defaultBlockState());
        for (int x = 0; x < 3; x++) r.level.setBlockAndUpdate(pylons.east(x), AEBlocks.SPATIAL_PYLON.block().defaultBlockState());
        for (BlockPos pos : BlockPos.betweenClosed(ring, ring.offset(2, 2, 0))) {
            r.level.setBlockAndUpdate(pos, (pos.equals(ring.offset(1, 1, 0)) ? AEBlocks.QUANTUM_LINK : AEBlocks.QUANTUM_RING).block().defaultBlockState());
        }
        Predicate<BlockPos> formed = pos -> r.level.getBlockEntity(pos) instanceof IAEMultiBlock<?> part && part.getCluster() != null;
        h.startSequence().thenWaitUntil(() -> h.assertTrue(formed.test(cpu) && formed.test(pylons) && formed.test(ring), "Not formed")).thenExecute(() -> {
            whole(r, "post", posts, at.below());
            whole(r, "cpu", Set.of(cpu, cpu.east(), cpu.east(2)), cpu);
            whole(r, "pylons", Set.of(pylons, pylons.east(), pylons.east(2)), pylons);
            whole(r, "ring", BlockPos.betweenClosedStream(ring, ring.offset(2, 2, 0)).map(BlockPos::immutable).collect(Collectors.toSet()), ring);

            // It says which block to click next, the closest one, and not a name that all of them have.
            Function<BlockPos, Component> alone = pos -> AreaRules.check(r.level, new Selection(r.level.dimension(), new BoundingBox(pos), pos), r.owner).reason();
            Component unit = AEBlocks.CRAFTING_UNIT.block().getName(), storage = AEBlocks.CRAFTING_STORAGE_1K.block().getName(), accelerator = AEBlocks.CRAFTING_ACCELERATOR.block().getName();
            h.assertTrue(alone.apply(cpu).equals(AppliedWorkshops.message("incomplete", unit, storage)), "Says " + alone.apply(cpu));
            h.assertTrue(alone.apply(cpu.east(2)).equals(AppliedWorkshops.message("incomplete", accelerator, storage)), "Says " + alone.apply(cpu.east(2)));
            h.assertTrue(alone.apply(pylons).equals(AppliedWorkshops.message("incomplete", AEBlocks.SPATIAL_PYLON.block().getName(), AppliedWorkshops.message("rest"))), "Says " + alone.apply(pylons));
        }).thenSucceed();
    }
    /** Every part marks all of them, all of them may go together with what they stand on, and none may go alone. */
    private static void whole(Rig r, String name, Set<BlockPos> parts, BlockPos floor) {
        var box = BoundingBox.encapsulatingPositions(parts).orElseThrow();
        for (BlockPos pos : parts) {
            var found = Structures.at(r.level, pos);
            r.h.assertTrue(found.box().equals(box), name + ": a click on " + r.level.getBlockState(pos) + " marks " + found.box() + " and not " + box);
            var cut = AreaRules.check(r.level, new Selection(r.level.dimension(), new BoundingBox(pos), pos), r.owner);
            refused(r.h, "incomplete", cut.reason());
            r.h.assertTrue(cut.bad().equals(List.of(pos)), name + ": marks " + cut.bad());
        }
        box.encapsulate(floor);
        r.ok(AreaRules.check(r.level, new Selection(r.level.dimension(), box, floor), r.owner).reason());
    }
    private static void wipe(ServerLevel level, BlockPos pos) {
        level.removeBlockEntity(pos);
        level.setBlock(pos, MachineMover.AIR, 18 | Block.UPDATE_SUPPRESS_DROPS);
    }

    /** A bed goes in alone, its crop drops, and an empty bed looks as busy as any. Torches and signs may fall. */
    @GameTest(template = "empty")
    public static void cropOnItsBed(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        var bed = block("industrialforegoing:hydroponic_bed").defaultBlockState();
        Function<Integer, AreaRules.Verdict> check = high -> AreaRules.check(r.level, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.offset(2, high - 1, 0)), at), r.owner);
        for (var plant : List.of(Blocks.WHEAT, Blocks.SUGAR_CANE, Blocks.NETHER_WART, Blocks.CACTUS, Blocks.OAK_SAPLING)) {
            r.level.setBlockAndUpdate(at, bed);
            r.level.setBlockAndUpdate(at.above(), plant.defaultBlockState());
            h.assertTrue(r.level.getBlockState(at.above()).is(plant), plant + " does not grow there");
            var verdict = check.apply(2);
            h.assertTrue(verdict.reason() == null && verdict.machines().isEmpty() && verdict.bays() == 1, plant + " can stay behind: " + verdict);
            h.assertTrue(check.apply(1).reason().equals(AppliedWorkshops.message("incomplete", bed.getBlock().getName(), plant.getName())), plant + ": " + check.apply(1).reason());
            wipe(r.level, at.above());
        }
        // A bay for each of them, just as if it had no crop. Only those without can come alone, and who framed three is not offered one.
        for (int x = 0; x < 4; x++) r.level.setBlockAndUpdate(at.east(x), bed);
        for (int x = 0; x < 2; x++) r.level.setBlockAndUpdate(at.offset(x, 1, 0), Blocks.WHEAT.defaultBlockState());
        var three = check.apply(2);
        h.assertTrue(three.bays() == 3 && three.machines().isEmpty() && three.reason() == null, "Counted wrong: " + three);
        r.ok(AreaMover.storeEach(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.offset(3, 1, 0)), at), r.owner));
        h.assertTrue(r.room.used() == 2 && r.level.isEmptyBlock(at.east(2)) && r.level.isEmptyBlock(at.east(3)) && r.level.getBlockState(at.above()).is(Blocks.WHEAT) && r.level.getBlockState(at.offset(1, 1, 0)).is(Blocks.WHEAT), "Took a bed and left its crop");
        refused(h, "none_to_store", AreaMover.storeEach(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.offset(1, 1, 0)), at), r.owner));
        // The crop was clicked first, but the bed is what it is about.
        r.ok(AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), BoundingBox.fromCorners(at, at.offset(1, 1, 0)), at.above()), r.owner));
        h.assertTrue(r.shop.machines.get(r.shop.machines.size() - 1).icon.is(bed.getBlock().asItem()), "Shown as " + r.shop.machines.get(r.shop.machines.size() - 1).icon);

        r.level.setBlockAndUpdate(r.top, bed);
        r.level.setBlockAndUpdate(r.top.above(), Blocks.WHEAT.defaultBlockState());
        refused(h, "planted", MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(r.level.getBlockState(r.top.above()).is(Blocks.WHEAT), "The crop fell off");
        wipe(r.level, r.top.above());
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));

        r.level.setBlockAndUpdate(at, Blocks.FURNACE.defaultBlockState());
        r.level.setBlockAndUpdate(at.above(), Blocks.TORCH.defaultBlockState());
        r.level.setBlockAndUpdate(at.south(), Blocks.OAK_WALL_SIGN.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        r.level.setBlockAndUpdate(at.offset(1, -1, 0), Blocks.DIRT.defaultBlockState());
        r.level.setBlockAndUpdate(at.east(), Blocks.POPPY.defaultBlockState()); // Next to it, but standing on its own feet.
        h.assertTrue(check.apply(1).machines().equals(List.of(at)), "A torch, a sign and a flower keep a furnace from going in: " + check.apply(1));
        h.succeed();
    }

    /** One casing holds the fuel of a whole reactor. Which one, and where the reactor ends, only its own mod can tell. */
    @GameTest(template = "empty")
    public static void partOfAReactor(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        for (BlockPos pos : BlockPos.betweenClosed(at, at.offset(3, 1, 0))) { // Two of them, side by side.
            r.level.setBlockAndUpdate(pos, Casing.block.defaultBlockState());
            ((MultiblockPart) r.level.getBlockEntity(pos)).reactor = pos.getX() < at.getX() + 2 ? "left" : "right";
        }
        var left = BoundingBox.fromCorners(at, at.offset(1, 1, 0));
        for (BlockPos pos : BlockPos.betweenClosed(at, at.offset(1, 1, 0))) {
            h.assertTrue(Structures.at(r.level, pos).box().equals(left), "Marks " + Structures.at(r.level, pos).box());
            refused(h, "incomplete", AreaMover.store(r.core, r.shop, new Selection(r.level.dimension(), new BoundingBox(pos), pos.immutable()), r.owner));
        }
        r.ok(AreaMover.store(r.core, r.shop, Structures.at(r.level, at), r.owner));
        h.assertTrue(r.level.isEmptyBlock(at.east()) && r.level.getBlockState(at.east(2)).is(Casing.block), "Took the wrong one");
        h.succeed();
    }

    /** Reactors of Powah are 36 blocks of one kind, and the core of one goes on working without the others. Alone it is taken for a machine like any other. */
    @GameTest(template = "empty")
    public static void coreOfAReactor(GameTestHelper h) {
        var r = new Rig(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        BlockPos at = h.absolutePos(new BlockPos(9, 3, 9));
        Function<BlockPos, AreaRules.Verdict> check = pos -> AreaRules.check(r.level, new Selection(r.level.dimension(), new BoundingBox(pos), pos), r.owner);
        for (BlockPos core : List.of(at, r.top)) for (BlockPos pos : BlockPos.betweenClosed(core, core.offset(1, 1, 0))) {
            r.level.setBlockAndUpdate(pos, Shell.block.defaultBlockState());
            ((Shell.Part) r.level.getBlockEntity(pos)).core = pos.equals(core) ? null : core;
        }
        for (BlockPos pos : BlockPos.betweenClosedStream(at, at.offset(1, 1, 0)).map(BlockPos::immutable).toList()) {
            h.assertTrue(Structures.at(r.level, pos).box().equals(BoundingBox.fromCorners(at, at.offset(1, 1, 0))), "Marks " + Structures.at(r.level, pos).box());
            refused(h, "incomplete", check.apply(pos).reason());
            h.assertTrue(check.apply(pos).machines().isEmpty(), "Offers to take the reactor apart");
        }
        refused(h, "multiblock", MachineMover.upload(r.core, r.shop, r.owner));

        // Many things know a controller, such as drawers. As long as that is something else, each of them can go alone.
        r.level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        h.assertTrue(check.apply(at.east()).reason() == null && check.apply(at.east()).machines().size() == 1, "Cannot go alone: " + check.apply(at.east()));
        h.succeed();
    }

    /** A barrel with the manners of PneumaticCraft's AbstractCamouflageBlock. */
    private static final class Camouflaged extends BarrelBlock {
        private static Block block;
        private static boolean complains;
        private static BlockPos last;

        private Camouflaged() { super(Properties.copy(Blocks.BARREL).dynamicShape()); }

        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new BarrelBlockEntity(pos, state) {
                @Override public void setRemoved() {
                    super.setRemoved();
                    last = worldPosition;
                    if (complains) throw new IllegalStateException("Not like this");
                }
                /** Some mods have more than a few of these. A server cannot even list the methods of a class that mentions what only clients have. */
                @SuppressWarnings("unused") public Material texture() { return null; }
            };
        }

        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) { return (where, pos, now, tile) -> {}; }

        @Override public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos) {
            level.getBlockEntity(pos);
            return super.getLightBlock(state, level, pos);
        }

        @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!moving) super.onRemove(state, level, pos, next, moving);
        }
    }

    /** A barrel with something on top, which hold together the way Powah's PlayerTransmitterBlock does. */
    private static final class Tower extends BarrelBlock {
        private static final BooleanProperty TOP = BooleanProperty.create("top");
        private static Block block;

        private Tower() {
            super(Properties.copy(Blocks.BARREL));
            registerDefaultState(defaultBlockState().setValue(TOP, false));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(TOP);
        }

        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return state.getValue(TOP) ? null : super.newBlockEntity(pos, state); }

        @Override public void onPlace(BlockState state, Level level, BlockPos pos, BlockState before, boolean moving) {
            super.onPlace(state, level, pos, before, moving);
            if (!state.getValue(TOP) && level.isEmptyBlock(pos.above())) level.setBlockAndUpdate(pos.above(), state.setValue(TOP, true));
        }

        @Override public BlockState updateShape(BlockState state, Direction side, BlockState there, LevelAccessor level, BlockPos pos, BlockPos other) {
            if (level.getBlockState(state.getValue(TOP) ? pos.below() : pos.above()).is(this)) return super.updateShape(state, side, there, level, pos, other);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            return Blocks.AIR.defaultBlockState();
        }
    }

    private static final class Compact { private static Block block, solid, wall; }

    /** Something out of ZeroCore, which makes the reactors of Extreme Reactors. */
    private static final class Casing extends BarrelBlock {
        private static Block block;

        private Casing() { super(Properties.copy(Blocks.BARREL)); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new MultiblockPart(pos, state); }
    }
    private static final class MultiblockPart extends BarrelBlockEntity {
        private Object reactor;

        private MultiblockPart(BlockPos pos, BlockState state) { super(pos, state); }
        @SuppressWarnings("unused") public Optional<Object> getMultiblockController() { return Optional.ofNullable(reactor); }
    }

    /** Something like the reactor of Powah. Nothing about its name says that it is a part of something. */
    private static final class Shell extends BarrelBlock {
        private static Block block;

        private Shell() { super(Properties.copy(Blocks.BARREL)); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Part(pos, state); }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) { return (where, pos, now, tile) -> {}; }

        private static final class Part extends BarrelBlockEntity {
            private BlockPos core;

            private Part(BlockPos pos, BlockState state) { super(pos, state); }
            @SuppressWarnings("unused") public BlockPos getCorePos() { return core; }
        }
    }

    /** Two blocks high, the way furniture mods do it, with a property of their own. */
    private static final class Pair extends Block {
        private enum Part implements StringRepresentable {
            TOP, BOTTOM;
            @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
        }
        private static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
        private static Block block;

        private Pair() { super(Properties.of()); }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(PART); }
    }

    /** Two blocks wide. It says which half it is, but not where the other one is. */
    private static final class Desk extends Block {
        private static final BooleanProperty MAIN = BooleanProperty.create("main");
        private static Block block;

        private Desk() {
            super(Properties.of());
            registerDefaultState(defaultBlockState().setValue(MAIN, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(MAIN); }
    }

    /** Any number of these can stand on each other. Each knows whether there is something above and below, as with Create's girders. */
    private static final class Girder extends Block {
        private static Block block;

        private Girder() {
            super(Properties.of());
            registerDefaultState(defaultBlockState().setValue(Tower.TOP, false).setValue(BlockStateProperties.BOTTOM, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(Tower.TOP, BlockStateProperties.BOTTOM); }
    }

    /** Stand-ins for blocks of mods that are not among our test mods. */
    @Mod.EventBusSubscriber(modid = AppliedWorkshops.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
    static final class StandIns {
        @SubscribeEvent static void register(RegisterEvent event) {
            var camouflaged = new ResourceLocation("mishaps", "camouflaged");
            var tower = new ResourceLocation("mishaps", "tower");
            var compact = new ResourceLocation("compactmachines", "stand_in");
            event.register(Registries.BLOCK, camouflaged, () -> Camouflaged.block = new Camouflaged());
            event.register(Registries.BLOCK, tower, () -> Tower.block = new Tower());
            event.register(Registries.BLOCK, new ResourceLocation("mishaps", "pair"), () -> Pair.block = new Pair());
            event.register(Registries.BLOCK, new ResourceLocation("mishaps", "girder"), () -> Girder.block = new Girder());
            event.register(Registries.BLOCK, new ResourceLocation("mishaps", "desk"), () -> Desk.block = new Desk());
            event.register(Registries.BLOCK, new ResourceLocation("mishaps", "casing"), () -> Casing.block = new Casing());
            event.register(Registries.BLOCK, new ResourceLocation("mishaps", "shell"), () -> Shell.block = new Shell());
            event.register(Registries.ITEM, new ResourceLocation("mishaps", "shell"), () -> new BlockItem(Shell.block, new Item.Properties()));
            event.register(Registries.BLOCK, compact, () -> Compact.block = new BarrelBlock(BlockBehaviour.Properties.copy(Blocks.BARREL)));
            event.register(Registries.BLOCK, new ResourceLocation("compactmachines", "solid_wall"), () -> Compact.solid = new BarrelBlock(BlockBehaviour.Properties.copy(Blocks.BARREL).strength(-1)));
            event.register(Registries.BLOCK, new ResourceLocation("compactmachines", "wall"), () -> Compact.wall = new Block(BlockBehaviour.Properties.of()));
            event.register(Registries.ITEM, camouflaged, () -> new BlockItem(Camouflaged.block, new Item.Properties()));
            event.register(Registries.ITEM, tower, () -> new BlockItem(Tower.block, new Item.Properties()));
            event.register(Registries.ITEM, compact, () -> new BlockItem(Compact.block, new Item.Properties()));
        }
        @SubscribeEvent static void insides(FMLCommonSetupEvent event) {
            Set<Block> known = ObfuscationReflectionHelper.getPrivateValue(BlockEntityType.class, BlockEntityType.BARREL, "validBlocks");
            ObfuscationReflectionHelper.setPrivateValue(BlockEntityType.class, BlockEntityType.BARREL,
                    Sets.union(known, Set.of(Camouflaged.block, Tower.block, Compact.block, Compact.solid, Casing.block, Shell.block)).immutableCopy(), "validBlocks");
        }
    }

    static void refused(GameTestHelper h, String why, @Nullable Component error) {
        h.assertTrue(AppliedWorkshops.message(why).equals(error) || error != null && error.getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.appliedworkshops." + why), "Wanted " + why + ", got " + error);
    }
    static BeehiveBlockEntity hive(ServerLevel level, BlockPos pos) { return (BeehiveBlockEntity) level.getBlockEntity(pos); }
    static CraftingBlockEntity cpu(ServerLevel level, BlockPos pos) { return (CraftingBlockEntity) level.getBlockEntity(pos); }
    static int held(ServerLevel level, BlockPos pos, Item item) {
        return (int) cpu(level, pos).getCluster().craftingLogic.getInventory().list.get(AEItemKey.of(item));
    }
    static int dropped(ServerLevel level, BlockPos pos, Item item) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(6), drop -> drop.getItem().is(item)).stream().mapToInt(drop -> drop.getItem().getCount()).sum();
    }
    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No such item: " + id));
    }
    static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No such block: " + id));
    }
    private static int places;
    /** A new place in the middle of a chunk that nobody else comes near. */
    static BlockPos far() { return new BlockPos(1_000_004 + 64 * (int) (System.nanoTime() / 1000 % 100_000), 100, 7_000_004 + 64 * places++); }

    /** Somebody else on the server. Only real players, who have a connection, have screens that the server closes again. */
    private static void withFriend(Rig r, Consumer<ServerPlayer> visit) {
        var server = r.level.getServer();
        var friend = new ServerPlayer(server, r.level, new GameProfile(UUID.randomUUID(), "friend"));
        var line = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(line);
        friend.connection = new ServerGamePacketListenerImpl(server, line, friend) {
            @Override public void send(Packet<?> packet) {}
        };
        friend.setPos(r.owner.position());
        List<ServerPlayer> everyone = ObfuscationReflectionHelper.getPrivateValue(PlayerList.class, server.getPlayerList(), "players");
        everyone.add(friend);
        r.level.players().add(friend);
        try {
            visit.accept(friend);
        } finally {
            r.level.players().remove(friend);
            everyone.remove(friend);
        }
    }
    static void use(ServerPlayer player, BlockPos pos) {
        player.closeContainer();
        player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }
    /** The way a click arrives from the client. */
    static void click(ServerPlayer player, int slot, ClickType type) {
        var menu = player.containerMenu;
        player.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(), slot, 0, type,
                ItemStack.EMPTY, new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>()));
    }
}
