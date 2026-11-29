package com.nanchangmetro.block;

import com.nanchangmetro.compat.Mtr;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;

/**
 * 吊板指示灯的**模型提供者**，世界里不会出现这个方块，也没有物品。
 * <p>
 * 灯要**自发光**（像 MTR 的站台灯一样不受环境光影响），而吊板本体是区块渲染器画的普通方块，
 * 做不到"模型里一部分全亮"。所以灯从吊板模型里拆出来，注册一个只挂模型的小方块
 * （{@code facing × side × open} 16 个变体，每个只含那盏灯），
 * {@code RenderNanchangPSDDiaoban#renderLight} 按吊板的 facing/side 和门的开关状态取模型，
 * 用全亮光照（{@code 0xF000F0}）画出来。
 */
public class BlockNanchangPSDDiaobanLight extends Block {

    /** 灯开（true，亮黄）/ 灯关（false，暗黄）。 */
    public static final BooleanProperty OPEN = BooleanProperty.create("open");

    public BlockNanchangPSDDiaobanLight() {
        super(Properties.of().mapColor(MapColor.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(Mtr.SIDE, org.mtr.mod.block.IBlock.EnumSide.LEFT)
                .setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, Mtr.SIDE, OPEN);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }
}
