package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AssetTests {
    private static final UUID NONE = new UUID(0, 0);

    @GameTest(template = "empty")
    public static void loadedBarrelHasOneLocation(GameTestHelper h) {
        Rig r = new Rig(h);
        ItemStack cargo = r.barrel();
        ServerPlayer other = r.player("visitor");
        other.setPos(r.owner.position().add(40, 0, 0));
        h.assertTrue(!r.core.canManage(other), "From so far away he uses it");
        r.denied(MachineMover.upload(r.core, r.shop, other));
        r.checkBarrel(r.level, r.top, cargo);
        h.assertTrue(r.room.used() == 0, "Rejected upload reserved a machine");
        Machine m = r.upload();
        r.checkBarrel(r.storage, m.pos, cargo);
        r.denied(MachineMover.upload(r.core, r.shop, r.owner));
        r.denied(MachineMover.withdraw(r.core, r.shop, m, other));
        h.assertTrue(r.level.isEmptyBlock(r.top), "Unauthorized withdrawal");
        r.level.setBlockAndUpdate(r.top, Blocks.OBSIDIAN.defaultBlockState());
        r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        h.assertTrue(r.level.getBlockState(r.top).is(Blocks.OBSIDIAN) && r.room.used() == 1,
                "Blocked withdrawal changed destination or index");
        r.checkBarrel(r.storage, m.pos, cargo);
        r.level.setBlockAndUpdate(r.top, Blocks.SNOW.defaultBlockState()); // It snows on the core, too.
        r.withdraw(m);
        r.checkBarrel(r.level, r.top, cargo);
        r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        r.checkBarrel(r.level, r.top, cargo);
        h.succeed();
    }

    /** It drops, but not before the machine stands there. */
    @GameTest(template = "empty")
    public static void aFlowerAboveTheCore(GameTestHelper h) {
        Rig r = new Rig(h);
        ItemStack cargo = r.barrel();
        Machine m = r.upload();
        IntSupplier lying = () -> r.level.getEntitiesOfClass(ItemEntity.class, new AABB(r.top).inflate(3), drop -> drop.getItem().is(Items.DANDELION)).stream()
                .mapToInt(drop -> drop.getItem().getCount()).sum();
        r.level.setBlock(r.top, Blocks.DANDELION.defaultBlockState(), Block.UPDATE_CLIENTS);
        Consumer<BlockEvent.EntityPlaceEvent> claim = event -> { if (event.getPos().equals(r.top)) event.setCanceled(true); };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
        try {
            h.assertTrue(AppliedWorkshops.message("protected").equals(MachineMover.withdraw(r.core, r.shop, m, r.owner)), "Not asked, or refused for something else");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(claim);
        }
        h.assertTrue(r.level.getBlockState(r.top).is(Blocks.DANDELION) && lying.getAsInt() == 0, "The flower is gone, or there are two");
        r.withdraw(m);
        r.checkBarrel(r.level, r.top, cargo);
        h.assertTrue(lying.getAsInt() == 1, "Lying there: " + lying.getAsInt());
        h.succeed();
    }

    /** Several can be taken out without leaving the screen: the next one comes to stand on top of the one before. */
    @GameTest(template = "empty")
    public static void theyComeBackOnTopOfEachOther(GameTestHelper h) {
        Rig r = new Rig(h);
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        for (int i = 1; i <= 6; i++) {
            r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
            ((FurnaceBlockEntity) r.level.getBlockEntity(r.top)).setItem(0, new ItemStack(Items.RAW_IRON, i));
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        }
        Supplier<Component> next = () -> MachineMover.withdraw(r.core, r.shop, r.shop.machines.get(0), r.owner);
        Supplier<List<Integer>> pile = () -> IntStream.range(0, 6).map(up -> r.level.getBlockEntity(r.top.above(up)) instanceof FurnaceBlockEntity furnace
                ? furnace.getItem(0).getCount() : 0).boxed().toList();
        for (int i = 0; i < 4; i++) r.ok(next.get());
        h.assertTrue(pile.get().equals(List.of(1, 2, 3, 4, 0, 0)), "They stand like this: " + pile.get());
        r.denied(next.get());
        h.assertTrue(pile.get().equals(List.of(1, 2, 3, 4, 0, 0)) && r.room.used() == 2, "Too high to reach: " + pile.get());
        ((FurnaceBlockEntity) r.level.getBlockEntity(r.top.above())).clearContent();
        r.level.removeBlock(r.top.above(), false);
        r.ok(next.get());
        h.assertTrue(pile.get().equals(List.of(1, 5, 3, 4, 0, 0)), "The gap is still there: " + pile.get());
        // Whoever takes the lowest one away has another one hovering there. It goes back in from where it is.
        for (int up = 0; up < 2; up++) {
            ((FurnaceBlockEntity) r.level.getBlockEntity(r.top.above(up))).clearContent();
            r.level.removeBlock(r.top.above(up), false);
        }
        r.level.setBlockAndUpdate(r.top.above(), Blocks.CHEST.defaultBlockState()); // This one is not from here.
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        h.assertTrue(pile.get().equals(List.of(0, 0, 0, 4, 0, 0)) && r.level.getBlockEntity(r.top.above()) instanceof ChestBlockEntity && r.room.used() == 2,
                "Stored something else: " + pile.get());
        r.level.removeBlock(r.top.above(), false);
        r.ok(next.get());
        h.assertTrue(pile.get().equals(List.of(6, 0, 0, 4, 0, 0)), "It came back somewhere else: " + pile.get());
        for (int up : new int[] {0, 3}) {
            ((FurnaceBlockEntity) r.level.getBlockEntity(r.top.above(up))).clearContent();
            r.level.removeBlock(r.top.above(up), false);
        }
        // Somebody's ceiling, even one of the same kind of block, is not one of them.
        r.level.setBlockAndUpdate(r.top, Blocks.STONE.defaultBlockState());
        r.denied(next.get());
        h.assertTrue(pile.get().equals(List.of(0, 0, 0, 0, 0, 0)) && r.room.used() == 1, "Went past a stone: " + pile.get());
        r.level.removeBlock(r.top, false);
        r.ok(next.get());
        h.assertTrue(pile.get().equals(List.of(3, 0, 0, 0, 0, 0)) && r.room.used() == 0, "The last one is missing: " + pile.get());
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void workingAndJammedFurnace(GameTestHelper h) {
        Rig r = new Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var furnace = (FurnaceBlockEntity) r.level.getBlockEntity(r.top);
        furnace.setItem(0, new ItemStack(Items.RAW_IRON, 7));
        furnace.setItem(1, new ItemStack(Items.COAL, 3));
        // Advance the original furnace, then move synchronously so no world tick can hide lost progress.
        for (int i = 0; i < 9; i++) {
            AbstractFurnaceBlockEntity.serverTick(r.level, r.top, furnace.getBlockState(), furnace);
        }
        var before = furnace.saveWithoutMetadata();
        h.assertTrue(before.getShort("CookTime") > 0 && before.getShort("BurnTime") > 0, "Furnace never started");
        Machine m = r.upload();
        h.assertTrue(m.front == Direction.EAST && m.side(1) == Direction.WEST && m.side(2) == Direction.SOUTH,
                "Wrong relative faces for east-facing furnace");
        var stored = (FurnaceBlockEntity) r.storage.getBlockEntity(m.pos);
        h.assertTrue(before.equals(stored.saveWithoutMetadata()), "Running furnace changed on upload");
        stored.setItem(2, new ItemStack(Items.IRON_INGOT, 64));
        var jammed = stored.saveWithoutMetadata();
        r.withdraw(m);
        var back = (FurnaceBlockEntity) r.level.getBlockEntity(r.top);
        h.assertTrue(back.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.EAST
                && back.getBlockState().getValue(BlockStateProperties.LIT)
                && jammed.equals(back.saveWithoutMetadata()),
                "Jammed output, input, fuel, work progress or facing changed on return");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void workshopPartsAndPatternAreRealItems(GameTestHelper h) {
        Rig r = new Rig(h);
        var provider = AEBlocks.PATTERN_PROVIDER.asItem();
        var bus = AEParts.EXPORT_BUS.asItem();
        var card = AEItems.CRAFTING_CARD.asItem();
        var inv = r.owner.getInventory();
        inv.setItem(0, new ItemStack(provider));
        inv.setItem(1, new ItemStack(bus, 2));
        inv.setItem(2, new ItemStack(card));
        r.act("provider", 0, 1);
        r.act("bus", 0, 1);
        r.shiftCard(36, true);
        r.denied(r.action(r.owner, "bus", 0, 1));
        h.assertTrue(inv.countItem(provider) == 0 && inv.countItem(bus) == 1 && inv.countItem(card) == 0
                && r.shop.patterns.size() == 9 && r.shop.bus.is(bus) && r.shop.crafts(), "Install did not debit parts once");
        ItemStack pattern = PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)},
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)});
        r.owner.containerMenu.setCarried(pattern.copy());
        r.act("pattern", 8, 0);
        var visitor = r.player("visitor");
        visitor.setPos(r.owner.position().add(40, 0, 0));
        r.denied(r.action(visitor, "bus", 0, -1));
        h.assertTrue(r.core.createMenu(1, visitor.getInventory(), visitor) == null, "From so far away he opened it");
        r.denied(r.action(visitor, "pattern", 8, 0));
        r.denied(r.action(visitor, "blocking", 0, 0));
        h.assertTrue(r.owner.containerMenu.getCarried().isEmpty() && ItemStack.matches(pattern, r.shop.patterns.get(8))
                && r.shop.bus.is(bus) && r.shop.crafts() && r.room.workshops.contains(r.shop), "Installed assets changed");
        ItemStack replacement = PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.RAW_GOLD), 2)},
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.GOLD_INGOT), 2)});
        r.owner.containerMenu.setCarried(replacement.copy());
        r.act("pattern", 8, 0);
        h.assertTrue(ItemStack.matches(pattern, r.owner.containerMenu.getCarried())
                && ItemStack.matches(replacement, r.shop.patterns.get(8)), "Pattern exchange lost encoding");
        inv.setItem(3, r.owner.containerMenu.getCarried());
        r.owner.containerMenu.setCarried(ItemStack.EMPTY);
        r.act("pattern", 8, 1);
        h.assertTrue(inv.items.stream().anyMatch(stack -> ItemStack.matches(stack, replacement)), "Quick return lost pattern");
        r.act("provider", 0, -1);
        r.shiftCard(36, false);
        r.act("bus", 0, -1);
        h.assertTrue(inv.countItem(provider) == 1 && inv.countItem(bus) == 2 && inv.countItem(card) == 1
                && r.shop.patterns.isEmpty() && r.shop.bus.isEmpty() && !r.shop.crafts(), "Part refund mismatch");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fullRoomTradesUpWithoutLosingComponents(GameTestHelper h) {
        Rig r = new Rig(h);
        int limit = r.room.componentLimit();
        int base = r.room.capacity();
        var small = AEItems.SPATIAL_2_CELL_COMPONENT.asItem();
        var large = AEItems.SPATIAL_128_CELL_COMPONENT.asItem();
        var inv = r.owner.getInventory();
        inv.setItem(0, new ItemStack(small, limit));
        for (int i = 0; i < limit; i++) r.act("upgrade", 0, 1);
        int full = r.room.capacity();
        h.assertTrue(full > base && inv.countItem(small) == 0 && r.room.upgrades.get(0).getCount() == limit,
                "Component limit or debit incorrect");
        inv.setItem(1, new ItemStack(large));
        r.act("upgrade", 2, 1);
        h.assertTrue(r.room.capacity() > full && inv.countItem(small) == 1 && inv.countItem(large) == 0
                && r.room.upgrades.get(0).getCount() == limit - 1 && r.room.upgrades.get(2).getCount() == 1,
                "Full-room replacement did not return exactly one low-tier component");
        h.succeed();
    }

    private static CompoundTag held(ItemStack core) { return core.hasTag() ? core.getTag().copy() : new CompoundTag(); }

    @GameTest(template = "empty")
    public static void coreLootBindsOnceEvenAfterSecondMove(GameTestHelper h) {
        Rig r = new Rig(h);
        BlockPos original = r.core.getBlockPos();
        ItemStack cargo = r.barrel();
        Machine m = r.upload();
        var drops = Block.getDrops(r.core.getBlockState(), r.level, original, r.core, r.owner, new ItemStack(Items.DIAMOND_PICKAXE));
        h.assertTrue(drops.size() == 1 && drops.get(0).is(AppliedWorkshops.CORE.get().asItem()), "Expected one core drop");
        ItemStack key = drops.get(0);
        h.assertTrue(held(key).getInt("Machines") == 1, "The dropped core does not tell that a machine is in there");
        var blank = r.place(original.north(2), r.owner);
        h.assertTrue(!held(Block.getDrops(blank.getBlockState(), r.level, blank.getBlockPos(), blank).get(0)).contains("Machines"),
                "A core nobody used looks used");
        r.level.removeBlock(original, false);
        var moved = r.relocate(original.east(2), r.owner, key.copy());
        h.assertTrue(moved.room() == r.room && moved.canManage(r.owner), "Core drop did not reconnect the same room");
        r.level.removeBlock(moved.getBlockPos(), false);
        var copy = r.relocate(original, r.owner, key.copy());
        h.assertTrue(copy.room() == null, "Copied key claimed detached room after binding rotation");
        var replacement = r.place(original.south(2), r.owner);
        r.ok(replacement.recover(r.owner, r.room.id));
        r.ok(MachineMover.withdraw(replacement, r.shop, m, r.owner));
        r.checkBarrel(r.level, replacement.getBlockPos().above(), cargo);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void recoverLostRoomAndRejectStaleBinding(GameTestHelper h) {
        Rig r = new Rig(h);
        ItemStack cargo = r.barrel();
        Machine m = r.upload();
        var binding = r.core.saveWithoutMetadata();
        var saved = RoomStore.get(r.level).save(new CompoundTag());
        var restored = RoomStore.read(saved).byId(r.room.id);
        h.assertTrue(restored != null && restored.binding.equals(r.room.binding) && restored.owner.equals(r.owner.getUUID())
                && restored.core.equals(r.room.core) && restored.used() == 1, "Room binding lost during NBT round trip");
        var index = restored.workshops.get(0).machines.get(0);
        h.assertTrue(index.id.equals(m.id) && index.pos.equals(m.pos) && index.front == m.front
                && ItemStack.matches(index.icon, new ItemStack(Blocks.BARREL)), "Saved machine identity or icon changed");
        var spare = r.place(r.top.below().east(2), r.owner);
        r.denied(spare.recover(r.owner, r.room.id));
        var stranger = r.player("stranger");
        var foreign = r.place(r.top.below().west(2), stranger);
        var occupied = r.place(r.top.below().south(2), r.owner);
        occupied.room().workshops.add(new Workshop("Keep"));
        occupied.room().workshops.get(0).resize(1);
        r.level.removeBlock(r.core.getBlockPos(), false);
        r.denied(foreign.recover(stranger, r.room.id));
        r.denied(spare.recover(stranger, r.room.id));
        r.denied(occupied.recover(r.owner, r.room.id));
        h.assertTrue(occupied.room().workshops.size() == 1, "Recovery erased another workshop");
        r.ok(spare.recover(r.owner, r.room.id));
        h.assertTrue(spare.room().id.equals(r.room.id) && spare.room().used() == 1, "Lost room not restored");
        // Reintroduce the old core's serialized identity at its original position after recovery.
        r.level.setBlockAndUpdate(r.core.getBlockPos(), AppliedWorkshops.CORE.get().defaultBlockState());
        var stale = (CoreBlockEntity) r.level.getBlockEntity(r.core.getBlockPos());
        stale.load(binding);
        h.assertTrue(stale.room() == null && !stale.canManage(r.owner), "Stale binding still controls the room");
        r.denied(MachineMover.withdraw(stale, r.shop, m, r.owner));
        r.checkBarrel(r.storage, m.pos, cargo);
        r.ok(CoreActions.execute(r.owner, spare, "withdraw", r.shop.id, 0, 0, m.id.toString()));
        r.checkBarrel(r.level, spare.getBlockPos().above(), cargo);
        h.assertTrue(spare.room().used() == 0 && r.storage.isEmptyBlock(m.pos), "Second copy left after recovery");
        h.succeed();
    }

    /** Nearly every room goes without a name, so the list has to tell them apart by their machines and by where the core was. */
    @GameTest(template = "empty")
    public static void recoveryTellsRoomsApart(GameTestHelper h) {
        Rig r = new Rig(h);
        r.room.name = "Named";
        r.barrel();
        r.upload();
        var at = r.top.below().west(3);
        var gone = r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        var lost = gone.room();
        for (var block : List.of(Blocks.FURNACE, Blocks.BARREL, Blocks.FURNACE)) {
            r.level.setBlockAndUpdate(at.above(), block.defaultBlockState());
            r.ok(MachineMover.upload(gone, lost.workshops.get(0), r.owner));
        }
        r.level.removeBlock(at, false);
        // Placed and taken away again without ever being used.
        r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        r.level.removeBlock(at, false);
        var saved = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag())).byId(lost.id);
        h.assertTrue(saved.core == null && GlobalPos.of(r.level.dimension(), at).equals(saved.lastCore), "Last place not saved: " + saved.lastCore);

        var here = r.relocate(r.top.below().south(3), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        var view = CoreSnapshot.capture(here, r.owner, CoreMenu.Tab.RECOVERY, NONE, 0, 0);
        var rooms = view.getList("entries", Tag.TAG_COMPOUND);
        h.assertTrue(view.getBoolean("blank") && rooms.size() == 2, "Expected the lost room and the one in use: " + rooms);
        var first = rooms.getCompound(0);
        h.assertTrue(first.getUUID("id").equals(lost.id) && first.getString("name").isEmpty() && !first.getBoolean("standing")
                && first.getInt("machines") == 3 && first.getString("location").equals(at.toShortString())
                && Arrays.equals(first.getIntArray("icons"), new int[] {Item.getId(Items.FURNACE), Item.getId(Items.BARREL)}), "Lost room: " + first);
        var other = rooms.getCompound(1);
        h.assertTrue(other.getUUID("id").equals(r.room.id) && other.getString("name").equals("Named") && other.getBoolean("standing")
                && other.getString("location").equals(r.top.below().toShortString()), "Room in use: " + other);
        h.assertTrue(!CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.RECOVERY, NONE, 0, 0).getBoolean("blank"), "A room in use cannot take another");
        h.succeed();
    }

    /** Test servers have no profile cache, which Mekanism asks for the name of every new owner. */
    static void remember(ServerPlayer player) {
        try {
            var names = net.minecraftforge.common.UsernameCache.class.getDeclaredMethod("setUsername", UUID.class, String.class);
            names.setAccessible(true);
            names.invoke(null, player.getUUID(), player.getGameProfile().getName());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Right when a container is taken away, before anything else can stand there. */
    static void whenGone(BlockEntity container, Runnable then) {
        container.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).addListener(gone -> then.run());
    }

    /** Right after the container with this data has come to life there. Other mods may answer to that as well. */
    static void whenBack(ServerLevel level, BlockPos pos, Runnable then) {
        MinecraftForge.EVENT_BUS.addGenericListener(BlockEntity.class, new Consumer<AttachCapabilitiesEvent<BlockEntity>>() {
            @Override public void accept(AttachCapabilitiesEvent<BlockEntity> event) {
                // Before that its data is only read to see whether it can be, and the block is not there yet.
                if (!event.getObject().getBlockPos().equals(pos) || !level.getBlockState(pos).is(event.getObject().getBlockState().getBlock())) return;
                MinecraftForge.EVENT_BUS.unregister(this);
                then.run();
            }
        });
    }

    /** The bay the next machine would get. It changes when something is left behind in the old one. */
    static BlockPos nextBay(Rig r) {
        r.h.assertTrue(r.room.used() > 0, "Only a room with a machine keeps to its own chunk");
        return MachineSites.allocate(r.storage, r.room);
    }

    static final class Rig {
        final GameTestHelper h;
        final ServerLevel level, storage;
        final ServerPlayer owner;
        final BlockPos top;
        final CoreBlockEntity core;
        final Room room;
        final Workshop shop;

        Rig(GameTestHelper h) {
            this.h = h;
            this.level = h.getLevel();
            this.storage = Machine.level(level);
            this.top = h.absolutePos(new BlockPos(6, 3, 6));
            calm(level);
            AreaRules.load(level, new BoundingBox(top).inflatedBy(16)); // A test starts with the blocks. Whoever lives there may take longer to come, and movers wait for them.
            this.owner = player("owner");
            this.core = place(top.below(), owner);
            this.room = core.room();
            ok(CoreActions.execute(owner, core, "create", NONE, 0, 0, "Workshop"));
            this.shop = room.workshops.get(0);
        }

        /** The test server of this version plays by the rules of any other. Nothing may come, grow or burn unless a test wants it to. */
        static void calm(ServerLevel level) {
            var rules = level.getGameRules();
            for (var rule : List.of(GameRules.RULE_DOMOBSPAWNING, GameRules.RULE_WEATHER_CYCLE, GameRules.RULE_DOFIRETICK)) rules.getRule(rule).set(false, level.getServer());
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, level.getServer());
        }

        ServerPlayer player(String name) {
            var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
            player.setPos(top.getX() + 0.5, top.getY() - 1, top.getZ() - 1.5);
            return player;
        }

        /** Not a fake one, so he can be saved. */
        ServerPlayer online(String name) {
            var player = connect(new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), name)));
            player.setPos(owner.position());
            return player;
        }

        /** Then the server can have him in its list. Nothing arrives anywhere. */
        static ServerPlayer connect(ServerPlayer player) {
            var channel = new EmbeddedChannel();
            var connection = new Connection(PacketFlow.SERVERBOUND) {
                @Override public Channel channel() { return channel; }
            };
            player.connection = new ServerGamePacketListenerImpl(player.server, connection, player) {
                @Override public void send(Packet<?> packet) {}
            };
            return player;
        }

        CoreBlockEntity place(BlockPos pos, ServerPlayer player) {
            level.setBlockAndUpdate(pos, AppliedWorkshops.CORE.get().defaultBlockState());
            var placed = (CoreBlockEntity) level.getBlockEntity(pos);
            placed.bind(Room.create(level, pos, player.getUUID()));
            return placed;
        }

        CoreBlockEntity relocate(BlockPos pos, ServerPlayer player, ItemStack stack) {
            var block = AppliedWorkshops.CORE.get();
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            block.setPlacedBy(level, pos, level.getBlockState(pos), player, stack);
            return (CoreBlockEntity) level.getBlockEntity(pos);
        }

        CoreMenu menu() {
            if (owner.containerMenu instanceof CoreMenu menu) return menu;
            var menu = core.createMenu(1, owner.getInventory(), owner);
            h.assertTrue(menu != null && menu.stillValid(owner), "Owner cannot open core menu");
            owner.containerMenu = menu;
            return menu;
        }

        int cardCount(Item card) {
            var cursor = menu().getCarried();
            return owner.getInventory().countItem(card) + (cursor.is(card) ? cursor.getCount() : 0)
                    + Stream.concat(room.upgrades.stream(), room.workshops.stream().flatMap(w -> w.cards.stream())).filter(stack -> stack.is(card)).mapToInt(ItemStack::getCount).sum();
        }

        /** The menu on the page with the bus, which gets one if there is none. The slots for its cards are on there. */
        CoreMenu busPage() {
            if (shop.bus.isEmpty()) shop.bus = AEParts.EXPORT_BUS.stack();
            return page(CoreMenu.Tab.SUPPLIES);
        }
        CoreMenu page(CoreMenu.Tab tab) {
            var menu = menu();
            owner.tickCount++; // There are only so many requests in a tick.
            menu.handle(owner, new CoreMenu.Request(menu.containerId, menu.session, room.id, "view", shop.id, 0, tab.ordinal(), "", null));
            h.assertTrue(menu.view.getString("tab").equals(tab.name()), "Did not open " + tab);
            return menu;
        }

        void clickCard(int slot, ClickType type, Item card) {
            int before = cardCount(card);
            menu().clicked(slot, 0, type, owner);
            h.assertTrue(cardCount(card) == before, type + " on slot " + slot + " lost or duplicated a card");
        }

        void shiftCard(int slot, boolean install) {
            var target = busPage().getSlot(slot);
            Item card = CoreMenu.cardOf(target);
            int source = slot;
            if (install) {
                source = menu().slots.stream().filter(s -> s.container == owner.getInventory() && s.getItem().is(card))
                        .findFirst().orElseThrow().index;
            }
            clickCard(source, ClickType.QUICK_MOVE, card);
            h.assertTrue(install ? target.getItem().is(card) && target.getItem().getCount() == 1 : !target.hasItem(),
                    "Card transfer failed for slot " + slot);
        }

        Component action(ServerPlayer player, String op, int slot, int arg) {
            return CoreActions.execute(player, core, op, shop.id, slot, arg, "");
        }

        void act(String op, int slot, int arg) { ok(action(owner, op, slot, arg)); }
        void ok(Component error) { h.assertTrue(error == null, "Unexpected rejection: " + error); }
        void denied(Component error) { h.assertTrue(error != null, "Expected operation to be rejected"); }

        /** What a shift-click on a machine in the inventory does. */
        Component install(ItemStack stack) {
            owner.getInventory().setItem(9, stack);
            return MachineInstall.install(core, shop, stack, owner, 1);
        }

        Machine upload() {
            ok(MachineMover.upload(core, shop, owner));
            h.assertTrue(room.used() == 1 && level.isEmptyBlock(top) && level.getBlockEntity(top) == null, "Upload left duplicate");
            noDrops(level, top);
            return shop.machines.get(0);
        }

        void withdraw(Machine m) {
            ok(MachineMover.withdraw(core, shop, m, owner));
            h.assertTrue(room.used() == 0 && storage.isEmptyBlock(m.pos) && storage.getBlockEntity(m.pos) == null,
                    "Withdrawal left duplicate");
            noDrops(storage, m.pos);
        }

        private void noDrops(ServerLevel world, BlockPos pos) {
            h.assertTrue(world.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(0.25)).isEmpty(),
                    "Mover spilled machine contents at " + pos);
        }

        /** With these in its slots, as whoever breaks a shulker box gets it. */
        static ItemStack filled(ItemStack box, List<ItemStack> items) {
            box.addTagElement("BlockEntityTag", ContainerHelper.saveAllItems(new CompoundTag(), NonNullList.of(ItemStack.EMPTY, items.toArray(ItemStack[]::new))));
            return box;
        }

        ItemStack barrel() {
            level.setBlockAndUpdate(top, Blocks.BARREL.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.WEST));
            var cargo = new ItemStack(Items.DIAMOND, 37);
            cargo.setHoverName(Component.literal("Cargo"));
            ((BarrelBlockEntity) level.getBlockEntity(top)).setItem(26, cargo.copy());
            return cargo;
        }

        void checkBarrel(ServerLevel world, BlockPos pos, ItemStack cargo) {
            h.assertTrue(world.getBlockEntity(pos) instanceof BarrelBlockEntity barrel
                    && barrel.getBlockState().getValue(BlockStateProperties.FACING) == Direction.WEST
                    && ItemStack.matches(cargo, barrel.getItem(26)) && barrel.countItem(Items.DIAMOND) == cargo.getCount(),
                    "Barrel missing or changed at " + pos);
        }
    }
}
