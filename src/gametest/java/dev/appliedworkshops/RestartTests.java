package dev.appliedworkshops;

import appeng.api.config.SchedulingMode;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Two ordinary GameTestServer shutdown/startup cycles; no manual NBT round trip or rebind. */
@GameTestHolder("aw_restart")
@PrefixGameTestTemplate(false)
public final class RestartTests {
    private static final BlockPos CORE = new BlockPos(1032, 96, 1032);
    private static final BlockPos TOP = CORE.above();
    private static final UUID OWNER = UUID.fromString("bf88194f-7a1b-42a1-a9ea-79f589ce11df");
    private static final GenericStack PENDING = new GenericStack(AEItemKey.of(Items.RAW_IRON), 5);
    private static final GenericStack RETURN = new GenericStack(AEItemKey.of(Items.COAL), 3);
    /** What should be on its way: as it was at the checkpoint, or as only the chunk of the core has seen it since. */
    private static GenericStack pending = PENDING, back = RETURN;
    private static int energy = 723;

    // NeoForge filters by template namespace. The test build aliases appliedworkshops:empty here.
    @GameTest(template = "empty", timeoutTicks = 2400)
    public static void storedMachineSurvivesRestart(GameTestHelper h) throws IOException {
        ServerLevel home = h.getLevel();
        var server = home.getServer();
        Path world = server.getWorldPath(LevelResource.ROOT).toRealPath();
        String expected = System.getProperty("aw.restart.world", "");
        String phase = System.getProperty("aw.restart.phase", "");
        h.assertTrue(server instanceof GameTestServer && home == server.overworld()
                && "aw_restart".equals(System.getProperty("neoforge.enabledGameTestNamespaces"))
                && Path.of(expected).isAbsolute() && world.equals(Path.of(expected).toRealPath())
                && (phase.equals("setup") || phase.equals("verify")), "Expected an isolated restart test world and phase");
        Path receipt = world.resolve("aw-restart.txt");
        String crashTrial = System.getProperty("aw.restart.crash", "");
        boolean crash = !crashTrial.isEmpty();
        if (crash) {
            Path dir = Path.of("").toRealPath();
            h.assertTrue(crashTrial.matches("crash-[A-Za-z0-9]{8}") && world.equals(dir.resolve("world"))
                    && dir.endsWith(Path.of("build", "aw-restart", crashTrial))
                    && Files.isRegularFile(dir.resolve("armed")), "Not an armed, disposable crash trial");
        }
        boolean setup = phase.equals("setup");
        h.assertTrue(setup ? Files.notExists(receipt) : Files.isRegularFile(receipt), "Wrong world or repeated setup");
        String cut = System.getProperty("aw.restart.cut", "");
        if (!cut.isEmpty()) {
            h.assertTrue(crash, "Only for a disposable world");
            if (setup) PowerCut.setup(h, crashTrial, receipt, cut.equals("final"));
            else PowerCut.verify(h, receipt, cut.equals("final"));
            return;
        }
        home.setChunkForced(CORE.getX() >> 4, CORE.getZ() >> 4, true);
        home.getChunkAt(CORE);
        var owner = new FakePlayer(home, new GameProfile(OWNER, "RestartOwner"));
        owner.setPos(CORE.getX() + 0.5, CORE.getY(), CORE.getZ() - 1.5);
        String jvm = Long.toString(ManagementFactory.getRuntimeMXBean().getStartTime());
        if (setup) {
            prepare(h, home, owner);
            String identity = checkStored(h, home, owner);
            var order = new RestartOrder(h, CORE.south(4));
            var sequence = order.dispatch();
            Runnable checkpoint = () -> {
                h.assertTrue(checkStored(h, home, owner).equals(identity), "Stored assets changed before shutdown");
                // Record identifiers and a progress counter, never a fallback copy of assets.
                faster(h, home, owner);
                if (crash) h.assertTrue(server.saveEverything(false, true, true), "Unable to flush checkpoint");
                try {
                    Files.write(receipt, List.of(jvm, identity, Integer.toString(order.progress()), order.identity()),
                            StandardOpenOption.CREATE_NEW);
                } catch (IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            };
            if (crash) {
                order.processPastCheckpoint(sequence, checkpoint).thenExecute(() -> {
                    // Vanilla saves chunks all the time, and the index once in five minutes.
                    var core = (CoreBlockEntity) home.getBlockEntity(CORE);
                    goneOn();
                    core.room().workshops.getFirst().machines.getFirst().pending.set(0, pending);
                    core.room().workshops.getFirst().remainders.set(0, back);
                    order.moveOn();
                    h.assertTrue(core.receiveEnergy(energy - core.room().energy, false) > 0, "Core refused more test energy");
                    checkStored(h, home, owner);
                    home.getChunkSource().save(true);
                    // A second, loaded machine crosses dimensions AFTER the checkpoint. Do not save
                    // again: recovery must roll it back to exactly one hosted furnace, never two.
                    withdraw(h, home, owner);
                    System.out.println("AW_CRASH_ARMED " + crashTrial + " processing=" + order.progress());
                    System.out.flush();
                    // Only this test JVM exits. No shutdown hooks or last-minute world save.
                    Runtime.getRuntime().halt(86);
                });
            } else sequence.thenExecute(checkpoint).thenSucceed();
        } else {
            var prior = Files.readAllLines(receipt);
            if (crash) goneOn();
            h.assertTrue(prior.size() == 4 && !prior.getFirst().equals(jvm), "Verify must run in a new JVM");
            // Only load the home chunk. The cores must reacquire their own storage tickets.
            var order = new RestartOrder(h, CORE.south(4));
            if (crash) order.goneOn();
            var sequence = h.startSequence().thenWaitUntil(() -> awaitActivation(h, home, prior.get(1)))
                    .thenExecute(() -> {
                        h.assertTrue(checkStored(h, home, owner).equals(prior.get(1)), "Stored identities or site changed");
                        var running = TimeTests.on(Machine.level(home), machine(home).pos);
                        h.assertTrue(running.size() == 2, "It was sped up twice, and now by " + running);
                        withdraw(h, home, owner);
                        h.assertTrue(running.stream().allMatch(Entity::isRemoved), "They have stayed");
                    });
            int savedProgress = Integer.parseInt(prior.get(2));
            h.assertTrue(crash ? savedProgress >= 10 : savedProgress == 0, "Wrong checkpoint type");
            order.resume(sequence, prior.getLast(), savedProgress)
                    .thenExecute(() -> home.setChunkForced(CORE.getX() >> 4, CORE.getZ() >> 4, false))
                    .thenSucceed();
        }
    }

    private static void goneOn() {
        pending = new GenericStack(PENDING.what(), 2);
        back = new GenericStack(RETURN.what(), 1);
        energy = 801;
    }

    private static void awaitActivation(GameTestHelper h, ServerLevel home, String identity) {
        var storage = Machine.level(home);
        BlockPos site = BlockPos.of(Long.parseLong(identity.substring(identity.lastIndexOf(' ') + 1)));
        boolean homeTicking = home.shouldTickBlocksAt(new ChunkPos(CORE).toLong());
        boolean node = home.isLoaded(CORE) && home.getBlockEntity(CORE) instanceof CoreBlockEntity core
                && core.network().getActionableNode() != null;
        boolean ticket = ForcedChunkManager.hasForcedChunks(storage);
        boolean storageTicking = storage.shouldTickBlocksAt(new ChunkPos(site).toLong());
        boolean ready = homeTicking && node && ticket && storageTicking && storage.isLoaded(site) && Awake.settled(storage, new BoundingBox(site));
        // GameTest ticks are unpaced. Wait for chunk IO, not a fixed number of wall-clock frames.
        if (ready || h.getTick() == 1 || h.getTick() == 30 || h.getTick() >= 2300) {
            String state = "tick=" + h.getTick() + ", core=" + status(home, CORE) + ", coreTicking=" + homeTicking
                    + ", coreBE=" + home.getBlockEntity(CORE) + ", entities=" + home.areEntitiesLoaded(ChunkPos.asLong(CORE))
                    + ", room=" + (home.getBlockEntity(CORE) instanceof CoreBlockEntity be ? be.room() : null)
                    + ", node=" + node + ", roomTicket=" + ticket + ", machine=" + status(storage, site)
                    + ", machineTicking=" + storageTicking;
            com.mojang.logging.LogUtils.getLogger().info("AW restart activation: {}", state);
            h.assertTrue(ready || h.getTick() < 2300, "Core did not activate machine: " + state);
        }
        h.assertTrue(ready, "Waiting for stored machine activation");
    }

    private static String status(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? "unloaded" : chunk.getFullStatus().name();
    }

    private static ItemStack pattern() {
        return PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)));
    }

    private static void prepare(GameTestHelper h, ServerLevel home, FakePlayer owner) {
        h.assertTrue(RoomStore.get(home).owned(OWNER).isEmpty() && home.isEmptyBlock(CORE) && home.isEmptyBlock(TOP),
                "Setup requires fresh, empty positions");
        var block = AppliedWorkshops.CORE.get();
        home.setBlockAndUpdate(CORE, block.defaultBlockState());
        block.setPlacedBy(home, CORE, home.getBlockState(CORE), owner, new ItemStack(block));
        var core = (CoreBlockEntity) home.getBlockEntity(CORE);
        var room = core.room();
        room.name = "Restart room";
        h.assertTrue(core.receiveEnergy(723, false) == 723, "Core refused test energy");
        var shop = room.workshops.getFirst(); // The one every new core comes with.
        shop.rename("Iron line");
        shop.resize(1);
        shop.patterns.set(8, pattern());
        shop.blocking = true;
        shop.schedule = SchedulingMode.RANDOM;
        shop.faces[2] = 65;
        home.setBlockAndUpdate(TOP, Blocks.FURNACE.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var furnace = (FurnaceBlockEntity) home.getBlockEntity(TOP);
        // Full input and no fuel: neither progress nor retries can change the inventory between phases.
        furnace.setItem(0, new ItemStack(Items.RAW_IRON, 64));
        furnace.setItem(2, new ItemStack(Items.IRON_INGOT, 11));
        var error = MachineMover.upload(core, shop, owner);
        h.assertTrue(error == null, "Upload failed: " + error);
        shop.machines.getFirst().surges = 2;
        shop.machines.getFirst().pending.add(PENDING);
        shop.remainders.add(RETURN);
        core.changed();
    }

    private static String checkStored(GameTestHelper h, ServerLevel home, FakePlayer owner) {
        h.assertTrue(home.getBlockEntity(CORE) instanceof CoreBlockEntity && home.isEmptyBlock(TOP),
                "Core missing or machine duplicated above it");
        var core = (CoreBlockEntity) home.getBlockEntity(CORE);
        Room room = core.room();
        h.assertTrue(room != null && core.canManage(owner) && RoomStore.get(home).owned(OWNER).equals(List.of(room)),
                "Core did not reconnect to its sole owned room");
        h.assertTrue(room.name.equals("Restart room") && room.energy == energy && room.workshops.size() == 1
                && room.used() == 1, "Room energy, name or counts changed");
        var shop = room.workshops.getFirst();
        h.assertTrue(shop.name.equals("Iron line") && shop.blocking && shop.schedule == SchedulingMode.RANDOM && shop.faces[2] == 65 && shop.providers == 1
                && shop.patterns.size() == 9 && shop.patterns.stream().filter(s -> !s.isEmpty()).count() == 1
                && ItemStack.matches(shop.patterns.get(8), pattern()), "Settings or installed pattern changed");
        var machine = shop.machines.getFirst();
        h.assertTrue(machine.front == Direction.EAST && machine.icon.is(Items.FURNACE) && machine.surges == 2
                && machine.pending.equals(List.of(pending))
                && shop.remainders.equals(List.of(back)), "Machine record, target or material counts changed");
        var storage = Machine.level(home);
        h.assertTrue(storage.isLoaded(machine.pos), "Core did not load the machine chunk");
        checkCargo(h, storage, machine.pos);
        for (Direction d : Direction.values()) {
            h.assertTrue(storage.getBlockEntity(machine.pos.relative(d)) instanceof MachinePorts.Port port
                    && port.facesMachine(d.getOpposite()), "Missing or reversed port: " + d);
        }
        return room.id + " " + room.binding + " " + shop.id + " " + machine.id + " " + machine.pos.asLong();
    }

    private static void checkCargo(GameTestHelper h, ServerLevel level, BlockPos pos) {
        h.assertTrue(level.getBlockEntity(pos) instanceof FurnaceBlockEntity furnace
                && furnace.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.EAST
                && ItemStack.matches(furnace.getItem(0), new ItemStack(Items.RAW_IRON, 64))
                && furnace.getItem(1).isEmpty()
                && ItemStack.matches(furnace.getItem(2), new ItemStack(Items.IRON_INGOT, 11)),
                "Furnace facing, input, fuel or output changed at " + pos);
    }

    private static Machine machine(ServerLevel home) { return ((CoreBlockEntity) home.getBlockEntity(CORE)).room().workshops.getFirst().machines.getFirst(); }
    /** Without fuel it makes no difference to the furnace. */
    private static void faster(GameTestHelper h, ServerLevel home, FakePlayer owner) {
        var core = (CoreBlockEntity) home.getBlockEntity(CORE);
        for (var held : List.of(TimeTests.bottle(), TimeTests.wand())) {
            owner.containerMenu.setCarried(held);
            var told = CoreActions.execute(owner, core, "time", core.room().workshops.getFirst().id, 0, 0, machine(home).id.toString());
            h.assertTrue(told != null && TimeBoost.went(told), "It says: " + told);
        }
    }

    private static void withdraw(GameTestHelper h, ServerLevel home, FakePlayer owner) {
        var core = (CoreBlockEntity) home.getBlockEntity(CORE);
        var shop = core.room().workshops.getFirst();
        var machine = shop.machines.getFirst();
        var error = MachineMover.withdraw(core, shop, machine, owner);
        h.assertTrue(error == null, "Withdrawal after restart failed: " + error);
        var storage = Machine.level(home);
        h.assertTrue(core.room().used() == 0 && storage.isEmptyBlock(machine.pos)
                && storage.getBlockEntity(machine.pos) == null, "Machine still present in storage");
        for (Direction d : Direction.values()) {
            h.assertTrue(storage.isEmptyBlock(machine.pos.relative(d)), "Port left behind: " + d);
        }
        checkCargo(h, home, TOP);
        h.assertTrue(machine.pending.isEmpty()
                && shop.remainders.equals(List.of(back, pending)), "Undelivered items were lost or duplicated");
    }
}
