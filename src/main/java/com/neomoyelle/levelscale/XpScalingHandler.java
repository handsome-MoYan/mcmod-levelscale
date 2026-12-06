package com.neomoyelle.levelscale;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;

/**
 * 经验结算：击杀怪物时，按「怪物个体等级」与「等级差」改写掉落经验。
 *
 * <p>最终经验 = 原版经验 × 怪物等级放大 × 等级差倍率：</p>
 *
 * <pre>
 * E = E_vanilla × G(M) × f(M - P)
 * </pre>
 *
 * <ul>
 *     <li>{@code G(M)} —— 怪物等级越高，底子越厚，见 {@link ScaleCurves#levelXpGain}；</li>
 *     <li>{@code f(d)} —— 打比自己弱的怪衰减、打比自己强的怪放大，
 *         差距过大直接归零，见 {@link ScaleCurves#gapMultiplier}。</li>
 * </ul>
 *
 * <p>{@code E_vanilla} 取 {@link LivingExperienceDropEvent#getDroppedExperience()}，
 * 这样和其它改经验的模组是按「乘法叠加」的关系，而不是互相覆盖。</p>
 *
 * <p>数量控制：超大的经验值一次性掉成几百个经验球会明显掉帧，所以超过
 * {@code xpDirectGrantThreshold} 时直接进玩家经验条，不再生成经验球。</p>
 */
public final class XpScalingHandler {

    public static void onExperienceDrop(LivingExperienceDropEvent event) {
        if (!LevelScaleConfig.XP_SCALING_ENABLED.get()) {
            return;
        }
        if (!(event.getEntity() instanceof Mob mob)) {
            return;
        }

        // 没有我方标记的实体（未强化、Boss、和平生物等）走原版
        int mobLevel = MobLevels.levelOf(mob);
        if (mobLevel < 0) {
            return;
        }

        // 1.21.1 的事件里没有 getPlayer()，击杀者取 getAttackingPlayer()，非玩家击杀时为 null
        Player player = event.getAttackingPlayer();
        if (player == null) {
            // 环境伤害、其它生物互殴致死：不按玩家等级结算
            return;
        }

        int vanilla = event.getDroppedExperience();
        if (vanilla <= 0) {
            return;
        }

        int gap = mobLevel - player.experienceLevel;
        double gapMultiplier = ScaleCurves.gapMultiplier(gap);
        if (gapMultiplier <= 0.0) {
            event.setDroppedExperience(0);
            return;
        }

        double total = vanilla * ScaleCurves.levelXpGain(mobLevel) * gapMultiplier;
        if (total < 1.0) {
            // 衰减到不足 1 点时干脆不给，避免「杀了半天经验条纹丝不动」的假反馈
            event.setDroppedExperience(0);
            return;
        }

        int value = (int) Math.min(Integer.MAX_VALUE, Math.round(total));

        int threshold = Math.max(0, LevelScaleConfig.XP_DIRECT_GRANT_THRESHOLD.get());
        if (threshold > 0 && value > threshold && player instanceof ServerPlayer serverPlayer) {
            // 大额经验直接入账，避免掉落几百个经验球
            event.setDroppedExperience(0);
            serverPlayer.giveExperiencePoints(value);
            return;
        }
        event.setDroppedExperience(value);
    }

    private XpScalingHandler() {
    }
}
