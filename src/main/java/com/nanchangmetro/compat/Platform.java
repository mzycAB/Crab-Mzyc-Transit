package com.nanchangmetro.compat;

/**
 * MTR 3 风格的「站台」视图（id + 站台名）。
 */
public final class Platform {

    public final long id;
    public String name;

    Platform(long id) {
        this.id = id;
    }
}
