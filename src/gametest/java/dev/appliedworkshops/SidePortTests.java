package dev.appliedworkshops;
import java.util.Arrays;
import java.util.LinkedHashMap;
import mekanism.api.RelativeSide;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.component.TileComponentConfig;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** The side page warns about closed machine sides, so the probe must match a real side configuration. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SidePortTests {
    private static final RelativeSide[] SIDES = {RelativeSide.FRONT, RelativeSide.BACK, RelativeSide.LEFT,
            RelativeSide.RIGHT, RelativeSide.TOP, RelativeSide.BOTTOM};

    @GameTest(template = "empty")
    public static void exposedSidesFollowTheMachinesOwnConfiguration(GameTestHelper h) {
        int n = 0;
        for (Direction front : Direction.Plane.HORIZONTAL) {
            BlockPos pos = h.absolutePos(new BlockPos(1 + 2 * n++, 2, 2));
            var item = MekanismBlocks.CHEMICAL_INFUSER.asItem().getDefaultInstance();
            h.getLevel().setBlockAndUpdate(pos, MekanismBlocks.CHEMICAL_INFUSER.getBlock().defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, front));
            var tile = h.getLevel().getBlockEntity(pos);
            var machine = new Machine(pos, front, item);
            check(h, machine, (ISideConfiguration) tile);
            // Close and open sides on the machine itself; the warning has to follow without rebuilding anything.
            var config = ((ISideConfiguration) tile).getConfig().getConfig(TransmissionType.GAS);
            for (RelativeSide side : SIDES) {
                config.setDataType(DataType.NONE, side);
                ((ISideConfiguration) tile).getConfig().sideChanged(TransmissionType.GAS, side);
                check(h, machine, (ISideConfiguration) tile);
            }
            h.assertTrue(Arrays.stream(open(h, machine)).noneMatch(open -> (open & 48) != 0), "Closed machine still exposes chemicals");
            config.setDataType(DataType.INPUT_1, RelativeSide.LEFT);
            ((ISideConfiguration) tile).getConfig().sideChanged(TransmissionType.GAS, RelativeSide.LEFT);
            var open = open(h, machine);
            for (int i = 0; i < 6; i++) h.assertTrue((open[i] & 48) == (i == 2 ? 16 : 0), "Left side mapped wrongly facing " + front);
        }
        h.succeed();
    }

    /** Each of the four kinds of chemicals has settings of its own on the machine, and the page has one row for all of them. */
    @GameTest(template = "empty")
    public static void eachKindOfChemicalsHasItsOwnSides(GameTestHelper h) {
        BlockPos pos = h.absolutePos(new BlockPos(2, 2, 2));
        h.getLevel().setBlockAndUpdate(pos, MekanismBlocks.BASIC_CHEMICAL_TANK.getBlock().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        var config = ((ISideConfiguration) h.getLevel().getBlockEntity(pos)).getConfig();
        var machine = new Machine(pos, Direction.WEST, MekanismBlocks.BASIC_CHEMICAL_TANK.asItem().getDefaultInstance());
        for (var kind : GenericMachineTests.CHEMICALS) {
            for (var other : GenericMachineTests.CHEMICALS) for (var side : SIDES) set(config, other, side, DataType.NONE);
            chemicals(h, machine, "with all of them closed", 0, 0, 0, 0, 0, 0);
            set(config, kind, RelativeSide.LEFT, DataType.INPUT);
            set(config, kind, RelativeSide.RIGHT, DataType.OUTPUT);
            set(config, kind, RelativeSide.TOP, DataType.INPUT_OUTPUT);
            chemicals(h, machine, "with some open for " + kind, 0, 0, 16, 32, 48, 0);
        }
        set(config, TransmissionType.GAS, RelativeSide.RIGHT, DataType.INPUT);
        chemicals(h, machine, "with slurry coming out where gas goes in", 0, 0, 16, 48, 48, 0);
        h.succeed();
    }

    /** As they come. None of these has a use for all four, and the infuser never gives back what it has dissolved. */
    @GameTest(template = "empty")
    public static void whatMachinesDoWithChemicals(GameTestHelper h) {
        BlockPos pos = h.absolutePos(new BlockPos(2, 2, 2));
        int[] in = {16, 16, 16, 0, 16, 16}, out = {0, 0, 0, 32, 0, 0}, both = {16, 16, 16, 32, 16, 16}, all = {16, 16, 16, 16, 16, 16};
        var wanted = new LinkedHashMap<String, int[]>();
        wanted.put("electrolytic_separator", new int[] {0, 0, 32, 32, 0, 0});
        wanted.put("metallurgic_infuser", in);
        wanted.put("pigment_extractor", out);
        wanted.put("pigment_mixer", new int[] {32, 0, 16, 16, 0, 0});
        wanted.put("painting_machine", all);
        wanted.put("chemical_washer", both);
        wanted.put("chemical_dissolution_chamber", both);
        wanted.put("chemical_crystallizer", all);
        wanted.forEach((id, sides) -> {
            var block = AutoRig.block("mekanism:" + id);
            h.getLevel().setBlockAndUpdate(pos, block.defaultBlockState());
            chemicals(h, new Machine(pos, block.defaultBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING), new ItemStack(block)), "on a new " + id, sides);
            h.getLevel().removeBlock(pos, false);
        });
        h.succeed();
    }
    private static void set(TileComponentConfig config, TransmissionType kind, RelativeSide side, DataType type) {
        config.getConfig(kind).setDataType(type, side);
        config.sideChanged(kind, side);
    }
    private static void chemicals(GameTestHelper h, Machine machine, String when, int... wanted) {
        var found = Arrays.stream(open(h, machine)).map(open -> open & 48).toArray();
        h.assertTrue(Arrays.equals(wanted, found), "Chemicals " + when + ": " + Arrays.toString(found) + ", not " + Arrays.toString(wanted));
    }

    private static void check(GameTestHelper h, Machine machine, ISideConfiguration tile) {
        TransmissionType[] types = {TransmissionType.ITEM, TransmissionType.FLUID, TransmissionType.GAS, TransmissionType.ENERGY};
        int[] expected = new int[6], actual = open(h, machine);
        for (int kind = 0; kind < 4; kind++) {
            var config = tile.getConfig().getConfig(types[kind]);
            for (int i = 0; config != null && i < 6; i++) expected[i] |= switch (config.getDataType(SIDES[i])) {
                case NONE -> 0;
                case INPUT, INPUT_1, INPUT_2 -> kind == 3 ? 64 : 1 << 2 * kind;
                case OUTPUT, OUTPUT_1, OUTPUT_2 -> (kind == 0 ? 3 : 2) << 2 * kind; // The slot below the product takes tanks to fill.
                case ENERGY -> Opening.CHARGES;
                default -> throw new IllegalStateException("Not on an infuser");
            };
        }
        h.assertTrue(Arrays.equals(expected, actual), "Front " + machine.front + ": configured " + Arrays.toString(expected)
                + " but found " + Arrays.toString(actual));
    }

    /** As seen by somebody who has never asked before. */
    private static int[] open(GameTestHelper h, Machine machine) {
        return new Machine(machine.pos, machine.front, machine.icon).openings(h.getLevel()).get(0).open;
    }
}
