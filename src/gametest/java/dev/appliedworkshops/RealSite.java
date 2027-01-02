package dev.appliedworkshops;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import mekanism.api.Action;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.api.math.FloatingLong;
import mekanism.common.content.sps.SPSMultiblockData;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import mekanism.common.tile.multiblock.TileEntitySPSCasing;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import org.jetbrains.annotations.Nullable;

/** A box with real machines in it, built the way a player would, and wherever a test has taken it by now. */
abstract class RealSite {
    static final BlockState AIR = Blocks.AIR.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState();
    static final Vec3i HIVE = new Vec3i(2, 3, 2), BEDS = new Vec3i(3, 3, 1), CRUSHER = new Vec3i(5, 3, 4),
            SPS = new Vec3i(7, 7, 7), FURNACE = new Vec3i(3, 4, 4), LINE = new Vec3i(8, 3, 3), ORB = new Vec3i(5, 1, 2);
    final GameTestHelper h;
    final ServerLevel home, rooms;
    final BlockPos origin;
    final Vec3i size;
    final ServerPlayer player;

    /** What to do every tick to keep a set going, how much it has made so far, and a cell of the bottom layer that is free. */
    record Work(Runnable feed, IntSupplier made, int freeX, int freeZ) {}

    RealSite(GameTestHelper h, ServerLevel home, BlockPos origin, Vec3i size, ServerPlayer player) {
        this.h = h;
        this.home = home;
        this.origin = origin;
        this.size = size;
        this.player = player;
        rooms = Machine.level(home);
    }

    abstract ServerLevel level();
    /** Lowest corner, where the set is now. */
    abstract BlockPos corner();

    void floor() {
        for (BlockPos floor : BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(size.getX() + 1, -1, size.getZ()))) home.setBlockAndUpdate(floor, STONE);
    }

    BoundingBox box() { return BoundingBox.fromCorners(corner(), corner().offset(size).offset(-1, -1, -1)); }
    BlockPos at(int x, int y, int z) { return corner().offset(x, y, z); }
    void set(int x, int y, int z, BlockState state) { level().setBlockAndUpdate(at(x, y, z), state); }

    /** The way a player would: from the item, looking south. */
    void put(int x, int y, int z, String id) {
        var stack = item(id);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atCenterOf(at(x, y, z)), Direction.UP, at(x, y, z), false);
        var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit);
        h.assertTrue(((BlockItem) stack.getItem()).place(context).consumesAction(), "Cannot place " + id);
    }

    /** With all that comes with the item, but by nobody: Mekanism would look up the player's name, and a test server knows none. */
    void install(int x, int y, int z, String id) {
        var stack = item(id);
        var block = ((BlockItem) stack.getItem()).getBlock();
        set(x, y, z, block.defaultBlockState());
        var tile = level().getBlockEntity(at(x, y, z));
        if (tile != null) BlockItem.updateCustomBlockEntityTag(level(), null, at(x, y, z), stack);
        block.setPlacedBy(level(), at(x, y, z), level().getBlockState(at(x, y, z)), null, stack);
    }

    void use(int x, int y, int z, String id) {
        var stack = item(id);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atCenterOf(at(x, y, z)), Direction.NORTH, at(x, y, z), false);
        h.assertTrue(stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction(), "Cannot use " + id);
    }

    <T> T cap(Capability<T> kind, int x, int y, int z, @Nullable Direction side) {
        T port = Caps.at(level(), kind, at(x, y, z), side);
        h.assertTrue(port != null, level().getBlockState(at(x, y, z)) + " offers no " + kind.getName());
        return port;
    }

    int count(int x, int y, int z, Item item) { return count(x, y, z, stack -> stack.is(item)); }
    int count(int x, int y, int z, Predicate<ItemStack> wanted) {
        var items = cap(ForgeCapabilities.ITEM_HANDLER, x, y, z, Direction.NORTH);
        int count = 0;
        for (int slot = 0; slot < items.getSlots(); slot++) {
            if (wanted.test(items.getStackInSlot(slot))) count += items.getStackInSlot(slot).getCount();
        }
        return count;
    }

    static ItemStack item(String id) {
        var item = BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id));
        return new ItemStack(item.orElseThrow(() -> new IllegalStateException("No such item: " + id)));
    }

    /** Hive, expansion box and feeder with the simulation upgrade: combs come out of the block itself. One bee for each of four stops. */
    Work hive() {
        put(0, 0, 1, "minecraft:oak_planks");
        put(0, 1, 1, "productivebees:advanced_oak_beehive");
        put(0, 2, 1, "productivebees:expansion_box_oak");
        put(0, 0, 0, "productivebees:feeder");
        var poppy = new ItemStack(Items.POPPY);
        h.assertTrue(cap(ForgeCapabilities.ITEM_HANDLER, 0, 0, 0, null).insertItem(0, poppy, false).isEmpty(), "Feeder refused a poppy");
        player.setShiftKeyDown(true);
        use(0, 1, 1, "productivebees:upgrade_simulator");
        int[] clock = {0};
        return new Work(() -> {
            // They need about a thousand ticks for the first comb.
            if (clock[0] >= 1600 || clock[0]++ % 400 != 0) return;
            var cage = item("productivebees:bee_cage");
            player.setItemInHand(InteractionHand.MAIN_HAND, cage);
            cage.interactLivingEntity(player, EntityType.BEE.create(home), InteractionHand.MAIN_HAND);
            h.assertTrue(cap(ForgeCapabilities.ITEM_HANDLER, 0, 1, 1, null).insertItem(11, cage, false).isEmpty(), "Hive refused a bee");
        }, () -> count(0, 1, 1, Items.HONEYCOMB), 1, 0);
    }

    /**
     * An energizing orb between two rods. Those only hold on to something that gives them power: here a battery and a cable, and a thousand FE through
     * the cable are half of what one raw uraninite takes. What is done is taken out at once, or the orb would not take anything more.
     */
    Work orb() {
        set(0, 0, 0, AutoRig.block("powah:energy_cell_starter").defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, false)); // By itself it is full of water.
        set(2, 0, 0, AutoRig.block("powah:energizing_orb").defaultBlockState());
        set(4, 0, 0, AutoRig.block("powah:energy_cable_starter").defaultBlockState());
        for (int x = 1; x < 4; x += 2) set(x, 0, 0, AutoRig.block("powah:energizing_rod_starter").defaultBlockState().setValue(BlockStateProperties.FACING, x == 1 ? Direction.WEST : Direction.EAST));
        int[] done = {0, 0};
        return new Work(() -> {
            cap(ForgeCapabilities.ENERGY, 0, 0, 0, Direction.UP).receiveEnergy(100, false);
            done[1] += cap(ForgeCapabilities.ENERGY, 4, 0, 0, Direction.UP).receiveEnergy(100, false);
            var orb = cap(ForgeCapabilities.ITEM_HANDLER, 2, 0, 0, Direction.UP);
            done[0] += orb.extractItem(0, 64, false).getCount();
            orb.insertItem(1, item("powah:uraninite_raw"), false);
        }, () -> Math.min(done[0] / 2, done[1] / 1000), 1, 1);
    }

    /** Two hydroponic beds, of which only one gets water and power, with crops that need no ether. */
    Work beds() {
        put(0, 0, 0, "industrialforegoing:hydroponic_bed");
        put(1, 0, 0, "industrialforegoing:hydroponic_bed");
        put(0, 1, 0, "minecraft:sugar_cane");
        put(1, 1, 0, "minecraft:cactus"); // Nether wart would want lava.
        return new Work(() -> {
            cap(ForgeCapabilities.ENERGY, 0, 0, 0, Direction.NORTH).receiveEnergy(1000, false);
            cap(ForgeCapabilities.FLUID_HANDLER, 0, 0, 0, Direction.NORTH).fill(new FluidStack(Fluids.WATER, 100), FluidAction.EXECUTE);
        }, () -> count(0, 0, 0, Items.SUGAR_CANE), 2, 0);
    }

    /**
     * Six chambers that push their dust into transporters and on to a chest, powered through cables, with a pipe drawing
     * water from a tank and a tube drawing hydrogen passing by.
     */
    Work line() {
        for (int x = 0; x < 6; x++) {
            install(x, 1, 1, "mekanism:enrichment_chamber");
            var chamber = chamber(x);
            chamber.getComponent().addUpgrades(Upgrade.SPEED, x);
            var items = chamber.getConfig().getConfig(TransmissionType.ITEM);
            items.setDataType(DataType.OUTPUT, RelativeSide.BOTTOM);
            items.setEjecting(true);
            chamber.getInventorySlots(null).stream().filter(InputInventorySlot.class::isInstance).findFirst().orElseThrow()
                    .setStack(new ItemStack(Items.IRON_ORE, 4));
            install(x, 2, 1, "mekanism:basic_universal_cable");
        }
        for (int x = 0; x < 7; x++) {
            install(x, 0, 1, "mekanism:basic_logistical_transporter");
            install(x, 0, 0, "mekanism:basic_mechanical_pipe");
            install(x, 1, 0, "mekanism:basic_pressurized_tube");
        }
        install(7, 0, 0, "mekanism:basic_fluid_tank");
        install(7, 1, 0, "mekanism:basic_chemical_tank");
        for (int y = 0; y < 2; y++) ((TileEntityTransmitter) level().getBlockEntity(at(6, y, 0))).getTransmitter().setConnectionTypeRaw(Direction.EAST, ConnectionType.PULL);
        install(6, 2, 1, "mekanism:creative_energy_cube");
        var cube = (TileEntityEnergyCube) level().getBlockEntity(at(6, 2, 1));
        cube.setFacing(Direction.WEST);
        cube.getEnergyContainers(null).get(0).setEnergy(FloatingLong.MAX_VALUE);
        set(7, 0, 1, Blocks.CHEST.defaultBlockState());
        return new Work(() -> {}, () -> count(7, 0, 1, stack -> stack.is(IRON_DUST)), 7, 2);
    }

    TileEntityEnrichmentChamber chamber(int x) { return (TileEntityEnrichmentChamber) level().getBlockEntity(at(x, 1, 1)); }

    /** A crusher formed with the hammer and filled with iron. It drops its dust into the barrel in front, if there is one. */
    Work crusher(int ingots, boolean barrel) {
        var crusher = MultiblockHandler.getByUniqueName(new ResourceLocation("immersiveengineering:multiblocks/crusher"));
        for (var part : crusher.getStructure(home)) home.setBlockAndUpdate(origin.offset(part.pos()), part.state());
        if (barrel) put(2, 0, 3, "minecraft:barrel");
        var hammer = item("immersiveengineering:hammer");
        BlockPos trigger = crusher.getTriggerOffset();
        player.setItemInHand(InteractionHand.MAIN_HAND, hammer);
        hammer.onItemUseFirst(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(
                Vec3.atCenterOf(origin.offset(trigger)), Direction.SOUTH, origin.offset(trigger), false)));
        var iron = new ItemStack(Items.IRON_INGOT, ingots);
        for (int i = 0; i < ingots; i++) iron = cap(ForgeCapabilities.ITEM_HANDLER, 2, 2, 1, Direction.UP).insertItem(0, iron, false); // One each time.
        h.assertTrue(iron.isEmpty(), "Crusher did not form or refused iron");
        return new Work(() -> cap(ForgeCapabilities.ENERGY, 4, 1, 1, Direction.UP).receiveEnergy(4000, false),
                () -> count(2, 0, 3, stack -> stack.is(IRON_DUST)), 0, 3);
    }
    static final TagKey<Item> IRON_DUST = TagKey.create(Registries.ITEM, new ResourceLocation("forge:dusts/iron"));

    /** A structure of Immersive Engineering, the way the hammer makes it. */
    void form(String name, int x, int y, int z) {
        var plan = MultiblockHandler.getByUniqueName(new ResourceLocation("immersiveengineering:multiblocks/" + name));
        for (var part : plan.getStructure(home)) home.setBlockAndUpdate(at(x, y, z).offset(part.pos()), part.state());
        h.assertTrue(plan.createStructure(home, at(x, y, z).offset(plan.getTriggerOffset()), Direction.SOUTH, player), name + " did not form");
    }

    /** An improved blast furnace with iron and coke for four ingots, each of which takes a minute. It puts them into the barrel in front. */
    Work blastFurnace() {
        form("improved_blast_furnace", 0, 0, 1);
        put(1, 0, 0, "minecraft:barrel");
        for (String id : List.of("minecraft:iron_ingot", "immersiveengineering:coal_coke")) {
            var four = item(id).copyWithCount(4);
            for (int slot = 0; slot < 2; slot++) four = cap(ForgeCapabilities.ITEM_HANDLER, 1, 3, 2, Direction.UP).insertItem(slot, four, false);
            h.assertTrue(four.isEmpty(), "Furnace refused " + id);
        }
        return new Work(() -> {}, () -> count(1, 0, 0, stack -> stack.is(STEEL)), 0, 0);
    }
    private static final TagKey<Item> STEEL = TagKey.create(Registries.ITEM, new ResourceLocation("forge:ingots/steel"));

    /** The full 7x7x7: casing everywhere it is allowed, a port with a coil behind it in front and a plain port in the back. */
    void sps() {
        String[] face = {"0011100", "0111110", "1111111", "1111111", "1111111", "0111110", "0011100"};
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 6, 6, 6)) {
            int x = at.getX(), y = at.getY(), z = at.getZ();
            boolean casing = x % 6 == 0 ? face[y].charAt(z) == '1' : y % 6 == 0 ? face[x].charAt(z) == '1' : z % 6 == 0 && face[x].charAt(y) == '1';
            if (casing) set(x, y, z, (x == 3 && y == 3 && z % 6 == 0 ? MekanismBlocks.SPS_PORT : MekanismBlocks.SPS_CASING).getBlock().defaultBlockState());
        }
        set(3, 3, 1, MekanismBlocks.SUPERCHARGED_COIL.getBlock().defaultBlockState());
    }

    SPSMultiblockData spsData() { return ((TileEntitySPSCasing) level().getBlockEntity(at(3, 3, 0))).getMultiblock(); }

    /** Its contents live in Mekanism's own world data, so they are counted every tick. Given is how much polonium went in. */
    Work feedSps(long[] given) {
        return new Work(() -> {
            var data = spsData();
            if (!data.isFormed()) return;
            long inside = data.inputTank.getStored() + data.inputProcessed + 1000 * data.outputTank.getStored();
            h.assertTrue(inside == given[0], "SPS holds " + inside + " instead of " + given[0]);
            // Right before a possible move in the same tick: what goes in now must not stay behind.
            var polonium = MekanismGases.POLONIUM.getStack(130);
            given[0] += 130 - cap(mekanism.common.capabilities.Capabilities.GAS_HANDLER, 3, 3, 6, Direction.SOUTH)
                    .insertChemical(polonium, Action.EXECUTE).getAmount();
            cap(ForgeCapabilities.ENERGY, 3, 3, 0, Direction.NORTH).receiveEnergy(40_000_000, false); // 100 mB worth.
        }, () -> (int) spsData().outputTank.getStored(), 0, 0);
    }

    void dry(ServerLevel level, BlockPos min) {
        var drops = lying(level, min, size);
        h.assertTrue(drops.isEmpty(), "Dropped on the way: " + drops);
    }

    static List<ItemEntity> drops(ServerLevel level, BlockPos min, Vec3i size) {
        // Nothing in here can drop a core. One that lies about has rolled over from the test next door.
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(min, min.offset(size).offset(1, 1, 1)).inflate(3), drop -> !drop.getItem().is(AppliedWorkshops.CORE.get().asItem()));
    }
    /** How much of what. */
    static Map<Item, Integer> lying(ServerLevel level, BlockPos min, Vec3i size) {
        var found = new HashMap<Item, Integer>();
        for (var drop : drops(level, min, size)) found.merge(drop.getItem().getItem(), drop.getItem().getCount(), Integer::sum);
        return found;
    }

    /** Where a set stood in the rooms, nothing is left at all, not even far above it. */
    static boolean cleared(ServerLevel rooms, BlockPos corner) {
        return MachineSites.ground(corner).allMatch(at -> Arrays.stream(rooms.getChunk(at.x, at.z).getSections()).allMatch(LevelChunkSection::hasOnlyAir));
    }

    void gone(ServerLevel level, BlockPos min) {
        var left = Blueprint.capture(level, min, size);
        for (BlockState state : left.states) h.assertTrue(state == AIR, "Left behind: " + state);
        h.assertTrue(left.tiles.isEmpty() && left.blockTicks.isEmpty() && left.fluidTicks.isEmpty(), "Left behind: " + left.tiles + left.blockTicks);
    }

    /** Down to the last tag. */
    void same(Blueprint want, Blueprint got, String when) {
        var diff = new ArrayList<String>();
        for (int i = 0; i < want.states.length; i++) {
            if (want.states[i] != got.states[i]) diff.add(i + ": " + want.states[i] + " became " + got.states[i]);
        }
        var cells = new HashSet<>(want.tiles.keySet());
        cells.addAll(got.tiles.keySet());
        for (BlockPos at : cells) diff(at.toShortString(), want.tiles.get(at), got.tiles.get(at), diff);
        if (!want.blockTicks.equals(got.blockTicks)) diff.add(want.blockTicks + " became " + got.blockTicks);
        if (!want.fluidTicks.equals(got.fluidTicks)) diff.add(want.fluidTicks + " became " + got.fluidTicks);
        h.assertTrue(diff.isEmpty(), when + ": " + diff.size() + " differences, " + diff.subList(0, Math.min(6, diff.size())));
    }

    private static void diff(String path, @Nullable Tag want, @Nullable Tag got, List<String> diff) {
        if (Objects.equals(want, got)) return;
        // Between waking up and its first tick, an ME node keeps its owner to itself.
        if (got == null && want instanceof CompoundTag node && node.getAllKeys().equals(Set.of("p"))) return;
        // The hatches that Masterful Machinery has lit, in no order.
        if (path.endsWith("/litPorts") && want instanceof LongArrayTag a && got instanceof LongArrayTag b && Arrays.equals(LongStream.of(a.getAsLongArray()).sorted().toArray(), LongStream.of(b.getAsLongArray()).sorted().toArray())) return;
        if (want instanceof CompoundTag a && got instanceof CompoundTag b) {
            if (a.getString("id").equals("minecraft:air") && b.getString("id").equals("minecraft:air")) return; // One or none of it is the same.
            var keys = new HashSet<>(a.getAllKeys());
            keys.addAll(b.getAllKeys());
            if (path.endsWith("/ConduitBundle")) keys.remove("Nodes"); // The same as in ConduitExtraData, but for the client and in any order.
            for (String key : keys) diff(path + "/" + key, a.get(key), b.get(key), diff);
        } else {
            diff.add(path + ": " + want + " became " + got);
        }
    }
}
