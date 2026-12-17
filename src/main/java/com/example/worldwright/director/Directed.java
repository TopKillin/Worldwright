package com.example.worldwright.director;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;

import java.util.Optional;

/**
 * The tag on every mob and NPC the director brought in, saved with the entity.
 *
 * @param anchor  the id of the anchor it belongs to
 * @param faction the faction it came for, or "" for ruin mobs
 * @param target  for raiders: the core they're going for
 */
public record Directed(String anchor, Job job, String faction, Optional<BlockPos> target) {
    /** What an entity without the tag reads as. Check {@code hasData} first. */
    public static final Directed NONE = new Directed("", Job.PATROL, "", Optional.empty());

    private static final Codec<Job> JOB = Codec.STRING.comapFlatMap(id -> {
        Job job = Job.byId(id);
        return job == null ? DataResult.error(() -> "unknown job " + id) : DataResult.success(job);
    }, Job::id);

    public static final Codec<Directed> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("anchor").forGetter(Directed::anchor),
            JOB.fieldOf("job").forGetter(Directed::job),
            Codec.STRING.fieldOf("faction").forGetter(Directed::faction),
            BlockPos.CODEC.optionalFieldOf("target").forGetter(Directed::target)
    ).apply(instance, Directed::new));
}
