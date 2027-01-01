package dev.appliedworkshops;

import java.util.Arrays;
import mekanism.api.RelativeSide;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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
            h.getLevel().setBlockAndUpdate(pos, MekanismBlocks.CHEMICAL_INFUSER.defaultState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, front));
            var tile = h.getLevel().getBlockEntity(pos);
            tile.applyComponentsFromItemStack(item); // Factory side settings travel on the item.
            var machine = new Machine(pos, front, item);
            check(h, machine, (ISideConfiguration) tile);
            // Close and open sides on the machine itself; the warning has to follow without rebuilding anything.
            var config = ((ISideConfiguration) tile).getConfig().getConfig(TransmissionType.CHEMICAL);
            for (RelativeSide side : SIDES) {
                config.setDataType(DataType.NONE, side);
                ((ISideConfiguration) tile).getConfig().sideChanged(TransmissionType.CHEMICAL, side);
                check(h, machine, (ISideConfiguration) tile);
            }
            h.assertTrue(Arrays.stream(open(h, machine)).noneMatch(open -> (open & 48) != 0), "Closed machine still exposes chemicals");
            config.setDataType(DataType.INPUT_1, RelativeSide.LEFT);
            ((ISideConfiguration) tile).getConfig().sideChanged(TransmissionType.CHEMICAL, RelativeSide.LEFT);
            var open = open(h, machine);
            for (int i = 0; i < 6; i++) h.assertTrue((open[i] & 48) == (i == 2 ? 16 : 0), "Left side mapped wrongly facing " + front);
        }
        h.succeed();
    }

    private static void check(GameTestHelper h, Machine machine, ISideConfiguration tile) {
        TransmissionType[] types = {TransmissionType.ITEM, TransmissionType.FLUID, TransmissionType.CHEMICAL, TransmissionType.ENERGY};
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
        return new Machine(machine.pos, machine.front, machine.icon).openings(h.getLevel()).getFirst().open;
    }
}
