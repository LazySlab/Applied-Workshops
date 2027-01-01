package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import mekanism.api.Action;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.math.FloatingLong;
import mekanism.api.security.SecurityMode;
import mekanism.api.text.EnumColor;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.lib.inventory.personalstorage.PersonalStorageManager;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registries.MekanismGases;
import mekanism.common.registries.MekanismInfuseTypes;
import mekanism.common.registries.MekanismPigments;
import mekanism.common.registries.MekanismSlurries;
import mekanism.common.resource.PrimaryResource;
import mekanism.common.tile.TileEntityPersonalStorage;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.interfaces.IRedstoneControl;
import mekanism.common.tile.machine.TileEntityEnrichmentChamber;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Shift-clicking a machine into a workshop has to end like placing it by hand above the core and storing it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class InstallTests {
    /** What a machine knows about the place it stands in, a running number, or a list without an order of its own. */
    private static final Set<String> SURROUNDINGS = Set.of("acceptors", "connected", "HeatCapacitors", "miningDepth", "pendingTargets",
            "proxyId", "sideFilter", "ActionRange", "sid");

    private record Outcome(Component refusal, BlockState state, Direction front, CompoundTag data) {
        static Outcome of(BlockEntity tile) {
            var data = plain(tile.saveWithoutMetadata());
            // Every ender drawer has its own number. Whether it keeps that shows when it comes back.
            data.remove("frequency");
            return new Outcome(null, tile.getBlockState(), MachinePolicy.front(tile.getBlockState(), tile), data);
        }
    }
    /** Without what only depends on the place, and without what comes of being read once, whoever does that: Ender IO looks for some work then, and a frame that shows nothing is there and not missing. */
    private static CompoundTag plain(CompoundTag data) {
        SURROUNDINGS.forEach(data::remove);
        var task = data.getCompound("Task");
        if (task.getInt("ProgressMade") == 0 && task.getInt("EnergyConsumed") == 0) data.remove("Task");
        for (String frame : List.of("framedDrawerModelData", "Style")) if (data.getCompound(frame).isEmpty()) data.remove(frame);
        return data;
    }

    private static String id(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }
    private static ItemStack item(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No item " + id)));
    }

    /** The way a player does it. Some items open a screen instead unless he sneaks. */
    private static boolean place(AssetTests.Rig r, ItemStack stack) {
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(r.top), Direction.UP, r.top.below(), false);
        for (boolean sneak : new boolean[] {false, true}) {
            r.owner.setItemInHand(InteractionHand.MAIN_HAND, stack);
            r.owner.setShiftKeyDown(sneak);
            r.owner.setPose(sneak ? Pose.CROUCHING : Pose.STANDING);
            stack.useOn(new UseOnContext(r.owner, InteractionHand.MAIN_HAND, hit));
            r.owner.getInventory().clearContent();
            if (r.level.getBlockEntity(r.top) != null) return true;
        }
        return false;
    }

    /** Everything around the core, without drops. */
    private static void clear(AssetTests.Rig r) {
        for (BlockPos pos : BlockPos.betweenClosed(r.top.offset(-2, -1, -2), r.top.offset(2, 3, 2))) {
            if (pos.equals(r.top.below()) || r.level.isEmptyBlock(pos)) continue;
            for (Runnable step : new Runnable[] {() -> r.level.getChunkAt(pos).removeBlockEntity(pos),
                    () -> r.level.setBlock(pos, Blocks.AIR.defaultBlockState(), MachineMover.QUIET)}) {
                try {
                    step.run();
                } catch (RuntimeException complaint) {
                    // Network blocks placed without their network. They are gone all the same.
                }
            }
        }
    }

    /** Null if a player could not even put it down there. */
    private static Outcome byHand(AssetTests.Rig r, ItemStack stack) {
        clear(r);
        if (!place(r, stack)) return null;
        var refusal = MachineMover.upload(r.core, r.shop, r.owner);
        // Found out half-way. A shift-click tries it on an empty machine first, and can say more.
        if (AppliedWorkshops.message("move_error").equals(refusal)) refusal = AppliedWorkshops.message("needs_neighbors");
        if (AppliedWorkshops.message("not_moved").equals(refusal)) refusal = AppliedWorkshops.message("unreadable", r.level.getBlockState(r.top).getBlock().getName());
        if (refusal != null) return new Outcome(refusal, null, null, null);
        var stored = Outcome.of(r.storage.getBlockEntity(r.shop.machines.get(r.shop.machines.size() - 1).pos));
        r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.get(r.shop.machines.size() - 1), r.owner));
        return stored;
    }

    /** What stands in a bay and right beside it. */
    private static Map<String, String> around(AssetTests.Rig r, BlockPos bay) {
        var found = new TreeMap<String, String>();
        for (BlockPos at : BlockPos.betweenClosed(bay.offset(-2, -2, -2), bay.offset(2, 2, 2))) {
            if (!r.storage.isEmptyBlock(at)) found.put(at.subtract(bay).toShortString(), BuiltInRegistries.BLOCK.getKey(r.storage.getBlockState(at).getBlock()).toString());
        }
        return found;
    }

    /** Leaves the machine installed and returns whether it went in at all. */
    private static boolean compare(AssetTests.Rig r, ItemStack hand, ItemStack bag, List<String> problems) {
        String id = id(bag);
        var byHand = byHand(r, hand);
        clear(r);
        ItemStack before = bag.copy();
        BlockPos bay = AssetTests.nextBay(r);
        int machines = r.room.used();
        var refusal = r.install(bag);
        if (refusal != null) {
            if (!ItemStack.matches(before, bag) || r.room.used() != machines) problems.add(id + ": refused but took the item");
            if (!bay.equals(AssetTests.nextBay(r)) || !around(r, bay).isEmpty()) problems.add(id + ": refused " + refusal + " but left behind " + around(r, bay));
            if (byHand != null && !refusal.equals(byHand.refusal)) {
                problems.add(id + ": " + refusal + ", by hand " + byHand.refusal);
            }
            return false;
        }
        var m = r.shop.machines.get(r.shop.machines.size() - 1);
        var direct = Outcome.of(r.storage.getBlockEntity(m.pos));
        var strays = around(r, m.pos);
        strays.remove(BlockPos.ZERO.toShortString());
        strays.values().removeIf("appliedworkshops:machine_port"::equals);
        if (!strays.isEmpty()) problems.add(id + ": also placed " + strays);
        if (!ItemStack.matches(before.copyWithCount(before.getCount() - 1), bag) || r.room.used() != machines + 1) problems.add(id + ": wrong price");
        if (byHand == null) problems.add(id + ": cannot be placed by hand");
        else if (!direct.equals(byHand) || m.front != direct.front) problems.add(id + ": " + direct + "\n    by hand " + byHand);
        return true;
    }

    private interface Trial { boolean run(ItemStack stack, List<String> problems); }

    /** Runs a trial for every item that becomes a block with data of its own. */
    private static void survey(AssetTests.Rig r, String name, Trial trial, String... required) {
        AssetTests.remember(r.owner);
        r.ok(r.install(new ItemStack(Items.FURNACE))); // Keeps the bays in one chunk.
        var problems = new ArrayList<String>();
        var installed = new TreeSet<String>();
        var counts = new TreeMap<String, Integer>();
        var others = new ArrayList<String>();
        Consumer<EntityJoinLevelEvent> spill = event -> {
            if (event.getLevel() == r.storage && event.getEntity() instanceof ItemEntity item) problems.add("spilled " + item.getItem());
        };
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, EntityJoinLevelEvent.class, spill);
        try {
            for (Item item : BuiltInRegistries.ITEM) {
                var stack = new ItemStack(item);
                // Titanium's own test blocks load client classes, AE2's item generator lists every damage value of every item there is,
                // and a pipe or a cable reaches for the core when it is placed on top of it.
                if (CoreActions.Part.of(stack, CoreMenu.Tab.PATTERNS, false) != CoreActions.Part.MACHINE || id(stack).startsWith("titanium:") || id(stack).startsWith("powah:energy_cable")
                        || Set.of("ae2:debug_item_gen", "industrialforegoingsouls:soul_network_pipe").contains(id(stack))) continue;
                try {
                    if (!trial.run(stack, problems)) {
                        others.add(id(stack));
                        continue;
                    }
                    r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.get(r.shop.machines.size() - 1), r.owner));
                    installed.add(id(stack));
                    counts.merge(BuiltInRegistries.ITEM.getKey(item).getNamespace(), 1, Integer::sum);
                } catch (RuntimeException | LinkageError ex) {
                    LogUtils.getLogger().error("AW_{} {}", name, item, ex);
                    problems.add(id(stack) + ": " + ex);
                }
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(spill);
            clear(r);
        }
        for (String id : required) if (!installed.contains(id)) problems.add(id + ": not installed at all");
        LogUtils.getLogger().info("AW_{} {} installed={} not={} problems={}", name, counts, installed, others, problems);
        r.h.assertTrue(problems.isEmpty(), problems.size() + " problems, first: " + problems.stream().findFirst().orElse(""));
        r.h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void everyFreshMachineEndsLikePlacedByHand(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        survey(r, "FRESH", (stack, problems) -> compare(r, stack.copyWithCount(2), stack.copyWithCount(2), problems),
                "minecraft:furnace", "minecraft:conduit", "ae2:inscriber", "expatternprovider:ex_inscriber", "advanced_ae:reaction_chamber",
                "mekanism:enrichment_chamber", "mekanism:basic_smelting_factory", "enderio:sag_mill", "productivebees:powered_centrifuge", "industrialforegoing:hydroponic_bed",
                "mysticalagriculture:inferium_furnace", "ironfurnaces:iron_furnace");
    }

    private static void fill(AssetTests.Rig r) {
        for (var side : Direction.values()) {
            var items = Caps.at(r.level, ForgeCapabilities.ITEM_HANDLER, r.top, side);
            for (int i = 0; items != null && i < items.getSlots(); i++) {
                for (var item : List.of(Items.RAW_IRON, Items.COAL, Items.REDSTONE, Items.WHEAT_SEEDS)) {
                    if (items.insertItem(i, new ItemStack(item, 2), false).isEmpty()) break;
                }
            }
            var fluids = Caps.at(r.level, ForgeCapabilities.FLUID_HANDLER, r.top, side);
            if (fluids != null) fluids.fill(new FluidStack(Fluids.WATER, 250), IFluidHandler.FluidAction.EXECUTE);
            var power = Caps.at(r.level, ForgeCapabilities.ENERGY, r.top, side);
            if (power != null) power.receiveEnergy(500, false);
        }
    }

    /** What a player gets for breaking the machine above the core. */
    private static ItemStack drop(AssetTests.Rig r, ItemStack like) {
        return Block.getDrops(r.level.getBlockState(r.top), r.level, r.top, r.level.getBlockEntity(r.top), r.owner, new ItemStack(Items.NETHERITE_PICKAXE))
                .stream().filter(stack -> stack.is(like.getItem())).findFirst().orElse(ItemStack.EMPTY);
    }

    /** What the item keeps, leaving out what only depends on the place, and the fresh number for what is kept with the world. */
    private static CompoundTag kept(AssetTests.Rig r, ItemStack stack) {
        var parts = plain(stack.getOrCreateTag().copy());
        for (String tile : List.of("BlockEntityTag", "Tile")) plain(parts.getCompound(tile));
        parts.getCompound("mekData").remove("personalStorageId");
        return parts;
    }

    /** Broken after use, then put into the room: whatever the item kept arrives, and leaves again with the machine. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void everyUsedMachineEndsLikePlacedByHand(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        survey(r, "USED", (stack, problems) -> {
            // Without a creature inside, Ender IO's loot fails for the one and the other's item cannot be saved.
            if (stack.is(Items.SPAWNER) || id(stack).equals("productivebees:amber")) return false;
            // One machine for each way, because what is kept outside the item can only be taken out of there once.
            var used = new ArrayList<ItemStack>();
            for (int i = 0; i < 2; i++) {
                clear(r);
                if (!place(r, stack.copy())) return false;
                fill(r);
                used.add(drop(r, stack));
            }
            ItemStack bag = used.get(used.size() - 1), before = bag.copy();
            if (!bag.hasTag() || !compare(r, used.get(0), bag, problems)) return false;
            r.ok(MachineMover.withdraw(r.core, r.shop, r.shop.machines.get(r.shop.machines.size() - 1), r.owner));
            var back = kept(r, drop(r, stack));
            if (!back.equals(kept(r, before))) problems.add(id(stack) + ": came back with " + back + "\n    instead of " + kept(r, before));
            clear(r);
            return r.install(stack.copy()) == null; // The survey takes one out again.
        }, "mekanism:enrichment_chamber", "mekanism:personal_barrel", "enderio:sag_mill", "functionalstorage:ender_drawer");
    }

    /** Items, water, lava, a gas and nuclear waste, wherever it takes any, and each of the other three kinds of chemicals. */
    private static void stuff(AssetTests.Rig r) {
        CopyTests.upgrade(r.level.getBlockEntity(r.top));
        fill(r);
        for (var side : Direction.values()) {
            var fluids = Caps.at(r.level, ForgeCapabilities.FLUID_HANDLER, r.top, side);
            if (fluids != null) fluids.fill(new FluidStack(Fluids.LAVA, 250), IFluidHandler.FluidAction.EXECUTE);
            for (var kind : List.of(MekanismGases.HYDROGEN, MekanismGases.NUCLEAR_WASTE, MekanismGases.WATER_VAPOR)) pour(r, side, Capabilities.GAS_HANDLER, kind.getStack(100));
            pour(r, side, Capabilities.INFUSION_HANDLER, MekanismInfuseTypes.REDSTONE.getStack(100));
            pour(r, side, Capabilities.PIGMENT_HANDLER, MekanismPigments.PIGMENT_COLOR_LOOKUP.get(EnumColor.RED).getStack(100));
            pour(r, side, Capabilities.SLURRY_HANDLER, MekanismSlurries.PROCESSED_RESOURCES.get(PrimaryResource.IRON).getCleanSlurry().getStack(100));
        }
    }
    private static <S extends ChemicalStack<?>> void pour(AssetTests.Rig r, Direction side, Capability<? extends IChemicalHandler<?, S>> kind, S stack) {
        var tanks = Caps.at(r.level, kind, r.top, side);
        if (tanks != null) tanks.insertChemical(stack, Action.EXECUTE);
    }

    private static Map<AEKey, Long> inside(ServerLevel level, BlockPos pos) {
        return new HashMap<>(MachineContents.inside(level, new Machine(pos, Direction.NORTH, ItemStack.EMPTY)));
    }

    /** The other way round: picked up out of the room and put down again, it still holds or has left in the bag all that was in it. Or it stays just as it was. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void everyMachineIsPickedUpWithAllThatIsInIt(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        AssetTests.remember(r.owner);
        r.ok(r.install(new ItemStack(Items.FURNACE))); // Keeps the bays in one chunk.
        var problems = new ArrayList<String>();
        var taken = new TreeSet<String>();
        var refused = new TreeMap<String, String>();
        var bag = r.owner.getInventory();
        for (Item item : BuiltInRegistries.ITEM) {
            var stack = new ItemStack(item);
            String id = id(stack);
            if (CoreActions.Part.of(stack, CoreMenu.Tab.PATTERNS, false) != CoreActions.Part.MACHINE || id.startsWith("titanium:")
                    || Set.of("ae2:debug_item_gen", "industrialforegoingsouls:soul_network_pipe").contains(id)) continue;
            try {
                clear(r);
                if (!place(r, stack)) continue;
                stuff(r);
                if (MachineMover.upload(r.core, r.shop, r.owner) != null) continue;
                var m = r.shop.machines.get(r.shop.machines.size() - 1);
                var before = inside(r.storage, m.pos);
                var data = Outcome.of(r.storage.getBlockEntity(m.pos));
                var ports = around(r, m.pos);
                var error = MachineMover.pickUp(r.core, r.shop, m, r.owner);
                if (error != null) {
                    refused.put(id, error.getString() + " of " + before);
                    if (!bag.isEmpty() || !r.shop.machines.contains(m)) problems.add(id + ": refused, but not all of it is there: " + bag.items);
                    if (!data.equals(Outcome.of(r.storage.getBlockEntity(m.pos))) || !ports.equals(around(r, m.pos))) {
                        problems.add(id + ": refused, and not the same any more: " + Outcome.of(r.storage.getBlockEntity(m.pos)) + "\n    instead of " + data);
                    }
                    r.ok(MachineMover.withdraw(r.core, r.shop, m, r.owner));
                    continue;
                }
                taken.add(id);
                if (r.shop.machines.contains(m) || !around(r, m.pos).isEmpty()) problems.add(id + ": left behind " + around(r, m.pos));
                var after = new HashMap<AEKey, Long>();
                ItemStack back = ItemStack.EMPTY;
                for (ItemStack one : bag.items) {
                    if (back.isEmpty() && one.is(item)) back = one.split(1);
                    if (!one.isEmpty()) after.merge(AEItemKey.of(one), (long) one.getCount(), Long::sum);
                }
                String shown = back + " and " + after;
                if (!place(r, back)) problems.add(id + ": cannot be put down again: " + shown);
                else inside(r.level, r.top).forEach((key, amount) -> after.merge(key, amount, Long::sum));
                // Put down again, this one has in both of its tanks what was in the first. That is the same without us.
                if (id.equals("integrateddynamics:mechanical_drying_basin")) after.put(AEFluidKey.of(Fluids.WATER), before.get(AEFluidKey.of(Fluids.WATER)));
                if (!after.equals(before)) problems.add(id + ": " + shown + " make " + after + "\n    instead of " + before);
            } catch (RuntimeException | LinkageError ex) {
                LogUtils.getLogger().error("AW_PICKUP {}", id, ex);
                problems.add(id + ": " + ex);
            } finally {
                bag.clearContent();
            }
        }
        clear(r);
        LogUtils.getLogger().info("AW_PICKUP taken={} {}\nrefused={} {}\nproblems={}", taken.size(), taken, refused.size(), String.join("\n  ", refused.entrySet().stream().map(Object::toString).toList()),
                String.join("\n  ", problems));
        h.assertTrue(problems.isEmpty(), problems.size() + " problems, first: " + problems.stream().findFirst().orElse(""));
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void upgradesSettingsAndOwnerArrive(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        AssetTests.remember(r.owner);
        h.assertTrue(place(r, item("mekanism:enrichment_chamber")), "Not placed");
        var tile = (TileEntityEnrichmentChamber) r.level.getBlockEntity(r.top);
        tile.getComponent().addUpgrades(Upgrade.SPEED, 3);
        tile.setControlType(IRedstoneControl.RedstoneControl.HIGH);
        tile.getConfig().getConfig(TransmissionType.ITEM).setDataType(DataType.OUTPUT, RelativeSide.FRONT);
        tile.getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(1234));
        var used = drop(r, item("mekanism:enrichment_chamber"));
        clear(r);
        r.ok(r.install(used));
        tile = (TileEntityEnrichmentChamber) r.storage.getBlockEntity(r.shop.machines.get(r.shop.machines.size() - 1).pos);
        h.assertTrue(tile.getComponent().getUpgrades(Upgrade.SPEED) == 3 && tile.getControlType() == IRedstoneControl.RedstoneControl.HIGH
                && tile.getConfig().getConfig(TransmissionType.ITEM).getDataType(RelativeSide.FRONT) == DataType.OUTPUT
                && tile.getEnergyContainers(null).get(0).getEnergy().equals(FloatingLong.create(1234)) && r.owner.getUUID().equals(tile.getOwnerUUID()),
                "Lost upgrades, settings, energy or owner");
        r.ok(r.install(item("mekanism:enrichment_chamber")));
        tile = (TileEntityEnrichmentChamber) r.storage.getBlockEntity(r.shop.machines.get(r.shop.machines.size() - 1).pos);
        h.assertTrue(r.owner.getUUID().equals(tile.getOwnerUUID()), "A new machine has no owner");
        h.succeed();
    }

    /** Its contents are stored with the world and deleted there as soon as the item is placed. */
    @GameTest(template = "empty")
    public static void contentsOutsideTheItemMoveExactlyOnce(GameTestHelper h) throws IOException {
        var r = new AssetTests.Rig(h);
        AssetTests.remember(r.owner);
        var visitor = r.player("visitor");
        AssetTests.remember(visitor);
        h.assertTrue(place(r, item("mekanism:personal_barrel")), "Not placed");
        var tile = (TileEntityPersonalStorage) r.level.getBlockEntity(r.top);
        tile.getInventorySlots(null).get(0).setStack(new ItemStack(Items.DIAMOND, 5));
        var barrel = drop(r, item("mekanism:personal_barrel"));
        tile.setOwnerUUID(visitor.getUUID());
        tile.getSecurity().setMode(SecurityMode.PRIVATE);
        var foreign = drop(r, item("mekanism:personal_barrel"));
        clear(r);
        h.assertTrue(stored(barrel) == 5 && stored(foreign) == 5, "Nothing to lose in the first place");
        h.assertTrue(AppliedWorkshops.message("not_yours").equals(r.install(foreign))
                && foreign.getCount() == 1 && stored(foreign) == 5, "Refusal cost the visitor " + (5 - stored(foreign)) + " diamonds");
        MoveJournalTests.withoutDisk(r.level, () -> h.assertTrue(AppliedWorkshops.message("not_recorded").equals(r.install(barrel))
                && barrel.getCount() == 1 && stored(barrel) == 5, "Without a record it cost " + (5 - stored(barrel)) + " diamonds"));
        var key = barrel.copy();
        r.ok(r.install(barrel));
        var inside = ((TileEntityPersonalStorage) r.storage.getBlockEntity(r.shop.machines.get(r.shop.machines.size() - 1).pos)).getInventorySlots(null).get(0).getStack();
        h.assertTrue(barrel.isEmpty() && inside.is(Items.DIAMOND) && inside.getCount() == 5 && stored(key) == 0,
                "Inside " + inside + ", still stored " + stored(key));
        h.succeed();
    }

    private static int stored(ItemStack barrel) {
        return PersonalStorageManager.getInventoryIfPresent(barrel).map(contents -> contents.getInventorySlots(null).stream()
                .mapToInt(slot -> slot.getStack().getCount()).sum()).orElse(0);
    }

    /** Through the menu, with a full inventory, so that nothing can hide. */
    @GameTest(template = "empty")
    public static void refusalsLeaveTheInventoryAlone(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        AssetTests.remember(r.owner);
        var inv = r.owner.getInventory();
        for (int i = 0; i < 36; i++) inv.setItem(i, new ItemStack(Items.STONE, i + 1));
        var visitor = r.player("visitor");
        AssetTests.remember(visitor);
        var foreign = item("mekanism:enrichment_chamber");
        var security = foreign.getCapability(Capabilities.SECURITY_OBJECT).orElseThrow(IllegalStateException::new);
        security.setOwnerUUID(visitor.getUUID());
        security.setSecurityMode(SecurityMode.PRIVATE);
        var menu = r.menu();
        menu.broadcastChanges();
        for (ItemStack stack : List.of(foreign, item("mekanism:digital_miner"), item("mekanism:dynamic_tank"), item("minecraft:red_bed"),
                item("immersiveengineering:fluid_pump"), item("immersiveengineering:metal_press"), item("refinedstorage:1k_storage_block"),
                item("appliedworkshops:core"))) {
            inv.setItem(9, stack);
            var before = inv.items.stream().map(ItemStack::copy).toList();
            menu.clicked(0, 0, ClickType.QUICK_MOVE, r.owner);
            h.assertTrue(r.room.used() == 0 && IntStream.range(0, before.size()).allMatch(i -> ItemStack.matches(before.get(i), inv.items.get(i))), id(stack) + " was taken or moved");
        }
        h.succeed();
    }
}
