package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import com.buuz135.industrial.block.core.tile.DissolutionChamberTile;
import com.buuz135.industrial.block.core.tile.LatexProcessingUnitTile;
import com.buuz135.industrial.block.resourceproduction.tile.ResourcefulFurnaceTile;
import com.buuz135.industrial.block.tile.IndustrialProcessingTile;
import com.buuz135.industrial.module.ModuleCore;
import com.hrznstudio.titanium.component.fluid.FluidTankComponent;
import com.hrznstudio.titanium.component.sideness.IFacingComponent.FaceMode;
import com.hrznstudio.titanium.util.FacingUtil.Sideness;
import dev.appliedworkshops.ResourceTests.Rig;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class IndustrialTests {
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void resourcefulFurnaceKeepsEssence(GameTestHelper h) {
        furnaceOrder(h, false);
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void resourcefulFurnaceOpenInputReturnsUnlistedEssence(GameTestHelper h) {
        furnaceOrder(h, true);
    }

    private static void furnaceOrder(GameTestHelper h, boolean open) {
        var rig = new Rig(h, "industrialforegoing:resourceful_furnace",
                List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        if (open) {
            defaultFaces(rig);
        } else {
            rig.w.faces[4] |= 1;
            rig.w.faces[5] |= 2;
            ResourcefulFurnaceTile original = (ResourcefulFurnaceTile) h.getBlockEntity(Rig.CORE.above());
            original.getMultiInventoryComponent().handleFacingChange("input", Sideness.BOTTOM, FaceMode.NONE.ordinal());
        }
        runOrder(rig, ResourcefulFurnaceTile.class, furnace -> {
            var input = furnace.getMultiInventoryComponent().getInventoryHandlers().stream()
                    .filter(inv -> "input".equals(inv.getName())).findFirst().orElseThrow();
            h.assertTrue(input.getStackInSlot(0).is(Items.RAW_IRON) && input.getStackInSlot(0).getCount() == 1,
                    "CPU did not load raw iron into the furnace");
            h.assertTrue(tank(furnace, "essence").isEmpty(), "Essence present before smelting");
        }, furnace -> {
            // IF 3.6.38 converts 0.7 smelting XP into 14 mB, not a second item output.
            var essence = ModuleCore.ESSENCE.getSourceFluid().get();
            if (open) {
                h.assertTrue(tank(furnace, "essence").isEmpty() && rig.count(AEFluidKey.of(essence)) == 14,
                        "Missing unlisted essence in ME");
            } else {
                checkTank(h, furnace, "essence", essence, 14);
            }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void latexProcessingUnitKeepsPartialTank(GameTestHelper h) {
        latexOrder(h, false);
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void latexProcessingUnitOpenInputsKeepPartialTank(GameTestHelper h) {
        latexOrder(h, true);
    }

    private static void latexOrder(GameTestHelper h, boolean open) {
        var latex = ModuleCore.LATEX.getSourceFluid().get();
        var rig = new Rig(h, "industrialforegoing:latex_processing_unit",
                List.of(new GenericStack(AEFluidKey.of(latex), 750), new GenericStack(AEFluidKey.of(Fluids.WATER), 500)),
                List.of(new GenericStack(AEItemKey.of(ModuleCore.DRY_RUBBER.get()), 1)),
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        if (open) {
            defaultFaces(rig);
        } else {
            rig.w.faces[4] |= 4;
            rig.w.faces[5] |= 2;
        }
        LatexProcessingUnitTile original = (LatexProcessingUnitTile) h.getBlockEntity(Rig.CORE.above());
        // Less than a recipe: only the CPU can provide the missing fluids.
        h.assertTrue(tank(original, "latex").fill(new FluidStack(latex, 37), FluidAction.EXECUTE) == 37,
                "Failed to preload leftover latex");
        runOrder(rig, LatexProcessingUnitTile.class, unit -> {
            checkTank(h, unit, "latex", latex, 787);
            checkTank(h, unit, "water", Fluids.WATER, 500);
        }, unit -> {
            checkTank(h, unit, "latex", latex, 37);
            h.assertTrue(tank(unit, "water").isEmpty(), "Unit did not consume exactly 500 mB water");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void dissolutionOpenInputsReturnBothProducts(GameTestHelper h) {
        var rig = ResourceTests.dissolution(h);
        defaultFaces(rig);
        runOrder(rig, DissolutionChamberTile.class, chamber -> {
            h.assertTrue(rig.tank("input_fluid") == 300, "Chamber missing pink slime");
        }, chamber -> {
            h.assertTrue(tank(chamber, "input_fluid").isEmpty() && tank(chamber, "output_fluid").isEmpty()
                    && rig.count(AEFluidKey.of(Fluids.WATER)) == 150, "Incorrect chamber fluid return");
        });
    }

    private static void defaultFaces(Rig rig) {
        // Rig normally disables all faces; restore the player's defaults without editing IF's own sides.
        var defaults = new Workshop("").faces;
        System.arraycopy(defaults, 0, rig.w.faces, 0, defaults.length);
    }

    private static <T extends IndustrialProcessingTile<?>> void runOrder(Rig rig, Class<T> type,
            Consumer<T> loaded, Consumer<T> remaining) {
        var h = rig.h;
        var order = new ItemCpuOrder(rig);
        order.start().thenWaitUntil(() -> {
            // Withhold FE until the real CPU has handed off the entire batch.
            h.assertTrue(order.cpu.isBusy() && rig.w.pending().isEmpty(), "Waiting for CPU handoff");
            checkInputsHeld(rig);
            loaded.accept(type.cast(order.machine()));
        }).thenIdle(20).thenExecute(() -> {
            checkInputsHeld(rig);
            loaded.accept(type.cast(order.machine()));
        }).thenWaitUntil(() -> {
            rig.power();
            order.returned();
        }).thenIdle(20).thenExecute(() -> {
            order.returned();
            var machine = type.cast(order.machine());
            checkEmptySlots(h, machine);
            remaining.accept(machine);
            var pos = machine.getBlockPos();
            rig.finish();
            h.assertTrue(rig.w.machines.isEmpty() && Machine.level(h.getLevel()).getBlockEntity(pos) == null,
                    "Withdraw left a hosted machine");
            var restored = type.cast(h.getBlockEntity(Rig.CORE.above()));
            checkEmptySlots(h, restored);
            remaining.accept(restored);
        }).thenSucceed();
    }

    private static void checkInputsHeld(Rig rig) {
        for (var input : rig.inputs) {
            long returned = rig.count(input.what());
            rig.h.assertTrue(returned == 0, "Unpowered machine returned " + returned + " of " + input.what());
        }
    }

    private static void checkEmptySlots(GameTestHelper h, IndustrialProcessingTile<?> machine) {
        for (var inv : machine.getMultiInventoryComponent().getInventoryHandlers()) {
            for (int i = 0; i < inv.getSlots(); i++) {
                h.assertTrue(inv.getStackInSlot(i).isEmpty(), "Unexpected item in " + inv.getName() + " slot " + i);
            }
        }
    }

    private static FluidTankComponent<?> tank(IndustrialProcessingTile<?> machine, String name) {
        return machine.getMultiTankComponent().getTanks().stream().filter(t -> name.equals(t.getName()))
                .findFirst().orElseThrow();
    }

    private static void checkTank(GameTestHelper h, IndustrialProcessingTile<?> machine, String name,
            Fluid fluid, int amount) {
        var stack = tank(machine, name).getFluid();
        h.assertTrue(stack.getFluid() == fluid && stack.getAmount() == amount,
                "Expected " + amount + " mB " + name + ", got " + stack);
    }
}
