package dev.appliedworkshops;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * The players that machines of other mods pretend to be. Some mods keep a single one for everything that somebody has put
 * down, or even for all there is, and it stays in the world where the first of these machines was at work. Whatever it uses
 * an item on is in that world, too. So a machine in a room would build outside, at the same coordinates, or the other way
 * round. It does not matter how the machine got there, and both may be at work at the same time.
 * <p>Before they touch a block, most ask whether they may, and say in which world it is. So that is where the stand-in goes,
 * until this world has had its turn. Only if one of the two worlds is ours: what happens between the others is none of our business.
 */
final class StandIns {
    /** There is only one of these, and it asks nobody. */
    private static final Set<String> SILENT = Set.of("reliquary.entity.ReliquaryFakePlayer");
    /** They come along into the rooms each time these have their turn, and never stay there. */
    static final Set<FakePlayer> ALONG = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<FakePlayer, ServerLevel> AWAY = new IdentityHashMap<>();

    private StandIns() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, StandIns::asked); // Claims are looked up where the player is.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (LevelTickEvent.Pre event) -> {
            if (event.getLevel() instanceof ServerLevel level && rooms(level)) ALONG.forEach(player -> go(player, level));
        });
        NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
            if (event.getLevel() instanceof ServerLevel level) sendHome(level);
        });
        NeoForge.EVENT_BUS.addListener((EntityEvent.EntityConstructing event) -> {
            if (event.getEntity() instanceof FakePlayer player && SILENT.contains(player.getClass().getName())) ALONG.add(player);
        });
    }

    private static boolean rooms(Level level) { return level.dimension() == Machine.ROOMS; }

    private static void asked(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof FakePlayer player && event.getLevel() instanceof ServerLevel level && (rooms(level) || rooms(player.level()))) go(player, level);
    }

    private static void go(FakePlayer player, ServerLevel level) {
        if (player.level() == level) return;
        AWAY.putIfAbsent(player, player.serverLevel());
        player.setServerLevel(level);
    }

    private static void sendHome(ServerLevel level) {
        AWAY.forEach(FakePlayer::setServerLevel);
        AWAY.clear();
        // The first pedestal of all was in a room. Those outside expect it out there, and nobody would fetch it.
        if (rooms(level)) for (var player : ALONG) if (rooms(player.level())) player.setServerLevel(level.getServer().overworld());
    }
}
