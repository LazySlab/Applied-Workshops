package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import com.direwolf20.justdirethings.common.entities.TimeWandEntity;
import com.direwolf20.justdirethings.common.items.TimeWand;
import com.direwolf20.justdirethings.common.items.interfaces.FluidContainingItem;
import com.direwolf20.justdirethings.setup.Config;
import com.direwolf20.justdirethings.setup.Registration;
import com.direwolf20.justdirethings.util.MiscTools;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import org.jetbrains.annotations.Nullable;
import org.mangorage.tiab.common.api.ICommonTimeInABottleAPI;
import org.mangorage.tiab.common.api.impl.ITiabItem;
import org.mangorage.tiab.common.api.impl.ITimeAcceleratorEntity;

/**
 * Time in a Bottle, and the wand of Just Dire Things. A click with one of them on a machine in here is a click on that machine out in the world. What it
 * costs, how much faster that gets and for how long is up to their mods: they put an entity of their own on the block, and that hands out the extra ticks.
 */
final class TimeBoost {
    /** So many blocks of an installation are named, as with {@link SoulBoost}. */
    private static final int NAMED = 48;
    private static final List<Tool> TOOLS = tools();
    /** Where the notes are to be heard that they play in the rooms. Nobody is there. */
    private static @Nullable CoreBlockEntity played;

    private TimeBoost() {}

    private static List<Tool> tools() {
        var tools = new ArrayList<Tool>();
        if (ModList.get().isLoaded("tiab")) tools.add(new Bottle());
        if (ModList.get().isLoaded("justdirethings")) tools.add(new Wand());
        return List.copyOf(tools);
    }

    static void register() {
        if (!TOOLS.isEmpty()) NeoForge.EVENT_BUS.addListener((PlayLevelSoundEvent.AtPosition event) -> {
            if (played == null || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Machine.ROOMS || event.getSound() == null) return;
            played.getLevel().playSound(null, played.getBlockPos(), event.getSound().value(), event.getSource(), event.getOriginalVolume(), event.getOriginalPitch());
        });
    }

    private interface Tool {
        Item item();
        boolean is(ItemStack stack);
        boolean made(Entity entity);
        /** As it says on the block itself. */
        int speed(Entity entity);
        int left(Entity entity);
        /** Whether that would do anything there. */
        boolean works(ServerLevel level, BlockPos pos);
        /** Null once the block is faster than before, or else why it is not. */
        @Nullable Component use(ServerLevel level, BlockPos pos, @Nullable Entity there, ServerPlayer player, ItemStack held);
    }

    private static final class Bottle implements Tool {
        private static ICommonTimeInABottleAPI mod() { return ICommonTimeInABottleAPI.COMMON_API.get(); }
        @Override public Item item() { return mod().getRegistration().getTiabItem().asItem(); }
        @Override public boolean is(ItemStack stack) { return stack.getItem() instanceof ITiabItem; }
        @Override public boolean made(Entity entity) { return entity instanceof ITimeAcceleratorEntity; }
        @Override public int speed(Entity entity) { return 2 * ((ITimeAcceleratorEntity) entity).getTimeRate(); }
        @Override public int left(Entity entity) { return ((ITimeAcceleratorEntity) entity).getRemainingTime(); }
        @Override public boolean works(ServerLevel level, BlockPos pos) {
            var state = level.getBlockState(pos);
            return !state.is(mod().getTagKey()) && (state.isRandomlyTicking() || level.getBlockEntity(pos) != null && SoulBoost.ticker(level, state, level.getBlockEntity(pos)) != null);
        }
        /** It never tells whether anything has come of it. */
        @Override public @Nullable Component use(ServerLevel level, BlockPos pos, @Nullable Entity there, ServerPlayer player, ItemStack held) {
            int before = there == null ? 0 : speed(there);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
            if (!held.getItem().useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, held, hit)).consumesAction()) return message("time_never");
            var now = on(this, level, pos);
            // It takes its time for any block entity, and only finds out later that some have nothing to speed up.
            if (now != null && speed(now) > before) return works(level, pos) ? null : message("time_wasted");
            return message(before >= Math.pow(2, mod().getConfig().MAX_RATE_MULTI()) ? "time_full" : "time_short");
        }
    }

    private static final class Wand implements Tool {
        @Override public Item item() { return Registration.TimeWand.get(); }
        @Override public boolean is(ItemStack stack) { return stack.getItem() instanceof TimeWand; }
        @Override public boolean made(Entity entity) { return entity instanceof TimeWandEntity; }
        @Override public int speed(Entity entity) { return (int) ((TimeWandEntity) entity).getAccelerationRate(); }
        @Override public int left(Entity entity) { return ((TimeWandEntity) entity).getRemainingTime(); }
        @Override public boolean works(ServerLevel level, BlockPos pos) { return MiscTools.isValidTickAccelBlock(level, level.getBlockState(pos), level.getBlockEntity(pos)); }
        @Override public @Nullable Component use(ServerLevel level, BlockPos pos, @Nullable Entity there, ServerPlayer player, ItemStack held) {
            int next = there == null ? 1 : ((TimeWandEntity) there).getTickSpeed() + 1;
            if (((TimeWand) held.getItem()).spawnEntity(level, player, pos, held)) return null;
            if (!works(level, pos)) return message("time_never");
            if (next > Config.logBase2(Config.TIME_WAND_MAX_MULTIPLIER.get())) return message("time_full");
            int cost = TimeWand.calculateFluidCost(player, (int) TimeWandEntity.calculateAccelRate(next));
            return Component.translatable(FluidContainingItem.hasEnoughFluid(held, cost) ? "justdirethings.lowenergy" : "justdirethings.lowtimefluid"); // In its own words.
        }
    }

    private static @Nullable Tool tool(ItemStack held) {
        for (var tool : TOOLS) if (tool.is(held)) return tool;
        return null;
    }
    private static @Nullable Tool tool(Entity entity) {
        for (var tool : TOOLS) if (tool.made(entity)) return tool;
        return null;
    }
    static boolean is(ItemStack held) { return tool(held) != null; }
    /** Not somebody who lives there. */
    static boolean is(Entity entity) { return tool(entity) != null; }

    private static @Nullable Entity on(Tool tool, ServerLevel level, BlockPos pos) {
        return level.getEntities((Entity) null, new AABB(pos), tool::made).stream().findFirst().orElse(null);
    }

    /**
     * The slot is 0, or in an installation the {@link Area#place} of a block and one more. There that has to be one of {@link #aims}. Out in the world
     * one can waste one's time on any other block, but nobody would try that on something that is not lit.
     */
    static Component click(ServerPlayer player, CoreBlockEntity core, Machine m, int slot) {
        ItemStack held = player.containerMenu.getCarried();
        var tool = tool(held);
        if (tool == null || (m.area == null ? slot != 0 : slot == 0 || !m.area.holds(slot - 1))) return message("invalid");
        var level = Machine.level(player.serverLevel());
        BlockPos pos = m.area == null ? m.pos : m.pos.offset(Area.spot(slot - 1));
        if (!m.loaded(level) || !level.areEntitiesLoaded(ChunkPos.asLong(pos))) return message("still_loading");
        if (ClickBoost.takes(level, m, pos, held)) return ClickBoost.click(player, core, m, slot, 0, true);
        if (m.area != null && !aims(tool, level, m, pos)) return message("time_never");
        Component refusal;
        played = core;
        try {
            refusal = tool.use(level, pos, on(tool, level, pos), player, held);
        } finally {
            played = null;
        }
        if (refusal != null || !(on(tool, level, pos) instanceof Entity now)) return refusal;
        return message("time_on", tool.item().getDescription(), tool.speed(now), Math.ceilDiv(tool.left(now), 20));
    }
    /** Whether that is what comes of a click when all went well. */
    static boolean went(Component message) { return message.getContents() instanceof TranslatableContents text && text.getKey().equals("message.appliedworkshops.time_on"); }

    /** Of a multiblock that is the one that does the work, as with surges. */
    private static boolean aims(Tool tool, ServerLevel level, Machine m, BlockPos pos) {
        return tool.works(level, pos) && (level.getBlockEntity(pos) == null || pos.equals(SoulBoost.worker(level, m, pos)));
    }
    /** For whoever has got one of them in his hand: the blocks of an installation that he can use it on. */
    static void aims(CompoundTag data, ServerLevel level, Machine m, ItemStack held) {
        var tool = tool(held);
        if (tool == null || !m.loaded(level)) return;
        data.putIntArray("timed", BlockPos.betweenClosedStream(m.box()).filter(pos -> aims(tool, level, m, pos)).mapToInt(pos -> Area.place(pos.subtract(m.pos))).toArray());
    }

    /** All that goes on in the rooms. Seldom anything does, and that is found out faster than by looking for it at every machine. */
    static List<? extends Entity> running(ServerLevel level) {
        return TOOLS.isEmpty() ? List.of() : level.getEntities(EntityTypeTest.forClass(Entity.class), TimeBoost::is);
    }
    /** What the screen needs to know about it. It counts down by itself, or this would be another page every second. */
    static void describe(CompoundTag entry, ServerLevel level, Machine m, List<? extends Entity> running) {
        var list = new ListTag();
        for (var entity : running) {
            BlockPos at = entity.blockPosition();
            if (!m.box().isInside(at) || list.size() == NAMED) continue;
            var tool = tool(entity);
            var one = new CompoundTag();
            one.putInt("at", Area.place(at.subtract(m.pos)));
            one.putInt("item", Item.getId(tool.item()));
            one.putInt("speed", tool.speed(entity));
            one.putLong("until", level.getGameTime() + tool.left(entity));
            if (m.area != null) one.putString("name", Component.Serializer.toJson(AppliedWorkshops.name(level.getBlockState(at)), level.registryAccess()));
            list.add(one);
        }
        if (!list.isEmpty()) entry.put("times", list);
    }

    /** The machine has gone. Its place may go to sleep right now, and that should not be left for whoever gets it next. */
    static void end(ServerLevel level, BoundingBox box) {
        if (!TOOLS.isEmpty()) level.getEntities((Entity) null, AABB.of(box), TimeBoost::is).forEach(Entity::discard);
    }
}
