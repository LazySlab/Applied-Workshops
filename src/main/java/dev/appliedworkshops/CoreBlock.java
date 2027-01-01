package dev.appliedworkshops;
import appeng.util.InteractionUtil;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;

public class CoreBlock extends BaseEntityBlock {
    public CoreBlock(Properties properties) { super(properties); }
    @Override public CoreBlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new CoreBlockEntity(pos, state); }
    @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override public <T extends net.minecraft.world.level.block.entity.BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, AppliedWorkshops.CORE_ENTITY.get(),
                (l, pos, s, be) -> be.serverTick());
    }
    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel && placer instanceof ServerPlayer player
                && level.getBlockEntity(pos) instanceof CoreBlockEntity core) core.place(player, stack);
    }
    @Override public void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        super.onPlace(state, level, pos, previous, moved);
        if (level instanceof ServerLevel && !level.restoringBlockSnapshots
                && level.getBlockEntity(pos) instanceof CoreBlockEntity core) core.commitPlacement();
    }
    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof CoreBlockEntity core) {
            core.touch(serverPlayer);
            if (core.canManage(player)) core.open(serverPlayer);
            else if (core.room() == null) player.displayClientMessage(AppliedWorkshops.message("invalid_binding"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    /** Set down again, a used one goes on where it stopped. It must not be mistaken for a new one. */
    @Override public void appendHoverText(ItemStack stack, @Nullable BlockGetter level, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("gui.appliedworkshops.core_tip").withStyle(ChatFormatting.GRAY));
        CompoundTag key = stack.getTag();
        if (key != null && key.contains("Machines")) {
            lines.add(Component.translatable("gui.appliedworkshops.used_core", key.getInt("Machines")).withStyle(ChatFormatting.AQUA));
        }
    }
    /** In somebody's pocket. When its room has got another core meanwhile, or is gone for good, there is nothing left that would tie this one to it. */
    static final class Held extends BlockItem {
        Held(Properties properties) { super(AppliedWorkshops.CORE.get(), properties); }
        @Override public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
            if (!(level instanceof ServerLevel server) || holder.tickCount % 20 != 0 || !((Object) stack.getTag() instanceof CompoundTag key)) return;
            if (!key.hasUUID("Room") || !key.hasUUID("Binding")) return;
            RoomStore store = RoomStore.get(server);
            var id = key.getUUID("Room");
            if ((Object) store.byId(id) instanceof Room room ? room.binding.equals(key.getUUID("Binding")) : !store.unknown(id)) return;
            List.of("Room", "Binding", "Machines").forEach(stack::removeTagKey); // With the last one goes the tag itself, or it would not stack with a new one.
        }
    }
    /** As with everything from AE2: whoever sneaks takes it apart with a wrench, and it goes right into his bag. */
    static void wrenched(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        if (!(level.getBlockEntity(pos) instanceof CoreBlockEntity core) || player.isSpectator() || !player.isShiftKeyDown()
                || event.getHand() != InteractionHand.MAIN_HAND || !InteractionUtil.canWrenchDisassemble(event.getItemStack())) return;
        boolean may = player.mayBuild() && level.mayInteract(player, pos);
        event.setCanceled(true);
        event.setCancellationResult(may ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.FAIL);
        if (!may) return;
        level.playSound(player, pos, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.7F, 1);
        if (!(level instanceof ServerLevel server)) return;
        comfort(core, player, false);
        level.removeBlock(pos, false);
        getDrops(core.getBlockState(), server, pos, core, player, event.getItemStack()).forEach(player.getInventory()::placeItemBackInInventory);
    }
    @Override public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (player instanceof ServerPlayer && level.getBlockEntity(pos) instanceof CoreBlockEntity core) comfort(core, player, player.getAbilities().instabuild);
        super.playerWillDestroy(level, pos, state, player);
    }
    /** The block goes, and all the machines with it, or so it looks. */
    private static void comfort(CoreBlockEntity core, Player player, boolean gone) {
        if ((Object) core.room() instanceof Room room && room.used() > 0) player.displayClientMessage(AppliedWorkshops.message(gone ? "core_gone" : "core_dug"), true);
    }
    /** It takes along what ties it to its room. */
    @Override public List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof CoreBlockEntity core) {
            for (ItemStack drop : drops) if (drop.is(asItem())) core.writeKey(drop);
        }
        return drops;
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof ServerLevel && level.getBlockEntity(pos) instanceof CoreBlockEntity core)
            core.detach();
        super.onRemove(state, level, pos, next, moving);
    }
}
