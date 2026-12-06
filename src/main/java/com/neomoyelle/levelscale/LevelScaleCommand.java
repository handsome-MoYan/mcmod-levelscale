package com.neomoyelle.levelscale;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 命令树：{@code /levelscale}。
 *
 * <pre>
 * /levelscale alloc [targets] add    &lt;attribute&gt; &lt;points&gt;
 * /levelscale alloc [targets] remove &lt;attribute&gt; &lt;points&gt;
 * /levelscale alloc [targets] set    &lt;attribute&gt; &lt;points&gt;
 * /levelscale alloc [targets] reset
 * /levelscale info [targets]
 * /levelscale mob
 * /levelscale difficulty [easy|normal|hard]
 * </pre>
 *
 * <p><b>玩家参数</b>：不填就是自己；填了（{@code /levelscale alloc Steve add ...}）就需要管理员权限
 * （权限等级 2）。解析出来的目标里如果只有自己，同样放行 —— 这样 {@code @s} 不会被卡。</p>
 *
 * <p><b>三种修改方式</b>：</p>
 * <ul>
 *     <li>{@code add} —— 加点，受「剩余点数」与「单条线上限」双重封顶；</li>
 *     <li>{@code remove} —— 退点，最低退到 0，退回的点进回点数池（可再分配）；</li>
 *     <li>{@code set} —— 直接设成某个值，同样不能超过「剩余点数 + 当前已投」这条硬线。</li>
 * </ul>
 *
 * <p><b>难度</b>：只影响之后新生成的生物，改的是精英怪概率与精英等级上限，存档级设置。</p>
 *
 * <p>属性名用短名（{@code max_health}、{@code attack_damage} …），带 tab 补全，
 * 只允许 {@link ScaleAttributes#PLAYER} 里的白名单项。所有校验都在服务端做。</p>
 */
public final class LevelScaleCommand {

    /** 档位系数配置的最高档下标（{@code TIER_5} 起沿用同一系数）。 */
    private static final int TIER_MAX_STAGE = 4;

    private static final SimpleCommandExceptionType NO_POINTS =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.no_points"));
    private static final SimpleCommandExceptionType UNKNOWN_ATTR =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.unknown_attribute"));
    private static final SimpleCommandExceptionType ATTR_CAP =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.attribute_cap"));
    private static final SimpleCommandExceptionType NO_PERMISSION =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.no_permission"));
    private static final SimpleCommandExceptionType UNKNOWN_DIFFICULTY =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.unknown_difficulty"));
    private static final SimpleCommandExceptionType NO_MAID =
            new SimpleCommandExceptionType(Component.translatable("levelscale.command.maid.none"));

    /** 加点操作的三种模式。 */
    private enum Mode {
        ADD,
        REMOVE,
        SET
    }
    public static void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> alloc = Commands.literal("alloc");
        attachAllocOps(alloc);

        event.getDispatcher().register(Commands.literal("levelscale")
                .then(alloc)
                .then(Commands.literal("info")
                        .executes(context -> info(context, false))
                        .then(targetsNode()
                                .executes(context -> info(context, true))))
                .then(Commands.literal("mob").executes(LevelScaleCommand::mob))
                .then(maidNode())
                .then(difficultyNode()));
    }

    /**
     * 往 {@code alloc} 下面挂四个子命令。
     *
     * <p><b>玩家参数放在最后</b>：{@code add/remove/set <attribute> <points> [players]}、
     * {@code reset [players]}。这样 {@code players} 只可能出现在句子末尾，
     * 不会和 {@code add / remove / set / reset} 这些关键字抢同一个位置。</p>
     */
    private static void attachAllocOps(
            com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> parent) {
        parent.then(Commands.literal("add")
                .then(attributeNode(Mode.ADD, IntegerArgumentType.integer(1, 999))));
        parent.then(Commands.literal("remove")
                .then(attributeNode(Mode.REMOVE, IntegerArgumentType.integer(1, 999))));
        parent.then(Commands.literal("set")
                .then(attributeNode(Mode.SET, IntegerArgumentType.integer(0, 999))));
        // 预分配：可以超出当前剩余点数，只是先排队不生效
        parent.then(Commands.literal("pre")
                .then(Commands.literal("add")
                        .then(attributeNode(Mode.ADD, IntegerArgumentType.integer(1, 999), true)))
                .then(Commands.literal("remove")
                        .then(attributeNode(Mode.REMOVE, IntegerArgumentType.integer(1, 999), true)))
                .then(Commands.literal("set")
                        .then(attributeNode(Mode.SET, IntegerArgumentType.integer(0, 999), true))));
        parent.then(Commands.literal("reset")
                .executes(context -> reset(context, false))
                .then(targetsNode()
                        .executes(context -> reset(context, true))));
    }

    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> attributeNode(
            Mode mode, IntegerArgumentType range) {
        return attributeNode(mode, range, false);
    }

    /**
     * {@code <attribute> <points> [players]} 这一段。
     *
     * <p>不填玩家就是在自己身上执行；填了走权限校验（只选到自己时放行）。
     * {@code pre = true} 时这笔点记进预分配表（可以超过当前剩余点数），否则就是普通加点。</p>
     */
    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> attributeNode(
            Mode mode, IntegerArgumentType range, boolean pre) {
        return Commands.argument("attribute", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(attributeKeys(), builder))
                .then(Commands.argument("points", range)
                        .executes(context -> allocate(context, false, mode, pre))
                        .then(targetsNode()
                                .executes(context -> allocate(context, true, mode, pre))));
    }

    /**
     * 末尾的玩家选择参数（{@code @s} / 玩家名 / 选择器）。
     *
     * <p>这里不能加 {@code .requires(source.hasPermission(2))}：那会让非管理员连 {@code @s}
     * 都解析不了、也没有补全。权限判断放在执行期（{@link #ensureOthersAllowed}），
     * 只选择自己时放行。</p>
     */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, ?> targetsNode() {
        return Commands.argument("targets", EntityArgument.players());
    }

    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> difficultyNode() {
        return Commands.literal("difficulty")
                // 不带玩家：只看 / 只改自己的
                .executes(context -> showDifficulty(context, false))
                .then(Commands.literal("set")
                        .then(presetNode()))
                // 带玩家（放在最后）：查看别人的难度，需要权限
                .then(targetsNode()
                        .executes(context -> showDifficulty(context, true)));
    }

    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> presetNode() {
        return Commands.argument("preset", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(Difficulty.names(), builder))
                .executes(context -> setDifficulty(context, false))
                .then(targetsNode()
                        .executes(context -> setDifficulty(context, true)));
    }

    private static List<String> attributeKeys() {
        List<String> keys = new ArrayList<>(ScaleAttributes.PLAYER.size());
        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            keys.add(spec.key());
        }
        return keys;
    }

    // ------------------------------------------------------------------
    // 目标解析与权限
    // ------------------------------------------------------------------

    /** 本次命令要作用到哪些玩家：带了 {@code targets} 就解析，否则就是自己。 */
    private static List<ServerPlayer> targets(CommandContext<CommandSourceStack> context, boolean scoped)
            throws CommandSyntaxException {
        if (scoped) {
            ensureOthersAllowed(context.getSource(), EntityArgument.getPlayers(context, "targets"));
            return new ArrayList<>(EntityArgument.getPlayers(context, "targets"));
        }
        return List.of(context.getSource().getPlayerOrException());
    }

    /**
     * 目标里出现「别人」时要求管理员权限（等级 2）。
     *
     * <p>只选到自己（例如 {@code @s}）不算「指定他人」，照常放行，
     * 否则非管理员的顺手 {@code @s} 会被无谓地拦掉。命令方块 / 控制台没有玩家身份，
     * 一律按需要权限处理。</p>
     */
    private static void ensureOthersAllowed(CommandSourceStack source, Collection<ServerPlayer> targets)
            throws CommandSyntaxException {
        ServerPlayer self = source.getPlayer();
        boolean onlySelf = self != null
                && targets.size() == 1
                && targets.iterator().next().getUUID().equals(self.getUUID());
        if (!onlySelf && !source.hasPermission(2)) {
            throw NO_PERMISSION.create();
        }
    }

    // ------------------------------------------------------------------
    // /levelscale alloc [pre] add|remove|set <attribute> <points> [targets]
    // ------------------------------------------------------------------

    private static int allocate(CommandContext<CommandSourceStack> context, boolean scoped, Mode mode,
                                boolean pre) throws CommandSyntaxException {
        List<ServerPlayer> players = targets(context, scoped);
        String key = StringArgumentType.getString(context, "attribute");
        int amount = IntegerArgumentType.getInteger(context, "points");

        ScaleAttributes.PlayerAttr spec = ScaleAttributes.find(key).orElseThrow(UNKNOWN_ATTR::create);

        int changedTotal = 0;
        // 单人时保留「详细回执」，多人时给一条汇总，避免刷满聊天框
        ServerPlayer single = players.size() == 1 ? players.get(0) : null;
        int[] singleResult = new int[3];
        for (ServerPlayer player : players) {
            int[] result = pre ? applyOnePre(player, spec, mode, amount) : applyOne(player, spec, mode, amount);
            changedTotal += Math.abs(result[0]);
            if (single != null) {
                singleResult = result;
            }
        }

        if (single != null) {
            reportSingle(context, single, spec, mode, pre, singleResult);
        } else {
            final int count = players.size();
            final int applied = changedTotal;
            Component name = attrName(spec);
            if (pre) {
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.pre.multi", count, name, applied), false);
            } else {
                switch (mode) {
                    case ADD -> context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.alloc.multi.add", count, name, applied), false);
                    case REMOVE -> context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.alloc.multi.remove", count, name, applied), false);
                    case SET -> context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.alloc.multi.set", count, name, amount), false);
                }
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    /**
     * 对单个玩家执行一次<b>普通加点</b>修改，返回 {@code [变化量, 修改后该线点数, 修改后剩余点数]}。
     *
     * <p>三条模式共用同一套边界：</p>
     * <ul>
     *     <li>单条线不得超过 {@link ScaleAttributes#maxPoints}；</li>
     *     <li>所有线合计不得超过点数池 —— {@code set} 也只能设到「当前已投 + 剩余」为止；</li>
     *     <li>{@code remove} 不受点数池限制（是在腾出点数），最低到 0。</li>
     * </ul>
     *
     * <p>普通加点<b>不能</b>超出剩余点数；想「先占位」得走 {@code alloc pre ...}。</p>
     */
    private static int[] applyOne(ServerPlayer player, ScaleAttributes.PlayerAttr spec, Mode mode, int amount) {
        // 真正的边界校验在 AllocationService（界面网络包走的是同一份），这里只做下标转换
        return AllocationService.apply(player, ScaleAttributes.PLAYER.indexOf(spec), mode.ordinal(), amount, false);
    }

    /**
     * 对单个玩家执行一次<b>预分配</b>修改。
     *
     * <p>预分配表记的是「以后想投的点」，所以：</p>
     * <ul>
     *     <li>{@code add} 不看剩余点数，只看「单线已投 + 预分配 ≤ 单线上限」和
     *         「全部线已投 + 预分配 ≤ 点数池上限」；</li>
     *     <li>改完立刻跑一次 {@link AllocationHandler#rebalance}：如果此刻正好有点数空余，
     *         这笔预分配当场就变成正式加点（和「升级后自动补入」是同一条路径）。</li>
     * </ul>
     *
     * @return {@code [变化量, 该线预分配点数, 预分配合计]}
     */
    private static int[] applyOnePre(ServerPlayer player, ScaleAttributes.PlayerAttr spec, Mode mode, int amount) {
        return AllocationService.apply(player, ScaleAttributes.PLAYER.indexOf(spec), mode.ordinal(), amount, true);
    }

    private static void reportSingle(CommandContext<CommandSourceStack> context, ServerPlayer player,
                                     ScaleAttributes.PlayerAttr spec, Mode mode, boolean pre, int[] result) {
        int delta = result[0];
        int total = result[1];
        int left = result[2];
        Component name = attrName(spec);

        if (pre) {
            // 预分配口径：[变化量, 该线预分配, 预分配合计]；顺手把「已用 / 剩余」也报出来
            switch (mode) {
                case ADD -> {
                    if (delta == 0) {
                        context.getSource().sendSuccess(() -> Component.translatable(
                                "levelscale.command.pre.nothing", name), false);
                        return;
                    }
                    int added = delta;
                    int stillPending = total;
                    int allPending = left;
                    int used = AllocationHandler.allocated(player);
                    int free = AllocationHandler.totalPoints(player.experienceLevel) - used;
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.pre.add.done", name, added, stillPending, allPending, used, free), false);
                }
                case REMOVE -> {
                    if (delta == 0) {
                        context.getSource().sendSuccess(() -> Component.translatable(
                                "levelscale.command.pre.remove.nothing", name), false);
                        return;
                    }
                    int removed = -delta;
                    int stillPending = total;
                    int allPending = left;
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.pre.remove.done", name, removed, stillPending, allPending), false);
                }
                case SET -> {
                    int stillPending = total;
                    int allPending = left;
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.pre.set.done", name, stillPending, allPending), false);
                }
            }
            return;
        }

        String stageText = roman(stageOf(total) + 1) + " ×" + plain(ScaleCurves.tierMultiplier(stageOf(total)));
        String gained = format(spec, ScaleCurves.tieredAmount(ScaleAttributes.perPoint(spec), total));

        switch (mode) {
            case ADD -> {
                if (delta == 0) {
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.alloc.nothing", name), false);
                    return;
                }
                int applied = delta;
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.alloc.done", name, applied, total, left, stageText, gained), false);
            }
            case REMOVE -> {
                if (delta == 0) {
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "levelscale.command.alloc.remove.nothing", name), false);
                    return;
                }
                int removed = -delta;
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.alloc.remove.done", name, removed, total, left), false);
            }
            case SET -> context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.alloc.set.done", name, total, left, stageText, gained), false);
        }
    }

    // ------------------------------------------------------------------
    // /levelscale alloc [targets] reset
    // ------------------------------------------------------------------

    private static int reset(CommandContext<CommandSourceStack> context, boolean scoped)
            throws CommandSyntaxException {
        List<ServerPlayer> players = targets(context, scoped);
        int refunded = 0;
        for (ServerPlayer player : players) {
            refunded += AllocationHandler.allocated(player);
            AllocationHandler.clear(player);
        }

        if (players.size() == 1) {
            ServerPlayer player = players.get(0);
            int pool = AllocationHandler.totalPoints(player.experienceLevel);
            final int refundedAmount = refunded;
            context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.reset.done", refundedAmount, pool, pool), false);
        } else {
            final int count = players.size();
            final int total = refunded;
            context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.reset.multi", count, total), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    // ------------------------------------------------------------------
    // /levelscale info [targets]
    // ------------------------------------------------------------------

    private static int info(CommandContext<CommandSourceStack> context, boolean scoped)
            throws CommandSyntaxException {
        List<ServerPlayer> players = targets(context, scoped);
        for (ServerPlayer player : players) {
            if (players.size() > 1) {
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.info.target", player.getDisplayName()), false);
            }
            infoFor(context.getSource(), player);
        }
        return Command.SINGLE_SUCCESS;
    }

    /** 单个玩家的完整明细：点数池 → 阶段/档位 → 每条线（含预分配与预计值）→ 实际面板 → 降级提示。 */
    private static void infoFor(CommandSourceStack source, ServerPlayer player) {
        int level = player.experienceLevel;
        int total = AllocationHandler.totalPoints(level);
        int used = AllocationHandler.allocated(player);
        int pending = AllocationHandler.preAllocated(player);
        int free = total - used;

        source.sendSuccess(() -> Component.translatable(
                "levelscale.command.info.header", level, total, used, pending, free), false);

        // ---- 阶段提示：分「曲线阶段」（按等级占比）+「点数档位」（按已投点数触发的收益系数）----
        int step = Math.max(1, LevelScaleConfig.TIER_STEP.get());
        int stage = stageOf(used);
        int inStage = used - stage * step;
        Component phaseName = phaseName(level);
        String multiplier = "×" + plain(ScaleCurves.tierMultiplier(stage));
        source.sendSuccess(() -> Component.translatable(
                "levelscale.command.info.phase", phaseName, roman(stage + 1), multiplier, inStage, step), false);

        if (stage >= TIER_MAX_STAGE) {
            source.sendSuccess(() -> Component.translatable(
                    "levelscale.command.info.next.max", multiplier), false);
        } else {
            int toNext = step - inStage;
            String nextStage = roman(stage + 2);
            String nextMultiplier = "×" + plain(ScaleCurves.tierMultiplier(stage + 1));
            source.sendSuccess(() -> Component.translatable(
                    "levelscale.command.info.next", toNext, nextStage, nextMultiplier), false);
        }

        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            int points = AllocationHandler.pointsIn(player, spec.key());
            int prePoints = AllocationHandler.prePointsIn(player, spec.key());
            if (points > 0) {
                Component name = attrName(spec);
                String per = format(spec, ScaleAttributes.perPoint(spec));
                // 累计值必须走档位分段积分，不能用「每点 × 点数」，否则 2 档以后会低估
                String now = format(spec, ScaleCurves.tieredAmount(ScaleAttributes.perPoint(spec), points));
                String stageText = roman(stageOf(points) + 1) + " ×"
                        + plain(ScaleCurves.tierMultiplier(stageOf(points)));
                source.sendSuccess(() -> Component.translatable(
                        "levelscale.command.info.line", name, points, stageText, per, now), false);
            }
            if (prePoints > 0) {
                Component name = attrName(spec);
                // 预计值 = 正式 + 预分配全部生效后的累计
                String predicted = format(spec,
                        ScaleCurves.tieredAmount(ScaleAttributes.perPoint(spec), points + prePoints));
                source.sendSuccess(() -> Component.translatable(
                        "levelscale.command.info.line.pre", name, prePoints, predicted), false);
            }
        }

        // ---- 预分配总览：还差多少等级才能全部落地 ----
        if (pending > 0) {
            int intended = used + pending;
            int perLevels = Math.max(1, LevelScaleConfig.POINTS_PER_LEVELS.get());
            int poolCap = LevelScaleConfig.MAX_TOTAL_POINTS.get();
            if (intended > poolCap) {
                source.sendSuccess(() -> Component.translatable(
                        "levelscale.command.info.pre.overflow", pending, intended, poolCap), false);
            } else {
                int neededLevel = intended * perLevels;
                source.sendSuccess(() -> Component.translatable(
                        "levelscale.command.info.pre.summary", pending, neededLevel, level), false);
            }
        }

        // ---- 实际面板（已经算好的结果，省得自己按 F3 / 开物品栏核对）----
        AttributeInstance healthAttr = player.getAttribute(Attributes.MAX_HEALTH);
        AttributeInstance attackAttr = player.getAttribute(Attributes.ATTACK_DAMAGE);
        AttributeInstance armorAttr = player.getAttribute(Attributes.ARMOR);
        double maxHealth = healthAttr == null ? 20.0 : healthAttr.getValue();
        double attack = attackAttr == null ? 1.0 : attackAttr.getValue();
        double armor = armorAttr == null ? 0.0 : armorAttr.getValue();
        // 原版减伤公式是 armor/25，本模组把有效甲上限抬到 0.95 对应 23.75 点
        double reduction = Math.min(armor / 25.0, LevelScaleConfig.ARMOR_REDUCTION_CAP.get());
        String healthText = plain(maxHealth);
        String attackText = plain(attack);
        String armorText = plain(armor);
        String reductionText = plain(reduction * 100.0);
        String currentHealth = plain((double) (int) (player.getHealth() * 10.0) / 10.0);
        source.sendSuccess(() -> Component.translatable(
                "levelscale.command.info.panel", currentHealth, healthText, attackText, armorText, reductionText),
                false);

        // 治疗两条线的实际倍率（不投点就是 1，和原版一致）
        String healRateText = plain(PlayerAttributes.healRate(player));
        String healMultiText = plain(PlayerAttributes.healMultiplier(player));
        source.sendSuccess(() -> Component.translatable(
                "levelscale.command.info.heal", healRateText, healMultiText), false);

        // 饱和倍率：1.0 = 原版（每 4 点消耗扣 1 格饱和度）
        String saturationText = plain(PlayerAttributes.saturationMultiplier(player));
        source.sendSuccess(() -> Component.translatable(
                "levelscale.command.info.saturation", saturationText), false);

        // 降级后已投点数可能大于点数池，这里点一下，避免「剩余」负数看着莫名其妙
        if (free < 0) {
            source.sendSuccess(() -> Component.translatable(
                    "levelscale.command.info.overdrawn", used, total, -free), false);
        }
    }

    /** 已投点数所在的档位（从 0 起）。正好整数档时归到上一档，表示「这一档已经点数吃满」。 */
    private static int stageOf(int points) {
        if (points <= 0) {
            return 0;
        }
        return Math.min(TIER_MAX_STAGE, (points - 1) / Math.max(1, LevelScaleConfig.TIER_STEP.get()));
    }

    /** 曲线阶段：按当前等级占满配等级的比例粗分前 / 中 / 后期，纯提示用。 */
    private static Component phaseName(int level) {
        double ratio = (double) level / Math.max(1, LevelScaleConfig.MAX_TOTAL_POINTS.get());
        String key = ratio < 0.30 ? "levelscale.command.phase.early"
                : ratio < 0.70 ? "levelscale.command.phase.mid"
                : "levelscale.command.phase.late";
        return Component.translatable(key);
    }

    /** 1 起算的档位号 → 罗马数字（最高档封口，不会出现 VI 之后的花样）。 */
    private static String roman(int value) {
        return switch (value) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> "V";
        };
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /** 属性短名 → 本地化显示名（{@code levelscale.attr.<key>}）。 */
    private static Component attrName(ScaleAttributes.PlayerAttr spec) {
        return Component.translatable("levelscale.attr." + spec.key());
    }

    /**
     * 把每点收益 / 累计收益格式化成给人看的样子。
     *
     * <p>倍率类换算成百分比（{@code 0.00096 → 0.096%}），数值类直接给小数；
     * 不用 {@code Double.toString}，否则 0.00096 会变成 {@code 9.6E-4} 这种科学计数法。</p>
     */
    private static String format(ScaleAttributes.PlayerAttr spec, double value) {
        return AllocationService.format(spec, value);
    }

    /** 去掉尾部 0 的普通小数，最多六位，绝不出科学计数法。 */
    private static String plain(double value) {
        return AllocationService.plain(value);
    }

    // ------------------------------------------------------------------
    // /levelscale mob
    // ------------------------------------------------------------------

    private static int mob(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        int level = ScalingBuffer.referenceLevel(player);
        double raw = ScalingBuffer.rawLevel(player);
        double budget = MobScaling.mobPointBudget(level);
        context.getSource().sendSuccess(() -> Component.translatable(
                "levelscale.command.mob.line",
                LevelScaleConfig.REFERENCE_MODE.get().name(),
                player.experienceLevel, raw, level, budget,
                LevelScaleConfig.MOB_ELITE_LABEL_OFFSET.get(),
                LevelScaleConfig.NAMEPLATE_RED_THRESHOLD.get()), false);

        // 经验预估：同等级一只怪、以及高 50 级一只怪各自的经验倍率（含等级差加权）,
        // 直接对照就能判断「还要刷多少」。
        String sameXp = plain(ScaleCurves.levelXpGain(level) * ScaleCurves.gapMultiplier(0));
        String aboveXp = plain(ScaleCurves.levelXpGain(level + 50) * ScaleCurves.gapMultiplier(50));
        int zeroGap = LevelScaleConfig.XP_ZERO_GAP.get();
        context.getSource().sendSuccess(() -> Component.translatable(
                "levelscale.command.mob.xp", sameXp, aboveXp, zeroGap), false);

        // 难度（每个玩家自己的设置，只影响之后在他附近新生成的生物）
        Difficulty difficulty = Difficulty.of(player);
        double chance = difficulty.eliteChance() * 100.0;
        Component difficultyName = difficulty.displayName();
        int eliteCap = difficulty.eliteMaxOffset();
        double spread = difficulty.effectiveSpread();
        int window = difficulty.effectiveMaxOffset();
        context.getSource().sendSuccess(() -> Component.translatable(
                "levelscale.command.mob.difficulty", difficultyName, plain(chance), eliteCap,
                plain(spread), window), false);

        // 诊断用：把最近一只生物的真实词条串打出来。铭牌不显示时看这里就能判断
        // 是「服务端根本没写词条」还是「客户端没画出来」。
        Mob nearest = nearestMob(player);
        if (nearest != null) {
            String entries = MobNameplate.entriesOf(nearest);
            // 词条串是 key=value 的诊断串，原样显示；没有词条时才用可翻译的占位文案
            Component entriesText = entries.isEmpty()
                    ? Component.translatable("levelscale.command.mob.entries.none")
                    : Component.literal(entries);
            int mobLevel = MobLevels.levelOf(nearest);
            String xp = plain(ScaleCurves.levelXpGain(mobLevel)
                    * ScaleCurves.gapMultiplier(mobLevel - player.experienceLevel));
            context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.mob.nearest",
                    mobLevel, nearest.getType().getDescription(), xp, entriesText), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    /** 玩家 16 格内最近的生物，没有则返回 null。 */
    private static Mob nearestMob(ServerPlayer player) {
        return player.level().getEntitiesOfClass(Mob.class,
                        player.getBoundingBox().inflate(16.0))
                .stream()
                .min(java.util.Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);
    }

    // ------------------------------------------------------------------
    // /levelscale difficulty [players] | [players] set <preset>
    // ------------------------------------------------------------------

    /** 显示难度：带 {@code targets} 就逐个列，不带就是自己。 */
    private static int showDifficulty(CommandContext<CommandSourceStack> context, boolean scoped)
            throws CommandSyntaxException {
        List<ServerPlayer> players = targets(context, scoped);
        for (ServerPlayer player : players) {
            Difficulty difficulty = Difficulty.of(player);
            double chance = difficulty.eliteChance() * 100.0;
            int cap = difficulty.eliteMaxOffset();
            double spread = difficulty.effectiveSpread();
            int window = difficulty.effectiveMaxOffset();
            Component name = difficulty.displayName();
            Component who = scoped ? player.getDisplayName() : null;
            if (who == null) {
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.difficulty.current", name, plain(chance), cap,
                        plain(spread), window), false);
            } else {
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.difficulty.target", who, name, plain(chance), cap,
                        plain(spread), window), false);
            }
        }

        // 顺手把三档都列出来，省得再去翻配置（只看自己的时候列）
        if (!scoped) {
            for (Difficulty option : Difficulty.values()) {
                Component optionName = option.displayName();
                String optionChance = plain(option.eliteChance() * 100.0);
                int optionCap = option.eliteMaxOffset();
                String optionSpread = plain(option.effectiveSpread());
                int optionWindow = option.effectiveMaxOffset();
                context.getSource().sendSuccess(() -> Component.translatable(
                        "levelscale.command.difficulty.option", optionName, optionChance, optionCap,
                        optionSpread, optionWindow), false);
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int setDifficulty(CommandContext<CommandSourceStack> context, boolean scoped)
            throws CommandSyntaxException {
        List<ServerPlayer> players = targets(context, scoped);
        String name = StringArgumentType.getString(context, "preset");
        Difficulty difficulty = Difficulty.byName(name).orElseThrow(UNKNOWN_DIFFICULTY::create);
        for (ServerPlayer player : players) {
            Difficulty.set(player, difficulty);
        }

        double chance = difficulty.eliteChance() * 100.0;
        int cap = difficulty.eliteMaxOffset();
        double spread = difficulty.effectiveSpread();
        int window = difficulty.effectiveMaxOffset();
        Component display = difficulty.displayName();
        final int count = players.size();
        context.getSource().sendSuccess(() -> Component.translatable(
                count == 1 ? "levelscale.command.difficulty.set" : "levelscale.command.difficulty.set.multi",
                display, plain(chance), cap, plain(spread), window, count), true);
        return Command.SINGLE_SUCCESS;
    }

    // ------------------------------------------------------------------
    // 女仆（车万女仆联动）
    // ------------------------------------------------------------------

    /**
     * {@code /levelscale maid info [maid]} 与 {@code /levelscale maid xp add|set <amount> [maid]}。
     *
     * <p>不填目标就是「自己周围 16 格内最近的女仆」，填了就按实体选择器取第一只女仆。
     * 改经验会直接改她的成长线，所以 {@code xp} 分支要求管理员权限（等级 2）。</p>
     */
    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> maidNode() {
        var info = Commands.literal("info")
                .executes(context -> maidInfo(context, false))
                .then(Commands.argument("maid", EntityArgument.entities())
                        .executes(context -> maidInfo(context, true)));

        var add = Commands.literal("add")
                .then(Commands.argument("amount", IntegerArgumentType.integer(0, 100000))
                        .executes(context -> maidXp(context, false, false))
                        .then(Commands.argument("maid", EntityArgument.entities())
                                .executes(context -> maidXp(context, true, false))));

        var set = Commands.literal("set")
                .then(Commands.argument("amount", IntegerArgumentType.integer(0, 100000))
                        .executes(context -> maidXp(context, false, true))
                        .then(Commands.argument("maid", EntityArgument.entities())
                                .executes(context -> maidXp(context, true, true))));

        var xp = Commands.literal("xp")
                .requires(source -> source.hasPermission(2))
                .then(add)
                .then(set);

        return Commands.literal("maid")
                .then(info)
                .then(xp);
    }

    /** 取目标女仆：显式给了选择器就取第一只女仆，否则取执行者周围最近的一只。 */
    private static Mob resolveMaid(CommandContext<CommandSourceStack> context, boolean explicit)
            throws CommandSyntaxException {
        if (explicit) {
            for (net.minecraft.world.entity.Entity entity : EntityArgument.getEntities(context, "maid")) {
                if (entity instanceof Mob mob && MaidScaling.isMaid(mob)) {
                    return mob;
                }
            }
            throw NO_MAID.create();
        }
        net.minecraft.world.entity.Entity self = context.getSource().getEntity();
        if (self == null) {
            throw NO_MAID.create();
        }
        double radius = 16.0;
        Mob nearest = null;
        double best = radius * radius;
        for (Mob mob : self.level().getEntitiesOfClass(Mob.class, self.getBoundingBox().inflate(radius))) {
            if (!MaidScaling.isMaid(mob)) {
                continue;
            }
            double distance = mob.distanceToSqr(self);
            if (distance <= best) {
                best = distance;
                nearest = mob;
            }
        }
        if (nearest == null) {
            throw NO_MAID.create();
        }
        return nearest;
    }

    private static int maidInfo(CommandContext<CommandSourceStack> context, boolean explicit)
            throws CommandSyntaxException {
        Mob maid = resolveMaid(context, explicit);
        int level = MaidScaling.levelOf(maid);
        double raw = MaidScaling.pointsRaw(maid);
        int ownerLevel = MaidScaling.ownerLevelOf(maid);
        double ownerPoints = MaidScaling.ownerPoints(maid);
        int pool = MaidScaling.poolOf(maid);
        int allocated = MaidScaling.pointsOf(maid);
        context.getSource().sendSuccess(() -> Component.translatable(
                "levelscale.command.maid.info", maid.getDisplayName(), level,
                plain(raw), ownerLevel, plain(ownerPoints), pool, allocated), false);
        if (MaidScaling.ownerOnly()) {
            context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.maid.owneronly"), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int maidXp(CommandContext<CommandSourceStack> context, boolean explicit, boolean absolute)
            throws CommandSyntaxException {
        Mob maid = resolveMaid(context, explicit);
        int amount = IntegerArgumentType.getInteger(context, "amount");
        if (absolute) {
            MaidScaling.setXp(maid, amount);
        } else {
            MaidScaling.addXp(maid, amount);
        }
        int level = MaidScaling.levelOf(maid);
        double raw = MaidScaling.pointsRaw(maid);
        int pool = MaidScaling.poolOf(maid);
        Component name = maid.getDisplayName();
        context.getSource().sendSuccess(() -> Component.translatable(
                absolute ? "levelscale.command.maid.xp.set" : "levelscale.command.maid.xp.add",
                name, amount, level, plain(raw), pool), true);
        if (MaidScaling.ownerOnly()) {
            context.getSource().sendSuccess(() -> Component.translatable(
                    "levelscale.command.maid.owneronly"), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private LevelScaleCommand() {
    }
}
