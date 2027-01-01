package dev.appliedworkshops;
import appeng.api.upgrades.Upgrades;
import java.util.function.Supplier;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.minecraftforge.resource.PathPackResources;

@Mod(AppliedWorkshops.ID)
public final class AppliedWorkshops {
    public static final String ID = "appliedworkshops";
    public static ResourceLocation id(String path) { return new ResourceLocation(ID, path); }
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
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ID);
    public static final Supplier<CoreBlock> CORE = BLOCKS.register("core", () -> {
        var properties = BlockBehaviour.Properties.of().strength(4, 10).requiresCorrectToolForDrops().sound(SoundType.METAL).pushReaction(PushReaction.BLOCK);
        return SoulBoost.SOULS ? SoulPort.core(properties) : new CoreBlock(properties);
    });
    public static final Supplier<BlockEntityType<CoreBlockEntity>> CORE_ENTITY = ENTITIES.register("core",
            () -> BlockEntityType.Builder.of(CoreBlockEntity::new, CORE.get()).build(null));
    public static final RegistryObject<MenuType<CoreMenu>> CORE_MENU = MENUS.register("core",
            () -> IForgeMenuType.create(CoreMenu::new));
    static final ForgeConfigSpec.Builder CONFIG = new ForgeConfigSpec.Builder();
    static final ForgeConfigSpec.IntValue CHANNELS = CONFIG.comment("0 = core, 1 = workshop, 2 = each provider and export bus")
            .defineInRange("channelMode", 1, 0, 2);
    static final ForgeConfigSpec.IntValue SMALL = CONFIG.defineInRange("slots2", 4, 1, 65536);
    static final ForgeConfigSpec.IntValue MEDIUM = CONFIG.defineInRange("slots16", 16, 1, 65536);
    static final ForgeConfigSpec.IntValue LARGE = CONFIG.defineInRange("slots128", 64, 1, 65536);
    static final ForgeConfigSpec.IntValue LIMIT = CONFIG.defineInRange("extraComponents", 64, 0, 1024);

    public AppliedWorkshops() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register("core", () -> new CoreBlock.Held(new Item.Properties()));
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
        MachinePorts.register(bus);
        MachineMover.register(bus);
        CoreMenu.register();
        AreaTool.register(bus);
        TimeBoost.register();
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, CoreBlock::wrenched); // Whoever protects the place comes first.
        bus.addListener(AppliedWorkshops::creative);
        bus.addListener(AppliedWorkshops::cards);
        if (FMLEnvironment.dist == Dist.CLIENT) Client.init(bus);
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, CONFIG.build());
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
            bus.addListener(Client::guide);
            AreaOverlay.init(bus);
        }
        static void register(FMLClientSetupEvent event) { event.enqueueWork(() -> MenuScreens.register(CORE_MENU.get(), CoreScreen::new)); }
        /** The page about surges is only there for those who can have some. */
        static void guide(AddPackFindersEvent event) {
            if (event.getPackType() != PackType.CLIENT_RESOURCES || !SoulBoost.SOULS) return;
            var pages = new PathPackResources(ID + "/with_souls", true, ModList.get().getModFileById(ID).getFile().findResource("with_souls"));
            event.addRepositorySource(packs -> packs.accept(Pack.create(pages.packId(), Component.literal("Applied Workshops"), true, any -> pages,
                    new Pack.Info(Component.empty(), 15, 15, FeatureFlagSet.of(), true), PackType.CLIENT_RESOURCES, Pack.Position.BOTTOM, true, PackSource.DEFAULT)));
        }
    }
}
