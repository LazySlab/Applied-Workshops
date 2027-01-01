package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The player clicks around on an installation that is at work, and nothing gets lost by that. Nor does it get any more. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class RestlessTests {
    private static final int ITEMS = 0, OUT = 2;
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), INGOT = AEItemKey.of(Items.IRON_INGOT), COAL = AEItemKey.of(Items.COAL);
    private static final AEKey WATER = AEFluidKey.of(Fluids.WATER), LAVA = AEFluidKey.of(Fluids.LAVA),
            OXYGEN = MekanismKey.of(MekanismChemicals.OXYGEN.asStack(1)), HYDROGEN = MekanismKey.of(MekanismChemicals.HYDROGEN.asStack(1));

    private static AutoRig rig(GameTestHelper h, ItemStack... cells) {
        var rig = new AutoRig(h, cells);
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack(4));
        h.onEachTick(rig::power);
        return rig;
    }

    /** A crusher only throws out its dust, and every seven ticks there is a way out for it or not. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void aCrusherClosedAndOpened(GameTestHelper h) {
        var rig = rig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(5, 3, 3), rig.r.owner);
        var work = t.crusher(12, false);
        LongSupplier dust = () -> Stream.concat(rig.me().getAvailableStacks().keySet().stream().map(key -> new GenericStack(key, rig.count(key))), rig.w.remainders.stream())
                .filter(stack -> stack.what() instanceof AEItemKey item && item.toStack().is(RealSite.IRON_DUST)).mapToLong(GenericStack::amount).sum() + t.lying(stack -> stack.is(RealSite.IRON_DUST));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            rig.r.ok(MarkTests.mark(rig, t.stored, t.at(2, 2, 1), Direction.UP, ITEMS, OUT));
            h.onEachTick(() -> {
                work.feed().run();
                if (h.getTick() % 7 == 0) rig.r.ok(MarkTests.mark(rig, t.stored, t.at(2, 0, 2), Direction.SOUTH, ITEMS, h.getTick() % 14 == 0 ? OUT : 0));
                h.assertTrue(dust.getAsLong() <= 12, "There is more than it can have made");
            });
        }).thenWaitUntil(() -> h.assertTrue(dust.getAsLong() == 12 && t.lying(any -> true) == 0, "There are " + dust.getAsLong() + ", and " + t.lying(any -> true) + " of that lie around")).thenIdle(200)
                .thenExecute(() -> h.assertTrue(dust.getAsLong() == 12, "Later there are " + dust.getAsLong())).thenSucceed();
    }

    /**
     * Chests, machines and tanks, and somebody who cannot make up his mind: what their sides are for, what goes in there, which workshop has them, and whether they are not
     * better off in the world. Now and then the cells are gone, or the power.
     */
    private static final class Restless {
        static final AEKey DIRT = AEItemKey.of(Items.DIRT), GRAVEL = AEItemKey.of(Items.GRAVEL);
        static final List<AEKey> ALL = List.of(DIRT, GRAVEL, RAW, WATER, LAVA, OXYGEN, HYDROGEN);
        final GameTestHelper h;
        final AutoRig rig;
        final RandomSource random;
        final Inside t;
        final Workshop second = new Workshop("Second");
        final BlockPos socket;
        final Map<AEKey, Long> all = new HashMap<>();
        final List<ItemStack> cells = new ArrayList<>();
        final boolean orders;
        Workshop in;
        int out, dark, pushed, moved, marked;
        String last = "";

        Restless(GameTestHelper h, int seed, boolean orders) {
            this.h = h;
            this.orders = orders;
            random = RandomSource.create(seed);
            rig = rig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.toStack());
            socket = rig.drive.getBlockPos().south();
            rig.r.room.workshops.add(second);
            t = new Inside(h, new Vec3i(7, 2, 1), rig.r.owner);
            String[] ids = {"minecraft:barrel", "minecraft:chest", "minecraft:chest", "minecraft:furnace", "mekanism:energized_smelter", "minecraft:crafter", "mekanism:basic_fluid_tank", "minecraft:hopper", "", "",
                    "minecraft:hopper", "mekanism:basic_chemical_tank", "", "mekanism:basic_fluid_tank"};
            for (int i = 0; i < ids.length; i++) {
                if (ids[i].startsWith("mekanism")) t.install(i % 7, i / 7, 0, ids[i]);
                else if (!ids[i].isEmpty()) t.put(i % 7, i / 7, 0, ids[i]);
            }
            store(rig.w);
            for (var w : rig.r.room.workshops) {
                w.bus = AEParts.EXPORT_BUS.stack();
                w.supplies.getLast().key = COAL;
                w.supplies.getLast().amount = 4;
                if (!orders) for (int i = 0; i < ALL.size(); i++) {
                    w.supplies.get(i).key = ALL.get(i);
                    w.supplies.get(i).amount = i < 3 ? 16 * i : 500 * i;
                }
                if (!orders) continue;
                w.resize(1);
                w.patterns.set(0, pattern(of(AEItemKey.of(Items.DIAMOND), 1), of(DIRT, 5), of(GRAVEL, 70), of(WATER, 1500)));
                w.patterns.set(1, pattern(of(AEItemKey.of(Items.EMERALD), 1), of(RAW, 3)));
                w.patterns.set(2, pattern(of(AEItemKey.of(Items.APPLE), 1), of(OXYGEN, 700), of(RAW, 1), of(LAVA, 300)));
            }
            rig.r.core.network().patternsChanged();
        }
        void store(Workshop w) {
            rig.r.ok(AreaMover.store(rig.r.core, w, new Selection(t.home.dimension(), t.box(), t.origin), rig.r.owner));
            in = w;
            t.stored = w.machines.getLast();
        }
        void run(int ticks) {
            h.startSequence().thenWaitUntil(() -> List.of(DIRT, WATER, OXYGEN).forEach(rig::online)).thenExecute(() -> {
                for (var key : ALL) rig.stock(key, all.merge(key, key instanceof AEItemKey ? 1000L : 3000L, Long::sum));
                rig.stock(COAL, 500);
            }).thenExecuteFor(ticks, () -> {
                count();
                act();
                count();
            }).thenExecute(() -> h.assertTrue(moved > 50 && marked > 200 && (!orders || pushed > 200), "Hardly anything has happened: " + pushed + " orders, " + moved + " moves, " + marked + " marks")).thenSucceed();
        }

        /** Wherever it may be. An ingot has been raw iron once. */
        void count() {
            if (dark > 0) return;
            var now = new HashMap<AEKey, Long>();
            for (var key : ALL) add(now, key, rig.count(key));
            add(now, INGOT, rig.count(INGOT));
            for (var w : rig.r.room.workshops) for (var stack : Stream.concat(w.pending().stream(), w.remainders.stream()).toList()) add(now, stack.what(), stack.amount());
            BlockPos.betweenClosedStream(t.box()).map(t.level()::getBlockEntity).forEach(tile -> {
                if (tile instanceof Container box) for (int i = 0; i < box.getContainerSize(); i++) if (!box.getItem(i).isEmpty()) add(now, AEItemKey.of(box.getItem(i)), box.getItem(i).getCount());
                if (!(tile instanceof TileEntityMekanism machine)) return;
                for (var slot : machine.getInventorySlots(null)) if (!slot.isEmpty()) add(now, AEItemKey.of(slot.getStack()), slot.getCount());
                for (var tank : machine.getFluidTanks(null)) if (!tank.isEmpty()) add(now, AEFluidKey.of(tank.getFluid()), tank.getFluidAmount());
                for (var tank : machine.getChemicalTanks(null)) if (!tank.isEmpty()) add(now, MekanismKey.of(tank.getStack()), tank.getStored());
            });
            for (var item : t.level().getEntitiesOfClass(ItemEntity.class, AABB.of(t.box()).inflate(8, 60, 8))) add(now, AEItemKey.of(item.getItem()), item.getItem().getCount());
            for (var key : ALL) h.assertTrue(now.get(key).equals(all.get(key)), "After " + last + " there are " + now.get(key) + " " + key + ", not " + all.get(key));
        }
        private static void add(Map<AEKey, Long> now, AEKey what, long amount) { now.merge(what.equals(INGOT) ? RAW : what, amount, Long::sum); }

        void act() {
            if (dark > 0 && --dark == 0) {
                for (int i = 0; i < cells.size(); i++) rig.drive.getInternalInventory().setItemDirect(i, cells.get(i));
                cells.clear();
                if (rig.r.level.isEmptyBlock(socket)) rig.r.level.setBlockAndUpdate(socket, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                if (!lit()) dark = 1;
            }
            if (out > 0 && --out == 0) {
                store(random.nextBoolean() ? rig.w : second);
                last = "it went in";
                return;
            }
            if (orders && dark == 0) order();
            if (t.stored == null || random.nextInt(3) > 0) return;
            int what = random.nextInt(100), side = Marks.side(new BlockPos(random.nextInt(7), random.nextInt(2), 0), Direction.values()[random.nextInt(6)]);
            if (what < 60) {
                if (says("mark", side, random.nextInt(3) * 8 + random.nextInt(4) + (random.nextInt(4) == 0 ? Marks.ALIKE : 0), null)) marked++;
            } else if (what < 85) {
                if (says("only", side, 0, ALL.get(random.nextInt(ALL.size())))) marked++;
            } else if (what < 87) says("marks", 0, random.nextInt(4), null);
            else if (what < 91) {
                in = in == second ? rig.w : second;
                h.assertTrue(says("adopt", 0, 0, null), "It cannot change hands");
                moved++;
            } else if (what < 95) {
                rig.r.ok(AreaMover.putBack(rig.r.core, in, t.stored, rig.r.owner));
                t.stored = null;
                out = 1 + random.nextInt(10);
                moved++;
                last = "it went home";
            } else if (what == 95) saved();
            else if (what < 98 && dark == 0) {
                if (random.nextBoolean()) {
                    var slots = rig.drive.getInternalInventory();
                    for (int i = 0; i < 3; i++) slots.getStackInSlot(i); // That writes them down. Up to 19.2.17, AE2 forgets what is new in all the others when one of them is taken out.
                    for (int i = 0; i < 3; i++) cells.add(slots.extractItem(i, 1, false));
                } else rig.r.level.removeBlock(socket, false);
                dark = 6 + random.nextInt(40);
                last = "it was dark";
            }
        }
        private boolean says(String op, int slot, int arg, AEKey key) {
            last = op + " " + slot + " " + arg + " " + key;
            boolean said = CoreActions.execute(rig.r.owner, rig.r.core, op, in.id, slot, arg, t.stored.id.toString(), key) == null;
            if (random.nextInt(10) > 0) t.stored.pausedUntil = 0; // If it waited for him every time hardly anything would ever move.
            return said;
        }
        private boolean lit() {
            var grid = rig.r.core.network().grid();
            return grid != null && rig.drive.getMainNode().isActive() && Stream.of(DIRT, WATER, OXYGEN).allMatch(key -> rig.me().insert(key, 1, Actionable.SIMULATE, rig.r.core.network().source()) == 1);
        }
        /** Whatever is saved comes back like that. */
        private void saved() {
            var lookup = rig.r.level.registryAccess();
            var alone = new RoomStore();
            alone.add(rig.r.room);
            var then = RoomStore.read(alone.save(new CompoundTag(), lookup), lookup).byId(rig.r.room.id).workshops.stream().flatMap(w -> w.machines.stream()).findFirst().orElseThrow();
            h.assertTrue(Arrays.equals(then.marks.save(), t.stored.marks.save()) && then.marks.save(lookup).equals(t.stored.marks.save(lookup)) && then.fed.equals(t.stored.fed)
                    && then.queued().stream().map(Object::toString).sorted().toList().equals(t.stored.queued().stream().map(Object::toString).sorted().toList()), "It is saved as something else");
        }
        /** As a crafting CPU does it, with what is in the network. */
        private void order() {
            for (var w : rig.r.room.workshops) for (var stack : w.patterns) {
                if (stack.isEmpty() || random.nextInt(4) > 0) continue;
                var details = PatternDetailsHelper.decodePattern(stack, rig.r.level);
                var needs = Arrays.stream(details.getInputs()).map(input -> new GenericStack(input.getPossibleInputs()[0].what(), input.getPossibleInputs()[0].amount() * input.getMultiplier())).toList();
                if (needs.stream().anyMatch(need -> rig.count(need.what()) < need.amount()) || !Routing.push(rig.r.core, w, details, needs.stream().map(need -> {
                    var counter = new KeyCounter();
                    counter.add(need.what(), need.amount());
                    return counter;
                }).toArray(KeyCounter[]::new))) continue;
                for (var need : needs) h.assertTrue(rig.take(need.what(), need.amount()) == need.amount(), "It is not there any more");
                last = "an order";
                pushed++;
            }
        }
    }
    /** The supplies keep some of everything in there. */
    @GameTest(template = "empty", timeoutTicks = 4500)
    public static void restlessSupplies(GameTestHelper h) { new Restless(h, 2, false).run(4000); }
    /** Three patterns, and as much is ordered as anybody takes. */
    @GameTest(template = "empty", timeoutTicks = 4500)
    public static void restlessOrders(GameTestHelper h) { new Restless(h, 9, true).run(4000); }
}
