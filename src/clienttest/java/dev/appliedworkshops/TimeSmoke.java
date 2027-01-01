package dev.appliedworkshops;

import static dev.appliedworkshops.AreaSmoke.client;
import static dev.appliedworkshops.AreaSmoke.hover;
import static dev.appliedworkshops.AreaSmoke.screen;
import static dev.appliedworkshops.AreaSmoke.until;

import dev.appliedworkshops.CoreMenu.Tab;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.fml.ModList;

/** Called by {@link AreaSmoke} while there is an installation in the core: a bottle of time and a time wand, on single machines and on one of its blocks. */
final class TimeSmoke {
    private static final int FURNACE = 0, CHAMBER = 1, INSCRIBER = 2;

    private TimeSmoke() {}

    static void run(AreaSmoke smoke) throws Exception {
        if (!ModList.get().isLoaded("tiab") || !ModList.get().isLoaded("justdirethings") || !ModList.get().isLoaded("mekanism")) return;
        String bottle = "tiab:time_in_a_bottle", wand = "justdirethings:time_wand";
        UUID home = client(() -> screen().selected.getUUID("id"));
        var line = new UUID[1];
        smoke.server((level, player) -> {
            var core = (CoreBlockEntity) level.getBlockEntity(smoke.core);
            var w = new Workshop("");
            line[0] = w.id;
            core.room().workshops.add(w);
            for (String id : List.of("minecraft:furnace", "mekanism:enrichment_chamber", "ae2:inscriber")) {
                var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
                level.setBlockAndUpdate(smoke.core.above(), block.defaultBlockState());
                var tile = level.getBlockEntity(smoke.core.above());
                tile.applyComponentsFromItemStack(new ItemStack(block));
                if (tile instanceof FurnaceBlockEntity furnace) for (int i = 0; i < 2; i++) furnace.setItem(i, new ItemStack(i == 0 ? Items.RAW_IRON : Items.COAL, 64));
                var error = MachineMover.upload(core, w, player);
                if (error != null) throw new IllegalStateException(error.getString());
            }
            return null;
        });
        client(() -> screen().getMenu().open(Tab.PATTERNS, line[0], 0));
        until("its three machines", () -> screen().selected.getUUID("id").equals(line[0]) && screen().machines.size() == 3);
        carry(smoke, bottle);
        hover(ClientSmoke.cellX(FURNACE), ClientSmoke.cellY(FURNACE));
        smoke.both("TIME_HAND");
        press(FURNACE, 0);
        until("twice as fast", () -> speed(screen().machines.getCompound(FURNACE)) == 2 && went());
        smoke.both("TIME_CLICKED");
        for (int speed = 4; speed <= 64; speed *= 2) {
            int wanted = speed;
            press(FURNACE, speed == 4 ? 1 : 0); // Out there it is the right button, so that has to do as well.
            until("faster and faster", () -> speed(screen().machines.getCompound(FURNACE)) == wanted);
        }
        carry(smoke, wand);
        press(CHAMBER, 0);
        until("the chamber as well", () -> speed(screen().machines.getCompound(CHAMBER)) == 2 && went());
        smoke.both("TIME_WAND");
        press(INSCRIBER, 0);
        until("refused", () -> ((CoreScreen) MC.screen).getMenu().error != null && !went());
        smoke.both("TIME_NEVER");
        client(TimeSmoke::quiet);
        carry(smoke, ItemStack.EMPTY);
        hover(ClientSmoke.cellX(FURNACE), ClientSmoke.cellY(FURNACE));
        smoke.both("TIME_RUNNING");

        client(() -> screen().getMenu().open(Tab.PATTERNS, home, 0));
        until("the row with the set", () -> screen().selected.getUUID("id").equals(home) && AreaSmoke.setAt() >= 0);
        int set = client(AreaSmoke::setAt);
        carry(smoke, bottle);
        hover(ClientSmoke.cellX(set), ClientSmoke.cellY(set));
        smoke.both("TIME_SET_HAND");
        press(set, 0);
        until("the page of the set", () -> screen().data.getIntArray("timed").length > 0 && screen().getMenu().model != null && !screen().getMenu().getCarried().isEmpty());
        hover(150, 200);
        smoke.both("TIME_SET_LIT");
        int place = client(() -> screen().data.getIntArray("timed")[0]);
        float[] at = client(() -> screen().set.preview.centre(new BoundingBox(Area.spot(place))));
        int x = SetPane.VX + SetPane.VW / 2 + Math.round(at[0]), y = SetPane.VY + client(() -> screen().set.middle()) + Math.round(at[1]);
        hover(x, y);
        client(() -> ClientSmoke.click(screen(), x, y));
        until("one block of the set faster", () -> speed(screen().data) == 2 && CoreScreen.list(screen().data, "times").getCompound(0).getInt("at") == place && went());
        smoke.both("TIME_SET_CLICKED");
        carry(smoke, ItemStack.EMPTY);
        until("nothing lit any more", () -> !screen().data.contains("timed"));
        smoke.both("TIME_SET_RUNNING");
        client(TimeSmoke::quiet);
    }

    private static final Minecraft MC = Minecraft.getInstance();
    static void quiet() {
        var menu = ((CoreScreen) MC.screen).getMenu();
        menu.error = null;
        menu.errorUntil = 0;
    }
    private static boolean went() { return MC.screen instanceof CoreScreen core && core.getMenu().error instanceof Component told && TimeBoost.went(told); }
    static int speed(CompoundTag machine) {
        var times = CoreScreen.list(machine, "times");
        return times.isEmpty() ? 0 : times.getCompound(0).getInt("speed");
    }
    /** He is in creative mode, so that is free. */
    private static void carry(AreaSmoke smoke, String id) throws Exception {
        carry(smoke, new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow()));
    }
    static void carry(AreaSmoke smoke, ItemStack stack) throws Exception {
        smoke.server((level, player) -> {
            player.containerMenu.setCarried(stack.copy());
            return null;
        });
        until("in his hand", () -> ItemStack.matches(screen().getMenu().getCarried(), stack));
    }
    static void press(int machine, int button) throws Exception {
        hover(ClientSmoke.cellX(machine), ClientSmoke.cellY(machine));
        client(() -> {
            int x = screen().getGuiLeft() + ClientSmoke.cellX(machine), y = screen().getGuiTop() + ClientSmoke.cellY(machine);
            screen().mouseClicked(x, y, button);
            screen().mouseReleased(x, y, button);
        });
    }
}
