package com.nanchangmetro.reg;

import net.minecraft.resources.ResourceLocation;

/**
 * Fabric 版 {@code RegistryObject} 替身。
 * <p>
 * 全项目有 60 多处 {@code ModRegistry.XXX.get()} 的调用点（Forge 的 {@code RegistryObject}），
 * Fabric 没有那套延迟注册机制，但为了<b>让调用点零改动</b>，这里提供一个只有 {@code get()} /
 * {@code getId()} 的极简包装：注册在 {@code ModRegistry} 静态初始化时立即完成，
 * 包装里直接持有注册后的实例。
 * <p>
 * 与 Forge 的差别只在「注册时机」：Forge 是延迟到 {@code RegisterEvent} 才真正建对象，
 * Fabric 是立刻建。本模组所有方块 / 物品都在 {@code onInitialize()} 阶段注册，符合 Fabric 要求。
 *
 * @param <T> 注册表对象类型（Block / Item / BlockEntityType / CreativeModeTab）
 */
public final class RegObj<T> {

    private final ResourceLocation id;
    private final T value;

    public RegObj(ResourceLocation id, T value) {
        this.id = id;
        this.value = value;
    }

    /** 注册后的实例（永不为 null：Fabric 是立即注册，注册失败会直接抛异常）。 */
    public T get() {
        return value;
    }

    /** 注册名（Forge {@code RegistryObject#getId()} 的等价物，自检日志用）。 */
    public ResourceLocation getId() {
        return id;
    }
}
