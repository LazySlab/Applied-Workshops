package dev.appliedworkshops;
import com.buuz135.industrialforegoingsouls.block.tile.SoulLaserBaseBlockEntity;
import com.buuz135.industrialforegoingsouls.block_network.SoulNetwork;
import com.buuz135.industrialforegoingsouls.config.ConfigSoulSurge;
import com.hrznstudio.titanium.block_network.INetworkDirectionalConnection;
import com.hrznstudio.titanium.block_network.NetworkManager;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

/** Loaded only with Industrial Foregoing Souls. Its pipes hold no souls: those stay in the laser bases, and a surge fetches them one by one from whatever base its pipes lead to. */
final class SoulPort {
    private SoulPort() {}

    static int extraTicks() { return ConfigSoulSurge.ACCELERATION_TICK; }
    static int soulTime() { return ConfigSoulSurge.SOUL_TIME; }

    /** Fetches one, by whatever pipe or base stands next to the core. */
    static boolean take(CoreBlockEntity core) {
        var networks = NetworkManager.get(core.getLevel());
        for (Direction side : Direction.values()) {
            var pipe = networks.getElement(core.getBlockPos().relative(side));
            if (pipe == null || !pipe.canConnectFrom(side.getOpposite()) || !(pipe.getNetwork() instanceof SoulNetwork souls)) continue;
            for (var base : List.copyOf(souls.getSoulLaserDrills())) {
                // The list may still name some that were cut off.
                if (base.getNetwork() != souls || !base.getLevel().isLoaded(base.getPos()) || !(base.getLevel().getBlockEntity(base.getPos()) instanceof SoulLaserBaseBlockEntity tile) || tile.getSoulAmount() <= 0) continue;
                tile.useSoul();
                tile.setChanged(); // It does not see to that itself, and after a restart it would have the soul again.
                return true;
            }
        }
        return false;
    }

    static CoreBlock core(BlockBehaviour.Properties properties) { return new Core(properties); }

    /** The pipes only reach out for blocks that say so themselves. */
    private static final class Core extends CoreBlock implements INetworkDirectionalConnection {
        Core(BlockBehaviour.Properties properties) { super(properties); }
        @Override public boolean canConnect(BlockState state, Direction direction) { return true; }
    }
}
