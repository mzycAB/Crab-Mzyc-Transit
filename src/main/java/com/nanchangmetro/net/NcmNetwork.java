package com.nanchangmetro.net;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 本模组唯一的网络通道。
 * <p>
 * 目前只用来把石斧 UI 的修改（缩放 / 颜色模式 / RGB / PIDS 时间样式）从客户端发给服务端，
 * 以及把 PIDS 时间样式广播回客户端。站名方块实体自己通过
 * {@code ClientboundBlockEntityDataPacket} 把结果同步回来。
 * <p>
 * Forge 的 {@code SimpleChannel} ↔ Fabric 的 {@code PacketType} + {@code registerGlobalReceiver}：
 * <ul>
 *   <li>Fabric 没有协议号 / 通道握手，包体结构由每个 {@code PacketType} 自己的 write/read 决定；</li>
 *   <li>typed 接收器（{@code registerGlobalReceiver(PacketType, PlayPacketHandler)}）
 *       直接给<b>已解码</b>的包对象，不再手工 {@code TYPE.read(buf)}；</li>
 *   <li>接收器跑在网络线程上，必须自己 {@code server.execute(...)} 切回主线程。</li>
 * </ul>
 * <p>
 * ⚠️ <b>不要</b>调用 {@code org.mtr.mod.Init.REGISTRY.setupPackets(...)}：
 * MTR 的 Registry 内部只有一个 packetsIdentifier 字段，再 setup 一次会覆盖 MTR 自己的通道，
 * 导致 MTR 原生 PIDS / 列车包失效。
 */
public final class NcmNetwork {

    private NcmNetwork() {
    }

    /** 注册 C2S 接收器（在 main 入口 {@code onInitialize} 里调用一次）。 */
    public static void register() {
        // 站名设定：石斧 UI → 服务端
        ServerPlayNetworking.registerGlobalReceiver(StationNameConfigPacket.TYPE,
                (packet, player, responseSender) ->
                        player.server.execute(() -> StationNameConfigPacket.handle(packet, player)));

        // PIDS 时间样式：C2S 提交修改（S2C 同步见 ClientPacketHandlers）
        ServerPlayNetworking.registerGlobalReceiver(PidsTimeStylePacket.TYPE,
                (packet, player, responseSender) ->
                        player.server.execute(() -> PidsTimeStylePacket.handle(packet, player)));
    }

    /**
     * S2C 广播给所有在线玩家（替代 Forge 的 {@code PacketDistributor.ALL.noArg()}）。
     * <p>
     * 必须在服务端主线程调用（调用点都在包处理里，已经切过线程）。
     */
    public static void sendToAll(MinecraftServer server, PidsTimeStyleSyncPacket packet) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerPlayNetworking.send(player, packet);
        }
    }
}
