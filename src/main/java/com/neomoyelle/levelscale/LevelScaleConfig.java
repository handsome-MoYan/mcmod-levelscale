package com.neomoyelle.levelscale;

import java.util.List;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 全局配置：{@code config/levelscale-common.toml}。
 *
 * <p>分七组：玩家加点规则、生物强化基础规则、权重生长、强化缓冲、盔甲、
 * <b>等级曲线</b>（2500 级满配的节奏就是在这里调的）、<b>经验结算</b>。</p>
 *
 * <p>用 COMMON 而不是 SERVER，是因为两侧的数值都要在客户端展示（加点界面、生物 tooltip），
 * 单人存档与多人服的行为也保持一致。属性表本身（每点增益、强化区间）见 {@link ScaleAttributes}。</p>
 */
public final class LevelScaleConfig {

    /** 生物侧「参考哪个玩家的等级」。 */
    public enum ReferenceMode {
        /** 生成点附近距离最近的玩家 */
        NEAREST,
        /** 生成点附近等级最高的玩家（默认，多人服最多人认可的口径） */
        HIGHEST,
        /** 生成点附近所有玩家的等级平均值 */
        AVERAGE
    }

    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();

    // ======================= 玩家侧 =======================

    public static final ModConfigSpec.BooleanValue PLAYER_ENABLED = B
            .comment("玩家侧总开关：等级换属性加点")
            .define("playerEnabled", true);

    public static final ModConfigSpec.IntValue POINTS_PER_LEVELS = B
            .comment("""
                    每多少级发放 1 点可分配点数。
                    默认 1 级 1 点，2500 级正好 2500 点 —— 8 条线里点满其中 5 条，
                    这就是「总周期」的长度（每级都有反馈，比每 4 级攒 1 点更容易感到在成长）。""")
            .defineInRange("pointsPerLevels", 1, 1, 200);

    public static final ModConfigSpec.IntValue MAX_TOTAL_POINTS = B
            .comment("""
                    点数池上限。默认 2500 = 5 档 × 100 点 × 5 条线，而玩家侧一共有 8 条线，
                    所以「专精 5 条」与「八线平铺」是真实存在的两种终局形态。
                    配合 pointsPerLevels = 1 就是 2500 级点满。""")
            .defineInRange("maxTotalPoints", 2500, 0, 10000);

    public static final ModConfigSpec.BooleanValue HEAL_ON_HEALTH_BONUS = B
            .comment("投点提高生命上限时，是否同时回复新增的那部分血量")
            .define("healOnHealthBonus", true);

    // ======================= 加点阶梯（玩家侧收益曲线） =======================

    public static final ModConfigSpec.BooleanValue TIER_ENABLED = B
            .comment("""
                    加点阶梯开关。开启后同样投 1 点，投得越深越值钱：
                    每满 tierStep 点升一档，该档内所有点数按对应系数结算。
                    关掉则退化成线性（每点固定 perPoint），前期更快、后期没有爆发感。""")
            .define("tierEnabled", true);

    public static final ModConfigSpec.IntValue TIER_STEP = B
            .comment("每多少点升一档（默认 100，5 档正好 500 点 = 单条线满配）")
            .defineInRange("tierStep", 100, 1, 500);

    public static final ModConfigSpec.DoubleValue TIER_1 = B
            .comment("第 1 档收益系数：前期投点收益低，避免开局就堆爆")
            .defineInRange("tier1Multiplier", 1.0, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue TIER_2 = B
            .comment("第 2 档收益系数")
            .defineInRange("tier2Multiplier", 1.2, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue TIER_3 = B
            .comment("第 3 档收益系数")
            .defineInRange("tier3Multiplier", 1.45, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue TIER_4 = B
            .comment("第 4 档收益系数：后期第一次明显爆发")
            .defineInRange("tier4Multiplier", 1.75, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue TIER_5 = B
            .comment("第 5 档（最后一档）收益系数：满配阶段的爽感就来自这里；超出 5 档的点数沿用这一档")
            .defineInRange("tier5Multiplier", 2.1, 0.0, 10.0);

    // ======================= 生物侧基础 =======================

    public static final ModConfigSpec.BooleanValue MOB_ENABLED = B
            .comment("生物侧总开关：生成时按参考玩家等级随机强化")
            .define("mobEnabled", true);

    public static final ModConfigSpec.EnumValue<ReferenceMode> REFERENCE_MODE = B
            .comment("参考等级取哪个玩家：NEAREST 最近 / HIGHEST 附近最高 / AVERAGE 附近平均")
            .defineEnum("referenceMode", ReferenceMode.HIGHEST);

    public static final ModConfigSpec.DoubleValue REFERENCE_RADIUS = B
            .comment("查找参考玩家的半径（格）")
            .defineInRange("referenceRadius", 64.0, 4.0, 512.0);

    public static final ModConfigSpec.IntValue MOB_MAX_POINTS = B
            .comment("""
                    生物能拿到的点数总量上限（与玩家同口径）。
                    生物的强度不再是「每项属性各自掷区间」，而是先按等级拿到一笔点数，
                    再按权重分给各项属性（每项属性的每点收益见 mob*PerPoint）。
                    默认 2500，与玩家池一致：等级相等的生物与玩家拿到的点数相同，
                    强度差只来自玩家侧的档位系数与装备。""")
            .defineInRange("mobMaxPoints", 2500, 0, 10000);

    public static final ModConfigSpec.BooleanValue SCALE_HOSTILE = B
            .comment("是否强化敌对生物（MobCategory.MONSTER）")
            .define("scaleHostile", true);

    public static final ModConfigSpec.BooleanValue SCALE_NEUTRAL = B
            .comment("是否强化中立生物（狼、铁傀儡、蜜蜂、僵尸猪灵等，名单见 MobScaling）")
            .define("scaleNeutral", true);

    public static final ModConfigSpec.BooleanValue SCALE_PEACEFUL = B
            .comment("""
                    和平生物（牛猪鸡羊等 MobCategory.CREATURE / AMBIENT）要不要给点数。
                    默认 false：它们照样有等级（铭牌上能看到 Lv.x），但点数为 0，属性一点不涨；
                    打开后才按 hostile/neutral 同一套点数规则强化。""")
            .define("scalePeaceful", false);

    // ======================= 个体等级分布 =======================

    public static final ModConfigSpec.IntValue MOB_MAX_LEVEL = B
            .comment("""
                    生物个体等级的硬上限。<b>0 = 不限制</b>（默认），此时唯一的天花板是点数池：
                    等级可以一直高，但点数到 mobMaxPoints 就不再增长。
                    填正数只是给分布再加一道钳制，一般不需要。""")
            .defineInRange("mobMaxLevel", 0, 0, 100000);

    // ======================= 模组兼容（按实体 id / 命名空间过滤） =======================
    //
    // 所有列表的写法都一样：可以写完整 id（"born_in_chaos:missionary"）、
    // 也可以只写命名空间（"born_in_chaos" 或 "born_in_chaos:*"）代表整个模组。
    // 空列表 = 不额外排除任何东西，所以「装了别的生物模组就自动带等级」是默认行为。

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_NO_LEVEL = B
            .comment("""
                    额外「完全不参与」的实体（连等级都不给）。
                    适合不想被强化的召唤物 / 技术实体 / 剧情 NPC，例如 "modid" 整个模组排除。""")
            .defineListAllowEmpty("extraNoLevel", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_NO_ATTRS = B
            .comment("""
                    额外「只给等级、不强化属性」的实体。适合各模组的 Boss：
                    它们有自己的战斗设计，堆属性只会变成纯粹的数值墙。""")
            .defineListAllowEmpty("extraNoAttrs", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_FORCE_NEUTRAL = B
            .comment("""
                    额外按「中立」处理、受 scaleNeutral 开关控制的实体。
                    有些模组的生物其实是被动/中立，但 MobCategory 报的是 MONSTER，
                    用这一项把它们挪到中立口径（默认会跟着 scaleNeutral=true 一起强化）。""")
            .defineListAllowEmpty("extraForceNeutral", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_FORCE_HOSTILE = B
            .comment("""
                    额外强制按「敌对」处理的实体：会拿点数、发装备，并且无视 MobCategory。
                    给那些注册成 MISC 但实际会打人的模组生物用。""")
            .defineListAllowEmpty("extraForceHostile", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_ARMOR_CAPABLE = B
            .comment("""
                    额外「会渲染盔甲层」的实体，可以像僵尸一样被随机套上盔甲。
                    只对真正会画盔甲的人类形模组怪有意义；不填则保持只强化原版那几个。""")
            .defineListAllowEmpty("extraArmorCapable", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_WEAPON_CAPABLE = B
            .comment("额外能握近战武器的实体（效果同原版僵尸、猪灵那批）")
            .defineListAllowEmpty("extraWeaponCapable", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> EXTRA_BOW_CAPABLE = B
            .comment("额外「天生拿弓」的实体：不替换武器，只给弓附魔")
            .defineListAllowEmpty("extraBowCapable", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.DoubleValue MOB_MAX_HEALTH_CAP = B
            .comment("""
                    生物强化后的血量硬上限（0 = 不限，默认）。
                    有些模组的 Boss / 精英基础血量就有 200~500，再乘我们的生命倍率会直接爆表，
                    把这一项填成 600 之类的值即可给它上一道闸。
                    夹的是「最终血量上限」，原始基础血量本来就超过它时不做任何削减。""")
            .defineInRange("mobMaxHealthCap", 0.0, 0.0, 100000.0);

    // ======================= 个体等级：权重分布 =======================
    //
    // 不再用「75% 同等级 / 20% 弱化 / 5% 强敌」三段掷骰，改成一颗以玩家等级为中心的
    // 连续权重：越靠近参考等级概率越高，越远衰减越快。这样「同等级的怪最多、
    // 明显强/弱的怪偶发、跨一百级几乎没有」是一条函数自然给出的结果，不用手调三段比例。

    public static final ModConfigSpec.DoubleValue MOB_LEVEL_SPREAD = B
            .comment("""
                    等级权重的衰减尺度（单位：级）。权重 = exp(-(|偏移| / spread)^shape)。
                    13 配合 1.1 的形状约等于：±20 级以内占 83%，21~100 级占 17%，
                    超过 100 级几乎为 0（<0.01%）。调大 = 高等级差更容易出现。""")
            .defineInRange("mobLevelSpread", 13.0, 1.0, 200.0);

    public static final ModConfigSpec.DoubleValue MOB_LEVEL_SPREAD_SHAPE = B
            .comment("""
                    权重曲线的形状指数。1.0 = 纯指数衰减（尾巴更厚），
                    1.1 = 中心更尖、中段更薄（默认），>1.5 = 几乎只在参考等级附近刷。""")
            .defineInRange("mobLevelSpreadShape", 1.1, 0.5, 3.0);

    public static final ModConfigSpec.IntValue MOB_LEVEL_MAX_OFFSET = B
            .comment("""
                    单次掷骰能取到的最大偏移（绝对值）。这只是采样窗口，
                    不是概率上的硬边界 —— 权重本身已经让 100 级以上几乎不出现。
                    调小可以让极端等级彻底消失，调大则允许更离谱的越级怪。""")
            .defineInRange("mobLevelMaxOffset", 200, 10, 1000);

    public static final ModConfigSpec.IntValue MOB_ELITE_LABEL_OFFSET = B
            .comment("""
                    高出参考等级多少级算「精英」（铭牌加精英前缀、多抽一项属性）。
                    默认 30，与铭牌变红的阈值一致；低于负的这个值则算弱化怪。""")
            .defineInRange("mobEliteLabelOffset", 30, 0, 1000);

    public static final ModConfigSpec.BooleanValue MOB_RED_CAP_ENABLED = B
            .comment("""
                    单个区域内的「红名怪」数量上限。开启后，如果周围已经站了足够多的
                    明显强于玩家的怪，新刷出的怪会被压回同等级带，避免一片区域堆满打不过的怪。""")
            .define("mobRedCapEnabled", true);

    public static final ModConfigSpec.IntValue MOB_RED_CAP_RADIUS = B
            .comment("统计红名怪用的半径（格）。默认 64，与参考等级的查找半径一致")
            .defineInRange("mobRedCapRadius", 64, 8, 512);

    public static final ModConfigSpec.IntValue MOB_RED_CAP_COUNT = B
            .comment("半径内最多同时存在多少只「比参考等级高 mobEliteLabelOffset 以上」的怪")
            .defineInRange("mobRedCapCount", 3, 0, 64);

    public static final ModConfigSpec.DoubleValue ELITE_POINT_BONUS = B
            .comment("""
                    强敌的点数额外加成（0.25 = 同样等级多拿 25% 点数）。
                    这是「精英更硬」的主要来源，和额外词条叠加。""")
            .defineInRange("elitePointBonus", 0.25, 0.0, 3.0);

    // ======================= 难度预设（/levelscale difficulty） =======================
    //
    // 难度管两件事：
    //   1. 「离参考等级多远的怪还刷得出来」—— 等级权重衰减尺度、采样窗口的倍率（levelSpreadScale / levelMaxOffsetScale）；
    //   2. 「偶尔会不会冒出明显打不过的那一只」—— 精英概率、精英相对参考等级的最大上浮。
    // easy / normal / hard 各一组，命令切换后只对之后新生成的生物生效。

    public static final ModConfigSpec.DoubleValue EASY_ELITE_CHANCE = B
            .comment("简单难度：一只普通怪被抬成精英的概率（0.015 = 1.5%）")
            .defineInRange("easyEliteChance", 0.015, 0.0, 1.0);

    public static final ModConfigSpec.IntValue EASY_ELITE_MAX_OFFSET = B
            .comment("简单难度：精英最多比参考等级高多少级（同时也是精英封顶）")
            .defineInRange("easyEliteMaxOffset", 50, 0, 1000);

    public static final ModConfigSpec.DoubleValue NORMAL_ELITE_CHANCE = B
            .comment("普通难度：精英概率（默认 5%，叠加自然分布后实际约有 8% 的怪是精英）")
            .defineInRange("normalEliteChance", 0.05, 0.0, 1.0);

    public static final ModConfigSpec.IntValue NORMAL_ELITE_MAX_OFFSET = B
            .comment("普通难度：精英最多比参考等级高多少级")
            .defineInRange("normalEliteMaxOffset", 120, 0, 1000);

    public static final ModConfigSpec.DoubleValue HARD_ELITE_CHANCE = B
            .comment("困难难度：精英概率（默认 12%）")
            .defineInRange("hardEliteChance", 0.12, 0.0, 1.0);

    public static final ModConfigSpec.IntValue HARD_ELITE_MAX_OFFSET = B
            .comment("困难难度：精英最多比参考等级高多少级（受 mobMaxLevel 与 mobLevelMaxOffset 再裁一次）")
            .defineInRange("hardEliteMaxOffset", 200, 0, 1000);

    // ---- 难度对「等级分布」本身的缩放 ----
    // 难度不只决定精英概率，也决定「离参考等级多远的怪还刷得出来」：
    // 权重曲线的衰减尺度（mobLevelSpread）与采样窗口（mobLevelMaxOffset）都按倍率缩放。
    // 简单 = 更陡更窄（几乎只在参考等级附近），困难 = 更平更宽（越级怪明显变多）。

    public static final ModConfigSpec.DoubleValue EASY_LEVEL_SPREAD_SCALE = B
            .comment("""
                    简单难度：等级权重衰减尺度的倍率。1.0 = 用 mobLevelSpread 原值。
                    0.6 表示在 0.6 倍的距离上衰减到同样的权重 —— 曲线更陡，等级差越大的怪越难刷出。""")
            .defineInRange("easyLevelSpreadScale", 0.6, 0.1, 5.0);

    public static final ModConfigSpec.DoubleValue NORMAL_LEVEL_SPREAD_SCALE = B
            .comment("普通难度：等级权重衰减尺度的倍率（默认 1.0，即完全按 mobLevelSpread）")
            .defineInRange("normalLevelSpreadScale", 1.0, 0.1, 5.0);

    public static final ModConfigSpec.DoubleValue HARD_LEVEL_SPREAD_SCALE = B
            .comment("困难难度：等级权重衰减尺度的倍率（默认 1.6，尾巴更厚，越级怪更多）")
            .defineInRange("hardLevelSpreadScale", 1.6, 0.1, 5.0);

    public static final ModConfigSpec.DoubleValue EASY_LEVEL_MAX_OFFSET_SCALE = B
            .comment("简单难度：掷骰采样窗口（mobLevelMaxOffset）的倍率。0.5 表示最多只敢刷到参考 ±100 级")
            .defineInRange("easyLevelMaxOffsetScale", 0.5, 0.05, 5.0);

    public static final ModConfigSpec.DoubleValue NORMAL_LEVEL_MAX_OFFSET_SCALE = B
            .comment("普通难度：掷骰采样窗口的倍率（默认 1.0）")
            .defineInRange("normalLevelMaxOffsetScale", 1.0, 0.05, 5.0);

    public static final ModConfigSpec.DoubleValue HARD_LEVEL_MAX_OFFSET_SCALE = B
            .comment("困难难度：掷骰采样窗口的倍率（默认 1.5）")
            .defineInRange("hardLevelMaxOffsetScale", 1.5, 0.05, 5.0);


    // ======================= 女仆（车万女仆联动） =======================
    //
    // 点数原值 = 车万女仆的「女仆经验」（/tlm maid <maid> xp <count> 设的那个数），1:1 当点数。
    // 这个数不掷骰、不当等级：它直接就是可分配点数，按权重自动分到五条线，
    // 等级只是「点数 / maidXpPerLevel」派生出来的展示值（铭牌与等级压制用）。
    //
    // 另外三条加成途径（战斗伤害 / 击杀 / 陪战）也会累加到同一个数上，
    // 想完全只让 /tlm 控制，把这三项设为 0 即可。
    //
    // 不给女仆发盔甲、不改她的装备：装备由车万女仆自己管，我们只加标准属性。

    public static final ModConfigSpec.BooleanValue MAID_ENABLED = B
            .comment("女仆联动总开关。关闭后女仆既不拿等级、也不加点（但仍然可以显示铭牌上的 Lv.0）")
            .define("maidEnabled", true);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> MAID_FILTER = B
            .comment("""
                    哪些实体算「女仆」。默认是车万女仆的 touhou_little_maid:maid。
                    支持精确 id / 命名空间（整个模组）/ "modid:*" / "*"，其它女仆类模组
                    （例如契约女仆、心契誓约变体）把 id 加进来即可复用同一套加点。""")
            .defineListAllowEmpty("maidFilter", List.of("touhou_little_maid:maid"),
                    o -> o instanceof String);

    public static final ModConfigSpec.DoubleValue MAID_XP_PER_LEVEL = B
            .comment("""
                    多少点算 1 级（只影响铭牌上的 Lv 与等级压制，不影响点数额度）。
                    默认 1.0：车万女仆里设 10000 点就是 Lv.10000 的强度档位。
                    想让她「看着等级低但点数厚」，把这个调大。""")
            .defineInRange("maidXpPerLevel", 1.0, 0.01, 1000.0);

    public static final ModConfigSpec.BooleanValue MAID_WRITE_TO_TLM = B
            .comment("""
                    本模组加点法（战斗 / 陪战 / 命令）算出的点数，是否同步写回车万女仆的女仆经验。
                    开着的话 /tlm maid xp 与 /levelscale maid xp 永远是同一个数；
                    关掉则只读不写，车万女仆那边的经验不会被我们改动。""")
            .define("maidWriteToTlm", true);

    public static final ModConfigSpec.IntValue MAID_MAX_LEVEL = B
            .comment("女仆等级上限（铭牌 Lv 与等级压制用）。默认 2500，与点数池同口径")
            .defineInRange("maidMaxLevel", 2500, 1, 100000);

    public static final ModConfigSpec.IntValue MAID_MAX_POINTS = B
            .comment("""
                    女仆点数池硬上限。默认 2500，与玩家池一致 ——
                    车万女仆的女仆经验 1:1 当点数，超过这个值的部分不会生效。""")
            .defineInRange("maidMaxPoints", 2500, 0, 100000);

    public static final ModConfigSpec.DoubleValue MAID_OWNER_POINT_RATIO = B
            .comment("""
                    女仆点数池同时不超过「主人当前点数」的这个比例。默认 0 = 不限制，
                    也就是完全听 /tlm maid xp 给多少点。
                    想让女仆不要强过主人就设 0.6 之类；主人等级很低时女仆会被一起锁住。""")
            .defineInRange("maidOwnerPointRatio", 0.0, 0.0, 2.0);

    public static final ModConfigSpec.BooleanValue MAID_OWNER_ONLY = B
            .comment("""
                    点数是否只算主人等级（默认 true）。
                    true：女仆的点数全部来自「主人等级 × maidOwnerLevelRatio」，
                          手动点数（/levelscale maid xp、/tlm maid xp）、战斗经验、陪战经验都不计入，
                          也不写回车万女仆的女仆经验；
                    false：主人等级折算 + 手动/战斗/陪战经验，两者相加。""")
            .define("maidOwnerOnly", true);

    public static final ModConfigSpec.DoubleValue MAID_OWNER_LEVEL_RATIO = B
            .comment("""
                    主人每 1 个原版等级，折给女仆多少点数。默认 1.0 ——
                    也就是「主人多少级，女仆就多少点」（1 点 = 1 级），这是女仆的主要成长来源。
                    这条点数与手动经验（/levelscale maid xp、/tlm maid xp）、战斗经验相加，
                    合计后再被 maidMaxPoints 夹住，最后按五条权重自动分配。
                    设 0 表示关掉这条路，女仆只靠 maidXp* 那几条经验成长。""")
            .defineInRange("maidOwnerLevelRatio", 1.0, 0.0, 100.0);

    public static final ModConfigSpec.DoubleValue MAID_XP_PER_DAMAGE = B
            .comment("女仆对敌对生物造成 1 点伤害折算多少点数（默认 0.05，即 20 伤害 = 1 点）")
            .defineInRange("maidXpPerDamage", 0.05, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MAID_XP_PER_KILL = B
            .comment("女仆击杀一只敌对生物一次奖励多少点数（默认 5）")
            .defineInRange("maidXpPerKill", 5.0, 0.0, 1000.0);

    public static final ModConfigSpec.DoubleValue MAID_XP_COMPANION = B
            .comment("""
                    陪战点数：主人身边有敌对生物、女仆也在附近时，每个结算周期给多少点数。
                    默认 1.0，配合 20 秒周期 = 每分钟 3 经验。设为 0 关闭""")
            .defineInRange("maidXpCompanion", 1.0, 0.0, 100.0);

    public static final ModConfigSpec.IntValue MAID_COMPANION_TICKS = B
            .comment("陪战经验的结算周期（tick），默认 400 = 20 秒")
            .defineInRange("maidCompanionTicks", 400, 20, 12000);

    public static final ModConfigSpec.DoubleValue MAID_COMPANION_RADIUS = B
            .comment("陪战判定半径（格）：主人、女仆、敌对生物三者都要在这个范围内")
            .defineInRange("maidCompanionRadius", 16.0, 4.0, 128.0);

    // 自动分配权重：点数按这五条的相对权重瓜分，等级越高越均衡。
    // 想让女仆更耐打就抬 health / armor_multiplier，想让她输出更高就抬 damage 那两条。

    public static final ModConfigSpec.DoubleValue MAID_WEIGHT_HEALTH = B
            .comment("自动加点权重：基础生命（默认 0.35）")
            .defineInRange("maidWeightHealth", 0.35, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MAID_WEIGHT_HEALTH_MUL = B
            .comment("自动加点权重：生命倍率（默认 0.20）")
            .defineInRange("maidWeightHealthMul", 0.20, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MAID_WEIGHT_DAMAGE = B
            .comment("自动加点权重：基础伤害（默认 0.20）")
            .defineInRange("maidWeightDamage", 0.20, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MAID_WEIGHT_DAMAGE_MUL = B
            .comment("自动加点权重：伤害倍率（默认 0.15）")
            .defineInRange("maidWeightDamageMul", 0.15, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MAID_WEIGHT_ARMOR_MUL = B
            .comment("自动加点权重：护甲倍率（默认 0.10，只放大女仆身上的盔甲）")
            .defineInRange("maidWeightArmorMul", 0.10, 0.0, 10.0);

    public static final ModConfigSpec.BooleanValue MAID_FILL_HEALTH = B
            .comment("女仆生命上限被抬高后，把新增的那部分补到当前血量（保留伤势比例）")
            .define("maidFillHealth", true);

    // ======================= 头顶铭牌 =======================

    public static final ModConfigSpec.BooleanValue NAMEPLATE_ENABLED = B
            .comment("""
                    给被强化的生物挂头顶铭牌：第一行等级，第二行实际生效的词条加成。
                    没有任何词条的怪只显示等级行；玩家用命名牌改过名字的怪会被永久放手。""")
            .define("nameplateEnabled", true);

    public static final ModConfigSpec.IntValue NAMEPLATE_REFRESH_TICKS = B
            .comment("""
                    铭牌重算间隔（tick）。颜色要跟着附近玩家的等级变，所以定期刷新；
                    40 tick = 2 秒。调大 = 更省同步流量，但玩家升级后颜色变化更迟钝。""")
            .defineInRange("nameplateRefreshTicks", 40, 1, 1200);

    public static final ModConfigSpec.DoubleValue NAMEPLATE_RENDER_DISTANCE = B
            .comment("""
                    铭牌的渲染距离（格）。铭牌是每帧世界空间绘制，太远只会变成糊在一起的小字，
                    默认 64 与原版命名牌的可视距离一致。""")
            .defineInRange("nameplateRenderDistance", 64.0, 8.0, 256.0);

    public static final ModConfigSpec.IntValue NAMEPLATE_RED_THRESHOLD = B
            .comment("怪物等级比最近玩家高出多少级时，等级文字变红（默认 30）")
            .defineInRange("nameplateRedThreshold", 30, 0, 1000);

    public static final ModConfigSpec.IntValue NAMEPLATE_GREY_THRESHOLD = B
            .comment("怪物等级比最近玩家低多少级时，等级文字变灰（默认 30）")
            .defineInRange("nameplateGreyThreshold", 30, 0, 1000);

    // ======================= 点数发放（逐级成长） =======================
    //
    // 生物的强度来源改成「等级换点数、点数换属性」，不再靠等级差公式强行补伤害：
    //     budget = min(mobMaxPoints, 等级 × mobPointsPerLevel)
    // 与玩家的 pointsPerLevels 完全同口径。所以「高一等的怪更强」是它手里多几十点，
    // 而不是凭空多一个乘区。玩家侧的档位系数（1.0→2.1）是对称性被打破的地方：
    // 同样的点数，玩家的后期收益更高，这也是「后期爽」的来源。

    public static final ModConfigSpec.DoubleValue MOB_POINTS_PER_LEVEL = B
            .comment("""
                    生物每 1 级换多少点。默认 1.8：怪物比同等级玩家多拿 80% 的点，
                    大约 1389 级就吃满 2500 点的池（之后再高就只有铭牌数字变）。
                    这个「多拿」就是中期压力的全部来源 —— 玩家 600~1200 级时，
                    同等级怪的点数明显多于自己，而玩家还没吃满档位；
                    等玩家接近 2500 级五线全满 + 满甲 95% 减伤，反过来彻底压下怪物。
                    调 1.0 = 完全对称（中期偏软）；调 2.2 以上 = 中期非常硬。""")
            .defineInRange("mobPointsPerLevel", 1.8, 0.0, 10.0);

    // ======================= 权重随等级生长 =======================

    public static final ModConfigSpec.DoubleValue DEFAULT_WEIGHT_PER_LEVEL = B
            .comment("""
                    全局默认：个体等级每 +1，每个属性的抽取权重增加多少。
                    单项属性在 ScaleAttributes 里给了 weightPerLevel 的，以单项为准。""")
            .defineInRange("defaultWeightPerLevel", 0.02, 0.0, 1.0);

    // ======================= 强化缓冲 =======================

    public static final ModConfigSpec.BooleanValue BUFFER_ENABLED = B
            .comment("""
                    强化缓冲总开关。开启后每个玩家额外维护一个「平滑等级」：
                    玩家升级 / 掉级时它不立刻跳变，而是按服务器 tick 逐步逼近真实等级，
                    生成生物时用这个平滑值做参考。""")
            .define("bufferEnabled", true);

    public static final ModConfigSpec.IntValue BUFFER_HALF_LIFE_TICKS = B
            .comment("""
                    平滑等级追平真实等级所需的半衰期（tick）。
                    tick 20/秒，120 tick = 6 秒走完一半差距；240 = 12 秒。""")
            .defineInRange("bufferHalfLifeTicks", 120, 1, 2400);

    // ======================= 敌对生物穿戴装备 / 武器 =======================

    public static final ModConfigSpec.BooleanValue ARMOR_ENABLED = B
            .comment("""
                    让本身就能渲染盔甲的敌对生物（僵尸、骷髅、猪灵系等，名单见 MobArmorKit）
                    按个体等级获得装备：每件独立掷骰、独立抽材质，所以会出现「铁头盔 + 皮革靴」
                    这种混搭。""")
            .define("armorEnabled", true);

    public static final ModConfigSpec.BooleanValue WEAPON_ENABLED = B
            .comment("""
                    让怪物按个体等级获得武器（剑 / 斧 / 镐 / 锹 / 锄），骷髅类不换武器、
                    而是给自己的弓附魔。""")
            .define("weaponEnabled", true);

    public static final ModConfigSpec.DoubleValue ARMOR_CHANCE_CAP = B
            .comment("""
                    装备（每个部位单独计算）的概率上限。默认 0.3 = 200 级以后每件 30%，
                    凑齐一身约 1%。""")
            .defineInRange("armorChanceCap", 0.3, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue WEAPON_CHANCE_CAP = B
            .comment("武器（主手）的概率上限，与装备是两条独立的概率。默认 0.25。")
            .defineInRange("weaponChanceCap", 0.25, 0.0, 1.0);

    public static final ModConfigSpec.IntValue CHANCE_CAP_LEVEL = B
            .comment("""
                    概率涨到上限所需的等级：默认 200。0 级几乎不可能见到带装备/武器的怪，
                    100 级约一半上限，200 级到顶。""")
            .defineInRange("equipChanceCapLevel", 200, 1, 2000);

    public static final ModConfigSpec.IntValue TIER_EQUAL_LEVEL = B
            .comment("""
                    材质档位「全部拉平」的等级：默认 800。
                    200 级时以皮革为主、锁链/金/铁次之、钻石稀有、下界合金几乎不出现；
                    从 200 到 800，低档逐渐让位、高档逐渐补齐，800 级六种材质权重相同。""")
            .defineInRange("equipTierEqualLevel", 800, 201, 5000);

    public static final ModConfigSpec.DoubleValue ENCHANT_CHANCE_CAP = B
            .comment("""
                    每件装备 / 武器带附魔的概率上限（默认 0.6）。
                    实际概率 = 上限 × (等级 / 500)^2，所以 100 级只有约 2.4%，500 级才到顶。""")
            .defineInRange("equipEnchantChanceCap", 0.6, 0.0, 1.0);

    public static final ModConfigSpec.IntValue ENCHANT_CAP_LEVEL = B
            .comment("附魔概率涨到上限所需的等级（默认 500）")
            .defineInRange("equipEnchantCapLevel", 500, 1, 5000);

    public static final ModConfigSpec.IntValue ENCHANT_MAX_LEVEL = B
            .comment("单条附魔的最高等级上限（3 = 只会出现 I~III 级附魔）")
            .defineInRange("equipEnchantMaxLevel", 3, 1, 5);

    public static final ModConfigSpec.DoubleValue EQUIP_DROP_CHANCE = B
            .comment("装备 / 武器的掉落概率，0 = 打了不掉（防止玩家刷装备），1 = 必定掉落")
            .defineInRange("equipDropChance", 0.05, 0.0, 1.0);

    // ======================= 经验结算 =======================

    public static final ModConfigSpec.BooleanValue XP_SCALING_ENABLED = B
            .comment("按怪物个体等级与等级差改写击杀经验")
            .define("xpScalingEnabled", true);

    public static final ModConfigSpec.DoubleValue XP_LEVEL_DIVISOR = B
            .comment("""
                    怪物等级带来基础经验放大的分母：G(M) = 1 + (M / 本值)^指数。
                    50 配合 1.8 的指数，1000 级怪约 221 倍原版经验。""")
            .defineInRange("xpLevelDivisor", 50.0, 1.0, 500.0);

    public static final ModConfigSpec.DoubleValue XP_LEVEL_EXPONENT = B
            .comment("基础经验放大的指数：1.0 = 线性，1.8 = 越到后期单只怪经验越可观")
            .defineInRange("xpLevelExponent", 1.8, 0.5, 4.0);

    public static final ModConfigSpec.DoubleValue XP_MAX_MULTIPLIER = B
            .comment("基础经验放大的封顶，防止单只怪直接送几十级")
            .defineInRange("xpMaxMultiplier", 300.0, 1.0, 100000.0);

    public static final ModConfigSpec.DoubleValue XP_GAP_DIVISOR = B
            .comment("""
                    打强怪时的等级差分母：f = (1 + d / 本值)^xpGapExponent。
                    100 且指数 2.5 时，比怪低 100 级约拿 5.7 倍经验。""")
            .defineInRange("xpGapDivisor", 100.0, 1.0, 1000.0);

    public static final ModConfigSpec.DoubleValue XP_GAP_EXPONENT = B
            .comment("""
                    打强怪时的等级差指数。2.0 = 平方增长；默认 2.5，让「差值大」的怪明显更值钱：
                    低 50 级 2.8 倍、100 级 5.7 倍、200 级 15.6 倍、300 级 32 倍（受上限截断）。""")
            .defineInRange("xpGapExponent", 2.5, 1.0, 6.0);

    public static final ModConfigSpec.DoubleValue XP_MAX_GAP_MULTIPLIER = B
            .comment("打强怪的等级差倍率上限（默认 40，配合指数 2.5 大约在越级 400 级时触顶）")
            .defineInRange("xpMaxGapMultiplier", 40.0, 1.0, 1000.0);

    public static final ModConfigSpec.IntValue XP_ZERO_GAP = B
            .comment("""
                    打弱怪时，等级差达到多少级就直接不给经验。
                    默认 30：杀比自己低 30 级以上的怪经验为 0，堵住低级区挂机刷经验的路。""")
            .defineInRange("xpZeroGap", 30, 1, 1000);

    public static final ModConfigSpec.DoubleValue XP_DECAY_RATE = B
            .comment("打弱怪的衰减率：每经过 decaySpan 级，经验乘以这个系数（0.5 = 每 10 级打对折）")
            .defineInRange("xpDecayRate", 0.5, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue XP_DECAY_SPAN = B
            .comment("打弱怪时每衰减一档对应的等级差")
            .defineInRange("xpDecaySpan", 10.0, 1.0, 200.0);

    public static final ModConfigSpec.IntValue XP_DIRECT_GRANT_THRESHOLD = B
            .comment("""
                    单次经验超过这个值就不生成经验球、直接进经验条。
                    高等级怪的经验动辄上千，掉成几百个球会明显掉帧。0 = 永远走经验球。""")
            .defineInRange("xpDirectGrantThreshold", 800, 0, 100000);

    // ======================= 玩家每点数值 =======================
    //
    // 原 ScaleAttributes 表里的 perPoint / maxPoints 已整体挪到这里：
    // 改换算率不需要重新编译，改完存盘即生效（重算发生在下次登录 / 升级 / 投点时）。

    public static final ModConfigSpec.DoubleValue PLAYER_MAX_HEALTH_PER_POINT = B
            .comment("""
                    基础生命：每 1 点（第 1 档）增加多少点生命上限。
                    默认 0.18，配合 5 档系数与 500 点上限，满档约 +135。""")
            .defineInRange("playerMaxHealthPerPoint", 0.18, 0.0, 20.0);

    public static final ModConfigSpec.DoubleValue PLAYER_HEALTH_MULTIPLIER_PER_POINT = B
            .comment("""
                    生命倍率：每 1 点增加多少倍（0.00096 = 第 1 档每点 +0.096%），
                    在所有生命 modifier 算完后整体相乘。""")
            .defineInRange("playerHealthMultiplierPerPoint", 0.00096, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue PLAYER_ATTACK_DAMAGE_PER_POINT = B
            .comment("基础伤害：每 1 点增加多少攻击伤害（默认 0.014 = 每 71 点 +1 伤害）")
            .defineInRange("playerAttackDamagePerPoint", 0.014, 0.0, 5.0);

    public static final ModConfigSpec.DoubleValue PLAYER_DAMAGE_MULTIPLIER_PER_POINT = B
            .comment("伤害倍率：每 1 点增加多少倍（0.00096 = 第 1 档每点 +0.096%），最后整体相乘")
            .defineInRange("playerDamageMultiplierPerPoint", 0.00096, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue PLAYER_ARMOR_MULTIPLIER_PER_POINT = B
            .comment("""
                    护甲倍率：每 1 点放大多少倍护甲（0.0022 = 第 1 档每点 +0.22%）。
                    纯倍率 —— 身上没穿盔甲时投多少点都不涨护甲。""")
            .defineInRange("playerArmorMultiplierPerPoint", 0.0022, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue PLAYER_HEAL_RATE_PER_POINT = B
            .comment("""
                    治疗速率：每 1 点放大多少自然恢复速度（0.002 = 第 1 档每点 +0.2%）。
                    只影响「饥饿值 / 饱和度驱动的自然回血」，1.0 = 原版速度。""")
            .defineInRange("playerHealRatePerPoint", 0.002, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue PLAYER_HEAL_MULTIPLIER_PER_POINT = B
            .comment("""
                    治疗倍率：每 1 点放大多少所有治疗量（0.0015 = 第 1 档每点 +0.15%）。
                    自然恢复、药水、金苹果等一切 heal 都吃这个倍率。""")
            .defineInRange("playerHealMultiplierPerPoint", 0.0015, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue PLAYER_SATURATION_MULTIPLIER_PER_POINT = B
            .comment("""
                    饱和倍率：每 1 点让「每一格饱和度」更耐烧多少（0.002 = 第 1 档每点 +0.2%）。
                    实现方式是每 4 点消耗值只扣 1/倍率 格饱和度，上限仍是原版的食物等级（20），
                    所以它延长的是「饿得有多慢」，而不是把饱和度存得更高。
                    500 点满档约 ×3（配置上限按需改）。""")
            .defineInRange("playerSaturationMultiplierPerPoint", 0.002, 0.0, 1.0);

    public static final ModConfigSpec.IntValue PLAYER_MAX_POINTS_PER_ATTR = B
            .comment("""
                    单项属性最多能投多少点。默认 500 = 5 档 × 100 点。
                    注意总池是 2500 点、现在有 8 条线，所以只能点满其中 5 条。""")
            .defineInRange("playerMaxPointsPerAttribute", 500, 0, 10000);

    // ======================= 生物数值细节 =======================

    public static final ModConfigSpec.DoubleValue MOB_CURVE_JITTER = B
            .comment("""
                    单体点位抖动：0.1 = 每项属性实际拿到的点数在份额上下浮动 ±10%，
                    避免同等级的两只怪数值一模一样。0 = 完全按权重均分。""")
            .defineInRange("mobCurveJitter", 0.15, 0.0, 0.6);

    public static final ModConfigSpec.DoubleValue MOB_VALUE_ROUNDING = B
            .comment("""
                    点值属性（护甲 / 击退）的取整粒度：0.1 = 取到 0.1 的倍数，
                    避免出现 2.7318 这种数值；0 = 不取整。""")
            .defineInRange("mobValueRounding", 0.1, 0.0, 10.0);

    public static final ModConfigSpec.DoubleValue MOB_MIN_BONUS = B
            .comment("""
                    写 modifier / 上铭牌的最低门槛：折算成目标值后小于这个量的强化直接丢弃。
                    默认 0.1：小于 0.1 的加成既不会写进属性、也不会显示在铭牌上，
                    「生命+0.0」这种噪音不会出现。
                    注意值给小了会让低等级怪的词条整行消失（20 级怪只拿约 2 点，每项不足 0.2）。""")
            .defineInRange("mobMinBonus", 0.1, 0.0, 10.0);

    // 生物每点收益：和玩家一样是「1 点 = 多少目标值」，只是数值小得多、也没有档位放大。
    // 生物的强度形状完全由「等级换点数」负责，这里只决定点数的兑换率。

    public static final ModConfigSpec.DoubleValue MOB_HEALTH_PER_POINT = B
            .comment("生命：每 1 点增加多少倍基础生命（0.012 = +1.2%）。满了 2500 点约 +10 倍 → 僵尸 216 血")
            .defineInRange("mobHealthPerPoint", 0.012, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue MOB_ATTACK_PER_POINT = B
            .comment("伤害：每 1 点增加多少倍基础伤害（0.014 = +1.4%）。满了 2500 点约 +10 倍 → 僵尸 31 伤害")
            .defineInRange("mobAttackPerPoint", 0.014, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue MOB_ARMOR_PER_POINT = B
            .comment("护甲：每 1 点加多少点护甲（0.1 = 每 10 点 +1 点）。满池约 +3.5 点，主体仍靠装备")
            .defineInRange("mobArmorPerPoint", 0.1, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue MOB_KNOCKBACK_RESISTANCE_PER_POINT = B
            .comment("击退抗性：每 1 点加多少（0.002 = 每 500 点封顶 1.0）")
            .defineInRange("mobKnockbackResistancePerPoint", 0.002, 0.0, 0.1);

    public static final ModConfigSpec.DoubleValue MOB_SPEED_PER_POINT = B
            .comment("移速：每 1 点放大多少基础移速（0.0005 = 每 1000 点 +50%）")
            .defineInRange("mobSpeedPerPoint", 0.0005, 0.0, 0.05);

    public static final ModConfigSpec.DoubleValue MOB_ATTACK_KNOCKBACK_PER_POINT = B
            .comment("攻击击退：每 1 点加多少（0.004 = 每 500 点 +2）")
            .defineInRange("mobAttackKnockbackPerPoint", 0.004, 0.0, 0.2);

    public static final ModConfigSpec.BooleanValue MOB_FILL_HEALTH = B
            .comment("""
                    生命上限被抬高后，把「新增的那部分」补到当前血量。
                    例：原 20/20 血 → 上限 30，则变成 30/30；原本 10/20 受伤的 → 20/30（保留伤势）。
                    关掉的话上限会涨但当前血量停在旧值，血条看起来像没生效。""")
            .define("mobFillHealthOnSpawn", true);

    // ======================= 等级压制 =======================
    //
    // 「高等级打低等级天然更强」：正向差按比例加伤害，反向差按比例吸收伤害。
    // 玩家用经验等级，生物用个体等级，双方对称生效，不是只给怪开的后门。

    public static final ModConfigSpec.BooleanValue SUPPRESSION_ENABLED = B
            .comment("等级压制总开关：双方按等级差互相加成 / 减伤")
            .define("levelSuppressionEnabled", true);

    public static final ModConfigSpec.DoubleValue SUPPRESSION_DAMAGE_PER_GAP = B
            .comment("""
                    每高 1 级，对低等级目标的伤害增加多少（0.002 = 每级 +0.2%）。
                    高 100 级时伤害 ×1.2 —— 刻意做得很小：等级优势现在主要来自
                    「高一等 = 多 mobPointsPerLevel 点」，压制公式只负责给一点点收尾。
                    想要旧版那种「越级 = 绝对压制」的手感，把它调回 0.01 以上。""")
            .defineInRange("suppressionDamagePerLevelGap", 0.002, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue SUPPRESSION_MAX_MULTIPLIER = B
            .comment("等级压制的伤害加成上限（2.0 = 最多打出 2 倍伤害）")
            .defineInRange("suppressionMaxMultiplier", 2.0, 1.0, 50.0);

    public static final ModConfigSpec.DoubleValue SUPPRESSION_ABSORB_PER_GAP = B
            .comment("""
                    每高 1 级，被低等级目标攻击时吸收多少伤害（0.0015 = 每级 0.15%）。
                    高 100 级只吃 85% 伤害。吸收同样刻意压低，避免「高等级怪免疫低级攻击」。""")
            .defineInRange("suppressionAbsorbPerLevelGap", 0.0015, 0.0, 0.2);

    public static final ModConfigSpec.DoubleValue SUPPRESSION_MAX_ABSORB = B
            .comment("等级压制的伤害吸收上限（0.35 = 最多减掉 35%，永远不会完全免疫）")
            .defineInRange("suppressionMaxAbsorb", 0.35, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue SUPPRESSION_APPLY_PROJECTILE = B
            .comment("""
                    等级压制是否作用于弹射物（箭、弩箭、三叉戟、火球等）。
                    开启后按「发射者等级 vs 目标等级」结算，不是按箭本身的等级。""")
            .define("suppressionApplyToProjectiles", true);

    // ======================= 护甲与穿透 =======================

    public static final ModConfigSpec.DoubleValue PLAYER_ARMOR_ATTRIBUTE_MAX = B
            .comment("""
                    护甲属性值的上限（原版 30）。倍率护甲把 20 点钻套放大到 30 以上时必须抬高这一项，
                    否则超出部分会被 RangedAttribute 直接夹掉。
                    注意这里只放宽「数值」，实际减伤比例仍受下面的 armorReductionCap 约束。""")
            .defineInRange("playerArmorAttributeMax", 100.0, 30.0, 1024.0);

    public static final ModConfigSpec.DoubleValue ARMOR_REDUCTION_CAP = B
            .comment("""
                    护甲减伤比例的上限。原版是 80%（有效甲 20/25）。
                    0.95 表示护甲堆到 23.75 有效甲就封顶，再往上投点不再减伤。""")
            .defineInRange("armorReductionCap", 0.95, 0.8, 1.0);

    public static final ModConfigSpec.DoubleValue MOB_ARMOR_REDUCTION_CAP = B
            .comment("""
                    生物侧护甲减伤比例的上限（默认 0.60，原版 20 甲是 0.80）。
                    生物会因为装备 + 点数把护甲堆得很高，如果玩家侧 0.95 的封顶对它也生效，
                    满装怪就变成打不动的铁块。压低这一项，玩家的伤害才能跟上生物的血量。""")
            .defineInRange("mobArmorReductionCap", 0.60, 0.5, 1.0);

    public static final ModConfigSpec.DoubleValue MOB_ARMOR_PENETRATION_PER_LEVEL_GAP = B
            .comment("""
                    怪物等级每高出玩家 1 级，护甲减伤被打折多少。
                    0.006 = 每级 0.6%，高 100 级折掉约 60% 的护甲减伤。""")
            .defineInRange("mobArmorPenetrationPerLevelGap", 0.006, 0.0, 0.05);

    public static final ModConfigSpec.DoubleValue MOB_ARMOR_PENETRATION_MAX = B
            .comment("护甲穿透比例上限（1.0 = 护甲完全无效，不建议）")
            .defineInRange("mobArmorPenetrationMax", 0.7, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue MOB_TRUE_DAMAGE_PER_LEVEL_GAP = B
            .comment("""
                    怪物等级每高出玩家 1 级，额外附加多少点真实伤害。
                    0.05 = 高 100 级时每下多扣 5 点血，穿透护甲与保护附魔。""")
            .defineInRange("mobTrueDamagePerLevelGap", 0.05, 0.0, 1.0);

    public static final ModConfigSpec.DoubleValue MOB_TRUE_DAMAGE_MAX = B
            .comment("单次真实伤害的上限，防止越级怪一击秒人")
            .defineInRange("mobTrueDamageMax", 6.0, 0.0, 100.0);

    public static final ModConfigSpec SPEC = B.build();

    private LevelScaleConfig() {
    }
}
