package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 司机门（用户 20261124，模型在 {@code 3/new}）。
 * <p>
 * 和普通屏蔽门不同，这扇门<b>不跟列车联动</b>：只有玩家手持 MTR 原版「司机钥匙」
 * （{@code mtr:driver_key}）右键才会开 / 关。门扇是 1 格宽 × 2 格高的手动平开门，
 * 开到 90° 时朝站台方向摆出；上面第 3 格是随门一起放下的吊板
 * （{@link BlockNcmDriverDoorTop}），中间那盏灯随门的开关状态切换。
 * <p>
 * 门扇几何不交给区块渲染器：{@link RenderShape#ENTITYBLOCK_ANIMATED} 让
 * {@code RenderNcmDriverDoor} 每帧按开度绕铰链轴旋转模型，比在闭 / 开两套
 * 预烘焙模型之间硬切换平滑。
 */
public class BlockNcmDriverDoor extends Block implements EntityBlock {

    /** 铰链在哪一侧：left = 模型里的左铰（facing=north 时在 x=15.6），right = 右铰（x=0.4）。 */
    public enum Hinge implements StringRepresentable {
        LEFT("left"), RIGHT("right");

        private final String name;

        Hinge(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final EnumProperty<Hinge> HINGE = EnumProperty.create("hinge", Hinge.class);
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    /**
     * 正在开关动画中。静态（全开 / 全关）时交给区块渲染器按普通方块画 ——
     * 和周边方块同一套平滑光照，没有「BER 单点光照」造成的色差；
     * 只有动画期间才切成 {@link RenderShape#ENTITYBLOCK_ANIMATED}，由 BER 旋转门扇。
     */
    public static final BooleanProperty ANIMATING = BooleanProperty.create("animating");
    /** 全部打开 / 关闭所需的 tick 数（和 {@code TileEntityNcmDriverDoor} 的推进速度一致）。 */
    public static final int ANIM_TICKS = 10;

    /** 模型里门扇的铰链轴（facing=north 时）：左铰在 x=15.6，右铰在 x=0.4，z 都是 12.4。 */
    public static final double PIVOT_LEFT_X = 15.6D / 16.0D;
    public static final double PIVOT_RIGHT_X = 0.4D / 16.0D;
    public static final double PIVOT_Z = 12.4D / 16.0D;

    /** 关 / 开状态的碰撞与选择框（按 facing 预旋转）。 */
    private static final VoxelShape[] CLOSED = new VoxelShape[4];
    private static final VoxelShape[] OPEN_LEFT = new VoxelShape[4];
    private static final VoxelShape[] OPEN_RIGHT = new VoxelShape[4];

    static {
        VoxelShape closed = Shapes.box(0.0D, 0.0D, 11.95D / 16.0D, 1.0D, 1.0D, 13.8D / 16.0D);
        VoxelShape openLeft = Shapes.box(15.2D / 16.0D, 0.0D, 0.0D, 1.0D, 1.0D, 12.8D / 16.0D);
        VoxelShape openRight = Shapes.box(0.0D, 0.0D, 0.0D, 0.8D / 16.0D, 1.0D, 12.8D / 16.0D);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            int i = BlockNanchangPSDGlass.facingIndex(facing);
            CLOSED[i] = BlockNanchangPSDGlass.rotate(closed, facing);
            OPEN_LEFT[i] = BlockNanchangPSDGlass.rotate(openLeft, facing);
            OPEN_RIGHT[i] = BlockNanchangPSDGlass.rotate(openRight, facing);
        }
    }

    public BlockNcmDriverDoor() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0F)
                .sound(SoundType.STONE)
                .noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)
                .setValue(HINGE, Hinge.LEFT)
                .setValue(OPEN, false)
                .setValue(ANIMATING, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.DOUBLE_BLOCK_HALF, HINGE, OPEN,
                ANIMATING);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmDriverDoor(pos, state);
    }

    /**
     * 两个静态状态（全关 / 全开）都走区块渲染器画烘焙模型 —— 关模型 + 开门模型（±90° 烘焙），
     * 两态同一套平滑光照，没有 BER 单点光照造成的「开门偏亮」色差；
     * 只有开关动画期间才交给 BER 逐帧旋转（动画端点姿态与两套烘焙模型严格一致，切换无跳变）。
     */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return state.getValue(ANIMATING) ? RenderShape.ENTITYBLOCK_ANIMATED : RenderShape.MODEL;
    }

    @Override
    public Item asItem() {
        return ModRegistry.DRIVER_DOOR_LEFT_ITEM.get();
    }

    public static Item itemFor(Hinge hinge) {
        return hinge == Hinge.RIGHT
                ? ModRegistry.DRIVER_DOOR_RIGHT_ITEM.get()
                : ModRegistry.DRIVER_DOOR_LEFT_ITEM.get();
    }

    public static boolean isDriverKey(ItemStack stack) {
        return com.nanchangmetro.compat.Mtr.isDriverKey(stack);
    }

    /**
     * 手动开 / 关：上下两半格 + 上面那格吊板一起切，客户端只接收方块状态，
     * 门扇动画由方块实体按状态推进。
     */
    @Override
    public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                       Player player, InteractionHand hand, BlockHitResult hit) {
        if (!isDriverKey(player.getItemInHand(hand))) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        BlockPos lower = state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                ? pos : pos.below();
        BlockState lowerState = level.getBlockState(lower);
        if (!(lowerState.getBlock() instanceof BlockNcmDriverDoor)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        boolean open = !lowerState.getValue(OPEN);
        setOpen(level, lower, open);
        level.playSound(null, lower, open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                SoundSource.BLOCKS, 0.8F, 1.0F);
        return ItemInteractionResult.CONSUME;
    }

    /** 把一整扇门（下 / 上 / 吊板）的 OPEN 统一设成 {@code open}，并进入动画状态。 */
    public static void setOpen(Level level, BlockPos lower, boolean open) {
        boolean changed = false;
        BlockState lowerState = level.getBlockState(lower);
        if (lowerState.getBlock() instanceof BlockNcmDriverDoor) {
            changed |= lowerState.getValue(OPEN) != open;
            level.setBlock(lower, lowerState.setValue(OPEN, open).setValue(ANIMATING, true), 3);
        }
        BlockPos upper = lower.above();
        BlockState upperState = level.getBlockState(upper);
        if (upperState.getBlock() instanceof BlockNcmDriverDoor) {
            level.setBlock(upper, upperState.setValue(OPEN, open).setValue(ANIMATING, true), 3);
        }
        BlockPos top = lower.above(2);
        BlockState topState = level.getBlockState(top);
        // 被剪刀分离出去的吊板已经独立了：门灯冻结在分离那一刻的状态，不再跟着门变
        if (topState.getBlock() instanceof BlockNcmDriverDoorTop
                && topState.getValue(BlockNcmDriverDoorTop.ATTACHED)) {
            level.setBlock(top, topState.setValue(BlockNcmDriverDoorTop.OPEN, open), 3);
        }
        if (changed) {
            // 动画跑完由 tick() 清掉 ANIMATING：之后静态显示交回区块渲染器（普通方块）。
            level.scheduleTick(lower, lowerState.getBlock(), ANIM_TICKS + 2);
        }
    }

    /** 动画结束的定时回调：清掉上下两半格的 ANIMATING，静态交回区块渲染器。 */
    @Override
    public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ANIMATING)) {
            return;
        }
        BlockPos lower = lowerOf(state, pos);
        if (lower == null) {
            lower = pos;
        }
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos p = lower.above(dy);
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof BlockNcmDriverDoor && s.getValue(ANIMATING)) {
                level.setBlock(p, s.setValue(ANIMATING, false), 2);
            }
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int i = BlockNanchangPSDGlass.facingIndex(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        if (!state.getValue(OPEN)) {
            return CLOSED[i];
        }
        return state.getValue(HINGE) == Hinge.LEFT ? OPEN_LEFT[i] : OPEN_RIGHT[i];
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(itemFor(state.getValue(HINGE)));
    }

    /** 掉落统一在 {@link #playerWillDestroy} 里给，掉落表保持空。 */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return java.util.List.of();
    }

    /**
     * 拆任意半格 = 拆整扇门：另一半一起消失，生存模式回收 1 个对应铰链侧的门物品。
     * 上面那格吊板只在<b>还连着门</b>时一起消失；用剪刀分离出去的那个要留着
     * （否则「分离」就没意义了）。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos lower = state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                    ? pos : pos.below();
            BlockPos upper = lower.above();
            BlockPos top = lower.above(2);

            BlockState topState = level.getBlockState(top);
            if (topState.getBlock() instanceof BlockNcmDriverDoorTop
                    && topState.getValue(BlockNcmDriverDoorTop.ATTACHED)) {
                level.destroyBlock(top, false);
            }
            if (!lower.equals(pos) && level.getBlockState(lower).getBlock() instanceof BlockNcmDriverDoor) {
                level.destroyBlock(lower, false);
            }
            if (!upper.equals(pos) && level.getBlockState(upper).getBlock() instanceof BlockNcmDriverDoor) {
                level.destroyBlock(upper, false);
            }
            if (player == null || !player.isCreative()) {
                Block.popResource(level, pos, new ItemStack(itemFor(state.getValue(HINGE))));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** 另一半没了（/setblock、爆炸等）→ 这一半也消失，不留悬空门扇。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbourState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighbourPos) {
        if (direction.getAxis() == Direction.Axis.Y) {
            boolean otherHalf = (direction == Direction.UP)
                    == (state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER);
            if (otherHalf && !(neighbourState.getBlock() instanceof BlockNcmDriverDoor)) {
                return Blocks.AIR.defaultBlockState();
            }
        }
        return super.updateShape(state, direction, neighbourState, level, pos, neighbourPos);
    }

    /** 玩家点门时用来从任意一格找下面那格（物品放置 / 拆解逻辑共用）。 */
    @Nullable
    public static BlockPos lowerOf(BlockState state, BlockPos pos) {
        if (!(state.getBlock() instanceof BlockNcmDriverDoor)) {
            return null;
        }
        return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
    }
}
