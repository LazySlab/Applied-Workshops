package dev.appliedworkshops;
import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.parts.IPartHost;
import appeng.parts.reporting.AbstractDisplayPart;
import appeng.parts.reporting.AbstractMonitorPart;
import com.google.common.collect.MapMaker;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/**
 * Marks a box of blocks to store, and puts a stored installation down somewhere else. Both are kept on the item, so
 * the client can draw them, and neither cares where the core is: the machines often stand in another dimension than
 * the core that takes them. No block is moved in here.
 */
final class AreaTool extends Item {
    static final int REACH = 64;
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, AppliedWorkshops.ID);
    static final Supplier<AreaTool> ITEM = ITEMS.register("selection_tool", AreaTool::new);
    private static final Codec<List<BlockPos>> BLOCKS =
            Codec.LONG_STREAM.xmap(all -> all.mapToObj(BlockPos::of).toList(), all -> all.stream().mapToLong(BlockPos::asLong));
    static final Note<Frame> FRAME = new Note<>("frame", Frame.CODEC);
    static final Note<Placing> PLACING = new Note<>("placing", Placing.CODEC);
    private static final Map<Player, Pace> PACE = new WeakHashMap<>();
    /** How many clicks can be taken back. */
    private static final int STEPS = 32;

    /** Something that is written on the item. The overlay asks for it in every frame, so it is only read once for as long as the same tag is there. */
    record Note<T>(String name, Codec<T> codec) {
        /** By identity: whoever writes another one puts another tag there. */
        private static final Map<Tag, Optional<?>> READ = new MapMaker().weakKeys().makeMap();

        @SuppressWarnings("unchecked")
        @Nullable T get(ItemStack tool) {
            Tag tag = tool.getTag() == null ? null : tool.getTag().get(name);
            return tag == null ? null : (T) READ.computeIfAbsent(tag, any -> codec.parse(NbtOps.INSTANCE, any).result()).orElse(null);
        }
        void set(ItemStack tool, T now) {
            Tag tag = codec.encodeStart(NbtOps.INSTANCE, now).getOrThrow(false, any -> {});
            tool.getOrCreateTag().put(name, tag);
            READ.put(tag, Optional.of(now));
        }
        boolean remove(ItemStack tool) {
            boolean there = tool.getTag() != null && tool.getTag().contains(name);
            tool.removeTagKey(name);
            return there;
        }
    }

    /**
     * When a box may be looked through again. The largest ones take a while, so they get a fiftieth of the server's time at most, and hardly any
     * as long as what was seen in passing is still the same.
     */
    record Pace(int soon, int late, int seen) {
        boolean due(int now, int seen) { return now >= (seen == this.seen ? late : soon); }

        /** A structure takes a moment to notice that its last block has come, so after any change it is looked at twice. */
        static Pace after(@Nullable Pace last, int now, int took, int seen) {
            return new Pace(now + took, now + (last != null && last.seen == seen ? Math.min(20 * took, 1200) : took), seen);
        }
    }

    /**
     * The marked box and the server's last word on it, which stays as it is while nobody is there to look again.
     * And what was marked before each of the clicks that made it, oldest first.
     */
    record Frame(Selection selection, AreaRules.Verdict verdict, List<Selection> past) {
        static final Codec<Frame> CODEC = RecordCodecBuilder.create(i -> i.group(
                Selection.CODEC.fieldOf("selection").forGetter(Frame::selection),
                Codec.INT.fieldOf("bays").forGetter(f -> f.verdict.bays()),
                BLOCKS.fieldOf("machines").forGetter(f -> f.verdict.machines()),
                BLOCKS.fieldOf("bad").forGetter(f -> f.verdict.bad()),
                ExtraCodecs.FLAT_COMPONENT.optionalFieldOf("reason").forGetter(f -> Optional.ofNullable(f.verdict.reason())),
                Selection.CODEC.listOf().optionalFieldOf("past", List.of()).forGetter(Frame::past))
                .apply(i, (selection, bays, machines, bad, reason, past) ->
                        new Frame(selection, new AreaRules.Verdict(bays, machines, bad, reason.orElse(null)), past)));

        Frame(Selection selection, AreaRules.Verdict verdict) { this(selection, verdict, List.of()); }

        Frame with(AreaRules.Verdict now) { return new Frame(selection, now, past); }

        /** A click that changes nothing is not one to take back. */
        Frame grown(Selection next, AreaRules.Verdict now) {
            if (next.equals(selection)) return with(now);
            return new Frame(next, now, Stream.concat(past.stream().skip(Math.max(0, past.size() + 1 - STEPS)), Stream.of(selection)).toList());
        }

        /** Whether this workshop has some of the same already, or had, if there is nothing in it now. Nothing is loaded just to look, so far away it never seems so. */
        boolean joins(Workshop w, MinecraftServer server) {
            ServerLevel level = server.getLevel(selection.dimension());
            if (level == null || !Awake.there(level, selection.box())) return false;
            var kinds = verdict.machines().stream().map(pos -> level.getBlockState(pos).getBlock().asItem()).collect(Collectors.toSet());
            kinds.add(AreaMover.icon(level, selection, verdict.machines()).getItem());
            return (w.machines.isEmpty() ? Stream.of(w.namesake) : w.machines.stream().map(m -> m.icon.getItem())).anyMatch(kind -> kind != Items.AIR && kinds.contains(kind));
        }
    }

    /** A stored installation about to get a new place. Until then it stays where it is; this only names it. */
    record Placing(UUID room, UUID set, Vec3i size) {
        static final Codec<Placing> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("room").forGetter(Placing::room),
                UUIDUtil.CODEC.fieldOf("set").forGetter(Placing::set),
                Vec3i.CODEC.fieldOf("size").forGetter(Placing::size)).apply(i, Placing::new));
    }

    /** Lets the client show a box going into the core or coming out of it. */
    record Moved(BoundingBox box, BlockPos core, boolean stored) {
        static Moved read(FriendlyByteBuf b) { return new Moved(BoundingBox.fromCorners(b.readBlockPos(), b.readBlockPos()), b.readBlockPos(), b.readBoolean()); }
        void write(FriendlyByteBuf b) { b.writeBlockPos(AreaRules.min(box)).writeBlockPos(AreaRules.max(box)).writeBlockPos(core).writeBoolean(stored); }
    }

    private AreaTool() { super(new Properties().stacksTo(1)); }

    static void register(IEventBus bus) {
        ITEMS.register(bus);
        // Ahead of the block's own screen, the other hand and the many mods that listen for the same click.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, AreaTool::clicked);
    }

    private static void clicked(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof AreaTool)) return;
        Player player = event.getEntity();
        boolean core = event.getLevel().getBlockState(event.getPos()).is(AppliedWorkshops.CORE.get());
        // The core opens its screen, which offers to store what is marked. And he may need something from the network first.
        if (!player.isSecondaryUseActive() && (core || terminal(event.getLevel(), event.getHitVec()))) return;
        if (player instanceof ServerPlayer server) use(server, event.getItemStack(), event.getHitVec());
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
    }

    private static boolean terminal(Level level, BlockHitResult hit) {
        return level.getBlockEntity(hit.getBlockPos()) instanceof IPartHost host
                && (host.selectPartWorld(hit.getLocation()).part instanceof AbstractDisplayPart part) && !(part instanceof AbstractMonitorPart);
    }

    /** Everything out of the player's normal reach arrives here. */
    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack tool = player.getItemInHand(hand);
        var hit = aim(player);
        if (hit == null && !player.isSecondaryUseActive()) return InteractionResultHolder.pass(tool);
        if (player instanceof ServerPlayer server) use(server, tool, hit);
        return InteractionResultHolder.sidedSuccess(tool, level.isClientSide);
    }

    static @Nullable BlockHitResult aim(Player player) {
        return player.pick(REACH, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    private static void use(ServerPlayer player, ItemStack tool, @Nullable BlockHitResult hit) {
        if (player.getCooldowns().isOnCooldown(tool.getItem())) return;
        if (player.isSecondaryUseActive()) {
            boolean placing = PLACING.remove(tool);
            if (placing) player.getCooldowns().addCooldown(ITEM.get(), 10); // A button still held down must not go on with what is marked.
            if (placing || undo(player, tool)) sound(player, SoundEvents.AMETHYST_BLOCK_HIT, 0.7F);
            return;
        }
        Placing placing = PLACING.get(tool);
        if (placing != null) {
            ServerLevel level = player.serverLevel();
            BlockPos corner = corner(level, hit, placing.size); // Where he points now, however long it takes.
            Errand.run(player, () -> place(player, placing, level, corner), refusal -> {
                if (refusal != null) player.displayClientMessage(refusal, true);
                else player.getCooldowns().addCooldown(ITEM.get(), 10); // A button still held down must not mark what was just placed.
            });
            return;
        }
        Component refusal = mark(player, tool, hit.getBlockPos());
        if (refusal != null) player.displayClientMessage(refusal, true);
        else sound(player, SoundEvents.AMETHYST_BLOCK_HIT, 1.2F);
    }

    private static void sound(ServerPlayer player, SoundEvent sound, float pitch) {
        player.playNotifySound(sound, SoundSource.PLAYERS, 0.7F, pitch);
    }

    /** Grows the box around one more block, together with the structure it belongs to. A refusal leaves the box alone. */
    static @Nullable Component mark(ServerPlayer player, ItemStack tool, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (level.getBlockState(pos).is(AppliedWorkshops.CORE.get())) return message("area_core");
        Frame frame = frame(tool);
        Selection marked = frame == null ? null : frame.selection;
        if (marked != null && marked.dimension() != level.dimension()) return message("area_elsewhere", AppliedWorkshops.dimension(marked.dimension().location()));
        Selection found = Structures.at(level, pos);
        if (marked != null) {
            // The first block names an installation, unless it turns out to be the floor under the machine.
            boolean floor = level.getBlockEntity(marked.main()) == null && level.getBlockEntity(found.main()) != null;
            found = new Selection(level.dimension(), BoundingBox.encapsulatingBoxes(List.of(marked.box(), found.box())).orElseThrow(),
                    floor ? found.main() : marked.main());
        }
        if (!valid(found)) return message("area_large", Area.MAX_EDGE);
        var now = AreaRules.check(level, found, player);
        FRAME.set(tool, frame == null ? new Frame(found, now) : frame.grown(found, now));
        return null;
    }

    /** Back to what was marked before the last click. Before the first one, that was nothing. */
    private static boolean undo(ServerPlayer player, ItemStack tool) {
        Frame frame = frame(tool);
        if (frame == null || frame.past.isEmpty()) return FRAME.remove(tool);
        Selection before = frame.past.get(frame.past.size() - 1);
        FRAME.set(tool, new Frame(before, frame.verdict.within(before.box()), List.copyOf(frame.past.subList(0, frame.past.size() - 1))));
        refresh(player, tool); // Unless nobody is there: then what was known about the larger box has to do.
        return true;
    }

    private static boolean valid(Selection selection) {
        Vec3i size = Selection.size(selection.box());
        for (var axis : Direction.Axis.VALUES) if (size.get(axis) < 1 || size.get(axis) > Area.MAX_EDGE) return false;
        return selection.box().isInside(selection.main());
    }

    /** Creative clients can hand over any item they like, so a box is measured before anybody walks through it. */
    static @Nullable Frame frame(ItemStack tool) {
        Frame frame = FRAME.get(tool);
        return frame != null && valid(frame.selection) && frame.past.size() <= STEPS && frame.past.stream().allMatch(AreaTool::valid) ? frame : null;
    }

    /** The tool in hand comes first, then the other hand and the rest of the inventory. */
    private static int find(Player player, Predicate<ItemStack> wanted) {
        Inventory bag = player.getInventory();
        for (int slot : new int[] {bag.selected, Inventory.SLOT_OFFHAND}) if (wanted.test(bag.getItem(slot))) return slot;
        for (int slot = 0; slot < bag.items.size(); slot++) if (wanted.test(bag.getItem(slot))) return slot;
        return -1;
    }
    static boolean carried(Player player) { return find(player, stack -> stack.getItem() instanceof AreaTool) >= 0; }
    /** What the core is about: the box of the tool in his hand. He may carry others, each with a box of its own, and could not tell which one of them is meant. */
    static @Nullable Frame marked(Player player) { return frame(player.getMainHandItem()); }
    static @Nullable Selection selection(Player player) {
        Frame frame = marked(player);
        return frame == null ? null : frame.selection;
    }
    /** Whoever opens a core with something marked is about to store it. By the time he clicks, its place can be ready. */
    static void rouse(ServerPlayer player) {
        Selection marked = selection(player);
        if (marked == null) return;
        ServerLevel level = player.server.getLevel(marked.dimension());
        if (AreaRules.nowhere(level, marked.box()) == null) Awake.running(level, marked.box());
    }

    @Override public void inventoryTick(ItemStack tool, Level level, Entity holder, int slot, boolean selected) {
        if (!(holder instanceof ServerPlayer player) || player.tickCount % 20 != 0 || player.getMainHandItem() != tool && player.getOffhandItem() != tool) return;
        Pace last = PACE.get(player);
        // Whoever has just opened a core is about to store it, and wants to know right away.
        int now = player.tickCount, seen = 31 * blocks(player.server, frame(tool)) + player.containerMenu.containerId;
        if (last != null && !last.due(now, seen)) return;
        long start = System.nanoTime();
        refresh(player, tool);
        PACE.put(player, Pace.after(last, now, (int) ((System.nanoTime() - start) / 1_000_000), seen));
    }

    /** Tells one set of blocks from another, including those around it. Furnaces that go out are still the same furnaces. */
    private static int blocks(MinecraftServer server, @Nullable Frame frame) {
        if (frame == null) return 0;
        var level = server.getLevel(frame.selection.dimension());
        var box = frame.selection.box().inflatedBy(1);
        int sum = frame.selection.hashCode();
        if (level != null && Awake.there(level, box)) for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
            sum = 31 * sum + level.getBlockState(pos).getBlock().hashCode();
        }
        return sum;
    }

    /** Blocks change after they were marked. Nothing is loaded just to look: far away the last answer stands until it is stored. */
    static void refresh(ServerPlayer player, ItemStack tool) {
        Placing placing = PLACING.get(tool);
        if (placing != null && waiting(player, placing) == null) PLACING.remove(tool);
        Frame frame = frame(tool);
        ServerLevel level = frame == null ? null : player.server.getLevel(frame.selection.dimension());
        // Waiting for it would hold up everybody, and give him back this box if he marks another one meanwhile.
        if (level == null || !Awake.there(level, frame.selection.box())) return;
        var now = frame.with(AreaRules.check(level, frame.selection, player));
        if (!now.equals(frame)) FRAME.set(tool, now);
    }

    /**
     * Stores what this player has marked: all of it as one installation, or each machine in it for itself. By now the tool may be anywhere on him,
     * even on the mouse. Null is success. When the bays run out half way, the message tells how many machines had to stay.
     */
    static @Nullable Component store(CoreBlockEntity core, Workshop w, ServerPlayer player, @Nullable Selection marked, boolean each) {
        Predicate<ItemStack> same = stack -> (Object) frame(stack) instanceof Frame frame && frame.selection.equals(marked);
        int slot = find(player, same);
        ItemStack tool = slot < 0 ? player.containerMenu.getCarried() : player.getInventory().getItem(slot);
        if (!same.test(tool)) return message("changed");
        Frame frame = frame(tool);
        Component error = each ? AreaMover.storeEach(core, w, frame.selection, player) : AreaMover.store(core, w, frame.selection, player);
        if (error != null) {
            if (!Awake.waits(error)) refresh(player, tool);
            return error;
        }
        core.changed();
        // The place is loaded now, so this counts what really had to stay.
        var rest = each ? AreaRules.check(player.server.getLevel(frame.selection.dimension()), frame.selection, player) : null;
        if (each && !rest.machines().isEmpty()) {
            FRAME.set(tool, frame.with(rest));
            return message(core.room().used() >= core.room().capacity() ? "area_full" : "area_left", rest.machines().size());
        }
        FRAME.remove(tool);
        if (!each) moved(player, core, frame.selection.dimension(), frame.selection.box(), true);
        return null;
    }

    static @Nullable Component putBack(CoreBlockEntity core, Workshop w, Machine set, ServerPlayer player) {
        Component error = AreaMover.putBack(core, w, set, player);
        if (error != null) return error;
        moved(player, core, set.area.home().dimension(), box(set.area.home().pos(), set.area.size()), false);
        return null;
    }

    /** From now on the tool shows where the installation would stand, until it is put down or called off. What was marked waits. */
    static @Nullable Component carry(Room room, Machine set, ServerPlayer player) {
        int slot = find(player, stack -> stack.getItem() instanceof AreaTool);
        if (slot < 0) return message("invalid");
        Inventory bag = player.getInventory();
        ItemStack tool = bag.getItem(slot);
        PLACING.set(tool, new Placing(room.id, set.id, set.area.size()));
        if (!Inventory.isHotbarSlot(slot)) {
            int hand = bag.getSuitableHotbarSlot();
            bag.setItem(slot, bag.getItem(hand));
            bag.setItem(hand, tool);
            slot = hand;
        }
        bag.selected = slot;
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
        if (player.containerMenu instanceof CoreMenu) player.closeContainer();
        return null;
    }

    /** The workshop that still holds the installation, or null if it is gone. */
    private static @Nullable Workshop waiting(ServerPlayer player, Placing placing) {
        Room room = RoomStore.get(player.serverLevel()).byId(placing.room);
        if (room == null || room.core == null) return null;
        return room.workshops.stream().filter(w -> set(w, placing.set) != null).findFirst().orElse(null);
    }
    static @Nullable Machine set(Workshop w, @Nullable UUID id) {
        return w.machines.stream().filter(m -> m.area != null && m.id.equals(id)).findFirst().orElse(null);
    }

    private static @Nullable Component place(ServerPlayer player, Placing placing, ServerLevel level, BlockPos corner) {
        int slot = find(player, stack -> placing.equals(PLACING.get(stack)));
        if (slot < 0 || player.level() != level) return null; // Called off while it had to wait.
        ItemStack tool = player.getInventory().getItem(slot);
        Workshop w = waiting(player, placing);
        if (w == null) {
            PLACING.remove(tool);
            return message("machine_gone");
        }
        Machine set = set(w, placing.set);
        Room room = RoomStore.get(player.serverLevel()).byId(placing.room);
        ServerLevel home = player.server.getLevel(room.core.dimension());
        // Loads the core if its player has left it alone, as they do when it stands in a compact machine.
        if (home == null || !(home.getBlockEntity(room.core.pos()) instanceof CoreBlockEntity core) || core.room() != room) return message("invalid_binding");
        Component error = AreaMover.place(core, w, set, player, corner);
        if (error != null) return error;
        PLACING.remove(tool);
        core.changed();
        moved(player, core, level.dimension(), box(corner, set.area.size()), false);
        return null;
    }

    /** Lowest corner of a box standing against the side that was hit, centred on it. Both sides of the game have to agree on this. */
    static BlockPos corner(BlockGetter level, BlockHitResult hit, Vec3i size) {
        // As with any block: grass is not something to build against, but gives way. Where it is tall, the ground is one further down.
        BlockState aimed = level.getBlockState(hit.getBlockPos());
        boolean soft = Blueprint.yields(aimed);
        Direction out = soft ? Direction.UP : hit.getDirection();
        BlockPos start = !soft ? hit.getBlockPos().relative(out) : Blueprint.upper(aimed) ? hit.getBlockPos().below() : hit.getBlockPos();
        return start.offset(back(out.getStepX(), size.getX(), (size.getX() - 1) / 2),
                back(out.getStepY(), size.getY(), 0), back(out.getStepZ(), size.getZ(), (size.getZ() - 1) / 2));
    }
    private static int back(int step, int size, int half) { return step > 0 ? 0 : step < 0 ? 1 - size : -half; }

    static BoundingBox box(BlockPos corner, Vec3i size) { return BoundingBox.fromCorners(corner, corner.offset(size).offset(-1, -1, -1)); }

    /** Whoever looks that way gets to see it fly. What was put down is out there, so the core's screen makes way for that. */
    private static void moved(ServerPlayer player, CoreBlockEntity core, ResourceKey<Level> dimension, BoundingBox box, boolean stored) {
        sound(player, stored ? SoundEvents.BEACON_DEACTIVATE : SoundEvents.BEACON_ACTIVATE, 1.6F);
        Vec3 there = AABB.of(box).getCenter().subtract(player.getEyePosition());
        if (core.getLevel() == player.level() && player.level().dimension() == dimension && there.length() < 64
                && player.getLookAngle().dot(there.normalize()) > 0.6) {
            CoreMenu.sendToPlayer(player, new Moved(box, core.getBlockPos(), stored));
            if (!stored && player.containerMenu instanceof CoreMenu) player.closeContainer();
        }
        if (!stored && !(player.containerMenu instanceof CoreMenu)) player.displayClientMessage(message("set_placed"), true);
    }

    /** What is marked is looked at again every second, which must not make the hand bob. */
    @Override public boolean shouldCauseReequipAnimation(ItemStack old, ItemStack now, boolean slotChanged) {
        return slotChanged || !now.is(old.getItem());
    }

    @Override public void appendHoverText(ItemStack tool, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("gui.appliedworkshops.tool_mark").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("gui.appliedworkshops.tool_clear").withStyle(ChatFormatting.GRAY));
        Frame frame = frame(tool);
        if (frame == null) return;
        Vec3i size = Selection.size(frame.selection.box());
        lines.add(Component.translatable("gui.appliedworkshops.tool_marked", size.getX(), size.getY(), size.getZ(),
                AppliedWorkshops.dimension(frame.selection.dimension().location())).withStyle(ChatFormatting.AQUA));
    }
}
