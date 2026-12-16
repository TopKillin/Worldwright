package com.example.worldwright.network;

import com.example.worldwright.WorldwrightMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Who owns the cells around a player, for the border overlay. A square of {@link #SIZE} × {@link #SIZE} cells
 * centered on the player's cell, row by row from north-west. An empty payload turns the overlay off.
 *
 * @param owners  per cell: a faction index, {@link #NOBODY} or {@link #CONTESTED}
 * @param colors  per cell: the owner's RGB color (white when contested, 0 when nobody)
 */
public record CellsPayload(int centerX, int centerZ, int cellBlocks, int[] owners, int[] colors) implements CustomPacketPayload {
    /** Cells from the player's cell to each edge of the square. */
    public static final int REACH = 4;
    public static final int SIZE = REACH * 2 + 1;
    public static final int NOBODY = -1;
    public static final int CONTESTED = -2;
    public static final int CONTESTED_COLOR = 0xFFFFFF;

    public static final Type<CellsPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(WorldwrightMod.MODID, "cells"));
    public static final StreamCodec<FriendlyByteBuf, CellsPayload> CODEC = StreamCodec.of(CellsPayload::write, CellsPayload::read);

    public static CellsPayload off() {
        return new CellsPayload(0, 0, 0, new int[0], new int[0]);
    }

    public boolean isOff() { return owners.length == 0; }

    /** The owner at a grid spot (0..SIZE-1 each way), or NOBODY outside the grid. */
    public int owner(int gx, int gz) {
        return gx < 0 || gz < 0 || gx >= SIZE || gz >= SIZE || isOff() ? NOBODY : owners[gz * SIZE + gx];
    }

    public int color(int gx, int gz) {
        return colors[gz * SIZE + gx];
    }

    private static void write(FriendlyByteBuf buf, CellsPayload payload) {
        buf.writeVarInt(payload.owners.length);
        if (payload.isOff()) return;
        buf.writeInt(payload.centerX);
        buf.writeInt(payload.centerZ);
        buf.writeVarInt(payload.cellBlocks);
        for (int i = 0; i < payload.owners.length; i++) {
            buf.writeVarInt(payload.owners[i] + 2); // NOBODY and CONTESTED are negative
            buf.writeMedium(payload.colors[i]);
        }
    }

    private static CellsPayload read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count == 0) return off();
        if (count != SIZE * SIZE) throw new IllegalArgumentException("Expected " + SIZE * SIZE + " cells, got " + count);
        int x = buf.readInt(), z = buf.readInt(), blocks = buf.readVarInt();
        int[] owners = new int[count], colors = new int[count];
        for (int i = 0; i < count; i++) {
            owners[i] = buf.readVarInt() - 2;
            colors[i] = buf.readUnsignedMedium();
        }
        return new CellsPayload(x, z, blocks, owners, colors);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
