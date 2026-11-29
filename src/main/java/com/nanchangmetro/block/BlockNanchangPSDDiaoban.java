package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.compat.Mtr;
import org.mtr.block.BlockPSDAPGDoorBase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 屏蔽门上方的吊板（吊箱），对应包里 屏蔽门吊板左/右.json 那一截。
 * <p>
 * 它不跟着门扇滑动，所以没法塞进门方块实体里，只能自己占一格；也不继承 MTR 的屏蔽门方块，
 * 否则 MTR 会把它当成一扇门去开关。
 * <p>
 * 指示灯的亮 / 灭不做运行时贴图切换，而是做成两套模型，由 {@link BlockNanchangPSDDiaobanLight}
 * 的 {@code OPEN} 属性选；BER 每帧从正下方那扇门读 MTR 的 {@code getOpen(partialTick)} 决定
 * 取哪一套（全开常亮、开关过程中闪烁、全关灭），所以和列车开关门永远一致。
 * 吊板本身不带 {@code OPEN} 属性，也不做服务端 tick。
 * <p>
 * <b>分离 / 合并</b>（{@link #ATTACHED}）：
 * <ul>
 *   <li>默认和门连着（attached=true）：跟着门的开关状态换灯；被拆时连同这一对门和另一侧的
 *       吊板一起拆掉；门被拆时它也跟着消失。</li>
 *   <li>拿**剪刀**右键 → 分离（attached=false）：从此独立存在，拆它只掉它自己，也不再跟门。</li>
 *   <li>再拿剪刀右键 → 合并回门。</li>
 * </ul>
 * 刷子已经给门用了，这里用剪刀，不冲突。
 */
public class BlockNanchangPSDDiaoban extends Block implements EntityBlock {

    /** true = 跟门连着（默认）；false = 已经被剪刀分离出去，独立存在。 */
    public static final BooleanProperty ATTACHED = BooleanProperty.create("attached");

    /**
     * 吊箱只占靠站台那一侧的 6/16，形状跟着 facing 转。
     * <p>
     * 6/16 而不是 5/16：箱体本体在局部 z 0~5，但正面还有一层 5~6 的牌面板（{@code ncm_psd_diaoban_*_body}
     * 的 south 面就在 z=6），再加上底部 22.5° 倒角也伸到 z=6。以前按 5/16 收边，
     * 站在站台上会「摸不到」吊板正面那一片，看起来像碰撞箱凹进了模型里。
     */
    private static final double DEPTH = 6.0D / 16.0D;

    private static final VoxelShape SHAPE_NORTH = Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, DEPTH);
    private static final VoxelShape SHAPE_EAST = Shapes.box(1.0D - DEPTH, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
    private static final VoxelShape SHAPE_SOUTH = Shapes.box(0.0D, 0.0D, 1.0D - DEPTH, 1.0D, 1.0D, 1.0D);
    private static final VoxelShape SHAPE_WEST = Shapes.box(0.0D, 0.0D, 0.0D, DEPTH, 1.0D, 1.0D);

    public BlockNanchangPSDDiaoban() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5F)
                .sound(SoundType.STONE)
                .noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(Mtr.SIDE, org.mtr.block.IBlock.EnumSide.LEFT)
                .setValue(ATTACHED, true));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, Mtr.SIDE, ATTACHED);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNanchangPSDDiaoban(pos, state);
    }

    // 故意不覆写 getRenderShape：吊板是静止的，交给区块渲染器按普通方块模型画，
    // 这样才有正常的明暗过渡和环境光遮蔽（用方块实体渲染器画会一片死白，像自发光）。
    // 指示灯换模型靠 blockstate 的 open 属性，换状态时区块会自动重新渲染。

    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        // 别让天空光整柱穿过去，否则吊板永远是全亮。
        return false;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeOf(state);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapeOf(state);
    }

    private static VoxelShape shapeOf(BlockState state) {
        return switch (state.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
            case EAST -> SHAPE_EAST;
            case SOUTH -> SHAPE_SOUTH;
            case WEST -> SHAPE_WEST;
            default -> SHAPE_NORTH;
        };
    }

    /** 吊板没有对应物品，也没有掉落表；这里再显式返回空，保证任何路径都不掉东西。 */
    @Override
    public java.util.List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, net.minecraft.world.level.storage.loot.LootParams.Builder params) {
        return java.util.List.of();
    }

    /**
     * 中键点吊板 → 给门物品。
     * <p>
     * 吊板没有自己的物品，{@code Block} 默认的 {@code asItem()} 会拿到空，
     * 中键选取时拼出来的 ItemStack 里 item 是 null（客户端渲染那一下就出事），所以必须显式给。
     */
    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(ModRegistry.PSD_DOOR_ITEM.get());
    }

    /**
     * 剪刀右键：整条「屏蔽门 + 屏蔽玻璃」线上的吊板**一起**分离 / 合并（见 {@link PsdLine}）。
     * <p>
     * 刷子右键：切整条线的方向牌箭头档位（用户 20261122）。
     * 门洞吊板自己没有 {@code ARROW_DIRECTION}（它显示的是当前站名），但它和玻璃吊板在同一条
     * 线上，刷它时应该把相邻玻璃段的档位一起 +1 —— 借 {@link PsdLine#currentArrowDirection}
     * 从线上第一块玻璃吊板读当前值。原来这里对非剪刀直接 PASS，所以刷门洞吊板「毫无反应」。
     */
    @Override
    public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                       Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack held = player.getItemInHand(hand);

        if (BlockNanchangPSDGlass.isBrush(held)) {
            if (!level.isClientSide) {
                int current = PsdLine.currentArrowDirection(level, pos, state);
                if (current >= 0) {
                    PsdLine.setArrowDirection(level, pos, state, (current + 1) % 4);
                }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!held.is(Items.SHEARS)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            boolean attached = !state.getValue(ATTACHED);
            // 下面已经没有屏蔽门了：不能合并回去（合并后会被当成孤立件删掉），也别碰它
            if (attached && doorBelow(level, pos) == null) {
                return ItemInteractionResult.CONSUME;
            }
            // 一次处理整条线：门洞吊板和玻璃吊板一起变，不再一块块剪
            PsdLine.setAttached(level, pos, state, attached);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * 还没分离的吊板被拆 → 这一对门（左右各两格）和另一侧的吊板一起拆掉。
     * 分离之后只掉自己。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && state.getValue(ATTACHED)) {
            Direction partnerDir = Mtr.sideDirection(state);
            BlockPos partnerTop = pos.relative(partnerDir);
            if (level.getBlockState(partnerTop).is(this)) {
                remove(level, player, partnerTop);
            }
            // 两扇门 × 下/上两格，一格都不掉（掉落统一在下面补一次）
            for (BlockPos top : new BlockPos[]{pos, partnerTop}) {
                for (int i = 1; i <= 2; i++) {
                    BlockPos leafPos = top.below(i);
                    if (level.getBlockState(leafPos).getBlock() instanceof BlockPSDAPGDoorBase) {
                        remove(level, player, leafPos);
                    }
                }
            }
            // 生存模式整对（门 + 吊板）回收 1 个门物品；创造模式一点都没有
            if (player == null || !player.isCreative()) {
                Block.popResource(level, pos, new ItemStack(ModRegistry.PSD_DOOR_ITEM.get()));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** 门没了：还没分离的话跟着消失；分离出去的就留着。 */
    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (!level.isClientSide && state.getValue(ATTACHED) && !isDoor(level.getBlockState(pos.below()))) {
            level.destroyBlock(pos, false);
        }
    }

    /**
     * 连带拆除用，**永远不掉东西**：创造模式走 MTR 自己的 {@code IBlock.onBreakCreative}
     * （{@code setBlock(AIR, 35)}，flag 32 抑制掉落 + 补破碎特效），生存模式 {@code destroyBlock(..., false)}。
     * 掉落统一由 {@link #playerWillDestroy} 末尾补一次。
     */
    private static void remove(Level level, Player player, BlockPos pos) {
        if (player != null && player.isCreative()) {
            // MTR 的创造模式移除：setBlock(AIR, 35)，flag 32 抑制掉落，并补一次破碎特效
            Mtr.onBreakCreative(level, player, pos);
        } else {
            level.destroyBlock(pos, false);
        }
    }

    /** 从正下方往上找最近的那扇门（先看 1 格，再看 2 格），找不到返回 null。 */
    public static BlockPos doorBelow(Level level, BlockPos pos) {
        for (int down = 1; down <= 2; down++) {
            BlockPos doorPos = pos.below(down);
            if (isDoor(level.getBlockState(doorPos))) {
                return doorPos;
            }
        }
        return null;
    }

    static boolean isDoor(BlockState state) {
        return state.getBlock() instanceof BlockPSDAPGDoorBase;
    }
}
