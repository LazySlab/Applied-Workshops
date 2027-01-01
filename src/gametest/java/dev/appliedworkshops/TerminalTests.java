package dev.appliedworkshops;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEParts;
import appeng.core.sync.BasePacketHandler.PacketTypes;
import appeng.core.sync.packets.InventoryActionPacket;
import appeng.helpers.InventoryAction;
import appeng.menu.implementations.PatternAccessTermMenu;
import com.mojang.authlib.GameProfile;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class TerminalTests {
    @GameTest(template = "empty", timeoutTicks = 350)
    public static void visitorEditsRealPatternTerminal(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        r.owner.getInventory().setItem(0, new ItemStack(AEBlocks.PATTERN_PROVIDER.asItem(), 2));
        r.act("provider", 0, 1);
        r.ok(CoreActions.execute(r.owner, r.core, "create", UUID.randomUUID(), 0, 0, "Gold"));
        var gold = r.room.workshops.get(r.room.workshops.size() - 1);
        r.ok(CoreActions.execute(r.owner, r.core, "provider", gold.id, 0, 1, ""));
        var pos = r.core.getBlockPos();
        r.level.setBlockAndUpdate(pos.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        var cable = PartHelper.setPart(r.level, pos.east(), null, r.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        var terminal = PartHelper.setPart(r.level, pos.east(), Direction.NORTH, r.owner, AEParts.PATTERN_ACCESS_TERMINAL.asItem());
        h.assertTrue(cable != null && terminal != null, "Could not install AE2 terminal on glass cable");

        // FakePlayer.openMenu returns empty. Use the real server player/menu-opening path and
        // observe the outgoing packets instead of reaching into AE2's private tracker map.
        var visitor = new ServerPlayer(r.level.getServer(), r.level, new GameProfile(UUID.randomUUID(), "Visitor"));
        var packets = new TerminalConnection(visitor);
        visitor.connection = packets;
        visitor.setPos(pos.getX() + 1.5, pos.getY(), pos.getZ() - 1.5);
        var goldPattern = pattern(Items.RAW_GOLD, Items.GOLD_INGOT, 1);
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var previous = pattern(Items.SAND, Items.GLASS, 1);
        var expected = new ItemStack[9];
        for (int i = 0; i < 9; i++) expected[i] = pattern(Items.RAW_IRON, Items.IRON_INGOT, i + 1);

        h.startSequence().thenWaitUntil(() -> h.assertTrue(terminal.isActive() && r.shop.online && gold.online
                && terminal.getGridNode().getGrid() == r.core.network().grid(), "Waiting for terminal and workshop channels"))
                .thenExecute(() -> {
                    terminal.onPartActivate(visitor, InteractionHand.MAIN_HAND, Vec3.atCenterOf(pos.east()));
                    h.assertTrue(visitor.containerMenu instanceof PatternAccessTermMenu, "AE2 did not open its real terminal menu");
                    var menu = (PatternAccessTermMenu) visitor.containerMenu;
                    menu.broadcastChanges();
                    h.assertTrue(menu.isValidMenu() && terminal.isActive() && packets.groups.size() == 2
                            && packets.groups.containsKey(r.shop.name) && packets.groups.containsKey(gold.name),
                            "Terminal group packets: " + packets.groups);
                    long first = packets.groups.get(r.shop.name);
                    long second = packets.groups.get(gold.name);
                    h.assertTrue(first != second, "Terminal merged two workshop inventories");
                    menu.setCarried(goldPattern.copy());
                    click(visitor, second, 8);
                    h.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(goldPattern, gold.patterns.get(8)),
                            "Gold group placement missed workshop");
                    menu.setCarried(previous.copy());
                    click(visitor, first, 4);
                    menu.setCarried(expected[4].copy());
                    click(visitor, first, 4);
                    h.assertTrue(ItemStack.matches(previous, menu.getCarried()) && ItemStack.matches(expected[4], r.shop.patterns.get(4)),
                            "Terminal swap failed");
                    click(visitor, first, 0);
                    click(visitor, first, 0);
                    h.assertTrue(ItemStack.matches(previous, menu.getCarried()) && r.shop.patterns.get(0).isEmpty(),
                            "Visitor could not pick up a pattern");
                    visitor.getInventory().setItem(9, menu.getCarried());
                    menu.setCarried(ItemStack.EMPTY);
                    for (int i = 0; i < 9; i++) {
                        if (i == 4) continue;
                        menu.setCarried(expected[i].copy());
                        click(visitor, first, i);
                        h.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(expected[i], r.shop.patterns.get(i)),
                                "Could not set terminal slot " + i);
                    }
                    menu.broadcastChanges();
                }).thenWaitUntil(() -> h.assertTrue(r.core.network().grid() != null
                        && r.core.network().grid().getCraftingService().isCraftable(iron), "Edited patterns not advertised"))
                .thenExecute(() -> {
                    long first = packets.groups.get(r.shop.name);
                    var inv = visitor.getInventory();
                    // One free slot, with the clicked slot in the middle: AE2 must not overwrite
                    // that slot when the rest of the region cannot enter the player's inventory.
                    for (int i = 1; i < 36; i++) if (i != 9) inv.setItem(i, new ItemStack(Items.STONE, 64));
                    new InventoryActionPacket(InventoryAction.MOVE_REGION, 4, first).serverPacketData(visitor);
                    h.assertTrue(ItemStack.matches(expected[0], inv.getItem(0)) && r.shop.patterns.get(0).isEmpty(),
                            "Partial MOVE_REGION did not transfer the first pattern");
                    for (int i = 1; i < 9; i++) h.assertTrue(ItemStack.matches(expected[i], r.shop.patterns.get(i)),
                            "Partial MOVE_REGION lost or moved blocked slot " + i);
                    for (int i = 1; i < 9; i++) inv.setItem(i, ItemStack.EMPTY);
                    new InventoryActionPacket(InventoryAction.MOVE_REGION, 4, first).serverPacketData(visitor);
                    h.assertTrue(r.shop.patterns.stream().allMatch(ItemStack::isEmpty) && visitor.containerMenu.getCarried().isEmpty(),
                            "MOVE_REGION left a pattern in workshop or on cursor");
                    for (int i = 0; i < 9; i++) h.assertTrue(ItemStack.matches(expected[i], inv.getItem(i)),
                            "MOVE_REGION lost or duplicated pattern " + i);
                    h.assertTrue(ItemStack.matches(previous, inv.getItem(9)) && ItemStack.matches(goldPattern, gold.patterns.get(8)),
                            "MOVE_REGION touched another group or replaced pattern");
                    visitor.containerMenu.broadcastChanges();
                    visitor.closeContainer();
                }).thenWaitUntil(() -> h.assertTrue(r.core.network().grid() != null
                        && !r.core.network().grid().getCraftingService().isCraftable(iron)
                        && r.core.network().grid().getCraftingService().isCraftable(AEItemKey.of(Items.GOLD_INGOT)),
                        "Terminal removal did not update only the first group"))
                .thenSucceed();
    }

    private static ItemStack pattern(net.minecraft.world.item.Item in, net.minecraft.world.item.Item out, int count) {
        return PatternDetailsHelper.encodeProcessingPattern(new GenericStack[] {new GenericStack(AEItemKey.of(in), count)},
                new GenericStack[] {new GenericStack(AEItemKey.of(out), count)});
    }

    private static void click(ServerPlayer player, long id, int slot) {
        new InventoryActionPacket(InventoryAction.PICKUP_OR_SET_DOWN, slot, id).serverPacketData(player);
    }

    private static final class TerminalConnection extends ServerGamePacketListenerImpl {
        final Map<String, Long> groups = new HashMap<>();

        TerminalConnection(ServerPlayer player) {
            super(player.serverLevel().getServer(), new Connection(PacketFlow.SERVERBOUND), player);
        }

        @Override public void send(Packet<?> packet) {
            if (!(packet instanceof ClientboundCustomPayloadPacket custom) || !custom.getIdentifier().getNamespace().equals("ae2")) return;
            var data = custom.getData();
            var kind = PacketTypes.getPacket(data.readInt());
            if (kind == PacketTypes.PATTERN_PROVIDER_CLEAR) groups.clear();
            if (kind != PacketTypes.PATTERN_PROVIDER_UPDATE) return;
            long id = data.readVarLong();
            if (!data.readBoolean()) return; // Only some slots of one that is there already.
            int size = data.readVarInt();
            data.readVarLong();
            if (size == 9) groups.put(PatternContainerGroup.readFromPacket(data).name().getString(), id);
        }
    }
}
