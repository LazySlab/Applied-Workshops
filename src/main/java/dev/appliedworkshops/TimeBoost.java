package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import com.haoict.tiab.common.config.TiabConfig;
import com.haoict.tiab.common.core.ItemRegistry;
import com.haoict.tiab.common.entities.TimeAcceleratorEntity;
import com.haoict.tiab.common.items.AbstractTiabItem;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;

/**
 * Time in a Bottle. A click with it on a machine in here is a click on that machine out in the world. What it costs, how much faster that gets and for
 * how long is up to that mod: it puts an entity of its own on the block, and that hands out the extra ticks.
 */
final class TimeBoost {
    /** So many blocks of an installation are named, as with {@link SoulBoost}. */
    private static final int NAMED = 48;
    private static final boolean HERE = ModList.get().isLoaded("tiab");
    /** Where the notes are to be heard that it plays in the rooms. Nobody is there. */
    private static @Nullable CoreBlockEntity played;

    private TimeBoost() {}

    static void register() {
        if (!HERE) return;
        MinecraftForge.EVENT_BUS.addListener((PlayLevelSoundEvent.AtPosition event) -> {
            if (played == null || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Machine.ROOMS || event.getSound() == null) return;
            played.getLevel().playSound(null, played.getBlockPos(), event.getSound().value(), event.getSource(), event.getOriginalVolume(), event.getOriginalPitch());
        });
        // Up to 4.0.4, by far the most downloaded one, it knows no tag for blocks that are to be left alone.
        MinecraftForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickBlock event) -> {
            if (is(event.getItemStack()) && event.getLevel().getBlockEntity(event.getPos()) instanceof CoreBlockEntity) event.setUseItem(Event.Result.DENY);
        });
    }

    /** All that needs its classes. */
    private static final class Bottle {
        /** Its own field for it is a new one. */
        private static final TagKey<Block> NEVER = TagKey.create(Registries.BLOCK, new ResourceLocation("tiab", "un_acceleratable"));

        static Item item() { return ItemRegistry.timeInABottleItem.get(); }
        static boolean is(ItemStack stack) { return stack.getItem() instanceof AbstractTiabItem; }
        static boolean made(Entity entity) { return entity instanceof TimeAcceleratorEntity; }
        /** As it says on the block itself. */
        static int speed(Entity entity) { return 2 * ((TimeAcceleratorEntity) entity).getTimeRate(); }
        static int left(Entity entity) { return ((TimeAcceleratorEntity) entity).getRemainingTime(); }
        /** Null once the block is faster than before, or else why it is not. It never tells whether anything has come of it. */
        static @Nullable Component use(ServerLevel level, BlockPos pos, @Nullable Entity there, ServerPlayer player, ItemStack held) {
            int before = there == null ? 0 : speed(there);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            if (!held.getItem().useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, held, hit)).consumesAction()) return message("time_never");
            var now = on(level, pos);
            // It takes its time for any block entity, even if there is nothing to speed up.
            if (now != null && speed(now) > before) return works(level, pos) ? null : message("time_wasted");
            return message(before >= Math.pow(2, TiabConfig.COMMON.maxTimeRatePower.get()) ? "time_full" : "time_short");
        }
    }

    static boolean is(ItemStack held) { return HERE && Bottle.is(held); }
    /** Not somebody who lives there. */
    static boolean is(Entity entity) { return HERE && Bottle.made(entity); }

    /** Whether that would do anything there. */
    private static boolean works(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return !state.is(Bottle.NEVER) && (state.isRandomlyTicking() || level.getBlockEntity(pos) != null && SoulBoost.ticker(level, state, level.getBlockEntity(pos)) != null);
    }
    private static @Nullable Entity on(ServerLevel level, BlockPos pos) {
        return level.getEntities((Entity) null, new AABB(pos), Bottle::made).stream().findFirst().orElse(null);
    }

    /**
     * The slot is 0, or in an installation the {@link Area#place} of a block and one more. There that has to be one of {@link #aims}. Out in the world
     * one can waste one's time on any other block, but nobody would try that on something that is not lit.
     */
    static Component click(ServerPlayer player, CoreBlockEntity core, Machine m, int slot) {
        ItemStack held = player.containerMenu.getCarried();
        if (!is(held) || (m.area == null ? slot != 0 : slot == 0 || !m.area.holds(slot - 1))) return message("invalid");
        var level = Machine.level(player.serverLevel());
        BlockPos pos = m.area == null ? m.pos : m.pos.offset(Area.spot(slot - 1));
        if (!m.loaded(level) || !level.areEntitiesLoaded(ChunkPos.asLong(pos))) return message("still_loading");
        if (m.area != null && !aims(level, m, pos)) return message("time_never");
        Component refusal;
        played = core;
        try {
            refusal = Bottle.use(level, pos, on(level, pos), player, held);
        } finally {
            played = null;
        }
        if (refusal != null || !((Object) on(level, pos) instanceof Entity now)) return refusal;
        return message("time_on", Bottle.item().getDescription(), Bottle.speed(now), Mth.positiveCeilDiv(Bottle.left(now), 20));
    }
    /** Whether that is what comes of a click when all went well. */
    static boolean went(Component message) { return message.getContents() instanceof TranslatableContents text && text.getKey().equals("message.appliedworkshops.time_on"); }

    /** Of a multiblock that is the one that does the work, as with surges. */
    private static boolean aims(ServerLevel level, Machine m, BlockPos pos) {
        return works(level, pos) && (level.getBlockEntity(pos) == null || pos.equals(SoulBoost.worker(level, m, pos)));
    }
    /** For whoever has got the bottle in his hand: the blocks of an installation that he can use it on. */
    static void aims(CompoundTag data, ServerLevel level, Machine m, ItemStack held) {
        if (!is(held) || !m.loaded(level)) return;
        data.putIntArray("timed", BlockPos.betweenClosedStream(m.box()).filter(pos -> aims(level, m, pos)).mapToInt(pos -> Area.place(pos.subtract(m.pos))).toArray());
    }

    /** All that goes on in the rooms. Seldom anything does, and that is found out faster than by looking for it at every machine. */
    static List<? extends Entity> running(ServerLevel level) {
        return HERE ? level.getEntities(EntityTypeTest.forClass(Entity.class), TimeBoost::is) : List.of();
    }
    /** What the screen needs to know about it. It counts down by itself, or this would be another page every second. */
    static void describe(CompoundTag entry, ServerLevel level, Machine m, List<? extends Entity> running) {
        var list = new ListTag();
        for (var entity : running) {
            BlockPos at = entity.blockPosition();
            if (!m.box().isInside(at) || list.size() == NAMED || !works(level, at)) continue; // Where it was wasted it still counts down.
            var one = new CompoundTag();
            one.putInt("at", Area.place(at.subtract(m.pos)));
            one.putInt("item", Item.getId(Bottle.item()));
            one.putInt("speed", Bottle.speed(entity));
            one.putLong("until", level.getGameTime() + Bottle.left(entity));
            if (m.area != null) one.putString("name", Component.Serializer.toJson(AppliedWorkshops.name(level.getBlockState(at))));
            list.add(one);
        }
        if (!list.isEmpty()) entry.put("times", list);
    }

    /** The machine has gone. Its place may go to sleep right now, and that should not be left for whoever gets it next. */
    static void end(ServerLevel level, BoundingBox box) {
        if (HERE) level.getEntities((Entity) null, AABB.of(box), TimeBoost::is).forEach(Entity::discard);
    }
}
