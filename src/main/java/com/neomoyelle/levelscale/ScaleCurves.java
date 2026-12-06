package com.neomoyelle.levelscale;

/**
 * 三条曲线的数学实现，全部集中在这里，方便单独调参。
 *
 * <ol>
 *     <li><b>生物强度</b>（{@link #logistic}）：S 型曲线，前段平、中段陡、后段饱和。
 *         当前版本发放点数走的是「等级 × mobPointsPerLevel」的线性口径（见
 *         {@code MobScaling#mobPointBudget}），这条 S 曲线保留下来给需要
 *         「前平中陡后饱和」形状的调用方复用。</li>
 *     <li><b>玩家加点</b>（{@link #tieredAmount}）：每满 {@code tierStep} 点升一档，
 *         档位系数递增，所以同样投 1 点，投在第 5 档里比第 1 档值钱得多 —— 后期爽感来源。</li>
 *     <li><b>经验倍率</b>（{@link #levelXpGain} / {@link #gapMultiplier}）：怪物等级越高
 *         基础经验越大（否则 1000 级永远刷不到），再按「怪物等级 - 玩家等级」的差值加权。</li>
 * </ol>
 */
public final class ScaleCurves {

    private static final double EPS = 1.0E-6;

    // ------------------------------------------------------------------
    // 1) 生物强度曲线
    // ------------------------------------------------------------------

    /**
     * 逻辑斯蒂曲线，归一到 {@code level = 0} 时恰好为 0，{@code level → ∞} 时趋近 {@code cap}。
     *
     * <p>公式：{@code cap · (σ(L) - σ(0)) / (1 - σ(0))}，其中
     * {@code σ(x) = 1 / (1 + e^(-k(x - mid)))}。</p>
     *
     * <p>减去 σ(0) 是必要的：不做这个偏移，0 级玩家周围的怪就已经带着
     * {@code cap × σ(0)} 的加成了，前期会莫名其妙变难。</p>
     */
    public static double logistic(int level, double cap, int mid, double steepness) {
        if (cap <= 0.0) {
            return 0.0;
        }
        int clamped = Math.max(0, level);
        double atZero = sigma(0, mid, steepness);
        double atLevel = sigma(clamped, mid, steepness);
        return cap * (atLevel - atZero) / Math.max(EPS, 1.0 - atZero);
    }

    private static double sigma(double x, int mid, double steepness) {
        return 1.0 / (1.0 + Math.exp(-Math.max(EPS, steepness) * (x - mid)));
    }

    // ------------------------------------------------------------------
    // 2) 玩家加点阶梯
    // ------------------------------------------------------------------

    /**
     * 把「已投点数」换算成实际加成，按档位分段积分：
     *
     * <pre>
     * amount = perPoint × Σ ( 落在第 i 档的点数 × 第 i 档系数 )
     * </pre>
     *
     * <p>例：{@code perPoint = 0.1625}、每档 100 点、系数 1.0/1.2/1.45/1.75/2.1，
     * 投满 500 点时的总加成是 {@code 0.1625 × 100 × 7.5 ≈ 122}，
     * 而按线性算只有 {@code 0.1625 × 500 ≈ 81} —— 多出来的部分就是「投得越深越值」。</p>
     */
    public static double tieredAmount(double perPoint, int points) {
        if (perPoint <= 0.0 || points <= 0) {
            return 0.0;
        }
        if (!LevelScaleConfig.TIER_ENABLED.get()) {
            return perPoint * points;
        }
        int step = Math.max(1, LevelScaleConfig.TIER_STEP.get());
        double total = 0.0;
        int remaining = points;
        int tier = 0;
        while (remaining > 0) {
            int inTier = Math.min(step, remaining);
            total += perPoint * inTier * tierMultiplier(tier);
            remaining -= inTier;
            tier++;
        }
        return total;
    }

    /** 第 {@code index} 档（从 0 开始）的收益系数，超出配置的档数沿用最后一档。 */
    public static double tierMultiplier(int index) {
        return switch (index) {
            case 0 -> LevelScaleConfig.TIER_1.get();
            case 1 -> LevelScaleConfig.TIER_2.get();
            case 2 -> LevelScaleConfig.TIER_3.get();
            case 3 -> LevelScaleConfig.TIER_4.get();
            default -> LevelScaleConfig.TIER_5.get();
        };
    }

    /** 已投点数落在第几档（从 0 开始），命令的档位提示用。 */
    public static int tierIndex(int points) {
        if (points <= 0) {
            return 0;
        }
        return Math.max(0, points / Math.max(1, LevelScaleConfig.TIER_STEP.get()) - (points % Math.max(1, LevelScaleConfig.TIER_STEP.get()) == 0 ? 1 : 0));
    }

    // ------------------------------------------------------------------
    // 3) 经验换算
    // ------------------------------------------------------------------

    /**
     * 怪物等级带来的基础经验放大：{@code 1 + (M / divisor)^exponent}，封顶 {@code maxMultiplier}。
     *
     * <p>这一项不能省：原版玩家到 1000 级需要约 400 万点经验，僵尸固定 5 点的话
     * 要击杀近百万只，长周期直接变成「不可能」。按默认参数，1000 级怪单只约 1100 点经验。</p>
     */
    public static double levelXpGain(int mobLevel) {
        if (mobLevel <= 0) {
            return 1.0;
        }
        double divisor = Math.max(1.0, LevelScaleConfig.XP_LEVEL_DIVISOR.get());
        double gain = 1.0 + Math.pow(mobLevel / divisor, LevelScaleConfig.XP_LEVEL_EXPONENT.get());
        return Math.min(gain, LevelScaleConfig.XP_MAX_MULTIPLIER.get());
    }

    /**
     * 等级差倍率 {@code f(d)}，{@code d = 怪物等级 - 玩家等级}。
     *
     * <ul>
     *     <li>{@code d ≥ 0}：{@code (1 + d / gapDivisor)^exponent}，封顶 {@code maxGapMultiplier}。
     *         指数 2.5 让「差值越大越值钱」有明显的加速：低 50 级约 2.8 倍、100 级 5.7 倍、
     *         200 级 15.6 倍、300 级 32 倍 —— 打明显打不过的怪，经验才对得起风险。</li>
     *     <li>{@code d < 0}：{@code rate^(|d| / decaySpan)}，指数衰减；差距到 {@code zeroGap}
     *         级及以上直接归零 —— 这是「杀比自己低的基本不获得经验」的硬边界，
     *         也是防止玩家待在低级区挂机刷经验的主要手段。</li>
     * </ul>
     */
    public static double gapMultiplier(int gap) {
        if (gap >= 0) {
            double q = 1.0 + gap / Math.max(1.0, LevelScaleConfig.XP_GAP_DIVISOR.get());
            return Math.min(Math.pow(q, LevelScaleConfig.XP_GAP_EXPONENT.get()),
                    LevelScaleConfig.XP_MAX_GAP_MULTIPLIER.get());
        }
        int below = -gap;
        if (below >= LevelScaleConfig.XP_ZERO_GAP.get()) {
            return 0.0;
        }
        double span = Math.max(1.0, LevelScaleConfig.XP_DECAY_SPAN.get());
        double rate = Math.min(1.0, Math.max(0.0, LevelScaleConfig.XP_DECAY_RATE.get()));
        return Math.pow(rate, below / span);
    }

    private ScaleCurves() {
    }
}
