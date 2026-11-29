package com.nanchangmetro.item;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.block.BlockNcmDriverDoor;
import com.nanchangmetro.block.BlockNcmDriverDoorTop;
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
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * 「南昌地铁司机门」物品：一次放下 1 格宽 × 3 格高的一整套 ——
 * 下扇 + 上扇 + 顶上那格吊板。
 * <p>
 * 两个物品只差铰链在左还是在右（对应 {@code 司机门(左*)} / {@code 司机门(右*)} 两套模型）。
 * 朝向按点击面决定：点墙面时门正面朝向玩家，点顶 / 底面时按玩家朝向反向，
 * 保证放下后正面（带门把手 / 警示牌的一侧）总是朝向放置者。
 */
public class ItemNcmDriverDoor extends Item {

    private final BlockNcmDriverDoor.Hinge hinge;

    public ItemNcmDriverDoor(Properties properties, boolean left) {
        super(properties);
        this.hinge = left ? BlockNcmDriverDoor.Hinge.LEFT : BlockNcmDriverDoor.Hinge.RIGHT;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();

        Direction clicked = context.getClickedFace();
        Direction facing = clicked.getAxis().isHorizontal()
                ? clicked
                : context.getHorizontalDirection().getOpposite();
        BlockPos base = context.getClickedPos().relative(clicked);

        if (!canPlaceAt(level, base)) {
            return InteractionResult.FAIL;
        }

        Block block = ModRegistry.DRIVER_DOOR.get();

        if (!level.isClientSide) {
            BlockState lower = block.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                    .setValue(BlockNcmDriverDoor.HINGE, hinge)
                    .setValue(BlockNcmDriverDoor.OPEN, false)
                    .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);

            level.setBlock(base, lower, 3);
            level.setBlock(base.above(), lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 3);
            // 吊板模型正面朝 +Z，和门扇正面（-Z）相反，所以 facing 取反。
            level.setBlock(base.above(2), ModRegistry.DRIVER_DOOR_TOP.get().defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing.getOpposite())
                    .setValue(BlockNcmDriverDoorTop.OPEN, false)
                    .setValue(BlockNcmDriverDoorTop.ATTACHED, true), 3);

            if (player == null || !player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
        }

        SoundType sound = block.defaultBlockState().getSoundType();
        level.playSound(player, base, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0F) / 2.0F, sound.getPitch() * 0.8F);

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** 整套占 3 格高（下扇 / 上扇 / 吊板）。 */
    private static boolean canPlaceAt(Level level, BlockPos pos) {
        return level.getBlockState(pos).canBeReplaced()
                && level.getBlockState(pos.above()).canBeReplaced()
                && level.getBlockState(pos.above(2)).canBeReplaced();
    }
}
