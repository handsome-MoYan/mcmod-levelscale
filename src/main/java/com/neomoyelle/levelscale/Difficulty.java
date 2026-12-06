package com.neomoyelle.levelscale;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

/**
 * 难度预设：{@code /levelscale difficulty set easy|normal|hard}。
 *
 * <p><b>难度是每个玩家各自一份</b>，存在玩家自己的存档数据里（{@code LevelScaleDifficulty}）。
 * 原因是生物等级本来就是围绕「参考玩家等级」生成的，难度也随之挂在那个参考玩家身上：
 * 你刷出来的精英多不多，取决于你自己的难度设置，而不是这个世界整体。
 * 多人服里两个人各自刷怪，不会互相影响。</p>
 *
 * <p>只在「刷怪」这一侧生效，管两件事：</p>
 * <ol>
 *     <li><b>等级分布</b> —— 权重曲线的衰减尺度与采样窗口按倍率缩放：
 *         简单更陡更窄（几乎只在参考等级附近刷），困难更平更宽（越级怪明显变多）；</li>
 *     <li><b>精英怪</b> —— 掷完个体等级后按概率把一只普通怪抬成精英，
 *         等级落在 {@code [参考等级 + mobEliteLabelOffset, 参考等级 + eliteMaxOffset]}，
 *         越靠近下限概率越高；自然刷出来的过强红名也会被压回这个上限。</li>
 * </ol>
 *
 * <p>数值全部在 {@link LevelScaleConfig} 里可调（{@code easy/normal/hard} 各一组）。</p>
 */
public enum Difficulty {

    EASY("easy"),
    NORMAL("normal"),
    HARD("hard");

    /** 玩家持久化数据里存难度的键。 */
    public static final String DATA_KEY = "LevelScaleDifficulty";

    private final String id;

    Difficulty(String id) {
        this.id = id;
    }

    /** 存档与命令里用的短名。 */
    public String id() {
        return id;
    }

    /** 显示名（{@code levelscale.difficulty.<id>}）。 */
    public Component displayName() {
        return Component.translatable("levelscale.difficulty." + id);
    }

    /** 一只普通怪被抬成精英的概率（0~1）。 */
    public double eliteChance() {
        return switch (this) {
            case EASY -> LevelScaleConfig.EASY_ELITE_CHANCE.get();
            case NORMAL -> LevelScaleConfig.NORMAL_ELITE_CHANCE.get();
            case HARD -> LevelScaleConfig.HARD_ELITE_CHANCE.get();
        };
    }

    /** 精英相对参考等级的最大上浮（级），同时也是精英的等级封顶。 */
    public int eliteMaxOffset() {
        return switch (this) {
            case EASY -> LevelScaleConfig.EASY_ELITE_MAX_OFFSET.get();
            case NORMAL -> LevelScaleConfig.NORMAL_ELITE_MAX_OFFSET.get();
            case HARD -> LevelScaleConfig.HARD_ELITE_MAX_OFFSET.get();
        };
    }

    /**
     * 等级权重衰减尺度的倍率：越大越平（越级怪越多），越小越陡（几乎只在参考等级附近刷）。
     *
     * <p>权重本身是 {@code exp(-(|偏移| / (spread × 本倍率))^shape)}，
     * 所以这个倍率等价于「把 1 级当成多少级来算」。简单 0.6、普通 1.0、困难 1.6。</p>
     */
    public double levelSpreadScale() {
        return switch (this) {
            case EASY -> LevelScaleConfig.EASY_LEVEL_SPREAD_SCALE.get();
            case NORMAL -> LevelScaleConfig.NORMAL_LEVEL_SPREAD_SCALE.get();
            case HARD -> LevelScaleConfig.HARD_LEVEL_SPREAD_SCALE.get();
        };
    }

    /** 掷骰采样窗口（{@code mobLevelMaxOffset}）的倍率：决定最远能刷到参考等级 ±多少级。 */
    public double levelMaxOffsetScale() {
        return switch (this) {
            case EASY -> LevelScaleConfig.EASY_LEVEL_MAX_OFFSET_SCALE.get();
            case NORMAL -> LevelScaleConfig.NORMAL_LEVEL_MAX_OFFSET_SCALE.get();
            case HARD -> LevelScaleConfig.HARD_LEVEL_MAX_OFFSET_SCALE.get();
        };
    }

    /** 实际生效的加权衰减尺度（级）—— 命令展示与文档共用。 */
    public double effectiveSpread() {
        return Math.max(1.0, LevelScaleConfig.MOB_LEVEL_SPREAD.get() * levelSpreadScale());
    }

    /** 实际生效的采样窗口（级，绝对值）。 */
    public int effectiveMaxOffset() {
        return Math.max(1, (int) Math.round(
                LevelScaleConfig.MOB_LEVEL_MAX_OFFSET.get() * levelMaxOffsetScale()));
    }

    /** 读某个玩家的难度，没有记录（老存档 / 新玩家）时就是普通。 */
    public static Difficulty of(Player player) {
        CompoundTag data = player.getPersistentData();
        return byName(data.getString(DATA_KEY)).orElse(NORMAL);
    }

    /** 写某个玩家的难度。 */
    public static void set(Player player, Difficulty difficulty) {
        player.getPersistentData().putString(DATA_KEY, difficulty.id());
    }

    public static Optional<Difficulty> byName(String name) {
        String normalized = name.toLowerCase(Locale.ROOT);
        for (Difficulty difficulty : values()) {
            if (difficulty.id.equals(normalized)) {
                return Optional.of(difficulty);
            }
        }
        return Optional.empty();
    }

    /** tab 补全用的短名列表。 */
    public static List<String> names() {
        List<String> names = new ArrayList<>(values().length);
        for (Difficulty difficulty : values()) {
            names.add(difficulty.id);
        }
        return names;
    }
}
