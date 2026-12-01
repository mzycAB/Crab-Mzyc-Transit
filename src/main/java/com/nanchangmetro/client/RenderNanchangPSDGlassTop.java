package com.nanchangmetro.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.nanchangmetro.block.BlockNanchangPSDGlass;
import com.nanchangmetro.block.BlockNanchangPSDGlassTop;
import com.nanchangmetro.block.PsdLine;
import com.nanchangmetro.block.TileEntityNanchangPSDGlassTop;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 玻璃吊板的 BER：只画底下那条 1 像素线路色带（{@link PsdLineBand}）。
 * <p>
 * 玻璃墙本身（{@link com.nanchangmetro.block.BlockNanchangPSDGlass}）是纯静态模型，没有 BER；
 * 色带挂在顶上这一格吊板上，既静止又和门洞吊板同一高度，整条墙拼起来才是连续的一条线。
 */
public class RenderNanchangPSDGlassTop implements BlockEntityRenderer<TileEntityNanchangPSDGlassTop> {

    public RenderNanchangPSDGlassTop(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TileEntityNanchangPSDGlassTop tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();
        if (!(state.getBlock() instanceof BlockNanchangPSDGlassTop)) {
            return;
        }
        // 玻璃吊板模型外侧的深色竖凹槽：left / single / end_right 在左边，right / end_left 在右边，
        // middle 两端都没有。色带按 side 让开对应那一端的 0.1 像素，不盖住凹槽；
        // 尾端已经吸附（welded）时那一侧没有凹槽，色带要一直铺到方块边缘和邻居接上。
        BlockNanchangPSDGlass.GlassSide side = state.getValue(BlockNanchangPSDGlass.SIDE);
        boolean welded = state.getValue(BlockNanchangPSDGlassTop.CONNECTED);
        float x0;
        float x1;
        switch (side) {
            case LEFT -> {
                x0 = PsdLineBand.GROOVE_LEFT_X;
                x1 = 1.0F;
            }
            case RIGHT -> {
                x0 = 0.0F;
                x1 = PsdLineBand.GROOVE_RIGHT_X;
            }
            case SINGLE -> {
                x0 = PsdLineBand.GROOVE_LEFT_X;
                x1 = PsdLineBand.GROOVE_RIGHT_X;
            }
            case END_LEFT -> {
                // 正面只画到转角回廊起点 x=5.2；right 侧的黑色竖线在 15.9
                x0 = 5.2F / 16.0F;
                x1 = welded ? 1.0F : PsdLineBand.GROOVE_RIGHT_X;
            }
            case END_RIGHT -> {
                // 正面从转角回廊起点 x=10.8 往回画；left 侧的黑色竖线在 0.1
                x0 = welded ? 0.0F : PsdLineBand.GROOVE_LEFT_X;
                x1 = 10.8F / 16.0F;
            }
            default -> {
                x0 = 0.0F;
                x1 = 1.0F;
            }
        }
        PsdLineBand.render(poseStack, bufferSource, tileEntity.getBlockPos(), state, packedLight, x0, x1);

        // 转角回廊那一侧也要有色带（正面那条只覆盖到回廊起点）。内侧面是 22.5° 斜面，
        // x 随 y 收进 0.414 像素；z 停在 15.9，避开后端的黑色竖线。
        if (side == BlockNanchangPSDGlass.GlassSide.END_LEFT) {
            PsdLineBand.renderSideBand(poseStack, bufferSource, tileEntity.getBlockPos(), state, packedLight,
                    5.199F / 16.0F, 5.613F / 16.0F, 5.0F / 16.0F, 15.9F / 16.0F, true);
        } else if (side == BlockNanchangPSDGlass.GlassSide.END_RIGHT) {
            PsdLineBand.renderSideBand(poseStack, bufferSource, tileEntity.getBlockPos(), state, packedLight,
                    10.801F / 16.0F, 10.387F / 16.0F, 5.0F / 16.0F, 15.9F / 16.0F, false);
        }

        // 南昌实拍版式的牌子（参照 MTR psd_top 的 ARROW / ROUTE + RenderRouteBase 的切片做法）：
        //   单个玻璃（single / 未吸附）不显示；焊成 2 格以上才显示。
        //   **整排焊接段共用一幅图**：每格只画自己那一竖条（UV 按 i/N 切），拼起来才是一整幅、
        //   居中的牌子 —— 3 格焊在一起，图的中心就落在中间那格（用户 20261116 截图要求）。
        //   牌面 = 吊板正面**下格板**（中间那道横线以下）y 3.0/16 ~ 8.9/16，和上格板无关。
        //   内容按南昌地铁的排法：**门吊板 = 当前站**，玻璃吊板 = 前往 / 线路图，
        //   沿站台一段一段 1、2、1、2 交替（以玻璃边缘为界，见 PsdLine#glassSegmentIndex）。
        // 转角吊板（END_LEFT / END_RIGHT）是回廊斜面，不参与「前往 / 线路图」的绘制，
        // 也不算进整排切片（见 PsdLine.isSignGlassTop）。
        boolean corner = side == BlockNanchangPSDGlass.GlassSide.END_LEFT
                || side == BlockNanchangPSDGlass.GlassSide.END_RIGHT;
        // 「显示过牌子」的粘性标记（用户 20261119，仿 MTR）：
        //   · 焊成 ≥2 格时 {@link BlockNanchangPSDGlassTop#SIGNED} 被置 true；
        //   · 之后就算拆到只剩这一块（side 变回 single、整排长度 1）也继续画 —— 内容按 1 格宽压缩；
        //   · 新放的独立一块 SIGNED=false 且不是焊着的 → 什么都不画（刷单块也刷不出来）。
        boolean signed = state.getValue(BlockNanchangPSDGlassTop.SIGNED);
        boolean showSign = !corner
                && (signed || (welded && side != BlockNanchangPSDGlass.GlassSide.SINGLE));
        if (showSign) {
            // 显示变体（用户 20261118 / 20261119）：目的地玻璃整段只画「往XX方向」、
            // 线路图玻璃整段只画线路图、无信息玻璃**什么都不画**（线路色带上面已经画过了），
            // 混合玻璃沿用原来的 1、2 交替排布。
            BlockNanchangPSDGlass.SignMode mode = BlockNanchangPSDGlass.signModeAt(state);
            if (mode == BlockNanchangPSDGlass.SignMode.NONE) {
                return;
            }
            int[] run = PsdLine.glassTopRun(tileEntity.getLevel(), tileEntity.getBlockPos(), state);
            boolean direction;
            if (mode == BlockNanchangPSDGlass.SignMode.DEST) {
                direction = true;
            } else if (mode == BlockNanchangPSDGlass.SignMode.ROUTE) {
                direction = false;
            } else {
                direction = PsdLine.glassSegmentIndex(tileEntity.getLevel(),
                        tileEntity.getBlockPos(), state) % 2 == 0;
            }
            if (direction) {
                // 「终点站 / Terminus」只按「本站是不是线路终点站」决定（用户 20261123 晚）：
                // 目的地（DEST）玻璃在中间站照常显示「往XX方向 / 下一站」，不许固定显示终点站牌。
                NcmSignBoards.renderDirectionRun(poseStack, bufferSource, state, tileEntity.getBlockPos(),
                        packedLight, run[0], run[1],
                        state.getValue(BlockNanchangPSDGlassTop.ARROW_DIRECTION));
            } else {
                // 刷子档位传给线路图：刷到与行车方向相反的那一档 → 线路图反向（站序倒排，
                // 和 MTR 的 RenderRouteBase#render 里 arrowDirection 决定 reversed 同一套机制）
                NcmSignBoards.renderMapRun(poseStack, bufferSource, state, tileEntity.getBlockPos(),
                        packedLight, run[0], run[1],
                        state.getValue(BlockNanchangPSDGlassTop.ARROW_DIRECTION));
            }
        }
    }

    @Override
    public int getViewDistance() {
        return 128;
    }
}
