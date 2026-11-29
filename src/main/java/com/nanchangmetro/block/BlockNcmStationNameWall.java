package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.client.StationNameConfigScreen;
import com.nanchangmetro.compat.Mtr;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockSettings;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.Item;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.LivingEntity;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.TooltipContext;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.BlockEntityExtension;
import org.mtr.mod.block.BlockStationNameWallBase;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 南昌地铁「站名（墙上）」：MTR 4 原版 {@code mtr:station_name_wall} 的六份复制品。
 * <p>
 * 原版只有白 / 灰 / 黑三种文字颜色；这里把它们各复制两份，分别用
 * {@code ziti/站名A.ttf}（楷体）和 {@code ziti/站名B.ttf}（行书）两种字库渲染。
 * <p>
 * 继承 MTR 4 的 {@link BlockStationNameWallBase}：朝向属性、薄板形状、吸附合并的
 * 方块实体基类都沿用；渲染仍然是本模组自己的 BER（二维吸附 + 打包字体 + 石斧 UI 设定）。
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
        // 与 MTR 原版三个站名墙方块完全相同的属性
        super(new BlockSettings(BlockBehaviour.Properties.of()
                .requiresCorrectToolForDrops()
                .strength(2.0F)
                .noOcclusion()));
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
    public ActionResult onUse2(BlockState state, World world, BlockPos pos, PlayerEntity player,
                               Hand hand, org.mtr.mapping.holder.BlockHitResult hit) {
        if (!player.getMainHandStack().data.is(net.minecraft.world.item.Items.STONE_AXE)) {
            return ActionResult.PASS;
        }
        if (world.isClient()) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> StationNameConfigScreen.open(pos.data));
        }
        return ActionResult.SUCCESS;
    }

    /** 原版 MTR 会在这里追加「颜色和文字取决于车站」；现在颜色由石斧 UI 决定，不写。 */
    @Override
    public void addTooltips(ItemStack stack, @Nullable org.mtr.mapping.holder.BlockView world,
                            List<MutableText> tooltip, TooltipContext options) {
    }

    /**
     * 服务端应用石斧 UI 的修改：缩放 + 颜色模式 / RGB，吸附在一起的整块牌子一起改。
     * <p>
     * 整块牌子（cols × rows）的范围由 {@link StationNameGrid} 算，和渲染器用的是同一套规则。
     *
     * @return 是否成功（方块还在、参数合法、至少改到一个方块实体）
     */
    public static boolean applyConfig(Level level, net.minecraft.core.BlockPos pos, int scale, int mode, int rgb) {
        if (level.isClientSide) {
            return false;
        }
        net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockNcmStationNameWall block)
                || !state.hasProperty(Mtr.FACING)) {
            return false;
        }
        if (scale < 1 || scale > TileEntityNcmStationName.MAX_RENDER_SCALE
                || mode < TileEntityNcmStationName.COLOR_DEFAULT
                || mode > TileEntityNcmStationName.COLOR_RGB) {
            return false;
        }

        net.minecraft.core.Direction facing = state.getValue(Mtr.FACING);
        boolean applied = false;
        for (net.minecraft.core.BlockPos cell : StationNameGrid.cells(level, pos, block, facing)) {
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
     */
    @Override
    public void onPlaced2(World world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.onPlaced2(world, pos, state, placer, stack);
        final Level level = world.data;
        final net.minecraft.core.BlockPos mcPos = pos.data;
        final net.minecraft.world.level.block.state.BlockState mcState = state.data;
        if (level.isClientSide || !mcState.hasProperty(Mtr.FACING)) {
            return;
        }
        net.minecraft.core.Direction facing = mcState.getValue(Mtr.FACING);
        for (net.minecraft.core.Direction side : new net.minecraft.core.Direction[]{
                facing.getClockWise(), facing.getCounterClockWise(),
                net.minecraft.core.Direction.UP, net.minecraft.core.Direction.DOWN}) {
            net.minecraft.core.BlockPos neighbourPos = mcPos.relative(side);
            if (level.getBlockState(neighbourPos).getBlock() != mcState.getBlock()) {
                continue;
            }
            if (level.getBlockEntity(neighbourPos) instanceof TileEntityNcmStationName neighbour
                    && level.getBlockEntity(mcPos) instanceof TileEntityNcmStationName self) {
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
    public BlockEntityExtension createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNcmStationName(pos.data, state.data);
    }

    /**
     * MTR 的 {@code BlockWithEntity} 默认实现用的是 SRG 名（{@code m_142194_}），
     * 和编译期官方名的 {@code newBlockEntity} 不是同一个方法，所以这里显式实现一次。
     */
    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        return new TileEntityNcmStationName(pos, state);
    }

    @Override
    public Item asItem2() {
        return new Item(ModRegistry.stationNameItem(this));
    }
}
