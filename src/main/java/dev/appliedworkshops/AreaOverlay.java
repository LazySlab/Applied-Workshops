package dev.appliedworkshops;
import static dev.appliedworkshops.CoreScreen.tr;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * What the selection tool shows: boxes in the world and a line of text under the crosshair. The boxes are drawn when
 * the level is finished, as AE2 does, so shader packs neither see nor swallow them.
 */
final class AreaOverlay {
    /** The tool's own colours: bright certus corners, fluix in between. */
    private static final int BLUE = 0xa0e0ff, PURPLE = 0xc088f5, PINK = 0xff8ced, RED = 0xff4d4d;
    private static final int FLIGHT = 450, LINGER = 350, SHOWN_BLOCKS = 256;

    /** Where an installation would stand, and what is in the way there. */
    private record Ghost(BlockPos corner, Vec3i size, List<BlockPos> blocks, @Nullable Component reason) {}
    private record Flight(ClientLevel level, AABB box, AABB core, boolean stored, long start) {}

    private static @Nullable BlockHitResult aimed;
    private static @Nullable Ghost ghost;
    private static @Nullable Flight flight;
    /** The marked box as drawn, always on its way to the real one, and when that changed last. */
    private static @Nullable AABB shown;
    private static long drawn, changed;
    private static @Nullable Selection last;
    /** Until then a click is taken for the second half of a double click on the screen that was there a moment ago. */
    private static long deaf;

    private AreaOverlay() {}

    static void init(IEventBus bus) {
        bus.addListener((RegisterGuiOverlaysEvent event) ->
                event.registerAbove(VanillaGuiOverlay.CROSSHAIR.id(), "selection_tool", (gui, g, partial, width, height) -> text(g)));
        MinecraftForge.EVENT_BUS.addListener(AreaOverlay::tick);
        MinecraftForge.EVENT_BUS.addListener(AreaOverlay::world);
        MinecraftForge.EVENT_BUS.addListener((InputEvent.InteractionKeyMappingTriggered event) -> {
            if (Util.getMillis() >= deaf) return;
            event.setSwingHand(false);
            event.setCanceled(true);
        });
    }

    /** The core is right behind its screen, and in creative one stray click breaks it. */
    static void screenGone() { deaf = Util.getMillis() + 500; }

    static void play(AreaTool.Moved moved) {
        flight = new Flight(Minecraft.getInstance().level, AABB.of(moved.box()), new AABB(moved.core()), moved.stored(), Util.getMillis());
    }

    private static ItemStack held(@Nullable LocalPlayer player) {
        if (player == null) return ItemStack.EMPTY;
        if (player.getMainHandItem().getItem() instanceof AreaTool) return player.getMainHandItem();
        return player.getOffhandItem().getItem() instanceof AreaTool ? player.getOffhandItem() : ItemStack.EMPTY;
    }

    private static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        ItemStack tool = held(mc.player);
        aimed = tool.isEmpty() ? null : AreaTool.aim(mc.player);
        var frame = AreaTool.frame(tool);
        Selection now = frame == null ? null : frame.selection();
        if (now != null && !now.equals(last)) changed = Util.getMillis();
        last = now;
        var placing = AreaTool.PLACING.get(tool);
        if (placing == null || aimed == null) {
            ghost = null;
            return;
        }
        BlockPos corner = AreaTool.corner(mc.level, aimed, placing.size());
        if (ghost == null || !ghost.corner.equals(corner) || !ghost.size.equals(placing.size()) || mc.player.tickCount % 10 == 0) {
            ghost = look(mc.level, mc.player, corner, placing.size());
        }
    }

    /** As far as this client can tell. The server looks again when the installation is put down. */
    private static Ghost look(ClientLevel level, LocalPlayer player, BlockPos corner, Vec3i size) {
        BoundingBox box = AreaTool.box(corner, size);
        AABB space = AABB.of(box);
        if (box.minY() < level.getMinBuildHeight() || box.maxY() >= level.getMaxBuildHeight() || !level.getWorldBorder().isWithinBounds(space)) {
            return new Ghost(corner, size, List.of(), tr("area_outside"));
        }
        var blocks = new ArrayList<BlockPos>();
        for (BlockPos pos : BlockPos.betweenClosed(corner, corner.offset(size).offset(-1, -1, -1))) {
            if (!Blueprint.yields(level.getBlockState(pos))) blocks.add(pos.immutable());
        }
        if (!blocks.isEmpty()) return new Ghost(corner, size, blocks, tr("area_in_way", AppliedWorkshops.name(level.getBlockState(blocks.get(0)))));
        for (Entity entity : level.getEntities((Entity) null, space, e -> e.blocksBuilding && !e.isSpectator())) {
            return new Ghost(corner, size, blocks, entity == player ? tr("area_inside") : tr("area_in_way", entity.getDisplayName()));
        }
        return new Ghost(corner, size, blocks, null);
    }

    // ---- Under the crosshair ----

    private static void text(GuiGraphics g) {
        var mc = Minecraft.getInstance();
        ItemStack tool = held(mc.player);
        if (tool.isEmpty() || mc.options.hideGui) return;
        var frame = AreaTool.frame(tool);
        if (AreaTool.PLACING.get(tool) != null) {
            if (ghost == null) line(g, 0, tr("area_aim"), 0xffffffff);
            else if (ghost.reason == null) line(g, 0, tr("area_put"), 0xffffffff);
            else {
                line(g, 0, ghost.reason, 0xffff8080);
                line(g, 1, tr("area_cancel"), 0xffd8e0f4);
            }
        } else if (frame == null) line(g, 0, tr("area_start"), 0xffffffff);
        else {
            Vec3i size = Selection.size(frame.selection().box());
            boolean here = frame.selection().dimension() == mc.level.dimension();
            line(g, 0, here ? tr("area_size", size.getX(), size.getY(), size.getZ(), CoreScreen.bays(frame.verdict().bays()))
                    : tr("area_away", size.getX(), size.getY(), size.getZ(), AppliedWorkshops.dimension(frame.selection().dimension().location())), 0xffffffff);
            Component reason = frame.verdict().reason();
            int fade = (int) Math.min(255, (changed + 6000 - Util.getMillis()) / 4);
            if (here && reason != null) line(g, 1, reason, 0xffff8080);
            else if (here && fade > 8 && tool == mc.player.getMainHandItem()) { // The core only asks for that one.
                line(g, 1, tr("area_next"), fade << 24 | 0xd8e0f4); // Only until it is known.
            }
        }
    }

    private static void line(GuiGraphics g, int row, Component text, int color) {
        var font = Minecraft.getInstance().font;
        int width = font.width(text), x = (g.guiWidth() - width) / 2, y = g.guiHeight() / 2 + 18 + row * 11;
        g.fill(x - 3, y - 2, x + width + 3, y + 9, (color >>> 24) * 2 / 5 << 24); // It has to be read in front of any machine.
        g.drawString(font, text, x, y, color);
    }

    // ---- In the world ----

    private static void world(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var mc = Minecraft.getInstance();
        ItemStack tool = held(mc.player);
        long now = Util.getMillis();
        if (flight != null && (flight.level != mc.level || now - flight.start > FLIGHT + LINGER)) flight = null;
        var frame = AreaTool.frame(tool);
        if (frame != null && (frame.selection().dimension() != mc.level.dimension() || AreaTool.PLACING.get(tool) != null)) frame = null;
        if (frame == null) shown = null;
        else {
            // Starts a little too large and closes in, then follows every change.
            AABB box = AABB.of(frame.selection().box());
            shown = shown == null ? box.inflate(0.5) : lerp(shown, box, 1 - Math.exp((drawn - now) / 60.0));
        }
        drawn = now;
        if (tool.isEmpty() && flight == null) return;
        var buffers = mc.renderBuffers().bufferSource();
        var pose = new PoseStack();
        // The one of the event is what makes the view sway, and the camera does not know that some mods tilt it.
        var view = new Matrix3f(RenderSystem.getInverseViewRotationMatrix()).invert();
        pose.mulPoseMatrix(new Matrix4f(view));
        pose.last().normal().mul(view);
        for (Pass pass : Pass.values()) {
            var brush = new Brush(pass, buffers.getBuffer(pass.type), pose.last(), event.getCamera().getPosition());
            if (frame != null) {
                brush.box(shown, BLUE, PURPLE, 1);
                for (BlockPos pos : first(frame.verdict().machines())) brush.block(pos, PINK, 1, false);
                for (BlockPos pos : first(frame.verdict().bad())) brush.block(pos, RED, 1, true);
            }
            if (ghost != null) {
                boolean fits = ghost.reason == null;
                brush.box(AABB.of(AreaTool.box(ghost.corner, ghost.size)), fits ? BLUE : RED, fits ? PURPLE : RED, 1);
                for (BlockPos pos : first(ghost.blocks)) brush.block(pos, RED, 1, true);
            } else if (!tool.isEmpty() && aimed != null && (mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.BLOCK)) {
                brush.block(aimed.getBlockPos(), 0xffffff, 0.6F, false); // The game only outlines what is within reach.
            }
            if (flight != null) {
                float progress = Math.min(1, (now - flight.start) / (float) FLIGHT), rest = 1 - progress;
                AABB box = lerp(flight.box, flight.core, flight.stored ? progress * progress : rest * rest);
                brush.box(box, BLUE, PURPLE, Math.min(1, (flight.start + FLIGHT + LINGER - now) / (float) LINGER));
            }
            buffers.endBatch(pass.type);
        }
    }

    private static List<BlockPos> first(List<BlockPos> blocks) { return blocks.subList(0, Math.min(blocks.size(), SHOWN_BLOCKS)); }

    private static AABB lerp(AABB a, AABB b, double t) {
        return new AABB(Mth.lerp(t, a.minX, b.minX), Mth.lerp(t, a.minY, b.minY), Mth.lerp(t, a.minZ, b.minZ),
                Mth.lerp(t, a.maxX, b.maxX), Mth.lerp(t, a.maxY, b.maxY), Mth.lerp(t, a.maxZ, b.maxZ));
    }

    /** Lines are drawn twice: faint where something is in front of them, then as they are. */
    private enum Pass {
        FACES(Types.faces("faces", false), 0, 1), GLOW(Types.faces("glow", true), 0, 1),
        HIDDEN(Types.lines("hidden", 2, true), 1, 0.45F), HIDDEN_CORNERS(Types.lines("hidden_corners", 4, true), 2, 0.45F),
        LINES(Types.lines("lines", 2, false), 1, 1), CORNERS(Types.lines("corners", 4, false), 2, 1);

        final RenderType type;
        final int weight;
        final float strength;
        Pass(RenderType type, int weight, float strength) {
            this.type = type;
            this.weight = weight;
            this.strength = strength;
        }
    }

    /** Positions are taken relative to the camera first, so nothing trembles far away from the middle of the world. */
    private record Brush(Pass pass, VertexConsumer out, PoseStack.Pose pose, Vec3 eye) {
        void box(AABB b, int corner, int middle, float alpha) {
            if (pass == Pass.FACES) faces(b.inflate(0.003), corner, 0.07F * alpha);
            else if (pass.weight > 0) edges(b, corner, middle, alpha);
        }
        void block(BlockPos pos, int color, float alpha, boolean filled) {
            AABB b = new AABB(pos).inflate(0.002);
            if (pass == Pass.GLOW && filled) faces(b, color, 0.28F);
            else if (pass.weight == 1) edges(b, color, color, alpha);
        }

        /** The thin pass draws whole edges, the thick one only the ends that make the corners. */
        private void edges(AABB b, int corner, int middle, float alpha) {
            boolean thick = pass.weight == 2;
            for (int axis = 0; axis < 3; axis++) {
                double length = axis == 0 ? b.getXsize() : axis == 1 ? b.getYsize() : b.getZsize(), end = thick ? Math.min(1, length * 0.3) : length / 2;
                for (int i = 0; i < 4; i++) {
                    boolean one = (i & 1) != 0, two = (i & 2) != 0;
                    double x = axis != 0 && one ? b.maxX : b.minX, y = axis != 1 && (axis == 0 ? one : two) ? b.maxY : b.minY, z = axis != 2 && two ? b.maxZ : b.minZ;
                    line(x, y, z, axis, 0, end, corner, thick ? corner : middle, alpha);
                    line(x, y, z, axis, length, length - end, corner, thick ? corner : middle, alpha);
                }
            }
        }
        private void line(double x, double y, double z, int axis, double from, double to, int color, int other, float alpha) {
            float dx = axis == 0 ? 1 : 0, dy = axis == 1 ? 1 : 0, dz = axis == 2 ? 1 : 0;
            vertex(x + dx * from, y + dy * from, z + dz * from, color, alpha).normal(pose.normal(), dx, dy, dz).endVertex();
            vertex(x + dx * to, y + dy * to, z + dz * to, other, alpha).normal(pose.normal(), dx, dy, dz).endVertex();
        }
        private void faces(AABB b, int color, float alpha) {
            for (int side = 0; side < 6; side++) {
                for (int i = 0; i < 4; i++) {
                    boolean u = i == 1 || i == 2, v = i > 1, w = side % 2 == 1;
                    boolean x = side < 2 ? w : u, y = side < 2 ? u : side < 4 ? w : v, z = side < 4 ? v : w;
                    vertex(x ? b.maxX : b.minX, y ? b.maxY : b.minY, z ? b.maxZ : b.minZ, color, alpha).endVertex();
                }
            }
        }
        private VertexConsumer vertex(double x, double y, double z, int color, float alpha) {
            return out.vertex(pose.pose(), (float) (x - eye.x), (float) (y - eye.y), (float) (z - eye.z))
                    .color((int) (255 * alpha * pass.strength) << 24 | color);
        }
    }

    private static final class Types extends RenderType {
        private Types() { super("", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 0, false, false, () -> {}, () -> {}); }

        static RenderType lines(String name, float width, boolean hidden) {
            return create("appliedworkshops_" + name, DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, 1536, false, false, CompositeState.builder()
                    .setShaderState(RENDERTYPE_LINES_SHADER).setLineState(new LineStateShard(OptionalDouble.empty()) {
                        @Override public void setupRenderState() { // The same share of the screen on every monitor.
                            RenderSystem.lineWidth(width * Math.max(1, Minecraft.getInstance().getWindow().getWidth() / 1920F));
                        }
                    }).setLayeringState(VIEW_OFFSET_Z_LAYERING).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                    .setDepthTestState(hidden ? GREATER_DEPTH_TEST : LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        }
        static RenderType faces(String name, boolean always) {
            return create("appliedworkshops_" + name, DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1536, false, false, CompositeState.builder()
                    .setShaderState(POSITION_COLOR_SHADER).setLayeringState(VIEW_OFFSET_Z_LAYERING).setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL).setDepthTestState(always ? NO_DEPTH_TEST : LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        }
    }
}
