package com.example.worldwright.anchor;

import com.example.worldwright.api.AnchorStateChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.TerritoryData;
import com.example.worldwright.territory.Territories;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;

import javax.annotation.Nullable;

/**
 * Everything that happens to anchors: founding, raids, captures, razing, reclaiming and removal.
 * Each one changes the anchor only; the next influence pass moves the borders. Each one is written to the chronicle
 * and posted as an {@link AnchorStateChangedEvent}.
 */
public final class Conflicts {
    /** Why an event can't happen, in words for the player. */
    public static final class ConflictException extends Exception {
        public ConflictException(String message) { super(message); }
    }

    private Conflicts() {}

    /** A new active anchor with a little strength. Not allowed in a cell an enemy of the owner controls. */
    public static Anchor found(ServerLevel level, BlockPos pos, String name, Faction owner, AnchorTier tier,
                               boolean hasCore, String cause) throws ConflictException {
        TerritoryData data = TerritoryData.get(level);
        Cell cell = data.cellAt(pos);
        Faction controller = cell == null ? null : FactionRegistry.get(level.getServer()).byIndex(cell.controller());
        if (controller != null && controller != owner && controller.isEnemyOf(owner))
            throw new ConflictException("This land belongs to " + controller.name() + ", an enemy of " + owner.name());
        Anchor anchor = data.addAnchor(pos, name, owner.id(), tier, ConflictRules.current().foundStrength(), hasCore);
        if (anchor == null) throw new ConflictException("There is already an anchor at this block");
        log(level, Chronicle.FOUND, anchor, owner.id(), null, cause);
        Territories.updateFallen(level.getServer(), owner.id(), cause);
        return anchor;
    }

    /** Takes strength and halves what it projects for a while. {@code attacker} may be unknown. */
    public static void raid(ServerLevel level, Anchor anchor, @Nullable Faction attacker, String cause) throws ConflictException {
        notRuined(anchor);
        notOwner(anchor, attacker);
        ConflictRules rules = ConflictRules.current();
        TerritoryData data = TerritoryData.get(level);
        data.setStrength(anchor, anchor.strength() - rules.raidStrengthLoss());
        data.setState(anchor, AnchorState.RAIDED, level.getGameTime() + rules.raidTicks());
        log(level, Chronicle.RAID, anchor, attacker == null ? null : attacker.id(), anchor.owner(), cause);
    }

    /** A new owner. It keeps half the strength and projects only a quarter of it during the grace period. */
    public static void capture(ServerLevel level, Anchor anchor, Faction by, String cause) throws ConflictException {
        notRuined(anchor);
        notOwner(anchor, by);
        long now = level.getGameTime();
        if (anchor.cooldownUntil() != Anchor.NONE && now < anchor.cooldownUntil()) {
            long minutes = (anchor.cooldownUntil() - now + 1199) / 1200;
            throw new ConflictException(anchor.name() + " was captured recently; it can be captured again in " + minutes + " minute(s)");
        }
        ConflictRules rules = ConflictRules.current();
        TerritoryData data = TerritoryData.get(level);
        String previous = anchor.owner();
        data.setOwner(anchor, by.id());
        data.setStrength(anchor, anchor.strength() / 2);
        data.setState(anchor, AnchorState.CAPTURED, now + rules.captureGraceTicks());
        data.setCooldownUntil(anchor, now + rules.captureCooldownTicks());
        log(level, Chronicle.CAPTURE, anchor, by.id(), previous, cause);
        Territories.updateFallen(level.getServer(), previous, cause);
        Territories.updateFallen(level.getServer(), by.id(), cause);
    }

    /** Destroys it: no owner, no strength. The place and its history stay, and anyone can reclaim it. */
    public static void raze(ServerLevel level, Anchor anchor, @Nullable Faction by, String cause) throws ConflictException {
        notRuined(anchor);
        TerritoryData data = TerritoryData.get(level);
        String previous = anchor.owner();
        data.setOwner(anchor, null);
        data.setStrength(anchor, 0);
        data.setState(anchor, AnchorState.RUINED, Anchor.NONE);
        log(level, Chronicle.RAZE, anchor, by == null ? null : by.id(), previous, cause);
        Territories.updateFallen(level.getServer(), previous, cause);
    }

    /** A ruin gets a new owner and starts again from a little strength, safe from capture for the cooldown. */
    public static void reclaim(ServerLevel level, Anchor anchor, Faction by, String cause) throws ConflictException {
        if (anchor.state() != AnchorState.RUINED) throw new ConflictException(anchor.name() + " is not a ruin");
        ConflictRules rules = ConflictRules.current();
        TerritoryData data = TerritoryData.get(level);
        data.setOwner(anchor, by.id());
        data.setStrength(anchor, rules.reclaimStrength());
        data.setState(anchor, AnchorState.CAPTURED, level.getGameTime() + rules.captureGraceTicks());
        // Like a capture: the new owner gets time before anyone can take it from them.
        data.setCooldownUntil(anchor, level.getGameTime() + rules.captureCooldownTicks());
        log(level, Chronicle.RECLAIM, anchor, by.id(), null, cause);
        Territories.updateFallen(level.getServer(), by.id(), cause);
    }

    /**
     * Raises the anchor one tier, keeping its strength. A structure Worldwright built grows to the new tier's when its
     * chunks are loaded; a player's core is swapped for the new tier's at once if its chunk is loaded, or else when it
     * loads. Until then the anchor is paper.
     */
    public static void upgrade(ServerLevel level, Anchor anchor, String cause) throws ConflictException {
        notRuined(anchor);
        if (anchor.owner() == null) throw new ConflictException(anchor.name() + " has no owner");
        AnchorTier[] tiers = AnchorTier.values();
        if (anchor.tier().ordinal() == tiers.length - 1) throw new ConflictException(anchor.name() + " is already a " + anchor.tier().displayName());
        TerritoryData data = TerritoryData.get(level);
        data.setTier(anchor, tiers[anchor.tier().ordinal() + 1]);
        if (anchor.builtTier() != null) {
            // A structure Worldwright built grows outward the next time its chunks are loaded.
            data.setPaper(anchor, true);
        } else if (anchor.hasCore()) {
            data.setPaper(anchor, true);
            AnchorCores.buildCore(level, anchor);
        }
        log(level, Chronicle.UPGRADE, anchor, anchor.owner(), null, cause);
    }

    /** Takes the anchor out of the world completely, as an admin would. Its history stays in the chronicle. */
    public static void remove(ServerLevel level, Anchor anchor, String cause) {
        TerritoryData data = TerritoryData.get(level);
        long cell = data.cellOf(anchor.pos());
        data.removeAnchor(anchor);
        Chronicle.write(level, Chronicle.entry(level, Chronicle.ANCHOR_REMOVED).anchor(anchor, cell).from(anchor.owner()).cause(cause));
        Territories.updateFallen(level.getServer(), anchor.owner(), cause);
        NeoForge.EVENT_BUS.post(new AnchorStateChangedEvent(level, anchor, Chronicle.ANCHOR_REMOVED, null, anchor.owner(), cause));
    }

    private static void notRuined(Anchor anchor) throws ConflictException {
        if (anchor.state() == AnchorState.RUINED)
            throw new ConflictException(anchor.name() + " is a ruin; it can only be reclaimed");
    }

    private static void notOwner(Anchor anchor, @Nullable Faction faction) throws ConflictException {
        if (faction != null && faction.id().equals(anchor.owner()))
            throw new ConflictException(anchor.name() + " already belongs to " + faction.name());
    }

    private static void log(ServerLevel level, String type, Anchor anchor, @Nullable String faction, @Nullable String from, String cause) {
        long cell = TerritoryData.get(level).cellOf(anchor.pos());
        Chronicle.write(level, Chronicle.entry(level, type).anchor(anchor, cell).faction(faction).from(from).cause(cause));
        NeoForge.EVENT_BUS.post(new AnchorStateChangedEvent(level, anchor, type, faction, from, cause));
    }
}
