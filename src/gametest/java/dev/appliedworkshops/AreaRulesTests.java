package dev.appliedworkshops;
import com.mojang.authlib.GameProfile;
import dev.appliedworkshops.AreaRules.Verdict;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CompassItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** Which boxes may be stored in one piece, and what in them counts as a machine of its own. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class AreaRulesTests {
    private static final BlockState STONE = RealSite.STONE;

    @GameTest(template = "empty")
    public static void vanillaBlocks(GameTestHelper h) {
        var t = new Frame(h, h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)));
        t.set(0, 0, 0, STONE);
        t.set(2, 2, 2, Blocks.CHEST.defaultBlockState());
        t.expect(null, t.check(3, 3, 3));
        h.assertTrue(t.last.bays() == 1 && t.last.machines().isEmpty(), "27 cells take one bay, and a chest is no machine: " + t.last);
        t.set(0, 0, 0, STONE);
        t.check(4, 3, 3);
        h.assertTrue(t.last.bays() == 2, "36 cells take two bays: " + t.last);
        t.clear();

        // Two halves belong together. The door and the flower stand on something outside when the box starts above it.
        var door = Blocks.OAK_DOOR.defaultBlockState();
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var chest = Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var flower = Blocks.SUNFLOWER.defaultBlockState();
        Runnable doors = () -> {
            t.set(0, 0, 0, STONE);
            t.set(0, 1, 0, door);
            t.set(0, 2, 0, door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        }, flowers = () -> {
            t.set(0, 0, 0, Blocks.DIRT.defaultBlockState());
            t.set(0, 1, 0, flower);
            t.set(0, 2, 0, flower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        };
        for (Runnable build : List.of(doors, flowers)) {
            build.run();
            t.expect(null, t.check(1, 3, 1));
            build.run();
            t.expect("incomplete", t.check(1, 2, 1), t.at(0, 1, 0));
            build.run();
            t.expect("leans", t.check(0, 1, 0, 0, 2, 0), t.at(0, 1, 0));
        }
        for (var pair : List.of(List.of(bed, bed.setValue(BlockStateProperties.BED_PART, BedPart.HEAD)),
                List.of(chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT), chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.RIGHT)))) {
            for (int wide = 1; wide <= 2; wide++) {
                t.set(0, 0, 0, pair.get(0));
                t.set(1, 0, 0, pair.get(pair.size() - 1));
                if (wide == 2) t.expect(null, t.check(2, 1, 1));
                else t.expect("incomplete", t.check(1, 1, 1), t.at(0, 0, 0));
            }
        }

        // What hangs on something, and what would fall into the void.
        var torch = Blocks.WALL_TORCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        t.set(0, 0, 0, STONE);
        t.set(1, 0, 0, torch);
        t.expect(null, t.check(2, 1, 1));
        t.set(0, 0, 0, STONE);
        t.set(1, 0, 0, torch);
        t.expect("leans", t.check(1, 0, 0, 1, 0, 0), t.at(1, 0, 0));
        t.set(0, 0, 0, STONE);
        t.set(0, 1, 0, Blocks.SAND.defaultBlockState());
        t.set(1, 0, 0, Blocks.GRAVEL.defaultBlockState());
        t.expect("leans", t.check(2, 2, 1), t.at(1, 0, 0));
        Runnable rod = () -> { // Held by what gives it power, whatever that is.
            t.set(0, 0, 0, AutoRig.block("powah:energy_cell_starter").defaultBlockState());
            t.set(1, 0, 0, AutoRig.block("powah:energizing_rod_starter").defaultBlockState().setValue(BlockStateProperties.FACING, Direction.WEST));
            t.set(2, 0, 0, STONE);
            h.assertTrue(!h.getLevel().isEmptyBlock(t.at(1, 0, 0)), "It has already come off");
        };
        rod.run();
        t.expect(null, t.check(2, 1, 1));
        rod.run();
        t.expect("leans", t.check(1, 0, 0, 2, 0, 0), t.at(1, 0, 0));

        // Out in the open there is always a tuft of grass in some corner of the box, or snow on everything. A flower may be wanted.
        var tall = Blocks.TALL_GRASS.defaultBlockState();
        for (var weed : List.of(Blocks.GRASS.defaultBlockState(), Blocks.SNOW.defaultBlockState(), Blocks.DEAD_BUSH.defaultBlockState(), tall)) {
            t.set(0, 0, 0, Blocks.DIRT.defaultBlockState());
            t.set(0, 1, 0, weed);
            if (weed == tall) t.set(0, 2, 0, weed.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
            t.set(1, 1, 0, STONE);
            t.expect(null, t.check(0, 1, 0, 1, 1, 0));
        }
        t.set(0, 0, 0, Blocks.DIRT.defaultBlockState());
        t.set(0, 1, 0, Blocks.DANDELION.defaultBlockState());
        t.expect("leans", t.check(0, 1, 0, 1, 1, 0), t.at(0, 1, 0));
        t.set(0, 0, 0, Blocks.NETHERRACK.defaultBlockState()); // Some machines need the heat.
        t.set(0, 1, 0, Blocks.FIRE.defaultBlockState());
        t.expect("leans", t.check(0, 1, 0, 1, 1, 0), t.at(0, 1, 0));

        // What is held by the box can come, and what is held by something outside would run off. Through a full side nothing runs.
        for (var liquid : List.of(Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState(),
                Blocks.OAK_FENCE.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true))) {
            Runnable basin = () -> {
                for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 2, 1, 2)) t.set(pos.getX(), pos.getY(), pos.getZ(), STONE);
                t.set(1, 1, 1, liquid);
            };
            basin.run();
            t.expect(null, t.check(3, 2, 3));
            for (int[] cut : new int[][] {{1, 0, 0, 2, 1, 2}, {0, 1, 0, 2, 1, 2}, {0, 0, 1, 2, 1, 2}, {0, 0, 0, 1, 1, 2}, {0, 0, 0, 2, 1, 1}}) {
                basin.run();
                t.expect("area_fluid", t.check(cut[0], cut[1], cut[2], cut[3], cut[4], cut[5]), t.at(1, 1, 1));
            }
        }
        t.set(0, 0, 0, Blocks.MANGROVE_ROOTS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
        t.expect(null, t.check(1, 1, 1));
        for (var fixed : List.of(Blocks.BEDROCK, Blocks.BUDDING_AMETHYST, Blocks.SPAWNER,
                Blocks.REINFORCED_DEEPSLATE, Blocks.MOVING_PISTON, AppliedWorkshops.CORE.get())) {
            t.set(1, 0, 1, fixed.defaultBlockState());
            t.expect(fixed.defaultDestroyTime() < 0 ? "unbreakable" : "stays_outside", t.check(2, 1, 2), t.at(1, 0, 1));
        }
        for (var hive : List.of(Blocks.BEEHIVE, Blocks.BEE_NEST)) {
            t.set(0, 0, 0, hive.defaultBlockState());
            t.expect("bees_lost", t.check(1, 1, 1), t.at(0, 0, 0));
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whatIsInside(GameTestHelper h) {
        var t = new Frame(h, h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)));
        var locked = new CompoundTag();
        locked.putString("Lock", "Key");
        t.set(0, 0, 0, Blocks.CHEST.defaultBlockState());
        t.tile(0, 0, 0).load(locked);
        t.expect("locked", t.check(1, 1, 1), t.at(0, 0, 0));

        // A compass that shows the way to a block that moves along, or to one that does not.
        for (boolean inside : new boolean[] {true, false}) {
            t.set(0, 0, 0, Blocks.LODESTONE.defaultBlockState());
            t.set(0, 1, 0, Blocks.CHEST.defaultBlockState());
            var compass = new ItemStack(Items.COMPASS);
            compass.getOrCreateTag().put(CompassItem.TAG_LODESTONE_POS, NbtUtils.writeBlockPos(t.at(0, inside ? 0 : 5, 0)));
            compass.getTag().putString(CompassItem.TAG_LODESTONE_DIMENSION, h.getLevel().dimension().location().toString());
            compass.getTag().putBoolean(CompassItem.TAG_LODESTONE_TRACKED, true);
            ((ChestBlockEntity) t.tile(0, 1, 0)).setItem(4, compass);
            if (inside) t.expect("remembers", t.check(1, 2, 1), t.at(0, 1, 0));
            else t.expect(null, t.check(1, 2, 1));
        }

        t.set(0, 0, 0, STONE);
        t.spawn(EntityType.PIG.create(h.getLevel()));
        t.expect("occupied", t.check(2, 2, 2));
        t.set(0, 0, 0, STONE);
        h.getLevel().addFreshEntity(new ItemFrame(h.getLevel(), t.at(1, 0, 0), Direction.EAST));
        t.expect("occupied", t.check(2, 1, 1));
        t.set(0, 0, 0, STONE);
        t.spawn(new ItemEntity(h.getLevel(), 0, 0, 0, new ItemStack(Items.APPLE)));
        t.player.setPos(Vec3.atBottomCenterOf(t.at(1, 0, 1)));
        t.expect(null, t.check(2, 2, 2));

        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.player.setGameMode(GameType.ADVENTURE);
        t.expect("area_protected", t.check(1, 1, 1));
        h.assertTrue(t.last.machines().isEmpty(), "Offers a machine to someone who may not build");
        t.player.setGameMode(GameType.SURVIVAL);
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.expect(null, t.check(1, 1, 1));
        h.assertTrue(t.last.machines().equals(List.of(t.at(0, 0, 0))), "A furnace is a machine: " + t.last);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whereItIs(GameTestHelper h) {
        var t = new Frame(h, h.getLevel(), h.absolutePos(new BlockPos(1, 60, 1)));
        t.expect("area_large", t.check(19, 1, 1));
        t.expect(null, t.check(18, 18, 18));
        h.assertTrue(t.last.bays() == 216, "18x18x18 takes " + t.last.bays());
        var far = new BoundingBox(new BlockPos(29_999_990, 80, 0));
        t.expect("outside_world", AreaRules.check(t.home, new Selection(t.home.dimension(), far, BlockPos.ZERO), t.player));
        var rooms = new Selection(Machine.ROOMS, t.box(), t.origin);
        t.expect("in_rooms", AreaRules.check(t.home, rooms, t.player));
        var gone = ResourceKey.create(Registries.DIMENSION, AppliedWorkshops.id("removed"));
        t.expect("no_level", AreaRules.check(t.home, new Selection(gone, t.box(), t.origin), t.player));
        h.succeed();
    }

    /** Structures of other mods, whole and one layer short. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void structures(GameTestHelper h) {
        record Case(Frame at, int bays, int machines) {}
        var level = h.getLevel();
        BlockPos sky = h.absolutePos(new BlockPos(2, 20, 2));
        var sps = new Frame(h, level, sky, RealSite.SPS);
        sps.sps();
        var furnace = new Frame(h, level, sky.above(10), RealSite.FURNACE);
        furnace.blastFurnace();
        var crusher = new Frame(h, level, sky.above(20), RealSite.CRUSHER);
        crusher.crusher(1, true);
        var hive = new Frame(h, level, sky.above(30), RealSite.HIVE);
        hive.hive();
        var beds = new Frame(h, level, sky.above(40), RealSite.BEDS);
        beds.beds();
        var centrifuge = new Frame(h, level, sky.above(50), new Vec3i(1, 2, 1));
        centrifuge.install(0, 0, 0, "mekanism:isotopic_centrifuge");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(sps.spsData().isFormed() && Structures.at(level, furnace.at(1, 1, 1)).box().getYSpan() == 4,
                "Structures not formed")).thenExecute(() -> {
            for (var c : List.of(new Case(sps, 13, 0), new Case(furnace, 2, 0), new Case(crusher, 3, 0), new Case(hive, 1, 0),
                    new Case(beds, 2, 0), new Case(centrifuge, 1, 0))) {
                Vec3i size = c.at.size;
                var whole = c.at.check(size.getX(), size.getY(), size.getZ());
                c.at.expected(null, whole);
                h.assertTrue(whole.bays() == c.bays && whole.machines().size() == c.machines, "Counted wrong: " + whole);
                if (c.at == beds) continue;
                var cut = c.at.check(size.getX(), size.getY() - (c.at == hive ? 1 : c.at == centrifuge ? 1 : 2), size.getZ());
                c.at.expected("incomplete", cut);
                h.assertTrue(!cut.bad().isEmpty(), "Nothing marked");
            }
            // A click on a hive is a click on one block: the box on top and the feeder are the player's to add. Only the box has to be.
            BlockPos inside = hive.at(0, 1, 1);
            h.assertTrue(Structures.at(level, inside).equals(new Selection(level.dimension(), new BoundingBox(inside), inside)),
                    "Took more than the hive: " + Structures.at(level, inside).box());
            hive.expected("incomplete", hive.check(0, 1, 1, 0, 1, 1), inside);
            h.assertTrue(hive.check(0, 1, 1, 0, 1, 1).reason().equals(AppliedWorkshops.message("incomplete", level.getBlockState(inside).getBlock().getName(),
                    level.getBlockState(inside.above()).getBlock().getName())), "Does not say what is missing: " + hive.check(0, 1, 1, 0, 1, 1).reason());
            hive.expected(null, hive.check(0, 1, 1, 0, 2, 1));
            // Without the upgrade its bees fly about.
            hive.install(1, 0, 0, "productivebees:advanced_oak_beehive");
            hive.expected("bees_lost", hive.check(1, 0, 0, 1, 0, 0), hive.at(1, 0, 0));
            for (var frame : List.of(sps, furnace, crusher, hive, beds, centrifuge)) frame.clear();
        }).thenSucceed();
    }

    /** The one thing to count right: a player frames his whole old line and gets six machines, not the plumbing. */
    @GameTest(template = "empty")
    public static void whatCountsAsMachine(GameTestHelper h) {
        var t = new Frame(h, h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)));
        String[] machines = {"mekanism:enrichment_chamber", "mekanism:basic_smelting_factory", "minecraft:furnace", "minecraft:brewing_stand",
                "ae2:inscriber", "ae2:charger", "expatternprovider:ex_inscriber", "enderio:sag_mill",
                "industrialforegoing:dissolution_chamber", "industrialforegoing:hydroponic_bed", "ironfurnaces:iron_furnace"};
        String[] others = {"minecraft:chest", "minecraft:barrel", "minecraft:hopper", "minecraft:dispenser",
                "mekanism:basic_fluid_tank", "mekanism:basic_chemical_tank", "mekanism:basic_energy_cube", "mekanism:basic_bin",
                "mekanism:basic_logistical_transporter", "mekanism:basic_universal_cable", "mekanism:basic_mechanical_pipe",
                "mekanism:basic_pressurized_tube", "ae2:drive", "ae2:controller", "ae2:interface", "ae2:pattern_provider", "ae2:molecular_assembler", "ae2:chest",
                "ae2:energy_cell", "ae2:energy_acceptor", "ae2:1k_crafting_storage", "ae2:cable_bus", "productivebees:feeder",
                "immersiveengineering:wooden_barrel", "immersiveengineering:capacitor_lv", "immersiveengineering:conveyor_basic",
                "enderio:conduit", "enderio:basic_capacitor_bank", "enderio:fluid_tank", "powah:energy_cable_starter"};
        for (var ids : List.of(machines, others)) {
            for (String id : ids) {
                var block = BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id));
                h.assertTrue(block.isPresent(), "No such block: " + id);
                if (BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).orElse(null) instanceof BlockItem) t.install(0, 0, 0, id);
                else t.set(0, 0, 0, block.get().defaultBlockState());
                int found = t.check(1, 1, 1).machines().size();
                h.assertTrue(found == (ids == machines ? 1 : 0), id + " counted as " + found);
                t.clear();
            }
        }
        h.succeed();
    }

    /** Asked every second while the tool is in hand. Other mods must not take that for blocks being broken. */
    @GameTest(template = "empty")
    public static void looksWithoutTouching(GameTestHelper h) {
        var t = new Frame(h, h.getLevel(), h.absolutePos(new BlockPos(2, 2, 2)));
        for (int x = 0; x < 3; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        int[] events = {0};
        Consumer<BlockEvent.BreakEvent> broken = event -> events[0]++;
        Consumer<BlockEvent.EntityPlaceEvent> placed = event -> events[0]++;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.BreakEvent.class, broken);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, placed);
        try {
            t.expect(null, t.check(3, 1, 1));
        } finally {
            MinecraftForge.EVENT_BUS.unregister(broken);
            MinecraftForge.EVENT_BUS.unregister(placed);
        }
        h.assertTrue(events[0] == 0, events[0] + " events for a look");
        h.succeed();
    }

    /** The core may stand in another dimension, with nobody left where the box is. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void unloadedInAnotherDimension(GameTestHelper h) {
        var end = h.getLevel().getServer().getLevel(Level.END);
        var t = new Frame(h, end, new BlockPos(400 + h.getLevel().random.nextInt(100), 100, 400 + 16 * h.getLevel().random.nextInt(10)));
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.spawn(EntityType.ARMOR_STAND.create(end));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(!end.isLoaded(t.origin), "Still loaded")).thenExecute(() -> {
            t.expected("occupied", AreaRules.check(h.getLevel(), new Selection(Level.END, t.box(), t.origin), t.player));
            t.expect(null, AreaRules.check(h.getLevel(), new Selection(Level.END, new BoundingBox(t.origin), t.origin), t.player));
            h.assertTrue(t.last.machines().size() == 1, "Lost sight of the furnace");
        }).thenSucceed();
    }

    /** A box that gets built, asked about and wiped again. */
    private static final class Frame extends RealSite {
        Verdict last;

        Frame(GameTestHelper h, ServerLevel level, BlockPos origin) { this(h, level, origin, new Vec3i(4, 4, 4)); }
        Frame(GameTestHelper h, ServerLevel level, BlockPos origin, Vec3i size) {
            super(h, level, origin, size, new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "framer")));
            floor();
        }

        @Override ServerLevel level() { return home; }
        @Override BlockPos corner() { return origin; }
        BlockEntity tile(int x, int y, int z) { return home.getBlockEntity(at(x, y, z)); }

        void spawn(Entity entity) {
            entity.setPos(Vec3.atBottomCenterOf(at(1, 0, 1)));
            home.addFreshEntity(entity);
        }

        Verdict check(int x, int y, int z) { return check(0, 0, 0, x - 1, y - 1, z - 1); }
        Verdict check(int x, int y, int z, int toX, int toY, int toZ) {
            return last = AreaRules.check(home, new Selection(home.dimension(), BoundingBox.fromCorners(at(x, y, z), at(toX, toY, toZ)), at(x, y, z)), player);
        }

        void expect(@Nullable String why, Verdict got, BlockPos... red) {
            expected(why, got, red);
            clear();
        }

        void expected(@Nullable String why, Verdict got, BlockPos... red) {
            last = got;
            String key = got.reason() == null ? null : ((TranslatableContents) got.reason().getContents()).getKey().replace("message.appliedworkshops.", "");
            h.assertTrue(Objects.equals(why, key), "Wanted " + why + " for " + size.toShortString() + ", got " + got);
            if (red.length > 0) h.assertTrue(got.bad().equals(List.of(red)), "Wanted " + List.of(red) + " marked, got " + got);
        }

        void clear() {
            var all = new BoundingBox(origin.getX() - 1, origin.getY(), origin.getZ() - 1, origin.getX() + 8, origin.getY() + 7, origin.getZ() + 8);
            BlockPos min = AreaRules.min(all);
            Blueprint.capture(home, min, Selection.size(all)).clear(home, min, Blueprint.EVERYWHERE);
            home.getEntities((Entity) null, AABB.of(all), entity -> entity != player).forEach(Entity::discard);
        }
    }
}
