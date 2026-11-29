package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 司机门吊板的方块实体：只作为门灯 BER 的挂载点。
 * <p>
 * 吊板本体仍交给区块渲染器画，门灯由 {@code RenderNcmDriverDoorTop} 用全亮光照单独画；
 * 这里按 200ms 缓存正下方那扇门的方块实体，供 BER 每帧读开门进度决定灯亮 / 闪 / 灭。
 */
public class TileEntityNcmDriverDoorTop extends BlockEntity {

    private static final long DOOR_CACHE_MS = 200L;

    private boolean doorKnown;
    private long doorTime;
    private TileEntityNcmDriverDoor doorEntity;

    // 注：Fabric 1.20.4 的 BlockEntity 没有 getRenderBoundingBox() 这个视锥剔除钩子，
    // 剔除由 BER 的 getViewDistance()（RenderNcmDriverDoorTop 里已是 128 格）负责。

    public TileEntityNcmDriverDoorTop(BlockPos pos, BlockState state) {
        super(ModRegistry.DRIVER_DOOR_TOP_BE.get(), pos, state);
    }

    /** 正下方那扇门的开门进度（0~1）；找不到门时返回 -1，调用方回退到吊板自己的 open 状态。 */
    public float doorProgress() {
        TileEntityNcmDriverDoor door = door();
        return door == null ? -1.0F : door.progress();
    }

    @Nullable
    private TileEntityNcmDriverDoor door() {
        if (level == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (doorKnown && now - doorTime < DOOR_CACHE_MS) {
            return doorEntity;
        }
        TileEntityNcmDriverDoor found = null;
        for (int down = 1; down <= 2; down++) {
            BlockEntity be = level.getBlockEntity(worldPosition.below(down));
            if (be instanceof TileEntityNcmDriverDoor driverDoor) {
                found = driverDoor;
                break;
            }
        }
        doorEntity = found;
        doorKnown = true;
        doorTime = now;
        return found;
    }
}
