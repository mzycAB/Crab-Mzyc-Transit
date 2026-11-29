package com.nanchangmetro.item;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.block.BlockNanchangPSDGlass;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * 「南昌地铁屏蔽门玻璃」——一次放下**一整截玻璃墙**：下扇 + 上扇 + 顶上那格玻璃吊板（3 格高），
 * 和门洞一样高，接在门洞两侧就能把站台边砌满。
 * <p>
 * 朝向和门物品一致（{@code context.getHorizontalDirection()}），所以玻璃墙和门扇永远在
 * 同一个平面上、牌子朝同一边。
 * <p>
 * <b>2026-11-12 回退</b>：曾经给转角加过「按相邻墙 facing 自动纠偏 90°」的逻辑，
 * 实机确认会把正常放下的转角掰反。转角放置朝向恢复成和 2026-11-10（用户确认正常的版本）
 * <b>逐行一致</b>：一律用玩家视线方向，不做任何自动旋转 / 对齐。
 * <p>
 * 两个物品，只有放出来的形态不同：
 * <ul>
 *   <li>{@code ncm_psd_glass}（这个类的默认实例，形态 = {@code single}）——普通一格，
 *       两端都带立柱；想连成一整片拿 MTR 的刷子刷（见 {@link BlockNanchangPSDGlass#use}）；</li>
 *   <li>{@code ncm_psd_glass_end}（{@code endVariant = true}）——包里的「尾端」收头柱，
 *       柱子落在**没有墙的那一头**，用作整条屏蔽门/玻璃墙的最后一格。</li>
 * </ul>
 * 普通玻璃物品按着 Shift 放也会出尾端（老用法，保留着），但推荐直接用尾端物品。
 */
public class ItemNanchangPSDGlass extends Item {

    /** true = 这个物品放出来的是「尾端收头柱」。 */
    private final boolean endVariant;
    /** 放出来的玻璃吊板显示什么（混合 / 目的地 / 线路图）。 */
    private final BlockNanchangPSDGlass.SignMode signMode;

    public ItemNanchangPSDGlass(Properties properties) {
        this(properties, false);
    }

    public ItemNanchangPSDGlass(Properties properties, boolean endVariant) {
        this(properties, endVariant, BlockNanchangPSDGlass.SignMode.MIXED);
    }

    public ItemNanchangPSDGlass(Properties properties, boolean endVariant,
                                BlockNanchangPSDGlass.SignMode signMode) {
        super(properties);
        this.endVariant = endVariant;
        this.signMode = signMode;
    }

    /**
     * 物品下方蓝字说明（用户 20261118 / 20261119）：目的地玻璃写「目的地」、线路图玻璃写「线路图」、
     * 无信息玻璃写「无信息」，原混合玻璃不带说明（名字与外观都不变）。
     */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<net.minecraft.network.chat.Component> tooltip,
                                TooltipFlag flag) {
        String key = switch (signMode) {
            case DEST -> "item.nanchangmetro.ncm_psd_glass_dest.hint";
            case ROUTE -> "item.nanchangmetro.ncm_psd_glass_route.hint";
            case NONE -> "item.nanchangmetro.ncm_psd_glass_none.hint";
            default -> null;
        };
        if (key != null) {
            tooltip.add(net.minecraft.network.chat.Component.translatable(key)
                    .withStyle(net.minecraft.ChatFormatting.BLUE));
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();

        Direction facing = context.getHorizontalDirection();
        BlockPos base = context.getClickedPos().relative(context.getClickedFace());

        if (!canPlaceAt(level, base)) {
            return InteractionResult.FAIL;
        }

        Block block = ModRegistry.PSD_GLASS.get();

        if (!level.isClientSide) {
            // 普通玻璃默认就是独立一格（single，两端都有立柱），**不会**自动跟旁边的玻璃吸附；
            // 想连成一整片要拿 MTR 的刷子右键（见 BlockNanchangPSDGlass#use）。
            // 尾端物品（或普通玻璃按 Shift）= 尾端收头柱，柱子落在没有墙的那一头。
            boolean wantEnd = endVariant || (player != null && player.isShiftKeyDown());
            BlockNanchangPSDGlass.GlassSide side = wantEnd
                    ? BlockNanchangPSDGlass.endSideFor(level, base, facing)
                    : BlockNanchangPSDGlass.GlassSide.SINGLE;

            BlockState lower = block.defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                    .setValue(BlockNanchangPSDGlass.SIDE, side)
                    .setValue(BlockNanchangPSDGlass.SIGN_MODE, signMode)
                    .setValue(BlockNanchangPSDGlass.CONNECTED, false)
                    .setValue(BlockNanchangPSDGlass.HALF, DoubleBlockHalf.LOWER);

            level.setBlock(base, lower, 3);
            level.setBlock(base.above(), lower.setValue(BlockNanchangPSDGlass.HALF, DoubleBlockHalf.UPPER), 3);
            level.setBlock(base.above(2), ModRegistry.PSD_GLASS_TOP.get().defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                    .setValue(BlockNanchangPSDGlass.SIDE, side)
                    .setValue(BlockNanchangPSDGlass.SIGN_MODE, signMode), 3);

            if (player == null || !player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
        }

        SoundType sound = block.defaultBlockState().getSoundType();
        level.playSound(player, base, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0F) / 2.0F, sound.getPitch() * 0.8F);

        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** 一整截墙占 3 格高（下扇 / 上扇 / 玻璃吊板）。 */
    private static boolean canPlaceAt(Level level, BlockPos pos) {
        return level.getBlockState(pos).canBeReplaced()
                && level.getBlockState(pos.above()).canBeReplaced()
                && level.getBlockState(pos.above(2)).canBeReplaced();
    }
}
