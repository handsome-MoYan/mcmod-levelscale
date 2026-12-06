package com.neomoyelle.levelscale;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 属性白名单表：玩家侧「每点增益 / 上限」，生物侧「随机区间 + 权重」。
 *
 * <h2>玩家侧</h2>
 *
 * <p>两种运算方式分工明确：</p>
 * <ul>
 *     <li>{@code ADD_VALUE} —— 基础值，直接加在属性上（基础生命、基础伤害、护甲值）；</li>
 *     <li>{@code ADD_MULTIPLIED_TOTAL} —— 倍率，在所有 modifier 都算完之后整体相乘，
 *         也就是需求里的「其他生命值算完后最后再乘上这个倍数」。</li>
 * </ul>
 *
 * <p>这里的 {@code perPoint} 是「第 1 档的每点收益」，实际加成还要乘档位系数，
 * 换算在 {@link ScaleCurves#tieredAmount}。<b>数值集中在这张表里改</b>，
 * 改完不用动任何逻辑代码。</p>
 *
 * <p><b>饥饿值仍然做不了</b>：{@code FoodData.MAX_FOOD} 与 HUD 的 10 格鸡腿都是写死的，
 * 只能靠 Mixin 改；但饱和度相关的两条已经用「倍率」绕过去了 ——
 * 治疗速率 / 治疗倍率 / 饱和倍率都不需要动上限，也就不需要动 HUD。</p>
 */
public final class ScaleAttributes {

    /**
     * 玩家可加点的属性。
     *
     * @param key       命令与存档里使用的短名（也是 modifier id 的一段）
     * @param attribute 属性 holder
     * @param perPoint  第 1 档的每点增益（第 2 档起按档位系数放大）
     * @param maxPoints 该属性最多能投多少点（= 5 档 × 100 点）
     * @param operation {@code ADD_VALUE} 基础值 / {@code ADD_MULTIPLIED_TOTAL} 倍率
     */
    public record PlayerAttr(String key, Holder<Attribute> attribute, double perPoint,
                             int maxPoints, AttributeModifier.Operation operation) {
    }

    /**
     * 生物可被强化的属性。
     *
     * <p>生物和玩家一样走点数制：点位总量由等级曲线给出，点数按 {@code weight} 分到各项属性，
     * 最终加成 = {@code perPoint × 该项拿到的点数}。所以「这只怪强化什么、强化多少」
     * 拆成两件事：权重决定方向，点数决定强度。</p>
     *
     * @param key            短名（也是 modifier id 的一段、铭牌词条的键）
     * @param attribute      属性 holder
     * @param perPoint       每 1 点增加多少目标值（表里是出厂默认，真实值读配置）
     * @param operation      比例类用 {@code ADD_MULTIPLIED_BASE}，点值类用 {@code ADD_VALUE}
     * @param weight         抽取 / 分配的基础权重
     * @param weightPerLevel 每级增加的权重，{@code null} = 用全局配置
     */
    public record MobAttr(String key, Holder<Attribute> attribute, double perPoint,
                          AttributeModifier.Operation operation, double weight,
                          Double weightPerLevel) {
    }

    /**
     * 玩家侧白名单。
     *
     * <p>节奏假设：1 级 1 点、池 2500 点、每条线封顶 500 点（5 档 × 100 点），
     * 5 条线 × 500 点正好吃满 2500 点 —— 2500 级全点满，但任何单一方向最多只占 1/5，
     * 所以「单线专精」与「五线均衡」是两种真实存在的终局形态。</p>
     *
     * <table border="1">
     *     <tr><th>短名</th><th>每点（第 1 档）</th><th>500 点满档</th><th>换算对比</th></tr>
     *     <tr><td>max_health</td><td>+0.18</td><td>≈+135 生命</td><td>终局 155 血（单线）</td></tr>
     *     <tr><td>health_multiplier</td><td>+0.096%</td><td>≈+72%</td><td>叠基础生命后 ≈267 血</td></tr>
     *     <tr><td>attack_damage</td><td>+0.014</td><td>≈+10.5</td><td>终局 18.5 伤害（单线）</td></tr>
     *     <tr><td>damage_multiplier</td><td>+0.096%</td><td>≈+72%</td><td>叠基础伤害后 ≈31.8 伤害</td></tr>
     *     <tr><td>armor_multiplier</td><td>+0.22%</td><td>≈+165%</td><td>钻套 20 护甲 → 53（需抬高属性上限）</td></tr>
     *     <tr><td>heal_rate</td><td>+0.2%</td><td>≈+200%</td><td>自然恢复速度 1× → 3×</td></tr>
     *     <tr><td>heal_multiplier</td><td>+0.15%</td><td>≈+130%</td><td>所有治疗（药水 / 金苹果 / 恢复）2.3×</td></tr>
     *     <tr><td>max_saturation</td><td>+0.2%</td><td>≈+200%</td><td>饱和倍率 1× → 3×（每点饱和更耐烧）</td></tr>
     * </table>
     *
     * <p><b>护甲是倍率而不是加值</b>：{@code ADD_MULTIPLIED_TOTAL} 只放大「身上的盔甲」这一份，
     * 光板玩家投了 100 点也一点护甲都不涨。这是刻意的 —— 护甲必须靠穿装备才成立，
     * 否则一个裸装玩家靠加点就能拿到钻石套级别的减伤，装备系统就没有意义了。</p>
     *
     * <p>相比最初「+0.1/点、上限 100 点」的换算率明显变小，原因是周期从 200 点拉长到 2500 点、
     * 又加了 1.0→2.1 的档位系数；直接乘起来会远超「终局 100~200 血」的目标。</p>
     */
    /**
     * 玩家的「核心五条线」：生命、生命倍率、伤害、伤害倍率、护甲倍率。
     *
     * <p>女仆也只用这五条（{@link #MAID_LINES}）—— 她没有饥饿值 / 饱和度，
     * 治疗那两条对她没有意义。</p>
     */
    private static final List<PlayerAttr> CORE = List.of(
            new PlayerAttr("max_health", Attributes.MAX_HEALTH, 0.18, 500,
                    AttributeModifier.Operation.ADD_VALUE),
            new PlayerAttr("health_multiplier", Attributes.MAX_HEALTH, 0.00096, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
            new PlayerAttr("attack_damage", Attributes.ATTACK_DAMAGE, 0.014, 500,
                    AttributeModifier.Operation.ADD_VALUE),
            new PlayerAttr("damage_multiplier", Attributes.ATTACK_DAMAGE, 0.00096, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
            new PlayerAttr("armor_multiplier", Attributes.ARMOR, 0.0022, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
    );

    /**
     * 三条「生存续航」线（自定义属性，见 {@link PlayerAttributes}）。
     *
     * <ul>
     *     <li>{@code heal_rate}：饥饿值 / 饱和度驱动的自然恢复速度（倍率，1.0 = 原版）；</li>
     *     <li>{@code heal_multiplier}：所有治疗量（倍率，1.0 = 原版）；</li>
     *     <li>{@code saturation_multiplier}：<b>饱和倍率</b>，每一格饱和度「更耐烧」——
     *         同样的消耗只掉 {@code 1/倍率} 点饱和度（倍率，1.0 = 原版）。</li>
     * </ul>
     */
    private static final List<PlayerAttr> HEALING = List.of(
            new PlayerAttr("heal_rate", PlayerAttributes.HEAL_RATE, 0.002, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
            new PlayerAttr("heal_multiplier", PlayerAttributes.HEAL_MULTIPLIER, 0.0015, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
            new PlayerAttr("saturation_multiplier", PlayerAttributes.SATURATION_MULTIPLIER, 0.002, 500,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
    );

    /**
     * 玩家可加点的全部属性：核心五条 + 生存续航三条，共 8 条。
     *
     * <p>顺序即命令显示、界面行序、预分配轮转的顺序。总池 2500 点，
     * 单线 500 点，所以只能「点满其中 5 条」—— 通才与专精依旧是取舍。</p>
     */
    public static final List<PlayerAttr> PLAYER;

    /** 女仆只用核心五条（顺序与她的权重数组一致）。 */
    public static final List<PlayerAttr> MAID_LINES = CORE;

    static {
        List<PlayerAttr> all = new java.util.ArrayList<>(CORE);
        all.addAll(HEALING);
        PLAYER = List.copyOf(all);
    }

    /**
     * 生物侧白名单。
     *
     * <p>生物不需要饥饿值、饱和度这些和玩家生存循环绑定的东西；也不做「倍率」这一层——
     * 生命 / 伤害本来就是按基础值的比例加点（{@code ADD_MULTIPLIED_BASE}），再叠倍率等于同一件事做两遍。</p>
     *
     * <p>权重是「方向」：默认权重 生命 6 / 伤害 5 / 护甲 2 / 击退 1 / 移速 2 / 攻击击退 1，
     * 加上 {@code defaultWeightPerLevel} 后，等级越高越偏向防御与机动。</p>
     *
     * <p>点数额度与玩家同口径（{@code 等级 × mobPointsPerLevel}，封顶 mobMaxPoints = 2500），
     * 默认每级 1.8 点 —— 同等级怪比玩家多拿 80% 的点，这是中期压力的来源；
     * 生物没有玩家的档位系数，玩家吃满档位（最高 2.1 倍）后就反超，这是后期爽的来源。</p>
     */
    public static final List<MobAttr> MOB = List.of(
            new MobAttr("max_health", Attributes.MAX_HEALTH, 0.012,
                    AttributeModifier.Operation.ADD_MULTIPLIED_BASE, 6.0, 0.045),
            new MobAttr("attack_damage", Attributes.ATTACK_DAMAGE, 0.014,
                    AttributeModifier.Operation.ADD_MULTIPLIED_BASE, 5.0, 0.04),
            new MobAttr("armor", Attributes.ARMOR, 0.1,
                    AttributeModifier.Operation.ADD_VALUE, 2.0, 0.015),
            new MobAttr("knockback_resistance", Attributes.KNOCKBACK_RESISTANCE, 0.002,
                    AttributeModifier.Operation.ADD_VALUE, 1.0, 0.012),
            new MobAttr("movement_speed", Attributes.MOVEMENT_SPEED, 0.0005,
                    AttributeModifier.Operation.ADD_MULTIPLIED_BASE, 2.0, 0.02),
            new MobAttr("attack_knockback", Attributes.ATTACK_KNOCKBACK, 0.004,
                    AttributeModifier.Operation.ADD_VALUE, 1.0, 0.006)
    );

    /** 按短名反查玩家侧白名单（命令里用，大小写不敏感）。 */
    public static Optional<PlayerAttr> find(String key) {
        for (PlayerAttr spec : PLAYER) {
            if (spec.key().equalsIgnoreCase(key)) {
                return Optional.of(spec);
            }
        }
        return Optional.empty();
    }

    /**
     * 某项属性的「每点增益」。
     *
     * <p>真实数值来自 {@link LevelScaleConfig}，表里的 {@code perPoint} 只是出厂默认与文档；
     * 配置没加载时（极少见的早期阶段）退回表里的值，不会 NPE。</p>
     */
    public static double perPoint(PlayerAttr spec) {
        try {
            return switch (spec.key()) {
                case "max_health" -> LevelScaleConfig.PLAYER_MAX_HEALTH_PER_POINT.get();
                case "health_multiplier" -> LevelScaleConfig.PLAYER_HEALTH_MULTIPLIER_PER_POINT.get();
                case "attack_damage" -> LevelScaleConfig.PLAYER_ATTACK_DAMAGE_PER_POINT.get();
                case "damage_multiplier" -> LevelScaleConfig.PLAYER_DAMAGE_MULTIPLIER_PER_POINT.get();
                case "armor_multiplier" -> LevelScaleConfig.PLAYER_ARMOR_MULTIPLIER_PER_POINT.get();
                case "heal_rate" -> LevelScaleConfig.PLAYER_HEAL_RATE_PER_POINT.get();
                case "heal_multiplier" -> LevelScaleConfig.PLAYER_HEAL_MULTIPLIER_PER_POINT.get();
                case "saturation_multiplier" -> LevelScaleConfig.PLAYER_SATURATION_MULTIPLIER_PER_POINT.get();
                default -> spec.perPoint();
            };
        } catch (IllegalStateException configNotLoaded) {
            return spec.perPoint();
        }
    }

    /** 生物某项属性的「每点收益」，同样以配置为准、表值为兜底。 */
    public static double mobPerPoint(MobAttr spec) {
        try {
            return switch (spec.key()) {
                case "max_health" -> LevelScaleConfig.MOB_HEALTH_PER_POINT.get();
                case "attack_damage" -> LevelScaleConfig.MOB_ATTACK_PER_POINT.get();
                case "armor" -> LevelScaleConfig.MOB_ARMOR_PER_POINT.get();
                case "knockback_resistance" -> LevelScaleConfig.MOB_KNOCKBACK_RESISTANCE_PER_POINT.get();
                case "movement_speed" -> LevelScaleConfig.MOB_SPEED_PER_POINT.get();
                case "attack_knockback" -> LevelScaleConfig.MOB_ATTACK_KNOCKBACK_PER_POINT.get();
                default -> spec.perPoint();
            };
        } catch (IllegalStateException configNotLoaded) {
            return spec.perPoint();
        }
    }

    /** 某项属性最多能投多少点（统一由 {@code playerMaxPointsPerAttribute} 控制）。 */
    public static int maxPoints(PlayerAttr spec) {
        try {
            return LevelScaleConfig.PLAYER_MAX_POINTS_PER_ATTR.get();
        } catch (IllegalStateException configNotLoaded) {
            return spec.maxPoints();
        }
    }

    /** 玩家侧 modifier id：{@code levelscale:alloc/max_health}。 */
    public static ResourceLocation playerModifierId(String key) {
        return ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "alloc/" + key);
    }

    /** 生物侧 modifier id：{@code levelscale:mob/max_health}。 */
    public static ResourceLocation mobModifierId(String key) {
        return ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "mob/" + key);
    }

    /** 女仆侧 modifier id：{@code levelscale:maid/max_health}（与生物侧分开，互不覆盖）。 */
    public static ResourceLocation maidModifierId(String key) {
        return ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "maid/" + key);
    }

    private ScaleAttributes() {
    }
}
