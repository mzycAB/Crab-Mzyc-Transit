package com.nanchangmetro.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmPids;
import com.nanchangmetro.block.TileEntityNcmPids;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * PIDS 屏幕的动态内容：视频动画叠层、信息栏白框 / 红条 / logo 的发光叠层，以及上面的文字。
 * <p>
 * 视频层和发光层都用 {@link #OVERLAY_LAYER}（信标光柱管线）绘制，文字用满光照字体，
 * 所以整块屏在任何光照、任何光影包下都是完整亮的；外壳（金属框）仍由底模按世界光照渲染。
 * 数据由 {@link TileEntityNcmPids} 每秒算一次，这里每帧只排版绘制。
 * <p>
 * 坐标：进入屏幕平面后，局部单位是「屏幕像素」（1 像素 = 0.08 模型像素），
 * x 向右、y 向下；由 PoseStack 的负缩放开成玩家视角的阅读方向。平面变换直接照抄模型元素：
 * 正面 z=6.43394 / 绕 X -22.5° / 原点 [13.7, 0.67664, 5.13394]；
 * 背面 z=9.56606 / 绕 X +22.5° / 原点 [2.3, 0.67664, 10.86606]。
 * <p>
 * <b>版式（模型坐标，主格与伙伴格合并后共 24 模型像素宽 = 1.5 格）</b>：
 * <pre>
 *   x -12 …………………………………………………… -5.5 ……………………………… 12
 *   ┌──────────────────┬──────────────────────┐
 *   │  信息栏（6.5 宽）  │      视频（17.5 宽）    │  y 12.12664 上沿
 *   │  顶部白条 1.4 高   │                        │
 *   │  ┌──────────────┐ │                        │
 *   │  │  白框 1（5 高） │ │                        │
 *   │  ├──────────────┤ │                        │
 *   │  │  白框 2（5 高） │ │                        │
 *   │  └──────────────┘ │                        │
 *   │   底部红条 2 高    │  底部红条 1.5 高（字幕）  │  y 0.1 下沿
 *   └──────────────────┴──────────────────────┘
 * </pre>
 * 原来把整块画布按「视频 17.5 宽」算（219 像素），于是白底和文字全压在视频右端、
 * 真正的白框空着 —— 20261124 修复：画布按整屏 24 宽算，文字落进上表的两块白框和底部红条。
 */
public class RenderNcmPids implements BlockEntityRenderer<TileEntityNcmPids> {

    /** 每个屏幕像素对应的方块长度：屏幕只有 1.5 格宽，取 0.005 让字放得进白框。 */
    private static final float TEXT_SCALE = 0.005F;
    /** 一个屏幕像素 = 0.08 模型像素（16 模型像素 = 1 格）。 */
    private static final float MODEL_PER_PIXEL = TEXT_SCALE * 16.0F;

    private static final float ROT_Y = 0.67664F / 16.0F;

    private static final float FRONT_O_X = 13.7F / 16.0F;
    private static final float FRONT_O_Z = 5.13394F / 16.0F;
    private static final float BACK_O_X = 2.3F / 16.0F;
    private static final float BACK_O_Z = 10.86606F / 16.0F;
    private static final float SCREEN_TOP = 12.12664F / 16.0F;

    /** 屏面（视频贴图）所在的模型平面 z，与 pids_ncm / pids_ncm_partner 的屏面元素一致。 */
    private static final float SCREEN_Z_FRONT = 6.43394F / 16.0F;
    private static final float SCREEN_Z_BACK = 9.56606F / 16.0F;
    /** 视频下沿（上沿用 {@link #SCREEN_TOP}）。 */
    private static final float SCREEN_BOTTOM = 1.62664F / 16.0F;
    /** 视频贴图竖直方向只用到 0~15.875（模型 UV 单位就是 0~16）。 */
    private static final float VIDEO_V_BOTTOM = 15.875F;
    /**
     * 贴面外移量的下限。
     * <p>
     * 原来取 0.005 模型像素（≈0.3 毫米）——正好压在深度缓冲的量化边界上：绝大部分机器
     * （视角接近屏面法线、深度舍入恰好偏向叠层）能过，但换一台显卡 / 或者从站台下往上斜看
     * 背面那块倾斜 +22.5° 的屏（掠射角）时，同一平面上的叠层会被底模抢掉，表现为
     * 「一面正常、另一面只剩视频和白色 logo 亮」。用户 20261126 反馈的就是这个。
     * 提到 0.05 模型像素（≈3 毫米，屏幕高度的 0.4%）肉眼仍看不出悬浮，
     * 但深度差比量化误差高一个数量级，不会再随机被吃。
     */
    private static final float MIN_SURFACE_LIFT = 0.05F / 16.0F;
    /** 深度精度参考：近裁剪面 0.05、24 位深度。 */
    private static final double DEPTH_NEAR = 0.05D;
    private static final double DEPTH_STEPS = 16777216.0D;
    /** 22.5° 斜屏的正弦 / 余弦（两套屏面各绕 X 转 ±22.5°）。 */
    private static final float TILT_SIN = (float) Math.sin(Math.toRadians(22.5D));
    private static final float TILT_COS = (float) Math.cos(Math.toRadians(22.5D));

    /**
     * yRotation 只可能是 0 / 90 / 180 / 270（见 {@link #pidsYRotation}），
     * 三角函数直接查表。初始化表达式与原来逐位一致，只是不再每面屏每帧算 6 次。
     */
    private static final double[] Y_COS = new double[4];
    private static final double[] Y_SIN = new double[4];
    static {
        for (int i = 0; i < 4; i++) {
            double angle = Math.toRadians(i * 90.0D);
            Y_COS[i] = Math.cos(angle);
            Y_SIN[i] = Math.sin(angle);
        }
    }

    /**
     * 屏面剔除容差（格）：摄像机退到屏面背后 0.5 格以内仍然画。
     * <p>
     * 斜屏只有 1.5 格宽，严格按「平面正负侧」判会让玩家侧移半步就丢掉另一块屏
     * （用户 20261129：不要玩家走到一边就删掉另一半内容）。留出容差后，
     * 只有转到明显背面、那一面本来就看不到时才剔除。
     */
    private static final double FACE_CULL_MARGIN = 0.5D;
    /** 近处（4 格内）两面都画：走到屏幕边上也不丢内容，代价只有一两块屏的 quad。 */
    private static final double CLOSE_UP_SQR = 4.0D * 4.0D;

    /** 屏幕视频贴图：模型里的 #2 / #3，都是 300 帧动画。 */
    private static final ResourceLocation VIDEO_DT1 =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "block/pids_dt1");
    private static final ResourceLocation VIDEO_DT2 =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "block/pids_dt2");
    /**
     * 视频 / 发光层共用的「真全亮」叠层：信标光柱渲染类型（20261125 二次修复）。
     * <p>
     * 上一版只是把法线改成朝上，仍走实体管线：原版 {@code rendertype_entity_*} 着色器用
     * {@code minecraft_mix_light} 按法线算 0.4~1.0 的明暗系数，光影包更是直接拿法线做方向光，
     * 所以法线怎么写都躲不开「一面亮一面暗」。
     * <p>
     * 信标光柱着色器 {@code rendertype_beacon_beam} 只做「贴图 × 顶点色」，<b>不读光照贴图、
     * 不算法线方向光</b>；Oculus / OptiFine 也为 {@code beacon_beam} 单独提供了自发光 program，
     * 所以叠层在任何光影下都按贴图原色出图 —— 这才是真自发光。
     * <p>
     * 已按 1.20.1 字节码核实的三条硬约束：
     * <ul>
     *   <li>顶点格式是 {@code DefaultVertexFormat.BLOCK}，元素顺序
     *       Position → Color → UV0 → UV2 → Normal → Padding。缺 uv2 或 normal 会在
     *       {@code BufferBuilder.endVertex()} 抛 "Not filled all elements of the vertex"，
     *       整层直接不画（上一版没变化就是踩了这个）。</li>
     *   <li>第二个参数 true → 半透明混合 + <b>只写颜色不写深度</b>（不能传 false，
     *       那是无混合 + 写深度，视频的暗部会直接透出底模）。</li>
     *   <li>CompositeState 没覆盖 cullState，<b>默认开启背面剔除</b>；原来的
     *       {@code entityCutoutNoCull} 是 NO_CULL，所以背面屏的顶点顺序必须反过来。</li>
     * </ul>
     */
    private static final RenderType OVERLAY_LAYER =
            RenderType.beaconBeam(TextureAtlas.LOCATION_BLOCKS, true);


    /**
     * 整屏尺寸（模型像素）：主格 0..12 + 伙伴格 -12..0 = 24 宽；
     * 从视频上沿 12.12664 到底部红条下沿 0.1 = 12.03 高。
     * ★ 不能只按视频那 17.5 算，否则信息栏整体落在画布外、文字被挤到视频上。
     */
    private static final float SCREEN_WIDTH_MODEL = 24.0F;
    private static final float SCREEN_HEIGHT_MODEL = 12.03F;
    private static final int PX_W = Math.round(SCREEN_WIDTH_MODEL / MODEL_PER_PIXEL);
    private static final int PX_H = Math.round(SCREEN_HEIGHT_MODEL / MODEL_PER_PIXEL);

    /** 右侧信息栏（屏幕像素）：模型 x -12…-5.5（正背面都是靠右那一列）。 */
    private static final int PANEL_X0 = 219;
    private static final int PANEL_X1 = PX_W;
    /** 上 / 下两个白框：模型 y 12.1~7.1、7.1~2.1。 */
    private static final int BOX_TOP_Y0 = 1;
    private static final int BOX_TOP_Y1 = 63;
    private static final int BOX_BOTTOM_Y0 = BOX_TOP_Y1;
    private static final int BOX_BOTTOM_Y1 = 125;
    /** 信息栏底部红条（模型 y 2.1~0.1）：放日期时间。 */
    private static final int CLOCK_Y0 = BOX_BOTTOM_Y1;
    /** 视频下方的滚动字幕红条（模型 y 1.6~0.1），只铺到信息栏左沿为止。 */
    private static final int MARQUEE_Y0 = 132;
    private static final int MARQUEE_X1 = PANEL_X0;

    /**
     * 字色。整个屏面现在都是**满光照自发光**（{@link LightTexture#FULL_BRIGHT}），
     * 贴图原色是多少、字就用多少 —— 不再像旧版那样乘 0.8 去凑「底模受方向光」的明暗。
     * （旧版：底模受 0.8 方向光、字必须乘 0.8 才不显悬浮；现在两者都满亮，比例回到 1:1。）
     */
    private static final int COLOR_LABEL = 0xFF151515;
    private static final int COLOR_DARK_RED = 0xFF7A0A18;
    private static final int COLOR_PANEL_WHITE = 0xFFE6E6E6;

    /** 屏幕内部的静态贴图：白框 / 红条（pids_frame）、右上角 logo（pids_logo）。 */
    private static final ResourceLocation FRAME_TEX =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "block/pids_frame");
    private static final ResourceLocation LOGO_TEX =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "block/pids_logo");

    /**
     * 屏幕内部的静态发光元素表。每行：x0, x1, yTop, yBottom, z, u0, v0, u1, v1, 贴图（0=frame 1=logo）。
     * <p>
     * 单位全部是**模型像素**（16 = 1 格），坐标、z 照抄模型 json 里对应的白框 / 红条 / logo 元素。
     * ★ 必须用元素自己的几何：这些元素各自带旋转（绕 origin ±22.5°，origin y=1、z=5/11），
     * 渲染后与视频面**共面**；旧版用「屏幕像素 + renderSide 的 pose」近似 —— pose 的旋转原点
     * 和白框元素不同，顶点整个飞到方块外面（表现就是信息栏发黑、露出底模）。
     * <p>
     * x 负半轴的元素来自伙伴格模型（伙伴格是主格转 180°，局部 x 平移 −16 就是主格坐标）。
     * 顶部红条只到信息栏左沿（x 0~12 与 −5.5~0 两段，即屏幕 0~219）：信息栏顶部在模型里
     * 只有 logo + 细线框、**没有整条红条**，铺满宽会多出一截并压住「NC Metro」。
     * UV 单位是原贴图 0~16，与模型 json 的 uv 一致。
     */
    private static final float[][] GLOW_FRONT = {
            {0, 12, 12.1F, 13.6F, 6.3F, 0, 0, 1.2F, 1.75F, 0},
            {-5.5F, 0, 12.1F, 13.6F, 6.3F, 1.2F, 0, 1.75F, 1.75F, 0},
            {-11.9F, -5.6F, 12.1F, 13.5F, 6.3F, 0, 0, 16, 16, 1},
            // logo 四周那圈 0.1 像素宽的红边框（模型里是 3 个独立元素）：
            // 不补进来的话只有 logo 本体全亮，红边框走模型光照、比旁边的红条暗一截。
            {-5.6F, -5.5F, 12.1F, 13.6F, 6.3F, 1.75F, 0, 3.5F, 1.75F, 0},
            {-12.0F, -11.9F, 12.1F, 13.6F, 6.3F, 1.75F, 0, 3.5F, 1.75F, 0},
            {-11.9F, -5.6F, 13.5F, 13.6F, 6.3F, 1.75F, 0, 3.5F, 1.75F, 0},
            {-12, -5.5F, 7.1F, 12.1F, 6.3F, 0, 4, 16, 16, 0},
            {-12, -5.5F, 2.1F, 7.1F, 6.3F, 0, 4, 16, 16, 0},
            {-12, -5.5F, 0.1F, 2.1F, 6.3F, 1.75F, 0, 3.5F, 1.75F, 0},
            {0, 12, 0.1F, 1.6F, 6.3F, 0, 0, 1.2F, 1.75F, 0},
            {-5.5F, 0, 0.1F, 1.6F, 6.3F, 1.2F, 0, 1.75F, 1.75F, 0},
    };
    private static final float[][] GLOW_BACK = {
            {0, 5.5F, 12.1F, 13.6F, 9.7F, 1.2F, 0, 1.75F, 1.75F, 0},
            {-12, 0, 12.1F, 13.6F, 9.7F, 0, 0, 1.2F, 1.75F, 0},
            {5.6F, 11.9F, 12.1F, 13.5F, 9.7F, 0, 0, 16, 16, 1},
            // 同 GLOW_FRONT：logo 四周的红边框补齐，避免暗边
            {5.5F, 5.6F, 12.1F, 13.6F, 9.7F, 1.75F, 0, 3.5F, 1.75F, 0},
            {11.9F, 12.0F, 12.1F, 13.6F, 9.7F, 1.75F, 0, 3.5F, 1.75F, 0},
            {5.6F, 11.9F, 13.5F, 13.6F, 9.7F, 1.75F, 0, 3.5F, 1.75F, 0},
            {5.5F, 12, 7.1F, 12.1F, 9.7F, 0, 4, 16, 16, 0},
            {5.5F, 12, 2.1F, 7.1F, 9.7F, 0, 4, 16, 16, 0},
            {5.5F, 12, 0.1F, 2.1F, 9.7F, 1.75F, 0, 3.5F, 1.75F, 0},
            {0, 5.5F, 0.1F, 1.6F, 9.7F, 1.2F, 0, 1.75F, 1.75F, 0},
            {-12, 0, 0.1F, 1.6F, 9.7F, 0, 0, 1.2F, 1.75F, 0},
    };
    /** 两块屏面的元素旋转参数（绕 X 轴，x 不参与）：正面绕 (y=1, z=5) 转 −22.5°，背面绕 (y=1, z=11) 转 +22.5°。 */
    private static final float GLOW_FRONT_ORIGIN_Y = 1.0F;
    private static final float GLOW_FRONT_ORIGIN_Z = 5.0F;
    private static final float GLOW_FRONT_ANGLE = -22.5F;
    private static final float GLOW_BACK_ORIGIN_Y = 1.0F;
    private static final float GLOW_BACK_ORIGIN_Z = 11.0F;
    private static final float GLOW_BACK_ANGLE = 22.5F;

    /** 复用同一份矩阵：一面屏 14 行字、两面就是 28 次 {@code new Matrix4f}，每帧都建太浪费。 */
    private static final Matrix4f TEXT_MATRIX = new Matrix4f();

    /**
     * 动态文字字体：{@code assets/nanchangmetro/font/pids.json} 指向随模组打包的
     * {@code psd_sign.ttf}（和用户给的 {@code 3/ziti/noto-serif-cjk-tc-semibold.ttf} 是同一份文件），
     * 中英文都走这套矢量字库，不再用原版 8×8 像素字体。
     */
    private static final ResourceLocation PIDS_FONT_ID =
            ResourceLocation.fromNamespaceAndPath("nanchangmetro", "pids");
    /** FontManager 每次资源重载都会换一个新的 FontSet，比较实例就能自动跟着重建 Font。 */
    private static FontSet pidsFontSet;
    private static Font pidsFont;
    /** 是否已对 {@link #pidsFontSet} 做过字形检查（每帧调用时的快速路径）。 */
    private static boolean pidsFontChecked;
    /** 上一次检查的那个 FontSet 是否真的有字形（解析失败时只能用原版字体）。 */
    private static boolean pidsFontUsable;
    private static boolean pidsFontMissingLogged;

    /**
     * 文本宽度缓存（按内容，accessOrder LRU）。
     * <p>
     * 一面屏 11 行字，每帧都要拿字宽判断「放不放得下」；{@link Font#width(String)} 是 O(n)
     * 字符串遍历 + 每字一次字形查询。文本一秒才变一次（四条固定标签更是永远不变），
     * 按字符串内容缓存原始宽度，渲染时只乘一次 scale 即可。
     * 字体实例换了（资源重载/F3+T）时在 {@link #pidsFont()} 里整体作废。
     * <p>
     * 只在渲染线程访问，普通 LinkedHashMap 就够，不需要同步。
     */
    private static final int WIDTH_CACHE_MAX = 256;
    private static final Map<String, Float> WIDTH_CACHE = new LinkedHashMap<>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Float> eldest) {
            return size() > WIDTH_CACHE_MAX;
        }
    };

    /**
     * 取 PIDS 专用字体。字体资源缺失 / 解析失败时退回原版字体（文字至少还在）。
     * <p>
     * 用 {@code new Font(id -> set, false)} 包住 FontSet，而不是 {@code FontManager#createFont}：
     * 这样 {@link Font#width(String)} 和 {@link Font#drawInBatch(String, float, float, int, boolean,
     * org.joml.Matrix4f, MultiBufferSource, Font.DisplayMode, int, int)} 量宽 / 绘制都会走同一个
     * FontSet，不会出现「按原版字宽排版、却用新字体画」的错位。
     */
    private static Font pidsFont() {
        Minecraft minecraft = Minecraft.getInstance();
        FontSet set = minecraft.fontManager.fontSets.get(PIDS_FONT_ID);
        // 热路径：这个 BER 每帧都会调到这里，字形没变就直接返回上次的结果。
        // 旧版顺序是「先 getGlyphInfo('A') 再比实例」，于是每帧每块屏都白查一次字形表
        // （TTF 的 FontSet 还要算 advance），而字体只会在资源重载时变。
        if (pidsFontChecked && set == pidsFontSet) {
            return pidsFontUsable ? pidsFont : minecraft.font;
        }
        pidsFontChecked = true;
        pidsFontSet = set;
        // 字体定义存在但 ttf 解析失败时，FontSet 里一个字形都没有，getGlyphInfo('A') 会退回
        // SpecialGlyphs.MISSING。这里直接判掉，免得整屏字变成空白。
        pidsFontUsable = set != null && set.getGlyphInfo('A', false) != SpecialGlyphs.MISSING;
        // 字体换了（资源重载会重建 FontSet），按旧字形量出来的宽度全部作废。
        WIDTH_CACHE.clear();
        if (!pidsFontUsable) {
            pidsFont = null;
            if (!pidsFontMissingLogged) {
                pidsFontMissingLogged = true;
                NanchangMetro.LOGGER.warn("PIDS 字体 {} 未加载，动态文字暂时使用原版字体", PIDS_FONT_ID);
            }
            return minecraft.font;
        }
        pidsFont = new Font(id -> set, false);
        NanchangMetro.LOGGER.info("PIDS 动态文字字体 {} 已启用", PIDS_FONT_ID);
        return pidsFont;
    }

    /** 带缓存的字宽；返回未乘 scale 的原始宽度。 */
    private static float textWidth(Font font, String text) {
        Float cached = WIDTH_CACHE.get(text);
        if (cached != null) {
            return cached;
        }
        float width = font.width(text);
        // 日期 / 时间每秒钟都是新字符串，不封顶的话这张表会随会话时长无限增长。
        // 到上限整表清空即可：重算几十个宽度比留下几万个旧字符串便宜得多。
        if (WIDTH_CACHE.size() > 4096) {
            WIDTH_CACHE.clear();
        }
        WIDTH_CACHE.put(text, width);
        return width;
    }

    /** 滚动字幕排版缓存（见 {@link #rebuildMarquee}）：Display 每秒重建一次，所以一秒重算一次。 */
    private static String marqueeSource;
    private static float marqueeScale = -1.0F;
    private static String marqueeDoubled = "";
    private static float[] marqueeOffsets = new float[1];
    /** 可见片段缓存：起止字下标一秒才变一次，别每帧 substring 一个新字符串。 */
    private static int marqueeSliceStart = -1;
    private static int marqueeSliceEnd = -1;
    private static String marqueeSliceText = "";

    public RenderNcmPids(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TileEntityNcmPids tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();
        // 杆子不画屏幕内容；伙伴格由主格统一画整块屏，避免两边各画一半。
        if (state.getBlock() != ModRegistry.PIDS.get() || state.getValue(BlockNcmPids.MIRROR)) {
            return;
        }
        TileEntityNcmPids.Display display = tileEntity.display();
        int yRotation = pidsYRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        // 摄像机位置每帧也只取一次（两个面的可见性判断 + 外移量都要用），Vec3 只分配这一个。
        final Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();

        // PIDS 是两块 22.5° 斜屏拼成的「倒三角」，不是立方体：站在屏幕下方时两块屏面
        // 都朝向玩家，不能按「正面 / 背面」二选一。这里分别用两块屏面自己的外法线判断，
        // 视野外的屏面才剔除；两块都在视野内就一起画（远的那面由深度测试挡住）。
        // 近处（4 格内）一律两面都画：玩家贴着屏幕侧移到一边时，另一块屏必须还在，
        // 否则会出现「只剩半边内容」的观感（用户 20261129 明确要求，别把剔除做太严）。
        BlockPos pidsPos = tileEntity.getBlockPos();
        boolean closeUp = camera.distanceToSqr(pidsPos.getX() + 0.5D,
                pidsPos.getY() + 0.5D, pidsPos.getZ() + 0.5D) < CLOSE_UP_SQR;
        boolean frontVisible = closeUp || faceVisible(tileEntity, yRotation, false, camera);
        boolean backVisible = closeUp || faceVisible(tileEntity, yRotation, true, camera);
        if (!frontVisible && !backVisible) {
            return;
        }

        // 字体每帧只查一次表：原先 textFit / text 每行各查一次，一面 22 次、每屏 44 次
        // fontSets（ConcurrentHashMap）查找，全是重复工作。放在剔除之后，看不见的屏一次都不查。
        final Font font = pidsFont();

        Function<ResourceLocation, TextureAtlasSprite> atlas =
                Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        TextureAtlasSprite dt1 = atlas.apply(VIDEO_DT1);
        TextureAtlasSprite dt2 = atlas.apply(VIDEO_DT2);
        // 屏幕内部的静态贴图（白框 / 红条 / logo）：和视频、文字一样要满亮铺一层，
        // 否则它们跟着底模吃世界光照，夜里就只有视频那一块是亮的。
        TextureAtlasSprite frame = atlas.apply(FRAME_TEX);
        TextureAtlasSprite logo = atlas.apply(LOGO_TEX);

        // 贴面外移量：近处用 {@link #MIN_SURFACE_LIFT}（0.05 模型像素，肉眼贴合），
        // 远处按深度精度平方增大，防止 z-fighting；远处字本来就小，这点外移看不出来。
        float lift = surfaceLift(camera, tileEntity.getBlockPos());

        if (frontVisible) {
            renderVideo(poseStack, bufferSource, yRotation, false, dt1, dt2, lift);
            renderStaticGlow(poseStack, bufferSource, yRotation, frame, logo, false, lift);
            renderSide(poseStack, bufferSource, display, font, yRotation, false, lift);
        }
        if (backVisible) {
            renderVideo(poseStack, bufferSource, yRotation, true, dt1, dt2, lift);
            renderStaticGlow(poseStack, bufferSource, yRotation, frame, logo, true, lift);
            renderSide(poseStack, bufferSource, display, font, yRotation, true, lift);
        }
    }

    /**
     * 文字 / 视频叠层压到模型表面之外多少（方块长度）。
     * <p>
     * 近处用 {@link #MIN_SURFACE_LIFT}（0.05 模型像素 ≈ 3 毫米），文字看起来就是印在
     * PIDS 表面上的；远处深度精度按距离平方变差，再多让「刚刚压过一个深度单位」的距离，
     * 避免远距离 z-fighting。远处这点量对应的视角远小于 1 像素，不会重新出现悬浮感。
     */
    private static float surfaceLift(Vec3 camera, BlockPos pos) {
        // 直接用 distanceToSqr 算，省掉每帧一个 Vec3.atCenterOf 的分配。
        double sq = camera.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        double blocks = Math.min(Math.sqrt(sq), 256.0D);
        double byDepth = 2.0D * blocks * blocks / (DEPTH_NEAR * DEPTH_STEPS);
        return (float) Math.max(MIN_SURFACE_LIFT, byDepth);
    }

    /** 方块状态里的 y 旋转：PIDS 模型在 facing 的基础上额外转了 90°（和 blockstates json 一致）。 */
    private static int pidsYRotation(Direction facing) {
        int turns = switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
        return ((turns + 1) & 3) * 90;
    }

    /**
     * 这一面屏是否朝向摄像机。
     * <p>
     * 把摄像机位置逆变换回「屏面还没绕 X 立起来」的模型坐标，再看它在屏面平面的哪一侧：
     * 正面屏的外法线是模型 -Z，背面屏是 +Z。两块斜屏各自判断，所以站在下方时两面都为真。
     */
    private static boolean faceVisible(TileEntityNcmPids tileEntity, int yRotation, boolean back, Vec3 camera) {
        if (Minecraft.getInstance().level == null) {
            return true;
        }
        BlockPos pos = tileEntity.getBlockPos();
        double dx = camera.x - pos.getX() - 0.5D;
        double dy = camera.y - pos.getY();
        double dz = camera.z - pos.getZ() - 0.5D;

        // 逆掉方块自身的 y 旋转（渲染时绕方块中心转 -yRotation），回到方块局部坐标。
        int quadrant = (yRotation / 90) & 3;
        double cos = Y_COS[quadrant];
        double sin = Y_SIN[quadrant];
        double localZ = 0.5D + (-dx * sin + dz * cos);

        // 再逆掉屏面绕 X 的 ±22.5° 旋转，回到屏面立起来之前的平面坐标。
        // 比较时留 {@link #FACE_CULL_MARGIN} 的余量：只有明显转到背面才剔除。
        double relativeY = dy - ROT_Y;
        if (back) {
            double relativeZ = localZ - BACK_O_Z;
            double z = BACK_O_Z - relativeY * TILT_SIN + relativeZ * TILT_COS;
            return z > SCREEN_Z_BACK - FACE_CULL_MARGIN;
        }
        double relativeZ = localZ - FRONT_O_Z;
        double z = FRONT_O_Z + relativeY * TILT_SIN + relativeZ * TILT_COS;
        return z < SCREEN_Z_FRONT + FACE_CULL_MARGIN;
    }

    /**
     * 屏幕视频区域的全亮叠层。
     * <p>
     * 几何和 pids_ncm / pids_ncm_partner 里的屏面元素一一对应：正面视频区模型 x -5.5…12，
     * 背面 x -12…5.5，纵向 1.62664…12.12664；dt2 只占两端的窄条。
     * 用方块贴图集里的动画精灵绘制，帧由原版贴图动画系统推进，所以和底模播放同一帧。
     */
    private static void renderVideo(PoseStack poseStack, MultiBufferSource bufferSource,
                                    int yRotation, boolean back,
                                    TextureAtlasSprite dt1, TextureAtlasSprite dt2, float lift) {
        poseStack.pushPose();
        if (yRotation != 0) {
            poseStack.translate(0.5D, 0.0D, 0.5D);
            poseStack.mulPose(Axis.YP.rotationDegrees(-yRotation));
            poseStack.translate(-0.5D, 0.0D, -0.5D);
        }

        float z;
        if (back) {
            poseStack.translate(BACK_O_X, ROT_Y, BACK_O_Z);
            poseStack.mulPose(Axis.XP.rotationDegrees(22.5F));
            poseStack.translate(-BACK_O_X, -ROT_Y, -BACK_O_Z);
            z = SCREEN_Z_BACK + lift;
        } else {
            poseStack.translate(FRONT_O_X, ROT_Y, FRONT_O_Z);
            poseStack.mulPose(Axis.XP.rotationDegrees(-22.5F));
            poseStack.translate(-FRONT_O_X, -ROT_Y, -FRONT_O_Z);
            z = SCREEN_Z_FRONT - lift;
        }

        PoseStack.Pose pose = poseStack.last();
        // 同一面 6 个 quad 共用同一个 buffer，每面只查一次。
        // 信标光柱着色器不读光照贴图、不做方向光 —— 见 OVERLAY_LAYER 的说明。
        final VertexConsumer consumer = bufferSource.getBuffer(OVERLAY_LAYER);

        if (back) {
            // 背面是 south 面：u 随模型 x 增大。
            videoQuad(pose, consumer, z, -12.0F / 16.0F, -2.15F / 16.0F, dt1, 0.0F, 16.0F, false, true);
            videoQuad(pose, consumer, z, -2.15F / 16.0F, 0.0F, dt2, 0.0F, 3.372549019608F, false, true);
            videoQuad(pose, consumer, z, 0.0F, 5.5F / 16.0F, dt2, 3.372549019608F, 12.0F, false, true);
        } else {
            // 正面是 north 面：模型里 u 随 x 减小（原版 north 面的 UV 约定），必须反过来。
            videoQuad(pose, consumer, z, -5.5F / 16.0F, 0.0F, dt2, 3.372549019608F, 12.0F, true, false);
            videoQuad(pose, consumer, z, 0.0F, 2.15F / 16.0F, dt2, 0.0F, 3.372549019608F, true, false);
            videoQuad(pose, consumer, z, 2.15F / 16.0F, 12.0F / 16.0F, dt1, 0.0F, 16.0F, true, false);
        }
        poseStack.popPose();
    }

    /**
     * 按 OVERLAY_LAYER 的 BLOCK 格式写一个顶点：顺序必须是 Position → Color → UV0 → UV2 → Normal，
     * 少了 UV2 / Normal 会在 {@code endVertex()} 抛异常；Padding 由 {@code VertexFormat} 自动补。
     */
    private static void overlayVertex(VertexConsumer consumer, Matrix4f matrix,
                                      float x, float y, float z, float u, float v,
                                      float nx, float ny, float nz) {
        consumer.addVertex(matrix, x, y, z).setColor(255, 255, 255, 255).setUv(u, v)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(nx, ny, nz);
    }

    private static void videoQuad(PoseStack.Pose pose, VertexConsumer consumer, float z,
                                  float x0, float x1, TextureAtlasSprite sprite,
                                  float uFrom, float uTo, boolean flipU, boolean back) {
        // x0 / x1 是模型坐标；north 面的贴图 u 与模型 x 反向，south 面同向。
        float uLeft = flipU ? uTo : uFrom;
        float uRight = flipU ? uFrom : uTo;
        // ★ UV 单位（20261129 修复「屏幕碎成小方块」）：本环境 MC 1.20.4 的
        // TextureAtlasSprite#getU / #getV 字节码是 u0 + (u1-u0)*u —— **只收归一化 0~1**，
        // 没有旧版 1.20.1 的 ÷16 语义（getUOffset 才是反函数）。模型像素 UV（0~16）
        // 必须先除以 16；直接传 0~16 会把采样范围放大 16 倍铺满整张图集，
        // 表现就是屏幕视频区域碎成全图集的小方块。
        float u0 = sprite.getU(uLeft / 16.0F);
        float u1 = sprite.getU(uRight / 16.0F);
        float v0 = sprite.getV(0.0F);
        float v1 = sprite.getV(VIDEO_V_BOTTOM / 16.0F);

        Matrix4f matrix = pose.pose();
        // 屏面法线：正面朝 -Z、背面朝 +Z（着色器不用，但 BLOCK 格式必须有这个元素）。
        float nz = back ? 1.0F : -1.0F;
        if (back) {
            // 背面朝观察者（+Z），信标光柱渲染类型开背面剔除：必须逆序，否则整片被剔掉。
            overlayVertex(consumer, matrix, x0, SCREEN_BOTTOM, z, u0, v1, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x1, SCREEN_BOTTOM, z, u1, v1, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x1, SCREEN_TOP, z, u1, v0, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x0, SCREEN_TOP, z, u0, v0, 0.0F, 0.0F, nz);
        } else {
            overlayVertex(consumer, matrix, x0, SCREEN_TOP, z, u0, v0, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x1, SCREEN_TOP, z, u1, v0, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x1, SCREEN_BOTTOM, z, u1, v1, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, x0, SCREEN_BOTTOM, z, u0, v1, 0.0F, 0.0F, nz);
        }
    }

    private static void renderSide(PoseStack poseStack, MultiBufferSource bufferSource,
                                   TileEntityNcmPids.Display display, Font font,
                                   int yRotation, boolean back, float lift) {
        poseStack.pushPose();

        // 和 blockstate 的 "y" 完全同一套：绕方块中心转 -yRotation。
        if (yRotation != 0) {
            poseStack.translate(0.5D, 0.0D, 0.5D);
            poseStack.mulPose(Axis.YP.rotationDegrees(-yRotation));
            poseStack.translate(-0.5D, 0.0D, -0.5D);
        }

        if (back) {
            poseStack.translate(BACK_O_X, ROT_Y, BACK_O_Z);
            poseStack.mulPose(Axis.XP.rotationDegrees(22.5F));
            poseStack.translate(-BACK_O_X, -ROT_Y, -BACK_O_Z);
            // 背面：观察者在 +Z，左端是模型 x=-12。
            // 文字平面贴在真实屏面上：白框/红条元素绕它们自己的原点 [2,1,11] 转 22.5° 后，
            // 与视频面（z=9.56606 绕屏幕原点）精确共面。不能写模型 json 里的 9.7 ——
            // 那是绕框原点的坐标，绕屏幕原点放 9.7 会整体外浮 0.134 模型像素，
            // 在细红条边缘就能看出文字悬浮（大白框留白多看不出来）。
            poseStack.translate(-12.0F / 16.0F, SCREEN_TOP, SCREEN_Z_BACK + lift);
            poseStack.scale(TEXT_SCALE, -TEXT_SCALE, TEXT_SCALE);
        } else {
            poseStack.translate(FRONT_O_X, ROT_Y, FRONT_O_Z);
            poseStack.mulPose(Axis.XP.rotationDegrees(-22.5F));
            poseStack.translate(-FRONT_O_X, -ROT_Y, -FRONT_O_Z);
            // 正面：观察者在 -Z，左端是模型 x=12。同上，贴真实屏面 6.43394 而不是 6.3。
            poseStack.translate(12.0F / 16.0F, SCREEN_TOP, SCREEN_Z_FRONT - lift);
            poseStack.scale(-TEXT_SCALE, -TEXT_SCALE, TEXT_SCALE);
        }

        drawLayout(poseStack, bufferSource, display, font, back, lift);
        poseStack.popPose();
    }

    /**
     * 只写字：白框、红条、框线、logo 都是模型贴图自带的，
     * 静态发光层已由 {@link #renderStaticGlow} 单独铺过，这里不动底模。
     */
    private static void drawLayout(PoseStack poseStack, MultiBufferSource bufferSource,
                                   TileEntityNcmPids.Display display, Font font,
                                   boolean back, float lift) {
        PoseStack.Pose pose = poseStack.last();
        // 文字再沿屏面法线外浮：和视频层/发光层同一套 lift，但多加 0.05 像素，
        // 避免和发光层同深度时（离散化）被挡。pose 是屏幕像素系，lift 要除以 TEXT_SCALE。
        float textZ = back ? (lift / TEXT_SCALE + 0.05F) : -(lift / TEXT_SCALE + 0.05F);

        // 白框内边距：框线本身只有 1/64 宽（0.1 模型像素 ≈ 1.3 屏幕像素），留 4 像素就够。
        int innerX = PANEL_X0 + 4;
        int innerW = PANEL_X1 - PANEL_X0 - 8;

        // ---- 上白框：本次列车（MTR 界面里勾了「隐藏班次」就整块不画） ----
        if (!display.hideThis) {
            textFit(pose, bufferSource, font, "本次列车终点站", innerX, BOX_TOP_Y0 + 5, innerW, 0.85F, COLOR_LABEL, textZ);
            textFit(pose, bufferSource, font, display.thisDestination, innerX, BOX_TOP_Y0 + 14, innerW, 1.20F, COLOR_DARK_RED, textZ);
            textFit(pose, bufferSource, font, "本次列车倒计时", innerX, BOX_TOP_Y0 + 38, innerW, 0.72F, COLOR_LABEL, textZ);
            textFit(pose, bufferSource, font, display.thisCountdown, innerX, BOX_TOP_Y0 + 47, innerW, 1.40F, COLOR_DARK_RED, textZ);
        }

        // ---- 下白框：下次列车 ----
        if (!display.hideNext) {
            textFit(pose, bufferSource, font, "下次列车终点站", innerX, BOX_BOTTOM_Y0 + 5, innerW, 0.85F, COLOR_LABEL, textZ);
            textFit(pose, bufferSource, font, display.nextDestination, innerX, BOX_BOTTOM_Y0 + 14, innerW, 1.10F, COLOR_DARK_RED, textZ);
            textFit(pose, bufferSource, font, "下次列车倒计时", innerX, BOX_BOTTOM_Y0 + 37, innerW, 0.72F, COLOR_LABEL, textZ);
            textFit(pose, bufferSource, font, display.nextCountdown, innerX, BOX_BOTTOM_Y0 + 45, innerW, 1.25F, COLOR_DARK_RED, textZ);
        }

        // ---- 信息栏底部红条：日期 + 时间（白字，两行一起在红条里居中） ----
        int clockH = PX_H - CLOCK_Y0;
        int dateY = CLOCK_Y0 + Math.max(2, (clockH - 17) / 2);
        textCentered(pose, bufferSource, font, display.date, PANEL_X0, PANEL_X1,
                dateY, 0.60F, COLOR_PANEL_WHITE, textZ);
        textCentered(pose, bufferSource, font, display.time, PANEL_X0, PANEL_X1,
                dateY + 8, 0.95F, COLOR_PANEL_WHITE, textZ);

        // ---- 视频下方的滚动字幕红条（垂直居中，连续平移） ----
        drawMarquee(pose, bufferSource, font, display.marquee,
                MARQUEE_Y0 + (PX_H - MARQUEE_Y0 - 9.0F) * 0.5F, 1.00F, COLOR_PANEL_WHITE, textZ);
    }

    /**
     * 底部滚动字幕：<b>连续平移</b>，从右往左滚。
     * <p>
     * 速度仍是「1 秒 1 个字」，但换算成像素/秒（= 全文平均字宽）后按毫秒连续插值，
     * 所以文字是平滑滑动的；每个字的位置都在字宽累计表里，逐帧只取当前落在窗口内的那一段。
     * 左 / 右两种越界一律<b>不画</b>（不越过屏幕边缘往外画），字到边就整字消失 / 出现。
     * 文本按「原文 + 原文」铺两遍，滑到尾巴时正好接上开头，不会出现空档。
     * <p>
     * 正面 / 背面共用这一段：两面的像素坐标都已经换算成「观察者视角的 x 向右」，
     * 所以同一次向左平移在左右两面看起来都是从右往左。
     */
    private static void drawMarquee(PoseStack.Pose pose, MultiBufferSource bufferSource, Font font, String text,
                                    float y, float scale, int color, float z) {
        if (text == null || text.isEmpty()) {
            return;
        }
        // 按内容比较（不是引用）：每台 PIDS 各自每秒 new 一个同内容的 String，
        // 用 != 会每帧判定「变了」而反复重算字宽表。
        if (marqueeSource == null || scale != marqueeScale || !text.equals(marqueeSource)) {
            rebuildMarquee(font, text, scale);
        }
        int length = text.length();
        float cycle = marqueeOffsets[length];
        if (cycle <= 1.0E-4F) {
            return;
        }

        // 一秒一个字：平均字宽 × 已过秒数（毫秒级连续，取模回到一轮开头）
        double perChar = cycle / length;
        double shift = (Util.getMillis() % (length * 1000L)) / 1000.0 * perChar;

        // 从右往左：整串文字随时间向左平移，基准 = -shift。
        // 文本铺了两遍，shift 走完一轮（cycle）时第二份正好接上第一份，回绕无跳变。
        float base = -(float) shift;
        float right = MARQUEE_X1 - 4.0F;

        // 第一个左边已经进入窗口的字：左边被裁掉的字直接不画
        int start = 0;
        while (start < marqueeOffsets.length - 1 && marqueeOffsets[start] + base < 0.0F) {
            start++;
        }

        // end 是「不含」的下标：只有右边缘也进得来才算这个字，
        // 否则最后一个字会探出窗口一个字宽、压到右边信息栏上。
        int end = start;
        while (end < marqueeOffsets.length - 1 && marqueeOffsets[end + 1] + base <= right) {
            end++;
        }
        if (end <= start) {
            return;
        }

        // 起止字下标一秒才变一次：同一段片段直接复用，别每帧 substring 一个新字符串
        if (start != marqueeSliceStart || end != marqueeSliceEnd) {
            marqueeSliceStart = start;
            marqueeSliceEnd = end;
            marqueeSliceText = marqueeDoubled.substring(start, end);
        }
        text(pose, bufferSource, font, marqueeSliceText, marqueeOffsets[start] + base,
                y, scale, color, z);
    }

    /** 字幕排版缓存：文字变了（Display 每秒重建一次）才重算字宽累计表。 */
    private static void rebuildMarquee(Font font, String text, float scale) {
        int length = text.length();
        marqueeSource = text;
        marqueeScale = scale;
        marqueeDoubled = text + text;
        marqueeSliceStart = -1;
        marqueeSliceEnd = -1;
        marqueeOffsets = new float[length * 2 + 1];
        float x = 0.0F;
        for (int i = 0; i < length * 2; i++) {
            marqueeOffsets[i] = x;
            // 走同一份宽度缓存：同一句话里重复字很多，字宽表一秒才重建一次。
            x += textWidth(font, marqueeDoubled.substring(i, i + 1)) * scale;
        }
        marqueeOffsets[length * 2] = x;
    }

    /**
     * 屏幕内部的静态发光层：白框 / 红条 / logo 按模型元素的真实几何（含各自的 ±22.5° 旋转）
     * 用满光照再画一遍。元素渲染后与视频面共面，外浮量与视频层同为 {@code lift}，
     * 所以任何距离都不会被底模挡住、也不会悬浮。
     * <p>
     * 只覆盖屏面内部；外壳（金属框）仍由底模按世界光照渲染。
     */
    private static void renderStaticGlow(PoseStack poseStack, MultiBufferSource bufferSource,
                                         int yRotation, TextureAtlasSprite frame, TextureAtlasSprite logo,
                                         boolean back, float lift) {
        poseStack.pushPose();
        // 只做 blockstate 的 y 旋转：元素坐标在下面已经自带屏面的 ±22.5° 旋转，
        // 不能再套 renderSide 那个斜面 pose（两者旋转原点不同，叠加后位置全错）。
        if (yRotation != 0) {
            poseStack.translate(0.5D, 0.0D, 0.5D);
            poseStack.mulPose(Axis.YP.rotationDegrees(-yRotation));
            poseStack.translate(-0.5D, 0.0D, -0.5D);
        }
        PoseStack.Pose pose = poseStack.last();
        final Matrix4f matrix = pose.pose();
        final VertexConsumer consumer = bufferSource.getBuffer(OVERLAY_LAYER);

        float[][] elements = back ? GLOW_BACK : GLOW_FRONT;
        float originY = back ? GLOW_BACK_ORIGIN_Y : GLOW_FRONT_ORIGIN_Y;
        float originZ = back ? GLOW_BACK_ORIGIN_Z : GLOW_FRONT_ORIGIN_Z;
        float angle = back ? GLOW_BACK_ANGLE : GLOW_FRONT_ANGLE;
        // 旋转角是一面屏固定的 ±22.5°：sin / cos 每次调用只算一遍。
        // 旧版 rotAroundX / rotZAroundX 每次调用都自己算 toRadians + sin + cos，
        // 一面屏 8 个元素 × 4 个角 × 2 次 = 每帧 64 次三角函数，全是同一个角度。
        float rad = (float) Math.toRadians(angle);
        float sin = (float) Math.sin(rad);
        float cos = (float) Math.cos(rad);
        // 外浮方向沿屏面法线：等价于把元素旋转前的 z 加/减 lift。
        // ★ lift 是格单位，元素坐标是模型像素（16 像素 = 1 格），必须 ×16 再相加。
        float zLift = back ? (lift * 16.0F) : -(lift * 16.0F);
        for (float[] e : elements) {
            drawGlowElement(consumer, matrix, e, originY, originZ, sin, cos, zLift, back, frame, logo);
        }
        poseStack.popPose();
    }

    /** 画一个发光元素：四角先沿 z 外浮 {@code zLift}，再按元素自身的旋转（绕 X）变换到模型空间。 */
    private static void drawGlowElement(VertexConsumer consumer, Matrix4f matrix,
                                        float[] e, float originY, float originZ, float sin, float cos,
                                        float zLift, boolean back,
                                        TextureAtlasSprite frame, TextureAtlasSprite logo) {
        float x0 = e[0], x1 = e[1];
        float yTop = e[2], yBottom = e[3];
        float z = e[4] + zLift;
        TextureAtlasSprite sprite = e[9] == 0 ? frame : logo;
        // 四角先外浮（z 已加 zLift）再绕 X 旋转（不动 x）：(y, z) 绕 (originY, originZ) 转。
        // 两个角的 dz 相同，只算一次；sin / cos 由调用方按屏面算好传进来。
        float dz = z - originZ;
        float dyTop = yTop - originY;
        float dyBot = yBottom - originY;
        float yTopR = originY + dyTop * cos - dz * sin;
        float zTopR = originZ + dyTop * sin + dz * cos;
        float yBotR = originY + dyBot * cos - dz * sin;
        float zBotR = originZ + dyBot * sin + dz * cos;
        // ★ 同 videoQuad：本环境 getU/getV 只收 0~1，模型像素 UV（0~16）先除以 16
        float u0 = sprite.getU(e[5] / 16.0F);
        float u1 = sprite.getU(e[7] / 16.0F);
        // ★ v 轴方向（20261125 四次修复）：原版模型的 UV 里 v 与 y 反向（north/south 面 v = 16 - y），
        // 而这两张元素表把 e[6]（较小的 v）配给了较小的 y。照抄就会把贴图上下颠倒 ——
        // 白框是对称的看不出来，右上角 logo 的「NC Metro」一眼就反了。
        // 按几何方向取：较小 y 用 e[8] 的 v，较大 y 用 e[6] 的 v。
        float vLo = sprite.getV(e[8] / 16.0F);
        float vHi = sprite.getV(e[6] / 16.0F);
        // north 面的 u 与模型 x 反向（同 videoQuad）；south 同向。
        float uLeft = back ? u0 : u1;
        float uRight = back ? u1 : u0;
        // 信标光柱着色器只做「贴图 × 顶点色」：不做方向光，贴图原色直出（真全亮）。
        // ★ 绕序（20261125 三次修复）：这些元素的 e[2] 是**较小的 y**（下沿）、e[3] 是较大的 y（上沿），
        // 和 videoQuad 的「上沿 y 大」正好相反，所以同一个顶点顺序算出的法线方向也跟着反：
        //   顺序 (x0,e2)→(x1,e2)→(x1,e3) 的法线朝 +Z → 只有背面（观察者在 +Z）可见。
        // 上一版按视频层的习惯给正面用了这个顺序，结果正背面两块全被背面剔除，
        // 表现就是「只有视频和字亮、白框/红条/logo 整层消失」。正面必须逆序。
        final float nz = back ? 1.0F : -1.0F;
        final float ax = x0 / 16.0F, bx = x1 / 16.0F;
        final float yLo = yTopR / 16.0F;   // e[2]，较小的 y
        final float yHi = yBotR / 16.0F;   // e[3]，较大的 y
        final float zLo = zTopR / 16.0F;
        final float zHi = zBotR / 16.0F;
        if (back) {
            // 背面（观察者在 +Z）：正序。
            overlayVertex(consumer, matrix, ax, yLo, zLo, uLeft, vLo, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, bx, yLo, zLo, uRight, vLo, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, bx, yHi, zHi, uRight, vHi, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, ax, yHi, zHi, uLeft, vHi, 0.0F, 0.0F, nz);
        } else {
            // 正面（观察者在 -Z）：必须逆序，否则整片被背面剔除。
            overlayVertex(consumer, matrix, ax, yHi, zHi, uLeft, vHi, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, bx, yHi, zHi, uRight, vHi, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, bx, yLo, zLo, uRight, vLo, 0.0F, 0.0F, nz);
            overlayVertex(consumer, matrix, ax, yLo, zLo, uLeft, vLo, 0.0F, 0.0F, nz);
        }
    }

    private static void textFit(PoseStack.Pose pose, MultiBufferSource bufferSource, Font font, String text,
                                float x, float y, float maxWidth, float scale, int color, float z) {
        if (text == null || text.isEmpty()) {
            return;
        }
        float width = textWidth(font, text) * scale;
        if (width > maxWidth && width > 0.0F) {
            scale *= maxWidth / width;
        }
        text(pose, bufferSource, font, text, x, y, scale, color, z);
    }

    /** 在 [x0, x1] 之间水平居中（日期时间用，红条中间好看）。 */
    private static void textCentered(PoseStack.Pose pose, MultiBufferSource bufferSource, Font font, String text,
                                     float x0, float x1, float y, float scale, int color, float z) {
        if (text == null || text.isEmpty()) {
            return;
        }
        float width = textWidth(font, text) * scale;
        float maxWidth = x1 - x0 - 6.0F;
        if (width > maxWidth && width > 0.0F) {
            scale *= maxWidth / width;
            width = maxWidth;
        }
        text(pose, bufferSource, font, text, x0 + (x1 - x0) * 0.5F - width * 0.5F, y, scale, color, z);
    }

    /**
     * 文字一律用 {@link LightTexture#FULL_BRIGHT}：整块屏面（白框 / 红条 / 视频 / 字）都自发光，
     * 白天夜里亮度一致，不再需要旧版那套「字色乘 0.8 去凑底模方向光」的补偿。
     */
    private static void text(PoseStack.Pose pose, MultiBufferSource bufferSource, Font font, String text,
                             float x, float y, float scale, int color, float z) {
        if (text == null || text.isEmpty()) {
            return;
        }
        TEXT_MATRIX.set(pose.pose());
        TEXT_MATRIX.translate(x, y, z);
        TEXT_MATRIX.scale(scale, scale, 1.0F);
        font.drawInBatch(text, 0.0F, 0.0F, color, false, TEXT_MATRIX,
                bufferSource, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }

    /**
     * 渲染距离（格）。
     * <p>
     * 屏幕只有 1.5 格宽、信息栏只占 6.5 模型像素（81 屏幕像素），64 格外那几行字不到 1 像素高，
     * 画出来也看不见；原来 128 等于「只要区块在视野里就全画」，远处屏纯白烧。
     * 视频动画和字一起跟着这个距离剔除。
     */
    @Override
    public int getViewDistance() {
        return 64;
    }
}
