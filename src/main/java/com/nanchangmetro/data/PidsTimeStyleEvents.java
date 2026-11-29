package com.nanchangmetro.data;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.net.NcmNetwork;
import com.nanchangmetro.net.PidsTimeStyleSyncPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

/**
 * 玩家进入服务器时把当前 PIDS 时间样式同步给他。
 * <p>
 * 只发一次就够：之后每次改动都会由 {@link com.nanchangmetro.net.PidsTimeStylePacket}
 * 广播给所有在线客户端。
 */
@Mod.EventBusSubscriber(modid = NanchangMetro.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class PidsTimeStyleEvents {

    private PidsTimeStyleEvents() {
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        int style = PidsTimeStyleData.get(player.serverLevel()).style();
        NcmNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new PidsTimeStyleSyncPacket(style));
    }
}
