package com.neomoyelle.levelscale;

import com.mojang.logging.LogUtils;

import com.neomoyelle.levelscale.client.ClientConfigScreens;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;

import org.slf4j.Logger;

/**
 * 模组入口：等级强化（Level Scaling）。
 *
 * <p>围绕「玩家经验等级」做两件互相对冲的事：</p>
 * <ol>
 *     <li><b>玩家侧</b>：等级换成可自由分配的点数，玩家自己决定投给最大生命、攻击伤害、
 *         移动速度等属性 —— {@link AllocationHandler}。</li>
 *     <li><b>生物侧</b>：世界里生成的怪物 / 中立 / 和平生物，按参考玩家等级随机抽一组
 *         百分比强化（血量、伤害、护甲、移速……） —— {@link MobScaling}。</li>
 * </ol>
 *
 * <p>本类只做装配，不写业务逻辑。所有数值在 {@link LevelScaleConfig}，
 * 属性白名单与每点增益在 {@link ScaleAttributes}，命令树在 {@link LevelScaleCommand}。</p>
 */
@Mod(LevelScale.MODID)
public class LevelScale {

    /** 模组 ID，必须与 gradle.properties 的 mod_id 以及 neoforge.mods.toml 一致。 */
    public static final String MODID = "levelscale";

    /** 显示名，仅用于日志与界面，改这里不影响加载。 */
    public static final String MOD_NAME = "Level Scaling";

    /** 统一日志入口。 */
    public static final Logger LOGGER = LogUtils.getLogger();

    public LevelScale(IEventBus modEventBus, ModContainer modContainer) {
        // 0) 自定义属性：治疗速率 / 治疗倍率 / 饱和倍率（默认 1.0，不投点等于原版）
        PlayerAttributes.register(modEventBus);

        // 1) 配置：config/levelscale-common.toml
        // COMMON 而不是 SERVER：两侧数值都要在客户端展示（加点提示、生物 tooltip），
        // 单人存档与多人服行为也保持一致。
        modContainer.registerConfig(ModConfig.Type.COMMON, LevelScaleConfig.SPEC);

        // 1.1) 客户端配置：config/levelscale-client.toml —— 只管铭牌怎么画（显示范围 / 避让 / 字号），
        // 纯本机观感，不进服务端同步。注意这些项只在客户端读取（NameplateRenderer 里）。
        modContainer.registerConfig(ModConfig.Type.CLIENT, LevelScaleClientConfig.SPEC);

        // 1.2) 配置界面：把 NeoForge 自带的 ConfigurationScreen 挂到本模组，
        // 让玩家在「模组列表 → Level Scaling → Config」里直接改，不需要额外装 Configured。
        // 只在客户端注册：该屏是客户端专属 GUI，专用服务器上没有。
        if (FMLEnvironment.dist.isClient()) {
            ClientConfigScreens.register(modContainer);
        }

        // 2) 玩家侧：等级变化 / 登录 / 死亡重生时重算属性
        NeoForge.EVENT_BUS.addListener(AllocationHandler::onLevelChange);
        NeoForge.EVENT_BUS.addListener(AllocationHandler::onLogin);
        NeoForge.EVENT_BUS.addListener(AllocationHandler::onClone);
        // 预分配的兜底：有点像「等级变了但没触发 LevelChange」的场合（/xp、其它模组直接改等级）
        NeoForge.EVENT_BUS.addListener(AllocationHandler::onTick);

        // 2.1) 治疗两条线：治疗倍率（所有 heal 乘一次）+ 治疗速率（补足比原版快的自然恢复）
        NeoForge.EVENT_BUS.addListener(PlayerHealing::onLivingHeal);
        NeoForge.EVENT_BUS.addListener(PlayerHealing::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(PlayerHealing::onLogout);

        // 2.2) 饱和倍率：让每一格饱和度更耐烧（见 FoodDataMixin）
        NeoForge.EVENT_BUS.addListener(SaturationScaling::onPlayerTick);

        // 3) 强化缓冲：每个玩家维护平滑等级，按服务器 tick 逐步逼近真实等级
        NeoForge.EVENT_BUS.addListener(ScalingBuffer::onTick);
        NeoForge.EVENT_BUS.addListener(ScalingBuffer::onLogin);
        NeoForge.EVENT_BUS.addListener(ScalingBuffer::onClone);

        // 4) 生物侧：生成时随机强化（参考等级取自平滑值）
        // FinalizeSpawnEvent 覆盖自然生成 / 刷怪笼 / 结构怪（生物还没进世界，改属性最干净）
        NeoForge.EVENT_BUS.addListener(MobScaling::onFinalizeSpawn);
        // EntityJoinLevelEvent 兜底 /summon、刷怪蛋、其它模组的 addFreshEntity
        NeoForge.EVENT_BUS.addListener(MobScaling::onEntityJoinLevel);

        // 5) 头顶铭牌：等级 + 词条加成，颜色按与最近玩家的等级差分三档
        NeoForge.EVENT_BUS.addListener(MobNameplate::onEntityTick);

        // 5.1) 女仆联动：经验 → 等级 → 点数 → 五条标准属性（不动她的装备栏）
        NeoForge.EVENT_BUS.addListener(MaidScaling::onEntityJoinLevel);
        // 她打伤 / 击杀敌对生物时记经验（不是只看最后一击，否则永远抢不到经验）
        NeoForge.EVENT_BUS.addListener(MaidScaling::onLivingDamage);
        NeoForge.EVENT_BUS.addListener(MaidScaling::onLivingDeath);

        // 6) 经验结算：击杀经验按「怪物个体等级」与「等级差」改写
        // LivingExperienceDropEvent 在经验掉成经验球之前触发，改值最方便
        NeoForge.EVENT_BUS.addListener(XpScalingHandler::onExperienceDrop);

        // 6.1) 真实伤害：护甲与保护附魔结算完之后再补一笔，越级怪才打得动穿甲玩家
        NeoForge.EVENT_BUS.addListener(ArmorPiercing::onLivingDamage);

        // 6.2) 等级压制：双方按等级差互相加成 / 减伤。
        // 注册在真实伤害之后：先乘等级系数，再由 ArmorPiercing 补上无视减免的固定伤害
        NeoForge.EVENT_BUS.addListener(LevelSuppression::onLivingDamage);

        // 7) 命令：/levelscale alloc|reset|info|mob
        NeoForge.EVENT_BUS.addListener(LevelScaleCommand::register);

        // 8) 启动自检：Mixin 静默失效时在日志里给出明确提示
        NeoForge.EVENT_BUS.addListener(MixinSelfCheck::onServerStarted);

        LOGGER.info("[{}] 已加载（mod id: {}）：玩家侧加点 {} 项属性，生物侧强化 {} 项属性",
                MOD_NAME, MODID, ScaleAttributes.PLAYER.size(), ScaleAttributes.MOB.size());
    }
}
