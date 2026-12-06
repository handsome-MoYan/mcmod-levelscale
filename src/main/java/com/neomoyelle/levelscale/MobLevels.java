package com.neomoyelle.levelscale;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;

/**
 * 生物的「个体等级」：以参考等级为中心的连续权重分布。
 *
 * <p>旧方案是「75% 同等级 / 20% 弱化 / 5% 强敌」三段掷骰，每段再在固定区间里均匀取 —
 * 结果是同一片区域里三种怪像贴了标签，且「同等级」区间内每级概率完全一样，
 * 玩家等级本身并不真正构成权重。</p>
 *
 * <p>现在改成一颗以参考等级为峰值的权重分布：</p>
 *
 * <pre>
 * w(d) = exp( -(|d| / spread)^shape )      d = 个体等级 - 参考等级
 * </pre>
 *
 * <p>默认 {@code spread = 13}、{@code shape = 1.1}，实测权重和给出：</p>
 *
 * <table border="1">
 *     <tr><th>范围</th><th>占比</th></tr>
 *     <tr><td>参考等级 ±20 以内</td><td>约 83%</td></tr>
 *     <tr><td>偏移 21 ~ 100</td><td>约 17%</td></tr>
 *     <tr><td>偏移 100 以上</td><td>&lt; 0.01%（基本不会出现）</td></tr>
 *     <tr><td>偏移 ≥ 30（精英档）</td><td>约 3.2%（单侧）</td></tr>
 * </table>
 *
 * <p>档位（{@link Tier}）不再由掷骰决定，而是从最终偏移反推：
 * 高出 {@code mobEliteLabelOffset}（默认 30）算精英、低于负的这个值算弱化、其余算同等级。
 * 这样「概率分布」和「铭牌标签」永远不会互相矛盾。</p>
 *
 * <p>个体等级写进实体的 {@code NeoForgeData}（键 {@code LevelScaleMobLevel}），
 * 一是给经验结算读取，二是当成「这只生物处理过」的标记。</p>
 */
public final class MobLevels {

    /** 实体持久化数据里存个体等级的键。 */
    public static final String LEVEL_KEY = "LevelScaleMobLevel";

    /** 实体持久化数据里存档位的键（{@link Tier#ordinal()}）。 */
    public static final String TIER_KEY = "LevelScaleMobTier";

    /** 三档难度（现在是从偏移反推的结果，不再是掷骰的三选一）。 */
    public enum Tier {
        WEAK,
        NORMAL,
        ELITE
    }

    /** 一次掷骰的结果：个体等级 + 它属于哪一档。 */
    public record Rolled(int level, Tier tier) {
    }

    /**
     * 以参考等级为峰值掷一个个体等级（难度缩放版）。
     *
     * <p>采样窗口是 {@code [-maxOffset, +maxOffset]}，再被「等级不能小于 0、不能超过
     * mobMaxLevel」这两条边界裁一次 —— 裁掉的部分只是不参与采样，权重本身不变。
     * 所以高等级玩家身边不会出现「因为撞上限而全部挤在同一个上限级」的现象。</p>
     *
     * @param spreadScale   衰减尺度倍率（难度给的 {@link Difficulty#levelSpreadScale()}）
     * @param maxOffsetScale 采样窗口倍率（难度给的 {@link Difficulty#levelMaxOffsetScale()}）
     */
    public static Rolled roll(int reference, RandomSource random,
                              double spreadScale, double maxOffsetScale) {
        int maxLevel = maxLevel();
        int maxOffset = Math.max(1, (int) Math.round(
                LevelScaleConfig.MOB_LEVEL_MAX_OFFSET.get() * Math.max(0.05, maxOffsetScale)));

        double spread = Math.max(1.0, LevelScaleConfig.MOB_LEVEL_SPREAD.get() * Math.max(0.05, spreadScale));
        double shape = Math.max(0.5, LevelScaleConfig.MOB_LEVEL_SPREAD_SHAPE.get());

        // 采样窗口按「最终等级」算：既要 ≥ 0，也要 ≤ mobMaxLevel（0 = 不限）
        int lowLevel = Math.max(0, reference - maxOffset);
        int highLevel = maxLevel == Integer.MAX_VALUE ? reference + maxOffset : Math.min(maxLevel, reference + maxOffset);
        if (highLevel < lowLevel) {
            return new Rolled(clamp(reference, maxLevel), Tier.NORMAL);
        }

        // 偏移 → 等级是多对一（比如参考等级 0 时，所有负偏移都只能是 0 级），
        // 所以先把同一等级的权重累加起来再抽样。只按偏移抽样会让 0 级附近的概率被悄悄砍半。
        double[] buckets = new double[highLevel - lowLevel + 1];
        double total = 0.0;
        for (int offset = -maxOffset; offset <= maxOffset; offset++) {
            int level = reference + offset;
            if (level < lowLevel || level > highLevel) {
                continue;
            }
            double w = weight(offset, spread, shape);
            buckets[level - lowLevel] += w;
            total += w;
        }
        if (total <= 0.0) {
            return new Rolled(clamp(reference, maxLevel), Tier.NORMAL);
        }

        double target = random.nextDouble() * total;
        double cursor = 0.0;
        int chosenLevel = highLevel;
        for (int i = 0; i < buckets.length; i++) {
            cursor += buckets[i];
            if (target < cursor) {
                chosenLevel = lowLevel + i;
                break;
            }
        }

        return new Rolled(chosenLevel, tierFor(chosenLevel - reference));
    }

    /** 不分难度的默认掷骰（倍率按 1.0），保留给命令 / 调试用。 */
    public static Rolled roll(int reference, RandomSource random) {
        return roll(reference, random, 1.0, 1.0);
    }

    /**
     * 精英段抽样：等级落在 {@code [reference + minOffset, reference + maxOffset]}，
     * <b>并且越靠近下限概率越高</b>。
     *
     * <p>旧实现是在这个区间里均匀取 —— 一只「参考+30」的精英和「参考+120」的精英一样多，
     * 结果玩家遇到的精英几乎全是区间上端那种打不动的。现在改成以下限为锚点再衰减：
     * {@code w(d) = exp(-((d - minOffset)/spread)^shape)}，{@code d} 是相对参考等级的偏移。
     * 于是精英的等级分布也是「贴着精英线，越往高处越稀」。</p>
     *
     * <p>返回 {@code null} 表示区间无效（上限连下限都够不到），调用方应保持原掷骰结果。</p>
     */
    public static Rolled rollElite(int reference, int minOffset, int maxOffset,
                                   double spreadScale, RandomSource random) {
        if (maxOffset < minOffset) {
            return null;
        }
        int maxLevel = maxLevel();
        double spread = Math.max(1.0, LevelScaleConfig.MOB_LEVEL_SPREAD.get() * Math.max(0.05, spreadScale));
        double shape = Math.max(0.5, LevelScaleConfig.MOB_LEVEL_SPREAD_SHAPE.get());

        int lowLevel = Math.max(0, reference + minOffset);
        int highLevel = maxLevel == Integer.MAX_VALUE
                ? reference + maxOffset : Math.min(maxLevel, reference + maxOffset);
        if (highLevel < lowLevel) {
            return null;
        }

        double total = 0.0;
        double[] buckets = new double[highLevel - lowLevel + 1];
        for (int offset = minOffset; offset <= maxOffset; offset++) {
            int level = reference + offset;
            if (level < lowLevel || level > highLevel) {
                continue;
            }
            double d = Math.max(0.0, offset - minOffset);
            double w = Math.exp(-Math.pow(d / spread, shape));
            buckets[level - lowLevel] += w;
            total += w;
        }
        if (total <= 0.0) {
            return null;
        }

        double target = random.nextDouble() * total;
        double cursor = 0.0;
        int chosen = lowLevel;
        for (int i = 0; i < buckets.length; i++) {
            cursor += buckets[i];
            if (target < cursor) {
                chosen = lowLevel + i;
                break;
            }
        }
        return new Rolled(chosen, tierFor(chosen - reference));
    }

    /** 个体等级的硬上限；{@code mobMaxLevel = 0} 表示不限（返回 {@link Integer#MAX_VALUE}）。 */
    public static int maxLevel() {
        int configured = LevelScaleConfig.MOB_MAX_LEVEL.get();
        return configured <= 0 ? Integer.MAX_VALUE : configured;
    }

    /** 单一偏移的权重。公开出来方便命令 / 文档复用同一份公式。 */
    public static double weight(int offset, double spread, double shape) {
        return Math.exp(-Math.pow(Math.abs((double) offset) / spread, shape));
    }

    /** 偏移 → 档位。边界由 {@code mobEliteLabelOffset} 决定。 */
    public static Tier tierFor(int offset) {
        int threshold = Math.max(0, LevelScaleConfig.MOB_ELITE_LABEL_OFFSET.get());
        if (threshold > 0 && offset >= threshold) {
            return Tier.ELITE;
        }
        if (threshold > 0 && offset <= -threshold) {
            return Tier.WEAK;
        }
        return Tier.NORMAL;
    }

    /** 把掷骰结果写进实体存档，同时充当下面的幂等标记。 */
    public static void store(Mob mob, Rolled rolled) {
        CompoundTag data = mob.getPersistentData();
        data.putInt(LEVEL_KEY, rolled.level());
        data.putInt(TIER_KEY, rolled.tier().ordinal());
    }

    /** 读个体等级；没有标记（= 未被我方处理过）时返回 -1。 */
    public static int levelOf(Mob mob) {
        CompoundTag data = mob.getPersistentData();
        return data.contains(LEVEL_KEY) ? data.getInt(LEVEL_KEY) : -1;
    }

    /** 读档位，缺省按同等级。 */
    public static Tier tierOf(Mob mob) {
        int ordinal = mob.getPersistentData().getInt(TIER_KEY);
        Tier[] values = Tier.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return Tier.NORMAL;
        }
        return values[ordinal];
    }

    private static int clamp(int level, int maxLevel) {
        return Math.max(0, Math.min(maxLevel, level));
    }

    private MobLevels() {
    }
}
