package com.finkkk.sable_quota.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

import java.util.UUID;

/**
 * 终端界面单条物理结构展示数据，用于服务端向客户端同步只读快照。
 */
public record TerminalStructureEntry(
        UUID structureId,
        UUID ownerId,
        String ownerName,
        boolean hasLocation,
        String dimension,
        int x,
        int y,
        int z,
        boolean loaded
) {

    public static final StreamCodec<FriendlyByteBuf, TerminalStructureEntry> STREAM_CODEC = StreamCodec.of(
            TerminalStructureEntry::encode,
            TerminalStructureEntry::decode);

    private static void encode(FriendlyByteBuf buffer, TerminalStructureEntry entry) {
        buffer.writeUUID(entry.structureId);
        buffer.writeUUID(entry.ownerId);
        buffer.writeUtf(entry.ownerName, 64);
        buffer.writeBoolean(entry.hasLocation);
        if (entry.hasLocation) {
            buffer.writeUtf(entry.dimension, 128);
            buffer.writeVarInt(entry.x);
            buffer.writeVarInt(entry.y);
            buffer.writeVarInt(entry.z);
        }
        buffer.writeBoolean(entry.loaded);
    }

    private static TerminalStructureEntry decode(FriendlyByteBuf buffer) {
        UUID structureId = buffer.readUUID();
        UUID ownerId = buffer.readUUID();
        String ownerName = buffer.readUtf(64);
        boolean hasLocation = buffer.readBoolean();
        String dimension = "";
        int x = 0;
        int y = 0;
        int z = 0;
        if (hasLocation) {
            dimension = buffer.readUtf(128);
            x = buffer.readVarInt();
            y = buffer.readVarInt();
            z = buffer.readVarInt();
        }
        boolean loaded = buffer.readBoolean();
        return new TerminalStructureEntry(structureId, ownerId, ownerName, hasLocation, dimension, x, y, z, loaded);
    }
}
