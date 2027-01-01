package dev.appliedworkshops;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.CoreMenu.Tab;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Opt-in, disposable integrated-server test. Never selects or reopens a save. */
@EventBusSubscriber(modid = AppliedWorkshops.ID, value = Dist.CLIENT)
public final class ClientSmoke {
    private enum Step { TITLE, JOIN, PLACE, OPEN, CREATE, PARTS, PATTERN, DRAG, STALE, RESTORE, SUPPLY, WHEEL, BACK,
        VIEW, CAPTURE, SCRIPT, CYCLED, TURNED, FLUIDS, MIXED, CONTENTS, COPY, COPIED, OUT, STORED, MANY, SHIFT, GONE, BACK_IN, HANDED, RETURNED, LEAVE, AWAY, MATCH, LOOK,
        SECOND, FRESH, RECOVERED, DONE }
    // More folders than the list shows at once, so the screenshots include a scrolled folder column.
    // The first one is never named: it has to show up as its first machine instead.
    private static final String[] NAMES = {"", "粉碎", "富集", "压缩", "提纯", "化学", "灌注", "充能", "压印", "研磨", "精密装配"};
    private static final Tab[] VIEWS = {Tab.PATTERNS, Tab.FACES, Tab.SUPPLIES, Tab.UPGRADES, Tab.RECOVERY};
    private static final int CARD = CoreMenu.PLAYER_SLOTS, PROVIDERS = 6;
    /** One more than there are places for in the three rows of a new core, as the last of them stays free. */
    static final int MACHINES = 27;
    private static final String WORLD = "aw-smoke-" + UUID.randomUUID();
    private static Step step = Boolean.getBoolean("appliedworkshops.clientSmoke") ? Step.TITLE : Step.DONE;
    private static long deadline, originalRevision;
    private static String shot;
    static Path screenshots;
    private static Path world;
    static CompletableFuture<BlockPos> placement;
    private static CompletableFuture<BlockPos> second;
    private static int created = 1, viewIndex, frames, lookedAt;
    private static UUID workshop, hauled;
    private static volatile BlockPos refusalProbe;
    private static final Deque<Act> script = new ArrayDeque<>();
    private static Step afterwards;
    private static long waiting;

    // Ponder comes with Productive Metalworks and looks for its services on whichever worker gets its setup event. One of those
    // cannot see into mods, and the game then hangs instead of starting. Here, during mod construction, they are always found.
    static {
        try {
            if (ModList.get().isLoaded("ponder")) Class.forName("net.createmod.catnip.platform.CatnipServices");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One click, key press or check, done on a frame that already shows the one before it. Without a condition it is a picture. */
    record Act(String what, BooleanSupplier ready, Runnable act) {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) throws IOException {
        if (step == Step.DONE) return;
        var mc = Minecraft.getInstance();
        if (deadline == 0) deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
        if (System.nanoTime() > deadline) {
            throw new IllegalStateException("Client smoke timeout: " + step + " screen=" + mc.screen
                    + " created=" + created + " view=" + viewIndex);
        }
        if (mc.getOverlay() != null) return;
        switch (step) {
            case TITLE -> {
                if (!(mc.screen instanceof TitleScreen title)) return;
                step = Step.JOIN; // World loading can pump the client event loop.
                enter(mc, title);
            }
            case JOIN -> {
                if (mc.player == null || mc.screen != null || mc.player.tickCount < 20) return;
                var server = mc.getSingleplayerServer();
                if (server == null || server.isPublished() || !server.getWorldPath(LevelResource.ROOT).toRealPath().equals(world)) {
                    throw new IllegalStateException("Not the private smoke world");
                }
                var playerId = mc.player.getUUID();
                placement = server.submit(() -> {
                    var owner = server.getPlayerList().getPlayer(playerId);
                    var level = owner.serverLevel();
                    var pos = owner.blockPosition().east(2);
                    otherRooms(owner);
                    placeCore(owner, pos);
                    if (!level.isEmptyBlock(pos.above()) || !level.setBlockAndUpdate(pos.above(), Blocks.FURNACE.defaultBlockState())) {
                        throw new IllegalStateException("Cannot place furnace");
                    }
                    level.setBlockAndUpdate(pos.east(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                    // The network stores wheat and swords, and nothing else.
                    level.setBlockAndUpdate(pos.north(), AEBlocks.DRIVE.block().defaultBlockState());
                    var cell = AEItems.ITEM_CELL_1K.stack();
                    AEItems.ITEM_CELL_1K.asItem().getConfigInventory(cell).addFilter(Items.WHEAT);
                    var swords = AEItems.ITEM_CELL_1K.stack();
                    AEItems.ITEM_CELL_1K.asItem().getConfigInventory(swords).addFilter(Items.IRON_SWORD);
                    AEItems.ITEM_CELL_1K.asItem().getUpgrades(swords).addItems(AEItems.FUZZY_CARD.stack());
                    var drive = ((appeng.blockentity.storage.DriveBlockEntity) level.getBlockEntity(pos.north())).getInternalInventory();
                    drive.setItemDirect(0, cell);
                    drive.setItemDirect(1, swords);
                    var inv = owner.getInventory();
                    inv.setItem(9, PatternDetailsHelper.encodeProcessingPattern(
                            List.of(new GenericStack(AEItemKey.of(Items.RAW_IRON), 1)),
                            List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1))));
                    inv.setItem(10, new ItemStack(Items.COAL));
                    inv.setItem(11, AEBlocks.PATTERN_PROVIDER.stack(PROVIDERS));
                    inv.setItem(12, AEParts.EXPORT_BUS.stack());
                    inv.setItem(13, AEItems.CRAFTING_CARD.stack());
                    inv.setItem(14, AEItems.SPATIAL_16_CELL_COMPONENT.stack());
                    inv.setItem(9 + ClientSmokeSettings.WHEAT, new ItemStack(Items.WHEAT, 3));
                    inv.setItem(9 + ClientSmokeSettings.WATER, new ItemStack(Items.WATER_BUCKET));
                    inv.setItem(9 + ClientSmokeSettings.GOLD, new ItemStack(Items.GOLD_INGOT, 5));
                    inv.setItem(9 + ClientSmokeSettings.PATTERN, inv.getItem(9).copy());
                    inv.setItem(9 + ClientSmokeSettings.FURNACES, new ItemStack(Items.FURNACE, 2));
                    inv.setItem(9 + ClientSmokeSettings.BED, new ItemStack(Items.RED_BED));
                    inv.setItem(9 + ClientSmokeSettings.FUZZY, AEItems.FUZZY_CARD.stack());
                    inv.setItem(9 + ClientSmokeSettings.SWORD, ClientSmokeSettings.worn(20));
                    return pos;
                });
                step = Step.PLACE;
            }
            case PLACE -> {
                if (!placement.isDone()) return;
                var pos = placement.join();
                if (!(mc.level.getBlockEntity(pos) instanceof CoreBlockEntity)) return;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(pos), Direction.WEST, pos, false));
                step = Step.OPEN;
            }
            case SECOND -> {
                if (!second.isDone() || !(mc.level.getBlockEntity(second.join()) instanceof CoreBlockEntity)) return;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(second.join()), Direction.WEST, second.join(), false));
                step = Step.FRESH;
            }
            case OPEN, CREATE, PARTS, PATTERN, DRAG, STALE, RESTORE, SUPPLY, WHEEL, BACK, VIEW, CYCLED, TURNED, FLUIDS, MIXED, CONTENTS, COPY, COPIED, OUT, STORED, MANY, SHIFT, GONE, BACK_IN, HANDED, RETURNED, LEAVE, AWAY, MATCH,
                    FRESH, RECOVERED -> {
                if (!(mc.screen instanceof CoreScreen screen)) return;
                var menu = screen.getMenu();
                if (menu.error != null && step != Step.STALE) throw new IllegalStateException(menu.error.getString());
                if (!menu.view.isEmpty() && menu.view == screen.data) advance(mc, screen, menu); // Once it is on the screen, with the rows it takes.
            }
            default -> { }
        }
    }

    private static void advance(Minecraft mc, CoreScreen screen, CoreMenu menu) {
        var data = menu.view;
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        var folders = data.getList("workshops", Tag.TAG_COMPOUND);
        var machines = data.getList("machines", Tag.TAG_COMPOUND);
        var first = entries.getCompound(0);
        var tab = Tab.valueOf(data.getString("tab"));
        var chosen = data.getCompound("selected");
        int left = screen.getGuiLeft(), top = screen.getGuiTop();
        switch (step) {
            case OPEN, CREATE -> {
                if (data.getInt("total") != created || folders.size() != created) return;
                // A new core brings its first workshop along; every further one opens on its pattern tab as well.
                if (tab != Tab.PATTERNS || !chosen.getString("name").equals(NAMES[created - 1])) {
                    throw new IllegalStateException("Unexpected selection after creating " + created);
                }
                if (step == Step.OPEN) {
                    play(ClientSmokeSettings.lesson(screen), Step.CREATE);
                    return;
                }
                if (created < NAMES.length) {
                    menu.send("create", CoreMenu.NONE, 0, 0, NAMES[created++]);
                    step = Step.CREATE;
                    return;
                }
                workshop = folders.getCompound(0).getUUID("id");
                // Providers go in by shift-clicking the stack in the inventory, one row per click.
                menu.open(Tab.PATTERNS, workshop, 0);
                for (int i = 0; i < PROVIDERS; i++) quick(mc, menu, 2);
                menu.send("bus", workshop, 0, 1, "");
                menu.send("upgrade", CoreMenu.NONE, 1, 1, "");
                menu.send("upload", workshop, 0, 0, "");
                // The crafting card goes into the bus with a real shift-click, from this page as well.
                if (menu.slots.size() != CARD + (ModList.get().isLoaded("appflux") ? 3 : 2)) {
                    throw new IllegalStateException("Unexpected card slots: " + menu.slots.size());
                }
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 4, 0, ClickType.QUICK_MOVE, mc.player);
                menu.open(Tab.PATTERNS, workshop, 0);
                step = Step.PARTS;
            }
            case PARTS -> {
                if (tab != Tab.PATTERNS || !workshop.equals(chosen.getUUID("id")) || chosen.getInt("rows") != PROVIDERS
                        || data.getInt("used") != 1) return;
                for (int slot = 2; slot <= 5; slot++) {
                    if (menu.getSlot(slot).hasItem()) return; // Slot sync trails the view; a part never debited times out.
                }
                if (entries.size() != screen.rows.patterns() * 9 || data.getInt("last") != PROVIDERS - screen.rows.patterns()
                        || !menu.getSlot(0).hasItem() || !menu.getSlot(CARD).getItem().is(AEItems.CRAFTING_CARD.asItem())
                        || menu.getSlot(CARD).getItem().getCount() != 1) {
                    throw new IllegalStateException("Missing providers, card or encoded pattern");
                }
                quick(mc, menu, 0);
                step = Step.PATTERN;
            }
            case PATTERN -> {
                if (!first.contains("icon") || !menu.getCarried().isEmpty() || menu.getSlot(0).hasItem()) return;
                originalRevision = data.getLong("revision");
                menu.send("drag_pattern", workshop, 0, 1, Long.toString(originalRevision));
                step = Step.DRAG;
            }
            case DRAG -> {
                if (data.getLong("revision") == originalRevision) return;
                checkMoved(screen, entries, 1);
                // A second editor could have changed the page after a drag started. Try a stale
                // move with otherwise valid slots, then require that the same move works when fresh.
                menu.send("drag_pattern", workshop, 1, 0, Long.toString(originalRevision));
                step = Step.STALE;
            }
            case STALE -> {
                if (menu.error == null) return;
                if (!menu.error.equals(AppliedWorkshops.message("changed"))) throw new IllegalStateException(menu.error.getString());
                checkMoved(screen, entries, 1);
                menu.error = null;
                menu.errorUntil = 0; // Do not obscure the screenshots with the expected error banner.
                menu.send("drag_pattern", workshop, 1, 0, Long.toString(data.getLong("revision")));
                step = Step.RESTORE;
            }
            case RESTORE -> {
                if (!first.contains("icon")) return;
                checkMoved(screen, entries, 0);
                menu.open(Tab.SUPPLIES, workshop, 0);
                play(ClientSmokeSettings.supplies(screen), Step.SUPPLY);
            }
            case SUPPLY -> {
                menu.open(Tab.PATTERNS, workshop, 0);
                step = Step.WHEEL;
            }
            case WHEEL -> { /* Wait for a frame with the new tab before sending wheel input. */ }
            case BACK -> {
                if (data.getInt("page") == 0) return;
                if (data.getInt("page") != 1 || entries.size() != screen.rows.patterns() * 9 || first.contains("icon")) {
                    throw new IllegalStateException("Wheel did not scroll by one row");
                }
                screen.mouseScrolled(left + 20, top + 60, 0, 1);
                openView(menu);
            }
            case VIEW -> {
                if (tab != VIEWS[viewIndex] || data.getInt("page") != 0) return;
                if (tab == Tab.PATTERNS && !machines.getCompound(0).contains("refused")) {
                    refusalProbe = placement.join();
                    return;
                }
                checkView(mc, tab, data);
                if (tab == Tab.PATTERNS && !AEItemKey.of(Items.RAW_IRON).equals(AEKey.fromTagGeneric(
                        mc.level.registryAccess(), machines.getCompound(0).getCompound("refused")))) {
                    throw new IllegalStateException("Refusal not shown: " + machines);
                }
                capture(tab.name());
            }
            case CYCLED -> {
                // One real left click on the right side: O -> I/O, nothing else changes.
                if (data.getIntArray("faces")[3] != 67) return;
                point(mc, left + 103, top + 115); // The back, which the model has to turn round to show.
                capture("FACES_BACK", 40);
            }
            case TURNED -> {
                if (screen.preview.centre(1) == null) throw new IllegalStateException("Model did not show the back");
                point(mc, left + 153, top + 90);
                screen.mouseClicked(left + 153, top + 90, 1); // Right click steps back to O.
                screen.mouseReleased(left + 153, top + 90, 1);
                screen.mouseClicked(left + 140, top + 42, 0);
                screen.mouseReleased(left + 140, top + 42, 0);
                step = Step.FLUIDS;
            }
            case FLUIDS -> {
                if (data.getIntArray("faces")[3] != 66) return;
                point(mc, left + 40, top + 225 + screen.down());
                capture("FACES_FLUID", 40);
            }
            case MIXED -> {
                if (tab != Tab.FACES || data.getInt("last") < 1 || data.getInt("page") != data.getInt("last")) return;
                if (!data.contains("state") || data.getIntArray("open").length != 6) {
                    throw new IllegalStateException("No live preview for the second machine type");
                }
                point(mc, left + 215, top + 90); // On the model itself, so the net has to light up.
                capture("FACES_SWITCH"); // Resource tabs only take clicks once this page has been drawn.
            }
            case CONTENTS -> {
                if (tab != Tab.PATTERNS || machines.size() != 2) return;
                first = machines.getCompound(0);
                if (first.getList("upgrades", Tag.TAG_COMPOUND).size() != 1 || first.getList("stored", Tag.TAG_COMPOUND).size() != 1) {
                    throw new IllegalStateException("Inscriber contents missing: " + first);
                }
                point(mc, left + cellX(0), top + cellY(0));
                capture("CONTENTS", 10);
            }
            case COPY -> {
                // One inscriber and its three cards arrive in the inventory; the button has to notice by itself.
                first = machines.getCompound(0);
                if (!first.getUUID("id").equals(screen.picked)) throw new IllegalStateException("Click did not pick the machine");
                var needs = first.getList("copy", Tag.TAG_COMPOUND);
                if (needs.size() != 2 || needs.getCompound(1).getInt("need") != 3) throw new IllegalStateException("No copy offer: " + first);
                if (needs.getCompound(1).getInt("have") < 3) return;
                point(mc, left + CoreScreen.PLUS + 8, top + CoreScreen.BAR + 9);
                capture("COPY", 10);
            }
            case COPIED -> {
                if (machines.size() != 3) return;
                first = machines.getCompound(0);
                if (machines.getCompound(2).getList("upgrades", Tag.TAG_COMPOUND).getCompound(0).getLong("amount") != 3
                        || !machines.getCompound(2).getList("stored", Tag.TAG_COMPOUND).isEmpty()) {
                    throw new IllegalStateException("Copy is not the paid machine alone: " + machines.getCompound(2));
                }
                if (first.getList("copy", Tag.TAG_COMPOUND).getCompound(0).getInt("have") != 0) return;
                capture("COPIED", 10); // Same place, now short of everything.
            }
            case OUT -> {
                // The picked machine really went back above the core; the store button already shows it.
                if (machines.size() != 2 || data.getInt("above") == 0 || screen.picked != null) return;
                point(mc, left + cellX(2), top + cellY(2));
                capture("OUT", 10);
            }
            case STORED -> {
                if (machines.size() != 3 || data.contains("above") || screen.picked == null) return;
                if (!machines.getCompound(2).getUUID("id").equals(screen.picked)) {
                    throw new IllegalStateException("The machine just stored should be picked");
                }
                fill(mc, chosen.getUUID("id"));
                step = Step.MANY;
            }
            case MANY -> {
                if (chosen.getInt("machines") != MACHINES) return;
                if (screen.rows.last(MACHINES) != 1 || machines.size() != screen.rows.end(0, MACHINES) || machines.size() >= MACHINES) {
                    throw new IllegalStateException("The machines are not a window: " + data);
                }
                if (machines.getCompound(2).getInt("power") <= 0 || machines.getCompound(3).contains("power")) {
                    throw new IllegalStateException("Only powered machines have a charge: " + machines);
                }
                point(mc, left + 99, top + CoreScreen.PY + 10 + screen.below());
                capture("MANY", 10);
            }
            case SHIFT -> {
                if (!net.minecraft.client.gui.screens.Screen.hasShiftDown()) return;
                click(screen, cellX(1), cellY(1));
                shift(mc, false);
                step = Step.GONE;
            }
            case GONE -> {
                int slot = ClientSmokeSettings.find(menu, AEBlocks.INSCRIBER.asItem()); // Slot sync trails the view.
                if (!menu.settled() || chosen.getInt("machines") != MACHINES - 1 || slot < 0 || net.minecraft.client.gui.screens.Screen.hasShiftDown()) return;
                if (data.contains("above")) throw new IllegalStateException("It should be in the bag, and not above the core: " + data);
                play(ClientSmokeSettings.bag(screen, slot), Step.BACK_IN);
            }
            case BACK_IN -> {
                // Once the screen has turned to the new one, or the pointer would still be on another.
                if (chosen.getInt("machines") != MACHINES || data.contains("above") || !machines.getCompound(machines.size() - 1).getUUID("id").equals(screen.picked)) return;
                hauled = machines.getCompound(machines.size() - 1).getUUID("id");
                screen.mouseClicked(left + cellX(machines.size() - 1), top + cellY(machines.size() - 1), 0);
                point(mc, left + 40, top + 64); // On its way to the third workshop.
                capture("HAUL", 10);
            }
            case HANDED -> {
                if (chosen.getInt("machines") != MACHINES - 1 || folders.getCompound(2).getInt("machines") != 1) return;
                menu.send("adopt", chosen.getUUID("id"), 0, 0, hauled.toString());
                step = Step.RETURNED;
            }
            case RETURNED -> {
                if (chosen.getInt("machines") != MACHINES || folders.getCompound(2).getInt("machines") != 0) return;
                play(ClientSmokeSettings.window(screen), Step.LEAVE);
                play(ClientSmokeSettings.limits(screen, chosen.getUUID("id")), Step.LEAVE);
                play(ClientSmokeSettings.install(screen, folders.getCompound(NAMES.length - 1).getUUID("id")), Step.LEAVE);
            }
            case LEAVE -> {
                menu.open(Tab.FACES, folders.getCompound(NAMES.length - 1).getUUID("id"), 0);
                step = Step.AWAY;
            }
            case AWAY -> {
                // From another workshop and another tab, so the search has to lead to what it finds.
                if (tab != Tab.FACES || workshop.equals(chosen.getUUID("id"))) return;
                play(ClientSmokeSettings.find(screen), Step.MATCH);
            }
            case MATCH -> {
                if (tab != Tab.PATTERNS || !workshop.equals(chosen.getUUID("id"))) return;
                checkView(mc, Tab.PATTERNS, data);
                capture("MATCH");
            }
            case FRESH -> play(ClientSmokeSettings.recover(screen), Step.RECOVERED);
            case RECOVERED -> {
                step = Step.DONE;
                mc.player.closeContainer();
                SurgeSmoke.start(mc, placement.join(), screenshots); // Ends the game once it has its own pictures.
            }
            default -> throw new IllegalStateException("Unexpected menu step " + step);
        }
    }

    private static void capture(String name) { capture(name, 3); }
    private static void capture(String name, int wait) {
        shot = name;
        frames = -wait;
        step = Step.CAPTURE;
    }

    private static void play(List<Act> acts, Step then) {
        script.addAll(acts);
        afterwards = then;
        frames = 0;
        waiting = System.nanoTime();
        step = Step.SCRIPT;
    }

    private static void play(Minecraft mc, CoreMenu menu) throws IOException {
        var next = script.peek();
        boolean picture = next.ready() == null;
        if (++frames < (picture ? 4 : 2)) return;
        if (picture) save(mc, next.what());
        else if (menu.settled() && next.ready().getAsBoolean()) next.act().run(); // Some of it is on the screen before the server has done it.
        else if (System.nanoTime() - waiting < TimeUnit.SECONDS.toNanos(20)) return;
        else throw new IllegalStateException("Stuck at " + next.what() + ", " + menu.error + ", " + menu.view);
        script.remove();
        frames = 0;
        waiting = System.nanoTime();
        if (script.isEmpty()) step = afterwards;
    }

    private static void save(Minecraft mc, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(screenshots.resolve(name + ".png"));
        }
    }

    /** As if the window had another size, with whatever is open in it. Not in the middle of a frame. */
    static void scale(Minecraft mc, int scale) {
        mc.options.guiScale().set(scale);
        mc.tell(mc::resizeDisplay);
    }

    /** Only the texts, not a whole resource reload. */
    static void language(Minecraft mc, String code) {
        mc.getLanguageManager().setSelected(code);
        mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
    }

    private static void checkMoved(CoreScreen screen, net.minecraft.nbt.ListTag entries, int expected) {
        if (!screen.getMenu().getCarried().isEmpty() || entries.size() != screen.rows.patterns() * 9) throw new IllegalStateException("Unexpected drag state");
        for (int i = 0; i < entries.size(); i++) {
            if (entries.getCompound(i).contains("icon") != (i == expected)) {
                throw new IllegalStateException("Expected precisely one pattern at " + expected);
            }
        }
    }

    /** Use the item stack, not BlockItem.place: NeoForge must capture and commit the placement. */
    private static CoreBlockEntity placeCore(ServerPlayer owner, BlockPos pos) {
        var hand = InteractionHand.MAIN_HAND;
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        owner.setItemInHand(hand, new ItemStack(AppliedWorkshops.CORE.get()));
        if (!owner.level().isEmptyBlock(pos) || !owner.getMainHandItem().useOn(new UseOnContext(owner, hand, hit)).consumesAction()
                || !(owner.level().getBlockEntity(pos) instanceof CoreBlockEntity placed) || placed.room() == null || !placed.room().owner.equals(owner.getUUID())) {
            throw new IllegalStateException("BlockItem placement did not bind the owner");
        }
        owner.setItemInHand(hand, ItemStack.EMPTY);
        return placed;
    }

    /** For the recovery page: two lost rooms with machines, one whose core still stands, and one that was never used. */
    private static void otherRooms(ServerPlayer owner) {
        var machines = List.of(List.of(Blocks.BLAST_FURNACE, AEBlocks.INSCRIBER.block(), AEBlocks.CHARGER.block(), Blocks.SMOKER),
                List.of(Blocks.SMOKER), List.of(Blocks.FURNACE, Blocks.FURNACE), List.<Block>of());
        for (int i = 0; i < machines.size(); i++) {
            var core = placeCore(owner, owner.blockPosition().offset(-2, 0, 2 * i - 3));
            for (var block : machines.get(i)) {
                owner.level().setBlockAndUpdate(core.getBlockPos().above(), block.defaultBlockState());
                var error = MachineMover.upload(core, core.room().workshops.getFirst(), owner);
                if (error != null) throw new IllegalStateException(error.getString());
            }
            if (i == 1) core.room().name = "Old mine";
            if (i != 2) owner.level().destroyBlock(core.getBlockPos(), false);
        }
    }

    static void pickup(Minecraft mc, CoreMenu menu, int slot) {
        mc.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.PICKUP, mc.player);
    }

    private static void quick(Minecraft mc, CoreMenu menu, int slot) {
        mc.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.QUICK_MOVE, mc.player);
    }

    /** Hovering without a focused window: GLFW ignores cursor moves there, so set the game's own position. */
    static void point(Minecraft mc, double x, double y) {
        try {
            double scale = mc.getWindow().getGuiScale();
            for (String name : new String[] {"xpos", "ypos"}) {
                var field = net.minecraft.client.MouseHandler.class.getDeclaredField(name);
                field.setAccessible(true);
                field.setDouble(mc.mouseHandler, (name.equals("xpos") ? x : y) * scale + 1);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A second workshop with two machine types, for the preview's type switcher. */
    private static void uploadMixed(Minecraft mc, UUID target) {
        var server = mc.getSingleplayerServer();
        var pos = placement.join();
        var playerId = mc.player.getUUID();
        var mek = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mekanism", "chemical_infuser");
        var blocks = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var second = blocks.containsKey(mek) ? blocks.get(mek) : Blocks.SMOKER;
        server.submit(() -> {
            var owner = server.getPlayerList().getPlayer(playerId);
            var core = (CoreBlockEntity) owner.serverLevel().getBlockEntity(pos);
            var line = core.room().workshops.stream().filter(w -> w.id.equals(target)).findFirst().orElseThrow();
            for (var block : List.of(AEBlocks.INSCRIBER.block(), second)) {
                owner.serverLevel().setBlockAndUpdate(pos.above(), block.defaultBlockState());
                // Mekanism keeps its factory side settings on the item, not on the bare block.
                owner.serverLevel().getBlockEntity(pos.above()).applyComponentsFromItemStack(new ItemStack(block));
                if (owner.serverLevel().getBlockEntity(pos.above()) instanceof appeng.blockentity.misc.InscriberBlockEntity press) {
                    press.getUpgrades().addItems(AEItems.SPEED_CARD.stack(3));
                    press.getInternalInventory().setItemDirect(0, AEItems.SILICON_PRESS.stack());
                }
                core.room().energy += 10_000; // Fills the inscriber, only part of the infuser.
                var error = MachineMover.upload(core, line, owner);
                if (error != null) throw new IllegalStateException(error.getString());
            }
        }).join();
    }

    /** More machines than the page has got room for. */
    private static void fill(Minecraft mc, UUID target) {
        var server = mc.getSingleplayerServer();
        var pos = placement.join();
        var playerId = mc.player.getUUID();
        server.submit(() -> {
            var owner = server.getPlayerList().getPlayer(playerId);
            var core = (CoreBlockEntity) owner.serverLevel().getBlockEntity(pos);
            var line = core.room().workshops.stream().filter(w -> w.id.equals(target)).findFirst().orElseThrow();
            core.room().upgrades.get(1).setCount(2);
            for (int i = line.machines.size(); i < MACHINES; i++) {
                owner.serverLevel().setBlockAndUpdate(pos.above(), Blocks.BLAST_FURNACE.defaultBlockState());
                var error = MachineMover.upload(core, line, owner);
                if (error != null) throw new IllegalStateException(error.getString());
            }
        }).join();
    }

    /** Shift through the window system, because the game asks GLFW for the key rather than listening for it. */
    static void shift(Minecraft mc, boolean down) {
        long display = org.lwjgl.glfw.GLFWNativeX11.glfwGetX11Display();
        long window = org.lwjgl.glfw.GLFWNativeX11.glfwGetX11Window(mc.getWindow().getWindow());
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var event = org.lwjgl.system.linux.XEvent.calloc(stack);
            event.xkey().type(down ? org.lwjgl.system.linux.X11.KeyPress : org.lwjgl.system.linux.X11.KeyRelease)
                    .display(display).window(window).time(down ? 1 : 2).keycode(50).same_screen(true);
            org.lwjgl.system.linux.X11.XSendEvent(display, window, false, 0, event);
        }
    }

    /** Where a machine is drawn, by its place among those in view. */
    static int cellX(int index) { return CoreScreen.RX + 9 + index % 9 * 18; }
    static int cellY(int index) { return CoreScreen.MY + 9 + index / 9 * 18; }

    static void click(CoreScreen screen, int x, int y) {
        screen.mouseClicked(screen.getGuiLeft() + x, screen.getGuiTop() + y, 0);
        screen.mouseReleased(screen.getGuiLeft() + x, screen.getGuiTop() + y, 0);
    }

    private static void checkView(Minecraft mc, Tab tab, CompoundTag data) {
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        var folders = data.getList("workshops", Tag.TAG_COMPOUND);
        var machines = data.getList("machines", Tag.TAG_COMPOUND);
        var first = entries.getCompound(0);
        var folder = folders.getCompound(0);
        var regs = mc.level.registryAccess();
        // Every page carries the whole folder list and keeps the same workshop selected.
        if (!workshop.equals(data.getCompound("selected").getUUID("id")) || folders.size() != NAMES.length
                || !folder.getUUID("id").equals(workshop) || !folder.getString("name").isEmpty() || folder.getInt("machines") != 1
                || folder.getInt("rows") != PROVIDERS || !ItemStack.parseOptional(regs, folder.getCompound("icon")).is(Items.FURNACE)) {
            throw new IllegalStateException("Wrong folder list or selection " + data);
        }
        boolean valid = switch (tab) {
            case PATTERNS -> entries.size() == ((CoreScreen) mc.screen).rows.patterns() * 9 && PatternDetailsHelper.decodePattern(
                    ItemStack.parseOptional(regs, first.getCompound("icon")), mc.level) != null
                    && machines.size() == 1 && ItemStack.parseOptional(regs, machines.getCompound(0).getCompound("icon")).is(Items.FURNACE)
                    && mc.level.isEmptyBlock(placement.join().above());
            case FACES -> data.getIntArray("faces").length == 6 && data.getIntArray("sides").length == 6
                    && data.getCompound("state").getString("Name").equals("minecraft:furnace")
                    && java.util.Arrays.equals(data.getIntArray("open"), new int[] {3, 3, 3, 3, 3, 3});
            case SUPPLIES -> data.getBoolean("bus") && data.getBoolean("crafts") && first.getBoolean("craft")
                    && first.getLong("amount") == 16 && AEItemKey.of(Items.COAL).equals(AEKey.fromTagGeneric(regs, first.getCompound("key")));
            case UPGRADES -> data.getIntArray("counts")[1] == 1;
            case RECOVERY -> entries.size() == 3 && !data.getBoolean("blank") && first.getInt("machines") == 4 && first.getIntArray("icons").length == 3
                    && first.contains("location") && !first.getBoolean("standing") && entries.getCompound(2).getBoolean("standing");
            default -> false;
        };
        if (!valid) throw new IllegalStateException("Unexpected smoke snapshot " + data);
    }

    /** A fresh flat creative world, the only one this process ever opens. */
    static void enter(Minecraft mc, TitleScreen title) throws IOException {
        prepare(mc);
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                true, new GameRules(), WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(42L, false, false),
                regs -> regs.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(), title);
    }

    private static void prepare(Minecraft mc) throws IOException {
        var dir = mc.gameDirectory.toPath().toRealPath();
        var root = dir.getParent().getParent();
        if (!dir.equals(root.resolve("build/client-smoke")) || !dir.equals(Path.of("").toRealPath())
                || !Files.isRegularFile(root.resolve("src/clienttest/java/dev/appliedworkshops/ClientSmoke.java"))
                || !Files.getPosixFilePermissions(dir).equals(PosixFilePermissions.fromString("rwx------"))
                || !"1".equals(System.getenv("LIBGL_ALWAYS_SOFTWARE"))
                || !"llvmpipe".equals(System.getenv("GALLIUM_DRIVER"))) {
            throw new IllegalStateException("Use private build/client-smoke (0700) and software rendering");
        }
        var saves = mc.getLevelSource().getBaseDir().toRealPath();
        if (!saves.equals(dir.resolve("saves"))) throw new IllegalStateException("Unexpected saves path");
        world = Files.createDirectory(saves.resolve(WORLD));
        var output = Files.createDirectories(dir.resolve("screenshots"));
        if (!output.toRealPath().equals(output)) throw new IllegalStateException("Unexpected screenshot path");
        screenshots = Files.createDirectory(output.resolve(WORLD));
        mc.options.pauseOnLostFocus = false;
        LogUtils.getLogger().info("AW_CLIENT_SMOKE_START {}", WORLD);
    }

    // Keep trying an actual handoff with the input face closed until the client has captured the failure.
    @SubscribeEvent
    public static void tryClosedFace(ServerTickEvent.Post event) {
        var pos = refusalProbe;
        if (pos == null || !(event.getServer().overworld().getBlockEntity(pos) instanceof CoreBlockEntity core)) return;
        var line = core.room().workshops.getFirst();
        if (!line.online) return;
        line.faces[4] &= ~1;
        var raw = new KeyCounter();
        raw.add(AEItemKey.of(Items.RAW_IRON), 1);
        var pattern = PatternDetailsHelper.decodePattern(line.patterns.getFirst(), core.getLevel());
        if (Routing.push(core, line, pattern, new KeyCounter[]{raw})) throw new IllegalStateException("Closed input accepted");
    }

    private static void openView(CoreMenu menu) {
        menu.open(VIEWS[viewIndex], workshop, 0);
        step = Step.VIEW;
    }

    @SubscribeEvent
    public static void rendered(RenderFrameEvent.Post event) throws IOException {
        AreaSmoke.framed();
        var mc = Minecraft.getInstance();
        if (step == Step.WHEEL && mc.getOverlay() == null && mc.screen instanceof CoreScreen screen) {
            var menu = screen.getMenu();
            if (!menu.view.getString("tab").equals(Tab.PATTERNS.name()) || menu.view.getInt("page") != 0
                    || !menu.getCarried().isEmpty()) return;
            int left = screen.getGuiLeft(), top = screen.getGuiTop();
            if (!screen.mouseScrolled(left + 20, top + 60, 0, -1) || !screen.mouseScrolled(left + 150, top + CoreScreen.PROVIDERS + 6 + screen.below(), 0, -1)) {
                throw new IllegalStateException("Wheel was not handled");
            }
            step = Step.BACK;
            return;
        }
        if (step == Step.LOOK && mc.screen == null) {
            look(mc);
            return;
        }
        if (step == Step.SCRIPT && mc.getOverlay() == null && mc.screen instanceof CoreScreen screen) {
            play(mc, screen.getMenu());
            return;
        }
        if (step != Step.CAPTURE) return;
        if (mc.getOverlay() != null || !(mc.screen instanceof CoreScreen screen) || ++frames < 0) return;
        save(mc, shot);
        var menu = screen.getMenu();
        int left = screen.getGuiLeft(), top = screen.getGuiTop();
        if (shot.equals("PATTERNS")) {
            refusalProbe = null;
            menu.send("face", workshop, 4, 1, "");
        }
        if (shot.equals("FACES")) {
            // The right side in the net, through the real mouse path; then the pointer rests on the back.
            screen.mouseClicked(left + 153, top + 90, 0);
            screen.mouseReleased(left + 153, top + 90, 0);
            step = Step.CYCLED;
            return;
        }
        if (shot.equals("FACES_BACK")) {
            step = Step.TURNED;
            return;
        }
        if (shot.equals("FACES_SWITCH")) {
            int x = left + (ModList.get().isLoaded("appmek") ? 175 : 100); // Chemicals, else items.
            screen.mouseClicked(x, top + 42, 0);
            screen.mouseReleased(x, top + 42, 0);
            capture("FACES_MIXED", 40);
            return;
        }
        if (shot.equals("FACES_MIXED")) {
            point(mc, left + 128, top + 65); // The top, which is set but closed on an infuser. It uses others instead.
            capture("FACES_SPARE", 40);
            return;
        }
        if (shot.equals("FACES_SPARE")) {
            menu.open(Tab.PATTERNS, menu.view.getCompound("selected").getUUID("id"), 0);
            step = Step.CONTENTS;
            return;
        }
        if (shot.equals("CONTENTS")) {
            click(screen, cellX(0), cellY(0));
            var id = mc.player.getUUID();
            var server = mc.getSingleplayerServer();
            server.execute(() -> {
                var bag = server.getPlayerList().getPlayer(id).getInventory();
                bag.add(AEBlocks.INSCRIBER.stack());
                bag.add(AEItems.SPEED_CARD.stack(3));
            });
            step = Step.COPY;
            return;
        }
        if (shot.equals("COPY")) {
            click(screen, CoreScreen.PLUS + 8, CoreScreen.BAR + 9);
            step = Step.COPIED;
            return;
        }
        if (shot.equals("COPIED")) {
            click(screen, CoreScreen.TAKE + 25, CoreScreen.BAR + 9); // Take the picked machine back.
            step = Step.OUT;
            return;
        }
        if (shot.equals("OUT")) {
            click(screen, cellX(2), cellY(2)); // Store it again, right behind the two that stayed.
            step = Step.STORED;
            return;
        }
        if (shot.equals("HAUL")) {
            screen.mouseReleased(left + 40, top + 64, 0);
            step = Step.HANDED;
            return;
        }
        if (shot.equals("MANY")) {
            shift(mc, true);
            step = Step.SHIFT;
            return;
        }
        if (shot.equals("MATCH")) {
            mc.player.closeContainer();
            mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(placement.join()));
            lookedAt = mc.player.tickCount;
            step = Step.LOOK;
        } else if (++viewIndex < VIEWS.length) {
            openView(menu);
        } else {
            UUID mixed = menu.view.getList("workshops", Tag.TAG_COMPOUND).getCompound(1).getUUID("id");
            uploadMixed(mc, mixed);
            menu.open(Tab.FACES, mixed, 1);
            step = Step.MIXED;
        }
    }

    /** The core in the world, as Jade describes it: a name, but no battery. */
    private static void look(Minecraft mc) throws IOException {
        if (mc.player.tickCount - lookedAt < 40) return;
        if (!(mc.hitResult instanceof BlockHitResult hit) || !hit.getBlockPos().equals(placement.join())) {
            throw new IllegalStateException("Not looking at the core: " + mc.hitResult);
        }
        save(mc, "LOOK");
        if (ModList.get().isLoaded("jade")) {
            try {
                var type = Class.forName("snownee.jade.impl.WailaClientRegistration");
                var shown = (CompoundTag) type.getMethod("getServerData").invoke(type.getMethod("instance").invoke(null));
                if (shown != null && shown.contains("JadeEnergyStorage")) throw new IllegalStateException("Jade shows a battery: " + shown);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        var server = mc.getSingleplayerServer();
        var id = mc.player.getUUID();
        second = server.submit(() -> {
            var owner = server.getPlayerList().getPlayer(id);
            return placeCore(owner, owner.blockPosition().south(2)).getBlockPos();
        });
        step = Step.SECOND;
    }
}
