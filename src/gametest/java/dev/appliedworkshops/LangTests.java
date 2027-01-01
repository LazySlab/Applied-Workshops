package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.appliedworkshops.CoreMenu.Tab;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** The compiler does not know about texts: a mistyped key, or one missing in a language, would first be seen by a player. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class LangTests {
    private static final Pattern CALL = Pattern.compile("\\b(message|tr|t)\\("), KEY = Pattern.compile("\"(\\w+)\"(\\s*\\+)?"),
            WHOLE = Pattern.compile("\"((?:gui|message)\\.appliedworkshops\\.\\w+)\"");
    /** Keys the code completes at run time, with every ending they can get. */
    private static final Map<String, List<String>> ENDINGS = Map.of("mode", List.of("0", "1", "2"), "kind", List.of("0", "1", "2", "3"),
            "face_mode", List.of("0", "1", "2", "3"), "side", List.of("0", "1", "2", "3", "4", "5"),
            "scope", List.of("0", "1", "2", "3"), "fits", List.of("0", "1", "2", "3"));

    /** Compact Machines has no name for the block that everybody puts down. Nobody should have to read a key. */
    @GameTest(template = "empty")
    public static void aBlockWithoutANameShowsItsId(GameTestHelper h) {
        for (var block : BuiltInRegistries.BLOCK) {
            String name = AppliedWorkshops.name(block.defaultBlockState()).getString();
            h.assertTrue(!name.equals(block.getDescriptionId()) || !name.contains(".") || name.contains(" "), "Shows " + name);
        }
        h.assertTrue(AppliedWorkshops.name(Blocks.FURNACE.defaultBlockState()).equals(Blocks.FURNACE.getName()), "The furnace lost its name");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void everyTextExistsInBothLanguages(GameTestHelper h) throws IOException {
        var main = Path.of("").toRealPath().getParent().getParent().resolve("src/main"); // From build/gametest-*.
        var used = new TreeSet<String>();
        for (Tab tab : Tab.values()) {
            if (tab != Tab.DIRECTORY && tab != Tab.SEARCH) used.add("gui.appliedworkshops." + tab.name().toLowerCase(Locale.ROOT));
        }
        try (var files = Files.walk(main.resolve("java"))) {
            for (var file : files.filter(path -> path.toString().endsWith(".java")).toList()) collect(Files.readString(file), used);
        }
        var en = texts(main, "en_us");
        var zh = texts(main, "zh_cn");
        var problems = new ArrayList<String>();
        for (String key : used) if (!en.containsKey(key) || !zh.containsKey(key)) problems.add("missing " + key);
        for (String key : en.keySet()) {
            // Also catches a new way of asking for texts that collect() does not know yet.
            if (key.matches("(gui|message)\\.appliedworkshops\\..*") && !used.contains(key)) problems.add("unused " + key);
            if (zh.containsKey(key) && en.get(key).split("%s", -1).length != zh.get(key).split("%s", -1).length) problems.add("arguments of " + key);
        }
        h.assertTrue(problems.isEmpty() && en.keySet().equals(zh.keySet()), problems + ", keys differ: " + !en.keySet().equals(zh.keySet()));
        h.succeed();
    }

    private static Map<String, String> texts(Path main, String language) throws IOException {
        try (var reader = Files.newBufferedReader(main.resolve("resources/assets/appliedworkshops/lang/" + language + ".json"))) {
            return new Gson().fromJson(reader, new TypeToken<Map<String, String>>() {}.getType()); // Fails on a key given twice.
        }
    }

    /** Reads the first argument of each call: "key", condition ? "key" : "key", or "start" + ending. */
    private static void collect(String source, TreeSet<String> used) {
        for (var whole = WHOLE.matcher(source); whole.find();) used.add(whole.group(1));
        for (var call = CALL.matcher(source); call.find();) {
            String group = (call.group(1).equals("message") ? "message" : "gui") + ".appliedworkshops.";
            var argument = new StringBuilder();
            boolean quoted = false;
            for (int at = call.end(), depth = 0; depth >= 0; at++) {
                char c = source.charAt(at);
                if (c == '"') quoted = !quoted;
                if (!quoted && (c == '(' || c == ')')) depth += c == '(' ? 1 : -1;
                else if (depth == 0 && !quoted && c == ',') break;
                else if (depth == 0 && !quoted && c == '?') argument.setLength(0); // Strings in the condition are no keys.
                else if (depth == 0) argument.append(c);
            }
            for (var key = KEY.matcher(argument); key.find();) {
                if (key.group(2) == null) used.add(group + key.group(1));
                else for (String ending : ENDINGS.getOrDefault(key.group(1), List.of("?"))) used.add(group + key.group(1) + ending);
            }
        }
    }

    /** Single player hands packets over as objects, so the client smoke test never reads what was written. */
    @GameTest(template = "empty")
    public static void refusalSurvivesTheNetwork(GameTestHelper h) {
        for (Component refusal : new Component[] {null, AppliedWorkshops.message("cannot_store", Blocks.FURNACE.getName())}) {
            var sent = new CoreMenu.Update(7, UUID.randomUUID(), 300, new CompoundTag(), null, refusal);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
            CoreMenu.Update.CODEC.encode(buffer, sent);
            h.assertTrue(CoreMenu.Update.CODEC.decode(buffer).equals(sent) && !buffer.isReadable(), "Read back differently: " + sent);
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void namedResourceSurvivesTheNetwork(GameTestHelper h) {
        var named = new ItemStack(Items.WHEAT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Mine"));
        for (AEKey key : new AEKey[] {null, AEItemKey.of(named), AEFluidKey.of(Fluids.WATER)}) {
            var sent = new CoreMenu.Request(7, UUID.randomUUID(), UUID.randomUUID(), "limit", UUID.randomUUID(), 8, 0, "1000", key);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
            CoreMenu.Request.CODEC.encode(buffer, sent);
            h.assertTrue(CoreMenu.Request.CODEC.decode(buffer).equals(sent) && !buffer.isReadable(), "Read back differently: " + sent);
        }
        h.succeed();
    }
}
