package com.nanchangmetro.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * MTR 3 → MTR 4 的少量桥接工具。
 * <p>
 * MTR 4 把方块状态属性、玩家 / 世界 / 坐标全部包进了 {@code org.mtr.mapping} 的 holder 类型。
 * 本模组大部分方块是原生 Minecraft 方块（不继承 MTR），这类代码里只需要：
 * <ul>
 *   <li>拿到 MTR 属性对应的原生 {@code Property}（{@code .data}）；</li>
 *   <li>在调用 MTR 的静态工具（onBreakCreative / getVoxelShapeByDirection / getSideDirection）时
 *       把原生对象包一层。</li>
 * </ul>
 * 统一放在这里，渲染 / 方块逻辑本身完全不用改写成 mapping 风格。
 */
public final class Mtr {

    /** MTR 的 left/right 侧属性（原生）。 */
    public static final EnumProperty<org.mtr.mod.block.IBlock.EnumSide> SIDE =
            org.mtr.mod.block.IBlock.SIDE.data;

    /** MTR 的上下半格属性（原生）。 */
    public static final EnumProperty<org.mtr.mod.block.IBlock.DoubleBlockHalf> HALF =
            org.mtr.mod.block.IBlock.HALF.data;

    /** 屏蔽门「已解锁」属性（原生）。 */
    public static final BooleanProperty UNLOCKED =
            org.mtr.mod.block.BlockPSDAPGDoorBase.UNLOCKED.data;

    /** MTR 方块的朝向属性（原生）。 */
    public static final DirectionProperty FACING =
            org.mtr.mapping.mapper.DirectionHelper.FACING.data;

    private Mtr() {
    }

    public static boolean isLeft(BlockState state) {
        return state.getValue(SIDE) == org.mtr.mod.block.IBlock.EnumSide.LEFT;
    }

    /** 门在两格宽门洞里朝伙伴那一侧的方向（MTR 的 IBlock#getSideDirection）。 */
    public static Direction sideDirection(BlockState state) {
        return org.mtr.mod.block.IBlock.getSideDirection(new org.mtr.mapping.holder.BlockState(state)).data;
    }

    public static VoxelShape voxelShapeByDirection(double x1, double y1, double z1,
                                                   double x2, double y2, double z2, Direction facing) {
        return org.mtr.mod.block.IBlock.getVoxelShapeByDirection(x1, y1, z1, x2, y2, z2,
                org.mtr.mapping.holder.Direction.convert(facing)).data;
    }

    /** 创造模式移除：{@code setBlock(AIR, 35)}，不掉落并补破碎特效。 */
    public static void onBreakCreative(Level level, Player player, BlockPos pos) {
        org.mtr.mod.block.IBlock.onBreakCreative(new org.mtr.mapping.holder.World(level),
                player == null ? null : new org.mtr.mapping.holder.PlayerEntity(player),
                new org.mtr.mapping.holder.BlockPos(pos));
    }

    public static boolean isBrush(ItemStack stack) {
        return !stack.isEmpty() && stack.is(org.mtr.mod.Items.BRUSH.get().data);
    }

    /** MTR 4 的司机钥匙拆成了普通 / 高级 / 创造三把，任意一把都算。 */
    public static boolean isDriverKey(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(org.mtr.mod.Items.BASIC_DRIVER_KEY.get().data)
                || stack.is(org.mtr.mod.Items.ADVANCED_DRIVER_KEY.get().data)
                || stack.is(org.mtr.mod.Items.CREATIVE_DRIVER_KEY.get().data));
    }

    /** 原生方块实体类型 → MTR mapping 包装（MTR 4 的方块实体基类构造参数）。 */
    public static <T extends org.mtr.mapping.holder.BlockEntityAbstractMapping>
    org.mtr.mapping.holder.BlockEntityType<T> blockEntityType(
            net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        return new org.mtr.mapping.holder.BlockEntityType<>(type);
    }
}
