package com.neomoyelle.levelscale.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.neomoyelle.levelscale.LevelScale;
import com.neomoyelle.levelscale.LevelScaleClientConfig;
import com.neomoyelle.levelscale.LevelScaleConfig;
import com.neomoyelle.levelscale.MobLevels;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

/**
 * 铭牌的真实渲染：在实体渲染完之后，用字体在世界空间里再画一版。
 *
 * <p>为什么不用 {@code setCustomName}：那是原版命名牌的通道，写进去就等于抢了玩家的命名权，
 * 而且名字是全场唯一的一份，没法按「每个玩家自己的等级」分别染色。这里改成
 * 独立渲染 + 独立网络包，命名牌完全归玩家所有。</p>
 *
 * <p><b>为什么挂在 {@link RenderLevelStageEvent} 而不是 {@code RenderLivingEvent}</b>：
 * {@code RenderLivingEvent.Post} 只在实体走原版 {@code LivingEntityRenderer} 时触发。
 * GeckoLib（生于混沌 Born in Chaos 全系列）、多数用自定义渲染器的模组生物压根不走那条路径，
 * 结果就是「它们的等级/词条都在，但头顶什么都不显示」。改成在关卡渲染的
 * {@code AFTER_ENTITIES} 阶段自己遍历实体画，就和对方用什么渲染器完全无关。</p>
 *
 * <p>位置照抄原版命名牌的变换：取 {@link EntityAttachment#NAME_TAG} 的挂点、向上 0.5，
 * 再做一个面向相机的 billboard 与 {@code 0.025} 的缩放。如果这只生物本来就有可见的命名牌，
 * 铭牌会再抬高 0.30 格，保证两行文字不会压在命名牌上。</p>
 */
@EventBusSubscriber(modid = LevelScale.MODID, value = Dist.CLIENT)
public final class NameplateRenderer {

    /** 两行之间的行距（字体坐标，缩放前的单位）。 */
    private static final int LINE_GAP = 10;

    /**
     * 原版命名牌存在时铭牌要抬多高（格）。
     *
     * <p>原版名字从锚点 +0.5 处向上长，字高 9px × 0.025 = 0.225 格，加背景约 0.23 格。
     * 抬 0.30 正好在名字顶端再留 0.07 格的空隙，贴得紧但不叠字。</p>
     */
    private static final double TAG_STACK_OFFSET = 0.30;

    /** 玩家尺寸，作为「1.0 倍铭牌」的参照。 */
    private static final float REF_WIDTH = 0.6F;
    private static final float REF_HEIGHT = 1.8F;

    /** 一行字在世界里的高度（字体 9px × 0.025），放大后需要把锚点往上补多少用得到。 */
    private static final double LINE_WORLD_HEIGHT = 0.225;

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        if (!LevelScaleConfig.NAMEPLATE_ENABLED.get()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        double limit = LevelScaleConfig.NAMEPLATE_RENDER_DISTANCE.get();
        double limitSqr = limit * limit;

        // 用原版共用的 bufferSource：AFTER_ENTITIES 阶段实体的几何已经 flush 完，
        // 这里画完统一 endBatch，顺序和深度遮挡都和原版命名牌一致。
        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();
        boolean any = false;

        for (Entity candidate : minecraft.level.entitiesForRendering()) {
            if (!(candidate instanceof LivingEntity entity)) {
                continue;
            }
            ClientNameplates.Plate plate = ClientNameplates.get(entity.getId());
            if (plate == null) {
                continue;
            }
            if (entity.isInvisible()) {
                continue;
            }
            // 距离按相机位置算（不是按玩家位置），第三人称拉远时铭牌不会提前消失
            if (entity.position().distanceToSqr(camera) > limitSqr) {
                continue;
            }
            if (!shouldShow(minecraft, entity)) {
                continue;
            }

            Vec3 tagOffset = entity.getAttachments()
                    .getNullable(EntityAttachment.NAME_TAG, 0, entity.getViewYRot(partialTick));
            if (tagOffset == null) {
                continue;
            }
            // 原版命名牌的显示条件必须对齐，否则玩家的等级行会和名字画在同一个 y 上
            boolean showsVanillaName = entity.shouldShowName()
                    || (entity.hasCustomName() && entity == minecraft.crosshairPickEntity);
            // 位置必须按 partialTick 插值：实体坐标每 tick 才更新一次，
            // 直接读 getX()/getY() 会让铭牌以 20Hz 步进，看起来就是「一顿一顿」，
            // 和帧率完全对不上。原版实体渲染走的就是 xOld → getX() 的插值。
            double px = Mth.lerp(partialTick, entity.xOld, entity.getX());
            double py = Mth.lerp(partialTick, entity.yOld, entity.getY());
            double pz = Mth.lerp(partialTick, entity.zOld, entity.getZ());

            // 字号跟着生物大小走：玩家 0.6 x 1.8 作为 1.0 倍，取宽高比例的较小值
            // （宽而扁的怪不会被撑成一条横幅），再夹在上下限之间。小鸡、蜘蛛等小体型也会被兜住。
            float sizeScale = sizeScale(entity);
            // 等级行是「从锚点往下长」的，放大后会往下扎进模型头顶，
            // 所以锚点要按「多出来的那部分字高」整体抬高，让文字底边始终停在同一个高度。
            double baseY = py + tagOffset.y + 0.5
                    - LINE_WORLD_HEIGHT * (sizeScale - 1.0)
                    + (showsVanillaName ? TAG_STACK_OFFSET : 0.0);

            PoseStack pose = event.getPoseStack();
            pose.pushPose();
            pose.translate(px + tagOffset.x - camera.x,
                    baseY - camera.y,
                    pz + tagOffset.z - camera.z);
            pose.mulPose(event.getCamera().rotation());
            pose.scale(0.025F * sizeScale, -0.025F * sizeScale, 0.025F * sizeScale);
            Matrix4f matrix = pose.last().pose();

            drawPlate(minecraft, entity, plate, matrix, buffer, sizeScale);
            pose.popPose();
            any = true;
        }

        // 无论有没有画，都收尾一次，避免 Tesselator 的 builder 挂在半成品状态
        buffer.endBatch();
    }

    /**
     * 铭牌字号相对玩家（1.0 倍）的倍数。
     *
     * <p>两路算完取大值，谁更能反映「看得见的那个大小」就用谁：</p>
     * <ul>
     *     <li><b>出厂尺寸 × 视觉缩放</b>：{@code 类型尺寸 × scale 属性 × 幼年系数}。
     *         这条路不看姿势，所以蹲下 / 游泳 / 鞘翅滑翔时铭牌大小不会跟着来回跳；
     *         原版的 {@code generic.scale} 属性（以及所有走这条路的缩放模组）都在这里被吃到。</li>
     *     <li><b>实际碰撞箱</b>：Pehkui 这类直接改写碰撞箱的模组不走 scale 属性，
     *         它们放大 / 缩小的结果只有碰撞箱知道，所以在两路里取较大的那个兜住。</li>
     * </ul>
     *
     * <p>每一路都取「宽 / 0.6」与「高 / 1.8」的<b>较小值</b>：宽而扁的生物（蜘蛛、鱿鱼）按高度算，
     * 高而瘦的生物（末影人）按宽度算，字块始终贴着模型本体，不会一条横幅戳出去。</p>
     */
    private static float sizeScale(LivingEntity entity) {
        if (!LevelScaleClientConfig.SIZE_FOLLOWS_ENTITY.get()) {
            return 1.0F;
        }
        // 1) 出厂尺寸 × 视觉缩放（scale 属性 + 幼年系数），与姿势无关
        EntityDimensions base = entity.getType().getDimensions();
        float visual = entity.getScale() * entity.getAgeScale();
        float byVisual = Math.min(base.width() * visual / REF_WIDTH, base.height() * visual / REF_HEIGHT);

        // 2) 真实碰撞箱（含姿势、以及自行改写尺寸的模组）
        float byBox = Math.min(entity.getBbWidth() / REF_WIDTH, entity.getBbHeight() / REF_HEIGHT);

        // 3) Pehkui：模型尺寸和碰撞箱是两套设置，模型放大而碰撞箱不动时只有它能看出来
        float[] pehkui = PehkuiCompat.modelScale(entity);
        float byPehkui = Math.min(base.width() * pehkui[0] / REF_WIDTH,
                base.height() * pehkui[1] / REF_HEIGHT);

        float min = (float) (double) LevelScaleClientConfig.SIZE_MIN.get();
        float max = (float) (double) LevelScaleClientConfig.SIZE_MAX.get();
        return Mth.clamp(Math.max(byVisual, Math.max(byBox, byPehkui)), min, Math.max(min, max));
    }

    /** 这只实体该不该显示铭牌（玩家分支 + 客户端显示范围配置）。 */
    private static boolean shouldShow(Minecraft minecraft, LivingEntity entity) {
        // 玩家：只给「别人」画，且只画等级。自己的铭牌没有意义（经验条上就写着），
        // 由客户端配置 showOtherPlayers 控制显示 / 隐藏；
        // 蹲下时整体隐藏，跟原版「潜行会被忽略」的观感对齐。
        boolean isPlayer = entity instanceof Player;
        if (isPlayer) {
            if (entity == minecraft.player) {
                return false;
            }
            if (!LevelScaleClientConfig.SHOW_OTHER_PLAYERS.get()) {
                return false;
            }
            return !(LevelScaleClientConfig.HIDE_PLAYER_WHEN_SNEAKING.get()
                    && ((Player) entity).isCrouching());
        }

        // 显示范围：准星指向的怪给全套信息，其它被看到的怪默认只给等级。
        boolean targeted = minecraft.crosshairPickEntity == entity;
        boolean showEntries = targeted
                ? LevelScaleClientConfig.CROSSHAIR_DETAILS.get()
                : LevelScaleClientConfig.ALL_ENTRIES.get();
        boolean showGear = targeted
                ? LevelScaleClientConfig.CROSSHAIR_DETAILS.get()
                : LevelScaleClientConfig.ALL_GEAR.get();
        return targeted || LevelScaleClientConfig.ALL_LEVELS.get() || showEntries || showGear;
    }

    /** 三行：装备/武器 → 加成词条 → 等级（等级钉在锚点上，其余往上长）。 */
    private static void drawPlate(Minecraft minecraft, LivingEntity entity, ClientNameplates.Plate plate,
                                  Matrix4f matrix, MultiBufferSource buffer, float sizeScale) {
        boolean isPlayer = entity instanceof Player;
        boolean targeted = minecraft.crosshairPickEntity == entity;

        Component title = title(plate);
        if (LevelScaleClientConfig.DEBUG_SIZE.get()) {
            // 排查开关：直接写清楚「算出来的倍数」和「它看到的碰撞箱」，不用翻日志
            title = title.copy().append(Component.literal(String.format(" [x%.2f bb%.2fx%.2f sc%.2f]",
                    sizeScale, entity.getBbWidth(), entity.getBbHeight(), entity.getScale())));
        }
        boolean showEntries = !isPlayer && (targeted
                ? LevelScaleClientConfig.CROSSHAIR_DETAILS.get() : LevelScaleClientConfig.ALL_ENTRIES.get());
        boolean showGear = !isPlayer && (targeted
                ? LevelScaleClientConfig.CROSSHAIR_DETAILS.get() : LevelScaleClientConfig.ALL_GEAR.get());
        Component entries = showEntries ? entries(plate.entries()) : null;
        // 第三行：装备与武器。和上两行完全分开渲染，用颜色区分两组：
        // 装备偏冷蓝、武器偏金，中间用「｜」隔断，一眼能看出是两回事。
        Component gear = showGear ? gear(plate.gear()) : null;

        Font font = minecraft.font;
        int background = ((int) (minecraft.options.getBackgroundOpacity(0.25F) * 255.0F)) << 24;

        // 排版方向：向下是 +Y（字体坐标），所以所有附加行都往 <b>负方向</b> 叠，
        // 等级这行始终钉在原版命名牌的位置不动，装备/词条往上长 —— 这样无论有多少行，
        // 文字都只会离生物越来越高，绝不会压到模型身上，也不会因为行数变化让等级跳位置。
        if (gear != null) {
            int linesAbove = entries != null ? 2 : 1;
            drawLine(font, gear, 0xFFFFFFFF, -(float) (LINE_GAP * linesAbove), matrix, buffer, background);
        }
        if (entries != null) {
            drawLine(font, entries, 0xFFAAAAAA, (float) -LINE_GAP, matrix, buffer, background);
        }
        drawLine(font, title, levelColor(plate), 0.0F, matrix, buffer, background);
    }

    /** 退出世界时把缓存清掉。 */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientNameplates.clear();
    }

    private static Component title(ClientNameplates.Plate plate) {
        return Component.translatable(
                plate.tier() == MobLevels.Tier.ELITE.ordinal()
                        ? "levelscale.name.level.elite"
                        : "levelscale.name.level",
                plate.level());
    }

    /**
     * 颜色按「这只怪的等级 − 本机玩家等级」三档：
     * 明显更强红色、接近白色、明显更弱灰色。阈值与服务端是同一组配置项。
     */
    private static int levelColor(ClientNameplates.Plate plate) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return 0xFFFFFFFF;
        }
        int diff = plate.level() - minecraft.player.experienceLevel;
        if (diff >= LevelScaleConfig.NAMEPLATE_RED_THRESHOLD.get()) {
            return 0xFFFF5555;
        }
        if (diff <= -LevelScaleConfig.NAMEPLATE_GREY_THRESHOLD.get()) {
            return 0xFF9A9A9A;
        }
        return 0xFFFFFFFF;
    }

    /** 把 {@code key=value|key=value} 解析成可翻译的词条行；空串返回 null。 */
    private static Component entries(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        MutableComponent line = Component.empty();
        boolean first = true;
        for (String part : raw.split("\\|")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = part.substring(0, eq);
            String value = part.substring(eq + 1);
            if (!first) {
                line.append(Component.literal(" "));
            }
            line.append(Component.translatable(attrKey(key), value).withStyle(ChatFormatting.GRAY));
            first = false;
        }
        return first ? null : line;
    }

    private static String attrKey(String key) {
        return switch (key) {
            case "max_health" -> "levelscale.name.attr.max_health";
            case "attack_damage" -> "levelscale.name.attr.attack_damage";
            case "armor" -> "levelscale.name.attr.armor";
            case "knockback_resistance" -> "levelscale.name.attr.knockback_resistance";
            case "movement_speed" -> "levelscale.name.attr.movement_speed";
            case "attack_knockback" -> "levelscale.name.attr.attack_knockback";
            // 女仆的三条倍率线（服务端已经把 amount 折成百分比数字）
            case "health_multiplier" -> "levelscale.name.attr.health_multiplier";
            case "damage_multiplier" -> "levelscale.name.attr.damage_multiplier";
            case "armor_multiplier" -> "levelscale.name.attr.armor_multiplier";
            default -> "levelscale.name.attr.other";
        };
    }

    // ------------------------------------------------------------------
    // 装备 / 武器行
    // ------------------------------------------------------------------

    /** 装备文字偏冷蓝，武器文字偏金，两组在视觉上明确分开。 */
    private static final int ARMOR_LABEL_COLOR = 0xFF79C2F2;
    private static final int ARMOR_TEXT_COLOR = 0xFFA9D6F2;
    private static final int WEAPON_LABEL_COLOR = 0xFFE8B05A;
    private static final int WEAPON_TEXT_COLOR = 0xFFFFD08A;

    /**
     * 把 {@code HEAD=id#附魔:等级|MAINHAND=id} 渲染成一行：
     * <pre>装备 铁头盔[保护 II] 铁胸甲[保护 I] ｜ 武器 铁剑[锋利 III]</pre>
     *
     * <p>服务端只发 id，这里按客户端语言翻译成物品名、附魔名；附魔等级用罗马数字。</p>
     */
    private static Component gear(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        MutableComponent armor = Component.empty();
        MutableComponent weapon = Component.empty();

        for (String part : raw.split("\\|")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String slot = part.substring(0, eq);
            String body = part.substring(eq + 1);
            boolean hand = "MAINHAND".equals(slot);
            MutableComponent piece = piece(body, hand ? WEAPON_TEXT_COLOR : ARMOR_TEXT_COLOR);
            if (piece == null) {
                continue;
            }
            MutableComponent target = hand ? weapon : armor;
            if (!target.getString().isEmpty()) {
                target.append(Component.literal(" "));
            }
            target.append(piece);
        }

        MutableComponent line = Component.empty();
        if (!armor.getString().isEmpty()) {
            line.append(Component.translatable("levelscale.name.gear.armor")
                    .withStyle(style -> style.withColor(ARMOR_LABEL_COLOR)));
            line.append(Component.literal(" "));
            line.append(armor);
        }
        if (!weapon.getString().isEmpty()) {
            if (!armor.getString().isEmpty()) {
                line.append(Component.literal(" ｜ ")
                        .withStyle(style -> style.withColor(0xFF6E6E6E)));
            }
            line.append(Component.translatable("levelscale.name.gear.weapon")
                    .withStyle(style -> style.withColor(WEAPON_LABEL_COLOR)));
            line.append(Component.literal(" "));
            line.append(weapon);
        }
        return line.getString().isEmpty() ? null : line;
    }

    /** 单件装备：物品名 + 每条附魔的「附魔名 + 罗马数字」。 */
    private static MutableComponent piece(String body, int color) {
        String[] halves = body.split("#");
        ResourceLocation itemId = parseId(halves.length > 0 ? halves[0] : "");
        if (itemId == null) {
            return null;
        }
        MutableComponent piece = Component.translatable(itemId.toLanguageKey("item"))
                .withStyle(style -> style.withColor(color));

        for (int i = 1; i < halves.length; i++) {
            String[] enchant = halves[i].split(":");
            if (enchant.length < 2) {
                continue;
            }
            ResourceLocation enchantId = parseId(enchant[0] + ":" + enchant[1]);
            int level;
            try {
                level = Integer.parseInt(enchant.length > 2 ? enchant[2] : "1");
            } catch (NumberFormatException exception) {
                level = 1;
            }
            if (enchantId == null) {
                continue;
            }
            piece.append(Component.literal("[").withStyle(style -> style.withColor(0xFF8A8A8A)));
            piece.append(Component.translatable(Util.makeDescriptionId("enchantment", enchantId))
                    .withStyle(style -> style.withColor(0xFFB7E38A)));
            piece.append(Component.literal(roman(level))
                    .withStyle(style -> style.withColor(0xFFB7E38A)));
            piece.append(Component.literal("]").withStyle(style -> style.withColor(0xFF8A8A8A)));
        }
        return piece;
    }

    private static ResourceLocation parseId(String value) {
        try {
            return ResourceLocation.parse(value);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /** 附魔等级转罗马数字（1~10 够用，再高就直接给数字）。 */
    private static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            case 8 -> "VIII";
            case 9 -> "IX";
            case 10 -> "X";
            default -> String.valueOf(level);
        };
    }

    /**
     * 铭牌背景的 render type：纯色 quad，半透明、正常深度测试、不写深度。
     *
     * <p>为什么不直接用 {@code Font} 自带的背景板：它是<b>逐字形</b>画的，每个字形退
     * {@code 0.01} 个单位、并且相邻字形互相重叠 1 像素。半透明叠加时重叠处会二次混色，
     * 远看没事，走近了就是一条条深浅不一的竖纹（「背景色有点怪」的根源）。
     * 自己画一整条背景，颜色一次成型。</p>
     */
    private static final RenderType PLATE_BACKGROUND = RenderType.create(
            "levelscale_plate_background",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            256,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    // 不写深度：铭牌自己之间、以及与实体模型之间不互相污染深度缓冲
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .createCompositeState(false)
    );

    /** 背景板在字体坐标系里的 z 退让量（{@code +z} 是远离相机），文字画在 z=0。 */
    private static final float BACKGROUND_Z = 0.03F;

    /**
     * 画一行：背景是我们自己的一条 quad，文字用 polygon offset 往相机方向拉一点深度。
     *
     * <p>为什么文字要 polygon offset：字体自带背景只退 {@code 0.01} 个单位，经过
     * {@code scale(0.025)} 之后与字形在深度缓冲里几乎是同一个值 —— 24 位深度在 20~60 格的距离上
     * 分辨不出来，于是随视角变化谁盖谁来回翻（「转一下头字就被底色盖住」）。
     * {@code POLYGON_OFFSET} 的 render type 里带 {@code polygonOffset(-1, -1)}，是在深度值上
     * 直接做偏移，不受精度影响，文字永远压在背景板上，同时仍被不透明方块遮挡。</p>
     */
    private static void drawLine(Font font, Component text, int color, float y,
                                 Matrix4f matrix, MultiBufferSource buffer, int background) {
        float width = font.width(text);
        float x = -width / 2.0F;
        if ((background >>> 24) != 0) {
            drawBackground(matrix, buffer, x, y, width, background);
        }
        font.drawInBatch(text, x, y, color, false, matrix, buffer,
                Font.DisplayMode.POLYGON_OFFSET, 0, LightTexture.FULL_BRIGHT);
    }

    /** 一条背景：横向左右各留 2、纵向上下各留 1（和原版命名牌的边距一致）。 */
    private static void drawBackground(Matrix4f matrix, MultiBufferSource buffer,
                                       float x, float y, float width, int argb) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha == 0) {
            return;
        }
        float left = x - 2.0F;
        float right = x + width + 2.0F;
        float top = y - 1.0F;
        float bottom = y + 10.0F;

        VertexConsumer consumer = buffer.getBuffer(PLATE_BACKGROUND);
        // QUADS + NO_CULL，顶点顺序按「左上 → 左下 → 右下 → 右上」
        consumer.addVertex(matrix, left, top, BACKGROUND_Z).setColor(argb);
        consumer.addVertex(matrix, left, bottom, BACKGROUND_Z).setColor(argb);
        consumer.addVertex(matrix, right, bottom, BACKGROUND_Z).setColor(argb);
        consumer.addVertex(matrix, right, top, BACKGROUND_Z).setColor(argb);
    }

    private NameplateRenderer() {
    }
}
