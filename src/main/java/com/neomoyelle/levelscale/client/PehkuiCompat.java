package com.neomoyelle.levelscale.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.world.entity.LivingEntity;

/**
 * 可选的 Pehkui 兼容：读它的缩放值，让铭牌跟着模型一起变大变小。
 *
 * <p>为什么不能只靠碰撞箱：Pehkui 把「模型尺寸」和「碰撞箱尺寸」拆成了不同的 scale type
 * （{@code MODEL_WIDTH} / {@code MODEL_HEIGHT} 与 {@code HITBOX_WIDTH} / {@code HITBOX_HEIGHT}），
 * 玩家完全可以把模型放大而碰撞箱不变。这种情况下碰撞箱算出来的铭牌永远是原大小，
 * 视觉上就是「模型变大了、字没变」。</p>
 *
 * <p>这里用反射读 {@code ScaleTypes}，<b>不建立硬依赖</b>：没装 Pehkui 时
 * {@link #init()} 直接失败并把 {@code unavailable} 置位，之后每次调用只是一次布尔判断。
 * Pehkui 的 API 一旦改动也只是静默退回「按碰撞箱算」，不会崩游戏。</p>
 */
final class PehkuiCompat {

    /** 初始化过（成功或失败的结论都算）。 */
    private static boolean initialized;
    /** 反射句柄；为 null 表示不可用。 */
    private static Object baseType;
    private static Object modelWidthType;
    private static Object modelHeightType;
    private static Method getScaleData;
    private static Method getScale;

    /** 模型宽 / 高相对「出厂尺寸」的倍数乘在一起；不可用时返回 1。 */
    static float[] modelScale(LivingEntity entity) {
        if (!initialized) {
            init();
        }
        if (baseType == null) {
            return ONE;
        }
        try {
            float base = scaleOf(baseType, entity);
            float width = base * scaleOf(modelWidthType, entity);
            float height = base * scaleOf(modelHeightType, entity);
            return new float[] {width, height};
        } catch (Throwable throwable) {
            // API 变动 / 实体还没注册 scale data：退回到碰撞箱那一路
            baseType = null;
            return ONE;
        }
    }

    private static final float[] ONE = {1.0F, 1.0F};

    private static float scaleOf(Object type, LivingEntity entity) throws Exception {
        if (type == null) {
            return 1.0F;
        }
        Object data = getScaleData.invoke(type, entity);
        if (data == null) {
            return 1.0F;
        }
        Object value = getScale.invoke(data);
        return value instanceof Float f && f > 0.0F ? f : 1.0F;
    }

    private static void init() {
        initialized = true;
        try {
            Class<?> types = Class.forName("virtuoel.pehkui.api.ScaleTypes");
            Class<?> data = Class.forName("virtuoel.pehkui.api.ScaleData");
            baseType = field(types, "BASE");
            modelWidthType = field(types, "MODEL_WIDTH");
            modelHeightType = field(types, "MODEL_HEIGHT");
            getScaleData = types.getMethod("getScaleData", net.minecraft.world.entity.Entity.class);
            getScale = data.getMethod("getScale");
            if (baseType == null) {
                return;
            }
        } catch (Throwable throwable) {
            baseType = null;
            modelWidthType = null;
            modelHeightType = null;
        }
    }

    private static Object field(Class<?> owner, String name) {
        try {
            Field field = owner.getField(name);
            return field.get(null);
        } catch (Throwable throwable) {
            return null;
        }
    }

    private PehkuiCompat() {
    }
}
