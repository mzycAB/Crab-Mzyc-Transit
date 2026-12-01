package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 屏蔽门门扇的方块实体（MTR 4 版）。
 * <p>
 * 继承 MTR 4 的 {@code BlockPSDAPGDoorBase.BlockEntityBase}，列车开关门时 MTR 会把车辆门开度
 * 通过 {@code setDoorValue} 推进来；动画推进由 {@link #advanceAll(float)} 每帧统一做一次，
 * 门扇 BER 与吊板指示灯都只读 {@link #lastRenderedOpen()}。
 * <p>
 * MTR 4 没有 {@code getOpen(delta)} 这种「带副作用」的 getter：开度推进在
 * {@code BlockEntityBase#tick(tickDelta)} 里，{@code getDoorValue()} 是纯读取。
 * 所以这里只在每帧的关卡渲染事件里对所有已加载门调一次 tick，视野内外、上下半扇
 * 推进量完全一致。
 */
public class TileEntityNanchangPSDDoor extends org.mtr.mod.block.BlockPSDAPGDoorBase.BlockEntityBase {

    /**
     * 客户端已加载的门列。{@link WeakHashMap} 保证区块卸载后自动释放。
     */
    private static final Set<TileEntityNanchangPSDDoor> CLIENT_LOADED =
            Collections.newSetFromMap(new WeakHashMap<>());

    /** 本 tick 内是否至少渲染过一帧：由 {@link #advanceAll(float)} 置位，{@link #tickFallback()} 消费。 */
    private static boolean frameRenderedThisTick;

    /** 本帧的门开度（0~1），由 {@link #advanceAll(float)} 每帧推进一次写入。 */
    private volatile float lastRenderedOpen;

    public TileEntityNanchangPSDDoor(BlockPos pos, BlockState state) {
        this(new org.mtr.mapping.holder.BlockPos(pos), new org.mtr.mapping.holder.BlockState(state));
    }

    public TileEntityNanchangPSDDoor(org.mtr.mapping.holder.BlockPos pos,
                                    org.mtr.mapping.holder.BlockState state) {
        super(com.nanchangmetro.compat.Mtr.blockEntityType(ModRegistry.PSD_DOOR_BE.get()), pos, state);
    }
    // 注：Fabric 1.20.4 的 BlockEntity 没有 getRenderBoundingBox() 这个钩子，
    // 剔除由 BER 的 getViewDistance()（RenderNanchangPSDDoor 里已是 128 格）负责；
    // 原来按滑移轴扩出来的 AABB 没有挂载点，20261129 起不再构造。

    /**
     * 客户端方块实体登记表，供 {@link #tickFallback()} / {@code advanceAll} 统一推进动画。
     * <p>
     * 原 Forge 版挂在 {@code onLoad()} 上；Fabric 1.20.4 的 {@code BlockEntity} 没有
     * {@code onLoad()} 钩子，改用 {@code setLevel(...)} —— 它同样是「方块实体被挂进世界」时
     * 由 {@code Level} 调用的那一次，语义等价（此时 level 已经有值）。
     */
    @Override
    public void setLevel(Level world) {
        super.setLevel(world);
        if (world != null && world.isClientSide) {
            CLIENT_LOADED.add(this);
        }
    }

    @Override
    public void markRemoved2() {
        // 服务端区块卸载走的是另一个线程，别去碰客户端的集合
        if (level != null && level.isClientSide) {
            CLIENT_LOADED.remove(this);
        }
        super.markRemoved2();
    }

    public float lastRenderedOpen() {
        return lastRenderedOpen;
    }

    /**
     * 每帧渲染前调用一次：把所有客户端已加载的门按同一个帧时长推进一次。
     * <p>
     * 完全关闭、且没有开门指令的门直接跳过（站台里绝大多数时间都是这种），
     * 既不浪费 CPU，也不会让静止的门被误推进。
     */
    public static void advanceAll(float tickDelta) {
        frameRenderedThisTick = true;
        if (!(tickDelta > 0.0F)) {
            return;
        }
        for (TileEntityNanchangPSDDoor door : CLIENT_LOADED) {
            if (door.level == null) {
                continue;
            }
            if (door.getDoorValue() <= 0.0D && door.lastRenderedOpen <= 0.0F) {
                continue;
            }
            door.tick(tickDelta);
            final double open = door.getDoorValue();
            door.lastRenderedOpen = open <= 0.0D ? 0.0F : (open >= 1.0D ? 1.0F : (float) open);
        }
    }

    /** 客户端每个 tick 末尾调用：这一 tick 一帧都没渲染（窗口最小化等）时按 1 tick 补推进一次。 */
    public static void tickFallback() {
        if (!frameRenderedThisTick) {
            advanceAll(1.0F);
        }
        frameRenderedThisTick = false;
    }
}
