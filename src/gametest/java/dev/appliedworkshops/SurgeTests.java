package dev.appliedworkshops;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import com.buuz135.industrialforegoingsouls.block.SoulPipeBlock;
import com.buuz135.industrialforegoingsouls.block.tile.NetworkBlockEntity;
import com.buuz135.industrialforegoingsouls.block.tile.SoulLaserBaseBlockEntity;
import com.buuz135.industrialforegoingsouls.block.tile.SoulSurgeBlockEntity;
import com.hrznstudio.titanium.block.RotatableBlock;
import com.hrznstudio.titanium.block_network.NetworkManager;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;
import mekanism.common.lib.multiblock.IMultiblock;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemHandlerHelper;

/** Installed surges do the same work for the same souls as surges placed around a machine, and none is ever lost. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SurgeTests {
    private static ResourceLocation id(String id) { return new ResourceLocation(id); }
    private static Block block(String id) { return BuiltInRegistries.BLOCK.getOptional(id(id)).orElseThrow(); }
    private static Item item(String id) { return BuiltInRegistries.ITEM.getOptional(id(id)).orElseThrow(); }

    private static void put(ServerLevel level, BlockPos pos, String block) {
        level.setBlockAndUpdate(pos, block(block).defaultBlockState());
    }
    private static Machine store(AssetTests.Rig r, String block) {
        put(r.level, r.top, block);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        return r.shop.machines.get(r.shop.machines.size() - 1);
    }
    /** Blocks run once the entities of their chunk have been read, too, which happens on another thread. */
    private static boolean ticks(AssetTests.Rig r, Machine m) {
        long chunk = ChunkPos.asLong(m.pos);
        return r.storage.shouldTickBlocksAt(chunk) && r.storage.areEntitiesLoaded(chunk);
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void furnaceWorksAsWithSixSurgesAroundIt(GameTestHelper h) {
        compare(h, "minecraft:furnace", "minecraft:raw_iron", "minecraft:iron_ingot");
    }
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void mekanismWorksAsWithSixSurgesAroundIt(GameTestHelper h) {
        compare(h, "mekanism:enrichment_chamber", "minecraft:sand", "minecraft:gravel");
    }
    /** The same machine twice, for as long as one soul lasts: in the world with six real surges, and stored with six installed. */
    private static void compare(GameTestHelper h, String block, String input, String output) {
        var r = new AssetTests.Rig(h);
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, block);
        var placed = around(r.level, outside);
        put(r.level, r.top, block);
        var m = r.upload();
        m.surges = 6;
        var base = supply(r, 2);
        int period = SoulPort.soulTime(), first = period / 3;
        int[] made = new int[2];
        Runnable serve = () -> {
            made[0] += serve(r.level, outside, item(input), item(output));
            made[1] += serve(r.storage, m.pos, item(input), item(output));
        };
        IntConsumer check = ticks -> {
            int ours = 50 - r.room.souls - base.getSoulAmount(), theirs = 0, prepaid = 0;
            for (var one : placed) {
                theirs += 4 - one.base.getSoulAmount();
                prepaid += one.surge.saveWithoutMetadata().getInt("tickingTime");
            }
            // Six placed surges each take a soul at once, ours take one after the other. What was used up of them is the same.
            h.assertTrue(theirs * period - prepaid == 6 * ticks && ours * period - m.soulTime == 6 * ticks, "After " + ticks
                    + " ticks they burnt " + theirs + " souls with " + prepaid + " left, we " + ours + " with " + m.soulTime + " left");
            if (ticks == period) h.assertTrue(theirs == 6 && ours == 6, "Burnt " + theirs + " and " + ours + " souls");
            // Once in some five hundred runs, one of two compressors had just finished an item the other was still working on.
            h.assertTrue(Math.abs(made[0] - made[1]) <= 1 && made[0] > ticks / 10, "Finished " + made[0] + " in the world, " + made[1] + " stored");
            if (made[0] != made[1]) return;
            var there = r.level.getBlockEntity(outside).saveWithoutMetadata();
            var here = r.storage.getBlockEntity(m.pos).saveWithoutMetadata();
            h.assertTrue(there.equals(here), "Different progress: " + there + " and " + here);
        };
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            h.onEachTick(serve);
            serve.run();
            fill(base, 50);
            for (var one : placed) fill(one.base, 4);
        }).thenIdle(first).thenExecute(() -> check.accept(first))
                .thenIdle(period - first).thenExecute(() -> check.accept(period)).thenSucceed();
    }

    record Fed(SoulSurgeBlockEntity surge, SoulLaserBaseBlockEntity base) {}
    /** Six real surges, each with a pipe behind it that leads to a laser base of its own. Those only connect upwards. */
    static List<Fed> around(ServerLevel level, BlockPos pos) {
        return Arrays.stream(Direction.values()).map(side -> {
            level.setBlockAndUpdate(pos.relative(side), block("industrialforegoingsouls:soul_surge").defaultBlockState().setValue(RotatableBlock.FACING_ALL, side));
            BlockPos behind = pos.relative(side, 2), end = side == Direction.UP ? behind.east() : behind;
            pipe(level, behind);
            pipe(level, end);
            return new Fed((SoulSurgeBlockEntity) level.getBlockEntity(pos.relative(side)), base(level, end.below()));
        }).toList();
    }
    static void pipe(ServerLevel level, BlockPos pos) { level.setBlockAndUpdate(pos, block("industrialforegoingsouls:soul_network_pipe").defaultBlockState()); }
    static SoulLaserBaseBlockEntity base(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, block("industrialforegoingsouls:soul_laser_base").defaultBlockState());
        return (SoulLaserBaseBlockEntity) level.getBlockEntity(pos);
    }
    static void fill(SoulLaserBaseBlockEntity base, int souls) {
        var tag = base.saveWithoutMetadata();
        tag.putInt("soulAmount", souls);
        base.load(tag);
    }
    /** An empty laser base for the core, at the end of so many pipes. */
    private static SoulLaserBaseBlockEntity supply(AssetTests.Rig r, int pipes) {
        for (int i = 1; i <= pipes; i++) pipe(r.level, r.core.getBlockPos().west(i));
        return base(r.level, r.core.getBlockPos().west(pipes).below());
    }

    /** Takes out what is finished, then fills it up with ingredients and power. */
    static int serve(ServerLevel level, BlockPos pos, Item input, Item output) {
        var tile = level.getBlockEntity(pos);
        if (tile instanceof TileEntityMekanism machine) machine.getEnergyContainers(null).forEach(c -> c.setEnergy(c.getMaxEnergy()));
        int made = 0;
        for (var side : Direction.values()) {
            var items = Caps.at(level, ForgeCapabilities.ITEM_HANDLER, pos, side);
            if (items == null) continue;
            for (int i = 0; i < items.getSlots(); i++) {
                if (items.getStackInSlot(i).is(output)) made += items.extractItem(i, 64, false).getCount();
            }
            ItemHandlerHelper.insertItem(items, new ItemStack(input, 64), false);
            if (tile instanceof FurnaceBlockEntity) ItemHandlerHelper.insertItem(items, new ItemStack(Items.COAL, 64), false);
        }
        return made;
    }

    /**
     * This one goes by the block state it is handed. With one from before the last comb was finished, every further
     * extra tick would finish another. Also shows that the core delivers enough power for a machine this fast.
     */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void centrifugeFinishesNothingForFree(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        put(r.level, r.top, "productivebees:powered_centrifuge");
        var saved = r.level.getBlockEntity(r.top).saveWithoutMetadata();
        var upgrade = new ItemStack(item("productivebees:upgrade_time")).save(new CompoundTag());
        upgrade.putInt("Slot", 0);
        saved.getCompound("upgrades").getList("Items", Tag.TAG_COMPOUND).add(upgrade);
        r.level.getBlockEntity(r.top).load(saved);
        int comb = 80, ticks = 130 * (1 + 6 * SoulPort.extraTicks()); // 100 without the upgrade.
        var m = r.upload();
        m.surges = 6;
        h.onEachTick(() -> r.core.receiveEnergy(100_000, false));
        h.startSequence().thenIdle(20).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            serve(r.storage, m.pos, Items.HONEYCOMB, item("productivebees:wax"));
            r.room.souls = 50;
        }).thenIdle(130).thenExecute(() -> {
            int wax = serve(r.storage, m.pos, Items.HONEYCOMB, item("productivebees:wax"));
            // One more tick between two combs, to start the next one.
            h.assertTrue(wax <= ticks / comb && wax >= ticks / (comb + 1) - 1, "Finished " + wax + " combs of " + comb + " ticks in " + ticks);
        }).thenSucceed();
    }

    /** What was only just put down has not been loaded by its own level yet, let alone ticked. Nobody else may do that first. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void arrivingMachinesStartByThemselves(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var first = store(r, "minecraft:furnace");
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, first), "Room not ticking")).thenExecute(() -> {
            var m = store(r, "minecraft:furnace");
            light(r, m);
            m.surges = 6;
            r.room.souls = 1;
            SoulBoost.tick(r.core, r.room, WorkshopPower.tick(r.core, r.room));
            h.assertTrue(ticks(r, m) && r.room.souls == 1 && furnace(r, m).getItem(1).getCount() == 64, "Sped up at once");
        }).thenIdle(60).thenExecute(() -> h.assertTrue(r.room.souls == 0 && worked(r, r.shop.machines.get(r.shop.machines.size() - 1)) > 1000, "Never sped up"))
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void soulsRunOutAndComeBack(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        light(r, m);
        m.surges = 6;
        int[] before = new int[1];
        int soul = SoulPort.soulTime() * SoulPort.extraTicks();
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking"))
                .thenExecute(() -> before[0] = worked(r, m)).thenIdle(20).thenExecute(() -> {
            h.assertTrue(worked(r, m) - before[0] == 20 && m.soulTime == 0, "Sped up without souls");
            h.assertTrue(described(r, m).getBoolean("hungry") && described(r, m).getBoolean("boostable"), "Nobody says that souls are missing");
            r.room.souls = 1;
            before[0] = worked(r, m);
        }).thenIdle(60).thenExecute(() -> {
            h.assertTrue(r.room.souls == 0 && m.soulTime == 0 && worked(r, m) - before[0] == 60 + soul,
                    "One soul was worth " + (worked(r, m) - before[0] - 60) + " ticks, not " + soul);
            // Surges burn on, no matter whether the machine has anything to do.
            furnace(r, m).setItem(0, ItemStack.EMPTY);
            r.room.souls = 2;
        }).thenIdle(70).thenExecute(() -> {
            h.assertTrue((2 - r.room.souls) * SoulPort.soulTime() - m.soulTime == 6 * 70, "An idle machine burnt something else");
            h.assertTrue(!described(r, m).getBoolean("hungry"), "Still complains after souls came back");
        }).thenSucceed();
    }

    private static void light(AssetTests.Rig r, Machine m) {
        furnace(r, m).setItem(0, new ItemStack(Items.RAW_IRON, 64));
        furnace(r, m).setItem(1, new ItemStack(Items.COAL, 64));
    }
    /** How many times a furnace that started with 64 coal has ticked since it was lit. */
    private static int worked(AssetTests.Rig r, Machine m) {
        return (64 - furnace(r, m).getItem(1).getCount()) * 1600
                - furnace(r, m).saveWithoutMetadata().getInt("BurnTime");
    }
    private static FurnaceBlockEntity furnace(AssetTests.Rig r, Machine m) { return (FurnaceBlockEntity) r.storage.getBlockEntity(m.pos); }
    private static CompoundTag described(AssetTests.Rig r, Machine m) {
        var entry = new CompoundTag();
        SoulBoost.describe(entry, r.storage, m);
        return entry;
    }

    @GameTest(template = "empty")
    public static void soulPipeFillsTheCoreAndCannotDrainIt(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 3;
        var base = supply(r, 2);
        BlockPos end = r.core.getBlockPos().west(2);
        r.level.setBlockAndUpdate(end.west(), block("industrialforegoingsouls:soul_surge").defaultBlockState().setValue(RotatableBlock.FACING_ALL, Direction.EAST));
        var placed = (SoulSurgeBlockEntity) r.level.getBlockEntity(end.west());
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            h.assertTrue(placed.getNetwork() == ((NetworkBlockEntity<?>) r.level.getBlockEntity(end.east())).getNetwork() && placed.getNetwork() == base.getNetwork(), "Pipes not connected");
            for (var side : Direction.values()) {
                var pipe = (SoulPipeBlock) block("industrialforegoingsouls:soul_network_pipe");
                r.level.setBlockAndUpdate(r.core.getBlockPos().relative(side), pipe.defaultBlockState());
                r.level.neighborChanged(r.core.getBlockPos().relative(side), pipe, r.core.getBlockPos());
                h.assertTrue(r.level.getBlockState(r.core.getBlockPos().relative(side)).getValue(SoulPipeBlock.DIRECTIONS.get(side.getOpposite())) == SoulPipeBlock.PipeState.BLOCK, "A pipe does not reach out for the core on side " + side);
                if (side != Direction.WEST) r.level.removeBlock(r.core.getBlockPos().relative(side), false);
            }
            fill(base, 8);
        }).thenIdle(10).thenExecute(() -> {
            int theirs = placed.saveWithoutMetadata().getInt("tickingTime");
            h.assertTrue(r.room.souls == 3 && m.soulTime > 0 && theirs > 0 && base.getSoulAmount() == 3,
                    "Expected 3 souls waiting, 1 burning on each side and 3 in the base, not " + r.room.souls + "/" + m.soulTime + "/" + theirs + "/" + base.getSoulAmount());
            m.surges = 0;
            fill(base, 0);
            var tag = placed.saveWithoutMetadata();
            tag.putInt("tickingTime", 0);
            placed.load(tag);
        }).thenIdle(10).thenExecute(() -> h.assertTrue(r.room.souls == 3 && placed.saveWithoutMetadata().getInt("tickingTime") == 0, "Somebody took souls out of the core: " + r.room.souls)).thenSucceed();
    }

    /** Sums up what became of all the souls that there were: in the bases, waiting in the core, or burnt for the furnace, which has to have run for all of that. */
    private static final class Count {
        final AssetTests.Rig r;
        final Machine m;
        final List<SoulLaserBaseBlockEntity> bases;
        private int all, work;
        private long since;

        Count(AssetTests.Rig r, Machine m, SoulLaserBaseBlockEntity... bases) {
            this.r = r;
            this.m = m;
            this.bases = List.of(bases);
        }
        void start() {
            all = left();
            work = worked(r, m);
            since = r.level.getGameTime();
        }
        /** What a machine has got out of them, in ticks. */
        int extra() { return worked(r, m) - work - (int) (r.level.getGameTime() - since); }
        int left() { return r.room.souls + bases.stream().filter(base -> !base.isRemoved()).mapToInt(SoulLaserBaseBlockEntity::getSoulAmount).sum(); }
        void check(int lost) {
            int burnt = all - lost - left();
            r.h.assertTrue(burnt * SoulPort.soulTime() - m.soulTime == extra() / SoulPort.extraTicks() && extra() % SoulPort.extraTicks() == 0,
                    burnt + " souls of " + all + " burnt, with " + m.soulTime + " ticks to go, but it ran for " + extra() + " more");
        }
    }

    /** The core meets the same pipes on four sides, and a second base right under it that is connected to nothing else. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void eachSoulIsBurntOnce(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        light(r, m);
        m.surges = 6;
        BlockPos core = r.core.getBlockPos();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0) pipe(r.level, core.offset(x, 0, z));
        var count = new Count(r, m, base(r.level, core.offset(-1, -1, -1)), base(r.level, core.below()));
        boolean[] on = new boolean[1];
        h.onEachTick(() -> { if (on[0]) count.check(0); });
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            var networks = NetworkManager.get(r.level);
            h.assertTrue(networks.getElement(core.west()).getNetwork() == networks.getElement(core.east()).getNetwork() && networks.getElement(core.north()).getNetwork() == count.bases.get(0).getNetwork()
                    && count.bases.get(0).getNetwork() != count.bases.get(1).getNetwork(), "Connected in another way");
            count.bases.forEach(base -> fill(base, 3));
            count.start();
            on[0] = true;
        }).thenIdle(SoulPort.soulTime() + 20).thenExecute(() -> h.assertTrue(count.left() == 0 && m.soulTime == 0 && count.extra() == 6 * SoulPort.soulTime() * SoulPort.extraTicks(),
                "Six souls were worth " + count.extra() + ", left " + count.left())).thenSucceed();
    }

    /** Broken, or only cut off: from then on there is nothing more to be had from it. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void aBaseThatIsGoneGivesNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        light(r, m);
        m.surges = 2;
        BlockPos core = r.core.getBlockPos();
        var broken = supply(r, 1);
        for (int i = 1; i <= 3; i++) pipe(r.level, core.east(i));
        var cut = base(r.level, core.east(3).below());
        var count = new Count(r, m, broken, cut);
        int[] kept = new int[1];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m), "Room not ticking")).thenExecute(() -> {
            fill(broken, 100);
            count.start();
        }).thenIdle(10).thenExecute(() -> {
            count.check(0);
            kept[0] = broken.getSoulAmount();
            h.assertTrue(kept[0] < 100, "It gives nothing at all");
            r.level.removeBlock(broken.getBlockPos(), false);
            // Cut off in the very tick in which it was connected, before its network has heard of it.
            r.level.removeBlock(cut.getBlockPos(), false);
            r.level.removeBlock(core.east(3), false);
            pipe(r.level, core.east(3));
            fill(base(r.level, core.east(3).below()), 50);
            r.level.removeBlock(core.east(2), false);
        }).thenIdle(SoulPort.soulTime()).thenExecute(() -> {
            // Of what it had already taken, two were waiting in the core.
            count.check(kept[0]);
            int there = ((SoulLaserBaseBlockEntity) r.level.getBlockEntity(core.east(3).below())).getSoulAmount();
            h.assertTrue(there == 50, "Took " + (50 - there) + " souls from one that is not connected");
            h.assertTrue(r.room.souls == 0 && m.soulTime < SoulPort.soulTime(), "Still has " + r.room.souls);
        }).thenIdle(SoulPort.soulTime() / 2).thenExecute(() -> {
            h.assertTrue(m.soulTime == 0 && described(r, m).getBoolean("hungry") && count.extra() == (100 - kept[0]) * SoulPort.soulTime() * SoulPort.extraTicks(), "They were worth " + count.extra());
            pipe(r.level, core.east(2));
        }).thenIdle(5).thenExecute(() -> {
            int there = ((SoulLaserBaseBlockEntity) r.level.getBlockEntity(core.east(3).below())).getSoulAmount();
            h.assertTrue(there == 50 - 3 && r.room.souls == 2, "Connected again it has " + there + ", and the core " + r.room.souls);
        }).thenSucceed();
    }

    /** The pipes know of a base far away, but nobody is there. Its souls are not to be had, and it is not woken up for them. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void aBaseThatIsNotLoadedGivesNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        // As far from all tests as from its own base. A chunk that runs needs its neighbours, and those need theirs.
        BlockPos at = new BlockPos(20_007, 80, 20_007), far = at.east(16 * 6);
        IntConsumer load = on -> { for (int x = 1; x <= 6; x++) r.level.setChunkForced((at.getX() >> 4) + x, at.getZ() >> 4, on == 1); };
        r.level.setChunkForced(at.getX() >> 4, at.getZ() >> 4, true);
        load.accept(1);
        r.owner.setPos(at.getX() + 0.5, at.getY(), at.getZ() - 1.5);
        var core = r.relocate(at, r.owner, new ItemStack(AppliedWorkshops.CORE.get()));
        r.level.setBlockAndUpdate(at.above(), Blocks.FURNACE.defaultBlockState());
        var shop = core.room().workshops.get(0);
        r.ok(MachineMover.upload(core, shop, r.owner));
        var m = shop.machines.get(0);
        for (int x = 1; at.getX() + x <= far.getX(); x++) pipe(r.level, at.east(x));
        fill(base(r.level, far.below()), 40);
        int[] left = new int[1];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> h.assertTrue(ticks(r, m) && core.room() != null, "Room not ticking")).thenExecute(() -> m.surges = 1).thenIdle(5).thenExecute(() -> {
            left[0] = ((SoulLaserBaseBlockEntity) r.level.getBlockEntity(far.below())).getSoulAmount();
            h.assertTrue(left[0] == 38 && core.room().souls == 1 && m.soulTime > 0, "At the end of its pipes there are " + left[0] + " of 40, in the core " + core.room().souls);
            load.accept(0);
        }).thenWaitUntil(() -> h.assertTrue(!r.level.isLoaded(far), "Still there")).thenExecute(() -> {
            core.room().souls = 0;
            m.soulTime = 0;
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(core.room().souls == 0 && m.soulTime == 0 && !r.level.isLoaded(far), "It gave " + core.room().souls + ", loaded " + r.level.isLoaded(far));
            load.accept(1);
        }).thenWaitUntil(() -> h.assertTrue(core.room().souls == 1 && m.soulTime > 0, "Back, but gives nothing")).thenExecute(() -> {
            int there = ((SoulLaserBaseBlockEntity) r.level.getBlockEntity(far.below())).getSoulAmount();
            h.assertTrue(there == left[0] - 2, "Of " + left[0] + " there are " + there);
            load.accept(0);
            r.level.setChunkForced(at.getX() >> 4, at.getZ() >> 4, false);
        }).thenSucceed();
    }

    /** A base does not say that it has changed. Unless we do, it may have the soul again after a restart. */
    @GameTest(template = "empty")
    public static void whatWasTakenIsSaved(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var base = supply(r, 1);
        fill(base, 2);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            var chunk = r.level.getChunkAt(base.getBlockPos());
            chunk.setUnsaved(false);
            h.assertTrue(SoulPort.take(r.core) && base.getSoulAmount() == 1 && chunk.isUnsaved(), "Nobody will save it, with " + base.getSoulAmount());
            chunk.setUnsaved(false);
            h.assertTrue(SoulPort.take(r.core) && !SoulPort.take(r.core) && base.getSoulAmount() == 0 && chunk.isUnsaved(), "It gives more than it has: " + base.getSoulAmount());
        }).thenSucceed();
    }

    /** Every surge the test owner has, wherever it is. No click may ever change this. */
    private static int all(AssetTests.Rig r) {
        var held = r.owner.containerMenu.getCarried();
        return r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) + (SoulBoost.isSurge(held) ? held.getCount() : 0)
                + r.shop.machines.stream().mapToInt(m -> m.surges).sum();
    }
    private static Component click(AssetTests.Rig r, Machine m, int button) {
        int before = all(r);
        var error = CoreActions.execute(r.owner, r.core, "surge", r.shop.id, 0, button, m.id.toString());
        r.h.assertTrue(all(r) == before, "Button " + button + " made " + before + " surges into " + all(r));
        return error;
    }

    @GameTest(template = "empty")
    public static void clicksWorkLikeOnASlotForSix(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var furnace = store(r, "minecraft:furnace");
        var inscriber = store(r, "ae2:inscriber");
        var menu = r.menu();
        menu.setCarried(SoulBoost.items(10));
        r.ok(click(r, furnace, 1));
        h.assertTrue(furnace.surges == 1 && menu.getCarried().getCount() == 9, "Right click puts in one");
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 6 && menu.getCarried().getCount() == 4, "Left click fills up to six");
        h.assertTrue(AppliedWorkshops.message("surges_full").equals(click(r, furnace, 0)) && furnace.surges == 6, "Seventh surge accepted");
        h.assertTrue(AppliedWorkshops.message("surge_never").equals(click(r, inscriber, 0)) && inscriber.surges == 0,
                "AE2 machines do not tick, so there is nothing to speed up");
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, furnace, 1));
        h.assertTrue(furnace.surges == 5 && menu.getCarried().getCount() == 1, "Right click takes one");
        menu.setCarried(ItemStack.EMPTY);
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 0 && menu.getCarried().getCount() == 5, "Left click takes them all");
        ItemStack named = SoulBoost.items(2);
        named.setHoverName(Component.literal("Keep"));
        menu.setCarried(named.copy());
        r.ok(click(r, furnace, 0));
        h.assertTrue(furnace.surges == 0 && ItemStack.matches(named, menu.getCarried()), "A renamed surge would come back as a plain one");
        // Whatever got in there must come out again, even if the machine cannot be sped up any more.
        menu.setCarried(ItemStack.EMPTY);
        inscriber.surges = 4;
        r.ok(click(r, inscriber, 2));
        h.assertTrue(inscriber.surges == 0 && r.owner.getInventory().countItem(SoulBoost.items(1).getItem()) == 4, "Shift click moves them to the inventory");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void shiftClickSharesThemEvenly(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var first = store(r, "ae2:inscriber");
        var inv = r.owner.getInventory();
        var menu = r.menu();
        menu.broadcastChanges();
        inv.setItem(9, SoulBoost.items(7));
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(inv.getItem(9).getCount() == 7 && first.surges == 0, "Nothing here takes them, so they stay where they are");
        var rich = store(r, "minecraft:furnace");
        var poor = store(r, "minecraft:blast_furnace");
        rich.surges = 3;
        int before = all(r);
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 5 && poor.surges == 5 && first.surges == 0 && inv.getItem(9).isEmpty() && all(r) == before,
                "Seven more on 3 and 0 gave " + rich.surges + " and " + poor.surges);
        inv.setItem(9, SoulBoost.items(64));
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 6 && poor.surges == 6 && inv.getItem(9).getCount() == 62, "More than six fit, or some got lost");
        menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        h.assertTrue(rich.surges == 6 && poor.surges == 6 && inv.getItem(9).getCount() == 62, "A full workshop took more");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void takingAMachineBackReturnsItsSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        var items = r.owner.getInventory().items;
        for (int i = 0; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
        items.set(3, SoulBoost.items(60)); // Room for four.
        h.assertTrue(AppliedWorkshops.message("inventory_full").equals(MachineMover.withdraw(r.core, r.shop, m, r.owner)), "No warning");
        h.assertTrue(m.surges == 5 && r.shop.machines.contains(m) && r.level.isEmptyBlock(r.top)
                && r.storage.getBlockEntity(m.pos) instanceof FurnaceBlockEntity && items.get(3).getCount() == 60, "It moved all the same");
        items.set(7, SoulBoost.items(63));
        r.withdraw(m);
        h.assertTrue(r.level.getBlockEntity(r.top) instanceof FurnaceBlockEntity && items.get(3).getCount() + items.get(7).getCount() == 128,
                "Surges did not come back with their machine");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void pickingAMachineUpBringsItsSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        var items = r.owner.getInventory().items;
        for (int i = 1; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
        h.assertTrue(AppliedWorkshops.message("inventory_full").equals(MachineMover.pickUp(r.core, r.shop, m, r.owner)), "Room for the furnace, but not for its surges");
        h.assertTrue(m.surges == 5 && r.shop.machines.contains(m) && r.storage.getBlockEntity(m.pos) instanceof FurnaceBlockEntity && items.get(0).isEmpty(), "It moved all the same");
        items.set(3, SoulBoost.items(59));
        r.ok(MachineMover.pickUp(r.core, r.shop, m, r.owner));
        h.assertTrue(items.get(0).is(Items.FURNACE) && items.get(3).getCount() == 64 && r.shop.machines.isEmpty(), "Surges did not come along with their machine");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void anotherMachineLikeThisComesWithoutSurges(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 4;
        r.owner.getInventory().add(new ItemStack(Items.FURNACE));
        r.owner.getInventory().add(SoulBoost.items(3));
        r.ok(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 1, m.id.toString()));
        h.assertTrue(r.shop.machines.size() == 2 && r.shop.machines.get(r.shop.machines.size() - 1).surges == 0 && m.surges == 4 && all(r) == 7,
                "Copied or charged surges: " + r.shop.machines.get(r.shop.machines.size() - 1).surges);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void surgesAndSoulsStayWithTheirRoom(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "minecraft:furnace");
        m.surges = 5;
        r.room.souls = 7;
        // Both ends of the way back get taken, so the machine is sealed and then finds another bay by itself.
        AssetTests.whenGone(r.storage.getBlockEntity(m.pos), () -> {
            r.storage.setBlockAndUpdate(m.pos, Blocks.OBSIDIAN.defaultBlockState());
            r.level.setBlockAndUpdate(r.top, Blocks.STONE.defaultBlockState());
        });
        r.denied(MachineMover.withdraw(r.core, r.shop, m, r.owner));
        r.storage.removeBlock(m.pos, false);
        var back = r.shop.machines.get(0);
        h.assertTrue(back != m && back.surges == 5 && r.owner.getInventory().isEmpty(), "Sealing lost or doubled surges: " + back.surges);
        var read = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag())).byId(r.room.id);
        h.assertTrue(read.souls == 7 && read.workshops.get(0).machines.get(0).surges == 5, "Not saved: " + read.souls);
        r.level.removeBlock(r.core.getBlockPos(), false);
        var core = r.place(r.core.getBlockPos().south(2), r.owner);
        core.room().souls = 2;
        r.ok(core.recover(r.owner, r.room.id));
        h.assertTrue(core.room() == r.room && r.room.souls == 9 && back.surges == 5, "Another core did not find everything again");
        r.ok(MachineMover.withdraw(core, r.shop, back, r.owner));
        h.assertTrue(all(r) == 5, "Expected five surges back, got " + all(r));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void whatCannotBeSpedUpBurnsNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = store(r, "ae2:inscriber");
        m.surges = 6;
        r.room.souls = 5;
        h.assertTrue(!described(r, m).getBoolean("boostable"), "AE2 machines have no ticker");
        var corner = h.absolutePos(new BlockPos(12, 5, 12));
        for (var id : new String[] {"industrialforegoingsouls:soul_surge", "appliedworkshops:core"}) {
            r.level.setBlockAndUpdate(corner, block(id).defaultBlockState());
            var state = r.level.getBlockState(corner);
            h.assertTrue(state.getTicker(r.level, r.level.getBlockEntity(corner).getType()) != null
                    && SoulBoost.target(r.level, new Machine(corner, Direction.NORTH, new ItemStack(state.getBlock()))) == null, id + " must stay as it is");
        }
        // Each list alone has to be enough to keep other mods' accelerators off the core.
        var tags = AppliedWorkshops.CORE.get().builtInRegistryHolder().tags().map(tag -> tag.location().toString()).toList();
        h.assertTrue(tags.contains("industrialforegoingsouls:cant_accelerate") && tags.contains("forge:tick_acceleration_disallowed"), "Core only in " + tags);
        h.startSequence().thenIdle(20).thenExecute(() -> h.assertTrue(r.room.souls == 5 && m.soulTime == 0, "Burnt souls for nothing")).thenSucceed();
    }

    /** One part of an installation does all the work. It has to be found from wherever the player clicked first. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void installationsRunTheirOneWorkingBlock(GameTestHelper h) {
        var level = h.getLevel();
        // Immersive Engineering: every part belongs to one master.
        var oven = MultiblockHandler.getByUniqueName(id("immersiveengineering:multiblocks/coke_oven"));
        var ie = h.absolutePos(new BlockPos(1, 2, 1));
        for (var part : oven.getStructure(level)) level.setBlockAndUpdate(ie.offset(part.pos()), part.state());
        h.assertTrue(oven.createStructure(level, ie.offset(oven.getTriggerOffset()), Direction.SOUTH, h.makeMockPlayer()),
                "Coke oven did not form");
        // Mekanism: whichever part noticed that the tank is complete.
        var mek = h.absolutePos(new BlockPos(1, 2, 8));
        for (var at : BlockPos.betweenClosed(mek, mek.offset(2, 2, 2))) {
            if (!at.equals(mek.offset(1, 1, 1))) level.setBlockAndUpdate(at, block("mekanism:dynamic_tank").defaultBlockState());
        }
        h.startSequence().thenIdle(30).thenExecute(() -> {
            BlockPos master = null;
            for (var at : BlockPos.betweenClosed(ie, ie.offset(2, 2, 2))) {
                var found = target(h, ie, at);
                h.assertTrue(found != null && (master == null || master.equals(found)), "Coke oven part " + at + " led to " + found);
                master = found;
            }
            for (var at : BlockPos.betweenClosed(mek, mek.offset(2, 2, 2))) {
                if (at.equals(mek.offset(1, 1, 1))) continue;
                var found = target(h, mek, at);
                h.assertTrue(found != null && ((IMultiblock<?>) level.getBlockEntity(found)).isMaster(), "Tank part " + at + " led to " + found);
            }
            h.assertTrue(target(h, h.absolutePos(BlockPos.ZERO), h.absolutePos(new BlockPos(7, 10, 7))) == null, "Sped up thin air");
            level.removeBlock(mek, false); // The tank falls apart.
        }).thenIdle(30).thenExecute(() -> h.assertTrue(target(h, mek, mek.offset(2, 2, 2)) == null, "A broken tank still has a master")).thenSucceed();
    }
    private static BlockPos target(GameTestHelper h, BlockPos corner, BlockPos main) {
        var size = new BlockPos(16, 12, 16);
        var set = new Machine(UUID.randomUUID(), corner, Direction.NORTH, ItemStack.EMPTY,
                new Area(size, 1, null, new BlockPos(main.subtract(corner))));
        var tile = SoulBoost.target(h.getLevel(), set);
        return tile == null ? null : tile.getBlockPos();
    }
}
