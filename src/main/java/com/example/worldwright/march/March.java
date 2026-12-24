package com.example.worldwright.march;

import com.example.worldwright.director.Job;
import com.example.worldwright.director.Ranks;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A group a faction sent somewhere. It has a place in the world and knows exactly who is in it, whether or not anyone
 * is near. Near players its members stand in the world as mobs and NPCs; elsewhere it is only this.
 * Change one only through {@link Marches}, which also marks {@link MarchData} for saving.
 */
public final class March {
    /** What a group is sent for, and which roster job its members are picked from. */
    public enum Kind {
        /** Goes for an enemy anchor. */
        RAID(Job.RAID),
        /** Fighters for an own anchor that was raided, who stay there. */
        HELP(Job.GARRISON),
        /** Strength carried from a strong own anchor to a weak one, with an escort. Lost if the escort dies. */
        SUPPLY(Job.PATROL),
        /** To another own anchor and back. */
        PATROL(Job.PATROL);

        public final Job roster;

        Kind(Job roster) { this.roster = roster; }

        public String id() { return name().toLowerCase(Locale.ROOT); }

        @Nullable
        public static Kind byId(String id) {
            for (Kind kind : values()) if (kind.id().equals(id)) return kind;
            return null;
        }
    }

    /** One member. While the group is in the world, {@link #entity} is its mob or NPC. */
    public static final class Member {
        public final String id;
        public final int rank;
        /** Health left, as a part of its most. */
        float health = 1;
        @Nullable
        UUID entity;
        /** It keeps to a way around something until this game tick. */
        long detourUntil;

        public Member(String id, int rank) {
            this.id = id;
            this.rank = rank;
        }

        public float health() { return health; }
    }

    final String id;
    final String faction;
    final Kind kind;
    /** The anchor it came from and goes back to, and the anchor it was sent to, by id. */
    String home;
    final String target;
    boolean returning;
    double x, y, z;
    /** Strength carried, for supplies. */
    float cargo;
    final List<Member> members = new ArrayList<>();

    // Not saved: after a restart every group starts out unseen.
    /** Set while its members stand in the world: every one of them carries this tag. New each time they appear. */
    @Nullable
    String tag;
    /** The game tick it got where it was going, or -1. */
    long arrivedAt = -1;
    /** How near it has come to where it's going, and when that last got better. */
    double nearest = Double.MAX_VALUE;
    long nearestAt;
    /** It stays unseen until this game tick. */
    long hiddenUntil;

    March(String id, String faction, Kind kind, String home, String target, BlockPos start) {
        this.id = id;
        this.faction = faction;
        this.kind = kind;
        this.home = home;
        this.target = target;
        this.x = start.getX() + 0.5;
        this.y = start.getY();
        this.z = start.getZ() + 0.5;
    }

    public String id() { return id; }
    public String faction() { return faction; }
    public Kind kind() { return kind; }
    public String home() { return home; }
    public String target() { return target; }
    public boolean returning() { return returning; }
    public float cargo() { return cargo; }
    public List<Member> members() { return List.copyOf(members); }
    public BlockPos pos() { return BlockPos.containing(x, y, z); }
    /** Whether its members stand in the world now. */
    public boolean seen() { return tag != null; }
    /** The id of the anchor it's walking to now. */
    public String goal() { return returning ? home : target; }

    public boolean hasLeader() {
        for (Member member : members) if (member.rank == Ranks.LEADER) return true;
        return false;
    }

    /** What its members cost, in points. The leader goes along for free. */
    public int points() {
        int points = 0;
        for (Member member : members) if (member.rank < Ranks.LEADER) points += Ranks.cost(member.rank);
        return points;
    }

    /** How hard it hits, in points, the leader too and the hurt less. */
    double force() {
        double force = 0;
        for (Member member : members) force += Ranks.cost(member.rank) * (0.25 + 0.75 * member.health);
        return force;
    }

    void turnBack() {
        returning = true;
        arrivedAt = -1;
        nearest = Double.MAX_VALUE;
    }

    CompoundTag save() {
        CompoundTag out = new CompoundTag();
        out.putString("id", id);
        out.putString("faction", faction);
        out.putString("kind", kind.id());
        out.putString("home", home);
        out.putString("target", target);
        if (returning) out.putBoolean("returning", true);
        out.putDouble("x", x);
        out.putDouble("y", y);
        out.putDouble("z", z);
        if (cargo > 0) out.putFloat("cargo", cargo);
        ListTag list = new ListTag();
        for (Member member : members) {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", member.id);
            entry.putInt("rank", member.rank);
            entry.putFloat("health", member.health);
            list.add(entry);
        }
        out.put("members", list);
        return out;
    }

    /** Null if the entry is broken. */
    @Nullable
    static March load(CompoundTag in) {
        Kind kind = Kind.byId(in.getString("kind"));
        if (kind == null || in.getString("id").isEmpty()) return null;
        March march = new March(in.getString("id"), in.getString("faction"), kind, in.getString("home"), in.getString("target"), BlockPos.ZERO);
        march.returning = in.getBoolean("returning");
        march.x = in.getDouble("x");
        march.y = in.getDouble("y");
        march.z = in.getDouble("z");
        march.cargo = in.getFloat("cargo");
        for (Tag element : in.getList("members", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) element;
            Member member = new Member(entry.getString("id"), Math.clamp(entry.getInt("rank"), 1, Ranks.LEADER));
            member.health = Math.clamp(entry.getFloat("health"), 0.01f, 1f);
            march.members.add(member);
        }
        return march;
    }
}
