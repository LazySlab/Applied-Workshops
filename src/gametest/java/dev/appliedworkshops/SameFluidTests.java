package dev.appliedworkshops;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** A product of the same fluid as its ingredient, in a machine that picks the tank itself. Not one unit may get lost. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SameFluidTests {
    private static final AEFluidKey LAVA = AEFluidKey.of(Fluids.LAVA);
    private static final AEItemKey STONE = AEItemKey.of(Items.STONE);
    private static final String TABLE = "minecraft:enchanting_table";

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void productFirst(GameTestHelper h) {
        var rig = new Rig(h, n -> Tanks.OUT);
        rig.fed().thenWaitUntil(() -> h.assertTrue(rig.ours.count(LAVA) == 50, "Waiting for the product")).thenIdle(20)
                .thenExecute(() -> rig.check(1000, 0, 50)).thenSucceed();
    }

    /** Nothing can reach the product until the ingredient is used up. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void ingredientFirst(GameTestHelper h) {
        var rig = new Rig(h, n -> Tanks.IN);
        rig.fed().thenIdle(20).thenExecute(() -> {
            rig.check(1000, 50, 0);
            rig.use(1000);
        }).thenIdle(5).thenExecute(() -> rig.check(0, 0, 50)).thenSucceed();
    }

    /** Half of what comes out is ours each time, and goes back in. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void bothAtOnce(GameTestHelper h) {
        var rig = new Rig(h, n -> n % 2);
        rig.fed().thenWaitUntil(() -> h.assertTrue(rig.ours.count(LAVA) == 50, "Waiting for the product")).thenIdle(20)
                .thenExecute(() -> rig.check(1000, 0, 50)).thenSucceed();
    }

    /** What does not go back in goes on to the network. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void lockedInput(GameTestHelper h) {
        var rig = new Rig(h, n -> n % 2);
        rig.fed().thenExecute(() -> rig.tanks.room = 7)
                .thenWaitUntil(() -> h.assertTrue(rig.tanks.amount(Tanks.OUT) == 0, "Waiting for the product")).thenIdle(20)
                .thenExecute(() -> {
                    h.assertTrue(rig.tanks.room == 0 && rig.ours.count(LAVA) > 50, "Nothing was refused");
                    // Without any product left there is no reason to touch it again.
                    int before = rig.tanks.amount(Tanks.IN);
                    rig.check(before, 0, 1050 - before);
                }).thenSucceed();
    }

    /** Only as much leaves the machine as the network has room for. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nearlyFullNetwork(GameTestHelper h) {
        var rig = new Rig(h, n -> Tanks.OUT);
        rig.space = 30;
        rig.fed().thenIdle(20).thenExecute(() -> {
            rig.check(1000, 20, rig.stocked + 30);
            h.assertTrue(rig.ours.take(LAVA, 5) == 5, "Could not take lava back");
            rig.total -= 5;
        }).thenIdle(20).thenExecute(() -> rig.check(1000, 15, rig.stocked + 30)).thenSucceed();
    }

    /** A stone and 1000 lava make 50 lava, and the 1000 stay in there. */
    private static Hatches mixer() {
        var mixer = new Hatches(1, 1, 100, List.of(new GenericStack(LAVA, 50)), List.of(new GenericStack(STONE, 1), new GenericStack(LAVA, 1000)));
        mixer.stay = Set.of(LAVA);
        return mixer;
    }

    /**
     * A machine that has all of its slots and tanks to itself, and never gives back an ingredient. AE2 never plans lava
     * from lava, so nothing but the CPU's handoff is ours. The second batch joins what the first one left behind.
     */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void mixerForACpu(GameTestHelper h) {
        var rig = new ResourceTests.Rig(h, TABLE, List.of(new GenericStack(STONE, 1), new GenericStack(LAVA, 1000)),
                List.of(new GenericStack(LAVA, 50)), AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.w.faces[4] |= 1 | 4;
        rig.w.faces[5] |= 2 | 8;
        var sequence = h.startSequence().thenIdle(3).thenExecute(() -> {
            rig.upload();
            lend(rig.w, mixer()).runs(h);
        }).thenWaitUntil(rig::ready);
        for (int batch = 1; batch <= 2; batch++) {
            int made = 50 * batch, kept = 1000 * batch;
            sequence.thenExecute(rig::push).thenWaitUntil(() -> h.assertTrue(rig.count(LAVA) == made, "Waiting for " + made + " lava, ME=" + rig.count(LAVA))).thenIdle(20).thenExecute(() -> h.assertTrue(rig.count(LAVA) == made && lava(rig.w.machines.get(0), h) == kept,
                    "Wrong lava: ME=" + rig.count(LAVA) + ", mixer=" + lava(rig.w.machines.get(0), h)));
        }
        sequence.thenSucceed();
    }

    /** It takes 9000 water and a coral block, and gives back 6000 and two of them. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void reactorCompletesACpuOrder(GameTestHelper h) {
        AEKey block = AEItemKey.of(Items.TUBE_CORAL_BLOCK), water = AEFluidKey.of(Fluids.WATER);
        AEKey meal = AEItemKey.of(Items.BONE_MEAL), salt = AEItemKey.of(AutoRig.item("mekanism:salt"));
        var outputs = List.of(new GenericStack(AEItemKey.of(Items.TUBE_CORAL), 2), new GenericStack(block, 2),
                new GenericStack(AEItemKey.of(Items.TUBE_CORAL_FAN), 2), new GenericStack(water, 6000));
        var rig = new ResourceTests.Rig(h, TABLE, List.of(new GenericStack(block, 1),
                new GenericStack(meal, 4), new GenericStack(salt, 4), new GenericStack(water, 9000)), outputs,
                AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.w.faces[4] |= 1 | 4;
        rig.w.faces[5] |= 2 | 8;
        var order = new ItemCpuOrder(rig);
        order.start(() -> {
            rig.upload();
            lend(rig.w, new Hatches(3, 1, 100, outputs, rig.inputs)).runs(h);
        }).thenWaitUntil(() -> {
            h.assertTrue(order.cpu != null, "Order was never submitted, see the first failure");
            h.assertTrue(!order.cpu.isBusy(), "Waiting for the order, pending=" + rig.w.pending());
        }).thenIdle(20).thenExecute(() -> {
            for (var stack : outputs) h.assertTrue(rig.count(stack.what()) == stack.amount(), "Expected " + stack + ", got " + rig.count(stack.what()));
            h.assertTrue(rig.count(meal) == 0 && rig.count(salt) == 0 && rig.w.pending().isEmpty() && rig.w.remainders.isEmpty(), "Something was left over");
        }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void mixerByItself(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.feed(0, 4, STONE, 1);
        rig.feed(1, 4, LAVA, 1000);
        h.startSequence().thenWaitUntil(() -> rig.online(LAVA)).thenExecute(() -> {
            rig.stock(STONE, 1);
            rig.stock(LAVA, 1000);
            rig.upload(TABLE, tile -> {});
            lend(rig.w, mixer()).runs(h);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(LAVA) == 50, "Waiting for the product")).thenIdle(20).thenExecute(() -> h.assertTrue(rig.count(LAVA) == 50 && rig.count(STONE) == 0
                && lava(rig.w.machines.get(0), h) == 1000, "Wrong lava: ME=" + rig.count(LAVA))).thenSucceed();
    }

    private static Hatches lend(Workshop w, Hatches to) { return to.connect(w.machines.get(0), w.machines.get(0).pos); }
    private static int lava(Machine machine, GameTestHelper h) {
        var tanks = Caps.at(Machine.level(h.getLevel()), ForgeCapabilities.FLUID_HANDLER, machine.pos, Direction.UP);
        return IntStream.range(0, tanks.getTanks()).map(tank -> tanks.getFluidInTank(tank).getAmount()).sum();
    }

    private static final class Rig {
        final AutoRig ours;
        final GameTestHelper h;
        final Tanks tanks;
        /** Everything there is, and how much of it only fills up the network until so much space is left. */
        long total = 1050, stocked, space = Long.MAX_VALUE;

        Rig(GameTestHelper h, IntUnaryOperator choice) {
            this.h = h;
            ours = new AutoRig(h, AEItems.FLUID_CELL_1K.stack());
            tanks = new Tanks(choice);
        }

        /** The network delivered 1000 to the machine by itself, which then made another 50. */
        GameTestSequence fed() {
            return h.startSequence().thenWaitUntil(() -> ours.online(LAVA)).thenExecute(() -> {
                var machine = ours.upload("minecraft:enchanting_table", tile -> {});
                tanks.connect(ours.r.storage, machine.pos);
                ours.stock(LAVA, 1000);
                ours.feed(0, 4, LAVA, 1000);
            }).thenWaitUntil(() -> h.assertTrue(tanks.amount(Tanks.IN) == 1000, "Waiting for the ingredient")).thenExecute(() -> {
                ours.w.supplies.get(0).key = null;
                ours.w.reconsider();
                if (space != Long.MAX_VALUE) {
                    stocked = ours.fill(LAVA) - space;
                    ours.take(LAVA, space);
                    total += stocked;
                }
                tanks.set(Tanks.OUT, LAVA.toStack(50));
                h.onEachTick(() -> {
                    long now = tanks.amount(Tanks.IN) + tanks.amount(Tanks.OUT) + ours.count(LAVA);
                    h.assertTrue(now == total, "There is " + now + " lava now instead of " + total);
                });
            });
        }

        void use(int amount) {
            tanks.set(Tanks.IN, LAVA.toStack(tanks.amount(Tanks.IN) - amount));
            total -= amount;
        }

        void check(int in, int out, long network) {
            h.assertTrue(tanks.amount(Tanks.IN) == in && tanks.amount(Tanks.OUT) == out && ours.count(LAVA) == network
                    && ours.w.remainders.isEmpty(), "Expected " + in + "/" + out + "/" + network + ", got "
                    + tanks.amount(Tanks.IN) + "/" + tanks.amount(Tanks.OUT) + "/" + ours.count(LAVA) + ", left over " + ours.w.remainders);
        }
    }
}
