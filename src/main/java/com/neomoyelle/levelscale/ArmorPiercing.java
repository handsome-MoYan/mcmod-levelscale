package com.neomoyelle.levelscale;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * 护甲穿透与真实伤害：让「等级远高于你」的怪能真正打疼穿甲玩家。
 *
 * <p>原版护甲的减伤最多 80%，叠上保护 IV 后总减伤约 93%。如果只按等级给怪加伤害，
 * 100 级怪（伤害 +6%）打 0 级钻套玩家每下只剩零点几 —— 永远打不动。
 * 所以这里给怪补两样只在「等级差为正」时生效的东西：</p>
 *
 * <ol>
 *     <li><b>护甲穿透</b>：把护甲带来的那份减伤按比例打折，
 *         在 {@link com.neomoyelle.levelscale.mixin.CombatRulesMixin} 里生效；</li>
 *     <li><b>真实伤害</b>：在护甲与保护附魔都算完之后直接加数值
 *         （{@link LivingDamageEvent.Pre} 的时机正是「所有减免已结算、扣血之前」），
 *         所以钻套 + 保护 IV 也挡不住这一部分。</li>
 * </ol>
 *
 * <p>两项都按「怪物等级 − 玩家等级」的<b>差值</b>算，不是绝对等级：同等级怪一点加成都拿不到，
 * 后期玩家打同级怪的手感和原版一致；只有越级挑战才会被惩罚。且只对玩家受害时生效，
 * 避免高等级怪互殴或屠杀动物。</p>
 */
public final class ArmorPiercing {

    /** 护甲穿透比例，0~1。 */
    public static double penetration(LivingEntity victim, DamageSource source) {
        return byLevelGap(victim, source,
                LevelScaleConfig.MOB_ARMOR_PENETRATION_PER_LEVEL_GAP.get(),
                LevelScaleConfig.MOB_ARMOR_PENETRATION_MAX.get());
    }

    /** 真实伤害点数（每一下额外扣的血）。 */
    public static double trueDamage(LivingEntity victim, DamageSource source) {
        return byLevelGap(victim, source,
                LevelScaleConfig.MOB_TRUE_DAMAGE_PER_LEVEL_GAP.get(),
                LevelScaleConfig.MOB_TRUE_DAMAGE_MAX.get());
    }

    /**
     * 真实伤害的注入点。
     *
     * <p>{@code LivingDamageEvent.Pre} 在护甲、药水、保护附魔全部结算之后触发，
     * 所以这里加的是「无视减免」的净伤害；上限由 {@code mobTrueDamageMax} 控制，
     * 避免 1000 级差直接把玩家一击带走。</p>
     */
    public static void onLivingDamage(LivingDamageEvent.Pre event) {
        double extra = trueDamage(event.getEntity(), event.getSource());
        if (extra <= 0.0) {
            return;
        }
        event.setNewDamage((float) (event.getNewDamage() + extra));
    }

    private static double byLevelGap(LivingEntity victim, DamageSource source, double perGap, double max) {
        if (max <= 0.0 || perGap <= 0.0) {
            return 0.0;
        }
        // 只惩罚「怪打玩家」，其它组合保持原版
        if (!(victim instanceof Player player)) {
            return 0.0;
        }
        // 弹射物按发射者算等级（箭的 getEntity() 是箭本身，直接拿会得到 -1 而整条失效）
        LivingEntity attacker = EntityLevels.attacker(source);
        if (attacker == null) {
            return 0.0;
        }
        int mobLevel = EntityLevels.of(attacker);
        if (mobLevel < 0) {
            return 0.0;
        }
        double gap = mobLevel - player.experienceLevel;
        if (gap <= 0.0) {
            return 0.0;
        }
        return Math.min(max, gap * perGap);
    }

    private ArmorPiercing() {
    }
}
