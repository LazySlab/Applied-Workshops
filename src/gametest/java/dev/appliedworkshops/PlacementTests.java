package dev.appliedworkshops;

import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PlacementTests {
    @GameTest(template = "empty")
    public static void coreRecipeRequiresBlankSpatialCell(GameTestHelper h) {
        var provider = AEBlocks.PATTERN_PROVIDER.stack();
        var cell = AEItems.SPATIAL_CELL2.stack();
        var level = h.getLevel();
        var recipes = level.getRecipeManager();
        var input = CraftingInput.of(2, 1, java.util.List.of(provider, cell));
        var recipe = recipes.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
        h.assertTrue(recipe.value().assemble(input, level.registryAccess()).is(AppliedWorkshops.CORE.get().asItem()),
                "Provider + blank 2³ cell should make one core");
        AEItems.SPATIAL_CELL2.asItem().setStoredDimension(cell, 7, new net.minecraft.core.BlockPos(2, 2, 2));
        h.assertTrue(!recipe.value().matches(CraftingInput.of(2, 1, java.util.List.of(provider, cell)), level),
                "Bound spatial cell must not be consumed");
        provider.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Not plain"));
        h.assertTrue(!recipe.value().matches(CraftingInput.of(2, 1, java.util.List.of(provider, AEItems.SPATIAL_CELL2.stack())), level),
                "Modified provider must not be consumed");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void rejectedPlacementKeepsOriginalBinding(GameTestHelper h) {
        var rig = new AssetTests.Rig(h);
        var pos = rig.core.getBlockPos();
        var room = rig.room;
        var binding = room.binding;
        var item = Block.getDrops(rig.core.getBlockState(), rig.level, pos, rig.core, rig.owner,
                new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
        rig.level.removeBlock(pos, false);
        rig.level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        rig.owner.setItemInHand(InteractionHand.MAIN_HAND, item);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        Consumer<BlockEvent.EntityPlaceEvent> reject = e -> {
            if (e.getEntity() == rig.owner && e.getPos().equals(pos)) e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, reject);
        try {
            var result = item.useOn(new UseOnContext(rig.owner, InteractionHand.MAIN_HAND, hit));
            h.assertTrue(!result.consumesAction() && rig.level.isEmptyBlock(pos) && item.getCount() == 1,
                    "Canceled placement changed core or item");
            h.assertTrue(binding.equals(room.binding) && room.core == null, "Canceled placement burned the key");
        } finally {
            NeoForge.EVENT_BUS.unregister(reject);
        }
        var placed = item.useOn(new UseOnContext(rig.owner, InteractionHand.MAIN_HAND, hit));
        h.assertTrue(placed.consumesAction() && rig.level.getBlockEntity(pos) instanceof CoreBlockEntity moved
                && moved.room() == room && moved.canManage(rig.owner) && !room.binding.equals(binding),
                "Original key no longer works after protected placement");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void missingCardPreservesUnresolvedRoomAndOtherAssets(GameTestHelper h) {
        var store = new RoomStore();
        var lookup = h.getLevel().registryAccess();
        var intact = new Room(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var unavailable = new Room(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        intact.energy = 123;
        intact.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack().copyWithCount(200));
        unavailable.energy = 321;
        unavailable.core = net.minecraft.core.GlobalPos.of(h.getLevel().dimension(), h.absolutePos(net.minecraft.core.BlockPos.ZERO));
        unavailable.upgrades.set(3, AEItems.CRAFTING_CARD.stack());
        store.add(intact);
        store.add(unavailable);
        var saved = store.save(new CompoundTag(), lookup);
        var raw = saved.getList("Rooms", Tag.TAG_COMPOUND).getCompound(1);
        var card = raw.getList("Upgrades", Tag.TAG_COMPOUND).getCompound(3).getCompound("Kind");
        card.putString("id", "missingexample:card");
        card.putInt("count", 1);
        var before = raw.copy();
        var reloaded = RoomStore.read(saved, lookup);
        h.assertTrue(reloaded.byId(intact.id).energy == 123 && reloaded.byId(intact.id).upgrades.get(2).getCount() == 200
                        && reloaded.byId(unavailable.id) == null,
                "Unavailable room should be quarantined, not erased or partially loaded");
        reloaded.detachQuarantined(unavailable.id, UUID.randomUUID(), unavailable.core);
        reloaded.detachQuarantined(unavailable.id, unavailable.binding,
                net.minecraft.core.GlobalPos.of(h.getLevel().dimension(), unavailable.core.pos().above()));
        var result = reloaded.save(new CompoundTag(), lookup).getList("Rooms", Tag.TAG_COMPOUND);
        h.assertTrue(result.size() == 2 && result.contains(before), "Unknown asset was not preserved byte-for-byte");
        reloaded.detachQuarantined(unavailable.id, unavailable.binding, unavailable.core);
        var detached = reloaded.save(new CompoundTag(), lookup);
        before.remove("Core");
        h.assertTrue(reloaded.isDirty() && detached.getList("Rooms", Tag.TAG_COMPOUND).contains(before),
                "Breaking a quarantined core must release only its position");
        detached.getList("Rooms", Tag.TAG_COMPOUND).getCompound(1).getList("Upgrades", Tag.TAG_COMPOUND)
                .getCompound(3).getCompound("Kind").putString("id", "ae2:crafting_card");
        var restored = RoomStore.read(detached, lookup).byId(unavailable.id);
        h.assertTrue(restored != null && restored.core == null && restored.binding.equals(unavailable.binding)
                        && restored.energy == 321 && !restored.upgrades.get(3).isEmpty(),
                "Restoring dependencies left a phantom core or lost the original key or assets");
        h.succeed();
    }
}
