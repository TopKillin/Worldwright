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
 * @param target  for raiders and reinforcements: the core they're going for
 * @param rank    its rank, 1 to 5 ({@link Ranks}). Tags saved before ranks read as 1
 * @param march   for a member of a march: the tag of that march's present appearance, or "". A member whose tag no
 *                march has any more is a leftover: its march walked on without it
 */
public record Directed(String anchor, Job job, String faction, Optional<BlockPos> target, int rank, String march) {
    /** What an entity without the tag reads as. Check {@code hasData} first. */
    public static final Directed NONE = new Directed("", Job.PATROL, "", Optional.empty(), 1);

    public Directed(String anchor, Job job, String faction, Optional<BlockPos> target) {
        this(anchor, job, faction, target, 1);
    }

    public Directed(String anchor, Job job, String faction, Optional<BlockPos> target, int rank) {
        this(anchor, job, faction, target, rank, "");
    }

    /** Whether it belongs to a march, which looks after it instead of the director. */
    public boolean marching() { return !march.isEmpty(); }

    private static final Codec<Job> JOB = Codec.STRING.comapFlatMap(id -> {
        Job job = Job.byId(id);
        return job == null ? DataResult.error(() -> "unknown job " + id) : DataResult.success(job);
    }, Job::id);

    public static final Codec<Directed> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("anchor").forGetter(Directed::anchor),
            JOB.fieldOf("job").forGetter(Directed::job),
            Codec.STRING.fieldOf("faction").forGetter(Directed::faction),
            BlockPos.CODEC.optionalFieldOf("target").forGetter(Directed::target),
            Codec.intRange(1, Ranks.LEADER).optionalFieldOf("rank", 1).forGetter(Directed::rank),
            Codec.STRING.optionalFieldOf("march", "").forGetter(Directed::march)
    ).apply(instance, Directed::new));
}
