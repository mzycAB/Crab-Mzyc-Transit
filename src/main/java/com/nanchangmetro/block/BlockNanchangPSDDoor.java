package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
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
 * MTR 4.1 起方块虚方法直接用原版签名（{@code newBlockEntity} / {@code asItem} /
 * {@code getDrops} / {@code playerWillDestroy}），这里只实现必须改的这四处。
 */
public class BlockNanchangPSDDoor extends org.mtr.block.BlockPSDDoor {

    public BlockNanchangPSDDoor() {
        // MTR 4.1 的门基类改为直接收原版 Properties；style 只决定 MTR 自己的贴图与物品，
        // 两者都被本模组覆写，所以固定传 0。
        super(net.minecraft.world.level.block.state.BlockBehaviour.Properties.of()
                .requiresCorrectToolForDrops().strength(3.0F).noOcclusion(), 0);
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        return new TileEntityNanchangPSDDoor(pos, state);
    }

    @Override
    public net.minecraft.world.item.Item asItem() {
        return ModRegistry.PSD_DOOR_ITEM.get();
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
     * 掉落改在 {@code playerWillDestroy} 里补：基类负责创造模式下把整对门一起抹掉，
     * 这里先让它跑完，再按「只从下半格、只给生存模式」补物品。
     */
    /**
     * ★ 1.21.1 / MTR 4.1（20261130 修复）：MTR 4.1 把 {@code BlockPSDAPGDoorBase#getRenderShape}
     * 从 4.0 的 INVISIBLE 改成了 MODEL——区块渲染器会把我们的门模型当普通模型画一遍，
     * 而 {@link com.nanchangmetro.client.RenderNanchangPSDDoor} 又按门开度画滑动门扇，
     * 于是开门后中间多出一扇「永远关着」的静止门。这里覆盖回 INVISIBLE，全部交给 BER。
     */
    @Override
    public net.minecraft.world.level.block.RenderShape getRenderShape(
            net.minecraft.world.level.block.state.BlockState state) {
        return net.minecraft.world.level.block.RenderShape.INVISIBLE;
    }

    @Override
    public net.minecraft.world.level.block.state.BlockState playerWillDestroy(
            net.minecraft.world.level.Level world, net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state,
            @Nullable net.minecraft.world.entity.player.Player player) {
        final boolean lower = org.mtr.block.IBlock.getStatePropertySafe(state,
                org.mtr.block.IBlock.HALF) == org.mtr.block.IBlock.DoubleBlockHalf.LOWER;
        final boolean survival = player == null || !player.isCreative();
        final net.minecraft.world.level.block.state.BlockState result =
                super.playerWillDestroy(world, pos, state, player);
        if (lower && survival && !world.isClientSide) {
            Block.popResource(world, pos, new ItemStack(ModRegistry.PSD_DOOR_ITEM.get()));
        }
        return result;
    }

    /** 旧代码里 {@link BlockEntity} 类型的引用（渲染器 / 吊板里会用到）。 */
    public static boolean isDoor(BlockState state) {
        return state.getBlock() instanceof BlockNanchangPSDDoor;
    }
}
