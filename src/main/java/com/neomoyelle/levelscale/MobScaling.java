package com.neomoyelle.levelscale;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/**
 * 生物侧：给每只生物定「个体等级」，再按等级随机强化属性。
 *
 * <p><b>等级与强化是两件事</b>：</p>
 * <ul>
 *     <li><b>定等级</b> —— 除技术实体外，所有 Mob 都会拿到个体等级，并显示在头顶铭牌上。
 *         和平生物默认不加强属性（{@code scalePeaceful=false}），但等级照样有，
 *         因为等级压制、铭牌着色都需要它。</li>
 *     <li><b>强化属性</b> —— 只有 {@code scaleHostile} / {@code scaleNeutral} /
 *         {@code scalePeaceful} 打开的类型才会按等级抽百分比强化；Boss 只定等级、不动属性。</li>
 * </ul>
 *
 * <p>三个注入点：</p>
 * <ol>
 *     <li>{@link FinalizeSpawnEvent} —— 自然生成 / 刷怪笼 / 结构怪，此时生物还没进世界；</li>
 *     <li>{@link EntityJoinLevelEvent} —— 兜底 {@code /summon}、刷怪蛋、其它模组的
 *         {@code addFreshEntity}，用 {@code loadedFromDisk()} 跳过读档；</li>
 *     <li>{@link #ensureLevel} —— 生物先生成、玩家后到（或老存档）时由 tick 补一次。
 *         不这样做就会出现需求里提到的「有些生物没有等级」。</li>
 * </ol>
 *
 * <p>参考等级取 {@link ScalingBuffer} 的平滑值：升级 30 级不会让周围的怪瞬间变钢板。</p>
 */
public final class MobScaling {

    /** 完全不参与：玩家与盔甲架连等级都不给（它们不是「生物」）。 */
    private static final Set<ResourceLocation> NO_LEVEL = Set.of(
            ResourceLocation.withDefaultNamespace("player"),
            ResourceLocation.withDefaultNamespace("armor_stand")
    );

    /**
     * 只定等级、不强化属性：Boss 与跨维度实体。
     * 强化它们只会破坏战斗设计，但等级仍要显示（铭牌与压制照常）。
     */
    private static final Set<ResourceLocation> NO_ATTRS = Set.of(
            ResourceLocation.withDefaultNamespace("ender_dragon"),
            ResourceLocation.withDefaultNamespace("wither"),
            ResourceLocation.withDefaultNamespace("warden"),
            ResourceLocation.withDefaultNamespace("elder_guardian")
    );

    /**
     * 「中立」不是一个 MobCategory，只能靠名单：
     * 平时不主动打人、被打才还手的这些实体，由 {@code scaleNeutral} 单独开关。
     */
    private static final Set<ResourceLocation> NEUTRAL = Set.of(
            ResourceLocation.withDefaultNamespace("wolf"),
            ResourceLocation.withDefaultNamespace("iron_golem"),
            ResourceLocation.withDefaultNamespace("bee"),
            ResourceLocation.withDefaultNamespace("panda"),
            ResourceLocation.withDefaultNamespace("enderman"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("piglin"),
            ResourceLocation.withDefaultNamespace("goat"),
            ResourceLocation.withDefaultNamespace("llama"),
            ResourceLocation.withDefaultNamespace("polar_bear")
    );

    // ------------------------------------------------------------------
    // 注入点
    // ------------------------------------------------------------------

    /** 自然生成 / 刷怪笼 / 结构怪：{@code finalizeSpawn} 阶段。 */
    public static void onFinalizeSpawn(FinalizeSpawnEvent event) {
        if (!LevelScaleConfig.MOB_ENABLED.get()) {
            return;
        }
        handle(event.getEntity(), event.getEntity().level());
    }

    /** 兜底：{@code /summon}、刷怪蛋、其它模组直接塞进世界的实体。 */
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!LevelScaleConfig.MOB_ENABLED.get()) {
            return;
        }
        // 从磁盘读出来的实体不重新掷骰，否则每次读档怪物都会变强一轮
        if (event.loadedFromDisk()) {
            return;
        }
        if (event.getEntity() instanceof Mob mob) {
            handle(mob, event.getLevel());
        }
    }

    /**
     * 补等级：给「还没有个体等级」的 Mob 掷一次骰。
     *
     * <p>由 {@link MobNameplate#onEntityTick} 在发现等级缺失时调用。触发场景有三类：
     * 生物生成时附近没有玩家（参考等级为 0 直接放弃）、老存档里的怪、
     * 以及其它模组绕过两个生成事件直接放出来的实体。</p>
     *
     * <p>不是生成阶段，所以不补血（{@code fillHealth} 只在生成时生效），
     * 否则玩家走近一只残血怪，它就当场回满。</p>
     */
    public static void ensureLevel(Mob mob) {
        if (!LevelScaleConfig.MOB_ENABLED.get()) {
            return;
        }
        handle(mob, mob.level());
    }

    // ------------------------------------------------------------------
    // 主流程
    // ------------------------------------------------------------------

    private static void handle(Mob mob, Level level) {
        if (isNoLevel(mob)) {
            return;
        }
        // 女仆走自己的成长线（经验 → 等级 → 点数），不参与随机掷骰，
        // 否则她既会拿到一个随机的怪等级、又会被按怪物点数强化一遍。
        if (MaidScaling.isMaid(mob)) {
            MaidScaling.init(mob);
            return;
        }
        // 已经有等级 = 处理过了。生物 modifier 用固定 id 添加，重复调用也是幂等的，
        // 但每 tick 重掷骰会让等级一直变，所以必须在入口挡住。
        if (MobLevels.levelOf(mob) >= 0) {
            return;
        }

        Reference reference = reference(level, mob.position());
        if (reference == null) {
            // 附近没人：暂时没有参考等级。等玩家靠近后由 ensureLevel 补上。
            // 注意这里必须允许 level == 0：0 级玩家周围也要有 Lv.0 的怪和铭牌，
            // 早期版本把 0 当成「没人」，结果新号一进世界满屏怪都没有等级。
            return;
        }
        int referenceLevel = reference.level();

        // 难度是「参考玩家」自己的设置：先拿到它，因为**连等级分布本身**都由难度缩放
        // （必须在掷骰之前取，否则掷出来的等级与难度对不上）。
        Difficulty difficulty = Difficulty.of(reference.player());

        RandomSource random = mob.getRandom();
        MobLevels.Rolled rolled = MobLevels.roll(referenceLevel, random,
                difficulty.levelSpreadScale(), difficulty.levelMaxOffsetScale());

        // 精英：按难度概率把一只普通怪抬成精英，等级落在
        // [参考+eliteLabelOffset, 参考+eliteMaxOffset]，越靠近下限概率越高。
        int eliteOffset = Math.max(0, LevelScaleConfig.MOB_ELITE_LABEL_OFFSET.get());
        int absoluteMaxLevel = MobLevels.maxLevel();
        int eliteCapLevel = (int) Math.min((long) absoluteMaxLevel,
                (long) referenceLevel + Math.max(0, difficulty.eliteMaxOffset()));

        if (eliteOffset > 0 && rolled.tier() != MobLevels.Tier.ELITE
                && random.nextDouble() < difficulty.eliteChance()) {
            int lowOffset = eliteOffset;
            int highOffset = Math.min(eliteCapLevel - referenceLevel,
                    difficulty.effectiveMaxOffset() + eliteOffset);
            if (highOffset >= lowOffset) {
                MobLevels.Rolled elite = MobLevels.rollElite(referenceLevel, lowOffset, highOffset,
                        difficulty.levelSpreadScale(), random);
                if (elite != null) {
                    rolled = elite;
                }
            }
        }
        // 自然刷出来的精英也要守上限：不裁的话困难难度以外也会冒出「参考+200」的怪
        if (rolled.tier() == MobLevels.Tier.ELITE && rolled.level() > eliteCapLevel) {
            int capped = Math.max(0, eliteCapLevel);
            rolled = new MobLevels.Rolled(capped, MobLevels.tierFor(capped - referenceLevel));
        }

        // 红名怪配额：周围已经站了足够多「明显强于玩家」的怪时，把这只压回同等级带。
        // 只在本来会刷成红名的怪身上做一次邻近扫描，普通怪完全不付这个代价。
        if (eliteOffset > 0
                && rolled.level() >= referenceLevel + eliteOffset
                && level instanceof ServerLevel serverLevel
                && redCapReached(serverLevel, mob, referenceLevel + eliteOffset)) {
            int capped = Math.min(rolled.level(), referenceLevel + eliteOffset - 1);
            rolled = new MobLevels.Rolled(capped, MobLevels.tierFor(capped - referenceLevel));
        }

        MobLevels.store(mob, rolled);
        int mobLevel = rolled.level();

        // 先出铭牌：即使这只生物不加属性（和平生物 / Boss），等级也要能看见
        MobNameplate.refresh(mob, mobLevel);

        if (!attributesEnabled(mob)) {
            return;
        }
        applyAttributes(mob, mobLevel, rolled.tier(), random);
    }

    /**
     * 按个体等级发点数、分点数、写 modifier、发盔甲。
     *
     * <p>三步：</p>
     * <ol>
     *     <li><b>发点数</b>：{@code budget = min(mobMaxPoints, 等级 × mobPointsPerLevel)}，
     *         与玩家的「1 级 1 点」同口径 —— 等级差带来的强弱差，就是点数差本身；
     *         精英再乘 {@code 1 + elitePointBonus}（之后仍会被 mobMaxPoints 夹住）；</li>
     *     <li><b>分点数</b>：每项属性按 {@link LevelWeights#attributeWeight}（基础权重 + 每级增量 × 等级）
     *         占的份额瓜分这笔点数，每项再叠 ±{@code mobCurveJitter} 的单体抖动；</li>
     *     <li><b>兑换</b>：{@code mob*PerPoint} 把点数换成目标值，不到半点的强化直接丢弃。</li>
     * </ol>
     *
     * <p>早期实现是「按权重抽 1~3 项，只给抽中的属性分点」，实测在高等级会走偏：权重里护甲 / 击退
     * 的每级增量远大于生命 / 伤害，一千级时抽中生命的概率被挤到接近 0，结果怪血量常年是原版 20、
     * 护甲却堆到 50+。改成「全部属性按份额分点」后，高等级怪的血量与伤害才稳定跟着曲线走，
     * 多样性交给抖动与精英加成。</p>
     */
    private static void applyAttributes(Mob mob, int mobLevel, MobLevels.Tier tier,
                                        RandomSource random) {
        double budget = mobPointBudget(mobLevel);
        if (budget <= 0.0) {
            return;
        }

        boolean elite = tier == MobLevels.Tier.ELITE;
        if (elite) {
            budget *= 1.0 + LevelScaleConfig.ELITE_POINT_BONUS.get();
            // 精英加成也要守池上限：等级已经顶到满池时，精英不该再凭空多拿 25%，
            // 那样「只限总池、不限等级」的规则就会被精英身份绕过去。
            budget = Math.min(budget, LevelScaleConfig.MOB_MAX_POINTS.get());
        }

        List<ScaleAttributes.MobAttr> picked = new ArrayList<>(ScaleAttributes.MOB);
        if (picked.isEmpty()) {
            return;
        }

        double totalWeight = 0.0;
        for (ScaleAttributes.MobAttr spec : picked) {
            totalWeight += LevelWeights.attributeWeight(spec, mobLevel);
        }
        if (totalWeight <= 0.0) {
            return;
        }

        double jitter = LevelScaleConfig.MOB_CURVE_JITTER.get();
        double rounding = LevelScaleConfig.MOB_VALUE_ROUNDING.get();

        // 先把「强化前」的血量上限与当前血量记下来：生命 modifier 加完之后，
        // 当前血量不会自动跟着涨（原版 setHealth 只在生成时按初始值给一次），
        // 结果就是「血条上限涨了、血还是满格旧值」，看起来像没生效。
        float oldMaxHealth = mob.getMaxHealth();
        float oldHealth = mob.getHealth();

        for (ScaleAttributes.MobAttr spec : picked) {
            AttributeInstance instance = mob.getAttribute(spec.attribute());
            if (instance == null) {
                continue;
            }

            double share = LevelWeights.attributeWeight(spec, mobLevel) / totalWeight;
            double points = budget * share * LevelWeights.jitter(jitter, random);
            if (points <= 0.0) {
                continue;
            }

            double amount = ScaleAttributes.mobPerPoint(spec) * points;
            if (rounding > 0.0 && spec.operation() == AttributeModifier.Operation.ADD_VALUE) {
                // 点值类（护甲 / 击退）取整，避免出现 2.7318 这种数值
                amount = Math.round(amount / rounding) * rounding;
            }
            if (amount <= 0.0) {
                continue;
            }
            // 换算成「铭牌上会显示的数字」再比门槛（mobMinBonus，默认 0.1）：
            // 小于 0.1 的加成既不写 modifier 也不显示，避免「生命+0.0」这种噪音。
            double shown = MobNameplate.shownValue(spec, instance, amount);
            double minBonus = LevelScaleConfig.MOB_MIN_BONUS.get();
            if (minBonus > 0.0 && shown < minBonus) {
                continue;
            }
            instance.addPermanentModifier(new AttributeModifier(
                    ScaleAttributes.mobModifierId(spec.key()), amount, spec.operation()));
        }

        // 血量硬上限：模组 Boss 的原始血量本来就高（200~500），再乘我们的倍率会爆表。
        // 做法是「先把我方血量 modifier 摘掉、读出不含它的当前上限，再按 cap 重新加一次」，
        // 这样夹的是最终值，也不影响其它模组自己加的 modifier。
        clampHealth(mob);

        // 上限涨了但当前血量还是旧值，不补会出现「满血却只有旧最大值」的假血条。
        // 补的是「新增的那部分」而不是直接 setHealth(maxHealth)：
        // 满血怪自然变成满血，本来就带伤的怪保留伤势比例，不会因为被强化就当场回满。
        if (LevelScaleConfig.MOB_FILL_HEALTH.get()) {
            float delta = mob.getMaxHealth() - oldMaxHealth;
            if (delta > 0.0F) {
                mob.setHealth(Math.min(mob.getMaxHealth(), oldHealth + delta));
            }
        }

        // 敌对生物成套装扮：盔甲材质、附魔都按个体等级加权（等级越高越穿得起好甲）
        if (isHostile(mob)) {
            MobArmorKit.equip(mob, mobLevel, random);
        }
    }

    /** 某个等级能拿到的点数总量：{@code min(mobMaxPoints, 等级 × mobPointsPerLevel)}。 */
    public static double mobPointBudget(int level) {
        return Math.min(LevelScaleConfig.MOB_MAX_POINTS.get(),
                Math.max(0, level) * LevelScaleConfig.MOB_POINTS_PER_LEVEL.get());
    }

    /**
     * 把强化后的血量上限夹到 {@code mobMaxHealthCap}。
     *
     * <p>只在我方的 max_health modifier 存在且总量超出上限时动手：
     * 摘掉 modifier → 读「没有我方的上限」→ 按 cap 反推倍率再加回去。
     * 反推值为负（cap 比原始血量还低）时干脆不加，绝不去削减模组自己的基础血量。</p>
     */
    private static void clampHealth(Mob mob) {
        double cap = LevelScaleConfig.MOB_MAX_HEALTH_CAP.get();
        if (cap <= 0.0) {
            return;
        }
        AttributeInstance health = mob.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        if (health == null) {
            return;
        }
        ResourceLocation id = ScaleAttributes.mobModifierId("max_health");
        AttributeModifier own = health.getModifier(id);
        if (own == null || health.getValue() <= cap) {
            return;
        }
        health.removeModifier(id);
        double without = health.getValue();
        if (without <= 0.0 || without >= cap) {
            return;
        }
        health.addPermanentModifier(new AttributeModifier(id, cap / without - 1.0,
                AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
    }

    /**
     * 附近是否已经堆满了「红名怪」（等级 ≥ 参考等级 + eliteLabelOffset）。
     *
     * <p>{@code mobRedCapCount = 0} 表示一只红名怪都不许刷（全压回同等级带）。
     * 只统计已经落地的实体，正在生成的自己不算 —— 否则每次生成都会把自己算进去，
     * 上限会永远差一只。</p>
     */
    private static boolean redCapReached(ServerLevel level, Mob self, int redLevel) {
        if (!LevelScaleConfig.MOB_RED_CAP_ENABLED.get()) {
            return false;
        }
        int cap = LevelScaleConfig.MOB_RED_CAP_COUNT.get();
        if (cap <= 0) {
            return true;
        }
        double radius = LevelScaleConfig.MOB_RED_CAP_RADIUS.get();
        var box = net.minecraft.world.phys.AABB.ofSize(
                self.position(), radius * 2.0, radius * 2.0, radius * 2.0);

        int count = 0;
        for (Mob other : level.getEntitiesOfClass(Mob.class, box)) {
            if (other == self) {
                continue;
            }
            if (MobLevels.levelOf(other) >= redLevel) {
                count++;
                if (count >= cap) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 类型判断
    // ------------------------------------------------------------------

    private static boolean isNoLevel(Mob mob) {
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        return id == null || NO_LEVEL.contains(id)
                || EntityFilter.matches(LevelScaleConfig.EXTRA_NO_LEVEL, id);
    }

    /** 是否给这只生物强化属性（等级是另一回事，所有 Mob 都有）。 */
    private static boolean attributesEnabled(Mob mob) {
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        if (id == null || NO_ATTRS.contains(id)
                || EntityFilter.matches(LevelScaleConfig.EXTRA_NO_ATTRS, id)) {
            return false;
        }
        // 强制名单优先于 MobCategory：模组生物的 category 经常不可靠
        // （AT 注册成 MISC、被动生物注册成 MONSTER 都有），给了两个覆盖口子。
        if (EntityFilter.matches(LevelScaleConfig.EXTRA_FORCE_HOSTILE, id)) {
            return LevelScaleConfig.SCALE_HOSTILE.get();
        }
        if (EntityFilter.matches(LevelScaleConfig.EXTRA_FORCE_NEUTRAL, id)
                || NEUTRAL.contains(id)) {
            return LevelScaleConfig.SCALE_NEUTRAL.get();
        }
        return switch (mob.getType().getCategory()) {
            case MONSTER -> LevelScaleConfig.SCALE_HOSTILE.get();
            case CREATURE, AMBIENT, AXOLOTLS, WATER_CREATURE, WATER_AMBIENT ->
                    LevelScaleConfig.SCALE_PEACEFUL.get();
            // MISC 里装着村民、船、盔甲架之类，只给等级、不动属性
            default -> false;
        };
    }

    /** 是否敌对阵营，用于决定要不要发盔甲。 */
    private static boolean isHostile(Mob mob) {
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        if (id != null && EntityFilter.matches(LevelScaleConfig.EXTRA_FORCE_HOSTILE, id)) {
            return LevelScaleConfig.SCALE_HOSTILE.get();
        }
        return mob.getType().getCategory() == MobCategory.MONSTER
                && LevelScaleConfig.SCALE_HOSTILE.get();
    }

    // ------------------------------------------------------------------
    // 参考等级
    // ------------------------------------------------------------------

    /**
     * 生成点的参考等级 + 它来自哪位玩家。
     *
     * <p>难度是每个玩家自己的设置，所以必须知道「这次参考的是谁」：
     * 难度、精英概率、精英上限都跟着这位玩家的设置走。</p>
     *
     * <p>{@code AVERAGE} 模式的等级取平均值，但难度没有「平均」这个概念，
     * 就取最近那位玩家的设置 —— 谁离生成点最近，谁的手感占主导。</p>
     */
    private record Reference(int level, ServerPlayer player) {
    }

    /**
     * 取生成点的参考玩家（每个玩家用各自的平滑等级）。
     *
     * <p>返回 {@code null} 表示半径内没有玩家（此时不掷骰，等玩家靠近再补）；
     * 返回等级 {@code 0} 是合法值 —— 0 级玩家身边的怪就该是 0 级上下，不能当成「没人」。</p>
     */
    private static Reference reference(Level level, Vec3 pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return null;
        }
        double radius = LevelScaleConfig.REFERENCE_RADIUS.get();
        double radiusSqr = radius * radius;

        List<ServerPlayer> inRange = new ArrayList<>();
        for (ServerPlayer player : serverLevel.players()) {
            if (player.position().distanceToSqr(pos) <= radiusSqr) {
                inRange.add(player);
            }
        }
        if (inRange.isEmpty()) {
            return null;
        }

        ServerPlayer nearest = inRange.get(0);
        for (ServerPlayer player : inRange) {
            if (player.position().distanceToSqr(pos) < nearest.position().distanceToSqr(pos)) {
                nearest = player;
            }
        }

        return switch (LevelScaleConfig.REFERENCE_MODE.get()) {
            case NEAREST -> new Reference(ScalingBuffer.referenceLevel(nearest), nearest);
            case HIGHEST -> {
                ServerPlayer highest = inRange.get(0);
                for (ServerPlayer player : inRange) {
                    if (ScalingBuffer.referenceLevel(player) > ScalingBuffer.referenceLevel(highest)) {
                        highest = player;
                    }
                }
                yield new Reference(ScalingBuffer.referenceLevel(highest), highest);
            }
            case AVERAGE -> {
                int sum = 0;
                for (ServerPlayer player : inRange) {
                    sum += ScalingBuffer.referenceLevel(player);
                }
                yield new Reference(sum / inRange.size(), nearest);
            }
        };
    }

    private MobScaling() {
    }
}
