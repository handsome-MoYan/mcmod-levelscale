package com.neomoyelle.levelscale;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;

/**
 * 玩家侧：加点表的读写与属性重算。
 *
 * <p>数据存在玩家的 {@code NeoForgeData}（{@link Player#getPersistentData()}）里，
 * 结构是 {@code LevelScaleAlloc: { max_health: 3, attack_damage: 2, ... }}，
 * 短名即 {@link ScaleAttributes.PlayerAttr#key()}。这样存档、`/data get` 都能直接看，
 * 也不需要额外注册 AttachmentType。</p>
 *
 * <p>重算策略：只在等级变化 / 登录 / 重生时跑，每项属性先按固定 id 移除旧 modifier 再按
 * 当前点数重新加一个，所以重复调用是幂等的，不会越跑越高。</p>
 */
public final class AllocationHandler {

    /** 玩家持久化数据里存加点表的键。 */
    public static final String DATA_KEY = "LevelScaleAlloc";

    /**
     * 预分配表：{@code LevelScalePreAlloc: { max_health: 3, ... }}。
     *
     * <p>预分配的点数<b>不生效</b>（不写 modifier），只是「登记想要投的点」。
     * 等级一到、点数池涨上来，就按属性顺序轮流补进正式加点表里。</p>
     */
    public static final String PRE_DATA_KEY = "LevelScalePreAlloc";

    /** 等级变化：升级或降级都重算一次（降级只是点数池变小，已投的点不会自动回收）。 */
    public static void onLevelChange(PlayerXpEvent.LevelChange event) {
        if (!LevelScaleConfig.PLAYER_ENABLED.get()) {
            return;
        }
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            rebalance(player);
        }
    }

    /** 登录：{@code addTransientModifier} 之外的东西都进存档，但保险起见登录时重建一遍。 */
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!LevelScaleConfig.PLAYER_ENABLED.get()) {
            return;
        }
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            rebalance(player);
        }
    }

    /**
     * 死亡重生 / 换维度：新玩家实体的持久化数据是空的，得手动把加点表搬过去。
     *
     * <p>注意这里同时处理了「保留物品栏」和「正常死亡」两种情况，
     * 因为原版重生一律会新建一个 {@code ServerPlayer}。</p>
     *
     * <p>重生时等级通常会掉回 0，于是「已投点数 > 点数池」：超出部分在这里被搬进预分配表，
     * 等玩家把经验捡回来、等级重新涨上来，再按属性顺序自动补回去。</p>
     */
    public static void onClone(PlayerEvent.Clone event) {
        if (!LevelScaleConfig.PLAYER_ENABLED.get()) {
            return;
        }
        CompoundTag old = event.getOriginal().getPersistentData();
        CompoundTag target = event.getEntity().getPersistentData();
        ensureAllocTag(target);
        ensurePreTag(target);
        if (old.contains(DATA_KEY)) {
            target.put(DATA_KEY, old.getCompound(DATA_KEY).copy());
        }
        if (old.contains(PRE_DATA_KEY)) {
            target.put(PRE_DATA_KEY, old.getCompound(PRE_DATA_KEY).copy());
        }
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            rebalance(player);
        }
    }

    /** 每 tick：有点数池空余且预分配表里还有货，就补进去（兜底 {@code /xp} 这类绕过事件改等级的情况）。 */
    public static void onTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!LevelScaleConfig.PLAYER_ENABLED.get()) {
            return;
        }
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            if (preAllocated(player) > 0) {
                // 只有真的补进去才重算 modifier：一直有预分配挂在「已到上限」的线上时，
                // 每 tick 重算一遍 5 条属性没有意义。
                if (absorbPending(player) > 0) {
                    apply(player);
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 加点表读写
    // ------------------------------------------------------------------

    /** 取出（必要时创建）玩家的加点表；返回的 tag 是存档里的那一份，写进去即时生效。 */
    public static CompoundTag allocTag(Player player) {
        CompoundTag root = player.getPersistentData();
        ensureAllocTag(root);
        CompoundTag alloc = root.getCompound(DATA_KEY);
        return alloc;
    }

    private static void ensureAllocTag(CompoundTag root) {
        if (!root.contains(DATA_KEY)) {
            root.put(DATA_KEY, new CompoundTag());
        }
    }

    private static void ensurePreTag(CompoundTag root) {
        if (!root.contains(PRE_DATA_KEY)) {
            root.put(PRE_DATA_KEY, new CompoundTag());
        }
    }

    /** 预分配表（存档里的那一份，写进去即时生效）。 */
    public static CompoundTag preTag(Player player) {
        CompoundTag root = player.getPersistentData();
        ensurePreTag(root);
        return root.getCompound(PRE_DATA_KEY);
    }

    /** 某属性预分配了多少点。 */
    public static int prePointsIn(Player player, String key) {
        return preTag(player).getInt(key);
    }

    /** 预分配合计（这些点还没有生效）。 */
    public static int preAllocated(Player player) {
        CompoundTag pre = preTag(player);
        int sum = 0;
        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            sum += pre.getInt(spec.key());
        }
        return sum;
    }

    // ------------------------------------------------------------------
    // 预分配：死亡折算 / 升级自动补入
    // ------------------------------------------------------------------

    /**
     * 把「超出当前点数池」的已投点数搬进预分配表。
     *
     * <p>触发点是死亡重生（等级掉回 0 后点数池缩水）与任何降级。搬法是按
     * {@link ScaleAttributes#PLAYER} 的顺序从前往后扣，扣满「超出部分」为止。
     * 搬走的点数立刻失效（modifier 会被重算掉），但记录还在，
     * 等级涨回来时会被 {@link #absorbPending} 自动补回同一项。</p>
     */
    public static void normalize(Player player) {
        int pool = totalPoints(player.experienceLevel);
        int applied = allocated(player);
        int excess = applied - pool;
        if (excess <= 0) {
            return;
        }

        CompoundTag alloc = allocTag(player);
        CompoundTag pre = preTag(player);
        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            if (excess <= 0) {
                break;
            }
            int current = alloc.getInt(spec.key());
            int move = Math.min(current, excess);
            if (move <= 0) {
                continue;
            }
            alloc.putInt(spec.key(), current - move);
            pre.putInt(spec.key(), pre.getInt(spec.key()) + move);
            excess -= move;
        }
    }

    /**
     * 把「新获得的空余点数」按属性顺序轮流补进预分配项。
     *
     * <p>「轮流转」是为了平均：每轮给每条还有预分配的属性各补 1 点，直到点数用完或者
     * 所有属性都补完/顶到单线上限。这样 5 条线一起预分配时，它们是一起点起来的，
     * 而不是先点满第一条再点第二条。</p>
     *
     * <p>顶到 {@link ScaleAttributes#maxPoints} 的项会<b>留在预分配表里</p> —— 它此刻确实
     * 没法生效，但玩家洗点腾出空间后还能接着用，直接丢掉会显得莫名其妙。</p>
     *
     * @return 本次实际补入的点数
     */
    public static int absorbPending(Player player) {
        int free = remaining(player);
        if (free <= 0 || preAllocated(player) <= 0) {
            return 0;
        }

        CompoundTag alloc = allocTag(player);
        CompoundTag pre = preTag(player);
        int absorbed = 0;

        boolean progressed = true;
        while (free > 0 && progressed) {
            progressed = false;
            for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
                if (free <= 0) {
                    break;
                }
                int pending = pre.getInt(spec.key());
                if (pending <= 0) {
                    continue;
                }
                int applied = alloc.getInt(spec.key());
                if (applied >= ScaleAttributes.maxPoints(spec)) {
                    continue;
                }
                alloc.putInt(spec.key(), applied + 1);
                pre.putInt(spec.key(), pending - 1);
                free--;
                absorbed++;
                progressed = true;
            }
        }
        return absorbed;
    }

    /**
     * 完整重平衡：先「降级折算」再「升级补入」，最后重算 modifier。
     *
     * <p>更换等级 / 登录 / 重生都会走这里，顺序不能反：先补入的话，降级多出来的
     * 点数会被当成空余点数再分给预分配项，等于凭空多给一轮。</p>
     */
    public static void rebalance(Player player) {
        normalize(player);
        absorbPending(player);
        apply(player);
    }

    /** 某属性已投点数。 */
    public static int pointsIn(Player player, String key) {
        return allocTag(player).getInt(key);
    }

    /** 已投出去的合计点数。 */
    public static int allocated(Player player) {
        CompoundTag alloc = allocTag(player);
        int sum = 0;
        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            sum += alloc.getInt(spec.key());
        }
        return sum;
    }

    /** 等级换算出的点数池总量。 */
    public static int totalPoints(int level) {
        int perLevels = LevelScaleConfig.POINTS_PER_LEVELS.get();
        if (perLevels <= 0 || level <= 0) {
            return 0;
        }
        return Math.min(level / perLevels, LevelScaleConfig.MAX_TOTAL_POINTS.get());
    }

    /** 还能再投多少点。 */
    public static int remaining(Player player) {
        return totalPoints(player.experienceLevel) - allocated(player);
    }

    // ------------------------------------------------------------------
    // 属性重算
    // ------------------------------------------------------------------

    /**
     * 按当前加点表重建玩家身上的 modifier。
     *
     * <p>先 {@code removeModifier} 再 {@code addPermanentModifier}：id 固定，所以可以放心重复调用；
     * 点数被清空时只会移除、不会留下 0 值的空 modifier。</p>
     *
     * <p>同一属性可能挂了两个 modifier（基础生命 + 生命倍率），靠 id 区分。</p>
     *
     * <p><b>血量补偿只在「生命上限真的变高了」时才补，补的量就是上限增加的量</b>：
     * 整个方法开头记一次上限、循环结束后再记一次，取差值。不能像早期版本那样在循环里
     * 对每条属性做「移除前 / 加回后」比较 —— 同一个 modifier 反复重算时（升级补预分配、
     * 每次命令改点、每 tick 补 1 点）那个差值等于<b>全部加成</b>，
     * 每调一次就往当前血量上叠一遍，表现为「升级把血回满」。</p>
     */
    public static void apply(Player player) {
        CompoundTag alloc = allocTag(player);

        // 血量补偿的基准：全部 modifier 改动之前的上限与当前血量
        float maxBefore = player.getMaxHealth();
        float healthBefore = player.getHealth();

        for (ScaleAttributes.PlayerAttr spec : ScaleAttributes.PLAYER) {
            AttributeInstance instance = player.getAttribute(spec.attribute());
            if (instance == null) {
                continue;
            }
            instance.removeModifier(ScaleAttributes.playerModifierId(spec.key()));

            int points = alloc.getInt(spec.key());
            if (points <= 0) {
                continue;
            }

            // 加成不走「每点 × 点数」的线性算法，而是按档位分段积分：
            // 投得越深每点越值钱，后期才有爆发感（开关见配置 tierEnabled）
            instance.addPermanentModifier(new AttributeModifier(
                    ScaleAttributes.playerModifierId(spec.key()),
                    ScaleCurves.tieredAmount(ScaleAttributes.perPoint(spec), points),
                    spec.operation()));
        }

        // 生命上限：只把「这次真正涨上去的那部分」加进当前血量，涨多少加多少，不会回满
        float maxAfter = player.getMaxHealth();
        float gained = maxAfter - maxBefore;
        if (gained > 1.0E-4F) {
            if (healOnHealthBonus()) {
                player.setHealth(Math.min(maxAfter, healthBefore + gained));
            }
        } else if (gained < -1.0E-4F) {
            // 退点 / 降级把上限压低了：当前血量跟着掉同样的量（满血时正好变成新的满血），
            // 但最少留 1 点 —— 拆点不该直接把玩家拆死
            player.setHealth(Math.max(1.0F, Math.min(maxAfter, healthBefore + gained)));
        } else if (player.getHealth() > maxAfter) {
            // 上限没变但当前血量越界（存档 / 其它模组抬高过），顺手夹一下
            player.setHealth(Math.max(1.0F, maxAfter));
        }

        // 升级界面开着时立刻看到新数字：apply 是所有重算的唯一出口
        // （等级变化 / 登录 / 重生 / 预分配补入 / 命令改点都会走到这里）
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            AllocNetwork.sendState(serverPlayer);
            // 基础饱和的上限也要立刻生效，别等下一 tick 才能吃到更高的饱和度
            SaturationScaling.apply(serverPlayer);
        }
    }

    /** 配置项读不到时（极早期 / 客户端）按默认值 true 处理。 */
    private static boolean healOnHealthBonus() {
        try {
            return LevelScaleConfig.HEAL_ON_HEALTH_BONUS.get();
        } catch (IllegalStateException configNotLoaded) {
            return true;
        }
    }

    /** 清空所有加点（洗点），并把 modifier 全撤掉；预分配表一并清空。 */
    public static void clear(Player player) {
        CompoundTag root = player.getPersistentData();
        root.put(DATA_KEY, new CompoundTag());
        root.put(PRE_DATA_KEY, new CompoundTag());
        apply(player);
    }

    private AllocationHandler() {
    }
}
