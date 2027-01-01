package dev.appliedworkshops;
import appeng.api.config.Actionable;
import appeng.api.config.Setting;
import appeng.api.stacks.AEItemKey;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.core.definitions.AEItems;
import com.buuz135.industrial.block.tile.IndustrialMachineTile;
import com.enderio.api.io.IOMode;
import com.enderio.api.misc.RedstoneControl;
import com.enderio.machines.common.blockentity.base.MachineBlockEntity;
import com.enderio.machines.common.blockentity.base.PoweredMachineBlockEntity;
import com.hrznstudio.titanium.component.inventory.SidedInventoryComponent;
import com.hrznstudio.titanium.component.sideness.IFacingComponent;
import com.hrznstudio.titanium.util.FacingUtil;
import ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mekanism.api.RelativeSide;
import mekanism.api.Upgrade;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.component.config.DataType;
import mekanism.common.tile.interfaces.IRedstoneControl;
import mekanism.common.tile.interfaces.ISideConfiguration;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** "Install another one like this": same settings and upgrades, paid with real items, and nothing for free. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class CopyTests {
    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No item " + id));
    }
    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id)).orElseThrow(() -> new IllegalStateException("No block " + id));
    }
    private static AssetTests.Rig rig(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        AssetTests.remember(r.owner);
        r.room.upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack(8));
        return r;
    }
    private static Component copy(AssetTests.Rig r, Machine m, int arg) {
        return CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, arg, m.id.toString());
    }
    private static BlockEntity tile(AssetTests.Rig r, Machine m) { return r.storage.getBlockEntity(m.pos); }

    private static BlockEntity put(AssetTests.Rig r, Block block) {
        var state = block.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        r.level.setBlockAndUpdate(r.top, state);
        return r.level.getBlockEntity(r.top); // A bare item has nothing on it that would have to go into that.
    }

    /** Changes every setting it can reach away from the default. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void configure(BlockEntity tile) {
        if (tile instanceof IConfigurableObject host) {
            IConfigManager config = host.getConfigManager();
            for (Setting setting : config.getSettings()) {
                for (Object value : setting.getValues()) {
                    if (value == config.getSetting(setting)) continue;
                    config.putSetting(setting, (Enum) value);
                    break;
                }
            }
        }
        if (tile instanceof TileEntityMekanism mek) {
            if (mek.supportsRedstone()) mek.setControlType(IRedstoneControl.RedstoneControl.HIGH);
            if (tile instanceof ISideConfiguration sides) for (var type : sides.getConfig().getTransmissions()) {
                var info = sides.getConfig().getConfig(type);
                info.setDataType(DataType.NONE, RelativeSide.TOP);
                if (info.canEject()) info.setEjecting(!info.isEjecting());
            }
        }
        if (tile instanceof IndustrialMachineTile<?> machine && machine.getMultiInventoryComponent() != null) {
            for (var slots : machine.getMultiInventoryComponent().getInventoryHandlers()) {
                if (slots instanceof SidedInventoryComponent<?> sided) {
                    sided.getFacingModes().put(FacingUtil.Sideness.TOP, IFacingComponent.FaceMode.NONE);
                }
            }
        }
        if (tile instanceof MachineBlockEntity ender) {
            for (var side : Direction.values()) if (ender.getIOConfig().supportsMode(side, IOMode.DISABLED)) ender.getIOConfig().setMode(side, IOMode.DISABLED);
            if (ender.supportsRedstoneControl()) ender.setRedstoneControl(RedstoneControl.NEVER_ACTIVE);
        }
        saved(tile, all -> {
            for (String flag : List.of("IsAutoSplit", "IsPulseMode", "autoEjectFluids")) if (all.contains(flag)) all.putBoolean(flag, true);
            if (all.contains("saved_selections")) all.getCompound("saved_selections").putInt("hostilenetworks:zombie", 1);
        });
        if (tile instanceof BlockIronFurnaceTileBase furnace) for (int i = 0; i < 6; i++) furnace.furnaceSettings.set(i, (i + 1) % 4);
    }

    /** Machines without a settings interface: change the save itself, as the machine's own screen would. */
    private static void saved(BlockEntity tile, java.util.function.Consumer<CompoundTag> change) {
        String mod = BuiltInRegistries.BLOCK.getKey(tile.getBlockState().getBlock()).getNamespace();
        if (!SAVED.contains(mod)) return;
        var all = tile.saveWithoutMetadata();
        change.accept(all);
        tile.load(all);
    }
    private static final List<String> SAVED = List.of("mysticalagriculture", "productivebees", "hostilenetworks", "actuallyadditions",
            "integrateddynamics");

    /** Industrial Foregoing writes down what an addon can do only once somebody has made it. */
    private static ItemStack crafted(String id) {
        var stack = new ItemStack(item(id));
        stack.getItem().onCraftedBy(stack, null, null);
        return stack;
    }

    /** Installs one or more typical upgrades, however this family does it. */
    static void upgrade(BlockEntity tile) {
        if (tile instanceof IUpgradeableObject host) for (int i = 0; i < 2; i++) host.getUpgrades().addItems(AEItems.SPEED_CARD.stack());
        if (tile instanceof TileEntityMekanism mek && mek.supportsUpgrades()) {
            for (var type : List.of(Upgrade.SPEED, Upgrade.ENERGY)) if (mek.getComponent().supports(type)) mek.getComponent().addUpgrades(type, 3);
        }
        if (tile instanceof IndustrialMachineTile<?> machine) {
            for (String id : List.of("industrialforegoing:speed_addon_1", "industrialforegoing:efficiency_addon_1")) {
                var addon = crafted(id);
                if (!machine.canAcceptAugment(addon)) continue;
                for (int i = 0; i < machine.getAugmentInventory().getSlots(); i++) {
                    if (machine.getAugmentInventory().insertItem(i, addon, false).isEmpty()) break;
                }
            }
        }
        if (tile instanceof PoweredMachineBlockEntity ender && ender.requiresCapacitor()) {
            ender.getInventory().setStackInSlot(ender.getCapacitorSlot(), new ItemStack(item("enderio:basic_capacitor")));
        }
        saved(tile, all -> {
            for (String[] slot : new String[][] {{"UpgradeInventory", "mysticalagriculture:inferium_upgrade"}, {"upgrades", "productivebees:upgrade_productivity"}}) {
                if (!all.contains(slot[0])) continue;
                var one = new ItemStack(item(slot[1])).save(new CompoundTag());
                one.putInt("Slot", 0);
                all.getCompound(slot[0]).getList("Items", 10).add(one);
                var list = new net.minecraft.nbt.ListTag();
                list.add(one);
                all.getCompound(slot[0]).put("Items", list);
            }
        });
        if (tile instanceof BlockIronFurnaceTileBase furnace) furnace.setItem(3, new ItemStack(item("ironfurnaces:augment_speed")));
    }

    /** Puts something into the machine that a copy must not contain. */
    private static void fill(AssetTests.Rig r, BlockEntity tile) {
        var cargo = List.of(Items.RAW_IRON, Items.COAL, Items.REDSTONE, AEItems.SILICON.asItem(), AEItems.LOGIC_PROCESSOR_PRESS.asItem());
        for (var side : Direction.values()) {
            var port = Caps.at(r.level, ForgeCapabilities.ITEM_HANDLER, r.top, side);
            for (int i = 0; port != null && i < port.getSlots(); i++) port.insertItem(i, new ItemStack(cargo.get(i % cargo.size()), 2), false);
        }
        var fe = Caps.at(r.level, ForgeCapabilities.ENERGY, r.top, Direction.NORTH);
        if (fe != null) fe.receiveEnergy(500, false);
    }

    private static Map<String, Integer> bag(AssetTests.Rig r) {
        var bag = new TreeMap<String, Integer>();
        for (ItemStack stack : r.owner.getInventory().items) {
            if (!stack.isEmpty()) bag.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return bag;
    }

    /** Hands over exactly the needed items, minus one of the last kind when asked. */
    private static void pay(AssetTests.Rig r, MachineCopy plan, boolean shortOfOne) {
        r.owner.getInventory().clearContent();
        var last = plan.needs.keySet().stream().reduce((a, b) -> b).orElseThrow();
        plan.needs.forEach((key, need) -> {
            int left = need - (shortOfOne && key.equals(last) ? 1 : 0);
            if (left > 0) r.owner.getInventory().add(key.toStack(left));
        });
    }

    /** Every block of the supported families that the button is offered for. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everySupportedMachineIsReproducedExactly(GameTestHelper h) {
        var r = rig(h);
        var problems = new ArrayList<String>();
        var copied = new TreeMap<String, Integer>();
        var spaces = List.of("minecraft", "ae2", "expatternprovider", "advanced_ae", "mekanism", "industrialforegoing", "enderio", "ironfurnaces",
                "mysticalagriculture", "productivebees", "hostilenetworks", "actuallyadditions", "integrateddynamics");
        for (var entry : BuiltInRegistries.BLOCK.entrySet()) {
            var id = entry.getKey().location();
            if (!spaces.contains(id.getNamespace()) || !(entry.getValue() instanceof net.minecraft.world.level.block.EntityBlock)) continue;
            if (id.toString().equals("ae2:debug_item_gen")) continue; // Lists every item at every damage, and Occultism has one that takes two billion.
            try {
                var original = put(r, entry.getValue());
                if (original == null || MachineCopy.of(original, new ItemStack(entry.getValue())) == null) continue;
                configure(original);
                upgrade(original);
                fill(r, original);
                if (MachineMover.upload(r.core, r.shop, r.owner) != null) continue; // Structures and the like.
                var m = r.shop.machines.get(0);
                var plan = MachineCopy.of(tile(r, m), m.icon);
                var settings = plan.settings(r.owner);
                var inside = MachineContents.inside(tile(r, m));
                pay(r, plan, true);
                var before = bag(r);
                if (copy(r, m, 1) == null || r.room.used() != 1 || !before.equals(bag(r))) problems.add(id + ": built or charged while short");
                pay(r, plan, false);
                var error = copy(r, m, 1);
                if (error != null) {
                    problems.add(id + ": " + error + " needs " + plan.needs.keySet());
                    if (r.room.used() != 1 || bag(r).values().stream().mapToInt(i -> i).sum()
                            != plan.needs.values().stream().mapToInt(i -> i).sum()) problems.add(id + ": refund incomplete");
                } else {
                    var twin = r.shop.machines.get(r.shop.machines.size() - 1);
                    var made = MachineCopy.of(tile(r, twin), twin.icon);
                    if (!bag(r).isEmpty()) problems.add(id + ": left over " + bag(r));
                    if (!made.settings(r.owner).equals(settings) || !made.needs.equals(plan.needs)) problems.add(id + ": settings differ");
                    if (twin.front != m.front || !plan.settings(r.owner).equals(settings)
                            || !inside.equals(MachineContents.inside(tile(r, m)))) problems.add(id + ": original changed");
                    copied.merge(id.getNamespace(), 1, Integer::sum);
                    r.ok(MachineMover.withdraw(r.core, r.shop, twin, r.owner));
                    r.level.removeBlockEntity(r.top);
                    r.level.removeBlock(r.top, false);
                }
                r.ok(MachineMover.withdraw(r.core, r.shop, m, r.owner));
            } catch (RuntimeException | LinkageError ex) {
                problems.add(id + ": " + ex);
            } finally {
                r.level.removeBlockEntity(r.top);
                try {
                    r.level.setBlock(r.top, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
                } catch (RuntimeException refused) {
                    // Integrated Dynamics' proxy and delayer, placed here without their item's id, throw on removal.
                    h.assertTrue(r.level.isEmptyBlock(r.top), id + " cannot be cleared: " + refused);
                }
            }
        }
        com.mojang.logging.LogUtils.getLogger().info("AW_COPY_SURVEY copied={} problems={}", copied, problems);
        h.assertTrue(problems.isEmpty(), problems.size() + " problems, first: " + problems.stream().findFirst().orElse(""));
        for (String space : spaces) if (net.minecraftforge.fml.ModList.get().isLoaded(space)) h.assertTrue(copied.getOrDefault(space, 0) > 0, "Nothing copied from " + space + ": " + copied);
        h.succeed();
    }

    /** One representative per family, checked by hand rather than through the code under test. */
    @GameTest(template = "empty")
    public static void settingsAndUpgradesArriveContentsDoNot(GameTestHelper h) {
        for (String[] c : new String[][] {{"ae2:inscriber", "ae2:speed_card", "2"}, {"expatternprovider:ex_inscriber", "ae2:speed_card", "2"},
                {"advanced_ae:reaction_chamber", "ae2:speed_card", "2"}, {"mekanism:enrichment_chamber", "mekanism:upgrade_speed", "3"},
                {"mekanism:basic_smelting_factory", "mekanism:upgrade_energy", "3"},
                {"industrialforegoing:dissolution_chamber", "industrialforegoing:speed_addon_1", "1"},
                {"enderio:sag_mill", "enderio:basic_capacitor", "1"}, {"ironfurnaces:iron_furnace", "ironfurnaces:augment_speed", "1"},
                {"mysticalagriculture:seed_reprocessor", "mysticalagriculture:inferium_upgrade", "1"},
                {"productivebees:powered_centrifuge", "productivebees:upgrade_productivity", "1"},
                {"hostilenetworks:loot_fabricator", "", "0"}, {"actuallyadditions:crusher", "", "0"},
                {"integrateddynamics:mechanical_squeezer", "", "0"}}) {
            if (!net.minecraftforge.fml.ModList.get().isLoaded(c[0].substring(0, c[0].indexOf(':')))) continue;
            boolean upgradesOnly = c[0].startsWith("mysticalagriculture:") || c[0].startsWith("productivebees:");
            var r = rig(h);
            var original = put(r, block(c[0]));
            var fresh = MachineCopy.of(original, new ItemStack(block(c[0]))).settings(r.owner);
            configure(original);
            upgrade(original);
            fill(r, original);
            var m = r.upload();
            var plan = MachineCopy.of(tile(r, m), m.icon);
            h.assertTrue(upgradesOnly || !plan.settings(r.owner).equals(fresh), "Test never changed a setting of " + c[0]);
            var spare = c[1].isEmpty() ? new ItemStack(Items.DIAMOND) : crafted(c[1]);
            h.assertTrue(plan.needs.getOrDefault(AEItemKey.of(spare), 0) == Integer.parseInt(c[2])
                    && plan.needs.get(AEItemKey.of(block(c[0]))) == 1, c[0] + " needs " + plan.needs);
            pay(r, plan, false);
            // Spares of the same upgrade must stay: memory cards and settings copiers like to help themselves.
            r.owner.getInventory().add(spare.copyWithCount(5));
            r.owner.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            r.ok(copy(r, m, 1));
            h.assertTrue(bag(r).equals(Map.of(BuiltInRegistries.ITEM.getKey(spare.getItem()).toString(), 5)), c[0] + " charged wrongly, left " + bag(r));
            var twin = r.shop.machines.get(r.shop.machines.size() - 1);
            var made = tile(r, twin);
            var inside = MachineContents.inside(made);
            inside.remove(AEItemKey.of(item("mekanism:upgrade_energy")));
            inside.remove(AEItemKey.of(item("mekanism:upgrade_speed")));
            inside.remove(AEItemKey.of(crafted("industrialforegoing:efficiency_addon_1")));
            if (!c[0].startsWith("mekanism:")) inside.remove(AEItemKey.of(spare));
            h.assertTrue(inside.isEmpty(), c[0] + " copy contains " + inside);
            h.assertTrue(made.getBlockState().getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
                    .equals(tile(r, m).getBlockState().getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)), "Copy faces elsewhere");
            if (made instanceof TileEntityMekanism mek) h.assertTrue(r.owner.getUUID().equals(mek.getOwnerUUID()), "Copy has no owner");
            r.ok(MachineMover.withdraw(r.core, r.shop, twin, r.owner)); // A copy is an ordinary machine from now on.
            r.level.removeBlockEntity(r.top);
            r.level.removeBlock(r.top, false);
            r.withdraw(m);
            r.level.removeBlockEntity(r.top);
            r.level.removeBlock(r.top, false);
            r.level.removeBlock(r.top.below(), false);
        }
        h.succeed();
    }

    /** One or none of nothing is the same, and in this version of the game that changes as soon as any mod asks for one. */
    private static String settled(MachineCopy machine, AssetTests.Rig r) { return machine.settings(r.owner).toString().replace("{Count:1b,id:\"minecraft:air\"}", "{Count:0b,id:\"minecraft:air\"}"); }

    /** Settings must still be there after the machine has been running for a while, and after a save. */
    @GameTest(template = "empty")
    public static void copiesKeepTheirSettingsWhileTicking(GameTestHelper h) {
        var r = rig(h);
        var wanted = new java.util.LinkedHashMap<Machine, Object>();
        for (String id : List.of("ae2:inscriber", "mekanism:enrichment_chamber", "industrialforegoing:dissolution_chamber",
                "enderio:sag_mill", "ironfurnaces:iron_furnace")) {
            var original = put(r, block(id));
            configure(original);
            upgrade(original);
            r.ok(MachineMover.upload(r.core, r.shop, r.owner));
            var m = r.shop.machines.get(r.shop.machines.size() - 1);
            var plan = MachineCopy.of(tile(r, m), m.icon);
            pay(r, plan, false);
            r.ok(copy(r, m, 1));
            wanted.put(r.shop.machines.get(r.shop.machines.size() - 1), List.of(settled(plan, r), plan.needs));
        }
        h.startSequence().thenIdle(60).thenExecute(() -> wanted.forEach((m, expected) -> {
            var live = MachineCopy.of(tile(r, m), m.icon);
            h.assertTrue(List.of(settled(live, r), live.needs).equals(expected), m.icon + " drifted while ticking");
            var loaded = BlockEntity.loadStatic(m.pos, tile(r, m).getBlockState(), tile(r, m).saveWithId());
            loaded.setLevel(r.storage);
            var saved = MachineCopy.of(loaded, m.icon);
            h.assertTrue(List.of(settled(saved, r), saved.needs).equals(expected), m.icon + " lost settings on save");
        })).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void shiftBuildsUntilItemsOrSpaceRunOut(GameTestHelper h) {
        var r = rig(h);
        put(r, block("ae2:inscriber"));
        ((IUpgradeableObject) r.level.getBlockEntity(r.top)).getUpgrades().addItems(AEItems.SPEED_CARD.stack());
        var m = r.upload();
        var inventory = r.owner.getInventory();
        inventory.add(new ItemStack(block("ae2:inscriber"), 5));
        inventory.add(AEItems.SPEED_CARD.stack(3));
        r.ok(copy(r, m, 0));
        h.assertTrue(r.room.used() == 4 && bag(r).equals(Map.of("ae2:inscriber", 2)), "Built " + r.room.used() + ", left " + bag(r));
        r.denied(copy(r, m, 0));
        inventory.add(AEItems.SPEED_CARD.stack(64));
        inventory.add(new ItemStack(block("ae2:inscriber"), 64));
        r.ok(copy(r, m, 0));
        int free = r.room.capacity();
        h.assertTrue(r.room.used() == Math.min(free, 68), "Capacity ignored: " + r.room.used() + "/" + free);
        if (r.room.used() == free) r.denied(copy(r, m, 1));
        // No foreign or stale machine, no made-up amount.
        r.denied(CoreActions.execute(r.owner, r.core, "clone", r.shop.id, 0, 1, java.util.UUID.randomUUID().toString()));
        r.denied(copy(r, m, 64));
        h.succeed();
    }

    /** Used or renamed machines are not silently consumed, and unknown machines never offer the button. */
    @GameTest(template = "empty")
    public static void onlyPlainItemsAndKnownMachines(GameTestHelper h) {
        var r = rig(h);
        put(r, block("mekanism:enrichment_chamber"));
        var m = r.upload();
        var used = new ItemStack(block("mekanism:enrichment_chamber"));
        used.setHoverName(net.minecraft.network.chat.Component.literal("Mine"));
        r.owner.getInventory().add(used.copy());
        r.denied(copy(r, m, 1));
        h.assertTrue(ItemStack.matches(used, r.owner.getInventory().getItem(0)) && r.room.used() == 1, "Renamed machine was used up");
        r.withdraw(m);
        r.level.removeBlock(r.top, false);
        put(r, Blocks.JUKEBOX);
        m = r.upload();
        r.owner.getInventory().add(new ItemStack(Items.JUKEBOX));
        r.denied(copy(r, m, 1));
        h.assertTrue(r.owner.getInventory().countItem(Items.JUKEBOX) == 1 && r.room.used() == 1, "Unknown machine was built");
        h.succeed();
    }

    /** Inventory first, then ME; the copy alone then finishes a real AE2 order. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void copyPaidFromBagAndNetworkCompletesAnOrder(GameTestHelper h) {
        // Out of the box this machine cannot take two gases from two sides, so only copied sides can finish the order.
        var rig = ResourceTests.infusion(h);
        ((appeng.blockentity.storage.DriveBlockEntity) h.getBlockEntity(ResourceTests.Rig.DRIVE)).getInternalInventory()
                .setItemDirect(1, AEItems.ITEM_CELL_1K.stack());
        AssetTests.remember(rig.owner);
        var speed = AEItemKey.of(item("mekanism:upgrade_speed"));
        var infuser = AEItemKey.of(block("mekanism:chemical_infuser"));
        ((TileEntityMekanism) h.getBlockEntity(ResourceTests.Rig.CORE.above())).getComponent().addUpgrades(Upgrade.SPEED, 3);
        var order = new ResourceCpuTests.Order(rig);
        order.finish(order.start(ignored -> {}, () -> {
            ResourceTests.infusionUpload(rig);
            var source = rig.core.network().source();
            var m = rig.w.machines.get(0);
            var inventory = rig.owner.getInventory();
            inventory.clearContent();
            inventory.add(speed.toStack(2));
            rig.storage().insert(speed, 5, Actionable.MODULATE, source);
            String ask = m.id.toString();
            h.assertTrue(CoreActions.execute(rig.owner, rig.core, "clone", rig.w.id, 0, 1, ask) != null
                    && rig.count(speed) == 5 && inventory.countItem(speed.getItem()) == 2, "Charged without a machine");
            rig.storage().insert(infuser, 1, Actionable.MODULATE, source);
            var shown = new CompoundTag();
            MachineCopy.of(Machine.level(h.getLevel()).getBlockEntity(m.pos), m.icon).describe(shown, rig.core, rig.owner);
            h.assertTrue(shown.getBoolean("linked") && shown.toString().contains("have:1,") && shown.toString().contains("need:3"),
                    "Tooltip data wrong: " + shown);
            var error = CoreActions.execute(rig.owner, rig.core, "clone", rig.w.id, 0, 1, ask);
            h.assertTrue(error == null && rig.count(speed) == 4 && rig.count(infuser) == 0
                    && inventory.isEmpty(), "Wrong bill: " + error + " ME=" + rig.storage().getAvailableStacks() + " bag=" + inventory.items);
            error = MachineMover.withdraw(rig.core, rig.w, m, rig.owner);
            h.assertTrue(error == null && rig.w.machines.size() == 1, "Original stuck: " + error);
            h.setBlock(ResourceTests.Rig.CORE.above(), Blocks.AIR);
        }), () -> h.assertTrue(rig.infuser().getComponent().getUpgrades(Upgrade.SPEED) == 3, "Copy runs without its upgrades"));
    }

    /** A machine that breaks its promise is taken apart again and every item goes back where it can. */
    @GameTest(template = "empty")
    public static void failedAssemblyReturnsEverything(GameTestHelper h) {
        var r = rig(h);
        put(r, Blocks.FURNACE);
        var m = r.upload();
        var payment = new MachineCopy.Payment(r.core, r.owner);
        var cost = new java.util.LinkedHashMap<AEItemKey, Integer>();
        cost.put(AEItemKey.of(Items.FURNACE), 1);
        cost.put(AEItemKey.of(Items.DIAMOND), 70);
        r.owner.getInventory().add(new ItemStack(Items.FURNACE));
        r.owner.getInventory().add(new ItemStack(Items.DIAMOND, 64));
        h.assertTrue(!payment.take(cost) && r.owner.getInventory().isEmpty(), "Short payment accepted");
        for (int i = 0; i < 36; i++) r.owner.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        payment.refund();
        payment.refund();
        int furnaces = 0, diamonds = 0;
        for (var drop : r.level.getEntitiesOfClass(ItemEntity.class, new AABB(r.top).inflate(4))) {
            if (drop.getItem().is(Items.FURNACE)) furnaces += drop.getItem().getCount();
            if (drop.getItem().is(Items.DIAMOND)) diamonds += drop.getItem().getCount();
        }
        h.assertTrue(furnaces == 1 && diamonds == 64, "Refund with a full inventory: " + furnaces + " furnaces, " + diamonds + " diamonds");
        h.assertTrue(tile(r, m) instanceof Container && r.room.used() == 1, "Original disturbed");
        h.succeed();
    }
}
