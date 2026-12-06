package com.neomoyelle.levelscale;

import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodData;

import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * 启动自检：确认两个 Mixin 真的生效了。
 *
 * <p>Mixin 失败只会在运行时暴露，而且往往是「静默失效」—— 配置写错时游戏照常启动，
 * 只是护甲上限和减伤公式退回原版，玩家投的点白费却没有任何提示。
 * 所以这里在服务器启动后用三个探针各测一次，把结果写进日志：</p>
 *
 * <ul>
 *     <li>{@code sanitizeValue(60)} —— 原版会夹成 30（护甲属性上限）；
 *         放宽后应原样返回 60；</li>
 *     <li>{@code getDamageAfterAbsorb(伤害 20, 护甲 100, 韧性 8)} —— 原版只剩 4.0（80% 封顶），
 *         放宽后应为 1.0（95% 封顶），差值就是 Mixin 是否注入的直接证据；</li>
 *     <li>{@code new FoodData() instanceof SaturationCap} —— 饱和倍率的接口注入是否成功。</li>
 * </ul>
 *
 * <p>三个探针都不碰真实实体与存档，只读配置、算数值，跑一次就结束。</p>
 */
public final class MixinSelfCheck {

    public static void onServerStarted(ServerStartedEvent event) {
        double armorCapProbe = Attributes.ARMOR.value().sanitizeValue(60.0);

        // 传 null 实体是安全的：generic 伤害源没有武器物品，原版方法不会碰 entity
        float absorbProbe = CombatRules.getDamageAfterAbsorb(
                null, 20.0F, event.getServer().overworld().damageSources().generic(), 100.0F, 8.0F);

        boolean armorCapActive = armorCapProbe > 30.0;
        boolean absorbActive = absorbProbe < 3.9F;
        // FoodData 的 Mixin 探针：接口注入成功时，原版 FoodData 天然是 SaturationCap
        boolean saturationActive = new FoodData() instanceof SaturationCap;

        LevelScale.LOGGER.info(
                "[{}] Mixin 自检：护甲上限 {}", LevelScale.MOD_NAME,
                armorCapActive ? "已生效（sanitizeValue(60) = " + armorCapProbe + "）"
                        : "未生效（sanitizeValue(60) = " + armorCapProbe + "，仍被夹到 30）");
        LevelScale.LOGGER.info(
                "[{}] Mixin 自检：护甲减伤 {}", LevelScale.MOD_NAME,
                absorbActive ? "已生效（100 甲 / 20 伤害 → " + absorbProbe + "）"
                        : "未生效（100 甲 / 20 伤害 → " + absorbProbe + "，仍是原版 80% 封顶）");
        LevelScale.LOGGER.info(
                "[{}] Mixin 自检：饱和倍率 {}", LevelScale.MOD_NAME,
                saturationActive ? "已生效（FoodData 实现了 SaturationCap）"
                        : "未生效（FoodData 没有 SaturationCap，饱和倍率投点不会有效果）");
    }

    private MixinSelfCheck() {
    }
}
