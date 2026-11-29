package com.nanchangmetro.net;

import com.nanchangmetro.block.BlockNcmStationNameWall;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 石斧 UI 关闭时发到服务端的「站名设定」。
 *
 * @param pos   站名牌方块位置
 * @param scale 缩放百分比（1 ~ 1000）
 * @param mode  颜色模式（0 默认 / 1 车站 / 2 线路 / 3 RGB）
 * @param rgb   自定义颜色（0xRRGGBB，仅 mode=3 时使用）
 */
public record StationNameConfigPacket(BlockPos pos, int scale, int mode, int rgb) {

    public static void encode(StationNameConfigPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeVarInt(message.scale);
        buffer.writeByte(message.mode);
        buffer.writeInt(message.rgb);
    }

    public static StationNameConfigPacket decode(FriendlyByteBuf buffer) {
        return new StationNameConfigPacket(buffer.readBlockPos(), buffer.readVarInt(),
                buffer.readUnsignedByte(), buffer.readInt());
    }

    public static void handle(StationNameConfigPacket message, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        ServerPlayer player = context.getSender();
        if (player == null) {
            context.setPacketHandled(true);
            return;
        }
        context.enqueueWork(() -> {
            // 简单的距离校验，防止离得很远还改别人的牌子。
            boolean inRange = player.distanceToSqr(Vec3.atCenterOf(message.pos)) <= 64.0D * 64.0D;
            boolean success = inRange && BlockNcmStationNameWall.applyConfig(
                    player.serverLevel(), message.pos, message.scale, message.mode, message.rgb);
            player.displayClientMessage(Component.literal(success ? "UI操作成功" : "UI操作失败"), false);
        });
        context.setPacketHandled(true);
    }
}
