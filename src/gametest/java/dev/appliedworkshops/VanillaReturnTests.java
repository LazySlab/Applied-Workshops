package dev.appliedworkshops;

import java.util.Arrays;
import java.util.List;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class VanillaReturnTests {
    private static ResourceTests.Rig rig(GameTestHelper h, String block) {
        // Deliberately unrelated pattern: only real machine contents control returns.
        var r = new ResourceTests.Rig(h, "minecraft:" + block,
                List.of(new GenericStack(AEItemKey.of(Items.DIRT), 1)),
                List.of(new GenericStack(AEItemKey.of(Items.STONE), 1)), AEItems.ITEM_CELL_1K.stack());
        Arrays.fill(r.w.faces, 3);
        return r;
    }

    private static void close(ResourceTests.Rig r) {
        var error = MachineMover.withdraw(r.core, r.w, r.w.machines.getFirst(), r.owner);
        r.h.assertTrue(error == null, "Withdraw failed: " + error);
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void furnaceReturns(GameTestHelper h) {
        furnace(h, "furnace", Items.SAND.getDefaultInstance(), Items.GLASS.getDefaultInstance());
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void blastFurnaceReturns(GameTestHelper h) {
        furnace(h, "blast_furnace", Items.RAW_IRON.getDefaultInstance(), Items.IRON_INGOT.getDefaultInstance());
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void smokerReturns(GameTestHelper h) {
        furnace(h, "smoker", Items.PORKCHOP.getDefaultInstance(), Items.COOKED_PORKCHOP.getDefaultInstance());
    }

    private static void furnace(GameTestHelper h, String block, ItemStack input, ItemStack output) {
        var r = rig(h, block);
        var tile = (AbstractFurnaceBlockEntity) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            tile.setItem(0, input.copy());
            tile.setItem(1, new ItemStack(Items.COAL, 2));
            tile.setItem(2, output.copy());
            Routing.tick(r.core);
            h.assertTrue(r.count(AEItemKey.of(output)) == 1 && tile.getItem(2).isEmpty(), "Missing cooked output");
            h.assertTrue(ItemStack.matches(input, tile.getItem(0)) && tile.getItem(1).getCount() == 2,
                    "Extracted raw input or fuel: " + tile.getItem(0) + ", " + tile.getItem(1));
            r.w.faces[5] = 0; // Recover spent buckets through a side alone.
            tile.setItem(1, new ItemStack(Items.BUCKET));
            Routing.tick(r.core);
            h.assertTrue(r.count(AEItemKey.of(Items.BUCKET)) == 1 && tile.getItem(1).isEmpty(), "Trapped empty bucket");
            tile.setItem(1, new ItemStack(Items.WATER_BUCKET));
            Routing.tick(r.core);
            h.assertTrue(r.count(AEItemKey.of(Items.WATER_BUCKET)) == 1, "Trapped wet sponge byproduct");
            close(r);
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void brewingFuelStaysInStand(GameTestHelper h) {
        var r = rig(h, "brewing_stand");
        var stand = (BrewingStandBlockEntity) r.upload();
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            stand.setItem(4, new ItemStack(Items.BLAZE_POWDER, 2));
            Routing.tick(r.core);
            h.assertTrue(stand.getItem(4).getCount() == 2, "Extracted brewing fuel before first tick");
            close(r);
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void brewingReturnsFinishedBottlesWithSpareIngredient(GameTestHelper h) {
        var r = rig(h, "brewing_stand");
        var stand = (BrewingStandBlockEntity) r.upload();
        var water = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        var awkward = PotionContents.createItemStack(Items.POTION, Potions.AWKWARD);
        h.startSequence().thenWaitUntil(r::ready).thenExecute(() -> {
            stand.setItem(0, water.copy());
            stand.setItem(3, new ItemStack(Items.NETHER_WART, 2));
            Routing.tick(r.core);
            h.assertTrue(ItemStack.matches(water, stand.getItem(0)), "Extracted brewable bottle while awaiting fuel");
            stand.setItem(4, new ItemStack(Items.BLAZE_POWDER, 2));
        }).thenWaitUntil(() -> h.assertTrue(r.count(AEItemKey.of(awkward)) == 1, "Missing finished potion"))
                .thenExecute(() -> {
                    h.assertTrue(stand.getItem(0).isEmpty() && stand.getItem(3).getCount() == 1
                            && stand.getItem(4).getCount() == 1, "Brewing contents did not balance");
                    close(r);
                }).thenSucceed();
    }
}
