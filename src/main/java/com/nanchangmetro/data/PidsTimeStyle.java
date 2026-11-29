package com.nanchangmetro.data;

/**
 * PIDS 时间显示样式：全局设定，不是每个 PIDS 单独存。
 * <p>
 * 服务端把设定写进世界存档（{@link PidsTimeStyleData}），改动后广播给所有客户端；
 * 客户端只用一个静态字段供渲染器读取（{@code TileEntityNcmPids} 每秒取一次）。
 * 第一次进入模组（存档里没有这份数据）默认 {@link #GAME_TIME}。
 */
public final class PidsTimeStyle {

    /** 游戏时间（Minecraft 世界时间，只显示时间、不显示日期）。 */
    public static final int GAME_TIME = 0;
    /** 现实时间（系统时间，日期 + 时间）。 */
    public static final int REAL_TIME = 1;

    /** 客户端当前样式；默认游戏时间，收到服务端同步后覆盖。 */
    private static volatile int clientStyle = GAME_TIME;

    private PidsTimeStyle() {
    }

    public static int clientStyle() {
        return clientStyle;
    }

    public static void setClientStyle(int style) {
        clientStyle = clamp(style);
    }

    /** 只允许两个合法值，其它一律当游戏时间。 */
    public static int clamp(int style) {
        return style == REAL_TIME ? REAL_TIME : GAME_TIME;
    }
}
