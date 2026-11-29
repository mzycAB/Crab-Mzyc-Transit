package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import mtr.block.BlockPSDAPGDoorBase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Door tile entity. Reuses MTR's implementation so that MTR's train logic
 * ({@code TrainServer#openDoors}, which tests {@code instanceof TileEntityPSDAPGDoorBase})
 * drives the open/close animation automatically.
 */
public class TileEntityNanchangPSDDoor extends BlockPSDAPGDoorBase.TileEntityPSDAPGDoorBase {

    /**
     * 客户端已加载的门列。MTR 的开合动画不是靠 tick 推进的 —— 是每帧调
     * {@code getOpen(帧时长)} 推进的。现在统一由 {@link #advanceAll(float)} 每帧推一次，
     * 与单个方块实体是否被视锥剔除无关。
     * <p>
     * 只存客户端方块实体（服务端是另一批对象）；{@link WeakHashMap} 保证区块卸载后自动释放。
     */
    private static final Set<TileEntityNanchangPSDDoor> CLIENT_LOADED =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * 本 tick 内是否至少渲染过一帧：由 {@link #advanceAll(float)} 置位，
     * {@link #tickFallback()} 消费。只有「整 tick 一帧都没渲染」时才需要补推进。
     */
    private static boolean frameRenderedThisTick;

    /**
     * 本帧的门开度（0~1），由 {@link #advanceAll(float)} 每帧推进一次写入，
     * 门扇 BER 与吊板指示灯都只读它。
     * <p>
     * 为什么要有它：MTR 的 {@code getOpen(float)} <b>不是纯 getter</b> —— 它会按传入的
     * delta 把 {@code openClient} 往目标值推进（反汇编确认）。只要调用点跟着「谁渲染了」
     * 走，同一个门洞的上下半扇、视野内外的门就会拿到不同的推进量。把推进收敛到
     * {@link #advanceAll(float)} 一处、其余全部读缓存，才能保证速度一致。
     */
    private volatile float lastRenderedOpen;

    /**
     * 门叶的渲染包围盒，构造时算好复用。
     * <p>
     * MTR 的 {@code TileEntityPSDAPGDoorBase#getRenderBoundingBox()} 返回的是
     * {@code (-∞,-∞,-∞)~(∞,∞,∞)}，也就是每扇门都永远通过视锥测试 —— 一条站台几十个门洞
     * （每个 4 个方块实体）即使全在身后也照样跑 BER、拼顶点，这是滑动时掉帧的大头。
     * <p>
     * 我们的门叶模型每半格只占自己那一格，开门时只沿 {@code facing.getClockWise()} 这一条
     * 水平轴滑出 1 格。所以只在该轴两侧各留 1 格，另一条水平轴不外扩；
     * 既不会把滑出去的门叶裁掉，又能让背后的门正常被剔除。
     */
    private final AABB renderBox;

    public TileEntityNanchangPSDDoor(BlockPos pos, BlockState state) {
        super(ModRegistry.PSD_DOOR_BE.get(), pos, state);
        Direction slide = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getClockWise();
        this.renderBox = new AABB(pos).inflate(
                Math.abs(slide.getStepX()), 0.0D, Math.abs(slide.getStepZ()));
    }

    @Override
    public AABB getRenderBoundingBox() {
        return renderBox;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && level.isClientSide) {
            CLIENT_LOADED.add(this);
        }
    }

    @Override
    public void setRemoved() {
        // 服务端区块卸载走的是另一个线程，别去碰客户端的集合
        if (level != null && level.isClientSide) {
            CLIENT_LOADED.remove(this);
        }
        super.setRemoved();
    }

    public float lastRenderedOpen() {
        return lastRenderedOpen;
    }

    /**
     * 每帧渲染前调用一次：把所有客户端已加载的门按**同一个帧时长**推进一次
     * （已经完全关闭、且没有开门指令的门不推进，见下面的循环注释）。
     * <p>
     * <b>为什么不在门扇 BER 里推进：</b>MTR 的 {@code getOpen(delta)} 不是 getter，它会推进
     * {@code openClient}。以前由每个门扇的 BER 自己调 {@code getOpen(帧时长)} 推进，被视锥剔除
     * 的门则由客户端 tick 兜底按固定的 {@code 1.0/tick} 推进。两条路的推进量不同，于是：
     * <ul>
     *   <li>视野内与视野外的门开关速度不一样；</li>
     *   <li>上下半扇是两个独立方块实体，一个被剔除、一个没被剔除时，同一扇门上下两片速度也会分叉。</li>
     * </ul>
     * 现在推进只发生在这一处，且与单个方块实体是否被剔除无关；BER 退化成纯读取
     * （{@link #lastRenderedOpen()}）。
     * <p>
     * 帧时长与 MTR 原生门渲染器取的是同一个源（{@code MTRClient.getLastFrameDuration()}），
     * 所以视野内门外原本的滑动速度保持不变。
     */
    public static void advanceAll(float deltaTicks) {
        frameRenderedThisTick = true;
        if (!(deltaTicks > 0.0F)) {
            return;
        }
        for (TileEntityNanchangPSDDoor door : CLIENT_LOADED) {
            if (door.level == null) {
                continue;
            }
            // 只跳过「已经停在全关端点、目标也是关」的门（站台里绝大多数时间都是这种）。
            //
            // 2026-11-19 修复「关门有几秒延迟」：原来这里写的是
            // {@code door.isOpen() ? settled >= 0.99F : settled <= 0.0F}，把「全开」也当成
            // 静止状态跳过推进。但 MTR 关门时 {@code open} 不是一步从 32 跳到 0 的 ——
            // {@code Train#doorValue} 用 64 tick（约 3.2 秒）从 1 线性降到 0，
            // {@code TrainServer.openDoors} 每个 tick 把 {@code open = (int)(doorValue * 64)}
            // 重新同步下来，这三秒里 {@code isOpen()} 一直是 true。跳过推进于是让门停在
            // 全开位置一动不动，等 open 归零后才开始关 —— 用户看到的就是「关门前延迟几秒」。
            // MTR 原版门没这个问题，是因为它的渲染器每帧无条件调 {@code getOpen}。
            // 现在只在「完全关闭且没有开门指令」时才跳过；开门/开门动作中/关门动作中
            // 一律每帧推进一次，和 MTR 原版门完全同步。
            // 全关静止的门仍然不调跨模组的 getOpen（mzycBetterMTR 在该方法上挂了 mixin，
            // 每次调用都要扫注册名白名单 / 属性快照）。
            if (!door.isOpen() && door.lastRenderedOpen <= 0.0F) {
                continue;
            }
            float open = door.getOpen(deltaTicks);
            door.lastRenderedOpen = open < 0.0F ? 0.0F : (open > 1.0F ? 1.0F : open);
        }
    }

    /**
     * 客户端每个 tick 末尾调用：如果这一 tick **一帧都没渲染**（窗口最小化等），
     * 按 1 tick 补推一次，避免动画停住。
     * <p>
     * 正常渲染时 {@link #advanceAll(float)} 已经推进过，这里只看标志位、不会再推，
     * 所以不会出现「两条路各推一次」。
     */
    public static void tickFallback() {
        if (!frameRenderedThisTick) {
            advanceAll(1.0F);
        }
        frameRenderedThisTick = false;
    }
}
