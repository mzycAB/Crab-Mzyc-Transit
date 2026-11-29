package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmStationNameWall;
import com.nanchangmetro.block.BlockNcmStationNameWall.FontSet;
import com.nanchangmetro.block.StationNameGrid;
import com.nanchangmetro.block.TileEntityNcmStationName;
import com.nanchangmetro.compat.ClientData;
import com.nanchangmetro.compat.RailwayData;
import com.nanchangmetro.compat.Route;
import com.nanchangmetro.compat.Station;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.mapper.BlockEntityRenderer;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.RenderStationNameBase;
import org.mtr.mod.render.StoredMatrixTransformations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 站名（墙上）的渲染器。
 * <p>
 * 整体流程照抄 MTR 的 {@code RenderStationNameTiled}，并把「吸附合并」扩到二维：
 * <ol>
 *   <li>沿朝向轴左右数同一种方块（{@link StationNameGrid#length}），得到列数；</li>
 *   <li>再上下数「和这排完全一样（同款、同列数、左右端点对齐）」的行（{@link StationNameGrid#rows}），
 *       得到行数 —— 于是 6×2 这种墙就是一整块牌子，而不是上下两块各显示一遍站名；</li>
 *   <li>按「站名 + 列数 + 行数 + 字体 + 缩放」烘一张 {@code 格高×列数} 宽、
 *       {@code 格高×行数} 高的贴图；</li>
 *   <li>每格只画自己那一小块（U 按列切、V 按行切），
 *       所以站在哪一格看到的都是同一整块站名 —— 这就是 MTR 的「吸附合并」。</li>
 * </ol>
 * 站名文字用 {@link NcmStationNameFonts} 里的两套随模组打包字体（A 楷体 / B 行书）。
 * 颜色由石斧 UI 设定（方块颜色 / 车站 / 线路 / RGB），渲染时只改顶点色，不重新烘贴图。
 */
public class RenderNcmStationNameWall
        extends RenderStationNameBase<TileEntityNcmStationName> {

    /**
     * 站名贴图缓存（键 = 字体 + 列×行 + 画布高 + 字号 + 站名）。
     * <p>
     * <b>用 accessOrder 的 LinkedHashMap 当 LRU</b>：原来是普通 HashMap，
     * 淘汰取的是「哈希顺序最前面」的那几个 —— 可能正好是屏幕上正看着的那张，
     * 释放掉之后下一帧又要重烘，来回抖。按访问顺序淘汰后，只有真的很久没画到的
     * 才会被回收，可见的牌子不会被反复重烘（贴图内容、清晰度完全不变）。
     */
    private static final Map<String, ResourceLocation> TEXTURES =
            new LinkedHashMap<>(64, 0.75F, true);
    private static final int MAX_TEXTURES = 64;
    private static final int EVICT_BATCH = 16;

    /**
     * 上一次拼好的贴图键：BER 是「每帧每格」都要取一次贴图，
     * 同一块牌子的相邻格子参数完全相同，键直接复用，省掉每帧一次的字符串拼接。
     * 只缓存键（不缓存贴图），命中与否仍由 {@link #TEXTURES} 决定，所以不会串图。
     */
    private static String lastKeyName;
    private static FontSet lastKeyFontSet;
    private static int lastKeyColumns;
    private static int lastKeyRows;
    private static int lastKeyCell;
    private static int lastKeyScale;
    private static String lastKey;

    /** 线路色查询缓存（站名牌可能离站台较远，见 {@link #routeColorAt}）。 */
    private static final Map<BlockPos, RouteColorEntry> ROUTE_COLORS = new HashMap<>();
    private static final long ROUTE_TTL_MS = 2000L;
    private static final int MAX_ROUTE_COLORS = 512;
    private static long routeSignature = Long.MIN_VALUE;

    private static final class RouteColorEntry {
        final long time;
        final int color;

        RouteColorEntry(long time, int color) {
            this.time = time;
            this.color = color;
        }
    }

    public RenderNcmStationNameWall(BlockEntityRendererProvider.Context context) {
        super(new BlockEntityRenderer.Argument(context));
    }

    @Override
    protected void drawStationName(org.mtr.mapping.holder.World world, org.mtr.mapping.holder.BlockPos posMapping,
                                   org.mtr.mapping.holder.BlockState stateMapping,
                                   org.mtr.mapping.holder.Direction facingMapping,
                                   StoredMatrixTransformations matrices,
                                   String stationName, int stationColor, int shadingColor, int light) {
        Level level = world.data;
        BlockPos pos = posMapping.data;
        BlockState state = stateMapping.data;
        Direction facing = facingMapping.data;
        // 破坏方块的那一帧：方块实体还在，但 level 里这一格已经是空气了。
        // 此时再按 level 里的状态读 facing 会抛 IllegalArgumentException（打破瞬间崩溃的根因），
        // 所以先确认这一格还是我们的站名牌，不是就直接不画。
        if (!(state.getBlock() instanceof BlockNcmStationNameWall wall)) {
            return;
        }

        // 吸附矩形（左右 + 上下）由 StationNameGrid 统一算，石斧 UI 用的是同一套，
        // 所以「渲染用的设定」和「UI 里看到的设定」永远是同一块牌子的同一份。
        // 矩形按客户端 tick 缓存（见 StationNameGrid#grid）：BER 每帧每格都要问，
        // 不缓存就是整条墙每帧 O(格数²) 次方块查询。
        StationNameGrid.Grid grid = StationNameGrid.grid(level, pos, wall, facing);
        int lengthCounterClockwise = grid.lengthCounterClockwise;
        int columns = grid.columns;
        int rows = grid.rows();
        BlockPos gridAnchor = grid.gridAnchor;

        // 整块牌子共用一份设定，全部读左下角那一格（字号 / 颜色模式 / RGB）：
        // 只查一次方块实体。以前每帧每格都要走一遍整块矩形取最大字号，
        // 一条 6×2 的墙就是每帧每格十几次 getBlockEntity + 一个 ArrayList —— 纯浪费。
        int scalePercent = TileEntityNcmStationName.DEFAULT_SCALE;
        int colorMode = TileEntityNcmStationName.COLOR_DEFAULT;
        int rgb = 0xFFFFFF;
        if (level.getBlockEntity(gridAnchor) instanceof TileEntityNcmStationName tileEntity) {
            scalePercent = tileEntity.scalePercent();
            colorMode = tileEntity.colorMode();
            rgb = tileEntity.rgb();
        }

        ResourceLocation texture = textureFor(stationName, columns, rows, wall.font(), scalePercent);
        if (texture == null) {
            return;
        }

        int tintColor = switch (colorMode) {
            // stationColor 为 0 表示这里没有车站数据（MTR 的车站没设颜色就是 0），退回默认色
            case TileEntityNcmStationName.COLOR_STATION ->
                    stationColor == 0 ? shadingColor : opaqueColor(stationColor);
            case TileEntityNcmStationName.COLOR_ROUTE -> {
                int routeColor = routeColorAt(gridAnchor);
                yield routeColor == PsdLineColor.NONE ? shadingColor : opaqueColor(routeColor);
            }
            case TileEntityNcmStationName.COLOR_RGB -> opaqueColor(rgb);
            default -> shadingColor;
        };

        // MTR：当前格在整排里排第 lengthCounterClockwise-1 格（0 起算）。
        float u0 = (lengthCounterClockwise - 1) / (float) columns;
        float u1 = lengthCounterClockwise / (float) columns;
        // 上下切片：贴图第 0 行在最上面（MTR 的 drawTexture 把 v 小的那头对到方块上沿），
        // 所以「从顶上数第几行」直接就是 v 的起点。
        int rowFromTop = grid.rowFromTop();
        float v0 = rowFromTop / (float) rows;
        float v1 = (rowFromTop + 1) / (float) rows;

        MainRenderer.scheduleRender(new Identifier(texture), false, QueuedRenderLayer.EXTERIOR,
                (graphicsHolder, offset) -> {
                    matrices.transform(graphicsHolder, offset);
                    IDrawing.drawTexture(graphicsHolder,
                            -0.5F, -0.5F, 1.0F, 1.0F,
                            u0, v0, u1, v1,
                            facingMapping, tintColor, light);
                    graphicsHolder.pop();
                });
    }

    /**
     * 用户选的颜色 → 顶点色（补满不透明 alpha）。
     * <p>
     * <b>不能用 {@link RenderRouteBase#getShadingColor}</b>：那个函数是给白 / 灰 / 黑牌面
     * 算「单色阴影」的，只看蓝色通道、输出永远是灰阶。反汇编 MTR 3.2.2：
     * <pre>
     * int v = Math.round((color &amp; 0xFF) * (dir.getAxis() == X ? 0.75f : 1f));
     * return 0xFF000000 | (v &lt;&lt; 16) | (v &lt;&lt; 8) | v;   // 灰阶
     * </pre>
     * 所以 1 号线红 {@code #E60012} 的蓝通道只有 {@code 0x12}，染出来是 {@code #121212}
     * （几乎全黑）、{@code #00A0E9} 的蓝通道 {@code 0xE9} 染出来是 {@code #E9E9E9}（发白）——
     * 这就是「选了车站 / 线路颜色但显示的不是那个颜色」的根因，色相全被丢掉了。
     * <p>
     * 彩色的处理照 MTR「站名-高」那一套（{@code RouteMapGenerator#generateTallStationName}
     * 把颜色直接烘进贴图、顶点色给 -1）：贴图本身是纯白字，顶点色给准确的线路 / 车站色，
     * 牌子每一面看到的就是那条线的本来颜色，不再叠一层按朝向的明暗。
     */
    private static int opaqueColor(int rgb) {
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }

    /**
     * 「线路」颜色：优先用 MTR 的「最近站台」规则（和吊板色带同源，
     * 见 {@link PsdLineColor}）；如果站名牌离站台超过 MTR 的搜索半径，
     * 再退回「这个车站包含的任一线路」，按同样的颜色规则挑一条。
     * <p>
     * 结果按方块位置缓存 2 秒，线路数据一变（{@link PsdLineColor#colorSignature()}）
     * 立刻整表作废。
     */
    private static int routeColorAt(BlockPos pos) {
        int direct = PsdLineColor.at(pos);
        if (direct != PsdLineColor.NONE) {
            return direct;
        }

        long now = System.currentTimeMillis();
        long signature = PsdLineColor.colorSignature();
        if (signature != routeSignature) {
            routeSignature = signature;
            ROUTE_COLORS.clear();
        }
        RouteColorEntry cached = ROUTE_COLORS.get(pos);
        if (cached != null && now - cached.time < ROUTE_TTL_MS) {
            return cached.color;
        }

        int color = resolveStationRouteColor(pos);
        if (ROUTE_COLORS.size() >= MAX_ROUTE_COLORS) {
            ROUTE_COLORS.clear();
        }
        ROUTE_COLORS.put(pos.immutable(), new RouteColorEntry(now, color));
        return color;
    }

    /** 按车站查线路色：这个车站的所有站台里，找包含它们且未隐藏的线路，取颜色最小的那条。 */
    private static int resolveStationRouteColor(BlockPos pos) {
        try {
            Station station = RailwayData.getStation(ClientData.STATIONS, ClientData.DATA_CACHE, pos);
            if (station == null) {
                return PsdLineColor.NONE;
            }

            Set<Long> platformIds = new HashSet<>();
            for (Map.Entry<Long, Station> entry : ClientData.DATA_CACHE.platformIdToStation.entrySet()) {
                Station platformStation = entry.getValue();
                if (platformStation != null && platformStation.id == station.id) {
                    platformIds.add(entry.getKey());
                }
            }
            if (platformIds.isEmpty()) {
                return PsdLineColor.NONE;
            }

            Route primary = null;
            int primaryColor = 0x1000000;
            Route fallback = null;
            int fallbackColor = 0x1000000;
            for (Route route : ClientData.ROUTES) {
                if (route.isHidden) {
                    continue;
                }
                long matchedPlatformId = -1L;
                for (long platformId : platformIds) {
                    if (route.containsPlatformId(platformId)) {
                        matchedPlatformId = platformId;
                        break;
                    }
                }
                if (matchedPlatformId < 0L) {
                    continue;
                }
                int color = route.color & 0xFFFFFF;
                if (route.getPlatformIdIndex(matchedPlatformId) < route.platformIds.size() - 1) {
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
            Route route = primary != null ? primary : fallback;
            return route == null ? PsdLineColor.NONE : route.color & 0xFFFFFF;
        } catch (Throwable ignored) {
            return PsdLineColor.NONE;
        }
    }

    /**
     * 站名贴图（同站名 + 同矩形格数 + 同字体 + 同字号只烘一次）。
     * <p>
     * 画布 = 单格高 {@code 2^(动态纹理分辨率+6)} 铺成 {@code columns × rows} 个格子：
     * 宽 = 格高 × 列数，高 = 格高 × 行数。每格只画自己那一小块（U 按列、V 按行切），
     * 所以左右 / 上下相邻的站名牌合起来仍然是<b>一整块</b>牌子，名字只出现一次。
     */
    private static ResourceLocation textureFor(String stationName, int columns, int rows, FontSet font,
                                               int scalePercent) {
        int cell = PsdSignFont.canvasHeight();
        int width = Math.max(cell, cell * Math.max(1, columns));
        int height = Math.max(cell, cell * Math.max(1, rows));
        int scale = Math.max(0, Math.min(scalePercent, TileEntityNcmStationName.MAX_RENDER_SCALE));

        String key;
        if (stationName == lastKeyName && font == lastKeyFontSet && columns == lastKeyColumns
                && rows == lastKeyRows && cell == lastKeyCell && scale == lastKeyScale) {
            key = lastKey;
        } else {
            key = font.name() + '|' + columns + 'x' + rows + '|' + cell + '|' + scale + '|' + stationName;
            lastKeyName = stationName;
            lastKeyFontSet = font;
            lastKeyColumns = columns;
            lastKeyRows = rows;
            lastKeyCell = cell;
            lastKeyScale = scale;
            lastKey = key;
        }

        ResourceLocation existing = TEXTURES.get(key);
        if (existing != null) {
            return existing;
        }
        if (!NcmStationNameFonts.isAvailable(font)) {
            // 字体还没就绪：这一帧先不画，等资源管理器可用后自然会重试。
            return null;
        }

        NativeImage image;
        try {
            image = NcmStationNameFonts.bake(stationName, width, height, font, scale);
        } catch (Throwable t) {
            NanchangMetro.LOGGER.error("站名墙贴图烘焙失败 key={}", key, t);
            return null;
        }
        if (image == null) {
            return null;
        }

        if (TEXTURES.size() >= MAX_TEXTURES) {
            Iterator<Map.Entry<String, ResourceLocation>> iterator = TEXTURES.entrySet().iterator();
            for (int i = 0; i < EVICT_BATCH && iterator.hasNext(); i++) {
                Minecraft.getInstance().getTextureManager().release(iterator.next().getValue());
                iterator.remove();
            }
        }

        ResourceLocation location =
                NanchangMetro.id("station_name/" + Integer.toHexString(key.hashCode()));
        // 静态纹理：上传一次、立刻释放 CPU 侧像素，之后不再每 tick 重传（见 bakedTexture）
        Minecraft.getInstance().getTextureManager().register(location,
                RenderNanchangPSDDiaoban.bakedTexture(image));
        TEXTURES.put(key, location);
        return location;
    }
}
