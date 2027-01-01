package dev.appliedworkshops;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** The box a player marked in the world, and the block it started from (or the one in charge of its structure). */
record Selection(ResourceKey<Level> dimension, BoundingBox box, BlockPos main) {
    static final Codec<Selection> CODEC = RecordCodecBuilder.create(i -> i.group(
            Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Selection::dimension),
            BoundingBox.CODEC.fieldOf("box").forGetter(Selection::box),
            BlockPos.CODEC.fieldOf("main").forGetter(Selection::main)).apply(i, Selection::new));

    boolean covers(GlobalPos at) { return at.dimension() == dimension && box.isInside(at.pos()); }
    static Vec3i size(BoundingBox box) { return new Vec3i(box.getXSpan(), box.getYSpan(), box.getZSpan()); }
}
