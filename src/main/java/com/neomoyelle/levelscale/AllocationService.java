package com.neomoyelle.levelscale;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

/**
 * 加点的<b>唯一权威实现</b>：命令树与升级界面共用这一份逻辑。
 *
 * <p>命令（{@link LevelScaleCommand}）和界面网络包（{@link AllocNetwork}）都不再自己算边界，
 * 一律调 {@link #apply}，所以「命令行能做的」和「界面能做的」永远完全一致，
 * 也不会出现客户端改包就能越权加点的情况 —— 界面只是视图，所有夹取都在这里。</p>
 *
 * <h2>两种加点表</h2>
 *
 * <ul>
 *     <li><b>正式加点</b>（{@code LevelScaleAlloc}）：立刻生效，受「剩余点数」与单线上限双重封顶；</li>
 *     <li><b>预分配</b>（{@code LevelScalePreAlloc}）：只登记「以后想投的点」，不生效；
 *         等级涨上来由 {@link AllocationHandler#absorbPending} 按属性顺序轮流补进正式表。</li>
 * </ul>
 *
 * <p>界面不再提供「模式切换」，而是用两个智能动作（{@link #ACTION_ADD_SMART} /
 * {@link #ACTION_REMOVE_SMART}）：<b>点数没用完就进正式表，用完了自动转预分配</b>；
 * 退点则先退预分配（预分配不退掉的话，退正式点会被 {@code absorbPending} 立刻补回来）。</p>
 */
public final class AllocationService {

    /** 单次请求允许的最大点数，防改包塞一个 {@code Integer.MAX_VALUE}。 */
    public static final int MAX_AMOUNT = 100_000;

    /** 加点（自动封顶到剩余点数与单线上限）。 */
    public static final int ACTION_ADD = 0;

    /** 退点（最低退到 0，退回的点回点数池）。 */
    public static final int ACTION_REMOVE = 1;

    /** 直接设成某个值（不能超过「已投 + 剩余」这条硬线）。 */
    public static final int ACTION_SET = 2;

    /** 洗点：正式表与预分配表一起清空。 */
    public static final int ACTION_RESET = 3;

    /**
     * 智能加点（界面用）：先加正式表，正式表一点都吃不下时才转预分配。
     *
     * <p>「吃不下」= 剩余点数为 0，或这条线已顶到单线上限。
     * 这样就实现了「所有点数都用完时自动变成预分配」，界面上不需要再手选模式。</p>
     */
    public static final int ACTION_ADD_SMART = 5;

    /**
     * 智能退点（界面用）：该线有预分配就先退预分配，否则退正式加点。
     *
     * <p>顺序不能反：预分配还挂着的时候去退正式点，剩余点数一空出来
     * {@link AllocationHandler#absorbPending} 下一 tick 就把它补回去，表现为「点了没反应」。</p>
     */
    public static final int ACTION_REMOVE_SMART = 6;

    // ------------------------------------------------------------------
    // 修改
    // ------------------------------------------------------------------

    /**
     * 执行一次加点修改。
     *
     * @param player  目标玩家（永远是服务端实体）
     * @param line    {@link ScaleAttributes#PLAYER} 的下标，越界直接忽略
     * @param action  {@link #ACTION_ADD} / {@link #ACTION_REMOVE} / {@link #ACTION_SET} /
     *                {@link #ACTION_RESET} / {@link #ACTION_ADD_SMART} / {@link #ACTION_REMOVE_SMART}
     * @param amount  点数（RESET 时忽略）
     * @param pending true = 强制改预分配表，false = 强制改正式加点表（智能动作不看这个标志）
     * @return {@code [变化量, 该线点数, 剩余/预分配合计]}，语义与命令里的返回值一致
     */
    public static int[] apply(ServerPlayer player, int line, int action, int amount, boolean pending) {
        if (action == ACTION_RESET) {
            AllocationHandler.clear(player);
            return new int[]{0, 0, 0};
        }
        if (line < 0 || line >= ScaleAttributes.PLAYER.size()) {
            return new int[]{0, 0, AllocationHandler.remaining(player)};
        }
        ScaleAttributes.PlayerAttr spec = ScaleAttributes.PLAYER.get(line);
        int value = clamp(amount, 0, MAX_AMOUNT);

        if (action == ACTION_ADD_SMART) {
            int[] allocatedTry = applyAllocated(player, spec, ACTION_ADD, value);
            if (allocatedTry[0] != 0) {
                return allocatedTry;
            }
            return applyPending(player, spec, ACTION_ADD, value);
        }
        if (action == ACTION_REMOVE_SMART) {
            if (AllocationHandler.prePointsIn(player, spec.key()) > 0) {
                return applyPending(player, spec, ACTION_REMOVE, value);
            }
            return applyAllocated(player, spec, ACTION_REMOVE, value);
        }
        return pending ? applyPending(player, spec, action, value)
                : applyAllocated(player, spec, action, value);
    }

    /**
     * 正式加点。
     *
     * <p>三条模式共用同一套边界：单线不超过 {@code playerMaxPointsPerAttribute}；
     * 全部线合计不超过点数池（{@code set} 也只能设到「当前已投 + 剩余」）；
     * {@code remove} 不受点数池限制，是在腾出点数。</p>
     *
     * @return {@code [变化量, 修改后该线点数, 修改后剩余点数]}
     */
    private static int[] applyAllocated(ServerPlayer player, ScaleAttributes.PlayerAttr spec,
                                        int action, int amount) {
        CompoundTag alloc = AllocationHandler.allocTag(player);
        int current = alloc.getInt(spec.key());
        int remaining = AllocationHandler.remaining(player);
        int perAttrCap = ScaleAttributes.maxPoints(spec);

        int target;
        if (action == ACTION_ADD) {
            if (remaining <= 0) {
                return new int[]{0, current, remaining};
            }
            target = clamp(current + Math.min(amount, remaining), 0, perAttrCap);
        } else if (action == ACTION_REMOVE) {
            target = clamp(current - amount, 0, perAttrCap);
        } else if (action == ACTION_SET) {
            int hardLimit = Math.max(0, Math.min(perAttrCap, current + remaining));
            target = clamp(amount, 0, hardLimit);
        } else {
            target = current;
        }

        int delta = target - current;
        if (delta != 0) {
            alloc.putInt(spec.key(), target);
            AllocationHandler.rebalance(player);
        }
        return new int[]{delta, target, AllocationHandler.remaining(player)};
    }

    /**
     * 预分配。
     *
     * <p>{@code add} 不看剩余点数，只看「单线已投 + 预分配 ≤ 单线上限」和
     * 「全部线已投 + 预分配 ≤ 点数池上限」；改完立刻跑一次
     * {@link AllocationHandler#rebalance}，此刻正好有空余的话这笔预分配当场就转正。</p>
     *
     * @return {@code [变化量, 该线预分配点数, 预分配合计]}
     */
    private static int[] applyPending(ServerPlayer player, ScaleAttributes.PlayerAttr spec,
                                      int action, int amount) {
        CompoundTag pre = AllocationHandler.preTag(player);
        int pending = pre.getInt(spec.key());
        int applied = AllocationHandler.pointsIn(player, spec.key());
        int perAttrCap = ScaleAttributes.maxPoints(spec);

        // 这条线「正式 + 预分配」还能到多少
        int lineCap = Math.max(0, perAttrCap - applied);
        // 全部线「正式 + 预分配」不能超过点数池上限
        int totalIntended = AllocationHandler.allocated(player) + AllocationHandler.preAllocated(player);
        int globalRoom = Math.max(0, LevelScaleConfig.MAX_TOTAL_POINTS.get() - totalIntended);

        int target;
        if (action == ACTION_ADD) {
            int room = Math.max(0, Math.min(lineCap, pending + globalRoom) - pending);
            target = clamp(pending + Math.min(amount, room), 0, lineCap);
        } else if (action == ACTION_REMOVE) {
            target = clamp(pending - amount, 0, lineCap);
        } else if (action == ACTION_SET) {
            target = clamp(amount, 0, Math.min(lineCap, pending + globalRoom));
        } else {
            target = pending;
        }

        int delta = target - pending;
        if (delta != 0) {
            pre.putInt(spec.key(), target);
            AllocationHandler.rebalance(player);
        }
        return new int[]{delta, AllocationHandler.prePointsIn(player, spec.key()),
                AllocationHandler.preAllocated(player)};
    }

    // ------------------------------------------------------------------
    // 快照（界面要显示的全部数字，服务端算好再发）
    // ------------------------------------------------------------------

    /**
     * 界面快照。
     *
     * <p>为什么连「每点增益」「当前累计」「档位系数」都做成字符串：{@link ScaleCurves#tieredAmount}
     * 与 {@link ScaleAttributes#perPoint} 都读 {@code levelscale-common.toml}，而 common 配置
     * <b>不会同步到客户端</b>。客户端自己算一定会和服务端不一致，所以这里算完直接发字符串，
     * 客户端只负责画。</p>
     *
     * <p>{@code perPoint} 给的是<b>下一点</b>的实际增益（{@code 每点基础 × 当前档位系数}），
     * 所以投着投着跨档时这个数字会跟着变大。</p>
     *
     * <p>档位信息只发<b>数据</b>（第几档、系数、每档步长、是否开启），不发拼好的句子：
     * 服务端的语言环境和客户端不一定一样，翻译必须交给客户端用
     * {@code Component.translatable} 做，否则英文客户端会看到中文档位说明。</p>
     */
    public record State(int level, int pool, int used, int remaining, int pending,
                        int tierStep, boolean tierEnabled,
                        List<String> keys, List<Integer> alloc, List<Integer> pre,
                        List<String> effect, List<String> perPoint, List<Integer> lineCap,
                        List<Integer> tier, List<String> tierMult) {
    }

    /** 生成一份界面快照。 */
    public static State snapshot(ServerPlayer player) {
        CompoundTag alloc = AllocationHandler.allocTag(player);
        CompoundTag pre = AllocationHandler.preTag(player);

        boolean tierEnabled = LevelScaleConfig.TIER_ENABLED.get();
        int step = Math.max(1, LevelScaleConfig.TIER_STEP.get());

        int used = 0;
        int pendingTotal = 0;
        List<String> keys = new ArrayList<>();
        List<Integer> allocList = new ArrayList<>();
        List<Integer> preList = new ArrayList<>();
        List<String> effect = new ArrayList<>();
        List<String> perPoint = new ArrayList<>();
        List<Integer> lineCap = new ArrayList<>();
        List<Integer> tierList = new ArrayList<>();
        List<String> tierMult = new ArrayList<>();

        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            int points = alloc.getInt(spec.key());
            int pending = pre.getInt(spec.key());
            used += points;
            pendingTotal += pending;

            double base = ScaleAttributes.perPoint(spec);
            int tier = tierEnabled ? ScaleCurves.tierIndex(points) : 0;
            double multiplier = tierEnabled ? ScaleCurves.tierMultiplier(tier) : 1.0;

            keys.add(spec.key());
            allocList.add(points);
            preList.add(pending);
            effect.add(format(spec, ScaleCurves.tieredAmount(base, points)));
            // 下一点能加多少：跨档后会变大
            perPoint.add(format(spec, base * multiplier));
            lineCap.add(ScaleAttributes.maxPoints(spec));
            tierList.add(tier);
            tierMult.add(plain(multiplier));
        }

        int pool = AllocationHandler.totalPoints(player.experienceLevel);
        return new State(player.experienceLevel, pool, used, pool - used, pendingTotal,
                step, tierEnabled, keys, allocList, preList, effect, perPoint, lineCap,
                tierList, tierMult);
    }

    // ------------------------------------------------------------------
    // 数字格式化（命令与界面共用，避免两处显示不一致）
    // ------------------------------------------------------------------

    /**
     * 把每点收益 / 累计收益格式化成给人看的样子。
     *
     * <p>倍率类换算成百分比（{@code 0.00096 → 0.096%}），数值类直接给小数；
     * 不用 {@code Double.toString}，否则 0.00096 会变成 {@code 9.6E-4} 这种科学计数法。</p>
     */
    public static String format(ScaleAttributes.PlayerAttr spec, double value) {
        String number = plain(value * (spec.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL ? 100.0 : 1.0));
        return spec.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL ? number + "%" : number;
    }

    /** 去掉尾部 0 的普通小数，最多六位，绝不出科学计数法。 */
    public static String plain(double value) {
        return BigDecimal.valueOf(Math.round(value * 1_000_000.0) / 1_000_000.0)
                .stripTrailingZeros()
                .toPlainString();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private AllocationService() {
    }
}
