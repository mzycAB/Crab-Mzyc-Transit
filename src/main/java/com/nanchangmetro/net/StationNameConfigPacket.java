package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmStationNameWall;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 石斧 UI 关闭时发到服务端的「站名设定」。
 * <p>
 * 1.21.1 的 Fabric 网络 API 已改用原版 {@link CustomPacketPayload}（旧的
 * {@code FabricPacket} / {@code PacketType} 已移除），因此这里自带 {@link #STREAM_CODEC}。
 *
 * @param pos   站名牌方块位置
 * @param scale 缩放百分比（1 ~ 1000）
 * @param mode  颜色模式（0 默认 / 1 车站 / 2 线路 / 3 RGB）
 * @param rgb   自定义颜色（0xRRGGBB，仅 mode=3 时使用）
 */
public record StationNameConfigPacket(BlockPos pos, int scale, int mode, int rgb) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<StationNameConfigPacket> TYPE =
            new CustomPacketPayload.Type<>(NanchangMetro.id("station_name_config"));

    public static final StreamCodec<FriendlyByteBuf, StationNameConfigPacket> STREAM_CODEC =
            StreamCodec.of((buffer, packet) -> packet.write(buffer), StationNameConfigPacket::new);

    public StationNameConfigPacket(FriendlyByteBuf buffer) {
        this(buffer.readBlockPos(), buffer.readVarInt(), buffer.readUnsignedByte(), buffer.readInt());
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeVarInt(scale);
        buffer.writeByte(mode);
        buffer.writeInt(rgb);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** 服务端主线程执行（由 {@link NcmNetwork} 的接收器调度过来）。 */
    public static void handle(StationNameConfigPacket message, ServerPlayer player) {
        // 简单的距离校验，防止离得很远还改别人的牌子。
        boolean inRange = player.distanceToSqr(Vec3.atCenterOf(message.pos)) <= 64.0D * 64.0D;
        boolean success = inRange && BlockNcmStationNameWall.applyConfig(
                player.serverLevel(), message.pos, message.scale, message.mode, message.rgb);
        player.displayClientMessage(Component.literal(success ? "UI操作成功" : "UI操作失败"), false);
    }
}
