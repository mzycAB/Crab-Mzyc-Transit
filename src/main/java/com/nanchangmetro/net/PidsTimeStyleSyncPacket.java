package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.data.PidsTimeStyle;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.network.FriendlyByteBuf;

/**
 * 服务端 → 客户端的 PIDS 时间样式同步（登录时发一次，改动后广播一次）。
 */
public record PidsTimeStyleSyncPacket(int style) implements FabricPacket {

    public static final PacketType<PidsTimeStyleSyncPacket> TYPE =
            PacketType.create(NanchangMetro.id("pids_time_style_sync"), PidsTimeStyleSyncPacket::new);

    public PidsTimeStyleSyncPacket(FriendlyByteBuf buffer) {
        this(buffer.readVarInt());
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(style);
    }

    @Override
    public PacketType<?> getType() {
        return TYPE;
    }

    /** 客户端主线程执行（由 client/ClientPacketHandlers 调度）。 */
    public void apply() {
        PidsTimeStyle.setClientStyle(style);
    }
}
