package com.nanchangmetro.client;

import com.nanchangmetro.ModRegistry;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.server.packs.resources.PreparableReloadListener.PreparationBarrier;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import com.nanchangmetro.NanchangMetro;

/**
 * 客户端初始化：渲染层 / 方块实体渲染器 / 资源重载监听。
 * <p>
 * 原 Forge 版是 {@code @Mod.EventBusSubscriber(Bus.MOD, Dist.CLIENT)} 上的三个事件
 * （{@code FMLClientSetupEvent} / {@code EntityRenderersEvent.RegisterRenderers} /
 * {@code RegisterClientReloadListenersEvent}），Fabric 合并进
 * {@link NanchangMetroClient#onInitializeClient()} 调用的 {@link #init()}。
 */
public final class ClientEvents {

    private ClientEvents() {
    }

    public static void init() {
        registerBlockRenderLayers();
        registerBlockEntityRenderers();
        registerReloadListeners();
    }

    /**
     * 站台方块（香港）的渲染层。
     * <p>
     * MTR 的 {@code MTRClient} 对自家站台注册的是 {@code RenderType.cutout()}（见
     * {@code RegistryClient.registerBlockRenderType}）。我们的两份复制品是独立方块实例，
     * 不会命中那条注册；不补这一段的话 {@code platform_psd} 模型的顶面
     * （{@code nanchangmetro:block/transparent}）会被当成不透明贴图，
     * 屏蔽门下方的站台顶面变成一块白/黑的实心方块。
     * <p>
     * Fabric 用 {@link BlockRenderLayerMap}（原版 {@code ItemBlockRenderTypes} 也能用，
     * 但 Fabric 推荐这张表，且不需要额外 access widener）。
     */
    private static void registerBlockRenderLayers() {
        BlockRenderLayerMap.INSTANCE.putBlock(ModRegistry.PLATFORM.get(), RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(ModRegistry.PLATFORM_INDENTED.get(), RenderType.cutout());
        // PIDS（用户 20261123）：贴图带透明区（斜屏边缘、logo），不走 cutout 会被当成实心
        BlockRenderLayerMap.INSTANCE.putBlock(ModRegistry.PIDS.get(), RenderType.cutout());
        BlockRenderLayerMap.INSTANCE.putBlock(ModRegistry.PIDS_POLE.get(), RenderType.cutout());
    }

    private static void registerBlockEntityRenderers() {
        BlockEntityRendererRegistry.register(ModRegistry.PSD_DOOR_BE.get(), RenderNanchangPSDDoor::new);
        // 司机门（手动平开门）：门扇由 BER 绕铰链旋转，不交给区块渲染器
        BlockEntityRendererRegistry.register(ModRegistry.DRIVER_DOOR_BE.get(), RenderNcmDriverDoor::new);
        // 司机门吊板：本体走区块渲染器，这里只画中间那盏全亮门灯
        BlockEntityRendererRegistry.register(ModRegistry.DRIVER_DOOR_TOP_BE.get(), RenderNcmDriverDoorTop::new);
        // PIDS：屏幕本体走区块渲染器，这里叠动态文字（终点站 / 倒计时 / 日期 / 滚动字幕）
        BlockEntityRendererRegistry.register(ModRegistry.PIDS_BE.get(), RenderNcmPids::new);
        // 吊板：方块模型交给区块渲染器，这里额外画当前站名牌 + 指示灯 + 门灯下方的线路色带
        BlockEntityRendererRegistry.register(ModRegistry.PSD_DIAOBAN_BE.get(), RenderNanchangPSDDiaoban::new);
        // 玻璃吊板：只画门灯同一高度的线路色带
        BlockEntityRendererRegistry.register(ModRegistry.PSD_GLASS_TOP_BE.get(), RenderNanchangPSDGlassTop::new);
        // 站名（墙上）：六种变体共用一个方块实体类型，渲染器自己烘两种字体的站名贴图
        BlockEntityRendererRegistry.register(ModRegistry.STATION_NAME_WALL_BE.get(), RenderNcmStationNameWall::new);
    }

    /**
     * 资源重载（装卸资源包 / F3+T）后重建站名贴图与字体。
     * <p>
     * 旧行为：字体只在第一次出图时加载一次，改资源包要等「改站名」才刷新，改回旧站名又会
     * 命中旧字体烘的缓存。这里照天津地铁模组 {@code DynamicTextureCache#reload} 的做法，
     * 重载后把固定字体和所有站名贴图一起作废，下一帧按新字体重新烘。
     */
    private static void registerReloadListeners() {
        final SimplePreparableReloadListener<Void> delegate = new SimplePreparableReloadListener<>() {
            @Override
            protected Void prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
                return null;
            }

            @Override
            protected void apply(Void unused, ResourceManager resourceManager, ProfilerFiller profiler) {
                RenderNanchangPSDDiaoban.invalidateSigns();
                // 站名（墙上）的两套字体是模组内置、固定不换的，和 MTR 一样不在 F3+T 时作废：
                // 否则每次重载都要把视野内的站名墙全部重烘一遍，白白卡一下。
                // 当前站箭头贴图（MTR arrow.png）也跟着资源包走
                NcmSignBoards.reloadArrow();
                // 门扇的四元组缓存指向旧图集，也要一起作废
                RenderNanchangPSDDoor.invalidateModels();
                RenderNcmDriverDoor.invalidateModels();
                RenderNcmDriverDoorTop.invalidateModels();
                // 旋转文字的缓存是「字形像素」，字体一旦换过就不能继续命中
                PsdSignFont.clearRotatedCache();
            }
        };

        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new IdentifiableResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return NanchangMetro.id("client_cache");
                    }

                    @Override
                    public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resourceManager,
                                                          ProfilerFiller prepareProfiler, ProfilerFiller applyProfiler,
                                                          Executor backgroundExecutor, Executor gameExecutor) {
                        return delegate.reload(barrier, resourceManager, prepareProfiler, applyProfiler,
                                backgroundExecutor, gameExecutor);
                    }
                });
    }
}
