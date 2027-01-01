package dev.appliedworkshops;

import appeng.api.integrations.igtooltip.ClientRegistration;
import appeng.api.integrations.igtooltip.CommonRegistration;
import appeng.api.integrations.igtooltip.TooltipBuilder;
import appeng.api.integrations.igtooltip.TooltipContext;
import appeng.api.integrations.igtooltip.TooltipProvider;
import appeng.api.integrations.igtooltip.providers.BodyProvider;
import appeng.api.integrations.igtooltip.providers.ServerDataProvider;
import appeng.integration.modules.igtooltip.GridNodeState;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

/** Under the crosshair, the core says whether it is online just as AE2's own blocks do. AE2 passes it on to Jade and its likes. */
public final class CoreTooltip implements TooltipProvider, ServerDataProvider<CoreBlockEntity>, BodyProvider<CoreBlockEntity> {
    private static final String STATE = "State";

    @Override public void registerCommon(CommonRegistration registration) {
        registration.addBlockEntityData(AppliedWorkshops.id("core"), CoreBlockEntity.class, this);
    }
    @Override public void registerClient(ClientRegistration registration) {
        registration.addBlockEntityBody(CoreBlockEntity.class, CoreBlock.class, AppliedWorkshops.id("core_state"), this);
    }

    @Override public void provideServerData(Player player, CoreBlockEntity core, CompoundTag data) { data.putByte(STATE, (byte) state(core).ordinal()); }
    @Override public void buildTooltip(CoreBlockEntity core, TooltipContext context, TooltipBuilder tooltip) {
        if (!context.serverData().contains(STATE)) return;
        tooltip.addLine(GridNodeState.values()[context.serverData().getByte(STATE)].textComponent().withStyle(ChatFormatting.GRAY));
    }

    /** The core itself needs no channel, but its workshops do. */
    static GridNodeState state(CoreBlockEntity core) {
        var state = GridNodeState.fromNode(core.network().getActionableNode());
        var room = core.room();
        return state == GridNodeState.ONLINE && room != null && room.workshops.stream().anyMatch(w -> w.onlineRows < w.providers || w.automatic() && !w.online)
                ? core.network().connecting() ? GridNodeState.NETWORK_BOOTING : GridNodeState.MISSING_CHANNEL : state;
    }
}
