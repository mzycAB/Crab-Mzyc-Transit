package com.nanchangmetro;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.MissingMappingsEvent;

import java.util.Map;
import java.util.function.Supplier;

/**
 * 兼容旧存档：把 1.0.11201 及以前的 {@code nanchangmetro:ncm_psd_*} 方块 ID
 * 重映射到改名后的 {@code nanchangmetro:psd_*_ncm}。
 *
 * <p>为什么要改名：mzycBetterMTR 认屏蔽门是看方块注册名的 <b>path 前缀</b>
 * （{@code psd_door*} / {@code psd_*}），原来的 {@code ncm_psd_*} 一个都不命中。
 * 详见 {@link ModRegistry} 顶部注释。
 *
 * <p>本类只处理「已经存进存档的方块 ID」。Forge 在读取世界时把找不到的 ID 收进
 * {@link MissingMappingsEvent}，这里 {@code remap(...)} 之后，旧世界里摆好的门 / 玻璃 /
 * 吊板会原样变成新方块（连方块实体数据也一起保留，因为 BlockEntityType 的注册名没改），
 * 用户不需要拆了重建，也不会看到「方块消失」。
 *
 * <p>注意事项：
 * <ul>
 *   <li>只对 <b>Block</b> 生效。物品的 ID 没改（还是 {@code ncm_psd_door} 等），
 *       所以背包里的物品、创造标签页都不受影响；</li>
 *   <li>{@code /setblock}、命令方块、结构文件里写死的旧方块 ID 不在本事件的处理范围内，
 *       请改用新 ID（{@code nanchangmetro:psd_door_ncm} 等）。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = NanchangMetro.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class LegacyBlockIds {

    private static final Map<String, Supplier<Block>> REMAP = Map.of(
            ModRegistry.LEGACY_DOOR, ModRegistry.PSD_DOOR::get,
            ModRegistry.LEGACY_DIAOBAN, ModRegistry.PSD_DIAOBAN::get,
            ModRegistry.LEGACY_DIAOBAN_LIGHT, ModRegistry.PSD_DIAOBAN_LIGHT::get,
            ModRegistry.LEGACY_GLASS, ModRegistry.PSD_GLASS::get,
            ModRegistry.LEGACY_GLASS_TOP, ModRegistry.PSD_GLASS_TOP::get
    );

    private LegacyBlockIds() {
    }

    @SubscribeEvent
    public static void onMissingMappings(MissingMappingsEvent event) {
        for (MissingMappingsEvent.Mapping<Block> mapping
                : event.getMappings(Registries.BLOCK, NanchangMetro.MOD_ID)) {
            Supplier<Block> target = REMAP.get(mapping.getKey().getPath());
            if (target == null) {
                continue;
            }
            Block block = target.get();
            if (block == null) {
                continue;
            }
            mapping.remap(block);
            ResourceLocation newId = BuiltInRegistries.BLOCK.getKey(block);
            NanchangMetro.LOGGER.info("[NCM] 旧存档方块 {} -> {}（mzycBetterMTR 兼容改名）",
                    mapping.getKey(), newId);
        }
    }
}
