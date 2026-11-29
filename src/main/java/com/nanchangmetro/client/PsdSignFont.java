package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.nanchangmetro.NanchangMetro;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.InputStream;
import java.text.AttributedString;
import java.util.Map;
import java.util.Optional;

/**
 * 屏蔽门吊板站名的字形来源：**固定使用**随本模组打包的
 * {@code nanchangmetro:font/psd_sign.ttf}（内部名 {@code Source Han Sans SC Medium}，
 * 即 Adobe/Google 的思源黑体·简体·Medium，CFF/OTTO 轮廓）。
 * 它是 <b>SIL OFL 1.1</b> 授权、可随模组分发；许可证随字库一起打包在
 * {@code assets/nanchangmetro/font/OFL.txt}。
 * <p>
 * <b>别再被文件名误导：</b>用户提供的文件叫
 * {@code noto-serif-cjk-tc-semibold.ttf}，内容其实是思源黑体 Medium，不是宋体 SemiBold。
 * <p>
 * <b>2026-11-11 关于「字比天津粗」：</b>等线（天津吊板字体）是微软 Office 自带字体，
 * 不能随模组分发，所以没有替换；实测同字高笔画宽度两者只差约 5%。
 * 真正明显的是「<b>越远越粗</b>」——那是 mipmap + cutout 的 alpha 裁剪导致的渲染 bug
 * （{@code RenderNanchangPSDDiaoban#createSignRenderType} 已改为半透明混合），
 * 与字体无关，因此这里保持原字体不变。
 * 字体是随模组打包的，不依赖玩家装了什么资源包。
 * <p>
 * 为什么不用 MTR 的 {@code RouteMapGenerator.generateStationName}（它内部走
 * {@code ClientCache.getTextPixels}）：
 * <ul>
 *   <li>MTR 是<b>逐字符</b>选字体 —— 先 noto-sans（{@code font}），显示不了才退到
 *       noto-serif-cjk（{@code fontCjk}）。所以中文是衬线、英文是黑体，两行风格不统一；</li>
 *   <li>这两个 {@code Font} 是 {@code ClientCache} 的私有字段，安装「字体追加资源包」后
 *       不会自动重建，要等 {@code resetFonts()}（改站名 / 重进游戏）才刷新；</li>
 *   <li>MTR 的 {@code dynamicResources} 按「站名 + 尺寸」缓存贴图，改回旧站名时会命中
 *       旧字体烘出来的缓存，于是字体又退回去。</li>
 * </ul>
 * 这里自己用 AWT 画：字体固定、站名变了就重烘，字体和缓存都不会漂移。
 * <p>
 * <b>2026-11-10 抗像素化修复：</b>原来整条链路把矢量字库糟蹋成了像素字 ——
 * 关抗锯齿 → 16px/8px 小字号 → 按 alpha 阈值二值化 → 64px 画布被 NEAREST 放大到
 * 屏幕上几百像素。现在开抗锯齿 + 全程保留灰阶 alpha，配合站名牌专用 RenderType 的
 * 线性过滤 + mipmap（见 {@code RenderNanchangPSDDiaoban#createSignRenderType}），
 * 宋体/黑体的曲线笔画才真的显示得出来。版面比例仍按 MTR 的
 * {@code generateStationName} 常量复刻（{@code scale = 2^(dynamicTextureResolution+5)}，
 * 画布高 {@code scale*2}，中文 {@code fontSizeBig*2}、英文 {@code fontSizeSmall*2}）。
 * <p>
 * <b>2026-11-11 跟随 MTR 的动态纹理分辨率：</b>画布高直接取 {@code 2^(分辨率+6)}，
 * 和 MTR 自己生成的站名贴图同尺寸。默认分辨率 2 → 画布 256 / 中文 64 / 英文 32；
 * 玩家把 MTR 的「动态纹理分辨率」调高或调低时，下一次重烘会跟着一起变
 * （由 {@code RenderNanchangPSDDiaoban#tickStations()} 检测变化并清缓存）。
 * 输出是「纯黑字 + <b>灰阶</b> alpha + 全透明底」，后续交给
 * {@link RenderNanchangPSDDiaoban#composeStationSign} 补横分隔线 / 放大 1.2 / 居中。
 * <p>
 * <b>2026-11-10 字体回退 / 排版（借鉴天津地铁模组 MTR4 + MTR3 适配版）：</b>
 * 天津地铁的 {@code DynamicTextureCache#getText} 用 {@link AttributedString} 给
 * <b>每个字符单独指定字体</b>：主字体能显示就用主字体，否则退到 CJK 字体，再退到系统字体；
 * 画布用 {@link BufferedImage#TYPE_BYTE_GRAY}，白字黑底、开文字抗锯齿，最后把灰度字节直接当
 * alpha 用。这里照抄这套思路：
 * <ol>
 *   <li>主字体 {@link #FONT_ID}（中英文同款黑体）；</li>
 *   <li>缺字时退到 {@link #FONT_FALLBACK}（MTR 的思源宋体），再退到 Java 逻辑字体
 *       {@link Font#SANS_SERIF}，避免生僻字 / 日韩文变成「豆腐块」；</li>
 *   <li>用 {@link TextLayout} 量宽度和行高，文字超宽时<b>横向压缩</b>而不是无限缩小字号，
 *       这样中英文两行的高度不会因为一个长站名突然变矮；</li>
 *   <li>灰度图直接取 {@link DataBufferByte}，比 ARGB 每像素少 3 个字节，烘焙也少一趟通道换算。</li>
 * </ol>
 */
final class PsdSignFont {

    /** 目标字体：随本模组打包、中英文都用它。 */
    private static final ResourceLocation FONT_ID =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "font/psd_sign.ttf");

    /** 兜底：万一打包的字体缺失，退回 MTR 自带的思源宋体（字形风格不同，但至少不是像素字）。 */
    private static final ResourceLocation FONT_FALLBACK =
            ResourceLocation.fromNamespaceAndPath("mtr", "font/noto-serif-cjk-tc-semibold.ttf");

    /**
     * 画布高度 = MTR 的 {@code scale * 2}（{@code scale = 2^(动态纹理分辨率+5)}），
     * 即 {@code 2^(分辨率 + 6)}：默认分辨率 2 → 256，和 MTR 自己生成的站名贴图同尺寸。
     * 分辨率直接读 MTR 的配置（{@link mtr.client.Config#dynamicTextureResolution()}），
     * 不再写死超采样倍率，玩家调 MTR 的动态纹理分辨率时这里跟着一起变。
     */
    private static final int CANVAS_SHIFT = 6;

    /** MTR 配置范围是 0..7；再高一张牌会到上万像素宽、单张上百 MB，按 4 处理避免烘焙线程 OOM。 */
    private static final int MIN_RESOLUTION = 0;
    private static final int MAX_RESOLUTION = 4;

    /** alpha 达到这个值算「墨迹」，和 composeStationSign 的阈值保持一致。 */
    private static final int INK_ALPHA_THRESHOLD = 8;

    /** 墨迹到中间横分隔线边缘的目标距离（模型像素：1 像素 = 1/16 格）。 */
    private static final float DIVIDER_GAP_MODEL_PX = 0.5F;

    /**
     * 排版用的 {@link FontRenderContext}：开抗锯齿 + 开小数宽度。
     * 和绘制时 {@code Graphics2D} 的 hint 保持一致，量出来的宽度才和画出来的位置对得上。
     */
    private static final FontRenderContext FONT_CONTEXT =
            new FontRenderContext(null, true, true);

    private static Font font;
    /** 缺字回退用的 CJK 字体（MTR 自带思源宋体）。 */
    private static Font fontCjk;
    /** 最后兜底的 Java 逻辑字体；它能通过系统 fontconfig 找到大部分生僻字。 */
    private static Font fontSystem;
    private static boolean fontsLoaded;

    private PsdSignFont() {
    }

    /**
     * 资源重载（F3+T / 装卸资源包）时清掉已加载字体，下次渲染重新从资源管理器读。
     * <p>
     * 这样「覆盖了 {@code mtr:font/noto-serif-cjk-tc-semibold.ttf} 的字体包」在重载后立刻生效，
     * 不需要改站名、也不需要重进游戏 —— 天津地铁模组（{@code DynamicTextureCache#reload}）
     * 用的就是同一套做法：字体置空 + 所有动态贴图标记待重建。
     */
    static void reset() {
        font = null;
        fontCjk = null;
        fontSystem = null;
        fontsLoaded = false;
        MEASURE_CACHE.clear();
    }

    /**
     * 字号 → 文字宽度 的缓存（键 = 字号 + 是否加粗 + 原文）。
     * <p>
     * 方向牌在<b>渲染线程每帧</b>要按「实际字号」推导箭头圆圈的位置和直径，
     * 而实际字号靠 {@link #measure}（每次新建 TextLayout）算出来；
     * 不加缓存的话每帧每块牌都要建 TextLayout。缓存后每帧只是一次查表。
     */
    private static final Map<String, Integer> MEASURE_CACHE = new java.util.HashMap<>();
    private static final int MEASURE_CACHE_MAX = 512;

    /**
     * 当前 MTR 动态纹理分辨率对应的画布高度（像素）。
     * <p>
     * MTR 的 {@code RouteMapGenerator.setConstants()} 用的是
     * {@code scale = 2^(分辨率+5)}、画布高 {@code scale*2}，所以这里就是
     * {@code 2^(分辨率+6)}；分辨率变化时 {@link RenderNanchangPSDDiaoban#tickStations()}
     * 会清空贴图缓存并重烘，字号会跟着一起缩放。
     */
    static int canvasHeight() {
        int resolution = org.mtr.config.Config.getClient().getDynamicTextureResolution();
        if (resolution < MIN_RESOLUTION) {
            resolution = MIN_RESOLUTION;
        } else if (resolution > MAX_RESOLUTION) {
            resolution = MAX_RESOLUTION;
        }
        return 1 << (resolution + CANVAS_SHIFT);
    }

    /**
     * 把 {@code 中文|English} 画成「中文 / 英文」两行、纯黑字透明底的图。
     *
     * @param stationName MTR 的原始站名（{@code 中文|English}）
     * @param aspectRatio 画布宽高比（由牌面尺寸决定，和 MTR 的 {@code width = height * aspect} 一致）
     * @return 烘好的图；字体加载失败时返回 {@code null}，调用方回退到 MTR 的生成器
     */
    static NativeImage render(String stationName, float aspectRatio) {
        Font base = font();
        if (base == null || stationName == null || stationName.isEmpty()) {
            return null;
        }

        int height = canvasHeight();
        int padding = height / 32;
        int fontSizeCn = height / 4;
        int fontSizeEn = height / 8;
        int width = Math.max(height / 8, Math.round(height * aspectRatio));
        if (width <= 0) {
            return null;
        }
        int maxWidth = width - padding * 2;
        if (maxWidth <= 0) {
            return null;
        }

        String[] lines = stationName.split("\\|", 2);
        String chinese = lines[0];
        String english = lines.length > 1 ? lines[1] : "";

        // TYPE_BYTE_GRAY：一个像素一个字节，白字黑底，抗锯齿产生的灰阶正好就是墨迹浓度。
        // 天津地铁模组用同一套（见类注释），比 ARGB 少 3/4 的内存和一趟通道换算。
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = canvas.createGraphics();
        int fallbackChars;
        try {
            // 必须开抗锯齿。这是「矢量字库看起来像像素字」的头号原因：
            // 关掉 AA 后 CFF 轮廓被硬栅格化成阶梯边，实测 64px 字号下
            // 开 AA 会多出近 2000 个灰阶边缘像素，全关就是一个不剩。
            // 用灰度文本抗锯齿（不是 LCD 子像素），灰阶正好当墨迹浓度写进 alpha。
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);

            Line cn = layoutLine(chinese, fontSizeCn);
            Line en = layoutLine(english, fontSizeEn);
            fallbackChars = cn.fallbackChars + en.fallbackChars;

            // 按「墨迹」而不是「行框」定位：中文墨迹底、英文墨迹顶到分隔线边缘都正好
            // DIVIDER_GAP_MODEL_PX 个模型像素。画布高对应牌面 6 个模型像素；
            // composeStationSign 之后还会把整体放大 TEXT_SCALE，所以这里先除回去。
            int dividerHeight = Math.max(Math.round(2.0F * height / 256.0F),
                    Math.round(height * RenderNanchangPSDDiaoban.DIVIDER_HEIGHT_RATIO));
            float dividerY = height / 2.0F;
            float gapHalf = DIVIDER_GAP_MODEL_PX / RenderNanchangPSDDiaoban.TEXT_SCALE * height / 6.0F;

            if (cn.layout != null) {
                Rectangle2D ink = cn.layout.getPixelBounds(FONT_CONTEXT, 0, 0);
                float inkBottom = (float) (ink.getY() + ink.getHeight());
                drawLine(graphics, cn, width, maxWidth,
                        dividerY - dividerHeight / 2.0F - gapHalf - inkBottom);
            }
            if (en.layout != null) {
                Rectangle2D ink = en.layout.getPixelBounds(FONT_CONTEXT, 0, 0);
                float inkTop = (float) ink.getY();
                drawLine(graphics, en, width, maxWidth,
                        dividerY + dividerHeight / 2.0F + gapHalf - inkTop);
            }
        } finally {
            graphics.dispose();
        }

        // BufferedImage(TYPE_BYTE_GRAY) → NativeImage：灰度字节直接当 alpha。
        // 只保留 alpha（我们只画白色墨迹，最终统一成纯黑字），所以不需要做 ARGB↔ABGR 通道换算。
        // 关键：把抗锯齿产生的**灰阶 alpha 原样写进去**，别按阈值压成 0/255。
        byte[] gray = ((DataBufferByte) canvas.getRaster().getDataBuffer()).getData();
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, true);
        int ink = 0;
        for (int index = 0; index < gray.length; index++) {
            int alpha = gray[index] & 0xFF;
            if (alpha >= INK_ALPHA_THRESHOLD) {
                int x = index % width;
                int y = index / width;
                // RGB 全 0 = 纯黑字，alpha = 墨迹浓度；RGB 为 0 时两种字节序一致。
                image.setPixelRGBA(x, y, alpha << 24);
                ink++;
            }
        }
        NanchangMetro.LOGGER.info("站名字体贴图 {}x{} 墨迹像素={} 缺字回退={}", width, height, ink, fallbackChars);
        return image;
    }

    /** 一行排好版的文字：AttributedString 负责逐字符字体，TextLayout 负责宽度 / 墨迹位置。 */
    private static final class Line {
        final TextLayout layout;
        final float width;
        final int fallbackChars;

        Line(TextLayout layout, int fallbackChars) {
            this.layout = layout;
            this.width = layout == null ? 0.0F : layout.getAdvance();
            this.fallbackChars = fallbackChars;
        }
    }

    // ------------------------------------------------------------------ 通用文字（方向牌 / 线路图吊板）

    /** 一段要画到牌面上的文字：像素字号、落点、对齐方式、字重。 */
    static final class TextRun {
        final String text;
        final int px;
        final float x;
        final float baselineY;
        final boolean rightAlign;
        /** 这一列允许的最大宽度（画布像素）：超了就横向压缩，<b>字号不变</b>；
         *  ≤ 0 表示按旧规则（左列到画布右缘、右列到画布左缘）。 */
        final float availWidth;
        /** 字距（{@link TextAttribute#TRACKING}，单位 em）：负值收紧字间距。 */
        final float tracking;
        /** 字重（{@link TextAttribute#WEIGHT}）：1 = 常规、2 = 加粗，可给小数做细微调整。 */
        final float weight;

        TextRun(String text, int px, float x, float baselineY, boolean rightAlign,
                float availWidth, float tracking, float weight) {
            this.text = text;
            this.px = px;
            this.x = x;
            this.baselineY = baselineY;
            this.rightAlign = rightAlign;
            this.availWidth = availWidth;
            this.tracking = tracking;
            this.weight = weight;
        }
    }

    /**
     * 把若干段文字画到一张「纯黑字 + 灰阶 alpha + 透明底」的画布上，给方向牌用。
     * 颜色（线路色圆 / 横线）不在这里画 —— 它们跟 MTR 线路色走，由渲染器按顶点色动态画，
     * 线路色一变立刻生效，不用重烘贴图。
     */
    static NativeImage composeText(java.util.List<TextRun> runs, int width, int height) {
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);
            for (TextRun run : runs) {
                Line line = layoutLine(run.text, run.px, run.weight, run.tracking);
                if (line.layout == null) {
                    continue;
                }
                // 超出这一列的可用宽度就横向压缩（字号保持，字高不被缩小），别把字截掉；
                // 右对齐的压缩锚点必须按压缩后的宽度回推，否则右列会从画布左边开始画、压住左列。
                float avail = run.availWidth > 0.0F
                        ? run.availWidth
                        : (run.rightAlign ? run.x - 2.0F : width - 2.0F - run.x);
                float scaleX = avail > 0.0F && line.width > avail ? avail / line.width : 1.0F;
                float x = run.rightAlign ? run.x - line.width * scaleX : run.x;
                graphics.translate(x, run.baselineY);
                if (scaleX != 1.0F) {
                    graphics.scale(scaleX, 1.0F);
                }
                line.layout.draw(graphics, 0.0F, 0.0F);
                graphics.setTransform(new AffineTransform());
            }
        } finally {
            graphics.dispose();
        }
        return grayToAlpha(canvas, width, height);
    }

    /**
     * 旋转文字的出图：图片 + 「基线起点」在图内的锚点。
     */
    static final class RotatedImage {
        final NativeImage image;
        final int anchorX;
        final int anchorY;

        RotatedImage(NativeImage image, int anchorX, int anchorY) {
            this.image = image;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
        }
    }

    /**
     * 旋转文字的 LRU 缓存。
     * <p>
     * {@link #renderRotated} 每次都要走一遍 AWT 排版（{@code TextLayout}）+ 建 BufferedImage +
     * 2× 超采样 + 旋转 + 逐像素转 alpha，是整条烘焙链路里最贵的一段。而线路图每次重烘
     * （列车过站、当前站变色、换乘牌重排都会重烘）都会把整排站名从头画一遍，同一批文字
     * 一遍遍重算 —— 车站越多（缩距模式全部画上）越明显。
     * <p>
     * 出图是纯函数（文本 + 字号 + 角度 + 粗体），调用方只读像素（{@code blendImage} 读源图、
     * 写目标图），所以可以直接复用。按 accessOrder 的 LRU，容量按「典型 30px 中文 ≈ 24 KB」
     * 估算，256 条约 6 MB 上限；只在客户端渲染线程同步烘焙，不需要加锁。
     */
    private static final int ROTATED_CACHE_LIMIT = 256;

    private static final Map<String, RotatedImage> ROTATED_CACHE =
            new java.util.LinkedHashMap<>(128, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, RotatedImage> eldest) {
                    return size() > ROTATED_CACHE_LIMIT;
                }
            };

    /** 资源重载后作废（字体若换了，旧字形不能继续命中）。 */
    static void clearRotatedCache() {
        ROTATED_CACHE.clear();
    }

    /**
     * 把一行文字旋转后烘成透明底图（线路图吊板的斜排站名用）。
     * {@code angleDeg} 是逆时针角度（负值 = 沿基线往右上爬，和实拍站名一致）。
     * 锚点 = 基线起点，调用方把它对准站台圆点即可。
     * <p>
     * 同样的 (文本, 字号, 角度, 粗体) 直接命中缓存 —— 见 {@link #ROTATED_CACHE}。
     */
    static RotatedImage renderRotated(String text, int px, double angleDeg, boolean bold) {
        if (px <= 0) {
            return null;
        }
        String key = text + '\u0000' + px + '\u0000' + angleDeg + '\u0000' + (bold ? '1' : '0');
        RotatedImage cached = ROTATED_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        RotatedImage result = renderRotatedUncached(text, px, angleDeg, bold);
        if (result != null) {
            ROTATED_CACHE.put(key, result);
        }
        return result;
    }

    private static RotatedImage renderRotatedUncached(String text, int px, double angleDeg, boolean bold) {
        // 小字号超采样：20 像素左右的中文，AWT 直接画出来笔画只有 1~2 像素宽，
        // 线路图上就明显比站名牌（64 像素字号）糊（用户 20261121「清晰度要和其他部分一致」）。
        // 先按 2 倍字号画，再用区域平均缩回原尺寸，等于 2×2 超采样，字宽/位置不变、笔画更干净。
        // 大字（>= 40）本身已经够清楚，不再超采样，省内存。
        int superSample = px < 40 ? 2 : 1;
        int renderPx = px * superSample;
        Line line = layoutLine(text, renderPx, bold);
        if (line.layout == null) {
            return null;
        }
        Rectangle2D ink = line.layout.getPixelBounds(FONT_CONTEXT, 0, 0);
        float ascent = -(float) ink.getY();
        float descent = (float) (ink.getY() + ink.getHeight()) + ascent;
        double rad = Math.toRadians(angleDeg);
        double c = Math.abs(Math.cos(rad));
        double s = Math.abs(Math.sin(rad));
        int bw = (int) Math.ceil((line.width + ascent + descent) * c) + 4;
        int bh = (int) Math.ceil((line.width + ascent + descent) * s) + 4;
        // 近水平（0°）/ 近竖直（90°）时另一边会退化成 0：只剩 4 像素高，
        // 字被裁成一条「虚线」（线路图左下角「XX方向」原来就是这么坏的）。
        // 一行字旋转后占的厚度至少是 ascent+descent，两边都按它兜底。
        int thickness = (int) Math.ceil(ascent + descent) + 4;
        bw = Math.max(bw, thickness);
        bh = Math.max(bh, thickness);
        if (bw <= 0 || bh <= 0 || bw > 2048 || bh > 2048) {
            return null;
        }
        // 画布坐标 y 向下；锚点固定在「内容包围盒的基线起点」位置：
        // 旋转后文字朝右上爬，基线起点落在左下角附近（ascent 往左上、descent 往右下各占一角）。
        int anchorX = (int) Math.round(ascent * s) + 2;
        int anchorY;
        if (s < 0.01D) {
            // 水平文字（换乘牌白字）：0° 时 s=0，旧公式 anchorY = bh - 2 把基线压到画布最底部，
            // 而 descent 这里算的是「整段墨迹高度」（= 上升部 + 下降部），不是基线以下的下降部。
            // 中文（如「号线」的竖钩 / 斜钩）有 1~8 像素下降部，基线下方那截直接被画布裁掉——
            // 实测 renderPx=60 时墨迹高应是 60 却只画出 56，下沿被水平削平（2026-11-22「号线被截」根因）。
            // 水平排版的正确锚点：基线放在 ascent 之下 2 像素处，墨迹顶留 2、下降部也留在画布内。
            anchorY = (int) Math.ceil(ascent) + 2;
        } else {
            anchorY = bh - 2 - (int) Math.round(descent * s);
        }

        BufferedImage canvas = new BufferedImage(bw, bh, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);
            graphics.translate(anchorX, anchorY);
            // AWT 的 y 轴朝下，rotate(正角) 在屏幕上是顺时针；这里要的是「沿基线往右上爬」，
            // 所以直接用 rad（负角 = 逆时针）。原来写成 rotate(-rad)，字被转成右下方向，
            // 整行跑到画布底部之外，只剩上面一小截 —— 线路图站名「只剩几个碎笔画」就是这么来的。
            graphics.rotate(rad);
            line.layout.draw(graphics, 0.0F, 0.0F);
        } finally {
            graphics.dispose();
        }
        if (superSample > 1) {
            canvas = downscaleGray(canvas, superSample);
            bw = canvas.getWidth();
            bh = canvas.getHeight();
            anchorX = Math.round(anchorX / (float) superSample);
            anchorY = Math.round(anchorY / (float) superSample);
        }
        return new RotatedImage(grayToAlpha(canvas, bw, bh), anchorX, anchorY);
    }

    /**
     * 灰度画布按整数倍做区域平均缩小（超采样还原用）。
     * 在 {@link #grayToAlpha} 之前缩小，抗锯齿的浅灰像素才会被平均进来，
     * 而不是先被 alpha 阈值砍掉。
     */
    private static BufferedImage downscaleGray(BufferedImage src, int factor) {
        int w = Math.max(1, src.getWidth() / factor);
        int h = Math.max(1, src.getHeight() / factor);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        byte[] s = ((DataBufferByte) src.getRaster().getDataBuffer()).getData();
        byte[] d = ((DataBufferByte) out.getRaster().getDataBuffer()).getData();
        int sw = src.getWidth();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sum = 0;
                int count = 0;
                for (int dy = 0; dy < factor; dy++) {
                    int sy = y * factor + dy;
                    if (sy >= src.getHeight()) {
                        break;
                    }
                    for (int dx = 0; dx < factor; dx++) {
                        int sx = x * factor + dx;
                        if (sx >= sw) {
                            break;
                        }
                        sum += s[sy * sw + sx] & 0xFF;
                        count++;
                    }
                }
                d[y * w + x] = (byte) (count == 0 ? 0 : sum / count);
            }
        }
        return out;
    }

    /** TYPE_BYTE_GRAY → NativeImage：灰度字节直接当 alpha，纯黑字透明底（和站名管线同一套）。 */
    private static NativeImage grayToAlpha(BufferedImage canvas, int width, int height) {
        byte[] gray = ((DataBufferByte) canvas.getRaster().getDataBuffer()).getData();
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, true);
        for (int index = 0; index < gray.length; index++) {
            int alpha = gray[index] & 0xFF;
            if (alpha >= INK_ALPHA_THRESHOLD) {
                // RGB 全 0 = 纯黑字，alpha = 墨迹浓度；RGB 为 0 时两种字节序一致。
                image.setPixelRGBA(index % width, index / width, alpha << 24);
            }
        }
        return image;
    }

    /**
     * 量一行文字在给定字号下的宽度（画布像素）。
     * <p>
     * 方向牌 / 线路图吊板的牌面只有 13 × 6.55 模型像素，字号必须**按可用宽度算**：
     * 原来把字号写成画布高度的固定比例，于是「往XX方向 + 下一站」两段字在同一行里
     * 互相压在一起（下一站右对齐到 0.975w 时起点比左段起点还靠左），看着就是「字堆成一团」。
     * 现在先量、再缩，绝不让两段字重叠。
     *
     * @return 宽度（画布像素）；字体没就绪 / 空串返回 -1，调用方退回标称字号
     */
    static int measure(String text, int fontSize, boolean bold) {
        return measure(text, fontSize, bold, 0.0F);
    }

    /** 同 {@link #measure(String, int, boolean)}，但按给定字距（{@link TextAttribute#TRACKING}）量宽。 */
    static int measure(String text, int fontSize, boolean bold, float tracking) {
        if (text == null || text.isEmpty() || fontSize <= 0) {
            return -1;
        }
        String cacheKey = fontSize + (bold ? "|b|" : "|n|") + "|" + tracking + "|" + text;
        Integer cached = MEASURE_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        try {
            Line line = layoutLine(text, fontSize, bold, tracking);
            int width = line.layout == null ? -1 : Math.round(line.width);
            if (MEASURE_CACHE.size() >= MEASURE_CACHE_MAX) {
                MEASURE_CACHE.clear();
            }
            MEASURE_CACHE.put(cacheKey, width);
            return width;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * 按字重（{@link java.awt.font.TextAttribute#WEIGHT}）量宽。
     * 终点站牌要把「终点站 / Terminus」按实测宽度水平居中，字重必须和
     * {@link #composeText} 实际绘制时用的完全一致，否则会偏几个像素。
     */
    static int measure(String text, int fontSize, float weight) {
        if (text == null || text.isEmpty() || fontSize <= 0) {
            return -1;
        }
        String cacheKey = fontSize + "|w" + weight + "|" + text;
        Integer cached = MEASURE_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        try {
            Line line = layoutLine(text, fontSize, weight, 0.0F);
            int width = line.layout == null ? -1 : Math.round(line.width);
            if (MEASURE_CACHE.size() >= MEASURE_CACHE_MAX) {
                MEASURE_CACHE.clear();
            }
            MEASURE_CACHE.put(cacheKey, width);
            return width;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** layoutLine 的加粗入口：主字体派生 bold，兜底字体保持原样（粗细差异可忽略）。 */
    private static Line layoutLine(String text, int fontSize, boolean bold) {
        return layoutLine(text, fontSize, bold, 0.0F);
    }
    /** 加粗 + 字距：方向牌用（字距压小一点，同一列宽能放更大的字）。 */
    private static Line layoutLine(String text, int fontSize, boolean bold, float tracking) {
        return layoutLine(text, fontSize, bold ? 2.0F : 1.0F, tracking);
    }

    /**
     * 按字重（{@link TextAttribute#WEIGHT}）+ 字距排版：
     * 1 = 常规、2 = 加粗，0.9 之类的细分数值用于微调笔画粗细（用户 20261118）。
     * 字重由 AWT 选择最接近的字体 face；字体只有一个 face 时等价于常规。
     */
    private static Line layoutLine(String text, int fontSize, float weight, float tracking) {
        if (text == null || text.isEmpty()) {
            return new Line(null, 0);
        }
        if (weight == 1.0F && tracking == 0.0F) {
            return layoutLine(text, fontSize);
        }
        Font primary = primaryFont(fontSize);
        Font weighted = primary;
        if (primary != null && weight != 1.0F) {
            weighted = primary.deriveFont(Font.PLAIN, (float) fontSize)
                    .deriveFont(java.util.Map.of(TextAttribute.WEIGHT, weight));
        }
        AttributedString attributed = new AttributedString(text);
        if (tracking != 0.0F) {
            attributed.addAttribute(TextAttribute.TRACKING, tracking);
        }
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            Font chosen = chooseFont(codePoint, fontSize, weighted != null ? weighted : primary);
            attributed.addAttribute(TextAttribute.FONT, chosen, index, index + charCount);
            index += charCount;
        }
        return new Line(new TextLayout(attributed.getIterator(), FONT_CONTEXT), 0);
    }

    /**
     * 把一行文字按「逐字符选字体」排好。
     * <p>
     * 天津地铁模组的选择顺序是：主字体能显示 → 主字体；否则 CJK 字体；再否则遍历系统字体。
     * 这里把最后一步换成 Java 逻辑字体 {@link Font#SANS_SERIF}，避免每烘一张图都去遍历
     * {@code GraphicsEnvironment.getAllFonts()}（在无头/服务端环境还可能很慢）。
     */
    private static Line layoutLine(String text, int fontSize) {
        return layoutLine(text, fontSize, 0.0F);
    }

    /**
     * 同上，但可以收紧 / 放宽字距（{@link TextAttribute#TRACKING}，单位 em）。
     * 方向牌用它把字距稍微压小，从而在同一列宽里塞下更大的字号（用户 20261118）。
     */
    private static Line layoutLine(String text, int fontSize, float tracking) {
        if (text == null || text.isEmpty()) {
            return new Line(null, 0);
        }

        AttributedString attributed = new AttributedString(text);
        if (tracking != 0.0F) {
            attributed.addAttribute(TextAttribute.TRACKING, tracking);
        }
        Font primary = primaryFont(fontSize);
        int fallbackChars = 0;
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            Font chosen = chooseFont(codePoint, fontSize, primary);
            // 用同一个 primary 实例比较：deriveFont 每次都返回新对象，用 == 比会永远判成回退。
            if (chosen != primary) {
                fallbackChars++;
            }
            attributed.addAttribute(TextAttribute.FONT, chosen, index, index + charCount);
            index += charCount;
        }

        TextLayout layout = new TextLayout(attributed.getIterator(), FONT_CONTEXT);
        return new Line(layout, fallbackChars);
    }

    /**
     * 逐字符选字体：主字体 → CJK 兜底 → 系统逻辑字体。
     * <p>
     * 主字体是思源黑体（中英文都覆盖），正常站名不会走到后两级；
     * 但生僻字、日文假名、韩文、部分符号可能缺字，缺了就按天津地铁模组的方式回退，
     * 而不是让 AWT 画一个「豆腐块」。
     */
    private static Font chooseFont(int codePoint, int fontSize, Font primary) {
        if (primary != null && primary.canDisplay(codePoint)) {
            return primary;
        }
        Font cjk = fontAtSize(fontCjk, fontSize);
        if (cjk != null && cjk.canDisplay(codePoint)) {
            return cjk;
        }
        Font system = fontAtSize(fontSystem, fontSize);
        if (system != null && system.canDisplay(codePoint)) {
            return system;
        }
        return primary != null ? primary : new Font(Font.SANS_SERIF, Font.PLAIN, fontSize);
    }

    private static Font primaryFont(int fontSize) {
        return fontAtSize(font, fontSize);
    }

    private static Font fontAtSize(Font base, int fontSize) {
        return base == null ? null : base.deriveFont(Font.PLAIN, (float) fontSize);
    }

    /**
     * 画一行：水平居中，{@code baseline} 是该行的基线（调用方按墨迹位置算出来）。
     * <p>
     * 宽度超过 {@code maxWidth} 时做<b>横向压缩</b>（天津地铁模组 MTR4/MTR3 的做法），
     * 而不是继续缩小字号 —— 缩小字号会把这一行的高度也一起变矮，
     * 中英文两行的视觉比例就乱了；横向压缩只影响宽度，行高保持稳定。
     */
    private static void drawLine(Graphics2D graphics, Line line, int canvasWidth, int maxWidth, float baseline) {
        if (line == null || line.layout == null) {
            return;
        }
        float scaleX = line.width > maxWidth ? maxWidth / line.width : 1.0F;
        float drawWidth = line.width * scaleX;
        float x = (canvasWidth - drawWidth) / 2.0F;

        AffineTransform old = graphics.getTransform();
        graphics.translate(x, baseline);
        if (scaleX != 1.0F) {
            graphics.scale(scaleX, 1.0F);
        }
        line.layout.draw(graphics, 0.0F, 0.0F);
        graphics.setTransform(old);
    }

    /**
     * 固定字体是否可用（主线程调用；第一次会真正加载字体）。
     * <p>
     * 用来决定「能不能把出图丢到后台线程」：字体缺失时只能走 MTR 的同步生成器，
     * 因为 MTR 的 {@code getTextPixels} 会改它自己的动态资源表，必须留在主线程。
     */
    static boolean isAvailable() {
        return font() != null;
    }

    /**
     * 懒加载固定字体。资源管理器不可用（启动早期）时返回 {@code null}，下一帧再试。
     * 先读模组自带的那份，缺失才退回 MTR 的同款字体 —— 这样字体跟着模组走，
     * 不依赖玩家装了什么资源包，也不会因为「字体追加包」而时有时无。
     * <p>
     * {@code synchronized}：主线程（字体可用性检查）和后台烘焙线程都会间接走到这里。
     */
    private static synchronized Font font() {
        if (fontsLoaded) {
            return font;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getResourceManager() == null) {
            return null;
        }
        font = load(minecraft, FONT_ID);
        if (font == null) {
            NanchangMetro.LOGGER.warn("模组自带字体 {} 缺失，回退到 {}", FONT_ID, FONT_FALLBACK);
            font = load(minecraft, FONT_FALLBACK);
        }
        // 缺字兜底：MTR 的思源宋体；它也没了就直接用主字体（主字体本身通常已经覆盖中文）。
        fontCjk = load(minecraft, FONT_FALLBACK);
        if (fontCjk == null) {
            fontCjk = font;
        }
        // 最后兜底：Java 逻辑字体（走系统 fontconfig），覆盖主字体和思源宋体都没有的字符。
        fontSystem = new Font(Font.SANS_SERIF, Font.PLAIN, 1);
        fontsLoaded = true;
        return font;
    }

    private static Font load(Minecraft minecraft, ResourceLocation id) {
        try {
            Optional<Resource> resource = minecraft.getResourceManager().getResource(id);
            if (resource.isEmpty()) {
                return null;
            }
            try (InputStream stream = resource.get().open()) {
                Font loaded = Font.createFont(Font.TRUETYPE_FONT, stream);
                // 打印字体内部名：这次踩的坑就是「文件名叫 serif，内容却是 Source Han Sans」，
                // 有这行日志就能在 latest.log 里一眼确认游戏实际用的是哪份字库。
                NanchangMetro.LOGGER.info("屏蔽门站名固定字体 {} 加载完成：internal={} / family={}, {} 字形",
                        id, loaded.getFontName(java.util.Locale.ENGLISH),
                        loaded.getFamily(java.util.Locale.ENGLISH), loaded.getNumGlyphs());
                return loaded;
            }
        } catch (Exception e) {
            NanchangMetro.LOGGER.error("屏蔽门字体加载失败 {}", id, e);
            return null;
        }
    }
}
