package dev.appliedworkshops;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import guideme.scene.level.GuidebookLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.FaceInfo;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.pipeline.VertexConsumerWrapper;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws a whole installation as a model that can be turned and zoomed. The blocks that matter right now are solid, the others a thin
 * shell around them. All of it stands in the make-believe level of AE2's guide, so pipes and casings look the way they do in the world.
 */
final class SetPreview {
    private static final Logger LOG = LoggerFactory.getLogger(SetPreview.class);
    /** The model gets squeezed to this depth, or the far end of a big one would be behind the screen. */
    private static final float DEPTH = 90, SHELL = 0.3F, LARGEST = 34;

    private final Minecraft mc = Minecraft.getInstance();
    final FacePreview camera = new FacePreview();
    private @Nullable CompoundTag model;
    private BlockPos corner = BlockPos.ZERO;
    private Vec3i size = Vec3i.ZERO;
    private BlockPos[] cells = {};
    private BlockState[] states = {};
    private @Nullable Level level;
    private Direction front = Direction.NORTH;
    /** What to draw solid, and the cells in there. */
    private Collection<BoundingBox> lit = List.of();
    private Set<Integer> solid = Set.of();
    /** Chests and the like: there is nothing in their own model, somebody has to draw them every time. */
    private List<Integer> bare = List.of();
    /** Those that show what lies on them, and what the server has said about that. */
    private List<Integer> stands = List.of();
    private @Nullable ListTag laid;
    /** Both of them together, without those that do not take it. */
    private List<Integer> actors = List.of();
    /** Those that could not be drawn. Something else on one of them would not change that. */
    private final Set<Integer> refused = new HashSet<>();
    private @Nullable VertexBuffer bodies, shell;
    private boolean stale;
    private float zoom = 1, panX, panY, fit = 1;
    /** From the middle of the view to its sides, and as far up and down as nothing is written over it. */
    private float aside, above;

    /** One block of it, and the side of that which was hit. */
    record Spot(int place, Direction side) {}

    /** Takes over what the server has sent, if it is of this one. */
    boolean show(@Nullable CompoundTag sent, UUID id) {
        if (sent == null || !sent.getUUID("id").equals(id)) return false;
        if (sent == model) return true;
        boolean other = model == null || !model.getUUID("id").equals(id);
        model = sent;
        corner = BlockPos.of(sent.getLong("corner"));
        int[] edges = sent.getIntArray("size"), kinds = sent.getIntArray("cells");
        size = new Vec3i(edges[0], edges[1], edges[2]);
        cells = SetModel.cells(size);
        var lookup = mc.level.holderLookup(Registries.BLOCK);
        var palette = sent.getList("palette", Tag.TAG_COMPOUND).stream().map(state -> NbtUtils.readBlockState(lookup, (CompoundTag) state)).toList();
        states = IntStream.of(kinds).mapToObj(palette::get).toArray(BlockState[]::new);
        stage();
        stale = true;
        if (!other) return true;
        front = MachinePolicy.front(state(main()));
        if (front.getAxis().isVertical()) front = Direction.NORTH;
        home();
        return true;
    }
    /** The block that the player picked first. */
    int main() { return model.getInt("main"); }

    /** Puts everything up in there. Whatever does not take that well is only drawn as its state says. */
    private void stage() {
        level = null;
        laid = null;
        stands = List.of();
        refused.clear();
        try {
            var stage = new GuidebookLevel();
            for (int i = 0; i < cells.length; i++) if (!states[i].isAir()) stage.setBlock(corner.offset(cells[i]), states[i], Block.UPDATE_KNOWN_SHAPE);
            level = stage;
        } catch (LinkageError | RuntimeException other) {
            LOG.warn("Cannot use the level of the guide", other);
            return;
        }
        var tiles = model.getList("tiles", Tag.TAG_COMPOUND);
        for (int i = 0; i < tiles.size(); i++) {
            var pos = corner.offset(cells[tiles.getCompound(i).getInt("cell")]);
            try {
                var tile = level.getBlockEntity(pos);
                if (tile != null) tile.handleUpdateTag(tiles.getCompound(i).getCompound("told"), mc.level.registryAccess());
            } catch (LinkageError | RuntimeException refused) {
                LOG.debug("Cannot show all of the block at {}", pos, refused);
            }
        }
    }

    /** Takes what lies on the stands in there. That comes and goes, while the model stays the same. */
    void stands(ListTag now) {
        if (level == null || now == laid) return;
        laid = now;
        stands = new ArrayList<>();
        for (int i = 0; i < now.size(); i++) {
            int place = now.getCompound(i).getInt("at");
            var tile = state(place).isAir() ? null : level.getBlockEntity(corner.offset(Area.spot(place)));
            if (tile == null || mc.getBlockEntityRenderDispatcher().getRenderer(tile) == null) continue;
            try {
                tile.handleUpdateTag(now.getCompound(i).getCompound("told").copy(), mc.level.registryAccess());
                stands.add(index(Area.spot(place)));
            } catch (LinkageError | RuntimeException refused) {
                LOG.debug("Cannot show what lies on {}", state(place), refused);
            }
        }
        cast();
    }
    /** Where something lies for all to see. */
    List<Integer> stands() { return stands.stream().map(cell -> Area.place(cells[cell])).toList(); }
    private void cast() { actors = new ArrayList<>(Stream.concat(bare.stream(), stands.stream()).distinct().filter(cell -> !refused.contains(cell)).toList()); }

    /** For a view of that width, with so much room above and below its middle. */
    void fit(int width, float half) {
        if (above == half) return;
        aside = width / 2F;
        above = half;
        if (model != null) home();
    }

    /** Seen from where the most of it is in view, or else from its front. At first that is two of its four sides: one of them, and the next one to the right. */
    void face(ToIntFunction<Direction> worth) {
        front = Stream.iterate(front, Direction::getClockWise).limit(4).max(Comparator.comparingInt(side -> worth.applyAsInt(side) + worth.applyAsInt(Machine.side(side, 3)))).orElse(front);
        home();
    }
    /** As large as it fits. */
    private void home() {
        camera.update(Blocks.AIR.defaultBlockState(), sides(front), ModelData.EMPTY, ItemStack.EMPTY);
        camera.home();
        zoom = 1;
        panX = panY = 0;
        var view = camera.view();
        float wide = 0, high = 0;
        for (int i = 0; i < 8; i++) {
            var edge = new Vector3f((i & 1) * size.getX(), (i >> 1 & 1) * size.getY(), (i >> 2) * size.getZ()).sub(middle()).rotate(view);
            wide = Math.max(wide, Math.abs(edge.x));
            high = Math.max(high, Math.abs(edge.y));
        }
        fit = Math.min(LARGEST, Math.min((aside - 5) / wide, (above - 1) / high));
    }

    static int[] sides(Direction front) { return IntStream.range(0, 6).map(i -> Machine.side(front, i).ordinal()).toArray(); }

    BlockState state(int place) { return state(Area.spot(place)); }
    /** What is right in front of one of its sides, if that belongs to it as well. */
    BlockState beside(int place, Direction side) { return state(Area.spot(place).relative(side)); }
    private BlockState state(BlockPos spot) {
        return new BoundingBox(0, 0, 0, size.getX() - 1, size.getY() - 1, size.getZ() - 1).isInside(spot) ? states[index(spot)] : Blocks.AIR.defaultBlockState();
    }
    ModelData about(int place) {
        var pos = corner.offset(Area.spot(place));
        var scene = new Scene(null);
        return about(scene, pos, scene.getBlockState(pos));
    }
    /** For somebody who can only draw models and items. */
    ItemStack item(int place) { return bare.contains(index(Area.spot(place))) ? new ItemStack(state(place).getBlock()) : ItemStack.EMPTY; }
    private int index(Vec3i spot) { return spot.getX() + size.getX() * (spot.getZ() + size.getZ() * spot.getY()); }
    private Vector3f middle() { return new Vector3f(size.getX() / 2F, size.getY() / 2F, size.getZ() / 2F); }
    /** How large a block is on the screen. */
    float scale() { return fit * zoom; }

    /** Which blocks to draw solid. Without any, all of them. */
    void highlight(Collection<BoundingBox> boxes) {
        if (!stale && boxes.equals(lit)) return;
        lit = boxes;
        var now = new HashSet<Integer>();
        for (int i = 0; i < cells.length; i++) {
            var cell = cells[i];
            if (!states[i].isAir() && (boxes.isEmpty() || boxes.stream().anyMatch(box -> box.isInside(cell)))) now.add(i);
        }
        if (now.equals(solid)) return;
        solid = now;
        stale = true;
    }

    void spin(float dx, float dy) { camera.spin(dx, dy); }
    void shift(float dx, float dy) {
        float reach = Math.max(aside, above + 13) * zoom;
        panX = Mth.clamp(panX + dx, -reach, reach);
        panY = Mth.clamp(panY + dy, -reach, reach);
    }
    /** What is under the pointer stays there. */
    void zoom(float steps, float x, float y) {
        float before = zoom;
        float all = Math.min(1, (above - 1) / (middle().length() * fit)); // Turned on its end, a long one is higher than it was at first.
        zoom = Mth.clamp(zoom * (float) Math.pow(1.2, steps), all, 12);
        if (zoom <= 1) panX = panY = 0;
        else shift((x - panX) * (1 - zoom / before), (y - panY) * (1 - zoom / before));
    }

    /** The nearest of these boxes under a point, which is given from the middle of the view. */
    @Nullable Spot pick(double x, double y, Collection<BoundingBox> boxes) {
        var back = camera.view().conjugate(new Quaternionf());
        var from = new Vector3f((float) (x - panX) / scale(), (float) (panY - y) / scale(), 0).rotate(back).add(middle());
        var way = new Vector3f(0, 0, -1).rotate(back);
        Spot found = null;
        float nearest = Float.MAX_VALUE;
        for (var box : boxes) {
            float in = -Float.MAX_VALUE, out = Float.MAX_VALUE;
            var side = Direction.NORTH;
            for (var axis : Direction.Axis.values()) {
                float start = (float) axis.choose(from.x, from.y, from.z), step = (float) axis.choose(way.x, way.y, way.z);
                int low = axis.choose(box.minX(), box.minY(), box.minZ()), high = axis.choose(box.maxX(), box.maxY(), box.maxZ()) + 1;
                if (Math.abs(step) < 1e-5F) {
                    if (start < low || start > high) out = -Float.MAX_VALUE;
                    continue;
                }
                float a = ((step > 0 ? low : high) - start) / step, b = ((step > 0 ? high : low) - start) / step;
                if (a > in) {
                    in = a;
                    side = Direction.fromAxisAndDirection(axis, step > 0 ? Direction.AxisDirection.NEGATIVE : Direction.AxisDirection.POSITIVE);
                }
                out = Math.min(out, b);
            }
            if (in > out || in >= nearest) continue;
            nearest = in;
            // Just inside of where it was hit.
            var hit = new Vector3f(way).mul(in + 0.001F).add(from);
            found = new Spot(Area.place(new Vec3i(Mth.clamp(Mth.floor(hit.x), box.minX(), box.maxX()), Mth.clamp(Mth.floor(hit.y), box.minY(), box.maxY()),
                    Mth.clamp(Mth.floor(hit.z), box.minZ(), box.maxZ()))), side);
        }
        return found;
    }

    /** Where the middle of a box is on the screen, from the middle of the view. */
    float[] centre(BoundingBox box) {
        var at = new Vector3f(box.minX() + box.maxX() + 1, box.minY() + box.maxY() + 1, box.minZ() + box.maxZ() + 1).mul(0.5F).sub(middle()).rotate(camera.view());
        return new float[] {at.x * scale() + panX, panY - at.y * scale()};
    }

    /** For a number, on the side that is seen best. Null if other blocks are in front of them all, or it would look like theirs. */
    float[] label(int place) {
        var view = camera.view();
        var way = new Vector3f(0, 0, 0.25F).rotate(view.conjugate(new Quaternionf()));
        var spot = Area.spot(place);
        Vector3f found = null;
        Direction.Axis flat = null;
        float best = 0;
        for (var side : Direction.values()) {
            float near = side.step().rotate(view).z;
            var at = side.step().mul(0.51F).add(spot.getX() + 0.5F, spot.getY() + 0.5F, spot.getZ() + 0.5F);
            if (near <= best || !open(new Vector3f(at), way)) continue;
            best = near;
            found = at;
            flat = side.getAxis();
        }
        if (found == null) return null;
        found.sub(middle()).rotate(view);
        for (var axis : Direction.Axis.VALUES) { // Its upper right corner. The letter is in the middle.
            var along = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE).step().mul(0.3F).rotate(view);
            if (axis != flat) found.add(along.x + along.y < 0 ? along.negate() : along);
        }
        return new float[] {found.x * scale() + panX, panY - found.y * scale()};
    }
    /** Whether nothing solid is on the way from there to whoever looks at it. Pipes hide next to nothing. */
    private boolean open(Vector3f at, Vector3f way) {
        for (;; at.add(way)) {
            var spot = new BlockPos(Mth.floor(at.x), Mth.floor(at.y), Mth.floor(at.z));
            if (spot.getX() < 0 || spot.getY() < 0 || spot.getZ() < 0 || spot.getX() >= size.getX() || spot.getY() >= size.getY() || spot.getZ() >= size.getZ()) return true;
            if (solid.contains(index(spot)) && !AreaRules.carries(states[index(spot)])) return false;
        }
    }

    /** Relative to {@link #camera}. */
    private int side(Direction side) {
        for (int i = 0; i < 6; i++) if (Machine.side(front, i) == side) return i;
        throw new IllegalArgumentException();
    }
    /** Swings round until this side can be seen. */
    void ease(@Nullable Direction wanted) { camera.ease(wanted == null ? -1 : side(wanted)); }
    boolean faces(Direction side) { return side.step().rotate(camera.view()).z > 0.02F; }

    /** The solid blocks, then whatever belongs on their sides, and last the shell, or nobody could see through it. */
    void draw(GuiGraphics g, int x, int y, Runnable marks) {
        if (stale) build();
        g.flush();
        RenderSystem.clear(256, Minecraft.ON_OSX); // Depth only, and only inside the scissors.
        var pose = g.pose();
        pose.pushPose();
        place(pose, x, y);
        var at = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()).translate(middle().negate());
        RenderSystem.runAsFancy(() -> draw(bodies, RenderType.cutoutMipped(), at, 1));
        actors(g, pose);
        pose.popPose();
        marks.run();
        g.flush();
        RenderSystem.runAsFancy(() -> {
            // Only the nearest layer, or a thick wall would be darker than a thin one.
            RenderSystem.colorMask(false, false, false, false);
            draw(shell, RenderType.cutoutMipped(), at, 1);
            RenderSystem.colorMask(true, true, true, true);
            draw(shell, RenderType.translucent(), at, SHELL);
        });
        RenderSystem.clear(256, Minecraft.ON_OSX); // Whatever comes next lies on top.
    }

    /** Something flat on one side of a block, see {@link FacePreview#side}. */
    void mark(GuiGraphics g, int x, int y, int place, Direction side, FacePreview.Use use, boolean hot, boolean letters) {
        var pose = g.pose();
        pose.pushPose();
        place(pose, x, y);
        var spot = Area.spot(place);
        var middle = middle();
        pose.translate(spot.getX() + 0.5F - middle.x, spot.getY() + 0.5F - middle.y, spot.getZ() + 0.5F - middle.z);
        camera.side(g, side(side), use, hot, letters);
        pose.popPose();
    }

    /** What a side is there for, lying flat on it. */
    void item(GuiGraphics g, int x, int y, int place, Direction side, AEKey key) {
        var pose = g.pose();
        pose.pushPose();
        place(pose, x, y);
        var spot = Area.spot(place);
        var middle = middle();
        pose.translate(spot.getX() + 0.5F - middle.x, spot.getY() + 0.5F - middle.y, spot.getZ() + 0.5F - middle.z);
        pose.mulPose(camera.facing(side(side)).conjugate());
        pose.translate(0, 0, 0.53F);
        AEKeyRendering.drawOnBlockFace(pose, g.bufferSource(), key, 0.7F, LightTexture.FULL_BRIGHT, mc.level);
        pose.popPose();
    }

    /** All around a block, which may have next to nothing of its own to be seen. */
    void frame(GuiGraphics g, int x, int y, BoundingBox box, int color) {
        var pose = g.pose();
        pose.pushPose();
        place(pose, x, y);
        var middle = middle();
        pose.translate(-middle.x, -middle.y, -middle.z);
        // In the world lines are drawn a little smaller, as seen from the eye, to keep them off the blocks. On a screen that moves them towards its corner.
        pose.last().pose().scaleLocal(256 / 255F, 256 / 255F, 1);
        LevelRenderer.renderLineBox(pose, g.bufferSource().getBuffer(RenderType.lines()), box.minX(), box.minY(), box.minZ(), box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1,
                FastColor.ARGB32.red(color) / 255F, FastColor.ARGB32.green(color) / 255F, FastColor.ARGB32.blue(color) / 255F, 1);
        pose.popPose();
    }

    private void place(PoseStack pose, int x, int y) {
        float scale = scale(), radius = middle().length() * scale;
        pose.translate(x + panX, y + panY, 150);
        pose.scale(scale, -scale, scale * Math.min(1, DEPTH / radius));
        pose.mulPose(camera.view());
    }

    private static void draw(@Nullable VertexBuffer mesh, RenderType type, Matrix4f pose, float alpha) {
        if (mesh == null) return;
        type.setupRenderState();
        RenderSystem.setShaderColor(1, 1, 1, alpha);
        mesh.bind();
        mesh.drawWithShader(pose, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1, 1, 1, 1);
        type.clearRenderState();
    }

    private void actors(GuiGraphics g, PoseStack pose) {
        if (level == null) return;
        Lighting.setupLevel();
        for (var all = actors.iterator(); all.hasNext();) {
            int cell = all.next();
            if (!solid.contains(cell)) continue;
            var tile = level.getBlockEntity(corner.offset(cells[cell]));
            if (tile == null) continue;
            var middle = middle();
            var own = new PoseStack(); // Not all of them put back what they have moved.
            own.mulPose(pose.last().pose());
            own.last().normal().set(pose.last().normal());
            own.translate(cells[cell].getX() - middle.x, cells[cell].getY() - middle.y, cells[cell].getZ() - middle.z);
            try {
                mc.getBlockEntityRenderDispatcher().renderItem(tile, own, g.bufferSource(), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            } catch (LinkageError | RuntimeException failed) {
                all.remove(); // Not every time. It is still there, though, and can be picked.
                refused.add(cell);
                try {
                    g.flush();
                } catch (RuntimeException half) {
                    LOG.debug("{} was left half drawn", tile.getBlockState(), half);
                }
            }
        }
        g.flush();
        Lighting.setupFor3DItems();
    }

    private void build() {
        close();
        stale = false;
        bare = IntStream.range(0, cells.length).filter(this::bare).boxed().toList();
        cast();
        bodies = mesh(solid::contains, new Scene(solid::contains));
        shell = mesh(cell -> !solid.contains(cell), new Scene(null));
    }

    private @Nullable VertexBuffer mesh(IntPredicate part, Scene scene) {
        var whole = new Scene(null);
        var renderer = mc.getBlockRenderer();
        var random = RandomSource.create();
        var pose = new PoseStack();
        try (var bytes = new ByteBufferBuilder(1 << 16)) {
            var builder = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            var once = new Once(builder);
            for (int i = 0; i < cells.length; i++) {
                if (!part.test(i)) continue;
                var pos = corner.offset(cells[i]);
                var fluid = states[i].getFluidState();
                once.drawn.clear();
                pose.pushPose();
                pose.translate(cells[i].getX(), cells[i].getY(), cells[i].getZ());
                try {
                    if (!fluid.isEmpty()) renderer.renderLiquid(pos, scene, new Liquid(builder, cells[i].subtract(new Vec3i(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15))), states[i], fluid);
                    if (states[i].getRenderShape() == RenderShape.MODEL) {
                        var about = about(whole, pos, states[i]);
                        for (var type : renderer.getBlockModel(states[i]).getRenderTypes(states[i], random, about)) {
                            renderer.renderBatched(states[i], pos, scene, pose, once, true, random, about, type);
                        }
                    }
                } catch (LinkageError | RuntimeException refused) {
                    LOG.debug("Cannot draw {}", states[i], refused);
                }
                pose.popPose();
            }
            for (int cell : bare) if (part.test(cell) && !solid.contains(cell)) stub(cell, builder);
            var mesh = builder.build();
            if (mesh == null) return null;
            var buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
            buffer.bind();
            buffer.upload(mesh);
            VertexBuffer.unbind();
            return buffer;
        }
    }

    private boolean bare(int cell) {
        var state = states[cell];
        var pos = corner.offset(cells[cell]);
        var tile = level != null && state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
        if (tile == null || mc.getBlockEntityRenderDispatcher().getRenderer(tile) == null) return false;
        return state.getRenderShape() != RenderShape.MODEL || FacePreview.blank(state, about(new Scene(null), pos, state));
    }
    /** Whoever draws them only knows solid ones. Among the faint blocks their shape has to do, made of what flies off when they break. */
    private void stub(int cell, VertexConsumer to) {
        var state = states[cell];
        var at = cells[cell];
        try {
            var stuff = mc.getBlockRenderer().getBlockModel(state).getParticleIcon(ModelData.EMPTY);
            for (var box : state.getShape(level, corner.offset(at)).toAabbs()) for (var side : Direction.values()) {
                double[] edges = {box.minY, box.maxY, box.minZ, box.maxZ, box.minX, box.maxX}; // In the order of the sides.
                float shade = mc.level.getShade(side, true);
                for (int i = 0; i < 4; i++) {
                    var point = FaceInfo.fromFacing(side).getVertexInfo(i);
                    float x = (float) edges[point.xFace], y = (float) edges[point.yFace], z = (float) edges[point.zFace];
                    to.addVertex(at.getX() + x, at.getY() + y, at.getZ() + z).setColor(shade, shade, shade, 1)
                            .setUv(stuff.getU(side.getAxis() == Direction.Axis.X ? z : x), stuff.getV(side.getAxis() == Direction.Axis.Y ? z : 1 - y))
                            .setLight(LightTexture.FULL_BRIGHT).setNormal(side.getStepX(), side.getStepY(), side.getStepZ());
                }
            }
        } catch (LinkageError | RuntimeException refused) {
            LOG.debug("Cannot draw {}", state, refused);
        }
    }

    private ModelData about(Scene scene, BlockPos pos, BlockState state) {
        try {
            var tile = scene.getBlockEntity(pos);
            return mc.getBlockRenderer().getBlockModel(state).getModelData(scene, pos, state, tile == null ? ModelData.EMPTY : tile.getModelData());
        } catch (LinkageError | RuntimeException refused) {
            return ModelData.EMPTY;
        }
    }

    void close() {
        if (bodies != null) bodies.close();
        if (shell != null) shell.close();
        bodies = shell = null;
        stale = true;
    }

    /** Some models hand out all they have for each of the six sides. In the world nobody can tell, but here a faint one gets darker every time. */
    private static final class Once extends VertexConsumerWrapper {
        private final Set<BakedQuad> drawn = Collections.newSetFromMap(new IdentityHashMap<>());

        private Once(VertexConsumer parent) { super(parent); }

        @Override public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float[] brightness, float red, float green, float blue, float alpha, int[] light, int overlay, boolean own) {
            if (drawn.add(quad)) super.putBulkData(pose, quad, brightness, red, green, blue, alpha, light, overlay, own);
        }
    }

    /** Water and lava are drawn from the corner of their section, wherever that is by now. */
    private static final class Liquid extends VertexConsumerWrapper {
        private final Vec3i by;

        private Liquid(VertexConsumer parent, Vec3i by) {
            super(parent);
            this.by = by;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            super.addVertex(x + by.getX(), y + by.getY(), z + by.getZ());
            return this;
        }
    }

    /** All of it or a part, in bright light. What is left out is air, so nobody hides behind it. */
    private final class Scene implements BlockAndTintGetter {
        private final @Nullable IntPredicate part;

        private Scene(@Nullable IntPredicate part) { this.part = part; }

        @Override public BlockState getBlockState(BlockPos pos) {
            var spot = pos.subtract(corner);
            if (spot.getX() < 0 || spot.getY() < 0 || spot.getZ() < 0 || spot.getX() >= size.getX() || spot.getY() >= size.getY() || spot.getZ() >= size.getZ()) {
                return Blocks.AIR.defaultBlockState();
            }
            int cell = index(spot);
            return part == null || part.test(cell) ? states[cell] : Blocks.AIR.defaultBlockState();
        }
        @Override public @Nullable BlockEntity getBlockEntity(BlockPos pos) { return level == null || getBlockState(pos).isAir() ? null : level.getBlockEntity(pos); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public float getShade(Direction side, boolean shade) { return mc.level.getShade(side, shade); }
        @Override public LevelLightEngine getLightEngine() { return mc.level.getLightEngine(); }
        @Override public int getBlockTint(BlockPos pos, ColorResolver colors) { return mc.level.getBlockTint(mc.player.blockPosition(), colors); }
        @Override public int getBrightness(LightLayer layer, BlockPos pos) { return 15; }
        @Override public int getRawBrightness(BlockPos pos, int less) { return 15; }
        @Override public int getHeight() { return mc.level.getHeight(); }
        @Override public int getMinBuildHeight() { return mc.level.getMinBuildHeight(); }
    }
}
