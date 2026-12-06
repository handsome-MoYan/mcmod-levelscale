package com.neomoyelle.levelscale.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neomoyelle.levelscale.ArmorPiercing;
import com.neomoyelle.levelscale.LevelScaleConfig;

/**
 * 重写护甲减伤的两处边界。
 *
 * <p>原版公式（1.21.1）：</p>
 *
 * <pre>
 * f      = 2 + toughness / 4
 * 有效甲 = clamp(armor - damage / f, armor * 0.2, <b>20</b>)
 * 减伤   = 有效甲 / 25          → 最高 80%
 * </pre>
 *
 * <p>两个问题：</p>
 * <ol>
 *     <li>有效甲封顶 20，所以护甲堆到 30 还是 50，减伤都只有 80% —— 倍率护甲完全白投；</li>
 *     <li>没有护甲穿透，高等级怪打穿甲玩家时伤害会被这条硬上限吃掉。</li>
 * </ol>
 *
 * <p>处理方式：</p>
 * <ul>
 *     <li>护甲 ≤ 20 且没有穿透时<b>完全不插手</b>，原版手感一模一样；</li>
 *     <li>护甲 &gt; 20 时把有效甲上限抬到 {@code 25 × armorReductionCap}（默认 95% 封顶）；</li>
 *     <li>攻击者是高等级怪时，最终减伤按穿透比例打折 {@link ArmorPiercing#penetration}。</li>
 * </ul>
 *
 * <p>破甲附魔（1.21 的 Breach）走的是 {@code EnchantmentHelper.modifyArmorEffectiveness}，
 * 这里照原样调一遍，所以穿透与破甲是叠乘关系，不会把附魔吃掉。</p>
 */
@Mixin(CombatRules.class)
public class CombatRulesMixin {

    @Inject(method = "getDamageAfterAbsorb", at = @At("HEAD"), cancellable = true)
    private static void levelscale$absorb(LivingEntity entity, float damage, DamageSource source,
                                          float armorValue, float armorToughness,
                                          CallbackInfoReturnable<Float> cir) {
        double penetration = ArmorPiercing.penetration(entity, source);

        // 减伤封顶按「受击方是谁」分开：玩家能吃满 armorReductionCap（默认 95%），
        // 生物则被压到 mobArmorReductionCap（默认 60%）。不分开的话，生物靠装备把甲堆到
        // 25 以上就变成打不动的铁块，血量再高也没意义。
        double capRatio = LevelScaleConfig.ARMOR_REDUCTION_CAP.get();
        if (entity instanceof net.minecraft.world.entity.Mob) {
            capRatio = Math.min(capRatio, LevelScaleConfig.MOB_ARMOR_REDUCTION_CAP.get());
        }
        float capArmor = (float) (CombatRules.ARMOR_PROTECTION_DIVIDER * capRatio);

        if (armorValue <= CombatRules.MAX_ARMOR && armorValue <= capArmor && penetration <= 0.0) {
            return;
        }

        float toughness = CombatRules.BASE_ARMOR_TOUGHNESS + armorToughness / 4.0F;
        float effectiveArmor = Mth.clamp(armorValue - damage / toughness,
                armorValue * CombatRules.MIN_ARMOR_RATIO, Math.min(capArmor, armorValue));
        float reduction = effectiveArmor / CombatRules.ARMOR_PROTECTION_DIVIDER;

        // 2) 破甲附魔（Breach）照原版逻辑走一遍
        ItemStack weapon = source.getWeaponItem();
        if (weapon != null && entity.level() instanceof ServerLevel serverLevel) {
            reduction = Mth.clamp(EnchantmentHelper.modifyArmorEffectiveness(
                    serverLevel, weapon, entity, source, reduction), 0.0F, 1.0F);
        }

        // 3) 护甲穿透：只削弱「护甲带来的减伤」，保护附魔那层不受影响
        reduction *= (float) (1.0 - penetration);
        cir.setReturnValue(damage * (1.0F - reduction));
    }
}
