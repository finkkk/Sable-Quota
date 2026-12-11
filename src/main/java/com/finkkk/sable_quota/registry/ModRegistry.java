package com.finkkk.sable_quota.registry;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.item.QuotaPermitItem;
import com.finkkk.sable_quota.item.QuotaTerminalItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 集中注册本模组的物品与独立创造模式物品栏分类。
 */
public final class ModRegistry {

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SableQuota.MODID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, SableQuota.MODID);

    /** 物理结构终端：右键打开界面查看自己（或 OP 查看全服）的物理结构列表、坐标，并支持 OP 远程删除。 */
    public static final DeferredItem<QuotaTerminalItem> QUOTA_TERMINAL = ITEMS.register(
            "quota_terminal",
            () -> new QuotaTerminalItem(new Item.Properties().stacksTo(1)));

    /** 物理结构扩容许可：右键使用永久增加 1 个物理结构上限，受服务端配置的最大扩容上限约束。 */
    public static final DeferredItem<QuotaPermitItem> QUOTA_PERMIT = ITEMS.register(
            "quota_permit",
            () -> new QuotaPermitItem(new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON)));

    /** 独立的模组创造模式标签页，便于玩家与管理员快速查找本模组工具。 */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> SABLE_QUOTA_TAB =
            CREATIVE_MODE_TABS.register("main", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.sable_quota.main"))
                    .icon(() -> QUOTA_TERMINAL.get().getDefaultInstance())
                    .displayItems((parameters, output) -> {
                        output.accept(QUOTA_TERMINAL.get());
                        output.accept(QUOTA_PERMIT.get());
                    })
                    .build());

    private ModRegistry() {
    }

    /** 将物品与创造栏注册表挂载到模组事件总线。 */
    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        CREATIVE_MODE_TABS.register(modEventBus);
    }
}
