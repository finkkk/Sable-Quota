package com.finkkk.sable_quota.client;

import com.finkkk.sable_quota.network.OpenQuotaTerminalPayload;
import net.minecraft.client.Minecraft;

/**
 * 客户端专属桥接入口：仅由 {@code FMLEnvironment.dist.isClient()} 保护路径调用，
 * 避免专用服务端加载任何 {@code net.minecraft.client.*} 类。
 */
public final class QuotaClientHooks {

    private QuotaClientHooks() {
    }

    /** 打开物理结构终端界面；若当前已打开则原地刷新数据并保留搜索与滚动状态。 */
    public static void openOrUpdateTerminal(OpenQuotaTerminalPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof QuotaTerminalScreen terminalScreen) {
            terminalScreen.applySnapshot(payload);
        } else {
            minecraft.setScreen(new QuotaTerminalScreen(payload));
        }
    }
}
