package com.nanchangmetro.compat;

import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.SimplifiedRoutePlatform;
import org.mtr.mod.client.MinecraftClientData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MTR 3 风格的客户端数据集合（ROUTES / STATIONS / PLATFORMS / DATA_CACHE）。
 * <p>
 * MTR 4 把这些数据拆成了 {@code Data} 里的若干集合 + {@code simplifiedRouteIdMap}，
 * 并且线路的站序只保留在 SimplifiedRoute 里。本模组的色带 / 吊板线路图 / 站名墙
 * 都按「线路对象 + 站台 id 序列」读取，所以在客户端 tick 里把 MTR 4 的数据整理成
 * 同样的形状，原渲染逻辑只改 import 就能继续用。
 * <p>
 * 包装对象按 id 复用（同一 id 永远返回同一个实例），这样原来的
 * {@code other == route} 这类引用比较仍然成立；字段每次 tick 原地刷新，
 * 线路改名 / 改色 / 调站序都能在同一 tick 内被 {@link #refresh()} 看到。
 */
public final class ClientData {

    public static volatile List<Route> ROUTES = Collections.emptyList();
    public static volatile List<Station> STATIONS = Collections.emptyList();
    public static volatile List<Platform> PLATFORMS = Collections.emptyList();
    public static volatile DataCache DATA_CACHE = new DataCache();

    private static final Map<Long, Route> ROUTE_MAP = new HashMap<>();
    private static final Map<Long, Station> STATION_MAP = new HashMap<>();
    private static final Map<Long, Platform> PLATFORM_MAP = new HashMap<>();

    /** 复用容器，避免每 tick 分配集合。 */
    private static final Set<Long> SEEN = new HashSet<>();
    private static final Map<Long, org.mtr.core.data.Route> NATIVE_ROUTES = new HashMap<>();
    private static int platformMapRefreshCounter;

    /**
     * 全部站名 / 线路数据指纹，在 {@link #refresh()} 的末尾用「已经刷新好的视图对象」算一次。
     * <p>
     * 原先 {@code RenderNanchangPSDDiaoban.tickStations()}、{@code NcmSignBoards.tick()}、
     * {@code PsdLineColor.tick()} 各自在客户端 tick 里再遍历一遍全部车站 / 线路，
     * 大线路网下同一 tick 要全量扫 3 次（线路还要逐站扫 platformIds）。这里合并成一次，
     * 消费者只读结果 —— 公式与原来的逐字一致，判定结果不变。
     */
    private static long stationSignature = 1L;
    private static long lineSignature = 1L;

    private ClientData() {
    }

    /**
     * 客户端每个 tick 调用一次。只做「按 id 更新字段」，集合成员不变时不重建 List，
     * 不产生长期驻留的垃圾。
     */
    public static void refresh() {
        final MinecraftClientData data;
        try {
            data = MinecraftClientData.getInstance();
        } catch (Throwable throwable) {
            return;
        }
        if (data == null) {
            return;
        }

        boolean stationsChanged = false;
        boolean platformsChanged = false;
        boolean routesChanged = false;

        SEEN.clear();
        for (org.mtr.core.data.Station station : data.stations) {
            final long id = station.getId();
            SEEN.add(id);
            Station view = STATION_MAP.get(id);
            if (view == null) {
                view = new Station(id);
                STATION_MAP.put(id, view);
                stationsChanged = true;
            }
            view.name = station.getName();
            view.color = station.getColor();
        }
        if (SEEN.size() != STATION_MAP.size()) {
            STATION_MAP.keySet().removeIf(id -> !SEEN.contains(id));
            stationsChanged = true;
        }
        if (stationsChanged) {
            STATIONS = List.copyOf(STATION_MAP.values());
        }

        SEEN.clear();
        for (org.mtr.core.data.Platform platform : data.platforms) {
            final long id = platform.getId();
            SEEN.add(id);
            Platform view = PLATFORM_MAP.get(id);
            if (view == null) {
                view = new Platform(id);
                PLATFORM_MAP.put(id, view);
                platformsChanged = true;
            }
            view.name = platform.getName();
        }
        if (SEEN.size() != PLATFORM_MAP.size()) {
            PLATFORM_MAP.keySet().removeIf(id -> !SEEN.contains(id));
            platformsChanged = true;
        }
        if (platformsChanged) {
            PLATFORMS = List.copyOf(PLATFORM_MAP.values());
        }

        SEEN.clear();
        // MTR 4 客户端真正同步下来的线路数据只有 {@link SimplifiedRoute}
        // （{@code data.routes} / {@code platform.routes} 在客户端是空的，
        // 线路图 / 方向牌也都从 simplifiedRouteIdMap 取数据），所以这里以它为主。
        for (SimplifiedRoute simplifiedRoute : data.simplifiedRouteIdMap.values()) {
            final long id = simplifiedRoute.getId();
            SEEN.add(id);
            Route view = ROUTE_MAP.get(id);
            if (view == null) {
                view = new Route(id);
                ROUTE_MAP.put(id, view);
                routesChanged = true;
            }
            view.name = simplifiedRoute.getName();
            view.color = simplifiedRoute.getColor();
            view.isHidden = false;
            updatePlatforms(view, simplifiedRoute);
        }
        // 兜底：如果客户端也有完整 Route 对象（data.routes / 站台 routes），
        // 用它补上隐藏标记，并覆盖 simplifiedRouteIdMap 里缺的线路。
        final Map<Long, org.mtr.core.data.Route> nativeRoutes = NATIVE_ROUTES;
        nativeRoutes.clear();
        for (org.mtr.core.data.Route route : data.routes) {
            nativeRoutes.put(route.getId(), route);
        }
        for (org.mtr.core.data.Platform platform : data.platforms) {
            for (org.mtr.core.data.Route route : platform.routes) {
                nativeRoutes.putIfAbsent(route.getId(), route);
            }
        }
        for (org.mtr.core.data.Route route : nativeRoutes.values()) {
            final long id = route.getId();
            Route view = ROUTE_MAP.get(id);
            if (!SEEN.contains(id)) {
                SEEN.add(id);
                if (view == null) {
                    view = new Route(id);
                    ROUTE_MAP.put(id, view);
                    routesChanged = true;
                }
                view.name = route.getName();
                view.color = route.getColor();
                updatePlatforms(view, data.simplifiedRouteIdMap.get(id));
            }
            if (view != null) {
                view.isHidden = route.getHidden();
            }
        }
        if (SEEN.size() != ROUTE_MAP.size()) {
            ROUTE_MAP.keySet().removeIf(id -> !SEEN.contains(id));
            routesChanged = true;
        }
        if (routesChanged) {
            ROUTES = List.copyOf(ROUTE_MAP.values());
        }

        // 站台 → 车站的映射只在集合变化或每 20 tick 重建一次（数据量大，不必每 tick 全量刷）
        if (platformsChanged || stationsChanged || routesChanged || ++platformMapRefreshCounter >= 20) {
            platformMapRefreshCounter = 0;
            rebuildPlatformToStation(data);
        }

        // 指纹必须放在「所有视图字段都更新完」之后：字段一改，本 tick 的消费者就能看到新值。
        // 遍历 STATION_MAP / ROUTE_MAP 而不是 List，迭代顺序与 STATIONS / ROUTES 完全一致
        // （那两个 List 就是这两个 Map 的 values() 快照），所以指纹与原来的逐字等价。
        long stationSig = 1L;
        for (Station view : STATION_MAP.values()) {
            stationSig = stationSig * 31 + view.id;
            stationSig = stationSig * 31 + (view.name == null ? 0 : view.name.hashCode());
        }
        stationSignature = stationSig;

        long lineSig = 1L;
        for (Route view : ROUTE_MAP.values()) {
            lineSig = lineSig * 31 + view.id;
            lineSig = lineSig * 31 + (view.color & 0xFFFFFF);
            lineSig = lineSig * 31 + (view.isHidden ? 1 : 0);
            lineSig = lineSig * 31 + (view.name == null ? 0 : view.name.hashCode());
            lineSig = lineSig * 31 + view.platformIds.size();
            for (Route.RoutePlatform routePlatform : view.platformIds) {
                lineSig = lineSig * 31 + routePlatform.platformId;
                lineSig = lineSig * 31 + (routePlatform.stationName == null
                        ? 0 : routePlatform.stationName.hashCode());
            }
        }
        lineSignature = lineSig;
    }

    private static void updatePlatforms(Route view, SimplifiedRoute simplifiedRoute) {
        if (simplifiedRoute == null) {
            if (!view.platformIds.isEmpty()) {
                view.platformIds = Collections.emptyList();
            }
            return;
        }

        final List<SimplifiedRoutePlatform> source = simplifiedRoute.getPlatforms();
        long signature = source.size();
        for (SimplifiedRoutePlatform platform : source) {
            signature = signature * 31 + platform.getPlatformId();
            signature = signature * 31 + (platform.getStationName() == null ? 0 : platform.getStationName().hashCode());
            signature = signature * 31 + (platform.getDestination() == null ? 0 : platform.getDestination().hashCode());
        }
        if (signature == view.platformSignature) {
            return;
        }
        view.platformSignature = signature;

        final List<Route.RoutePlatform> platforms = new ArrayList<>(source.size());
        for (SimplifiedRoutePlatform platform : source) {
            platforms.add(new Route.RoutePlatform(platform.getPlatformId(), platform.getStationId(),
                    platform.getStationName()));
        }
        view.platformIds = platforms;
    }

    private static void rebuildPlatformToStation(MinecraftClientData data) {
        final Map<Long, Station> map = DATA_CACHE.platformIdToStation;
        map.clear();

        // 优先用 SimplifiedRoute 的 platformId → stationId（MTR 4 同步完成后一定有）
        for (SimplifiedRoute simplifiedRoute : data.simplifiedRouteIdMap.values()) {
            for (SimplifiedRoutePlatform platform : simplifiedRoute.getPlatforms()) {
                final Station station = STATION_MAP.get(platform.getStationId());
                if (station != null) {
                    map.put(platform.getPlatformId(), station);
                }
            }
        }

        // 再补上站台自身记录的车站（覆盖没被任何线路使用的站台）
        for (org.mtr.core.data.Platform platform : data.platforms) {
            if (map.containsKey(platform.getId())) {
                continue;
            }
            final org.mtr.core.data.Station station = platform.area;
            if (station != null) {
                final Station view = STATION_MAP.get(station.getId());
                if (view != null) {
                    map.put(platform.getId(), view);
                }
            }
        }
    }

    /** 按 id 取包装对象（MTR 4 的对象 → 本模组视图）。 */
    public static Station station(long id) {
        return STATION_MAP.get(id);
    }

    /** 当前全部站名指纹（本次 tick 的 {@link #refresh()} 算好的，消费者直接读）。 */
    public static long stationSignature() {
        return stationSignature;
    }

    /** 当前线路数据指纹（颜色 / 隐藏 / 线路名 / 站序），同样是本次 tick 算好的。 */
    public static long lineSignature() {
        return lineSignature;
    }
}
