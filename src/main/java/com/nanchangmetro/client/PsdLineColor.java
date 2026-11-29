package com.nanchangmetro.client;

import com.nanchangmetro.compat.ClientData;
import com.nanchangmetro.compat.RailwayData;
import com.nanchangmetro.compat.Route;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * 屏蔽门色带的「当前线路颜色」，来源是 MTR 自己的线路数据（{@link Route#color}），
 * 和 MTR 屏蔽门吊板顶部那条色带（{@code ClientCache#getColorStrip} →
 * {@code RouteMapGenerator#generateColorStrip}）同源。
 * <p>
 * MTR 生成色带时的规则（反汇编 3.6.3 {@code generateColorStrip} /
 * {@code getRouteStream}）：先筛出「包含这个站台且没被隐藏」的线路，
 * <b>按 color 升序</b>（同色再按 {@link Route#compareTo}）排，同一颜色只留一次，
 * 优先取「这个站台不是该线路终点站」的那些线路（{@code index < platformIds.size()-1}），
 * 这一组为空才退回全部线路，最后取列表第一项 —— 也就是<b>颜色值最小的那条线路</b>。
 * <p>
 * 这里照抄这套规则，只取第一项：我们这条色带只有 1 像素高，多条线路的竖条纹塞不进去，
 * 单条线路时结果和 MTR 完全一致。
 * <p>
 * 查询结果按 <b>方块位置</b> 缓存 {@value #REFRESH_MS} ms：BER 每帧、每块吊板/玻璃吊板都会问一次，
 * 而 {@code getClosePlatformId} 要遍历站台集合。缓存本身不是「换色延迟」的来源 ——
 * 真正要保证的是<b>线路颜色一变就立刻全体失效</b>（见 {@link #tick()}），
 * 否则每块吊板的 2 秒 TTL 相位不同，会出现「左边先变、右边慢好几秒」。
 */
public final class PsdLineColor {

    /** 没有线路 / 站台 / MTR 数据还没同步好 —— 这一帧不画色带。 */
    public static final int NONE = -1;

    private static final long REFRESH_MS = 2000L;
    private static final int MAX_ENTRIES = 1024;
    /** 24 位颜色上限；{@link #resolve} 用它当「还没找到」的哨兵。 */
    private static final int COLOR_LIMIT = 0x1000000;

    private static final Map<BlockPos, Entry> CACHE = new HashMap<>();

    /** 上一次看到的线路数据指纹；一变就整表作废（见 {@link #tick()}）。 */
    private static long lastSignature = Long.MIN_VALUE;
    /** 上一次所在的世界；换世界时整表作废，避免沿用上一张图同坐标的颜色。 */
    private static Object lastLevel;

    private static final class Entry {
        final long time;
        final int color;
        /** 选中的线路（按 MTR 规则挑出来的那条），给吊板方向牌 / 线路图取站序和终点站用。 */
        final Route route;

        Entry(long time, int color, Route route) {
            this.time = time;
            this.color = color;
            this.route = route;
        }
    }

    private PsdLineColor() {
    }

    /**
     * 客户端每个 tick 调一次：线路颜色 / 线路站台列表一变，立刻把整张颜色缓存清掉。
     * <p>
     * 这是「换色慢 + 左右不一致」的根因修复：原来只靠每块吊板自己的 2 秒 TTL 刷新，
     * 各块的刷新时刻互相错开，改完线路颜色后有的吊板立刻换、有的要等近 2 秒，
     * 看起来就是「右侧比左侧慢很多」。清表之后所有可见色带在同一帧重新查色，
     * 和 MTR 自己那条色带一样是即时切换。
     * <p>
     * 指纹只用稳定字段（id / color / hidden / 线路名 / 站台 id 序列），
     * 不碰 {@code platformIds.hashCode()} 之类会随每次同步变化的引用哈希，
     * 否则每 2 秒同步都会误判成「数据变了」，把整条墙在同一帧全部重查。
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != lastLevel) {
            lastLevel = minecraft.level;
            CACHE.clear();
            lastSignature = Long.MIN_VALUE;
        }
        if (minecraft.level == null) {
            return;
        }

        long signature = 1L;
        for (Route route : ClientData.ROUTES) {
            signature = signature * 31 + route.id;
            signature = signature * 31 + (route.color & 0xFFFFFF);
            signature = signature * 31 + (route.isHidden ? 1 : 0);
            // 线路名也要进指纹：换乘牌上的名字、吊板贴图键都依赖它，改名要立刻重烘
            signature = signature * 31 + (route.name == null ? 0 : route.name.hashCode());
            // 站台序列逐项进指纹（原来只有数量 + 首尾 id）：
            // 改线路的站序 / 中间加站减站 / 换站台时，首尾 id 和数量都可能不变，
            // 指纹却不变 —— 于是色带颜色缓存、吊板线路图的贴图键全都不更新，
            // 用户看到的就是「调完线路信息必须重进存档」。
            signature = signature * 31 + route.platformIds.size();
            for (Route.RoutePlatform routePlatform : route.platformIds) {
                signature = signature * 31 + routePlatform.platformId;
                // 站名也进指纹：线路图 / 方向牌的站序用的是线路数据里的站名，
                // 远端车站不在客户端车站表里时只有这里能动它
                signature = signature * 31 + (routePlatform.stationName == null ? 0 : routePlatform.stationName.hashCode());
            }
        }
        if (signature != lastSignature) {
            lastSignature = signature;
            CACHE.clear();
        }
    }

    /** 返回 0xRRGGBB；{@link #NONE} 表示这一帧没有可画的颜色。 */
    public static int at(BlockPos pos) {
        return data(pos).color;
    }

    /** 返回按 MTR 规则选中的线路；{@code null} 表示这一帧没有可用线路（方向牌 / 线路图不画）。 */
    public static Route routeAt(BlockPos pos) {
        return data(pos).route;
    }

    /** 当前线路数据指纹；吊板贴图缓存用它判断「线路色一变就重烘」。 */
    public static long colorSignature() {
        return lastSignature;
    }

    private static Entry data(BlockPos pos) {
        // 直接用 BlockPos 当键：BER 传进来的是方块实体自己的不可变位置对象，查表不产生垃圾；
        // 不用 pos.asLong() → Long 装箱，那会在每帧、每块吊板上分配一次。
        long now = System.currentTimeMillis();
        Entry cached = CACHE.get(pos);
        if (cached != null && now - cached.time < REFRESH_MS) {
            return cached;
        }

        Route route = resolveRoute(pos);
        int color = route == null ? NONE : route.color & 0xFFFFFF;
        if (CACHE.size() > MAX_ENTRIES) {
            // 只淘汰过期的，别整表清空：清空会让所有色带在同一帧一起重查 MTR 数据
            CACHE.entrySet().removeIf(e -> now - e.getValue().time >= REFRESH_MS);
            if (CACHE.size() > MAX_ENTRIES) {
                CACHE.clear();
            }
        }
        Entry entry = new Entry(now, color, route);
        CACHE.put(pos, entry);
        return entry;
    }

    /**
     * 按 MTR 的色带规则选出「这条站台用哪条线路」，返回<b>线路对象本身</b>：
     * 方向牌要拿它的站序 / 终点站，不只是颜色。
     * 挑选规则和 MTR 的 {@code generateColorStrip} 一致：包含本站台且未隐藏的线路里，
     * 优先取「本站台不是终点站」的那组，再取颜色值最小的那条。
     */
    private static Route resolveRoute(BlockPos pos) {
        try {
            long platformId = RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
            if (platformId == 0L) {
                return null;
            }

            Route primary = null;
            int primaryColor = COLOR_LIMIT;
            Route fallback = null;
            int fallbackColor = COLOR_LIMIT;
            for (Route route : ClientData.ROUTES) {
                if (route.isHidden || !route.containsPlatformId(platformId)) {
                    continue;
                }
                int color = route.color & 0xFFFFFF;
                // 和 MTR 一样：站台不是这条线的终点 → 进「正向」那一组，优先用它
                if (route.getPlatformIdIndex(platformId) < route.platformIds.size() - 1) {
                    if (color < primaryColor) {
                        primaryColor = color;
                        primary = route;
                    }
                }
                if (color < fallbackColor) {
                    fallbackColor = color;
                    fallback = route;
                }
            }

            return primary != null ? primary : fallback;
        } catch (Throwable ignored) {
            // MTR 数据同步到一半 / 方块位置不在世界里：这一帧不画，等下一次刷新
            return null;
        }
    }
}
