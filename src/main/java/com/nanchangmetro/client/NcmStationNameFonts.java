package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmStationNameWall.FontSet;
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
import java.util.Optional;

/**
 * 站名（墙上）贴图的字形来源：两套随模组打包的字库。
 * <ul>
 *   <li>{@code station_name_a.ttf}（来源 {@code ziti/站名A.ttf}，内部名 AR YankaiGB Heavy，楷体）→ A 组；</li>
 *   <li>{@code station_name_b.ttf}（来源 {@code ziti/站名B.ttf}，内部名 FZHuangTingJianXingShuJF，行书）→ B 组。</li>
 * </ul>
 * 和 {@link PsdSignFont} 一样，这里不用 MTR 的 {@code ClientCache.getStationName}：
 * MTR 的站名贴图由它自己的字体逐字符生成，且按「站名 + 尺寸」缓存，没法在同一局游戏里
 * 同时用两种不同字库。这里自己用 AWT 烘图，字体跟方块走。
 * <p>
 * 版式按 MTR {@code RouteMapGenerator.generateStationName} 的常量复刻：
 * 画布高 = {@code 2^(动态纹理分辨率+6)}（默认 256），宽 = 高 × 连排格数；
 * 中文行字号 = 高/4，英文行 = 高/8，两行整体居中。
 * 输出是<b>纯白字 + 灰阶 alpha + 全透明底</b>——和 MTR 一样由渲染器的顶点色
 * （白 / 灰 / 黑）染色，因此同一个方块换颜色不用重烘贴图。
 */
final class NcmStationNameFonts {

    private static final ResourceLocation FONT_A =
            NanchangMetro.id("font/station_name_a.ttf");
    private static final ResourceLocation FONT_B =
            NanchangMetro.id("font/station_name_b.ttf");
    /** 缺字兜底：MTR 自带的思源宋体。 */
    private static final ResourceLocation FALLBACK =
            ResourceLocation.fromNamespaceAndPath("mtr", "font/noto-serif-cjk-tc-semibold.ttf");

    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    /** 灰度达到这个值才算墨迹（和 PsdSignFont 保持一致）。 */
    private static final int INK_ALPHA_THRESHOLD = 8;

    private static Font fontA;
    private static Font fontB;
    private static Font fallback;
    private static Font system;
    private static boolean loaded;

    private NcmStationNameFonts() {
    }

    static boolean isAvailable(FontSet set) {
        return font(set) != null;
    }

    /**
     * 把 {@code 中文|English} 烘成 {@code width × height} 的白色文字贴图。
     *
     * @param scalePercent 字号百分比（100 = 原始大小）；按画布中心缩放，超出部分自然裁掉
     * @return 烘好的图；字体没就绪 / 站名为空时返回 {@code null}
     */
    static NativeImage bake(String stationName, int width, int height, FontSet set, int scalePercent) {
        if (stationName == null || stationName.isEmpty() || width <= 0 || height <= 0) {
            return null;
        }
        Font base = font(set);
        if (base == null) {
            return null;
        }

        int padding = Math.max(1, height / 32);
        int maxWidth = width - padding * 2;
        if (maxWidth <= 0) {
            return null;
        }

        String[] lines = stationName.split("\\|", 2);
        String chinese = lines[0];
        String english = lines.length > 1 ? lines[1] : "";

        Line cn = layout(chinese, Math.max(1, height / 4), base);
        Line en = layout(english, Math.max(1, height / 8), base);

        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.setColor(Color.WHITE);

            // 0% = 完全不显示，保留全透明画布。其余按画布中心整体缩放：
            // 放大时字被画布边缘裁掉（看起来就是「贴近看」），缩小时字变小居中。
            float zoom = scalePercent / 100.0F;
            if (zoom > 0.0F) {
                if (zoom != 1.0F) {
                    graphics.translate(width / 2.0F, height / 2.0F);
                    graphics.scale(zoom, zoom);
                    graphics.translate(-width / 2.0F, -height / 2.0F);
                }

                // 按「墨迹」而不是「行框」量高度，两行之间留一点点缝，整体在画布里垂直居中。
                float cnTop = cn.inkTop();
                float cnHeight = cn.inkHeight();
                float enTop = en.inkTop();
                float enHeight = en.inkHeight();
                boolean hasCn = cn.layout != null;
                boolean hasEn = en.layout != null;
                float gap = hasCn && hasEn ? Math.max(1.0F, height / 64.0F) : 0.0F;
                float total = (hasCn ? cnHeight : 0.0F) + gap + (hasEn ? enHeight : 0.0F);
                float top = height / 2.0F - total / 2.0F;

                if (hasCn) {
                    drawCentered(graphics, cn, width, maxWidth, top - cnTop);
                    top += cnHeight + gap;
                }
                if (hasEn) {
                    drawCentered(graphics, en, width, maxWidth, top - enTop);
                }
            }
        } finally {
            graphics.dispose();
        }

        // 灰度画布：白字黑底，灰度值就是墨迹浓度。转换成「白色 RGB + 灰度 alpha」。
        byte[] gray = ((DataBufferByte) canvas.getRaster().getDataBuffer()).getData();
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, true);
        for (int index = 0; index < gray.length; index++) {
            int alpha = gray[index] & 0xFF;
            if (alpha >= INK_ALPHA_THRESHOLD) {
                // setPixelRGBA 的整数是 0xAABBGGRR；RGB 全是 255 时字节序无影响。
                image.setPixelRGBA(index % width, index / width, (alpha << 24) | 0x00FFFFFF);
            }
        }
        return image;
    }

    /** 一行排好版的文字。 */
    private static final class Line {
        final TextLayout layout;
        final float width;

        Line(TextLayout layout) {
            this.layout = layout;
            this.width = layout == null ? 0.0F : layout.getAdvance();
        }

        /** 墨迹顶相对基线的偏移（向上为负）。 */
        float inkTop() {
            if (layout == null) {
                return 0.0F;
            }
            Rectangle2D bounds = layout.getPixelBounds(CONTEXT, 0.0F, 0.0F);
            return (float) bounds.getY();
        }

        float inkHeight() {
            if (layout == null) {
                return 0.0F;
            }
            return (float) layout.getPixelBounds(CONTEXT, 0.0F, 0.0F).getHeight();
        }
    }

    private static Line layout(String text, int fontSize, Font base) {
        if (text == null || text.isEmpty() || fontSize <= 0) {
            return new Line(null);
        }
        AttributedString attributed = new AttributedString(text);
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            attributed.addAttribute(TextAttribute.FONT,
                    chooseFont(codePoint, fontSize, base), index, index + charCount);
            index += charCount;
        }
        return new Line(new TextLayout(attributed.getIterator(), CONTEXT));
    }

    private static void drawCentered(Graphics2D graphics, Line line, int canvasWidth,
                                     int maxWidth, float baseline) {
        if (line.layout == null) {
            return;
        }
        // 超宽时横向压缩，字号 / 行高不变（和 PsdSignFont 同一套做法）。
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

    private static Font chooseFont(int codePoint, int fontSize, Font base) {
        Font sized = base.deriveFont(Font.PLAIN, (float) fontSize);
        if (sized.canDisplay(codePoint)) {
            return sized;
        }
        if (fallback != null) {
            Font cjk = fallback.deriveFont(Font.PLAIN, (float) fontSize);
            if (cjk.canDisplay(codePoint)) {
                return cjk;
            }
        }
        Font sys = systemFont(fontSize);
        return sys != null && sys.canDisplay(codePoint) ? sys : sized;
    }

    private static Font systemFont(int fontSize) {
        if (system == null) {
            system = new Font(Font.SANS_SERIF, Font.PLAIN, 1);
        }
        return system.deriveFont(Font.PLAIN, (float) fontSize);
    }

    private static Font font(FontSet set) {
        load();
        return set == FontSet.B ? fontB : fontA;
    }

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getResourceManager() == null) {
            return;
        }
        fontA = load(minecraft, FONT_A);
        fontB = load(minecraft, FONT_B);
        fallback = load(minecraft, FALLBACK);
        if (fallback == null) {
            fallback = fontA != null ? fontA : fontB;
        }
        system = new Font(Font.SANS_SERIF, Font.PLAIN, 1);
        loaded = true;
        if (fontA == null || fontB == null) {
            NanchangMetro.LOGGER.warn("站名墙字体缺失：A={} B={}", FONT_A, FONT_B);
        }
    }

    private static Font load(Minecraft minecraft, ResourceLocation id) {
        try {
            Optional<Resource> resource = minecraft.getResourceManager().getResource(id);
            if (resource.isEmpty()) {
                return null;
            }
            try (InputStream stream = resource.get().open()) {
                Font loaded = Font.createFont(Font.TRUETYPE_FONT, stream);
                NanchangMetro.LOGGER.info("站名墙字体 {} 加载完成：internal={} / family={}, {} 字形",
                        id, loaded.getFontName(java.util.Locale.ENGLISH),
                        loaded.getFamily(java.util.Locale.ENGLISH), loaded.getNumGlyphs());
                return loaded;
            }
        } catch (Exception e) {
            NanchangMetro.LOGGER.error("站名墙字体加载失败 {}", id, e);
            return null;
        }
    }
}
