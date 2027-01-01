package dev.appliedworkshops;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.model.data.ModelData;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Draws one machine twice: each side flat for the unfolded net, and the whole block as a turnable model.
 * Both use the machine's own model, so every side looks the way it does in the world. Relative sides are
 * front, back, left, right, top, bottom, as in {@link Workshop#faces}.
 */
final class FacePreview {
    /** The one way that is neither in nor out: the player wants nothing to pass there. */
    static final int CLOSED = 4;
    private static final String[] LETTERS = {"", "I", "O"};
    private static final int[] COLORS = {0x5a5d72, 0x1f78d1, 0xd9780f, 0x8b4fd0, 0x8a3a3a};
    static final int OUTLINE = 0xffffe27a;
    private static final int WHITE = 0xffffffff, PALE = 0xffa9b0cf, FREE = 0xffd5d9ea;
    private static final float HOME_YAW = -32, HOME_PITCH = 26;
    /** Side whose direction points up when the given side faces the viewer; this also folds the net correctly. */
    private static final int[] UP = {4, 4, 4, 4, 1, 0};

    private BlockState state;
    private ModelData about = ModelData.EMPTY;
    /** Drawn instead of a block that has no model, because code of its own does that in the world. */
    private ItemStack item = ItemStack.EMPTY;
    private boolean bare;
    private float turn;
    private int[] sides = {};
    private final Vector3f[] normals = new Vector3f[6];
    /** What the player dragged to, and what is drawn while easing towards it or towards a hidden side. */
    private float yaw = HOME_YAW, pitch = HOME_PITCH, shownYaw = yaw, shownPitch = pitch;
    private long lastFrame;
    /** How large it is drawn. */
    private float size = 35;

    /** As large as it can be turned round in a view of that width, which has its middle that far down. */
    void fit(int width, int middle) { size = Math.min((width - 2) * 4 / 7F, (middle - 2) * 7 / 6F); }

    void update(BlockState state, int[] sides, ModelData about, ItemStack item) {
        if (state != this.state) {
            bare = state.getRenderShape() != RenderShape.MODEL || blank(state, about);
            var front = MachinePolicy.front(state);
            // Items look north, like all models do. Only chests look south, as nobody tells them where they stand.
            turn = front.getAxis().isVertical() ? 0 : (state.getBlock() instanceof AbstractChestBlock ? 0 : 180) - front.toYRot();
        }
        this.state = state;
        this.about = about;
        this.item = item;
        if (Arrays.equals(this.sides, sides)) return;
        this.sides = sides.clone();
        for (int i = 0; i < 6; i++) normals[i] = Direction.values()[sides[i]].step();
    }

    static boolean blank(BlockState state, ModelData about) {
        try {
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            var random = RandomSource.create();
            for (var type : model.getRenderTypes(state, random, about)) {
                if (!model.getQuads(state, null, random, about, type).isEmpty()) return false;
                for (var side : Direction.values()) if (!model.getQuads(state, side, random, about, type).isEmpty()) return false;
            }
            return true;
        } catch (LinkageError | RuntimeException refused) {
            return false;
        }
    }

    void home() {
        yaw = shownYaw = HOME_YAW;
        pitch = shownPitch = HOME_PITCH;
    }

    void spin(float dx, float dy) {
        yaw = shownYaw = Mth.wrapDegrees(shownYaw + dx * 1.5F);
        pitch = shownPitch = Mth.clamp(shownPitch + dy * 1.5F, -90, 90);
    }

    /** Turns the block so this side faces the viewer upright, in a y-up, z-towards-viewer space. */
    Quaternionf facing(int side) {
        Vector3f n = normals[side], u = normals[UP[side]], r = new Vector3f(u).cross(n);
        return new Matrix3f(r, u, n).transpose().getNormalizedRotation(new Quaternionf());
    }

    private static Quaternionf turn(float yaw, float pitch) {
        return Axis.XP.rotationDegrees(pitch).mul(Axis.YP.rotationDegrees(yaw));
    }

    private Quaternionf view(float yaw, float pitch) { return turn(yaw, pitch).mul(facing(0)); }
    /** How it is seen right now. */
    Quaternionf view() { return view(shownYaw, shownPitch); }

    /** The side under a point given relative to the model's centre in GUI pixels, or -1. */
    int pick(double x, double y) {
        var view = view();
        for (int i = 0; i < 6; i++) {
            Vector3f n = new Vector3f(normals[i]).rotate(view);
            if (n.z < 0.02F) continue;
            Vector3f u = new Vector3f(normals[UP[i]]).rotate(view), r = new Vector3f(u).cross(n);
            double px = x / size - n.x / 2, py = -y / size - n.y / 2, det = r.x * u.y - u.x * r.y;
            double a = (px * u.y - u.x * py) / det, b = (r.x * py - px * r.y) / det;
            if (Math.abs(a) <= 0.5 && Math.abs(b) <= 0.5) return i;
        }
        return -1;
    }

    /** GUI offset of a side's centre from the model's centre, or null while that side is turned away. */
    int[] centre(int side) {
        Vector3f n = new Vector3f(normals[side]).rotate(view(shownYaw, shownPitch));
        return n.z < 0.2F ? null : new int[] {Math.round(n.x * size / 2), Math.round(-n.y * size / 2)};
    }

    /** What passes on one side: set by the player, found by itself, and set for nothing because the machine has no port there. Free is a port that nobody has set to anything yet. */
    record Use(int set, int auto, int idle, boolean free) {
        Use(int set, int auto, int idle) { this(set, auto, idle, false); }
        int all() { return set | auto; }
        boolean blank() { return (all() | idle) == 0 && !free; }
    }

    void cell(GuiGraphics g, int x, int y, int size, int side, Use use, boolean hot) {
        g.fill(x, y, x + size, y + size, 0xff000000 | COLORS[use.set]);
        if (use.auto != 0) corners(g, x, y, size, 7, 2, 0xff000000 | COLORS[use.all()]);
        if (use.free) corners(g, x, y, size, 5, 1, FREE);
        if (hot) g.renderOutline(x, y, size, size, OUTLINE);
        // One block of a multiblock may have a picture on it that is meant for several.
        var at = g.pose().last().pose();
        int left = Math.round(at.m30()) + x, top = Math.round(at.m31()) + y;
        g.enableScissor(left + 2, top + 2, left + size - 2, top + size - 2);
        block(g, x + size / 2.0F, y + size / 2.0F, 100, size - 4, facing(side), true);
        g.disableScissor();
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        g.fill(x + 2, y + 2, x + size - 2, y + size - 2, tint(use, hot));
        var font = Minecraft.getInstance().font;
        var letters = letters(use);
        g.drawString(font, letters, x + (size - font.width(letters) + 1) / 2, y + (size - 7) / 2, WHITE, true);
        g.pose().popPose();
    }

    /** "wanted" is a side pointed at in the net: if it is turned away, the model swings round to show it. */
    void model(GuiGraphics g, int x, int y, Use[] uses, int hovered, int wanted) {
        ease(wanted);
        var view = view();
        block(g, x, y, 150, size, view, false);
        for (int i = 0; i < 6; i++) {
            var use = uses[i];
            if (new Vector3f(normals[i]).rotate(view).z < 0.02F || (use.all() | use.idle) == 0 && i != hovered) continue;
            var pose = g.pose();
            pose.pushPose();
            pose.translate(x, y, 150);
            pose.mulPoseMatrix(new Matrix4f().scaling(size, -size, size));
            pose.mulPose(view);
            side(g, i, use, i == hovered, false);
            side(g, i, use, i == hovered, true);
            pose.popPose();
        }
        g.flush();
    }

    /** What passes on one side of a block around the origin, drawn on that side: its colour, or the letters that go on top. */
    void side(GuiGraphics g, int side, Use use, boolean hot, boolean letters) {
        var pose = g.pose();
        pose.pushPose();
        pose.mulPose(facing(side).conjugate());
        pose.translate(0, 0, 0.51F);
        pose.scale(1 / 24F, -1 / 24F, 1 / 24F); // Back to a y-down plane, 24 units across the side.
        if (letters) {
            var font = Minecraft.getInstance().font;
            var text = letters(use);
            pose.translate(0.5F, 0.5F, 0.2F);
            g.drawString(font, text, -font.width(text) / 2, -4, WHITE, false);
        } else {
            g.fill(-12, -12, 12, 12, tint(use, hot));
            pose.translate(0, 0, 0.1F);
            if (use.free && !hot) corners(g, -12, -12, 24, 6, 1, FREE);
            else if (hot || use.auto == 0) g.renderOutline(-12, -12, 24, 24, hot ? OUTLINE : 0xff000000 | COLORS[use.set]);
            else corners(g, -12, -12, 24, 7, 1, 0xff000000 | COLORS[use.all()]);
        }
        pose.popPose();
    }

    private static int tint(Use use, boolean hot) {
        if (use.all() != 0) return (hot ? 0xc0 : 0x90) << 24 | COLORS[use.all()];
        return use.idle != 0 ? (hot ? 0x60 : 0x30) << 24 | COLORS[use.idle] : hot ? 0x50ffffff : 0;
    }

    /** Laying them out takes far longer than drawing them, and there are only a few. */
    private static final Map<Use, Component> WRITTEN = new HashMap<>();
    private static Component letters(Use use) { return WRITTEN.computeIfAbsent(use, FacePreview::write); }
    /** What is set for nothing is struck out. */
    private static Component write(Use use) {
        var text = Component.empty();
        if (use.set == CLOSED) return text.append("×");
        for (int way = 1; way < 3; way++) {
            boolean used = (use.all() & way) != 0;
            if (!used && (use.idle & way) == 0) continue;
            if (!text.getSiblings().isEmpty()) text.append("/");
            text.append(Component.literal(LETTERS[way]).withStyle(style -> used ? style.withColor(WHITE) : style.withColor(PALE).withStrikethrough(true)));
        }
        return text;
    }

    private static void corners(GuiGraphics g, int x, int y, int size, int length, int width, int color) {
        for (int right = 0; right < 2; right++) {
            for (int low = 0; low < 2; low++) {
                int cx = x + right * size, cy = y + low * size, dx = 1 - 2 * right, dy = 1 - 2 * low;
                g.fill(Math.min(cx, cx + dx * length), Math.min(cy, cy + dy * width), Math.max(cx, cx + dx * length), Math.max(cy, cy + dy * width), color);
                g.fill(Math.min(cx, cx + dx * width), Math.min(cy, cy + dy * length), Math.max(cx, cx + dx * width), Math.max(cy, cy + dy * length), color);
            }
        }
    }

    void ease(int wanted) {
        float toYaw = yaw, toPitch = pitch;
        if (wanted >= 0 && new Vector3f(normals[wanted]).rotate(view(yaw, pitch)).z < 0.3F) {
            switch (wanted) {
                case 0 -> toYaw = HOME_YAW;
                case 1 -> toYaw = 180 + HOME_YAW;
                case 2 -> toYaw = 90 + HOME_YAW;
                case 3 -> toYaw = -90 - HOME_YAW;
                case 4 -> toPitch = 45;
                default -> toPitch = -45;
            }
            if (wanted < 4) toPitch = HOME_PITCH;
        }
        long now = Util.getMillis();
        float step = 1 - (float) Math.exp(-Math.min(now - lastFrame, 100) / 70.0);
        lastFrame = now;
        shownYaw = Mth.rotLerp(step, shownYaw, toYaw);
        shownPitch = Mth.lerp(step, shownPitch, toPitch);
    }

    private void block(GuiGraphics g, float x, float y, float z, float size, Quaternionf rotation, boolean flat) {
        g.flush(); // Everything queued so far keeps its own lighting.
        if (flat) Lighting.setupForFlatItems();
        else Lighting.setupFor3DItems();
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPoseMatrix(new Matrix4f().scaling(size, -size, size)); // Without the normals: in this version it is the light of the screen that is turned over.
        pose.mulPose(rotation);
        var mc = Minecraft.getInstance();
        try {
            if (bare && !item.isEmpty()) {
                var own = new PoseStack(); // It may be left in disorder.
                own.mulPoseMatrix(pose.last().pose());
                own.last().normal().set(pose.last().normal());
                own.mulPose(Axis.YP.rotationDegrees(turn));
                mc.getItemRenderer().renderStatic(item, ItemDisplayContext.NONE, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, own, g.bufferSource(), mc.level, 0);
            } else {
                pose.translate(-0.5F, -0.5F, -0.5F);
                mc.getBlockRenderer().renderSingleBlock(state, pose, g.bufferSource(), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, about, null);
            }
        } catch (LinkageError | RuntimeException refused) {
            // Then there are only the letters. In a set it may be any block, not just a machine.
        }
        pose.popPose();
        g.flush();
        Lighting.setupFor3DItems();
    }
}
