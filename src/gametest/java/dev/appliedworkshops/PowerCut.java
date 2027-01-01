package dev.appliedworkshops;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.multiblock.TileEntitySPSCasing;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import org.jetbrains.annotations.Nullable;

/**
 * The JVM dies right after machines and whole sets were moved, with only part of the files written: not all of them are
 * saved at the same moment. In the next JVM each of them has to be there exactly once. Or it dies when the moves were final
 * and the world went on: then whatever has become of them has to stay as it is.
 */
final class PowerCut {
    /** What reached the disk after the move. */
    private enum Saved {
        INDEX, BOTH_CHUNKS, OUTSIDE, ROOMS,
        /** Of the chunks outside just one: without the index, and along with it. */
        ONE, INDEX_AND_ONE,
        /** All of it. What happened later is in the chunks, which vanilla saves all the time. */
        FINAL;
        boolean index() { return this == INDEX || this == INDEX_AND_ONE || this == FINAL; }
        boolean one() { return this == ONE || this == INDEX_AND_ONE; }
    }
    private enum Kind {
        /** Through the core, as a single machine. */
        BARREL(1, 1, 1),
        /** Across a chunk border outside. What it holds is in a file of Mekanism's own. */
        SPS(7, 7, 7),
        /** The longest there can be: three chunks outside, two in the rooms. */
        ROW(18, 1, 1),
        /** The same with a furnace at either end, and all that a set can have: surges, sides that are named, ores in line and something to keep. It was out once before. */
        MARKED(18, 1, 1),
        /** Full of fluid, and across a chunk border outside. Which pipe belongs to which others, and what is in there, is in files of the levels. */
        PIPES(6, 2, 3),
        /** The same, but laid after the last autosave: those files have never heard of them. */
        NEW_PIPES(6, 2, 3),
        /** Shift-clicked out of the player's bag, which is saved along with the index. */
        ITEM(1, 1, 1);
        final Vec3i size;
        Kind(int x, int y, int z) { size = new Vec3i(x, y, z); }
        boolean pipes() { return this == PIPES || this == NEW_PIPES; }
    }
    private static final long POLONIUM = 1_234;
    private static final int SURGES = 64, ORES = 10;
    private static final BlockPos FIRST = BlockPos.ZERO, SECOND = new BlockPos(17, 0, 0), KEEPS = new BlockPos(5, 0, 0);
    private static final Vec3i ONE = new Vec3i(1, 1, 1);

    private final GameTestHelper h;
    private final ServerLevel home, rooms;
    private final FakePlayer owner;
    private final PlayerDataStorage bags;
    private final List<Site> sites = new ArrayList<>();
    private final Cores cores = new Cores();

    /** Settled is about moves that were final. */
    private PowerCut(GameTestHelper h, boolean settled) {
        this.h = h;
        home = h.getLevel();
        rooms = Machine.level(home);
        owner = new FakePlayer(home, new GameProfile(UUID.fromString("5b2e24a0-2c1c-4b5f-9a7e-0c4a55bb7a11"), "PowerCut"));
        owner.getInventory().selected = 8; // What is in the bag stays there while pipes are laid.
        bags = (PlayerDataStorage) secret(PlayerList.class, "playerIo", home.getServer().getPlayerList());
        for (Kind kind : Kind.values()) for (boolean store : new boolean[] {true, false}) for (Saved saved : Saved.values()) {
            if (settled != (saved == Saved.FINAL)) continue;
            // From the bag there is only one way, and it changes nothing outside.
            if (kind == Kind.ITEM && (!store || saved == Saved.BOTH_CHUNKS || saved == Saved.OUTSIDE)) continue;
            // Only lines have to find their other half again.
            if (saved.one() && !kind.pipes()) continue;
            // Nobody builds in the rooms, and what the index has seen is not new.
            if (kind == Kind.NEW_PIPES && (!store || saved.index())) continue;
            sites.add(new Site(h, home, owner, sites.size(), kind, store, saved));
        }
        for (Site site : sites) force(site.place, new Vec3i(25, 1, 7));
        cores.places().forEach(at -> force(at, ONE));
    }
    private void force(BlockPos min, Vec3i size) {
        for (LevelChunk chunk : MoveJournal.chunks(home, min, size)) home.setChunkForced(chunk.getPos().x, chunk.getPos().z, true);
    }

    static void setup(GameTestHelper h, String trial, Path receipt, boolean settled) {
        var cut = new PowerCut(h, settled);
        var server = cut.home.getServer();
        cut.owner.getInventory().add(SoulBoost.items(SURGES));
        cut.sites.forEach(Site::build);
        cut.cores.build();
        var sequence = h.startSequence().thenWaitUntil(() -> cut.sites.stream().filter(site -> site.kind == Kind.SPS).forEach(site ->
                        h.assertTrue(site.spsData().isFormed(), site + ": not formed")))
                .thenExecute(() -> cut.sites.stream().filter(site -> site.kind == Kind.SPS).forEach(site -> h.assertTrue(site.spsData().inputTank
                        .insert(MekanismGases.POLONIUM.getStack(POLONIUM), Action.EXECUTE, AutomationType.INTERNAL).isEmpty(), site + ": not filled")))
                .thenIdle(5)
                .thenExecute(() -> {
                    cut.sites.stream().filter(site -> site.kind == Kind.MARKED).forEach(Site::introduce);
                    cut.move(site -> !site.store);
                    cut.sites.stream().filter(Site::overgrown).forEach(site -> cut.rooms.setBlockAndUpdate(site.slot.above(), Blocks.BIRCH_LOG.defaultBlockState()));
                })
                .thenWaitUntil(cut::check)
                .thenExecute(() -> {
                    cut.bags.save(cut.owner);
                    h.assertTrue(server.saveEverything(false, true, true), "Unable to flush checkpoint");
                    // From now on nothing is written but what we choose, or what follows from a move.
                    if (!settled) server.getAllLevels().forEach(level -> level.noSave = true);
                });
        (settled ? cut.goOn(sequence) : cut.leaveHalf(sequence))
                .thenWaitUntil(cut::check)
                .thenExecute(() -> {
                    var lines = cut.sites.stream().map(site -> site.slot.asLong() + " " + site).toList();
                    cut.home.getChunkSource().chunkMap.flushWorker();
                    cut.rooms.getChunkSource().chunkMap.flushWorker();
                    try {
                        Files.write(receipt, lines, StandardOpenOption.CREATE_NEW);
                    } catch (IOException ex) {
                        throw new UncheckedIOException(ex);
                    }
                    System.out.println("AW_CRASH_ARMED " + trial + " processing=" + lines.size());
                    System.out.flush();
                    // Only this test JVM dies. No shutdown hooks and no last save.
                    Runtime.getRuntime().halt(86);
                });
    }

    /** Every file is from before or after the move, as its name says. */
    private GameTestSequence leaveHalf(GameTestSequence sequence) {
        return sequence.thenExecute(() -> move(site -> site.saved.index()))
                .thenWaitUntil(this::check)
                .thenExecute(() -> {
                    bags.save(owner);
                    home.getDataStorage().save();
                    rooms.getDataStorage().save();
                    IOUtilities.waitUntilIOWorkerComplete();
                    sites.stream().filter(site -> site.kind == Kind.NEW_PIPES).forEach(Site::pipes);
                })
                .thenWaitUntil(this::check)
                .thenExecute(() -> {
                    sites.stream().filter(site -> site.kind == Kind.NEW_PIPES).forEach(site -> save(home, site.origin, site.size));
                    move(site -> !site.saved.index());
                    cores.move();
                    cores.places().forEach(at -> save(home, at, ONE));
                })
                .thenWaitUntil(this::check)
                .thenExecute(() -> {
                    for (Site site : sites) {
                        if (site.saved == Saved.BOTH_CHUNKS || site.saved == Saved.OUTSIDE) save(home, site.origin, site.size);
                        if (site.saved == Saved.BOTH_CHUNKS || site.saved == Saved.ROOMS) save(rooms, site.slot, site.size);
                        if (site.saved.one()) save(home, site.origin, ONE);
                    }
                });
    }

    /** Waits until the moves are final. Then things happen to what was moved, and only their chunks are saved again. */
    private GameTestSequence goOn(GameTestSequence sequence) {
        var server = home.getServer();
        return sequence.thenExecute(() -> {
                    players().add(AssetTests.Rig.connect(owner)); // His bag has to become final as well.
                    cores.move();
                    move(site -> true);
                    for (int i = 0; i < 2; i++) move(Site::works); // Out and in again.
                })
                .thenWaitUntil(this::check)
                .thenWaitUntil(() -> h.assertTrue(records(server).isEmpty(), "Not final yet"))
                .thenExecute(() -> {
                    players().remove(owner);
                    server.getAllLevels().forEach(level -> level.noSave = true);
                    for (Site site : sites) {
                        site.goOn();
                        save(site.level(), site.corner(), site.size);
                        if (site.works()) save(home, site.origin, site.size);
                    }
                });
    }

    static void verify(GameTestHelper h, Path receipt, boolean settled) throws IOException {
        var cut = new PowerCut(h, settled);
        var lines = Files.readAllLines(receipt);
        h.assertTrue(lines.size() == cut.sites.size() && cut.bags.load(cut.owner) != null, "Wrong receipt, or no bag");
        for (Site site : cut.sites) {
            site.slot = BlockPos.of(Long.parseLong(lines.get(site.number).split(" ")[0]));
            site.inside = site.store == site.saved.index();
            site.bagged = site.kind == Kind.ITEM && !site.inside;
            site.built = true;
            site.named = site.kind == Kind.MARKED;
            site.later = site.saved == Saved.FINAL;
        }
        cut.cores.moved = true;
        cut.cores.lost = !settled;
        pace(cut.home.getServer());
        h.startSequence().thenIdle(20).thenExecute(() ->
            // Chunks that are wanted again halfway through being unloaded can keep a stopping server busy forever. After ten seconds nothing else wants them.
            h.assertTrue(((Collection<?>) secret(ChunkMap.class, "unloadQueue", cut.rooms.getChunkSource().chunkMap)).isEmpty(), "The repair let go of chunks in use")
        ).thenWaitUntil(cut::check).thenExecute(() -> {
            // Everything written since the start agrees, so the records can go.
            var server = cut.home.getServer();
            MoveJournal.start(server, MoveJournal.folder(server));
            h.assertTrue(records(server).isEmpty(), "Records left over");
            cut.sites.forEach(Site::drain);
            cut.cores.claim();
        }).thenWaitUntil(cut.cores::takeOut).thenWaitUntil(cut::check).thenWaitUntil(() -> cut.sites.forEach(Site::awake))
                .thenExecute(() -> cut.move(site -> !site.packed())) // They are ordinary machines again.
                .thenWaitUntil(cut::check).thenExecute(() -> cut.sites.forEach(Site::drain)).thenWaitUntil(cut::check).thenSucceed();
    }

    /** A test server goes from one tick right to the next, and a chunk of 1.20.1 needs hundreds of them. A real one works on its chunks for the rest of the 50 ms. */
    private static void pace(MinecraftServer server) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.START) return;
            long next = Util.getMillis() + 50;
            server.managedBlock(() -> {
                server.getAllLevels().forEach(level -> level.getChunkSource().pollTask());
                return Util.getMillis() >= next;
            });
        });
    }

    private static List<Path> records(MinecraftServer server) {
        try {
            return MoveJournal.records(MoveJournal.folder(server));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @SuppressWarnings("unchecked")
    private List<ServerPlayer> players() { return (List<ServerPlayer>) secret(PlayerList.class, "players", home.getServer().getPlayerList()); }

    /** To the other end. Those that want a place go first, or they would get one that was left a moment ago. */
    private void move(Predicate<Site> which) {
        sites.stream().filter(which).sorted(Comparator.comparing(site -> site.inside)).toList().forEach(Site::move);
    }

    /** All that is wrong at once, because every try takes two servers. */
    private void check() {
        var wrong = new ArrayList<String>();
        for (Runnable check : Stream.concat(sites.stream().map(site -> (Runnable) site::check), Stream.of(cores::check, this::surges)).toList()) {
            try {
                check.run();
            } catch (GameTestAssertException ex) {
                wrong.add(ex.getMessage());
            }
        }
        h.assertTrue(wrong.isEmpty(), String.join("; ", wrong));
    }

    /** All of them share the bag. */
    private void surges() {
        int bag = owner.getInventory().countItem(SoulBoost.items(1).getItem()), installed = sites.stream().filter(site -> site.kind == Kind.MARKED)
                .flatMap(site -> site.shop().machines.stream()).mapToInt(Machine::installed).sum();
        h.assertTrue(bag + installed == SURGES, bag + " surges in the bag and " + installed + " installed");
    }

    static Object secret(Class<?> type, String field, Object of) {
        try {
            var found = type.getDeclaredField(field);
            found.setAccessible(true);
            return found.get(of);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void save(ServerLevel level, BlockPos min, Vec3i size) {
        try {
            var save = ChunkMap.class.getDeclaredMethod("save", ChunkAccess.class);
            save.setAccessible(true);
            for (LevelChunk chunk : MoveJournal.chunks(level, min, size)) {
                chunk.setUnsaved(true);
                h.assertTrue((boolean) save.invoke(level.getChunkSource().chunkMap, chunk), "Not saved: " + chunk.getPos());
            }
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static CoreBlockEntity core(ServerLevel home, BlockPos at, ServerPlayer player, ItemStack item) {
        var block = AppliedWorkshops.CORE.get();
        home.setBlockAndUpdate(at, block.defaultBlockState());
        block.setPlacedBy(home, at, home.getBlockState(at), player, item);
        return (CoreBlockEntity) home.getBlockEntity(at);
    }

    /** One that is new, and one that its owner took elsewhere, with a barrel in its room. */
    private final class Cores {
        private static final BlockPos NEW = new BlockPos(1992, 96, 1032), OLD = NEW.south(32), MOVED = OLD.south(32);
        /** Moved, and whether the index was older than that when the power failed. */
        boolean moved, lost;
        private boolean out;

        List<BlockPos> places() { return List.of(NEW, OLD, MOVED); }
        private CoreBlockEntity at(BlockPos pos) { return (CoreBlockEntity) home.getBlockEntity(pos); }
        private Room room() { return RoomStore.get(home).owned(owner.getUUID()).stream().filter(room -> room.name.equals("Moved")).findFirst().orElseThrow(); }

        void build() {
            var core = core(home, OLD, owner, new ItemStack(AppliedWorkshops.CORE.get()));
            core.room().name = "Moved";
            home.setBlockAndUpdate(OLD.above(), Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) home.getBlockEntity(OLD.above())).setItem(5, new ItemStack(Items.DIAMOND, 7));
            owner.setPos(OLD.getX() + 0.5, OLD.getY(), OLD.getZ() - 1.5);
            h.assertTrue(MachineMover.upload(core, core.room().workshops.get(0), owner) == null, "Not stored");
        }

        void move() {
            core(home, NEW, owner, new ItemStack(AppliedWorkshops.CORE.get())).room().name = "New";
            ItemStack key = Block.getDrops(home.getBlockState(OLD), home, OLD, at(OLD), owner, new ItemStack(Items.DIAMOND_PICKAXE)).get(0);
            home.removeBlock(OLD, false);
            core(home, MOVED, owner, key);
            moved = true;
        }

        void check() {
            if (!moved) return;
            h.assertTrue(at(NEW) != null && at(MOVED) != null, "A core has gone");
            Room fresh = at(NEW).room();
            h.assertTrue(fresh != null && fresh.owner.equals(owner.getUUID()), "The new core is dead");
            if (!out) h.assertTrue(fresh.isUnused(home) && fresh.name.equals(lost ? Room.UNNAMED : "New"), "The new core has the room " + fresh.name);
            h.assertTrue(home.isEmptyBlock(OLD) && (at(MOVED).room() == room()) != lost, "The moved core has " + at(MOVED).room());
        }

        /** The way to the barrel, whether the index knows of the new place or not. */
        private BlockPos stand() {
            BlockPos pos = lost ? NEW : MOVED;
            owner.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() - 1.5);
            return pos;
        }
        void claim() {
            BlockPos pos = stand();
            var error = lost ? at(pos).recover(owner, room().id) : null;
            h.assertTrue(error == null, "The room is out of reach: " + error);
        }
        void takeOut() {
            BlockPos pos = stand();
            var shop = room().workshops.get(0);
            var error = MachineMover.withdraw(at(pos), shop, shop.machines.get(0), owner);
            h.assertTrue(error == null && ((BarrelBlockEntity) home.getBlockEntity(pos.above())).countItem(Items.DIAMOND) == 7, "The barrel is out of reach: " + error);
            out = true;
        }
    }

    private static final class Site extends RealSite {
        final int number;
        final Kind kind;
        final boolean store;
        final Saved saved;
        final BlockPos place;
        boolean built, inside, bagged, later, named;
        /** Where it is in the rooms, or was last. Nothing is at zero. */
        BlockPos slot = BlockPos.ZERO;
        private final Lines conduits = new Lines.Conduits(this);
        /** What each line had to deliver again. */
        private final long[] drained = new long[3];

        Site(GameTestHelper h, ServerLevel home, FakePlayer owner, int number, Kind kind, boolean store, Saved saved) {
            super(h, home, kind.size.getX() == 1 ? place(number).above() : place(number).offset(kind.pipes() ? 5 : 7, 0, 0), kind.size, owner);
            this.number = number;
            this.kind = kind;
            this.store = store;
            this.saved = saved;
            place = place(number);
        }

        private static BlockPos place(int number) { return new BlockPos(2056 + 64 * number, 96, 1032); }
        @Override ServerLevel level() { return inside ? rooms : home; }
        @Override BlockPos corner() { return inside ? slot : origin; }
        @Override public String toString() { return number + ": " + kind + (store ? " stored" : " taken out") + ", saved " + saved; }

        private CoreBlockEntity core() { return (CoreBlockEntity) home.getBlockEntity(place); }
        private Workshop shop() { return core().room().workshops.get(0); }
        private boolean single() { return size.getX() == 1; }
        /** Taken out, taken apart and put into a chest. */
        boolean packed() { return kind == Kind.BARREL && saved == Saved.FINAL && !store; }
        /** Taken out, stored again, and then it had some time to work for the network. */
        boolean works() { return kind == Kind.BARREL && saved == Saved.FINAL && store; }
        /** In the rooms, a tree has grown out of its box before it is taken out. */
        private boolean overgrown() { return kind == Kind.ROW && !store; }
        /** Taken out, and then somebody put something in. */
        private boolean fed() { return kind == Kind.ROW && saved == Saved.FINAL && !store; }
        private BlockPos chest() { return origin.east(2); }

        /** What happens to it once the move is final. */
        void goOn() {
            later = true;
            if (packed() || works()) home.setBlockAndUpdate(chest(), Blocks.CHEST.defaultBlockState());
            if (packed()) {
                home.removeBlockEntity(origin);
                home.removeBlock(origin, false);
                ((ChestBlockEntity) home.getBlockEntity(chest())).setItem(0, item());
            } else if (works()) ((ChestBlockEntity) home.getBlockEntity(chest())).setItem(0, ((BarrelBlockEntity) rooms.getBlockEntity(slot)).removeItem(5, 1));
            else if (fed()) ((BarrelBlockEntity) home.getBlockEntity(at(17, 0, 0))).setItem(6, new ItemStack(Items.IRON_INGOT));
        }

        void build() {
            PowerCut.core(home, place, player, new ItemStack(AppliedWorkshops.CORE.get()));
            core().room().upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
            if (kind == Kind.SPS) sps();
            if (single()) {
                // One that stays, or an emptied chunk of the rooms would go to the next core.
                set(0, 0, 0, Blocks.BARREL.defaultBlockState());
                move();
                inside = false;
                slot = BlockPos.ZERO;
            }
            bagged = kind == Kind.ITEM;
            built = kind != Kind.NEW_PIPES;
            if (kind.pipes()) {
                outside();
                if (built) pipes();
            } else if (bagged) player.getInventory().add(item());
            else if (kind != Kind.SPS) for (int x = 0; x < size.getX(); x++) {
                set(x, 0, 0, Blocks.BARREL.defaultBlockState());
                ((BarrelBlockEntity) home.getBlockEntity(at(x, 0, 0))).setItem(5, cargo(x));
            }
            if (kind == Kind.MARKED) {
                for (int x = 0; x < 18; x += 17) {
                    home.removeBlockEntity(at(x, 0, 0));
                    set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
                    ((FurnaceBlockEntity) home.getBlockEntity(at(x, 0, 0))).setItem(0, new ItemStack(Items.IRON_ORE, x + 1));
                }
                shop().remainders.add(new GenericStack(AEItemKey.of(Items.RAW_IRON), ORES));
            }
        }

        /** The player names some sides, and takes it out once more. */
        void introduce() {
            move();
            act("mark", Marks.side(FIRST, Direction.UP), 1);
            act("mark", Marks.side(SECOND, Direction.UP), Marks.NEVER);
            act("mark", Marks.side(KEEPS, Direction.UP), 2);
            named = true;
            move();
        }
        private static Marks said() {
            var marks = new Marks();
            marks.set(Marks.side(FIRST, Direction.UP), 0, 1);
            marks.set(Marks.side(SECOND, Direction.UP), 0, Marks.NEVER);
            marks.set(Marks.side(KEEPS, Direction.UP), 0, 2);
            return marks;
        }
        private void act(String what, int slot, int arg) {
            var error = CoreActions.execute(player, core(), what, shop().id, slot, arg, shop().machines.get(0).id.toString());
            h.assertTrue(error == null, this + ": " + what + " refused: " + error);
        }
        /** Each time that it goes in. */
        private void furnish() {
            for (int x = 0; x < 18; x += 17) {
                player.getInventory().clearOrCountMatchingItems(SoulBoost::isSurge, x == 0 ? 3 : 2, player.inventoryMenu.getCraftSlots());
                player.containerMenu.setCarried(SoulBoost.items(x == 0 ? 3 : 2));
                act("surge", 1 + Area.place(new BlockPos(x, 0, 0)), 0);
                h.assertTrue(player.containerMenu.getCarried().isEmpty(), this + ": no room for surges");
            }
            Machine set = shop().machines.get(0);
            var ore = AEItemKey.of(Items.RAW_IRON);
            shop().takeBack(ore, ORES);
            set.line(FIRST).pending.add(new GenericStack(ore, 6));
            set.pending.add(new GenericStack(ore, 4));
            core().changed();
        }
        private void checkMarked() {
            Room room = core().room();
            // The stone that keeps others off its old ground comes along when it leaves from there once more.
            long ores = Stream.concat(shop().remainders.stream(), shop().machines.stream().flatMap(m -> m.queued().stream()))
                    .filter(stack -> stack.what().equals(AEItemKey.of(Items.RAW_IRON))).mapToLong(GenericStack::amount).sum();
            h.assertTrue(ores == ORES, this + ": " + ores + " ores, " + shop().remainders);
            for (int x = 0; x < 18; x += 17) h.assertTrue(level().getBlockEntity(at(x, 0, 0)) instanceof FurnaceBlockEntity furnace && furnace.countItem(Items.IRON_ORE) == x + 1, this + ": furnace " + x + " lost or changed");
            if (!named) return;
            if (inside) {
                Machine set = shop().machines.get(0);
                h.assertTrue(Arrays.equals(set.marks.save(), said().save()), this + ": marks " + Arrays.toString(set.marks.save()));
                h.assertTrue(room.away.isEmpty(), this + ": still remembered outside");
                h.assertTrue(set.installed() == 5 && set.boosts.stream().allMatch(boost -> boost.surges == 0 || boost.surges == (boost.at.equals(set.pos) ? 3 : boost.at.equals(set.pos.offset(SECOND)) ? 2 : -1)), this + ": surges moved");
                // If the core was saved after it had left, all of that is on its way back to the network.
                h.assertTrue(set.queued().isEmpty() && !store || set.line(FIRST).pending.stream().mapToLong(GenericStack::amount).sum() == 6 && set.pending.stream().mapToLong(GenericStack::amount).sum() == 4, this + ": lines " + set.queued());
            } else {
                BlockPos main = new BlockPos(3, 0, 0);
                h.assertTrue(room.away.size() == 1 && Arrays.equals(room.away.get(GlobalPos.of(home.dimension(), origin.offset(main))).sides(), said().save(main, home, origin).sides()), this + ": remembered " + room.away.keySet());
            }
        }

        /** Where two of the lines lead to, and always have. */
        private void outside() {
            for (int line = 0; line < 3; line += 2) {
                Direction side = line == 0 ? Direction.NORTH : Direction.SOUTH;
                tank(line, out(line), 32_000);
                conduits.lay(out(line).relative(side, -1), "fluid");
                conduits.end(out(line).relative(side, -1), side, "fluid", false);
            }
        }

        /** Two lines of conduits that were cut apart, and a third one. Each draws from one tank, and all they can reach is full. */
        void pipes() {
            built = true;
            for (int line = 0; line < 3; line++) {
                BlockPos from = from(line), to = from.east(5);
                tank(line, from, 20_000);
                tank(line, to, 32_000);
                for (int x = 1; x < 5; x++) {
                    conduits.lay(from.east(x), "fluid");
                    if (line == 1) conduits.cut(from.east(x), Direction.DOWN, "fluid");
                }
                conduits.end(from.east(), Direction.WEST, "fluid", true);
                conduits.end(to.west(), Direction.EAST, "fluid", false);
            }
        }

        private void tank(int line, BlockPos at, int amount) {
            conduits.store(at, Direction.UP, "fluid");
            h.assertTrue(conduits.fluid(at).fill(new FluidStack(line == 1 ? Fluids.LAVA : Fluids.WATER, amount), FluidAction.EXECUTE) == amount, this + ": not filled");
        }

        private static BlockPos from(int line) { return new BlockPos(0, line % 2, line / 2 * 2); }
        private static @Nullable BlockPos out(int line) { return line == 1 ? null : new BlockPos(2, 0, line == 0 ? -2 : 4); }

        /** Every tank that can still be reached has to fill up again. */
        void drain() {
            if (kind.pipes()) for (int line = 0; line < 3; line++) {
                for (BlockPos tank : out(line) == null || inside ? List.of(from(line).east(5)) : List.of(from(line).east(5), out(line))) {
                    h.assertTrue(conduits.fluid(tank).drain(1000, FluidAction.EXECUTE).getAmount() == 1000, this + ": nothing in the tank");
                    drained[line] += 1000;
                }
            }
        }

        private void checkPipes() {
            for (int line = 0; line < 3; line++) {
                BlockPos from = from(line), out = out(line);
                for (int x = 1; x < 5; x++) {
                    BlockPos gone = (inside ? origin : slot).offset(from.east(x));
                    h.assertTrue(!conduits.ghost(inside ? home : rooms, gone, "fluid"), this + ": a ghost of line " + line);
                }
                long left = 20_000 - drained[line];
                var amounts = Stream.of(from, from.east(5), out).filter(Objects::nonNull).map(tank -> conduits.amount(tank, "fluid")).toList();
                h.assertTrue(amounts.equals(out == null ? List.of(left, 32_000L) : List.of(left, 32_000L, 32_000L)), this + ": line " + line + " has " + amounts + " with " + left + " left");
            }
        }

        private ItemStack cargo(int x) {
            var cargo = new ItemStack(Items.DIAMOND, x + 1);
            cargo.setHoverName(Component.literal("Cargo " + number));
            return cargo;
        }

        private ItemStack item() {
            var contents = NonNullList.withSize(6, ItemStack.EMPTY);
            contents.set(5, cargo(0));
            var item = new ItemStack(Items.BARREL);
            BlockItem.setBlockEntityData(item, BlockEntityType.BARREL, ContainerHelper.saveAllItems(new CompoundTag(), contents));
            return item;
        }

        private boolean chested(ItemStack one) {
            return home.getBlockEntity(chest()) instanceof ChestBlockEntity chest && ItemStack.matches(chest.getItem(0), one) && chest.countItem(one.getItem()) == 1;
        }

        /** What the player has of it. */
        private List<ItemStack> held() {
            return player.getInventory().items.stream().filter(stack -> ItemStack.isSameItemSameTags(stack, item())).toList();
        }

        /** What was read from the disk has to be at work before it moves again. */
        void awake() {
            boolean here = Awake.settled(level(), box()), there = Awake.running(home, BoundingBox.fromCorners(origin, origin.offset(size).offset(-1, -1, -1)));
            h.assertTrue(here && there, this + ": still asleep");
        }

        void move() {
            player.setPos(place.getX() + 0.5, place.getY(), place.getZ() - 1.5);
            var shop = shop();
            var error = inside ? MachineMover.withdraw(core(), shop, shop.machines.get(shop.machines.size() - 1), player)
                    : bagged ? MachineInstall.install(core(), shop, held().get(0), player, 1)
                    : single() ? MachineMover.upload(core(), shop, player)
                    : AreaMover.store(core(), shop, new Selection(home.dimension(), box(), origin.offset(3, 0, 0)), player);
            h.assertTrue(error == null, this + " refused: " + error);
            inside = !inside;
            bagged = false;
            if (inside) slot = shop.machines.get(shop.machines.size() - 1).pos;
            if (inside && named) furnish();
            // Ground where something is left goes to nobody else, so the traces of one move stay apart from those of the next.
            if (!inside && !single()) rooms.setBlockAndUpdate(slot.offset(-1, -1, -1), STONE);
        }

        void check() {
            h.assertTrue(home.getBlockEntity(place) instanceof CoreBlockEntity core && core.room() != null, this + ": core lost its room");
            h.assertTrue(shop().machines.size() == (inside ? 1 : 0) + (single() ? 1 : 0)
                    && !MachineMover.hasRecovery(home, core().room(), shop()), this + ": wrong index");
            if (!built) return;
            if (inside) h.assertTrue(shop().machines.get(shop().machines.size() - 1).pos.equals(slot), this + ": index names another place");
            h.assertTrue(held().size() == (bagged ? 1 : 0), this + ": " + held().size() + " in the bag");
            if (kind.pipes()) checkPipes();
            else if (bagged) h.assertTrue(home.isEmptyBlock(origin), this + ": it is above the core as well");
            else if (later && packed()) h.assertTrue(home.isEmptyBlock(origin) && chested(item()), this + ": not just in the chest");
            else if (later && works()) h.assertTrue(level().getBlockEntity(corner()) instanceof BarrelBlockEntity barrel && barrel.isEmpty() && chested(cargo(0)), this + ": did its work twice, or not at all");
            else if (kind == Kind.SPS) {
                h.assertTrue(level().getBlockEntity(at(3, 3, 0)) instanceof TileEntitySPSCasing && spsData().isFormed(), this + ": not formed");
                h.assertTrue(spsData().inputTank.getStored() == POLONIUM, this + ": holds " + spsData().inputTank.getStored());
            } else for (int x = 0; x < size.getX(); x++) {
                if (kind == Kind.MARKED && x % 17 == 0) continue;
                h.assertTrue(level().getBlockEntity(at(x, 0, 0)) instanceof BarrelBlockEntity barrel && ItemStack.matches(barrel.getItem(5), cargo(x))
                        && barrel.countItem(Items.DIAMOND) == x + 1, this + ": barrel " + x + " lost or changed");
            }
            if (kind == Kind.MARKED) checkMarked();
            if (overgrown() && !slot.equals(BlockPos.ZERO)) {
                long logs = (rooms.getBlockState(slot.above()).is(Blocks.BIRCH_LOG) ? 1 : 0)
                        + shop().remainders.stream().filter(rest -> rest.what().equals(AEItemKey.of(Items.BIRCH_LOG))).mapToLong(GenericStack::amount).sum();
                h.assertTrue(logs == 1, this + ": its log became " + logs);
            }
            if (later && fed()) h.assertTrue(((BarrelBlockEntity) level().getBlockEntity(at(17, 0, 0))).countItem(Items.IRON_INGOT) == 1, this + ": what was put in later is lost");
            h.assertTrue(BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(size).offset(-1, -1, -1))
                    .allMatch(at -> (inside ? home : rooms).isEmptyBlock((inside ? origin : slot).offset(at))), this + ": there is a second one");
        }
    }
}
