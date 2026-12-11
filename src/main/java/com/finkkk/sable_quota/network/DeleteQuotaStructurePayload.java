package com.finkkk.sable_quota.network;

import com.finkkk.sable_quota.SableQuota;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * 客户端 → 服务端数据包：由 OP 在终端界面发起指定 UUID 物理结构的远程彻底删除请求。
 * 服务端收到后必须独立复核权限等级（≥ 2），绝不信任客户端传来的权限状态。
 */
public record DeleteQuotaStructurePayload(UUID structureId) implements CustomPacketPayload {

    public static final Type<DeleteQuotaStructurePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SableQuota.MODID, "delete_quota_structure"));

    public static final StreamCodec<FriendlyByteBuf, DeleteQuotaStructurePayload> STREAM_CODEC = StreamCodec.of(
            (buffer, payload) -> buffer.writeUUID(payload.structureId),
            buffer -> new DeleteQuotaStructurePayload(buffer.readUUID()));

    @Override
    public Type<DeleteQuotaStructurePayload> type() {
        return TYPE;
    }
}
