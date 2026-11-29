package com.nanchangmetro.client;

import com.nanchangmetro.net.PidsTimeStyleSyncPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * 客户端 S2C 包接收器。
 * <p>
 * 原 Forge 版在 {@code PidsTimeStyleSyncPacket#handle} 里 {@code context.enqueueWork(...)}；
 * Fabric 的 typed 接收器跑在网络线程，这里显式切回客户端主线程再改渲染状态。
 */
public final class ClientPacketHandlers {

    private ClientPacketHandlers() {
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(PidsTimeStyleSyncPacket.TYPE,
                (packet, player, responseSender) ->
                        net.minecraft.client.Minecraft.getInstance().execute(packet::apply));
    }
}
