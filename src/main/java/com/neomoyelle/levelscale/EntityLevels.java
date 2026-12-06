package com.neomoyelle.levelscale;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.damagesource.DamageSource;

/**
 * 「这个实体是多少级」的唯一口径。
 *
 * <p>三个地方都要用等级：铭牌着色、等级压制、护甲穿透。如果各自现算，很容易出现
 * 「铭牌写着 120 级、压制却按 0 级算」这种自相矛盾，所以集中在这里：</p>
 *
 * <ul>
 *     <li><b>玩家</b> —— 原版经验等级（{@code experienceLevel}）；</li>
 *     <li><b>生物</b> —— 生成时掷出的个体等级（{@link MobLevels#levelOf}）；</li>
 *     <li><b>其它</b> —— 返回 {@link #UNKNOWN}，调用方自己决定要不要跳过。</li>
 * </ul>
 */
public final class EntityLevels {

    /** 没有等级概念（掉落物、盔甲架、未初始化的生物等）。 */
    public static final int UNKNOWN = -1;

    /** 实体的等级；未知返回 {@link #UNKNOWN}。 */
    public static int of(LivingEntity entity) {
        if (entity instanceof Player player) {
            return player.experienceLevel;
        }
        if (entity instanceof Mob mob) {
            return MobLevels.levelOf(mob);
        }
        return UNKNOWN;
    }

    /** 同上，但未知时按 0 级处理（压制计算用，避免一只未初始化的生物完全逃过判定）。 */
    public static int ofOrZero(LivingEntity entity) {
        return entity == null ? 0 : Math.max(0, of(entity));
    }

    /**
     * 伤害来源的「出手者」。
     *
     * <p>箭、三叉戟、火球这类弹射物的 {@code getEntity()} 是弹射物自己，
     * 真正该比较等级的是发射者，所以要顺着 {@link Projectile#getOwner()} 往上找一层。</p>
     */
    public static LivingEntity attacker(DamageSource source) {
        Entity direct = source.getEntity();
        if (direct instanceof Projectile projectile) {
            Entity owner = projectile.getOwner();
            return owner instanceof LivingEntity living ? living : null;
        }
        return direct instanceof LivingEntity living ? living : null;
    }

    private EntityLevels() {
    }
}
