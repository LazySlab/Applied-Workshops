package dev.appliedworkshops;

import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import dev.appliedworkshops.CoreMenu.Tab;
import guideme.internal.screen.GuideScreen;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import net.minecraft.CrashReport;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The last part of {@link ClientSmoke}: takes the selection tool through its whole round with real clicks. A plain
 * script that waits for what it has to see.
 */
final class AreaSmoke {
    private static final int BUTTONS = CoreScreen.BAR + 9;
    private static final Minecraft MC = Minecraft.getInstance();

    final BlockPos core;
    private final Path shots;

    private static final Queue<Runnable> TASKS = new ConcurrentLinkedQueue<>();

    private AreaSmoke(BlockPos core, Path shots) {
        this.core = core;
        this.shots = shots;
    }

    static void start(BlockPos core, Path shots) {
        var script = new Thread(() -> {
            var smoke = new AreaSmoke(core, shots);
            try {
                smoke.run();
                LogUtils.getLogger().info("AW_CLIENT_SMOKE_PASS {}", shots);
                MC.execute(MC::stop);
            } catch (Throwable t) {
                try {
                    smoke.shoot("AREA_FAILED");
                } catch (Exception unseen) {
                    t.addSuppressed(unseen);
                }
                var report = CrashReport.forThrowable(t, "Selection tool smoke");
                MC.execute(() -> MC.delayCrash(report)); // What a task throws is only logged.
            }
        }, "AW smoke script");
        script.setDaemon(true);
        script.start();
    }

    private void run() throws Exception {
        AdvancedSmoke.run(this);
        OrderSmoke.run(this);
        LagSmoke.run(this);
        boolean mekanism = ModList.get().isLoaded("mekanism");
        BlockPos line = core.offset(-16, 0, -4), big = core.offset(-6, 0, 12);
        server((level, player) -> {
            level.setDayTime(6000);
            // An animal in the wrong place would keep the installation from being put down.
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, level.getServer());
            level.getEntitiesOfClass(Mob.class, new AABB(core).inflate(64)).forEach(Mob::discard);
            player.getInventory().clearContent();
            ((CoreBlockEntity) level.getBlockEntity(core)).room().upgrades.set(0, AEItems.SPATIAL_2_CELL_COMPONENT.stack()); // The room is nearly full by now.
            for (int x = 0; x < 7; x++) for (int z = 0; z < 3; z++) level.setBlockAndUpdate(line.offset(x, -1, z), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
            for (int x = 1; x < 6; x += 2) {
                level.setBlockAndUpdate(line.offset(x, 0, 1), Blocks.BLAST_FURNACE.defaultBlockState().setValue(net.minecraft.world.level.block.BlastFurnaceBlock.FACING, net.minecraft.core.Direction.SOUTH));
                level.setBlockAndUpdate(line.offset(x, 1, 1), Blocks.HOPPER.defaultBlockState());
                level.setBlockAndUpdate(line.offset(x, 2, 1), Blocks.BARREL.defaultBlockState());
            }
            for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 6, 6, 6)) {
                if (casing(at, mekanism)) level.setBlockAndUpdate(big.offset(at), block(mekanism ? "mekanism:sps_casing" : "minecraft:waxed_copper_block"));
            }
            level.setBlockAndUpdate(big, Blocks.BLAST_FURNACE.defaultBlockState()); // Something with ports, in a corner of the box that the structure leaves open.
            player.getInventory().setItem(0, new ItemStack(AreaTool.ITEM.get()));
            return null;
        });
        client(() -> {
            ClientSmoke.language(MC, "zh_cn");
            MC.player.getInventory().selected = 0;
            MC.gui.getChat().clearMessages(false);
            MC.getToasts().clear();
        });

        stand(Vec3.atBottomCenterOf(line).add(4, 3, 9), line.offset(3, 1, 1));
        until("tool in hand", () -> MC.player.getMainHandItem().getItem() instanceof AreaTool);
        shoot("AREA_START");
        aim(line.offset(1, 0, 1));
        use();
        until("first box", () -> size(1, 1, 1));
        Thread.sleep(700);
        shoot("AREA_ONE");
        for (BlockPos corner : List.of(line.offset(0, -1, 2), line.offset(6, -1, 0), line.offset(5, 2, 1))) {
            aim(corner);
            use();
        }
        until("grown box", () -> size(7, 4, 3));
        Thread.sleep(500);
        both("AREA_GROWN");
        server((level, player) -> level.setBlockAndUpdate(line.offset(2, 0, 2), Blocks.BEDROCK.defaultBlockState()));
        until("bedrock noticed", () -> !frame().verdict().bad().isEmpty());
        both("AREA_BAD");
        server((level, player) -> level.setBlockAndUpdate(line.offset(2, 0, 2), Blocks.AIR.defaultBlockState()));
        until("bedrock forgotten", () -> frame().verdict().bad().isEmpty());

        // The core is about what is in his hand, and says nothing of a tool in the bag.
        client(() -> MC.player.getInventory().selected = 1);
        open();
        client(() -> { if (screen().data.contains("area")) throw new IllegalStateException("Offers what is not in his hand: " + screen().data.getCompound("area")); });
        var tool = client(() -> screen().getMenu().getSlot(27));
        hover(tool.x + 8, tool.y + 8);
        both("AREA_TIP");
        // Holding G opens the guide where it tells about this, and closing that leads back here. Curios wants the same key, and closes whatever is open.
        client(() -> {
            for (var other : MC.options.keyMappings) if (other.getName().equals("key.curios.open.desc")) other.setKey(InputConstants.UNKNOWN);
            KeyMapping.resetMapping();
            ClientSmoke.key(MC, 42, true);
        });
        until("the page about the tool", () -> MC.screen instanceof GuideScreen guide && guide.getCurrentPageId().equals(AppliedWorkshops.id("structures.md")));
        client(() -> ClientSmoke.key(MC, 42, false));
        Thread.sleep(300);
        shoot("AREA_GUIDE");
        client(() -> MC.screen.onClose());
        until("the core again", () -> MC.screen instanceof CoreScreen);
        hover(275, 100); // On the frame, where there is nothing to explain.
        both("AREA_NOT_IN_HAND");
        client(() -> {
            var screen = screen();
            screen.type();
            screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0);
            if (MC.screen != null) throw new IllegalStateException("Escape only leaves the search field");
        });
        client(() -> MC.player.getInventory().selected = 0);

        open();
        until("offer", () -> !screen().data.getCompound("area").isEmpty());
        hover(275, 100);
        both("AREA_IN_HAND");
        hover(110, BUTTONS);
        both("AREA_OFFER");
        hover(230, BUTTONS);
        shoot("AREA_OFFER_UNITS");
        int before = client(() -> screen().selected.getInt("machines"));
        client(() -> ClientSmoke.click(screen(), 230, BUTTONS));
        until("three more machines", () -> screen().selected.getInt("machines") == before + 3 && screen().data.getCompound("area").isEmpty());
        hover(20, 225 + client(() -> screen().down()));
        Thread.sleep(600);
        shoot("AREA_UNITS");
        client(() -> MC.screen.onClose()); // As Escape does it.

        stand(Vec3.atBottomCenterOf(big).add(-9, 5, -9), big.offset(3, 3, 3));
        mark(big, mekanism);
        Thread.sleep(700);
        aim(big.offset(3, 3, 3));
        shoot("AREA_WHOLE");
        server((level, player) -> {
            for (int x = -4; x < 12; x++) for (int y = 0; y < 5; y++) level.setBlockAndUpdate(big.offset(x, y, -5), Blocks.STONE_BRICKS.defaultBlockState());
            return null;
        });
        Thread.sleep(500);
        shoot("AREA_BEHIND");
        server((level, player) -> {
            for (int x = -4; x < 12; x++) for (int y = 0; y < 5; y++) level.setBlockAndUpdate(big.offset(x, y, -5), Blocks.AIR.defaultBlockState());
            return null;
        });

        open();
        until("offer", () -> !screen().data.getCompound("area").isEmpty());
        hover(150, BUTTONS);
        both("AREA_SHORT");
        server((level, player) -> {
            var room = ((CoreBlockEntity) level.getBlockEntity(core)).room();
            room.upgrades.set(1, AEItems.SPATIAL_16_CELL_COMPONENT.stack(8));
            return null;
        });
        until("more bays", () -> screen().data.getInt("capacity") > 100);
        int stored = client(() -> screen().selected.getInt("machines"));
        client(() -> ClientSmoke.click(screen(), 150, BUTTONS));
        // It has to be told where its products come out, so that is where the screen turns to.
        until("set stored", () -> screen().selected.getInt("machines") == stored + 1);
        until("box cleared", () -> frame() == null);
        until("asked where products come out", AreaSmoke::asks);
        hover(275, 100);
        both("AREA_STORED");
        row(); // It is still the picked one.
        hover(275, 100);
        both("AREA_UNSET");
        int slot = client(AreaSmoke::setAt);
        hover(ClientSmoke.cellX(slot), ClientSmoke.cellY(slot));
        both("AREA_ICON");
        // Clicked, it leads there once more.
        client(() -> ClientSmoke.click(screen(), ClientSmoke.cellX(slot), ClientSmoke.cellY(slot)));
        until("asked again", AreaSmoke::asks);
        if (SoulBoost.SOULS) server((level, player) -> ((CoreBlockEntity) level.getBlockEntity(core)).room().workshops.stream()
                .flatMap(w -> w.machines.stream()).filter(m -> m.area != null).findFirst().orElseThrow().surges = 3);
        sides();
        if (SoulBoost.SOULS) aimed();
        TimeSmoke.run(this);
        row();
        // The last thing he looks at are the fluids, and none of these pass here.
        client(() -> screen().getMenu().open(Tab.FACES, screen().selected.getUUID("id"), 0, screen().picked));
        until("the page of the set", () -> screen().data.hasUUID("setId") && screen().getMenu().model != null);
        Thread.sleep(300);
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 51, 43));
        until("looking at the fluids", () -> screen().set.kind == 1 && !screen().set.passes(SetPane.mask(1)));
        row();
        client(() -> screen().picked = null);
        client(() -> ClientSmoke.click(screen(), ClientSmoke.cellX(setAt()), ClientSmoke.cellY(setAt())));
        until("picked", () -> screen().picked != null && screen().data.getString("tab").equals("PATTERNS"));
        hover(275, 100);
        both("AREA_PICKED");
        hover(205, BUTTONS);
        both("AREA_PUT_BACK");
        hover(250, BUTTONS);
        both("AREA_MOVE");
        outOfSight();
        hover(250, BUTTONS);
        Thread.sleep(200);
        client(() -> ClientSmoke.click(screen(), 250, BUTTONS));
        until("carrying", () -> MC.screen == null && AreaTool.PLACING.get(MC.player.getMainHandItem()) != null);

        stand(Vec3.atBottomCenterOf(big).add(-9, 5, -9), big.offset(3, 0, 3));
        aim(big.offset(3, -1, 4));
        Thread.sleep(600);
        shoot("AREA_GHOST");
        server((level, player) -> level.setBlockAndUpdate(big.offset(5, 0, 5), Blocks.CHEST.defaultBlockState()));
        Thread.sleep(700);
        shoot("AREA_BLOCKED");
        server((level, player) -> level.setBlockAndUpdate(big.offset(5, 0, 5), Blocks.AIR.defaultBlockState()));
        Thread.sleep(700);
        BlockPos moved = client(() -> AreaTool.corner(MC.level, AreaTool.aim(MC.player), new net.minecraft.core.Vec3i(7, 7, 7)));
        use();
        until("put down", () -> AreaTool.PLACING.get(MC.player.getMainHandItem()) == null);
        for (int i = 1; i <= 2; i++) {
            shoot("AREA_PLACED_" + i);
            Thread.sleep(120);
        }
        // Back in, while the player looks at it. The screen stays all the same.
        Thread.sleep(700);
        mark(moved, mekanism);
        open();
        until("offer again", () -> !screen().data.getCompound("area").isEmpty());
        aim(moved.offset(3, 3, 3));
        client(() -> ClientSmoke.click(screen(), 150, BUTTONS));
        until("stored again", () -> frame() == null && screen().data.hasUUID("setId"));
        for (int i = 1; i <= 2; i++) {
            shoot("AREA_FLIGHT_" + i);
            Thread.sleep(80);
        }
        // Its sides are as they were, and that is what it says there, until something is done about them.
        until("told that its sides are set", () -> screen().set.ready && !screen().data.getBoolean("unset") && screen().getMenu().model != null);
        until("shown what passes there", () -> screen().set.passes(SetPane.mask(screen().set.kind)));
        hover(275, 100);
        both("AREA_READY");
        net(5, 1);
        until("no longer as last time", () -> !screen().set.ready);
        // Once it is back out there, that is the place to look at.
        aim(moved.offset(3, 3, 3));
        row();
        until("still picked", () -> screen().picked != null);
        hover(205, BUTTONS);
        client(() -> ClientSmoke.click(screen(), 205, BUTTONS));
        until("screen closed", () -> MC.screen == null);
        for (int i = 1; i <= 3; i++) {
            shoot("AREA_RETURN_" + i);
            Thread.sleep(80);
        }

        server((level, player) -> {
            var away = new Selection(Level.NETHER, BoundingBox.fromCorners(core, core.offset(6, 6, 6)), core);
            AreaTool.FRAME.set(player.getMainHandItem(), new AreaTool.Frame(away, new AreaRules.Verdict(13, List.of(), List.of(), null)));
            return null;
        });
        until("box elsewhere", () -> frame() != null);
        Thread.sleep(500);
        shoot("AREA_AWAY");
        open();
        until("offer from elsewhere", () -> !screen().data.getCompound("area").isEmpty());
        // One more workshop has come along for it, and there is room to show that one as well.
        client(() -> { if (screen().shown.size() > Rows.FOLDERS + screen().down() / CoreScreen.ROW) throw new IllegalStateException("Not all of them on the list: " + screen().shown.size()); });
        hover(150, BUTTONS);
        shoot("AREA_AWAY_OFFER");
        client(() -> MC.screen.onClose()); // As Escape does it.

        // Too far away to be seen at all.
        server((level, player) -> {
            BlockPos far = core.offset(80, 0, 0);
            for (int x = 0; x < 2; x++) level.setBlockAndUpdate(far.east(x), Blocks.FURNACE.defaultBlockState().setValue(net.minecraft.world.level.block.FurnaceBlock.FACING, x == 0 ? Direction.SOUTH : Direction.EAST));
            var pair = new Selection(level.dimension(), BoundingBox.fromCorners(far, far.east()), far);
            AreaTool.FRAME.set(player.getMainHandItem(), new AreaTool.Frame(pair, AreaRules.check(level, pair, player)));
            return null;
        });
        open();
        until("offer from far away", () -> screen().data.getCompound("area").getInt("units") == 2);
        int held = client(() -> screen().selected.getInt("machines"));
        server((level, player) -> player.getInventory().add(new ItemStack(Items.DIAMOND, 7)));
        hover(110, BUTTONS);
        client(() -> ClientSmoke.click(screen(), 110, BUTTONS));
        until("stored from far away", () -> screen().selected.getInt("machines") == held + 1);
        until("asked about the furnaces", AreaSmoke::asks);
        hover(20, 225 + client(() -> screen().down()));
        shoot("AREA_FAR");
        alike();
        client(() -> MC.screen.onClose()); // As Escape does it.

        // A move is final after a second or so, and that includes the player. Whoever plays alone gets his bag from the file of the world.
        var server = MC.getSingleplayerServer();
        until("moves on disk", () -> {
            try (var records = Files.list(MoveJournal.folder(server))) {
                return records.findAny().isEmpty();
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        });
        var bag = NbtIo.readCompressed(server.getWorldPath(LevelResource.LEVEL_DATA_FILE).toFile())
                .getCompound("Data").getCompound("Player").getList("Inventory", Tag.TAG_COMPOUND);
        if (bag.stream().noneMatch(item -> ((CompoundTag) item).getString("id").equals("minecraft:diamond"))) throw new IllegalStateException("Out of date in level.dat: " + bag);
    }

    /** The list shows its end. If the first workshop is in trouble, one still has to see that somebody up there is. */
    private void outOfSight() throws Exception {
        // In a window that has no room for all of them.
        client(() -> ClientSmoke.scale(MC, 3));
        until("a list that scrolls", () -> screen().down() == CoreScreen.ROW);
        client(() -> { for (int i = 0; i < 9; i++) screen().mouseScrolled(screen().getGuiLeft() + 20, screen().getGuiTop() + 60, -1); });
        var row = client(() -> CoreScreen.list(screen().data, "workshops").getCompound(0).getUUID("id"));
        if (row.equals(client(() -> screen().selected.getUUID("id")))) throw new IllegalStateException("The first one is the selected one");
        marked(true, "stalled");
        shoot("LIST_OUT_OF_SIGHT");
        marked(false, "missing", "busy");
        marked(true, "missing");
        marked(false);
        client(() -> ClientSmoke.scale(MC, 2));
        until("all of them again", () -> screen().down() > CoreScreen.ROW);
    }
    /** Whether the strip next to the list is orange at its upper end while this is what there is to say about the first workshop. */
    private static void marked(boolean orange, String... says) throws Exception {
        until("the first one is " + List.of(says) + ", orange " + orange, () -> {
            boolean right = strip() == CoreScreen.WARN_BAR == orange;
            var first = CoreScreen.list(screen().data, "workshops").getCompound(0); // Until the server says again how it really is.
            for (String key : List.of("stuck", "waiting", "flat", "stalled", "missing", "busy")) first.remove(key);
            for (String key : says) first.putInt(key, 1);
            return right;
        });
    }
    /** What is painted at the upper end of the strip that shows how far the list is scrolled. */
    private static int strip() {
        double scale = MC.getWindow().getGuiScale();
        try (var image = Screenshot.takeScreenshot(MC.getMainRenderTarget())) {
            int color = image.getPixelRGBA((int) ((screen().getGuiLeft() + CoreScreen.LX + CoreScreen.LW - 3.5) * scale), (int) ((screen().getGuiTop() + CoreScreen.LY + 4.5) * scale));
            return color & 0xff00ff00 | (color & 0xff) << 16 | color >> 16 & 0xff;
        }
    }

    /** Whether this is the page of an installation that nobody has said anything about yet, with the model on it. */
    private static boolean asks() { return screen().data.hasUUID("setId") && screen().data.getUUID("setId").equals(screen().picked) && screen().data.getBoolean("unset") && screen().getMenu().model != null; }
    /** Back to the production page, where the installation is among the machines. */
    private void row() throws Exception {
        client(() -> screen().getMenu().open(Tab.PATTERNS, screen().selected.getUUID("id"), 0, screen().picked));
        until("production page", () -> screen().data.getString("tab").equals("PATTERNS") && setAt() >= 0);
    }

    private static boolean marked(BlockPos spot, int... marks) {
        return CoreScreen.list(screen().data, "ports").stream().map(port -> (CompoundTag) port).anyMatch(port -> port.getInt("at") == Area.place(spot) && java.util.Arrays.equals(port.getIntArray("marks"), marks));
    }
    /** With Shift all blocks of the same kind follow, each by its own front. */
    private void alike() throws Exception {
        client(() -> ClientSmoke.shift(MC, true));
        until("Shift", net.minecraft.client.gui.screens.Screen::hasShiftDown);
        net(5, 0);
        for (int side : new int[] {4, 0}) net(side, 1);
        client(() -> ClientSmoke.shift(MC, false));
        // Down, up, north, south, west, east. The second one looks to the east.
        until("both furnaces set", () -> marked(BlockPos.ZERO, 2, 1, 0, 1, 0, 0) && marked(BlockPos.ZERO.east(), 2, 1, 0, 0, 0, 1) && !screen().data.getBoolean("unset"));
        hover(SetPane.NET_X[5] + 9, SetPane.NET_Y[5] + 9);
        both("AREA_FACES_ALIKE");
        // On the model the first click only picks one of them, even if it has its sides on show already.
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 160, 43));
        until("neither furnace set", () -> marked(BlockPos.ZERO, new int[6]) && marked(BlockPos.ZERO.east(), new int[6]));
        for (BlockPos furnace : List.of(BlockPos.ZERO, BlockPos.ZERO.east())) {
            float[] at = client(() -> screen().set.preview.centre(new BoundingBox(furnace)));
            int x = SetPane.VX + SetPane.VW / 2 + Math.round(at[0]), y = SetPane.VY + client(() -> screen().set.middle()) + Math.round(at[1]);
            hover(x, y);
            if (furnace.getX() == 0) both("AREA_FACES_CHOOSE");
            client(() -> ClientSmoke.click(screen(), x, y));
            Thread.sleep(500);
            client(() -> { if (said(furnace) != 0) throw new IllegalStateException("The first click has set a side: " + screen().data.get("ports")); });
            client(() -> ClientSmoke.click(screen(), x, y));
            until("one way out of " + furnace, () -> said(furnace) == 2);
        }
    }

    private static int said(BlockPos spot) {
        return CoreScreen.list(screen().data, "ports").stream().map(port -> (CompoundTag) port).filter(port -> port.getInt("at") == Area.place(spot)).flatMapToInt(port -> java.util.Arrays.stream(port.getIntArray("marks"))).sum();
    }

    /** The sides of an installation: a block is picked in the model, one of its sides told to take things in, and surges put into it. */
    private void sides() throws Exception {
        both("AREA_FACES");
        var furnace = new BoundingBox(BlockPos.ZERO);
        float[] at = client(() -> screen().set.preview.centre(furnace));
        int x = SetPane.VX + SetPane.VW / 2 + Math.round(at[0]), y = SetPane.VY + client(() -> screen().set.middle()) + Math.round(at[1]);
        double edge = client(() -> {
            for (double px = x - 8; px < x + 8; px += 0.25) if ((hit(px, y, furnace) == null) != (hit(Math.floor(px), y, furnace) == null)) return px;
            throw new IllegalStateException("Every edge of the furnace is on a whole pixel");
        });
        double pixel = client(() -> 1 / MC.getWindow().getGuiScale());
        client(() -> ClientSmoke.point(MC, screen().getGuiLeft() + edge - pixel, screen().getGuiTop() + y - pixel));
        Thread.sleep(300);
        client(() -> { if (screen().tips.isEmpty() != (hit(edge, y, furnace) == null)) throw new IllegalStateException("Lit is not what a click hits, at " + edge + ", " + y + ": " + screen().tips); });
        hover(x, y);
        both("AREA_FACES_BLOCK");
        // Its sides are on show already, so the very first click on it counts.
        client(() -> ClientSmoke.click(screen(), x, y));
        until("one side of the furnace set", () -> java.util.Arrays.stream(of("ports").getIntArray("marks")).filter(mark -> mark != 0).count() == 1);
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 160, 43));
        until("cleared", () -> java.util.Arrays.stream(of("ports").getIntArray("marks")).allMatch(mark -> mark == 0) && screen().data.getBoolean("unset"));
        net(0, 1);
        until("things go in by the front", () -> of("ports").getIntArray("marks")[Direction.NORTH.ordinal()] == 1);
        if (!client(() -> screen().data.getBoolean("unset"))) throw new IllegalStateException("A way in will not do");
        out();
        hover(SetPane.NET_X[5] + 9, SetPane.NET_Y[5] + 9);
        both("AREA_FACES_SET");
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 160, 43));
        until("cleared again", AreaSmoke::asks);
        fed();
        if (!SoulBoost.SOULS) return;
        client(() -> ClientSmoke.click(screen(), CoreScreen.RX + 160, 43));
        until("cleared once more", AreaSmoke::asks);
        int before = client(() -> of("boosts").getInt("surges"));
        server((level, player) -> { player.containerMenu.setCarried(SoulBoost.items(2)); return null; });
        until("surges in hand", () -> SoulBoost.isSurge(screen().getMenu().getCarried()));
        // Both buttons on the model, and the first one comes up beside the screen. That is no way to throw something away.
        client(() -> {
            int left = screen().getGuiLeft(), top = screen().getGuiTop();
            for (int time = 0; time < 2; time++) { // Vanilla lets the first one pass, right after the screen has been opened.
                for (int button : new int[] {0, 1}) screen().mouseClicked(left + SetPane.VX + 3, top + SetPane.VY + 3, button);
                screen().mouseReleased(left + SetPane.VX + 3, top + SetPane.VY + 3, 1);
                screen().mouseReleased(left - 40, top + 60, 0);
            }
        });
        Thread.sleep(500);
        client(() -> { if (!SoulBoost.isSurge(screen().getMenu().getCarried())) throw new IllegalStateException("The surges are on the ground"); });
        hover(x, y);
        both("AREA_FACES_SURGES");
        client(() -> ClientSmoke.click(screen(), x, y));
        until("surges in the furnace", () -> of("boosts").getInt("surges") == before + 2 && screen().getMenu().getCarried().isEmpty());
        client(() -> ClientSmoke.click(screen(), x, y)); // Once too often. The hand is empty by now, and that must not change where things go in.
        Thread.sleep(500);
        client(() -> { if (java.util.Arrays.stream(of("ports").getIntArray("marks")).anyMatch(mark -> mark != 0)) throw new IllegalStateException("One click too many has set a side: " + of("ports")); });
        both("AREA_FACES_FASTER");
        // A hopper takes them too, but the frame is around the furnace, so that is what a click means even if the hopper is in front of it.
        var hopper = BlockPos.ZERO.above();
        inside((rooms, corner) -> rooms.setBlockAndUpdate(corner.offset(hopper), Blocks.HOPPER.defaultBlockState()));
        server((level, player) -> { player.containerMenu.setCarried(SoulBoost.items(1)); return null; });
        until("a hopper on the furnace", () -> screen().set.preview.state(Area.place(hopper)).is(Blocks.HOPPER) && SoulBoost.isSurge(screen().getMenu().getCarried())
                && CoreScreen.list(screen().data, "boosts").stream().anyMatch(boost -> ((CompoundTag) boost).getInt("at") == Area.place(hopper)));
        client(() -> screen().set.drag(0, 0, 20)); // Seen from above, but not right from there: any casing may be the one with the surges, also one over the furnace.
        float[] below = client(() -> screen().set.preview.centre(furnace));
        int fx = SetPane.VX + SetPane.VW / 2 + Math.round(below[0]), fy = SetPane.VY + client(() -> screen().set.middle()) + Math.round(below[1]);
        client(() -> {
            if (hit(fx, fy, furnace, new BoundingBox(hopper)).place() == 0) throw new IllegalStateException("The hopper is not in front of the furnace");
            if (hit(fx, fy, furnace, new BoundingBox(0, 2, 0, 0, 6, 0)).place() != 0) throw new IllegalStateException("There may be a casing in front of the furnace");
        });
        hover(fx, fy);
        shoot("AREA_FACES_BEHIND");
        client(() -> ClientSmoke.click(screen(), fx, fy));
        until("surges in the furnace, not in the hopper", () -> of("boosts").getInt("surges") == before + 3 && screen().getMenu().getCarried().isEmpty());
        inside((rooms, corner) -> rooms.setBlockAndUpdate(corner.offset(hopper), Blocks.AIR.defaultBlockState()));
        out();
    }
    /** Once there is something to be supplied it needs a way in as well, and says so. */
    private void fed() throws Exception {
        out();
        supply(AEParts.EXPORT_BUS.stack(), AEItemKey.of(Items.RAW_IRON));
        // Unless there is a furnace on its own as well, as without any other mods: that finds a side by itself.
        if (client(() -> screen().data.getInt("last") == 0)) {
            until("asked for a way in", () -> screen().data.getInt("shut") == 1);
            hover(275, 100);
            both("AREA_FACES_SHUT");
        }
        net(0, 1);
        until("there is one", () -> !screen().data.contains("shut") && of("ports").getIntArray("marks")[Direction.NORTH.ordinal()] == 1);
        supply(ItemStack.EMPTY, null);
        only();
    }
    /** Clicked with something in the hand, a side takes nothing else. Several can share one, and their icons take turns. Once more, and it is gone again. */
    private void only() throws Exception {
        write(Items.RAW_IRON, true);
        write(Items.RAW_GOLD, true);
        hover(SetPane.NET_X[0] + 9, SetPane.NET_Y[0] + 9);
        both("AREA_FACES_ONLY_HELD");
        write(null, true);
        both("AREA_FACES_ONLY");
        write(Items.RAW_GOLD, false);
        write(Items.RAW_IRON, false);
        write(null, true);
        if (ModList.get().isLoaded("jei")) dragged(Items.NAUTILUS_SHELL); // Nothing else has that in its name.
        if (client(() -> of("ports").getIntArray("marks")[Direction.NORTH.ordinal()]) != 1) throw new IllegalStateException("Goods still go in there, only not just these");
    }
    /** The same with one out of JEI's list. */
    private void dragged(Item what) throws Exception {
        int x = SetPane.NET_X[0] + 9, y = SetPane.NET_Y[0] + 9;
        client(() -> {
            ClientSmoke.language(MC, MC.options.languageCode); // JEI has read all names in the one that this game was started in.
            ClientSmokeJei.search(new ItemStack(what).getHoverName().getString());
        });
        var found = new ClientSmokeJei.Found[1];
        until("listed: " + what, () -> (found[0] = ClientSmokeJei.find(MC, "ae2:i")) != null && found[0].what() instanceof AEItemKey key && key.getItem() == what);
        client(() -> {
            if (!ForgeHooksClient.onScreenMouseClickedPre(screen(), found[0].x(), found[0].y(), 0)) throw new IllegalStateException("JEI did not take the click");
        });
        hover(x, y);
        Thread.sleep(500);
        shoot("AREA_FACES_DRAG");
        client(() -> { ForgeHooksClient.onScreenMouseReleasedPre(screen(), screen().getGuiLeft() + x, screen().getGuiTop() + y, 0); });
        until(what + " is written there", () -> written(what));
        client(() -> ClientSmokeJei.search(""));
        write(what, false);
        write(null, true);
    }
    private boolean written(Item what) {
        return CoreScreen.list(of("ports"), "only").stream().map(one -> (CompoundTag) one)
                .anyMatch(one -> one.getInt("side") == Direction.NORTH.ordinal() && screen().key(one.getCompound("key")) instanceof AEItemKey key && key.getItem() == what);
    }
    /** Takes it in the hand, clicks the front of the furnace with it, and sees whether it is written there now. Without anything the hand is only emptied. */
    private void write(@Nullable Item what, boolean there) throws Exception {
        server((level, player) -> { player.containerMenu.setCarried(what == null ? ItemStack.EMPTY : new ItemStack(what)); return null; });
        until("in the hand: " + what, () -> what == null ? screen().getMenu().getCarried().isEmpty() : screen().getMenu().getCarried().is(what));
        if (what == null) return;
        net(0, 0);
        until(what + (there ? " is" : " is no longer") + " written there", () -> there == written(what));
    }
    private void supply(ItemStack bus, AEItemKey what) throws Exception {
        server((level, player) -> {
            var shop = ((CoreBlockEntity) level.getBlockEntity(core)).room().workshops.stream().filter(w -> w.machines.stream().anyMatch(m -> m.area != null)).findFirst().orElseThrow();
            shop.bus = bus;
            shop.supplies.get(0).key = what;
            return null;
        });
    }
    /** The left button makes it a way out first, the right one a way in. */
    private static void net(int side, int button) throws Exception {
        client(() -> {
            int x = screen().getGuiLeft() + SetPane.NET_X[side] + 9, y = screen().getGuiTop() + SetPane.NET_Y[side] + 9;
            screen().mouseClicked(x, y, button);
            screen().mouseReleased(x, y, button);
        });
    }
    private void out() throws Exception {
        net(5, 0);
        until("products come out at the bottom", () -> of("ports").getIntArray("marks")[Direction.DOWN.ordinal()] == 2 && !screen().data.getBoolean("unset"));
    }
    /** Surges are for one of its blocks. With some in the hand both buttons lead from its icon to where he can say which, and none has gone in by then. */
    private void aimed() throws Exception {
        for (int button : new int[] {0, 1}) {
            client(() -> screen().getMenu().open(Tab.PATTERNS, screen().selected.getUUID("id"), 0));
            until("the row with the set", () -> setAt() >= 0);
            int slot = client(AreaSmoke::setAt), before = client(() -> screen().machines.getCompound(slot).getInt("surges"));
            server((level, player) -> { player.containerMenu.setCarried(SoulBoost.items(2)); return null; });
            until("surges for the set in hand", () -> SoulBoost.isSurge(screen().getMenu().getCarried()));
            client(() -> {
                int x = screen().getGuiLeft() + ClientSmoke.cellX(slot), y = screen().getGuiTop() + ClientSmoke.cellY(slot);
                screen().mouseClicked(x, y, button);
                screen().mouseReleased(x, y, button);
            });
            until("the page of the set", () -> screen().data.hasUUID("setId") && screen().getMenu().model != null);
            Thread.sleep(300);
            client(() -> {
                int now = CoreScreen.list(screen().data, "boosts").stream().mapToInt(boost -> ((CompoundTag) boost).getInt("surges")).sum();
                if (now != before || screen().getMenu().getCarried().getCount() != 2) throw new IllegalStateException("Button " + button + ": " + before + " became " + now + ", in the hand " + screen().getMenu().getCarried());
            });
        }
        // A shift-click in the bag leads there as well, and says how it goes on.
        client(() -> screen().getMenu().open(Tab.PATTERNS, screen().selected.getUUID("id"), 0));
        until("the row again", () -> setAt() >= 0);
        server((level, player) -> {
            player.getInventory().setItem(9, player.containerMenu.getCarried());
            player.containerMenu.setCarried(ItemStack.EMPTY);
            return null;
        });
        until("surges in the bag", () -> screen().getMenu().getCarried().isEmpty() && SoulBoost.isSurge(screen().getMenu().getSlot(0).getItem()));
        client(() -> MC.gameMode.handleInventoryMouseClick(screen().getMenu().containerId, 0, 0, ClickType.QUICK_MOVE, MC.player));
        until("told on the page of the set", () -> screen().data.hasUUID("setId") && screen().getMenu().model != null && SoulBoost.AIM.equals(screen().getMenu().error));
        Thread.sleep(300);
        shoot("AREA_FACES_AIM");
        server((level, player) -> { player.getInventory().setItem(9, ItemStack.EMPTY); return null; });
        until("nothing in the bag", () -> !screen().getMenu().getSlot(0).hasItem());
    }
    /** Changes something in the rooms, where the first installation stands. */
    private void inside(java.util.function.BiConsumer<ServerLevel, BlockPos> change) throws Exception {
        server((level, player) -> {
            var set = ((CoreBlockEntity) level.getBlockEntity(core)).room().workshops.stream().flatMap(w -> w.machines.stream()).filter(m -> m.area != null).findFirst().orElseThrow();
            change.accept(Machine.level(level), set.pos);
            return null;
        });
    }
    /** The side of the nearest of these blocks at this spot of the screen. */
    private static SetPreview.Spot hit(double x, double y, BoundingBox... blocks) {
        return screen().set.preview.pick(x - SetPane.VX - SetPane.VW / 2.0, y - SetPane.VY - screen().set.middle(), List.of(blocks));
    }
    /** What the page knows about the block in the lowest corner. */
    private static CompoundTag of(String list) {
        var all = CoreScreen.list(screen().data, list);
        for (int i = 0; i < all.size(); i++) if (all.getCompound(i).getInt("at") == 0) return all.getCompound(i);
        throw new IllegalStateException("Not among the " + list + ": " + screen().data);
    }

    /** One click if a mod knows it as one structure, or else three of its corners. */
    private static void mark(BlockPos cube, boolean known) throws Exception {
        aim(cube.offset(0, 3, 3));
        use();
        if (!known) for (Vec3 corner : List.of(Vec3.atLowerCornerOf(cube).add(6.5, 6.5, 0), Vec3.atLowerCornerOf(cube).add(0, 0.5, 6.5))) {
            aim(corner);
            use();
        }
        until("whole structure", () -> size(7, 7, 7));
    }

    /** The shell of a cube. Mekanism's largest machine leaves the corners open. */
    private static boolean casing(BlockPos at, boolean open) {
        String[] side = {"0011100", "0111110", "1111111", "1111111", "1111111", "0111110", "0011100"};
        boolean shell = false;
        for (int[] face : new int[][] {{at.getX(), at.getY(), at.getZ()}, {at.getY(), at.getX(), at.getZ()}, {at.getZ(), at.getX(), at.getY()}}) {
            if (face[0] != 0 && face[0] != 6) continue;
            if (open && side[face[1]].charAt(face[2]) == '0') return false;
            shell = true;
        }
        return shell;
    }
    private static net.minecraft.world.level.block.state.BlockState block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(id)).map(Block::defaultBlockState).orElseThrow();
    }

    private static AreaTool.Frame frame() { return AreaTool.frame(MC.player.getMainHandItem()); }
    private static boolean size(int x, int y, int z) {
        return frame() != null && Selection.size(frame().selection().box()).equals(new net.minecraft.core.Vec3i(x, y, z));
    }
    static CoreScreen screen() {
        if (!(MC.screen instanceof CoreScreen screen)) throw new IllegalStateException("Core not open: " + MC.screen);
        var said = screen.getMenu().error;
        // These only tell how it goes on, nothing went wrong.
        if (said != null && !SoulBoost.AIM.equals(said) && !TimeBoost.went(said)) throw new IllegalStateException(said.getString());
        return screen;
    }
    static int setAt() {
        for (int i = 0; i < screen().machines.size(); i++) if (screen().machines.getCompound(i).contains("area")) return i;
        return -1;
    }

    void open() throws Exception { open(core); }
    void open(BlockPos core) throws Exception {
        stand(Vec3.atBottomCenterOf(core).add(-2.5, 0, -1.5), core);
        // While the server lags behind a teleport, vanilla drops whatever is clicked. One clicks again, then.
        for (int i = 0; i < 5 && client(() -> MC.screen == null); i++) {
            aim(core);
            use();
            for (int wait = 0; wait < 40 && client(() -> MC.screen == null); wait++) Thread.sleep(50);
        }
        until("core open", () -> MC.screen instanceof CoreScreen screen && !screen.data.isEmpty());
        Thread.sleep(300);
    }
    /** For one that does not open. */
    void knock(BlockPos core) throws Exception {
        stand(Vec3.atBottomCenterOf(core).add(-2.5, 0, -1.5), core);
        use();
    }
    private void stand(Vec3 at, BlockPos towards) throws Exception {
        server((level, player) -> {
            BlockPos floor = BlockPos.containing(at).below();
            if (level.isEmptyBlock(floor)) level.setBlockAndUpdate(floor, Blocks.BARRIER.defaultBlockState()); // Something to stand on, but nothing to see.
            Vec3 view = Vec3.atCenterOf(towards).subtract(at.add(0, player.getEyeHeight(), 0));
            // A server that lags says it once more later on, so it has to be the right view as well.
            return player.teleportTo(level, at.x, at.y, at.z, Set.of(), (float) Math.toDegrees(Math.atan2(-view.x, view.z)),
                    (float) -Math.toDegrees(Math.atan2(view.y, view.horizontalDistance())));
        });
        until("player moved", () -> MC.player.position().distanceTo(at) < 0.5);
        aim(towards);
    }
    private static void aim(BlockPos at) throws Exception { aim(Vec3.atCenterOf(at)); }
    private static void aim(Vec3 at) throws Exception {
        client(() -> MC.player.lookAt(EntityAnchorArgument.Anchor.EYES, at));
        Thread.sleep(200);
    }
    private static void use() throws Exception {
        client(() -> KeyMapping.click(MC.options.keyUse.getKey()));
        Thread.sleep(250); // The click counts from the next tick on, with the view as it is then.
    }
    static void hover(int x, int y) throws Exception {
        client(() -> ClientSmoke.point(MC, screen().getGuiLeft() + x, screen().getGuiTop() + y));
        Thread.sleep(300);
    }

    private void shoot(String name) throws Exception {
        client(() -> {
            try (var image = Screenshot.takeScreenshot(MC.getMainRenderTarget())) {
                image.writeToFile(shots.resolve(name + ".png"));
            }
            return null;
        });
        LogUtils.getLogger().info("AW_SHOT {}", name);
    }

    /** Where a text has little room, both languages have to fit. */
    void both(String name) throws Exception {
        for (String code : new String[] {"en_us", "zh_cn"}) {
            client(() -> ClientSmoke.language(MC, code));
            Thread.sleep(150);
            shoot(name + "_" + code);
        }
    }

    static void until(String what, BooleanSupplier condition) throws Exception {
        for (long end = System.nanoTime() + 30_000_000_000L; System.nanoTime() < end; Thread.sleep(50)) if (client(condition::getAsBoolean)) return;
        throw new IllegalStateException("Never happened: " + what + ", screen " + MC.screen + (MC.screen instanceof CoreScreen core && core.getMenu().error != null ? ", told: " + core.getMenu().error.getString() : ""));
    }
    static void client(Runnable task) throws Exception { client(() -> { task.run(); return null; }); }
    /** Comes at the end of a frame, as anything from the mouse does. Among the messages of the server it could be ahead of what one of them has just put on the screen. */
    static <T> T client(Callable<T> task) throws Exception {
        var result = new java.util.concurrent.CompletableFuture<T>();
        TASKS.add(() -> {
            try {
                result.complete(task.call());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(30, java.util.concurrent.TimeUnit.SECONDS);
    }
    static void framed() { for (Runnable task; (task = TASKS.poll()) != null;) task.run(); }
    interface Work { Object run(ServerLevel level, ServerPlayer player) throws Exception; }
    void server(Work work) throws Exception {
        var server = MC.getSingleplayerServer();
        var player = server.getPlayerList().getPlayer(MC.player.getUUID());
        server.submit(() -> {
            try {
                work.run(player.serverLevel(), player);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).get(30, java.util.concurrent.TimeUnit.SECONDS);
    }
}
