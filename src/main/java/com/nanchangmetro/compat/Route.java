package com.nanchangmetro.compat;

import java.util.Collections;
import java.util.List;

/**
 * MTR 3 风格的线路视图。MTR 4 的数据层换成了 SimplifiedRoute / Route 两套对象，
 * 本模组的渲染代码（色带 / 线路图 / 换乘牌）沿用原来「Route + 站台序列」的读法，
 * 这里把 MTR 4 的数据整理成同样的形状，避免把上万行渲染逻辑全部改写。
 */
public final class Route {

    /** 站台序列里的一项：站台 id + 所属车站 + 站名。 */
    public static final class RoutePlatform {
        public final long platformId;
        public final long stationId;
        public final String stationName;

        RoutePlatform(long platformId, long stationId, String stationName) {
            this.platformId = platformId;
            this.stationId = stationId;
            this.stationName = stationName == null ? "" : stationName;
        }
    }

    public final long id;
    public String name;
    public int color;
    public boolean isHidden;
    public List<RoutePlatform> platformIds = Collections.emptyList();

    /** 站序指纹：站台 id + 站名 + 目的地，变了才重建 {@link #platformIds}。 */
    long platformSignature = Long.MIN_VALUE;

    Route(long id) {
        this.id = id;
    }

    public boolean containsPlatformId(long platformId) {
        for (RoutePlatform routePlatform : platformIds) {
            if (routePlatform.platformId == platformId) {
                return true;
            }
        }
        return false;
    }

    public int getPlatformIdIndex(long platformId) {
        for (int i = 0; i < platformIds.size(); i++) {
            if (platformIds.get(i).platformId == platformId) {
                return i;
            }
        }
        return -1;
    }
}
