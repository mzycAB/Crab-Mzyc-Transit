package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 南昌地铁屏蔽门门扇（MTR 4 版）。
 * <p>
 * 依旧继承 MTR 的 {@code BlockPSDDoor}：MTR 4 的列车开关门仍然是按
 * {@code BlockPSDAPGDoorBase} 的类型 + 方块实体上的门开度驱动的，继承后
 * 「列车到站 → 门开合」这条链路一行都不用自己写。几何仍然由
 * {@code RenderNanchangPSDDoor} 画（门扇要滑动，不能进区块渲染器）。
 * <p>
 * MTR 4 把方块虚方法全部换成了 mapping 包装类型（{@code onBreak2} / {@code asItem2} 等），
 * 这里只实现必须改的四处：方块实体、物品、掉落、创造模式整对移除。
 */
public class BlockNanchangPSDDoor extends org.mtr.mod.block.BlockPSDDoor {

    public BlockNanchangPSDDoor() {
        // style 只决定 MTR 自己的贴图与物品，两者都被本模组覆写
        super(0);
    }

    @Override
    public org.mtr.mapping.mapper.BlockEntityExtension createBlockEntity(
            org.mtr.mapping.holder.BlockPos pos, org.mtr.mapping.holder.BlockState state) {
        return new TileEntityNanchangPSDDoor(pos.data, state.data);
    }

    @Override
    public org.mtr.mapping.holder.Item asItem2() {
        return new org.mtr.mapping.holder.Item(ModRegistry.PSD_DOOR_ITEM.get());
    }

    /**
     * 掉落完全由代码控制（战利品表一律空），规则：
     * <ul>
     *   <li>创造模式一律不掉；</li>
     *   <li>生存模式只从下半格掉 1 个门物品（整对门 + 吊板算一份）。</li>
     * </ul>
     * 掉落表断掉是必须的：创造模式拆方块时 {@code onDestroyedByPlayer} 仍会拿旧状态走
     * {@code dropResources}，表里有东西就会掉。
     */
    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of();
    }

    /**
     * MTR 4 的 {@code playerDestroy} 被 mapping 层冻结，改在 {@code onBreak2} 里补掉落。
     * 基类的 {@code onBreak2} 负责创造模式下把整对门一起抹掉，这里先让它跑完再补物品。
     */
    @Override
    public void onBreak2(org.mtr.mapping.holder.World world, org.mtr.mapping.holder.BlockPos pos,
                         org.mtr.mapping.holder.BlockState state,
                         @Nullable org.mtr.mapping.holder.PlayerEntity player) {
        final boolean lower = org.mtr.mod.block.IBlock.getStatePropertySafe(state,
                org.mtr.mod.block.IBlock.HALF) == org.mtr.mod.block.IBlock.DoubleBlockHalf.LOWER;
        final boolean survival = player == null || !player.isCreative();
        super.onBreak2(world, pos, state, player);
        if (lower && survival && !world.isClient()) {
            Block.popResource(world.data, pos.data, new ItemStack(ModRegistry.PSD_DOOR_ITEM.get()));
        }
    }

    /** 旧代码里 {@link BlockEntity} 类型的引用（渲染器 / 吊板里会用到）。 */
    public static boolean isDoor(BlockState state) {
        return state.getBlock() instanceof BlockNanchangPSDDoor;
    }
}
