package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockSettings;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.BlockView;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Item;
import org.mtr.mapping.holder.Property;
import org.mtr.mapping.holder.ShapeContext;
import org.mtr.mapping.holder.VoxelShape;
import org.mtr.mapping.holder.VoxelShapes;
import org.mtr.mapping.holder.WorldAccess;
import org.mtr.mod.block.IBlock;
import org.mtr.mod.block.PlatformHelper;

import java.util.EnumMap;
import java.util.Map;

/**
 * 南昌地铁「站台方块（南昌）」：MTR 4 原版 {@code mtr:platform} / {@code mtr:platform_indented} 的复制品。
 * <p>
 * 继承 MTR 4 的 {@link org.mtr.mod.block.BlockPlatform}，保留原版站台的全部联动：
 * <ul>
 *   <li>{@code facing} / {@code door_type} / {@code side} 属性由基类维护（列车判定要用）；</li>
 *   <li>外观不跟 {@code door_type} 变：blockstate 三个变体都指向南昌站台模型；</li>
 *   <li>碰撞箱与模型对齐（内凹版 0~13 实心、6~16 进深 + 13~16 顶板）。</li>
 * </ul>
 * MTR 4 的方块虚方法使用 mapping 包装类型，这里按同样的签名改写；几何计算仍然走
 * {@link IBlock#getVoxelShapeByDirection}，和基类逐项一致。
 */
public class BlockNcmPlatform extends org.mtr.mod.block.BlockPlatform {

    /**
     * 内凹版的四向碰撞箱，按 facing 查表。
     * <p>
     * 基类每次 {@code getOutlineShape2} 都现算 {@code VoxelShapes.union(...)}，而它在热路径上
     * （射线追踪 / 实体碰撞每帧每实体都会问），站台又常成排铺几十格，所以一次性算好。
     */
    private static final Map<Direction, VoxelShape> INDENTED_SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            INDENTED_SHAPES.put(facing, VoxelShapes.union(
                    IBlock.getVoxelShapeByDirection(0.0D, 0.0D, 6.0D, 16.0D, 13.0D, 16.0D, facing),
                    org.mtr.mapping.holder.Block.createCuboidShape(0.0D, 13.0D, 0.0D, 16.0D, 16.0D, 16.0D)));
        }
    }

    /** 与构造参数同一个值：基类把它存成 private，子类要判断形状得自己留一份。 */
    private final boolean indented;

    public BlockNcmPlatform(BlockSettings settings, boolean indented) {
        super(settings, indented);
        this.indented = indented;
    }

    /** 内凹版直接返回预计算的形状；普通版（整格）仍走基类。 */
    @Override
    public VoxelShape getOutlineShape2(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        if (!indented) {
            return super.getOutlineShape2(state, world, pos, context);
        }
        final VoxelShape shape = INDENTED_SHAPES.get(IBlock.getStatePropertySafe(state, FACING));
        return shape == null ? INDENTED_SHAPES.get(Direction.NORTH) : shape;
    }

    /**
     * 清掉「门洞两侧」的箭头（{@code side=1/4}），只保留门正下方那几格的箭头（{@code side=2/3}）。
     * <p>
     * MTR 的门洞只有 1 格宽，它的箭头画在门洞两侧；南昌屏蔽门是 2 格宽，箭头只该出现在
     * 门洞正下方。side 语义与基类完全一致，清掉 1/4 不会影响 door_type 与 facing。
     */
    @Override
    public BlockState getStateForNeighborUpdate2(BlockState state, Direction direction, BlockState neighborState,
                                                 WorldAccess world, BlockPos pos, BlockPos neighborPos) {
        final BlockState updated = super.getStateForNeighborUpdate2(state, direction, neighborState, world, pos, neighborPos);
        final int side = IBlock.getStatePropertySafe(updated, PlatformHelper.SIDE);
        return side == 1 || side == 4
                ? updated.with(new Property<>(PlatformHelper.SIDE.data), 0)
                : updated;
    }

    @Override
    public Item asItem2() {
        return new Item(ModRegistry.platformItem(this));
    }
}
