package com.nanchangmetro.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * MTR 桥接工具（MTR 4.1 / Minecraft 1.21.1）。
 * <p>
 * MTR 4.1 起<b>移除了 {@code org.mtr.mapping} 抽象层</b>，方块状态属性与玩家 / 世界 / 坐标
 * 全部改回原版类型，因此这里只剩「把 MTR 的常量与方法转成本模组用得到的几个入口」：
 * <ul>
 *   <li>MTR 的共享属性（{@code SIDE} / {@code HALF} / {@code UNLOCKED}）现在本身就是原版
 *       {@code EnumProperty} / {@code BooleanProperty}，直接引用，不再需要 {@code .data} 解包；</li>
 *   <li>MTR 的静态工具（{@code getSideDirection} / {@code getVoxelShapeByDirection} /
 *       {@code playerWillDestroyCreative}）也都改成收原版对象，直接调用即可。</li>
 * </ul>
 * 保留这个类只为「一处集中记录 MTR 的对外契约」，方块与渲染代码照旧调用，便于版本再变时单点修改。
 */
public final class Mtr {

    /** MTR 的 left/right 侧属性。 */
    public static final EnumProperty<org.mtr.block.IBlock.EnumSide> SIDE = org.mtr.block.IBlock.SIDE;

    /** MTR 的上下半格属性。 */
    public static final EnumProperty<org.mtr.block.IBlock.DoubleBlockHalf> HALF = org.mtr.block.IBlock.HALF;

    /** 屏蔽门「已解锁」属性。 */
    public static final BooleanProperty UNLOCKED = org.mtr.block.BlockPSDAPGDoorBase.UNLOCKED;

    /** 朝向属性（MTR 与 MTR 风格的方块统一使用原版的 facing）。 */
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    private Mtr() {
    }

    public static boolean isLeft(BlockState state) {
        return state.getValue(SIDE) == org.mtr.block.IBlock.EnumSide.LEFT;
    }

    /** 门在两格宽门洞里朝伙伴那一侧的方向（MTR 的 IBlock#getSideDirection）。 */
    public static Direction sideDirection(BlockState state) {
        return org.mtr.block.IBlock.getSideDirection(state);
    }

    public static VoxelShape voxelShapeByDirection(double x1, double y1, double z1,
                                                   double x2, double y2, double z2, Direction facing) {
        return org.mtr.block.IBlock.getVoxelShapeByDirection(x1, y1, z1, x2, y2, z2, facing);
    }

    /** 创造模式移除：{@code setBlock(AIR, 35)}，不掉落并补破碎特效。 */
    public static void onBreakCreative(Level level, Player player, BlockPos pos) {
        if (player != null) {
            org.mtr.block.IBlock.playerWillDestroyCreative(level, player, pos);
        }
    }

    public static boolean isBrush(ItemStack stack) {
        return !stack.isEmpty() && stack.is(org.mtr.registry.Items.BRUSH.get());
    }

    /** MTR 的司机钥匙拆成了普通 / 高级 / 创造三把，任意一把都算。 */
    public static boolean isDriverKey(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(org.mtr.registry.Items.BASIC_DRIVER_KEY.get())
                || stack.is(org.mtr.registry.Items.ADVANCED_DRIVER_KEY.get())
                || stack.is(org.mtr.registry.Items.CREATIVE_DRIVER_KEY.get()));
    }
}
