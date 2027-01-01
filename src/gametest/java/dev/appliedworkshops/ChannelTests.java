package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.integrations.igtooltip.TooltipProvider;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.pathing.ChannelMode;
import appeng.api.networking.pathing.ControllerState;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.integration.modules.igtooltip.GridNodeState;
import java.util.HashSet;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ChannelTests {
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void terminalRowsSharePatternsAndChargeRealChannels(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var net = r.core.network();
        var cell = r.core.getBlockPos().west();
        r.level.setBlockAndUpdate(cell, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var pattern = PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)},
                new GenericStack[] {new GenericStack(iron, 1)});
        r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem(), 3));
        r.owner.getInventory().setItem(1, new ItemStack(AEParts.EXPORT_BUS.asItem()));
        r.ok(CoreActions.execute(r.owner, r.core, "create", UUID.randomUUID(), 0, 0, "Other"));
        var other = r.room.workshops.get(r.room.workshops.size() - 1);
        var mode = r.room.channelMode();
        h.assertTrue(mode == Integer.getInteger("aw.testChannels", 1), "Unexpected server channel mode " + mode);
        var old = new InternalInventory[1];
        h.startSequence().thenWaitUntil(() -> check(r, 0, 0))
                .thenExecute(() -> r.act("provider", 0, 1))
                .thenWaitUntil(() -> check(r, 1, 1))
                .thenExecute(() -> {
                    r.act("provider", 0, 1);
                    r.act("bus", 0, 1);
                    r.ok(CoreActions.execute(r.owner, r.core, "provider", other.id, 0, 1, ""));
                })
                .thenWaitUntil(() -> {
                    check(r, mode == 0 ? 1 : mode == 1 ? 2 : 4, 3);
                    h.assertTrue(r.shop.onlineRows == 2 && r.shop.busOnline && other.onlineRows == 1, "Wrong allocation");
                })
                .thenExecute(() -> {
                    var grid = net.grid();
                    var first = row(grid, r.shop.name, 0);
                    var second = row(grid, r.shop.name, 1);
                    h.assertTrue(first.getTerminalGroup().equals(second.getTerminalGroup())
                            && !first.getTerminalGroup().equals(row(grid, other.name, 0).getTerminalGroup()), "Wrong terminal groups");
                    old[0] = second.getTerminalPatternInventory();
                    var slot = old[0].getSlotInv(4);
                    h.assertTrue(!slot.addItems(new ItemStack(Items.STONE)).isEmpty(), "Terminal accepted a non-pattern");
                    h.assertTrue(slot.addItems(pattern.copy()).isEmpty() && ItemStack.matches(pattern, r.shop.patterns.get(13)),
                            "Terminal and workshop do not share row two");
                })
                .thenWaitUntil(() -> h.assertTrue(net.grid() != null && net.grid().getCraftingService().isCraftable(iron),
                        "Terminal placement did not publish the recipe"))
                .thenExecute(() -> {
                    h.assertTrue(ItemStack.matches(pattern, old[0].extractItem(4, 1, false)) && r.shop.patterns.get(13).isEmpty()
                            && old[0].extractItem(4, 1, false).isEmpty(), "Terminal extraction lost or duplicated a pattern");
                })
                .thenWaitUntil(() -> h.assertTrue(net.grid() != null && !net.grid().getCraftingService().isCraftable(iron),
                        "Removed pattern remains craftable"))
                .thenExecute(() -> r.act("provider", 0, -1))
                .thenWaitUntil(() -> check(r, mode == 0 ? 1 : mode == 1 ? 2 : 3, 2))
                .thenExecute(() -> {
                    h.assertTrue(!old[0].addItems(pattern.copy()).isEmpty() && r.shop.patterns.size() == 9,
                            "Stale terminal tracker wrote a removed row");
                    r.level.removeBlock(cell, false);
                })
                .thenWaitUntil(() -> h.assertTrue(net.grid() == null && !r.shop.online && !other.online && !r.shop.busOnline,
                        "Disconnected workshop still online"))
                .thenExecute(() -> r.level.setBlockAndUpdate(cell, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState()))
                .thenWaitUntil(() -> check(r, mode == 0 ? 1 : mode == 1 ? 2 : 3, 2))
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 350)
    public static void controllerBottleneckFollowsWorkshopOrder(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var corePos = r.core.getBlockPos();
        // A non-dense energy cell between controller and core is a real 8-channel bottleneck.
        r.level.setBlockAndUpdate(corePos.west(), AEBlocks.ENERGY_CELL.block().defaultBlockState());
        r.level.setBlockAndUpdate(corePos.west(2), AEBlocks.CONTROLLER.block().defaultBlockState());
        r.level.setBlockAndUpdate(corePos.west(3), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem(), 9));
        r.act("provider", 0, 1);
        for (int i = 1; i < 9; i++) {
            r.ok(CoreActions.execute(r.owner, r.core, "create", UUID.randomUUID(), 0, 0, "Group " + i));
            r.ok(CoreActions.execute(r.owner, r.core, "provider", r.room.workshops.get(r.room.workshops.size() - 1).id, 0, 1, ""));
        }
        h.assertTrue(ServiceLoader.load(TooltipProvider.class).stream().anyMatch(known -> known.type() == CoreTooltip.class), "AE2 does not know our tooltip");
        var last = r.room.workshops.get(r.room.workshops.size() - 1);
        var result = AEItemKey.of(Items.GOLD_INGOT);
        r.owner.containerMenu.setCarried(PatternDetailsHelper.encodeProcessingPattern(
                new GenericStack[] {new GenericStack(AEItemKey.of(Items.RAW_GOLD), 1)}, new GenericStack[] {new GenericStack(result, 1)}));
        r.ok(CoreActions.execute(r.owner, r.core, "pattern", last.id, 0, 0, ""));
        h.startSequence().thenWaitUntil(() -> {
            var grid = r.core.network().grid();
            h.assertTrue(grid != null && grid.getPathingService().getControllerState() == ControllerState.CONTROLLER_ONLINE,
                    "Waiting for controller");
            var path = grid.getPathingService();
            boolean limited = r.room.channelMode() != 0 && path.getChannelMode() == ChannelMode.DEFAULT;
            int expected = r.room.channelMode() == 0 ? 1 : limited ? 8 : 9;
            h.assertTrue(path.getUsedChannels() == expected, "Controller used " + path.getUsedChannels() + ", expected " + expected);
            h.assertTrue(r.room.workshops.stream().limit(8).allMatch(w -> w.online) && last.online != limited,
                    "Bottleneck did not favor first eight workshops");
            h.assertTrue(grid.getCraftingService().isCraftable(result) != limited, "Wrong recipe visibility at bottleneck");
            h.assertTrue(CoreTooltip.state(r.core) == (limited ? GridNodeState.MISSING_CHANNEL : GridNodeState.ONLINE), "Under the crosshair: " + CoreTooltip.state(r.core));
        }).thenExecute(() -> r.ok(CoreActions.execute(r.owner, r.core, "move", last.id, 0, 0, "")))
                .thenWaitUntil(() -> {
                    var grid = r.core.network().grid();
                    h.assertTrue(grid != null && last.online && grid.getCraftingService().isCraftable(result),
                            "Moving last workshop to front did not bring its pattern online");
                    if (r.room.channelMode() != 0 && grid.getPathingService().getChannelMode() == ChannelMode.DEFAULT) {
                        h.assertTrue(!r.room.workshops.get(r.room.workshops.size() - 1).online, "Reordering invented a ninth channel");
                    }
                }).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 500)
    public static void adHocProtectsDriveAndSharesBudgetAcrossCores(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var pos = r.core.getBlockPos();
        r.level.setBlockAndUpdate(pos.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.level.setBlockAndUpdate(pos.north(), AEBlocks.DRIVE.block().defaultBlockState());
        var drive = (DriveBlockEntity) r.level.getBlockEntity(pos.north());
        var second = r.place(pos.east(), r.owner);
        var secondRoom = second.room();
        var first = r.room;
        var distribution = new long[2];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(drive.getMainNode().isActive() && r.core.network().grid() != null
                && second.network().grid() == r.core.network().grid(), "Initial ME drive and cores did not connect"))
                .thenExecute(() -> {
                    r.shop.resize(1);
                    for (int i = 1; i < 9; i++) {
                        var w = new Workshop("Line " + i);
                        w.resize(1);
                        first.workshops.add(w);
                    }
                    r.core.changed();
                }).thenWaitUntil(() -> {
                    checkAdHoc(r, second, drive, 9, 1);
                    h.assertTrue(r.shop.online,
                            "First workshop did not receive priority");
                }).thenExecute(() -> {
                    for (int i = 0; i < 9; i++) {
                        var w = new Workshop("Second " + i);
                        w.resize(1);
                        secondRoom.workshops.add(w);
                    }
                    second.changed();
                }).thenWaitUntil(() -> {
                    checkAdHoc(r, second, drive, 18, 2);
                    distribution[0] = countOnline(first);
                    distribution[1] = countOnline(secondRoom);
                    h.assertTrue(distribution[0] > 0 && distribution[1] > 0, "One core monopolized the entire network");
                }).thenExecuteFor(45, () -> {
                    checkAdHoc(r, second, drive, 18, 2);
                    h.assertTrue(distribution[0] == countOnline(first) && distribution[1] == countOnline(secondRoom),
                            "Competing cores kept trading channels");
                }).thenExecute(() -> r.level.setBlockAndUpdate(pos.south(), AEBlocks.CONTROLLER.block().defaultBlockState()))
                .thenWaitUntil(() -> {
                    var grid = r.core.network().grid();
                    h.assertTrue(grid != null && grid.getPathingService().getControllerState() == ControllerState.CONTROLLER_ONLINE
                            && countOnline(first) == 9 && countOnline(secondRoom) == 9 && drive.getMainNode().isActive(),
                            "Adding a controller did not restore every channel");
                }).thenExecute(() -> r.level.removeBlock(pos.south(), false))
                .thenWaitUntil(() -> checkAdHoc(r, second, drive, 18, 2))
                .thenExecute(() -> r.level.removeBlock(pos.north(), false))
                .thenWaitUntil(() -> checkAdHoc(r, second, null, 18, 2))
                .thenExecute(() -> r.level.setBlockAndUpdate(pos.north(), AEBlocks.DRIVE.block().defaultBlockState()))
                .thenWaitUntil(() -> checkAdHoc(r, second, (DriveBlockEntity) r.level.getBlockEntity(pos.north()), 18, 2))
                .thenSucceed();
    }

    /** Collecting takes a channel like a provider does, and in the strict mode the export bus one more after it. Power takes none. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void runningAloneTakesChannelsToo(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var room = rig.r.room;
        int mode = room.channelMode();
        AEItemKey wheat = AEItemKey.of(Items.WHEAT), iron = AEItemKey.of(Items.IRON_INGOT);
        room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(2));
        // Eight channels without a controller, and one of them is for the drive.
        for (int i = 2; i <= 8; i++) room.workshops.add(new Workshop("Line " + i));
        for (var w : room.workshops) rig.upload(w, "minecraft:dropper", tile -> {});
        Workshop first = room.workshops.get(0), last = room.workshops.get(room.workshops.size() - 1);
        rig.upload(last, "mekanism:enrichment_chamber", tile -> {});
        var dropper = (Container) rig.r.storage.getBlockEntity(last.machines.get(0).pos);
        var battery = Caps.at(rig.r.storage, ForgeCapabilities.ENERGY, last.machines.get(last.machines.size() - 1).pos, Direction.UP);
        dropper.setItem(5, new ItemStack(Items.WHEAT, 5));
        IntConsumer channels = used -> {
            rig.online();
            var path = rig.r.core.network().grid().getPathingService();
            h.assertTrue(path.getUsedChannels() == used, "Expected " + used + " channels, got " + path.getUsedChannels());
        };
        h.startSequence().thenWaitUntil(() -> {
            channels.accept(mode == 0 ? 2 : 8);
            h.assertTrue(room.workshops.stream().limit(7).allMatch(w -> w.online && w.onlineRows == 0) && last.online == (mode == 0),
                    "Workshops do not take their channels in order");
            rig.power();
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(rig.count(wheat) == (mode == 0 ? 5 : 0), "Wrong machines were emptied");
            h.assertTrue(battery.getEnergyStored() > 0, "Without a channel there was no power either");
            rig.withdraw(first);
        }).thenWaitUntil(() -> h.assertTrue(last.online && rig.count(wheat) == 5, "Nobody took over the channel that became free"))
                .thenExecute(() -> {
                    rig.stock(iron, 64);
                    last.bus = AEParts.EXPORT_BUS.stack();
                    last.supplies.get(0).key = iron;
                    last.supplies.get(0).amount = 1;
                }).thenIdle(20).thenExecute(() -> {
                    channels.accept(mode == 0 ? 2 : 8);
                    h.assertTrue(last.online && last.busOnline == (mode != 2) && dropper.getItem(0).is(Items.IRON_INGOT) == (mode != 2),
                            "The bus went before collecting, or without a channel");
                    rig.withdraw(room.workshops.get(1));
                }).thenWaitUntil(() -> {
                    channels.accept(mode == 0 ? 2 : mode == 1 ? 7 : 8);
                    h.assertTrue(last.online && last.busOnline && dropper.getItem(0).is(Items.IRON_INGOT), "Waiting for the bus");
                }).thenSucceed();
    }

    /** AE2 takes half a second to give a new device its channel. That is no lack of channels, but a real one still counts at once. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aNewWorkshopIsConnectingAtFirst(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var net = r.core.network();
        r.level.setBlockAndUpdate(r.core.getBlockPos().west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem(), 9));
        r.act("provider", 0, 1);
        IntConsumer add = count -> {
            for (int i = 0; i < count; i++) {
                r.ok(CoreActions.execute(r.owner, r.core, "create", UUID.randomUUID(), 0, 0, "Next"));
                r.ok(CoreActions.execute(r.owner, r.core, "provider", r.room.workshops.get(r.room.workshops.size() - 1).id, 0, 1, ""));
            }
        };
        BooleanSupplier says = () -> CoreSnapshot.capture(r.core, r.owner, CoreMenu.Tab.PATTERNS, r.shop.id, 0, 0).getBoolean("connecting");
        Runnable settled = () -> h.assertTrue(r.room.workshops.get(0).online && !net.connecting() && !says.getAsBoolean(), "Still connecting");
        var seen = new HashSet<GridNodeState>();
        h.startSequence().thenWaitUntil(settled).thenExecute(() -> add.accept(1)).thenWaitUntil(() -> {
            var state = CoreTooltip.state(r.core);
            seen.add(state);
            h.assertTrue(state != GridNodeState.NETWORK_BOOTING || says.getAsBoolean(), "The page says something else");
            settled.run();
            h.assertTrue(r.room.workshops.get(r.room.workshops.size() - 1).online && state == GridNodeState.ONLINE, "The new one is not online");
        }).thenExecute(() -> {
            h.assertTrue(seen.equals(Set.of(GridNodeState.NETWORK_BOOTING, GridNodeState.ONLINE)), "Under the crosshair: " + seen);
            add.accept(7);
        }).thenWaitUntil(() -> {
            settled.run(); // Eight at most, so the ninth waits for nothing.
            boolean limited = r.room.channelMode() != 0 && net.grid().getPathingService().getChannelMode() == ChannelMode.DEFAULT;
            h.assertTrue(countOnline(r.room) == (limited ? 8 : 9) && CoreTooltip.state(r.core) == (limited ? GridNodeState.MISSING_CHANNEL : GridNodeState.ONLINE),
                    "Under the crosshair: " + CoreTooltip.state(r.core));
        }).thenSucceed();
    }

    private static long countOnline(Room room) {
        return room.workshops.stream().filter(w -> w.online).count();
    }

    private static void checkAdHoc(AssetTests.Rig r, CoreBlockEntity second, DriveBlockEntity drive, int rows, int cores) {
        var grid = r.core.network().grid();
        r.h.assertTrue(grid != null && second.network().grid() == grid
                && grid.getPathingService().getControllerState() == ControllerState.NO_CONTROLLER, "Waiting for ad hoc grid");
        var path = grid.getPathingService();
        int reserve = drive == null ? 0 : 1;
        int capacity = path.getChannelMode().getAdHocNetworkChannels();
        int wanted = r.room.channelMode() == 0 ? cores : rows;
        int expected = Math.min(capacity - reserve, wanted);
        long online = countOnline(r.room) + countOnline(second.room());
        r.h.assertTrue((drive == null || drive.getMainNode().isActive() && drive.getMainNode().getGrid() == grid)
                && path.getUsedChannels() == expected + reserve && online == (r.room.channelMode() == 0 ? rows : expected),
                "Ad hoc " + path.getChannelMode() + ": used=" + path.getUsedChannels() + ", drive="
                        + (drive != null && drive.getMainNode().isActive()) + ", online=" + online + ", expected budget=" + expected);
    }

    private static void check(AssetTests.Rig r, int demand, int visibleRows) {
        var grid = r.core.network().grid();
        r.h.assertTrue(grid != null, "Waiting for powered grid");
        var root = r.core.network().getActionableNode();
        r.h.assertTrue(root.getService(ICraftingProvider.class) != null && root.getService(ICraftingRequester.class) != null,
                "Missing crafting services");
        int active = 0, requested = 0;
        for (var node : grid.getNodes()) {
            if (!node.hasFlag(GridFlags.REQUIRE_CHANNEL)) continue;
            requested++;
            if (node.isActive()) active++;
        }
        r.h.assertTrue(requested == demand && active == demand && grid.getPathingService().getUsedChannels() == demand,
                "Expected " + demand + " channels, requested=" + requested + ", active=" + active
                        + ", AE2 used=" + grid.getPathingService().getUsedChannels());
        r.h.assertTrue(grid.getActiveMachines(WorkshopPatternRow.class).stream().filter(PatternContainer::isVisibleInTerminal)
                .count() == visibleRows, "Incorrect number of visible terminal rows: expected " + visibleRows);
    }

    private static PatternContainer row(IGrid grid, String name, int index) {
        return grid.getActiveMachines(WorkshopPatternRow.class).stream().filter(PatternContainer::isVisibleInTerminal)
                .filter(host -> host.getTerminalGroup().name().getString().equals(name) && host.getTerminalSortOrder() == index)
                .findFirst().orElseThrow();
    }
}
