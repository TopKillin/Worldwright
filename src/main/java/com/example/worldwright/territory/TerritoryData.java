package com.example.worldwright.territory;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * All territory of one dimension: its cells and its anchors. Kept apart from chunk data,
 * so nothing here ever needs a chunk to be loaded.
 */
public final class TerritoryData extends SavedData {
    public static final String FILE = "worldwright_territory";
    /** Chunks per cell side for new worlds. A world keeps the size it started with. */
    public static final int DEFAULT_CELL_CHUNKS = 4;

    private int cellChunks = DEFAULT_CELL_CHUNKS;
    private final Long2ObjectMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final Map<String, Anchor> anchors = new LinkedHashMap<>();
    private final Map<BlockPos, Anchor> anchorsAt = new HashMap<>();
    /** Cells whose influence changed since the last time control was worked out. Not saved. */
    private final LongSet changedCells = new LongOpenHashSet();

    public static TerritoryData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(TerritoryData::new, TerritoryData::load), FILE);
    }

    public int cellChunks() { return cellChunks; }

    // ------------------------------------------------------------------ cells

    public long cellOf(BlockPos pos) { return CellPos.of(pos, cellChunks); }

    @Nullable
    public Cell cell(long pos) { return cells.get(pos); }

    @Nullable
    public Cell cellAt(BlockPos pos) { return cells.get(cellOf(pos)); }

    /** Only cells that hold something. */
    public Long2ObjectMap<Cell> cells() { return Long2ObjectMaps.unmodifiable(cells); }

    public void setInfluence(long pos, int faction, float value) {
        Cell cell = cells.get(pos);
        if (cell == null) {
            if (value <= 0) return;
            cell = new Cell();
            cells.put(pos, cell);
        }
        float before = cell.influence(faction);
        cell.setInfluence(faction, value);
        if (cell.influence(faction) == before) return;
        if (cell.isEmpty()) cells.remove(pos);
        changedCells.add(pos);
        setDirty();
    }

    public void setControl(long pos, int controller, boolean contested) {
        Cell cell = cells.get(pos);
        if (cell == null) return;
        if (cell.controller() == controller && cell.contested() == contested) return;
        cell.setControl(controller, contested);
        if (cell.isEmpty()) cells.remove(pos);
        setDirty();
    }

    /** Cells whose influence changed since {@link #clearChangedCells()}. */
    public LongSet changedCells() { return changedCells; }

    public void clearChangedCells() { changedCells.clear(); }

    // ------------------------------------------------------------------ anchors

    public Collection<Anchor> anchors() { return Collections.unmodifiableCollection(anchors.values()); }

    @Nullable
    public Anchor anchor(String id) { return anchors.get(id); }

    @Nullable
    public Anchor anchorAt(BlockPos pos) { return anchorsAt.get(pos); }

    /** The closest anchor within {@code maxDistance} blocks, or null. */
    @Nullable
    public Anchor nearestAnchor(BlockPos pos, double maxDistance) {
        Anchor nearest = null;
        double best = maxDistance * maxDistance;
        for (Anchor anchor : anchors.values()) {
            double distance = anchor.pos().distSqr(pos);
            if (distance <= best) {
                best = distance;
                nearest = anchor;
            }
        }
        return nearest;
    }

    /**
     * Adds a new active anchor. Its id comes from the name ("Fort Ashfall" → fort_ashfall), with a number added
     * if that id is taken. Null if another anchor already stands at that block.
     */
    @Nullable
    public Anchor addAnchor(BlockPos pos, String name, @Nullable String owner, AnchorTier tier, float strength, boolean hasCore) {
        if (anchorsAt.containsKey(pos)) return null;
        Anchor anchor = new Anchor(uniqueId(name), pos, name, owner, tier, strength, hasCore);
        anchors.put(anchor.id(), anchor);
        anchorsAt.put(anchor.pos(), anchor);
        setDirty();
        return anchor;
    }

    public boolean removeAnchor(Anchor anchor) {
        if (anchors.remove(anchor.id()) == null) return false;
        anchorsAt.remove(anchor.pos());
        setDirty();
        return true;
    }

    public void rename(Anchor anchor, String name) {
        anchor.setName(name);
        setDirty();
    }

    public void setOwner(Anchor anchor, @Nullable String owner) {
        anchor.setOwner(owner);
        setDirty();
    }

    public void setStrength(Anchor anchor, float strength) {
        anchor.setStrength(strength);
        if (anchor.strength() < anchor.tier().maxStrength) anchor.setFullSince(Anchor.NONE);
        setDirty();
    }

    public void setState(Anchor anchor, AnchorState state, long until) {
        anchor.setState(state, until);
        setDirty();
    }

    public void setCooldownUntil(Anchor anchor, long tick) {
        anchor.setCooldownUntil(tick);
        setDirty();
    }

    /** A new tier keeps the strength, down to the new tier's most. */
    public void setTier(Anchor anchor, AnchorTier tier) {
        anchor.setTier(tier);
        if (anchor.strength() < tier.maxStrength) anchor.setFullSince(Anchor.NONE);
        setDirty();
    }

    public void setHasCore(Anchor anchor, boolean hasCore) {
        anchor.setHasCore(hasCore);
        setDirty();
    }

    public void setPaper(Anchor anchor, boolean paper) {
        anchor.setPaper(paper);
        setDirty();
    }

    public void setBuiltTier(Anchor anchor, @Nullable AnchorTier tier) {
        anchor.setBuiltTier(tier);
        setDirty();
    }

    public void setBare(Anchor anchor, boolean bare) {
        anchor.setBare(bare);
        setDirty();
    }

    /** Moves an anchor to another block. False if another anchor stands there. */
    public boolean moveAnchor(Anchor anchor, BlockPos pos) {
        if (anchor.pos().equals(pos)) return true;
        if (anchorsAt.containsKey(pos) || anchors.get(anchor.id()) != anchor) return false;
        anchorsAt.remove(anchor.pos());
        anchor.setPos(pos);
        anchorsAt.put(anchor.pos(), anchor);
        setDirty();
        return true;
    }

    public void setFullSince(Anchor anchor, long tick) {
        if (anchor.fullSince() == tick) return;
        anchor.setFullSince(tick);
        setDirty();
    }

    /** Anchors owned by this faction, in this dimension. */
    public int countOwnedBy(String faction) {
        int count = 0;
        for (Anchor anchor : anchors.values()) if (faction.equals(anchor.owner())) count++;
        return count;
    }

    // ------------------------------------------------------------------ factions

    /**
     * Wipes a faction from this dimension before it leaves the registry: its influence and control
     * are cleared and its anchors become ownerless ruins. Returns how many anchors were ruined.
     */
    public int forgetFaction(String id, int index) {
        var iterator = cells.long2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().forget(index)) {
                changedCells.add(entry.getLongKey());
                if (entry.getValue().isEmpty()) iterator.remove();
            }
        }
        int ruined = 0;
        for (Anchor anchor : anchors.values()) {
            if (!id.equals(anchor.owner())) continue;
            anchor.setOwner(null);
            anchor.setStrength(0);
            anchor.setState(AnchorState.RUINED, Anchor.NONE);
            ruined++;
        }
        setDirty();
        return ruined;
    }

    // ------------------------------------------------------------------ saving

    private String uniqueId(String name) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "anchor";
        if (base.length() > 48) base = base.substring(0, 48);
        String id = base;
        for (int n = 2; anchors.containsKey(id); n++) id = base + "_" + n;
        return id;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("cell_chunks", cellChunks);
        ListTag cellList = new ListTag();
        for (Long2ObjectMap.Entry<Cell> entry : cells.long2ObjectEntrySet()) {
            CompoundTag cellTag = entry.getValue().save();
            cellTag.putLong("pos", entry.getLongKey());
            cellList.add(cellTag);
        }
        tag.put("cells", cellList);
        ListTag anchorList = new ListTag();
        for (Anchor anchor : anchors.values()) anchorList.add(anchor.save());
        tag.put("anchors", anchorList);
        return tag;
    }

    static TerritoryData load(CompoundTag tag, HolderLookup.Provider registries) {
        TerritoryData data = new TerritoryData();
        if (tag.contains("cell_chunks")) data.cellChunks = Math.max(1, tag.getInt("cell_chunks"));
        for (Tag entry : tag.getList("cells", Tag.TAG_COMPOUND)) {
            CompoundTag cellTag = (CompoundTag) entry;
            Cell cell = Cell.load(cellTag);
            if (!cell.isEmpty()) data.cells.put(cellTag.getLong("pos"), cell);
        }
        for (Tag entry : tag.getList("anchors", Tag.TAG_COMPOUND)) {
            Anchor anchor = Anchor.load((CompoundTag) entry);
            if (anchor == null || data.anchors.containsKey(anchor.id()) || data.anchorsAt.containsKey(anchor.pos())) continue;
            data.anchors.put(anchor.id(), anchor);
            data.anchorsAt.put(anchor.pos(), anchor);
        }
        return data;
    }
}
