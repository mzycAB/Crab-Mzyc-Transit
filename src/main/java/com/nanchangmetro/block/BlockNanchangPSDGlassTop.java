package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.block.BlockNanchangPSDGlass.GlassSide;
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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 玻璃墙体顶上那一格「玻璃吊板」（NCM3 包里 `玻璃门部分/吊板连体左/中/右` + `吊板独立`）。
 * <p>
 * 和门洞的 {@link BlockNanchangPSDDiaoban} 是同一截箱子，但**不带指示灯**，也不画站名牌。
 * <p>
 * 方块实体（{@link TileEntityNanchangPSDGlassTop}）只当线路色带的 BER 挂载点用：
 * 吊箱底下那条 1 像素色带要每帧跟着 MTR 线路色变，纯方块模型做不到动态换色。
 * 方块外观仍由区块渲染器按 blockstate 画（没有覆写 {@code getRenderShape}）。
 * <p>
 * 它的形态**不自己算**，直接抄正下方那格玻璃墙的 {@code side}（吸附、断开、接长、拆短都一样）。
 * 尾端那两档本来包里没有吊板模型，转换器在连体左/右上补了一块盒子盖住收头柱的后半截
 * （`ncm_psd_glass_top_end_left/right`），所以现在六种 side 都有对应模型。
 * <p>
 * <b>剪刀 分离 / 合并</b>（{@link #ATTACHED}，和门洞吊板完全同一套习惯）：
 * <ul>
 *   <li>默认跟玻璃墙连着（attached=true）：形态跟着下面变，墙被拆它跟着消失，拆它会把下面两格墙
 *       一起拆掉并回收 1 个玻璃物品；</li>
 *   <li>拿**剪刀**右键 → 分离（attached=false）：形态从此**冻结**，墙被拆它也留着，
 *       单独拆它只掉它自己（不掉东西，玻璃物品由墙那边算）。</li>
 *   <li>再剪刀右键 → 合并回玻璃墙（下面必须还有墙，否则不给合并）。</li>
 * </ul>
 */
public class BlockNanchangPSDGlassTop extends Block implements EntityBlock {

    /** true = 跟玻璃墙连着（默认）；false = 已经被剪刀分离出去，独立存在。 */
    public static final BooleanProperty ATTACHED = BooleanProperty.create("attached");

    /**
     * 和下面那格玻璃墙的 {@link BlockNanchangPSDGlass#CONNECTED} 同步：
     * 尾端吊板在「已吸附」时要换成接缝侧没有封边的 welded 模型（见 psd_glass_top_ncm.json）。
     */
    public static final BooleanProperty CONNECTED = BooleanProperty.create("connected");

    /**
     * 方向牌的箭头方向（参照 MTR {@code BlockPSDTop.ARROW_DIRECTION}）：
     * 0 = 朝左、1 = 朝右、2 = 双向、3 = 无箭头。
     * 刷子右键玻璃吊板循环切换；刷子刷下面的玻璃墙才是分开 / 合并，两件事互不干扰。
     * 只影响方向牌上的圆 + 箭头（{@code 3} 连圆一起隐藏），站序 / 线路图不受影响。
     */
    public static final IntegerProperty ARROW_DIRECTION =
            IntegerProperty.create("arrow_direction", 0, 3);

    /**
     * 「这块吊板显示过牌子」的<b>粘性</b>标记（用户 20261119，仿 MTR）：
     * <ul>
     *   <li>新放下去的玻璃是 {@code false} —— 单独一块不显示内容，刷也刷不出来（刷单块时
     *       {@code side} 仍是 single，见 {@link BlockNanchangPSDGlass#syncTop}）；</li>
     *   <li>只要和别的玻璃焊成 <b>≥2 格</b>（{@code connected && side != single}）就置 true；</li>
     *   <li>置 true 之后<b>永不回落</b>：把焊在一起的玻璃拆到只剩一块，那一块照样显示
     *       （整幅内容按 1 格宽压缩）。单向，和 MTR 的表现一致。</li>
     * </ul>
     */
    public static final BooleanProperty SIGNED = BooleanProperty.create("signed");

    /** 吊箱在模型里占局部 z 0 ~ 6/16。 */
    private static final double DEPTH = 6.0D / 16.0D;

    private static final VoxelShape[][] SHAPES = buildShapes();

    public BlockNanchangPSDGlassTop() {
        super(Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5F)
                .sound(SoundType.STONE)
                .noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockNanchangPSDGlass.SIDE, GlassSide.SINGLE)
                .setValue(BlockNanchangPSDGlass.SIGN_MODE, BlockNanchangPSDGlass.SignMode.MIXED)
                .setValue(ATTACHED, true)
                .setValue(CONNECTED, false)
                .setValue(SIGNED, false)
                .setValue(ARROW_DIRECTION, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, BlockNanchangPSDGlass.SIDE,
                BlockNanchangPSDGlass.SIGN_MODE, ATTACHED, CONNECTED, SIGNED, ARROW_DIRECTION);
    }

    /**
     * 方块实体只作为线路色带的 BER 挂载点，不存数据、不 tick（见 {@link TileEntityNanchangPSDGlassTop}）。
     * 方块模型仍由区块渲染器按 blockstate 画，所以外观、朝向、形态逻辑都不受影响。
     */
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNanchangPSDGlassTop(pos, state);
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (level.isClientSide) {
            return;
        }
        // 分离出去的吊板不再跟着下面的墙走：墙拆了它也留着，形态也冻结
        if (!state.getValue(ATTACHED)) {
            return;
        }
        BlockState below = level.getBlockState(pos.below());
        // 下面的玻璃墙没了 → 自己消失（不掉东西，掉落统一由墙那边给一次）
        if (!(below.getBlock() instanceof BlockNanchangPSDGlass)) {
            level.destroyBlock(pos, false);
            return;
        }
        GlassSide updated = below.getValue(BlockNanchangPSDGlass.SIDE);
        boolean connected = below.getValue(BlockNanchangPSDGlass.CONNECTED);
        BlockNanchangPSDGlass.SignMode mode =
                below.getValue(BlockNanchangPSDGlass.SIGN_MODE);
        if (state.getValue(BlockNanchangPSDGlass.SIDE) != updated
                || state.getValue(CONNECTED) != connected
                || state.getValue(BlockNanchangPSDGlass.SIGN_MODE) != mode) {
            level.setBlock(pos, state.setValue(BlockNanchangPSDGlass.SIDE, updated)
                    .setValue(BlockNanchangPSDGlass.SIGN_MODE, mode)
                    .setValue(CONNECTED, connected), 3);
        }
    }

    // ------------------------------------------------------------------ 交互

    /**
     * 剪刀 → 和玻璃墙**分离 / 合并**（{@link PsdLine} 整条线一起）；
     * 刷子 → 循环切换方向牌箭头（左 → 右 → 双向 → 无，参照 MTR psd_top 的 ARROW_DIRECTION）；
     * 刷子刷下面的玻璃墙才是吸附 / 断开（{@link BlockNanchangPSDGlass#use}），互不干扰。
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
            // 合并回去之前，自己下面必须真的还有玻璃墙，否则合并后立刻会被当成悬空箱子删掉
            if (attached && !(level.getBlockState(pos.below()).getBlock() instanceof BlockNanchangPSDGlass)) {
                return ItemInteractionResult.CONSUME;
            }
            PsdLine.setAttached(level, pos, state, attached);
            return ItemInteractionResult.CONSUME;
        }

        if (BlockNanchangPSDGlass.isBrush(held)) {
            if (!level.isClientSide) {
                // 整条玻璃段一起改：方向牌只画在段的最左那格，单格刷的话刷 middle/right 会「没反应」。
                int next = (state.getValue(ARROW_DIRECTION) + 1) % 4;
                PsdLine.setArrowDirection(level, pos, state, next);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!state.getValue(ATTACHED)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        BlockPos below = pos.below();
        BlockState belowState = level.getBlockState(below);
        if (belowState.getBlock() instanceof BlockNanchangPSDGlass glass) {
            return glass.useItemOn(player.getItemInHand(hand), belowState, level, below, player, hand, hit);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    // ------------------------------------------------------------------ 形状

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[state.getValue(BlockNanchangPSDGlass.SIDE).ordinal()]
                [BlockNanchangPSDGlass.facingIndex(state.getValue(BlockStateProperties.HORIZONTAL_FACING))];
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return false;
    }

    private static VoxelShape[][] buildShapes() {
        VoxelShape[][] out = new VoxelShape[GlassSide.values().length][4];
        for (GlassSide side : GlassSide.values()) {
            VoxelShape local = switch (side) {
                // 尾端吊板：整块正面 + 转角回廊（END_LEFT 在 x0~6，END_RIGHT 在 x10~16，z 到 16），
                // 和 ncm_psd_glass_top_end_* 的建模一致（含 welded 变体）。
                // 回廊要连它朝向站台那一侧 1 像素的面板一起算（x0~5 / x11~16 只是箱体，
                // 外面还有一层 x5~6 / x10~11 的可见面板，漏掉会缺最前面一片）。
                case END_LEFT -> Shapes.or(
                        Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, DEPTH),
                        Shapes.box(0.0D, 0.0D, 5.0D / 16.0D, 6.0D / 16.0D, 1.0D, 1.0D));
                case END_RIGHT -> Shapes.or(
                        Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, DEPTH),
                        Shapes.box(10.0D / 16.0D, 0.0D, 5.0D / 16.0D, 1.0D, 1.0D, 1.0D));
                default -> Shapes.box(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, DEPTH);
            };
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                out[side.ordinal()][BlockNanchangPSDGlass.facingIndex(facing)] =
                        BlockNanchangPSDGlass.rotate(local, facing);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 掉落

    /** 和玻璃墙一起算一份掉落：拆吊板时由墙那边给物品，这里永远空。 */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return java.util.List.of();
    }

    /** 中键点吊板 → 给下面那格墙对应的物品（尾端给尾端物品）。吊板自己没有物品。 */
    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(wallItem(level, pos));
    }

    /** 下面那格墙是哪种显示变体 → 返回对应物品（尾端只在混合变体保留尾端物品）。 */
    private static net.minecraft.world.item.Item wallItem(BlockGetter level, BlockPos pos) {
        BlockState below = level.getBlockState(pos.below());
        if (below.getBlock() instanceof BlockNanchangPSDGlass) {
            return BlockNanchangPSDGlass.itemFor(
                    BlockNanchangPSDGlass.signModeAt(below),
                    BlockNanchangPSDGlass.isEnd(below.getValue(BlockNanchangPSDGlass.SIDE)));
        }
        return ModRegistry.PSD_GLASS_ITEM.get();
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        // 分离出去的吊板：只掉自己，不碰下面的墙，也不掉东西（玻璃物品由墙那边算）
        if (!level.isClientSide && state.getValue(ATTACHED)) {
            // 拆吊板 → 连下面两格墙一起拆（否则剩下两根光秃秃的立柱），整段回收 1 个玻璃物品
            // 先记下掉落物再拆墙：拆完下面就是空气，查不到变体了（原来会一律掉混合玻璃）
            ItemStack drop = new ItemStack(wallItem(level, pos));
            for (int down = 1; down <= 2; down++) {
                BlockPos below = pos.below(down);
                if (level.getBlockState(below).getBlock() instanceof BlockNanchangPSDGlass) {
                    level.destroyBlock(below, false);
                }
            }
            if (player == null || !player.isCreative()) {
                Block.popResource(level, pos, drop);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}
