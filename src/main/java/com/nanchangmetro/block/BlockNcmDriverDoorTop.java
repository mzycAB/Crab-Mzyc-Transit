package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 司机门上方的吊板（用户 20261124，模型 {@code 司机门吊板.json}）。
 * <p>
 * 和屏蔽门吊板一样是第 3 格上的独立方块，随门物品一起放下；中间那盏灯用
 * {@code open} 属性在「灯关 / 灯开」两套模型之间切换，不做 BER。
 * <p>
 * 模型正面（带灯的一侧）在 {@code facing=north} 时朝 +Z，和门扇正面（-Z）相反，
 * 所以放置时把吊板的 facing 设成门 facing 的反向，两面才朝同一侧。
 * <p>
 * <b>剪刀 分离 / 合并</b>（{@link #ATTACHED}，照抄屏蔽门吊板 {@code BlockNanchangPSDDiaoban} 的做法）：
 * <ul>
 *   <li>默认和门连着（attached=true）：拆吊板连带拆整扇门、门被拆时吊板跟着消失、
 *       门灯跟着门的开关状态亮灭；</li>
 *   <li>拿<b>剪刀</b>右键 → 分离（attached=false）：从此独立存在，拆它只掉它自己（不掉物品），
 *       门被拆时也留着，门灯冻结在分离那一刻的状态；</li>
 *   <li>再拿剪刀右键 → 合并回门（下面必须还有门）。</li>
 * </ul>
 * 司机钥匙的开关门功能不受影响。
 */
public class BlockNcmDriverDoorTop extends Block implements EntityBlock {

    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    /** true = 跟门连着（默认）；false = 已经被剪刀分离出去，独立存在。 */
    public static final BooleanProperty ATTACHED = BooleanProperty.create("attached");

    /** 吊箱在局部 z 0 ~ 6/16（和屏蔽门吊板同一厚度）。 */
    private static final VoxelShape[] SHAPES = buildShapes();

    public BlockNcmDriverDoorTop() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5F)
                .sound(SoundType.STONE)
                .noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(ATTACHED, true));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, OPEN, ATTACHED);
    }

    /**
     * 方块实体只作为门灯 BER 的挂载点；吊板本体仍由区块渲染器按 blockstate 画。
     */
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmDriverDoorTop(pos, state);
    }

    @Override
    public Item asItem() {
        return ModRegistry.DRIVER_DOOR_LEFT_ITEM.get();
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[BlockNanchangPSDGlass.facingIndex(
                state.getValue(BlockStateProperties.HORIZONTAL_FACING))];
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return false;
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        BlockPos door = doorBelow(level, pos);
        if (door == null) {
            return new ItemStack(ModRegistry.DRIVER_DOOR_LEFT_ITEM.get());
        }
        BlockState doorState = level.getBlockState(door);
        return new ItemStack(BlockNcmDriverDoor.itemFor(doorState.getValue(BlockNcmDriverDoor.HINGE)));
    }

    /** 吊板随门算一份掉落，自己不单独掉。 */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return java.util.List.of();
    }

    /**
     * 司机钥匙 → 开关门（门扇 2 格高，站在门前更容易点到上面那盏灯）；
     * 剪刀 → 和门**分离 / 合并**（{@link #ATTACHED}）。
     */
    @Override
    public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                       Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack held = player.getItemInHand(hand);

        if (held.is(Items.SHEARS)) {
            if (level.isClientSide) {
                return ItemInteractionResult.SUCCESS;
            }
            boolean attached = !state.getValue(ATTACHED);
            // 合并回去之前，下面必须真的还有门，否则合并后立刻会被当成悬空吊板删掉
            if (attached && doorBelow(level, pos) == null) {
                return ItemInteractionResult.CONSUME;
            }
            level.setBlock(pos, state.setValue(ATTACHED, attached), 3);
            return ItemInteractionResult.CONSUME;
        }

        if (!BlockNcmDriverDoor.isDriverKey(held)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        BlockPos door = doorBelow(level, pos);
        if (door == null) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        BlockState doorState = level.getBlockState(door);
        // useItemOn 是 protected，必须拿到具体类型才能转调（getBlock() 只给 Block）
        if (doorState.getBlock() instanceof BlockNcmDriverDoor doorBlock) {
            return doorBlock.useItemOn(player.getItemInHand(hand), doorState, level, door, player, hand, hit);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    /**
     * 拆吊板：还连着门 → 整扇门（下 / 上两格）一起消失，生存模式回收 1 个对应铰链侧的门物品；
     * 已经用剪刀分离 → 只消失这一格，不碰门、也不掉东西（和屏蔽门分离后的吊板一致）。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && state.getValue(ATTACHED)) {
            BlockPos door = doorBelow(level, pos);
            if (door != null) {
                BlockState doorState = level.getBlockState(door);
                BlockPos lower = BlockNcmDriverDoor.lowerOf(doorState, door);
                BlockPos upper = lower == null ? null : lower.above();
                Item drop = ModRegistry.DRIVER_DOOR_LEFT_ITEM.get();
                if (lower != null && level.getBlockState(lower).getBlock() instanceof BlockNcmDriverDoor) {
                    drop = BlockNcmDriverDoor.itemFor(
                            level.getBlockState(lower).getValue(BlockNcmDriverDoor.HINGE));
                }
                if (lower != null && level.getBlockState(lower).getBlock() instanceof BlockNcmDriverDoor) {
                    level.destroyBlock(lower, false);
                }
                if (upper != null && level.getBlockState(upper).getBlock() instanceof BlockNcmDriverDoor) {
                    level.destroyBlock(upper, false);
                }
                if (player == null || !player.isCreative()) {
                    Block.popResource(level, pos, new ItemStack(drop));
                }
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** 下面的门没了：还连着就跟着消失，已经分离出去的就留着。 */
    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (!level.isClientSide && state.getValue(ATTACHED)
                && !(level.getBlockState(pos.below()).getBlock() instanceof BlockNcmDriverDoor)) {
            level.destroyBlock(pos, false);
        }
    }

    private static BlockPos doorBelow(BlockGetter level, BlockPos pos) {
        for (int down = 1; down <= 2; down++) {
            BlockPos p = pos.below(down);
            if (level.getBlockState(p).getBlock() instanceof BlockNcmDriverDoor) {
                return p;
            }
        }
        return null;
    }

    private static VoxelShape[] buildShapes() {
        VoxelShape[] out = new VoxelShape[4];
        VoxelShape local = Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 6.0D / 16.0D);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            out[BlockNanchangPSDGlass.facingIndex(facing)] = BlockNanchangPSDGlass.rotate(local, facing);
        }
        return out;
    }
}
