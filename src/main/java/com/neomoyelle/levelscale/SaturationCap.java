package com.neomoyelle.levelscale;

/**
 * {@code FoodData} 的「饱和倍率」入口。
 *
 * <p>原版的饱和度消耗写死在 {@code FoodData#tick} 里：每攒满 4 点消耗值，
 * 就从饱和度里扣掉整整 {@code 1.0}。所以「让每一格饱和度更耐烧」只能在这里改 ——
 * 扣减量变成 {@code 1 / 倍率}（倍率 3 时每 4 点消耗只掉 0.33 点饱和度）。</p>
 *
 * <p>{@code FoodData} 本身不持有玩家，所以由 {@link SaturationScaling} 每 tick 把玩家的
 * {@code saturation_multiplier} 属性值塞进来，Mixin 侧读字段做扣减。</p>
 *
 * <p>方法名带 {@code levelscale$} 前缀，避免和其它模组的 Mixin 注入撞名。</p>
 */
public interface SaturationCap {

    /** 设置饱和倍率；小于 1 会被夹成 1（不能比原版更容易饿）。 */
    void levelscale$setSaturationMultiplier(float multiplier);

    /** 当前饱和倍率，1.0 = 原版。 */
    float levelscale$getSaturationMultiplier();
}
