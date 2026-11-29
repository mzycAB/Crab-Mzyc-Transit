package com.nanchangmetro.client;

import net.fabricmc.api.ClientModInitializer;

/**
 * Fabric 客户端入口（原 Forge 版靠 {@code Dist.CLIENT} 上的 {@code @EventBusSubscriber} 自动装配）。
 * <p>
 * 顺序说明：
 * <ol>
 *   <li>{@link ClientEvents} —— 渲染层 / 方块实体渲染器 / 资源重载监听；</li>
 *   <li>{@link PsdLineColorUpdater} —— 客户端 tick（线路色 / 站名跟随）+ 世界渲染事件（推进门动画、
 *       释放本帧淘汰贴图）；</li>
 *   <li>{@link NcmPsdToneBridge} —— 石斧右键兜底打开 mzycBetterMTR 的提示音界面；</li>
 *   <li>{@link ClientPacketHandlers} —— S2C 包接收（PIDS 时间样式同步）。</li>
 * </ol>
 */
public final class NanchangMetroClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ClientEvents.init();
        PsdLineColorUpdater.init();
        NcmPsdToneBridge.init();
        ClientPacketHandlers.init();
    }
}
