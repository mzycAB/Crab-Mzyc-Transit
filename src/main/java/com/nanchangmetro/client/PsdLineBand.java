package com.nanchangmetro.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nanchangmetro.NanchangMetro;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 屏蔽门顶部那一格（门洞吊板 / 玻璃吊板 / 尾端玻璃吊板）下方的 <b>1 像素线路色带</b>。
 * <p>
 * 位置：吊箱正面底部、<b>门灯正下方</b>。吊箱底部是一圈 22.5° 倒角（源模型
 * {@code ncm_psd_diaoban_*_body} 第 1 个元素：y 0.10761~2.19811、z 5.65901，
 * 绕 x 轴 22.5°、原点 [8, 1.20761, 5.15901]），旋转后这条斜面正好穿过
 * (y0, z5.1997) 和 (y1.93, z6.0003)。色带<b>直接画在这条斜面上（零外凸）</b>，
 * 深度冲突交给 {@link RenderType#entityCutoutNoCullZOffset} 的视图空间偏移处理，
 * 所以既贴死在模型面上、又不会 z-fighting，也不会穿进倒角。
 * <p>
 * 高度严格 1/16 格（1 像素），相邻几格拼起来就是一条连续的横线，
 * 从门洞横跨到玻璃墙、尾端玻璃，和截图里一样。色带整体在门灯（局部 y0.84~1.76）下面，
 * 只有贴灯的那 1 像素宽、0.16 像素高的一小截落在灯板背后（灯板不透明，看不见，不会露出来）。
 * <p>
 * <b>让开两端的黑色凹槽：</b>吊板模型在最外侧 0.1 像素处有一列深色竖凹槽
 * （{@code 吊板左/连体左/独立/尾端左} 在 x0~0.1，{@code 吊板右/连体右/尾端右} 在 x15.9~16，
 * 连体中两端都没有），从 y0.40 一直通到 y16。色带不允许盖住这几条凹槽，
 * 所以画的时候按 {@code side} 把对应端的 0.1 像素让开（{@link #GROOVE_LEFT_X} / {@link #GROOVE_RIGHT_X}）。
 * 让开后的 0.1 像素缝正好露出凹槽本身，看起来就像真实屏蔽门上被竖向分缝切断的色带。
 * <p>
 * <b>为什么放在吊板这一格、而不是门上扇 / 玻璃上扇：</b>吊板是静止的；门扇/玻璃上扇的顶框
 * 会跟着门叶滑走（{@code RenderNanchangPSDDoor} 整体平移），色带画在上面开一次门就会裂成两半。
 * 吊板在门灯下面那一格，世界高度正好是「吊板底边 = 上扇顶边」，所以视觉上仍在门上、灯下。
 * <p>
 * <b>颜色：</b>每帧走 {@link PsdLineColor}（MTR 线路色）。线路颜色一变，
 * {@link PsdLineColor#tick()} 会在同一个客户端 tick 内清掉整张颜色缓存，
 * 所以左右两块吊板、门洞和玻璃墙都是<b>同一帧</b>换色（不会出现右侧比左侧慢 2 秒）。
 * <p>
 * <b>不自发光：</b>光照用 BER 传进来的 {@code packedLight}（和普通方块模型一样受环境光/昼夜影响），
 * 不写 {@code 0xF000F0}。顶点色就是线路色，贴图是 1×1 纯白；最终颜色 =
 * 线路色 × 顶点法线的方向光（shader 里的 {@code minecraft_mix_light}）× {@code packedLight}。
 * 方向光这一段必须和 MTR 的色带用同一个正面法线，否则会比 MTR 暗约 29%（见 {@code render} 内注释）。
 * <p>
 * overlay 必须用 {@link OverlayTexture#NO_OVERLAY}：{@code (0,0)} 是「受伤红」overlay，
 * 会把整条色带染红（站名牌当年踩过这个坑，见 {@code RenderNanchangPSDDiaoban} 的注释）。
 */
public final class PsdLineBand {

    private static final float BAND_Y0 = 0.0F;
    private static final float BAND_Y1 = 1.0F / 16.0F;

    /**
     * 倒角正面在 y=0 / y=1 处的 z（按源模型旋转后算出来的精确值）。
     * 色带就画在<b>这个平面上，一点都不外凸</b>：之前为了躲 z-fighting 往外推了 0.15 像素，
     * 结果看起来像悬在吊板前面。现在改用 {@link RenderType#entityCutoutNoCullZOffset} 的
     * 「视图空间 z 偏移」来抢深度（原版名牌/告示牌用的就是这招），几何上完全落在倒角面上，
     * 既不悬空、也不穿模。
     */
    private static final float CHAMFER_Z_AT_Y0 = 5.1997F / 16.0F;
    private static final float CHAMFER_Z_AT_Y1 = 5.6141F / 16.0F;

    private static final float BAND_Z0 = CHAMFER_Z_AT_Y0;
    private static final float BAND_Z1 = CHAMFER_Z_AT_Y1;

    /**
     * 正面色带沿倒角法线往外的微调量（模型像素），和回廊侧一致。
     * <p>
     * 色带顶点正好落在 22.5° 倒角面上（和模型面共面）。共面时深度全靠
     * {@code VIEW_OFFSET_Z_LAYERING} 按视线方向拉一把 —— 它是沿**视线方向**偏移的，
     * 斜着看时投影到面法线上的有效距离趋近 0，于是色带会随视角越来越淡、最后被模型面吃掉
     * （用户 20261115：「吊板上斜着看色带会逐渐消失」）。
     * 沿法线外挪 0.02 像素（1/800 格）就有了和视角无关的固定间距，肉眼看不出来。
     */
    private static final float BAND_LIFT_PX = 0.02F;
    /** 倒角面法线的水平分量（cos22.5）与竖直分量（-sin22.5）。 */
    private static final float CHAMFER_NORMAL_H = 0.92388F;
    private static final float CHAMFER_NORMAL_V = -0.38268F;

    /** 吊板最外侧那条深色竖凹槽的宽度（像素）：色带要从这一端让开这么多。 */
    public static final float GROOVE_LEFT_X = 0.1F / 16.0F;
    public static final float GROOVE_RIGHT_X = 15.9F / 16.0F;

    private static final int OVERLAY_U = OverlayTexture.NO_OVERLAY & 0xFFFF;
    private static final int OVERLAY_V = (OverlayTexture.NO_OVERLAY >> 16) & 0xFFFF;

    /** 1×1 纯白贴图：颜色全部由顶点色给，纹理只负责让 shader 有东西取样。 */
    private static ResourceLocation whiteTexture;

    /**
     * 色带用的 {@link RenderType} 只建一次。
     * <p>
     * {@link RenderType#entityCutoutNoCullZOffset(ResourceLocation)} 每调用一次都会 new 一个
     * {@code CompositeRenderType}；而 {@code MultiBufferSource} 是按实例区分的批次，
     * 每帧每块吊板新建一个就等于每帧多出一批 draw call（还会让光影批处理多攒一份状态）。
     * 贴图位置是固定的（资源重载后仍按同名重新注册），所以渲染类型可以安全复用。
     */
    private static RenderType bandRenderType;

    private static RenderType bandRenderType(ResourceLocation texture) {
        RenderType type = bandRenderType;
        if (type == null) {
            type = RenderType.entityCutoutNoCullZOffset(texture);
            bandRenderType = type;
        }
        return type;
    }

    private static final Vector3f NORMAL = new Vector3f();

    /**
     * 四个朝向的 y 旋转预先建好。
     * <p>
     * {@code Axis.YP.rotationDegrees()} 每次调用都会 {@code new Quaternionf()}，而 BER 是
     * 「每帧 × 每块吊板 / 玻璃吊板」的热路径，这里把它固定成 4 个常量，省掉每帧的临时对象。
     */
    private static final org.joml.Quaternionf[] Y_ROTATIONS = new org.joml.Quaternionf[4];

    static {
        for (int i = 0; i < Y_ROTATIONS.length; i++) {
            Y_ROTATIONS[i] = new org.joml.Quaternionf()
                    .rotationY((float) Math.toRadians(-90.0D * i));
        }
    }

    private PsdLineBand() {
    }

    /** 按 yRot（0 / 90 / 180 / 270）把吊板转到世界朝向，复用预建的四元数，不每帧 new。 */
    static void rotateY(PoseStack poseStack, int yRot) {
        poseStack.mulPose(Y_ROTATIONS[yRot / 90]);
    }

    /**
     * 在吊板/玻璃吊板的 BER 里调用，按该方块的朝向把色带画在自己的格子里。
     *
     * @param pos  方块实体自己的位置（用来查 MTR 站台/线路色）
     * @param state 该方块的状态（取 {@code facing}）
     * @param packedLight BER 传进来的真实光照（保证不自发光）
     * @param x0   色带左端（方块局部坐标，0~1）；有深色竖凹槽的一侧要传 {@link #GROOVE_LEFT_X}
     * @param x1   色带右端；有深色竖凹槽的一侧要传 {@link #GROOVE_RIGHT_X}
     */
    public static void render(PoseStack poseStack, MultiBufferSource bufferSource,
                              BlockPos pos, BlockState state, int packedLight, float x0, float x1) {
        int color = PsdLineColor.at(pos);
        if (color == PsdLineColor.NONE) {
            return;
        }
        ResourceLocation texture = whiteTexture();
        if (texture == null || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return;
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
        rotateY(poseStack, yRot);
        poseStack.translate(-0.5D, -0.5D, -0.5D);

        // 法线必须用**正面朝向**（本地 +z，经 PoseStack 变换），不能用倒角面的真实法线。
        //
        // 根因（2026-11-10，反汇编 1.20.1 shader 后确认）：`entityCutout*` 系列用的
        // `rendertype_entity_cutout_no_cull_z_offset.vsh` 里有一句
        // `vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, Color)`，
        // 顶点色会再乘一个由法线算出来的方向光：
        //     lightAccum = min(1, (max(0, dot(L0,N)) + max(0, dot(L1,N))) * 0.6 + 0.4)
        // 默认 L0=(0.2,1,-0.7)、L1=(-0.2,1,0.7)（已归一化）。
        // 倒角法线 N=(0,-0.383,0.924) 时只有 L1 有一点正投影，lightAccum≈0.53；
        // 而 MTR 的色带走 `IDrawing.drawTexture(..., facing, ...)`，法线是正面水平法线
        // (0,0,1)，lightAccum≈0.74。两者相差约 29%，这就是「我们的色带比 MTR 暗一截」。
        // 所以这里照抄 MTR：几何仍贴在倒角面上，但法线给正面方向，亮度就与 MTR 完全一致。
        NORMAL.set(0.0F, 0.0F, 1.0F);
        poseStack.last().normal().transform(NORMAL);
        float len = (float) Math.sqrt(NORMAL.x() * NORMAL.x() + NORMAL.y() * NORMAL.y() + NORMAL.z() * NORMAL.z());
        if (len > 1.0E-4F) {
            NORMAL.div(len);
        }

        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        // 顶点色只给线路原色；方向光由上面的法线交给 shader 计算（和 MTR 同一条链路），
        // 再乘 packedLight 的环境光。不要再手动乘 0.8/0.6 之类的面明暗，
        // 否则会和 shader 的方向光叠加，又暗回去。

        Matrix4f matrix = poseStack.last().pose();
        // ZOffset 版本用「视图空间 z 偏移」抢深度，色带可以贴着倒角面；
        // 再沿面法线外挪 BAND_LIFT_PX，斜着看时才不会被模型面逐渐吃掉（见 BAND_LIFT_PX）。
        float liftZ = CHAMFER_NORMAL_H * BAND_LIFT_PX / 16.0F;
        float liftY = CHAMFER_NORMAL_V * BAND_LIFT_PX / 16.0F;
        float y0 = BAND_Y0 + liftY;
        float y1 = BAND_Y1 + liftY;
        float z0 = BAND_Z0 + liftZ;
        float z1 = BAND_Z1 + liftZ;
        VertexConsumer consumer = bufferSource.getBuffer(bandRenderType(texture));
        // 绕序：左下 → 左上 → 右上 → 右下；ZOffset 版不做背面剔除，法线由上面显式给
        vertex(consumer, matrix, x0, y0, z0, red, green, blue, packedLight);
        vertex(consumer, matrix, x0, y1, z1, red, green, blue, packedLight);
        vertex(consumer, matrix, x1, y1, z1, red, green, blue, packedLight);
        vertex(consumer, matrix, x1, y0, z0, red, green, blue, packedLight);

        poseStack.popPose();
    }

    /**
     * 回廊侧色带沿倒角法线往外的微调量（模型像素）。
     * <p>
     * 色带的四个顶点正好落在 22.5° 倒角面上，和模型面**共面**（数值上还偏里约 0.001 像素）。
     * 共面时深度比较全靠 {@code VIEW_OFFSET_Z_LAYERING} 按视线方向拉一把，某些视角/距离下
     * 会被模型面抢掉，表现为「插入站台那一侧的色带在某些角度消失」（用户 20261114）。
     * 沿法线外挪 0.02 像素（1/800 格）就能稳稳压在前面，肉眼完全看不出来，
     * 也不会有当年外推 0.15 像素那种「悬浮」感。
     */
    private static final float SIDE_BAND_LIFT_PX = 0.02F;

    /**
     * 角落吊板那一侧的短边色带：画在「转角回廊」的内侧斜面上（END_LEFT 朝 +X、END_RIGHT 朝 -X），
     * 底部同样跟着 22.5° 倒角往里收。
     *
     * @param xBottom  y=0 处的 x（方块局部坐标）
     * @param xTop     y=1/16 处的 x（22.5° 斜面，比 xBottom 收进约 0.414 像素）
     * @param z0       z 起点（和正面色带在转角处接上）
     * @param z1       z 终点（停在 15.9/16，避开后端 0.1 宽的黑色竖线）
     * @param positiveX 法线朝 +X（END_LEFT）还是 -X（END_RIGHT）
     */
    public static void renderSideBand(PoseStack poseStack, MultiBufferSource bufferSource,
                                      BlockPos pos, BlockState state, int packedLight,
                                      float xBottom, float xTop, float z0, float z1, boolean positiveX) {
        int color = PsdLineColor.at(pos);
        if (color == PsdLineColor.NONE) {
            return;
        }
        ResourceLocation texture = whiteTexture();
        if (texture == null || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return;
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
        rotateY(poseStack, yRot);
        poseStack.translate(-0.5D, -0.5D, -0.5D);

        // 和正面色带一致：法线用水平朝向（这里是 ±X），方向光才和 MTR 那条色带亮度一致。
        NORMAL.set(positiveX ? 1.0F : -1.0F, 0.0F, 0.0F);
        poseStack.last().normal().transform(NORMAL);
        float len = (float) Math.sqrt(NORMAL.x() * NORMAL.x() + NORMAL.y() * NORMAL.y() + NORMAL.z() * NORMAL.z());
        if (len > 1.0E-4F) {
            NORMAL.div(len);
        }

        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;

        // 沿倒角面的法线（±X 方向 cos22.5、-Y 方向 sin22.5）外挪一点点，
        // 避免和模型倒角面共面被抢深度。见 SIDE_BAND_LIFT_PX。
        float liftX = (positiveX ? 1.0F : -1.0F) * CHAMFER_NORMAL_H * SIDE_BAND_LIFT_PX / 16.0F;
        float liftY = CHAMFER_NORMAL_V * SIDE_BAND_LIFT_PX / 16.0F;

        Matrix4f matrix = poseStack.last().pose();
        VertexConsumer consumer = bufferSource.getBuffer(bandRenderType(texture));
        vertex(consumer, matrix, xBottom + liftX, BAND_Y0 + liftY, z0, red, green, blue, packedLight);
        vertex(consumer, matrix, xBottom + liftX, BAND_Y0 + liftY, z1, red, green, blue, packedLight);
        vertex(consumer, matrix, xTop + liftX, BAND_Y1 + liftY, z1, red, green, blue, packedLight);
        vertex(consumer, matrix, xTop + liftX, BAND_Y1 + liftY, z0, red, green, blue, packedLight);

        poseStack.popPose();
    }

    /**
     * {@code entityCutoutNoCull} 的顶点格式是 NEW_ENTITY（7 个元素），
     * 位置 / 颜色 / UV / overlay / 光照 / 法线 / padding 一个都不能少。
     * 1×1 白贴图，四个顶点统一点到 UV (0.5,0.5)。
     */
    private static void vertex(VertexConsumer consumer, Matrix4f matrix, float x, float y, float z,
                               int red, int green, int blue, int packedLight) {
        consumer.vertex(matrix, x, y, z)
                .color(red, green, blue, 255)
                .uv(0.5F, 0.5F)
                .overlayCoords(OVERLAY_U, OVERLAY_V)
                .uv2(packedLight)
                .normal(NORMAL.x(), NORMAL.y(), NORMAL.z())
                .endVertex();
    }

    /** 首次渲染时注册一张 1×1 纯白动态贴图（区块图集里的贴图不能直接给 entity 渲染类型用）。 */
    private static ResourceLocation whiteTexture() {
        Minecraft minecraft = Minecraft.getInstance();
        if (whiteTexture != null && minecraft.getTextureManager().getTexture(whiteTexture) != null) {
            // 资源重载（F3+T）后动态贴图会被释放，这里检测到没了就按同一个名字重新注册
            return whiteTexture;
        }

        NativeImage image = new NativeImage(NativeImage.Format.RGBA, 1, 1, true);
        image.setPixelRGBA(0, 0, 0xFFFFFFFF);
        DynamicTexture texture = new DynamicTexture(image);
        ResourceLocation location = NanchangMetro.id("psd_line_band_white");
        minecraft.getTextureManager().register(location, texture);
        whiteTexture = location;
        return location;
    }
}
