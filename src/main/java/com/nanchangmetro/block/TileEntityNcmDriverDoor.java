package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 司机门方块实体：只负责客户端的手动开门动画。
 * <p>
 * 服务端只写方块状态的 {@code open}，动画进度完全在客户端推进（每帧由
 * {@code PsdLineColorUpdater} 统一调用一次 {@link #advanceAll(float)}），
 * 上下两半格、吊板灯都读同一个状态，不会出现各转各的。
 */
public class TileEntityNcmDriverDoor extends BlockEntity {

    /** 全开 / 全关要用的 tick 数（约 0.5 秒）。 */
    private static final float SWING_TICKS = 10.0F;

    private static final Set<TileEntityNcmDriverDoor> CLIENT_LOADED =
            Collections.newSetFromMap(new WeakHashMap<>());

    private float progress;
    private boolean progressKnown;

    /** 这一格是不是上半扇（构造时固定，不用每帧读方块状态）。 */
    private final boolean upper;
    /** 上扇的进度主格（下扇）缓存；方块实体不会移动，正常只会查一次。 */
    private TileEntityNcmDriverDoor masterCache;

    public TileEntityNcmDriverDoor(BlockPos pos, BlockState state) {
        super(ModRegistry.DRIVER_DOOR_BE.get(), pos, state);
        this.upper = state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
    }

    // 注：Fabric 1.20.4 的 BlockEntity 没有 getRenderBoundingBox() 这个视锥剔除钩子，
    // 剔除由 BER 的 getViewDistance()（RenderNcmDriverDoor 里已是 128 格）负责。
    // 保留一条旧经验：盒子收得太紧（「本格 + 0.2 前伸」）时，视线侧偏超过约 60° 整扇门
    // 会被剔除消失；若以后恢复包围盒剔除，必须按门扇 90° 扫过的范围水平四向外扩 1 格。

    /**
     * 客户端登记（同 {@link TileEntityNanchangPSDDoor}）：Fabric 1.20.4 没有 {@code onLoad()}，
     * 用「被挂进世界」时调用的 {@code setLevel(...)} 代替。
     */
    @Override
    public void setLevel(Level world) {
        super.setLevel(world);
        if (world != null && world.isClientSide) {
            CLIENT_LOADED.add(this);
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && level.isClientSide) {
            CLIENT_LOADED.remove(this);
        }
        super.setRemoved();
    }

    /** 当前开度 0~1（第一次读时直接对齐方块状态，避免读档 / 放置后自己补一段动画）。 */
    public float progress() {
        // 上扇永远读下扇的进度：两半格各自推进时，只要有一边晚加载 / 晚初始化
        // （例如区块同步时上扇方块实体比下扇晚一帧出现），就会一快一慢、接缝错位。
        // 统一以铰链下方那半格为准，上下两片必定逐帧完全一致。
        TileEntityNcmDriverDoor master = masterDoor();
        if (master != null && master != this) {
            return master.progress();
        }
        BlockState state = getBlockState();
        // 不在动画中：静态就是「全关 / 全开」，直接给端点值，避免残留半开的进度
        //（ANIMATING 被清掉的那一刻，区块渲染器会接管静态显示，这里必须精确对齐）。
        if (!state.getValue(BlockNcmDriverDoor.ANIMATING)) {
            return state.getValue(BlockNcmDriverDoor.OPEN) ? 1.0F : 0.0F;
        }
        if (!progressKnown) {
            progress = state.getValue(BlockNcmDriverDoor.OPEN) ? 1.0F : 0.0F;
            progressKnown = true;
        }
        return progress;
    }

    /**
     * 这一格的「进度主格」：下扇返回自己，上扇返回正下方那扇门（找不到时返回 null）。
     * <p>
     * 下扇直接返回 {@code this}，不读方块状态；上扇把下扇引用缓存下来，
     * 每帧渲染 / 推进时不再走 {@code level.getBlockEntity} 查表。
     */
    @Nullable
    private TileEntityNcmDriverDoor masterDoor() {
        if (!upper) {
            return this;
        }
        TileEntityNcmDriverDoor cached = masterCache;
        if (cached != null && cached.level == level && !cached.isRemoved()) {
            return cached;
        }
        if (level == null) {
            return null;
        }
        BlockEntity below = level.getBlockEntity(worldPosition.below());
        if (below instanceof TileEntityNcmDriverDoor door) {
            masterCache = door;
            return door;
        }
        masterCache = null;
        return null;
    }

    /**
     * 每帧推进一次所有客户端司机门。只有没到目标值的门才动，静止的门不参与计算。
     * <p>
     * 上扇有下扇时跳过：它的开度直接读下扇，独立推进只会让两半速度分叉。
     */
    public static void advanceAll(float deltaTicks) {
        if (!(deltaTicks > 0.0F) || CLIENT_LOADED.isEmpty()) {
            return;
        }
        float step = deltaTicks / SWING_TICKS;
        for (TileEntityNcmDriverDoor door : CLIENT_LOADED) {
            if (door.level == null || door.isRemoved()) {
                continue;
            }
            if (door.upper && door.masterDoor() != null) {
                // 上扇跟随下扇，不单独推进
                continue;
            }
            BlockState state = door.getBlockState();
            float target = state.getValue(BlockNcmDriverDoor.OPEN) ? 1.0F : 0.0F;
            // 静态：直接把进度对齐端点，不参与插值（区块渲染器负责静态显示）。
            if (!state.getValue(BlockNcmDriverDoor.ANIMATING)) {
                door.progress = target;
                door.progressKnown = true;
                continue;
            }
            float current = door.progress();
            if (current == target) {
                continue;
            }
            float next = current < target
                    ? Math.min(target, current + step)
                    : Math.max(target, current - step);
            door.progress = next;
            door.progressKnown = true;
        }
    }
}
