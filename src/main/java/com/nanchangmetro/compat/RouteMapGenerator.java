package com.nanchangmetro.compat;

import com.mojang.blaze3d.platform.NativeImage;

/**
 * MTR 3 {@code RouteMapGenerator} 里被本模组用到的静态方法。
 * MTR 4 的返回类型换成了 mapping 包装类，这里拆出底层的原生 NativeImage。
 */
public final class RouteMapGenerator {

    private RouteMapGenerator() {
    }

    public static NativeImage generateStationName(String stationName, float aspectRatio) {
        final org.mtr.mapping.holder.NativeImage image =
                org.mtr.mod.client.RouteMapGenerator.generateStationName(stationName, aspectRatio);
        return image == null ? null : image.data;
    }
}
