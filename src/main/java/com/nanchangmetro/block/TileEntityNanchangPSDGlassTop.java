package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 玻璃吊板（{@link BlockNanchangPSDGlassTop}）的方块实体。
 * <p>
 * 它不存任何数据，只是给 {@code RenderNanchangPSDGlassTop} 这个 BER 提供挂载点：
 * 吊板底下那条 1 像素线路色带要每帧按当前 MTR 线路色重画，纯方块模型做不到动态换色。
 * 方块本身的模型仍由区块渲染器正常绘制（没有覆写 {@code getRenderShape}）。
 */
public class TileEntityNanchangPSDGlassTop extends BlockEntity {

    // 注：Fabric 1.20.4 的 BlockEntity 没有 getRenderBoundingBox() 这个视锥剔除钩子，
    // 剔除由 BER 的 getViewDistance()（RenderNanchangPSDGlassTop 里已是 128 格）负责；
    // 原来只留 0.1 格余量的 AABB 没有挂载点，20261129 起不再构造
    // （色带完全落在这一格内：x 0~1、y 0~1/16、z 5.2/16~5.6/16）。

    public TileEntityNanchangPSDGlassTop(BlockPos pos, BlockState state) {
        super(ModRegistry.PSD_GLASS_TOP_BE.get(), pos, state);
    }
}
