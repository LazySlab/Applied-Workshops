package dev.appliedworkshops;

import appeng.api.implementations.menuobjects.ItemMenuHost;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.menu.AEBaseMenu;
import appeng.menu.ISubMenu;
import appeng.parts.AEBasePart;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;

/**
 * The screen of a machine goes on working when that has just left: one could take out of it what has already gone along. Many mods never
 * notice, so whoever looks at it is sent off first. Everybody else around here has nothing to do with it and is left alone.
 */
final class OpenScreens {
    /** From this far some mods still let a player use a machine. */
    private static final int REACH = 64;

    private OpenScreens() {}

    static void close(ServerLevel level, BoundingBox box) {
        // From one terminal all patterns of a network can be reached.
        boolean patterns = BlockPos.betweenClosedStream(box).anyMatch(pos -> level.getBlockEntity(pos) instanceof PatternContainer);
        BoundingBox around = box.inflatedBy(1); // Some workbenches show what is in the chest next to them.
        for (ServerPlayer player : List.copyOf(level.getServer().getPlayerList().getPlayers())) {
            var menu = player.containerMenu;
            // Nor is there anything to take in the window for an order that a core has opened.
            if (menu == player.inventoryMenu || menu instanceof CoreMenu || menu instanceof ISubMenu order && order.getHost() instanceof CoreBlockEntity) continue;
            var places = new ArrayList<GlobalPos>();
            for (var slot : menu.slots) look(slot.container, player, places);
            fields(menu, AbstractContainerMenu.class, player, places);
            if (patterns && menu instanceof AEBaseMenu || places.stream().anyMatch(at -> at.dimension() == level.dimension() && around.isInside(at.pos()))
                    // If it does not say what it is about, it has to be near.
                    || places.isEmpty() && player.level() == level && AABB.of(box).distanceToSqr(player.position()) <= REACH * REACH) {
                player.closeContainer(); // Which gives back what he holds.
            }
        }
    }

    /** What it knows about where its things are. Nearly every menu keeps its machine, or where that stands. */
    private static void fields(Object any, Class<?> end, ServerPlayer player, List<GlobalPos> places) {
        try {
            for (Class<?> type = any.getClass(); type != end; type = type.getSuperclass()) for (var field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive() && field.trySetAccessible()) look(field.get(any), player, places);
            }
        } catch (IllegalAccessException | RuntimeException | LinkageError ex) {
            places.clear(); // A mod that is not there. So nobody knows.
        }
    }

    private static void look(Object any, ServerPlayer player, List<GlobalPos> places) {
        switch (any) {
            case BlockEntity tile when tile.getLevel() != null -> places.add(GlobalPos.of(tile.getLevel().dimension(), tile.getBlockPos()));
            case AEBasePart part -> look(part.getBlockEntity(), player, places);
            case CompoundContainer chests -> fields(chests, Object.class, player, places);
            case ContainerLevelAccess access -> access.evaluate((level, pos) -> GlobalPos.of(level.dimension(), pos)).ifPresent(places::add);
            case BlockPos pos -> places.add(GlobalPos.of(player.level().dimension(), pos.immutable()));
            case ItemMenuHost<?> hand -> places.add(GlobalPos.of(player.level().dimension(), player.blockPosition()));
            case null, default -> {}
        }
    }
}
