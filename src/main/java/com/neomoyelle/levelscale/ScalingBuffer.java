package com.neomoyelle.levelscale;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 强化缓冲：给每个玩家维护一个「平滑等级」，按服务器 tick 逐步逼近真实经验等级。
 *
 * <p>为什么需要它：等级是跳变的（打死一只 Boss 直接 +30 级，死一次掉 7 级），
 * 如果生成生物时直接用真实等级，升级的瞬间周围的怪会突然变成钢板，掉级又突然变回软柿子，
 * 体感非常割裂。这里让参考等级按指数平滑慢慢爬过去：</p>
 *
 * <pre>
 * smoothed += (real - smoothed) × (1 - 0.5^(1 / halfLifeTicks))
 * </pre>
 *
 * <p>半衰期的含义是「走完当前差距的一半需要多少 tick」，20 tick = 1 秒。
 * 指数平滑的好处是：差距大时走得快、接近目标时自动减速，永远不会过冲，
 * 也不会因为等级差 1 而永远追不上（这一点是「每 tick 固定走 N 级」做不到的）。</p>
 *
 * <p>数据存在玩家的 {@code NeoForgeData} 里（键 {@code LevelScaleBuffer}），
 * 登入与重生时直接重置成真实等级 —— 不重置的话会从上次存档的旧值开始爬，
 * 玩家一上线就莫名遇到一批弱怪 / 强怪。</p>
 */
public final class ScalingBuffer {

    /** 玩家持久化数据里存平滑等级的键。 */
    public static final String DATA_KEY = "LevelScaleBuffer";

    /** 登录：直接对齐真实等级，不做缓冲。 */
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reset(player);
        }
    }

    /** 死亡重生 / 换维度：新实体上的数据是空的，同样直接对齐。 */
    public static void onClone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reset(player);
        }
    }

    /** 每个服务器 tick 推进一步。 */
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!LevelScaleConfig.BUFFER_ENABLED.get()) {
            return;
        }

        CompoundTag data = player.getPersistentData();
        if (!data.contains(DATA_KEY)) {
            reset(player);
            return;
        }

        double current = data.getDouble(DATA_KEY);
        double target = player.experienceLevel;
        double diff = target - current;

        // 差距小于 0.01 级时直接对齐，避免无限逼近却永远差一点点
        if (Math.abs(diff) < 0.01) {
            data.putDouble(DATA_KEY, target);
            return;
        }

        int halfLife = Math.max(1, LevelScaleConfig.BUFFER_HALF_LIFE_TICKS.get());
        double alpha = 1.0 - Math.pow(0.5, 1.0 / halfLife);
        data.putDouble(DATA_KEY, current + diff * alpha);
    }

    /** 把平滑等级对齐到真实等级（登入 / 重生 / 缓冲关闭时都会用到）。 */
    public static void reset(ServerPlayer player) {
        player.getPersistentData().putDouble(DATA_KEY, player.experienceLevel);
    }

    /**
     * 取用于生物强化的参考等级。
     *
     * <p>缓冲关闭时直接返回真实等级；开启时返回四舍五入后的平滑值，
     * 所以「平滑」不会让等级永远卡在 37.4 这种小数上。</p>
     */
    public static int referenceLevel(Player player) {
        if (!LevelScaleConfig.BUFFER_ENABLED.get()) {
            return player.experienceLevel;
        }
        CompoundTag data = player.getPersistentData();
        if (!data.contains(DATA_KEY)) {
            return player.experienceLevel;
        }
        return (int) Math.max(0, Math.round(data.getDouble(DATA_KEY)));
    }

    /** 平滑等级的原始值，给调试命令用。 */
    public static double rawLevel(Player player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(DATA_KEY)) {
            return player.experienceLevel;
        }
        return data.getDouble(DATA_KEY);
    }

    private ScalingBuffer() {
    }
}
