package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import com.google.common.collect.HashMultiset;
import com.google.common.collect.Multiset;
import com.google.common.collect.Multisets;
import dev.appliedworkshops.CrowdTests.Crowd;
import dev.appliedworkshops.CrowdTests.Guest;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** The same crowd, and it stops at nothing: whole installations go in and out, and some of what it sends no honest client would. The server gets over all of it, and there are as many of everything as before. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class RowdyTests {
    @GameTest(template = "empty", timeoutTicks = 6000, batch = "rowdy 1")
    public static void haulingInstallations1(GameTestHelper h) { hauling(h, 1); }
    @GameTest(template = "empty", timeoutTicks = 6000, batch = "rowdy 2")
    public static void haulingInstallations2(GameTestHelper h) { hauling(h, 2); }
    private static void hauling(GameTestHelper h, long seed) { new Haulers(h, seed).run(3000, "goes in", "comes out", "time", "puts one down", "takes the core", "puts the core back"); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "rowdy 3")
    public static void anyRequest1(GameTestHelper h) { new Forgers(h, 1).run(600, "takes the core", "puts the core back"); }
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "rowdy 4")
    public static void anyRequest2(GameTestHelper h) { new Forgers(h, 2).run(600, "takes the core", "puts the core back"); }

    /**
     * With two installations. One player stores what another one has just put down, or breaks it up, or runs off with the core while a third one still holds the tool that would
     * put one down. What is inside goes along every time, and whatever is saved in between comes back the same.
     */
    private static class Haulers extends Crowd {
        static final AEItemKey GRAVEL = AEItemKey.of(Items.GRAVEL);
        /** How many of these are in there. */
        int stored = 2;
        /** From other tests. */
        private final List<? extends Entity> strays = TimeBoost.running(r.storage);

        Haulers(GameTestHelper h, long seed) {
            super(h, seed);
            r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
            for (int i = 0; i < stored; i++) ((Container) r.storage.getBlockEntity(CrowdTests.pair(s.rig).stored.pos.east())).setItem(0, new ItemStack(Items.GRAVEL, 64));
            s.rig.feed(0, -1, GRAVEL, 8);
            for (var guest : guests) for (var stack : List.of(new ItemStack(AreaTool.ITEM.get()), SoulBoost.items(4), TimeTests.bottle(), TimeTests.wand())) guest.player.getInventory().add(stack);
            for (Item item : List.of(Items.BARREL, Items.GRAVEL, AreaTool.ITEM.get(), TimeTests.bottle().getItem(), TimeTests.wand().getItem())) had.put(item, 0L);
        }

        @Override void tick() {
            super.tick();
            if (h.getTick() % 10 == 0) saved();
        }
        private void saved() {
            var lookup = r.level.registryAccess();
            r.room.workshops.forEach(Workshop::adoptName); // One with nothing left in it goes by its last machine until it is read again.
            var index = new RoomStore();
            index.add(r.room);
            var saved = index.save(new CompoundTag(), lookup);
            var then = RoomStore.read(saved, lookup);
            var before = plain(saved);
            var after = plain(then.save(new CompoundTag(), lookup));
            h.assertTrue(then.byId(r.room.id) != null && before.equals(after), "What was saved as " + Multisets.difference(before, after) + " comes back as " + Multisets.difference(after, before));
        }
        /** Entry by entry, in any order. Where a slot that names nothing would put it does not matter. */
        private static Multiset<String> plain(CompoundTag index) { return HashMultiset.create(List.of(index.toString().replaceAll("\\{Amount:\\d+L,Craft:.b,Face:-?\\d}", "{}").split("[\\[\\]]|(?<=}),(?=\\{)"))); }

        private List<Machine> sets() { return r.room.workshops.stream().flatMap(w -> w.machines.stream()).filter(m -> m.area != null).toList(); }
        @Override void check() {
            super.check();
            int now = sets().size();
            if (now != stored) done.merge(now > stored ? "goes in" : "comes out", 1, Integer::sum);
            stored = now;
            for (var one : TimeBoost.running(r.storage)) h.assertTrue(strays.contains(one) || r.room.workshops.stream().flatMap(w -> w.machines.stream()).anyMatch(m -> m.box().isInside(one.blockPosition())), "Nothing stands there any more, and it is still sped up");
        }

        @Override void core(Guest guest, CoreMenu menu) {
            int what = random.nextInt(16);
            if (what < 3) { // That is what he has come for. If it has to wait, he does not.
                send(guest, menu, "area", any(r.room.workshops).id, 0, random.nextInt(4) / 3, "", null);
                leave(guest);
                return;
            }
            if (what > 9 || stored == 0) {
                super.core(guest, menu);
                return;
            }
            var set = any(sets());
            UUID in = r.room.workshops.stream().filter(w -> w.machines.contains(set)).findFirst().orElseThrow().id;
            String id = set.id.toString();
            int place = random.nextInt(2) * Area.place(set.area.size().offset(-1, -1, -1)), side = place << 3 | random.nextInt(6); // On either of its blocks.
            switch (what) {
                case 3 -> send(guest, menu, "put_back", in, 0, 0, id, null);
                case 4 -> send(guest, menu, "relocate", in, 0, 0, id, null);
                case 5 -> send(guest, menu, "mark", in, side, random.nextInt(4), id, null);
                case 6 -> send(guest, menu, "only", in, side, 0, id, GRAVEL);
                case 7 -> { // Afterwards he still has it in his hand, whatever he does next.
                    var bag = guest.player.getInventory();
                    int slot = slot(bag, TimeBoost::is);
                    if (slot >= 0 && menu.getCarried().isEmpty()) menu.setCarried(bag.removeItem(slot, 1));
                    send(guest, menu, "time", in, 1 + place, 0, id, null);
                }
                default -> send(guest, menu, "surge", in, 1 + place, Math.max(random.nextInt(5), random.nextInt(5)), id, null); // More go in than come out.
            }
        }
        @Override void outside(Guest guest) {
            var bag = guest.player.getInventory();
            int slot = slot(bag, stack -> stack.is(AreaTool.ITEM.get()));
            if (slot < 0 || random.nextInt(2) == 0) {
                super.outside(guest);
                return;
            }
            bag.pickSlot(slot);
            var tool = bag.getSelected();
            var boxes = tiles(r.level, new BoundingBox(at).inflatedBy(8)).stream().filter(Container.class::isInstance).map(BlockEntity::getBlockPos).toList();
            if (tool.has(AreaTool.PLACING.get())) {
                var ground = at.offset(random.nextInt(9) - 4, -1, random.nextInt(9) - 4);
                note(guest, "puts one down", ground);
                CrowdTests.click(guest.player, ground);
            } else if (!boxes.isEmpty()) {
                var one = any(boxes);
                boolean breaks = random.nextInt(8) == 0;
                note(guest, breaks ? "breaks" : "marks", one);
                if (breaks) r.level.destroyBlock(one, true, guest.player);
                else {
                    tool.remove(AreaTool.FRAME.get());
                    for (var pos : boxes) if (pos.distManhattan(one) < 2) CrowdTests.click(guest.player, pos); // With what stands beside it.
                    open(guest);
                }
            }
        }
    }

    /** And here they make things up: workshops that are not there, numbers and names that make no sense, and goods that nobody has. */
    private static final class Forgers extends Haulers {
        /** What the others have no use for. */
        private static final List<String> MORE = List.of("rename", "room_name", "blocking", "schedule", "face", "faces", "supply", "supply", "supply", "limit", "limit", "recover", "abandon", "machines", "rows", "stock", "scan", "nonsense");

        Forgers(GameTestHelper h, long seed) { super(h, seed); }

        @Override void core(Guest guest, CoreMenu menu) {
            if (random.nextInt(3) > 0) super.core(guest, menu);
            else send(guest, menu, any(MORE), any(r.room.workshops).id, number(), number(), text(), key());
        }
        @Override void send(Guest guest, CoreMenu menu, String op, UUID group, int slot, int arg, String text, @Nullable AEKey key) {
            super.send(guest, menu, op, forged() ? any(List.of(CoreMenu.NONE, any(r.room.workshops).id)) : group, forged() ? number() : slot, forged() ? number() : arg, forged() ? text() : text, forged() ? key() : key);
        }
        private boolean forged() { return random.nextInt(8) == 0; }
        private @Nullable AEKey key() { return any(Arrays.asList(null, GRAVEL, GRAVEL, AEItemKey.of(AEBlocks.PATTERN_PROVIDER), AEItemKey.of(Items.DIAMOND_SWORD), AEFluidKey.of(Fluids.WATER))); }
        private int number() { return any(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE, -1, random.nextInt(200), random.nextInt(9), random.nextInt(9), random.nextInt(9))); }
        private String text() { return any(List.of("", "-5", "1e9", Long.toString(Long.MAX_VALUE), Integer.toString(random.nextInt(100)), "\u00a7c\n\ud83d", "a".repeat(64), "a".repeat(65), r.room.id.toString())); }
    }
}
