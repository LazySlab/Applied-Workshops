package dev.appliedworkshops;

import static dev.appliedworkshops.AreaSmoke.client;
import static dev.appliedworkshops.AreaSmoke.hover;
import static dev.appliedworkshops.AreaSmoke.screen;
import static dev.appliedworkshops.AreaSmoke.until;

import dev.appliedworkshops.CoreMenu.Tab;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Called by {@link AreaSmoke} right after {@link TimeSmoke}: an Advanced Clicker and its wand, in a single machine and in one block of the installation. */
final class WandSmoke {
    private static final int FURNACE = 0, CHAMBER = 1, INSCRIBER = 2;
    /** The middle of each slot in the bar of a single machine. */
    private static final int CLICKER = CoreScreen.PLUS - 1 - 36 + 9, WAND = CLICKER - 18, BAR = CoreScreen.BAR + 9;

    private WandSmoke() {}

    static void run(AreaSmoke smoke) throws Exception {
        if (!SoulBoost.SOULS || !ModList.get().isLoaded("justdirethings") || !ModList.get().isLoaded("mekanism")) return;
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
            w.machines.getFirst().surges = 6;
            core.room().souls = 10_000;
            core.room().energy = 0;
            return null;
        });
        client(() -> screen().getMenu().open(Tab.PATTERNS, line[0], 0));
        until("its three machines", () -> screen().selected.getUUID("id").equals(line[0]) && screen().machines.size() == 3);
        TimeSmoke.carry(smoke, ItemStack.EMPTY);
        TimeSmoke.press(INSCRIBER, 0);
        until("the inscriber picked", () -> picked(INSCRIBER));
        hover(CLICKER, BAR);
        smoke.both("WAND_NEVER");
        TimeSmoke.press(FURNACE, 0);
        until("the furnace picked", () -> picked(FURNACE));
        hover(150, 200); // Nothing to explain there, so all of the slots can be seen.
        smoke.both("WAND_EMPTY");
        hover(CLICKER, BAR);
        smoke.both("WAND_NONE");
        TimeSmoke.carry(smoke, ClickBoost.icon(false));
        press(CLICKER, BAR);
        until("a clicker in there", () -> state(FURNACE).contains("clicker") && screen().getMenu().getCarried().isEmpty());
        hover(WAND, BAR);
        smoke.both("WAND_CLICKER");
        // With the wand in his hand he only has to click the machine.
        TimeSmoke.carry(smoke, ClickBoost.icon(true));
        hover(ClientSmoke.cellX(FURNACE), ClientSmoke.cellY(FURNACE));
        smoke.both("WAND_HAND");
        TimeSmoke.press(FURNACE, 0);
        until("short of something", () -> state(FURNACE).contains("wand") && state(FURNACE).contains("lacks"));
        hover(WAND, BAR);
        smoke.both("WAND_SHORT");
        smoke.server((level, player) -> {
            var room = ((CoreBlockEntity) level.getBlockEntity(smoke.core)).room();
            room.energy = 50_000_000;
            fill(room.workshops.getLast().machines.getFirst().wand);
            return null;
        });
        until("as fast as it gets", () -> TimeSmoke.speed(screen().machines.getCompound(FURNACE)) == 256);
        hover(150, 200);
        smoke.both("WAND_BOTH");
        hover(WAND, BAR);
        smoke.both("WAND_RUNNING");
        hover(ClientSmoke.cellX(FURNACE), ClientSmoke.cellY(FURNACE));
        smoke.both("WAND_ICON");

        client(() -> screen().getMenu().open(Tab.PATTERNS, home, 0));
        until("the row with the set", () -> screen().selected.getUUID("id").equals(home) && AreaSmoke.setAt() >= 0);
        TimeSmoke.carry(smoke, ClickBoost.icon(false));
        TimeSmoke.press(client(AreaSmoke::setAt), 0);
        until("the page of the set", () -> !CoreScreen.list(screen().data, "clicks").isEmpty() && screen().getMenu().model != null && !screen().getMenu().getCarried().isEmpty());
        hover(150, 200);
        smoke.both("WAND_SET_LIT");
        int place = client(() -> CoreScreen.list(screen().data, "clicks").stream().map(CompoundTag.class::cast).filter(one -> one.getBoolean("works")).findFirst().orElseThrow().getInt("at"));
        float[] at = client(() -> screen().set.preview.centre(new BoundingBox(Area.spot(place))));
        int x = SetPane.VX + SetPane.VW / 2 + Math.round(at[0]), y = SetPane.VY + client(() -> screen().set.middle()) + Math.round(at[1]);
        press(x, y);
        until("a clicker in one block", () -> ClickSlot.of(screen().data, place).contains("clicker") && screen().getMenu().getCarried().isEmpty());
        hover(CoreScreen.RX + 1 + 36 + 9, 119);
        smoke.both("WAND_SET_CLICKER");
        var wand = ClickBoost.icon(true);
        fill(wand);
        TimeSmoke.carry(smoke, wand);
        until("lit for the wand", () -> screen().data.getIntArray("timed").length > 0); // As with the bottle, a click before that only picks the block.
        press(x, y);
        until("that block faster", () -> ClickSlot.of(screen().data, place).contains("wand") && TimeSmoke.speed(screen().data) >= 8);
        hover(x, y);
        smoke.both("WAND_SET_RUNNING");
        smoke.server((level, player) -> {
            var room = ((CoreBlockEntity) level.getBlockEntity(smoke.core)).room();
            for (var w : room.workshops) for (var m : w.machines) for (var boost : m.boosts) {
                boost.clicker = ItemStack.EMPTY;
                boost.hold(ItemStack.EMPTY);
            }
            return null;
        });
        client(TimeSmoke::quiet);
    }

    private static void fill(ItemStack wand) {
        var battery = wand.getCapability(Capabilities.EnergyStorage.ITEM);
        while (battery.receiveEnergy(100_000, false) > 0) {}
        wand.getCapability(Capabilities.FluidHandler.ITEM).fill(new FluidStack(BuiltInRegistries.FLUID.get(ResourceLocation.parse("justdirethings:time_fluid_source")), 8000), FluidAction.EXECUTE);
    }
    private static boolean picked(int machine) { return screen().machines.getCompound(machine).getUUID("id").equals(screen().picked); }
    private static CompoundTag state(int machine) { return ClickSlot.of(screen().machines.getCompound(machine), 0); }
    private static void press(int x, int y) throws Exception {
        hover(x, y);
        client(() -> ClientSmoke.click(screen(), x, y));
    }
}
