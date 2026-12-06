package com.neomoyelle.levelscale;

import java.util.List;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/**
 * 女仆联动（车万女仆等「玩家型随从」）。
 *
 * <p>女仆<b>不掷骰</b>。她的强度由一条独立的成长线决定：</p>
 *
 * <pre>
 * 主人等级 × maidOwnerLevelRatio（默认 1.0，默认且唯一来源） ┐
 * 车万女仆的女仆经验 + 战斗/陪战经验（maidOwnerOnly=false 时）  ┴──&gt; 点数合计
 *        ──(夹 maidMaxPoints / 主人比例)──&gt; 点数池
 *        ──(按权重瓜分)──&gt; 五条线 ──(玩家同一张每点表)──&gt; 属性 modifier
 * 等级 = 点数合计 / maidXpPerLevel（只用于铭牌与等级压制，不影响点数）
 * </pre>
 *
 * <p>不依赖车万女仆的类，靠反射读写 {@code EntityMaid#getExperience/setExperience}
 * （见 {@link TlmBridge}），再叠加实体注册名匹配（{@link LevelScaleConfig#MAID_FILTER}），
 * 所以没装车万女仆也能正常加载，其它「女仆型」模组把 id 加进名单即可复用。</p>
 *
 * <p>三条限制：</p>
 * <ol>
 *     <li>点数池先被 {@code maidMaxPoints}（默认 2500）夹住，再按
 *         {@code maidOwnerPointRatio}（默认 0 = 不限制）与主人点数取小；</li>
 *     <li>只加五条标准属性，<b>不发装备、不动她的物品栏</b> —— 装备归车万女仆自己管；</li>
 *     <li>等级同时写进 {@code LevelScaleMobLevel}，这样铭牌、等级压制、经验结算三套逻辑
 *         都能把她当普通生物一样读，不需要额外分支。</li>
 * </ol>
 *
 * <p>点数的两个来源，默认<b>只算主人等级</b>（{@code maidOwnerOnly = true}）：</p>
 * <ul>
 *     <li><b>主人等级</b>（默认）：{@code 主人原版等级 × maidOwnerLevelRatio}，默认 1:1，
 *         主人升级女仆立刻跟着涨（每 40 tick 结算一次，见 {@link #tick}）；</li>
 *     <li><b>经验</b>（{@code maidOwnerOnly = false} 时才计入，累加到同一个值上，都可归零关掉）：
 *         <ul>
 *             <li>战斗：她对敌对生物造成的实际伤害按 {@code maidXpPerDamage} 折算点数；
 *                 最后一击另加 {@code maidXpPerKill}。不光算最后一击，否则她永远抢不到点数；</li>
 *             <li>陪战：主人与女仆都在 {@code maidCompanionRadius} 内、附近又有敌对生物时，
 *                 每个 {@code maidCompanionTicks} 周期给 {@code maidXpCompanion}；</li>
 *             <li>命令：{@code /levelscale maid xp add|set}，与 {@code /tlm maid xp} 写同一个数。</li>
 *         </ul>
 *     </li>
 * </ul>
 */
public final class MaidScaling {

    /** 标记键：这只 Mob 是「我们的女仆」，走女仆逻辑而不是普通生物掷骰。 */
    public static final String FLAG_KEY = "LevelScaleMaid";

    /** 女仆经验（double）。 */
    public static final String XP_KEY = "LevelScaleMaidXp";

    /** 上次结算时的点数合计，用来判断「点数涨了没有 / 要不要补血」。 */
    public static final String POINT_KEY = "LevelScaleMaidPoints";

    /** 上次结算的等级，用来避免无意义的重复写 modifier。 */
    public static final String LEVEL_KEY = "LevelScaleMaidLastLevel";

    /** 陪战经验的内部计数（tick），免得每 tick 都去扫范围。 */
    private static final String COMPANION_TICK_KEY = "LevelScaleMaidCompanionTick";

    /** 主人等级缓存：主人不在线时（区块卸载 / 退游戏）靠它继续给点数。 */
    public static final String OWNER_LEVEL_KEY = "LevelScaleMaidOwnerLevel";

    /** 女仆的加点线：与玩家同一张每点表，只是 modifier id 换成 {@code levelscale:maid/<key>}。 */
    private static final List<ScaleAttributes.PlayerAttr> LINES = ScaleAttributes.MAID_LINES;

    // ------------------------------------------------------------------
    // 判定与注入
    // ------------------------------------------------------------------

    /** 这只实体是否是「女仆」。走注册名匹配，不带任何车万女仆的类引用。 */
    public static boolean isMaid(Entity entity) {
        if (entity == null) {
            return false;
        }
        try {
            if (!LevelScaleConfig.MAID_ENABLED.get()) {
                return false;
            }
        } catch (IllegalStateException configNotLoaded) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return id != null && EntityFilter.matches(LevelScaleConfig.MAID_FILTER, id);
    }

    /** 生成 / 召唤时初始化。读档进来的也初始化，但保留已有经验。 */
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof Mob mob) || !isMaid(mob)) {
            return;
        }
        init(mob);
    }

    /**
     * 把这只生物标记成女仆并结算一次。
     *
     * <p>{@link MobScaling} 在入口处挡住女仆，避免她也被随机掷一个等级；
     * 这里负责她自己的那一套。</p>
     */
    public static void init(Mob mob) {
        CompoundTag data = mob.getPersistentData();
        data.putBoolean(FLAG_KEY, true);
        if (!data.contains(XP_KEY)) {
            data.putDouble(XP_KEY, 0.0);
        }
        refresh(mob);
    }

    /** 是否已经走过初始化（任务里的大量 Mob 每 tick 都要判一次，先看这个便宜标记）。 */
    public static boolean isInitialized(Mob mob) {
        return mob.getPersistentData().getBoolean(FLAG_KEY);
    }

    // ------------------------------------------------------------------
    // 点数原值（车万女仆的「女仆经验」就是点数）
    // ------------------------------------------------------------------

    /**
     * 女仆的「点数原值」。
     *
     * <p>优先读车万女仆自己的女仆经验 —— 也就是命令
     * {@code /tlm maid <maid> xp <count>} 设置的那个数（{@code EntityMaid#getExperience()}），
     * <b>这个数在我们的模型里 1:1 就是可分配点数</b>，不是等级。
     * 车万女仆缺席（或方法改名）时退回本模组自己的存档键，两套互不干扰。</p>
     */
    public static double pointsRaw(Mob mob) {
        int tlm = TlmBridge.getExperience(mob);
        if (tlm != Integer.MIN_VALUE) {
            return tlm;
        }
        return mob.getPersistentData().getDouble(XP_KEY);
    }

    // ------------------------------------------------------------------
    // 点数来源二：主人等级
    // ------------------------------------------------------------------

    /**
     * 主人当前的原版等级。
     *
     * <p>主人就在附近时读实时值并顺手缓存；主人不在线（区块卸载、退出）时用上次缓存的值，
     * 这样女仆不会因为主人走开就掉级。</p>
     */
    public static int ownerLevelOf(Mob mob) {
        Player owner = ownerOf(mob);
        if (owner != null) {
            mob.getPersistentData().putInt(OWNER_LEVEL_KEY, owner.experienceLevel);
            return owner.experienceLevel;
        }
        return Math.max(0, mob.getPersistentData().getInt(OWNER_LEVEL_KEY));
    }

    /**
     * 主人等级折算出的点数：{@code 主人等级 × maidOwnerLevelRatio}。
     * 默认倍率 1.0，也就是主人多少级女仆就多少点；倍率 0 = 关掉这条路。
     */
    public static double ownerPoints(Mob mob) {
        double ratio = LevelScaleConfig.MAID_OWNER_LEVEL_RATIO.get();
        if (ratio <= 0.0) {
            return 0.0;
        }
        return ownerLevelOf(mob) * ratio;
    }

    /**
     * 点数合计 = <b>主人等级折算</b> + 手动/战斗经验。
     *
     * <p>手动那部分（{@code /tlm maid xp}、{@code /levelscale maid xp}、战斗、陪战）
     * 存在车万女仆的女仆经验里，只写不派生；主人等级那部分是实时算出来的，不落盘。
     * 两者相加后再由 {@link #poolOf} 统一夹上限。</p>
     *
     * <p>{@code maidOwnerOnly}（默认 true）时只算主人等级那部分，手动经验一律不计。</p>
     */
    public static double pointsTotal(Mob mob) {
        if (ownerOnly()) {
            return Math.max(0.0, ownerPoints(mob));
        }
        return Math.max(0.0, pointsRaw(mob)) + Math.max(0.0, ownerPoints(mob));
    }

    /** 点数是否只由主人等级决定（默认 true）。 */
    public static boolean ownerOnly() {
        try {
            return LevelScaleConfig.MAID_OWNER_ONLY.get();
        } catch (IllegalStateException configNotLoaded) {
            return true;
        }
    }

    /**
     * 当前等级：{@code floor(点数合计 / maidXpPerLevel)}，封顶 {@code maidMaxLevel}。
     *
     * <p>默认 1 点 = 1 级，点数合计见 {@link #pointsTotal}（主人等级折算 + 手动经验）。</p>
     */
    public static int levelOf(Mob mob) {
        double perLevel = Math.max(0.01, LevelScaleConfig.MAID_XP_PER_LEVEL.get());
        int level = (int) Math.floor(pointsTotal(mob) / perLevel);
        return Math.max(0, Math.min(LevelScaleConfig.MAID_MAX_LEVEL.get(), level));
    }

    /** 加点并立刻重算。命令用这个。 */
    public static void addXp(Mob mob, double amount) {
        if (amount <= 0.0) {
            return;
        }
        setXp(mob, pointsRaw(mob) + amount);
    }

    /**
     * 只记点数、不立刻重算。
     *
     * <p>战斗里的每一次伤害都调这个 —— 每一刀都重建属性 + 发一次铭牌太浪费，
     * 真正结算统一放到 {@link #tick}（默认 2 秒一次）。</p>
     */
    public static void addXpQuiet(Mob mob, double amount) {
        if (amount <= 0.0) {
            return;
        }
        writePoints(mob, pointsRaw(mob) + amount);
    }

    public static void setXp(Mob mob, double points) {
        writePoints(mob, points);
        refresh(mob);
    }

    /**
     * 写点数原值：本模组的存档键始终写一份（当备份），
     * 车万女仆在场且 {@code maidWriteToTlm} 打开时同步写进它的女仆经验，
     * 这样 {@code /tlm maid xp} 与 {@code /levelscale maid xp} 永远是同一个数。
     */
    private static void writePoints(Mob mob, double points) {
        double value = Math.max(0.0, points);
        mob.getPersistentData().putDouble(XP_KEY, value);
        // 只算主人时不改车万女仆的女仆经验，避免无意义地覆盖她的原始数据
        if (!ownerOnly() && LevelScaleConfig.MAID_WRITE_TO_TLM.get()) {
            TlmBridge.setExperience(mob, (int) Math.round(value));
        }
    }

    // ------------------------------------------------------------------
    // 事件：经验来源
    // ------------------------------------------------------------------

    /** 女仆打伤敌对生物：按实际伤害折算经验（不是只看最后一击）。 */
    public static void onLivingDamage(LivingDamageEvent.Post event) {
        if (ownerOnly()) {
            return;
        }
        Mob maid = maidFrom(event.getSource().getEntity());
        if (maid == null) {
            return;
        }
        if (!isHostileVictim(event.getEntity())) {
            return;
        }
        addXpQuiet(maid, event.getNewDamage() * LevelScaleConfig.MAID_XP_PER_DAMAGE.get());
    }

    /** 女仆击杀敌对生物：一次性奖励。 */
    public static void onLivingDeath(LivingDeathEvent event) {
        if (ownerOnly()) {
            return;
        }
        Mob maid = maidFrom(event.getSource().getEntity());
        if (maid == null) {
            return;
        }
        if (!isHostileVictim(event.getEntity())) {
            return;
        }
        addXpQuiet(maid, LevelScaleConfig.MAID_XP_PER_KILL.get());
    }

    /** 伤害来源 → 女仆本体（自己打 / 她射出的弹射物都算）。 */
    private static Mob maidFrom(Entity attacker) {
        if (attacker instanceof Mob mob && isMaid(mob)) {
            return mob;
        }
        if (attacker instanceof Projectile projectile
                && projectile.getOwner() instanceof Mob owner && isMaid(owner)) {
            return owner;
        }
        return null;
    }

    /** 受击方是否是「敌对生物」（敌对阵营且不是玩家、不是女仆自己人）。 */
    private static boolean isHostileVictim(LivingEntity victim) {
        if (victim instanceof Player || victim instanceof TamableAnimal) {
            return false;
        }
        return victim instanceof Monster
                || victim.getType().getCategory() == MobCategory.MONSTER;
    }

    // ------------------------------------------------------------------
    // tick：陪战经验 + 定期重算（主人的点数变了也要跟着调整上限）
    // ------------------------------------------------------------------

    /**
     * 女仆的定期结算，由 {@link MobNameplate#onEntityTick} 在铭牌刷新间隔调用。
     *
     * <p>两件事：累加陪战经验、以及重算一次（主人升级 → 点数上限抬高，
     * 不重算的话女仆会被旧上限一直锁着）。</p>
     */
    public static void tick(Mob mob) {
        if (!isInitialized(mob)) {
            init(mob);
        }
        tickCompanion(mob);
        refresh(mob);
    }

    private static void tickCompanion(Mob mob) {
        if (ownerOnly()) {
            return;
        }
        double reward = LevelScaleConfig.MAID_XP_COMPANION.get();
        if (reward <= 0.0) {
            return;
        }
        int period = Math.max(1, LevelScaleConfig.MAID_COMPANION_TICKS.get());
        // 这个函数每 nameplateRefreshTicks（默认 40 tick）被调一次，所以周期要换算成「调用次数」
        int refresh = Math.max(1, LevelScaleConfig.NAMEPLATE_REFRESH_TICKS.get());
        int periodCalls = Math.max(1, period / refresh);
        CompoundTag data = mob.getPersistentData();
        int counter = data.getInt(COMPANION_TICK_KEY) + 1;
        if (counter < periodCalls) {
            data.putInt(COMPANION_TICK_KEY, counter);
            return;
        }
        data.putInt(COMPANION_TICK_KEY, 0);

        Player owner = ownerOf(mob);
        if (owner == null || !(mob.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return;
        }
        double radius = LevelScaleConfig.MAID_COMPANION_RADIUS.get();
        if (mob.distanceToSqr(owner) > radius * radius) {
            return;
        }
        AABB box = AABB.ofSize(mob.position(), radius * 2.0, radius * 2.0, radius * 2.0);
        // 附近得有敌人，否则「挂机」也在刷经验
        if (level.getEntitiesOfClass(Monster.class, box).isEmpty()) {
            return;
        }
        addXp(mob, reward);
    }

    /** 主人；不是可驯服实体或没有主人时返回 null。 */
    private static Player ownerOf(Mob mob) {
        if (mob instanceof TamableAnimal tamable
                && tamable.getOwner() instanceof Player player) {
            return player;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 结算：等级 → 点数 → 属性
    // ------------------------------------------------------------------

    /**
     * 当前应得的点数池：<b>主人等级折算 + 手动经验</b>，再被两道约束夹住
     * （{@code maidMaxPoints}、主人点数 × {@code maidOwnerPointRatio}）。
     */
    public static int poolOf(Mob mob) {
        int pool = (int) Math.floor(pointsTotal(mob));
        pool = Math.min(pool, LevelScaleConfig.MAID_MAX_POINTS.get());

        double ratio = LevelScaleConfig.MAID_OWNER_POINT_RATIO.get();
        Player owner = ownerOf(mob);
        if (ratio > 0.0 && owner != null) {
            int ownerPool = AllocationHandler.totalPoints(owner.experienceLevel);
            pool = Math.min(pool, (int) Math.floor(ownerPool * ratio));
        }
        return Math.max(0, pool);
    }

    /** 上次结算时的点数合计。 */
    public static int pointsOf(Mob mob) {
        return mob.getPersistentData().getInt(POINT_KEY);
    }

    /**
     * 重算等级 / 点数 / 属性，并刷新铭牌。
     *
     * <p>只有点数真的变了才重写 modifier（每 40 tick 一次的空转没必要动属性表）。</p>
     */
    public static void refresh(Mob mob) {
        if (!isMaid(mob)) {
            return;
        }
        int level = levelOf(mob);
        int pool = poolOf(mob);
        CompoundTag data = mob.getPersistentData();
        int previous = data.getInt(POINT_KEY);
        boolean changed = pool != previous || data.getInt(LEVEL_KEY) != level;
        data.putInt(POINT_KEY, pool);
        data.putInt(LEVEL_KEY, level);

        // 等级写进普通生物的键：铭牌、等级压制、经验结算都按这个读
        MobLevels.store(mob, new MobLevels.Rolled(level, MobLevels.Tier.NORMAL));

        if (changed) {
            applyPoints(mob, pool);
        }
        MobNameplate.refresh(mob, level);
    }

    /** 把 {@code pool} 点按权重分到五条线，并重建 modifier。 */
    private static void applyPoints(Mob mob, int pool) {
        int[] shares = distribute(pool, weights());

        float oldMaxHealth = mob.getMaxHealth();
        float oldHealth = mob.getHealth();

        for (int i = 0; i < LINES.size(); i++) {
            ScaleAttributes.PlayerAttr spec = LINES.get(i);
            AttributeInstance instance = mob.getAttribute(spec.attribute());
            if (instance == null) {
                continue;
            }
            ResourceLocation id = ScaleAttributes.maidModifierId(spec.key());
            instance.removeModifier(id);
            int points = shares[i];
            if (points <= 0) {
                continue;
            }
            double amount = ScaleAttributes.perPoint(spec) * points;
            instance.addPermanentModifier(new AttributeModifier(id, amount, spec.operation()));
        }

        if (LevelScaleConfig.MAID_FILL_HEALTH.get()) {
            float delta = mob.getMaxHealth() - oldMaxHealth;
            if (delta > 0.0F) {
                mob.setHealth(Math.min(mob.getMaxHealth(), oldHealth + delta));
            }
        }
    }

    /** 五条线的相对权重，顺序与 {@link ScaleAttributes#PLAYER} 一致。 */
    private static double[] weights() {
        return new double[]{
                LevelScaleConfig.MAID_WEIGHT_HEALTH.get(),
                LevelScaleConfig.MAID_WEIGHT_HEALTH_MUL.get(),
                LevelScaleConfig.MAID_WEIGHT_DAMAGE.get(),
                LevelScaleConfig.MAID_WEIGHT_DAMAGE_MUL.get(),
                LevelScaleConfig.MAID_WEIGHT_ARMOR_MUL.get()
        };
    }

    /** 按权重把整数点数分下去：先取整，余数按小数部分从大到小补给各线。 */
    private static int[] distribute(int pool, double[] weights) {
        int[] shares = new int[weights.length];
        double total = 0.0;
        for (double weight : weights) {
            total += Math.max(0.0, weight);
        }
        if (total <= 0.0 || pool <= 0) {
            return shares;
        }

        double[] fractions = new double[weights.length];
        int assigned = 0;
        for (int i = 0; i < weights.length; i++) {
            double exact = pool * Math.max(0.0, weights[i]) / total;
            shares[i] = (int) Math.floor(exact);
            fractions[i] = exact - shares[i];
            assigned += shares[i];
        }
        // 余数补给小数部分最大的几项
        while (assigned < pool) {
            int best = -1;
            for (int i = 0; i < fractions.length; i++) {
                if (best < 0 || fractions[i] > fractions[best]) {
                    best = i;
                }
            }
            if (best < 0) {
                break;
            }
            shares[best]++;
            fractions[best] = -1.0;
            assigned++;
        }
        return shares;
    }

    // ------------------------------------------------------------------
    // 铭牌
    // ------------------------------------------------------------------

    /**
     * 女仆的词条串，格式与生物铭牌一致：{@code key=value|key=value}。
     *
     * <p>数值是「实际生效的目标值」：生命 / 攻击给绝对点数，三条倍率线给百分比，
     * 客户端按 {@code levelscale.name.attr.*} 翻译。没有词条时返回空串。</p>
     */
    public static String entriesOf(Mob mob) {
        StringBuilder line = new StringBuilder();
        for (ScaleAttributes.PlayerAttr spec : LINES) {
            AttributeInstance instance = mob.getAttribute(spec.attribute());
            if (instance == null) {
                continue;
            }
            AttributeModifier modifier = instance.getModifier(ScaleAttributes.maidModifierId(spec.key()));
            if (modifier == null || modifier.amount() <= 0.0) {
                continue;
            }
            double shown = switch (spec.key()) {
                case "max_health", "attack_damage" -> modifier.amount();
                // 倍率线统一折成百分比数字
                default -> modifier.amount() * 100.0;
            };
            if (shown < LevelScaleConfig.MOB_MIN_BONUS.get()) {
                continue;
            }
            if (!line.isEmpty()) {
                line.append('|');
            }
            line.append(spec.key()).append('=').append(format(shown));
        }
        return line.toString();
    }

    private static String format(double value) {
        if (Math.abs(value - Math.round(value)) < 1.0E-6) {
            return String.valueOf(Math.round(value));
        }
        return String.format("%.1f", value);
    }

    private MaidScaling() {
    }
}
