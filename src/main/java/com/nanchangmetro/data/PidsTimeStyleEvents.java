package com.nanchangmetro.data;

import com.nanchangmetro.net.PidsTimeStyleSyncPacket;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

/**
 * 玩家进入服务器时把当前 PIDS 时间样式同步给他。
 * <p>
 * 只发一次就够：之后每次改动都会由 {@link com.nanchangmetro.net.PidsTimeStylePacket}
 * 广播给所有在线客户端。
 * <p>
 * 原 Forge 版是 {@code @EventBusSubscriber} + {@code PlayerEvent.PlayerLoggedInEvent}；
 * Fabric 对应 {@link ServerPlayConnectionEvents#JOIN}。
 */
public final class PidsTimeStyleEvents {

    private PidsTimeStyleEvents() {
    }

    /** 由 {@link com.nanchangmetro.NanchangMetro#onInitialize()} 调用一次。 */
    public static void init() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.player;
            int style = PidsTimeStyleData.get(player.serverLevel()).style();
            ServerPlayNetworking.send(player, new PidsTimeStyleSyncPacket(style));
        });
    }
}
