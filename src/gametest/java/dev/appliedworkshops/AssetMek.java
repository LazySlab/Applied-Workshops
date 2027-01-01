package dev.appliedworkshops;

import appeng.core.definitions.AEItems;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Consumer;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.api.security.SecurityMode;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForgeEventHandler;
import net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent;

/** Loaded only when the optional Mekanism runtime is present. */
final class AssetMek {
    static void roundTrip(AssetTests.Rig r) {
        r.level.setBlockAndUpdate(r.top, MekanismBlocks.ENRICHMENT_CHAMBER.defaultState());
        var tile = (TileEntityEnrichmentChamber) r.level.getBlockEntity(r.top);
        var visitor = r.player("visitor");
        known(r.owner, visitor);
        UUID owner = r.owner.getUUID();
        UUID other = visitor.getUUID();
        tile.setOwnerUUID(other);
        tile.getSecurity().setMode(SecurityMode.PRIVATE);
        r.h.assertTrue(AppliedWorkshops.message("not_yours").equals(MachineMover.upload(r.core, r.shop, r.owner))
                && r.level.getBlockEntity(r.top) == tile && other.equals(tile.getOwnerUUID()) && r.room.used() == 0,
                "Moved a machine that another player keeps to himself");
        // If he does not, anybody can dig it up. It stays his.
        tile.getSecurity().setMode(SecurityMode.PUBLIC);
        r.withdraw(r.upload());
        tile = (TileEntityEnrichmentChamber) r.level.getBlockEntity(r.top);
        r.h.assertTrue(other.equals(tile.getOwnerUUID()), "It is of " + tile.getOwnerUUID());
        tile.setOwnerUUID(owner);
        tile.setFacing(Direction.WEST);
        tile.getComponent().addUpgrades(Upgrade.SPEED, 3);
        tile.getComponent().addUpgrades(Upgrade.ENERGY, 2);
        tile.getConfig().getConfig(TransmissionType.ITEM).setDataType(DataType.OUTPUT, RelativeSide.FRONT);
        tile.getEnergyContainers(null).getFirst().setEnergy(1234);
        tile.getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).findFirst().orElseThrow()
                .setStack(new ItemStack(Items.IRON_ORE, 5));
        check(r, tile, owner);
        Machine m = r.upload();
        check(r, (TileEntityEnrichmentChamber) r.storage.getBlockEntity(m.pos), owner);
        r.withdraw(m);
        check(r, (TileEntityEnrichmentChamber) r.level.getBlockEntity(r.top), owner);
    }

    /** GameTestServer lacks a profile cache. Prime NeoForge's username cache for both security frequencies without broadcasting synthetic login events to other mods. */
    private static void known(ServerPlayer... players) {
        var login = new NeoForgeEventHandler();
        for (var player : players) login.playerLogin(new PlayerLoggedInEvent(player));
    }

    /** What somebody keeps private nobody else can dig up, wherever it stands. So nobody else gets it out of a core either, on its own or as part of an installation. He could not put it back. */
    static void kept(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(0, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        var guest = r.online("guest");
        known(r.owner, guest);
        Consumer<BlockPos> keep = pos -> {
            r.level.setBlockAndUpdate(pos, MekanismBlocks.ENRICHMENT_CHAMBER.defaultState());
            var tile = (TileEntityEnrichmentChamber) r.level.getBlockEntity(pos);
            tile.setOwnerUUID(r.owner.getUUID());
            tile.getSecurity().setMode(SecurityMode.PRIVATE);
            h.assertTrue(r.level.getBlockState(pos).getDestroyProgress(guest, r.level, pos) == 0, "By hand he can take it anyway");
        };
        keep.accept(r.top);
        Machine m = r.upload();
        for (int bag = 0; bag < 2; bag++) {
            var error = CoreActions.execute(guest, r.core, "withdraw", r.shop.id, 0, bag, m.id.toString());
            h.assertTrue(AppliedWorkshops.message("not_yours").equals(error) && r.shop.machines.contains(m) && guest.getInventory().isEmpty(), "He has got it out: " + error);
        }
        r.withdraw(m);
        r.level.removeBlock(r.top, false);
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), r.owner);
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        keep.accept(t.origin.east());
        t.goesIn(r.core, r.shop);
        for (var error : Arrays.asList(AreaTool.putBack(r.core, r.shop, t.stored, guest), AreaMover.place(r.core, r.shop, t.stored, guest, t.origin.above(3))))
            h.assertTrue(AppliedWorkshops.message("not_yours").equals(error) && r.shop.machines.contains(t.stored), "He has got all of it out: " + error);
        t.leaves(r.shop, () -> AreaTool.putBack(r.core, r.shop, t.stored, r.owner));
        h.assertTrue(r.level.getBlockEntity(t.origin.east()) instanceof TileEntityEnrichmentChamber tile && tile.getSecurity().getMode() == SecurityMode.PRIVATE, "It is not as it was");
    }

    private static void check(AssetTests.Rig r, TileEntityEnrichmentChamber tile, UUID owner) {
        r.h.assertTrue(tile != null && owner.equals(tile.getOwnerUUID()), "Mek machine or owner lost");
        r.h.assertTrue(tile.getDirection() == Direction.WEST
                && tile.getConfig().getConfig(TransmissionType.ITEM).getDataType(RelativeSide.FRONT) == DataType.OUTPUT,
                "Mek direction or item side reset");
        r.h.assertTrue(tile.getComponent().getUpgrades(Upgrade.SPEED) == 3
                && tile.getComponent().getUpgrades(Upgrade.ENERGY) == 2, "Mek upgrades changed");
        r.h.assertTrue(tile.getEnergyContainers(null).getFirst().getEnergy() == 1234, "Mek stored energy changed");
        r.h.assertTrue(tile.getInventorySlots(null).stream().anyMatch(slot -> slot instanceof InputInventorySlot
                && slot.getStack().is(Items.IRON_ORE) && slot.getStack().getCount() == 5), "Mek input changed");
    }
}
