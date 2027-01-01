package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEParts;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** What the room registry writes and reads back, and what older versions may still open. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class StorageTests {
    private static Workshop reread(GameTestHelper h, AssetTests.Rig r, int format) {
        var lookup = h.getLevel().registryAccess();
        var saved = RoomStore.get(h.getLevel()).save(new CompoundTag(), lookup);
        // Other tests share this registry, so only the rooms of this one decide what it needs to be read.
        if (format > 1) h.assertTrue(saved.getInt("Format") >= format, "Older versions would open this and lose machines");
        return RoomStore.read(saved, lookup).byId(r.room.id).workshops.getFirst();
    }

    @GameTest(template = "empty")
    public static void installationSurgesAndLimitsSurviveSaving(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.shop.limits.get(4).key = AEItemKey.of(Items.WHEAT);
        r.shop.limits.get(4).amount = 10_000;
        var plain = reread(h, r, 1);
        h.assertTrue(plain.limits.get(4).key.equals(AEItemKey.of(Items.WHEAT)) && plain.limits.get(4).amount == 10_000
                && plain.limits.get(3).key == null, "Limits were not saved");
        // Never placed in the world: only the index entry is under test here.
        var area = new Area(new Vec3i(7, 5, 18), 13, GlobalPos.of(Level.NETHER, new BlockPos(-9, 70, 12)), new BlockPos(6, 0, 17));
        var machine = new Machine(UUID.randomUUID(), new BlockPos(-36, 64, 15), Direction.EAST, new ItemStack(Blocks.FURNACE), area);
        machine.surges = 6;
        machine.soulTime = 199;
        r.shop.machines.add(machine);
        try {
            h.assertTrue(r.room.used() == 13, "An installation takes all of its bays: " + r.room.used());
            var back = reread(h, r, 2).machines.getFirst();
            h.assertTrue(area.equals(back.area) && back.surges == 6 && back.soulTime == 199 && back.front == Direction.EAST,
                    "Installation came back different: " + back.area);
            h.assertTrue(back.main().equals(new BlockPos(-30, 64, 32)) && back.box().getXSpan() == 7 && back.box().maxZ() == 32,
                    "Wrong box " + back.box());
            // Two chunks wide, three deep: the ports around it belong to it as well.
            h.assertTrue(back.chunks().size() == 6 && back.chunks().contains(new ChunkPos(-3, 0)) && !back.reviewed,
                    "Chunks " + back.chunks());
        } finally {
            r.shop.machines.clear();
        }
        h.succeed();
    }

    /**
     * The surges of an installation used to be a single number, and are for the block that it was picked by. What older versions know nothing
     * of keeps them from opening a save: they would drop it without a word.
     */
    @GameTest(template = "empty")
    public static void whatIsSetForSingleBlocksSurvivesSaving(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var lookup = h.getLevel().registryAccess();
        // In an index of its own, so that it does not matter what other tests have stored. Never placed in the world.
        var store = new RoomStore();
        store.add(r.room);
        var set = new Machine(UUID.randomUUID(), new BlockPos(-36, 64, 15), Direction.EAST, new ItemStack(Blocks.FURNACE),
                new Area(new Vec3i(18, 3, 18), 36, GlobalPos.of(Level.NETHER, BlockPos.ZERO), new BlockPos(2, 0, 17)));
        r.shop.machines.add(set);
        try {
            set.surges = 5;
            var old = store.save(new CompoundTag(), lookup);
            var entry = entry(old);
            h.assertTrue(old.getInt("Format") == 2 && entry.getInt("Surges") == 5 && !entry.contains("SurgesInside") && !entry.contains("Marks"), "Older versions could have read this: " + old);
            for (int start = 0; start < 3; start++) {
                var index = RoomStore.read(old, lookup);
                var back = index.byId(r.room.id).workshops.getFirst().machines.getFirst();
                h.assertTrue(back.installed() == 5 && BoostTests.in(back, new BlockPos(-34, 64, 32)) == 5, "After start " + start + " there are " + back.surges + " of " + back.installed());
                h.assertTrue(index.save(new CompoundTag(), lookup).equals(old), "Start " + start + " made something else of it");
            }

            BlockPos far = new BlockPos(17, 2, 0);
            set.boost(set.pos.offset(far)).surges = 6;
            set.marks.set(Marks.side(far, Direction.WEST), 3, Marks.NEVER);
            set.marks.set(Marks.side(BlockPos.ZERO, Direction.DOWN), 0, 1);
            var saved = store.save(new CompoundTag(), lookup);
            h.assertTrue(saved.getInt("Format") == 3, "Versions that read 2 at most would open this and lose something");
            var index = RoomStore.read(saved, lookup);
            var back = index.byId(r.room.id).workshops.getFirst().machines.getFirst();
            h.assertTrue(back.surges == 5 && BoostTests.in(back, set.pos.offset(far)) == 6 && back.installed() == 11 && Arrays.equals(back.marks.save(), set.marks.save()), "Came back with " + back.installed() + " and " + Arrays.toString(back.marks.save()));
            h.assertTrue(index.save(new CompoundTag(), lookup).equals(saved), "Another start made something else of it");

            // Something in there cannot be read. Then it all waits for better times, and still nobody else may open it.
            for (int wrong : new int[] {Area.place(far) << 3 | 7, Area.place(new Vec3i(18, 0, 0)) << 3 | 1, -1, 0}) {
                var broken = saved.copy();
                if (wrong == 0) entry(broken).getCompound("Icon").putString("id", "gone:machine");
                else entry(broken).putIntArray("SurgesInside", new int[] {wrong});
                index = RoomStore.read(broken, lookup);
                h.assertTrue(index.byId(r.room.id) == null && index.isQuarantined(r.room.id), "Made something of " + wrong);
                var kept = index.save(new CompoundTag(), lookup);
                h.assertTrue(kept.getInt("Format") == 3 && kept.get("Rooms").equals(broken.get("Rooms")), "Kept only " + kept);
            }

            // Either of them is reason enough. Without both it is what it was before.
            set.marks.reset(0);
            set.marks.reset(3);
            h.assertTrue(store.save(new CompoundTag(), lookup).getInt("Format") == 3, "They would lose the surges");
            set.boosts.getLast().surges = 0;
            set.tidy();
            h.assertTrue(store.save(new CompoundTag(), lookup).equals(old), "Something is left of it");
            set.marks.set(0, 0, 1);
            h.assertTrue(store.save(new CompoundTag(), lookup).getInt("Format") == 3, "They would forget what the player has said");
            set.marks.reset(0);
            r.room.away.put(GlobalPos.of(Level.NETHER, BlockPos.ZERO), new Marks.Left(new int[] {0, 1 << 12 | 1}, new ListTag()));
            h.assertTrue(store.save(new CompoundTag(), lookup).getInt("Format") == 3, "They would forget what the player has said about one that is out for now");
        } finally {
            r.shop.machines.clear();
        }
        h.succeed();
    }
    private static CompoundTag entry(CompoundTag index) {
        return index.getList("Rooms", Tag.TAG_COMPOUND).getCompound(0).getList("Workshops", Tag.TAG_COMPOUND).getCompound(0).getList("Machines", Tag.TAG_COMPOUND).getCompound(0);
    }

    /** Some mods let more of an item lie in a slot than a save may have. With a box like that named in any workshop, nothing about any room would be saved from then on. */
    @GameTest(template = "empty")
    public static void nobodyNamesWhatCannotBeSaved(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        var box = new ItemStack(Items.SHULKER_BOX);
        for (int count : new int[] {128, 64}) {
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.STONE, count))));
            for (String op : List.of("supply", "limit")) {
                var error = CoreActions.execute(r.owner, r.core, op, r.shop.id, 0, 0, "5", AEItemKey.of(box));
                var named = op.equals("supply") ? r.shop.supplies.getFirst().key : r.shop.limits.getFirst().key;
                h.assertTrue(count > 64 ? error != null && named == null : error == null && AEItemKey.of(box).equals(named), op + " with " + count + ": " + error);
                reread(h, r, 1);
            }
        }
        h.succeed();
    }

    /** The core a player places is ready to use, and still counts as untouched when recovering an older room. */
    @GameTest(template = "empty")
    public static void newCoreBringsOneWorkshop(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var core = r.relocate(r.top.above(3), r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        h.assertTrue(core.room().workshops.size() == 1 && core.room().isUnused(h.getLevel()), "A new core starts with one blank workshop");
        core.room().workshops.getFirst().bus = new ItemStack(Items.STICK);
        h.assertTrue(!core.room().isUnused(h.getLevel()), "A workshop holding something is in use");
        core.room().workshops.getFirst().bus = ItemStack.EMPTY;
        r.core.detach();
        r.ok(core.recover(r.owner, r.room.id));
        h.assertTrue(core.room() == r.room && r.room.workshops.size() == 1, "The blank workshop followed into the recovered room");
        h.succeed();
    }
}
