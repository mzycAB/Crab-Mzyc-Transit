package com.nanchangmetro.client;

import net.minecraft.core.BlockPos;

/**
 * 客户端的两个「打开界面」入口。
 * <p>
 * 存在的理由：服务端也会加载方块类（{@code BlockNcmPids} / {@code BlockNcmStationNameWall}），
 * 如果这些方块类里直接引用 {@code PidsTimeStyleScreen} / {@code StationNameConfigScreen}
 * （客户端类），专用服务端在解析方块类时会尝试加载 GUI 类而崩。
 * 原 Forge 版用 {@code DistExecutor.unsafeRunWhenOn(Dist.CLIENT, ...)} 隔离；
 * Fabric 没有 DistExecutor，改成「方块类只引用这个中立小类，JVM 只在真正执行到该分支时才解析屏幕类」。
 * <p>
 * 注意：本类的方法签名只用 {@link BlockPos}，不出现任何客户端类型 —— 否则隔离就失效。
 */
public final class ClientScreens {

    private ClientScreens() {
    }

    public static void openPidsStyle(BlockPos pos) {
        PidsTimeStyleScreen.open(pos);
    }

    public static void openStationNameConfig(BlockPos pos) {
        StationNameConfigScreen.open(pos);
    }
}
