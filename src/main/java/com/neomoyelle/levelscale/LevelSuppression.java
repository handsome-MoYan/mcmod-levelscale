package com.neomoyelle.levelscale;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * 等级压制：高等级对低等级有「天然」的优势，双向对称。
 *
 * <p>规则很短：{@code gap = 出手者等级 − 受害者等级}</p>
 *
 * <ul>
 *     <li>{@code gap > 0}：伤害乘以 {@code 1 + gap × perGap}，封顶 {@code suppressionMaxMultiplier}。
 *         默认每级 +2%，高 100 级就是 3 倍伤害；</li>
 *     <li>{@code gap < 0}：伤害乘以 {@code 1 − |gap| × absorbPerGap}，最多减到
 *         {@code 1 − suppressionMaxAbsorb}（默认 85%）。高 50 级只吃 25% 伤害。</li>
 * </ul>
 *
 * <p>几个刻意的设计选择：</p>
 *
 * <ol>
 *     <li><b>打在 {@link LivingDamageEvent.Pre} 上</b>：此时护甲、保护附魔、药水都已结算，
 *         这里再乘一个系数，等于「先减伤再压制」，护甲不会被压制幅度放大成负数。
 *         真实伤害（{@link ArmorPiercing}）在同一个事件里以加法的形式后补，两者互不干扰。</li>
 *     <li><b>双方都吃这套规则</b>：玩家高等级打低级怪也加成，怪高等级打玩家也加成。
 *         不是「只给怪开后门」，否则后期玩家反而会被低级怪磨死。</li>
 *     <li><b>玩家用经验等级，生物用个体等级</b>：口径统一在 {@link EntityLevels}。
 *         生物没有等级（未初始化 / 技术实体）时不参与，避免误伤。</li>
 *     <li><b>弹射物按发射者算</b>：骷髅的箭、掠夺者的弩箭、恶魂的火球都走发射者等级，
 *         否则远程怪永远吃不到等级压制（这是 1.21 里 {@code ATTACK_DAMAGE} 属性
 *         压根不参与伤害计算的老问题）。</li>
 * </ol>
 */
public final class LevelSuppression {

    /** 伤害结算入口（护甲之后、扣血之前）。 */
    public static void onLivingDamage(LivingDamageEvent.Pre event) {
        if (!LevelScaleConfig.SUPPRESSION_ENABLED.get()) {
            return;
        }
        LivingEntity victim = event.getEntity();
        DamageSource source = event.getSource();
        LivingEntity attacker = EntityLevels.attacker(source);
        if (attacker == null || attacker == victim) {
            return;
        }
        if (!LevelScaleConfig.SUPPRESSION_APPLY_PROJECTILE.get() && source.getDirectEntity() != attacker) {
            // 关掉弹射物压制时，只处理「直接接触」的近战伤害
            return;
        }

        int attackerLevel = EntityLevels.of(attacker);
        int victimLevel = EntityLevels.of(victim);
        if (attackerLevel < 0 || victimLevel < 0) {
            return;
        }

        double multiplier = multiplier(attackerLevel - victimLevel);
        if (multiplier == 1.0) {
            return;
        }
        event.setNewDamage((float) (event.getNewDamage() * multiplier));
    }

    /**
     * 等级差 → 伤害系数。
     *
     * <p>公开成方法是为了让命令（{@code /levelscale info}）和调试脚本能复用同一份公式，
     * 不至于文档写 2 倍、实际算出 3 倍。</p>
     */
    public static double multiplier(int gap) {
        if (gap > 0) {
            double bonus = Math.min(
                    LevelScaleConfig.SUPPRESSION_MAX_MULTIPLIER.get() - 1.0,
                    gap * LevelScaleConfig.SUPPRESSION_DAMAGE_PER_GAP.get());
            return 1.0 + bonus;
        }
        if (gap < 0) {
            double absorbed = Math.min(
                    LevelScaleConfig.SUPPRESSION_MAX_ABSORB.get(),
                    -gap * LevelScaleConfig.SUPPRESSION_ABSORB_PER_GAP.get());
            return Math.max(0.0, 1.0 - absorbed);
        }
        return 1.0;
    }

    private LevelSuppression() {
    }
}
