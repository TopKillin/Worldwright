package com.example.worldwright.territory;

import net.minecraft.core.BlockPos;

/**
 * Cells are squares of {@code cellChunks} × {@code cellChunks} chunks. A cell's x/z are packed into one long,
 * the same way vanilla packs chunk positions.
 */
public final class CellPos {
    private CellPos() {}

    public static long pack(int x, int z) {
        return (x & 0xFFFFFFFFL) | ((z & 0xFFFFFFFFL) << 32);
    }

    public static int x(long packed) { return (int) packed; }
    public static int z(long packed) { return (int) (packed >>> 32); }

    /** The cell holding this block. Floor division, so negative coordinates land in the right cell. */
    public static long of(BlockPos pos, int cellChunks) {
        int blocks = cellChunks * 16;
        return pack(Math.floorDiv(pos.getX(), blocks), Math.floorDiv(pos.getZ(), blocks));
    }

    public static String toString(long packed) {
        return x(packed) + ", " + z(packed);
    }
}
