package com.neomoyelle.levelscale;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameRules;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 治疗相关结算，对应加点表里的两条线：
 *
 * <h2>治疗倍率（{@code heal_multiplier}）</h2>
 *
 * <p>挂 {@link LivingHealEvent}：<b>所有</b>走 {@code LivingEntity#heal} 的治疗都会被乘一次
 * （自然恢复、再生药水、金苹果、饱和效果、其它模组直接调 heal 的治疗都算）。
 * 改的是事件里的 amount，所以不会出现「先治疗后按上限夹、再把溢出丢掉」的偏差。</p>
 *
 * <h2>治疗速率（{@code heal_rate}）</h2>
 *
 * <p>原版自然恢复是写死在 {@code FoodData#tick} 里的两个档位：
 * 饱和度 &gt; 0 且饥饿值满 → 每 10 tick 回 1 点；饥饿值 ≥ 18 → 每 80 tick 回 1 点。
 * 这里不 Mixin，而是按<b>同样的节奏算一条「每秒回血量」</b>，把超出原版的那部分
 * 用一个小数累加器攒起来，够 1 点就 {@code heal(1)}：</p>
 *
 * <pre>
 * 额外回血/秒 = (治疗速率 - 1) × 原版回血/秒
 * </pre>
 *
 * <p>速率 2.0 就是「原版两倍快」。累加器的意义是低倍率（比如 1.05）也能慢慢攒出一整点，
 * 而不是因为不足 1 点被永久丢掉。饥饿代价按原版口径补（每点回血 6 点消耗），
 * 免得高治疗速率变成免费回血。</p>
 */
public final class PlayerHealing {

    /** 每个玩家的「不足 1 点」回血余额，只在服务端线程读写。 */
    private static final Map<UUID, Double> BUDGET = new HashMap<>();

    /** 原版自然恢复：饱食度满 + 有饱和度时，1 点 / 10 tick。 */
    private static final double PER_TICK_FULL = 1.0 / 10.0;

    /** 原版自然恢复：饥饿值 ≥ 18 时，1 点 / 80 tick。 */
    private static final double PER_TICK_NORMAL = 1.0 / 80.0;

    /** 余额上限：玩家挂机不动时别让它无限攒，一满血就白攒两点。 */
    private static final double BUDGET_CAP = 2.0;

    /** 治疗倍率：所有治疗量乘一次。 */
    public static void onLivingHeal(LivingHealEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        double multiplier = PlayerAttributes.healMultiplier(player);
        if (multiplier <= 0.0 || Math.abs(multiplier - 1.0) < 1.0E-6) {
            return;
        }
        event.setAmount((float) (event.getAmount() * multiplier));
    }

    /** 治疗速率：把「比原版快出来的那部分」按 tick 补上。 */
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!player.isAlive() || !player.isHurt()) {
            return;
        }
        double rate = PlayerAttributes.healRate(player);
        if (rate <= 1.0) {
            return;
        }
        if (!player.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION)) {
            return;
        }

        FoodData food = player.getFoodData();
        double perTick;
        if (food.getFoodLevel() >= 20 && food.getSaturationLevel() > 0.0F) {
            perTick = PER_TICK_FULL;
        } else if (food.getFoodLevel() >= 18) {
            perTick = PER_TICK_NORMAL;
        } else {
            // 原版这个状态下本来就不回血，速率再高也不该凭空回
            return;
        }

        double budget = Math.min(BUDGET_CAP, BUDGET.getOrDefault(player.getUUID(), 0.0) + (rate - 1.0) * perTick);
        int whole = (int) budget;
        if (whole <= 0) {
            BUDGET.put(player.getUUID(), budget);
            return;
        }
        BUDGET.put(player.getUUID(), budget - whole);
        // 和原版一样的饥饿代价（自然恢复每点 6 消耗），否则高治疗速率等于免费回血
        food.addExhaustion(6.0F * whole);
        player.heal(whole);
    }

    /** 退出时清掉余额，避免同一 UUID 下次进来接着用旧余额。 */
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BUDGET.remove(player.getUUID());
        }
    }

    private PlayerHealing() {
    }
}
