package com.neomoyelle.levelscale;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * 怪物的装备与武器：完全按个体等级决定，概率与材质分开算。
 *
 * <p>三条独立的判定层次：</p>
 * <ul>
 *     <li><b>穿不穿</b>：每个部位单独掷骰，概率 = {@code armorChanceCap × (等级 / 200)^1.2}，
 *         夹在 200 级封顶（默认每件 30%）。0 级概率为 0，所以原版开局看不到穿甲怪；</li>
 *     <li><b>穿什么</b>：<b>每件</b>装备各自抽材质，允许混搭（铁头盔 + 皮革靴）。
 *         权重从 200 级的「皮革为主」线性过渡到 {@code equipTierEqualLevel}（默认 800）的
 *         「六种材质权重相同」，下界合金在 200 级时权重为 0、到 500 级左右才开始出现；</li>
 *     <li><b>有没有附魔</b>：每件独立掷骰，概率 = {@code equipEnchantChanceCap × (等级 / 500)^2}，
 *         所以 100 级只有约 2.4%，高等级才常见；附魔等级上限随等级放开。</li>
 * </ul>
 *
 * <p>武器是另一条独立概率（{@code weaponChanceCap}），材质与附魔走同一套曲线；
 * 骷髅类不动武器，而是给自己的弓附魔。所有装备/武器的掉落概率都压到
 * {@code equipDropChance}，防止玩家刷装备。</p>
 */
public final class MobArmorKit {

    /** 会渲染盔甲层、且属于敌对阵营的实体。新增其它模组的同类怪时往这里加。 */
    private static final Set<ResourceLocation> ARMOR_CAPABLE = Set.of(
            ResourceLocation.withDefaultNamespace("zombie"),
            ResourceLocation.withDefaultNamespace("husk"),
            ResourceLocation.withDefaultNamespace("drowned"),
            ResourceLocation.withDefaultNamespace("zombie_villager"),
            ResourceLocation.withDefaultNamespace("skeleton"),
            ResourceLocation.withDefaultNamespace("stray"),
            ResourceLocation.withDefaultNamespace("bogged"),
            ResourceLocation.withDefaultNamespace("wither_skeleton"),
            ResourceLocation.withDefaultNamespace("piglin"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("piglin_brute")
    );

    /** 能握近战武器的怪（骷髅类用弓，不走这里）。 */
    private static final Set<ResourceLocation> MELEE_CAPABLE = Set.of(
            ResourceLocation.withDefaultNamespace("zombie"),
            ResourceLocation.withDefaultNamespace("husk"),
            ResourceLocation.withDefaultNamespace("drowned"),
            ResourceLocation.withDefaultNamespace("zombie_villager"),
            ResourceLocation.withDefaultNamespace("wither_skeleton"),
            ResourceLocation.withDefaultNamespace("piglin"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("piglin_brute")
    );

    /** 天生拿弓的怪：不换武器，只给弓附魔。 */
    private static final Set<ResourceLocation> BOW_CAPABLE = Set.of(
            ResourceLocation.withDefaultNamespace("skeleton"),
            ResourceLocation.withDefaultNamespace("stray"),
            ResourceLocation.withDefaultNamespace("bogged")
    );

    /**
     * 盔甲材质档位。
     *
     * <p>{@code baseWeight} 是「200 级时的权重」，再往上按
     * {@code base + (1 - base) × t} 过渡到 800 级的全员 1.0。</p>
     */
    private record ArmorTier(String key, Item helmet, Item chestplate, Item leggings, Item boots,
                             double baseWeight) {
    }

    private static final List<ArmorTier> ARMOR_TIERS = List.of(
            new ArmorTier("leather", Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE,
                    Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS, 6.0),
            new ArmorTier("golden", Items.GOLDEN_HELMET, Items.GOLDEN_CHESTPLATE,
                    Items.GOLDEN_LEGGINGS, Items.GOLDEN_BOOTS, 1.5),
            new ArmorTier("chainmail", Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE,
                    Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS, 1.5),
            new ArmorTier("iron", Items.IRON_HELMET, Items.IRON_CHESTPLATE,
                    Items.IRON_LEGGINGS, Items.IRON_BOOTS, 1.0),
            new ArmorTier("diamond", Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE,
                    Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, 0.2),
            new ArmorTier("netherite", Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE,
                    Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, 0.0)
    );

    /** 武器材质档位：每档给出一整套工具（剑 / 斧 / 镐 / 锹 / 锄）。 */
    private record WeaponTier(String key, Item sword, Item axe, Item pickaxe, Item shovel, Item hoe,
                              double baseWeight) {
    }

    private static final List<WeaponTier> WEAPON_TIERS = List.of(
            new WeaponTier("wooden", Items.WOODEN_SWORD, Items.WOODEN_AXE, Items.WOODEN_PICKAXE,
                    Items.WOODEN_SHOVEL, Items.WOODEN_HOE, 6.0),
            new WeaponTier("stone", Items.STONE_SWORD, Items.STONE_AXE, Items.STONE_PICKAXE,
                    Items.STONE_SHOVEL, Items.STONE_HOE, 4.0),
            new WeaponTier("golden", Items.GOLDEN_SWORD, Items.GOLDEN_AXE, Items.GOLDEN_PICKAXE,
                    Items.GOLDEN_SHOVEL, Items.GOLDEN_HOE, 2.0),
            new WeaponTier("iron", Items.IRON_SWORD, Items.IRON_AXE, Items.IRON_PICKAXE,
                    Items.IRON_SHOVEL, Items.IRON_HOE, 1.5),
            new WeaponTier("diamond", Items.DIAMOND_SWORD, Items.DIAMOND_AXE, Items.DIAMOND_PICKAXE,
                    Items.DIAMOND_SHOVEL, Items.DIAMOND_HOE, 0.4),
            new WeaponTier("netherite", Items.NETHERITE_SWORD, Items.NETHERITE_AXE,
                    Items.NETHERITE_PICKAXE, Items.NETHERITE_SHOVEL, Items.NETHERITE_HOE, 0.0)
    );

    /** 武器类型权重：剑最常见，锄最罕见。 */
    private static final double[] TOOL_WEIGHTS = {5.0, 3.0, 2.0, 1.5, 1.0};

    /** 附魔候选与权重。 */
    private record EnchantChoice(ResourceKey<Enchantment> key, double weight) {
    }

    private static final List<EnchantChoice> ARMOR_ENCHANTS = List.of(
            new EnchantChoice(Enchantments.PROTECTION, 4.0),
            new EnchantChoice(Enchantments.UNBREAKING, 3.0),
            new EnchantChoice(Enchantments.PROJECTILE_PROTECTION, 2.0),
            new EnchantChoice(Enchantments.FIRE_PROTECTION, 1.0),
            new EnchantChoice(Enchantments.THORNS, 1.0)
    );

    private static final List<EnchantChoice> MELEE_ENCHANTS = List.of(
            new EnchantChoice(Enchantments.SHARPNESS, 4.0),
            new EnchantChoice(Enchantments.SMITE, 2.0),
            new EnchantChoice(Enchantments.KNOCKBACK, 2.0),
            new EnchantChoice(Enchantments.FIRE_ASPECT, 1.0),
            new EnchantChoice(Enchantments.UNBREAKING, 1.0)
    );

    private static final List<EnchantChoice> TOOL_ENCHANTS = List.of(
            new EnchantChoice(Enchantments.EFFICIENCY, 3.0),
            new EnchantChoice(Enchantments.UNBREAKING, 3.0),
            new EnchantChoice(Enchantments.FORTUNE, 1.0),
            new EnchantChoice(Enchantments.SHARPNESS, 1.0)
    );

    private static final List<EnchantChoice> BOW_ENCHANTS = List.of(
            new EnchantChoice(Enchantments.POWER, 4.0),
            new EnchantChoice(Enchantments.PUNCH, 2.0),
            new EnchantChoice(Enchantments.FLAME, 1.0),
            new EnchantChoice(Enchantments.UNBREAKING, 1.0)
    );

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    /** 是否属于可穿戴盔甲的白名单实体。 */
    public static boolean canWearArmor(Mob mob) {
        return owns(mob, ARMOR_CAPABLE, LevelScaleConfig.EXTRA_ARMOR_CAPABLE);
    }

    /** 是否属于可持有近战武器的白名单实体。 */
    public static boolean canUseWeapon(Mob mob) {
        return owns(mob, MELEE_CAPABLE, LevelScaleConfig.EXTRA_WEAPON_CAPABLE);
    }

    /** 是否属于「天生拿弓、只给弓附魔」的实体。 */
    public static boolean canUseBow(Mob mob) {
        return owns(mob, BOW_CAPABLE, LevelScaleConfig.EXTRA_BOW_CAPABLE);
    }

    private static boolean owns(Mob mob, Set<ResourceLocation> whitelist,
                                net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<List<? extends String>> extra) {
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        return id != null && (whitelist.contains(id) || EntityFilter.matches(extra, id));
    }

    /**
     * 主入口：穿装备、拿武器、给弓附魔。
     *
     * <p>调用方已确认它是敌对生物（见 {@code MobScaling.isHostile}）。</p>
     */
    public static void equip(Mob mob, int level, RandomSource random) {
        RegistryAccess access = mob.level().registryAccess();
        Registry<Enchantment> enchantments = access.registryOrThrow(Registries.ENCHANTMENT);

        if (LevelScaleConfig.ARMOR_ENABLED.get() && canWearArmor(mob)) {
            equipArmor(mob, level, random, enchantments);
        }
        if (LevelScaleConfig.WEAPON_ENABLED.get()) {
            if (canUseWeapon(mob)) {
                equipWeapon(mob, level, random, enchantments);
            } else if (canUseBow(mob)) {
                enchantBow(mob, level, random, enchantments);
            }
        }
    }

    // ------------------------------------------------------------------
    // 盔甲
    // ------------------------------------------------------------------

    private static void equipArmor(Mob mob, int level, RandomSource random,
                                   Registry<Enchantment> enchantments) {
        double pieceChance = chance(LevelScaleConfig.ARMOR_CHANCE_CAP.get(), level);
        if (pieceChance <= 0.0) {
            return;
        }
        double enchantChance = enchantChance(level);
        float dropChance = (float) (double) LevelScaleConfig.EQUIP_DROP_CHANCE.get();

        for (EquipmentSlot slot : ARMOR_SLOTS) {
            if (!mob.getItemBySlot(slot).isEmpty()) {
                continue;
            }
            if (random.nextDouble() >= pieceChance) {
                continue;
            }

            // 每个部位独立抽材质，所以「铁头盔 + 皮革靴」这种混搭是正常的
            ArmorTier tier = pickArmorTier(level, random);
            if (tier == null) {
                continue;
            }

            ItemStack stack = new ItemStack(armorItem(tier, slot));
            if (random.nextDouble() < enchantChance) {
                applyEnchant(stack, enchantments, ARMOR_ENCHANTS, level, random);
            }
            mob.setItemSlot(slot, stack);
            mob.setDropChance(slot, dropChance);
        }
    }

    private static Item armorItem(ArmorTier tier, EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> tier.helmet();
            case CHEST -> tier.chestplate();
            case LEGS -> tier.leggings();
            case FEET -> tier.boots();
            default -> tier.chestplate();
        };
    }

    // ------------------------------------------------------------------
    // 武器
    // ------------------------------------------------------------------

    private static void equipWeapon(Mob mob, int level, RandomSource random,
                                    Registry<Enchantment> enchantments) {
        double weaponChance = chance(LevelScaleConfig.WEAPON_CHANCE_CAP.get(), level);
        if (weaponChance <= 0.0) {
            return;
        }
        // 猪灵 / 僵尸猪灵生成时就带着自己的武器，别覆盖掉
        if (!mob.getMainHandItem().isEmpty()) {
            return;
        }
        if (random.nextDouble() >= weaponChance) {
            return;
        }

        WeaponTier tier = pickWeaponTier(level, random);
        if (tier == null) {
            return;
        }
        int type = pickToolType(random);
        ItemStack stack = new ItemStack(weaponItem(tier, type));

        if (random.nextDouble() < enchantChance(level)) {
            // 工具用工具系附魔（效率 / 耐久），剑斧用近战系（锋利 / 亡灵杀手）
            applyEnchant(stack, enchantments, type <= 1 ? MELEE_ENCHANTS : TOOL_ENCHANTS, level, random);
        }
        mob.setItemSlot(EquipmentSlot.MAINHAND, stack);
        mob.setDropChance(EquipmentSlot.MAINHAND, (float) (double) LevelScaleConfig.EQUIP_DROP_CHANCE.get());
    }

    private static Item weaponItem(WeaponTier tier, int type) {
        return switch (type) {
            case 0 -> tier.sword();
            case 1 -> tier.axe();
            case 2 -> tier.pickaxe();
            case 3 -> tier.shovel();
            default -> tier.hoe();
        };
    }

    /** 0 剑 / 1 斧 / 2 镐 / 3 锹 / 4 锄，按 {@link #TOOL_WEIGHTS} 加权。 */
    private static int pickToolType(RandomSource random) {
        double total = 0.0;
        for (double weight : TOOL_WEIGHTS) {
            total += weight;
        }
        double target = random.nextDouble() * total;
        double cursor = 0.0;
        for (int i = 0; i < TOOL_WEIGHTS.length; i++) {
            cursor += TOOL_WEIGHTS[i];
            if (target < cursor) {
                return i;
            }
        }
        return 0;
    }

    /** 骷髅类：保留原来的弓，只按等级概率给它附魔。 */
    private static void enchantBow(Mob mob, int level, RandomSource random,
                                   Registry<Enchantment> enchantments) {
        ItemStack bow = mob.getMainHandItem();
        if (bow.isEmpty() || bow.get(DataComponents.ENCHANTMENTS) != null) {
            return;
        }
        if (random.nextDouble() >= enchantChance(level)) {
            return;
        }
        applyEnchant(bow, enchantments, BOW_ENCHANTS, level, random);
        mob.setDropChance(EquipmentSlot.MAINHAND, (float) (double) LevelScaleConfig.EQUIP_DROP_CHANCE.get());
    }

    // ------------------------------------------------------------------
    // 概率曲线
    // ------------------------------------------------------------------

    /**
     * 装备 / 武器的概率：{@code cap × (等级 / 封顶等级)^1.2}。
     *
     * <p>指数 1.2 让低等级更接近 0（0 级严格为 0、50 级只有上限的 1/5 左右），
     * 100 级约一半，到 {@code equipChanceCapLevel}（200）封顶。</p>
     */
    private static double chance(double cap, int level) {
        if (cap <= 0.0 || level <= 0) {
            return 0.0;
        }
        int capLevel = Math.max(1, LevelScaleConfig.CHANCE_CAP_LEVEL.get());
        double t = Math.min(1.0, level / (double) capLevel);
        return cap * Math.pow(t, 1.2);
    }

    /** 附魔概率：{@code cap × (等级 / 封顶等级)^2}，所以 100 级只有约 2.4%。 */
    private static double enchantChance(int level) {
        double cap = LevelScaleConfig.ENCHANT_CHANCE_CAP.get();
        if (cap <= 0.0 || level <= 0) {
            return 0.0;
        }
        int capLevel = Math.max(1, LevelScaleConfig.ENCHANT_CAP_LEVEL.get());
        double t = Math.min(1.0, level / (double) capLevel);
        return cap * t * t;
    }

    /**
     * 材质权重：200 级时用 {@code baseWeight}，到 {@code equipTierEqualLevel}（800）
     * 全部变成 1.0，中间线性插值。下界合金的 base 是 0，所以 200 级不出现、
     * 500 级左右开始偶尔见到，800 级与其他材质等概率。
     */
    private static double tierWeight(double baseWeight, int level) {
        int capLevel = LevelScaleConfig.CHANCE_CAP_LEVEL.get();
        int equalLevel = Math.max(capLevel + 1, LevelScaleConfig.TIER_EQUAL_LEVEL.get());
        if (level <= capLevel) {
            return Math.max(0.0, baseWeight);
        }
        double t = Math.min(1.0, (level - capLevel) / (double) (equalLevel - capLevel));
        return Math.max(0.0, baseWeight + (1.0 - baseWeight) * t);
    }

    private static ArmorTier pickArmorTier(int level, RandomSource random) {
        List<ArmorTier> pool = new ArrayList<>(ARMOR_TIERS.size());
        List<Double> weights = new ArrayList<>(ARMOR_TIERS.size());
        double total = 0.0;
        for (ArmorTier tier : ARMOR_TIERS) {
            double weight = tierWeight(tier.baseWeight(), level);
            if (weight > 0.0) {
                pool.add(tier);
                weights.add(weight);
                total += weight;
            }
        }
        if (pool.isEmpty() || total <= 0.0) {
            return null;
        }
        double target = random.nextDouble() * total;
        double cursor = 0.0;
        for (int i = 0; i < pool.size(); i++) {
            cursor += weights.get(i);
            if (target < cursor) {
                return pool.get(i);
            }
        }
        return pool.get(pool.size() - 1);
    }

    private static WeaponTier pickWeaponTier(int level, RandomSource random) {
        List<WeaponTier> pool = new ArrayList<>(WEAPON_TIERS.size());
        List<Double> weights = new ArrayList<>(WEAPON_TIERS.size());
        double total = 0.0;
        for (WeaponTier tier : WEAPON_TIERS) {
            double weight = tierWeight(tier.baseWeight(), level);
            if (weight > 0.0) {
                pool.add(tier);
                weights.add(weight);
                total += weight;
            }
        }
        if (pool.isEmpty() || total <= 0.0) {
            return null;
        }
        double target = random.nextDouble() * total;
        double cursor = 0.0;
        for (int i = 0; i < pool.size(); i++) {
            cursor += weights.get(i);
            if (target < cursor) {
                return pool.get(i);
            }
        }
        return pool.get(pool.size() - 1);
    }

    // ------------------------------------------------------------------
    // 附魔
    // ------------------------------------------------------------------

    /** 从候选里按权重抽一条附魔，等级越高越容易出高等级。 */
    private static void applyEnchant(ItemStack stack, Registry<Enchantment> registry,
                                     List<EnchantChoice> choices, int level, RandomSource random) {
        double total = 0.0;
        for (EnchantChoice choice : choices) {
            total += choice.weight();
        }
        if (total <= 0.0) {
            return;
        }
        double target = random.nextDouble() * total;
        ResourceKey<Enchantment> picked = choices.get(0).key();
        double cursor = 0.0;
        for (EnchantChoice choice : choices) {
            cursor += choice.weight();
            if (target < cursor) {
                picked = choice.key();
                break;
            }
        }

        Optional<Holder.Reference<Enchantment>> holder = registry.getHolder(picked);
        if (holder.isEmpty()) {
            return;
        }

        int configuredMax = LevelScaleConfig.ENCHANT_MAX_LEVEL.get();
        // 等级越高越容易出高等级附魔：从 1 级开始，每 150 参考等级放开一档
        int dynamicMax = Math.min(configuredMax, 1 + level / 150);
        int enchantLevel = 1 + random.nextInt(Math.max(1, dynamicMax));
        stack.enchant(holder.get(), enchantLevel);
    }

    private MobArmorKit() {
    }
}
