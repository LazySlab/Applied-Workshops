package dev.appliedworkshops;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.players.PlayerList;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * A server that runs a thousand tests is never rid of anything by itself. The game remembers every player a test has made, with
 * two megabytes of advancements each, and every step of a test along with all it had in hand. Places stay loaded as long as the
 * tests next to them, and so does what the cores there have in the rooms. So all that is let go of after each batch.
 */
@EventBusSubscriber(modid = AppliedWorkshops.ID)
final class Tidy {
    private static final List<Runnable> LATER = new ArrayList<>();

    private Tidy() {}

    /** To be done when all tests of this batch are over. */
    static void afterwards(Runnable work) { LATER.add(work); }

    /** With aw.lane=2/4 this is the second of four servers that share the tests. Each of them comes to the same split, and the long ones are spread evenly. */
    @SubscribeEvent
    static void share(ServerAboutToStartEvent event) {
        String lane = System.getProperty("aw.lane", "");
        if (lane.isEmpty() || !(event.getServer() instanceof GameTestServer server)) return;
        int mine = Integer.parseInt(lane.substring(0, lane.indexOf('/'))) - 1, all = Integer.parseInt(lane.substring(lane.indexOf('/') + 1));
        if (mine < 0 || mine >= all) throw new IllegalArgumentException("No such lane: " + lane);
        List<TestFunction> tests = get(GameTestServer.class, server, "testFunctions");
        // Some have the same name in two classes. Nobody can tell which of them comes first, so they stay together.
        record Key(int ticks, String name) {}
        var order = Comparator.comparingInt((Key key) -> -key.ticks).thenComparing(Key::name);
        var keys = tests.stream().map(test -> new Key(test.maxTicks(), test.testName())).distinct().sorted(order).toList();
        tests.removeIf(test -> keys.indexOf(new Key(test.maxTicks(), test.testName())) % all != mine);
        tests.sort(Comparator.comparing(test -> new Key(test.maxTicks(), test.testName()), order)); // Then the long ones do not each hold up a batch of short ones.
    }

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        // Always in the morning. Bees stay inside at night, and it would be another test each time that has its turn then.
        server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        server.overworld().setDayTime(1000);
        List<GameTestBatch> batches = get(GameTestServer.class, server, "testBatches");
        // After the last one the server saves and stops, just as it does for players. There are tests that go on from there.
        for (int i = 0; i < batches.size() - 1; i++) {
            var batch = batches.get(i);
            batches.set(i, new GameTestBatch(batch.name(), batch.gameTestInfos(), batch.beforeBatchFunction(), batch.afterBatchFunction().andThen(level -> letGo(server))));
        }
    }

    private static void letGo(GameTestServer server) {
        LATER.forEach(Runnable::run);
        LATER.clear();
        Collection<GameTestInfo> tests = get(MultipleTestTracker.class, get(GameTestServer.class, server, "testTracker"), "tests");
        for (var test : tests) {
            if (!test.isDone()) continue;
            test.sequences.clear();
            Map<Runnable, Long> timed = get(GameTestInfo.class, test, "runAtTickTimeMap");
            timed.clear();
        }
        // As if everybody had left. Their chunks may well stay for the tests next to them.
        for (var level : server.getAllLevels()) for (long chunk : new LongArrayList(level.getForcedChunks())) level.setChunkForced(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), false);
        for (var room : RoomStore.get(server.overworld()).all()) {
            var home = room.core == null ? null : server.getLevel(room.core.dimension());
            var chunk = home == null ? null : home.getChunkSource().getChunkNow(room.core.pos().getX() >> 4, room.core.pos().getZ() >> 4);
            if (chunk != null && chunk.getBlockEntity(room.core.pos()) instanceof CoreBlockEntity core) core.onChunkUnloaded();
        }
        Map<UUID, PlayerAdvancements> advancements = get(PlayerList.class, server.getPlayerList(), "advancements");
        advancements.values().forEach(PlayerAdvancements::stopListening);
        advancements.clear();
        Map<UUID, ServerStatsCounter> stats = get(PlayerList.class, server.getPlayerList(), "stats");
        stats.clear();
        server.getAllLevels().forEach(FakePlayerFactory::unloadLevel);
    }

    private static <T, E> T get(Class<? super E> type, E from, String field) { return ObfuscationReflectionHelper.getPrivateValue(type, from, field); }
}
