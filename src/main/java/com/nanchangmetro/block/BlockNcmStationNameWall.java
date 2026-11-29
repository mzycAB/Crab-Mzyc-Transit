package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.client.StationNameConfigScreen;
import mtr.block.BlockStationNameWallBase;
import mtr.mappings.BlockEntityMapper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import java.util.List;

/**
 * 南昌地铁「站名（墙上）」：MTR 原版 {@code mtr:station_name_wall} 的六份复制品。
 * <p>
 * 原版只有白 / 灰 / 黑三种文字颜色；这里把它们各复制两份，分别用
 * {@code ziti/站名A.ttf}（楷体）和 {@code ziti/站名B.ttf}（行书）两种字库渲染，
 * 于是物品栏里一共 6 个方块：白A、灰A、黑A、白B、灰B、黑B。
 * <p>
 * <b>吸附合并</b>：MTR 的站名渲染器只把「同一种方块」连成一条，继承
 * {@link BlockStationNameWallBase} 后这个特性自动生效；白/灰/黑、A/B 之间互不相连。
 * <p>
 * <b>石斧右键</b>打开「站名设定」UI：缩放百分比 + 颜色（默认 / 车站 / 线路 / RGB）。
 */
public class BlockNcmStationNameWall extends BlockStationNameWallBase {

    /** 文字颜色，数值与 MTR 原版 TileEntity 的 getColor 完全一致。 */
    public enum NameColor {
        /** 原版 {@code mtr:station_name_wall}。 */
        WHITE(-1, "白色"),
        /** 原版 {@code mtr:station_name_wall_gray}。 */
        GRAY(0xFFAAAAAA, "灰色"),
        /** 原版 {@code mtr:station_name_wall_black}。 */
        BLACK(0xFF000000, "黑色");

        private final int tint;
        private final String label;

        NameColor(int tint, String label) {
            this.tint = tint;
            this.label = label;
        }

        public int tint() {
            return tint;
        }

        public String label() {
            return label;
        }
    }

    /** 两套字体（对应资源包里的 station_name_a.ttf / station_name_b.ttf）。 */
    public enum FontSet {
        A,
        B
    }

    private final NameColor color;
    private final FontSet font;

    public BlockNcmStationNameWall(NameColor color, FontSet font) {
        // 与 MTR 原版三个站名墙方块完全相同的属性：
        // Blocks.lambda$static$130 里就是 of().requiresCorrectToolForDrops().strength(2).noOcclusion()
        super(BlockBehaviour.Properties.of()
                .requiresCorrectToolForDrops()
                .strength(2.0F)
                .noOcclusion());
        this.color = color;
        this.font = font;
    }

    public NameColor color() {
        return color;
    }

    public FontSet font() {
        return font;
    }

    /**
     * 石斧右键打开「站名设定」UI。
     * <p>
     * UI 只开在客户端；服务端返回 SUCCESS 消费掉这次右键，避免斧头继续做别的事。
     * 玩家关掉 UI 时客户端才会把修改发给服务端，所以这里不需要真的改世界。
     */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (!player.getItemInHand(hand).is(Items.STONE_AXE)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> StationNameConfigScreen.open(pos));
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * 原版 MTR 会在这里追加「颜色和文字取决于车站」；现在颜色由石斧 UI 决定，
     * 这段提示已经不对了，直接不写。
     */
    @Override
    public void appendHoverText(ItemStack stack, BlockGetter level, List<Component> tooltip,
                                TooltipFlag flag) {
    }

    /**
     * 服务端应用石斧 UI 的修改：缩放 + 颜色模式 / RGB，吸附在一起的整块牌子一起改。
     * <p>
     * 整块牌子（cols × rows）的范围由 {@link StationNameGrid} 算，和渲染器用的是同一套规则，
     * 所以「UI 改一块」= 「整块牌子一起变」，不会出现只改了一半的情况。
     *
     * @return 是否成功（方块还在、参数合法、至少改到一个方块实体）
     */
    public static boolean applyConfig(Level level, BlockPos pos, int scale, int mode, int rgb) {
        if (level.isClientSide) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockNcmStationNameWall block)
                || !state.hasProperty(HorizontalDirectionalBlock.FACING)) {
            return false;
        }
        if (scale < 1 || scale > TileEntityNcmStationName.MAX_RENDER_SCALE
                || mode < TileEntityNcmStationName.COLOR_DEFAULT
                || mode > TileEntityNcmStationName.COLOR_RGB) {
            return false;
        }

        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        boolean applied = false;
        for (BlockPos cell : StationNameGrid.cells(level, pos, block, facing)) {
            if (level.getBlockEntity(cell) instanceof TileEntityNcmStationName tileEntity) {
                tileEntity.setConfig(scale, mode, rgb);
                syncConfig(level, tileEntity);
                applied = true;
            }
        }
        return applied;
    }

    /**
     * 贴着已有牌子放新方块时，继承整块牌子的设定。
     * <p>
     * 整块牌子读的是左下角那一格的设定（见 {@link StationNameGrid#anchor}），
     * 新放的格子如果保留默认值，一旦它变成新的锚点，整块牌子就会「跳回默认」。
     * 所以在放置时从上下左右同款、同朝向的邻居抄一份，整块牌子始终是同一份设定。
     */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !state.hasProperty(HorizontalDirectionalBlock.FACING)) {
            return;
        }
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        for (Direction side : new Direction[]{
                facing.getClockWise(), facing.getCounterClockWise(), Direction.UP, Direction.DOWN}) {
            BlockPos neighbourPos = pos.relative(side);
            if (level.getBlockState(neighbourPos).getBlock() != state.getBlock()) {
                continue;
            }
            if (level.getBlockEntity(neighbourPos) instanceof TileEntityNcmStationName neighbour
                    && level.getBlockEntity(pos) instanceof TileEntityNcmStationName self) {
                self.setConfig(neighbour.scalePercent(), neighbour.colorMode(), neighbour.rgb());
                syncConfig(level, self);
            }
            return;
        }
    }

    /** 把新的缩放 / 颜色立刻发给客户端（只发 NBT，不动方块状态）。 */
    private static void syncConfig(Level level, TileEntityNcmStationName tileEntity) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        for (ServerPlayer player : serverLevel.players()) {
            player.connection.send(ClientboundBlockEntityDataPacket.create(tileEntity));
        }
    }

    @Override
    public BlockEntityMapper createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmStationName(pos, state);
    }

    /**
     * 1.20.1 的 {@code EntityBlock} 入口。MTR 的默认实现用 SRG 名字
     * （{@code m_142194_}），在官方映射的编译环境里不会被 javac 认成
     * {@code newBlockEntity}，所以这里显式实现一份（重混淆后正好对上）。
     */
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmStationName(pos, state);
    }

    @Override
    public Item asItem() {
        return ModRegistry.stationNameItem(this);
    }
}
