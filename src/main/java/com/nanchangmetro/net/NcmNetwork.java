package com.nanchangmetro.net;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 本模组唯一的网络通道（Minecraft 1.21.1 / MTR 4.1）。
 * <p>
 * 1.21.1 起 Fabric 网络 API 改为「原版 payload」模型：
 * <ul>
 *   <li>每个包实现 {@link net.minecraft.network.protocol.common.custom.CustomPacketPayload}，
 *       自带 {@code TYPE} 与 {@code STREAM_CODEC}；</li>
 *   <li>收发前必须在 {@link PayloadTypeRegistry} 的对应方向注册类型（C2S / S2C 各注册一次）；</li>
 *   <li>接收器拿到的是<b>已解码</b>的包对象 + 上下文，且跑在网络线程，必须自己切回主线程。</li>
 * </ul>
 * <p>
 * ⚠️ <b>不要</b>调用 MTR 自己的 {@code setupPackets}（4.1 起已无此入口）：
 * 那会覆盖 MTR 的通道，导致 MTR 原生 PIDS / 列车包失效。
 */
public final class NcmNetwork {

    private NcmNetwork() {
    }

    /** 注册包类型与 C2S 接收器（在 main 入口 {@code onInitialize} 里调用一次）。 */
    public static void register() {
        // 客户端 → 服务端
        PayloadTypeRegistry.playC2S().register(StationNameConfigPacket.TYPE, StationNameConfigPacket.STREAM_CODEC);
        PayloadTypeRegistry.playC2S().register(PidsTimeStylePacket.TYPE, PidsTimeStylePacket.STREAM_CODEC);
        // 服务端 → 客户端
        PayloadTypeRegistry.playS2C().register(PidsTimeStyleSyncPacket.TYPE, PidsTimeStyleSyncPacket.STREAM_CODEC);

        // 站名设定：石斧 UI → 服务端
        ServerPlayNetworking.registerGlobalReceiver(StationNameConfigPacket.TYPE,
                (payload, context) -> context.server().execute(
                        () -> StationNameConfigPacket.handle(payload, context.player())));

        // PIDS 时间样式：C2S 提交修改（S2C 同步见 client/ClientPacketHandlers）
        ServerPlayNetworking.registerGlobalReceiver(PidsTimeStylePacket.TYPE,
                (payload, context) -> context.server().execute(
                        () -> PidsTimeStylePacket.handle(payload, context.player())));
    }

    /**
     * S2C 广播给所有在线玩家。必须在服务端主线程调用（调用点都在包处理里，已经切过线程）。
     */
    public static void sendToAll(MinecraftServer server, PidsTimeStyleSyncPacket packet) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerPlayNetworking.send(player, packet);
        }
    }
}
