package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEParts;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;

/** A core with its own powered ME network and one workshop nobody put a provider into. */
final class AutoRig {
    final AssetTests.Rig r;
    final GameTestHelper h;
    final Workshop w;
    final DriveBlockEntity drive;

    AutoRig(GameTestHelper h, ItemStack... cells) {
        this.h = h;
        r = new AssetTests.Rig(h);
        w = r.shop;
        var pos = r.core.getBlockPos().east();
        r.level.setBlockAndUpdate(pos.south(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.level.setBlockAndUpdate(pos, AEBlocks.DRIVE.block().defaultBlockState());
        drive = (DriveBlockEntity) r.level.getBlockEntity(pos);
        for (int i = 0; i < cells.length; i++) drive.getInternalInventory().setItemDirect(i, cells[i]);
    }

    static Block block(String id) { return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow(); }
    static Item item(String id) { return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow(); }

    MEStorage me() { return r.core.network().grid().getStorageService().getInventory(); }
    long count(AEKey key) { return me().getAvailableStacks().get(key); }
    void stock(AEKey key, long amount) {
        h.assertTrue(me().insert(key, amount, Actionable.MODULATE, r.core.network().source()) == amount, "Could not stock " + key);
    }
    /** As much as the cells have room for. */
    long fill(AEKey key) { return me().insert(key, Integer.MAX_VALUE, Actionable.MODULATE, r.core.network().source()); }
    long take(AEKey key, long amount) { return me().extract(key, amount, Actionable.MODULATE, r.core.network().source()); }

    /** Keeps up to amount of it in every machine, 0 for as much as fits. */
    void feed(int slot, int face, AEKey key, long amount) {
        w.bus = AEParts.EXPORT_BUS.stack();
        var rule = w.supplies.get(slot);
        rule.key = key;
        rule.face = face;
        rule.amount = amount;
        w.reconsider();
        r.core.changed();
    }

    void limit(int slot, AEKey key, long amount) {
        w.limits.get(slot).key = key;
        w.limits.get(slot).amount = amount;
        r.core.changed();
    }

    void online() { online(AEItemKey.of(Items.WHEAT)); }

    /** The network is up and has room for this. The workshop itself may still be empty. */
    void online(AEKey key) {
        var grid = r.core.network().grid();
        h.assertTrue(grid != null && drive.getMainNode().isActive() && drive.getMainNode().getGrid() == grid, "Waiting for the ME network");
        h.assertTrue(me().insert(key, 1, Actionable.SIMULATE, r.core.network().source()) == 1, "Waiting for a cell for " + key);
    }

    Machine upload(String id, Consumer<BlockEntity> prepare) { return upload(w, id, prepare); }

    Machine upload(Workshop w, String id, Consumer<BlockEntity> prepare) {
        var block = block(id);
        r.level.setBlockAndUpdate(r.top, block.defaultBlockState());
        var tile = r.level.getBlockEntity(r.top);
        tile.applyComponentsFromItemStack(new ItemStack(block));
        prepare.accept(tile);
        r.ok(MachineMover.upload(r.core, w, r.owner));
        return w.machines.getLast();
    }

    BlockEntity tile(int machine) { return r.storage.getBlockEntity(w.machines.get(machine).main()); }

    void withdraw() { withdraw(w); }

    void withdraw(Workshop w) {
        r.ok(MachineMover.withdraw(r.core, w, w.machines.getLast(), r.owner));
        r.level.removeBlock(r.top, false);
    }

    /** What a server knows of the room after a restart. */
    void restart() {
        var lookup = r.level.registryAccess();
        var then = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag(), lookup), lookup).byId(r.room.id);
        r.room.workshops.clear();
        r.room.workshops.addAll(then.workshops);
        r.core.changed();
    }

    /** As much FE as the core takes. */
    void power() {
        r.level.getCapability(Capabilities.EnergyStorage.BLOCK, r.core.getBlockPos(), Direction.DOWN).receiveEnergy(100_000, false);
    }

    /** An empty box of ground in the rooms, loaded and ticking. Moving installations there is not under test here. */
    BlockPos ground(Vec3i size) {
        // Test worlds are kept, so somewhere else every time. Always across a chunk border on both axes.
        var random = r.level.random;
        var corner = new BlockPos(-64 * random.nextInt(1000, 200_000) - 1, 64, -64 * random.nextInt(1000, 200_000) - 1);
        for (var chunk : new Machine(UUID.randomUUID(), corner, Direction.NORTH, ItemStack.EMPTY, area(size, BlockPos.ZERO)).chunks()) {
            r.storage.getChunk(chunk.x, chunk.z);
            MachineSites.ticket(r.storage, r.room, chunk, true);
            Tidy.afterwards(() -> MachineSites.ticket(r.storage, r.room, chunk, false));
        }
        return corner;
    }

    void put(BlockPos corner, int x, int y, int z, BlockState state) { r.storage.setBlockAndUpdate(corner.offset(x, y, z), state); }

    /** Registers what stands on the ground as one installation of this workshop, ports included. */
    Machine install(BlockPos corner, Vec3i size, BlockPos main) {
        var icon = new ItemStack(r.storage.getBlockState(corner.offset(main)).getBlock());
        var set = new Machine(UUID.randomUUID(), corner, Direction.NORTH, icon, area(size, main));
        h.assertTrue(MachinePorts.install(r.storage, corner, r.core, w, set), "Could not put ports around the installation");
        w.machines.add(set);
        r.core.dirty();
        return set;
    }

    private Area area(Vec3i size, BlockPos main) { return new Area(size, 1, GlobalPos.of(r.level.dimension(), r.top), main); }
}
