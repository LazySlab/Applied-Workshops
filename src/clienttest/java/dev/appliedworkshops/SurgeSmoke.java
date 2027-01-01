package dev.appliedworkshops;

import dev.appliedworkshops.CoreMenu.Tab;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** Follows {@link ClientSmoke}: soul surges, installed with real clicks and pictured in both languages. */
@EventBusSubscriber(modid = AppliedWorkshops.ID, value = Dist.CLIENT)
final class SurgeSmoke {
    private enum Step { IDLE, OPEN, CHOOSE, EMPTY, HELD, INSTALL, SHARE, SHARED, PLAIN, ICON, STARVE, HUNGRY, NEVER, REFUSED, NEXT, SHOOT }
    private static final String[] LANGUAGES = {"zh_cn", "en_us"};
    /** Menu slot of the surges, and the machines in the order they are stored in. */
    private static final int STACK = 11, FURNACE = 0, CHAMBER = 1, INSCRIBER = 2;
    private static Step step = Step.IDLE, after;
    private static BlockPos core;
    private static Path screenshots;
    private static String shot;
    private static int language, frames;
    private static long deadline;

    static void start(Minecraft mc, BlockPos pos, Path output) {
        core = pos;
        screenshots = output;
        if (!SoulBoost.SOULS) {
            finish();
            return;
        }
        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
        ClientSmoke.language(mc, LANGUAGES[language]);
        onServer(mc, (player, room) -> {
            var line = new Workshop("");
            room.workshops.add(line);
            for (String id : new String[] {"minecraft:furnace", "mekanism:enrichment_chamber", "ae2:inscriber"}) {
                var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
                player.serverLevel().setBlockAndUpdate(core.above(), block.defaultBlockState());
                player.serverLevel().getBlockEntity(core.above()).applyComponentsFromItemStack(new ItemStack(block));
                var error = MachineMover.upload((CoreBlockEntity) player.serverLevel().getBlockEntity(core), line, player);
                if (error != null) throw new IllegalStateException(error.getString());
            }
            room.visit(player).workshop = line.id;
            room.visit(player).tab = Tab.PATTERNS;
            room.energy += 20_000;
            stock(player, room);
        });
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(core), Direction.WEST, core, false));
        step = Step.OPEN;
    }

    private static void stock(ServerPlayer player, Room room) {
        room.workshops.getLast().machines.forEach(m -> m.surges = m.soulTime = 0);
        room.souls = 1000;
        player.getInventory().setItem(STACK + 9, SoulBoost.items(9));
    }

    private static void onServer(Minecraft mc, BiConsumer<ServerPlayer, Room> action) {
        var server = mc.getSingleplayerServer();
        var id = mc.player.getUUID();
        server.submit(() -> {
            var player = server.getPlayerList().getPlayer(id);
            action.accept(player, ((CoreBlockEntity) player.serverLevel().getBlockEntity(core)).room());
        }).join();
    }

    @SubscribeEvent
    public static void rendered(RenderFrameEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        if (step == Step.IDLE || mc.getOverlay() != null) return;
        if (System.nanoTime() > deadline) throw new IllegalStateException("Surge smoke timeout: " + step + " " + mc.screen);
        if (!(mc.screen instanceof CoreScreen screen) || screen.getMenu().view.isEmpty()) return;
        var menu = screen.getMenu();
        if (menu.error != null && step.compareTo(Step.REFUSED) < 0) throw new IllegalStateException(menu.error.getString());
        var machines = menu.view.getList("machines", Tag.TAG_COMPOUND);
        if (machines.size() != 3) throw new IllegalStateException("Wrong workshop: " + menu.view);
        CompoundTag furnace = machines.getCompound(FURNACE), chamber = machines.getCompound(CHAMBER), inscriber = machines.getCompound(INSCRIBER);
        boolean carrying = !menu.getCarried().isEmpty();
        switch (step) {
            case OPEN -> {
                ClientSmoke.click(screen, icon(FURNACE), ICONS);
                step = Step.CHOOSE;
            }
            case CHOOSE -> {
                if (!furnace.getUUID("id").equals(screen.picked) || !menu.getSlot(STACK).hasItem() || furnace.getInt("surges") != 0) return;
                hover(mc, screen, slot(furnace), SLOT);
                shoot("SURGE_EMPTY", Step.EMPTY);
            }
            case EMPTY -> {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, STACK, 0, ClickType.PICKUP, mc.player);
                step = Step.HELD;
            }
            case HELD -> { // A frame later, as with any player: what a click does was settled when the icons were drawn.
                ClientSmoke.click(screen, icon(CHAMBER), ICONS); // Fills this one, and puts one into the slot of the picked one.
                step = Step.INSTALL;
            }
            case INSTALL -> {
                if (chamber.getInt("surges") != 6 || menu.getCarried().getCount() != 3) return;
                screen.mouseClicked(screen.getGuiLeft() + slot(furnace), screen.getGuiTop() + SLOT, 1);
                screen.mouseReleased(screen.getGuiLeft() + slot(furnace), screen.getGuiTop() + SLOT, 1);
                step = Step.SHARE;
            }
            case SHARE -> {
                if (furnace.getInt("surges") != 1 || menu.getCarried().getCount() != 2) return;
                mc.gameMode.handleInventoryMouseClick(menu.containerId, STACK, 0, ClickType.PICKUP, mc.player);
                mc.gameMode.handleInventoryMouseClick(menu.containerId, STACK, 0, ClickType.QUICK_MOVE, mc.player);
                step = Step.SHARED;
            }
            case SHARED -> {
                if (furnace.getInt("surges") != 3 || carrying || menu.getSlot(STACK).hasItem()) return;
                if (chamber.getInt("surges") != 6 || inscriber.getInt("surges") != 0) throw new IllegalStateException("Shared badly: " + machines);
                if (furnace.getBoolean("hungry") || chamber.getBoolean("hungry")) return;
                hover(mc, screen, slot(furnace), SLOT);
                shoot("SURGE_RUNNING", Step.PLAIN);
            }
            case PLAIN -> {
                hover(mc, screen, 200, 120);
                shoot("SURGE_PLAIN", Step.ICON);
            }
            case ICON -> {
                hover(mc, screen, icon(CHAMBER), ICONS);
                shoot("SURGE_ICON", Step.STARVE);
            }
            case STARVE -> {
                onServer(mc, (player, room) -> {
                    room.souls = 0;
                    room.workshops.getLast().machines.forEach(m -> m.soulTime = 0);
                });
                step = Step.HUNGRY;
            }
            case HUNGRY -> {
                if (!furnace.getBoolean("hungry") || !chamber.getBoolean("hungry")) return;
                hover(mc, screen, slot(furnace), SLOT);
                shoot("SURGE_HUNGRY", Step.NEVER);
                ClientSmoke.click(screen, icon(FURNACE), ICONS); // Not picked any more, so that the next click picks another one.
                ClientSmoke.click(screen, icon(FURNACE), ICONS);
            }
            case NEVER -> {
                if (!inscriber.getUUID("id").equals(screen.picked)) {
                    ClientSmoke.click(screen, icon(INSCRIBER), ICONS);
                    return;
                }
                hover(mc, screen, slot(inscriber), SLOT);
                shoot("SURGE_NEVER", Step.REFUSED);
            }
            case REFUSED -> {
                if (menu.error == null) {
                    if (!carrying) onServer(mc, (player, room) -> player.containerMenu.setCarried(SoulBoost.items(1)));
                    else ClientSmoke.click(screen, slot(inscriber), SLOT);
                    return;
                }
                shoot("SURGE_REFUSED", Step.NEXT);
            }
            case NEXT -> {
                if (++language == LANGUAGES.length) {
                    mc.player.closeContainer();
                    finish();
                    return;
                }
                onServer(mc, (player, room) -> {
                    player.containerMenu.setCarried(ItemStack.EMPTY);
                    stock(player, room);
                });
                ClientSmoke.language(mc, LANGUAGES[language]);
                menu.error = null;
                menu.errorUntil = 0;
                step = Step.OPEN;
            }
            case SHOOT -> {
                if (++frames < 0) return;
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(screenshots.resolve(shot + "_" + LANGUAGES[language] + ".png"));
                }
                step = after;
            }
            default -> { }
        }
    }

    private static final int ICONS = CoreScreen.MY + 9, SLOT = CoreScreen.BAR + 9;
    private static int icon(int machine) { return CoreScreen.RX + machine * 18 + 9; }
    /** Left of the buttons, which not every machine has all of. */
    private static int slot(CompoundTag machine) { return (machine.contains("copy") ? CoreScreen.PLUS : CoreScreen.TAKE) - 10; }

    private static void hover(Minecraft mc, CoreScreen screen, int x, int y) {
        ClientSmoke.point(mc, screen.getGuiLeft() + x, screen.getGuiTop() + y);
    }

    private static void shoot(String name, Step next) {
        shot = name;
        after = next;
        frames = -12;
        step = Step.SHOOT;
    }

    private static void finish() {
        step = Step.IDLE;
        AreaSmoke.start(core, screenshots); // Ends the game once it is through.
    }
}
