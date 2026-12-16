package com.example.worldwright.territory;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;

import java.util.Arrays;

/**
 * One cell of land: each faction's influence there (0 to 100), and who controls it.
 * Only factions above 0 are kept, by their registry index, so empty wilderness costs nothing.
 * Change it through {@link TerritoryData}, which marks the save as changed.
 */
public final class Cell {
    /** No controller. */
    public static final int NOBODY = -1;

    private int[] factions = new int[0];
    private float[] influence = new float[0];
    private int controller = NOBODY;
    private boolean contested;

    public int size() { return factions.length; }
    /** The faction index of entry {@code i}. */
    public int factionAt(int i) { return factions[i]; }
    public float influenceAt(int i) { return influence[i]; }

    public float influence(int faction) {
        int i = find(faction);
        return i < 0 ? 0 : influence[i];
    }

    /** The controlling faction's index, or {@link #NOBODY}. While contested, the last owner stays on paper. */
    public int controller() { return controller; }
    public boolean contested() { return contested; }
    public boolean isEmpty() { return factions.length == 0 && controller == NOBODY; }

    /** 0 or less removes the faction from the cell. */
    void setInfluence(int faction, float value) {
        value = Math.min(value, 100);
        int i = find(faction);
        if (value <= 0) {
            if (i < 0) return;
            int last = factions.length - 1;
            factions[i] = factions[last];
            influence[i] = influence[last];
            factions = Arrays.copyOf(factions, last);
            influence = Arrays.copyOf(influence, last);
            return;
        }
        if (i < 0) {
            i = factions.length;
            factions = Arrays.copyOf(factions, i + 1);
            influence = Arrays.copyOf(influence, i + 1);
            factions[i] = faction;
        }
        influence[i] = value;
    }

    void setControl(int controller, boolean contested) {
        this.controller = controller;
        this.contested = contested;
    }

    /** Takes the faction out completely: its influence, and its control. */
    boolean forget(int faction) {
        boolean had = find(faction) >= 0;
        setInfluence(faction, 0);
        if (controller == faction) {
            controller = NOBODY;
            contested = false;
            had = true;
        }
        return had;
    }

    private int find(int faction) {
        for (int i = 0; i < factions.length; i++) if (factions[i] == faction) return i;
        return -1;
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putIntArray("f", factions);
        int[] bits = new int[influence.length];
        for (int i = 0; i < bits.length; i++) bits[i] = Float.floatToIntBits(influence[i]);
        tag.putIntArray("i", bits);
        if (controller != NOBODY) tag.putInt("c", controller);
        if (contested) tag.putBoolean("x", true);
        return tag;
    }

    static Cell load(CompoundTag tag) {
        Cell cell = new Cell();
        int[] factions = tag.getIntArray("f");
        int[] bits = tag.getIntArray("i");
        for (int i = 0; i < Math.min(factions.length, bits.length); i++) {
            float value = Float.intBitsToFloat(bits[i]);
            if (Float.isFinite(value)) cell.setInfluence(factions[i], Mth.clamp(value, 0, 100));
        }
        cell.controller = tag.contains("c") ? tag.getInt("c") : NOBODY;
        cell.contested = tag.getBoolean("x");
        return cell;
    }
}
