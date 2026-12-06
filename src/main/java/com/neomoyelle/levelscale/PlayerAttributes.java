package com.neomoyelle.levelscale;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 本模组自己的三个属性：<b>治疗速率</b>、<b>治疗倍率</b> 与 <b>饱和倍率</b>。
 *
 * <p>原版没有这几个属性，但它们确实需要「跟着加点表走」：命令要能改、界面要能显示、
 * 存档要能读，所以干脆注册成真正的 {@link Attribute}（默认值 1.0，倍率语义），
 * 这样 {@link ScaleAttributes} 的整套加点机制（档位、上限、modifier id、界面、命令）
 * 一行都不用特殊处理就能复用，{@code /attribute} 命令也能直接看到当前值。</p>
 *
 * <ul>
 *     <li>{@code heal_rate}：自然恢复速度（饥饿值 / 饱和度驱动的那部分回血）的倍率；</li>
 *     <li>{@code heal_multiplier}：所有治疗量的倍率（自然恢复、药水、金苹果、治疗法术……）；</li>
 *     <li>{@code saturation_multiplier}：每一格饱和度「更耐烧」的倍率（消耗只掉 1/倍率）。</li>
 * </ul>
 *
 * <p>三者都只在服务端结算，<b>不加 modifier 时就是 1.0（原版行为）</b>，
 * 所以关掉玩家侧或没投点时不会有任何影响。</p>
 */
public final class PlayerAttributes {

    private static final DeferredRegister<Attribute> REGISTER =
            DeferredRegister.create(Registries.ATTRIBUTE, LevelScale.MODID);

    /** 治疗速率倍率：1.0 = 原版自然恢复速度。 */
    public static final DeferredHolder<Attribute, Attribute> HEAL_RATE = REGISTER.register("heal_rate",
            () -> new RangedAttribute("attribute.levelscale.heal_rate", 1.0, 0.0, 1024.0).setSyncable(true));

    /** 治疗倍率：1.0 = 治疗量不变。 */
    public static final DeferredHolder<Attribute, Attribute> HEAL_MULTIPLIER = REGISTER.register("heal_multiplier",
            () -> new RangedAttribute("attribute.levelscale.heal_multiplier", 1.0, 0.0, 1024.0).setSyncable(true));

    /** 饱和倍率：每一格饱和度「更耐烧」（1.0 = 原版，每 4 点消耗扣 1 格）。 */
    public static final DeferredHolder<Attribute, Attribute> SATURATION_MULTIPLIER = REGISTER.register(
            "saturation_multiplier",
            () -> new RangedAttribute("attribute.levelscale.saturation_multiplier", 1.0, 1.0, 1024.0)
                    .setSyncable(true));

    /** 把它们挂到玩家身上；生物 / 女仆不需要（女仆不参与这三条线）。 */
    @SubscribeEvent
    public static void onEntityAttributeModification(EntityAttributeModificationEvent event) {
        event.add(EntityType.PLAYER, HEAL_RATE);
        event.add(EntityType.PLAYER, HEAL_MULTIPLIER);
        event.add(EntityType.PLAYER, SATURATION_MULTIPLIER);
    }

    /** 注册表与事件都注册到 mod 总线，由 {@link LevelScale} 在构造时调用。 */
    public static void register(IEventBus modEventBus) {
        REGISTER.register(modEventBus);
        modEventBus.addListener(PlayerAttributes::onEntityAttributeModification);
    }

    /** 当前治疗速率倍率；属性不存在（非玩家 / 极端早期）时按 1.0。 */
    public static double healRate(LivingEntity entity) {
        return value(entity, HEAL_RATE);
    }

    /** 当前治疗倍率；同上。 */
    public static double healMultiplier(LivingEntity entity) {
        return value(entity, HEAL_MULTIPLIER);
    }

    /** 当前饱和倍率；不存在时按 1.0（原版）。 */
    public static double saturationMultiplier(LivingEntity entity) {
        return value(entity, SATURATION_MULTIPLIER);
    }

    private static double value(LivingEntity entity, Holder<Attribute> attribute) {
        AttributeInstance instance = entity.getAttribute(attribute);
        return instance == null ? 1.0 : instance.getValue();
    }

    private PlayerAttributes() {
    }
}
