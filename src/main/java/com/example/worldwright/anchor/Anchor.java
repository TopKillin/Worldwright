package com.example.worldwright.anchor;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.Mth;

import javax.annotation.Nullable;

/**
 * A place that projects a faction's influence: a camp, outpost, village, fortress or capital.
 * Change it through {@code TerritoryData}, which marks the save as changed; the setters here do not.
 */
public final class Anchor {
    /** "Until" ticks that are not set. */
    public static final long NONE = -1;

    private final String id;
    private BlockPos pos;
    private String name;
    @Nullable
    private String owner;
    private AnchorTier tier;
    private float strength;
    private AnchorState state = AnchorState.ACTIVE;
    private long stateUntil = NONE;
    private long cooldownUntil = NONE;
    /** False for anchors placed by command without a core block. */
    private boolean hasCore;
    /**
     * A paper anchor: it exists in the data and projects influence, but its blocks aren't built yet, because a
     * faction founded, reclaimed or upgraded it while nobody had its chunks loaded. They are built when they load.
     */
    private boolean paper;
    /** The game tick it reached full strength, or {@link #NONE} while below it. */
    private long fullSince = NONE;
    /** The tier of the structure Worldwright built here, or null if it built none (a player's anchor, or not yet). */
    @Nullable
    private AnchorTier builtTier;
    /**
     * It stands beside a building the world made (an End city): Worldwright places only its core, never a structure of
     * its own.
     */
    private boolean bare;

    public Anchor(String id, BlockPos pos, String name, @Nullable String owner, AnchorTier tier, float strength, boolean hasCore) {
        this.id = id;
        this.pos = pos.immutable();
        this.name = name;
        this.owner = owner;
        this.tier = tier;
        this.strength = Mth.clamp(strength, 0, tier.maxStrength);
        this.hasCore = hasCore;
    }

    public String id() { return id; }
    public BlockPos pos() { return pos; }
    public String name() { return name; }
    /** The owning faction's id. Null for ruins. */
    @Nullable public String owner() { return owner; }
    public AnchorTier tier() { return tier; }
    public float strength() { return strength; }
    public AnchorState state() { return state; }
    /** The game tick the current state ends, or {@link #NONE}. */
    public long stateUntil() { return stateUntil; }
    /** No capture before this game tick, or {@link #NONE}. */
    public long cooldownUntil() { return cooldownUntil; }
    public boolean hasCore() { return hasCore; }
    public boolean paper() { return paper; }
    public long fullSince() { return fullSince; }
    @Nullable public AnchorTier builtTier() { return builtTier; }
    public boolean bare() { return bare; }

    public void setName(String name) { this.name = name; }
    public void setOwner(@Nullable String owner) { this.owner = owner; }
    public void setTier(AnchorTier tier) { this.tier = tier; this.strength = Math.min(strength, tier.maxStrength); }
    public void setStrength(float strength) { this.strength = Mth.clamp(strength, 0, tier.maxStrength); }
    public void setState(AnchorState state, long until) { this.state = state; this.stateUntil = until; }
    public void setCooldownUntil(long tick) { this.cooldownUntil = tick; }
    public void setHasCore(boolean hasCore) { this.hasCore = hasCore; }
    public void setPaper(boolean paper) { this.paper = paper; }
    public void setFullSince(long tick) { this.fullSince = tick; }
    public void setBuiltTier(@Nullable AnchorTier tier) { this.builtTier = tier; }
    public void setBare(boolean bare) { this.bare = bare; }
    /** Only {@code TerritoryData.moveAnchor} may call this: it also keeps its index by position right. */
    public void setPos(BlockPos pos) { this.pos = pos.immutable(); }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.put("pos", NbtUtils.writeBlockPos(pos));
        tag.putString("name", name);
        if (owner != null) tag.putString("owner", owner);
        tag.putString("tier", tier.id());
        tag.putFloat("strength", strength);
        tag.putString("state", state.id());
        if (stateUntil != NONE) tag.putLong("state_until", stateUntil);
        if (cooldownUntil != NONE) tag.putLong("cooldown_until", cooldownUntil);
        tag.putBoolean("core", hasCore);
        if (paper) tag.putBoolean("paper", true);
        if (fullSince != NONE) tag.putLong("full_since", fullSince);
        if (builtTier != null) tag.putString("built", builtTier.id());
        if (bare) tag.putBoolean("bare", true);
        return tag;
    }

    /** Null if the entry is broken. */
    @Nullable
    public static Anchor load(CompoundTag tag) {
        AnchorTier tier = AnchorTier.byId(tag.getString("tier"));
        BlockPos pos = NbtUtils.readBlockPos(tag, "pos").orElse(null);
        String id = tag.getString("id");
        if (tier == null || pos == null || id.isEmpty()) return null;
        Anchor anchor = new Anchor(id, pos, tag.getString("name"),
                tag.contains("owner") ? tag.getString("owner") : null, tier, tag.getFloat("strength"), tag.getBoolean("core"));
        anchor.state = AnchorState.byId(tag.getString("state"));
        anchor.stateUntil = tag.contains("state_until") ? tag.getLong("state_until") : NONE;
        anchor.cooldownUntil = tag.contains("cooldown_until") ? tag.getLong("cooldown_until") : NONE;
        anchor.paper = tag.getBoolean("paper");
        anchor.fullSince = tag.contains("full_since") ? tag.getLong("full_since") : NONE;
        anchor.builtTier = tag.contains("built") ? AnchorTier.byId(tag.getString("built")) : null;
        anchor.bare = tag.getBoolean("bare");
        return anchor;
    }
}
