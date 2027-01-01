package dev.appliedworkshops;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;
import snownee.jade.api.view.IServerExtensionProvider;
import snownee.jade.api.view.ViewGroup;

/**
 * Hides Jade's energy bar on the core. The core keeps no more FE than its machines use in about a second, so its
 * "maximum" rises and falls with them, and a bar tells nobody whether there is enough. Only Jade loads this class.
 */
@WailaPlugin
public final class JadeCompat implements IWailaPlugin {
    @Override public void register(IWailaCommonRegistration registration) {
        registration.registerEnergyStorage(new NoBar(), CoreBlockEntity.class);
    }

    private static final class NoBar implements IServerExtensionProvider<CoreBlockEntity, CompoundTag> {
        // An empty list is an answer; null would let Jade fall back to the plain capability.
        @Override public List<ViewGroup<CompoundTag>> getGroups(ServerPlayer player, ServerLevel level, CoreBlockEntity core, boolean details) { return List.of(); }
        @Override public ResourceLocation getUid() { return AppliedWorkshops.id("core_energy"); }
    }
}
