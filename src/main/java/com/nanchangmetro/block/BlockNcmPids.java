package com.nanchangmetro.block;

import com.mojang.serialization.MapCodec;
import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.compat.Mtr;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 南昌地铁 PIDS（乘客信息显示屏）：用户 20261123 的 Blockbench 模型。
 * <p>
 * <b>双格结构</b>（用户 20261123 晚）：放一次 = 两格，规则照抄 MTR
 * {@code BlockPIDSBaseHorizontal#getStateForPlacement / #setPlacedBy}：
 * 玩家点的那一格是「主格」，另一格自动生成在 {@code FACING} 一侧（即玩家站的那一侧，
 * 两格沿视线方向前后排列），模型整体再转 90°，屏幕面朝道路两侧 —— 和 MTR 的 PIDS
 * 摆放方式一致（竖着朝玩家的方向排，不是横着左右拼）。
 * <ul>
 *   <li>{@code pids_ncm}：整台显示屏（杆子 + 双面 22.5° 斜屏，屏面 = dt1 / dt2 逐帧动画）；</li>
 *   <li>{@code pids_pole_ncm}：单独的杆子（同样两格一放）。</li>
 * </ul>
 * 两格都由 {@link #MIRROR} 区分：{@code false} = 主格、{@code true} = 自动拼上去的那格。
 * 拆任意一格另一格一起消失，整台只在生存模式回收 1 个物品（掉落表为空，掉落由代码手动给，
 * 见 {@link #getDrops} / {@link #playerWillDestroy}；创造模式一点都不掉）。
 * <p>
 * 两套模型都很薄 / 悬在头顶，碰撞箱直接复用按模型范围烘好的选择框（杆子 + 屏体），
 * 不做整格隐形墙；选择框按模型实际范围给（构造时传「北向选择框」，其余朝向
 * {@link #rotateY} 现算，伙伴格再按 {@code x -> 1 - x} 镜像）。
 */
public class BlockNcmPids extends HorizontalDirectionalBlock implements EntityBlock {

    /** 这一格是不是「自动拼上去的那半」。主格 false、伙伴格 true。 */
    public static final BooleanProperty MIRROR = BooleanProperty.create("mirror");

    /**
     * 选择框预计算表，索引 = {@code facing.get2DDataValue() * 2 + (mirror ? 1 : 0)}。
     * <p>
     * 原来 getShape 每次射线追踪都要走一遍 {@link #turns(Direction)} 的 switch、{@code +1 &3}
     * 和三元分支；这里在构造时按 8 种状态全部烘好，热路径只剩两次属性读取 + 一次数组索引。
     * 偶数下标 = 主格，奇数下标 = 伙伴格（几何按 x 镜像）。
     */
    private final VoxelShape[] shapes = new VoxelShape[8];

    public BlockNcmPids(Properties properties, VoxelShape northShape) {
        super(properties);
        VoxelShape northMirror = mirrorX(northShape);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            // blockstate 里 y = turns(facing) + 90°（模型整转 90° → 宽轴沿视线方向），
            // 选择框必须按同一个角度旋转才行。
            int rotation = (turns(facing) + 1) & 3;
            int base = facing.get2DDataValue() * 2;
            shapes[base] = rotateY(northShape, rotation);
            shapes[base + 1] = rotateY(northMirror, rotation);
        }
        registerDefaultState(defaultBlockState().setValue(MIRROR, false));
    }

    /**
     * 方块类型编解码器（1.20.4 的 {@code Block}/{@code HorizontalDirectionalBlock} 把它声明成抽象方法，
     * 不实现就编译不过）。
     * <p>
     * 只给「数据驱动方块 / 结构里的方块类型」用，本方块是纯代码构造、没有可序列化的额外参数，
     * 所以用 {@link MapCodec#unit(Object)} 返回自身实例即可；方块状态（facing / mirror）的序列化
     * 走的是 {@code BlockState} 自己的属性表，与这里无关。
     */
    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return MapCodec.unit(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        // ★ 必须自己加：{@link HorizontalDirectionalBlock} 只声明了 {@link #FACING} 常量，
        //   不会把属性注册进方块状态（原版 FenceGateBlock / WallSignBlock 都是自己 add 的）。
        //   漏了这一句的表现：一读 getValue(FACING) 就抛
        //   "Cannot get property DirectionProperty{name=facing} as it does not exist in Block{...}"，
        //   而第一次读它的是创造栏渲染物品时的 BlockStateBase$Cache（查形状），
        //   于是客户端在加载遮罩阶段直接崩、物品栏里也「看不到」新物品。
        builder.add(FACING, MIRROR);
    }

    /**
     * 方块实体只用来承载屏幕动态文字（当前 / 下一班车的倒计时、日期、滚动字幕）；
     * 屏幕本体和动画仍交给区块渲染器。
     */
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmPids(pos, state);
    }

    /**
     * 右键交互：
     * <ul>
     *   <li><b>MTR 刷子</b> → 打开 MTR 原版的 PIDS 配置界面（消息 / 隐藏班次 / 筛选站台 / 显示页），
     *       和 MTR 自家 PIDS 的刷子右键完全一致；</li>
     *   <li><b>石斧</b> → 打开本模组的「PIDS时间样式」UI（游戏时间 / 现实时间）。</li>
     * </ul>
     * 两者都在客户端/服务端各自处理：刷子那条走 MTR 的 S2C 包（只在服务端触发），
     * 时间样式那条走本模组的客户端 Screen。
     */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        ItemStack held = player.getItemInHand(hand);

        // 刷子：直接复用 MTR 4 的 PIDS 配置界面（PIDSConfigScreen）。
        // MTR 那条链路全部按 BlockPIDSBase.BlockEntityBase 判类型，本模组的方块实体继承了它，
        // 所以「打开界面 → 保存 → 同步」不用自己写任何包。
        if (state.is(ModRegistry.PIDS.get()) && Mtr.isBrush(held)) {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer
                    && level.getBlockEntity(pos) instanceof TileEntityNcmPids pids) {
                // 双格结构里配置只存在主格：先把 NBT 标脏同步给客户端，再打开主格的界面
                pids.markDirty2();
                org.mtr.mod.Init.REGISTRY.sendPacketToClient(
                        new org.mtr.mapping.holder.ServerPlayerEntity(serverPlayer),
                        new org.mtr.mod.packet.PacketOpenPIDSConfigScreen(
                                new org.mtr.mapping.holder.BlockPos(dataPos(pos, state)),
                                pids.maxArrivals));
            }
            return InteractionResult.SUCCESS;
        }

        if (!held.is(Items.STONE_AXE)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            // 原 Forge 版用 DistExecutor 隔离客户端类；Fabric 版隔到 client/ClientScreens（见该类注释）
            com.nanchangmetro.client.ClientScreens.openPidsStyle(pos);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public Item asItem() {
        // Forge 的 BlockItem 不会自动登记 Item.BY_BLOCK（见 ModRegistry 的说明），
        // 这里直接查注册时自己记的那张表，中键选取 / 掉落都靠它。
        return ModRegistry.pidsItem(this);
    }

    /** 伙伴格相对这一格的偏移方向：主格 → FACING（玩家侧），伙伴格 → 反方向（两格互指）。 */
    private static Direction partnerDirection(BlockState state) {
        Direction facing = state.getValue(FACING);
        return state.getValue(MIRROR) ? facing.getOpposite() : facing;
    }

    /** 双格结构里存数据的那一格（主格）：伙伴格转回主格坐标。 */
    public static BlockPos dataPos(BlockPos pos, BlockState state) {
        return state.getValue(MIRROR) ? pos.relative(partnerDirection(state)) : pos;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // MTR：facing = 玩家朝向的反向（指向玩家），第二格放在 facing 那一格。
        Direction facing = context.getHorizontalDirection().getOpposite();
        BlockPos partnerPos = context.getClickedPos().relative(facing);
        if (!context.getLevel().getBlockState(partnerPos).canBeReplaced()) {
            // 前面放不下另一半 —— 不许放，免得只剩半台
            return null;
        }
        return defaultBlockState().setValue(FACING, facing).setValue(MIRROR, false);
    }

    /** 主格放下后立刻补上伙伴格（只跑服务端；客户端靠方块状态同步）。 */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) {
            return;
        }
        BlockPos partnerPos = pos.relative(partnerDirection(state));
        if (level.getBlockState(partnerPos).canBeReplaced()) {
            level.setBlock(partnerPos, state.setValue(MIRROR, !state.getValue(MIRROR)), 3);
        }
    }

    /**
     * 掉落全由代码给（{@link #playerWillDestroy}），战利品表一律空 —— 照抄屏蔽门
     * {@code BlockNanchangPSDGlass#getDrops} 的方案。
     * <p>
     * ★ 只靠 {@code setBlock(AIR, 35)} 挡不住创造模式的掉落：{@code onDestroyedByPlayer}
     * 在 {@code playerWillDestroy} **之后**仍会拿旧 state 走 {@code Block.dropResources}，
     * 战利品表里有东西就会掉。所以必须把表断掉，再在玩家拆方块时手动补物品。
     */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, net.minecraft.world.level.storage.loot.LootParams.Builder params) {
        return java.util.List.of();
    }

    /**
     * 拆任意一格 → 另一格一起消失，整台只回收 1 个物品（生存模式）。
     * 伙伴格用 {@code setBlock(AIR, 35)} 抹掉，不掉落；创造模式一点都不给。
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos partnerPos = pos.relative(partnerDirection(state));
            if (level.getBlockState(partnerPos).is(this)) {
                level.setBlock(partnerPos, Blocks.AIR.defaultBlockState(), 35);
            }
            if (player == null || !player.isCreative()) {
                Item item = asItem();
                if (item != null) {
                    Block.popResource(level, pos, new ItemStack(item));
                }
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** 另一半没了（/setblock、爆炸、区块加载顺序等）→ 这一格也跟着消失，不留半台。 */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighbourState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighbourPos) {
        if (direction == partnerDirection(state) && !neighbourState.is(this)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighbourState, level, pos, neighbourPos);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                               CollisionContext context) {
        return shapes[state.getValue(FACING).get2DDataValue() * 2 + (state.getValue(MIRROR) ? 1 : 0)];
    }

    /**
     * 碰撞箱和选择框一致：杆子 + 屏体（伙伴格镜像）。这样既能挡住玩家 / 实体，
     * 又不会像整格方块那样把旁边空出来的地方也变成隐形墙。
     */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    /** 方块朝向 → 模型要转几次 90°（与 blockstates json 里的 y=0/90/180/270 一一对应）。 */
    private static int turns(Direction facing) {
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    /**
     * 把北向的选择框绕方块中心（Y 轴）转过 {@code turns} × 90°。
     * <p>
     * 变换和原版 blockstate 的 {@code "y"} 旋转同一套：{@code (x, z) -> (1 - z, x)} 转一次，
     * 所以 facing=east（y=90）时模型的正面（-z 那一侧）正好朝 +x。
     */
    private static VoxelShape rotateY(VoxelShape shape, int turns) {
        if (turns == 0 || shape.isEmpty()) {
            return shape;
        }
        VoxelShape result = Shapes.empty();
        for (AABB box : shape.toAabbs()) {
            double x0 = box.minX;
            double x1 = box.maxX;
            double z0 = box.minZ;
            double z1 = box.maxZ;
            for (int i = 0; i < turns; i++) {
                double nx0 = 1.0D - z1;
                double nx1 = 1.0D - z0;
                z0 = x0;
                z1 = x1;
                x0 = nx0;
                x1 = nx1;
            }
            result = Shapes.or(result, Shapes.create(new AABB(x0, box.minY, z0, x1, box.maxY, z1)));
        }
        return result;
    }

    /** 选择框按 {@code x -> 1 - x} 镜像（伙伴格的模型是主格模型转 180°）。 */
    private static VoxelShape mirrorX(VoxelShape shape) {
        if (shape.isEmpty()) {
            return shape;
        }
        VoxelShape result = Shapes.empty();
        for (AABB box : shape.toAabbs()) {
            result = Shapes.or(result, Shapes.create(
                    new AABB(1.0D - box.maxX, box.minY, box.minZ, 1.0D - box.minX, box.maxY, box.maxZ)));
        }
        return result;
    }
}
