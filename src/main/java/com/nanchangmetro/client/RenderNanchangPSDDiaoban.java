package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNanchangPSDDiaoban;
import com.nanchangmetro.block.BlockNanchangPSDDiaobanLight;
import com.nanchangmetro.block.TileEntityNanchangPSDDiaoban;
import com.nanchangmetro.block.TileEntityNanchangPSDDoor;
import com.nanchangmetro.compat.ClientData;
import com.nanchangmetro.compat.Mtr;
import com.nanchangmetro.compat.RailwayData;
import com.nanchangmetro.compat.RouteMapGenerator;
import com.nanchangmetro.compat.Station;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30C;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 吊板的方块实体渲染器，一个渲染器画两样（同一个 BlockEntityType 只能注册一个渲染器）：
 * <ul>
 *   <li><b>当前站名牌</b>：用随模组打包的固定字体（见 {@link PsdSignFont}）在后台线程
 *       烘「中文 / 英文」两行字，字体加载失败时才回退到 MTR 的
 *       {@link RouteMapGenerator#generateStationName(String, float)}；再在像素空间补回
 *       中间的横分隔线、整体放大 20%、把「中英文 + 直线」的组合中心对齐下吊板牌面
 *       （见 {@code composeStationSign}）。**只画站名，不画线路圈/线路色块**。
 *       <p><b>2026-11-10 抗像素化修复：</b>以前即便用了矢量字库，也因为「关抗锯齿 →
 *       16px 小字号 → alpha 二值化 → 64px 画布被 NEAREST 放大」四道削砍，出来仍是像素字。
 *       现在画布尺寸直接跟随 MTR 的动态纹理分辨率（{@link PsdSignFont#canvasHeight()}，
 *       默认分辨率 2 → 256px），再叠 AWT 抗锯齿 + 全程保留灰阶 alpha + 双线性放大 +
 *       GPU 线性过滤，字体才真的显示为平滑字形。
 *       <p><b>2026-11-11 颗粒感根因：</b>贴图上的过滤其实一直被覆盖 ——
 *       {@code entityCutoutNoCull} 的 {@code TextureStateShard} 固定 (blur=false,
 *       mipmap=false)，每次绑定都把 {@code setFilter} 改回 {@code GL_NEAREST}。
 *       牌面只有 6/16 格高、贴图却有 256 像素，站台上几乎永远在「缩小」采样，
 *       NEAREST 缩小就是颗粒/闪烁。现在站名牌走专用 RenderType
 *       （{@link #createSignRenderType}：线性 + mipmap + 半透明混合）、贴图生成完整 mip 链；
 *       近处线性放大、远处按 alpha 覆盖率柔和变细。**不能再用 cutout**：mipmap 平均后的
 *       alpha 会被 {@code a<0.1 discard} 重新二值化成整块纯黑，导致「越远字越粗」。</li>
 *   <li><b>自发光指示灯</b>：灯面从吊板模型里拆出来，挂在只提供模型的方块
 *       {@link BlockNanchangPSDDiaobanLight} 上，用全亮光照（0xF0F000）画，不受环境光影响。</li>
 * </ul>
 * 数据全部来自 MTR：{@code RailwayData.getClosePlatformId} 找站台 →
 * {@code RailwayData.getStation} 用吊板位置取所在车站 → 站名（原始双语名 {@code 中文|English}，
 * 由 {@link PsdSignFont} 按 {@code |} 拆成中文行 / 英文行，固定字体不随资源包漂移）。
 * 显示**当前站**，不是目的地。
 * <p>
 * <b>颜色根因（2026-11-07 第五轮，用 {@code OverlayTexture} 反汇编 + 截图像素实测钉死）：</b>
 * 前三轮改贴图 / 顶点色 / shaderColor 全部打偏。真正的原因只是
 * {@code quad()} 里写了 {@code .overlayCoords(0, 0)}。
 * <p>
 * 1.20.1 的 {@code OverlayTexture} 是一张 16×16 动态贴图，构造函数把
 * <b>{@code v < 8} 的整片区域</b>写成 {@code 0xB20000FF}（ABGR：
 * R=255, G=0, B=0, A=178）—— 即「受伤红色闪烁」overlay，alpha≈0.698；
 * 只有 {@code v >= 8} 的白色行才是「无 overlay」，
 * 官方常量 {@code OverlayTexture.NO_OVERLAY = pack(0, 10)}（{@code NO_WHITE_U=0},
 * {@code WHITE_OVERLAY_V=10}）。
 * <p>
 * {@code rendertype_entity_cutout_no_cull.fsh} 里有一句加法混合：
 * {@code color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a)}。
 * 采样到 (0,0) 那片红色后，所有像素都被混入固定红色：
 * <ul>
 *   <li>黑字 {@code (0,0,0)} → {@code (0.302,0,0)} = <b>(77,0,0)</b>，
 *       实测截图 {@code (76,0,0)} —— 这就是「字偏红」；</li>
 *   <li>白底 {@code (1,1,1)} → {@code (1,0.698,0.698)}，再乘光照 ≈
 *       <b>(205,129,129)</b> —— 这就是「长方形红色方框」。</li>
 * </ul>
 * 因为偏置与贴图内容无关，所以前三轮无论怎么烘贴图，字都稳定是暗红色；
 * 而 MTR 自己的牌走的是正确的 {@code NO_OVERLAY}，同帧仍是纯黑字。
 * 这也解释了为什么只有我们这张 quad 偏红、灯和吊板模型都正常
 * （{@code renderLight} 用的是 BER 传进来的 {@code packedOverlay}）。
 * <p>
 * <b>修复：</b>overlay 坐标改用 {@code OverlayTexture.NO_OVERLAY} 拆出的 (u=0, v=10)，
 * 该像素是纯白且 alpha=255，{@code mix(白, src, 1.0) = src}，颜色链路完全不受影响。
 * 同时贴图回归「纯黑字 + 全透明底」（阈值 8 只用于判定墨迹范围，不再用来二值化）：
 * 牌面的浅灰白底本来就由吊板模型贴图提供，不需要自绘白底，也就不会再有红框。
 * 顶点色仍用显式分量 {@code .color(255,255,255,255)}，绕开 {@code color(int)} 打包语义。
 */
public class RenderNanchangPSDDiaoban implements BlockEntityRenderer<TileEntityNanchangPSDDiaoban> {

    /** 招牌面贴在前脸（模型局部 z=6）外 0.02，避免和面板打架。 */
    static final float SIGN_Z = 6.02F / 16.0F;

    /**
     * overlay 坐标必须用 {@link OverlayTexture#NO_OVERLAY}（= {@code pack(0, 10)}，
     * 白色行且 alpha=255，{@code mix(白, src, 1)} = src，不改变颜色）。
     * <b>绝不能写 (0, 0)</b>：{@code OverlayTexture} 的 {@code v < 8} 整片是
     * {@code 0xB20000FF} 的受伤红色 overlay，会把黑字染成暗红、白底染成砖红。
     */
    private static final int OVERLAY_U = OverlayTexture.NO_OVERLAY & 0xFFFF;
    private static final int OVERLAY_V = (OverlayTexture.NO_OVERLAY >> 16) & 0xFFFF;

    /** 一对吊板合起来的牌子宽度（方块）：两块背板 2 格，左右留边。 */
    static final float PAIR_WIDTH = 1.82F;

    /** 只有一块吊板时的宽度。 */
    static final float SINGLE_WIDTH = 0.86F;

    /** 牌子高度 = 吊板正面下半块牌面的高度（源包 ncm_psd_diaoban_*_body 元素 y 3~9，6/16 格）。 */
    static final float SIGN_HEIGHT = 6.0F / 16.0F;

    /**
     * 牌子竖直中心 = <b>下吊板牌面中心</b>（(3+9)/2 = 6/16 格）再<b>下移 0.5 像素</b>。
     * <p>
     * 2026-11-10 需求：原来字相对牌面「上 1.5、下 2.5」不居中，下移 0.5 后上下各 2 像素。
     * 做法是整张牌子 quad 下移 0.5/16 格 —— 贴图里除墨迹外全透明，所以等效于把字下移 0.5 像素，
     * 而 {@code composeStationSign} 的居中/缩放逻辑一个字都不用改。
     */
    static final float CENTER_Y = 6.0F / 16.0F - 0.5F / 16.0F;

    /** 「中文 / 横分隔线 / 英文」整体相对 MTR 原图放大 20%（20261107 需求）。 */
    static final float TEXT_SCALE = 1.20F;

    /** 横分隔线高度占贴图画布高度的比例；下限 2px，保证细线在牌面上看得见。 */
    static final float DIVIDER_HEIGHT_RATIO = 0.02F;

    /** 贴图长宽比：MTR 的生成器按这个比例出图（宽 = 高 × ratio）。 */
    private static final float ASPECT_PAIR = PAIR_WIDTH / SIGN_HEIGHT;
    private static final float ASPECT_SINGLE = SINGLE_WIDTH / SIGN_HEIGHT;

    private static final long REFRESH_MS = 2000L;
    private static final int MAX_TEXTURES = 48;
    /** 一次只淘汰这么多个最旧的站名贴图，避免「整表清空 → 同帧全部重烘」的卡顿尖峰。 */
    private static final int EVICT_BATCH = 8;

    private static final Map<BlockPos, SignEntry> CACHE = new HashMap<>();
    /**
     * 站名贴图缓存：<b>accessOrder 的 LinkedHashMap（LRU）</b>，见 {@link #registerTexture}。
     * <p>
     * 淘汰时从「最久没被画到」的开始，而不是按烘焙顺序 —— 屏幕上正看着的那张永远不会
     * 被自己挤掉，也就不会出现「刚烘完又被释放、下一帧再烘」的来回抖动。清晰度不受影响。
     */
    private static final Map<String, ResourceLocation> TEXTURES = new LinkedHashMap<>(64, 0.75F, true);
    /**
     * 每个站名贴图对应的渲染类型（见 {@link #createSignRenderType}）。
     * <p>
     * 不能再用 {@code RenderType.entityCutoutNoCull(texture)}：它的 {@code TextureStateShard}
     * 固定 (blur=false, mipmap=false)，每次绑定都会把过滤强制改回 {@code GL_NEAREST}，
     * 把 {@code DynamicTexture#setFilter} 覆盖掉 —— 这正是「字有颗粒感」的根因。
     */
    private static final Map<ResourceLocation, RenderType> SIGN_TYPES = new HashMap<>();

    /** 调试日志限频：同一个 pos 的站名没变就不重复打。 */
    private static final Map<BlockPos, String> LAST_LOG = new HashMap<>();

    /**
     * 站名贴图的后台烘焙线程（单线程、守护、低优先级）。
     * <p>
     * 单线程足够：一个车站只有「一对吊板 / 单块吊板」两张图，真正的热点只是首次进入新站
     * 和贴图淘汰后的补烘；串行还能天然避免多张图同时抢 CPU。
     */
    private static final java.util.concurrent.ExecutorService BAKE_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "NanchangMetro-SignBake");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });

    /** 后台烘好、等渲染线程上传到 GPU 的图（键 = 站名 + 比例）。 */
    private static final Map<String, NativeImage> READY = new java.util.concurrent.ConcurrentHashMap<>();
    /** 正在后台烘焙的键，避免同一张图重复提交。 */
    private static final Set<String> BAKING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 资源重载代号：重载后旧任务的结果直接丢弃，避免把旧字体的图塞回缓存。 */
    private static volatile int fontGeneration;
    /**
     * READY 最多压多少张待上传结果（正常几帧内就会被取走）。
     * 每张是后台线程烘好的 NativeImage（堆外内存），原来 64 张在大分辨率站名牌下接近 100 MB，
     * 现在降到 24：超出时丢最旧的（下次需要再烘一次），换取更低的内存峰值。
     */
    private static final int MAX_READY = 24;

    /**
     * 渲染热路径上反复用到的几个常量/对象，全部提出来避免每帧分配：
     * <ul>
     *   <li>{@link #DIRECTIONS}：{@code Direction.values()} 每次调用都会克隆数组；</li>
     *   <li>{@link #RANDOM}：原来每帧 {@code RandomSource.create(42L)} 新建一个（每个吊板、每帧一个）；</li>
     *   <li>{@link #LIGHT_STATES}：灯的 16 个 blockstate 预烘好，
     *       原来每帧要 {@code defaultBlockState().setValue(...)} 三次——每次 setValue 都要复制一遍属性表；</li>
     *   <li>{@link #NORMAL}：法线用的临时向量。</li>
     * </ul>
     */
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final RandomSource RANDOM = RandomSource.create();
    /** 背面剔除用的临时向量（渲染线程单线程，复用避免每帧 new）。 */
    private static final Vector4f TEMP_A = new Vector4f();
    private static final Vector4f TEMP_B = new Vector4f();
    private static final org.joml.Vector3f NORMAL = new org.joml.Vector3f();
    /** [facing(0-3)][side(left/right)][open(false/true)]，第一次渲染时烘。 */
    private static BlockState[][][] LIGHT_STATES;
    /**
     * 灯模型每个状态的烘焙四元组。灯只有 16 个状态，第一次用到时取一次模型即可；
     * 原来每帧、每盏灯都要 {@code getBlockModel + getQuads ×7}，一条站台几十盏灯就是
     * 几百次模型查表。资源重载后由 {@link #invalidateSigns()} 清空（旧 quad 指向旧图集）。
     */
    private static final Map<BlockState, List<BakedQuad>> LIGHT_QUADS = new HashMap<>();

    public RenderNanchangPSDDiaoban(BlockEntityRendererProvider.Context context) {
    }

    /** 一个吊板位置的招牌内容：站名 + 惰性生成的两张贴图（配对 / 单独）。 */
    private static final class SignEntry {
        final String name;
        final long time;
        private volatile ResourceLocation texturePair;
        private volatile ResourceLocation textureSingle;

        SignEntry(String name, long time) {
            this.name = name;
            this.time = time;
        }

        ResourceLocation texture(boolean pair) {
            ResourceLocation cached = pair ? this.texturePair : this.textureSingle;
            if (cached == null) {
                cached = bakeTexture(name, pair ? ASPECT_PAIR : ASPECT_SINGLE);
                if (pair) {
                    this.texturePair = cached;
                } else {
                    this.textureSingle = cached;
                }
            }
            return cached;
        }
    }

    // ------------------------------------------------------------------ 数据

    private static SignEntry resolve(BlockPos pos) {
        SignEntry cached = CACHE.get(pos);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.time < REFRESH_MS) {
            return cached.name.isEmpty() ? null : cached;
        }

        String name = "";
        try {
            long platformId = RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, pos);
            if (platformId != 0) {
                // 显示**当前站**：用吊板所在位置找车站，取站名（MTR 站名是原始双语「中文|English」）
                Station station = RailwayData.getStation(ClientData.STATIONS, ClientData.DATA_CACHE, pos);
                if (station != null) {
                    name = station.name;
                }
                logOnce(pos, station == null
                        ? "resolve pos=" + pos.toShortString() + " station=NONE"
                        : "resolve pos=" + pos.toShortString() + " station=" + station.name);
            } else {
                logOnce(pos, "resolve pos=" + pos.toShortString() + " platform=0");
            }
        } catch (Exception ignored) {
            // MTR 数据还没同步好时不要崩，这一帧不画。
        }

        if (CACHE.size() > 512) {
            // 只淘汰过期条目，别整表清空：整表清空会让几百块吊板在同一帧同时重查
            // MTR 的站台/车站数据，形成周期性的瞬时卡顿尖峰。
            long stale = now - REFRESH_MS * 2L;
            CACHE.values().removeIf(e -> e.time < stale);
            LAST_LOG.clear();
            if (CACHE.size() > 512) {
                CACHE.clear();
            }
        }
        SignEntry entry = new SignEntry(name, now);
        CACHE.put(pos, entry);
        return entry.name.isEmpty() ? null : entry;
    }

    private static void logOnce(BlockPos pos, String line) {
        String old = LAST_LOG.get(pos);
        if (!line.equals(old)) {
            LAST_LOG.put(pos, line);
            NanchangMetro.LOGGER.info("吊板选站 {}", line);
        }
    }

    /** 上一次看到的「全部站名」指纹，见 {@link #tickStations()}。 */
    private static long lastStationSignature = Long.MIN_VALUE;

    /** 上一次看到的 MTR 动态纹理分辨率；变化时整表重烘（画布尺寸由它决定）。 */
    private static int lastTextureResolution = Integer.MIN_VALUE;

    /**
     * 客户端每个 tick 调一次：站名一改，立刻把每格的位置缓存清掉。
     * <p>
     * 原来站名只靠 {@link #resolve} 自己的 2 秒 TTL 刷新，而每块吊板的缓存时刻是互相错开的，
     * 于是在车站改名后会出现「有的吊板立刻变、有的要等两秒」的不定时延迟。
     * 这里用「站名指纹」检测变化，一变就整表清空，下一帧全部重新解析、重新出图。
     * <p>
     * 指纹只用 id + 站名（{@code String.hashCode} 有缓存，每 tick 遍历全站也不会有明显开销）；
     * 不碰 {@code ClientData.STATIONS} 的集合迭代顺序之类的非稳定量。
     * <p>
     * 同时盯着 MTR 的「动态纹理分辨率」：画布高 = {@code 2^(分辨率+6)}（见
     * {@link PsdSignFont#canvasHeight()}），配置一变就把所有站名贴图作废重烘，
     * 字号和清晰度都会跟着新分辨率走。
     */
    public static void tickStations() {
        if (Minecraft.getInstance().level == null) {
            return;
        }
        trackTextureResolution();
        long signature = 1L;
        for (Station station : ClientData.STATIONS) {
            signature = signature * 31 + station.id;
            signature = signature * 31 + (station.name == null ? 0 : station.name.hashCode());
        }
        if (signature != lastStationSignature) {
            lastStationSignature = signature;
            // 位置缓存里存的是「站名 + 贴图引用」，清掉后下一帧 resolve() 会拿到新站名并重新烘图
            CACHE.clear();
        }
    }

    /** MTR 动态纹理分辨率变化 → 旧贴图尺寸已经不对，全部释放并按新尺寸重烘。 */
    private static void trackTextureResolution() {
        int resolution = org.mtr.mod.config.Config.getClient().getDynamicTextureResolution();
        if (lastTextureResolution == Integer.MIN_VALUE) {
            lastTextureResolution = resolution;
        } else if (resolution != lastTextureResolution) {
            lastTextureResolution = resolution;
            invalidateSigns();
        }
    }

    // ------------------------------------------------------------------ 招牌贴图

    /**
     * 资源重载时调用：释放并清空所有站名贴图，让它们按新字体重新烘一遍。
     * <p>
     * 以前这里不清，于是换个字体资源包要等「改站名」才更新；改回旧站名又会命中
     * {@link #TEXTURES} 里用旧字体烘的缓存，字又变回去。清表后站名 → 贴图的映射重建，
     * 字体和缓存都不会漂移（天津地铁模组 {@code DynamicTextureCache#reload} 是同一思路）。
     */
    public static void invalidateSigns() {
        PsdSignFont.reset();
        NcmSignBoards.invalidate();
        // 让后台正在烘 / 已经烘好但还没上传的旧图全部失效（结果回来时按代号丢弃）
        fontGeneration++;
        if (!READY.isEmpty()) {
            for (NativeImage image : READY.values()) {
                image.close();
            }
            READY.clear();
        }
        if (!TEXTURES.isEmpty()) {
            Minecraft minecraft = Minecraft.getInstance();
            for (ResourceLocation location : TEXTURES.values()) {
                minecraft.getTextureManager().release(location);
            }
            TEXTURES.clear();
        }
        SIGN_TYPES.clear();
        CACHE.clear();
        LAST_LOG.clear();
        // 旧模型烘出来的灯四元组指向旧图集，重载后必须重新取
        LIGHT_QUADS.clear();
    }

    /**
     * 站名贴图烘焙。
     * <p>
     * <b>2026-11-10：改成后台烘焙。</b>出图分两步：CPU 侧（AWT 画字 + {@link #composeStationSign}
     * 的像素合成）和 GPU 侧（{@code DynamicTexture} + {@code TextureManager.register}）。
     * 前者是纯内存操作，搬到单独的烘焙线程；后者必须留在渲染线程（GL 上传）。
     * <p>
     * 好处：改站名 / 第一次走进新车站 / 贴图淘汰后补烘时，渲染线程不再被这几十万次像素读写卡住，
     * 不会掉一帧。代价是「新站名出现后的 1~2 帧没有字」，比卡一下容易接受得多。
     * <p>
     * 线程安全：后台任务只碰自己能拿到的 {@code NativeImage} 和 {@code String}，不碰 MTR 的
     * {@code ClientCache}（MTR 的动态资源只能主线程改）；结果先放进 {@link #READY}，
     * 由主线程下一帧取走并上传。{@link #fontGeneration} 用来丢弃「资源重载前提交」的旧结果。
     * <p>
     * 字体缺失（极端早期 / MTR 资源没就绪）时退回同步的 MTR 生成器，保证仍然有字。
     */
    private static ResourceLocation bakeTexture(String name, float aspectRatio) {
        String key = textureKey(name, aspectRatio);
        ResourceLocation existing = TEXTURES.get(key);
        if (existing != null) {
            return existing;
        }

        // 1) 后台已经烘好 → 这一帧在主线程上传成动态贴图
        NativeImage ready = READY.remove(key);
        if (ready != null) {
            return registerTexture(key, ready);
        }

        // 2) 固定字体可用 → 提交后台任务，本帧先不画
        if (PsdSignFont.isAvailable()) {
            submitBake(key, name, aspectRatio);
            return null;
        }

        // 3) 字体缺失：用 MTR 自己的生成器同步出图（它内部会改 MTR 的缓存表，必须留在主线程）
        NativeImage image;
        try {
            image = RouteMapGenerator.generateStationName(name, aspectRatio);
            if (image == null) {
                return null;
            }
            image = composeStationSign(image);
        } catch (Throwable t) {
            NanchangMetro.LOGGER.error("站名贴图生成失败 name={}", name, t);
            return null;
        }
        return registerTexture(key, image);
    }

    private static String textureKey(String name, float aspectRatio) {
        return name + "\u0000" + (int) (aspectRatio * 100);
    }

    /** 把后台烘好的图注册成动态贴图（GL 上传，只能在渲染线程调用）。 */
    private static ResourceLocation registerTexture(String key, NativeImage image) {
        if (TEXTURES.size() >= MAX_TEXTURES) {
            // 原来这里是「整表 release + clear」，于是几十块吊板会在同一帧一起重新烘焙
            // 站名贴图，大线网每多一个新站名就卡一下。改成只淘汰最旧的 EVICT_BATCH 个，
            // 并且只清掉真正指向被释放贴图的 SignEntry 缓存，其余吊板继续复用已有的 GPU 贴图。
            Set<ResourceLocation> released = new HashSet<>();
            Iterator<Map.Entry<String, ResourceLocation>> it = TEXTURES.entrySet().iterator();
            for (int i = 0; i < EVICT_BATCH && it.hasNext(); i++) {
                Map.Entry<String, ResourceLocation> eldest = it.next();
                Minecraft.getInstance().getTextureManager().release(eldest.getValue());
                SIGN_TYPES.remove(eldest.getValue());
                released.add(eldest.getValue());
                it.remove();
            }
            for (SignEntry entry : CACHE.values()) {
                if (released.contains(entry.texturePair)) {
                    entry.texturePair = null;
                }
                if (released.contains(entry.textureSingle)) {
                    entry.textureSingle = null;
                }
            }
        }

        // 静态纹理：上传一次、上传完立刻释放 CPU 侧像素，之后不再每 tick 重传（见 bakedTexture）
        ResourceLocation location = NanchangMetro.id("sign/" + Integer.toHexString(key.hashCode()));
        Minecraft.getInstance().getTextureManager().register(location, bakedTexture(image));
        TEXTURES.put(key, location);
        SIGN_TYPES.put(location, createSignRenderType(location));
        return location;
    }

    /** 站名贴图的 mip 层数上限：4 级（1/16）足够覆盖站台上的观看距离。 */
    private static final int SIGN_MIP_LEVELS = 4;

    /**
     * 把烘好的像素注册成<b>静态纹理</b>：上传一次，上传完立刻释放 CPU 侧像素。
     * <p>
     * <b>为什么不用原版 {@code DynamicTexture}：</b>它把整张 {@link NativeImage} 用
     * {@code pixels} 字段一直攥到纹理被淘汰（{@code close()}）为止。线路图一张最大
     * 12M 像素 ≈ 48 MB 堆外内存，缓存十几张时 CPU 侧就多出几百 MB；
     * 站名牌同理。这里 {@code upload(..., close=true)} 在 level 0 上传后立即释放像素，
     * 常驻的只有 GPU 那份，内存峰值基本减半。
     * <p>
     * mip 链与过滤参数和原来的实现完全一致：
     * {@code prepareImage(id, levels, w, h)} 先分配整条链，再上传 level 0 并
     * {@code glGenerateMipmap}；{@code TextureStateShard(texture, true, true)} 每帧还会再设一次过滤。
     */
    static net.minecraft.client.renderer.texture.AbstractTexture bakedTexture(NativeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int levels = 0;
        while (levels < SIGN_MIP_LEVELS && (Math.min(width, height) >> (levels + 1)) >= 1) {
            levels++;
        }
        final int mipLevels = levels;
        return new net.minecraft.client.renderer.texture.AbstractTexture() {
            {
                TextureUtil.prepareImage(getId(), mipLevels, width, height);
                // 参数依次为 (level, x, y, skipX, skipY, w, h, blur, clamp, mipmap, close)
                image.upload(0, 0, 0, 0, 0, width, height, true, false, true, true);
                if (mipLevels > 0) {
                    bind();
                    GL30C.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                }
                setFilter(true, mipLevels > 0);
            }

            @Override
            public void load(net.minecraft.server.packs.resources.ResourceManager manager) {
                // 内容在构造时已经烘进 GPU，没有资源文件需要加载；
                // 也不像 DynamicTexture 那样每 tick 重传 —— TextureManager 只对 DynamicTexture 调 upload。
            }
        };
    }

    /**
     * 和原版 {@code entityTranslucent} 同一套状态，只把贴图过滤换成
     * {@code blur=true, mipmap=true}。
     * <p>
     * <b>为什么是半透明而不是 cutout：</b>cutout 的片元着色器会
     * {@code if (a < 0.1) discard}。开了 mipmap 之后，距离越远采到的 mip 层越低，
     * 黑白字的 alpha 被平均得越小，但「大于 0.1 的像素仍然整块涂成纯黑」——
     * 于是笔画被摊成一个个实心大像素，看起来就是<b>越远越粗</b>。
     * 改成 {@link RenderStateShard#TRANSLUCENT_TRANSPARENCY} + {@code COLOR_WRITE} 后，
     * 远处的字按 alpha 覆盖率柔和变淡、变细，不会膨胀。
     * <p>
     * 原版 {@code entityCutoutNoCull(texture)} 内部用的是
     * {@code new TextureStateShard(texture, false, false)}：它在每次
     * {@code setupRenderState} 时都会调用 {@code texture.setFilter(false, false)}，
     * 把 {@code DynamicTexture} 上的过滤**覆盖回 GL_NEAREST**，所以必须自建渲染类型。
     * <p>
     * 状态项来自 {@code RenderStateShard} 的 protected 字段，已由
     * {@code META-INF/accesstransformer.cfg} 开放。
     */
    static RenderType createSignRenderType(ResourceLocation texture) {
        RenderType.CompositeState state = RenderType.CompositeState.builder()
                .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                .setTextureState(new RenderStateShard.TextureStateShard(texture, true, true))
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                .setCullState(RenderStateShard.NO_CULL)
                .setLightmapState(RenderStateShard.LIGHTMAP)
                .setOverlayState(RenderStateShard.OVERLAY)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                .createCompositeState(true);
        return RenderType.create("nanchangmetro_sign_text", DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS, 256, true, true, state);
    }

    /** 取站名贴图对应的渲染类型；理论上不会缺，兜底退回原版类型（退回即 NEAREST）。 */
    private static RenderType signRenderType(ResourceLocation texture) {
        RenderType type = SIGN_TYPES.get(texture);
        return type != null ? type : RenderType.entityCutoutNoCull(texture);
    }

    /** 提交一次后台烘焙；同一个 key 已经在烘就直接返回，不重复提交。 */
    private static void submitBake(String key, String name, float aspectRatio) {
        if (!BAKING.add(key)) {
            return;
        }
        if (READY.size() >= MAX_READY) {
            dropOneReady();
        }
        final int generation = fontGeneration;
        BAKE_EXECUTOR.execute(() -> {
            NativeImage image = null;
            try {
                image = PsdSignFont.render(name, aspectRatio);
                if (image != null) {
                    image = composeStationSign(image);
                }
            } catch (Throwable t) {
                NanchangMetro.LOGGER.error("站名贴图后台烘焙失败 name={}", name, t);
            }
            if (image == null) {
                BAKING.remove(key);
                return;
            }
            if (generation != fontGeneration) {
                // 这期间发生过资源重载：图是旧字体画的，直接丢掉
                image.close();
                BAKING.remove(key);
                return;
            }
            // 先放进 READY 再清 BAKING，避免主线程在这一瞬间又提交一次同样的烘焙
            NativeImage old = READY.put(key, image);
            if (old != null) {
                old.close();
            }
            BAKING.remove(key);
        });
    }

    /** READY 溢出时丢掉一张（正常几帧内就会被主线程取走，只有极端情况才会走到这里）。 */
    private static void dropOneReady() {
        Iterator<Map.Entry<String, NativeImage>> it = READY.entrySet().iterator();
        if (it.hasNext()) {
            NativeImage image = it.next().getValue();
            it.remove();
            image.close();
        }
    }

    /** alpha 达到这个阈值就算「墨迹范围」；取得很低（8）以保住抗锯齿的细笔画，避免字被砍光。 */
    private static final int INK_ALPHA_THRESHOLD = 8;

    // ------------------------------------------------------------------ 站名牌合成

    /**
     * 把「中英文两行站名」改造成 <b>中文 / 横分隔线 / 英文</b> 三行牌
     * （2026-11-07 需求：把中间的横分隔线加回来、字调大 20%、组合中心对齐下吊板中心）。
     * <p>
     * 为什么不能只改 {@code aspectRatio}：反汇编 MTR 3.6.3 的
     * {@code RouteMapGenerator.generateStationName(String, float)} 可知
     * {@code height = scale*2}、{@code width = round(height*aspectRatio)}，
     * 字号由 {@code fontSizeBig*2 / fontSizeSmall*2} 固定，aspectRatio 只改画布宽度
     * （留白），改它只会把字横向拉伸或压扁，不会等比放大。
     * <p>
     * 所以这里在<b>像素空间</b>处理：
     * <ol>
     *   <li>一趟遍历统一成「纯黑 + <b>灰阶 alpha</b> + 全透明底」，同时算字墨迹 bbox、
     *       逐行墨迹数（阈值 {@link #INK_ALPHA_THRESHOLD}=8 只用来<b>判定</b>墨迹范围，
     *       不再把 alpha 压成 0/255 —— 二值化正是像素风的元凶之一）；</li>
     *   <li>找出中英文之间的行间隙 {@code gapY}，画一条横线，
     *       宽度取间隙上下两行里更宽的一行（旧 AWT 版规则）；</li>
     *   <li>「字 + 线」整体 bbox 用两个 bbox 的数学并集直接算出，
     *       按 {@link #TEXT_SCALE} 等比放大（对 alpha 做双线性插值，保住灰阶），
     *       并让该 bbox 的中心 <b>严格对齐画布中心</b>；</li>
     *   <li>画布整张贴到 quad，quad 中心 = {@link #CENTER_Y} = 下吊板牌面中心，
     *       于是「中英文 + 直线」的视觉中心就落在下吊板中心。</li>
     * </ol>
     * 输出仍是「纯黑 + 全透明底」，RGB 链路和以前完全一致，
     * 不会重新引入红色方框（真凶是 overlay 坐标，已修）。
     * <p>
     * <b>性能（2026-11-07 第二轮体检）：</b>反汇编 1.20.1 {@code NativeImage} 确认构造第 4 参数
     * 为 {@code true} 时走 {@code MemoryUtil.nmemCalloc}（native 一次清零），为 {@code false} 时走
     * {@code nmemAlloc}（内存未初始化）。因此这里改用 {@code true} 建图，去掉两趟 Java 逐像素
     * {@code clearImage()}；并把通道归一、bbox、逐行墨迹与逐行左右极值合并成一趟，
     * 组合 bbox 改用数学并集，横线直接画进 src（不再多分配一张 content），
     * 放大输出只遍历「放大后内容的输出矩形」。
     * 全画布像素访问由 7~8 趟降到 1 趟，峰值内存从 3 张 w×h 图降到 2 张。
     * 放大取样在 2026-11-10 由最近邻改为双线性，
     * 其余（bbox / 行间隙 / 横线 / 居中）逻辑未变。
     * 本方法只在「站名 + 长宽比」第一次出图时跑一次（有 {@code TEXTURES} 缓存），不在渲染热路径上。
     */
    private static NativeImage composeStationSign(NativeImage src) {
        final int w = src.getWidth();
        final int h = src.getHeight();

        // 1) 一趟遍历同时完成：白字/黑字透明底 → 「纯黑 + 灰阶 alpha」通道归一、
        //    字墨迹 bbox、逐行墨迹数、自检统计（原来是 bakeBlackMask + bbox 扫描两趟全画布）。
        //    MTR 出的是白字透明底；牌面浅灰白底由吊板模型贴图提供，不画白底正是红色方框的根治办法。
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        int[] rowInk = new int[h];
        // 每一行墨迹的左右极值：后面算分隔线宽度时直接按行汇总，不用再扫一遍 bbox。
        int[] rowMinX = new int[h];
        int[] rowMaxX = new int[h];
        java.util.Arrays.fill(rowMinX, w);
        java.util.Arrays.fill(rowMaxX, -1);
        int ink = 0;
        int paper = 0;
        int sampleBefore = 0;
        int sampleAfter = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int pixel = src.getPixelRGBA(x, y);
                int alpha = (pixel >>> 24) & 0xFF;
                boolean isInk = alpha >= INK_ALPHA_THRESHOLD;
                // 统一成「纯黑 + 灰阶 alpha」：MTR 出的是白字透明底、AWT 出的是黑字透明底，
                // 两边都只把 alpha 当墨迹浓度、RGB 一律归零。
                // **不能**再压成 0xFF000000 —— 那会把抗锯齿算出来的过渡像素全砍光，
                // 曲线笔画立刻退回硬边方块（这正是「像素风很重」的第二道枷锁）。
                int out = isInk ? (alpha << 24) : 0x00000000;
                src.setPixelRGBA(x, y, out);
                if (isInk) {
                    ink++;
                    if (sampleBefore == 0) {
                        sampleBefore = pixel;
                        sampleAfter = out;
                    }
                    rowInk[y]++;
                    if (x < rowMinX[y]) {
                        rowMinX[y] = x;
                    }
                    if (x > rowMaxX[y]) {
                        rowMaxX[y] = x;
                    }
                    if (x < minX) {
                        minX = x;
                    }
                    if (x > maxX) {
                        maxX = x;
                    }
                    if (y < minY) {
                        minY = y;
                    }
                    if (y > maxY) {
                        maxY = y;
                    }
                } else {
                    paper++;
                }
            }
        }
        NanchangMetro.LOGGER.info("站名贴图通道归一 {}x{} 墨迹像素={} 透明底像素={} 样本 0x{} -> 0x{}",
                w, h, ink, paper,
                Integer.toHexString(sampleBefore), Integer.toHexString(sampleAfter));
        if (maxX < 0) {
            // 字体还没加载好 / 空站名：一个字都没有，别画一条孤零零的横线
            NanchangMetro.LOGGER.info("站名牌合成跳过 {}x{}（无墨迹）", w, h);
            return src;
        }

        // 2) 中英文之间的行间隙
        int gapY = findRowGap(rowInk, minY, maxY);

        // 3) 横线宽度 = 间隙上下两段里更宽的那行，以整个字的水平中心为线的中心。
        //    逐行的左右极值在第 1 步已经记好，这里只按行汇总（不再重扫整个字 bbox）。
        int upperMinX = w;
        int upperMaxX = -1;
        int lowerMinX = w;
        int lowerMaxX = -1;
        for (int y = minY; y <= maxY; y++) {
            if (y < gapY) {
                if (rowMinX[y] < upperMinX) {
                    upperMinX = rowMinX[y];
                }
                if (rowMaxX[y] > upperMaxX) {
                    upperMaxX = rowMaxX[y];
                }
            } else {
                if (rowMinX[y] < lowerMinX) {
                    lowerMinX = rowMinX[y];
                }
                if (rowMaxX[y] > lowerMaxX) {
                    lowerMaxX = rowMaxX[y];
                }
            }
        }
        int upperW = upperMaxX >= upperMinX ? upperMaxX - upperMinX + 1 : 0;
        int lowerW = lowerMaxX >= lowerMinX ? lowerMaxX - lowerMinX + 1 : 0;
        int lineW = Math.max(Math.max(upperW, lowerW), maxX - minX + 1);
        int lineCenterX = (minX + maxX) / 2;
        int lineX0 = lineCenterX - lineW / 2;
        int lineX1 = lineX0 + lineW - 1;
        // 2 像素下限也要跟着画布缩（MTR 动态纹理分辨率 0/1 时画布只有 64/128 高，
        // 死守 2 像素等于把分隔线画粗一倍；20261118 与 NcmSignBoards 的 designPx 同一套口径）
        int lineH = Math.max(Math.round(2.0F * h / 256.0F), Math.round(h * DIVIDER_HEIGHT_RATIO));
        // 横线矩形按画布裁剪（与旧版逐像素的 y<0||y>=h / x>=0&&x<w 判断完全等价）
        int lineClipX0 = Math.max(0, lineX0);
        int lineClipX1 = Math.min(w - 1, lineX1);
        int lineClipY0 = Math.max(0, gapY - lineH / 2);
        int lineClipY1 = Math.min(h - 1, gapY + (lineH + 1) / 2 - 1);
        boolean hasLine = lineClipX0 <= lineClipX1 && lineClipY0 <= lineClipY1;

        // 4) 横线直接画进 src：第 1 步已经把非墨迹像素全部写成 0，
        //    所以 src 本身就等于「字 bbox 内的字 + 其余全透明」，不需要再拷一张 content。
        //    （原来为此多分配了一整张 w×h 的图、还多跑一遍字 bbox 拷贝；
        //    画布跟随 MTR 分辨率后会到 1024 高，这张中间图能省 20 MB 以上。）
        if (hasLine) {
            for (int y = lineClipY0; y <= lineClipY1; y++) {
                for (int x = lineClipX0; x <= lineClipX1; x++) {
                    src.setPixelRGBA(x, y, 0xFF000000);
                }
            }
        }

        // 5) 「字 + 线」整体 bbox = 字 bbox ∪ 横线 bbox，直接算并集，不再全画布扫一遍。
        //    （src 的黑像素恰好是这两部分的并集，故并集 bbox 严格等价于逐像素求极值。）
        int cMinX = minX;
        int cMinY = minY;
        int cMaxX = maxX;
        int cMaxY = maxY;
        if (hasLine) {
            cMinX = Math.min(cMinX, lineClipX0);
            cMinY = Math.min(cMinY, lineClipY0);
            cMaxX = Math.max(cMaxX, lineClipX1);
            cMaxY = Math.max(cMaxY, lineClipY1);
        }

        // 6) 等比放大 + 组合 bbox 中心对齐画布中心
        float bw = cMaxX - cMinX + 1;
        float bh = cMaxY - cMinY + 1;
        float scale = TEXT_SCALE;
        // MTR 画布留白很大（字只占约 20~40%），正常走不到这个收敛分支；
        // 万一长站名撑满画布，就退到「不裁切」的最大倍数，保证字不会被切掉。
        float fit = Math.min(w / (bw * TEXT_SCALE), h / (bh * TEXT_SCALE));
        if (fit < 1.0F) {
            scale = TEXT_SCALE * fit;
        }
        float contentCx = (cMinX + cMaxX) / 2.0F;
        float contentCy = (cMinY + cMaxY) / 2.0F;

        // 反推「放大后内容」在输出画布上的矩形，只遍历这一块；范围外像素的取样源
        // 必然落在 content 的透明区，保持全透明。边界各放宽 2px，绝不漏掉任何黑像素。
        // 2026-11-10 起取样改用**双线性**。原来用最近邻是因为 MTR 的 getTextPixels
        // 是 0/255 二值像素字，双线性 + 低阈值会把 1px 细笔画膨胀成一片；
        // 现在整条链路保留灰阶 alpha（见 PsdSignFont + 第 1 步），双线性才是对的做法：
        // 1.2 倍放大时最近邻会把每个像素变成 1.2px 的硬方块，等于把抗锯齿边缘又锯齿化一次。
        int outX0 = Math.max(0, (int) Math.floor((cMinX - contentCx) * scale + w / 2.0F) - 2);
        int outX1 = Math.min(w - 1, (int) Math.ceil((cMaxX + 1 - contentCx) * scale + w / 2.0F) + 2);
        int outY0 = Math.max(0, (int) Math.floor((cMinY - contentCy) * scale + h / 2.0F) - 2);
        int outY1 = Math.min(h - 1, (int) Math.ceil((cMaxY + 1 - contentCy) * scale + h / 2.0F) + 2);

        NativeImage out = new NativeImage(NativeImage.Format.RGBA, w, h, true);
        for (int oy = outY0; oy <= outY1; oy++) {
            // sy 只依赖 oy，提到内层循环外；和旧版同一套取样坐标，只是把
            // 「取整取一个像素」换成「对 alpha 做双线性插值」。
            float sy = (oy - h / 2.0F) / scale + contentCy - 0.5F;
            if (sy < -1.0F || sy > h) {
                continue;
            }
            for (int ox = outX0; ox <= outX1; ox++) {
                float sx = (ox - w / 2.0F) / scale + contentCx - 0.5F;
                if (sx < -1.0F || sx > w) {
                    continue;
                }
                int alpha = sampleAlpha(src, sx, sy, w, h);
                if (alpha >= INK_ALPHA_THRESHOLD) {
                    out.setPixelRGBA(ox, oy, (alpha & 0xFF) << 24);
                }
            }
        }
        src.close();
        NanchangMetro.LOGGER.info(
                "站名牌合成 {}x{} 字bbox=({},{})-({},{}) gapY={} 线宽={} 线高={} 放大={} 组合bbox=({},{})-({},{}) 输出矩形=({},{})-({},{})",
                w, h, minX, minY, maxX, maxY, gapY, lineW, lineH,
                String.format("%.3f", scale), cMinX, cMinY, cMaxX, cMaxY,
                outX0, outY0, outX1, outY1);
        return out;
    }

    /**
     * 对 {@code image} 的 alpha 通道做双线性插值（越界坐标 clamp 而不是跳过，
     * 免得边缘权重丢失、字变淡）。1.2 倍放大时用它保住抗锯齿的灰阶过渡，
     * 最近邻会把每个像素变成硬方块。
     */
    private static int sampleAlpha(NativeImage image, float x, float y, int w, int h) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        float fx = x - x0;
        float fy = y - y0;
        int xa = Math.max(0, Math.min(w - 1, x0));
        int xb = Math.max(0, Math.min(w - 1, x0 + 1));
        int ya = Math.max(0, Math.min(h - 1, y0));
        int yb = Math.max(0, Math.min(h - 1, y0 + 1));
        float a00 = image.getPixelRGBA(xa, ya) >>> 24;
        float a10 = image.getPixelRGBA(xb, ya) >>> 24;
        float a01 = image.getPixelRGBA(xa, yb) >>> 24;
        float a11 = image.getPixelRGBA(xb, yb) >>> 24;
        float top = a00 + (a10 - a00) * fx;
        float bottom = a01 + (a11 - a01) * fx;
        return Math.round(top + (bottom - top) * fy);
    }

    /**
     * 找中英文之间的行间隙：在墨迹 bbox 垂直中点附近 ±40% 范围内，
     * 找<b>最长的连续空行段</b>并取它的中心 —— 这才是两行之间的行距，
     * 而不是「最靠近中点的那一行」（那样横线会贴着中文底部，视觉上像下划线）。
     * MTR 的 {@code drawString} 用 {@code VerticalAlignment.CENTER}，两行之间
     * 有 {@code lineSpacing = lineSize*3/2} 的空隙，通常就是最长的一段。
     * <p>
     * 找不到整段空行时（例如单行站名）退回 3 行滑窗找「最空」的一带。
     */
    private static int findRowGap(int[] rowInk, int from, int to) {
        int mid = (from + to) / 2;
        int span = Math.max(2, (to - from) * 2 / 5);
        int lo = Math.max(from, mid - span);
        int hi = Math.min(to, mid + span);

        int bestStart = -1;
        int bestLen = 0;
        int runStart = -1;
        for (int y = lo; y <= hi + 1; y++) {
            boolean empty = y <= hi && rowInk[y] == 0;
            if (empty) {
                if (runStart < 0) {
                    runStart = y;
                }
            } else if (runStart >= 0) {
                int len = y - runStart;
                if (len > bestLen) {
                    bestLen = len;
                    bestStart = runStart;
                }
                runStart = -1;
            }
        }
        if (bestStart >= 0 && bestLen >= 2) {
            return bestStart + (bestLen - 1) / 2;
        }

        int bestY = mid;
        int bestScore = Integer.MAX_VALUE;
        for (int y = lo; y <= hi; y++) {
            int window = 0;
            for (int dy = -1; dy <= 1; dy++) {
                int yy = y + dy;
                if (yy >= 0 && yy < rowInk.length) {
                    window += rowInk[yy];
                }
            }
            int score = window * 1000 + Math.abs(y - mid);
            if (score < bestScore) {
                bestScore = score;
                bestY = y;
            }
        }
        return bestY;
    }

    // ------------------------------------------------------------------ 渲染

    @Override
    public void render(TileEntityNanchangPSDDiaoban tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();
        if (!(state.getBlock() instanceof BlockNanchangPSDDiaoban)) {
            return;
        }

        // 灯：每块吊板都有自己的灯（左块在 x 15~16、右块在 x 0~1，拼起来才是完整一条），
        // 所以这里**不能**提前 return——否则灯就只剩一半。
        renderLight(tileEntity, poseStack, bufferSource, packedLight, packedOverlay);

        // 色带：门灯正下方 1 像素宽，颜色跟当前 MTR 线路色走（见 PsdLineBand）。
        // 和门/玻璃是不是一对无关，每块吊板都画自己那一格，所以放在牌子那套 return 逻辑之前。
        // 吊板左/右模型外侧各有一列深色竖凹槽（左侧在 x0~0.1、右侧在 x15.9~16），色带要从那一端让开。
        org.mtr.mod.block.IBlock.EnumSide bandSide = state.getValue(Mtr.SIDE);
        float bandX0 = bandSide == org.mtr.mod.block.IBlock.EnumSide.LEFT ? PsdLineBand.GROOVE_LEFT_X : 0.0F;
        float bandX1 = bandSide == org.mtr.mod.block.IBlock.EnumSide.RIGHT ? PsdLineBand.GROOVE_RIGHT_X : 1.0F;
        PsdLineBand.render(poseStack, bufferSource, tileEntity.getBlockPos(), state, packedLight,
                bandX0, bandX1);

        // 牌子：一对时**左右两块各画自己那一半**。
        // 原来整块 1.82 格宽的牌子只由 SIDE=LEFT 那块画，于是「画牌子的那块」一旦被视锥
        // 剔除（原版按每块方块实体的 getRenderBoundingBox 单独判），另外半块还在屏幕上，
        // 牌子却整条消失 —— 表现为「视角往某一侧偏就没了、往另一侧偏就正常」。
        // 拆成各画一半后，哪块被剔除只影响它自己那半，不会再整条消失。
        // 门吊板：站名牌（南昌实拍的方向牌 / 线路图在屏蔽玻璃吊板上，见 NcmSignBoards）
        boolean isLeft = state.getValue(Mtr.SIDE) == org.mtr.mod.block.IBlock.EnumSide.LEFT;
        boolean hasPartner = tileEntity.hasPartnerDiaoban();

        SignEntry entry = resolve(tileEntity.getBlockPos());
        if (entry != null) {
            renderSign(poseStack, bufferSource, state, entry, hasPartner, isLeft);
        }
    }

    // ------------------------------------------------------------------ 站名牌

    private static void renderSign(PoseStack poseStack, MultiBufferSource bufferSource, BlockState state,
                                   SignEntry entry, boolean hasPartner, boolean isLeft) {
        float signWidth = hasPartner ? PAIR_WIDTH : SINGLE_WIDTH;
        float signHeight = SIGN_HEIGHT;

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

        // 只有站在牌子正面（站台侧）才画：背面（轨行区看过来的那一侧）不显示文字。
        // 注意 BER 的 pose 已经是**相机相对**坐标（LevelRenderer 先 translate(pos - camera)），
        // 所以相机在原点，参考点就是矩阵变换后的 signPos 本身，不能再去减
        // getMainCamera().getPosition()（那是绝对坐标，减出来会随玩家位置乱翻）。
        // 取本地 z = SIGN_Z 的任意一点都落在牌面所在的平面上，所以 x/y 取格子中心即可。
        Vector4f normal4 = TEMP_A.set(0.0F, 0.0F, 1.0F, 0.0F);
        poseStack.last().pose().transform(normal4);
        Vector4f signPos = TEMP_B.set(0.5F, 0.5F, SIGN_Z, 1.0F);
        poseStack.last().pose().transform(signPos);
        double towardsCamera = -signPos.x() * normal4.x()
                - signPos.y() * normal4.y()
                - signPos.z() * normal4.z();
        if (towardsCamera <= 0.0D) {
            poseStack.popPose();
            return;
        }

        // 先做背面剔除，再取贴图：背面看不到字时不必提交/等待一次后台烘焙。
        ResourceLocation texture = entry.texture(hasPartner);
        if (texture == null) {
            poseStack.popPose();
            return;
        }

        float u0;
        float u1;
        if (hasPartner) {
            // 一对：整条牌子局部 x = centerX ± 0.91。每块只画自己那一半，
            // 贴图也按同一比例切成左右两段（接缝落在 u=0.5，正好是像素边界）。
            float signLeft = 1.0F - signWidth / 2.0F;
            float splitU = (1.0F - signLeft) / signWidth;
            float localLeft;
            float localRight;
            if (isLeft) {
                localLeft = signLeft;
                localRight = 1.0F;
                u0 = 0.0F;
                u1 = splitU;
            } else {
                // 右块自己的局部坐标比左块小 1 格：世界 1.0~1.91 → 本地 0~0.91
                localLeft = 0.0F;
                localRight = signWidth / 2.0F;
                u0 = splitU;
                u1 = 1.0F;
            }
            float top = CENTER_Y + signHeight / 2.0F;
            float bottom = CENTER_Y - signHeight / 2.0F;

            Matrix4f matrix = poseStack.last().pose();
            VertexConsumer consumer = bufferSource.getBuffer(signRenderType(texture));
            NORMAL.set(0.0F, 0.0F, 1.0F);
            poseStack.last().normal().transform(NORMAL);
            float len = (float) Math.sqrt(NORMAL.x() * NORMAL.x() + NORMAL.y() * NORMAL.y() + NORMAL.z() * NORMAL.z());
            if (len > 1.0E-4F) {
                NORMAL.div(len);
            }
            quad(consumer, matrix, localLeft, top, localRight, bottom, 0xF000F0, NORMAL, u0, u1);
            poseStack.popPose();
            return;
        }

        float left = 0.5F - signWidth / 2.0F;
        float right = 0.5F + signWidth / 2.0F;
        float top = CENTER_Y + signHeight / 2.0F;
        float bottom = CENTER_Y - signHeight / 2.0F;

        Matrix4f matrix = poseStack.last().pose();
        VertexConsumer consumer = bufferSource.getBuffer(signRenderType(texture));
        // 顶点色用显式分量写纯白（255,255,255,255），不走 color(int) 的打包语义。
        // 贴图本身是「纯黑字 + 全透明底」，这里乘纯白等于直出，且不会画出任何白色像素。
        // 关键：overlay 必须走 NO_OVERLAY（见 OVERLAY_U / OVERLAY_V）——
        // 否则 fsh 的 mix(overlayColor, color, a) 会把黑字染成暗红、白底染成砖红，
        // 这正是前三轮「字偏红 / 红框 / 又变红」的真正原因。
        // 法线用牌面水平朝向（本地 +z 经 PoseStack 法线矩阵变换；复用同一个向量，不每帧 new）
        NORMAL.set(0.0F, 0.0F, 1.0F);
        poseStack.last().normal().transform(NORMAL);
        float len = (float) Math.sqrt(NORMAL.x() * NORMAL.x() + NORMAL.y() * NORMAL.y() + NORMAL.z() * NORMAL.z());
        if (len > 1.0E-4F) {
            NORMAL.div(len);
        }
        // 全亮光照（LightTexture.FULL_BRIGHT）：避免环境光/暖色方块光改变明度。
        // 透明底不产生任何颜色，黑字（RGB=0）乘任何颜色仍是黑，牌面底色由模型贴图提供。
        int signLight = 0xF000F0;
        quad(consumer, matrix, left, top, right, bottom, signLight, NORMAL, 0.0F, 1.0F);
        poseStack.popPose();
    }

    /**
     * 贴一张朝 +z 的四边面。{@code entityCutoutNoCull} 的顶点格式是 NEW_ENTITY，共 **7 个元素**
     * （位置、颜色、UV、overlay、光照、法线、padding），一个都不能少——
     * 少写 overlay 或法线都会抛 {@code IllegalStateException: Not filled all elements of the vertex}，
     * 进世界即崩（踩过两次）。
     */
    private static void quad(VertexConsumer consumer, Matrix4f matrix,
                             float left, float top, float right, float bottom, int light,
                             org.joml.Vector3f normal, float u0, float u1) {
        float nx = normal.x();
        float ny = normal.y();
        float nz = normal.z();
        consumer.vertex(matrix, left, top, SIGN_Z).color(255, 255, 255, 255).uv(u0, 0.0F)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, left, bottom, SIGN_Z).color(255, 255, 255, 255).uv(u0, 1.0F)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, right, bottom, SIGN_Z).color(255, 255, 255, 255).uv(u1, 1.0F)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
        consumer.vertex(matrix, right, top, SIGN_Z).color(255, 255, 255, 255).uv(u1, 0.0F)
                .overlayCoords(OVERLAY_U, OVERLAY_V).uv2(light).normal(nx, ny, nz).endVertex();
    }

    // ------------------------------------------------------------------ 指示灯

    private static void renderLight(TileEntityNanchangPSDDiaoban tileEntity, PoseStack poseStack,
                                    MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();
        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        org.mtr.mod.block.IBlock.EnumSide side = state.getValue(Mtr.SIDE);

        // 门灯三态（跟随下方门的真实开度 getOpen）：
        //   全开（开度≈1）   —— 常亮：灯开贴图 + 全亮自发光；
        //   开/关动作中      —— 闪灯：500ms 亮（灯开+全亮）/ 500ms 灭（灯关+真实光照，不发光）；
        //   全关（开度≈0）   —— 灭：灯关贴图 + 真实光照。
        // 门的方块实体引用由 TileEntityNanchangPSDDiaoban 按 200ms 缓存（原来这里每帧
        // 都要建两个 BlockPos、查两次方块状态、再查一次方块实体）。开度直接复用门扇
        // BER 本帧算好的值，避免第二次调用会推进动画的 getOpen（详见
        // TileEntityNanchangPSDDoor#lastRenderedOpen）。
        float openAmount = 0.0F;
        BlockEntity doorEntity = tileEntity.getDoorBlockEntity();
        if (doorEntity instanceof TileEntityNanchangPSDDoor ncmDoor) {
            // 门扇自己的 BER 本帧已经算过开度了。getOpen() 会推进 openClient 动画，
            // 这里再调一次会让上半扇走两倍速、还让 mzycBetterMTR 的 mixin 重复上报。
            openAmount = ncmDoor.lastRenderedOpen();
        } else if (doorEntity instanceof org.mtr.mod.block.BlockPSDAPGDoorBase.BlockEntityBase door) {
            // 万一吊板被摆在 MTR 原版门上方（手动摆放），没有我们的缓存就照旧实时读。
            // MTR 4 的 getDoorValue() 是纯读取（推进在每帧的 tick 里），不会重复推进动画。
            openAmount = (float) door.getDoorValue();
        }
        if (openAmount < 0.0F) {
            openAmount = 0.0F;
        } else if (openAmount > 1.0F) {
            openAmount = 1.0F;
        }

        // MTR 的 getOpen = openClient/32：全开静止时是 0.997（open=32 → openClient=31.9），
        // 到不了 1.0，所以全开阈值用 0.95；全关静止时是 -0.003（夹取后 0）。
        boolean fullyOpen = openAmount >= 0.95F;
        boolean moving = openAmount > 0.0F && !fullyOpen;
        boolean blinkPhase = (System.currentTimeMillis() / 500L) % 2 == 0;
        boolean lit = fullyOpen || (moving && blinkPhase);

        BlockState lightState = lightState(facing, side, lit);
        List<BakedQuad> quads = lightQuads(lightState);
        if (quads.isEmpty()) {
            return;
        }

        VertexConsumer consumer = bufferSource.getBuffer(RenderType.cutout());
        PoseStack.Pose pose = poseStack.last();
        int light = lit ? 0xF000F0 : packedLight;
        for (int i = 0, size = quads.size(); i < size; i++) {
            consumer.putBulkData(pose, quads.get(i), 1.0F, 1.0F, 1.0F, light, packedOverlay);
        }
    }

    /**
     * 取（并缓存）某个灯状态的烘焙四元组。
     * 模型没加载好时返回空表且不写缓存，下一帧再试；资源重载后由 {@link #invalidateSigns()} 清空。
     */
    private static List<BakedQuad> lightQuads(BlockState state) {
        List<BakedQuad> cached = LIGHT_QUADS.get(state);
        if (cached != null) {
            return cached;
        }
        BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        if (model == null) {
            return List.of();
        }
        List<BakedQuad> quads = new ArrayList<>();
        RANDOM.setSeed(42L);
        for (Direction direction : DIRECTIONS) {
            quads.addAll(model.getQuads(state, direction, RANDOM));
        }
        quads.addAll(model.getQuads(state, null, RANDOM));
        LIGHT_QUADS.put(state, quads);
        return quads;
    }

    /** 灯的 16 个状态只在第一次用时拼一次，之后直接查表（渲染热路径上不建 blockstate）。 */
    private static BlockState lightState(Direction facing, org.mtr.mod.block.IBlock.EnumSide side, boolean open) {
        BlockState[][][] table = LIGHT_STATES;
        if (table == null) {
            table = new BlockState[4][2][2];
            Block lightBlock = ModRegistry.PSD_DIAOBAN_LIGHT.get();
            for (int f = 0; f < 4; f++) {
                Direction dir = switch (f) {
                    case 1 -> Direction.EAST;
                    case 2 -> Direction.SOUTH;
                    case 3 -> Direction.WEST;
                    default -> Direction.NORTH;
                };
                for (int s = 0; s < 2; s++) {
                    org.mtr.mod.block.IBlock.EnumSide enumSide = s == 0
                            ? org.mtr.mod.block.IBlock.EnumSide.LEFT
                            : org.mtr.mod.block.IBlock.EnumSide.RIGHT;
                    for (int o = 0; o < 2; o++) {
                        table[f][s][o] = lightBlock.defaultBlockState()
                                .setValue(BlockStateProperties.HORIZONTAL_FACING, dir)
                                .setValue(Mtr.SIDE, enumSide)
                                .setValue(BlockNanchangPSDDiaobanLight.OPEN, o == 1);
                    }
                }
            }
            LIGHT_STATES = table;
        }
        return table[facingIndex(facing)][side == org.mtr.mod.block.IBlock.EnumSide.LEFT ? 0 : 1][open ? 1 : 0];
    }

    private static int facingIndex(Direction facing) {
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    /**
     * 128 格足够；<b>别覆写 {@code shouldRenderOffScreen()}</b>：
     * 返回 true 会把这些方块实体塞进 {@code globalBlockEntities}，绕开视锥剔除、
     * 每帧无条件渲染（原先就是这样，吊板越多白跑的 BER 越多）。
     */
    @Override
    public int getViewDistance() {
        return 128;
    }
}
