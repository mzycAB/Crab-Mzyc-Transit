package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * 玻璃吊板（{@link BlockNanchangPSDGlassTop}）的方块实体。
 * <p>
 * 它不存任何数据，只是给 {@code RenderNanchangPSDGlassTop} 这个 BER 提供挂载点：
 * 吊板底下那条 1 像素线路色带要每帧按当前 MTR 线路色重画，纯方块模型做不到动态换色。
 * 方块本身的模型仍由区块渲染器正常绘制（没有覆写 {@code getRenderShape}）。
 */
public class TileEntityNanchangPSDGlassTop extends BlockEntity {

    /**
     * 渲染包围盒只算一次。色带完全落在这一格内（x 0~1、y 0~1/16、z 5.2/16~5.6/16），
     * 留 0.1 格余量只为抵消浮点误差；原来 inflate(1,1,1) 让体积大了约 16 倍，
     * 远处/侧后方的玻璃吊板会白白通过视锥测试、每帧跑一遍 BER。
     */
    private final AABB renderBox;

    public TileEntityNanchangPSDGlassTop(BlockPos pos, BlockState state) {
        super(ModRegistry.PSD_GLASS_TOP_BE.get(), pos, state);
        this.renderBox = new AABB(pos).inflate(0.1D, 0.1D, 0.1D);
    }

    @Override
    public AABB getRenderBoundingBox() {
        return renderBox;
    }
}
