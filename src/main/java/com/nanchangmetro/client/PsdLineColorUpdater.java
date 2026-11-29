package com.nanchangmetro.client;

import com.nanchangmetro.block.PsdLine;
import com.nanchangmetro.block.TileEntityNanchangPSDDoor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;

/**
 * 每个客户端 tick 做三件「数据一变就立刻跟上」的事：
 * <ul>
 *   <li>{@link PsdLineColor#tick()}：MTR 线路颜色一变，所有色带在同一 tick 内换色；</li>
 *   <li>{@link RenderNanchangPSDDiaoban#tickStations()}：站名一改，所有吊板在同一 tick 内换字。</li>
 *   <li>{@link NcmSignBoards#tick()}：站名一改，玻璃吊板的「往XXX / 线路图」在同一 tick 内重烘。</li>
 *   <li>{@link TileEntityNanchangPSDDoor#tickFallback()}：整 tick 一帧都没渲染时补推进门动画。</li>
 * </ul>
 * 前两个是「各块方块自己的缓存 TTL 相位不同 → 换得先后不一」这类延迟的根因修复。
 * <p>
 * 另有两个世界渲染事件：每帧推进所有门的开合动画、每帧末释放被淘汰的吊板贴图。
 * <p>
 * Forge → Fabric 的事件对应（都经 javap 核对过 fabric-api 0.97.3 的实际字段）：
 * <ul>
 *   <li>{@code TickEvent.ClientTickEvent(END)} → {@link ClientTickEvents#END_CLIENT_TICK}；</li>
 *   <li>{@code RenderLevelStageEvent.Stage.AFTER_SKY} → {@link WorldRenderEvents#AFTER_ENTITIES}
 *       （Fabric 没有 AFTER_SKY；AFTER_ENTITIES 同样在本帧方块实体渲染期间、且不受单块剔除影响）；</li>
 *   <li>{@code RenderLevelStageEvent.Stage.AFTER_LEVEL} → {@link WorldRenderEvents#AFTER_TRANSLUCENT}。</li>
 * </ul>
 */
public final class PsdLineColorUpdater {

    private PsdLineColorUpdater() {
    }

    /** 由 {@link NanchangMetroClient#onInitializeClient()} 调用一次。 */
    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // MTR 4 的线路 / 车站数据是外部数据源，包装成 MTR3 风格视图供渲染层使用
            com.nanchangmetro.compat.ClientData.refresh();
            PsdLineColor.tick();
            // 吊板的整排序号 / 段序号每 tick 清一次缓存（结构变化最迟 1 tick 生效，
            // 避免每帧沿墙扫描；见 PsdLine#clearRenderCache 的注释）
            PsdLine.clearRenderCache();
            // 站名（墙上）的吸附矩形缓存：同样是「每帧沿墙扫描 → 每 tick 算一次」
            com.nanchangmetro.block.StationNameGrid.clearRenderCache();
            // 站名改了要立刻换字，不能等每块吊板各自的 2 秒缓存过期（见该方法的注释）
            RenderNanchangPSDDiaoban.tickStations();
            // 玻璃吊板的「往XXX方向 / 下一站 / 线路图」也要跟上改名（同一套站名指纹机制）
            NcmSignBoards.tick();
            // 只有整 tick 一帧都没渲染（窗口最小化等）时才会真的推进，正常渲染时是空操作
            TileEntityNanchangPSDDoor.tickFallback();
        });

        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            // 每帧渲染前统一推进一次所有门的开合动画。
            //
            // 必须做到「每帧一次、且与单个方块实体是否被视锥剔除无关」：MTR 的
            // getOpen(delta) 会推进动画，如果调用点跟着 BER 走，被剔除的门就没人推进、
            // 上下半扇还可能一个被剔除一个没被剔除，于是出现「视野内外的门、同一扇门的上下半扇
            // 开关速度都不一样」。这里用世界渲染事件（不受个别方块实体剔除影响）统一推进，
            // 门扇 BER 只读结果。
            float delta = Minecraft.getInstance().getTimer().getGameTimeDeltaTicks();
            TileEntityNanchangPSDDoor.advanceAll(delta);
            // 司机门是手动平开门，同样每帧统一推进一次，和 MTR 门互不影响
            com.nanchangmetro.block.TileEntityNcmDriverDoor.advanceAll(delta);
        });

        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> {
            // 本帧所有半透明批次都已提交（光影会攒到 beginTranslucents），
            // 这时才能安全释放本帧被 LRU 淘汰的吊板贴图（见 NcmSignBoards.PENDING_RELEASE）。
            NcmSignBoards.releasePendingTextures();
        });
    }
}
