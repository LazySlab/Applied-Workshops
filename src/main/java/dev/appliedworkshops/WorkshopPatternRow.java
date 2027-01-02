package dev.appliedworkshops;

import java.util.List;
import javax.annotation.Nullable;

import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IManagedGridNode;
import appeng.api.stacks.AEItemKey;
import appeng.helpers.patternprovider.PatternContainer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/** One stable terminal host per provider, backed by the workshop's only copy of its patterns. */
final class WorkshopPatternRow implements PatternContainer {
    private final CoreBlockEntity core;
    private final Workshop workshop;
    /** Which of its kind. When a row goes in before those of Advanced AE, each of them stays what it was. */
    final boolean advanced;
    final int number;
    private boolean removed;
    final IManagedGridNode node;

    WorkshopPatternRow(CoreBlockEntity core, Workshop workshop, boolean advanced, int number) {
        this.core = core;
        this.workshop = workshop;
        this.advanced = advanced;
        this.number = number;
        node = GridHelper.createManagedNode(this, (owner, changed) -> {})
                .setFlags(GridFlags.CANNOT_CARRY).setIdlePowerUsage(0)
                .setVisualRepresentation(AppliedWorkshops.CORE.get());
    }

    private int row() { return advanced ? workshop.rows(false) + number : number; }

    void destroy() {
        removed = true;
        node.destroy();
    }

    @Override public @Nullable IGrid getGrid() { return removed ? null : node.getGrid(); }

    @Override public boolean isVisibleInTerminal() {
        if (removed || !node.isActive() || number >= workshop.rows(advanced) || row() >= workshop.onlineRows) return false;
        var room = core.room();
        return room != null && room.workshops.contains(workshop) && getGrid() == core.network().grid();
    }

    @Override public long getTerminalSortOrder() { return row(); }

    @Override public PatternContainerGroup getTerminalGroup() {
        var room = core.room();
        // A provider in the world goes by the machine next to it as well.
        var machine = workshop.machines.isEmpty() ? ItemStack.EMPTY : workshop.machines.getFirst().icon;
        return new PatternContainerGroup(AEItemKey.of(machine.isEmpty() ? AppliedWorkshops.CORE.get() : machine.getItem()), workshop.label(),
                List.of(Component.literal(room == null ? "" : room.name), Component.literal(core.getBlockPos().toShortString())));
    }

    @Override public InternalInventory getTerminalPatternInventory() {
        // AE2 keeps this inventory on its server-side tracker. A stale tracker must not edit
        // another row after a resize, a rebind, or the host moving to a different grid.
        return new View(getGrid());
    }

    private final class View implements InternalInventory {
        private final IGrid openedOn;
        private int lastRead = -1;

        View(IGrid openedOn) { this.openedOn = openedOn; }

        private boolean valid() {
            return openedOn != null && openedOn == getGrid() && isVisibleInTerminal();
        }

        private ItemStack pattern(int slot) { return workshop.patterns.get(row() * 9 + slot); }

        @Override public int size() { return 9; }
        @Override public int getSlotLimit(int slot) { return 1; }
        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return valid() && Workshop.lost(pattern(slot)) == null && WorkshopNetwork.fits(core, stack, advanced);
        }

        @Override public ItemStack getStackInSlot(int slot) {
            lastRead = slot;
            return valid() && Workshop.lost(pattern(slot)) == null ? pattern(slot) : ItemStack.EMPTY;
        }

        @Override public void setItemDirect(int slot, ItemStack stack) {
            if (!valid() || Workshop.lost(pattern(slot)) != null) return;
            if (!stack.isEmpty() && (stack.getCount() != 1 || !isItemValid(slot, stack))) return;
            workshop.patterns.set(row() * 9 + slot, stack);
            // Nobody tells us whose hand this is. The bag of whoever has something open is saved along with the index.
            if (core.getLevel() instanceof ServerLevel level) for (var player : level.getServer().getPlayerList().getPlayers()) {
                if (player.containerMenu != player.inventoryMenu) RoomStore.get(level).users.add(player.getUUID());
            }
            core.changed();
        }

        @Override public InternalInventory getSlotInv(int slot) {
            // AE2 19.2.17 MOVE_REGION reads each row slot in turn but writes every remainder
            // through the originally clicked slot proxy. Route those writes back to the slot
            // just read; ordinary single-slot operations read and write the same slot.
            lastRead = slot;
            return new InternalInventory() {
                @Override public int size() { return 1; }
                @Override public int getSlotLimit(int i) { return 1; }
                @Override public ItemStack getStackInSlot(int i) { return View.this.getStackInSlot(slot); }
                @Override public boolean isItemValid(int i, ItemStack stack) { return View.this.isItemValid(slot, stack); }
                @Override public void setItemDirect(int i, ItemStack stack) {
                    View.this.setItemDirect(lastRead, stack);
                }
            };
        }
    }
}
