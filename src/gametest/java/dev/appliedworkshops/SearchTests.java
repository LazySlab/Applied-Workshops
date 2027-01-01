package dev.appliedworkshops;
import static dev.appliedworkshops.Cpu.of;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.core.definitions.AEItems;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.AssetTests.Rig;
import cy.jdkdigital.productivelib.common.block.entity.UpgradeableBlockEntity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Upgrade;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.util.UpgradeUtils;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** What the client gets to know while somebody searches: all patterns, what the workshops are told to keep in stock, and every machine with whatever is in it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class SearchTests {
    private static final AEItemKey SAND = AEItemKey.of(Items.SAND), GRAVEL = AEItemKey.of(Items.GRAVEL), GLASS = AEItemKey.of(Items.GLASS), CARD = AEItemKey.of(AEItems.SPEED_CARD);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    private static final MekanismKey OXYGEN = MekanismKey.of(MekanismGases.OXYGEN.getStack(1));
    private static final Set<AEKey> DYES = Stream.of(DyeColor.values()).map(color -> AEItemKey.of(DyeItem.byColor(color))).collect(Collectors.toSet());

    /** All of it from there on, asked for the way the client does. How many times it has to ask is up to how busy the server is. */
    private static List<CompoundTag> batches(Rig r, CoreBlockEntity core, int start) {
        var all = new ArrayList<CompoundTag>();
        for (int from = start; ; from = all.get(all.size() - 1).getInt("next")) {
            var batch = CoreSnapshot.scan(core, r.owner, from);
            r.h.assertTrue(batch.getString("tab").equals("SEARCH") && batch.contains("page") && batch.getInt("page") == from, "Asked for " + from + ", got " + batch);
            all.add(batch);
            if (!batch.contains("next")) return all;
            r.h.assertTrue(batch.getInt("next") > Math.max(0, from), "Goes round in circles at " + from);
        }
    }
    private static List<CompoundTag> batches(Rig r) { return batches(r, r.core, 0); }
    private static List<CompoundTag> entries(CompoundTag batch) { return batch.getList("entries", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList(); }
    private static List<CompoundTag> found(Rig r, CoreBlockEntity core, int start) { return batches(r, core, start).stream().flatMap(batch -> entries(batch).stream()).toList(); }
    private static List<CompoundTag> found(Rig r) { return found(r, r.core, 0); }
    private static CompoundTag machine(Rig r, Workshop w, int index) {
        var same = found(r).stream().filter(entry -> entry.getUUID("id").equals(w.id) && entry.contains("machine") && entry.getInt("machine") == index).toList();
        r.h.assertTrue(same.size() == 1, "Machine " + index + " is there " + same.size() + " times");
        return same.get(0);
    }
    private static List<AEKey> keys(Rig r, CompoundTag entry, String list) {
        return entry.getList(list, Tag.TAG_COMPOUND).stream().map(key -> AEKey.fromTagGeneric((CompoundTag) key)).toList();
    }
    private static void has(Rig r, CompoundTag entry, String list, Set<? extends AEKey> all) {
        var told = keys(r, entry, list);
        r.h.assertTrue(told.size() == all.size() && Set.copyOf(told).equals(all) && entry.contains(list) != all.isEmpty(), "Instead of " + all + " it has in " + list + ": " + entry);
    }
    private static Map<Integer, AEKey> rules(Rig r, CompoundTag entry, String list) {
        return entry.getList(list, Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .collect(Collectors.toMap(rule -> rule.getInt("slot"), rule -> AEKey.fromTagGeneric(rule.getCompound("key"))));
    }
    /** What a page says about a machine. */
    private static CompoundTag page(Rig r, Machine machine) {
        var page = new CompoundTag();
        MachineContents.describe(page, r.storage, machine);
        return page;
    }
    private static List<AEKey> shown(Rig r, CompoundTag page, String list) {
        return page.getList(list, Tag.TAG_COMPOUND).stream().map(line -> AEKey.fromTagGeneric(((CompoundTag) line).getCompound("key"))).toList();
    }

    private static ItemStack named(ItemLike item, int letters) {
        var stack = new ItemStack(item);
        stack.setHoverName(Component.literal("w".repeat(letters)));
        return stack;
    }
    private static void fill(BlockEntity box, ItemStack... stacks) { for (int i = 0; i < stacks.length; i++) ((Container) box).setItem(i, stacks[i]); }
    private static void dyes(BlockEntity box) { fill(box, Stream.of(DyeColor.values()).map(color -> new ItemStack(DyeItem.byColor(color), 1 + color.getId())).toArray(ItemStack[]::new)); }

    /** Each goes by its slot, with all that it takes and all that it makes, whatever kind of thing that is, and each of them once. One that nobody can read is left out. */
    @GameTest(template = "empty")
    public static void whatPatternsAreAbout(GameTestHelper h) {
        var r = new Rig(h);
        r.shop.resize(2);
        r.shop.patterns.set(1, PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {of(SAND, 2), of(WATER, 500), of(SAND, 3)}, new GenericStack[] {of(GRAVEL, 1), of(OXYGEN, 10), of(SAND, 1), of(GRAVEL, 2)}));
        r.shop.patterns.set(4, AEItems.PROCESSING_PATTERN.stack()); // Nothing is written on it.
        r.shop.patterns.set(12, Cpu.pattern(of(WATER, 1000), of(OXYGEN, 1)));
        var found = found(r);
        h.assertTrue(found.stream().map(entry -> entry.getInt("slot")).toList().equals(List.of(1, 12)) && found.stream().allMatch(entry -> entry.getUUID("id").equals(r.shop.id)), "Found " + found);
        has(r, found.get(0), "uses", Set.of(SAND, WATER));
        has(r, found.get(0), "makes", Set.of(GRAVEL, OXYGEN, SAND));
        has(r, found.get(found.size() - 1), "uses", Set.of(OXYGEN));
        has(r, found.get(found.size() - 1), "makes", Set.of(WATER));
        h.assertTrue(CoreSnapshot.scan(r.core, r.owner, 0).getInt("total") == 19, "Eighteen slots and what else is written down are not " + CoreSnapshot.scan(r.core, r.owner, 0).getInt("total"));
        h.succeed();
    }

    /** Only what he would find on the pages. A list without its bus is on none, and next to a provider or without a machine there is no room for what there has to be enough of. */
    @GameTest(template = "empty")
    public static void whatIsKeptInStock(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        rig.feed(2, -1, WATER, 500);
        rig.feed(5, -1, SAND, 0);
        rig.limit(1, GLASS, 64);
        rig.limit(8, OXYGEN, 10);
        Map<Integer, AEKey> fed = Map.of(2, WATER, 5, SAND), enough = Map.of(1, GLASS, 8, OXYGEN);
        keeps(r, fed, Map.of(), "without a machine");
        rig.upload("minecraft:furnace", tile -> {});
        keeps(r, fed, enough, "on its own");
        r.shop.resize(1);
        keeps(r, fed, Map.of(), "next to a provider");
        r.shop.resize(0);
        var bus = r.shop.bus;
        r.shop.bus = ItemStack.EMPTY;
        keeps(r, Map.of(), enough, "without a bus");
        r.shop.limits.forEach(limit -> limit.key = null);
        h.assertTrue(found(r).size() == 1, "There is only a furnace, but it tells of " + found(r));
        r.shop.bus = bus;
        keeps(r, fed, Map.of(), "with the bus back in");
        h.succeed();
    }
    private static void keeps(Rig r, Map<Integer, AEKey> supplies, Map<Integer, AEKey> limits, String when) {
        var entry = found(r).stream().filter(any -> !any.contains("slot") && !any.contains("machine")).toList();
        r.h.assertTrue(entry.size() == 1 && entry.get(0).getUUID("id").equals(r.shop.id) && rules(r, entry.get(0), "supplies").equals(supplies)
                && rules(r, entry.get(0), "limits").equals(limits), "It says " + entry + " " + when);
    }

    /** Which one it is, what it looks like, what somebody has called it, and all of what is in there. The page still names ten kinds, and how many more there are. */
    @GameTest(template = "empty")
    public static void whatMachinesAre(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        var last = new Workshop("Last");
        r.room.workshops.add(last);
        rig.upload("minecraft:furnace", tile -> {});
        rig.upload("ae2:inscriber", tile -> {
            var anvil = new ItemStack(AutoRig.block("ae2:inscriber"));
            anvil.setHoverName(Component.literal("Presser"));
            tile.getBlockState().getBlock().setPlacedBy(r.level, tile.getBlockPos(), tile.getBlockState(), r.owner, anvil);
            ((IUpgradeableObject) tile).getUpgrades().addItems(CARD.toStack(3));
        });
        rig.upload(last, "minecraft:barrel", SearchTests::dyes);
        rig.upload(last, "mekanism:enrichment_chamber", tile -> ((TileEntityMekanism) tile).getComponent().addUpgrades(Upgrade.SPEED, 2));
        var furnace = machine(r, r.shop, 0);
        h.assertTrue(furnace.getAllKeys().equals(Set.of("id", "machine", "is", "icon")), "There is nothing in it, but it says " + furnace);
        var inscriber = machine(r, r.shop, 1);
        h.assertTrue(icon(r, inscriber).is(AutoRig.item("ae2:inscriber")) && inscriber.getString("called").equals("Presser"), "The second one is " + inscriber);
        has(r, inscriber, "upgrades", Set.of(CARD));
        has(r, inscriber, "stored", Set.of());
        var barrel = machine(r, last, 0);
        h.assertTrue(icon(r, barrel).is(Items.BARREL) && !barrel.contains("called"), "In the last workshop there is " + barrel);
        has(r, barrel, "stored", DYES);
        has(r, machine(r, last, 1), "upgrades", Set.of(AEItemKey.of(UpgradeUtils.getStack(Upgrade.SPEED))));
        var page = page(r, last.machines.get(0));
        h.assertTrue(shown(r, page, "stored").equals(keys(r, barrel, "stored").subList(0, 10)) && page.getInt("hidden") == 6, "The page says " + page);
        h.succeed();
    }
    private static ItemStack icon(Rig r, CompoundTag entry) { return ItemStack.of(entry.getCompound("icon")); }

    /** Nobody sees from outside who lives in there, and seventeen hives look all the same. */
    @GameTest(template = "empty")
    public static void whoLivesInAHive(GameTestHelper h) throws CommandSyntaxException {
        var rig = new AutoRig(h);
        var level = rig.r.storage;
        var size = new Vec3i(1, 3, 2);
        var at = rig.ground(size);
        var hive = at.offset(0, 1, 1);
        rig.put(at, 0, 0, 0, state("productivebees:feeder"));
        Caps.at(level, ForgeCapabilities.ITEM_HANDLER, at, Direction.NORTH).insertItem(0, new ItemStack(Items.POPPY), false);
        level.setBlock(hive, state("productivebees:advanced_oak_beehive[expanded=up]"), 2);
        level.setBlock(hive.above(), state("productivebees:expansion_box_oak[expanded=up]"), 2);
        var simulator = new ItemStack(AutoRig.item("productivebees:upgrade_simulator"));
        ((UpgradeableBlockEntity) level.getBlockEntity(hive)).getUpgradeHandler().orElseThrow(IllegalStateException::new).insertItem(0, simulator, false);
        var kinds = List.of("iron", "gold", "diamond", "emerald", "coal", "redstone", "lapis", "quartz", "copper", "obsidian", "glowing", "amethyst");
        var bees = new ListTag();
        for (String kind : Stream.concat(kinds.stream(), Stream.of("iron")).toList()) {
            var data = new CompoundTag();
            data.putString("id", "productivebees:configurable_bee");
            data.putString("type", "productivebees:" + kind);
            var bee = new CompoundTag();
            bee.put("EntityData", data);
            bee.putInt("TicksInHive", 0);
            bee.putInt("MinOccupationTicks", 1000);
            bees.add(bee);
        }
        var tile = level.getBlockEntity(hive);
        var saved = tile.saveWithoutMetadata();
        var hives = new CompoundTag();
        hives.put("Inhabitants", bees);
        saved.put("BeeList", hives);
        tile.load(saved);
        var set = rig.install(at, size, BlockPos.ZERO);
        var found = machine(rig.r, rig.w, 0);
        var names = found.getList("bees", Tag.TAG_STRING).stream().map(name -> (Component) Component.Serializer.fromJson(name.getAsString())).toList();
        h.assertTrue(names.size() == 12 && Set.copyOf(names).equals(kinds.stream().map(kind -> Component.translatable("entity.productivebees." + kind + "_bee")).collect(Collectors.toSet())), "In there live " + names);
        has(rig.r, found, "stored", Set.of(AEItemKey.of(Items.POPPY)));
        has(rig.r, found, "upgrades", Set.of(AEItemKey.of(simulator)));
        var page = page(rig.r, set);
        h.assertTrue(page.getList("bees", Tag.TAG_COMPOUND).size() == 10 && page.getInt("hidden") == 2, "The page says " + page);
        h.succeed();
    }

    private static BlockState state(String text) throws CommandSyntaxException { return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false).blockState(); }

    /** What is in the chests of an installation counts as well. To go through a large one takes a while, so the page and the search share what one of them has seen. */
    @GameTest(template = "empty")
    public static void whatIsInAnInstallation(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        var set = set(rig, Blocks.FURNACE, Blocks.BARREL, Blocks.FURNACE, Blocks.FURNACE, Blocks.FURNACE);
        var barrel = r.storage.getBlockEntity(set.pos.east());
        fill(r.storage.getBlockEntity(set.pos), SAND.toStack(5));
        dyes(barrel);
        var all = new HashSet<>(DYES);
        all.add(SAND);
        h.startSequence().thenIdle(5).thenExecute(() -> {
            has(r, machine(r, rig.w, 0), "stored", all);
            ((Container) barrel).clearContent();
            h.assertTrue(page(r, set).getInt("hidden") == 7, "The page has looked once more: " + page(r, set));
        }).thenIdle(5).thenExecute(() -> {
            h.assertTrue(shown(r, page(r, set), "stored").equals(List.of(SAND)), "The page still says " + page(r, set));
            dyes(barrel);
            has(r, machine(r, rig.w, 0), "stored", Set.of(SAND));
        }).thenIdle(5).thenExecute(() -> has(r, machine(r, rig.w, 0), "stored", all)).thenSucceed();
    }

    /** An installation of blocks in a row. */
    private static Machine set(AutoRig rig, Block... blocks) {
        var size = new Vec3i(blocks.length, 1, 1);
        var at = rig.ground(size);
        for (int x = 0; x < blocks.length; x++) rig.put(at, x, 0, 0, blocks[x].defaultBlockState());
        return rig.install(at, size, BlockPos.ZERO);
    }

    /** Many patterns, many machines, and a workshop with nothing in it. Every one is told once and in order, wherever the client goes on. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void oneBatchAfterTheOther(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
        Workshop empty = new Workshop(""), last = new Workshop("Last");
        r.room.workshops.addAll(List.of(empty, last));
        rig.w.resize(40);
        for (int i = 0; i < 360; i++) if (i % 5 > 0) rig.w.patterns.set(i, Cpu.pattern(of(GRAVEL, i), of(SAND, 1)));
        rig.feed(0, -1, SAND, 0);
        for (int i = 0; i < 3; i++) rig.upload("minecraft:furnace", tile -> {});
        last.resize(1);
        last.patterns.set(8, Cpu.pattern(of(SAND, 1), of(GRAVEL, 1)));
        for (int i = 0; i < 60; i++) rig.upload(last, "minecraft:barrel", SearchTests::dyes);
        // What there is to tell, by its place.
        var want = new ArrayList<String>();
        for (var w : r.room.workshops) {
            for (int i = 0; i < w.patterns.size(); i++) want.add(w.patterns.get(i).isEmpty() ? null : w.id + " slot " + i);
            want.add(w == rig.w ? w.id + " supplies" : null);
            for (int i = 0; i < w.machines.size(); i++) want.add(w.id + " machine " + i);
        }
        var batches = batches(r);
        h.assertTrue(batches.size() > 2, "All of that in " + batches.size()); // However quick it is, there are too many bytes.
        h.assertTrue(batches.stream().flatMap(batch -> entries(batch).stream()).map(SearchTests::place).toList().equals(want.stream().filter(place -> place != null).toList()), "Not everything once and in order");
        for (var batch : batches) h.assertTrue(batch.getInt("total") == want.size() && batch.sizeInBytes() < 210_000 && !batch.contains("partial"), batch.getInt("total") + " places of " + want.size() + ", in " + batch.sizeInBytes() + " bytes");
        for (int from = 0; from < want.size(); from += 7) {
            var batch = CoreSnapshot.scan(r.core, r.owner, from);
            int next = batch.contains("next") ? batch.getInt("next") : want.size();
            h.assertTrue(next > from && entries(batch).stream().map(SearchTests::place).toList().equals(want.subList(from, next).stream().filter(place -> place != null).toList()), "From " + from + " to " + next + " it is not what stands there");
        }
        h.succeed();
    }
    private static String place(CompoundTag entry) {
        return entry.getUUID("id") + " " + (entry.contains("slot") ? "slot " + entry.getInt("slot") : entry.contains("machine") ? "machine " + entry.getInt("machine") : "supplies");
    }

    /** What is written on things does not matter as much as that they are there. If even their names are too many the client gets to know, and nobody else is left out for it. */
    @GameTest(template = "empty")
    public static void tooMuchOfIt(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack());
        var things = BuiltInRegistries.ITEM.stream().filter(item -> item != Items.AIR && BuiltInRegistries.ITEM.getKey(item).getNamespace().equals("minecraft")).limit(270).toList();
        var some = things.stream().limit(27).map(AEItemKey::of).collect(Collectors.toSet());
        r.shop.resize(1);
        r.shop.patterns.set(0, Cpu.pattern(of(GRAVEL, 1), of(AEItemKey.of(named(Items.SAND, 5000)), 1), of(AEItemKey.of(named(Items.SAND, 5001)), 1), of(AEItemKey.of(named(Items.GLASS, 100)), 1)));
        r.shop.patterns.set(1, Cpu.pattern(of(GRAVEL, 1), things.stream().limit(27).map(item -> of(AEItemKey.of(named(item, 1500)), 1)).toArray(GenericStack[]::new)));
        r.shop.patterns.set(3, PatternDetailsHelper.encodeProcessingPattern(things.subList(0, 81).stream().map(item -> of(AEItemKey.of(item), 1)).toArray(GenericStack[]::new), things.subList(81, 108).stream().map(item -> of(AEItemKey.of(item), 1)).toArray(GenericStack[]::new)));
        rig.upload("minecraft:barrel", tile -> fill(tile, things.stream().limit(27).map(item -> named(item, 1500)).toArray(ItemStack[]::new)));
        var found = found(r);
        has(r, found.get(0), "uses", Set.of(SAND, AEItemKey.of(named(Items.GLASS, 100))));
        has(r, found.get(1), "uses", some);
        h.assertTrue(keys(r, found.get(2), "uses").size() == 81 && keys(r, found.get(2), "makes").size() == 27, "Of the largest pattern there is it says " + found.get(2));
        has(r, found.get(3), "stored", some);
        h.assertTrue(batches(r).stream().noneMatch(batch -> batch.contains("partial")), "It says that something is missing");

        var blocks = new Block[10];
        Arrays.fill(blocks, Blocks.BARREL);
        var wall = set(rig, blocks);
        for (int i = 0; i < 270; i++) ((Container) r.storage.getBlockEntity(wall.pos.east(i / 27))).setItem(i % 27, new ItemStack(things.get(i)));
        rig.upload("minecraft:barrel", tile -> fill(tile, SAND.toStack()));
        var most = machine(r, r.shop, 1);
        var told = keys(r, most, "stored");
        h.assertTrue(batches(r).stream().anyMatch(batch -> batch.getBoolean("partial")), "It does not say that something is missing");
        h.assertTrue(told.size() > 150 && told.size() < 270 && Set.copyOf(told).size() == told.size() && most.sizeInBytes() < 66_000, "Of 270 it names " + told.size() + " in " + most.sizeInBytes() + " bytes");
        has(r, machine(r, r.shop, 0), "stored", some);
        has(r, machine(r, r.shop, 2), "stored", Set.of(SAND));
        h.succeed();
    }

    /** Something goes wrong whenever this furnace is saved. What can be seen from outside has a name all the same, and whoever looks for something else still finds that. */
    @GameTest(template = "empty")
    public static void whatNobodyCanWriteDown(GameTestHelper h) {
        var rig = new AutoRig(h);
        var set = set(rig, Blocks.FURNACE, Blocks.BARREL);
        var broken = new FurnaceBlockEntity(set.pos, Blocks.FURNACE.defaultBlockState()) {
            @Override protected void saveAdditional(CompoundTag tag) { throw new IllegalStateException("This furnace cannot be saved"); }
        };
        rig.r.storage.setBlockEntity(broken);
        fill(broken, GRAVEL.toStack());
        fill(rig.r.storage.getBlockEntity(set.pos.east()), SAND.toStack());
        h.assertTrue(MachineContents.data(broken) == null, "It can be saved");
        var all = Set.of(GRAVEL, SAND);
        has(rig.r, machine(rig.r, rig.w, 0), "stored", all);
        h.assertTrue(Set.copyOf(shown(rig.r, page(rig.r, set), "stored")).equals(all), "The page says " + page(rig.r, set));
        rig.r.storage.setBlockEntity(new FurnaceBlockEntity(set.pos, Blocks.FURNACE.defaultBlockState())); // Or the world could not be saved either.
        h.succeed();
    }

    /** Whatever number arrives, and whoever has changed the room since the last one: there is an answer, and it comes to an end. */
    @GameTest(template = "empty")
    public static void anyNumber(GameTestHelper h) {
        var rig = new AutoRig(h);
        var r = rig.r;
        r.shop.resize(1);
        r.shop.patterns.set(0, Cpu.pattern(of(GRAVEL, 1), of(SAND, 1)));
        rig.upload("minecraft:furnace", tile -> {});
        int total = 11;
        for (int from : new int[] {0, -1, -total, Integer.MIN_VALUE, Integer.MIN_VALUE + 1})
            h.assertTrue(found(r, r.core, from).equals(found(r)) && found(r).size() == 2 && CoreSnapshot.scan(r.core, r.owner, from).getInt("total") == total, "From " + from + " there is " + batches(r, r.core, from));
        for (int from : new int[] {total, total + 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
            var batch = CoreSnapshot.scan(r.core, r.owner, from);
            h.assertTrue(batch.getInt("page") == from && entries(batch).isEmpty() && !batch.contains("next") && batch.getInt("total") == total, "From " + from + " there is " + batch);
        }
        h.assertTrue(entries(CoreSnapshot.scan(r.core, r.owner, total - 1)).size() == 1, "The furnace comes last");
        r.shop.patterns.set(0, ItemStack.EMPTY);
        rig.withdraw();
        r.room.workshops.clear();
        var none = CoreSnapshot.scan(r.core, r.owner, 5);
        h.assertTrue(entries(none).isEmpty() && !none.contains("next") && none.getInt("total") == 0, "In an empty room there is " + none);
        h.succeed();
    }

    /** He has two cores, and looks into one of them. */
    @GameTest(template = "empty")
    public static void nothingFromElsewhere(GameTestHelper h) {
        var r = new Rig(h);
        var at = r.top.below().west(3);
        var other = r.place(at, r.owner);
        var there = new Workshop("There");
        other.room().workshops.add(there);
        for (var w : List.of(r.shop, there)) {
            w.resize(1);
            w.patterns.set(0, Cpu.pattern(of(w == there ? GLASS : GRAVEL, 1), of(SAND, 1)));
        }
        r.level.setBlockAndUpdate(at.above(), Blocks.FURNACE.defaultBlockState());
        r.ok(MachineMover.upload(other, there, r.owner));
        var here = found(r);
        h.assertTrue(here.size() == 1 && here.get(0).getUUID("id").equals(r.shop.id) && CoreSnapshot.scan(r.core, r.owner, 0).getInt("total") == 10, "In here there is " + here);
        var elsewhere = found(r, other, 0);
        h.assertTrue(elsewhere.size() == 2 && elsewhere.stream().allMatch(entry -> entry.getUUID("id").equals(there.id)), "And there " + elsewhere);
        h.succeed();
    }

    /** One takes as long as four other requests, so there are three answers in a tick, however often somebody asks. */
    @GameTest(template = "empty")
    public static void threeInATick(GameTestHelper h) {
        var r = new Rig(h);
        var answers = new ArrayList<CompoundTag>();
        r.owner.connection = new ServerGamePacketListenerImpl(r.level.getServer(), new Connection(PacketFlow.SERVERBOUND), r.owner) {
            @Override public void send(Packet<?> packet) { send(packet, null); }
            @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                if (!(packet instanceof ClientboundCustomPayloadPacket custom) || !custom.getIdentifier().getNamespace().equals(AppliedWorkshops.ID)) return;
                var data = custom.getData();
                if (data.readByte() != 1) return;
                var update = new CoreMenu.Update(data);
                if (update.snapshot().getString("tab").equals("SEARCH")) answers.add(update.snapshot());
            }
        };
        for (int tick = 1; tick <= 2; tick++) {
            r.owner.tickCount++;
            for (int i = 0; i < 12; i++) ask(r, i - 1);
            h.assertTrue(answers.stream().map(answer -> answer.getInt("page")).toList().equals(tick == 1 ? List.of(-1, 0, 1) : List.of(-1, 0, 1, -1, 0, 1)), "In tick " + tick + " it has answered " + answers);
        }
        h.succeed();
    }
    private static void ask(Rig r, int from) {
        var menu = r.menu();
        menu.handle(r.owner, new CoreMenu.Request(menu.containerId, menu.session, r.room.id, "scan", CoreMenu.NONE, from, 0, "", null));
    }

    /** Its place is not there right now, and nobody fetches it for this. That there is such a machine can be told all the same. */
    @GameTest(template = "empty")
    public static void nobodyIsWokenUp(GameTestHelper h) {
        var r = new Rig(h);
        var random = r.level.random;
        var at = new BlockPos(64 * random.nextInt(1000, 200_000), 100, -64 * random.nextInt(1000, 200_000));
        var single = new Machine(at, Direction.NORTH, new ItemStack(Items.BARREL));
        var set = new Machine(UUID.randomUUID(), at.east(64), Direction.NORTH, new ItemStack(Items.FURNACE), new Area(new Vec3i(2, 1, 1), 1, GlobalPos.of(r.level.dimension(), r.top), BlockPos.ZERO));
        r.shop.machines.addAll(List.of(single, set));
        var found = found(r);
        r.shop.machines.clear(); // Nothing stands there, and next time this world is loaded somebody would miss them.
        h.assertTrue(found.size() == 2 && found.stream().allMatch(machine -> machine.getAllKeys().equals(Set.of("id", "machine", "is", "icon")))
                && icon(r, found.get(0)).is(Items.BARREL) && icon(r, found.get(found.size() - 1)).is(Items.FURNACE), "It says " + found);
        for (var machine : List.of(single, set)) h.assertTrue(machine.chunks().stream().allMatch(chunk -> r.storage.getChunkSource().getChunkNow(chunk.x, chunk.z) == null), "Loaded the place of a " + machine.icon);
        h.succeed();
    }
}
