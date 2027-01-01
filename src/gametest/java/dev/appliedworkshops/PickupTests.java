package dev.appliedworkshops;

import static dev.appliedworkshops.AppliedWorkshops.message;

import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.blockentity.misc.InscriberBlockEntity;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Out of the room into the bag: the machine and all that was in it, or nothing at all. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PickupTests {
    private static Component pickUp(AssetTests.Rig r, Machine m) {
        return CoreActions.execute(r.owner, r.core, "withdraw", r.shop.id, 0, 1, m.id.toString());
    }

    private static Map<Item, Integer> bag(AssetTests.Rig r) {
        var all = new TreeMap<Item, Integer>((a, b) -> BuiltInRegistries.ITEM.getKey(a).compareTo(BuiltInRegistries.ITEM.getKey(b)));
        r.owner.getInventory().items.stream().filter(stack -> !stack.isEmpty()).forEach(stack -> all.merge(stack.getItem(), stack.getCount(), Integer::sum));
        return all;
    }

    /** In the middle of its work, with ten experience from gold it has already smelted. */
    private static Machine furnace(AssetTests.Rig r) {
        r.level.setBlockAndUpdate(r.top, Blocks.FURNACE.defaultBlockState());
        var furnace = (FurnaceBlockEntity) r.level.getBlockEntity(r.top);
        furnace.setItem(0, new ItemStack(Items.RAW_GOLD, 5));
        furnace.setItem(1, new ItemStack(Items.COAL, 3));
        furnace.setItem(2, new ItemStack(Items.GOLD_INGOT, 7));
        RecipeHolder<?> gold = r.level.getRecipeManager().byKey(ResourceLocation.withDefaultNamespace("gold_ingot_from_smelting_raw_gold")).orElseThrow();
        for (int i = 0; i < 10; i++) furnace.setRecipeUsed(gold);
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        return r.shop.machines.getLast();
    }

    private static int experience(AssetTests.Rig r) {
        var orbs = r.level.getEntitiesOfClass(ExperienceOrb.class, new AABB(r.owner.blockPosition()).inflate(3));
        int all = orbs.stream().mapToInt(orb -> orb.getValue() * orb.saveWithoutId(new CompoundTag()).getInt("Count")).sum(); // Two of the same size may become one.
        orbs.forEach(ExperienceOrb::discard);
        return all;
    }

    private static CompoundTag data(AssetTests.Rig r, Machine m) { return r.storage.getBlockEntity(m.pos).saveWithoutMetadata(r.storage.registryAccess()); }

    @GameTest(template = "empty")
    public static void itBringsAllThatIsInIt(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var neighbour = furnace(r);
        var bay = AssetTests.nextBay(r);
        var m = furnace(r);
        h.assertTrue(m.pos.equals(bay), "Not in the next bay");
        r.ok(pickUp(r, m));
        h.assertTrue(bag(r).equals(Map.of(Items.FURNACE, 1, Items.RAW_GOLD, 5, Items.COAL, 3, Items.GOLD_INGOT, 7)), "In the bag: " + bag(r));
        h.assertTrue(experience(r) == 10, "What it had learnt is gone");
        h.assertTrue(r.shop.machines.equals(List.of(neighbour)) && r.storage.isEmptyBlock(m.pos) && AssetTests.nextBay(r).equals(bay), "Its bay is still taken");
        h.assertTrue(r.level.isEmptyBlock(r.top), "It is above the core as well");
        r.denied(pickUp(r, m));
        // One of the same kind among what is in it does not count for the machine itself.
        r.owner.getInventory().clearContent();
        r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) r.level.getBlockEntity(r.top)).setItem(3, new ItemStack(Items.BARREL, 3));
        ((BarrelBlockEntity) r.level.getBlockEntity(r.top)).setItem(9, new ItemStack(Items.DIAMOND, 64));
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        r.ok(pickUp(r, r.shop.machines.getLast()));
        h.assertTrue(bag(r).equals(Map.of(Items.BARREL, 4, Items.DIAMOND, 64)) && experience(r) == 0, "In the bag: " + bag(r));
        h.succeed();
    }

    /** AE2 goes by a hash when it counts them, and has to take some of these for the same. There is one of each, that is what the page says, and all of them come along. */
    @GameTest(template = "empty")
    public static void oneOfEachSword(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
        var enchantments = r.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for (int i = 0; i < 14; i++) {
            var sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.enchant(enchantments.getOrThrow(Enchantments.SHARPNESS), 1 + i % 5);
            sword.enchant(enchantments.getOrThrow(Enchantments.UNBREAKING), 1 + i / 5);
            ((BarrelBlockEntity) r.level.getBlockEntity(r.top)).setItem(i, sword);
        }
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        var page = new CompoundTag();
        MachineContents.describe(page, r.storage, r.shop.machines.getLast());
        h.assertTrue(page.getInt("hidden") == 4 && page.getList("stored", Tag.TAG_COMPOUND).stream().allMatch(kind -> ((CompoundTag) kind).getLong("amount") == 1), "The page says " + page);
        r.ok(pickUp(r, r.shop.machines.getLast()));
        h.assertTrue(bag(r).equals(Map.of(Items.BARREL, 1, Items.DIAMOND_SWORD, 14)), "In the bag: " + bag(r));
        h.succeed();
    }

    /** Then it goes on with its work as if nothing had happened, whether that was clear from the start or only once it was in pieces. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aFullBagLeavesItAsItWas(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = furnace(r);
        var items = r.owner.getInventory().items;
        var full = message("inventory_full");
        for (int free = 0; free < 4; free++) {
            for (int i = 0; i < items.size(); i++) items.set(i, i < free ? ItemStack.EMPTY : new ItemStack(Items.STONE, 64));
            for (boolean creative : new boolean[] {false, true}) {
                r.owner.getAbilities().instabuild = creative;
                var before = data(r, m);
                h.assertTrue(full.equals(pickUp(r, m)), "With " + free + " free slots nobody complains");
                h.assertTrue(r.shop.machines.equals(List.of(m)) && data(r, m).equals(before), "With " + free + " free slots " + before + " became " + data(r, m));
                h.assertTrue(bag(r).equals(Map.of(Items.STONE, (36 - free) * 64)) && experience(r) == 0, "Something of it came along: " + bag(r));
            }
        }
        r.owner.getAbilities().instabuild = false;
        for (int i = 0; i < 4; i++) items.set(i, ItemStack.EMPTY);
        var furnace = (FurnaceBlockEntity) r.storage.getBlockEntity(m.pos);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(furnace.getItem(2).getCount() == 9, "It does not work any more")).thenExecute(() -> {
            r.ok(pickUp(r, m));
            var now = bag(r);
            h.assertTrue(now.get(Items.GOLD_INGOT) + now.get(Items.RAW_GOLD) == 12 && now.get(Items.COAL) == 2 && now.get(Items.FURNACE) == 1 && experience(r) == 12, "In the bag: " + now);
        }).thenSucceed();
    }

    /** Whatever other mods make of it, there is one machine afterwards, and it is whole. */
    @GameTest(template = "empty")
    public static void whoeverKeepsTheDropsKeepsNothing(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = furnace(r);
        var before = data(r, m);
        Consumer<BlockDropsEvent> greedy = event -> {
            if (event.getLevel() != r.storage || !event.getPos().equals(m.pos)) return;
            event.setCanceled(true);
            r.storage.removeBlock(m.pos.above(), false); // As if it had been a tall one.
        };
        Consumer<BlockDropsEvent> clumsy = event -> { if (event.getLevel() == r.storage && event.getPos().equals(m.pos)) throw new IllegalStateException("On purpose"); };
        for (var mod : List.of(greedy, clumsy)) {
            NeoForge.EVENT_BUS.addListener(BlockDropsEvent.class, mod);
            try {
                h.assertTrue(message("pick_up_loses", Blocks.FURNACE.getName()).equals(pickUp(r, m)), "Nobody misses the furnace");
            } finally {
                NeoForge.EVENT_BUS.unregister(mod);
            }
            h.assertTrue(r.shop.machines.equals(List.of(m)) && data(r, m).equals(before) && r.owner.getInventory().isEmpty() && experience(r) == 0, before + " became " + data(r, m));
            for (var side : Direction.values()) h.assertTrue(r.storage.getBlockEntity(m.pos.relative(side)) instanceof MachinePorts.Port, "It has no port any more: " + side);
        }
        r.ok(pickUp(r, m));
        h.succeed();
    }

    /** Some hand themselves over before they are broken, and once more while they are: a shulker box to somebody in creative mode, and Create's clipboard to all that is no real player. */
    @GameTest(template = "empty")
    public static void nobodyComesTwice(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.level.setBlockAndUpdate(r.top, Blocks.SHULKER_BOX.defaultBlockState());
        ((ShulkerBoxBlockEntity) r.level.getBlockEntity(r.top)).setItem(0, new ItemStack(Items.DIAMOND, 5));
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        FakePlayerFactory.get(r.storage, r.owner.getGameProfile()).gameMode.changeGameModeForPlayer(GameType.CREATIVE);
        r.ok(pickUp(r, r.shop.machines.getFirst()));
        h.assertTrue(bag(r).equals(Map.of(Items.SHULKER_BOX, 1)), "In the bag: " + bag(r));
        var box = r.owner.getInventory().items.stream().filter(stack -> stack.is(Items.SHULKER_BOX)).findFirst().orElseThrow();
        h.assertTrue(box.get(DataComponents.CONTAINER).copyOne().getCount() == 5, "Its diamonds are gone");
        h.succeed();
    }

    /** Should anything be missing, there would be no way back for it. So it is not even tried. */
    @GameTest(template = "empty")
    public static void whatCannotBeReadBackStaysWhole(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = furnace(r);
        var odd = new FurnaceBlockEntity(m.pos, r.storage.getBlockState(m.pos)) {
            @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
                super.saveAdditional(tag, lookup);
                tag.getCompound("RecipesUsed").putInt("Not a name", 1);
            }
        };
        odd.setItem(2, new ItemStack(Items.GOLD_INGOT, 7));
        r.storage.setBlockEntity(odd);
        Consumer<BlockDropsEvent> greedy = event -> { if (event.getLevel() == r.storage && event.getPos().equals(m.pos)) event.setCanceled(true); };
        NeoForge.EVENT_BUS.addListener(BlockDropsEvent.class, greedy);
        try {
            var error = pickUp(r, m);
            h.assertTrue(message("unreadable", Blocks.FURNACE.getName()).equals(error), "Not refused for that: " + error);
        } finally {
            NeoForge.EVENT_BUS.unregister(greedy);
        }
        h.assertTrue(r.storage.getBlockEntity(m.pos) == odd && odd.getItem(2).getCount() == 7 && r.shop.machines.equals(List.of(m)) && r.owner.getInventory().isEmpty(), "It was taken to pieces");
        h.succeed();
    }

    /** AE2's own way of taking its machines down keeps the name that somebody has given them. */
    @GameTest(template = "empty")
    public static void anInscriberKeepsItsName(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var named = AEBlocks.INSCRIBER.stack();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Printer"));
        r.ok(r.install(named));
        var m = r.shop.machines.getFirst();
        var inscriber = (InscriberBlockEntity) r.storage.getBlockEntity(m.pos);
        inscriber.getUpgrades().addItems(AEItems.SPEED_CARD.stack(3));
        inscriber.getInternalInventory().setItemDirect(0, AEItems.LOGIC_PROCESSOR_PRESS.stack());
        inscriber.getInternalInventory().setItemDirect(2, new ItemStack(Items.GOLD_INGOT, 5));
        r.ok(pickUp(r, m));
        h.assertTrue(bag(r).equals(Map.of(AEBlocks.INSCRIBER.asItem(), 1, AEItems.SPEED_CARD.asItem(), 3, AEItems.LOGIC_PROCESSOR_PRESS.asItem(), 1, Items.GOLD_INGOT, 5)), "In the bag: " + bag(r));
        var back = r.owner.getInventory().items.stream().filter(AEBlocks.INSCRIBER::is).findFirst().orElseThrow();
        h.assertTrue(back.getHoverName().getString().equals("Printer"), "Now it is called " + back.getHoverName().getString());
        r.ok(r.install(back));
        h.assertTrue(((InscriberBlockEntity) r.storage.getBlockEntity(r.shop.machines.getFirst().pos)).getName().getString().equals("Printer"), "Back inside it has lost its name");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void notFromAfarNorInAdventureMode(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var m = furnace(r);
        r.denied(CoreActions.execute(r.owner, r.core, "withdraw", r.shop.id, 0, 2, m.id.toString()));
        r.owner.getAbilities().mayBuild = false;
        h.assertTrue(message("protected").equals(pickUp(r, m)), "In adventure mode nobody breaks anything");
        r.owner.getAbilities().mayBuild = true;
        h.assertTrue(r.shop.machines.equals(List.of(m)) && r.owner.getInventory().isEmpty(), "It moved all the same");
        r.owner.setPos(r.owner.position().add(40, 0, 0));
        r.denied(pickUp(r, m));
        h.succeed();
    }
}
