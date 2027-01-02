package dev.appliedworkshops;

import com.buuz135.industrial.block.tile.IndustrialAreaWorkingTile;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.items.ItemHandlerHelper;

/**
 * Machines that do something to the blocks around them, through a player of their own. Industrial Foregoing has one for all machines
 * in the same world. Only in later versions of the game is it one for all worlds, and then it stays where the first of them was at work.
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class StandInTests {
    private static final BlockState LOG = Blocks.DARK_OAK_LOG.defaultBlockState(), WATER = Blocks.WATER.defaultBlockState(), BUSH = Blocks.SWEET_BERRY_BUSH.defaultBlockState();

    /** What one of them finds behind it, what it needs for one go, and how to tell that it has done that. */
    private record Job(String id, BlockState before, Consumer<Yard> load, Predicate<Yard> done) {}
    private static final Job PLACER = new Job("block_placer", RealSite.AIR, y -> y.give(new ItemStack(Items.DARK_OAK_LOG)), y -> y.behind().is(Blocks.DARK_OAK_LOG) && y.holds(Items.DARK_OAK_LOG) == 0),
            BREAKER = new Job("block_breaker", LOG, y -> {}, y -> y.behind().isAir() && y.holds(Items.DARK_OAK_LOG) == 1),
            POURER = new Job("fluid_placer", RealSite.AIR, y -> y.pour(Fluids.WATER), y -> y.behind().equals(WATER) && y.tank() == 0),
            COLLECTOR = new Job("fluid_collector", WATER, y -> {}, y -> y.behind().isAir() && y.tank() == 1000),
            CRUSHER = new Job("mob_crusher", RealSite.AIR, y -> y.brings(EntityType.CHICKEN), y -> y.mobs() == 0 && y.holds(Items.CHICKEN) > 0),
            FERTILIZER = new Job("plant_fertilizer", BUSH, y -> y.give(RealSite.item("industrialforegoing:fertilizer")), y -> y.behind().is(Blocks.SWEET_BERRY_BUSH) && y.behind().getValue(SweetBerryBushBlock.AGE) == 1),
            RANCHER = new Job("animal_rancher", RealSite.AIR, y -> y.brings(EntityType.COW), y -> y.tank() == 1000);

    /** A machine in the middle, and everything around it is stone, apart from the one place where it works. */
    private static final class Yard {
        final Stay t;
        final Job job;
        final Vec3i machine;
        private Vec3i spot;
        private Mob mob;

        Yard(Stay t, Job job, Vec3i machine) {
            this.t = t;
            this.job = job;
            this.machine = machine;
            for (BlockPos pos : BlockPos.betweenClosed(-2, 0, -2, 2, 2, 2)) t.set(machine.getX() + pos.getX(), pos.getY(), machine.getZ() + pos.getZ(), RealSite.STONE);
            t.set(machine.getX(), 1, machine.getZ(), RealSite.AIR);
            t.put(machine.getX(), 1, machine.getZ(), "industrialforegoing:" + job.id);
            spot = tile().getPointedBlockPos().subtract(t.corner());
            clear();
        }

        ServerLevel level() { return t.level(); }
        BlockPos at() { return t.corner().offset(machine); }
        BlockPos spot() { return t.corner().offset(spot); }
        BlockState behind() { return level().getBlockState(spot()); }
        IndustrialAreaWorkingTile<?> tile() { return (IndustrialAreaWorkingTile<?>) level().getBlockEntity(at()); }

        void clear() {
            if (mob != null) mob.discard();
            if (job == FERTILIZER) level().setBlockAndUpdate(spot().below(), Blocks.DIRT.defaultBlockState());
            level().setBlockAndUpdate(spot(), job.before);
            if (job == CRUSHER || job == RANCHER) level().setBlockAndUpdate(spot().above(), RealSite.AIR); // Or it suffocates.
        }
        /** Takes back what it has made, and gives it what it needs to do it once more. */
        void again() {
            clear();
            var items = port(ForgeCapabilities.ITEM_HANDLER);
            for (int i = 0; items != null && i < items.getSlots(); i++) items.extractItem(i, 64, false);
            var fluid = port(ForgeCapabilities.FLUID_HANDLER);
            if (fluid != null) fluid.drain(Integer.MAX_VALUE, FluidAction.EXECUTE);
            job.load.accept(this);
            t.cap(ForgeCapabilities.ENERGY, machine.getX(), 1, machine.getZ(), Direction.NORTH).receiveEnergy(100_000, false);
        }
        void give(ItemStack stack) {
            t.h.assertTrue(ItemHandlerHelper.insertItem(port(ForgeCapabilities.ITEM_HANDLER), stack, false).isEmpty(), job.id + " does not take " + stack);
        }
        void pour(Fluid fluid) {
            t.h.assertTrue(port(ForgeCapabilities.FLUID_HANDLER).fill(new FluidStack(fluid, 1000), FluidAction.EXECUTE) == 1000, job.id + " takes no fluid");
        }
        void brings(EntityType<? extends Mob> type) {
            mob = type.create(level());
            mob.setNoAi(true);
            mob.moveTo(spot().getX() + 0.5, spot().getY(), spot().getZ() + 0.5, 0, 0);
            level().addFreshEntity(mob);
        }
        <T> T port(Capability<T> kind) { return tile().getCapability(kind, Direction.NORTH).orElse(null); }
        int holds(net.minecraft.world.item.Item item) { return t.count(machine.getX(), 1, machine.getZ(), item); }
        int tank() { return port(ForgeCapabilities.FLUID_HANDLER).getFluidInTank(0).getAmount(); }
        int mobs() { return mob != null && mob.isAlive() ? 1 : 0; }

        /** The same coordinates in the other world. */
        BlockState elsewhere() { return (level() == t.home ? t.rooms : t.home).getBlockState(spot()); }
    }

    private static final Vec3i SIZE = new Vec3i(5, 3, 5), MIDDLE = new Vec3i(2, 1, 2);

    /** Once more, wherever it is now. Nothing may happen at these coordinates in the other world. */
    private static GameTestSequence works(GameTestSequence steps, Yard y, String where) {
        var untouched = new BlockState[1];
        return steps.thenExecute(() -> {
            untouched[0] = y.elsewhere();
            y.again();
        }).thenWaitUntil(() -> {
            y.t.h.assertTrue(y.elsewhere() == untouched[0], y.job.id + " " + where + " put " + y.elsewhere() + " into the other world");
            y.t.h.assertTrue(y.job.done.test(y), y.job.id + " " + where + " has not done its work: " + y.behind());
        }).thenExecute(() -> y.t.h.assertTrue(y.elsewhere() == untouched[0], y.job.id + " " + where + " put " + y.elsewhere() + " into the other world"));
    }

    private static void outInAndOut(GameTestHelper h, Job job) {
        var t = new Stay(h, SIZE);
        t.floor();
        var y = new Yard(t, job, MIDDLE);
        var steps = works(h.startSequence(), y, "outside").thenExecute(() -> {
            y.clear();
            t.goesIn(3);
        });
        works(steps, y, "inside").thenExecute(() -> {
            y.clear();
            t.comesBack();
        });
        works(steps, y, "back outside").thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void placer(GameTestHelper h) { outInAndOut(h, PLACER); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void breaker(GameTestHelper h) { outInAndOut(h, BREAKER); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void fluidPlacer(GameTestHelper h) { outInAndOut(h, POURER); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void fluidCollector(GameTestHelper h) { outInAndOut(h, COLLECTOR); }
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void fertilizer(GameTestHelper h) { outInAndOut(h, FERTILIZER); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void mobCrusher(GameTestHelper h) { outInAndOut(h, CRUSHER); }
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void rancher(GameTestHelper h) { outInAndOut(h, RANCHER); }

    /** The other way round: it has never done anything out there. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void firstInside(GameTestHelper h) {
        var t = new Stay(h, SIZE);
        t.floor();
        var y = new Yard(t, PLACER, MIDDLE);
        t.goesIn(3);
        var steps = works(h.startSequence(), y, "inside").thenExecute(() -> {
            y.clear();
            t.comesBack();
        });
        works(steps, y, "outside").thenSucceed();
    }

    /** One stays at home, and both go on. They have the same owner, so they share the player. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void oneInsideAndOneOutside(GameTestHelper h) {
        var t = new Stay(h, SIZE);
        var outer = new Stay(t.r, t.home, t.origin.east(6), SIZE);
        t.floor();
        outer.floor();
        var in = new Yard(t, PLACER, MIDDLE);
        var out = new Yard(outer, PLACER, MIDDLE);
        var steps = works(h.startSequence(), out, "outside").thenExecute(() -> t.goesIn(3));
        for (int i = 0; i < 3; i++) {
            works(steps, in, "inside");
            works(steps, out, "outside");
        }
        steps.thenSucceed();
    }

    /** The power fails right after it was stored, and either the room or the index has not heard of that. Wherever the next start puts it, it works there and nowhere else. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void afterAPowerCut(GameTestHelper h) {
        var t = new Stay(h, SIZE);
        t.floor();
        var y = new Yard(t, PLACER, MIDDLE);
        var crash = new MoveJournalTests.Crash(t.r);
        Vec3i around = SIZE.offset(2, 2, 2);
        Runnable store = () -> crash.move(() -> {
            t.r.ok(AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner));
            t.stored = t.r.shop.machines.get(0);
        });
        var steps = works(h.startSequence(), y, "outside").thenExecute(() -> {
            y.clear();
            store.run();
            crash.nothing(t.rooms, t.stored.pos.offset(-1, -1, -1), around).run();
            crash.restart();
            t.r.core.room();
            h.assertTrue(t.r.shop.machines.contains(t.stored) && t.rooms.getBlockEntity(y.at()) != null, "Not put into its room");
        });
        works(steps, y, "put into its room").thenExecute(() -> {
            y.clear();
            crash.move(() -> t.r.ok(AreaMover.putBack(t.r.core, t.r.shop, t.stored, t.r.owner)));
            t.stored = null;
            crash.settled("Back home");
        }).thenIdle(25).thenExecute(() -> { // Until then the last move counts as well.
            Runnable index = crash.index(), home = crash.place(t.home, t.origin, SIZE);
            store.run();
            index.run();
            home.run();
            crash.restart();
            t.r.core.room();
            t.stored = null;
            h.assertTrue(t.r.shop.machines.isEmpty() && t.home.getBlockEntity(y.at()) != null, "Not left at home");
        });
        works(steps, y, "left at home").thenSucceed();
    }
}
