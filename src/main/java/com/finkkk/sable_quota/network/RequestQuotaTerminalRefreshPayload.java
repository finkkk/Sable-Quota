package com.finkkk.sable_quota.network;

import com.finkkk.sable_quota.SableQuota;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 → 服务端数据包：请求刷新当前终端界面的物理结构快照。
 */
public record RequestQuotaTerminalRefreshPayload() implements CustomPacketPayload {

    public static final RequestQuotaTerminalRefreshPayload INSTANCE = new RequestQuotaTerminalRefreshPayload();

    public static final Type<RequestQuotaTerminalRefreshPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SableQuota.MODID, "request_terminal_refresh"));

    public static final StreamCodec<FriendlyByteBuf, RequestQuotaTerminalRefreshPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<RequestQuotaTerminalRefreshPayload> type() {
        return TYPE;
    }
}
