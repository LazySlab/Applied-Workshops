package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import dev.appliedworkshops.AssetTests.Rig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** After a power cut the index is up to five minutes old, and the chunk of the core a few seconds. Or the other way round, right after a move. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class TransitTests {
    private static GenericStack stack(Item item, long amount) { return new GenericStack(AEItemKey.of(item), amount); }

    /** What both files would hold if everything was saved now. */
    private record Files(CompoundTag index, CompoundTag core, CompoundTag state) {
        static Files save(Rig rig) {
            var lookup = rig.level.registryAccess();
            return new Files(RoomStore.get(rig.level).save(new CompoundTag(), lookup), rig.core.saveWithFullMetadata(lookup), state(rig));
        }
        static CompoundTag state(Rig rig) { return Transit.write(rig.core.room(), rig.level.registryAccess()); }
        CompoundTag room(Rig rig) {
            return index.getList("Rooms", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                    .filter(room -> room.getUUID("Id").equals(rig.room.id)).findFirst().orElseThrow();
        }
    }

    /** The server starts again, with the index out of one and the chunk of the core out of the other. */
    private static void start(Rig rig, Files index, Files core) {
        var then = RoomStore.read(index.index, rig.level.registryAccess()).byId(rig.room.id);
        rig.room.workshops.clear();
        rig.room.workshops.addAll(then.workshops);
        rig.room.energy = then.energy;
        rig.room.souls = then.souls;
        rig.room.edition = then.edition;
        rig.core.loadWithComponents(core.core, rig.level.registryAccess());
    }

    /** Nothing is on its way any more, and exactly this goes back to the network. */
    private static void home(Rig rig, String name, GenericStack... back) {
        var shops = rig.core.room().workshops;
        rig.h.assertTrue(shops.stream().allMatch(w -> w.pending().isEmpty() && w.machines.stream().allMatch(m -> m.pressTargets == null)), name + ": still on its way");
        var sum = new HashMap<Object, Long>();
        shops.forEach(w -> w.remainders.forEach(stack -> sum.merge(stack.what(), stack.amount(), Long::sum)));
        rig.h.assertTrue(sum.equals(Stream.of(back).collect(Collectors.toMap(GenericStack::what, GenericStack::amount))), name + ": " + sum + " goes back");
    }

    @GameTest(template = "empty")
    public static void theNewerOneCounts(GameTestHelper h) {
        var rig = new Rig(h);
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        Machine m = rig.upload();
        rig.room.energy = 700;
        m.pending.add(stack(Items.RAW_IRON, 448));
        rig.shop.remainders.add(stack(Items.COAL, 3));
        m.fed.put(1, new HashMap<>(Map.of(0, AEItemKey.of(Items.RAW_IRON))));
        rig.core.dirty();
        var early = Files.save(rig);

        rig.room.energy = 300;
        rig.room.souls = 5;
        rig.shop.cursor = 1;
        m.pending.clear();
        m.pending.addAll(List.of(stack(Items.GOLD_INGOT, 2), stack(Items.REDSTONE, 1)));
        m.pressTargets = new int[] {2, 0};
        rig.shop.remainders.clear();
        m.fed.clear();
        m.soulTime = 44;
        m.pressLoans = new int[] {0, 1};
        rig.core.dirty();
        var late = Files.save(rig);
        h.assertTrue(!early.state.equals(late.state), "Nothing has changed");

        for (Files index : List.of(early, late)) for (Files core : List.of(early, late)) {
            start(rig, index, core);
            var expected = index == late || core == late ? late : early;
            h.assertTrue(Files.state(rig).equals(expected.state), "Index " + (index == late) + ", core " + (core == late) + ": " + Files.state(rig));
            h.assertTrue(Files.save(rig).core.getCompound("Transit").equals(expected.state), "The next chunk forgets it again");
        }
        // Saved again before anybody has asked for the room.
        var asleep = BlockEntity.loadStatic(rig.core.getBlockPos(), rig.core.getBlockState(), late.core, rig.level.registryAccess());
        h.assertTrue(asleep.saveWithFullMetadata(rig.level.registryAccess()).equals(late.core), "It was changed while asleep");
        h.succeed();
    }

    /** Version 0.1 wrote the index without a number, and a core without a copy, or left alone what it did not know. */
    @GameTest(template = "empty")
    public static void olderVersions(GameTestHelper h) {
        var rig = new Rig(h);
        rig.shop.remainders.add(stack(Items.COAL, 3));
        rig.core.dirty();
        var early = Files.save(rig);
        rig.shop.remainders.set(0, stack(Items.COAL, 1));
        rig.core.dirty();
        var late = Files.save(rig);
        early.room(rig).remove("Edition");
        while (System.currentTimeMillis() <= late.state.getLong("Edition")) Thread.onSpinWait(); // No server starts again within a millisecond.
        start(rig, early, late);
        home(rig, "An index without a number", stack(Items.COAL, 3));
        h.assertTrue(rig.core.room().edition > late.state.getLong("Edition"), "The old copy could still win");
        late.core.remove("Transit");
        start(rig, early, late);
        home(rig, "A core without a copy", stack(Items.COAL, 3));
        h.succeed();
    }

    /** The index decides what there is. Whatever was on its way to something it has never heard of is not lost. */
    @GameTest(template = "empty")
    public static void onTheWayToNowhere(GameTestHelper h) {
        var rig = new Rig(h);
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        rig.shop.remainders.add(stack(Items.COAL, 3)); // Long gone when the power fails.
        rig.core.dirty();
        var before = Files.save(rig);
        rig.shop.remainders.clear();
        Machine m = rig.upload();
        m.pending.add(stack(Items.RAW_IRON, 448));
        rig.shop.remainders.add(stack(Items.SAND, 1));
        rig.core.dirty();
        var machine = Files.save(rig);
        var more = new Workshop("More");
        more.adopt(rig.shop, m);
        rig.room.workshops.add(more);
        m.pending.add(stack(Items.SAND, 5));
        more.remainders.add(stack(Items.COAL, 2));
        rig.core.dirty();
        var workshop = Files.save(rig);
        rig.room.workshops.remove(more);
        rig.core.dirty();
        var gone = Files.save(rig);

        start(rig, before, machine);
        home(rig, "No such machine", stack(Items.RAW_IRON, 448), stack(Items.SAND, 1));
        start(rig, machine, workshop);
        var shops = rig.core.room().workshops;
        h.assertTrue(shops.size() == 1 && shops.getFirst().machines.size() == 1, "The index did not decide what there is");
        var queue = List.of(stack(Items.RAW_IRON, 448), stack(Items.SAND, 5));
        h.assertTrue(shops.getFirst().machines.getFirst().pending.equals(queue), "The machine is there, but not what was on its way to it");
        h.assertTrue(shops.getFirst().remainders.size() == 2 && shops.getFirst().remainders.contains(stack(Items.COAL, 2)), "No such workshop: " + shops.getFirst().remainders);
        start(rig, workshop, before);
        h.assertTrue(rig.core.room().workshops.getLast().pending().equals(queue), "An old core has overruled the index");
        // The machine had left by then, and whatever it was still waiting for with it.
        start(rig, workshop, gone);
        h.assertTrue(rig.core.room().workshops.getLast().machines.size() == 1, "The index did not decide what there is");
        home(rig, "Left before the core was saved", stack(Items.SAND, 1));
        before.room(rig).put("Workshops", new ListTag());
        start(rig, before, machine);
        home(rig, "No workshop at all", stack(Items.RAW_IRON, 448), stack(Items.SAND, 1));
        h.succeed();
    }

    /** Version 0.1 had one queue for all machines of a workshop, and could not read one for each. */
    @GameTest(template = "empty")
    public static void oneQueueForAll(GameTestHelper h) {
        var rig = new Rig(h);
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        Machine m = rig.upload();
        var store = RoomStore.get(rig.level);
        var lookup = rig.level.registryAccess();
        CompoundTag shop = Files.save(rig).room(rig).getList("Workshops", Tag.TAG_COMPOUND).getCompound(0);
        m.pending.addAll(List.of(stack(Items.GOLD_INGOT, 2), stack(Items.REDSTONE, 1)));
        h.assertTrue(store.save(new CompoundTag(), lookup).getInt("Format") >= 2, "An older version would drop the queue without a word");
        shop.put("Pending", RoomStore.writeResources(m.pending, lookup));
        shop.putUUID("Target", m.id);
        shop.putIntArray("PressTargets", new int[] {2, 0});
        for (boolean known : new boolean[] {true, false}) {
            if (!known) shop.putUUID("Target", UUID.randomUUID());
            var room = new CompoundTag();
            for (String key : List.of("Id", "Owner", "Binding")) room.putUUID(key, rig.room.id);
            var list = new ListTag();
            list.add(shop);
            room.put("Workshops", list);
            var rooms = new ListTag();
            rooms.add(room);
            var old = new CompoundTag();
            old.putInt("Format", 1);
            old.put("Rooms", rooms);
            Workshop w = RoomStore.read(old, lookup).byId(rig.room.id).workshops.getFirst();
            Machine now = w.machines.getFirst();
            h.assertTrue(now.pending.equals(known ? m.pending : List.of()) && w.remainders.equals(known ? List.of() : m.pending)
                    && (known ? now.pressTargets.length == 2 : now.pressTargets == null), "Target known " + known + ": " + now.pending + w.remainders);
        }
        h.succeed();
    }

    /** Vanilla only saves a chunk if it was told that something is new in there. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theChunkGetsToKnow(GameTestHelper h) {
        var rig = new Rig(h);
        rig.level.setBlockAndUpdate(rig.top, Blocks.FURNACE.defaultBlockState());
        Machine m = rig.upload();
        var chunk = rig.level.getChunkAt(rig.core.getBlockPos());
        chunk.setUnsaved(false);
        rig.core.receiveEnergy(1, false);
        h.assertTrue(chunk.isUnsaved(), "The chunk has not heard of the energy");
        // A machine throws something out, while there is no network to bring it to.
        long before = rig.room.edition;
        rig.storage.addFreshEntity(new ItemEntity(rig.storage, m.pos.getX() + 0.5, m.pos.getY() + 1.5, m.pos.getZ() + 0.5, new ItemStack(Items.IRON_INGOT, 7)));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.shop.remainders.equals(List.of(stack(Items.IRON_INGOT, 7))), "Not picked up"))
                .thenExecute(() -> h.assertTrue(rig.room.edition > before, "Neither the chunk nor the index has heard of what was thrown out")).thenSucceed();
    }
}
