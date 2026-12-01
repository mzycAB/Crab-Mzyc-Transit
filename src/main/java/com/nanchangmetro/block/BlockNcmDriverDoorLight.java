package com.nanchangmetro.block;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;

/**
 * 司机门吊板门灯的**模型提供者**，世界里不会出现这个方块，也没有物品。
 * <p>
 * 和屏蔽门吊板指示灯完全同一套做法：吊板本体交给区块渲染器，门灯由
 * {@code RenderNcmDriverDoorTop} 取这里的开 / 关模型，用 {@code 0xF000F0} 全亮画出来，
 * 这样灯亮的时候不受环境光/昼夜影响，灯灭的时候仍按真实光照显示。
 */
public class BlockNcmDriverDoorLight extends Block {

    /** true = 灯开（亮），false = 灯关（暗）。 */
    public static final BooleanProperty OPEN = BooleanProperty.create("open");

    public BlockNcmDriverDoorLight() {
        super(Properties.of().mapColor(MapColor.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, OPEN);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }
}
