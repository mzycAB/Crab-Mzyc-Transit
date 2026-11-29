package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNanchangPSDGlass;
import com.nanchangmetro.block.BlockNanchangPSDGlassTop;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import com.nanchangmetro.compat.Mtr;
import com.nanchangmetro.compat.ClientData;
import com.nanchangmetro.compat.DataCache;
import com.nanchangmetro.compat.RailwayData;
import com.nanchangmetro.compat.Route;
import com.nanchangmetro.compat.Station;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 吊板上的两块南昌地铁式牌子（实拍照片版式，20261116），画在<b>屏蔽玻璃吊板</b>
 * （{@code BlockNanchangPSDGlassTop}）上。参照 MTR {@code BlockPSDTop} 的
 * {@code PERSISTENT}（NONE / ARROW / ROUTE）思路由调用方决定每格画哪块：
 * <ul>
 *   <li>单个玻璃（{@code side=single} 或未吸附）<b>不显示</b>；</li>
 *   <li>焊成 2 格以上的玻璃段：最左那格（{@code side=left}）画<b>方向牌</b>
 *       （线路色实心圆 + 白箭头（行车方向）、「往XX方向 / To XX」、线路色横线、
 *       右侧「下一站：XX / Next: XX」），其余格画<b>线路图吊板</b>（横贯的线路色带 + 站点圆、
 *       45° 斜排中英站名，当前站实心圆带白箭头，<b>换乘站在圆内画彩色弧形箭头</b>
 *       （本线 + 最多 3 条换乘线，左上起顺时针等分，颜色 = MTR 那条线的颜色），
 *       圆下竖矩形 + 下三角、再往下是换乘牌（数量不限），左下角「XX方向 / Direction」）——
 *       和 MTR 一样每格重复显示整幅线路图。</li>
 * </ul>
 * <p>
 * 颜色全部来自 MTR 线路数据（{@link PsdLineColor#routeAt}，和色带同一条规则），
 * 不写死南昌四线的色值；字体沿用 {@link PsdSignFont}（思源黑体）。
 * 文字部分烘成「纯黑字 + 灰阶 alpha」贴图；<b>线路色的部分（圆 / 横线）不烘进贴图</b>，
 * 由渲染器用 1×1 白贴图按顶点色动态画，线路色一变立刻生效（和色带同一机制）。
 * 线路图里的颜色是烘死的，所以缓存键里带上 {@link PsdLineColor#colorSignature()}，
 * 线路数据一变自动重烘。
 * <p>
 * 箭头方向：站序里「离当前站更远的那一头」就是行车终点（剩余站数更多的一侧），
 * 往站序小的一侧走箭头朝左、往大的一侧朝右。同一玻璃段上方是同一股轨道，方向一致。
 */
public final class NcmSignBoards {

    private static final long REFRESH_MS = 2000L;
    private static final int MAX_DATA = 512;
    /**
     * 线路图贴图缓存上限。单张最大 12M 像素（见 {@link #MAX_BOARD_PIXELS}，约 48 MB 显存），
     * 原来 24 张在最坏情况下要 1 GB 以上显存 —— 用户 20261127 反馈的「内存溢出」主要就是这里。
     * 一条焊接段在视野里同时用到的 chunk 通常只有 2~3 张，12 张足够覆盖整段行走范围；
     * 真的被淘汰掉，走回来时重新烘一张即可。
     */
    private static final int MAX_TEXTURES = 12;
    private static final int EVICT_BATCH = 6;
    /**
     * 换乘牌的两处间距（烘焙画布像素），**固定、不随字号缩放**（用户 20261117）：
     * 半椭圆 → 第一块换乘牌、换乘牌 ↔ 下一行换乘牌。换乘牌本身不能变小，
     * 两行放不下时缩的就是这两处间距（还不够时由 stampBadgeText 按画布裁边兜底）。
     * 20261117 最终恢复 2 像素（画布已向下加大，空间够了）。
     * <p>
     * 单位是<b>设计像素</b>（见 {@link #DESIGN_HEIGHT}）：低分辨率画布上按 2×scale 取，
     * 否则画布小一半时间距还是 2 像素，物理上就变成两倍宽。
     */
    private static final int BADGE_GAP_PX = 2;

    /** 换乘牌一列最多几块（用户 20261119：2 → 4，第 5 块才换列）。 */
    private static final int BADGES_PER_COL = 4;
    /** 换乘牌之间的上下空隙 / 半椭圆到第一块牌的空隙 = {@link #BADGE_GAP_PX} × 这个倍数
     *  （用户 20261119：两处都 ×2，左右列间距不动）。 */
    private static final int BADGE_GAP_SCALE = 2;
    /** 换乘竖矩形竖直方向拉长比例（用户 20261119：×1.25，半椭圆 / 换乘牌跟着下移）。 */
    private static final float STEM_LENGTH_SCALE = 1.25F;

    /**
     * 版式设计基准画布高：{@link PsdSignFont#canvasHeight()} 在 MTR 动态纹理分辨率 2 时的值
     * （{@code 1 << (2+6) = 256}）。<b>所有「绝对像素」常量</b>——牌内留白 +5/+10、
     * 换乘牌间距、最小字号 6/5/3 像素、各种 {@code Math.max(2, ...)} 下限——
     * 都是照着这张画布调出来的，必须按 {@code layoutH / DESIGN_HEIGHT} 换算成当前画布的像素，
     * 物理尺寸才不会随 MTR 的「动态纹理分辨率」一起涨落。
     * <p>
     * <b>20261118 用户报的「分辨率 1/0 时线路图被放大」根因：</b>画布高减半 / 减到 1/4 时，
     * 字号、圆点、色带这些按比例算的东西都跟着缩了，唯独上面这些写死的像素下限不缩，
     * 于是换乘牌从 2.03×0.97 模型像素涨到 2.26×1.11（res 1）、2.95×1.48（res 0）——
     * 看起来就是「越糊越大」。换成设计像素后各档分辨率的物理尺寸一致，只有清晰度变差。
     */
    private static final float DESIGN_HEIGHT = 256.0F;

    /**
     * 设计像素 → 当前画布像素。{@code scale = layoutH / }{@link #DESIGN_HEIGHT}。
     * 下限 1 像素：画布再小也得画得出一根线。
     */
    private static int designPx(float designPx, float scale) {
        return Math.max(1, Math.round(designPx * scale));
    }

    // ---- 整排牌子版式（MTR 的 getTextureNumber + UV 切片做法）----
    //
    // 反汇编 mtr/render/RenderRouteBase 确认 MTR 的做法：
    //   沿整排吊板数格子得到「本格序号 / 整排格数」，再按 i/N ~ (i+1)/N 去切**同一张**贴图 ——
    //   也就是一整排吊板共用一幅图，整幅铺满、居中。这里照抄：
    //   · 牌面 = 吊板正面**下格板**（中间那道横线以下）y 3.0/16 ~ 8.9/16；
    //   · 一整排焊接段共用一张贴图，每格只画自己那一竖条；
    //   · 圆 + 箭头在整排的左右两端（跟 ARROW_DIRECTION 换边），两端各一列文字，
    //     线路图占中间 —— 整幅以整排中点为中心，所以「图的中心 = 中间那格吊板」。
    /** 牌面上下沿（方块局部坐标，模型 y 从下往上；中间横线在 9~9.2，所以牌面只占下格板）。
     *  20261117：下沿 3.0 → 2.0，向下 utilize 下格板到斜边之间的空间（模型里 y≈1.93~3.03
     *  还有一段板面），画布按 PANEL_H 比例加大，版式仍按原 5.9 高基准算 —— 等于在牌面
     *  底部额外腾出一行换乘牌的空间，字/色带/牌的物理位置大小都不变。 */
    private static final float PANEL_TOP = 8.9F / 16.0F;
    private static final float PANEL_BOTTOM = 2.0F / 16.0F;
    private static final float PANEL_H = PANEL_TOP - PANEL_BOTTOM;
    /** 原牌面高（8.9-3.0）/16：所有版式常量仍按这个高度的比例计算，保证物理大小不变。 */
    private static final float BASE_PANEL_H = 5.9F / 16.0F;
    /**
     * 「箭头圆圈」的尺寸不再按牌高固定比例，而是跟文字块对齐（用户 20261118）：
     * 圆的上端切线 = 「往XX方向」字顶切线，圆的下端切线 = 「To XX」字底切线，
     * 所以圆直径 = 这两条切线之间的高度。下面两个常量是文字字面框
     * 相对字号的上伸 / 下伸比例（思源黑体一类字体约为 0.88 / 0.12 em）。
     */
    private static final float TEXT_ASCENT = 0.88F;
    private static final float TEXT_DESCENT = 0.12F;
    /**
     * 方向牌 4 个文字区（往XX方向 / To XX / 下一站 / Next）字号系数（用户 20261118）。
     * 在上一版（1.8）基础上整体缩到 0.8 倍 = 1.44。
     * 圆圈直径由文字块高度推导、箭头按圆半径取比例，所以文字变小时圆圈也跟着变。
     */
    private static final float DIR_TEXT_SCALE = 1.44F;
    /**
     * 方向牌 4 段文字（目的地 / 下一站 / 两行翻译）的字重：
     * 上一版 0.9 的 0.6 倍 = 0.54（{@link java.awt.font.TextAttribute#WEIGHT}，1 = 常规）。
     */
    private static final float DIR_TEXT_WEIGHT = 0.54F;
    private static final float BOARD_MARGIN = 0.05F;
    /**
     * 中文行基线（牌面高度比例，画布 y 向下）。
     * 英文行不再用固定位置：由「中文字底 + 半个翻译高 → 横线 → 半个翻译高 → 翻译字顶」推出来，
     * 所以两行到横线的空隙各是半个翻译的距离（用户 20261118）。
     */
    private static final float ROW_CN = 0.40F;
    private static final float SIZE_CN = 0.21F;
    private static final float SIZE_EN = 0.105F;

    /**
     * 终点站牌（用户 20261123）：本站就是线路终点站（站序最后一站）时，
     * 方向部分只写这两行，居中显示，没有中间的线路色横线、圆圈和箭头。
     * 与「往XX方向 / To XX」同一套字体、字重、字号系数（{@link #DIR_TEXT_SCALE}）。
     * <p>
     * 终点站牌是<b>车站属性</b>，不是玻璃变体属性：目的地（DEST）玻璃在中间站
     * 照常显示「往XX方向 / 下一站」（用户 20261123 晚：中间的车站不许显示「终点站」）。
     */
    private static final String TERMINUS_CN = "终点站";
    private static final String TERMINUS_EN = "Terminus";

    /**
     * 线路图元素整体缩放（用户 20261118）：站名、站点圆 / 圆环、色带厚度、换乘链 / 换乘牌
     * <b>以及它们之间的间距、字内留白</b>全部 ×{@code MAP_SHRINK}，其余一律不动。
     * <p>
     * <b>只缩「画出来的大小」，不缩「摆在哪里」</b>：
     * <ul>
     *   <li>各站 x（站距、首尾留白、当前站位置）保持不变；</li>
     *   <li>线路色带的 y（{@link #BAND_Y}）与左右端点保持不变 —— 只有粗细变细；</li>
     *   <li>站名 / 换乘牌仍然<b>以色带为锚</b>（上方文字底部、下方换乘链顶部），
     *       所以元素变小后它们自然贴近色带，整块不会飘。</li>
     * </ul>
     * 实现方式是同时缩 {@code namePx}（派生所有尺寸的那个基准）和 {@code scale}
     * （设计像素换算系数），因此 {@link #designPx} 量出来的间距 / 最小字号也一起缩。
     * <p>
     * 取值历史：0.80（首版整体缩 20%）→ 0.50 → 用户定为 <b>0.60</b>。
     */
    private static final float MAP_SHRINK = 0.60F;
    /**
     * 正常密度下「一格玻璃」能放下的车站数（用户 20261122 给的实测值）。
     * 车站超过 {@code 格数 × 7} 就进入缩距模式：全部画上、只压站距，字号与圆圈不缩。
     * 例：3 格玻璃 = 21 站、2 格玻璃 = 14 站。
     */
    private static final int STOPS_PER_CELL = 7;
    /** 线路图：色带在牌面高度的位置、站名上限（牌高比例）。
     *  恢复上一版的 0.62（画布加大后两行牌放得下，不再上移色带）。 */
    private static final float BAND_Y = 0.62F;
    private static final float NAME_MAX_H = 0.20F;

    /**
     * 站名颜色（用户 20261118）：<b>当前站</b>红色，<b>前方站</b>（还没走到的）黑色，
     * <b>后方站</b>（已经走过的）灰色；同一站的<b>中英文同色</b>
     * （旧版是中文一律 0x1A1A1A、英文一律 0x55555A，和站的远近无关）。
     */
    private static final int NAME_CURRENT = 0xE60012;
    private static final int NAME_AHEAD = 0x1A1A1A;
    private static final int NAME_PASSED = 0x55555A;
    /**
     * 全局版式的「设计站名长度」：<b>固定值，不读实际站名数据</b>。
     * 色带 / 圆点 / 圆环 / 换乘牌 / 站距的尺寸全部由它决定 —— 站名改长改短、
     * 改多改少，线路图尺寸<b>一丝都不变</b>（用户 20261117：不允许缩小）。
     */
    private static final int NAME_DESIGN_LEN = 2;
    /**
     * 站名文字缩放的起缩字数（用户 20261118），<b>中英文分开算</b>。
     * <p>
     * <b>分段规则只看 {@code |} 的位置，不看字符类型</b>（用户 20261118 明确要求）：
     * 站名形如 {@code 左边|右边}，{@code |} 左侧<b>整段都算中文段</b>
     * （里面是汉字、英文还是数字都算中文），{@code |} 右侧<b>整段都算英文段</b>；
     * 名字里没有 {@code |} 时整段算中文段、英文段为空。
     * 判定与缩放只用两段的<b>字符数量</b>（{@link String#length()}），
     * 绝不按字符是汉字还是字母来区分。
     * <ul>
     *   <li>中文段超过 {@link #NAME_CN_LIMIT} 个字符 → 只缩这一站的中文段；</li>
     *   <li>英文段超过 {@link #NAME_EN_LIMIT} 个字符 → 只缩这一站的英文段；</li>
     * </ul>
     * 额度按 1 汉字 = 3 英文字母换算，所以是 4 / 12。
     * 只作用于当前这一站的文字，整幅线路图（色带 / 圆点 / 圆环 / 换乘牌 / 站距）绝不动。
     */
    private static final int NAME_CN_LIMIT = 4;
    private static final int NAME_EN_LIMIT = 12;
    /** 中文段每超 1 个字符缩 15%（用户 20261118；要微调只改这一个常量）。 */
    private static final float NAME_CN_STEP = 0.15F;
    /** 英文段每超 1 个字符缩 2%（独立于中文步长，用户 20261118）。 */
    private static final float NAME_EN_STEP = 0.02F;
    /** 缩放倍数下限：超出字多时别把字缩到看不见。 */
    private static final float NAME_SCALE_MIN = 0.20F;

    private static final int OVERLAY_U = OverlayTexture.NO_OVERLAY & 0xFFFF;
    private static final int OVERLAY_V = (OverlayTexture.NO_OVERLAY >> 16) & 0xFFFF;

    /** 牌子 z 位置沿用站名牌；彩色元素依次往前挪一点点，避免和文字贴图共面抢深度。
     *  （换乘牌 / 站点圆现在都烘在贴图里，这里只剩文字层用得到 Z_TEXT。） */
    private static final float Z_TEXT = 6.02F / 16.0F;
    /**
     * 牌面在「有凹槽的那一端」让开的量（格）。吊板 / 玻璃吊板只有部分端有一列 0.1 模型像素的
     * 深色竖凹槽（一格 = 16 模型像素 → 0.1 模型像素 = 1/160 格）。
     * <p>
     * 让开规则和色带（{@code PsdLineBand}）完全一致：只有真正暴露的外端才让，和相邻方块接上的
     * 那一侧不让 —— 这样用刷子把吊板刷成一排时，牌面内容在交界处连续、不会出现一条空白。
     */
    private static final float SLICE_EDGE_INSET = 1.0F / 160.0F;

    // ------------------------------------------------------------------ 数据

    /** 一次解析出来的牌子内容：方向牌和线路图共用。 */
    static final class Resolved {
        int lineColor;
        boolean arrowRight;
        String destCn = "";
        String destEn = "";
        String nextCn;
        String nextEn;
        List<Stop> stops;
        int currentIndex = -1;
        /** 本站是不是线路的终点站（站序首 / 尾）。终点站的吊板只显示「终点站 / Terminus」，
         *  线路图也保持线路自身方向、不再按「剩余站数」掉头（用户 20261123）。 */
        boolean terminal;

        /** 线路图贴图键里的「站名 + 换乘线路名」内容哈希，正序 / 倒序各缓存一份。
         *  每帧每格都拼接整条线路的站名太贵，这里随 Resolved 一起缓存（每 2 秒刷新一次）。 */
        private int mapHashNormal = Integer.MIN_VALUE;
        private int mapHashFlipped = Integer.MIN_VALUE;

        int mapContentHash(boolean flip) {
            int cached = flip ? mapHashFlipped : mapHashNormal;
            if (cached != Integer.MIN_VALUE) {
                return cached;
            }
            StringBuilder builder = new StringBuilder();
            int size = stops == null ? 0 : stops.size();
            for (int i = 0; i < size; i++) {
                Stop stop = stops.get(flip ? size - 1 - i : i);
                builder.append(stop.cn == null ? "" : stop.cn).append('\u0001')
                        .append(stop.en == null ? "" : stop.en).append('\u0001');
                for (String name : stop.interchangeName) {
                    builder.append(name).append('\u0001');
                }
            }
            int hash = builder.toString().hashCode();
            if (flip) {
                mapHashFlipped = hash;
            } else {
                mapHashNormal = hash;
            }
            return hash;
        }

        // 方向牌 4 段显示文字（带「往…方向 / To / 下一站：/ Next:」前缀）也缓存在这里：
        // BER 每帧每格都会用到，之前每帧都要新建 4 个字符串。
        private String lineDestCn;
        private String lineDestEn;
        private String lineNextCn;
        private String lineNextEn;

        String textDestCn() {
            if (lineDestCn == null) {
                lineDestCn = destCn == null || destCn.isEmpty() ? "" : "往" + destCn + "方向";
            }
            return lineDestCn;
        }

        String textDestEn() {
            if (lineDestEn == null) {
                lineDestEn = destEn == null || destEn.isEmpty() ? "" : "To " + destEn;
            }
            return lineDestEn;
        }

        String textNextCn() {
            if (lineNextCn == null) {
                lineNextCn = nextCn == null || nextCn.isEmpty() ? "" : "下一站：" + nextCn;
            }
            return lineNextCn;
        }

        String textNextEn() {
            if (lineNextEn == null) {
                lineNextEn = nextEn == null || nextEn.isEmpty() ? "" : "Next: " + nextEn;
            }
            return lineNextEn;
        }

        /** 方向牌贴图键里的文字内容哈希（每帧每格都会用到，缓存在这里）。 */
        private int dirHash = Integer.MIN_VALUE;

        int directionContentHash() {
            if (dirHash == Integer.MIN_VALUE) {
                dirHash = (String.valueOf(destCn) + "\u0000" + String.valueOf(destEn) + "\u0000"
                        + String.valueOf(nextCn) + "\u0000" + String.valueOf(nextEn)).hashCode();
            }
            return dirHash;
        }

        // ---------------------------------------------------------------- 每帧缓存
        //
        // BER 是「每帧每个方块」都要走一遍的，下面这几处原来每帧都要重新算 / 重新分配对象：
        //   · 反向线路图：new Resolved + 复制整条站序列表 + reverse（每帧每块一次）；
        //   · 方向牌布局：2 轮 × 4 次 measure（每次都拼一个字符串当缓存键）；
        //   · 贴图键：两段 8 个字段的字符串拼接 + 一次 map 查询。
        // 它们只跟这个 Resolved（内容每 2 秒才换一次）和少量参数有关，缓存在这里即可。

        /** 反向视图（站序倒排）。第一次用时建一次，之后每帧直接拿。 */
        private Resolved flippedView;

        Resolved flippedView() {
            if (flippedView == null) {
                Resolved f = new Resolved();
                f.lineColor = lineColor;
                f.arrowRight = !arrowRight;
                f.destCn = destCn;
                f.destEn = destEn;
                f.nextCn = nextCn;
                f.nextEn = nextEn;
                f.stops = new ArrayList<>(stops);
                Collections.reverse(f.stops);
                f.currentIndex = stops.size() - 1 - currentIndex;
                // 反向视图的行进方向也反了：视图的终点 = 原站序的第 0 站。
                // 不能原样继承 terminal —— 否则「刷反向档位时始发站（原第 0 站）显示终点牌、
                // 真终点站反而不显示」。
                f.terminal = currentIndex == 0;
                flippedView = f;
            }
            return flippedView;
        }

        /** 方向牌布局缓存：键 = 整排格数 / 版式高 / 箭头档位。
         *  用 fastutil 的<b>原始 int 键</b>：BER 每帧每格都要 get 一次，
         *  {@code Map<Integer, …>} 每次都要把 int 装箱成一个 Integer 对象（键值很大，
         *  不在 Integer 缓存区），一条站台几十块吊板就是每帧上百个垃圾对象。 */
        private final Int2ObjectOpenHashMap<DirLayout> dirLayouts = new Int2ObjectOpenHashMap<>(4);

        DirLayout cachedDirLayout(int count, int layoutH, int arrowDirection) {
            return dirLayouts.get(dirLayoutKey(count, layoutH, arrowDirection));
        }

        void putDirLayout(int count, int layoutH, int arrowDirection, DirLayout layout) {
            if (dirLayouts.size() > 8) {
                dirLayouts.clear();
            }
            dirLayouts.put(dirLayoutKey(count, layoutH, arrowDirection), layout);
        }

        private static int dirLayoutKey(int count, int layoutH, int arrowDirection) {
            return (count * 131 + layoutH) * 4 + arrowDirection;
        }

        /** 线路图贴图键：参数没变就直接复用上次拼好的字符串（不再每帧拼 8 个字段）。 */
        int mapKeyParams = Integer.MIN_VALUE;
        long mapKeySig;
        String mapKey;

        /** 方向牌贴图键：同上。 */
        int dirKeyParams = Integer.MIN_VALUE;
        String dirKey;
    }

    /** 线路图上的一个站：中英名 + 换乘线颜色 / 线路名（按站序排列）。 */
    static final class Stop {
        final long stationId;
        final String cn;
        final String en;
        final Set<Long> platformIds = new HashSet<>();
        int[] interchange = new int[0];
        /** 与 {@link #interchange} 一一对应的 MTR 线路名（中文|English）。 */
        String[] interchangeName = new String[0];

        Stop(long stationId, String cn, String en, long platformId) {
            this.stationId = stationId;
            this.cn = cn;
            this.en = en;
            this.platformIds.add(platformId);
        }
    }

    private static final class BoardEntry {
        final Resolved data;
        final long time;

        BoardEntry(Resolved data, long time) {
            this.data = data;
            this.time = time;
        }
    }

    private static final class CachedStops {
        final long signature;
        final List<Stop> stops;

        CachedStops(long signature, List<Stop> stops) {
            this.signature = signature;
            this.stops = stops;
        }
    }

    private static final Map<BlockPos, BoardEntry> DATA = new HashMap<>();
    private static final Map<Long, CachedStops> STOPS = new HashMap<>();

    /** 上一次看到的「全部车站名」指纹；一变就清掉牌子内容缓存（见 {@link #tick()}）。 */
    private static long lastStationSignature = Long.MIN_VALUE;
    /** 上一次看到的「线路数据」指纹（颜色 / 站序 / 线路名）；一变就清缓存，改线路立刻生效。 */
    private static long lastLineSignature = Long.MIN_VALUE;
    /** 上一次看到的字体可用状态：从「不可用」变为「可用」时把所有贴图作废重烘。 */
    private static boolean lastFontAvailable;

    /**
     * 客户端每个 tick 调一次：车站改名、线路颜色 / 站序 / 线路名改动后，
     * 立刻让「往XXX方向 / 下一站 / 线路图」跟上，不需要重进存档。
     * <p>
     * 根因：牌子内容（{@link #DATA}）和站序（{@link #STOPS}）都缓存了车站名与线路数据，
     * 之前只有站名指纹，改线路颜色 / 站序后缓存里还是旧数据，要重进存档（缓存重建）才同步。
     * 这里同时检测 {@link PsdLineColor#colorSignature()}，一变就把两张缓存整体清掉，
     * 下一帧全部按新数据重新解析、重新烘图（贴图键里带站名与线路指纹，不会命中旧图）。
     */
    static void tick() {
        if (Minecraft.getInstance().level == null) {
            return;
        }
        long stationSignature = 1L;
        for (Station station : ClientData.STATIONS) {
            stationSignature = stationSignature * 31 + station.id;
            stationSignature = stationSignature * 31 + (station.name == null ? 0 : station.name.hashCode());
        }
        long lineSignature = PsdLineColor.colorSignature();
        if (stationSignature != lastStationSignature || lineSignature != lastLineSignature) {
            lastStationSignature = stationSignature;
            lastLineSignature = lineSignature;
            DATA.clear();
            STOPS.clear();
        }
        // 字体就绪之前烘的牌子会回退到系统字体，且会被永久缓存 ——
        // 一检测到字体从「不可用」变成「可用」，立刻把全部贴图作废重烘。
        boolean fontAvailable = PsdSignFont.isAvailable();
        if (fontAvailable && !lastFontAvailable) {
            invalidate();
        }
        lastFontAvailable = fontAvailable;
    }

    static Resolved data(BlockPos pos) {
        long now = System.currentTimeMillis();
        BoardEntry entry = DATA.get(pos);
        if (entry != null && now - entry.time < REFRESH_MS) {
            return entry.data;
        }
        Resolved resolved = resolve(pos);
        if (DATA.size() > MAX_DATA) {
            DATA.values().removeIf(e -> now - e.time >= REFRESH_MS);
            if (DATA.size() > MAX_DATA) {
                DATA.clear();
            }
        }
        DATA.put(pos, new BoardEntry(resolved, now));
        return resolved;
    }

    private static Resolved resolve(BlockPos pos) {
        try {
            Route route = PsdLineColor.routeAt(pos);
            if (route == null) {
                return null;
            }
            long platformId = RailwayData.getClosePlatformId(
                    ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
            if (platformId == 0L) {
                return null;
            }
            List<Stop> stops = stopsFor(route);
            if (stops.size() < 2) {
                return null;
            }
            int current = -1;
            for (int i = 0; i < stops.size(); i++) {
                if (stops.get(i).platformIds.contains(platformId)) {
                    current = i;
                    break;
                }
            }
            if (current < 0) {
                return null;
            }

            // 行车方向 = 选中线路自身的站序方向：{@code Route.platformIds} 的排列就是列车
            // 依次通过的站台顺序，站序列表（stops）也照这个顺序生成，所以行进方向恒为
            // 「站序递增」。
            // <b>不能再按「剩余站数更多的一头」去猜方向</b>（旧逻辑）：站点在线路前半段时
            // dir=+1、后半段时 dir=-1，而同一站两个方向的站台又会拿到同一份内容 ——
            // 于是线路后半段的站台（非终点站）线路图被镜像、目的地和下一站都指向反方向，
            // 表现就是用户 20261123 反馈的「反的、而且集中在一半」。
            int n = stops.size();
            // 终点站 = 站序的<b>最后一站</b>（行进方向恒为站序递增，见上）。
            // 站序第 0 站朝行进方向有下一站，不是终点站（旧逻辑 current==0 也判终点，
            // 于是「始发站」也显示终点站牌 —— 用户 20261123：「应该只有最后一个车站才是
            // 终点站」；反汇编 MTR 的 generateDirectionArrow 确认 MTR 根本不做终点特判，
            // 永远显示「往XX方向」，所以这里只在真正的最后一站才挂「终点站 / Terminus」）。
            boolean terminal = current == n - 1;
            int dir = 1;
            Stop dest = stops.get(dir > 0 ? n - 1 : 0);
            Stop next = current + dir >= 0 && current + dir < n ? stops.get(current + dir) : null;

            Resolved d = new Resolved();
            d.terminal = terminal;
            d.lineColor = route.color & 0xFFFFFF;
            d.arrowRight = dir > 0;
            d.destCn = dest.cn == null ? "" : dest.cn;
            d.destEn = dest.en == null ? "" : dest.en;
            if (next != null) {
                d.nextCn = next.cn;
                d.nextEn = next.en;
            }
            d.stops = stops;
            d.currentIndex = current;
            return d;
        } catch (Throwable ignored) {
            // MTR 数据没同步好 / 不在站台边：这一帧不画，等下次刷新
            return null;
        }
    }

    /** 站序（按线路去重连续同站），附每站的换乘线颜色；按「线路 + 数据指纹」缓存。 */
    private static List<Stop> stopsFor(Route route) {
        long signature = stopsSignature();
        CachedStops cached = STOPS.get(route.id);
        if (cached != null && cached.signature == signature) {
            return cached.stops;
        }
        List<Stop> stops = buildStops(route);
        if (STOPS.size() > 16) {
            STOPS.clear();
        }
        STOPS.put(route.id, new CachedStops(signature, stops));
        return stops;
    }

    /**
     * 站序：MTR 里一条完整线路 = 两条 Route（上行 / 下行），哪怕没用 {@code ||} 标方向，
     * 只要颜色一样就属于同一条线。所以这里以选中的 Route 为基准排站序，
     * 再把所有<b>同色</b> Route 的站台 id 并进对应车站（两个方向的站台都能认出「当前站」），
     * 生成整幅线路图用的是这条合并后的站序，而不是单行的一半。
     */
    private static List<Stop> buildStops(Route route) {
        DataCache cache = ClientData.DATA_CACHE;
        List<Stop> list = new ArrayList<>();
        long lastStationId = -1L;
        for (Route.RoutePlatform rp : route.platformIds) {
            // 客户端只同步到玩家附近的车站，DATA_CACHE 里可能没有远端车站；
            // 线路数据本身带着站 id / 站名，优先用它，线路图才能画出完整线路。
            Station station = cache.platformIdToStation.get(rp.platformId);
            final long stationId;
            final String stationName;
            if (station != null) {
                stationId = station.id;
                stationName = station.name;
            } else if (rp.stationId != 0L && !rp.stationName.isEmpty()) {
                stationId = rp.stationId;
                stationName = rp.stationName;
            } else {
                continue;
            }
            if (stationId == lastStationId) {
                // 同一车站的上下行站台合并成一个站
                if (!list.isEmpty()) {
                    list.get(list.size() - 1).platformIds.add(rp.platformId);
                }
                continue;
            }
            lastStationId = stationId;
            // 按 | 切成两段：左段整段算中文段（英文/数字也算）、右段整段算英文段，
            // 缩放判定只看两段各自的字符数（见 NAME_CN_LIMIT / NAME_EN_LIMIT 的注释）
            String[] parts = stationName.split("\\|", 2);
            list.add(new Stop(stationId, parts[0], parts.length > 1 ? parts[1] : "", rp.platformId));
        }

        if (!list.isEmpty()) {
            Set<Long> ids = new HashSet<>();
            Map<Long, Stop> byStation = new HashMap<>();
            for (Stop stop : list) {
                ids.add(stop.stationId);
                byStation.put(stop.stationId, stop);
            }
            // 同色 = 同一条线的另一方向：把它的站台也归到已有车站，别当成换乘
            int lineColor = route.color & 0xFFFFFF;
            for (Route other : ClientData.ROUTES) {
                if (other == route || other.isHidden
                        || (other.color & 0xFFFFFF) != lineColor) {
                    continue;
                }
                for (Route.RoutePlatform rp : other.platformIds) {
                    final long sid = stationIdOf(rp);
                    if (sid == 0L) {
                        continue;
                    }
                    Stop stop = byStation.get(sid);
                    if (stop != null) {
                        stop.platformIds.add(rp.platformId);
                    }
                }
            }
            // 换乘线路：自己扫 ClientData.ROUTES（**不依赖 MTR 的 stationIdToRoutes 表** ——
            // 那张表只在 MTR 同步完成后才填，且只含非隐藏线路；测试 / 刚改完线路时经常是空的，
            // 于是整个换乘部分消失）。按颜色去重、跳过本线颜色，再按首字母排序。
            Map<Long, List<Route>> extra = new HashMap<>();
            for (Route other : ClientData.ROUTES) {
                if (other == route || other.isHidden
                        || (other.color & 0xFFFFFF) == lineColor) {
                    continue;
                }
                for (Route.RoutePlatform rp : other.platformIds) {
                    final long sid = stationIdOf(rp);
                    if (sid == 0L || !ids.contains(sid)) {
                        continue;
                    }
                    List<Route> lines = extra.computeIfAbsent(sid, k -> new ArrayList<>());
                    boolean seen = false;
                    for (Route line : lines) {
                        if ((line.color & 0xFFFFFF) == (other.color & 0xFFFFFF)) {
                            seen = true;
                            break;
                        }
                    }
                    if (!seen) {
                        lines.add(other);
                    }
                }
            }
            for (Stop stop : list) {
                List<Route> lines = extra.get(stop.stationId);
                if (lines == null) {
                    continue;
                }
                // 排列顺序（用户 20261117）：只看首字母，数字 > 英文 > 汉字；
                // 排序键相同时按颜色定序，保证任何名字（含单字母 "A"）排序稳定、不丢牌。
                lines.sort((a, b) -> {
                    int byName = interchangeSortKey(a.name).compareTo(interchangeSortKey(b.name));
                    return byName != 0 ? byName : Integer.compare(a.color & 0xFFFFFF, b.color & 0xFFFFFF);
                });
                // 换乘线数量不设上限（用户 20261127：一个站可以有无穷多个换乘牌），
                // 牌按 BADGES_PER_COL 一块一行、4 行一列往右排。
                int n = lines.size();
                int[] colors = new int[n];
                String[] names = new String[n];
                for (int i = 0; i < n; i++) {
                    colors[i] = lines.get(i).color & 0xFFFFFF;
                    names[i] = normalizeLineName(lines.get(i).name);
                }
                stop.interchange = colors;
                stop.interchangeName = names;
            }
        }
        return list;
    }

    /**
     * 站台 → 车站 id：优先用本地映射表（玩家附近的车站），
     * 远端车站不在表里时退回线路数据自带的 stationId（见 {@link #buildStops} 的注释）。
     */
    private static long stationIdOf(Route.RoutePlatform routePlatform) {
        Station station = ClientData.DATA_CACHE.platformIdToStation.get(routePlatform.platformId);
        return station != null ? station.id : routePlatform.stationId;
    }

    /**
     * 换乘牌排序键：**只看首字母**，优先级 数字 > 英文 > 汉字。
     * 数字按数值（"2asd..." 只看开头 '2'，不会被后面的字符干扰）；
     * 英文按 A~Z；汉字排在最后。取中文名首字母，中文名为空才取英文名。
     */
    private static String interchangeSortKey(String rawName) {
        String normalized = normalizeLineName(rawName);
        String[] parts = normalized.split("\\|", 2);
        String cn = parts[0];
        for (int i = 0; i < cn.length(); i++) {
            char c = cn.charAt(i);
            if (Character.isDigit(c)) {
                return "0" + String.format("%4s", String.valueOf(c)).replace(' ', '0');
            }
            if (Character.isLetter(c)) {
                if (c < 128) {
                    return "1" + Character.toUpperCase(c);   // 英文首字母
                }
                return "2" + c;                              // 汉字（排最后）
            }
        }
        String en = parts.length > 1 ? parts[1] : "";
        for (int i = 0; i < en.length(); i++) {
            char c = en.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                if (c < 128) {
                    return Character.isDigit(c)
                            ? "0" + String.format("%4s", String.valueOf(c)).replace(' ', '0')
                            : "1" + Character.toUpperCase(c);
                }
                return "2" + c;
            }
        }
        return "3";
    }

    /**
     * 把 MTR 的线路名规范成「中文|English」：
     * <p>
     * 根因：用户项目里的线路名常常只填了名字（「2」「21S」「A」「快线1」「机场线」），
     * 没写「号线」也没写 {@code |Line X}，原样画换乘牌上就只剩一个光秃秃的名字。
     * <b>所有线路都强制补「号线」和翻译</b>（用户 20261117）：
     * 「2」→「2号线|Line 2」、「21S」→「21S号线|Line 21S」、
     * 「快线1」→「快线1号线|Line 快线1」、「机场线」→「机场线号线|Line 机场线」；
     * 名字已带「号线」或已有翻译的（如「4号线|Line 4」）原样保留。
     */
    private static String normalizeLineName(String name) {
        if (name == null || name.isEmpty()) {
            return "线路|Line";
        }
        String[] parts = name.split("\\|", 2);
        String cn = parts[0].trim();
        String en = parts.length > 1 ? parts[1].trim() : "";
        String code = cn.endsWith("号线") ? cn.substring(0, cn.length() - 2) : cn;
        if (!cn.endsWith("号线")) {
            cn = code + "号线";
        }
        if (en.isEmpty()) {
            en = "Line " + code;
        }
        return cn + "|" + en;
    }

    /** 站序缓存指纹：除了线路颜色 / 站台数据，还要包含线路名（改名字也要重烘）。 */
    private static long stopsSignature() {
        long sig = PsdLineColor.colorSignature();
        for (Route route : ClientData.ROUTES) {
            sig = sig * 31 + (route.name == null ? 0 : route.name.hashCode());
            sig = sig * 31 + (route.color & 0xFFFFFF);
        }
        return sig;
    }

    // ------------------------------------------------------------------ 贴图烘焙

    /**
     * 牌子贴图缓存（键里带线路指纹 / 站名内容哈希 / 尺寸 / 分段）。
     * <p>
     * <b>用 accessOrder 的 LinkedHashMap 当 LRU</b>：原来是普通 HashMap，
     * 淘汰取的是「哈希顺序最前面」的那几个 —— 可能正好是屏幕上正看着的那张，
     * 释放之后下一帧又要同步重烘（一次就是几十万像素的像素级绘制），来回抖成卡顿。
     * 按访问顺序淘汰后只会回收真的很久没画到的，可见的线路图不会被反复重烘。
     * 贴图内容、分辨率、清晰度完全不变。
     */
    private static final Map<String, ResourceLocation> TEXTURES =
            new LinkedHashMap<>(64, 0.75F, true);
    private static final Map<ResourceLocation, RenderType> TYPES = new HashMap<>();

    /**
     * 被 LRU 淘汰、但还不能立刻 {@code release} 的贴图。
     * <p>
     * 光影（Oculus/Iris）的 {@code FullyBufferedMultiBufferSource} 会把这一帧的
     * 半透明 quad 攒到 {@code beginTranslucents} 才真正提交。如果 BER 在绘制途中
     * 淘汰并立刻释放某张贴图，前面已经进缓冲的牌子在提交时就采到一张已删除的纹理 ——
     * 原版（立即绘制）看不出来，光影下就是「线路图空了一块」。
     * 所以淘汰只从缓存表移除，真正的 GL 释放在本帧 {@code AFTER_LEVEL}（所有批次都提交完）之后做。
     */
    private static final List<ResourceLocation> PENDING_RELEASE = new ArrayList<>();

    /** 资源重载（F3+T）后全部作废：字体可能换了，旧图一律丢弃重烘。 */
    static void invalidate() {
        Minecraft minecraft = Minecraft.getInstance();
        for (ResourceLocation location : TEXTURES.values()) {
            minecraft.getTextureManager().release(location);
        }
        for (ResourceLocation location : PENDING_RELEASE) {
            minecraft.getTextureManager().release(location);
        }
        PENDING_RELEASE.clear();
        TEXTURES.clear();
        TYPES.clear();
        DATA.clear();
        STOPS.clear();
    }

    /**
     * 每帧渲染全部结束（{@code RenderLevelStageEvent.Stage.AFTER_LEVEL}）后调用：
     * 真正释放本帧被 LRU 淘汰的贴图。此时光影的批处理已经提交完，不会再采到已删纹理。
     * <p>
     * 同一个 key 可能在同帧内被重新烘出来并复用同一个 {@link ResourceLocation}
     * （名字是 key 的哈希），所以释放前必须确认它已经不在 {@link #TEXTURES} 里。
     */
    static void releasePendingTextures() {
        if (PENDING_RELEASE.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        for (int i = 0; i < PENDING_RELEASE.size(); i++) {
            ResourceLocation location = PENDING_RELEASE.get(i);
            if (!TEXTURES.containsValue(location)) {
                minecraft.getTextureManager().release(location);
            }
        }
        PENDING_RELEASE.clear();
    }

    /**
     * 已经烘好的贴图直接返回；没烘过才走 {@link #boardTexture}（那一步需要传烘焙闭包）。
     * <p>
     * 命中路径每帧每格都会走一遍，先查表可以避免为了传 {@code Supplier} 而每格新建一个
     * 捕获 7~17 个变量的 lambda（一条长焊接段每帧就是几十个对象）。
     */
    private static ResourceLocation cachedTexture(String key) {
        return TEXTURES.get(key);
    }

    private static ResourceLocation boardTexture(String key,
                                                 java.util.function.Supplier<NativeImage> bake) {
        ResourceLocation existing = TEXTURES.get(key);
        if (existing != null) {
            return existing;
        }
        // 字体还没就绪（资源管理器未可用 / 首次加载中）时不要烘：那时排版会回退到
        // Java 系统字体，烘出来的图会被缓存住，表现为「某个箭头档位的牌子是系统字体」。
        // 这里直接不画，等字体可用后由 tick() 统一作废旧图重烘。
        if (!PsdSignFont.isAvailable()) {
            return null;
        }
        // 同步烘焙：新档位 / 新内容的牌子必须当帧就画出来。
        // 之前用后台线程烘，烘焙期间这里返回 null、这一帧什么都不画，
        // 玻璃吊板的方块模型就露出 MTR 原版牌 —— 用户看到的就是
        // 「刷到某个箭头档位时字体变成 MTR 字体」（20261118 根因）。
        NativeImage image;
        try {
            image = bake.get();
        } catch (Throwable t) {
            NanchangMetro.LOGGER.error("吊板贴图烘焙失败 key={}", key, t);
            return null;
        }
        return image == null ? null : registerTexture(key, image);
    }

    private static ResourceLocation registerTexture(String key, NativeImage image) {
        if (TEXTURES.size() >= MAX_TEXTURES) {
            Iterator<Map.Entry<String, ResourceLocation>> it = TEXTURES.entrySet().iterator();
            for (int i = 0; i < EVICT_BATCH && it.hasNext(); i++) {
                ResourceLocation location = it.next().getValue();
                // 不能在这里直接 release：光影可能已经把这张图上的 quad 攒进本帧批次了。
                // 只从缓存表移除，等本帧 AFTER_LEVEL 再真正释放（见 PENDING_RELEASE）。
                TYPES.remove(location);
                it.remove();
                PENDING_RELEASE.add(location);
            }
        }
        ResourceLocation location = NanchangMetro.id("board/" + Integer.toHexString(key.hashCode()));
        // 同一个 key 在本帧内被淘汰后又重新烘出来：旧纹理还挂在 PENDING_RELEASE 里，
        // 先把它释放掉再注册新的，避免旧 GL 纹理永远泄漏（不能误释放正在使用的同名纹理）。
        if (PENDING_RELEASE.remove(location)) {
            Minecraft.getInstance().getTextureManager().release(location);
        }
        // 静态纹理：上传一次、立刻释放 CPU 侧像素，之后不再每 tick 重传（见 bakedTexture）
        Minecraft.getInstance().getTextureManager().register(location,
                RenderNanchangPSDDiaoban.bakedTexture(image));
        TEXTURES.put(key, location);
        TYPES.put(location, RenderNanchangPSDDiaoban.createSignRenderType(location));
        return location;
    }

    // ------------------------------------------------------------------ 整排牌子

    /** 箭头档位（同 {@code BlockNanchangPSDGlassTop.ARROW_DIRECTION}）：0 左 / 1 右 / 2 双向 / 3 无。
     *  这里只用到前三档：3（无）时调用方根本不画方向牌，所以不需要常量。 */
    public static final int ARROW_LEFT = 0;
    public static final int ARROW_RIGHT = 1;
    public static final int ARROW_BOTH = 2;

    /** MTR 自带的白色左箭头贴图（按顶点色染色；现在统一烘进贴图，只取它的 alpha）。 */
    private static final ResourceLocation MTR_ARROW =
            new ResourceLocation("mtr", "textures/block/sign/arrow.png");

    /**
     * 画一整排**玻璃吊板**上的线路图（玻璃段共用一张贴图，每格画 {@code i/N} 那一竖条）。
     * <p>
     * 内容类型按南昌的排法由调用方（{@code glassSegmentIndex % 2}）决定。
     * 刷子档位决定线路图是否反向（反汇编 MTR {@code RenderRouteBase}：MTR 的线路图
     * 也由刷子的 {@code arrowDirection} 档位决定是否反向）：
     * 档位与行车方向<b>相反</b>（反向）→ 站序倒排重烘（和 MTR 的 reversed 一样是
     * 站序反过来重新生成，文字仍正读，不是像素镜像）；双向 / 无 / 正向都画正常线路图。
     */
    public static void renderMapRun(PoseStack poseStack, MultiBufferSource bufferSource,
                                    BlockState state, BlockPos pos, int packedLight,
                                    int index, int count, int arrowDirection) {
        Resolved d = data(pos);
        if (d == null || count <= 0 || index < 0 || index >= count || !pushSignPose(poseStack, state)) {
            return;
        }
        try {
            // 内容朝向按**档位绝对决定**（用户 20261122 的规则）：
            //   左(0) / 双向(2) / 空(3) → 内容朝左；右(1) → 内容朝右。
            // 线路图这边靠「站序倒排」实现：视图的行车方向要等于档位要求的方向，
            // 与线路自己的自然方向（{@code d.arrowRight}）无关，所以两者不同就 flip。
            // 旧逻辑只在「左档 + 自然朝右」「右档 + 自然朝左」才 flip，双向 / 空白档会
            // 跟着线路自身方向走 —— 同一排吊板刷同一档，线路方向一变朝向就变，看着就是「反的」。
            boolean wantRight = arrowDirection == ARROW_RIGHT;
            boolean flip = d.arrowRight != wantRight;
            // 线路图烘焙分辨率（用户 20261121「清晰度要和其他部分一致」+「三角斜边要直」）：
            // 整排贴图宽度 = 每格像素宽 × 格数，焊接段一长就会超过 GL 纹理上限，
            // 旧逻辑只能把 layoutH 减半（整块线路图糊成一半密度）。
            // 现在按固定格数切块，每块单独一张纹理、仍按整排坐标排版；
            // 且<b>密度在站名牌基础上再 ×2</b> —— 三角斜边、圆、弧形箭头、小字都有双倍像素，
            // 物理尺寸完全不变（所有版式坐标都是从 layoutH 按比例推出来的）。
            final int[] mapSize = mapLayoutSize();
            final int layoutH = mapSize[0];
            final int canvasH = mapSize[1];
            final int cellW = mapSize[2];
            final int chunkCells = mapChunkCells(layoutH, cellW, canvasH);
            // 本格要显示的「整排竖条」（从<b>内容左端</b>数）：本地 +x 朝屏幕左（20261116 实测），
            // index 小的格在屏幕右，而贴图/内容的左端对应屏幕左，
            // 所以方块 index 显示竖条 T = count-1-index。
            // <b>块编号必须也按内容左端数</b>（20261123 修复）：烘焙时 chunkStartPx = chunkStart*cellW
            // 是「从内容左端起第 chunkStart 条竖条开始」，如果块按 index 从屏幕右端数，
            // 拿到的就是<b>对称位置</b>上的块 —— 单块时两个错误恰好抵消（整排一张，怎么取都对），
            // 多块时只有中间块碰巧对，两侧显示镜像回放内容（用户：超过 3 格后
            // 「终点站 A B C D | B A 终点站 空白」，左右对称、方向相反）。
            final int slice = count - 1 - index;
            final int chunk = slice / chunkCells;
            final int chunkStart = chunk * chunkCells;
            final int chunkCount = Math.min(chunkCells, count - chunkStart);
            final int local = slice - chunkStart;   // 块内竖条（从贴图左端数，不再翻转）
            final int w = boardWidth(layoutH, chunkCount);
            final Resolved view = flip ? d.flippedView() : d;
            // 站名 / 换乘线路名的内容哈希：直接取 Resolved 上缓存的那份（每 2 秒才重算一次），
            // 不再每帧每格拼接整条线路的站名。
            // 键里必须带内容哈希：改站名不改线路色时 colorSignature 不变，
            // 没站名就会一直命中旧贴图（「线路图上的旧站名」就是这么留下的）。
            final int contentHash = d.mapContentHash(flip);
            // 贴图键同样每帧都要：参数没变就复用上次拼好的字符串
            // （8 个字段的拼接 + 一次 map 查询，能省就省；键的每个组成项都进了 params）
            int params = count;
            params = params * 31 + chunkCells;
            params = params * 31 + chunk;
            params = params * 31 + w;
            params = params * 31 + canvasH;
            params = params * 31 + view.currentIndex;
            params = params * 31 + contentHash;
            params = params * 2 + (flip ? 1 : 0);
            long colorSig = PsdLineColor.colorSignature();
            if (d.mapKey == null || params != d.mapKeyParams || colorSig != d.mapKeySig) {
                d.mapKey = "maprun|" + count + "|" + chunkCells + "|" + chunk + "|" + w + "|"
                        + canvasH + "|" + view.currentIndex
                        + "|" + colorSig + "|" + contentHash + "|" + flip;
                d.mapKeyParams = params;
                d.mapKeySig = colorSig;
            }
            ResourceLocation texture = cachedTexture(d.mapKey);
            if (texture == null) {
                texture = boardTexture(d.mapKey,
                        () -> bakeMapChunk(view, count, chunkStart, w, canvasH, layoutH));
            }
            if (texture != null) {
                drawSliced(poseStack, bufferSource, texture, local, chunkCount, packedLight, state);
            }
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * 画一整排**门洞吊板**上的方向牌（往XX方向 / 下一站），同样按整排切片。
     * <p>
     * MTR 里 psd_top 下面接门时是 ARROW 牌，这里照做：整排（一对门 = 2 格）共用一幅，
     * 圆 + 箭头放在整排左端 / 右端 / 两端 / 都不放，尺寸恒定。
     * <p>
     * 「终点站 / Terminus」只看<b>本站是不是线路终点站</b>（{@link Resolved#terminal}），
     * 与玻璃变体无关 —— 目的地（DEST）玻璃在中间站照常显示「往XX方向 / 下一站」
     * （用户 20261123 晚：中间的车站显示「终点站」是错的）。
     */
    public static void renderDirectionRun(PoseStack poseStack, MultiBufferSource bufferSource,
                                          BlockState state, BlockPos pos, int packedLight,
                                          int index, int count, int arrowDirection) {
        Resolved d = data(pos);
        if (d == null || count <= 0 || index < 0 || index >= count || !pushSignPose(poseStack, state)) {
            return;
        }
        try {
            final int[] size = texSize(count);
            final int w = size[0];
            final int canvasH = size[1];
            final int layoutH = size[2];

            // 终点站牌（用户 20261123）：本站就是线路的终点站 → 方向部分只显示居中两行
            // 「终点站 / Terminus」。没有中间的线路色横线、也没有圆圈箭头；文字按<b>整排宽度</b>居中，
            // 所以焊了几块玻璃都保持居中。目的地（DEST）玻璃不特判 —— 中间站照样显示「往XX方向」。
            final boolean terminusLabel = d.terminal;

            // 方向牌文字内容哈希取 Resolved 上缓存的那份（每 2 秒才重算一次），
            // 不再每帧每格拼接 4 段文字再 hashCode（方向牌比线路图更贵，每段都是吊板）。
            // **线路颜色必须进键**：这条 1 像素横线是烘死在贴图里的，
            // 之前键里只有文字内容 —— 改线路颜色后键不变，永远命中改色前的旧贴图，
            // 于是「色带 / 圆盘变色了、中间横线还是旧色」；不同箭头档位各自命中
            // 不同时间烘的旧图，看起来就是「刷不同方向颜色不一样」。
            // 键本身按参数缓存，没变就不重新拼字符串。
            // 终点站牌是固定内容，键里不需要文字哈希（换站名也不用重烘）。
            int dirParams = count;
            dirParams = dirParams * 31 + w;
            dirParams = dirParams * 31 + canvasH;
            dirParams = dirParams * 31 + arrowDirection;
            dirParams = dirParams * 31 + (d.lineColor & 0xFFFFFF);
            dirParams = dirParams * 31 + (terminusLabel ? 1 : 0);
            if (!terminusLabel) {
                dirParams = dirParams * 31 + d.directionContentHash();
            }
            if (d.dirKey == null || dirParams != d.dirKeyParams) {
                d.dirKey = "dirrun|" + count + "|" + w + "|" + canvasH + "|" + arrowDirection
                        + "|" + (d.lineColor & 0xFFFFFF)
                        + (terminusLabel ? "|t" : "|" + d.directionContentHash());
                d.dirKeyParams = dirParams;
            }
            ResourceLocation texture = cachedTexture(d.dirKey);
            if (texture == null && terminusLabel) {
                texture = boardTexture(d.dirKey, () -> bakeTerminusLabel(w, canvasH, layoutH));
            } else if (texture == null) {
                // 统一算一次方向牌布局：四段文字共用同一字号（中文一个、英文一个），
                // 字号只由「任何箭头档位下最窄的可用宽度」决定，不随档位缩放；
                // 刷子换方向时只移动两列的位置、由中间的空白伸缩来吸收，字大小不变。
                // 布局结果按（整排格数 / 版式高 / 档位）缓存在 Resolved 上：这函数里要做 8 次
                // PsdSignFont.measure（每次都拼字符串键），原来每帧每块都要跑一遍。
                DirLayout layout = d.cachedDirLayout(count, layoutH, arrowDirection);
                if (layout == null) {
                    String destCn0 = d.textDestCn();
                    String destEn0 = d.textDestEn();
                    String nextCn0 = d.textNextCn();
                    String nextEn0 = d.textNextEn();
                    layout = directionLayout(count, w, canvasH, layoutH,
                            arrowDirection, destCn0, destEn0, nextCn0, nextEn0);
                    d.putDirLayout(count, layoutH, arrowDirection, layout);
                }
                final float l0 = layout.l0;
                final float l1 = layout.l1;
                final float r0 = layout.r0;
                final float r1 = layout.r1;
                final float r = layout.r;
                final int cnPx = layout.cnPx;
                final int enPx = layout.enPx;
                float circleY = layout.circleY;

                boolean both = arrowDirection == ARROW_BOTH;
                boolean showLeft = arrowDirection == ARROW_LEFT || both;
                boolean showRight = arrowDirection == ARROW_RIGHT || both;
                // 「内容朝向」（用户 20261122 明确规则）：左(0) / 双(2) / 空(3) → 内容朝左，
                // 右(1) → 内容朝右。不 swap 时目的地（往XX方向）占左列、左对齐贴左端 —— 内容朝左；
                // 右档 swap 后目的地换到右列、右对齐贴右端 —— 内容朝右。
                final boolean swap = arrowDirection == ARROW_RIGHT;
                float cxLeft = BOARD_MARGIN + r;
                float cxRight = count - BOARD_MARGIN - r;
                // 圆圈 / 箭头改成**烘进贴图**（20261118），不再走运行时 quad：
                // 圆心位置用「整排宽度的比例」，半径用方块坐标 —— bakeDirectionBoard 里换算成像素。
                final float leftU = cxLeft / count;
                final float rightU = cxRight / count;
                final boolean showL = showLeft;
                final boolean showR = showRight;
                final float circleYModel = circleY;
                final float radiusBlocks = r;
                texture = boardTexture(d.dirKey,
                        () -> bakeDirectionBoard(d, w, canvasH, layoutH, l0, l1, r0, r1, cnPx, enPx,
                                swap, showL, showR, leftU, rightU,
                                circleYModel, radiusBlocks));
            }
            if (texture == null) {
                return;
            }
            drawSliced(poseStack, bufferSource, texture, count - 1 - index, count, packedLight, state);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * 单张**线路图**纹理的宽度上限：**固定 8192**（GPU 报得更小就跟着更小）。
     * <p>
     * 原来跟着 {@code GL_MAX_TEXTURE_SIZE} 走（最多 16384），在高动态纹理分辨率下
     * 一张 3 格线路图就会到 8331 px（分辨率 4：每格 2777）。驱动虽然报 16384，但
     * 光影 / Iris / Oculus 的批处理路径在部分设备上对超过 8192 的 sampler 纹理会
     * 整块不上传 —— 表现正好是「3 格以上焊一起后线路图空一块」，而开发机（分辨率低
     * 或没开光影）复现不了。8192 能保证 2 格（5554px）一张、3 格自动切成 2+1，
     * **密度一点不降**，贴图张数也不会像固定 4096 那样翻倍。
     * <p>
     * 只限制线路图；方向牌（{@link #texSize}）仍按 {@link #maxBoardWidth()} 走 ——
     * 方向牌是一整排一张图，不能因为 8192 上限把长段的方向牌密度减半。
     */
    private static final int MAP_TEXTURE_MAX_WIDTH = 8192;

    private static int boardMaxWidth;
    private static int mapMaxWidth;

    /** GPU 报的最大纹理宽度（至少 4096、最多 16384），只查一次。 */
    private static int maxBoardWidth() {
        if (boardMaxWidth == 0) {
            int gl = 0;
            try {
                // 只在渲染线程（BER）里调用，GL 上下文可用
                gl = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_MAX_TEXTURE_SIZE);
            } catch (Throwable ignored) {
                // 取不到就按 4096 保守处理
            }
            boardMaxWidth = Math.max(4096, Math.min(16384, gl > 0 ? gl : 4096));
        }
        return boardMaxWidth;
    }

    /** 线路图单张纹理的宽度上限：在 GPU 上限之上再压到 {@link #MAP_TEXTURE_MAX_WIDTH}。 */
    private static int mapMaxWidth() {
        if (mapMaxWidth == 0) {
            mapMaxWidth = Math.min(MAP_TEXTURE_MAX_WIDTH, maxBoardWidth());
        }
        return mapMaxWidth;
    }
    /** 单张贴图的总像素预算（防「超高分辨率 + 超长焊接段」开出几百 MB）：约 48 MB。 */
    private static final long MAX_BOARD_PIXELS = 12_000_000L;

    /**
     * 整排牌子贴图尺寸 <b>{宽, 画布高, 版式高}</b>。
     * 宽按原基准高 BASE_PANEL_H 算（每格像素密度 = {@link PsdSignFont#canvasHeight()}，
     * 和「当前站」吊板**完全同一套密度**），画布高按新牌面 PANEL_H 同比例放大 ——
     * 多出来的画布高度在牌面底部，专门给换乘牌；版式仍按版式高（原基准）算，
     * 保证字 / 色带 / 牌的物理位置大小完全不变。
     * <p>
     * <b>20261119 用户报的「目的地 / 线路图和当前站的分辨率不一致」根因：</b>
     * 原来这里写死了 {@code w > 4096 就把 layoutH 减半}，而「当前站」吊板是按
     * {@code canvasHeight()} 出图的 —— 焊接段一长（或 MTR 动态纹理分辨率调高），
     * 线路图 / 目的地就被静默降到一半甚至四分之一密度，看着比当前站糊得多。
     * 现在只在「超过 GL 纹理上限」或「超过总像素预算」时才降，常规情况一格像素都不降。
     * <p>
     * 注意：密度一改，{@code renderMapRun} 的贴图键里带 {@code w / canvasH}，
     * 会自动重烘，不用手动清缓存。
     */
    /**
     * 贴图尺寸的单条目缓存：BER 每帧、每块玻璃吊板都会问一次 {@code texSize(count)}，
     * 原来每格都要读一次 MTR 配置（{@code canvasHeight → Config.dynamicTextureResolution()}）、
     * 算一遍 {@code boardWidth} 并 {@code new int[3]} —— 一条站台几十格 × 60fps 就是每秒
     * 几千次配置读取 + 对象分配。结果只由 (整排格数, 画布高) 决定：格数变化（焊接/拆分）
     * 或动态纹理分辨率变化都会让键对不上、自动重算，命中时零分配、零配置读取。
     * <p>
     * 缓存键存的是<b>循环减半前</b>的画布高（{@code baseLayout}），循环里减半后的
     * {@code layoutH} 只进返回值 —— 否则减半后再次进入会用错基准。
     */
    private static int texSizeCount = -1;
    private static int texSizeLayout = -1;
    private static int[] texSizeResult;

    private static int[] texSize(int count) {
        int baseLayout = PsdSignFont.canvasHeight();
        int[] cached = texSizeResult;
        if (cached != null && count == texSizeCount && baseLayout == texSizeLayout) {
            return cached;
        }
        int maxW = maxBoardWidth();
        int layoutH = baseLayout;
        int w = boardWidth(layoutH, count);
        while (layoutH > 64
                && (w > maxW || (long) w * boardHeight(layoutH) > MAX_BOARD_PIXELS)) {
            layoutH /= 2;
            w = boardWidth(layoutH, count);
        }
        int[] result = new int[]{w, boardHeight(layoutH), layoutH};
        texSizeCount = count;
        texSizeLayout = baseLayout;
        texSizeResult = result;
        return result;
    }

    private static int boardWidth(int layoutH, int count) {
        return Math.max(64, Math.round(layoutH * (count * 16.0F) / (BASE_PANEL_H * 16.0F)));
    }

    private static int boardHeight(int layoutH) {
        return Math.round(layoutH * PANEL_H / BASE_PANEL_H);
    }

    /**
     * 把整排贴图里第 {@code slice} 条竖条（<b>从贴图左端数</b>）画到本格上。
     * <p>
     * 调用方负责把「方块 → 竖条」的对应关系算好：
     * 方向牌整排一张，传 {@code count-1-index}（20261116 实测：本地 +x 朝屏幕左，
     * index 小的格在屏幕右）；线路图切块后传「块内竖条号」（切块本身的块编号
     * 已按内容左端数，见 {@code renderMapRun}）。
     * <p>
     * 光照必须用 BER 传进来的 {@code packedLight}（和普通方块模型 / MTR 自己的
     * {@code RenderRouteBase} 一样受环境光、昼夜、方块光影响），<b>绝不能写 {@code 0xF000F0}</b>：
     * 站名是纯黑（乘任何光照仍是黑）看不出来，但线路色带、站点圆、换乘矩形这些彩色内容
     * 会被全亮光照画成自发光，夜里整幅线路图亮得像灯箱（用户 20261123 反馈）。
     */
    private static void drawSliced(PoseStack poseStack, MultiBufferSource bufferSource,
                                   ResourceLocation texture, int slice, int slices, int packedLight,
                                   BlockState state) {
        float u0 = (float) slice / slices;
        float u1 = (float) (slice + 1) / slices;
        // 只在「有凹槽的那一端」让开，规则照抄色带（RenderNanchangPSDGlassTop 里那套 switch）：
        // 玻璃上盖用 GlassSide（left/middle/right/single/end_left/end_right），
        // 纯吊板用 IBlock.SIDE（left/right）。和相邻方块接上的那一侧不让 → 刷成一排时内容连续。
        float leftInset = 0.0F;
        float rightInset = 0.0F;
        float groove = SLICE_EDGE_INSET;
        if (state.hasProperty(BlockNanchangPSDGlass.SIDE)) {
            BlockNanchangPSDGlass.GlassSide side = state.getValue(BlockNanchangPSDGlass.SIDE);
            // 尾端已经吸附（welded）时那一侧没有凹槽，要铺到方块边缘和邻居接上
            boolean welded = !state.hasProperty(BlockNanchangPSDGlassTop.CONNECTED)
                    || state.getValue(BlockNanchangPSDGlassTop.CONNECTED);
            switch (side) {
                case LEFT -> leftInset = groove;
                case RIGHT -> rightInset = groove;
                case SINGLE -> {
                    leftInset = groove;
                    rightInset = groove;
                }
                case END_LEFT -> {
                    // 正面从转角回廊起点 x=5.2 开始（与色带一致）
                    leftInset = 5.2F / 16.0F;
                    rightInset = welded ? 0.0F : groove;
                }
                case END_RIGHT -> {
                    leftInset = welded ? 0.0F : groove;
                    rightInset = 10.8F / 16.0F;
                }
                default -> {
                    // MIDDLE：两端都和邻居接上，整条铺满
                }
            }
        } else if (state.hasProperty(Mtr.SIDE)) {
            org.mtr.mod.block.IBlock.EnumSide side = state.getValue(Mtr.SIDE);
            leftInset = side == org.mtr.mod.block.IBlock.EnumSide.LEFT ? groove : 0.0F;
            rightInset = side == org.mtr.mod.block.IBlock.EnumSide.RIGHT ? groove : 0.0F;
        }
        float uLeft = u0 + (u1 - u0) * leftInset;
        float uRight = u1 - (u1 - u0) * rightInset;
        quad(poseStack, bufferSource, TYPES.get(texture),
                leftInset, PANEL_TOP, 1.0F - rightInset, PANEL_BOTTOM, Z_TEXT,
                uLeft, 0.0F, uRight, 1.0F, 255, 255, 255, packedLight);
    }

    /** 方向牌的文字层：左「往XX方向 / 横线 / To XX」、右「下一站 / Next」。
     *  {@code canvasH} 是画布高（按新牌面放大），{@code layoutH} 是版式基准高（原 5.9 对应）。
     *  {@code cnPx / enPx} 由 {@link #directionLayout} 统一算好传入：
     *  <b>四段文字共用同一字号</b>，刷箭头方向时不会跟着变。
     *  {@code swap = true}（箭头朝右档位）：左右两列内容互换，其他档位不换（用户 20261118）。 */
    private static NativeImage bakeDirectionBoard(Resolved d, int width, int canvasH, int layoutH,
                                                  float l0, float l1, float r0, float r1,
                                                  int cnPx, int enPx, boolean swap,
                                                  boolean showLeft, boolean showRight,
                                                  float leftU, float rightU,
                                                  float circleY, float radiusBlocks) {
        String destCn = d.textDestCn();
        String destEn = d.textDestEn();
        String nextCn = d.textNextCn();
        String nextEn = d.textNextEn();
        // 箭头朝右：整块左右对调（目的地换到右边、下一站换到左边），其余档位保持原排布
        String leftCn = swap ? nextCn : destCn;
        String leftEn = swap ? nextEn : destEn;
        String rightCn = swap ? destCn : nextCn;
        String rightEn = swap ? destEn : nextEn;
        // 字号跟内容走：中文「往XX方向」用 cnPx，「下一站」用翻译字号 enPx
        int leftCnPx = swap ? enPx : cnPx;
        int rightCnPx = swap ? cnPx : enPx;

        // 固定版式：往XX方向 = 左列，下一站 = 右列（不随箭头档位左右对调）
        float destX0 = l0 * width;
        float destX1 = l1 * width;
        float nextX0 = r0 * width;
        float nextX1 = r1 * width;
        float destAvail = Math.max(designPx(6, layoutH / DESIGN_HEIGHT), destX1 - destX0);
        float nextAvail = Math.max(designPx(6, layoutH / DESIGN_HEIGHT), nextX1 - nextX0);
        // 左对齐锚点 = 左边界，右对齐锚点 = 右边界
        float destAnchor = destX0;
        float nextAnchor = nextX1;

        List<PsdSignFont.TextRun> runs = new ArrayList<>();
        // 字号：目的地中文 = cnPx；两行翻译 = enPx；**「下一站」用翻译的 enPx**
        // （用户 20261118：下一站与翻译一样大，比目的地小一点）。
        // 「下一站」与「目的地」共用同一中文基线 → 底端对齐、顶端不同（下一站更矮）。
        // 整块（4 段文字 + 横线 + 箭头圆圈）下移，使垂直中心 = 吊板牌面的 1/2 位置。
        float shift = directionBlockShift(layoutH, canvasH, cnPx, enPx);
        float rowCn = ROW_CN * layoutH + shift;
        float lineY = directionRuleY(rowCn, cnPx, enPx);
        float rowEn = lineY + 0.5F * enPx + TEXT_ASCENT * enPx;
        if (!leftCn.isEmpty()) {
            runs.add(new PsdSignFont.TextRun(leftCn, leftCnPx, destAnchor, rowCn, false,
                    destAvail, 0.0F, DIR_TEXT_WEIGHT));
        }
        if (!leftEn.isEmpty()) {
            runs.add(new PsdSignFont.TextRun(leftEn, enPx, destAnchor, rowEn, false,
                    destAvail, 0.0F, DIR_TEXT_WEIGHT));
        }
        if (!rightCn.isEmpty()) {
            runs.add(new PsdSignFont.TextRun(rightCn, rightCnPx, nextAnchor, rowCn, true,
                    nextAvail, 0.0F, DIR_TEXT_WEIGHT));
        }
        if (!rightEn.isEmpty()) {
            runs.add(new PsdSignFont.TextRun(rightEn, enPx, nextAnchor, rowEn, true,
                    nextAvail, 0.0F, DIR_TEXT_WEIGHT));
        }
        NativeImage image = PsdSignFont.composeText(runs, width, canvasH);

        // 线路色横线：从「往XX方向」一直延伸到右侧「下一站」，中间空的那段要用色带连上。
        // 位置由 directionRuleY 统一给出（上下各留半个翻译的距离）。
        int ruleY = Math.round(lineY);
        int half = Math.max(designPx(1, layoutH / DESIGN_HEIGHT), Math.round(0.006F * layoutH));
        drawRect(image, Math.round(destX0), ruleY - half, Math.round(nextX1),
                ruleY + half, d.lineColor);

        // 圆圈 + 箭头**直接烘进贴图**（用户 20261118：另一台设备「有圆无箭头」）。
        // 原来是运行时叠两个 quad（MTR circle.png 实心圆盘 + arrow.png 箭头）：
        // 两者深度只差 0.01 模型像素、渲染类型又是 COLOR_WRITE（**不写深度**），
        // 谁在上完全靠绘制顺序 —— 光影 / Iris 那种会重排批次的路径顺序一反，
        // 实心圆盘就把箭头整块盖死。烘进来以后顺序由代码保证，还顺带吃上动态贴图的 mip 链。
        float pxPerBlock = canvasH / PANEL_H;
        int radiusPx = Math.max(1, Math.round(radiusBlocks * pxPerBlock));
        int circleYPx = Math.round((PANEL_TOP - circleY) / PANEL_H * canvasH);
        if (showLeft) {
            drawDirectionCircle(image, Math.round(leftU * width), circleYPx, radiusPx,
                    d.lineColor, false);
        }
        if (showRight) {
            drawDirectionCircle(image, Math.round(rightU * width), circleYPx, radiusPx,
                    d.lineColor, true);
        }
        return image;
    }

    /**
     * 终点站牌：只有按整排宽度居中的两行「终点站 / Terminus」。
     * <p>
     * 用户 20261123：显示格式和普通方向牌一致（同一字体 / 字重 / 字号系数），
     * 但<b>没有中间的线路色横线</b>，也没有圆盘和箭头；文字横向按整排居中，
     * 所以焊 1 块还是 10 块玻璃，看到的都是居中的同一块内容。
     */
    private static NativeImage bakeTerminusLabel(int width, int canvasH, int layoutH) {
        float scale = layoutH / DESIGN_HEIGHT;
        int minPx = designPx(4, scale);
        int marginPx = Math.max(designPx(6, scale), Math.round(width * 0.04F));
        float avail = Math.max(1.0F, width - 2.0F * marginPx);
        int cnPx = fitSize(TERMINUS_CN, SIZE_CN * DIR_TEXT_SCALE * layoutH, avail, minPx);
        int enPx = fitSize(TERMINUS_EN, SIZE_EN * DIR_TEXT_SCALE * layoutH, avail, minPx);
        // 两行整体在画布垂直正中；行距取半个英文行高（和方向牌「中文底 + 半行距 → 横线」的
        // 节奏一致，只是这一段现在是空的）。
        float gap = Math.max(designPx(2, scale), 0.5F * enPx);
        float blockH = (TEXT_ASCENT + TEXT_DESCENT) * cnPx + gap
                + (TEXT_ASCENT + TEXT_DESCENT) * enPx;
        float top = canvasH * 0.5F - blockH * 0.5F;
        float baselineCn = top + TEXT_ASCENT * cnPx;
        float baselineEn = top + (TEXT_ASCENT + TEXT_DESCENT) * cnPx + gap + TEXT_ASCENT * enPx;
        float centerX = width * 0.5F;

        List<PsdSignFont.TextRun> runs = new ArrayList<>(2);
        int cnW = PsdSignFont.measure(TERMINUS_CN, cnPx, DIR_TEXT_WEIGHT);
        if (cnW > 0) {
            runs.add(new PsdSignFont.TextRun(TERMINUS_CN, cnPx, centerX - cnW * 0.5F, baselineCn,
                    false, avail, 0.0F, DIR_TEXT_WEIGHT));
        }
        int enW = PsdSignFont.measure(TERMINUS_EN, enPx, DIR_TEXT_WEIGHT);
        if (enW > 0) {
            runs.add(new PsdSignFont.TextRun(TERMINUS_EN, enPx, centerX - enW * 0.5F, baselineEn,
                    false, avail, 0.0F, DIR_TEXT_WEIGHT));
        }
        return PsdSignFont.composeText(runs, width, canvasH);
    }

    /** 方向牌端头的「线路色圆盘 + 白箭头」（烘进贴图，见 {@link #bakeDirectionBoard}）。 */
    private static void drawDirectionCircle(NativeImage image, int cx, int cy, int radius,
                                            int color, boolean right) {        drawDisc(image, cx, cy, radius, color);
        // 占比沿用原来 quad 的 1.24r × 0.93r（和 MTR 版式一致）
        drawArrowGlyph(image, cx, cy, radius, 0xFFFFFF, right, 0.62F, 0.465F);
    }

    /**
     * 横线的 y 坐标（画布像素）：<b>中文字底 + 半个翻译的高度</b>。
     * 反过来翻译行顶 = 横线 + 半个翻译的高度，所以上下两段空隙完全相等（用户 20261118）。
     */
    private static float directionRuleY(float rowCn, int cnPx, int enPx) {
        return rowCn + TEXT_DESCENT * cnPx + 0.5F * enPx;
    }

    /**
     * 「往XX方向」整块（4 段文字 + 横线 + 箭头圆圈）的纵向偏移（画布像素，y 向下为正）。
     * <p>
     * 目的（用户 20261118）：整块的垂直中心必须落在吊板牌面的 <b>1/2 位置</b>。
     * 整块高度 = 中文行字顶（{@link #ROW_CN} 基线 − 上伸）到译文行字底，
     * 译文行基线由「中文底 + 半个翻译 → 横线 → 半个翻译 + 翻译上伸」推出来。
     * 烘焙（文字 / 横线）与渲染（圆圈）都用这一个函数，保证圆圈和文字始终一起平移。
     */
    private static float directionBlockShift(int layoutH, int canvasH, int cnPx, int enPx) {
        float top = ROW_CN * layoutH - TEXT_ASCENT * cnPx;
        float ruleY = directionRuleY(ROW_CN * layoutH, cnPx, enPx);
        float bottom = ruleY + 0.5F * enPx + TEXT_ASCENT * enPx + TEXT_DESCENT * enPx;
        return canvasH * 0.5F - (top + bottom) * 0.5F;
    }

    /** 把一段文字塞进 {@code avail} 宽度内的最终字号（不改变字形比例，只缩字号）。
     *  {@code minPx} 是设计像素换算出的小字号下限 —— 不能写死 4 像素，否则低分辨率画布上
     *  「缩不下去」反而把字撑大。 */
    private static int fitSize(String text, float maxPx, float avail, int minPx) {
        int size = Math.max(minPx, Math.round(maxPx));
        int measured = PsdSignFont.measure(text, size, false);
        if (measured > 0 && measured > avail) {
            size = Math.max(minPx, (int) (size * avail / measured));
        }
        return size;
    }

    /** 方向牌一次布局的结果：两列文字的 UV 区间、箭头圆圈半径 / 圆心、左右列的实际字号。 */
    private static final class DirLayout {
        final float l0;
        final float l1;
        final float r0;
        final float r1;
        final float r;
        final float circleY;
        final int cnPx;
        final int enPx;

        DirLayout(float l0, float l1, float r0, float r1, float r, float circleY, int cnPx, int enPx) {
            this.l0 = l0;
            this.l1 = l1;
            this.r0 = r0;
            this.r1 = r1;
            this.r = r;
            this.circleY = circleY;
            this.cnPx = cnPx;
            this.enPx = enPx;
        }
    }

    /**
     * 方向牌布局（烘焙与渲染共用，保证两边完全一致）：
     * <ol>
     *   <li><b>四段文字共用同一字号</b>：中文一个、英文一个，左右两列完全一致；</li>
     *   <li>字号只由「<b>任何箭头档位下最窄的可用宽度</b>」决定一次 ——
     *       圆换边只移动两列的位置，字号不变，由中间空白伸缩吸收
     *       （用户 20261118：刷箭头方向时字大小不能变，只能拉长中间空白）；</li>
     *   <li>圆直径 = 文字块高度，圆心 = 文字块中心，上下切线分别对齐中文行顶 / 译文行底；</li>
     *   <li>整块按 {@link #directionBlockShift} 平移，垂直中心 = 吊板牌面 1/2 位置。</li>
     * </ol>
     * 圆半径影响可用宽度、宽度又影响字号，所以迭代两轮收敛。
     */
    private static DirLayout directionLayout(int count, int w, int canvasH, int layoutH,
                                             int arrowDirection, String destCn, String destEn,
                                             String nextCn, String nextEn) {
        boolean both = arrowDirection == ARROW_BOTH;
        boolean showLeft = arrowDirection == ARROW_LEFT || both;
        boolean showRight = arrowDirection == ARROW_RIGHT || both;
        float r = 0.1F;
        float l0 = 0.0F;
        float l1 = 0.0F;
        float r0 = 0.0F;
        float r1 = 0.0F;
        float circleY = PANEL_TOP;
        float cnMax = SIZE_CN * DIR_TEXT_SCALE * layoutH;
        float enMax = SIZE_EN * DIR_TEXT_SCALE * layoutH;
        float scale = layoutH / DESIGN_HEIGHT;
        int minPx = designPx(4, scale);
        int cnPx = Math.max(minPx, Math.round(cnMax));
        int enPx = Math.max(minPx, Math.round(enMax));
        float half = count * 0.5F;
        for (int pass = 0; pass < 2; pass++) {
            // 「最窄一列」的可用宽度：有圆的那一端要给圆让位（左右两端对称，取同一个值）。
            // 用它算出来的字号对所有档位都成立，所以刷方向时字号不会再变。
            float narrowAvail = Math.max(designPx(6, scale),
                    (half - (BOARD_MARGIN + 2.0F * r + BOARD_MARGIN)) * w);
            // 字号：目的地中文按 cnMax 适配；两行翻译按 enMax 适配；
            // 「下一站」也用翻译字号（用户 20261118：下一站与翻译一样大、比目的地小一点）。
            cnPx = fitSize(destCn, cnMax, narrowAvail, minPx);
            enPx = Math.min(fitSize(destEn, enMax, narrowAvail, minPx),
                    fitSize(nextEn, enMax, narrowAvail, minPx));

            // 两列各自从「圆外侧」排到整排中线：字号固定，中间空白由内容宽度自然伸缩。
            float leftX0 = BOARD_MARGIN + (showLeft ? 2.0F * r + BOARD_MARGIN : 0.0F);
            float rightX1 = count - BOARD_MARGIN - (showRight ? 2.0F * r + BOARD_MARGIN : 0.0F);
            l0 = leftX0 / count;
            l1 = half / count;
            r0 = half / count;
            r1 = rightX1 / count;

            float shift = directionBlockShift(layoutH, canvasH, cnPx, enPx);
            float top = ROW_CN * layoutH - TEXT_ASCENT * cnPx + shift;
            float ruleY = directionRuleY(ROW_CN * layoutH, cnPx, enPx) + shift;
            float bottom = ruleY + 0.5F * enPx + TEXT_ASCENT * enPx + TEXT_DESCENT * enPx;
            r = Math.max(0.01F, (bottom - top) * 0.5F / canvasH * PANEL_H);
            circleY = PANEL_TOP - (top + bottom) * 0.5F / canvasH * PANEL_H;
        }
        return new DirLayout(l0, l1, r0, r1, r, circleY, cnPx, enPx);
    }

    /** 每张线路图纹理最多烘焙多少格（见 {@link #mapChunkCells}）。 */
    private static final int MAP_CHUNK_CELLS = 16;

    /** 线路图密度 = 站名牌密度 × 这个倍数（物理尺寸不变，只增加像素）。 */
    private static final int MAP_SUPERSAMPLE = 2;

    /** {@link #mapLayoutSize()} 的缓存：只由 MTR 的动态纹理分辨率决定。 */
    private static int mapSizeBase = -1;
    private static int[] mapSizeResult;

    /**
     * 线路图烘焙尺寸 <b>{layoutH, canvasH, 每格像素宽}</b>。
     * <p>
     * 在 {@link PsdSignFont#canvasHeight()} 基础上按 {@link #MAP_SUPERSAMPLE} 倍出图：
     * 线路图里全是小图形（三角斜边、弧形箭头、圆环）和小字，按站名牌密度烘出来
     * 只有几个像素高，放大后就是锯齿（用户 20261121 的三角形斜边问题）。
     * 所有版式坐标都由 layoutH 按比例推导，密度翻倍后物理尺寸一丝不变，
     * 只是每条边多了一倍像素、抗锯齿能铺开。
     * <p>
     * 若连一格都超出单张贴图像素预算（极高分辨率 + 超长段），退回 1×，防止开出巨型纹理。
     */
    private static int[] mapLayoutSize() {
        int base = PsdSignFont.canvasHeight();
        int[] cached = mapSizeResult;
        if (cached != null && base == mapSizeBase) {
            return cached;
        }
        int maxW = mapMaxWidth();
        int layoutH = base * MAP_SUPERSAMPLE;
        int canvasH = boardHeight(layoutH);
        int cellW = boardWidth(layoutH, 1);
        // 一直降到「单格」既不超过纹理宽度上限、也不超过单张像素预算为止。
        // 原来只减半一次：分辨率 4/5 时单格仍可能 > 4096 或 > 12M 像素，
        // 一张图就开不出来（或驱动静默丢弃），整段线路图空掉。
        while (layoutH > 64 && (cellW > maxW || (long) cellW * canvasH > MAX_BOARD_PIXELS)) {
            layoutH /= 2;
            canvasH = boardHeight(layoutH);
            cellW = boardWidth(layoutH, 1);
        }
        int[] result = new int[]{layoutH, canvasH, cellW};
        mapSizeBase = base;
        mapSizeResult = result;
        return result;
    }

    /**
     * 一张线路图纹理最多能放几格：受 {@link #mapMaxWidth()}（8192）和单张贴图像素预算限制。
     * <p>
     * 长焊接段不再把 layoutH 减半（那会让整块线路图糊掉），而是按这个格数切成多张纹理，
     * 每格像素密度始终等于 {@link PsdSignFont#canvasHeight()}，和站名牌 / 方向牌一致。
     */
    private static int mapChunkCells(int layoutH, int cellW, int canvasH) {
        int maxW = mapMaxWidth();
        int byWidth = Math.max(1, maxW / Math.max(1, cellW));
        int byPixels = (int) Math.max(1L,
                MAX_BOARD_PIXELS / Math.max(1L, (long) canvasH * Math.max(1, cellW)));
        return Math.max(1, Math.min(MAP_CHUNK_CELLS, Math.min(byWidth, byPixels)));
    }

    /**
     * 线路图的一段（chunk）：整排按 {@code totalCells} 格排版，只把 {@code chunkStartCell}
     * 起的一格（本块宽度对应的格数）画进这张纹理。
     * <p>
     * 排版坐标仍是「整排」坐标（{@code mapW} 不变），只是整体平移到本块左边 ——
     * 落在画布外的部分由各个绘制函数的边界检查自然裁掉，所以分段后
     * 站距、站名窗口、当前站居中都和整张烘焙完全一致。
     */
    private static NativeImage bakeMapChunk(Resolved d, int totalCells, int chunkStartCell,
                                            int width, int canvasH, int layoutH) {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, canvasH, true);
        int cellW = boardWidth(layoutH, 1);
        float runW = (float) cellW * totalCells;
        float chunkStart = (float) cellW * chunkStartCell;
        // 南昌实拍的线路图两边留有一段空白，不把色带铺到吊板边缘；
        // 整排物理边界（run 0 ~ runW）单独传给 drawRouteMap：换乘牌的边缘避让
        // 以「距物理边缘一个牌间距」为准（20261127），不是内容区 [5%, 95%] 的边界。
        drawRouteMap(image, d, runW * 0.05F - chunkStart, runW * 0.95F - chunkStart, layoutH,
                totalCells, -chunkStart, runW - chunkStart);
        return image;
    }

    /**
     * 在 {@code [left, right]} 这一段里画线路图：色带 + 站点圆 + 45° 斜排站名 + 换乘小圆。
     * <p>
     * 站点窗口按「这段有多宽」自动定：站名最多占牌高 20%、站距至少 0.55 倍字高，
     * 并把窗口**以当前站为中心**取 —— 所以当前站永远落在整排正中间。
     * <p>
     * <b>车站过多时的「缩距模式」（用户 20261122）</b>：正常密度下每格玻璃大约放得下 7 个站
     * （{@code 7 * totalCells} 就是这排玻璃的容量，3 格 = 21 站、2 格 = 14 站）。
     * 超过容量后<b>不再截窗口</b>（原来只显示当前站附近的一段，其余站被丢掉），
     * 而是把全部车站排进去、<b>只压缩站与站之间的距离</b>；
     * 站点圆半径、站名字号、色带粗细、换乘牌尺寸一律保持原值 —— 即「缩短线路，不缩放线路图」。
     */
    private static void drawRouteMap(NativeImage target, Resolved d, float left, float right,
                                     int height, int totalCells, float boardLeft, float boardRight) {
        // 直接画在整幅贴图上（画布左右整幅都对站名开放）：倾斜站名可以伸进两侧留白，
        // 不再被「只贴回 [left,right] 竖条」裁切 —— 20261117 最右侧站名被裁掉半个字的根因。
        // 色带 / 圆点 / 换乘牌仍按 [left,right] 区间画，位置与外观和原来完全一致。
        NativeImage image = target;
        int color = d.lineColor;
        // 设计像素换算系数：画布高 / 版式基准高。所有写死的 px 常量都要乘它，
        // 否则 MTR 动态纹理分辨率调低时「字和圆缩了、牌和内边距没缩」，整幅图看着被放大。
        // 再乘 MAP_SHRINK：线路图整体缩到 60%（间距、字内留白一起缩，位置不缩）。
        float scale = height / DESIGN_HEIGHT * MAP_SHRINK;
        int bandY = Math.round(BAND_Y * height);
        float mapW = right - left;
        float nameModelPx = NAME_MAX_H * height;
        int total = d.stops.size();
        // 这排玻璃按正常密度能放下的站数：一格 7 个（用户 20261122 给的实测值）。
        int compactLimit = Math.max(2, totalCells * STOPS_PER_CELL);
        boolean compact = total > compactLimit;
        // 缩距模式：整条线全部画上（n = total），站距自然被压小；
        // 普通模式仍是原来的「以当前站为中心的一窗口」。
        // 普通模式的容量上限只在需要时算 —— 缩距模式下它一次都用不到。
        int n;
        if (compact) {
            n = total;
        } else {
            int maxStops = Math.max(2, (int) (mapW / Math.max(1.0F, nameModelPx / 0.55F)) + 1);
            n = Math.min(total, maxStops);
        }
        int from = compact ? 0 : Math.max(0, d.currentIndex - (n - 1) / 2);
        if (from + n > total) {
            from = Math.max(0, total - n);
        }

        int pad = Math.max(designPx(2.0F, scale), Math.round(mapW * 0.025F));
        float spacing = n > 1 ? (mapW - 2.0F * pad) / (n - 1) : mapW;
        // 南昌实拍的站名比 45° 更竖（≈60°）：占的横向少、纵向多，所以按 60° 的 sin/cos 重算。
        // 全局尺寸按固定设计长度（NAME_DESIGN_LEN）算，<b>不读实际站名</b>：站名改长改短，
        // 色带 / 圆点 / 圆环 / 换乘牌的尺寸一丝不变（20261117 根因：之前 byHeight 用
        // 实际最长站名算，改一个 3~4 字的站名整幅线路图也会跟着缩一圈）。
        float above = bandY - 0.02F * height;
        float byHeight = above / (0.866F * NAME_DESIGN_LEN + 1.5F);
        // 普通模式：第三个上限是「站距的 0.6 倍」，站距不会小于字高的一半多，站名排得开。
        // 缩距模式：站距被压小了，但字号必须保持原大（用户 20261122「不缩放线路图本身」），
        // 所以这里去掉 spacing 那道约束，只留「牌高 20%」和「60° 纵向排得下」两个上限。
        float namePx = compact
                ? Math.min(1.25F * nameModelPx, byHeight)
                : Math.min(Math.min(1.25F * nameModelPx, 0.60F * spacing), byHeight);
        // 用户微调：文字 / 圆圈 / 换乘标记 = 原版的 71.5%（上一轮 65% 再 +10%），
        // 再乘 MAP_SHRINK 整体缩（当前 0.60，用户 20261118）。
        namePx = Math.max(6.0F * scale, namePx * 0.715F * MAP_SHRINK);
        // 站点圆：**当前站不再放大**，和其他站同样大小（用户 20261118），
        // 只靠「线路色实心圆 + 白箭头」区分当前站。
        int dotRadius = Math.max(designPx(2, scale), Math.round(namePx * 0.33F));
        int ringThick = Math.max(designPx(1, scale), Math.round(namePx * 0.108F));
        int half = Math.max(designPx(2, scale), Math.round(namePx * 0.24F));
        int firstX = n == 1 ? Math.round(left + mapW * 0.5F) : Math.round(left + pad);
        int lastX = n == 1 ? firstX : Math.round(left + pad + (mapW - 2.0F * pad));
        // 色带只连接首尾两个站点圆：两端都是圆（站点），不是线段的一端。
        // 走过的路段变灰（南昌地铁列车 LCD 动态线路图的做法：已过段 / 已过站圆灰显，
        // 未走段保持线路色，分界 = 当前站；网查 20261117）。
        // 视图坐标里行车方向：arrowRight = 往站序大的一头走 → 当前站左边是已过段。
        int passedColor = 0xAAAAAA;
        int currentK = Math.max(0, Math.min(n - 1, d.currentIndex - from));
        int currentX = n == 1 ? firstX : Math.round(left + pad + (mapW - 2.0F * pad) * currentK / (n - 1.0F));
        if (n == 1) {
            drawRect(image, firstX, bandY - half, lastX, bandY + half, color);
        } else if (d.arrowRight) {
            drawRect(image, firstX, bandY - half, currentX, bandY + half, passedColor);
            drawRect(image, currentX, bandY - half, lastX, bandY + half, color);
        } else {
            drawRect(image, firstX, bandY - half, currentX, bandY + half, color);
            drawRect(image, currentX, bandY - half, lastX, bandY + half, passedColor);
        }

        // ---- 换乘牌组量宽 + 定位 ----
        // 每组牌以「换乘三角尖端」（站点 x）为锚点；避让（相邻组互推）在量宽循环之后做。
        int stemHForBadge = Math.max(designPx(3, scale),
                Math.round(dotRadius * 1.5F * STEM_LENGTH_SCALE));
        int colGapForBadge = Math.max(designPx(2, scale), Math.round(namePx * 0.30F));
        int[] badgeLeft = new int[n];
        int[] badgeW = new int[n];       // 0 = 该站没有换乘牌，不参与避让
        int[][] badgeColW = new int[n][];  // 预计算结果，主循环复用（避免同一站测两遍）
        int[][] badgeRowH = new int[n][];
        for (int k = 0; k < n; k++) {
            Stop st = d.stops.get(from + k);
            int cnt = st.interchange.length;
            if (cnt == 0) {
                continue;
            }
            int cols = (cnt + BADGES_PER_COL - 1) / BADGES_PER_COL;
            int[] colW = new int[cols];
            int[] rowH = new int[BADGES_PER_COL];
            measureInterchange(namePx, stemHForBadge, st, colW, rowH, scale);
            badgeColW[k] = colW;
            badgeRowH[k] = rowH;
            int tw = colGapForBadge * (cols - 1);
            for (int c = 0; c < cols; c++) {
                tw += colW[c];
            }
            // 三角尖端要对齐的轴线（用户 20261123）：
            //   · 单数列 → 正中间那一列的<b>中轴线</b>（列心）；
            //   · 双数列 → 中间两列<b>之间的缝</b>的中轴线。
            // 不能一律用「整组宽度的一半」：各列宽度由该列最长的线路名决定，互不相等，
            // 奇数列时整组几何中心会落到某一列外侧的缝上，看起来就像「尖端指向两列之间」。
            int mid = cols / 2;
            int anchor = 0;
            for (int c = 0; c < mid; c++) {
                anchor += colW[c] + colGapForBadge;
            }
            if ((cols & 1) == 0) {
                anchor -= colGapForBadge / 2;   // 偶数列：anchor 落在中间两列之间那道缝的中心
            } else {
                anchor += colW[mid] / 2;        // 奇数列：anchor 落在中间列的中心
            }
            int sx = n == 1 ? Math.round(left + mapW * 0.5F)
                    : Math.round(left + pad + (mapW - 2.0F * pad) * k / (n - 1.0F));
            badgeW[k] = tw;
            badgeLeft[k] = sx - anchor;
        }
        // 相邻牌组避让（用户 20261127 二次反馈：完全不避让时，站名长的站牌组会压到相邻站的牌）：
        // 基准位置仍然是「轴 = 三角尖端」（sx - anchor），**只有真的互相压上时**才把
        // 右边那组往右推到刚好不压为止，并逐组传递（前一组被推右后压到更右的组，继续推）。
        // 空间够时轴线纹丝不动 —— 不会回到「按格均分把整组牌推离三角尖端」的老问题；
        // 站距极密时被推开的组轴线会离开自己的三角，这是「不重叠」的必要代价，
        // 优先级：不重叠 > 轴对齐（站点圆 / 换乘链 / 站名始终不动）。
        int badgeMargin = Math.max(designPx(2, scale), Math.round(namePx * 0.30F));
        int prevRight = Integer.MIN_VALUE;
        for (int k = 0; k < n; k++) {
            if (badgeW[k] <= 0) {
                continue;
            }
            int leftEdge = badgeLeft[k];
            if (prevRight != Integer.MIN_VALUE && leftEdge < prevRight + badgeMargin) {
                leftEdge = prevRight + badgeMargin;
                badgeLeft[k] = leftEdge;
            }
            prevRight = leftEdge + badgeW[k];
        }
        // 边缘避让（用户 20261127 三次反馈）。边界 = 整排<b>物理边缘</b>缩进一个牌间距
        // （badgeMargin = 相邻牌组之间的距离，用户：最长的牌离边缘刚好一个「2 个矩形之间距离」）。
        // 规则（优先级从高到低）：
        //   1. 牌组互不压（前面的扫描保证）；
        //   2. 不越出边界 → 平移回界内，边缘也不裁；
        //   3. 越界但平移回去会压到相邻牌组 → 优先牌组避让，边缘侧直接裁切（极端情况 1）；
        //   4. 组比整个边界还宽 → 保持轴心（中心对齐），两侧各裁一点（极端情况 2）。
        // 每次都取「刚好满足约束」的位置 → 偏离轴心的量最小。
        int edgeMinX = Math.round(boardLeft + badgeMargin);
        int edgeMaxX = Math.round(boardRight - badgeMargin);
        for (int k = 0; k < n; k++) {
            if (badgeW[k] <= 0) {
                continue;
            }
            int gw = badgeW[k];
            int groupL = badgeLeft[k];
            boolean overLeft = groupL < edgeMinX;
            boolean overRight = groupL + gw > edgeMaxX;
            // 都不越界：不动；两侧同时越界 = 组比内容区还宽：保持中心对齐、两侧裁（规则 4）
            if (overLeft == overRight) {
                continue;
            }
            int cand = overLeft ? edgeMinX : edgeMaxX - gw;
            // 只和左右最近的有牌邻组比（中间隔着无牌站不算冲突）——规则 3
            boolean conflict = false;
            for (int p = k - 1; p >= 0; p--) {
                if (badgeW[p] > 0) {
                    conflict = cand < badgeLeft[p] + badgeW[p] + badgeMargin;
                    break;
                }
            }
            if (!conflict) {
                for (int q = k + 1; q < n; q++) {
                    if (badgeW[q] > 0) {
                        conflict = cand + gw + badgeMargin > badgeLeft[q];
                        break;
                    }
                }
            }
            if (!conflict) {
                badgeLeft[k] = cand;
            }
        }

        for (int k = 0; k < n; k++) {
            Stop stop = d.stops.get(from + k);
            int x = n == 1 ? Math.round(left + mapW * 0.5F)
                    : Math.round(left + pad + (mapW - 2.0F * pad) * k / (n - 1.0F));
            int radius = dotRadius;
            // 已过站 / 当前站先算出来：换乘链和换乘牌也要跟着「已过 = 灰」变色（用户 20261121）。
            boolean passed = d.arrowRight ? (from + k < d.currentIndex) : (from + k > d.currentIndex);
            boolean current = from + k == d.currentIndex;

            // 换乘站：每条换乘线一根链（竖矩形 + 下三角），位置都在站台圆正下方（保持原样）；
            // **换乘牌**按 MTR 的方式重排（用户 20261117 / 20261119）：**4 个一列**、列从左到右，
            // 第 5 个牌排到第 1 个牌右侧；牌组以「竖矩形下方三角的尖端」（站台圆 x）为轴，
            // 相邻站牌组真的互相压上时才整体右移让开（见前面避让扫描，20261127）。牌按首字母排序（数字 > 英文 > 汉字）。
            int interchangeCount = stop.interchange.length;
            if (interchangeCount > 0) {
                int chainTop = bandY + radius + ringThick - designPx(1, scale);   // 竖矩形紧贴在站点圆环下沿
                // 竖矩形竖直方向拉长 1/4（用户 20261119），下面的下三角 / 换乘牌跟着下移
                int stemH = Math.max(designPx(3, scale),
                        Math.round(radius * 1.5F * STEM_LENGTH_SCALE));
                // 链只画一根，颜色按换乘线数量横向等分（1 条整根 / 2 条左右半 / 3 条左中右…）
                // 已过站整根变灰（和走过的线路段同一个灰），不再按换乘线分色。
                drawInterchangeChain(image, x, chainTop, namePx, radius + ringThick,
                        passed ? new int[]{passedColor} : stop.interchange, scale, stemH);
                int nCols = (interchangeCount + BADGES_PER_COL - 1) / BADGES_PER_COL;
                int rowsUsed = Math.min(interchangeCount, BADGES_PER_COL);
                // 间距**固定、不随字号缩放**（用户 20261117 明确要求）：
                // 换乘牌不能变小；放不下时缩的是「牌 ↔ 牌」「半椭圆 → 第一块牌」的间距。
                // 20261119：这两处空隙默认是设计值的 2 倍（左右列间距不动）；
                // 4 行真放不下时再自动缩回，最多缩到设计值，保证最后一行不被画布裁掉。
                int wantGap = designPx(BADGE_GAP_PX * BADGE_GAP_SCALE, scale);
                int base = chainTop + stemH + triangleHeight(namePx, scale);
                // 复用避让预计算里量好的列宽 / 行高（同一站、同样参数，不必再走一遍 AWT 排版）
                int[] colW = badgeColW[k] != null ? badgeColW[k] : new int[nCols];
                int[] rowH = badgeRowH[k] != null ? badgeRowH[k] : new int[BADGES_PER_COL];
                if (badgeColW[k] == null) {
                    measureInterchange(namePx, stemH, stop, colW, rowH, scale);
                }
                int rowsH = 0;
                for (int r = 0; r < rowsUsed; r++) {
                    rowsH += rowH[r];
                }
                int fitGap = rowsUsed > 0
                        ? (image.getHeight() - base - rowsH) / rowsUsed : wantGap;
                int rowGap = Math.max(0, Math.min(wantGap, fitGap));
                int row0Top = base + rowGap;
                int[] rowTop = new int[BADGES_PER_COL];
                for (int r = 1; r < BADGES_PER_COL; r++) {
                    rowTop[r] = rowTop[r - 1] + rowH[r - 1] + rowGap;
                }
                int colGap = Math.max(designPx(2, scale), Math.round(namePx * 0.30F));
                int totalW = colGap * (nCols - 1);
                for (int c = 0; c < nCols; c++) {
                    totalW += colW[c];
                }
                int groupLeft = badgeW[k] > 0 ? badgeLeft[k] : (x - totalW / 2);   // 避让后的牌组左边界（站点圆 / 链仍留在 x）
                for (int j = 0; j < interchangeCount; j++) {
                    int c = j / BADGES_PER_COL;
                    int colLeft = groupLeft;
                    for (int cc = 0; cc < c; cc++) {
                        colLeft += colW[cc] + colGap;
                    }
                    int badgeCx = colLeft + colW[c] / 2;
                    int badgeTop = row0Top + rowTop[j % BADGES_PER_COL];
                    String lineName = j < stop.interchangeName.length ? stop.interchangeName[j] : "";
                    drawInterchangeBadge(image, badgeCx, badgeTop, namePx, stemH,
                            passed ? passedColor : stop.interchange[j], lineName, scale);
                }
            }

            // 站点圆（用户 20261118）：
            //   当前站 = **固定红色**实心圆 + 白箭头，**不描边** —— 半径补上其他站圆环的
            //   那一圈（radius + ringThick），外沿才和其他站一样大；
            //   其他站 = 白圆芯 + 圆环，已过站圆环灰显、未走站保持线路色。
            if (current) {
                int solid = radius + ringThick;
                // 颜色固定用当前站红（NAME_CURRENT），**不跟随线路色**
                drawDisc(image, x, bandY, solid, NAME_CURRENT);
                // 箭头是 MTR 那张 arrow.png（和方向牌「往XX」同款）
                drawStationArrow(image, x, bandY, solid, 0xFFFFFF, d.arrowRight);
            } else {
                drawDisc(image, x, bandY, radius, 0xFFFFFF);
                drawRing(image, x, bandY, Math.round(radius + ringThick / 2.0F), ringThick,
                        passed ? passedColor : color);
                // 换乘站：白圆芯里按线路等分画彩色弧形箭头（本线 + 最多 3 条换乘线），
                // 左上是本线颜色，顺时针排；当前站（红实心圆 + 白方向箭头）不叠加（用户 20261121）。
                // 已过站整圈箭头也跟着变灰（和走过的线路段 / 竖矩形同色）。
                if (interchangeCount > 0) {
                    int arrowCount = Math.min(4, 1 + interchangeCount);
                    int[] arrowColors = new int[arrowCount];
                    if (passed) {
                        for (int c = 0; c < arrowCount; c++) {
                            arrowColors[c] = passedColor;
                        }
                    } else {
                        arrowColors[0] = color;
                        for (int c = 1; c < arrowCount; c++) {
                            arrowColors[c] = stop.interchange[c - 1];
                        }
                    }
                    drawInterchangeArrows(image, x, bandY, radius, arrowColors);
                }
            }
            // 站名颜色：当前站红、前方站黑、后方站灰；中英文同色（用户 20261118）
            int nameColor = current ? NAME_CURRENT : (passed ? NAME_PASSED : NAME_AHEAD);

            // 45° 斜排站名：中文段在上、英文段在下。
            // 缩放规则（用户 20261118，中英文**分开算**，只缩当前这一站）：
            //   中文段 = | 左侧整段（不看字符类型），> 4 个字符：每超 1 个缩 15%；
            //   英文段 = | 右侧整段，> 12 个字符：每超 1 个缩 2%；
            // 中文段长只缩中文段、英文段长只缩英文段，互不影响；
            // 整幅线路图尺寸与站名完全无关。
            if (stop.cn != null && !stop.cn.isEmpty()) {
                float cnScale = nameScale(stop.cn.length(), NAME_CN_LIMIT, NAME_CN_STEP);
                float px = namePx * cnScale;
                String en = stop.en == null ? "" : stop.en;
                float enScale = nameScale(en.length(), NAME_EN_LIMIT, NAME_EN_STEP);
                float enPx = Math.max(5.0F * scale, namePx * 0.50F * enScale);
                PsdSignFont.RotatedImage cn = PsdSignFont.renderRotated(
                        stop.cn, Math.max(1, Math.round(px)), -60.0D, false);
                if (cn != null) {
                    float off = px * 0.75F;
                    // 基线方向 (cos60, -sin60) = (0.5, -0.866)，它的法线（英文行偏移）是 (0.866, 0.5)
                    float baseY = bandY - off * 0.5F - enPx * 0.55F - 0.02F * height * MAP_SHRINK;
                    blendImage(image, cn.image, x - cn.anchorX, Math.round(baseY) - cn.anchorY, nameColor);
                    if (!en.isEmpty()) {
                        PsdSignFont.RotatedImage enImage = PsdSignFont.renderRotated(
                                en, Math.max(1, Math.round(enPx)), -60.0D, false);
                        if (enImage != null) {
                            blendImage(image, enImage.image,
                                    Math.round(x + off * 0.866F) - enImage.anchorX,
                                    Math.round(baseY + off * 0.5F) - enImage.anchorY, nameColor);
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 像素绘制（烘焙线程）

    /**
     * 当前站站名的缩放倍数（用户 20261118，中英文<b>分开算</b>）。
     * <p>
     * {@code length} 是 <b>{@code |} 分割后那一段的字符总数</b>（左段 = 中文段、右段 = 英文段），
     * 只看数量、不看字符类型：左段里写英文或数字同样计入中文段长度，反之亦然。
     * 长度 ≤ {@code limit} 不缩（返回 1）；每超 1 个字符按 {@code step} 递减，
     * 最低 {@link #NAME_SCALE_MIN}。中文段传 ({@link #NAME_CN_LIMIT}, {@link #NAME_CN_STEP})，
     * 英文段传 ({@link #NAME_EN_LIMIT}, {@link #NAME_EN_STEP})。
     * 只作用于这一站的文字，不影响整幅线路图。
     */
    private static float nameScale(int length, int limit, float step) {
        int over = length - limit;
        if (over <= 0) {
            return 1.0F;
        }
        return Math.max(NAME_SCALE_MIN, 1.0F - step * over);
    }

    private static void blendPixel(NativeImage image, int x, int y, int rgb, int a) {
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight() || a <= 0) {
            return;
        }
        if (a > 255) {
            a = 255;
        }
        // 注意 NativeImage 的整数像素是 **0xAABBGGRR**（1.20.1 的 getPixelRGBA/setPixelRGBA
        // 就是 memGetInt / memPutInt 的直通，低字节是红、第 3 字节是蓝），
        // 所以读 dst 的红要用 & 0xFF、蓝要用 >>16，写回时也是 B 在高位 —— 别按 ARGB 习惯改。
        int dst = image.getPixelRGBA(x, y);
        int da = dst >>> 24 & 0xFF;
        int na = a + da * (255 - a) / 255;
        if (na <= 0) {
            return;
        }
        int nr = (rgb >> 16 & 0xFF) * a / 255 * 255 / na + (dst & 0xFF) * da * (255 - a) / 255 / na;
        int ng = (rgb >> 8 & 0xFF) * a / 255 * 255 / na + ((dst >> 8) & 0xFF) * da * (255 - a) / 255 / na;
        int nb = (rgb & 0xFF) * a / 255 * 255 / na + ((dst >> 16) & 0xFF) * da * (255 - a) / 255 / na;
        image.setPixelRGBA(x, y, na << 24 | (nb & 0xFF) << 16 | (ng & 0xFF) << 8 | (nr & 0xFF));
    }

    /** 实心圆（带一圈抗锯齿边）。 */
    private static void drawDisc(NativeImage image, int cx, int cy, int r, int rgb) {
        for (int y = cy - r - 1; y <= cy + r + 1; y++) {
            for (int x = cx - r - 1; x <= cx + r + 1; x++) {
                float dist = (float) Math.sqrt(sq(x - cx) + sq(y - cy));
                float edge = r + 0.5F - dist;
                if (edge <= -1.0F) {
                    continue;
                }
                int a = (int) (Math.max(0.0F, Math.min(1.0F, edge + 0.5F)) * 255.0F);
                blendPixel(image, x, y, rgb, a);
            }
        }
    }

    /** 圆环（站点圆的线路色描边）。 */
    private static void drawRing(NativeImage image, int cx, int cy, int radius, int thick, int rgb) {
        int outer = radius + thick / 2 + 1;
        for (int y = cy - outer; y <= cy + outer; y++) {
            for (int x = cx - outer; x <= cx + outer; x++) {
                float dist = (float) Math.sqrt(sq(x - cx) + sq(y - cy));
                float d = Math.abs(dist - radius);
                float edge = thick * 0.5F + 0.5F - d;
                if (edge <= -1.0F) {
                    continue;
                }
                int a = (int) (Math.max(0.0F, Math.min(1.0F, edge + 0.5F)) * 255.0F);
                blendPixel(image, x, y, rgb, a);
            }
        }
    }

    /** MTR 白色箭头贴图的像素（只取 alpha 染色用）；读到一次就一直复用。 */
    private static NativeImage arrowPixels;
    private static boolean arrowPixelsLoaded;

    /** 资源重载（F3+T / 装卸资源包）后作废，下一张牌按新资源包里的箭头重新读。 */
    static synchronized void reloadArrow() {
        arrowPixels = null;
        arrowPixelsLoaded = false;
    }

    /** 懒加载 MTR 的 {@code arrow.png}（和方向牌用的是同一张）；失败返回 null。 */
    private static synchronized NativeImage arrowImage() {
        if (arrowPixelsLoaded) {
            return arrowPixels;
        }
        arrowPixelsLoaded = true;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getResourceManager() == null) {
            // 资源管理器还没就绪（启动早期）：这一轮先不缓存，下次再试
            arrowPixelsLoaded = false;
            return null;
        }
        try {
            // 1.20.1 的 Resource 不是 AutoCloseable，只能关它开的流
            Resource resource = minecraft.getResourceManager().getResource(MTR_ARROW).orElse(null);
            if (resource != null) {
                try (InputStream stream = resource.open()) {
                    arrowPixels = NativeImage.read(stream);
                }
            }
        } catch (Exception e) {
            NanchangMetro.LOGGER.warn("当前站箭头贴图 {} 读取失败，退回三角箭头", MTR_ARROW, e);
        }
        return arrowPixels;
    }

    /**
     * 当前站圆圈里的<b>行车方向箭头</b>（用户 20261118）：
     * <b>和方向牌「往XX」那个箭头是同一张 MTR {@code arrow.png}</b>（64×64，内容 64×48、朝左），
     * 朝右时水平镜像，铺在<b>固定红色的实心圆底</b>上（白箭头）。
     * <p>
     * 占比比方向牌（1.24r × 0.93r）大一圈：当前站圆现在和别的站一样大（实心圆半径 ≈ 9 像素），
     * 照搬 1.24r 白箭头会糊成一根白线；放大到「1.6r × 1.2r」才认得出是箭头，
     * 同时四角仍在圆内。
     */
    private static void drawStationArrow(NativeImage image, int cx, int cy, int radius,
                                         int rgb, boolean right) {
        drawArrowGlyph(image, cx, cy, radius, rgb, right, 0.80F, 0.60F);
    }

    /**
     * 把 MTR {@code arrow.png} 按 alpha 区域平均缩进「±halfWRatio·r × ±halfHRatio·r」的框里。
     * <p>
     * 采样用<b>区域平均</b>（64 像素宽缩到十几像素，取最近邻会碎成一格格的）；
     * 贴图读不到时退回实心三角，不让箭头空着。
     */
    private static void drawArrowGlyph(NativeImage image, int cx, int cy, int radius,
                                       int rgb, boolean right,
                                       float halfWRatio, float halfHRatio) {
        NativeImage src = arrowImage();
        if (src == null || src.getWidth() <= 0 || src.getHeight() <= 0) {
            drawStationArrowFallback(image, cx, cy, radius, rgb, right);
            return;
        }
        int sw = src.getWidth();
        int sh = src.getHeight();
        int x0 = Math.round(cx - halfWRatio * radius);
        int x1 = Math.round(cx + halfWRatio * radius);
        int y0 = Math.round(cy - halfHRatio * radius);
        int y1 = Math.round(cy + halfHRatio * radius);
        int dw = x1 - x0 + 1;
        int dh = y1 - y0 + 1;
        if (dw <= 0 || dh <= 0) {
            return;
        }
        for (int j = 0; j < dh; j++) {
            int sy0 = j * sh / dh;
            int sy1 = Math.max(sy0 + 1, (j + 1) * sh / dh);
            for (int i = 0; i < dw; i++) {
                // 贴图里的箭头朝左；朝右时把列号翻过来
                int di = right ? dw - 1 - i : i;
                int sx0 = di * sw / dw;
                int sx1 = Math.max(sx0 + 1, (di + 1) * sw / dw);
                int sum = 0;
                int n = 0;
                for (int sy = sy0; sy < sy1; sy++) {
                    for (int sx = sx0; sx < sx1; sx++) {
                        sum += src.getPixelRGBA(sx, sy) >>> 24 & 0xFF;
                        n++;
                    }
                }
                int a = n == 0 ? 0 : sum / n;
                if (a >= 8) {
                    blendPixel(image, x0 + i, y0 + j, rgb, a);
                }
            }
        }
    }

    /** 箭头贴图缺失时的兜底：线路色实心三角（形状和 MTR 箭头接近，只是没尾巴）。 */
    private static void drawStationArrowFallback(NativeImage image, int cx, int cy, int radius,
                                                 int rgb, boolean right) {
        float r = Math.max(2.0F, radius * 0.92F);
        float halfH = r * 0.42F;
        float tail = r * 0.40F;
        float tip = r * 0.50F;
        if (right) {
            fillTriangle(image, cx - tail, cy - halfH, cx - tail, cy + halfH, cx + tip, cy, rgb);
        } else {
            fillTriangle(image, cx + tail, cy - halfH, cx + tail, cy + halfH, cx - tip, cy, rgb);
        }
    }

    /** 抗锯齿实心三角形（顶点顺序随意，自动统一朝向）。 */
    private static void fillTriangle(NativeImage image, float ax, float ay, float bx, float by,
                                     float cx, float cy, int rgb) {
        // 有向面积 < 0 说明绕向相反，交换两个顶点，保证「内部三条边距离同为正」
        if ((bx - ax) * (cy - ay) - (by - ay) * (cx - ax) < 0.0F) {
            float tx = bx;
            float ty = by;
            bx = cx;
            by = cy;
            cx = tx;
            cy = ty;
        }
        int minX = (int) Math.floor(Math.min(ax, Math.min(bx, cx))) - 1;
        int maxX = (int) Math.ceil(Math.max(ax, Math.max(bx, cx))) + 1;
        int minY = (int) Math.floor(Math.min(ay, Math.min(by, cy))) - 1;
        int maxY = (int) Math.ceil(Math.max(ay, Math.max(by, cy))) + 1;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                float px = x + 0.5F;
                float py = y + 0.5F;
                float d = Math.min(edgeDistance(ax, ay, bx, by, px, py),
                        Math.min(edgeDistance(bx, by, cx, cy, px, py),
                                edgeDistance(cx, cy, ax, ay, px, py)));
                if (d <= -0.5F) {
                    continue;
                }
                int a = (int) (Math.max(0.0F, Math.min(1.0F, d + 0.5F)) * 255.0F);
                blendPixel(image, x, y, rgb, a);
            }
        }
    }

    /** 点 (px,py) 到有向边 (x0,y0)→(x1,y1) 的距离；三角形内部为正。 */
    private static float edgeDistance(float x0, float y0, float x1, float y1, float px, float py) {
        float ex = x1 - x0;
        float ey = y1 - y0;
        float len = (float) Math.sqrt(ex * ex + ey * ey);
        if (len < 1.0E-4F) {
            return 1.0F;
        }
        return (ex * (py - y0) - ey * (px - x0)) / len;
    }

    /**
     * 换乘链（上半部分）：站点圆下方一根<b>竖矩形</b> + <b>下三角</b>。
     * 颜色按换乘线数量横向<b>等分</b>（用户 20261117）：1 条=整根该线颜色；
     * 2 条=左半边第 1 条、右半边第 2 条；3 条=左 / 中 / 右对应第 1/2/3 条，以此类推
     * —— 每一横行都把 [cx-half, cx+half] 按颜色数平分、从左到右逐段填色。
     * <p>
     * <b>2026-11-21</b>：下方图形由「下半椭圆」改回用户要的<b>等高的三角形</b>
     * （高与上一版的下半椭圆完全一致，底宽 = 竖矩形宽，顶点朝下）；
     * 竖矩形顶端按「站点圆在 x=±half 处的下沿」向上延长，把矩形上角和圆边之间的空缺填住
     * —— 圆是后画的，多出来的那截会被圆盖掉，只剩两角被补平。
     */
    private static void drawInterchangeChain(NativeImage image, int cx, int top, float namePx,
                                             int outerRadius, int[] colors,
                                             float scale, int stemH) {
        if (colors.length == 0) {
            return;
        }
        int w = Math.max(designPx(2, scale), Math.round(namePx * 0.50F));   // 竖矩形宽 = 三角底宽
        // 竖矩形长度由调用方按 STEM_LENGTH_SCALE 算好传进来（要跟换乘牌的起点保持一致）
        int half = w / 2;
        // 补角：圆在 x=±half 处的下沿比正下方高出一截，那段空隙用竖矩形补上。
        // 圆（半径 outerRadius）在该 x 处的下半圆 y = cy + sqrt(R² - half²)，
        // 而竖矩形原来从 cy + R - 1 才开始，所以上沿上移的差值就是缺口高度（再多留 1 像素）。
        int coverTop = top;
        double r = Math.max(0.0D, (double) outerRadius * outerRadius - (double) half * half);
        int chordY = (int) Math.floor(Math.sqrt(r));   // 相对圆心的竖直偏移
        // top = bandY + outerRadius - designPx(1, scale)（见调用方），反推圆心
        int circleCenterY = top - outerRadius + designPx(1, scale);
        int circleBottomAtEdge = circleCenterY + chordY;
        if (circleBottomAtEdge < coverTop) {
            coverTop = circleBottomAtEdge - designPx(1, scale);
        }
        drawSplitRect(image, cx - half, cx + half, coverTop, top + stemH, colors);

        int triH = triangleHeight(namePx, scale);
        // 抗锯齿三角形（用户 20261121）：原来逐行用整数半宽画矩形，斜边是 1 像素一跳的楼梯；
        // 现在按每像素的覆盖率混色，斜边是连续的直线。
        drawSplitTriangleDown(image, cx, top + stemH, half, triH, colors);
    }

    /**
     * 顶点朝下的三角形，颜色按 {@code colors} 横向等分，<b>斜边做真正的面积抗锯齿</b>。
     * <p>
     * 底边宽 = {@code 2*half}（与竖矩形同宽，在 {@code top} 这一行），顶点在
     * {@code top + height}。
     * <p>
     * 2026-11-21 第二次修复：上一版按「每行取三角形顶边的半宽 + 横向覆盖率」近似，
     * 但三角形高只有几像素、斜边斜率约 1:3.5（横向每行缩进 1~2 像素），
     * 行与行之间仍然是台阶，放大后就是锯齿。现在每个像素做 <b>8×8 子采样</b>，
     * 按真实三角形区域算覆盖率（纵向、横向都连续），斜边才是一条直的抗锯齿线。
     */
    private static void drawSplitTriangleDown(NativeImage image, int cx, int top, int half,
                                              int height, int[] colors) {
        if (height <= 0 || half <= 0 || colors.length == 0) {
            return;
        }
        final int ss = 8;                      // 每像素 8×8 子采样
        final int samples = ss * ss;
        int n = colors.length;
        int x0 = (int) Math.floor(cx - half) - 1;
        int x1 = (int) Math.ceil(cx + half) + 1;
        for (int dy = 0; dy < height; dy++) {
            int y = top + dy;
            for (int x = x0; x <= x1; x++) {
                int covered = 0;
                for (int sy = 0; sy < ss; sy++) {
                    // 子采样点相对三角形底的纵坐标比例：0 = 底边，1 = 顶点
                    double fy = (y + (sy + 0.5D) / ss - top) / height;
                    if (fy < 0.0D || fy >= 1.0D) {
                        continue;
                    }
                    double hw = half * (1.0D - fy);
                    for (int sx = 0; sx < ss; sx++) {
                        double fx = x + (sx + 0.5D) / ss;
                        if (Math.abs(fx - cx) <= hw) {
                            covered++;
                        }
                    }
                }
                if (covered == 0) {
                    continue;
                }
                // 颜色段按这一行（像素中心）的三角形宽度等分，色带边界随三角形收窄
                double fyMid = (y + 0.5D - top) / height;
                double hwMid = half * (1.0D - fyMid);
                double rowLeft = cx - hwMid;
                double rowW = Math.max(1.0E-6D, hwMid * 2.0D);
                int idx = Math.max(0, Math.min(n - 1,
                        (int) ((x + 0.5D - rowLeft) / rowW * n)));
                int alpha = (int) Math.round(covered * 255.0D / samples);
                blendPixel(image, x, y, colors[idx], alpha);
            }
        }
    }

    /** 把横向 [x0,x1] 按 colors 数量等分，从左到右每段填一个颜色（左右半边平分）。 */
    private static void drawSplitRect(NativeImage image, int x0, int x1, int y0, int y1, int[] colors) {
        int n = colors.length;
        int width = x1 - x0 + 1;
        for (int i = 0; i < n; i++) {
            // 整数等分：前 (n-1) 段各 floor(width/n)，最后一段吃掉余数
            int sx0 = x0 + width * i / n;
            int sx1 = (i == n - 1) ? x1 : x0 + width * (i + 1) / n - 1;
            if (sx1 >= sx0) {
                drawRect(image, sx0, y0, sx1, y1, colors[i]);
            }
        }
    }

    /** 下三角的高：直径 = 竖矩形宽（{@code namePx * 0.5}），高 = 等边三角高的 1/3（和上一版椭圆等高）。 */
    private static int triangleHeight(float namePx, float scale) {
        int w = Math.max(designPx(2, scale), Math.round(namePx * 0.50F));
        return Math.max(designPx(1, scale), (int) Math.round(w * 0.866D / 3.0D));
    }

    /**
     * 换乘站圆圈内部的<b>彩色弧形箭头</b>（用户 20261121，参考实拍小图）：
     * 白圆内按线路数 N（最多 4）等分圆周，每段画一段<b>带箭头的圆弧</b>，颜色 = 对应线路颜色。
     * 顺序与换乘牌一致：<b>左上 = 本线颜色</b>，然后顺时针（左上 → 右上 → 右下 → 左下）。
     * 2 条 = 上下两个半圆，3 条 = 三等分，4 条 = 四等分。
     * <p>
     * 只画在「白圆芯 + 线路色圆环」的普通站上；当前站保持红色实心圆 + 白色行车方向箭头
     * （用户 20261121 明确：不叠加）。下方的竖矩形 / 换乘牌数量不受这个 4 个上限影响。
     */
    private static void drawInterchangeArrows(NativeImage image, int cx, int cy, int radius,
                                              int[] colors) {
        int n = Math.min(4, colors.length);
        if (n <= 0 || radius < 3) {
            return;
        }
        double step = 360.0D / n;
        // 2026-11-21 第六版（用户：按 x 轴 / x+y 轴对称，不要倾斜角对称）：
        //   箭头从 +x 轴（0°，圆圈右侧）开始、顺时针等分排布：
        //     2 个 → 0° / 180°（x 轴左右两端，关于 x 轴对称）；
        //     4 个 → 0° / -90° / -180° / -270°（即右 / 下 / 左 / 上，关于 x 轴和 y 轴都对称）；
        //   箭头指向顺时针（头在顺时针一端），弧身拖在逆时针一侧。
        //   弧身往箭头底下多伸 overlapDeg，和三角头重叠，消除头与线之间的抗锯齿白缝。
        double gapDeg = Math.max(5.0D, step * 0.10D);
        double headDeg = Math.min(36.0D, Math.max(16.0D, step * 0.34D));
        float rOut = radius * 0.76F;      // 弧带外沿
        float rIn = radius * 0.50F;       // 弧带内沿（厚 0.26R）
        float rMid = (rIn + rOut) * 0.5F;
        float headOut = radius * 0.92F;   // 箭头外沿
        // 箭头内沿与弧带内沿对齐（原来是 0.34R，比弧带更靠圆心）：
        // 三角头往圆心方向多出来的那截没有弧身垫底，抗锯齿会留下一个半透明白点
        // （用户 20261121「最左边箭头里有一个白色像素」）。对齐后箭头只往外侧张开。
        float headIn = rIn;
        // 消缝重叠必须按「像素」算：原来按 3° 算，在半径十几像素时只有 0.4 像素，
        // 两边的抗锯齿各自留半个透明像素，交汇处就出现一个白色像素（用户 20261121）。
        // 这里保证重叠弧长 >= 1.2 像素，同时不超过箭头长度的 1/3（免得盖住箭头的尖）。
        double overlapDeg = Math.min(headDeg * 0.34D,
                Math.max(3.0D, Math.toDegrees(1.2D / Math.max(1.0F, rMid))));
        for (int i = 0; i < n; i++) {
            double headAng = -i * step;   // 0° 起，顺时针等分
            int rgb = colors[i];
            fillArrowShaft(image, cx, cy, rIn, rOut,
                    headAng + step - gapDeg,          // 逆时针端（和上一枚箭头留缝）
                    headAng + headDeg - overlapDeg,   // 顺时针端（伸进箭头底下，消缝）
                    rgb);
            // 三角箭头：底边在 headAng + headDeg，尖在 headAng 略偏顺时针
            double baseDeg = headAng + headDeg;
            double tipDeg = headAng - headDeg * 0.08D;
            double tipRad = Math.toRadians(tipDeg);
            double baseRad = Math.toRadians(baseDeg);
            float tipX = cx + (float) (rMid * Math.cos(tipRad));
            float tipY = cy - (float) (rMid * Math.sin(tipRad));
            float baseOutX = cx + (float) (headOut * Math.cos(baseRad));
            float baseOutY = cy - (float) (headOut * Math.sin(baseRad));
            float baseInX = cx + (float) (headIn * Math.cos(baseRad));
            float baseInY = cy - (float) (headIn * Math.sin(baseRad));
            fillTriangle(image, tipX, tipY, baseOutX, baseOutY, baseInX, baseInY, rgb);
        }
    }

    /**
     * 箭头弧身：{@code rIn~rOut} 之间、从 {@code startDeg} 顺时针扫到 {@code endDeg} 的细带，
     * 内外沿和两端都按 1 像素覆盖率抗锯齿。
     */
    private static void fillArrowShaft(NativeImage image, int cx, int cy, float rIn, float rOut,
                                       double startDeg, double endDeg, int rgb) {
        double span = normalizeDeg(startDeg - endDeg);
        if (span <= 0.01D || rOut <= rIn) {
            return;
        }
        int box = (int) Math.ceil(rOut) + 1;
        for (int y = cy - box; y <= cy + box; y++) {
            for (int x = cx - box; x <= cx + box; x++) {
                float dx = x - cx;
                float dy = y - cy;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist < rIn - 0.5F || dist > rOut + 0.5F) {
                    continue;
                }
                double ang = Math.toDegrees(Math.atan2(-dy, dx));
                double off = normalizeDeg(startDeg - ang);
                if (off > span) {
                    continue;
                }
                float edge = Math.min(Math.min(dist - (rIn - 0.5F), (rOut + 0.5F) - dist),
                        (float) Math.toRadians(Math.min(off, span - off)) * dist + 0.5F);
                int alpha = (int) (Math.max(0.0F, Math.min(1.0F, edge + 0.5F)) * 255.0F);
                if (alpha > 0) {
                    blendPixel(image, x, y, rgb, alpha);
                }
            }
        }
    }

    /** 角度归一化到 [0,360)。 */
    private static double normalizeDeg(double deg) {
        double d = deg % 360.0D;
        return d < 0.0D ? d + 360.0D : d;
    }

    /**
     * 把一站的每块换乘牌量一遍，把列宽 {@code colW[c]} 和行高 {@code rowH[r]}
     * （按列内最大 / 行内最大）累计出来（固定 2 个一列）。
     * <p>
     * 原来还返回每块的 {宽,高} 二维数组，但两个调用点都只取 colW/rowH、从不读返回值，
     * 那张数组纯属白分配（每块牌一个 int[]），2026-11-22 性能轮去掉。
     */
    private static void measureInterchange(float badgePx, int stemH, Stop stop,
                                           int[] colW, int[] rowH, float scale) {
        int count = stop.interchange.length;
        for (int j = 0; j < count; j++) {
            String lineName = j < stop.interchangeName.length ? stop.interchangeName[j] : "";
            int[] size = badgeLayout(badgePx, stemH, lineName, scale);
            colW[j / BADGES_PER_COL] = Math.max(colW[j / BADGES_PER_COL], size[0]);
            rowH[j % BADGES_PER_COL] = Math.max(rowH[j % BADGES_PER_COL], size[1]);
        }
    }

    /**
     * 换乘牌布局：返回 {宽, 高, 中文字号, 英文字号, 大数字字号, 大数字宽, 大数字左缩进}。
     * 「2号线|Line 2」版式（用户 20261117）：开头的数字抽出来放大、占满整块牌高、跨上下两行，
     * 「号线」排右上、「Line 2」排右下；非数字线路名（如「机场线」）维持两行版式。
     * 横牌初始宽 = 2 × 高；**名字长时只加宽、不加高**（用户 20261117）：高度一旦跟着宽度
     * 涨，第二行就会被撑出画布、换乘牌整段消失。
     */
    private static int[] badgeLayout(float namePx, int stemH, String lineName, float scale) {
        String[] parts = splitBadgeName(lineName);
        String cn = parts[0];
        String en = parts[1];
        int cnPx = cn.isEmpty() ? 0 : Math.max(designPx(6, scale), Math.round(namePx * 0.60F * 1.20F));
        int enPx = en.isEmpty() ? 0 : Math.max(designPx(5, scale), Math.round(namePx * 0.33F * 1.20F));
        String[] numParts = splitNumericPrefix(cn);
        String digit = numParts[0];
        String rest = numParts[1];
        // 用户 20261117：大数字「稍微往右侧挪一点」—— 左边留一点比例缩进，不贴牌边
        int digitInset = Math.max(designPx(2, scale), Math.round(namePx * 0.20F));
        // 两行之间的那道缝也是设计像素（res 0/1 时不能还是 5 个画布像素，否则牌被缝撑高）
        int badgeH = Math.max(stemH, cnPx + enPx + designPx(5, scale));
        int bigPx = digit.isEmpty() ? 0 : Math.max(designPx(6, scale), badgeH - designPx(2, scale));
        int bigW = digit.isEmpty() ? 0 : Math.max(1, PsdSignFont.measure(digit, bigPx, true));
        int restW = rest.isEmpty() ? 0 : PsdSignFont.measure(rest, cnPx, true);
        int enW = en.isEmpty() ? 0 : PsdSignFont.measure(en, enPx, true);
        int sideW = Math.max(restW, enW);
        // 只加宽不加高：宽 = max(2×高, 数字+右文字+边距)，高度固定不随名字变长
        int badgeW = Math.max(2 * badgeH, digitInset + bigW + sideW + designPx(10, scale));
        return new int[]{badgeW, badgeH, cnPx, enPx, bigPx, bigW, digitInset};
    }

    /**
     * 在 {@code (cx, badgeTop)}（牌顶中点）画一块换乘牌：线路色横矩形 + 白字。
     * 白字加粗、按实际墨迹框居中（见 {@link #stampBadgeText}）。
     */
    private static void drawInterchangeBadge(NativeImage image, int cx, int badgeTop, float namePx,
                                             int stemH, int lineColor, String lineName, float scale) {
        int[] layout = badgeLayout(namePx, stemH, lineName, scale);
        int badgeW = layout[0];
        int badgeH = layout[1];
        int cnPx = layout[2];
        int enPx = layout[3];
        int bigPx = layout[4];
        int bigW = layout[5];
        int digitInset = layout[6];
        int x0 = cx - badgeW / 2;
        drawRect(image, x0, badgeTop, x0 + badgeW - 1, badgeTop + badgeH - 1, lineColor);

        String[] numParts = splitNumericPrefix(splitBadgeName(lineName)[0]);
        String digit = numParts[0];
        String rest = numParts[1];
        String en = splitBadgeName(lineName)[1];
        // 牌内留白同样是设计像素：分辨率低时不能还是 1~3 个画布像素（那样字会贴边、牌显大）
        int inset1 = designPx(1, scale);
        int inset2 = designPx(2, scale);
        int inset3 = designPx(3, scale);
        int textTop = badgeTop + inset1;
        int textBottom = badgeTop + badgeH - inset2;
        int availH = Math.max(1, textBottom - textTop + 1);
        int split = Math.max(1, designPx(1, scale));
        boolean hasEn = !en.isEmpty();
        // 上下两行不再 50/50 平分（用户 20261121：「X号线」下沿被切）：
        // 「X号线」的中文字号约为英文两倍，平分后中文行只剩牌高的一半，
        // 字号被压到刚好贴住分割线，下沿看着就像被裁掉。
        // 现在中文行按自己的自然高度给足（再多留 1 像素），英文行占剩下的，
        // 两行整体在牌内垂直居中。
        int cnBoxH = Math.min(cnPx + designPx(1, scale),
                Math.max(1, availH - (hasEn ? enPx + split : 0)));
        int pairH = cnBoxH + (hasEn ? split + enPx : 0);
        int pairTop = textTop + Math.max(0, (availH - pairH) / 2);
        int cnBottom = pairTop + cnBoxH - 1;
        int enTop = cnBottom + 1 + split;
        if (!digit.isEmpty()) {
            // 大号线号数字：占满整块牌高、跨上下两行，左边留一点缩进
            int digitX0 = x0 + digitInset;
            stampBadgeText(image, digit, bigPx, digitX0, textTop, digitX0 + bigW + inset1,
                    textBottom, scale);
            int sideX0 = digitX0 + bigW + inset3;
            int sideX1 = x0 + badgeW - inset3;
            if (rest.isEmpty()) {
                // 没有「号线」字面（如「机场线」「快线1」）：大名字跨两行，翻译在下面
                if (hasEn) {
                    stampBadgeText(image, en, enPx, sideX0, textTop + availH / 2, sideX1,
                            textBottom, scale);
                }
            } else {
                stampBadgeText(image, rest, cnPx, sideX0, pairTop, sideX1, cnBottom, scale);
                if (hasEn) {
                    stampBadgeText(image, en, enPx, sideX0, enTop, sideX1, textBottom, scale);
                }
            }
        } else {
            String cn = splitBadgeName(lineName)[0];
            // 非数字线路名（如「机场线」）：维持「中文上半 / 英文下半」两行版式
            stampBadgeText(image, cn, cnPx, x0 + inset2, pairTop, x0 + badgeW - inset3,
                    cnBottom, scale);
            if (hasEn) {
                stampBadgeText(image, en, enPx, x0 + inset2, enTop, x0 + badgeW - inset3,
                        textBottom, scale);
            }
        }
    }

    /** 把线路名拆成 {中文, 英文}（{@code null} 安全）。 */
    private static String[] splitBadgeName(String lineName) {
        String[] parts = lineName == null ? new String[]{""} : lineName.split("\\|", 2);
        return new String[]{parts[0].isEmpty() ? "" : parts[0], parts.length > 1 ? parts[1] : ""};
    }

    /**
     * 把「2号线」拆成数字前缀和剩余部分：{@code "2号线"} → {@code ["2", "号线"]}、
     * {@code "10号线"} → {@code ["10", "号线"]}；不以数字开头时返回 {@code ["", 原文]}。
     * <p>
     * 放大规则（用户 20261117）：放大的是「线路本名」，字面的「号线」和翻译不放大 ——
     * 「2号线」→ 放大「2」；「快线1号线」→ 放大「快线1」；「机场线」「快线1」整个放大。
     */
    private static String[] splitNumericPrefix(String cn) {
        if (cn == null || cn.isEmpty()) {
            return new String[]{"", ""};
        }
        if (cn.endsWith("号线")) {
            return new String[]{cn.substring(0, cn.length() - 2), "号线"};
        }
        return new String[]{cn, ""};
    }

    private static void drawRect(NativeImage image, int x0, int y0, int x1, int y1, int rgb) {
        for (int y = Math.max(0, y0); y <= Math.min(image.getHeight() - 1, y1); y++) {
            for (int x = Math.max(0, x0); x <= Math.min(image.getWidth() - 1, x1); x++) {
                blendPixel(image, x, y, rgb, 255);
            }
        }
    }

    /** 换乘牌白字的最低墨迹 alpha：再淡的就是抗锯齿过渡边，直接算背景。 */
    private static final int BADGE_TEXT_MIN_ALPHA = 8;
    /**
     * 量墨迹框用的阈值。20261121 从 48 降到 {@link #BADGE_TEXT_MIN_ALPHA}：
     * 48 会漏掉字的下沿那一行抗锯齿（覆盖率 3%~19%），居中后它被判在框外、不画，
     * 小字号下就是「X号线底部像被切掉一截」。现在按实际会画出来的最淡像素量框，
     * 与 {@code blendBadgeGlyph} 的绘制范围一致，下沿不会再缺行。
     */
    private static final int BADGE_INK_MEASURE_ALPHA = BADGE_TEXT_MIN_ALPHA;

    /**
     * 把线路名排进横牌的指定矩形：先按字号出字形，量出**实际墨迹框**，
     * 放不下就缩字号，最后把墨迹居中写成白字（不会被线路色底盖住）。
     * <p>
     * <b>20261118「换乘矩形里的字粘在一起」的根因：</b>旧代码在写像素时把字形 alpha
     * 按 {@code >=48} 二值化、一律写成 {@code 0xFFFFFFFF}（不透明纯白）——
     * 等于把抗锯齿的过渡边（覆盖率 19%~100% 全都算）整片提成实心白，
     * 笔画向四周各胀约 1 个像素：换乘牌上中文字号只有 13~25 像素、
     * 「号线」两个字之间本来只有 1~2 像素空隙，「Line 2」的字母间隙更小，
     * 一胀就全被填死，看着就是糊成一团的黑块（合成图对比：二值化 vs 抗锯齿差一个量级）。
     * <p>
     * 现在按字形的灰度 alpha 与牌底色<b>正常混合</b>（{@link #blendPixel}）：
     * 字号、墨迹框、居中位置全部沿用旧算法，<b>物理大小一丝不变</b>，
     * 只是把「实心白块」还原成「亚像素覆盖的白字」，笔画之间重新有干净的间隙。
     */
    private static void stampBadgeText(NativeImage dst, String text, int maxPx,
                                       int boxX0, int boxY0, int boxX1, int boxY1, float scale) {
        if (text == null || text.isEmpty() || boxX1 <= boxX0 || boxY1 <= boxY0) {
            return;
        }
        // 最小字号 3 也是设计像素：res 0/1 的画布只有 64/128 高，还留 3 像素下限
        // 就等于强行放大字（旧版「越低越糊还越大」的帮凶之一）。
        int minPx = designPx(3, scale);
        int boxW = boxX1 - boxX0 + 1;
        int boxH = boxY1 - boxY0 + 1;
        for (int px = Math.max(minPx, maxPx); px >= minPx; px--) {
            PsdSignFont.RotatedImage glyph = PsdSignFont.renderRotated(text, px, 0.0D, true);
            if (glyph == null) {
                continue;
            }
            int[] ink = inkBox(glyph.image);
            if (ink == null) {
                continue;
            }
            int inkW = ink[2] - ink[0] + 1;
            int inkH = ink[3] - ink[1] + 1;
            if (inkW > boxW || inkH > boxH) {
                continue;   // 缩一号再来
            }
            int ox = boxX0 + (boxW - inkW) / 2 - ink[0];
            int oy = boxY0 + (boxH - inkH) / 2 - ink[1];
            blendBadgeGlyph(dst, glyph.image, ink, ox, oy, boxX0, boxY0, boxX1, boxY1);
            return;
        }
        // 兜底：最小字号仍超出时也要画出字（居中后按牌面裁切），不能空着
        PsdSignFont.RotatedImage glyph = PsdSignFont.renderRotated(text, minPx, 0.0D, true);
        if (glyph == null) {
            return;
        }
        int[] ink = inkBox(glyph.image);
        if (ink == null) {
            return;
        }
        blendBadgeGlyph(dst, glyph.image, ink,
                (boxX0 + boxX1 - glyph.image.getWidth()) / 2,
                (boxY0 + boxY1 - glyph.image.getHeight()) / 2,
                boxX0, boxY0, boxX1, boxY1);
    }

    /** 字形图里墨迹的包围盒 {@code {minX, minY, maxX, maxY}}（阈值 = {@link #BADGE_INK_MEASURE_ALPHA}）；整张空白返回 null。 */
    private static int[] inkBox(NativeImage image) {
        int minX = image.getWidth();
        int minY = image.getHeight();
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getPixelRGBA(x, y) >>> 24 & 0xFF) >= BADGE_INK_MEASURE_ALPHA) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxX < 0 ? null : new int[]{minX, minY, maxX, maxY};
    }

    /**
     * 把字形按 alpha 覆盖率混成白字写进牌面（保留抗锯齿灰阶），并裁到「牌内矩形 + 画布」。
     * <p>
     * 裁到牌内是必须的（否则第二行会画到牌外、压住线路图）；
     * 裁到画布是防越界 —— {@code setPixelRGBA} 越界直接抛异常，
     * 之前新增线路导致第二行超出贴图底边时整段线路图消失过。
     */
    private static void blendBadgeGlyph(NativeImage dst, NativeImage glyph, int[] ink,
                                        int offsetX, int offsetY,
                                        int boxX0, int boxY0, int boxX1, int boxY1) {
        int canvasW = dst.getWidth();
        int canvasH = dst.getHeight();
        for (int y = ink[1]; y <= ink[3]; y++) {
            int targetY = offsetY + y;
            if (targetY < boxY0 || targetY > boxY1 || targetY < 0 || targetY >= canvasH) {
                continue;
            }
            for (int x = ink[0]; x <= ink[2]; x++) {
                int targetX = offsetX + x;
                if (targetX < boxX0 || targetX > boxX1 || targetX < 0 || targetX >= canvasW) {
                    continue;
                }
                int alpha = glyph.getPixelRGBA(x, y) >>> 24 & 0xFF;
                if (alpha < BADGE_TEXT_MIN_ALPHA) {
                    continue;
                }
                // 白色按覆盖率混到线路色牌面上：alpha=255 仍是纯白，笔画边缘留半透明过渡
                blendPixel(dst, targetX, targetY, 0xFFFFFF, alpha);
            }
        }
    }

    /** 把烘好的文字图按 tint 颜色混进目标图（offset = 图片左上角在目标图里的位置）。 */
    private static void blendImage(NativeImage dst, NativeImage src, int ox, int oy, int tint) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        // 只遍历「会落进目标图」的那一块：分段烘焙时一张贴图只是整排的一小段，
        // 站名图大半落在画布外。原来每个像素都读一遍再靠 blendPixel 的越界判断丢弃，
        // 缩距模式（整条线几十上百站）下这种浪费是乘法级的。
        // 遍历范围与 blendPixel 的写入范围完全一致，像素结果不变。
        int x0 = Math.max(0, -ox);
        int x1 = Math.min(sw, dst.getWidth() - ox);
        int y0 = Math.max(0, -oy);
        int y1 = Math.min(sh, dst.getHeight() - oy);
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int a = src.getPixelRGBA(x, y) >>> 24 & 0xFF;
                if (a > 0) {
                    blendPixel(dst, ox + x, oy + y, tint, a);
                }
            }
        }
    }

    private static int sq(int v) {
        return v * v;
    }

    // ------------------------------------------------------------------ 渲染辅助

    private static final Vector3f NORMAL = new Vector3f();
    private static final Vector4f TEMP_POINT = new Vector4f();
    private static final Vector4f TEMP_NORMAL = new Vector4f();

    /**
     * 和站名牌同一套位姿 + 背面剔除：只在站台侧画，背面（轨行区侧）不显示。
     * 成功时 poseStack 已 push 并按 facing 旋转，调用方在 finally 里 popPose。
     */
    private static boolean pushSignPose(PoseStack poseStack, BlockState state) {
        if (!state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return false;
        }
        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        int yRot = switch (facing) {
            case EAST -> 90;
            case SOUTH -> 180;
            case WEST -> 270;
            default -> 0;
        };
        poseStack.pushPose();
        poseStack.translate(0.5D, 0.5D, 0.5D);
        PsdLineBand.rotateY(poseStack, yRot);
        poseStack.translate(-0.5D, -0.5D, -0.5D);

        Vector4f normal4 = TEMP_NORMAL.set(0.0F, 0.0F, 1.0F, 0.0F);
        poseStack.last().pose().transform(normal4);
        Vector4f signPos = TEMP_POINT.set(0.5F, 0.5F, Z_TEXT, 1.0F);
        poseStack.last().pose().transform(signPos);
        double towardsCamera = -(double) signPos.x() * normal4.x()
                - (double) signPos.y() * normal4.y()
                - (double) signPos.z() * normal4.z();
        if (towardsCamera <= 0.0D) {
            poseStack.popPose();
            return false;
        }
        return true;
    }

    private static void quad(PoseStack poseStack, MultiBufferSource bufferSource, RenderType type,
                             float left, float top, float right, float bottom, float z,
                             float u0, float v0, float u1, float v1,
                             int r, int g, int b, int light) {
        if (type == null) {
            return;
        }
        Matrix4f matrix = poseStack.last().pose();
        NORMAL.set(0.0F, 0.0F, 1.0F);
        poseStack.last().normal().transform(NORMAL);
        float len = (float) Math.sqrt(NORMAL.x() * NORMAL.x() + NORMAL.y() * NORMAL.y() + NORMAL.z() * NORMAL.z());
        if (len > 1.0E-4F) {
            NORMAL.div(len);
        }
        float nx = NORMAL.x();
        float ny = NORMAL.y();
        float nz = NORMAL.z();
        VertexConsumer consumer = bufferSource.getBuffer(type);
        consumer.vertex(matrix, left, top, z).color(r, g, b, 255).uv(u0, v0)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, right, top, z).color(r, g, b, 255).uv(u1, v0)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, right, bottom, z).color(r, g, b, 255).uv(u1, v1)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, left, bottom, z).color(r, g, b, 255).uv(u0, v1)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
    }

}
