package com.neomoyelle.levelscale;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 生物头顶铭牌（服务端侧）：算数值、发同步包，<b>不碰实体名字</b>。
 *
 * <p>早期版本把铭牌直接写成 {@code mob.setCustomName(...)}，好处是省掉一套网络同步，
 * 坏处很明显：玩家的命名牌会被顶掉、而且只有一份名字做不到「每个玩家看到不同颜色」。
 * 现在改成两行真实渲染（见 {@code client/NameplateRenderer}），服务端只负责：</p>
 *
 * <ol>
 *     <li>从 entity 上的命名 modifier 反推实际生效的词条数值；</li>
 *     <li>按 {@code nameplateRefreshTicks} 定期把 {@link NameplatePayload} 发给
 *         正在追踪这只生物的玩家。</li>
 * </ol>
 *
 * <p>词条数值都是<b>实际生效的目标值</b>，不是百分比抽象：生命 / 攻击换算成「多出多少点」，
 * 护甲 / 击退就是点数，击退抗性与移速换算成百分比。</p>
 */
public final class MobNameplate {

    /** 每 tick 的刷新入口：按间隔重算并发包。生物与其它玩家都走这里。 */
    public static void onEntityTick(EntityTickEvent.Post event) {
        Entity entity = event.getEntity();
        if (entity.level().isClientSide) {
            return;
        }
        int interval = Math.max(1, LevelScaleConfig.NAMEPLATE_REFRESH_TICKS.get());
        if (entity.tickCount % interval != 0) {
            return;
        }

        // 女仆：等级来自她自己的经验，词条走 maid 那套 modifier。
        // 这一段<b>不看</b> nameplateEnabled —— 女仆的经验 / 陪战 / 点数重算都挂在这个刷新点上，
        // 关掉铭牌不该让她的成长也停摆（发包那一步在 refresh 里自己会判断）。
        if (entity instanceof Mob maid && MaidScaling.isMaid(maid)) {
            MaidScaling.tick(maid);
            return;
        }

        if (!LevelScaleConfig.NAMEPLATE_ENABLED.get()) {
            return;
        }

        // 玩家：等级取经验等级（其它玩家在客户端本身收不到经验等级同步，
        // 所以必须由服务端按同样的铭牌通道推过去）。玩家只显示等级，不显示词条与装备。
        if (entity instanceof ServerPlayer player) {
            send(player, player.experienceLevel, MobLevels.Tier.NORMAL.ordinal(), "", "");
            return;
        }

        if (!(entity instanceof Mob mob)) {
            return;
        }
        int level = MobLevels.levelOf(mob);
        if (level < 0) {
            // 生成时附近没有玩家 / 老存档 / 其它模组直接放出来的实体：补一次掷骰
            MobScaling.ensureLevel(mob);
            level = MobLevels.levelOf(mob);
        }
        if (level < 0) {
            return;
        }
        refresh(mob, level);
    }

    /**
     * 把当前等级与词条推给客户端。
     *
     * <p>不做「内容没变就不发」的优化：玩家可能刚刚走进追踪范围，
     * 他一次包都没收到过，跳过发送会让他看不到铭牌。40 tick 一次的开销完全可以接受。</p>
     */
    public static void refresh(Mob mob, int level) {
        if (!LevelScaleConfig.NAMEPLATE_ENABLED.get()) {
            return;
        }
        // 女仆：词条来自 levelscale:maid/<key>，不能用生物那套 mob/ 的读取逻辑
        if (MaidScaling.isMaid(mob)) {
            send(mob, level, MobLevels.Tier.NORMAL.ordinal(), MaidScaling.entriesOf(mob), gearOf(mob));
            return;
        }
        send(mob, level, MobLevels.tierOf(mob).ordinal(), entriesOf(mob), gearOf(mob));
    }

    /** 通用发包：只发给正在追踪这个实体的玩家。 */
    private static void send(Entity entity, int level, int tier, String entries, String gear) {
        if (!(entity.level() instanceof ServerLevel)) {
            return;
        }
        PacketDistributor.sendToPlayersTrackingEntity(entity,
                new NameplatePayload(entity.getId(), level, tier, entries, gear));
    }

    // ------------------------------------------------------------------
    // 装备 / 武器串
    // ------------------------------------------------------------------

    private static final EquipmentSlot[] GEAR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.MAINHAND
    };

    /**
     * 把实体当前身上的装备与武器拼成 {@code HEAD=id#附魔:等级|MAINHAND=id}。
     *
     * <p>和词条串一样，服务端只发 id，物品名 / 附魔名交给客户端按本地语言翻译。
     * 不是本模组发的东西（猪灵自带金剑、溺尸自带三叉戟、别的模组塞的装备）也照样显示，
     * 因为玩家看到的确实是那些装备。没穿装备时返回空串。</p>
     */
    public static String gearOf(Mob mob) {
        StringBuilder line = new StringBuilder();
        for (EquipmentSlot slot : GEAR_SLOTS) {
            ItemStack stack = mob.getItemBySlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (itemId == null) {
                continue;
            }
            if (!line.isEmpty()) {
                line.append('|');
            }
            line.append(slot.name()).append('=').append(itemId);

            ItemEnchantments enchantments = stack.getOrDefault(
                    DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            for (var entry : enchantments.entrySet()) {
                ResourceLocation enchantId = entry.getKey().unwrapKey()
                        .map(ResourceKey::location).orElse(null);
                if (enchantId == null) {
                    continue;
                }
                line.append('#').append(enchantId).append(':').append(entry.getIntValue());
            }
        }
        return line.toString();
    }

    // ------------------------------------------------------------------
    // 词条串
    // ------------------------------------------------------------------

    /** 拼成 {@code key=value|key=value}；没有词条时返回空串。命令调试也用它。 */
    public static String entriesOf(Mob mob) {
        StringBuilder line = new StringBuilder();
        for (ScaleAttributes.MobAttr spec : ScaleAttributes.MOB) {
            AttributeInstance instance = mob.getAttribute(spec.attribute());
            if (instance == null) {
                continue;
            }
            AttributeModifier modifier = instance.getModifier(ScaleAttributes.mobModifierId(spec.key()));
            if (modifier == null || modifier.amount() <= 0.0) {
                continue;
            }

            double shown = shownValue(spec, instance, modifier.amount());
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

    /**
     * 把 modifier 的 amount 换算成「铭牌上显示的那个数」。
     *
     * <p>{@link MobScaling} 用同一个函数判断是否值得写：门槛（{@code mobMinBonus}）
     * 比较的是显示值，而不是内部 amount —— 否则移速 / 击退抗性这种「乘 100 才变成百分比」
     * 的项会被判成 0.00x 而全部丢弃。</p>
     */
    public static double shownValue(ScaleAttributes.MobAttr spec, AttributeInstance instance, double amount) {
        return switch (spec.key()) {
            // 比例加成换算成绝对值：基础值 × 倍数（生命 / 攻击）
            case "max_health", "attack_damage" -> instance.getBaseValue() * amount;
            // 这两项本来就是百分比语义
            case "movement_speed", "knockback_resistance" -> amount * 100.0;
            default -> amount;
        };
    }

    /** 整数就省掉小数位，避免「生命+42.0」这种读起来别扭的写法。 */
    private static String format(double value) {
        if (Math.abs(value - Math.round(value)) < 1.0E-6) {
            return String.valueOf(Math.round(value));
        }
        return String.format("%.1f", value);
    }

    /** 客户端行首用的「Lv.x」文案，命令与调试用得到。 */
    public static MutableComponent levelText(int level, int tierOrdinal) {
        return Component.translatable(
                tierOrdinal == MobLevels.Tier.ELITE.ordinal()
                        ? "levelscale.name.level.elite"
                        : "levelscale.name.level",
                level);
    }

    private MobNameplate() {
    }
}
