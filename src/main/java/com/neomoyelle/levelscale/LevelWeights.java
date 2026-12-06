package com.neomoyelle.levelscale;

/**
 * 权重入口：决定「这一堆点数往哪几项属性上分」。
 *
 * <p>点数制之后随机只剩两处，都收在这里，避免散落到 {@link MobScaling}：</p>
 *
 * <ol>
 *     <li><b>分配权重</b>（{@link #attributeWeight}）：权重 = 表中基础权重 + 每级增量 × 等级，
 *         每级增量优先取单项覆盖值，没写就用全局 {@code defaultWeightPerLevel}。
 *         等级越高，各项权重都变大但基础权重不同，所以「偏向」保持不变、只是相对差异被稀释。</li>
 *     <li><b>点位抖动</b>（{@link #jitter}）：同一份额允许上下浮动，
 *         让同等级的两只怪不会数值完全一致。封顶在 {@code mobCurveJitter} 以内。</li>
 * </ol>
 */
public final class LevelWeights {

    /** 某属性在给定等级下的分配权重。 */
    public static double attributeWeight(ScaleAttributes.MobAttr spec, int level) {
        double perLevel = spec.weightPerLevel() != null
                ? spec.weightPerLevel()
                : LevelScaleConfig.DEFAULT_WEIGHT_PER_LEVEL.get();
        return Math.max(0.0, spec.weight() + perLevel * level);
    }

    /**
     * 点位抖动系数：{@code 1 + jitter × (2u - 1)}。
     *
     * <p>{@code jitter = 0} 时恒为 1（完全按权重均分）；0.15 表示每项实际拿到的点数
     * 在份额的 ±15% 内浮动。</p>
     */
    public static double jitter(double jitter, net.minecraft.util.RandomSource random) {
        if (jitter <= 0.0) {
            return 1.0;
        }
        return 1.0 + jitter * (random.nextDouble() * 2.0 - 1.0);
    }

    private LevelWeights() {
    }
}
