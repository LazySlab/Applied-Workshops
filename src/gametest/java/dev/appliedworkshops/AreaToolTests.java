package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import dev.appliedworkshops.CoreMenu.Tab;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class AreaToolTests {
    /** A player with the tool in hand, clicking the way the network handler would. */
    private static final class Rig {
        final AssetTests.Rig room;
        final GameTestHelper h;
        final ItemStack tool = new ItemStack(AreaTool.ITEM.get());

        Rig(GameTestHelper h) {
            this.h = h;
            room = new AssetTests.Rig(h);
            room.owner.setItemInHand(InteractionHand.MAIN_HAND, tool);
        }
        BlockPos put(int x, int y, int z, BlockState state) {
            BlockPos pos = h.absolutePos(new BlockPos(x, y, z));
            room.level.setBlockAndUpdate(pos, state);
            return pos;
        }
        InteractionResult click(BlockPos pos) {
            return room.owner.gameMode.useItemOn(room.owner, room.level, tool, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        }
        void clickFar(BlockPos pos) {
            room.owner.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
            h.assertTrue(!room.owner.canInteractWithBlock(pos, 0), "Not out of reach: " + pos);
            room.owner.gameMode.useItem(room.owner, room.level, tool, InteractionHand.MAIN_HAND);
        }
        /** Wherever he points. */
        void sneak() {
            room.owner.setShiftKeyDown(true);
            click(room.top.below(2));
            room.owner.setShiftKeyDown(false);
        }
        Selection marked() {
            var frame = AreaTool.frame(tool);
            return frame == null ? null : frame.selection();
        }
        void expect(BlockPos main, BlockPos... corners) {
            var wanted = new Selection(room.level.dimension(), BoundingBox.encapsulatingPositions(List.of(corners)).orElseThrow(), main);
            h.assertTrue(wanted.equals(marked()), "Marked " + marked() + " instead of " + wanted);
        }
        CompoundTag page(Tab tab, int page) { return CoreSnapshot.capture(room.core, room.owner, tab, room.shop.id, page, 0); }
    }

    @GameTest(template = "empty")
    public static void everyClickGrowsTheBox(GameTestHelper h) {
        var r = new Rig(h);
        r.put(3, 2, 3, Blocks.STONE.defaultBlockState());
        BlockPos lever = r.put(3, 3, 3, Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR));
        BlockPos furnace = r.put(4, 2, 5, Blocks.FURNACE.defaultBlockState()), far = r.put(12, 6, 14, Blocks.BARREL.defaultBlockState());
        h.assertTrue(r.click(lever).consumesAction() && !r.room.level.getBlockState(lever).getValue(LeverBlock.POWERED),
                "The click went through to the block");
        r.expect(lever, lever);
        r.click(furnace);
        r.expect(furnace, lever, furnace); // A lever does not run anything, so the first machine names the box.
        r.clickFar(far);
        r.expect(furnace, lever, furnace, far);
        r.click(furnace);
        r.expect(furnace, lever, furnace, far);
        r.room.room.visit(r.room.owner).tab = Tab.SUPPLIES;
        r.room.owner.tickCount += 20;
        r.room.menu().broadcastChanges();
        h.assertTrue(r.room.menu().view.getString("tab").equals(Tab.PATTERNS.name()), "The button for the box is on another page");
        r.sneak(); // The last click has changed nothing, so it is not one to take back.
        r.expect(furnace, lever, furnace);
        r.sneak();
        r.expect(lever, lever);
        r.sneak();
        h.assertTrue(r.marked() == null && !r.tool.has(AreaTool.FRAME.get()), "Something is left of the first click");
        h.succeed();
    }

    /** Between two clicks the box is looked at every second, and blocks come and go. That must not cost the way back, nor bring back what was seen then. */
    @GameTest(template = "empty")
    public static void aClickTakenBackLooksAgain(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos[] both = fill(r);
        BlockPos furnace = both[0], chest = both[1], rock = r.put(4, 3, 5, Blocks.BEDROCK.defaultBlockState());
        for (BlockPos pos : List.of(furnace, chest, rock)) r.click(pos);
        r.room.level.setBlockAndUpdate(chest, Blocks.BEDROCK.defaultBlockState());
        AreaTool.refresh(r.room.owner, r.tool);
        h.assertTrue(Set.copyOf(AreaTool.frame(r.tool).verdict().bad()).equals(Set.of(chest, rock)), "Bedrock not pointed out: " + AreaTool.frame(r.tool));
        r.sneak();
        r.expect(furnace, both);
        h.assertTrue(AreaTool.frame(r.tool).verdict().bad().equals(List.of(chest)), "Shows the box as it was: " + AreaTool.frame(r.tool));
        r.sneak();
        r.expect(furnace, furnace);
        h.assertTrue(AreaTool.frame(r.tool).verdict().equals(new AreaRules.Verdict(1, List.of(furnace), List.of(), null)), "Still counts what is outside: " + AreaTool.frame(r.tool));
        h.succeed();
    }

    /** Whoever holds the tool sees what has been built or taken away there since, within a second. */
    @GameTest(template = "empty")
    public static void theBoxIsWatched(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos[] both = fill(r);
        for (BlockPos pos : both) r.click(pos);
        int[] time = {0};
        Runnable second = () -> {
            r.room.owner.tickCount = time[0] += 20;
            r.tool.inventoryTick(r.room.level, r.room.owner, r.room.owner.getInventory().selected, true);
        };
        second.run();
        h.assertTrue(AreaTool.frame(r.tool).verdict().bad().isEmpty(), "Nothing is wrong yet: " + AreaTool.frame(r.tool));
        for (int i = 0; i < 3; i++) second.run();
        r.room.level.setBlockAndUpdate(both[1], Blocks.BEDROCK.defaultBlockState());
        second.run();
        h.assertTrue(AreaTool.frame(r.tool).verdict().bad().equals(List.of(both[1])), "Bedrock not pointed out: " + AreaTool.frame(r.tool));
        r.room.level.setBlockAndUpdate(both[1], Blocks.CHEST.defaultBlockState());
        second.run();
        h.assertTrue(AreaTool.frame(r.tool).verdict().bad().isEmpty(), "It is gone again: " + AreaTool.frame(r.tool));
        h.succeed();
    }

    /** It takes a fifth of a second to look through the largest box. As long as nothing is built there, that is once a minute, but any change is looked at twice. */
    @GameTest(template = "empty")
    public static void largeBoxesAreSeldomWatched(GameTestHelper h) {
        var first = AreaTool.Pace.after(null, 0, 200, 1);
        h.assertTrue(!first.due(180, 1) && first.due(200, 1), "Twice, but not at once: " + first);
        var second = AreaTool.Pace.after(first, 200, 200, 1);
        h.assertTrue(!second.due(1380, 1) && second.due(1400, 1), "Nothing has changed: " + second);
        h.assertTrue(!second.due(380, 2) && second.due(400, 2), "Something has: " + second);
        var third = AreaTool.Pace.after(second, 400, 200, 2);
        h.assertTrue(third.due(600, 2) && !AreaTool.Pace.after(third, 600, 200, 2).due(1780, 2), "The second look: " + third);
        h.assertTrue(AreaTool.Pace.after(AreaTool.Pace.after(null, 0, 1, 1), 20, 1, 1).due(40, 1), "Small ones as ever");
        h.succeed();
    }

    /** Nobody clicks that often, but the item must not grow without end. */
    @GameTest(template = "empty")
    public static void theWayBackHasAnEnd(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = r.room.top;
        var boxes = new ArrayList<Selection>();
        for (int i = 0; i < 40; i++) {
            h.assertTrue(AreaTool.mark(r.room.owner, r.tool, at) == null, "Refused click " + i);
            boxes.add(r.marked());
            at = at.relative(Direction.Axis.VALUES[i % 3], 1);
        }
        copies(h, r.tool);
        for (int i = 38; i >= 7; i--) {
            r.sneak();
            h.assertTrue(boxes.get(i).equals(r.marked()), "Back at " + r.marked() + " instead of " + boxes.get(i));
        }
        r.sneak();
        h.assertTrue(!r.tool.has(AreaTool.FRAME.get()), "Remembers more than 32 clicks");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void refusedClicksLeaveTheBoxAlone(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos furnace = r.put(4, 2, 5, Blocks.FURNACE.defaultBlockState());
        BlockPos core = r.room.core.getBlockPos();
        r.click(furnace);
        h.assertTrue(message("area_core").equals(AreaTool.mark(r.room.owner, r.tool, core)), "The core got marked");
        r.click(core); // Opens the core.
        r.expect(furnace, furnace);
        // Eighteen blocks are the limit on every axis, whichever way the box grows.
        for (var axis : Direction.Axis.VALUES) {
            for (int step : new int[] {-1, 1}) {
                BlockPos end = furnace.relative(axis, 17 * step);
                var wide = new Selection(r.room.level.dimension(), BoundingBox.fromCorners(end, furnace.relative(axis, step)), end);
                r.tool.set(AreaTool.FRAME.get(), new AreaTool.Frame(wide, new AreaRules.Verdict(1, List.of(), List.of(), null)));
                h.assertTrue(AreaTool.mark(r.room.owner, r.tool, furnace) == null, "18 blocks refused along " + axis);
                BoundingBox full = r.marked().box();
                h.assertTrue(full.equals(BoundingBox.fromCorners(end, furnace)), "Wrong box " + full);
                BlockPos beyond = furnace.relative(axis, -step);
                h.assertTrue(message("area_large", 18).equals(AreaTool.mark(r.room.owner, r.tool, beyond)) && r.marked().box().equals(full),
                        "19 blocks accepted along " + axis);
            }
        }
        h.succeed();
    }

    /** Machines are marked in one dimension and stored from a core in another, often long after their chunks are gone. */
    @GameTest(template = "empty")
    public static void theBoxWaitsInAnotherDimension(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos furnace = r.put(4, 2, 5, Blocks.FURNACE.defaultBlockState()), away = new BlockPos(100000, 64, 100000);
        var there = new Selection(Machine.ROOMS, BoundingBox.fromCorners(away, away.offset(2, 2, 2)), away);
        var frame = new AreaTool.Frame(there, new AreaRules.Verdict(4, List.of(away), List.of(), null));
        r.tool.set(AreaTool.FRAME.get(), frame);
        r.click(furnace);
        h.assertTrue(r.tool.get(AreaTool.FRAME.get()) == frame, "A click here changed the box there");
        AreaTool.refresh(r.room.owner, r.tool);
        h.assertTrue(r.tool.get(AreaTool.FRAME.get()) == frame && !r.room.storage.hasChunk(away.getX() >> 4, away.getZ() >> 4),
                "Looked again although nobody is there");
        h.assertTrue(there.equals(AreaTool.selection(r.room.owner)), "The core does not see a box in another dimension");
        h.succeed();
    }

    /** Opening a core has the place fetched that is marked in his hand. Until that is there, nobody is made to wait just for a look at it. */
    @GameTest(template = "empty")
    public static void nobodyWaitsForALook(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos away = new BlockPos(-100000, 64, 100000), rock = away.above(3);
        ChunkPos at = new ChunkPos(away);
        var before = new Selection(r.room.level.dimension(), new BoundingBox(away), away);
        var frame = new AreaTool.Frame(new Selection(before.dimension(), BoundingBox.fromCorners(away, rock), away),
                new AreaRules.Verdict(2, List.of(away, away.above()), List.of(rock), message("unbreakable", Blocks.BEDROCK.getName())), List.of(before));
        r.tool.set(AreaTool.FRAME.get(), frame);
        var chunks = r.room.level.getChunkSource();
        for (var hand : List.of(InteractionHand.OFF_HAND, InteractionHand.MAIN_HAND)) {
            r.room.owner.getInventory().clearContent();
            r.room.owner.setItemInHand(hand, r.tool);
            AreaTool.rouse(r.room.owner);
            chunks.pollTask();
            h.assertTrue(r.room.level.hasChunk(at.x, at.z) == (hand == InteractionHand.MAIN_HAND), "Fetched, or not, for the " + hand);
        }
        AreaTool.refresh(r.room.owner, r.tool);
        h.assertTrue(r.room.level.hasChunk(at.x, at.z) && chunks.getChunkNow(at.x, at.z) == null, "Waited for a place just to look at it");
        h.assertTrue(r.tool.get(AreaTool.FRAME.get()) == frame, "Looked at what is not there yet");
        r.sneak(); // What was known about the larger box has to do.
        h.assertTrue(new AreaTool.Frame(before, new AreaRules.Verdict(1, List.of(away), List.of(), null)).equals(AreaTool.frame(r.tool)), "Went back to " + AreaTool.frame(r.tool));
        h.assertTrue(chunks.getChunkNow(at.x, at.z) == null, "Waited for a place just to take back a click");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void marksSurviveSavingAndTheNetwork(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos pos = new BlockPos(-30000000, -64, 29999999);
        var selection = new Selection(Machine.ROOMS, BoundingBox.fromCorners(pos, pos.offset(6, 6, 6)), pos.offset(3, 0, 3));
        var past = List.of(new Selection(Machine.ROOMS, new BoundingBox(pos), pos), selection);
        for (Component reason : new Component[] {null, message("unbreakable", Blocks.BEDROCK.getName())}) {
            r.tool.set(AreaTool.FRAME.get(), new AreaTool.Frame(selection,
                    new AreaRules.Verdict(13, List.of(pos, pos.above()), reason == null ? List.of() : List.of(pos.east()), reason), past));
            copies(h, r.tool);
        }
        // Marked before there was a way back.
        var regs = r.room.level.registryAccess();
        var old = (CompoundTag) r.tool.save(regs);
        old.getCompound("components").getCompound("appliedworkshops:frame").remove("past");
        var frame = AreaTool.frame(ItemStack.parse(regs, old).orElseThrow());
        h.assertTrue(frame != null && frame.equals(new AreaTool.Frame(selection, AreaTool.frame(r.tool).verdict())), "An old tool reads as " + frame);
        r.tool.remove(AreaTool.FRAME.get());
        r.tool.set(AreaTool.PLACING.get(), new AreaTool.Placing(UUID.randomUUID(), UUID.randomUUID(), new Vec3i(7, 5, 3)));
        copies(h, r.tool);
        h.succeed();
    }

    private static void copies(GameTestHelper h, ItemStack tool) {
        var regs = h.getLevel().registryAccess();
        h.assertTrue(ItemStack.matches(tool, ItemStack.parse(regs, tool.save(regs)).orElseThrow()), "Changed by saving: " + tool.getComponents());
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), regs, ConnectionType.NEOFORGE);
        ItemStack.STREAM_CODEC.encode(buffer, tool);
        h.assertTrue(ItemStack.matches(tool, ItemStack.STREAM_CODEC.decode(buffer)) && !buffer.isReadable(), "Changed on the way: " + tool.getComponents());
    }

    /** A creative client decides for itself what is written on its items. */
    @GameTest(template = "empty")
    public static void forgedBoxesAreIgnored(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos zero = BlockPos.ZERO;
        var verdict = new AreaRules.Verdict(1, List.of(), List.of(), null);
        var pasts = new ArrayList<List<Selection>>();
        for (var forged : List.of(new Selection(r.room.level.dimension(), BoundingBox.fromCorners(zero, zero.offset(18, 0, 0)), zero),
                new Selection(r.room.level.dimension(), BoundingBox.infinite(), zero),
                new Selection(r.room.level.dimension(), new BoundingBox(zero), zero.above()))) {
            r.tool.set(AreaTool.FRAME.get(), new AreaTool.Frame(forged, verdict));
            h.assertTrue(AreaTool.frame(r.tool) == null && AreaTool.selection(r.room.owner) == null, "Accepted " + forged);
            AreaTool.refresh(r.room.owner, r.tool);
            r.room.denied(CoreActions.execute(r.room.owner, r.room.core, "area", r.room.shop.id, 0, 0, ""));
            pasts.add(List.of(forged));
        }
        var fine = new Selection(r.room.level.dimension(), new BoundingBox(r.room.top), r.room.top);
        pasts.add(Collections.nCopies(33, fine));
        for (var past : pasts) {
            r.tool.set(AreaTool.FRAME.get(), new AreaTool.Frame(fine, verdict, past));
            h.assertTrue(AreaTool.frame(r.tool) == null, "Accepted a past of " + past);
            r.sneak();
            h.assertTrue(!r.tool.has(AreaTool.FRAME.get()), "Went back to " + r.marked());
        }
        h.succeed();
    }

    /** What the player sees before the click has to be what the server builds. */
    @GameTest(template = "empty")
    public static void newPlaceStandsAgainstTheClickedSide(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos stone = r.put(8, 5, 8, Blocks.STONE.defaultBlockState()), grass = stone.above();
        int still = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (Vec3i size : List.of(new Vec3i(1, 1, 1), new Vec3i(7, 5, 3), new Vec3i(4, 2, 18))) {
            for (Direction side : Direction.values()) {
                var box = AreaTool.box(AreaTool.corner(r.room.level, new BlockHitResult(Vec3.atCenterOf(stone), side, stone, false), size), size);
                h.assertTrue(Selection.size(box).equals(size) && !box.isInside(stone) && box.isInside(stone.relative(side)), side + " of " + size + ": " + box);
                h.assertTrue(side.getAxis().isVertical() || box.minY() == stone.getY(), "Sunk into the floor at a wall: " + box);
            }
            for (Block weed : List.of(Blocks.SHORT_GRASS, Blocks.DANDELION, Blocks.PINK_PETALS, Blocks.TALL_GRASS, Blocks.SUNFLOWER)) {
                r.room.level.setBlock(grass, weed.defaultBlockState(), still);
                boolean tall = weed instanceof DoublePlantBlock;
                if (tall) r.room.level.setBlock(grass.above(), weed.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER), still);
                for (BlockPos aimed : tall ? List.of(grass, grass.above()) : List.of(grass)) {
                    var box = AreaTool.box(AreaTool.corner(r.room.level, new BlockHitResult(Vec3.atCenterOf(aimed), Direction.NORTH, aimed, false), size), size);
                    h.assertTrue(box.minY() == grass.getY() && box.isInside(grass), weed + " counted as a wall, or its upper half as the ground: " + box);
                }
            }
            r.room.level.setBlock(grass.above(), Blocks.AIR.defaultBlockState(), still);
        }
        h.succeed();
    }

    /** Only on paper, and far from where any test really stores one. */
    private static Machine set(AssetTests.Rig r) {
        var set = new Machine(UUID.randomUUID(), new BlockPos(-10_000_000, 64, -64 * sets++), Direction.NORTH, new ItemStack(Items.FURNACE),
                new Area(new Vec3i(3, 2, 3), 1, GlobalPos.of(r.level.dimension(), r.top.above(4)), new BlockPos(1, 0, 1)));
        r.shop.machines.add(set);
        return set;
    }
    private static int sets;

    /** What the core's screen gets to know about a box, and about an installation it already holds. */
    @GameTest(template = "empty")
    public static void theScreenIsTold(GameTestHelper h) {
        var r = new Rig(h);
        var regs = r.room.level.registryAccess();
        Inventory bag = r.room.owner.getInventory();
        bag.clearContent();
        h.assertTrue(!r.page(Tab.PATTERNS, 0).getBoolean("tool"), "Told of a tool that is not there");
        bag.setItem(bag.selected, r.tool);
        var page = r.page(Tab.PATTERNS, 0);
        h.assertTrue(page.getBoolean("tool") && !page.contains("area"), "An unused tool offers something: " + page);
        BlockPos corner = new BlockPos(100000, 64, 100000), main = corner.offset(1, 0, 2);
        for (Component reason : new Component[] {null, message("unbreakable", Blocks.BEDROCK.getName())}) {
            boolean here = reason == null;
            r.tool.set(AreaTool.FRAME.get(), new AreaTool.Frame(new Selection(here ? r.room.level.dimension() : Machine.ROOMS,
                    BoundingBox.fromCorners(corner, corner.offset(6, 4, 2)), main),
                    new AreaRules.Verdict(4, List.of(corner, main), here ? List.of() : List.of(corner), reason)));
            var wanted = new CompoundTag();
            wanted.putIntArray("size", new int[] {7, 5, 3});
            wanted.putInt("bays", 4);
            wanted.putInt("units", 2);
            wanted.putString("location", "100001, 64, 100002");
            if (!here) {
                wanted.putString("dimension", "appliedworkshops:rooms"); // The player is somewhere else.
                wanted.putString("reason", Component.Serializer.toJson(reason, regs));
            }
            page = r.page(Tab.PATTERNS, 0);
            h.assertTrue(wanted.equals(page.getCompound("area")), "Offers " + page.getCompound("area"));
        }

        r.room.barrel();
        r.room.upload();
        var set = set(r.room);
        Collections.swap(r.room.shop.machines, 0, 1);
        // On its own this one could be copied, but not out of an installation.
        r.room.storage.setBlockAndUpdate(set.pos, AEBlocks.INSCRIBER.block().defaultBlockState());
        var entry = r.page(Tab.PATTERNS, 0).getList("machines", 10).getCompound(0);
        var wanted = new CompoundTag();
        wanted.putIntArray("size", new int[] {3, 2, 3});
        wanted.putInt("bays", 1);
        wanted.putString("location", r.room.top.above(4).toShortString());
        h.assertTrue(wanted.equals(entry.getCompound("area")) && !entry.contains("copy"), "Shows " + entry);
        // Its sides are not the player's to set, so what they can set comes first.
        CompoundTag barrel = r.page(Tab.FACES, 0), last = r.page(Tab.FACES, 1);
        h.assertTrue(barrel.contains("state") && !barrel.contains("set") && barrel.getInt("last") == 1, "First sides: " + barrel);
        h.assertTrue(last.getBoolean("set") && !last.contains("state"), "Last sides: " + last);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void movingASetNeedsTheToolAndTheOwner(GameTestHelper h) {
        var r = new Rig(h);
        var owner = r.room.owner;
        Inventory bag = owner.getInventory();
        var set = set(r.room);
        String id = set.id.toString();
        // One block of a set must never leave on its own, and a set is not something to buy another one of.
        for (String op : List.of("withdraw", "clone")) r.room.denied(CoreActions.execute(owner, r.room.core, op, r.room.shop.id, 0, 1, id));
        bag.clearContent();
        r.room.denied(CoreActions.execute(owner, r.room.core, "relocate", r.room.shop.id, 0, 0, id));
        bag.setItem(0, new ItemStack(Items.STONE));
        bag.setItem(20, r.tool);
        BlockPos first = r.room.top, last = first.above();
        for (BlockPos pos : List.of(first, last)) AreaTool.mark(owner, r.tool, pos);
        r.room.ok(CoreActions.execute(owner, r.room.core, "relocate", r.room.shop.id, 0, 0, id));
        h.assertTrue(owner.getMainHandItem() == r.tool && bag.countItem(Items.STONE) == 1 && bag.countItem(r.tool.getItem()) == 1, "Tool not in hand");
        h.assertTrue(new AreaTool.Placing(r.room.room.id, set.id, set.area.size()).equals(r.tool.get(AreaTool.PLACING.get()))
                && AreaTool.frame(r.tool) != null, "Tool does not carry the set, or forgot what was marked");
        AreaTool.refresh(owner, r.tool);
        h.assertTrue(r.tool.has(AreaTool.PLACING.get()), "Forgot a set that is still there");
        for (int i = 0; i < 2; i++) r.sneak(); // Four ticks later a button that is still down counts as another click.
        h.assertTrue(!r.tool.has(AreaTool.PLACING.get()) && r.room.shop.machines.contains(set), "Calling it off cost more than the move");
        r.expect(first, first, last);
        owner.getCooldowns().removeCooldown(r.tool.getItem());
        r.sneak();
        r.expect(first, first);
        r.room.ok(CoreActions.execute(owner, r.room.core, "relocate", r.room.shop.id, 0, 0, id));
        // Whoever is given the tool may go on with it. But nobody once the set has gone elsewhere.
        ServerPlayer friend = r.room.player("friend");
        ItemStack given = r.tool.copy();
        AreaTool.refresh(friend, given);
        h.assertTrue(given.has(AreaTool.PLACING.get()), "Only one player may move the set");
        r.room.shop.machines.remove(set);
        AreaTool.refresh(owner, r.tool);
        AreaTool.refresh(friend, given);
        h.assertTrue(!r.tool.has(AreaTool.PLACING.get()) && !given.has(AreaTool.PLACING.get()), "Still carries a set that is gone");
        h.succeed();
    }

    /** The tool remembers for long where an installation is. If the land around that core has been claimed since, whoever may not touch it any more gets nothing out of it from afar either. */
    @GameTest(template = "empty")
    public static void notOutOfClaimedLand(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.room.upgrades.set(0, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), r.owner);
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.goesIn(r.core, r.shop);
        var former = r.online("former");
        former.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(AreaTool.ITEM.get()));
        r.ok(CoreActions.execute(former, r.core, "relocate", r.shop.id, 0, 0, t.stored.id.toString()));
        former.setPos(Vec3.atBottomCenterOf(r.top.east(300)));
        h.assertTrue(!r.core.canManage(former) && former.getMainHandItem().has(AreaTool.PLACING.get()), "He is not away, or his tool has forgotten it");
        BlockPos core = r.core.getBlockPos(), there = t.origin.above(3);
        Consumer<BlockEvent.BreakEvent> claim = event -> { if (event.getPlayer() == former && event.getPos().equals(core)) event.setCanceled(true); };
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, claim);
        try {
            var error = AreaMover.place(r.core, r.shop, t.stored, former, there);
            h.assertTrue(message("core_protected").equals(error) && r.level.isEmptyBlock(there) && r.shop.machines.contains(t.stored), "Out of there it has come: " + error);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        t.leaves(r.shop, () -> AreaMover.place(r.core, r.shop, t.stored, former, there));
        h.assertTrue(r.level.getBlockState(there).is(Blocks.FURNACE), "It does not stand where he wants it");
        h.succeed();
    }

    /** Every single block of a structure has to lead to all of it, and to the one block that runs it. */
    private static void recognised(GameTestHelper h, Iterable<BlockPos> blocks, BlockPos main) {
        var box = BoundingBox.encapsulatingPositions(blocks).orElseThrow();
        var wholes = Structures.wholes(h.getLevel(), box);
        for (BlockPos pos : blocks) {
            var found = Structures.at(h.getLevel(), pos);
            h.assertTrue(found.box().equals(box) && found.main().equals(main), "From " + pos + " found " + found + ", wanted " + box + " around " + main);
            h.assertTrue(main.equals(Structures.worker(h.getLevel(), pos)), "From " + pos + " worked at " + Structures.worker(h.getLevel(), pos));
            h.assertTrue(main.equals(Structures.worker(h.getLevel(), () -> wholes, pos)), "One of many, from " + pos + " worked at " + Structures.worker(h.getLevel(), () -> wholes, pos));
        }
    }

    @GameTest(template = "empty")
    public static void immersiveStructures(GameTestHelper h) {
        var r = new Rig(h);
        var level = r.room.level;
        var press = blusunrize.immersiveengineering.common.blocks.multiblocks.IEMultiblocks.METAL_PRESS;
        for (Rotation turn : List.of(Rotation.NONE, Rotation.CLOCKWISE_90)) {
            BlockPos origin = h.absolutePos(turn == Rotation.NONE ? new BlockPos(2, 2, 10) : new BlockPos(12, 2, 8));
            var blocks = new ArrayList<BlockPos>();
            for (var block : press.getStructure(level)) {
                BlockPos pos = origin.offset(block.pos().rotate(turn));
                level.setBlockAndUpdate(pos, block.state().rotate(turn));
                blocks.add(pos);
            }
            for (BlockPos pos : blocks) recognised(h, List.of(pos), pos); // Not put together yet.
            h.assertTrue(press.createStructure(level, origin.offset(press.getTriggerOffset().rotate(turn)), turn.rotate(Direction.SOUTH), r.room.owner),
                    "Press did not form");
            recognised(h, blocks, origin.offset(press.getMasterFromOriginOffset().rotate(turn)));
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void industrialStructures(GameTestHelper h) {
        BlockPos oven = h.absolutePos(new BlockPos(8, 4, 6));
        h.getLevel().setBlockAndUpdate(oven, block("modern_industrialization:coke_oven").defaultBlockState());
        var controller = (aztech.modern_industrialization.machines.multiblocks.MultiblockMachineBlockEntity) h.getLevel().getBlockEntity(oven);
        var shape = controller.createShapeMatcher();
        shape.buildMultiblock(h.getLevel());
        h.succeedWhen(() -> {
            h.assertTrue(controller.isShapeValid(), "Oven did not form");
            var blocks = new ArrayList<>(shape.getPositions());
            blocks.add(oven);
            recognised(h, blocks, oven);
            BlockPos beside = oven.relative(Direction.UP, 5);
            recognised(h, List.of(beside), beside);
            h.assertTrue(Structures.wholes(h.getLevel(), new BoundingBox(oven)).isEmpty(), "Works, although most of it is not in the box");
        });
    }

    /** An oven, a furnace and a tank in the hole of a large ring. They lie inside of its box as well, but each of them is a machine of its own. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void insideOfARing(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos ring = h.absolutePos(new BlockPos(8, 4, 1)), oven = ring.offset(-3, 0, 6), tank = ring.offset(2, -1, 6);
        var all = new HashMap<BlockPos, List<BlockPos>>();
        for (BlockPos main : List.of(ring, oven)) {
            level.setBlockAndUpdate(main, block("modern_industrialization:" + (main == ring ? "fusion_reactor" : "coke_oven")).defaultBlockState());
            var shape = ((aztech.modern_industrialization.machines.multiblocks.MultiblockMachineBlockEntity) level.getBlockEntity(main)).createShapeMatcher();
            shape.buildMultiblock(level);
            var blocks = new ArrayList<>(shape.getPositions());
            blocks.add(main);
            all.put(main, blocks);
        }
        all.put(ring.south(6), List.of(ring.south(6)));
        level.setBlockAndUpdate(ring.south(6), Blocks.FURNACE.defaultBlockState());
        all.put(tank, BlockPos.betweenClosedStream(tank, tank.offset(2, 2, 2)).map(BlockPos::immutable).filter(pos -> !pos.equals(tank.offset(1, 1, 1))).toList());
        for (BlockPos pos : all.get(tank)) level.setBlockAndUpdate(pos, block("mekanism:dynamic_tank").defaultBlockState());
        h.succeedWhen(() -> {
            var wholes = Structures.wholes(level, BoundingBox.encapsulatingPositions(all.get(ring)).orElseThrow());
            h.assertTrue(wholes.size() == 3, "Not all of them have formed: " + wholes);
            all.forEach((first, blocks) -> {
                BlockPos main = Structures.worker(level, first);
                h.assertTrue(blocks.contains(main), "Works somewhere else: " + main);
                for (BlockPos pos : blocks) h.assertTrue(main.equals(Structures.worker(level, () -> wholes, pos)), "From " + pos + " worked at " + Structures.worker(level, () -> wholes, pos) + ", not " + main);
            });
        });
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void mekanismStructures(GameTestHelper h) {
        // Rows of one side of the supercritical phase shifter: nothing may stand at the corners.
        String[] side = {"0011100", "0111110", "1111111", "1111111", "1111111", "0111110", "0011100"};
        BlockPos corner = h.absolutePos(new BlockPos(1, 2, 1)), tower = h.absolutePos(new BlockPos(10, 2, 10));
        var shifter = new ArrayList<BlockPos>();
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 6, 6, 6)) {
            int x = at.getX(), y = at.getY(), z = at.getZ();
            boolean shell = false, open = false;
            for (int[] face : new int[][] {{x, y, z}, {y, x, z}, {z, x, y}}) {
                if (face[0] != 0 && face[0] != 6) continue;
                shell = true;
                open |= side[face[1]].charAt(face[2]) == '0';
            }
            if (shell && !open) shifter.add(corner.offset(at));
        }
        for (BlockPos pos : shifter) h.getLevel().setBlockAndUpdate(pos, block("mekanism:sps_casing").defaultBlockState());
        var evaporation = new ArrayList<BlockPos>();
        for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 3, 2, 3)) {
            boolean inside = at.getX() % 3 != 0 && at.getZ() % 3 != 0 && at.getY() > 0, top = at.getY() == 2 && at.getX() % 3 == 0 && at.getZ() % 3 == 0;
            if (inside || top) continue;
            BlockPos pos = tower.offset(at);
            boolean controller = at.getX() == 1 && at.getY() == 1 && at.getZ() == 0;
            h.getLevel().setBlockAndUpdate(pos, block("mekanism:thermal_evaporation_" + (controller ? "controller" : "block")).defaultBlockState());
            evaporation.add(pos);
        }
        // A machine of two blocks, clicked at either one.
        BlockPos vibrator = h.absolutePos(new BlockPos(12, 2, 3));
        var state = block("mekanism:seismic_vibrator").defaultBlockState();
        h.getLevel().setBlockAndUpdate(vibrator, state);
        state.getBlock().setPlacedBy(h.getLevel(), vibrator, state, null, new ItemStack(state.getBlock()));
        h.succeedWhen(() -> {
            recognised(h, evaporation, tower.offset(1, 1, 0));
            var found = Structures.at(h.getLevel(), shifter.getFirst());
            h.assertTrue(shifter.contains(found.main()), "Runs outside its own structure: " + found);
            recognised(h, shifter, found.main());
            recognised(h, List.of(vibrator, vibrator.above()), vibrator);
        });
    }

    @GameTest(template = "empty")
    public static void hivesWithTheirBox(GameTestHelper h) {
        var level = h.getLevel();
        BlockPos hive = h.absolutePos(new BlockPos(8, 5, 8));
        var hiveBlock = block("productivebees:advanced_oak_beehive");
        var boxBlock = block("productivebees:expansion_box_oak");
        for (Direction front : Direction.Plane.HORIZONTAL) {
            for (Direction out : Direction.values()) {
                BlockPos box = hive.relative(out);
                level.setBlockAndUpdate(hive, hiveBlock.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, front));
                recognised(h, List.of(hive), hive);
                level.setBlockAndUpdate(box, boxBlock.defaultBlockState());
                hiveBlock.setPlacedBy(level, hive, level.getBlockState(hive), null, new ItemStack(hiveBlock));
                if (out == front) { // No room for a box in front of the entrance.
                    recognised(h, List.of(hive), hive);
                    recognised(h, List.of(box), box);
                } else {
                    // The player clicks each of them, but one without the other is only half of it.
                    var whole = new Selection(level.dimension(), BoundingBox.fromCorners(hive, box), hive);
                    for (BlockPos pos : List.of(hive, box)) {
                        h.assertTrue(Structures.at(level, pos).box().equals(new BoundingBox(pos)), "One click took more than " + pos);
                        h.assertTrue(Structures.touching(level, new BoundingBox(pos)).equals(Map.of(pos, whole)), "Not half of something: " + pos);
                        h.assertTrue(hive.equals(Structures.worker(level, pos)) && hive.equals(Structures.worker(level, () -> Structures.wholes(level, whole.box()), pos)), "The box works on its own");
                    }
                }
                level.setBlockAndUpdate(box, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(hive, Blocks.AIR.defaultBlockState());
            }
        }
        h.succeed();
    }

    /** What goes through the core in the tests below, and has to come out as it went in. */
    private static BlockPos[] fill(Rig r) {
        BlockPos furnace = r.put(4, 2, 5, Blocks.FURNACE.defaultBlockState()), chest = r.put(5, 2, 5, Blocks.CHEST.defaultBlockState());
        ((FurnaceBlockEntity) r.room.level.getBlockEntity(furnace)).setItem(0, new ItemStack(Items.RAW_IRON, 7));
        ((ChestBlockEntity) r.room.level.getBlockEntity(chest)).setItem(3, new ItemStack(Items.DIAMOND, 37));
        return new BlockPos[] {furnace, chest};
    }
    private static void stands(Rig r, BlockPos furnace) {
        r.h.assertTrue(r.room.level.getBlockEntity(furnace) instanceof FurnaceBlockEntity f && ItemStack.matches(f.getItem(0), new ItemStack(Items.RAW_IRON, 7))
                && r.room.level.getBlockEntity(furnace.east()) instanceof ChestBlockEntity c && ItemStack.matches(c.getItem(3), new ItemStack(Items.DIAMOND, 37)),
                "Machine, chest or contents missing at " + furnace);
    }

    /** The whole way, moved by the real engine: marked, stored, put back, stored again, carried off and put down. */
    @GameTest(template = "empty")
    public static void aSetGoesInAndComesOut(GameTestHelper h) {
        var r = new Rig(h);
        var level = r.room.level;
        BlockPos[] both = fill(r);
        BlockPos furnace = both[0];
        for (BlockPos pos : both) r.click(pos);
        r.expect(furnace, both);

        // Something nobody can move.
        BlockPos rock = r.put(4, 3, 5, Blocks.BEDROCK.defaultBlockState());
        r.click(rock);
        h.assertTrue(AreaTool.frame(r.tool).verdict().bad().equals(List.of(rock)), "Bedrock not pointed out");
        r.room.denied(r.room.action(r.room.owner, "area", 0, 0));
        h.assertTrue(r.room.room.used() == 0 && r.marked() != null, "Refused, but something changed");
        level.removeBlock(rock, false);
        AreaTool.refresh(r.room.owner, r.tool);
        h.assertTrue(AreaTool.frame(r.tool).verdict().reason() == null, "Still refused: " + AreaTool.frame(r.tool).verdict());

        r.room.act("area", 0, 0);
        for (BlockPos pos : both) h.assertTrue(level.isEmptyBlock(pos), "Left something behind at " + pos);
        Machine set = r.room.shop.machines.getFirst();
        h.assertTrue(set.area != null && set.icon.is(Items.FURNACE) && r.room.room.used() == set.bays() && r.marked() == null, "Not stored as one, or still marked");
        // Its surges stay with the player, who has to have room for them.
        set.surges = 4;
        Inventory bag = r.room.owner.getInventory();
        for (int i = 0; i < bag.items.size(); i++) if (bag.getItem(i).isEmpty()) bag.setItem(i, new ItemStack(Items.STONE, 64));
        r.room.denied(CoreActions.execute(r.room.owner, r.room.core, "put_back", r.room.shop.id, 0, 0, set.id.toString()));
        h.assertTrue(set.surges == 4 && r.room.shop.machines.contains(set) && level.isEmptyBlock(furnace), "Put back without room for its surges");
        bag.setItem(20, ItemStack.EMPTY);
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "put_back", r.room.shop.id, 0, 0, set.id.toString()));
        stands(r, furnace);
        h.assertTrue(r.room.shop.machines.isEmpty() && ItemStack.matches(bag.getItem(20), SoulBoost.items(4)), "Still in the core, or surges lost");

        for (BlockPos pos : both) r.click(pos);
        r.room.act("area", 0, 0);
        set = r.room.shop.machines.getFirst();
        set.surges = 2;
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "relocate", r.room.shop.id, 0, 0, set.id.toString()));
        // Two blocks wide, so it stands on the stone and reaches into the space east of it.
        BlockPos stone = r.put(10, 2, 11, Blocks.STONE.defaultBlockState()), wall = r.put(11, 3, 11, Blocks.STONE.defaultBlockState());
        r.click(stone);
        h.assertTrue(r.room.room.used() == set.bays() && level.isEmptyBlock(stone.above()) && r.tool.has(AreaTool.PLACING.get()), "Put down into a wall");
        level.removeBlock(wall, false);
        r.click(stone);
        stands(r, stone.above());
        h.assertTrue(r.room.shop.machines.isEmpty() && level.isEmptyBlock(furnace) && !r.tool.has(AreaTool.PLACING.get()), "In two places, or still carried");
        h.assertTrue(bag.getItem(20).getCount() == 6, "Surges lost on the way: " + bag.getItem(20));
        r.click(stone);
        h.assertTrue(r.marked() == null, "The button was still down, and now the floor is marked");
        h.succeed();
    }

    /** Whoever starts at the chest still gets a set that goes by its machine. It shows what all of it holds, and a double chest only once. */
    @GameTest(template = "empty")
    public static void aSetShowsWhatItIs(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos[] both = fill(r);
        var chest = Blocks.CHEST.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        r.room.level.setBlockAndUpdate(both[1], chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.LEFT));
        r.room.level.setBlockAndUpdate(both[1].east(), chest.setValue(BlockStateProperties.CHEST_TYPE, ChestType.RIGHT));
        stands(r, both[0]);
        r.click(both[1]);
        r.click(both[0]);
        r.click(both[1].east());
        for (boolean seen : new boolean[] {false, true}) {
            Vec3 eye = r.room.owner.getEyePosition(), there = Vec3.atCenterOf(both[1]).subtract(eye);
            r.room.owner.lookAt(EntityAnchorArgument.Anchor.EYES, eye.add(seen ? there : there.reverse()));
            r.room.menu();
            r.room.act("area", 0, 0);
            h.assertTrue(r.room.owner.containerMenu instanceof CoreMenu, "The screen is gone");
            Machine set = r.room.shop.machines.getFirst();
            h.assertTrue(set.icon.is(Items.FURNACE) && set.main().subtract(set.pos).equals(new BlockPos(1, 0, 0)), "Goes by the name of " + set.icon);
            var shown = new CompoundTag();
            MachineContents.describe(shown, r.room.storage, set);
            var stored = new HashMap<Item, Long>();
            for (var entry : shown.getList("stored", Tag.TAG_COMPOUND)) {
                var key = AEKey.fromTagGeneric(h.getLevel().registryAccess(), ((CompoundTag) entry).getCompound("key"));
                stored.put(((AEItemKey) key).getItem(), ((CompoundTag) entry).getLong("amount"));
            }
            h.assertTrue(stored.equals(Map.of(Items.RAW_IRON, 7L, Items.DIAMOND, 37L)), "Shows " + shown);
            r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "put_back", r.room.shop.id, 0, 0, set.id.toString()));
            h.assertTrue(r.room.owner.containerMenu instanceof CoreMenu != seen, "It only makes way for what can be seen");
            stands(r, both[0]);
            for (BlockPos pos : List.of(both[1], both[0], both[1].east())) r.click(pos);
        }
        h.succeed();
    }

    /** The core often stands in a compact machine, and nobody is left in there when the installation is put down outside. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void theCoreIsInAnotherDimension(GameTestHelper h) {
        var r = new Rig(h);
        var end = h.getLevel().getServer().getLevel(Level.END);
        BlockPos[] both = fill(r);
        BlockPos furnace = both[0], there = r.room.top.atY(200), stone = r.put(10, 2, 11, Blocks.STONE.defaultBlockState());
        var inside = new FakePlayer(end, r.room.owner.getGameProfile());
        inside.setPos(there.getX() + 0.5, there.getY(), there.getZ() - 1.5);
        inside.setItemInHand(InteractionHand.MAIN_HAND, r.tool);
        end.setBlockAndUpdate(there, AppliedWorkshops.CORE.get().defaultBlockState());
        var core = (CoreBlockEntity) end.getBlockEntity(there);
        core.place(inside, ItemStack.EMPTY);
        Room room = core.room();
        Workshop shop = room.workshops.getFirst();
        for (String op : List.of("put_back", "relocate")) {
            for (BlockPos pos : both) AreaTool.mark(r.room.owner, r.tool, pos);
            var offer = CoreSnapshot.capture(core, inside, Tab.PATTERNS, shop.id, 0, 0).getCompound("area");
            h.assertTrue(offer.getString("dimension").equals("minecraft:overworld"), "Offers " + offer);
            r.room.ok(CoreActions.execute(inside, core, "area", shop.id, 0, 0, ""));
            h.assertTrue(r.room.level.isEmptyBlock(furnace) && shop.machines.size() == 1, "Not stored");
            r.room.ok(CoreActions.execute(inside, core, op, shop.id, 0, 0, shop.machines.getFirst().id.toString()));
            if (op.equals("put_back")) stands(r, furnace);
        }
        // The room may have fallen asleep along with the core. Then it takes a moment to wake up.
        h.startSequence().thenWaitUntil(() -> h.assertTrue(!end.isLoaded(there), "Core still loaded")).thenExecute(() -> r.click(stone))
                .thenWaitUntil(() -> stands(r, stone.above())).thenExecute(() ->
                        h.assertTrue(room.used() == 0 && !r.tool.has(AreaTool.PLACING.get()), "Still in the core, or still carried")).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void machinesGoInUntilTheBaysAreFull(GameTestHelper h) {
        var r = new Rig(h);
        var furnaces = new HashSet<BlockPos>();
        for (int i = 0; i < r.room.room.capacity() + 2; i++) furnaces.add(r.put(2 + i, 2, 10, Blocks.FURNACE.defaultBlockState()));
        BlockPos chest = r.put(2, 3, 10, Blocks.CHEST.defaultBlockState());
        for (BlockPos pos : furnaces) r.click(pos);
        r.click(chest);
        h.assertTrue(Set.copyOf(AreaTool.frame(r.tool).verdict().machines()).equals(furnaces), "Machines: " + AreaTool.frame(r.tool).verdict());
        h.assertTrue(message("area_full", 2).equals(r.room.action(r.room.owner, "area", 0, 1)), "Not told how many stayed outside");
        h.assertTrue(r.room.room.used() == r.room.room.capacity() && r.room.shop.machines.stream().allMatch(m -> m.area == null), "Bays not filled one by one");
        // What stayed is still marked, so more bays and another click are all it takes.
        h.assertTrue(AreaTool.frame(r.tool).verdict().machines().size() == 2, "Forgot the rest: " + AreaTool.frame(r.tool));
        r.room.denied(r.room.action(r.room.owner, "area", 0, 1));
        r.sneak();
        h.assertTrue(r.marked().box().equals(BoundingBox.encapsulatingPositions(furnaces).orElseThrow()) && AreaTool.frame(r.tool).verdict().machines().size() == 2,
                "Storing some of it has cost the way back: " + AreaTool.frame(r.tool));
        r.room.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        r.room.act("area", 0, 1);
        h.assertTrue(r.room.room.used() == furnaces.size() && r.marked() == null, "Rest not stored, or still marked");
        for (BlockPos pos : furnaces) h.assertTrue(r.room.level.isEmptyBlock(pos), "Furnace left at " + pos);
        h.assertTrue(r.room.level.getBlockState(chest).is(Blocks.CHEST), "Took what is no machine");
        h.succeed();
    }

    /** Opens the core the way a player does, and returns the workshop he sees. */
    private static Workshop opened(Rig r) {
        r.room.owner.containerMenu = r.room.owner.inventoryMenu;
        var menu = r.room.menu();
        r.room.owner.tickCount += 20;
        menu.broadcastChanges();
        var id = menu.view.getCompound("selected").getUUID("id");
        return r.room.room.workshops.stream().filter(w -> w.id.equals(id)).findFirst().orElseThrow();
    }
    private static void close(Rig r) {
        r.room.owner.containerMenu.removed(r.room.owner);
        r.room.owner.containerMenu = r.room.owner.inventoryMenu;
    }

    /** What is marked must not end up among other machines just because he looked at those last. */
    @GameTest(template = "empty")
    public static void aBoxGoesToItsLikeOrOnItsOwn(GameTestHelper h) {
        var r = new Rig(h);
        var shop = r.room.shop;
        var all = r.room.room.workshops;
        BlockPos smoker = r.put(10, 2, 10, Blocks.SMOKER.defaultBlockState());
        r.click(smoker);
        h.assertTrue(opened(r) == shop && all.size() == 1, "An empty workshop is as good as a new one");
        close(r);
        r.room.level.setBlockAndUpdate(r.room.top, Blocks.FURNACE.defaultBlockState());
        r.room.upload();
        var fresh = opened(r);
        h.assertTrue(fresh != shop && fresh.isBlank() && all.size() == 2 && r.room.room.visit(r.room.owner).workshop.equals(fresh.id), "A smoker goes to the furnaces");
        close(r);
        h.assertTrue(all.equals(List.of(shop)) && r.room.room.visit(r.room.owner).workshop.equals(shop.id), "What nobody used stays behind");
        // With one of its kind in there, that is where it belongs.
        BlockPos furnace = r.put(11, 2, 10, Blocks.FURNACE.defaultBlockState());
        r.click(furnace);
        h.assertTrue(opened(r) == shop && all.size() == 1, "A furnace does not go to the other one");
        close(r);
        r.room.level.removeBlock(furnace, false);
        // One he has named is waiting for something else.
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "create", CoreMenu.NONE, 0, 0, "Bees"));
        fresh = opened(r);
        h.assertTrue(all.size() == 3 && fresh == all.getLast() && fresh.name.isEmpty(), "Took one that was meant for something else");
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "area", fresh.id, 0, 1, ""));
        close(r);
        h.assertTrue(all.size() == 3 && fresh.machines.size() == 1 && shop.machines.size() == 1, "Not stored where it said");
        // Nothing marked: back to where he was.
        h.assertTrue(r.marked() == null && opened(r) == fresh, "Opens " + opened(r).label());
        // An unnamed one that is there already will do.
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "create", CoreMenu.NONE, 0, 0, ""));
        var spare = all.getLast();
        r.room.room.visit(r.room.owner).workshop = shop.id;
        r.click(r.put(10, 2, 10, Blocks.BLAST_FURNACE.defaultBlockState()));
        h.assertTrue(opened(r) == spare && all.size() == 4, "Opened yet another one");
        close(r);
        h.assertTrue(all.contains(spare), "Threw away what he had made himself");
        h.succeed();
    }

    /** The smoker is back out there, and its bus still brings porkchops. A furnace has no business there, another smoker has, and so has whatever a workshop was made ready for. */
    @GameTest(template = "empty")
    public static void whatAnotherHasLeftBehind(GameTestHelper h) {
        var r = new Rig(h);
        var shop = r.room.shop;
        var all = r.room.room.workshops;
        for (String name : List.of("", "Bacon")) {
            shop.name = name;
            shop.bus = AEParts.EXPORT_BUS.stack();
            BlockPos smoker = r.put(4, 2, 5, Blocks.SMOKER.defaultBlockState());
            r.click(smoker);
            r.click(r.put(5, 2, 5, Blocks.CHEST.defaultBlockState()));
            h.assertTrue(opened(r) == shop, "He has put the bus in there for it");
            r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "area", shop.id, 0, 0, ""));
            r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "put_back", shop.id, 0, 0, shop.machines.getFirst().id.toString()));
            close(r);
            for (BlockPos pos : new BlockPos[] {smoker, smoker.east()}) r.room.level.removeBlock(pos, false);
            BlockPos furnace = r.put(11, 2, 10, Blocks.FURNACE.defaultBlockState());
            r.click(furnace);
            r.room.room.visit(r.room.owner).workshop = shop.id;
            var fresh = opened(r);
            h.assertTrue(fresh != shop && fresh.isBlank() && all.size() == 2, "The furnace gets what the smoker was fed with, in " + shop.label());
            close(r);
            r.room.level.removeBlock(furnace, false);
            r.tool.remove(AreaTool.FRAME.get());
            if (!name.isEmpty()) break;
            r.click(r.put(11, 2, 12, Blocks.SMOKER.defaultBlockState()));
            r.room.room.visit(r.room.owner).workshop = shop.id;
            h.assertTrue(opened(r) == shop && all.size() == 1, "Another smoker does not get what is there for it");
            close(r);
            r.tool.remove(AreaTool.FRAME.get());
            r.room.level.removeBlock(h.absolutePos(new BlockPos(11, 2, 12)), false);
            shop.sent.clear();
            shop.bus = ItemStack.EMPTY;
            shop.adoptName();
        }
        h.succeed();
    }

    /** He may carry several of them, each with a box of its own. Which one the core is about, he can only tell by what is in his hand. */
    @GameTest(template = "empty")
    public static void onlyTheToolInHandCounts(GameTestHelper h) {
        var r = new Rig(h);
        var owner = r.room.owner;
        var level = r.room.level;
        Inventory bag = owner.getInventory();
        Workshop furnaces = r.room.shop;
        level.setBlockAndUpdate(r.room.top, Blocks.FURNACE.defaultBlockState());
        r.room.upload();
        r.room.ok(CoreActions.execute(owner, r.room.core, "create", CoreMenu.NONE, 0, 0, "Smokers"));
        Workshop smokers = r.room.room.workshops.getLast();
        level.setBlockAndUpdate(r.room.top, Blocks.SMOKER.defaultBlockState());
        r.room.ok(MachineMover.upload(r.room.core, smokers, owner));

        BlockPos furnace = r.put(4, 2, 5, Blocks.FURNACE.defaultBlockState()), smoker = r.put(10, 2, 10, Blocks.SMOKER.defaultBlockState());
        ItemStack other = new ItemStack(AreaTool.ITEM.get()), unused = new ItemStack(AreaTool.ITEM.get());
        AreaTool.mark(owner, r.tool, furnace);
        AreaTool.mark(owner, other, smoker);
        AreaTool.Frame first = AreaTool.frame(r.tool), second = AreaTool.frame(other);
        BiConsumer<ItemStack, ItemStack> hold = (main, off) -> {
            bag.clearContent();
            bag.setItem(bag.selected, main);
            bag.setItem(Inventory.SLOT_OFFHAND, off);
            for (ItemStack tool : List.of(r.tool, other)) if (tool != main && tool != off) bag.setItem(tool == other ? 21 : 20, tool);
        };
        for (var hands : List.of(List.of(ItemStack.EMPTY, ItemStack.EMPTY), List.of(ItemStack.EMPTY, r.tool), List.of(unused, other))) {
            hold.accept(hands.getFirst(), hands.getLast());
            r.room.room.visit(r.room.owner).workshop = smokers.id;
            h.assertTrue(opened(r) == smokers, "He was at the smokers, and now is not");
            var page = r.page(Tab.PATTERNS, 0);
            h.assertTrue(page.getBoolean("tool") && !page.contains("area"), "Offers something with this in his hands: " + hands);
            for (int each : new int[] {0, 1}) {
                MishapTests.refused(h, "changed", r.room.action(owner, "area", 0, each));
                var menu = r.room.menu();
                menu.handle(owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.room.id, "area", furnaces.id, 0, each, "", null));
            }
            close(r);
            h.assertTrue(r.room.room.used() == 2 && level.getBlockState(furnace).is(Blocks.FURNACE) && level.getBlockState(smoker).is(Blocks.SMOKER), "Stored with this in his hands: " + hands);
        }
        // Now one in each hand, and then the other way round.
        for (ItemStack tool : List.of(r.tool, other)) {
            hold.accept(tool, tool == other ? r.tool : other);
            Workshop like = tool == other ? smokers : furnaces, unlike = tool == other ? furnaces : smokers;
            r.room.room.visit(r.room.owner).workshop = like.id;
            h.assertTrue(opened(r) == like, "It does not go to the others of its kind");
            var offer = r.page(Tab.PATTERNS, 0).getCompound("area");
            h.assertTrue(offer.getString("location").equals((tool == other ? smoker : furnace).toShortString()), "Offers " + offer);
            close(r);
            r.room.room.visit(r.room.owner).workshop = unlike.id;
            h.assertTrue(opened(r).isBlank(), "It goes to machines of another kind");
            close(r);
        }
        h.assertTrue(first.equals(AreaTool.frame(r.tool)) && second.equals(AreaTool.frame(other)), "A look has changed what is marked");
        r.room.ok(CoreActions.execute(owner, r.room.core, "area", smokers.id, 0, 0, ""));
        h.assertTrue(level.isEmptyBlock(smoker) && level.getBlockState(furnace).is(Blocks.FURNACE) && smokers.machines.size() == 2, "Took the wrong one");
        h.assertTrue(AreaTool.frame(other) == null && first.equals(AreaTool.frame(r.tool)), "Cleared the wrong one");
        hold.accept(r.tool, other);
        r.room.ok(CoreActions.execute(owner, r.room.core, "area", furnaces.id, 0, 1, ""));
        h.assertTrue(level.isEmptyBlock(furnace) && furnaces.machines.size() == 2 && AreaTool.frame(r.tool) == null, "Not stored, or still marked");
        h.succeed();
    }

    /** The patterns of a set wait in the workshop that it has left. So that is where it belongs, whatever he has looked at since, and also after a restart. */
    @GameTest(template = "empty")
    public static void aSetComesBackToItsPatterns(GameTestHelper h) {
        var r = new Rig(h);
        var shop = r.room.shop;
        shop.resize(1);
        BlockPos[] set = fill(r);
        for (BlockPos pos : set) r.click(pos);
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "area", shop.id, 0, 0, ""));
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "put_back", shop.id, 0, 0, shop.machines.getFirst().id.toString()));
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "create", CoreMenu.NONE, 0, 0, "Others"));
        var others = r.room.room.workshops.getLast();
        r.room.level.setBlockAndUpdate(r.room.top, Blocks.SMOKER.defaultBlockState());
        r.room.ok(MachineMover.upload(r.room.core, others, r.room.owner));
        r.room.room.visit(r.room.owner).workshop = others.id;
        var regs = r.room.level.registryAccess();
        var saved = RoomStore.read(RoomStore.get(r.room.level).save(new CompoundTag(), regs), regs).byId(r.room.room.id).workshops.getFirst();
        h.assertTrue(shop.sent.size() == 1 && saved.sent.equals(shop.sent), "Forgotten by the next start: " + saved.sent);
        r.click(set[1]);
        h.assertTrue(opened(r) != shop, "That is only the chest beside it");
        close(r);
        r.click(set[0]);
        h.assertTrue(opened(r) == shop, "Does not go back to its patterns, but to " + opened(r).label());
        r.room.ok(CoreActions.execute(r.room.owner, r.room.core, "area", shop.id, 0, 0, ""));
        close(r);
        h.assertTrue(shop.sent.isEmpty() && shop.machines.size() == 1 && r.room.room.workshops.size() == 2, "Stored, but still out there");
        h.succeed();
    }

    /** He may need something from the network before he can store what he has marked. */
    @GameTest(template = "empty")
    public static void terminalsStillOpen(GameTestHelper h) {
        var r = new Rig(h);
        BlockPos at = h.absolutePos(new BlockPos(4, 2, 5));
        PartHelper.setPart(r.room.level, at, null, r.room.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        PartHelper.setPart(r.room.level, at, Direction.NORTH, r.room.owner, AEParts.CRAFTING_TERMINAL.get());
        var screen = new BlockHitResult(Vec3.atCenterOf(at).relative(Direction.NORTH, 0.45), Direction.NORTH, at, false);
        h.assertTrue(!CommonHooks.onRightClickBlock(r.room.owner, InteractionHand.MAIN_HAND, at, screen).isCanceled() && r.marked() == null, "The tool keeps it shut");
        r.room.owner.setShiftKeyDown(true);
        h.assertTrue(CommonHooks.onRightClickBlock(r.room.owner, InteractionHand.MAIN_HAND, at, screen).isCanceled(), "Sneaking calls it off, wherever he points");
        r.room.owner.setShiftKeyDown(false);
        r.click(at);
        r.expect(at, at); // Its cable is a block like any other.
        h.succeed();
    }

    private static Block block(String id) { return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow(); }
}
