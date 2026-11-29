package com.nanchangmetro.net;

import com.nanchangmetro.NanchangMetro;
import com.nanchangmetro.block.BlockNcmStationNameWall;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 石斧 UI 关闭时发到服务端的「站名设定」。
 *
 * @param pos   站名牌方块位置
 * @param scale 缩放百分比（1 ~ 1000）
 * @param mode  颜色模式（0 默认 / 1 车站 / 2 线路 / 3 RGB）
 * @param rgb   自定义颜色（0xRRGGBB，仅 mode=3 时使用）
 */
public record StationNameConfigPacket(BlockPos pos, int scale, int mode, int rgb) implements FabricPacket {

    public static final PacketType<StationNameConfigPacket> TYPE =
            PacketType.create(NanchangMetro.id("station_name_config"), StationNameConfigPacket::new);

    public StationNameConfigPacket(FriendlyByteBuf buffer) {
        this(buffer.readBlockPos(), buffer.readVarInt(), buffer.readUnsignedByte(), buffer.readInt());
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeVarInt(scale);
        buffer.writeByte(mode);
        buffer.writeInt(rgb);
    }

    @Override
    public PacketType<?> getType() {
        return TYPE;
    }

    /**
     * 服务端主线程执行（由 {@link NcmNetwork} 的接收器用 {@code server.execute} 调度过来）。
     * <p>
     * Forge 版的 {@code NetworkEvent.Context#enqueueWork} / {@code setPacketHandled}
     * 在 Fabric 里没有对应物：接收器本身跑在网络线程，所以「切主线程」放在接收器里，
     * 这里只剩业务逻辑。
     */
    public static void handle(StationNameConfigPacket message, ServerPlayer player) {
        // 简单的距离校验，防止离得很远还改别人的牌子。
        boolean inRange = player.distanceToSqr(Vec3.atCenterOf(message.pos)) <= 64.0D * 64.0D;
        boolean success = inRange && BlockNcmStationNameWall.applyConfig(
                player.serverLevel(), message.pos, message.scale, message.mode, message.rgb);
        player.displayClientMessage(Component.literal(success ? "UI操作成功" : "UI操作失败"), false);
    }
}
