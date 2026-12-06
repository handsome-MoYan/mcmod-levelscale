package com.neomoyelle.levelscale;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 「饱和倍率」线：把玩家的 {@code saturation_multiplier} 属性同步给 {@code FoodData}。
 *
 * <p>{@code FoodData} 不持有玩家实体，拿不到属性值，所以每 tick 把当前值推一次
 * （见 {@link SaturationCap} 与 {@code FoodDataMixin}）。这个推送非常便宜：
 * 一次属性读取 + 一次字段写入，而且只在服务端做。</p>
 *
 * <p>效果：每 4 点消耗值只扣 {@code 1 / 倍率} 格饱和度，倍率越高越耐饿；
 * 饱和度上限本身仍然是原版的 20（食物等级）。</p>
 */
public final class SaturationScaling {

    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            apply(player);
        }
    }

    /** 立即同步一次（登录 / 加点后马上生效，不用等下一 tick）。 */
    public static void apply(ServerPlayer player) {
        if (player.getFoodData() instanceof SaturationCap cap) {
            cap.levelscale$setSaturationMultiplier((float) PlayerAttributes.saturationMultiplier(player));
        }
    }

    private SaturationScaling() {
    }
}
