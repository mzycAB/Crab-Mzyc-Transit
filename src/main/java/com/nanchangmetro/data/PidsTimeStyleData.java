package com.nanchangmetro.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 世界存档里的 PIDS 时间样式（服务端权威）。
 * <p>
 * 存在主世界的数据目录里，跟着存档走：同一个世界所有玩家 / 所有 PIDS 共用一份设定。
 * 存档里没有这份数据时就是 {@link PidsTimeStyle#GAME_TIME}（第一次加入模组的默认值）。
 */
public final class PidsTimeStyleData extends SavedData {

    private static final String FILE_NAME = "nanchangmetro_pids_time_style";
    private static final String TAG_STYLE = "style";

    private int style = PidsTimeStyle.GAME_TIME;

    public static PidsTimeStyleData get(ServerLevel level) {
        ServerLevel overworld = level.getServer().overworld();
        // 1.20.4 的 computeIfAbsent 只收 (SavedData.Factory, 文件名)，工厂里带「新建 / 反序列化 / 数据修复类型」
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(PidsTimeStyleData::new, PidsTimeStyleData::load, DataFixTypes.LEVEL),
                FILE_NAME);
    }

    private static PidsTimeStyleData load(CompoundTag tag, HolderLookup.Provider registries) {
        PidsTimeStyleData data = new PidsTimeStyleData();
        data.style = PidsTimeStyle.clamp(tag.getInt(TAG_STYLE));
        return data;
    }

    public int style() {
        return style;
    }

    public void setStyle(int newStyle) {
        int clamped = PidsTimeStyle.clamp(newStyle);
        if (clamped != style) {
            style = clamped;
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(TAG_STYLE, style);
        return tag;
    }
}
