package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

/** A click that has to wait until a place is {@link Awake}. The player clicks once, and this tries again until it is done. */
final class Errand {
    /** Ten seconds, by the clock and by the ticks: a server that is slow needs more of the one, and a quick one more of the other. */
    private static final int PATIENCE = 200, REMIND = 40;
    /** The last one of each player. */
    private static final Map<UUID, Errand> OPEN = new HashMap<>();
    private final ServerPlayer player;
    private final Supplier<@Nullable Component> attempt;
    private final Consumer<@Nullable Component> answer;
    private final long since = Util.getMillis();
    private Component why;
    private int ticks;

    private Errand(ServerPlayer player, Supplier<@Nullable Component> attempt, Consumer<@Nullable Component> answer, Component why) {
        this.player = player;
        this.attempt = attempt;
        this.answer = answer;
        this.why = why;
    }

    static void register() {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> { if (event.phase == TickEvent.Phase.END) List.copyOf(OPEN.values()).forEach(Errand::tick); });
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> OPEN.clear());
    }

    /** Answers at once if nobody has to wait. Null is success, as with every mover. */
    static void run(ServerPlayer player, Supplier<@Nullable Component> attempt, Consumer<@Nullable Component> answer) {
        OPEN.remove(player.getUUID());
        Component result = attempt.get();
        if (!Awake.waits(result)) {
            answer.accept(result);
            return;
        }
        var errand = new Errand(player, attempt, answer, result);
        OPEN.put(player.getUUID(), errand);
        errand.remind();
    }

    /** What this player is waiting for, if he is. */
    static @Nullable Component pending(ServerPlayer player) {
        var errand = OPEN.get(player.getUUID());
        return errand == null ? null : errand.why;
    }

    private void tick() {
        if (player.isRemoved() || player.hasDisconnected()) {
            OPEN.remove(player.getUUID(), this);
            return;
        }
        Component result = attempt.get();
        if (Awake.waits(result) && (++ticks < PATIENCE || Util.getMillis() - since < PATIENCE * 50)) {
            why = result;
            if (ticks % REMIND == 0) remind();
        } else if (OPEN.remove(player.getUUID(), this)) answer.accept(Awake.waits(result) ? message("still_loading") : result);
    }

    private void remind() {
        if (player.containerMenu instanceof CoreMenu menu) menu.tell(player, why);
        else player.displayClientMessage(why, true);
    }
}
