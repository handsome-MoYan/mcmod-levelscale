package com.neomoyelle.levelscale;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 客户端侧配置：只管「铭牌怎么显示」，与游戏逻辑 / 数值无关。
 *
 * <p>为什么单独放 CLIENT 而不是 COMMON：这些项（显示哪些行、避让方块、字号）只影响本机画面，
 * 不同玩家的显示器与分辨率不一样，不应该被服务端强制统一；写在 CLIENT 也不会因为服务器
 * 配置不同而出现「我看得见、你看不见」的错位。</p>
 *
 * <p>文件：{@code config/levelscale-client.toml}。</p>
 */
public final class LevelScaleClientConfig {

    public static final ModConfigSpec SPEC;

    // ---------- 显示范围 ----------

    /** 准星指向的生物是否显示全部信息（等级 + 加成 + 装备/武器）。 */
    public static final ModConfigSpec.BooleanValue CROSSHAIR_DETAILS;

    /** 非准星目标（只被看到 / 被渲染）的生物是否显示等级。 */
    public static final ModConfigSpec.BooleanValue ALL_LEVELS;

    /** 非准星目标是否也显示加成词条。 */
    public static final ModConfigSpec.BooleanValue ALL_ENTRIES;

    /** 非准星目标是否也显示装备 / 武器行。 */
    public static final ModConfigSpec.BooleanValue ALL_GEAR;

    /** 是否显示其它玩家的等级铭牌（自己的永远不显示）。 */
    public static final ModConfigSpec.BooleanValue SHOW_OTHER_PLAYERS;

    /** 其它玩家蹲下（潜行）时是否隐藏等级铭牌。 */
    public static final ModConfigSpec.BooleanValue HIDE_PLAYER_WHEN_SNEAKING;

    /** 铭牌字号是否跟随生物大小（大怪大字、小鸡小字）。 */
    public static final ModConfigSpec.BooleanValue SIZE_FOLLOWS_ENTITY;

    /** 跟随生物大小时的缩放上下限（相对玩家 = 1.0）。 */
    public static final ModConfigSpec.DoubleValue SIZE_MIN;
    public static final ModConfigSpec.DoubleValue SIZE_MAX;

    /** 在等级行后面直接写出算出来的铭牌倍数与碰撞箱尺寸，排查「大小没变」用。 */
    public static final ModConfigSpec.BooleanValue DEBUG_SIZE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.comment("""
                铭牌显示范围：默认「准星指向的生物显示全部信息，其它被看到的生物只显示等级」。
                想要全图都显示词条与装备就把下面两个 all* 打开，但屏幕会很花。""")
                .push("scope");

        CROSSHAIR_DETAILS = builder
                .comment("准星指向的生物显示等级 + 加成 + 装备/武器（关闭则只显示等级）")
                .define("crosshairDetails", true);

        ALL_LEVELS = builder
                .comment("非准星目标也显示等级（默认开，保证能看出谁强谁弱）")
                .define("allMobsLevels", true);

        ALL_ENTRIES = builder
                .comment("非准星目标也显示加成词条（默认关，避免满屏数字）")
                .define("allMobsEntries", false);

        ALL_GEAR = builder
                .comment("非准星目标也显示装备 / 武器行（默认关）")
                .define("allMobsGear", false);

        SHOW_OTHER_PLAYERS = builder
                .comment("""
                        显示其它玩家的等级铭牌（默认开）。自己的铭牌永远不显示，
                        因为自己的等级在经验条上已经有了，头顶再挂一行没有意义。""")
                .define("showOtherPlayers", true);

        HIDE_PLAYER_WHEN_SNEAKING = builder
                .comment("""
                        其它玩家蹲下（潜行）时隐藏等级铭牌，默认开：潜行的意义就是不想被注意，
                        头顶还挂一行等级等于白蹲。""")
                .define("hidePlayerWhenSneaking", true);

        builder.pop();

        builder.comment("""
                铭牌大小：原版命名牌是「所有实体统一 0.025 缩放」，和体型无关
                （连 /scale 放大或 Pehkui 缩放都不会让原版名字变大），所以默认也固定字号。
                想玩「大怪大字」再把 nameplateSizeFollowsEntity 打开。""")
                .push("size");

        SIZE_FOLLOWS_ENTITY = builder
                .comment("""
                        铭牌字号跟随生物大小（默认关 = 原版行为：所有实体同一字号）。
                        打开后玩家 0.6 x 1.8 作为 1.0 倍，会读取 generic.scale 属性、碰撞箱
                        以及 Pehkui 的模型缩放，取三者里最大的那个。""")
                .define("nameplateSizeFollowsEntity", false);

        SIZE_MIN = builder
                .comment("跟随时的最小倍数（小鸡 0.4 x 0.7 会被夹到这里，太小就完全看不清）")
                .defineInRange("nameplateSizeMin", 0.5, 0.1, 4.0);

        SIZE_MAX = builder
                .comment("跟随时的最大倍数（末影龙那种尺寸会撞到这里，否则整屏都是字）")
                .defineInRange("nameplateSizeMax", 3.0, 1.0, 10.0);

        DEBUG_SIZE = builder
                .comment("""
                        排查用：在等级行后面写出实际算出来的倍数和碰撞箱宽高，
                        用来确认「大小没变」到底是算出来的就是 1.0，还是根本没生效。""")
                .define("debugNameplateSize", false);

        builder.pop();

        SPEC = builder.build();
    }

    private LevelScaleClientConfig() {
    }
}
