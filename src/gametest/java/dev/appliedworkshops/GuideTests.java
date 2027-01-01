package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;
import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.networking.GridHelper;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.util.AEColor;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** What the guide explains with a scene is done with that very scene. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class GuideTests {
    private static final AEItemKey QUARTZ = AEItemKey.of(AEItems.CERTUS_QUARTZ_CRYSTAL), DUST = AEItemKey.of(AEItems.CERTUS_QUARTZ_DUST), SILICON = AEItemKey.of(AEItems.SILICON), COAL = AEItemKey.of(Items.COAL);
    private static final Pattern ID = Pattern.compile("(?:\\bid=\"|icon: |\n  - )([a-z0-9_:/]+)");

    /** A scene of the guide, for real. */
    private static Inside built(GameTestHelper h, AutoRig rig, String name) {
        var scene = scene(h, name);
        var t = new Inside(h, scene.getSize(), rig.r.owner);
        scene.placeInWorld(h.getLevel(), t.origin, t.origin, new StructurePlaceSettings(), h.getLevel().random, Block.UPDATE_ALL);
        return t;
    }
    private static StructureTemplate scene(GameTestHelper h, String name) {
        try {
            var scene = new StructureTemplate();
            scene.load(h.getLevel().holderLookup(Registries.BLOCK), NbtUtils.snbtToStructure(file("assets/" + name + ".snbt")));
            return scene;
        } catch (IOException | CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
    private static String file(String path) throws IOException {
        try (var file = AppliedWorkshops.class.getResourceAsStream("/assets/appliedworkshops/ae2guide/" + path)) { return new String(file.readAllBytes(), StandardCharsets.UTF_8); }
    }

    /** Only those in the same workshop follow once one of them is set, and nobody would think of that. */
    @GameTest(template = "empty")
    public static void theGuideSaysWhere(GameTestHelper h) throws IOException {
        for (var page : List.of(List.of("sets.md", "\n## Identical Sets", "workshop"), List.of("_zh_cn/sets.md", "\n## 相同的设备", "车间"))) {
            var text = file(page.get(0));
            int from = text.indexOf(page.get(1));
            h.assertTrue(from >= 0 && text.substring(from, text.indexOf("\n## ", from + 1)).contains(page.get(page.size() - 1)), page + " is not there");
        }
        h.succeed();
    }

    /** No page sends a player after something that there is only for other versions of the game. */
    @GameTest(template = "empty")
    public static void itOnlyNamesWhatThereIs(GameTestHelper h) throws IOException {
        var main = Path.of("").toRealPath().getParent().getParent().resolve("src/main/resources/assets/appliedworkshops/ae2guide"); // From build/gametest-*.
        try (var pages = Files.walk(main)) {
            for (var page : pages.filter(path -> path.toString().endsWith(".md")).toList()) {
                var text = Files.readString(page);
                for (var id = ID.matcher(text); id.find();) {
                    h.assertTrue(BuiltInRegistries.ITEM.containsKey(new ResourceLocation(id.group(1).contains(":") ? id.group(1) : "appliedworkshops:" + id.group(1))), page + " shows " + id.group(1));
                }
                for (String elsewhere : List.of("Modern Industrialization", "现代工业", "Oritech", "Modular Bees", "Metalworks", "Soulplied", "minecraft:crafter")) h.assertTrue(!text.contains(elsewhere), page + " mentions " + elsewhere);
            }
        }
        h.succeed();
    }

    /** The inscriber gets its quartz from above and the furnace its coal from one side. What comes of that leaves the furnace below. */
    private static void goesIn(Inside t, AutoRig rig) {
        t.goesIn(rig.r.core, rig.w, t.at(0, 2, 0));
        in(t.h, rig.w, Direction.UP, t.at(0, 2, 0));
        in(t.h, rig.w, Direction.EAST, t.at(0, 0, 0));
        out(t.h, rig.w, Direction.DOWN, t.at(0, 0, 0));
    }

    /** An inscriber, a hopper and a furnace make silicon out of quartz. The dust in between never gets out, and once there is enough silicon all of it stands still. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void fromQuartzToSilicon(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var t = built(h, rig, "line");
        rig.feed(0, -1, QUARTZ, 0);
        rig.feed(1, -1, COAL, 0);
        rig.limit(0, SILICON, 5);
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(t, rig)).thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(QUARTZ, 1000);
            rig.stock(COAL, 200);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(SILICON) >= 5 && rig.w.rests(), "Only " + rig.count(SILICON) + " silicon")).thenIdle(1000).thenExecute(() -> {
            h.assertTrue(rig.count(SILICON) == 5, "Did not stop: " + rig.count(SILICON) + " silicon");
            rig.take(SILICON, 3);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(SILICON) >= 5, "It does not go on")).thenSucceed();
        h.onEachTick(() -> h.assertTrue(rig.r.core.network().grid() == null || rig.count(DUST) == 0, "Dust in the network"));
    }

    /** The player has marked a side of the inscriber as well, as he wants some of the dust. With enough of that all of it stands still, and so there is no more silicon either. */
    @GameTest(template = "empty", timeoutTicks = 8000)
    public static void someOfTheDust(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var t = built(h, rig, "line");
        rig.feed(0, -1, QUARTZ, 0);
        rig.feed(1, -1, COAL, 0);
        rig.limit(0, DUST, 8);
        long[] then = {0, 0};
        h.startSequence().thenIdle(3).thenExecute(() -> {
            goesIn(t, rig);
            out(h, rig.w, Direction.EAST, t.at(0, 2, 0));
        }).thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(QUARTZ, 1000);
            rig.stock(COAL, 200);
        }).thenWaitUntil(() -> h.assertTrue(rig.w.rests(), "Only " + rig.count(DUST) + " dust")).thenExecute(() -> {
            then[0] = rig.count(DUST);
            then[1] = rig.count(SILICON);
        }).thenIdle(600).thenExecute(() -> {
            h.assertTrue(then[0] >= 8 && rig.count(DUST) == then[0] && rig.count(SILICON) == then[1], "From " + then[0] + " dust and " + then[1] + " silicon to " + rig.count(DUST) + " and " + rig.count(SILICON));
            rig.take(DUST, 5);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) >= 8, "It does not go on")).thenSucceed();
    }

    /** The same line works for orders. Its pattern says nothing about the dust, and the coal still comes from the supplies. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void siliconOnRequest(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(SILICON, 1), of(QUARTZ, 1)));
        rig.r.core.network().patternsChanged();
        var t = built(h, rig, "line");
        rig.feed(0, -1, COAL, 0);
        var order = new Cpu(rig.r.core, SILICON, 8, 1, of(QUARTZ, 1));
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(t, rig)).thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COAL, 100)).thenIdle(100)
                .thenExecute(() -> h.onEachTick(order::tick)).thenWaitUntil(() -> h.assertTrue(rig.count(SILICON) >= 8, "Only " + rig.count(SILICON) + " silicon")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(rig.count(SILICON) == 8 && rig.count(DUST) == 0, rig.count(SILICON) + " silicon, " + rig.count(DUST) + " dust"))
                .thenSucceed();
    }

    /** What an old line has of AE2 comes along, but keeps to itself in there: no power from the network, and no channel used up. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void cablesInASetAreOnTheirOwn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var t = new Inside(h, new Vec3i(3, 1, 1), rig.r.owner);
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        PartHelper.setPart(h.getLevel(), t.at(1, 0, 0), null, rig.r.owner, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        PartHelper.setPart(h.getLevel(), t.at(1, 0, 0), Direction.WEST, rig.r.owner, AEParts.EXPORT_BUS.asItem());
        t.set(2, 0, 0, AEBlocks.INTERFACE.block().defaultBlockState());
        h.startSequence().thenIdle(20).thenExecute(() -> t.goesIn(rig.r.core, rig.w)).thenWaitUntil(rig::online).thenIdle(200).thenExecute(() -> {
            var cable = GridHelper.getNodeHost(t.level(), t.at(1, 0, 0)).getGridNode(Direction.EAST);
            var own = GridHelper.getNodeHost(t.level(), t.at(2, 0, 0)).getGridNode(Direction.WEST);
            h.assertTrue(cable != null && own != null && cable.getGrid() == own.getGrid(), "They have lost each other");
            h.assertTrue(own.getGrid() != rig.r.core.network().grid() && !own.isPowered(), "They have joined the network");
        }).thenSucceed();
    }
}
