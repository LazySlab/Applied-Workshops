package dev.appliedworkshops;

import com.buuz135.industrialforegoingsouls.capabilities.ISoulHandler;
import com.buuz135.industrialforegoingsouls.capabilities.SoulCapabilities;
import com.buuz135.industrialforegoingsouls.config.ConfigSoulSurge;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/** Loaded only with Industrial Foregoing Souls. Its pipes connect to the core and fill it; whatever goes in stays in. */
record SoulPort(CoreBlockEntity core) implements ISoulHandler {
    static void register(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(SoulCapabilities.BLOCK, AppliedWorkshops.CORE_ENTITY.get(), (core, side) -> new SoulPort(core));
    }

    static int extraTicks() { return ConfigSoulSurge.ACCELERATION_TICK; }
    static int soulTime() { return ConfigSoulSurge.SOUL_TIME; }

    @Override public int fill(int amount, Action action) {
        Room room = core.isRemoved() ? null : core.room();
        int taken = room == null ? 0 : Math.clamp(getTankCapacity(0) - room.souls, 0, Math.max(0, amount));
        if (taken > 0 && action.execute()) {
            room.souls += taken;
            core.dirty();
        }
        return taken;
    }
    /** A pipe takes from everything that lets it, so it would carry them round in circles. */
    @Override public int drain(int amount, Action action) { return 0; }
    @Override public int getSoulTanks() { return 1; }
    @Override public int getSoulInTank(int tank) {
        Room room = core.room();
        return room == null ? 0 : room.souls;
    }
    /** One soul for each surge, which is also what a placed one takes at a time. */
    @Override public int getTankCapacity(int tank) {
        Room room = core.room();
        return room == null ? 0 : room.surges;
    }
}
