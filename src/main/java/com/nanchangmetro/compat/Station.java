package com.nanchangmetro.compat;

/**
 * MTR 3 风格的「车站」视图（id / 原始双语名 / 颜色）。
 */
public final class Station {

    public final long id;
    public String name;
    public int color;

    Station(long id) {
        this.id = id;
    }
}
