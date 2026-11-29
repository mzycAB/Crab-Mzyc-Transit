package com.nanchangmetro.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.block.BlockNcmDriverDoorLight;
import com.nanchangmetro.block.BlockNcmDriverDoorTop;
import com.nanchangmetro.block.TileEntityNcmDriverDoorTop;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 司机门吊板的门灯渲染器。
 * <p>
 * 照搬屏蔽门吊板指示灯（{@code RenderNanchangPSDDiaoban#renderLight}）的亮度逻辑：
 * <ul>
 *   <li>全开 —— 灯开贴图 + {@code 0xF000F0} 全亮；</li>
 *   <li>开 / 关动作中 —— 500ms 亮（全亮）/ 500ms 灭（灯关 + 真实光照）；</li>
 *   <li>全关 —— 灯关贴图 + 真实光照。</li>
 * </ul>
 * 吊板本体仍是区块渲染器画的普通方块模型，这里只额外画中间那盏灯。
 */
public class RenderNcmDriverDoorTop implements BlockEntityRenderer<TileEntityNcmDriverDoorTop> {

    private static final Direction[] DIRECTIONS = Direction.values();
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Map<BlockState, List<BakedQuad>> LIGHT_QUADS = new HashMap<>();
    /**
     * 灯方块状态缓存：BER 每帧每吊板都构造一次 {@code defaultBlockState().setValue(...)}
     * （两次 setValue 各建一个属性映射）。组合只有 facing 6 × 开关 2 = 12 种，
     * 按 (facing.ordinal, lit) 存进数组，命中后零分配。
     * ★ 注意键必须含 lit（门灯动画时每帧变化），不能只按吊板 state 缓存，
     * 否则第一帧的亮灭会被冻结、门灯不闪。
     */
    private static final BlockState[] LIGHT_STATES = new BlockState[Direction.values().length * 2];

    public RenderNcmDriverDoorTop(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TileEntityNcmDriverDoorTop tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();

        float progress = tileEntity.doorProgress();
        boolean lit;
        if (progress < 0.0F) {
            lit = state.getValue(BlockNcmDriverDoorTop.OPEN);
        } else {
            boolean fullyOpen = progress >= 0.999F;
            boolean moving = progress > 0.0F && !fullyOpen;
            boolean blinkPhase = (System.currentTimeMillis() / 500L) % 2L == 0L;
            lit = fullyOpen || (moving && blinkPhase);
        }

        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        int lightIdx = facing.ordinal() * 2 + (lit ? 1 : 0);
        BlockState lightState = LIGHT_STATES[lightIdx];
        if (lightState == null) {
            lightState = ModRegistry.DRIVER_DOOR_LIGHT.get().defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                    .setValue(BlockNcmDriverDoorLight.OPEN, lit);
            LIGHT_STATES[lightIdx] = lightState;
        }

        // 线路色带：和屏蔽门吊板完全同一套（吊板底部 1 像素、沿 22.5° 倒角面），
        // 司机门吊板模型的倒角/纹理坐标与 ncm_psd_diaoban_*_body 一致，所以直接用 PsdLineBand。
        // 站台区域内才画（颜色来自 MTR 线路），站台外为空 —— 需要时用石斧「传染」补上。
        // 吊板模型两端各有一列深色竖凹槽（x0~0.1 / x15.9~16，见 ncm_driver_door_top_body.json
        // 的第 5~7、10~12 个元素），色带必须两端都让开，否则会盖住相邻吊板之间的竖向缝隙。
        PsdLineBand.render(poseStack, bufferSource, tileEntity.getBlockPos(), state, packedLight,
                PsdLineBand.GROOVE_LEFT_X, PsdLineBand.GROOVE_RIGHT_X);

        List<BakedQuad> quads = lightQuads(lightState);
        if (quads.isEmpty()) {
            return;
        }

        VertexConsumer consumer = bufferSource.getBuffer(RenderType.cutout());
        PoseStack.Pose pose = poseStack.last();
        int light = lit ? 0xF000F0 : packedLight;
        for (int i = 0, size = quads.size(); i < size; i++) {
            consumer.putBulkData(pose, quads.get(i), 1.0F, 1.0F, 1.0F, 1.0F, light, packedOverlay);
        }
    }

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

    /** 资源 / 模型重载后作废（旧 quad 指向旧图集）。 */
    public static void invalidateModels() {
        LIGHT_QUADS.clear();
    }

    @Override
    public int getViewDistance() {
        return 128;
    }
}
