package com.nanchangmetro.item;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.block.BlockNanchangPSDDiaoban;
import com.nanchangmetro.compat.Mtr;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * 一次放下一个完整的门洞：左右两扇门（各两格高）+ 顶上两格吊板，也就是 2 格宽 × 3 格高。
 * <p>
 * 门扇按 MTR 的配对规则摆：{@code IBlock#getSideDirection} 把 SIDE=LEFT 映射到
 * {@code facing.getClockWise()}、SIDE=RIGHT 映射到 {@code facing.getCounterClockWise()}，
 * 也就是每扇门都朝那个方向去找自己的伙伴，所以 LEFT 必须放在 RIGHT 的逆时针一侧。
 * 两扇都要在下发邻居更新之前放好，否则 MTR 的 {@code updateShape} 会以为伙伴没放、直接把门删掉。
 * <p>
 * 吊板是独立方块（不跟门扇一起滑），放在每扇门正上方第 3 格。
 */
public class ItemNanchangPSDDoor extends Item {

    public ItemNanchangPSDDoor(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();

        // 警示标语在模型 +Z 一侧，也就是 FACING 的反面，所以 FACING 要背对玩家，标语才朝站台。
        Direction facing = context.getHorizontalDirection();
        BlockPos base = context.getClickedPos().relative(context.getClickedFace());
        Direction clockwise = facing.getClockWise();

        // LEFT 门扇在 RIGHT 的逆时针一侧（见类注释）。
        BlockPos leftPos = base;
        BlockPos rightPos = base.relative(clockwise);

        if (!canPlaceAt(level, rightPos) || !canPlaceAt(level, leftPos)) {
            return InteractionResult.FAIL;
        }

        Block block = ModRegistry.PSD_DOOR.get();
        BlockState lower = block.defaultBlockState()
                .setValue(Mtr.FACING, facing)
                // 默认交给列车自动控制，玩家拿刷子右键可以切换锁定。
                .setValue(Mtr.UNLOCKED, true)
                .setValue(Mtr.HALF, org.mtr.mod.block.IBlock.DoubleBlockHalf.LOWER);

        if (!level.isClientSide) {
            // 先右后左：放下左扇时右扇已经就位，updateShape 立刻能找到伙伴。
            placeLeaf(level, rightPos, lower.setValue(Mtr.SIDE, org.mtr.mod.block.IBlock.EnumSide.RIGHT));
            placeLeaf(level, leftPos, lower.setValue(Mtr.SIDE, org.mtr.mod.block.IBlock.EnumSide.LEFT));
            placeDiaoban(level, rightPos, facing, org.mtr.mod.block.IBlock.EnumSide.RIGHT);
            placeDiaoban(level, leftPos, facing, org.mtr.mod.block.IBlock.EnumSide.LEFT);

            if (player == null || !player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
        }

        SoundType sound = block.defaultBlockState().getSoundType();
        level.playSound(player, base, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0F) / 2.0F, sound.getPitch() * 0.8F);

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static void placeLeaf(Level level, BlockPos pos, BlockState lowerState) {
        level.setBlock(pos, lowerState, 3);
        level.setBlock(pos.above(),
                lowerState.setValue(Mtr.HALF, org.mtr.mod.block.IBlock.DoubleBlockHalf.UPPER), 3);
    }

    private static void placeDiaoban(Level level, BlockPos pos, Direction facing,
                                     org.mtr.mod.block.IBlock.EnumSide side) {
        level.setBlock(pos.above(2), ModRegistry.PSD_DIAOBAN.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                .setValue(Mtr.SIDE, side)
                .setValue(BlockNanchangPSDDiaoban.ATTACHED, true), 3);
    }

    /** 一个门洞占 2 格宽 × 3 格高（两扇 × 下扇 / 上扇 / 吊板）。 */
    private static boolean canPlaceAt(Level level, BlockPos pos) {
        return level.getBlockState(pos).canBeReplaced()
                && level.getBlockState(pos.above()).canBeReplaced()
                && level.getBlockState(pos.above(2)).canBeReplaced();
    }
}
