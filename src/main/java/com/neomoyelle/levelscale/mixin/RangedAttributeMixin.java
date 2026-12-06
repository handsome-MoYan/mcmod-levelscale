package com.neomoyelle.levelscale.mixin;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neomoyelle.levelscale.LevelScaleConfig;

/**
 * 放宽护甲属性的上限。
 *
 * <p>原版 {@code Attributes.ARMOR} 是 {@code RangedAttribute(0, 30)}，
 * 超过 30 的部分会被 {@link RangedAttribute#sanitizeValue} 直接夹掉 —— 也就是说
 * 玩家把护甲倍率堆到 +150%（20 → 50）时，属性值只会停在 30，投入有一半打水漂。</p>
 *
 * <p>这里只在「被钳制的是护甲属性」时换成配置里的新上限，其它属性（生命、移速、攻击……）
 * 一律保持原版范围，避免顺手改坏别的系统。</p>
 *
 * <p>配置文件在属性初始化阶段可能还没加载，所以拿不到上限值时退回原版上限。</p>
 */
@Mixin(RangedAttribute.class)
public abstract class RangedAttributeMixin {

    @Inject(method = "sanitizeValue", at = @At("HEAD"), cancellable = true)
    private void levelscale$liftArmorCap(double value, CallbackInfoReturnable<Double> cir) {
        RangedAttribute self = (RangedAttribute) (Object) this;
        if (self != Attributes.ARMOR.value()) {
            return;
        }
        double max = LevelScaleConfig.SPEC.isLoaded()
                ? LevelScaleConfig.PLAYER_ARMOR_ATTRIBUTE_MAX.get()
                : self.getMaxValue();
        // 配置写小了也不能低于自身声明上限，否则等于偷偷削弱原版
        max = Math.max(max, self.getMaxValue());
        cir.setReturnValue(Double.isNaN(value) ? self.getMinValue() : Mth.clamp(value, self.getMinValue(), max));
    }
}
