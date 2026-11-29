package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmPids;
import com.nanchangmetro.data.PidsTimeStyle;
import com.nanchangmetro.data.PidsTimeStyleData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 客户端石斧 UI 关闭时发到服务端的「PIDS 时间样式」。
 * <p>
 * 这是<b>全局</b>设定：改一次就改掉世界里所有 PIDS 的时间显示。服务端校验通过后写入存档，
 * 并立刻广播给所有在线客户端（包括发起修改的玩家自己）。
 *
 * @param pos   右键点到的 PIDS 位置（只用于距离 / 方块类型校验）
 * @param style {@link PidsTimeStyle#GAME_TIME} / {@link PidsTimeStyle#REAL_TIME}
 */
public record PidsTimeStylePacket(BlockPos pos, int style) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<PidsTimeStylePacket> TYPE =
            new CustomPacketPayload.Type<>(NanchangMetro.id("pids_time_style"));

    public static final StreamCodec<FriendlyByteBuf, PidsTimeStylePacket> STREAM_CODEC =
            StreamCodec.of((buffer, packet) -> packet.write(buffer), PidsTimeStylePacket::new);

    public PidsTimeStylePacket(FriendlyByteBuf buffer) {
        this(buffer.readBlockPos(), buffer.readVarInt());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeVarInt(style);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 服务端主线程执行。 */
    public static void handle(PidsTimeStylePacket message, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        // 和站名 UI 一样只做简单距离校验，避免离得很远还改别人的世界。
        boolean inRange = player.distanceToSqr(Vec3.atCenterOf(message.pos)) <= 64.0D * 64.0D;
        boolean isPids = level.getBlockState(message.pos).getBlock() instanceof BlockNcmPids;
        if (!inRange || !isPids) {
            player.displayClientMessage(Component.literal("UI操作失败"), false);
            return;
        }

        PidsTimeStyleData data = PidsTimeStyleData.get(level);
        data.setStyle(message.style);
        NcmNetwork.sendToAll(player.server, new PidsTimeStyleSyncPacket(data.style()));
        player.displayClientMessage(Component.literal("UI操作成功"), false);
    }
}
