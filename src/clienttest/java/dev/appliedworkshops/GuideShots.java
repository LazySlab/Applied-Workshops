package dev.appliedworkshops;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.StorageCells;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.CoreMenu.Tab;
import guideme.Guides;
import guideme.GuidesCommon;
import guideme.PageAnchor;
import guideme.internal.screen.DocumentScreen;
import guideme.internal.screen.GuideScreen;
import guideme.navigation.NavigationNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;

/**
 * The guide chapter as a player sees it, in both languages: tools/guide.sh photographs every page, and
 * tools/guide.sh pictures retakes the pictures of the core's screen that the pages show.
 */
@EventBusSubscriber(modid = AppliedWorkshops.ID, value = Dist.CLIENT)
public final class GuideShots {
    private static final String MODE = System.getProperty("appliedworkshops.clientSmoke", "");
    private static final ResourceLocation GUIDE = ResourceLocation.fromNamespaceAndPath("ae2", "guide");
    private static final String[] LANGUAGES = System.getProperty("appliedworkshops.languages", "zh_cn,en_us").split(",");
    private static final Minecraft MC = Minecraft.getInstance();
    private static boolean entered, started;
    private static volatile int frames;
    /** What the text beside a picture calls a place on the core's screen, in the pixels of that. */
    private record Badge(int x, int y, String name) {}
    private static final int MARGIN = CoreScreen.RX - 8;
    /** The same letter where something goes and, in the empty slot below it, where it is taken from. */
    private static final List<Badge> STEPS = Stream.concat(Stream.of(new Badge(MARGIN, CoreScreen.MY + 4, "A"), new Badge(MARGIN, CoreScreen.PROVIDERS + 2, "B"), new Badge(MARGIN, CoreScreen.PY + 4, "C")),
            IntStream.range(0, 3).mapToObj(i -> new Badge(CoreMenu.INV_X + 3 + i * 18, CoreMenu.INV_Y + 21, "" + (char) ('A' + i)))).toList();
    private static final List<Badge> PARTS = List.of(new Badge(CoreScreen.LX + 34, CoreScreen.LY + 6 * CoreScreen.ROW, "A"), new Badge(158, 4, "B"),
            new Badge(CoreScreen.RX + CoreScreen.RW - 4, 20, "C"), new Badge(MARGIN, CoreScreen.MY + 4, "D"), new Badge(CoreScreen.RX + 4 * 18 + 2, CoreScreen.MY + 4, "E"),
            new Badge(MARGIN, CoreScreen.PROVIDERS + 2, "F"), new Badge(MARGIN, CoreScreen.PY + 4, "G"), new Badge(CoreMenu.PANEL + 17, 0, "H"));
    private static final List<Badge> STATES = Stream.concat(IntStream.range(0, 4).mapToObj(i -> new Badge(-9, CoreScreen.LY + 4 + i * CoreScreen.ROW, "" + (char) ('A' + i))),
            IntStream.range(0, 5).mapToObj(i -> new Badge(CoreScreen.RX + 4 + i * 18, CoreScreen.MY - 13, "" + (char) ('E' + i)))).toList();
    private static volatile List<Badge> badges = List.of();
    /** What would only distract is painted over. */
    private static volatile List<Rect2i> covers = List.of();
    /** What is changed about the core before every frame, because the server sends it again and again. */
    private static volatile Consumer<CoreScreen> staged = screen -> {};

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) throws Exception {
        if (started || !MODE.equals("pages") && !MODE.equals("pictures") || MC.getOverlay() != null) return;
        if (!entered && MC.screen instanceof TitleScreen title) {
            entered = true;
            ClientSmoke.enter(MC, title);
        } else if (entered && MC.player != null && MC.screen == null && MC.player.tickCount > 40) {
            started = true;
            new Thread(GuideShots::run, "Guide shots").start();
        }
    }

    private static void run() {
        try {
            on(() -> {
                MC.getTutorial().setStep(TutorialSteps.NONE);
                MC.getToasts().clear();
                return null;
            });
            if (MODE.equals("pages")) pages();
            else pictures();
            LogUtils.getLogger().info("AW_GUIDE_PASS {}", ClientSmoke.screenshots);
            on(() -> { MC.stop(); return null; });
        } catch (Throwable e) {
            LogUtils.getLogger().error("AW_GUIDE_FAIL", e);
            Runtime.getRuntime().halt(1);
        }
    }

    /** Whole pages on one tall window, then the first view of each on an ordinary 1080p one. */
    private static void pages() throws Exception {
        for (String language : LANGUAGES) {
            speak(language);
            List<ResourceLocation> all = new ArrayList<>();
            on(() -> { collect(Guides.getById(GUIDE).getNavigationTree().getNodeById(AppliedWorkshops.id("index.md")), all); return null; });
            for (boolean tall : new boolean[] {true, false}) {
                size(tall ? 1280 : 1920, tall ? 3600 : 1080, tall ? 2 : 4);
                for (var page : all) {
                    on(() -> { GuidesCommon.openGuide(MC.player, GUIDE, PageAnchor.page(page)); return null; });
                    frames(12); // Scenes and recipes settle within a few frames.
                    String name = language + "-" + page.getPath().replace(".md", "") + (tall ? "" : "-1080p");
                    save(name, 0, 0, MC.getWindow().getWidth(), tall ? contentHeight() : 1080);
                }
            }
        }
    }

    private static void collect(NavigationNode node, List<ResourceLocation> out) {
        out.add(node.pageId());
        for (var child : node.children()) collect(child, out);
    }

    private static int contentHeight() throws Exception {
        return on(() -> {
            var screen = (DocumentScreen) MC.screen;
            var document = DocumentScreen.class.getDeclaredMethod("getDocument");
            document.setAccessible(true);
            int height = ((guideme.document.block.LytDocument) document.invoke(screen)).getContentHeight();
            return Math.min(MC.getWindow().getHeight(), (int) ((screen.getDocumentRect().y() + height + 24) * screen.getEffectiveScale()
                    * MC.getWindow().getGuiScale()));
        });
    }

    private static void pictures() throws Exception {
        size(1280, 735, 3); // Just high enough for the core's screen, which then has no rows to spare.
        BlockPos pos = on(() -> MC.player.blockPosition().east(2));
        UUID[] shops = server(() -> build(pos));
        var line = server(() -> ((CoreBlockEntity) MC.getSingleplayerServer().overworld().getBlockEntity(pos)).room().workshops.get(3));
        store(pos, line);
        server(() -> tell(line, 0)); // Or it would wait for that, in orange.
        for (String language : LANGUAGES) {
            speak(language);
            server(() -> { line.rename(language.equals("en_us") ? "Ore line" : "矿石线"); return null; });
            open(pos);
            badges = STEPS;
            show(Tab.PATTERNS, shops[0]);
            screen(language, "production", 0, 0, CoreMenu.PANEL, 237);
            badges = PARTS;
            frames(3);
            // Nothing of the world is to show beside the two panels on the right.
            int cards = 8 + (((CoreScreen) MC.screen).getMenu().slots.size() - CoreMenu.BUS_SLOTS) * 18, tools = cards + 2 + 66, strip = CoreMenu.PANEL + 2;
            screen(language, "core", 0, 0, strip + 26, 237, new Rect2i(strip - 2, 0, 2, 237), new Rect2i(strip, cards, 26, 2), new Rect2i(strip, tools, 26, 237 - tools));
            badges = STATES;
            covers = List.of(new Rect2i(-16, 0, CoreScreen.LX + 15, 237), new Rect2i(CoreScreen.RX - 3, 14, CoreScreen.RW + 6, CoreScreen.MY - 15), new Rect2i(CoreScreen.RX - 3, CoreScreen.MY + 19, CoreScreen.RW + 6, 80));
            staged = GuideShots::states;
            frames(3);
            screen(language, "states", -13, 15, CoreScreen.RX + CoreScreen.RW + 15, 4 * CoreScreen.ROW + 6);
            covers = List.of();
            badges = List.of();
            staged = GuideShots::plain;
            on(() -> ((CoreScreen) MC.screen).picked = CoreScreen.list(((CoreScreen) MC.screen).data, "machines").getCompound(0).getUUID("id")); // Not one of those above.
            frames(3);
            screen(language, "picked", CoreScreen.RX - 4, CoreScreen.BAR - 1, CoreScreen.RW + 6, CoreScreen.PROVIDERS - CoreScreen.BAR - 1);
            staged = screen -> {};
            on(() -> ((CoreScreen) MC.screen).picked = null);
            staged = GuideShots::marked;
            frames(3);
            screen(language, "choose", CoreScreen.RX - 4, CoreScreen.BAR - 1, CoreScreen.RW + 6, CoreScreen.PROVIDERS - CoreScreen.BAR - 1);
            staged = screen -> {};
            on(() -> { ((CoreScreen) MC.screen).data.remove("area"); return null; });
            help("core.md");
            show(Tab.FACES, shops[0]);
            screen(language, "sides", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, 112);
            help("sides.md");
            show(Tab.FACES, shops[1]);
            screen(language, "sides_inscriber", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, 112);
            show(Tab.SUPPLIES, shops[2]);
            screen(language, "supplies", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, 112);
            help("supplies.md");
            show(Tab.PATTERNS, shops[2]);
            screen(language, "stocked", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, CoreScreen.PY + 54 - 32);
            var machine = server(() -> surges(pos, 6));
            on(() -> ((CoreScreen) MC.screen).picked = machine);
            frames(40); // The view catches up with the machine.
            screen(language, "surges", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, CoreScreen.PROVIDERS - 33);
            server(() -> surges(pos, 0));
            server(() -> tell(line, 0));
            show(Tab.FACES, shops[3]);
            until(() -> ((CoreScreen) MC.screen).getMenu().model != null);
            frames(40);
            staged = GuideShots::plain;
            frames(3);
            screen(language, "set_sides", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, 112);
            staged = screen -> {};
            server(() -> tell(line, 6));
            frames(40);
            on(() -> {
                var screen = (CoreScreen) MC.screen;
                float[] at = screen.set.preview.centre(new BoundingBox(LAST));
                ClientSmoke.click(screen, SetPane.VX + SetPane.VW / 2 + Math.round(at[0]), SetPane.VY + screen.set.middle() + Math.round(at[1]));
                return null;
            });
            frames(10);
            screen(language, "set_surges", CoreScreen.RX - 4, 32, CoreScreen.RW + 6, 112);
            help("sets.md");
            on(() -> { MC.player.closeContainer(); return null; });
        }
        server(() -> { silicon(pos); return null; });
        for (String language : LANGUAGES) {
            speak(language);
            open(pos);
            show(Tab.PATTERNS, shops[0]);
            on(() -> { ((CoreScreen) MC.screen).look(AEItemKey.of(AEItems.SILICON.stack())); return null; });
            until(() -> MC.screen instanceof CoreScreen screen && screen.shown.size() == 3 && !screen.finder.reading()
                    && screen.selected.getUUID("id").equals(screen.folders.getCompound(screen.shown.getFirst()).getUUID("id")));
            frames(40);
            screen(language, "search", 0, 0, CoreMenu.PANEL, CoreMenu.INV_Y - 13);
            on(() -> { MC.player.closeContainer(); return null; });
        }
    }
    private static void open(BlockPos pos) throws Exception {
        on(() -> MC.gameMode.useItemOn(MC.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.WEST, pos, false)));
        until(() -> MC.screen instanceof CoreScreen screen && !screen.getMenu().view.isEmpty());
    }

    /** One workshop makes it, the next one prints it with a press, and the last one uses that up. */
    private static void silicon(BlockPos pos) {
        var owner = MC.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
        var level = owner.serverLevel();
        var core = (CoreBlockEntity) level.getBlockEntity(pos);
        Block[] machines = {BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:energized_smelter")), AEBlocks.INSCRIBER.block(), AEBlocks.INSCRIBER.block()};
        Item[][] recipes = {{AEItems.CERTUS_QUARTZ_DUST.asItem(), AEItems.SILICON.asItem()}, {AEItems.SILICON.asItem(), AEItems.SILICON_PRINT.asItem()},
                {AEItems.SILICON_PRINT.asItem(), AEItems.LOGIC_PROCESSOR.asItem()}};
        for (int i = 0; i < machines.length; i++) {
            var shop = new Workshop("");
            core.room().workshops.add(shop);
            for (int j = 0; j < 3; j++) {
                level.setBlockAndUpdate(pos.above(), machines[i].defaultBlockState());
                if (i == 1 && level.getBlockEntity(pos.above()) instanceof InscriberBlockEntity press) press.getInternalInventory().setItemDirect(0, AEItems.SILICON_PRESS.stack());
                var refusal = MachineMover.upload(core, shop, owner);
                if (refusal != null) throw new IllegalStateException(refusal.getString());
            }
            shop.resize(1);
            shop.patterns.set(0, pattern(recipes[i][0], recipes[i][1]));
        }
        core.changed();
    }

    private static UUID surges(BlockPos pos, int count) {
        var room = ((CoreBlockEntity) MC.getSingleplayerServer().overworld().getBlockEntity(pos)).room();
        var machine = room.workshops.get(2).machines.getFirst();
        machine.surges = count;
        room.souls = 1000;
        return machine.id;
    }

    /** A line of two machines, from the left to the right as they are looked at, and stored as a whole. */
    private static final BlockPos FIRST = new BlockPos(2, 0, 0), LAST = BlockPos.ZERO;
    private static void store(BlockPos pos, Workshop shop) throws Exception {
        BlockPos at = pos.south(6);
        server(() -> {
            var level = MC.getSingleplayerServer().overworld();
            String[] line = {"energized_smelter", "basic_logistical_transporter", "enrichment_chamber"};
            for (int i = 0; i < line.length; i++) {
                Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("mekanism", line[i]));
                level.setBlockAndUpdate(at.east(i), block.defaultBlockState());
                level.getBlockEntity(at.east(i)).applyComponentsFromItemStack(new ItemStack(block));
            }
            return null;
        });
        for (int i = 0; ; i++) {
            var refusal = server(() -> {
                var owner = MC.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                var line = new Selection(Level.OVERWORLD, BoundingBox.fromCorners(at, at.east(2)), at.offset(FIRST));
                return AreaMover.store((CoreBlockEntity) owner.serverLevel().getBlockEntity(pos), shop, line, owner);
            });
            if (refusal == null) return;
            if (i == 40) throw new IllegalStateException(refusal.getString());
            Thread.sleep(250);
        }
    }
    /** What the player has said about it: ore goes in on top of the first machine, and ingots come out of the last one on its right. */
    private static Machine tell(Workshop shop, int surges) {
        var set = shop.machines.getFirst();
        set.marks.set(Marks.side(FIRST, Direction.UP), 0, 1);
        set.marks.set(Marks.side(LAST, Direction.WEST), 0, 2);
        set.boosts.removeIf(boost -> boost != set);
        if (surges > 0) set.boost(set.pos.offset(LAST)).surges = surges;
        shop.marked(set);
        return set;
    }

    /** The question mark beside the core's screen opens our chapter at the page about this tab, and closing that leads back to the core. */
    private static void help(String page) throws Exception {
        var screen = (CoreScreen) MC.screen;
        int cards = screen.getMenu().slots.size() - CoreMenu.BUS_SLOTS;
        on(() -> screen.mouseClicked(screen.getGuiLeft() + CoreMenu.PANEL + 15, screen.getGuiTop() + 63 + cards * 18, 0));
        until(() -> MC.screen instanceof GuideScreen guide && guide.getCurrentPageId().equals(AppliedWorkshops.id(page)));
        on(() -> { MC.screen.onClose(); return null; });
        until(() -> MC.screen == screen);
    }

    /** Mekanism's enrichment chambers with patterns, one inscriber wired for whole processors, and a fed machine. */
    private static UUID[] build(BlockPos pos) throws Exception {
        var owner = MC.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
        var level = owner.serverLevel();
        owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(AppliedWorkshops.CORE.get()));
        level.setBlockAndUpdate(pos, AppliedWorkshops.CORE.get().defaultBlockState());
        AppliedWorkshops.CORE.get().setPlacedBy(level, pos, level.getBlockState(pos), owner, owner.getMainHandItem());
        owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        level.setBlockAndUpdate(pos.east(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        // Something to feed the machine with, or the page would say that it is missing.
        var cell = AEItems.ITEM_CELL_4K.stack();
        var stock = StorageCells.getCellInventory(cell, null);
        stock.insert(AEItemKey.of(Items.COBBLESTONE), 10_000, Actionable.MODULATE, IActionSource.empty());
        stock.persist();
        level.setBlockAndUpdate(pos.west(), AEBlocks.DRIVE.block().defaultBlockState());
        ((DriveBlockEntity) level.getBlockEntity(pos.west())).getInternalInventory().insertItem(0, cell, false);
        var core = (CoreBlockEntity) level.getBlockEntity(pos);
        var room = core.room();
        room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
        Block chamber = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:enrichment_chamber"));
        Block[][] machines = {{chamber, chamber, chamber}, {AEBlocks.INSCRIBER.block()},
                {BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:crusher"))}};
        var ids = new UUID[machines.length + 1];
        for (int i = 0; i < machines.length; i++) {
            if (i > 0) room.workshops.add(new Workshop(""));
            var shop = room.workshops.get(i);
            ids[i] = shop.id;
            for (Block machine : machines[i]) {
                level.setBlockAndUpdate(pos.above(), machine.defaultBlockState());
                level.getBlockEntity(pos.above()).applyComponentsFromItemStack(new ItemStack(machine)); // Mekanism's side settings travel on the item.
                room.energy += 1_000_000;
                var refusal = MachineMover.upload(core, shop, owner);
                if (refusal != null) throw new IllegalStateException(refusal.getString());
            }
        }
        var first = room.workshops.getFirst();
        first.resize(1);
        first.patterns.set(0, pattern(Items.SAND, Items.GRAVEL));
        first.patterns.set(1, pattern(Items.RAW_IRON, BuiltInRegistries.ITEM.get(ResourceLocation.parse("mekanism:dust_iron"))));
        first.patterns.set(2, pattern(Items.GLOWSTONE, Items.GLOWSTONE_DUST));
        var press = room.workshops.get(1);
        press.setFace(3, 0, 3);
        press.setFace(4, 0, 3);
        press.setFace(5, 0, 1);
        var fed = room.workshops.get(2);
        fed.bus = AEParts.EXPORT_BUS.stack();
        fed.cards.set(Workshop.CRAFTING, AEItems.CRAFTING_CARD.stack());
        fed.supplies.getFirst().key = AEItemKey.of(Items.COBBLESTONE);
        fed.limits.getFirst().key = AEItemKey.of(Items.GRAVEL);
        fed.limits.getFirst().amount = 10_000;
        room.workshops.add(new Workshop(""));
        ids[machines.length] = room.workshops.getLast().id;
        var bag = owner.getInventory();
        bag.setItem(9, new ItemStack(chamber, 4));
        bag.setItem(10, AEBlocks.PATTERN_PROVIDER.stack(2));
        bag.setItem(11, pattern(Items.QUARTZ_BLOCK, Items.QUARTZ));
        core.changed();
        return ids;
    }

    private static ItemStack pattern(Item in, Item out) {
        return PatternDetailsHelper.encodeProcessingPattern(List.of(new GenericStack(AEItemKey.of(in), 1)),
                List.of(new GenericStack(AEItemKey.of(out), 1)));
    }

    private static void show(Tab tab, UUID shop) throws Exception {
        on(() -> { ((CoreScreen) MC.screen).getMenu().open(tab, shop, 0); return null; });
        until(() -> {
            var view = ((CoreScreen) MC.screen).getMenu().view;
            return view.getString("tab").equals(tab.name()) && view.getCompound("selected").getUUID("id").equals(shop);
        });
        frames(40); // The turning model comes to rest.
    }

    private static void screen(String language, String name, int x, int y, int width, int height, Rect2i... holes) throws Exception {
        var screen = (CoreScreen) MC.screen;
        int scale = (int) MC.getWindow().getGuiScale();
        save((language.equals("en_us") ? "" : "_" + language + "/") + "assets/" + name, (screen.getGuiLeft() + x) * scale,
                (screen.getGuiTop() + y) * scale, width * scale, height * scale, Arrays.stream(holes)
                .map(hole -> new Rect2i(hole.getX() * scale, hole.getY() * scale, hole.getWidth() * scale, hole.getHeight() * scale)).toArray(Rect2i[]::new));
    }

    /** Not everybody has soul surges. */
    private static void plain(CoreScreen screen) {
        screen.data.remove("boosts");
        for (var machine : screen.machines) ((CompoundTag) machine).remove("surges");
    }

    /** Somebody comes with a selection of three machines. */
    private static void marked(CoreScreen screen) {
        plain(screen);
        var area = new CompoundTag();
        area.putInt("bays", 1);
        area.putInt("units", 3);
        area.putIntArray("size", new int[] {3, 3, 3});
        screen.data.put("area", area);
    }

    /** One of everything the core tells about workshops and machines by colours. */
    private static void states(CoreScreen screen) {
        for (int i = 0; i < 4; i++) {
            var shop = screen.folders.getCompound(i);
            shop.putInt("busy", i == 0 ? 0 : 3 - i);
            if (i == 0) shop.putBoolean("stalled", true);
        }
        var machines = new ListTag();
        for (String state : List.of("busy", "stalled", "enough", "", "area")) {
            var machine = screen.machines.getCompound(0).copy();
            for (String key : List.of("busy", "refused", "pending", "surges")) machine.remove(key);
            if (state.isEmpty()) machine.putInt("power", 0);
            else if (state.equals("area")) machine.put("area", new CompoundTag());
            else machine.putBoolean(state, true);
            machine.putUUID("id", UUID.randomUUID());
            machines.add(machine);
        }
        screen.machines = machines;
        screen.selected.putInt("machines", machines.size());
    }

    @SubscribeEvent
    public static void stage(ScreenEvent.Render.Pre event) {
        if (!MODE.equals("pictures") || !(event.getScreen() instanceof CoreScreen screen)) return; // Other tests want what is really there.
        if (screen.data.contains("machines")) screen.machines = CoreScreen.list(screen.data, "machines").copy();
        staged.accept(screen);
    }

    @SubscribeEvent
    public static void badges(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof CoreScreen screen)) return;
        GuiGraphics g = event.getGuiGraphics();
        g.pose().pushPose();
        g.pose().translate(screen.getGuiLeft(), screen.getGuiTop(), 400);
        for (var cover : covers) CoreScreen.rect(g, cover.getX(), cover.getY(), cover.getWidth(), cover.getHeight(), CoreScreen.BODY);
        for (var badge : badges) {
            CoreScreen.rect(g, badge.x + 1, badge.y, 9, 11, 0xffd9780f);
            CoreScreen.rect(g, badge.x, badge.y + 1, 11, 9, 0xffd9780f);
            g.drawString(MC.font, badge.name, badge.x + 3, badge.y + 2, 0xffffffff, false);
        }
        g.pose().popPose();
    }

    private static void speak(String language) throws Exception {
        on(() -> {
            MC.options.languageCode = language;
            MC.getLanguageManager().setSelected(language);
            return MC.reloadResourcePacks();
        }).get(3, TimeUnit.MINUTES);
        until(() -> MC.getOverlay() == null);
    }

    private static void size(int width, int height, int scale) throws Exception {
        on(() -> {
            GLFW.glfwSetWindowSize(MC.getWindow().getWindow(), width, height);
            MC.options.guiScale().set(scale);
            return null;
        });
        until(() -> MC.getWindow().getWidth() == width && MC.getWindow().getHeight() == height);
        on(() -> { MC.resizeDisplay(); return null; });
        frames(3);
    }

    private static void save(String name, int x, int y, int width, int height, Rect2i... holes) throws Exception {
        on(() -> { MC.getToasts().clear(); return null; }); // Somebody may just have earned an advancement.
        frames(2);
        on(() -> {
            Path file = ClientSmoke.screenshots.resolve(name + ".png");
            Files.createDirectories(file.getParent());
            try (var whole = Screenshot.takeScreenshot(MC.getMainRenderTarget()); var part = new NativeImage(width, height, false)) {
                whole.copyRect(part, x, y, 0, 0, width, height, false, false);
                for (var hole : holes) part.fillRect(hole.getX(), hole.getY(), hole.getWidth(), hole.getHeight(), 0);
                part.writeToFile(file);
            }
            return null;
        });
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) { frames++; }
    private static void frames(int count) throws Exception {
        int until = frames + count;
        until(() -> frames >= until);
    }

    private static <T> T on(Callable<T> task) throws Exception {
        return MC.submit(() -> {
            try {
                return task.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).get(2, TimeUnit.MINUTES);
    }
    private static <T> T server(Callable<T> task) throws Exception {
        return MC.getSingleplayerServer().submit(() -> {
            try {
                return task.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).get(2, TimeUnit.MINUTES);
    }
    private static void until(BooleanSupplier done) throws Exception {
        for (long end = System.nanoTime() + TimeUnit.MINUTES.toNanos(2); !on(done::getAsBoolean); Thread.sleep(20)) {
            if (System.nanoTime() > end) throw new IllegalStateException("Timed out");
        }
    }

    private GuideShots() {}
}
