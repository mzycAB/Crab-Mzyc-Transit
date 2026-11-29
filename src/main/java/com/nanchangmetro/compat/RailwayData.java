package com.nanchangmetro.compat;

import net.minecraft.core.BlockPos;

import java.util.Collection;

/**
 * MTR 3 {@code RailwayData} 里被本模组用到的两个静态查询：
 * 「离这个方块最近的站台」和「这个方块所在的车站」。
 * MTR 4 把这两件事搬到了 {@code org.mtr.MTRClient}，这里做一层转发。
 */
public final class RailwayData {

    /** 与 MTR 3 一致的搜索半径（水平逐级扩 1~5 格）。 */
    private static final int SEARCH_RADIUS = 5;

    private RailwayData() {
    }

    /**
     * 最近的站台 id；找不到返回 0（MTR 3 的约定）。
     * <p>
     * 参数里的 platforms / cache 是为了和原来的调用签名保持一致，实际数据以 MTR 4 的
     * 客户端数据为准。
     */
    public static long getClosePlatformId(Collection<Platform> platforms, DataCache cache, BlockPos pos) {
        try {
            final net.minecraft.core.BlockPos mappingPos = new net.minecraft.core.BlockPos(pos);
            final long[] found = {0L};
            // MTR 4 自己的吊板会先往站台方向下探几格再找（RenderRouteBase 的 platformSearchYOffset），
            // 这里依次试 0~4 格，避免吊板正好卡在搜索边界外。
            for (int down = 0; down <= 4 && found[0] == 0L; down++) {
                final net.minecraft.core.BlockPos searchPos = down == 0
                        ? mappingPos
                        : new net.minecraft.core.BlockPos(pos.below(down));
                org.mtr.MTRClient.findClosePlatform(searchPos, SEARCH_RADIUS,
                        platform -> found[0] = platform.getId());
            }
            if (found[0] != 0L) {
                return found[0];
            }

            // 兜底：直接扫客户端站台集合（findClosePlatform 内部比较器抛异常 / 匹配不到时）
            final org.mtr.core.data.Position position = new org.mtr.core.data.Position(
                    mappingPos.getX(), mappingPos.getY(), mappingPos.getZ());
            for (org.mtr.core.data.Platform platform
                    : org.mtr.client.MinecraftClientData.getInstance().platforms) {
                if (platform.closeTo(position, SEARCH_RADIUS)) {
                    return platform.getId();
                }
            }
            return 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    /** 这个方块所在的车站；不在任何车站范围内返回 null。 */
    public static Station getStation(Collection<Station> stations, DataCache cache, BlockPos pos) {
        try {
            final org.mtr.core.data.Station station =
                    org.mtr.MTRClient.findStation(new net.minecraft.core.BlockPos(pos));
            return station == null ? null : ClientData.station(station.getId());
        } catch (Throwable ignored) {
            return null;
        }
    }
}
