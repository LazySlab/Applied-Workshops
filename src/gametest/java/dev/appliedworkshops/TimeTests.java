package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;
import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;
import static dev.appliedworkshops.FeedTests.COPPER;
import static dev.appliedworkshops.FeedTests.IRON;
import static dev.appliedworkshops.FeedTests.RAW;
import static dev.appliedworkshops.FeedTests.RAW_COPPER;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.direwolf20.justdirethings.common.items.TimeWand;
import com.direwolf20.justdirethings.setup.Registration;
import com.direwolf20.justdirethings.util.MiscTools;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.mangorage.tiab.common.api.ICommonTimeInABottleAPI;

/** A click with a bottle of time or a time wand on a stored machine comes to the same as one on that machine out in the world. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class TimeTests {
    private static final String FURNACE = "minecraft:furnace", CHAMBER = "mekanism:enrichment_chamber", SMELTER = "mekanism:energized_smelter", INSCRIBER = "ae2:inscriber";
    /** Coal would do, but a smelter of Mekanism makes something else of that. */
    private static final AEItemKey FUEL = AEItemKey.of(Items.BLAZE_ROD);
    private static final int USE = 600, PLENTY = 10_000_000;

    static ItemStack bottle(int ticks) {
        var mod = ICommonTimeInABottleAPI.COMMON_API.get();
        var stack = new ItemStack(mod.getRegistration().getTiabItem().asItem());
        stack.set(mod.getRegistration().getStoredTime(), mod.createStoredTimeComponent(ticks, ticks));
        return stack;
    }
    static ItemStack wand(int energy, int fluid) {
        var stack = new ItemStack(Registration.TimeWand.get());
        var battery = stack.getCapability(Capabilities.EnergyStorage.ITEM);
        while (energy > 0) {
            int more = battery.receiveEnergy(energy, false);
            if (more == 0) throw new IllegalStateException("It holds no more than " + battery.getEnergyStored());
            energy -= more;
        }
        if (fluid > 0) stack.getCapability(Capabilities.FluidHandler.ITEM).fill(new FluidStack(Registration.TIME_FLUID_SOURCE.get(), fluid), FluidAction.EXECUTE);
        return stack;
    }
    static ItemStack bottle() { return bottle(PLENTY); }
    static ItemStack wand() { return wand(100_000, 8000); }
    /** Out in the world, where the block does not get in the way of it. */
    private static void use(ServerPlayer player, BlockPos pos, ItemStack held) {
        if (held.getItem() instanceof TimeWand wand) wand.spawnEntity(player.level(), player, pos, held);
        else held.useOn(new UseOnContext(player.level(), player, InteractionHand.MAIN_HAND, held, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)));
    }

    /** Nothing is free for this one. */
    private static AssetTests.Rig survivor(GameTestHelper h) { return survivor(new AssetTests.Rig(h)); }
    private static AssetTests.Rig survivor(AssetTests.Rig r) {
        r.owner.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(4));
        r.menu();
        return r;
    }
    private static void put(ServerLevel level, BlockPos pos, String id) {
        level.setBlockAndUpdate(pos, AutoRig.block(id).defaultBlockState());
        level.getBlockEntity(pos).applyComponentsFromItemStack(new ItemStack(AutoRig.block(id)));
    }
    private static Machine store(AssetTests.Rig r, String id) {
        put(r.level, r.top, id);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        return r.shop.machines.getLast();
    }
    private static void ticks(AssetTests.Rig r, BlockPos pos) {
        r.h.assertTrue(r.storage.shouldTickBlocksAt(pos) && r.storage.areEntitiesLoaded(ChunkPos.asLong(pos)), "Room not ticking");
    }

    private static Component click(AssetTests.Rig r, Machine m, int slot) { return CoreActions.execute(r.owner, r.core, "time", r.shop.id, slot, 0, m.id.toString()); }
    private static Component click(AssetTests.Rig r, Machine m, int slot, ItemStack held) {
        r.owner.containerMenu.setCarried(held);
        return click(r, m, slot);
    }
    private static ItemStack held(AssetTests.Rig r) { return r.owner.containerMenu.getCarried(); }
    private static void went(AssetTests.Rig r, Component told) { r.h.assertTrue(told != null && TimeBoost.went(told), "It says: " + told); }
    private static void refused(AssetTests.Rig r, Machine m, int slot, ItemStack held, Component why) {
        var before = held.copy();
        int there = on(r.storage, m.box()).size();
        var told = click(r, m, slot, held);
        r.h.assertTrue(why.equals(told), "It says " + told + ", not " + why);
        r.h.assertTrue(ItemStack.matches(before, held(r)) && on(r.storage, m.box()).size() == there, "But it has cost him something, or done something");
    }
    static List<Entity> on(ServerLevel level, BlockPos pos) { return on(level, new BoundingBox(pos)); }
    /** Also what is only just outside of it. */
    private static List<Entity> on(ServerLevel level, BoundingBox box) { return level.getEntities((Entity) null, AABB.of(box).inflate(0.5), TimeBoost::is); }

    private static CompoundTag described(AssetTests.Rig r, Machine m) {
        var entry = new CompoundTag();
        TimeBoost.describe(entry, r.storage, m, TimeBoost.running(r.storage));
        return entry;
    }
    private static List<CompoundTag> times(CompoundTag entry) { return entry.getList("times", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList(); }
    /** So many times faster, and for how much longer. */
    private static List<Long> running(AssetTests.Rig r, Machine m) {
        return times(described(r, m)).stream().flatMap(one -> Stream.of((long) one.getInt("speed"), one.getLong("until") - r.storage.getGameTime())).toList();
    }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void furnaceWithABottle(GameTestHelper h) { compare(h, FURNACE, Items.RAW_IRON, Items.IRON_INGOT, bottle(), bottle()); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void furnaceWithAWand(GameTestHelper h) { compare(h, FURNACE, Items.RAW_IRON, Items.IRON_INGOT, wand(), wand()); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void chamberWithABottle(GameTestHelper h) { compare(h, CHAMBER, Items.SAND, Items.GRAVEL, bottle(), bottle()); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void chamberWithAWand(GameTestHelper h) { compare(h, CHAMBER, Items.SAND, Items.GRAVEL, wand(), wand()); }

    /** The same machine twice, clicked on at the same time until it gets no faster, and then until all of that has passed. */
    private static void compare(GameTestHelper h, String id, Item input, Item output, ItemStack theirs, ItemStack ours) {
        var r = survivor(h);
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, id);
        var m = store(r, id);
        var regs = r.level.registryAccess();
        int[] made = new int[2];
        Runnable same = () -> {
            var there = r.level.getBlockEntity(outside).saveWithoutMetadata(regs);
            var here = r.storage.getBlockEntity(m.pos).saveWithoutMetadata(regs);
            h.assertTrue(made[0] == made[1] && there.equals(here), "Finished " + made[0] + " in the world and " + made[1] + " stored: " + there + " and " + here);
            h.assertTrue(ItemStack.matches(theirs, held(r)), "It has cost " + held(r).getComponents() + " here, and " + theirs.getComponents() + " there");
            var both = Stream.of(on(r.level, outside), on(r.storage, m.pos)).map(all -> all.stream().map(one -> one.saveWithoutId(new CompoundTag())).map(tag -> List.of(tag.getInt("timeRate"), tag.getInt("tickSpeed"), tag.getInt("remainingTime"))).toList()).toList();
            h.assertTrue(both.getFirst().size() <= 1 && both.getFirst().equals(both.getLast()), "There it runs like this, and here like that: " + both);
        };
        var steps = h.startSequence().thenIdle(10).thenWaitUntil(() -> ticks(r, m.pos)).thenExecute(() -> {
            r.owner.containerMenu.setCarried(ours);
            Runnable serve = () -> {
                made[0] += SurgeTests.serve(r.level, outside, input, output);
                made[1] += SurgeTests.serve(r.storage, m.pos, input, output);
            };
            serve.run();
            h.onEachTick(serve);
        }).thenIdle(20).thenExecute(same);
        for (int speed = 2; speed <= 256; speed *= 2) {
            int wanted = speed;
            steps = steps.thenExecute(() -> {
                use(r.owner, outside, theirs);
                var told = click(r, m, 0);
                went(r, told);
                var says = ((TranslatableContents) told.getContents()).getArgs();
                h.assertTrue(says[1].equals(wanted) && says[2].equals(Math.ceilDiv(on(r.level, outside).getFirst().saveWithoutId(new CompoundTag()).getInt("remainingTime"), 20)), "It says " + told + ", not " + wanted);
                same.run();
            }).thenIdle(20).thenExecute(same);
        }
        steps.thenExecute(() -> {
            refused(r, m, 0, held(r), message("time_full"));
            made[0] = made[1] = 0;
        }).thenWaitUntil(() -> h.assertTrue(on(r.level, outside).isEmpty(), "Still running")).thenExecute(() -> {
            same.run();
            h.assertTrue(made[0] > 200, "Only " + made[0] + " with all that");
        }).thenIdle(20).thenExecute(same).thenSucceed();
    }

    /** It uses up its battery several times over in one of these ticks. Out in the world a cable fills that up once in a tick at best, and so do we. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void onOurPower(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = survivor(rig.r);
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, CHAMBER);
        FeedTests.QUICK.accept(r.level.getBlockEntity(outside));
        var m = rig.upload(CHAMBER, FeedTests.QUICK);
        var held = List.of(bottle(), wand());
        int[] made = new int[2];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ticks(r, m.pos)).thenExecute(() -> {
            for (var theirs : List.of(bottle(), wand())) for (int i = 0; i < 8; i++) use(r.owner, outside, theirs);
            for (var ours : held) for (int i = 0; i < 8; i++) went(r, click(r, m, 0, ours));
            h.onEachTick(() -> {
                r.core.receiveEnergy(Integer.MAX_VALUE, false);
                made[0] += SurgeTests.serve(r.level, outside, Items.SAND, Items.GRAVEL);
                made[1] += SurgePowerTests.serve(r.storage, m.pos, Items.SAND, Items.GRAVEL);
            });
        }).thenIdle(20).thenExecute(() -> made[0] = made[1] = 0).thenIdle(100).thenExecute(() ->
                h.assertTrue(made[0] >= 20 && Math.abs(made[0] - made[1]) <= 1, "In 100 ticks it made " + made[1] + ", and " + made[0] + " in the world")).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void whyABottleDoesNothing(GameTestHelper h) {
        var r = survivor(h);
        var furnace = store(r, FURNACE);
        var inscriber = store(r, INSCRIBER);
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, INSCRIBER);
        h.startSequence().thenIdle(10).thenWaitUntil(() -> {
            ticks(r, furnace.pos);
            ticks(r, inscriber.pos);
        }).thenExecute(() -> {
            refused(r, furnace, 0, bottle(USE - 1), message("time_short"));
            refused(r, furnace, 1, bottle(), message("invalid"));
            refused(r, furnace, -1, bottle(), message("invalid"));
            refused(r, furnace, 0, ItemStack.EMPTY, message("invalid"));
            refused(r, furnace, 0, new ItemStack(Items.CLOCK), message("invalid"));
            went(r, click(r, furnace, 0, bottle(USE)));
            h.assertTrue(ItemStack.matches(held(r), withTotal(0, USE)) && running(r, furnace).equals(List.of(2L, (long) USE)), "Left is " + held(r).getComponents() + ", and it runs at " + running(r, furnace));
            refused(r, furnace, 0, held(r), message("time_short"));
            h.assertTrue(running(r, furnace).equals(List.of(2L, (long) USE)), "Now it runs at " + running(r, furnace));
            // It takes the time all the same, as it does out there.
            var theirs = bottle();
            use(r.owner, outside, theirs);
            var told = click(r, inscriber, 0, bottle());
            h.assertTrue(message("time_wasted").equals(told) && ItemStack.matches(theirs, held(r)) && !ItemStack.matches(theirs, bottle()), "It says " + told + " and leaves " + held(r).getComponents() + ", not " + theirs.getComponents());
        }).thenIdle(2).thenExecute(() -> h.assertTrue(on(r.level, outside).isEmpty() && on(r.storage, inscriber.pos).isEmpty(), "It stays there for nothing")).thenSucceed();
    }
    private static ItemStack withTotal(int stored, int total) {
        var mod = ICommonTimeInABottleAPI.COMMON_API.get();
        var stack = bottle(0);
        stack.set(mod.getRegistration().getStoredTime(), mod.createStoredTimeComponent(stored, total));
        return stack;
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void whyAWandDoesNothing(GameTestHelper h) {
        var r = survivor(h);
        var furnace = store(r, FURNACE);
        var inscriber = store(r, INSCRIBER);
        h.startSequence().thenIdle(10).thenWaitUntil(() -> {
            ticks(r, furnace.pos);
            ticks(r, inscriber.pos);
        }).thenExecute(() -> {
            refused(r, furnace, 0, wand(1000, 0), Component.translatable("justdirethings.lowtimefluid"));
            refused(r, furnace, 0, wand(0, 1000), Component.translatable("justdirethings.lowenergy"));
            refused(r, inscriber, 0, wand(), message("time_never"));
            went(r, click(r, furnace, 0, wand(200, 1)));
            h.assertTrue(ItemStack.matches(held(r), emptied()) && running(r, furnace).equals(List.of(2L, (long) USE)), "Left is " + held(r).getComponents() + ", and it runs at " + running(r, furnace));
            refused(r, furnace, 0, held(r), Component.translatable("justdirethings.lowtimefluid"));
        }).thenSucceed();
    }
    private static ItemStack emptied() {
        var stack = wand(200, 1);
        stack.getCapability(Capabilities.EnergyStorage.ITEM).extractEnergy(200, false);
        stack.getCapability(Capabilities.FluidHandler.ITEM).drain(1, FluidAction.EXECUTE);
        return stack;
    }

    /** Of an installation the page tells which blocks he can use it on, but only as long as he has got one of them in his hand. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void onlyWhatIsLit(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = survivor(rig.r);
        InsideFirstTests.sideBySide(rig, FURNACE, "minecraft:hopper", "minecraft:chest", INSCRIBER, "minecraft:budding_amethyst", "minecraft:stone");
        var set = rig.w.machines.getFirst();
        Consumer<List<Integer>> lit = wanted -> {
            var page = MarkTests.page(r, 0);
            h.assertTrue(page.contains("timed") == (wanted != null) && (wanted == null || IntStream.of(page.getIntArray("timed")).sorted().boxed().toList().equals(wanted.stream().map(x -> place(x)).sorted().toList())),
                    "Lit are " + Arrays.toString(page.getIntArray("timed")));
        };
        h.startSequence().thenWaitUntil(() -> ticks(r, set.pos)).thenExecute(() -> {
            lit.accept(null);
            r.owner.containerMenu.setCarried(new ItemStack(Items.CLOCK));
            lit.accept(null);
            for (var held : List.of(bottle(), wand())) {
                r.owner.containerMenu.setCarried(held.copy());
                lit.accept(List.of(0, 1, 4));
                for (int x : new int[] {2, 3, 5}) refused(r, set, 1 + place(x), held.copy(), message("time_never"));
                for (int slot : new int[] {0, -1, 1 + place(6), Integer.MAX_VALUE, Integer.MIN_VALUE}) refused(r, set, slot, held.copy(), message("invalid"));
                for (int x : new int[] {0, 1, 4}) went(r, click(r, set, 1 + place(x)));
                h.assertTrue(!ItemStack.matches(held, held(r)), "That was for free");
            }
            var shown = times(MarkTests.page(r, 0));
            h.assertTrue(shown.size() == 6 && shown.stream().map(one -> one.getInt("at")).distinct().count() == 3 && shown.stream().allMatch(one -> one.getInt("speed") == 2 && one.contains("name")), "The page shows " + shown);
            var there = times(CoreSnapshot.capture(r.core, r.owner, Tab.PATTERNS, r.shop.id, 0, 0).getList("machines", Tag.TAG_COMPOUND).getCompound(0));
            h.assertTrue(there.equals(shown), "The other page shows " + there);
        }).thenSucceed();
    }
    private static int place(int x) { return Area.place(new BlockPos(x, 0, 0)); }

    /** One block of a crusher does the work for all of them. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void theOneThatWorks(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = survivor(rig.r);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.CRUSHER, r.owner);
        t.crusher(64, false);
        h.startSequence().thenIdle(3).thenExecute(() -> t.goesIn(r.core, rig.w, t.at(0, 0, 0))).thenWaitUntil(() -> ticks(r, t.stored.pos)).thenExecute(() -> {
            var worker = Structures.worker(r.storage, t.at(0, 0, 0));
            int place = Area.place(worker.subtract(t.stored.pos));
            for (var held : List.of(bottle(), wand())) {
                r.owner.containerMenu.setCarried(held);
                var lit = MarkTests.page(r, 0).getIntArray("timed");
                h.assertTrue(Arrays.equals(lit, new int[] {place}), "Lit are " + Arrays.toString(lit) + ", not " + place);
                refused(r, t.stored, 1 + (place == 0 ? 1 : 0), held, message("time_never"));
                went(r, click(r, t.stored, 1 + place));
            }
            h.assertTrue(on(r.storage, worker).size() == 2, "They are not where the work is done");
        }).thenSucceed();
    }

    /** What is on a machine goes when that does, and never waits for the next one. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void goneWithTheMachine(GameTestHelper h) {
        var r = survivor(h);
        var machines = new ArrayList<Machine>();
        machines.add(store(r, FURNACE));
        var steps = h.startSequence().thenIdle(10);
        for (boolean bag : new boolean[] {false, true}) {
            steps = steps.thenWaitUntil(() -> ticks(r, machines.getLast().pos)).thenExecute(() -> {
                var m = machines.getLast();
                for (var held : List.of(bottle(), wand())) for (int i = 0; i < 3; i++) went(r, click(r, m, 0, held));
                r.owner.containerMenu.setCarried(ItemStack.EMPTY);
                h.assertTrue(on(r.storage, m.pos).size() == 2, "There are " + on(r.storage, m.pos));
            }).thenIdle(5).thenExecute(() -> {
                var m = machines.getLast();
                r.ok(bag ? MachineMover.pickUp(r.core, r.shop, m, r.owner) : MachineMover.withdraw(r.core, r.shop, m, r.owner));
                h.assertTrue(on(r.storage, m.pos).isEmpty() && on(r.level, r.top).isEmpty(), "Something of it is left");
                h.assertTrue(message("machine_gone").equals(click(r, m, 0, bottle())), "It can still be clicked on");
                r.owner.containerMenu.setCarried(ItemStack.EMPTY);
                var next = store(r, FURNACE); // Right after, and possibly in the same place.
                burn(r.storage, next.pos);
                h.assertTrue(times(described(r, next)).isEmpty(), "That is for the next one now");
                machines.add(next);
            }).thenWaitUntil(() -> ticks(r, machines.getLast().pos)).thenIdle(2).thenExecute(() -> {
                var m = machines.getLast();
                worked[0] = worked(r.storage, m.pos);
            }).thenIdle(20).thenExecute(() -> {
                int more = worked(r.storage, machines.getLast().pos) - worked[0];
                h.assertTrue(more == 20, "The next one has done " + more + " ticks in 20");
            });
        }
        steps.thenExecute(() -> h.assertTrue(TimeBoost.running(r.storage).stream().noneMatch(one -> machines.stream().anyMatch(m -> m.box().isInside(one.blockPosition()))), "Some are left")).thenSucceed();
    }
    /** Only one test at a time counts with this. */
    private static final int[] worked = new int[1];
    private static void burn(ServerLevel level, BlockPos pos) {
        var furnace = (FurnaceBlockEntity) level.getBlockEntity(pos);
        furnace.setItem(0, new ItemStack(Items.RAW_IRON, 64));
        furnace.setItem(1, new ItemStack(Items.COAL, 64));
    }
    /** How many ticks since then. */
    private static int worked(ServerLevel level, BlockPos pos) {
        var furnace = (FurnaceBlockEntity) level.getBlockEntity(pos);
        return (64 - furnace.getItem(1).getCount()) * 1600 - furnace.saveWithoutMetadata(level.registryAccess()).getInt("BurnTime");
    }

    /** It may be marked and stored while it is still faster, and be put back like that. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void setsWhileTheyAreFaster(GameTestHelper h) {
        var r = survivor(h);
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new Stay(r, h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), new Vec3i(2, 1, 1));
        t.floor();
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        for (var held : List.of(bottle(), wand())) for (int x = 0; x < 2; x++) use(r.owner, t.at(x, 0, 0), held);
        h.assertTrue(on(r.level, t.box()).size() == 4, "Not there");
        r.ok(AreaMover.store(r.core, r.shop, t.selection(), r.owner));
        t.stored = r.shop.machines.getLast();
        var set = t.stored;
        h.startSequence().thenWaitUntil(() -> ticks(r, set.pos)).thenExecute(() -> {
            h.assertTrue(on(r.storage, set.box()).isEmpty(), "They have come along");
            for (var held : List.of(bottle(), wand())) for (int x = 0; x < 2; x++) went(r, click(r, set, 1 + place(x), held));
            h.assertTrue(times(described(r, set)).size() == 4, "It shows " + described(r, set));
            // Whatever that does out there on nothing is up to them.
            on(r.level, new BoundingBox(t.origin).inflatedBy(3)).forEach(Entity::discard);
        }).thenIdle(5).thenExecute(() -> {
            r.ok(AreaMover.putBack(r.core, r.shop, set, r.owner));
            t.stored = null;
            h.assertTrue(on(r.storage, set.box()).isEmpty() && on(r.level, t.box()).isEmpty() && RealSite.cleared(r.storage, set.pos), "Something is left");
            h.assertTrue(r.level.getBlockState(t.at(1, 0, 0)).is(Blocks.FURNACE), "It is not back");
        }).thenSucceed();
    }

    /** Without a core nothing runs in there, and that does not either. It goes on when the core is back. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void theCoreIsAway(GameTestHelper h) {
        var r = survivor(h);
        var m = store(r, FURNACE);
        long[] left = new long[2];
        ItemStack[] key = new ItemStack[1];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ticks(r, m.pos)).thenExecute(() -> {
            burn(r.storage, m.pos);
            for (var held : List.of(bottle(), wand())) went(r, click(r, m, 0, held));
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(running(r, m).get(1) == USE - 20, "It runs at " + running(r, m));
            key[0] = Block.getDrops(r.core.getBlockState(), r.level, r.core.getBlockPos(), r.core, r.owner, new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
            r.level.removeBlock(r.core.getBlockPos(), false);
        }).thenWaitUntil(() -> h.assertTrue(!r.storage.shouldTickBlocksAt(m.pos) && !r.storage.isLoaded(m.pos), "Still awake")).thenIdle(100).thenExecute(() -> {
            h.assertTrue(on(r.storage, m.pos).isEmpty() && TimeBoost.running(r.storage).stream().noneMatch(one -> one.blockPosition().equals(m.pos)), "It runs on without the furnace");
            r.relocate(r.top.below(), r.owner, key[0]);
        }).thenWaitUntil(() -> {
            ticks(r, m.pos);
            h.assertTrue(on(r.storage, m.pos).size() == 2, "They are not back: " + on(r.storage, m.pos));
        }).thenExecute(() -> {
            var now = running(r, m);
            h.assertTrue(now.get(0) == 2 && now.get(2) == 2 && now.get(1) > 400 && now.get(1) <= USE - 20, "Now it runs at " + now);
            left[0] = now.get(1);
            left[1] = worked(r.storage, m.pos);
        }).thenIdle(20).thenExecute(() -> {
            long more = worked(r.storage, m.pos) - left[1];
            h.assertTrue(running(r, m).get(1) == left[0] - 20 && more == 20 * (1 + 1 + 2), "It has done " + more + " ticks in 20, and runs at " + running(r, m));
        }).thenWaitUntil(() -> h.assertTrue(on(r.storage, m.pos).isEmpty(), "Still running")).thenSucceed();
    }

    /** Two of them at once, each with enough for one click, and each of them clicks away. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void twoAtTheSameMachine(GameTestHelper h) {
        var r = survivor(h);
        var m = store(r, FURNACE);
        ServerPlayer one = r.online("one"), other = r.online("other");
        var both = List.of(one, other);
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ticks(r, m.pos)).thenExecute(() -> {
            for (var who : both) {
                who.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                CrowdTests.menu(r, who).setCarried(bottle(USE));
            }
            for (int i = 0; i < 5; i++) for (var who : both) CrowdTests.send(r, who, "time", r.shop, 0, 0, m.id.toString());
            h.assertTrue(running(r, m).equals(List.of(4L, (long) USE)), "It runs at " + running(r, m));
            for (var who : both) {
                h.assertTrue(ItemStack.matches(who.containerMenu.getCarried(), withTotal(0, USE)), "He has " + who.containerMenu.getCarried().getComponents());
                who.containerMenu.setCarried(wand(600, 8)); // Enough for two clicks, or for one of the second kind.
            }
            for (int i = 0; i < 5; i++) for (var who : both) CrowdTests.send(r, who, "time", r.shop, 0, 0, m.id.toString());
            // x2 for 200 and x4 for 400, and nobody has the 800 for x8.
            h.assertTrue(running(r, m).equals(List.of(4L, (long) USE, 4L, (long) USE)), "It runs at " + running(r, m));
            var left = both.stream().mapToInt(who -> who.containerMenu.getCarried().getCapability(Capabilities.EnergyStorage.ITEM).getEnergyStored()).toArray();
            h.assertTrue(left[0] + left[1] == 600, "They have " + Arrays.toString(left) + " left");
            for (var who : both) who.containerMenu.setCarried(ItemStack.EMPTY);
        }).thenSucceed();
    }

    /** Whoever clicks on something else with it still has it afterwards, exactly once and with all that was in it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void elsewhereNothingHappensToIt(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = survivor(rig.r);
        InsideFirstTests.sideBySide(rig, FURNACE, FURNACE);
        var set = rig.w.machines.getFirst();
        store(r, FURNACE).surges = 0;
        r.shop.resize(1);
        r.shop.bus = AEParts.EXPORT_BUS.stack();
        h.startSequence().thenWaitUntil(() -> ticks(r, set.pos)).thenExecute(() -> {
            for (var tool : List.of(bottle(), wand())) {
                for (var op : List.of("surge", "provider", "bus", "card", "upgrade", "pattern", "machines", "stock", "install", "improve", "copy", "mark", "only", "face", "rename", "order")) {
                    for (var id : r.shop.machines.stream().map(m -> m.id.toString()).toList()) for (int slot = 0; slot < 3; slot++) for (int arg = -1; arg < 3; arg++) {
                        r.owner.containerMenu.setCarried(tool.copy());
                        CoreActions.execute(r.owner, r.core, op, r.shop.id, slot, arg, id);
                        h.assertTrue(all(r, tool) == 1, op + " " + slot + " " + arg + " has made " + all(r, tool) + " of it");
                        r.owner.containerMenu.setCarried(ItemStack.EMPTY);
                        r.owner.getInventory().clearContent();
                    }
                }
                for (var tab : Tab.values()) if (tab.ordinal() >= Tab.PATTERNS.ordinal() && tab != Tab.SEARCH || tab == Tab.UPGRADES) {
                    var menu = r.page(tab);
                    for (int slot = 0; slot < menu.slots.size(); slot++) for (var type : new ClickType[] {ClickType.PICKUP, ClickType.QUICK_MOVE, ClickType.SWAP, ClickType.PICKUP_ALL}) {
                        r.owner.getInventory().clearContent();
                        menu.setCarried(tool.copy());
                        menu.clicked(slot, 0, type, r.owner);
                        h.assertTrue(all(r, tool) == 1, type + " on slot " + slot + " of " + tab + " has made " + all(r, tool) + " of it");
                    }
                    menu.setCarried(ItemStack.EMPTY);
                    r.owner.getInventory().clearContent();
                }
            }
            h.assertTrue(TimeBoost.running(r.storage).stream().noneMatch(one -> r.shop.machines.stream().anyMatch(m -> m.box().isInside(one.blockPosition()))), "Something is faster now");
        }).thenSucceed();
    }
    /** As it was. */
    private static int all(AssetTests.Rig r, ItemStack tool) {
        var everything = Stream.of(Stream.of(held(r)), IntStream.range(0, r.owner.getInventory().getContainerSize()).mapToObj(r.owner.getInventory()::getItem), r.room.upgrades.stream(), r.shop.patterns.stream(), r.shop.cards.stream(), Stream.of(r.shop.bus)).flatMap(it -> it);
        return everything.filter(stack -> ItemStack.matches(stack, tool)).mapToInt(ItemStack::getCount).sum();
    }

    /** Nobody is in there to hear it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void heardAtTheCore(GameTestHelper h) {
        var r = survivor(h);
        var m = store(r, FURNACE);
        var heard = new ArrayList<Vec3>();
        Consumer<PlayLevelSoundEvent.AtPosition> listen = event -> { if (event.getLevel() == r.level) heard.add(event.getPosition()); };
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ticks(r, m.pos)).thenExecute(() -> {
            NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, listen);
            try {
                for (var held : List.of(bottle(), wand())) {
                    heard.clear();
                    went(r, click(r, m, 0, held));
                    h.assertTrue(heard.equals(List.of(Vec3.atCenterOf(r.core.getBlockPos()))), "Heard at " + heard);
                }
                heard.clear();
                r.storage.playSound(null, m.pos, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 1, 1);
                h.assertTrue(heard.isEmpty(), "Now one can hear everything that goes on in there");
            } finally {
                NeoForge.EVENT_BUS.unregister(listen);
            }
        }).thenSucceed();
    }

    /** Not even with all the time in the world. */
    @GameTest(template = "empty")
    public static void theCoreItselfIsNoFaster(GameTestHelper h) {
        var r = survivor(h);
        var pos = r.core.getBlockPos();
        for (var held : List.of(bottle(), wand())) {
            var before = held.copy();
            use(r.owner, pos, held);
            h.assertTrue(ItemStack.matches(before, held) && on(r.level, pos).isEmpty(), "It works on the core");
        }
        h.assertTrue(!MiscTools.isValidTickAccelBlock(r.level, r.core.getBlockState(), r.core), "The clicker of that mod can still do it");
        // Nobody has that mod here, but this is what it looks at.
        var watch = TagKey.create(Registries.BLOCK_ENTITY_TYPE, ResourceLocation.parse("projecte:blacklist/time_watch"));
        h.assertTrue(r.core.getType().builtInRegistryHolder().is(watch), "A watch still can");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void furnacesKeepCount(GameTestHelper h) {
        var rig = FeedTests.rig(h);
        for (int i = 0; i < 2; i++) rig.upload(FURNACE, tile -> {});
        keepsCount(rig);
    }
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void smeltersKeepCount(GameTestHelper h) {
        var rig = FeedTests.rig(h);
        for (int i = 0; i < 2; i++) rig.upload(SMELTER, FeedTests.QUICK);
        keepsCount(rig);
    }
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void aSetKeepsCount(GameTestHelper h) {
        var rig = FeedTests.rig(h);
        var tiles = InsideFirstTests.sideBySide(rig, FURNACE, SMELTER, "minecraft:blast_furnace");
        InsideFirstTests.side((TileEntityConfigurableMachine) tiles.get(1), TransmissionType.ITEM, DataType.INPUT, Direction.UP);
        InsideFirstTests.side((TileEntityConfigurableMachine) tiles.get(1), TransmissionType.ITEM, DataType.OUTPUT, Direction.DOWN);
        var at = tiles.stream().map(BlockEntity::getBlockPos).toArray(BlockPos[]::new);
        MarkTests.in(h, rig.w, at);
        MarkTests.out(h, rig.w, Direction.DOWN, at);
        keepsCount(rig);
    }

    /** An order and a supply at the same time, with six surges and as much of both of them as there is. What has gone in comes out, once. */
    private static void keepsCount(AutoRig rig) {
        var h = rig.h;
        var r = survivor(rig.r);
        int ordered = 400, supplied = 1000, fuel = 1000;
        r.room.souls = 100_000;
        r.shop.resize(1);
        r.shop.patterns.set(0, pattern(of(IRON, 1), of(RAW, 1)));
        r.core.network().patternsChanged();
        boolean burn = rig.tile(0) instanceof AbstractFurnaceBlockEntity;
        if (burn) rig.feed(0, -1, FUEL, 8);
        var cpu = new RealCpu(rig);
        var tiles = new ArrayList<BlockEntity>();
        int[] clicks = new int[1];
        long[] from = new long[1];
        Runnable faster = () -> {
            for (var m : r.shop.machines) for (var pos : m.area == null ? List.of(m.pos) : tiles.stream().map(BlockEntity::getBlockPos).toList()) for (var held : List.of(bottle(), wand())) {
                r.owner.containerMenu.setCarried(held);
                while (TimeBoost.went(click(r, m, m.area == null ? 0 : 1 + Area.place(pos.subtract(m.pos))))) clicks[0]++;
            }
            r.owner.containerMenu.setCarried(ItemStack.EMPTY);
        };
        cpu.order(h.startSequence().thenWaitUntil(rig::online).thenWaitUntil(() -> r.shop.machines.forEach(m -> ticks(r, m.pos))).thenExecute(() -> {
            for (var m : r.shop.machines) for (var pos : BlockPos.betweenClosed(m.pos, m.area == null ? m.pos : m.pos.offset(m.area.size()).offset(-1, -1, -1))) {
                tiles.add(r.storage.getBlockEntity(pos));
                if (m.area == null) m.surges = SoulBoost.MAX;
                else m.boost(pos.immutable()).surges = SoulBoost.MAX;
            }
            rig.stock(RAW, ordered);
            rig.stock(FUEL, fuel);
        }), IRON, ordered).thenExecute(() -> {
            rig.stock(RAW_COPPER, supplied);
            rig.feed(1, -1, RAW_COPPER, 0);
            from[0] = h.getTick();
            h.onEachTick(() -> { if (h.getTick() % 20 == 0) faster.run(); });
            faster.run();
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) >= ordered && rig.count(COPPER) >= supplied, "Made " + rig.count(IRON) + " iron and " + rig.count(COPPER) + " copper")).thenIdle(60).thenExecute(() -> {
            var left = Stream.of(RAW, RAW_COPPER, IRON, COPPER).map(key -> rig.count(key) + inside(tiles, key)).toList();
            h.assertTrue(left.equals(List.of(0L, 0L, (long) ordered, (long) supplied)), "In the end there are " + left);
            long burnt = fuel - rig.count(FUEL) - inside(tiles, FUEL), burners = tiles.stream().filter(AbstractFurnaceBlockEntity.class::isInstance).count();
            // Each rod lasts for as many ticks as twelve pieces take, and in a blast furnace that is half as many.
            long most = burners * (1 + (h.getTick() - from[0]) * (1 + 128 + 256 + 6L * SoulPort.extraTicks()) / 1200);
            h.assertTrue(burnt >= 0 && burnt <= most && (tiles.size() > burners || burnt * 12 >= ordered + supplied), "They have burnt " + burnt + " rods");
            h.assertTrue(clicks[0] >= 16 * tiles.size() && r.shop.pending().isEmpty(), "Clicked " + clicks[0] + " times, and there waits " + r.shop.pending());
        }).thenSucceed();
    }
    private static long inside(List<BlockEntity> tiles, AEItemKey key) {
        return tiles.stream().mapToLong(tile -> tile instanceof AbstractFurnaceBlockEntity furnace ? furnace.countItem(key.getItem())
                : ((TileEntityMekanism) tile).getInventorySlots(null).stream().map(slot -> slot.getStack()).filter(stack -> stack.is(key.getItem())).mapToInt(ItemStack::getCount).sum()).sum();
    }
}
