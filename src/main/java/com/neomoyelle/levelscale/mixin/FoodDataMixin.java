package com.neomoyelle.levelscale.mixin;

import com.neomoyelle.levelscale.SaturationCap;

import net.minecraft.world.food.FoodData;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 「饱和倍率」：让每一格饱和度更耐烧，而<b>不抬高上限</b>。
 *
 * <p>原版 {@code FoodData#tick} 的消耗逻辑是每 4 点消耗值扣 1 格饱和度：</p>
 *
 * <pre>
 * if (this.saturationLevel &gt; 0.0F) {
 *     this.saturationLevel = Math.max(this.saturationLevel - 1.0F, 0.0F);
 * }
 * </pre>
 *
 * <p>这里只重定向那一次 {@code Math.max(FF)F}，把「减 1.0」换成「减 1 / 倍率」，
 * 于是倍率 3 时同样一段路只掉 1/3 的饱和度，饱食度也就晚 3 倍才开始掉。
 * 上限仍然是原版的 {@code foodLevel}，吃东西能存多少完全没变。</p>
 *
 * <p>整段 {@code tick} 里只有这一处浮点 {@code Math.max}（另一处是 int 重载），不会误伤。</p>
 */
@Mixin(FoodData.class)
public abstract class FoodDataMixin implements SaturationCap {

    @Shadow
    private float saturationLevel;

    @Unique
    private float levelscale$saturationMultiplier = 1.0F;

    @Override
    public void levelscale$setSaturationMultiplier(float multiplier) {
        this.levelscale$saturationMultiplier = Math.max(1.0F, multiplier);
    }

    @Override
    public float levelscale$getSaturationMultiplier() {
        return this.levelscale$saturationMultiplier;
    }

    @Redirect(method = "tick", at = @At(value = "INVOKE",
            target = "Ljava/lang/Math;max(FF)F", ordinal = 0))
    private float levelscale$drainSaturation(float original, float zero) {
        float multiplier = this.levelscale$saturationMultiplier;
        float drain = multiplier > 1.0F ? 1.0F / multiplier : 1.0F;
        return Math.max(this.saturationLevel - drain, zero);
    }
}
