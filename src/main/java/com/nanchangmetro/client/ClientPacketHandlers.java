package com.nanchangmetro.client;

import com.nanchangmetro.net.PidsTimeStyleSyncPacket;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * 客户端 S2C 包接收器。
 * <p>
 * 接收器跑在网络线程，这里显式切回客户端主线程再改渲染状态。
 */
public final class ClientPacketHandlers {

    private ClientPacketHandlers() {
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(PidsTimeStyleSyncPacket.TYPE,
                (payload, context) -> context.client().execute(payload::apply));
    }
}
