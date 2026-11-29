package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import mtr.block.BlockStationNameWallBase;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 六种「站名（墙上）」共用的方块实体。
 * <p>
 * 颜色不写死在这里，而是问当前方块要（{@link BlockNcmStationNameWall#color()}）——
 * 这样 6 个变体可以共用一个 {@code BlockEntityType}，存档里也不用额外存颜色 / 字体。
 * <p>
 * 石斧 UI 会把「缩放」和「颜色设定」写进这里：字号百分比、颜色模式（默认 / 车站 / 线路 / RGB）、
 * RGB 值。全部写进 NBT，重进存档仍然有效。
 */
public class TileEntityNcmStationName extends BlockStationNameWallBase.TileEntityStationNameWallBase {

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
    public int getColor(BlockState state) {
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
    public void readCompoundTag(CompoundTag tag) {
        scalePercent = tag.contains(TAG_SCALE)
                ? Math.max(1, Math.min(tag.getInt(TAG_SCALE), MAX_RENDER_SCALE))
                : DEFAULT_SCALE;
        colorMode = tag.contains(TAG_COLOR_MODE)
                ? Math.max(COLOR_DEFAULT, Math.min(tag.getInt(TAG_COLOR_MODE), COLOR_RGB))
                : COLOR_DEFAULT;
        rgb = tag.contains(TAG_RGB) ? tag.getInt(TAG_RGB) & 0xFFFFFF : 0xFFFFFF;
    }

    @Override
    public void writeCompoundTag(CompoundTag tag) {
        tag.putInt(TAG_SCALE, scalePercent);
        tag.putInt(TAG_COLOR_MODE, colorMode);
        tag.putInt(TAG_RGB, rgb);
    }

    /** 让 UI 改完立刻同步给客户端（否则要等区块重发）。 */
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /**
     * 区块首次发给客户端时带上的数据。
     * <p>
     * 1.20.1 的 {@code BlockEntity#getUpdateTag()} 默认返回空 tag，必须重写成
     * {@code saveWithoutMetadata()}，否则客户端拿到的是「没有配置」的 BE，
     * 石斧 UI 一提交就退回默认值（{@link #getUpdatePacket()} 用的也是这个方法）。
     */
    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }
}
