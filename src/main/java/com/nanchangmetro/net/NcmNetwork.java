package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 本模组唯一的网络通道。
 * <p>
 * 目前只用来把石斧 UI 的修改（缩放 / 颜色模式 / RGB）从客户端发给服务端。
 * 站名方块实体自己通过 {@code ClientboundBlockEntityDataPacket} 把结果同步回来。
 */
public final class NcmNetwork {

    private static final String PROTOCOL = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            NanchangMetro.id("main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    private NcmNetwork() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, StationNameConfigPacket.class,
                StationNameConfigPacket::encode,
                StationNameConfigPacket::decode,
                StationNameConfigPacket::handle);
        // PIDS 时间样式：C2S 提交修改、S2C 同步给所有客户端（全局设定，不跟单个 PIDS 走）
        CHANNEL.registerMessage(1, PidsTimeStylePacket.class,
                PidsTimeStylePacket::encode,
                PidsTimeStylePacket::decode,
                PidsTimeStylePacket::handle);
        CHANNEL.registerMessage(2, PidsTimeStyleSyncPacket.class,
                PidsTimeStyleSyncPacket::encode,
                PidsTimeStyleSyncPacket::decode,
                PidsTimeStyleSyncPacket::handle);
    }
}
