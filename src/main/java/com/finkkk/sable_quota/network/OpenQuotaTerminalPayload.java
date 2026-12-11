package com.finkkk.sable_quota.network;

import com.finkkk.sable_quota.SableQuota;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端 → 客户端数据包：下发物理结构终端的最新快照并打开（或原地刷新）界面。
 */
public record OpenQuotaTerminalPayload(
        boolean operatorView,
        int viewerOwned,
        int viewerLimit,
        List<TerminalStructureEntry> entries,
        String feedbackMessage,
        boolean feedbackError
) implements CustomPacketPayload {

    public static final Type<OpenQuotaTerminalPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SableQuota.MODID, "open_quota_terminal"));

    /** 单次同步条目上限，防止异常超大存档造成数据包过载。 */
    private static final int MAX_ENTRIES = 8192;

    public static final StreamCodec<FriendlyByteBuf, OpenQuotaTerminalPayload> STREAM_CODEC = StreamCodec.of(
            OpenQuotaTerminalPayload::encode,
            OpenQuotaTerminalPayload::decode);

    @Override
    public Type<OpenQuotaTerminalPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, OpenQuotaTerminalPayload payload) {
        buffer.writeBoolean(payload.operatorView);
        buffer.writeVarInt(payload.viewerOwned);
        buffer.writeVarInt(payload.viewerLimit);
        int count = Math.min(payload.entries.size(), MAX_ENTRIES);
        buffer.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            TerminalStructureEntry.STREAM_CODEC.encode(buffer, payload.entries.get(i));
        }
        buffer.writeUtf(payload.feedbackMessage == null ? "" : payload.feedbackMessage, 512);
        buffer.writeBoolean(payload.feedbackError);
    }

    private static OpenQuotaTerminalPayload decode(FriendlyByteBuf buffer) {
        boolean operatorView = buffer.readBoolean();
        int viewerOwned = buffer.readVarInt();
        int viewerLimit = buffer.readVarInt();
        int count = Math.max(0, Math.min(buffer.readVarInt(), MAX_ENTRIES));
        List<TerminalStructureEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(TerminalStructureEntry.STREAM_CODEC.decode(buffer));
        }
        String feedbackMessage = buffer.readUtf(512);
        boolean feedbackError = buffer.readBoolean();
        return new OpenQuotaTerminalPayload(
                operatorView, viewerOwned, viewerLimit, List.copyOf(entries), feedbackMessage, feedbackError);
    }
}
