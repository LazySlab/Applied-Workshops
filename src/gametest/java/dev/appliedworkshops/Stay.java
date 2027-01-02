package dev.appliedworkshops;
import appeng.core.definitions.AEItems;
import java.util.Arrays;
import java.util.HashSet;
import java.util.function.Supplier;
import mekanism.common.content.network.transmitter.BoxedPressurizedTube;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import org.jetbrains.annotations.Nullable;

/** One set and the core it goes through. */
final class Stay extends RealSite {
    final AssetTests.Rig r;
    @Nullable Machine stored;

    Stay(GameTestHelper h, Vec3i size) { this(new AssetTests.Rig(h), h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), size); }
    Stay(AssetTests.Rig r, ServerLevel home, BlockPos origin, Vec3i size) {
        super(r.h, home, origin, size, r.owner);
        this.r = r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
    }

    /** What is in a tank and in the seven pipes in front of it, which only find each other again some ticks after a move. */
    long water() {
        long inside = cap(ForgeCapabilities.FLUID_HANDLER, 7, 0, 0, Direction.UP).getFluidInTank(0).getAmount();
        var seen = new HashSet<>();
        for (int x = 0; x < 7; x++) {
            var pipe = (MechanicalPipe) ((TileEntityTransmitter) level().getBlockEntity(at(x, 0, 0))).getTransmitter();
            var network = pipe.getTransmitterNetwork();
            if (network == null) inside += pipe.getShare().getAmount();
            else if (seen.add(network)) inside += network.fluidTank.getFluidAmount();
        }
        return inside;
    }
    long gas() {
        long inside = cap(mekanism.common.capabilities.Capabilities.GAS_HANDLER, 7, 1, 0, Direction.UP).getChemicalInTank(0).getAmount();
        var seen = new HashSet<>();
        for (int x = 0; x < 7; x++) {
            var tube = (BoxedPressurizedTube) ((TileEntityTransmitter) level().getBlockEntity(at(x, 1, 0))).getTransmitter();
            var network = tube.getTransmitterNetwork();
            if (network == null) inside += tube.getShare().isEmpty() ? 0 : tube.getShare().getChemicalStack().getAmount();
            else if (seen.add(network)) inside += network.getGasTank().getStored();
        }
        return inside;
    }

    @Override ServerLevel level() { return stored == null ? home : rooms; }
    @Override BlockPos corner() { return stored == null ? origin : stored.pos; }
    Selection selection() { return selection(size); }
    Selection selection(Vec3i size) {
        return new Selection(home.dimension(), BoundingBox.fromCorners(
                origin, origin.offset(size).offset(-1, -1, -1)), origin.offset(size.getX() / 2, 0, 0));
    }

    /** Stands on its own: whatever needs support gets it from inside. */
    void cottage() {
        set(0, 0, 0, Blocks.BARREL.defaultBlockState());
        set(1, 0, 0, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) home.getBlockEntity(at(1, 0, 0))).setItem(3, new ItemStack(Items.DIAMOND, 5));
        set(2, 0, 0, Blocks.FURNACE.defaultBlockState());
        ((FurnaceBlockEntity) home.getBlockEntity(at(2, 0, 0))).setItem(0, new ItemStack(Items.RAW_IRON, 64));
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        home.setBlock(at(1, 0, 1), bed, 18);
        home.setBlock(at(2, 0, 1), bed.setValue(BlockStateProperties.BED_PART, BedPart.HEAD), 18);
        set(0, 0, 1, STONE);
        set(0, 0, 2, Blocks.WALL_TORCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();
        home.setBlock(at(0, 1, 1), door, 18);
        home.setBlock(at(0, 2, 1), door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 18);
    }

    Block block(Blueprint set, BlockPos at) { return set.states[at.getX() + size.getX() * (at.getY() + size.getY() * at.getZ())].getBlock(); }

    void goesIn(int bays) { goesIn(bays, selection()); }
    void goesIn(int bays, Selection marked) {
        var set = Blueprint.capture(home, origin, size);
        r.ok(AreaMover.store(r.core, r.shop, marked, r.owner));
        stored = r.shop.machines.get(r.shop.machines.size() - 1);
        h.assertTrue(r.room.used() == bays && r.shop.machines.size() == 1 && stored.area.home().equals(GlobalPos.of(home.dimension(), origin))
                && stored.main().equals(marked.main().subtract(origin).offset(stored.pos)) && !stored.icon.isEmpty(), "Wrong entry: " + stored.area + ", bays " + r.room.used());
        gone(home, origin);
        same(set, Blueprint.capture(rooms, stored.pos, size), "Stored");
        dry(home, origin);
        dry(rooms, stored.pos);
        h.assertTrue(stored.chunks().size() <= 4 && stored.chunks().stream().allMatch(this::ticking), "Its chunks do not run: " + stored.chunks());
        var ground = new ChunkPos(stored.pos);
        h.assertTrue(ground.x < -8 && ground.z < -8 && ground.x % 8 == -2 && ground.z % 8 == -2, "Not on a plot of its own: " + ground);
    }

    private boolean ticking(ChunkPos chunk) {
        var forced = rooms.getDataStorage().get(ForcedChunksSavedData::load, "chunks");
        return forced != null && forced.getEntityForcedChunks().getTickingChunks().values().stream().anyMatch(chunks -> chunks.contains(chunk.toLong()));
    }

    void comesBack() { comesBack(() -> AreaMover.putBack(r.core, r.shop, stored, r.owner)); }
    void comesBack(Supplier<Component> way) {
        var set = Blueprint.capture(rooms, stored.pos, size);
        r.ok(way.get());
        same(set, Blueprint.capture(home, origin, size), "Back home");
        dry(home, origin);
        left();
    }

    /** Nothing may remind of it inside: no block, no port, no bay, no chunk that keeps running, and the ground is free again. */
    void left() {
        for (BlockPos pos : BlockPos.betweenClosed(stored.pos.offset(-1, -1, -1), stored.pos.offset(size))) {
            h.assertTrue(rooms.isEmptyBlock(pos), "Left behind: " + rooms.getBlockState(pos));
        }
        h.assertTrue(r.room.used() == 0 && r.shop.machines.isEmpty(), "Still takes a bay");
        h.assertTrue(stored.chunks().stream().noneMatch(this::ticking), "Its chunks still run");
        var plots = rooms.getDataStorage().get(tag -> (SavedData) null, "appliedworkshops_sites")
                .save(new CompoundTag()).getLongArray("EmptyPlots");
        h.assertTrue(Arrays.stream(plots).anyMatch(plot -> plot == ChunkPos.asLong(stored.pos)), "Its ground is lost");
        dry(rooms, stored.pos);
        stored = null;
    }

    void expect(String why, @Nullable Component error) {
        String key = error == null ? null : ((TranslatableContents) error.getContents()).getKey().replace("message.appliedworkshops.", "");
        h.assertTrue(why.equals(key), "Wanted " + why + ", got " + error);
    }

    /** A refusal has to leave both ends as they were. */
    void refused(String why, Supplier<Component> move) {
        var set = Blueprint.capture(level(), corner(), size);
        int used = r.room.used(), ports = ports();
        expect(why, move.get());
        same(set, Blueprint.capture(level(), corner(), size), "After " + why);
        h.assertTrue(r.room.used() == used && ports() == ports, "Changed something: " + why);
        if (stored != null) h.assertTrue(stored.chunks().stream().allMatch(this::ticking), "Its chunks stopped after " + why);
    }

    private int ports() {
        if (stored == null) return 0;
        return (int) BlockPos.betweenClosedStream(stored.box().inflatedBy(1)).filter(pos -> rooms.getBlockEntity(pos) instanceof MachinePorts.Port).count();
    }
}
