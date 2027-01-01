package dev.appliedworkshops;

import appeng.api.AECapabilities;
import appeng.api.upgrades.Upgrades;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

@Mod(AppliedWorkshops.ID)
public final class AppliedWorkshops {
    public static final String ID = "appliedworkshops";
    public static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(ID, path); }
    /** Everything the server tells a player. Only the key travels, so each client reads its own language. */
    static Component message(String key, Object... args) { return Component.translatable("message." + ID + "." + key, args); }
    /** A few mods forgot to name some of their blocks. The ID says more than the key that would show instead. Others hand out the finished text as if it was one. */
    static Component name(BlockState state) {
        Component name = state.getBlock().getName();
        return name.getContents() instanceof TranslatableContents text && text.getKey().contains(".") && !text.getKey().contains(" ") && !Language.getInstance().has(text.getKey())
                ? Component.literal(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()) : name;
    }
    /** The game has no names for dimensions, but these keys are what other mods use. Unknown ones show their ID. */
    static Component dimension(ResourceLocation id) {
        return Component.translatableWithFallback("dimension." + id.toString().replace(':', '.'), id.toString());
    }
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ID);
    public static final Supplier<CoreBlock> CORE = BLOCKS.register("core", () -> new CoreBlock(
            BlockBehaviour.Properties.of().strength(4, 10).requiresCorrectToolForDrops().sound(SoundType.METAL)
                    .pushReaction(PushReaction.BLOCK)));
    public static final Supplier<BlockEntityType<CoreBlockEntity>> CORE_ENTITY = ENTITIES.register("core",
            () -> BlockEntityType.Builder.of(CoreBlockEntity::new, CORE.get()).build(null));
    public static final DeferredHolder<MenuType<?>, MenuType<CoreMenu>> CORE_MENU = MENUS.register("core",
            () -> IMenuTypeExtension.create(CoreMenu::new));
    static final ModConfigSpec.Builder CONFIG = new ModConfigSpec.Builder();
    static final ModConfigSpec.IntValue CHANNELS = CONFIG.comment("0 = core, 1 = workshop, 2 = each provider and export bus")
            .defineInRange("channelMode", 1, 0, 2);
    static final ModConfigSpec.IntValue SMALL = CONFIG.defineInRange("slots2", 4, 1, 65536);
    static final ModConfigSpec.IntValue MEDIUM = CONFIG.defineInRange("slots16", 16, 1, 65536);
    static final ModConfigSpec.IntValue LARGE = CONFIG.defineInRange("slots128", 64, 1, 65536);
    static final ModConfigSpec.IntValue LIMIT = CONFIG.defineInRange("extraComponents", 64, 0, 1024);

    public AppliedWorkshops(IEventBus bus, ModContainer container) {
        ITEMS.registerItem("core", CoreBlock.Held::new);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
        MachinePorts.register(bus);
        MachineMover.register(bus);
        CoreMenu.register(bus);
        AreaTool.register(bus);
        TimeBoost.register();
        bus.addListener(AppliedWorkshops::registerCaps);
        if (ModList.get().isLoaded("modularbees")) bus.addListener(EventPriority.HIGHEST, TreaterPort::register); // The first answer counts.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, CoreBlock::wrenched); // Whoever protects the place comes first.
        bus.addListener(AppliedWorkshops::creative);
        bus.addListener(AppliedWorkshops::cards);
        if (FMLEnvironment.dist == Dist.CLIENT) Client.init(bus);
        container.registerConfig(ModConfig.Type.SERVER, CONFIG.build());
    }

    private static void registerCaps(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, CORE_ENTITY.get(), (core, ctx) -> core.network());
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, CORE_ENTITY.get(), (core, side) -> core.powerInput());
        if (SoulBoost.SOULS) SoulPort.register(event);
    }

    /** So the core shows among those that a card says it is for. */
    private static void cards(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> BuiltInRegistries.ITEM.stream().filter(item -> CoreMenu.isCard(new ItemStack(item))).forEach(card -> Upgrades.add(card, CORE.get(), 1)));
    }

    private static void creative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) event.accept(CORE.get());
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) event.accept(AreaTool.ITEM.get());
    }

    private static final class Client {
        static void init(IEventBus bus) {
            bus.addListener(Client::register);
            AreaOverlay.init(bus);
        }
        static void register(RegisterMenuScreensEvent e) { e.register(CORE_MENU.get(), CoreScreen::new); }
    }
}
