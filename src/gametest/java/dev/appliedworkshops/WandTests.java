package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import com.direwolf20.justdirethings.common.blockentities.ClickerT2BE;
import com.direwolf20.justdirethings.common.entities.TimeWandEntity;
import com.direwolf20.justdirethings.setup.Config;
import com.direwolf20.justdirethings.setup.Registration;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.CoreActions.Part;
import dev.appliedworkshops.CoreMenu.Tab;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.ModConfigSpec.ConfigValue;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A clicker with a wand of time in it does the same for a stored machine as one that stands next to it in the world, for the same price, and neither ever gets lost. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class WandTests {
    private static final String FURNACE = "minecraft:furnace", CHAMBER = "mekanism:enrichment_chamber", INSCRIBER = "ae2:inscriber";
    private static final AEFluidKey FLUID = AEFluidKey.of(Registration.TIME_FLUID_SOURCE.get());
    private static final int PERIOD = 20, COST = 250;

    private static ItemStack clicker() { return new ItemStack(Registration.ClickerT2_ITEM.get()); }
    /** One like no other. */
    private static ItemStack named(ItemStack stack, String name) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }
    private static int energy(ItemStack wand) { return wand.getCapability(Capabilities.EnergyStorage.ITEM).getEnergyStored(); }
    private static int fluid(ItemStack wand) { return wand.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0).getAmount(); }

    /** Somebody who has to pay, with a network that can hold Time Fluid. */
    private static AutoRig rig(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_64K.stack(), AEItems.FLUID_CELL_64K.stack());
        rig.r.owner.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        rig.r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(4));
        rig.r.menu();
        return rig;
    }
    private static void put(ServerLevel level, BlockPos pos, String id) {
        level.setBlockAndUpdate(pos, AutoRig.block(id).defaultBlockState());
        level.getBlockEntity(pos).applyComponentsFromItemStack(new ItemStack(AutoRig.block(id)));
    }
    private static Machine store(AutoRig rig, String id) { return rig.upload(id, tile -> {}); }
    private static void ready(AutoRig rig, BlockPos pos) {
        rig.h.assertTrue(rig.r.storage.shouldTickBlocksAt(ChunkPos.asLong(pos)) && rig.r.storage.areEntitiesLoaded(ChunkPos.asLong(pos)), "Room not ticking");
        rig.online(FLUID);
    }
    /** Ticks until the next click. */
    private static int next(AutoRig rig, Machine m, Boost boost) { return PERIOD - Math.floorMod(rig.r.storage.getGameTime() + m.id.hashCode() + boost.at.hashCode(), PERIOD); }

    private static ItemStack held(AutoRig rig) { return rig.r.owner.containerMenu.getCarried(); }
    private static Component click(AutoRig rig, Machine m, String op, int slot, int button) { return CoreActions.execute(rig.r.owner, rig.r.core, op, rig.w.id, slot, button, m.id.toString()); }
    private static void hold(AutoRig rig, ItemStack stack) { rig.r.owner.containerMenu.setCarried(stack); }
    /** Both of them, by hand. */
    private static void fit(AutoRig rig, Machine m, int slot, ItemStack clicker, ItemStack wand) {
        hold(rig, clicker);
        rig.r.ok(click(rig, m, "clicker", slot, 0));
        hold(rig, wand);
        rig.r.ok(click(rig, m, "wand", slot, 0));
        rig.h.assertTrue(held(rig).isEmpty(), "Still holds " + held(rig));
    }
    private static int speed(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(TimeWandEntity.class, new AABB(pos)).stream().mapToInt(one -> 1 << one.getTickSpeed()).sum();
    }
    private static CompoundTag described(AutoRig rig, Machine m) {
        var entry = new CompoundTag();
        ClickBoost.describe(entry, rig.r.storage, m);
        return entry;
    }
    private static CompoundTag state(AutoRig rig, Machine m) { return described(rig, m).getList("clicks", Tag.TAG_COMPOUND).getCompound(0); }
    private static List<ItemStack> bag(AutoRig rig) { return rig.r.owner.getInventory().items.stream().filter(stack -> !stack.isEmpty()).toList(); }
    private static boolean has(AutoRig rig, ItemStack... exactly) {
        var left = new ArrayList<>(bag(rig));
        for (var stack : exactly) if (!left.removeIf(one -> ItemStack.matches(one, stack))) return false;
        return left.isEmpty();
    }

    /**
     * All tests share one server and its settings. So this only ever holds within one call: nothing else runs on that thread meanwhile, no level and no other test.
     */
    private static <T> void with(ConfigValue<T> setting, T value, Runnable task) {
        T before = setting.get();
        setting.set(value);
        try {
            task.run();
        } finally {
            setting.set(before);
        }
    }
    /** One click right now, whenever the next one would have been. */
    private static void clickNow(AutoRig rig, Boost boost) { TimeClicker.click(rig.r.core, WorkshopPower.tick(rig.r.core, rig.r.room), rig.r.storage, boost.worker, boost); }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void furnaceAsOutInTheWorld(GameTestHelper h) { compare(h, FURNACE, Items.RAW_IRON, Items.IRON_INGOT); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void chamberAsOutInTheWorld(GameTestHelper h) { compare(h, CHAMBER, Items.SAND, Items.GRAVEL); }

    /** The same machine twice: out there with a real clicker on top of it, and in here with one in its slot. For so long that all begins again. */
    private static void compare(GameTestHelper h, String id, Item input, Item output) {
        var rig = rig(h);
        var r = rig.r;
        var outside = h.absolutePos(new BlockPos(12, 5, 12));
        put(r.level, outside, id);
        var m = store(rig, id);
        var regs = r.level.registryAccess();
        int full = 100_000, tank = 8000, stock = 5000, store = 1_000_000;
        int[] made = new int[2], fastest = new int[1];
        var real = new ClickerT2BE[1];
        var steps = h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos));
        // Our clicks come in the same tick in which that one speeds up its machine: out there that thing runs only in the tick after the click.
        steps = steps.thenWaitUntil(() -> h.assertTrue(next(rig, m, m) == 1, "Not yet")).thenExecute(() -> {
            r.level.setBlockAndUpdate(outside.above(), Registration.ClickerT2.get().defaultBlockState().setValue(BlockStateProperties.FACING, Direction.DOWN));
            real[0] = (ClickerT2BE) r.level.getBlockEntity(outside.above());
            real[0].setClickerSettings(0, 0, true, false, 1); // Or it would only open the screen of the machine.
            real[0].setEnergyStored(full);
        }).thenIdle(5).thenExecute(() -> {
            real[0].setClickStack(TimeTests.wand(full, tank));
            fit(rig, m, 0, clicker(), new ItemStack(Registration.TimeWand.get()));
            rig.stock(FLUID, stock);
            r.room.energy = store;
            Runnable serve = () -> {
                made[0] += SurgeTests.serve(r.level, outside, input, output);
                made[1] += SurgeTests.serve(r.storage, m.pos, input, output);
                fastest[0] = Math.max(fastest[0], speed(r.storage, m.pos));
            };
            serve.run();
            h.onEachTick(serve);
        }).thenIdle(5);
        for (int i = 0; i <= 50; i++) {
            int round = i;
            steps = steps.thenExecute(() -> {
                var there = r.level.getBlockEntity(outside).saveWithoutMetadata(regs);
                var here = r.storage.getBlockEntity(m.pos).saveWithoutMetadata(regs);
                h.assertTrue(made[0] == made[1] && there.equals(here), "Round " + round + ": finished " + made[0] + " in the world and " + made[1] + " stored: " + there + " and " + here);
                var both = Stream.of(TimeTests.on(r.level, outside), TimeTests.on(r.storage, m.pos)).map(all -> all.stream().map(one -> one.saveWithoutId(new CompoundTag()))
                        .map(tag -> List.of(tag.getInt("tickSpeed"), tag.getInt("remainingTime"))).toList()).toList();
                h.assertTrue(both.getFirst().equals(both.getLast()) && both.getFirst().size() <= 1, "Round " + round + ": there it runs like this, and here like that: " + both);
                var theirs = real[0].getClickStack();
                var spent = List.of(2 * full - real[0].getEnergyStored() - energy(theirs), tank - fluid(theirs));
                var ours = List.of((int) (store - r.room.energy) - energy(m.wand), (int) (stock - rig.count(FLUID)) - fluid(m.wand));
                h.assertTrue(spent.equals(ours), "Round " + round + ": out there it took " + spent + ", and in here " + ours);
                if (round == 10) h.assertTrue(ours.equals(List.of(100 * 510 + 8 * COST, 255)) && fastest[0] == 256, "Up to " + fastest[0] + " it took " + ours);
                if (round == 50) h.assertTrue(ours.get(1) > 255 && made[0] > 200, "It took " + ours + " for " + made[0]);
            }).thenIdle(PERIOD);
        }
        steps.thenSucceed();
    }

    /** Each of them adds its own ticks: one of its own, four for each surge, and as many as the wand says. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void addsToTheSurges(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var seen = new ArrayList<Integer>();
        int[] before = new int[1];
        long[] last = new long[1];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            m.surges = SoulBoost.MAX;
            r.room.souls = 100_000;
            r.room.energy = 1_000_000;
            rig.stock(FLUID, 1000);
            fit(rig, m, 0, clicker(), new ItemStack(Registration.TimeWand.get()));
            burn(rig, m); // It takes one tick to light it.
        }).thenWaitUntil(() -> h.assertTrue(next(rig, m, m) == PERIOD / 2, "Not yet")).thenIdle(1).thenExecute(() -> {
            burn(rig, m);
            before[0] = worked(rig, m);
            last[0] = r.storage.getGameTime();
            h.onEachTick(() -> {
                if (r.storage.getGameTime() == last[0]) return; // The first two of these come in the same tick.
                last[0] = r.storage.getGameTime();
                int done = worked(rig, m) - before[0], speed = speed(r.storage, m.pos);
                h.assertTrue(done == 1 + 6 * SoulPort.extraTicks() + speed, "With ×" + speed + " and six surges it did " + done + " ticks in one");
                if (seen.isEmpty() || seen.getLast() != speed) seen.add(speed);
                burn(rig, m);
                before[0] = worked(rig, m);
            });
        }).thenWaitUntil(() -> h.assertTrue(speed(r.storage, m.pos) == 256, "Only at " + speed(r.storage, m.pos))).thenIdle(30)
                .thenExecute(() -> h.assertTrue(seen.containsAll(List.of(2, 4, 8, 16, 32, 64, 128, 256)), "It went like this: " + seen)).thenSucceed();
    }
    private static FurnaceBlockEntity furnace(AutoRig rig, Machine m) { return (FurnaceBlockEntity) rig.r.storage.getBlockEntity(m.pos); }
    private static void burn(AutoRig rig, Machine m) {
        furnace(rig, m).setItem(0, new ItemStack(Items.RAW_IRON, 64));
        furnace(rig, m).setItem(1, new ItemStack(Items.COAL, 64));
        furnace(rig, m).setItem(2, ItemStack.EMPTY);
    }
    private static int worked(AutoRig rig, Machine m) {
        return (64 - furnace(rig, m).getItem(1).getCount()) * 1600 - furnace(rig, m).saveWithoutMetadata(rig.r.storage.registryAccess()).getInt("BurnTime");
    }

    /** All that there is of both, wherever it is by now. The core gets nothing more than that. */
    private static List<Long> all(AutoRig rig, Boost boost) { return List.of(rig.r.room.energy + energy(boost.wand), rig.count(FLUID) + fluid(boost.wand)); }
    private static List<Long> after(List<Long> before, int... speeds) {
        return List.of(before.get(0) - IntStream.of(speeds).map(speed -> COST + 100 * speed).sum(), before.get(1) - IntStream.of(speeds).map(speed -> speed / 2).sum());
    }

    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void stopsAtWhatThereIs(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var machines = IntStream.range(0, 4).mapToObj(i -> store(rig, FURNACE)).toList();
        var m = machines.getFirst();
        Consumer<Integer> nothing = lacks -> {
            var before = all(rig, m);
            int speed = speed(r.storage, m.pos);
            var wand = m.wand.copy();
            for (int i = 0; i < 3; i++) clickNow(rig, m);
            h.assertTrue(all(rig, m).equals(before) && speed(r.storage, m.pos) == speed && ItemStack.matches(wand, m.wand), "It has cost " + before + " less " + all(rig, m) + " at ×" + speed(r.storage, m.pos));
            h.assertTrue(m.lacks == lacks && state(rig, m).getInt("lacks") == lacks, "Short of " + m.lacks + " and not of " + lacks);
        };
        Consumer<int[]> goes = speeds -> {
            for (int speed : speeds) {
                var before = all(rig, m);
                clickNow(rig, m);
                h.assertTrue(speed(r.storage, m.pos) == speed && all(rig, m).equals(after(before, speed)) && !state(rig, m).contains("lacks"),
                        "×" + speed + " was wanted, and there is ×" + speed(r.storage, m.pos) + " for " + before + " less " + all(rig, m) + ", short of " + m.lacks);
                h.assertTrue(energy(m.wand) == 0 && fluid(m.wand) == 0, "The wand has kept " + energy(m.wand) + " and " + fluid(m.wand));
            }
        };
        Runnable over = () -> TimeTests.on(r.storage, m.pos).forEach(Entity::discard);
        h.startSequence().thenIdle(10).thenWaitUntil(() -> machines.forEach(one -> ready(rig, one.pos))).thenExecute(() -> {
            fit(rig, m, 0, clicker(), new ItemStack(Registration.TimeWand.get()));
            nothing.accept(ClickBoost.POWER | ClickBoost.FLUID);
            r.room.energy = COST + 200 + COST + 400;
            nothing.accept(ClickBoost.FLUID);
            rig.stock(FLUID, 1000);
            goes.accept(new int[] {2, 4});
            h.assertTrue(r.room.energy == 0, "There is still " + r.room.energy);
            nothing.accept(ClickBoost.POWER);
            r.room.energy = COST + 800 - 1;
            nothing.accept(ClickBoost.POWER);
            h.assertTrue(WorkshopPower.capacity(r.room) >= 1000 && m.wants == COST + 800, "The core does not take in enough for the next click: " + m.wants);
            r.room.energy++;
            goes.accept(new int[] {8});

            r.room.energy = 1_000_000;
            rig.take(FLUID, rig.count(FLUID) - 8 - 15);
            goes.accept(new int[] {16});
            nothing.accept(ClickBoost.FLUID); // 15 are there, and it takes 16.
            rig.stock(FLUID, 1000);
            goes.accept(new int[] {32, 64, 128, 256});
            nothing.accept(0); // That is as fast as it gets, and it only keeps ready what the first click costs.
            h.assertTrue(m.wants == COST + 200, "It wants " + m.wants);

            // What it brings along goes first. Only the click itself is always on us.
            over.run();
            hold(rig, ItemStack.EMPTY);
            r.ok(click(rig, m, "wand", 0, 0));
            hold(rig, TimeTests.wand(500, 2));
            r.ok(click(rig, m, "wand", 0, 0));
            long fluid = rig.count(FLUID);
            r.room.energy = 10_000;
            clickNow(rig, m);
            h.assertTrue(r.room.energy == 10_000 - COST && rig.count(FLUID) == fluid && energy(m.wand) == 300 && fluid(m.wand) == 1, "Its own have not gone first: " + m.wand.getComponents());
            clickNow(rig, m);
            h.assertTrue(r.room.energy == 10_000 - 2 * COST - 100 && rig.count(FLUID) == fluid - 1 && energy(m.wand) == 0 && fluid(m.wand) == 0 && speed(r.storage, m.pos) == 4, "It has not been topped up: " + m.wand.getComponents());

            over.run();
            r.room.energy = 1_000_000;
            // The pack says how far it goes, and what it costs.
            with(Config.TIME_WAND_MAX_MULTIPLIER, 8, () -> {
                goes.accept(new int[] {2, 4, 8});
                nothing.accept(0);
            });
            goes.accept(new int[] {16}); // Somebody has changed that.
            with(Config.TIME_WAND_MAX_MULTIPLIER, 8, () -> nothing.accept(0));
            over.run();
            with(Config.TIMEWAND_RF_COST, 6000, () -> {
                for (int i = 0; i < 4; i++) clickNow(rig, m);
                nothing.accept(0); // For ×32 a wand would have to hold 192000.
                h.assertTrue(speed(r.storage, m.pos) == 16, "Now it runs at ×" + speed(r.storage, m.pos));
            });
            over.run();
            r.room.energy = 1_000_000;
            r.level.removeBlock(rig.drive.getBlockPos().south(), false); // That was all the power that the network had.
        }).thenIdle(40).thenExecute(() -> {
            // It has gone on by itself meanwhile, as far as it got.
            nothingWithout(rig, m);
        }).thenSucceed();
    }
    private static void nothingWithout(AutoRig rig, Machine m) {
        var wand = m.wand.copy();
        long energy = rig.r.room.energy;
        int speed = speed(rig.r.storage, m.pos);
        clickNow(rig, m);
        rig.h.assertTrue(m.lacks == ClickBoost.FLUID && rig.r.room.energy == energy && ItemStack.matches(wand, m.wand) && speed(rig.r.storage, m.pos) == speed, "Without ME it is short of " + m.lacks);
    }

    /** By its own, tick after tick: it comes to a halt without FE, says so, and goes on as soon as somebody brings some. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void goesOnWhenThereIsMore(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            rig.stock(FLUID, 1000);
            fit(rig, m, 0, clicker(), new ItemStack(Registration.TimeWand.get()));
        }).thenIdle(2 * PERIOD + 2).thenExecute(() -> {
            h.assertTrue(speed(r.storage, m.pos) == 0 && state(rig, m).getInt("lacks") == ClickBoost.POWER && rig.count(FLUID) == 1000, "Without any FE it runs at ×" + speed(r.storage, m.pos));
            h.onEachTick(() -> r.core.receiveEnergy(400, false)); // A thin cable. For x256 it takes over a second to fill up, which is more than the 1000 that the core always has room for.
        }).thenWaitUntil(() -> h.assertTrue(speed(r.storage, m.pos) == 256, "Only at ×" + speed(r.storage, m.pos)))
                .thenExecute(() -> h.assertTrue(rig.count(FLUID) == 1000 - 255 && energy(m.wand) == 0 && fluid(m.wand) == 0, "It has taken " + (1000 - rig.count(FLUID)))).thenSucceed();
    }

    /** Whoever runs that pack wants it that way. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void switchedOffByThePack(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var other = store(rig, FURNACE);
        var clicker = named(clicker(), "Mine");
        var wand = named(TimeTests.wand(5000, 50), "Mine as well");
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            fit(rig, m, 0, clicker.copy(), wand.copy());
            r.room.energy = 100_000;
            rig.stock(FLUID, 1000);
            h.assertTrue(Part.of(clicker, Tab.PATTERNS, false) == Part.CLICKER && Part.of(wand, Tab.PATTERNS, false) == Part.WAND && described(rig, other).contains("clicks") && state(rig, m).getBoolean("works"), "Not offered");
        }).thenWaitUntil(() -> h.assertTrue(speed(r.storage, m.pos) == 2 && next(rig, m, m) == PERIOD, "Not yet")).thenExecute(() -> {
            // The core has just clicked in this tick, and would again.
            Runnable tick = () -> ClickBoost.tick(r.core, r.room, WorkshopPower.tick(r.core, r.room));
            with(Config.TIME_WAND_FAKE_PLAYER_ALLOWED, false, () -> {
                var before = all(rig, m);
                tick.run();
                h.assertTrue(speed(r.storage, m.pos) == 2 && all(rig, m).equals(before) && m.wants == 0, "It still clicks");
                h.assertTrue(state(rig, m).getBoolean("off") && !described(rig, other).contains("clicks"), "It shows " + described(rig, m) + " and " + described(rig, other));
                h.assertTrue(Part.of(clicker, Tab.PATTERNS, false) == Part.MACHINE && CoreActions.isMachine(clicker) && Part.of(wand, Tab.PATTERNS, false) == null, "They are still something special");
                // Nothing goes in, but whatever is in there comes out.
                hold(rig, clicker.copy());
                h.assertTrue(message("clicks_off").equals(click(rig, other, "clicker", 0, 0)) && ItemStack.matches(held(rig), clicker) && other.clicker.isEmpty(), "It went in");
                hold(rig, ItemStack.EMPTY);
                r.ok(click(rig, m, "wand", 0, 0));
                var mine = held(rig);
                h.assertTrue(mine.getHoverName().getString().equals("Mine as well") && energy(mine) == 5000 - 200 && fluid(mine) == 50 - 1 && m.wand.isEmpty(), "It has come out as " + mine.getComponents());
                // By hand it is as good as ever, clicker or not.
                h.assertTrue(TimeBoost.went(click(rig, m, "time", 0, 0)) && speed(r.storage, m.pos) == 4 && m.wand.isEmpty() && energy(held(rig)) == 5000 - 600, "Not by hand either");
                hold(rig, ItemStack.EMPTY);
                r.ok(click(rig, m, "clicker", 0, 0));
                h.assertTrue(ItemStack.matches(held(rig), clicker) && m.clicker.isEmpty() && !described(rig, m).contains("clicks"), "It has come out as " + held(rig));
                hold(rig, ItemStack.EMPTY);
            });
            fit(rig, m, 0, clicker.copy(), wand.copy());
            m.clicked = r.storage.getBlockEntity(m.pos);
            tick.run();
            h.assertTrue(speed(r.storage, m.pos) == 8, "With that setting put right again it does not go on either, so all this has proved nothing");
        }).thenSucceed();
    }

    /** With what is in his hand, or without anything. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void clicksOnTheSlots(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var inscriber = store(rig, INSCRIBER);
        var one = named(clicker(), "One");
        var two = named(clicker(), "Two");
        var full = named(TimeTests.wand(5000, 50), "Full");
        var empty = named(new ItemStack(Registration.TimeWand.get()), "Empty");
        var first = message("required", clicker().getHoverName());
        h.startSequence().thenIdle(10).thenWaitUntil(() -> {
            ready(rig, m.pos);
            ready(rig, inscriber.pos);
        }).thenExecute(() -> {
            hold(rig, full.copy());
            h.assertTrue(first.equals(click(rig, m, "wand", 0, 0)) && ItemStack.matches(held(rig), full) && m.wand.isEmpty(), "Nobody is there to hold it");
            hold(rig, clicker().copyWithCount(3));
            h.assertTrue(message("time_never").equals(click(rig, inscriber, "clicker", 0, 0)) && held(rig).getCount() == 3 && inscriber.clicker.isEmpty(), "That has nothing to speed up");
            for (int slot : new int[] {1, -1}) h.assertTrue(message("invalid").equals(click(rig, m, "clicker", slot, 0)), "Slot " + slot);
            for (int button : new int[] {5, -1}) h.assertTrue(message("invalid").equals(click(rig, m, "clicker", 0, button)), "Button " + button);
            for (int button = 0; button < 2; button++) {
                r.ok(click(rig, m, "clicker", 0, button));
                h.assertTrue(m.clicker.getCount() == 1 && held(rig).getCount() == 2, "There is room for one");
                h.assertTrue(message("clicker_full").equals(click(rig, m, "clicker", 0, button)) && held(rig).getCount() == 2 && m.clicker.getCount() == 1, "And not for another one");
                m.clear();
                held(rig).grow(1);
            }
            hold(rig, new ItemStack(Items.STONE));
            r.ok(click(rig, m, "clicker", 0, 0));
            h.assertTrue(m.clicker.isEmpty() && held(rig).is(Items.STONE), "A stone is no clicker");

            hold(rig, one.copy());
            r.ok(click(rig, m, "clicker", 0, 0));
            hold(rig, full.copy());
            r.ok(click(rig, m, "clicker", 0, 0));
            h.assertTrue(ItemStack.matches(held(rig), full) && ItemStack.matches(m.clicker, one), "They have changed places");
            r.ok(click(rig, m, "wand", 0, 1));
            // Another one takes its place, as in any slot.
            hold(rig, two.copy());
            r.ok(click(rig, m, "clicker", 0, 0));
            h.assertTrue(ItemStack.matches(held(rig), one) && ItemStack.matches(m.clicker, two) && ItemStack.matches(m.wand, full), "Not swapped");
            hold(rig, empty.copy());
            r.ok(click(rig, m, "wand", 0, 0));
            h.assertTrue(ItemStack.matches(held(rig), full) && ItemStack.matches(m.wand, empty), "Not swapped either");

            // Without its clicker it would be of no use in there.
            hold(rig, ItemStack.EMPTY);
            var items = r.owner.getInventory().items;
            for (int i = 0; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
            for (int button = 0; button < 3; button++) h.assertTrue(message("inventory_full").equals(click(rig, m, "clicker", 0, button)) && held(rig).isEmpty() && ItemStack.matches(m.clicker, two) && ItemStack.matches(m.wand, empty), "No room, and gone all the same");
            items.set(7, ItemStack.EMPTY);
            h.assertTrue(message("inventory_full").equals(click(rig, m, "clicker", 0, 2)) && items.get(7).isEmpty() && ItemStack.matches(m.wand, empty), "Room for one of them, and they are two");
            r.ok(click(rig, m, "clicker", 0, 0));
            h.assertTrue(ItemStack.matches(held(rig), two) && ItemStack.matches(items.get(7), empty) && m.clicker.isEmpty() && m.wand.isEmpty(), "Not all of it is back");
            r.owner.getInventory().clearContent();
            fit(rig, m, 0, one.copy(), full.copy());
            r.ok(click(rig, m, "wand", 0, 2));
            h.assertTrue(has(rig, full) && ItemStack.matches(m.clicker, one), "Shift does not put it into the bag");
            r.ok(click(rig, m, "clicker", 0, 2));
            h.assertTrue(has(rig, full, one) && m.clicker.isEmpty(), "Nor the other one");
            r.ok(click(rig, m, "clicker", 0, 2));
            h.assertTrue(has(rig, full, one), "Something has come out of an empty slot");

            // An empty hand on an empty slot, first with some in his bag, then out of ME.
            for (var op : List.of("clicker", "wand")) r.ok(click(rig, m, op, 0, 3));
            h.assertTrue(bag(rig).isEmpty() && ItemStack.matches(m.clicker, one) && ItemStack.matches(m.wand, full), "Not out of the bag");
            for (var op : List.of("clicker", "wand")) r.ok(click(rig, m, op, 0, 3)); // The second half of a double-click.
            h.assertTrue(ItemStack.matches(m.clicker, one) && ItemStack.matches(m.wand, full) && held(rig).isEmpty(), "Out again");
            m.clear();
            h.assertTrue(first.equals(click(rig, m, "wand", 0, 4)), "It would be alone in there");
            var none = click(rig, m, "clicker", 0, 4);
            h.assertTrue(none != null && none.getString().contains(clicker().getHoverName().getString()) && m.clicker.isEmpty(), "It says " + none);
            rig.stock(AEItemKey.of(two), 1);
            rig.stock(AEItemKey.of(full), 1);
        }).thenIdle(2).thenExecute(() -> {
            for (var op : List.of("clicker", "wand")) r.ok(click(rig, m, op, 0, 4));
            h.assertTrue(ItemStack.matches(m.clicker, two) && ItemStack.matches(m.wand, full) && rig.count(AEItemKey.of(two)) == 0 && rig.count(AEItemKey.of(full)) == 0, "Not out of ME");
        }).thenSucceed();
    }

    /** With the wand in his hand he clicks the machine, and its clicker gets it. If there is none, or it has got one, that is a click by hand. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aWandForTheMachine(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var wand = named(TimeTests.wand(5000, 50), "Mine");
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            hold(rig, wand.copy());
            h.assertTrue(TimeBoost.went(click(rig, m, "time", 0, 0)) && speed(r.storage, m.pos) == 2 && energy(held(rig)) == 4800, "Not by hand");
            m.clicker = clicker();
            hold(rig, TimeTests.bottle());
            h.assertTrue(TimeBoost.went(click(rig, m, "time", 0, 0)) && m.wand.isEmpty(), "A bottle is no wand");
            hold(rig, wand.copy());
            r.ok(click(rig, m, "time", 0, 1));
            h.assertTrue(held(rig).isEmpty() && ItemStack.matches(m.wand, wand), "It did not go in");
            hold(rig, wand.copy());
            h.assertTrue(TimeBoost.went(click(rig, m, "time", 0, 0)) && energy(held(rig)) == 4600 && ItemStack.matches(m.wand, wand), "Not by hand, although there is one in it already");
            hold(rig, ItemStack.EMPTY);
        }).thenSucceed();
    }

    /** From the bag, with Shift. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void oneForEachMachine(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var inscriber = store(rig, INSCRIBER);
        var menu = r.page(Tab.PATTERNS);
        var inv = r.owner.getInventory();
        Consumer<ItemStack> shift = stack -> {
            inv.clearContent();
            inv.setItem(9, stack);
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
        };
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, inscriber.pos)).thenExecute(() -> {
            shift.accept(clicker().copyWithCount(5));
            h.assertTrue(inv.getItem(9).getCount() == 5 && inscriber.clicker.isEmpty(), "Nothing in here can have one");
            var furnace = store(rig, FURNACE);
            var chamber = store(rig, CHAMBER);
            var last = store(rig, FURNACE);
            hold(rig, named(clicker(), "Mine"));
            r.ok(click(rig, chamber, "clicker", 0, 0));
            var wand = named(TimeTests.wand(5000, 50), "Mine");
            last.clicker = ItemStack.EMPTY;
            shift.accept(clicker().copyWithCount(5));
            h.assertTrue(inv.getItem(9).getCount() == 3 && furnace.clicker.getCount() == 1 && last.clicker.getCount() == 1 && chamber.clicker.has(DataComponents.CUSTOM_NAME) && inscriber.clicker.isEmpty(), "There are still " + inv.getItem(9));
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(inv.getItem(9).getCount() == 3 && r.shop.machines.size() == 4, "All of them have one, and now there are " + inv.getItem(9));
            for (var m : List.of(furnace, chamber, last)) {
                shift.accept(wand.copy());
                h.assertTrue(bag(rig).isEmpty() && ItemStack.matches(m.wand, wand), "Not into the next one");
            }
            r.page(Tab.FACES);
            shift.accept(wand.copy());
            h.assertTrue(has(rig, wand) && ItemStack.matches(inv.getItem(9), wand) && menu.view.getString("tab").equals(Tab.FACES.name()), "There was no place for it, and it has moved all the same");
            r.page(Tab.PATTERNS);
            r.shop.machines.forEach(Machine::clear);
            shift.accept(wand.copy());
            h.assertTrue(ItemStack.matches(inv.getItem(9), wand), "Nobody can hold it, and it has moved all the same");
        }).thenSucceed();
    }

    /** Of an installation he has to say which block they are for. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void eachBlockOfASet(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        InsideFirstTests.sideBySide(rig, FURNACE, "minecraft:hopper", "minecraft:chest", INSCRIBER, "minecraft:budding_amethyst", FURNACE);
        var set = rig.w.machines.getFirst();
        MarkTests.out(h, rig.w, Direction.DOWN, set.pos, set.pos.east(5));
        var menu = r.page(Tab.PATTERNS);
        var inv = r.owner.getInventory();
        var wand = named(TimeTests.wand(5000, 50), "Mine");
        h.startSequence().thenWaitUntil(() -> ready(rig, set.pos)).thenIdle(5).thenExecute(() -> {
            var able = MarkTests.page(r, 0).getList("clicks", Tag.TAG_COMPOUND).stream().map(one -> ((CompoundTag) one).getInt("at")).toList();
            h.assertTrue(able.equals(List.of(0, 1, 4, 5)), "Those that can have one are " + able);
            inv.setItem(9, clicker().copyWithCount(2));
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(menu.view.getString("tab").equals(Tab.FACES.name()) && inv.getItem(9).getCount() == 2 && set.boosts.stream().allMatch(boost -> boost.clicker.isEmpty()), "He is not led to where he can say that");
            for (int x : new int[] {2, 3}) {
                hold(rig, clicker());
                h.assertTrue(message("time_never").equals(click(rig, set, "clicker", 1 + x, 0)) && held(rig).getCount() == 1, "Block " + x + " has taken one");
            }
            h.assertTrue(message("invalid").equals(click(rig, set, "clicker", 0, 0)) && message("invalid").equals(click(rig, set, "clicker", 1 + 6, 0)), "That is no block of it");
            r.ok(click(rig, set, "clicker", 1 + 5, 0));
            hold(rig, clicker());
            r.ok(click(rig, set, "clicker", 1 + 4, 0));
            var far = set.boosts.stream().filter(boost -> boost.at.equals(set.pos.east(5))).findFirst().orElseThrow();
            h.assertTrue(far.clicker.getCount() == 1 && set.clicker.isEmpty() && set.boosts.size() == 3, "They are not where they were put");
            // On this page he goes on with the wand.
            inv.setItem(9, wand.copy());
            r.page(Tab.PATTERNS);
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(menu.view.getString("tab").equals(Tab.FACES.name()) && ItemStack.matches(inv.getItem(9), wand), "Nor with the wand");
            inv.clearContent();
            hold(rig, wand.copy());
            r.ok(click(rig, set, "time", 1 + 5, 0));
            h.assertTrue(held(rig).isEmpty() && ItemStack.matches(far.wand, wand), "It is not in that clicker");
            r.room.energy = 100_000;
            rig.stock(FLUID, 1000);
        }).thenWaitUntil(() -> h.assertTrue(speed(r.storage, set.pos.east(5)) >= 4, "Nobody clicks it")).thenExecute(() -> {
            h.assertTrue(speed(r.storage, set.pos) == 0 && speed(r.storage, set.pos.east(4)) == 0, "Others are faster as well");
            var page = MarkTests.page(r, 0).getList("clicks", Tag.TAG_COMPOUND);
            h.assertTrue(page.getCompound(3).contains("clicker") && page.getCompound(3).contains("wand") && page.getCompound(2).contains("clicker") && !page.getCompound(2).contains("wand") && !page.getCompound(0).contains("clicker"), "The page shows " + page);
            var row = described(rig, set).getList("clicks", Tag.TAG_COMPOUND);
            h.assertTrue(row.size() == 2 && row.stream().allMatch(one -> ((CompoundTag) one).contains("name")), "The row shows " + row);
        }).thenSucceed();
    }

    /** They go back to the player together with the machine, whichever way he takes that out, or not at all. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void theyComeBackWithTheMachine(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var clicker = named(clicker(), "Mine");
        var wand = named(TimeTests.wand(5000, 50), "Mine as well");
        var items = r.owner.getInventory().items;
        for (boolean bag : new boolean[] {false, true}) {
            var m = store(rig, FURNACE);
            m.surges = 6;
            m.clicker = clicker.copy();
            m.hold(wand.copy());
            for (int i = 0; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
            // Room for all but one of them.
            for (int i = 0; i < (bag ? 3 : 2); i++) items.set(3 * i, ItemStack.EMPTY);
            var why = bag ? MachineMover.pickUp(r.core, rig.w, m, r.owner) : MachineMover.withdraw(r.core, rig.w, m, r.owner);
            h.assertTrue(message("inventory_full").equals(why) && rig.w.machines.contains(m) && r.level.isEmptyBlock(r.top) && r.storage.getBlockEntity(m.pos) instanceof FurnaceBlockEntity, "It says " + why);
            h.assertTrue(ItemStack.matches(m.clicker, clicker) && ItemStack.matches(m.wand, wand) && m.surges == 6 && items.stream().filter(ItemStack::isEmpty).count() == (bag ? 3 : 2), "Something has moved all the same");
            r.owner.getInventory().clearContent();
            r.ok(bag ? MachineMover.pickUp(r.core, rig.w, m, r.owner) : MachineMover.withdraw(r.core, rig.w, m, r.owner));
            h.assertTrue(bag ? has(rig, new ItemStack(Items.FURNACE), SoulBoost.items(6), clicker, wand) : has(rig, SoulBoost.items(6), clicker, wand), "He has got " + bag(rig));
            r.owner.getInventory().clearContent();
            if (!bag) r.level.removeBlock(r.top, false);
        }

        var t = new Stay(r, h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), new Vec3i(2, 1, 1));
        t.floor();
        for (int x = 0; x < 2; x++) t.set(x, 0, 0, Blocks.FURNACE.defaultBlockState());
        r.ok(AreaMover.store(r.core, rig.w, t.selection(), r.owner));
        t.stored = rig.w.machines.getLast();
        var set = t.stored;
        h.startSequence().thenWaitUntil(() -> ready(rig, set.pos)).thenExecute(() -> {
            fit(rig, set, 1, clicker.copy(), wand.copy());
            fit(rig, set, 2, clicker(), TimeTests.wand(700, 7));
            for (int i = 0; i < items.size(); i++) items.set(i, new ItemStack(Items.STONE, 64));
            for (int i = 0; i < 3; i++) items.set(i, ItemStack.EMPTY);
            h.assertTrue(message("inventory_full").equals(AreaMover.putBack(r.core, rig.w, set, r.owner)) && rig.w.machines.contains(set), "No room for the fourth");
            r.owner.getInventory().clearContent();
            r.ok(AreaMover.putBack(r.core, rig.w, set, r.owner));
            t.stored = null;
            h.assertTrue(has(rig, clicker, wand, clicker(), TimeTests.wand(700, 7)), "He has got " + bag(rig));
        }).thenSucceed();
    }

    /** What is in the core stays there when somebody takes that along, and when the server starts again. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void theyStayWithTheRoom(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var clicker = named(clicker(), "Mine");
        var key = new ItemStack[1];
        var before = new ItemStack[1];
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            fit(rig, m, 0, clicker.copy(), named(TimeTests.wand(5000, 50), "Mine as well"));
            r.room.energy = 100_000;
        }).thenWaitUntil(() -> h.assertTrue(speed(r.storage, m.pos) == 4, "Nobody clicks it")).thenExecute(() -> {
            before[0] = m.wand.copy();
            h.assertTrue(energy(before[0]) == 5000 - 600 && fluid(before[0]) == 50 - 3, "In there is " + before[0].getComponents());
            key[0] = Block.getDrops(r.core.getBlockState(), r.level, r.core.getBlockPos(), r.core, r.owner, new ItemStack(Items.DIAMOND_PICKAXE)).getFirst();
            r.level.removeBlock(r.core.getBlockPos(), false);
        }).thenWaitUntil(() -> h.assertTrue(!r.storage.isLoaded(m.pos), "Still awake")).thenIdle(50).thenExecute(() -> {
            h.assertTrue(ItemStack.matches(m.clicker, clicker) && ItemStack.matches(m.wand, before[0]), "Without a core it has become " + m.wand.getComponents());
            r.relocate(r.top.below(), r.owner, key[0]);
            var lookup = r.level.registryAccess();
            var there = RoomStore.read(RoomStore.get(r.level).save(new CompoundTag(), lookup), lookup).byId(r.room.id).workshops.getFirst().machines.getFirst();
            h.assertTrue(ItemStack.matches(there.clicker, clicker) && ItemStack.matches(there.wand, before[0]) && there.put.equals(m.put), "It was saved as " + there.wand.getComponents());
        }).thenWaitUntil(() -> {
            h.assertTrue(r.storage.shouldTickBlocksAt(ChunkPos.asLong(m.pos)) && speed(r.storage, m.pos) >= 8, "It does not go on: ×" + speed(r.storage, m.pos));
        }).thenExecute(() -> {
            hold(rig, ItemStack.EMPTY);
            h.assertTrue(energy(m.wand) <= 5000 - 600 - 800 && ItemStack.matches(m.clicker, clicker), "It goes on for nothing: " + m.wand.getComponents());
        }).thenSucceed();
    }

    /** In an index of its own. Older versions would drop them without a word, so they must not open it. */
    @GameTest(template = "empty")
    public static void whatIsSaved(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var lookup = h.getLevel().registryAccess();
        var store = new RoomStore();
        store.add(r.room);
        var set = new Machine(UUID.randomUUID(), new BlockPos(-36, 64, 15), Direction.EAST, new ItemStack(Blocks.FURNACE),
                new Area(new Vec3i(18, 3, 18), 36, GlobalPos.of(h.getLevel().dimension(), BlockPos.ZERO), new BlockPos(2, 0, 17)));
        var single = new Machine(new BlockPos(-36, 80, 15), Direction.NORTH, new ItemStack(Blocks.FURNACE));
        r.shop.machines.add(set);
        r.shop.machines.add(single);
        try {
            set.surges = 5;
            single.surges = 2;
            var old = store.save(new CompoundTag(), lookup);
            h.assertTrue(old.getInt("Format") == 2 && !old.toString().contains("Clickers"), "Older versions could have read this: " + old);
            var spots = List.of(set.at, set.pos.offset(17, 2, 0), set.pos);
            set.clicker = named(clicker(), "First");
            var far = set.boost(spots.get(1));
            far.surges = 3;
            far.clicker = clicker();
            far.hold(named(TimeTests.wand(1234, 56), "Far"));
            set.boost(spots.get(2)).clicker = named(clicker(), "Third");
            single.clicker = clicker();
            single.hold(TimeTests.wand(99, 0));
            var saved = store.save(new CompoundTag(), lookup);
            h.assertTrue(saved.getInt("Format") == 4, "Format " + saved.getInt("Format"));
            var index = RoomStore.read(saved, lookup);
            var back = index.byId(r.room.id).workshops.getFirst().machines;
            for (int i = 0; i < 3; i++) {
                var then = set.boosts.get(i);
                var now = back.getFirst().boosts.stream().filter(boost -> boost.at.equals(then.at)).toList();
                h.assertTrue(now.size() == 1 && now.getFirst().surges == then.surges && ItemStack.matches(now.getFirst().clicker, then.clicker) && ItemStack.matches(now.getFirst().wand, then.wand), "At " + then.at + " there is " + now);
            }
            h.assertTrue(back.getFirst().boosts.size() == 3 && back.getLast().surges == 2 && ItemStack.matches(back.getLast().wand, single.wand), "Not all of it is back");
            h.assertTrue(index.save(new CompoundTag(), lookup).equals(saved), "Another start made something else of it");
            // Its mod is gone: only this one waits for better times, and nothing else.
            var broken = saved.copy();
            broken.getList("Rooms", Tag.TAG_COMPOUND).getCompound(0).getList("Workshops", Tag.TAG_COMPOUND).getCompound(0).getList("Machines", Tag.TAG_COMPOUND).getCompound(1)
                    .getList("Clickers", Tag.TAG_COMPOUND).getCompound(0).getCompound("Clicker").putString("id", "gone:clicker");
            index = RoomStore.read(broken, lookup);
            var kept = index.save(new CompoundTag(), lookup);
            h.assertTrue(index.byId(r.room.id) != null && kept.equals(broken), "Kept only " + kept);
            for (var m : r.shop.machines) {
                for (var boost : m.boosts) {
                    if (boost == far) far.surges = 0;
                    boost.clicker = ItemStack.EMPTY;
                    boost.hold(ItemStack.EMPTY);
                }
                m.tidy();
            }
            h.assertTrue(store.save(new CompoundTag(), lookup).equals(old), "Something is left of it");
        } finally {
            r.shop.machines.clear();
        }
        h.succeed();
    }

    /**
     * The core is saved every few seconds, and the index only every few minutes, but that along with what the players carry. So whether there is a wand is up to
     * the index, and how much is left in it to whoever has been saved later.
     */
    @GameTest(template = "empty")
    public static void whatIsLeftAfterACrash(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var lookup = h.getLevel().registryAccess();
        put(r.level, r.top, FURNACE);
        var m = r.upload();
        m.clicker = clicker();
        Consumer<Runnable> change = what -> {
            what.run();
            r.core.dirty();
        };
        var saves = new ArrayList<CompoundTag[]>();
        Runnable save = () -> saves.add(new CompoundTag[] {RoomStore.get(r.level).save(new CompoundTag(), lookup), Transit.write(r.room, lookup)});
        save.run();
        change.accept(() -> m.hold(TimeTests.wand(1000, 10)));
        save.run();
        change.accept(() -> m.wand = TimeTests.wand(400, 4)); // Two clicks later.
        save.run();
        change.accept(() -> m.hold(TimeTests.wand(7000, 70))); // He has taken it out, and there is another one.
        save.run();
        change.accept(() -> m.hold(ItemStack.EMPTY));
        save.run();
        var none = ItemStack.EMPTY;
        var first = TimeTests.wand(1000, 10);
        var used = TimeTests.wand(400, 4);
        var second = TimeTests.wand(7000, 70);
        // By how old the index is, and in there by how old the core is.
        var expected = List.of(List.of(none, none, none, none, none), List.of(first, first, used, first, first), List.of(used, used, used, used, used),
                List.of(second, second, second, second, second), List.of(none, none, none, none, none));
        for (int index = 0; index < 5; index++) for (int core = 0; core < 5; core++) {
            var room = RoomStore.read(saves.get(index)[0], lookup).byId(r.room.id);
            Transit.catchUp(room, saves.get(core)[1], lookup);
            var now = room.workshops.getFirst().machines.getFirst();
            h.assertTrue(ItemStack.matches(now.wand, expected.get(index).get(core)) && now.clicker.getCount() == 1 && now.boosts.size() == 1, "Index " + index + " and core " + core + " make " + now.wand + now.wand.getComponents());
        }
        h.succeed();
    }

    /** As it is saved while these mods are missing, and with them back again. */
    private static CompoundTag without(CompoundTag tag, List<String> ids) { return renamed(tag, ids, "justdirethings:", "gone:"); }
    private static CompoundTag back(CompoundTag tag) { return renamed(tag, List.of("clickert2", "time_wand"), "gone:", "justdirethings:"); }
    private static CompoundTag renamed(CompoundTag tag, List<String> ids, String from, String to) {
        String text = tag.toString();
        for (var id : ids) text = text.replace("id:\"" + from + id + '"', "id:\"" + to + id + '"');
        try {
            return TagParser.parseTag(text);
        } catch (CommandSyntaxException ex) {
            throw new IllegalStateException(ex);
        }
    }
    private static CompoundTag index(Room room, Provider lookup) {
        var store = new RoomStore();
        store.add(room);
        return store.save(new CompoundTag(), lookup);
    }

    /** Somebody takes Just Dire Things out of his pack. All the rest goes on, and once it is back they are as they were. The same if only one of the two cannot be read. */
    @GameTest(template = "empty")
    public static void waitsForItsMod(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var lookup = h.getLevel().registryAccess();
        put(r.level, r.top, FURNACE);
        var m = r.upload();
        var clicker = named(clicker(), "Mine");
        var wand = named(TimeTests.wand(400, 4), "Mine as well");
        m.surges = 2;
        m.clicker = clicker.copy();
        m.hold(named(TimeTests.wand(1000, 10), "Mine as well"));
        var index = index(r.room, lookup);
        m.wand = wand.copy(); // Two clicks later, and only the core has been saved since.
        r.core.dirty();
        var core = Transit.write(r.room, lookup);
        BiConsumer<Room, String> whole = (room, when) -> {
            var now = room.workshops.getFirst().machines.getFirst();
            h.assertTrue(ItemStack.matches(now.clicker, clicker) && ItemStack.matches(now.wand, wand) && now.boosts.size() == 1 && now.fittings().size() == 3, when + " there are " + now.fittings());
        };
        for (var gone : List.of(List.of("clickert2", "time_wand"), List.of("time_wand"), List.of("clickert2"))) {
            var broken = without(index, gone);
            h.assertTrue(!broken.equals(index) && back(broken).equals(index), "Nothing is gone");
            var store = RoomStore.read(broken, lookup);
            var room = store.byId(r.room.id);
            h.assertTrue(room != null && store.save(new CompoundTag(), lookup).equals(broken), "Without " + gone + " the whole room is offline, or something is lost");
            h.assertTrue(Transit.catchUp(room, without(core, gone), lookup), "Without " + gone + " the core cannot go on from where it was");
            for (int start = 0; start < 2; start++) {
                var now = room.workshops.getFirst().machines.getFirst();
                h.assertTrue(now.surges == 2 && now.clicker.isEmpty() && now.wand.isEmpty() && now.fittings().size() == 1, "It works with " + now.fittings());
                var saved = index(room, lookup);
                var copy = Transit.write(room, lookup);
                h.assertTrue(saved.getInt("Format") == 4, "Older versions would drop them");
                whole.accept(RoomStore.read(back(saved), lookup).byId(r.room.id), "After start " + start + " without " + gone);
                // The index has not been saved ever since, so what the core has got is all that tells what was left.
                var old = RoomStore.read(index, lookup).byId(r.room.id);
                h.assertTrue(Transit.catchUp(old, back(copy), lookup), "The core is older");
                whole.accept(old, "In the core after start " + start + " without " + gone);
                room = RoomStore.read(saved, lookup).byId(r.room.id);
                h.assertTrue(!Transit.catchUp(room, copy, lookup) && index(room, lookup).equals(saved), "Start " + start + " made something else of it");
            }
        }

        // One that found no bay, and came back only now.
        var set = Blueprint.capture(r.storage, m.pos, new Vec3i(1, 1, 1));
        h.assertTrue(set.lift(r.storage, m.pos) == null, "Lift refused");
        r.shop.machines.clear();
        MachinePorts.remove(r.storage, m.box());
        MachineSites.release(r.storage, r.room, new ChunkPos(m.pos)); // As a set, its ground would be given to the next one.
        var broken = without(RoomStore.writeMachine(m, lookup), List.of("clickert2", "time_wand"));
        MachineRecovery.hold(r.storage, r.room.id, r.shop.id, RoomStore.readMachine(broken, lookup), set.save());
        h.assertTrue(MachineRecovery.retry(r.storage, r.core, r.room) && r.shop.machines.size() == 1, "It found no bay");
        whole.accept(RoomStore.read(back(index(r.room, lookup)), lookup).byId(r.room.id), "Out of safekeeping");
        // He puts in others meanwhile. These work, and the old ones go on waiting.
        var down = r.shop.machines.getFirst();
        var other = named(clicker(), "Another one");
        down.clicker = other.copy();
        for (int start = 0; start < 2; start++) {
            var both = back(RoomStore.writeMachine(down, lookup));
            down = RoomStore.readMachine(both, lookup);
            h.assertTrue(ItemStack.matches(down.clicker, other) && down.wand.isEmpty() && down.boosts.size() == 1 && RoomStore.writeMachine(down, lookup).equals(both) && both.getList("Clickers", Tag.TAG_COMPOUND).size() == 2, "Of both there is " + both);
        }
        r.shop.machines.getFirst().clicker = ItemStack.EMPTY;
        r.withdraw(r.shop.machines.getFirst());
        h.assertTrue(r.level.getBlockEntity(r.top) instanceof FurnaceBlockEntity && r.owner.getInventory().items.stream().noneMatch(stack -> ClickBoost.isClicker(stack) || ClickBoost.isWand(stack)), "It does not come out");
        h.succeed();
    }

    /** That has room for one clicker with one wand. The rest stays where it was put. */
    @GameTest(template = "empty")
    public static void twoThatTurnOutToBeOne(GameTestHelper h) {
        var rig = rig(h);
        var m = store(rig, FURNACE);
        var level = rig.r.storage;
        // Put into two parts of something that has formed only afterwards. Any two blocks will do that lead to the same one.
        var set = new Machine(UUID.randomUUID(), m.pos, Direction.NORTH, ItemStack.EMPTY, new Area(new Vec3i(1, 1, 1), 1, null, BlockPos.ZERO));
        var other = set.boost(m.pos);
        set.clicker = named(clicker(), "One");
        other.clicker = named(clicker(), "Two");
        other.hold(TimeTests.wand(500, 5));
        var id = other.put;
        SoulBoost.look(level, set);
        h.assertTrue(set.worker != null && other.worker == null, "They still are two");
        h.assertTrue(set.clicker.getHoverName().getString().equals("One") && ItemStack.matches(set.wand, TimeTests.wand(500, 5)) && id.equals(set.put), "The one that works has no wand");
        h.assertTrue(other.clicker.getHoverName().getString().equals("Two") && other.wand.isEmpty() && other.put == null, "And the other one has lost its clicker");
        h.succeed();
    }

    /** One of them out in the world plays its note all the time. A whole core full of them is more than anybody can stand. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void nobodyHearsIt(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        var m = store(rig, FURNACE);
        var heard = new ArrayList<Object>();
        Consumer<PlayLevelSoundEvent.AtPosition> listen = event -> { if (event.getLevel() == r.level && event.getPosition().closerThan(r.top.getCenter(), 8)) heard.add(event.getPosition()); };
        h.startSequence().thenIdle(10).thenWaitUntil(() -> ready(rig, m.pos)).thenExecute(() -> {
            fit(rig, m, 0, clicker(), TimeTests.wand());
            r.room.energy = 100_000;
            NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, listen);
        }).thenIdle(3 * PERIOD).thenExecute(() -> {
            NeoForge.EVENT_BUS.unregister(listen);
            h.assertTrue(speed(r.storage, m.pos) >= 4 && heard.isEmpty(), "At ×" + speed(r.storage, m.pos) + " there is something to be heard at " + heard);
        }).thenSucceed();
    }

    /** Not what this is about, but there are some who have it: a real clicker that has come in along with its machine. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aRealOneInASet(GameTestHelper h) {
        var rig = rig(h);
        var r = rig.r;
        r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new Stay(r, h.getLevel(), h.absolutePos(new BlockPos(8, 2, 9)), new Vec3i(2, 1, 1));
        t.floor();
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        t.set(1, 0, 0, Registration.ClickerT2.get().defaultBlockState().setValue(BlockStateProperties.FACING, Direction.WEST));
        var real = (ClickerT2BE) r.level.getBlockEntity(t.at(1, 0, 0));
        real.setClickerSettings(0, 0, true, false, 1);
        real.setClickStack(TimeTests.wand(100_000, 8000));
        r.ok(AreaMover.store(r.core, rig.w, t.selection(), r.owner));
        t.stored = rig.w.machines.getLast();
        var set = t.stored;
        h.startSequence().thenWaitUntil(() -> ready(rig, set.pos)).thenExecute(() -> {
            MarkTests.out(h, rig.w, Direction.DOWN, set.pos);
            h.onEachTick(() -> r.core.receiveEnergy(100_000, false));
        }).thenIdle(200).thenExecute(() -> {
            var inside = (ClickerT2BE) r.storage.getBlockEntity(set.pos.east());
            com.mojang.logging.LogUtils.getLogger().info("AW_REAL_CLICKER runs at ×{}, has {} FE, its wand {} FE and {} mB", speed(r.storage, set.pos), inside.getEnergyStored(), energy(inside.getClickStack()), fluid(inside.getClickStack()));
            h.assertTrue(speed(r.storage, set.pos) == 256, "It runs at ×" + speed(r.storage, set.pos));
        }).thenSucceed();
    }
}
