package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.nbt.CompoundTag;
import org.mtr.block.BlockStationNameWallBase;

/**
 * 六种「站名（墙上）」共用的方块实体。
 * <p>
 * 颜色不写死在这里，而是问当前方块要（{@link BlockNcmStationNameWall#color()}）——
 * 这样 6 个变体可以共用一个 {@code BlockEntityType}，存档里也不用额外存颜色 / 字体。
 * <p>
 * 石斧 UI 会把「缩放」和「颜色设定」写进这里：字号百分比、颜色模式（默认 / 车站 / 线路 / RGB）、
 * RGB 值。全部写进 NBT，重进存档仍然有效。
 * <p>
 * MTR 4 的方块实体基类已经把 NBT 同步（writeCompoundTag → 更新包 / 保存）全部封好，
 * 这里只实现字段的读写。
 */
public class TileEntityNcmStationName extends BlockStationNameWallBase.BlockEntityWallBase {

    /** 不设置时的原始大小（100%）。 */
    public static final int DEFAULT_SCALE = 100;

    /** 石斧 UI 的缩放上限：1000%（10 倍），再大只是笔画碎片且烘焙很慢。 */
    public static final int MAX_RENDER_SCALE = 1000;

    public static final int COLOR_DEFAULT = 0;
    public static final int COLOR_STATION = 1;
    public static final int COLOR_ROUTE = 2;
    public static final int COLOR_RGB = 3;

    private static final String TAG_SCALE = "ncm_scale";
    private static final String TAG_COLOR_MODE = "ncm_color_mode";
    private static final String TAG_RGB = "ncm_rgb";

    private int scalePercent = DEFAULT_SCALE;
    private int colorMode = COLOR_DEFAULT;
    private int rgb = 0xFFFFFF;

    public TileEntityNcmStationName(BlockPos pos, BlockState state) {
        super(ModRegistry.STATION_NAME_WALL_BE.get(), pos, state);
    }


    @Override
    public int getColor(net.minecraft.world.level.block.state.BlockState state) {
        return state.getBlock() instanceof BlockNcmStationNameWall wall
                ? wall.color().tint()
                : BlockNcmStationNameWall.NameColor.WHITE.tint();
    }

    /** 当前字号（百分比，100 = 原始大小）。 */
    public int scalePercent() {
        return scalePercent;
    }

    public int colorMode() {
        return colorMode;
    }

    /** 自定义 RGB（0xRRGGBB）。 */
    public int rgb() {
        return rgb;
    }

    /** 石斧 UI 一次性写入三个值；有任何变化就标脏，等待区块保存。 */
    public void setConfig(int scale, int mode, int color) {
        int newScale = Math.max(1, Math.min(scale, MAX_RENDER_SCALE));
        int newMode = Math.max(COLOR_DEFAULT, Math.min(mode, COLOR_RGB));
        int newRgb = color & 0xFFFFFF;

        boolean changed = false;
        if (newScale != scalePercent) {
            scalePercent = newScale;
            changed = true;
        }
        if (newMode != colorMode) {
            colorMode = newMode;
            changed = true;
        }
        if (newRgb != rgb) {
            rgb = newRgb;
            changed = true;
        }
        if (changed) {
            setChanged();
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        scalePercent = tag.contains(TAG_SCALE)
                ? Math.max(1, Math.min(tag.getInt(TAG_SCALE), MAX_RENDER_SCALE))
                : DEFAULT_SCALE;
        colorMode = tag.contains(TAG_COLOR_MODE)
                ? Math.max(COLOR_DEFAULT, Math.min(tag.getInt(TAG_COLOR_MODE), COLOR_RGB))
                : COLOR_DEFAULT;
        rgb = tag.contains(TAG_RGB) ? tag.getInt(TAG_RGB) & 0xFFFFFF : 0xFFFFFF;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_SCALE, scalePercent);
        tag.putInt(TAG_COLOR_MODE, colorMode);
        tag.putInt(TAG_RGB, rgb);
    }

    /**
     * ★ 1.21.1 / MTR 4.1（20261130 修复「字体大小/颜色退出 UI 后无法应用」）：
     * 4.0 时代 MTR 的 {@code BlockEntityExtension} 自带 getUpdateTag / getUpdatePacket，
     * 4.1 的站名墙方块实体基类改回<b>原版 BlockEntity</b>，而原版默认
     * {@code getUpdateTag} 返回空 NBT、客户端收到空标签会直接跳过应用
     * （客户端链路是 tag.isEmpty() 就 return）——石斧 UI 存到服务端的设定因此永远到不了客户端。
     * 这里补上标准的「整份 NBT 同步」，客户端经 {@code loadWithComponents} 落回
     * {@link #loadAdditional}，渲染器下一帧就能读到新设定。
     */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public net.minecraft.network.protocol.Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
