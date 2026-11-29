package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.data.PidsTimeStyle;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 服务端 → 客户端的 PIDS 时间样式同步（登录时发一次，改动后广播一次）。
 */
public record PidsTimeStyleSyncPacket(int style) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<PidsTimeStyleSyncPacket> TYPE =
            new CustomPacketPayload.Type<>(NanchangMetro.id("pids_time_style_sync"));

    public static final StreamCodec<FriendlyByteBuf, PidsTimeStyleSyncPacket> STREAM_CODEC =
            StreamCodec.of((buffer, packet) -> packet.write(buffer), PidsTimeStyleSyncPacket::new);

    public PidsTimeStyleSyncPacket(FriendlyByteBuf buffer) {
        this(buffer.readVarInt());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(style);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 客户端主线程执行（由 {@code client/ClientPacketHandlers} 调度）。 */
    public void apply() {
        PidsTimeStyle.setClientStyle(style);
    }
}
