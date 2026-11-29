package com.nanchangmetro.net;

import com.nanchangmetro.data.PidsTimeStyle;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务端 → 客户端的 PIDS 时间样式同步（登录时发一次，改动后广播一次）。
 */
public record PidsTimeStyleSyncPacket(int style) {

    public static void encode(PidsTimeStyleSyncPacket message, FriendlyByteBuf buffer) {
        buffer.writeVarInt(message.style);
    }

    public static PidsTimeStyleSyncPacket decode(FriendlyByteBuf buffer) {
        return new PidsTimeStyleSyncPacket(buffer.readVarInt());
    }

    public static void handle(PidsTimeStyleSyncPacket message, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        int style = message.style;
        context.enqueueWork(() -> PidsTimeStyle.setClientStyle(style));
        context.setPacketHandled(true);
    }
}
