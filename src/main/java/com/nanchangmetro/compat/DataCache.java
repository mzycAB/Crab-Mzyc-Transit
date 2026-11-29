package com.nanchangmetro.compat;

import java.util.HashMap;
import java.util.Map;

/**
 * MTR 3 的 ClientCache 在本模组里只用到一个查询：
 * {@code platformIdToStation}（站台 → 所属车站）。
 * MTR 4 没有对应的缓存类，这里用同一份 {@link ClientData} 快照拼出来。
 */
public final class DataCache {

    /** 站台 id → 所属车站。 */
    public final Map<Long, Station> platformIdToStation = new HashMap<>();
}