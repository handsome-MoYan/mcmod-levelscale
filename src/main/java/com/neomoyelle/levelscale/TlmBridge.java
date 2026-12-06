package com.neomoyelle.levelscale;

import java.lang.reflect.Method;

import net.minecraft.world.entity.Mob;

/**
 * 车万女仆的「女仆经验」桥接层（纯反射，<b>不硬依赖</b>）。
 *
 * <p>车万女仆的 {@code EntityMaid} 上有一对公开方法
 * {@code public int getExperience()} / {@code public void setExperience(int)}，
 * 对应命令 {@code /tlm maid <maid> xp <count>} 里的那个数值。
 * 这一份数值在车万女仆里是「女仆的经验点数」，我们把它直接当成可分配的点数用
 * （见 {@link MaidScaling}）。</p>
 *
 * <p>为什么用反射而不是加编译期依赖：没装车万女仆的整合包里本模组仍要能正常加载。
 * 解析失败（类不在、方法改名）就整体降级为 {@link #available()} = false，
 * {@link MaidScaling} 会自动退回自己的存档键，不会抛异常。</p>
 *
 * <p>结果缓存在静态字段里：只在第一次调用时做一次 {@code Class.forName}，
 * 之后每 2 秒一次的女仆刷新只是两次普通反射调用。</p>
 */
final class TlmBridge {

    /** 车万女仆 EntityMaid 的全限定名。 */
    private static final String MAID_CLASS =
            "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid";

    private static volatile boolean resolved = false;
    private static volatile boolean available = false;
    private static Method getExperience;
    private static Method setExperience;

    /** 车万女仆是否在场且 Api 可用。 */
    static boolean available() {
        resolve();
        return available;
    }

    /** 读女仆经验点数；不可用时返回 {@link Integer#MIN_VALUE} 表示「读不到」。 */
    static int getExperience(Mob mob) {
        resolve();
        if (!available || !MAID_CLASS.equals(mob.getClass().getName())) {
            return Integer.MIN_VALUE;
        }
        try {
            Object value = getExperience.invoke(mob);
            return value instanceof Integer points ? points : Integer.MIN_VALUE;
        } catch (ReflectiveOperationException failure) {
            LevelScale.LOGGER.warn("[{}] 读取女仆经验失败：{}", LevelScale.MOD_NAME, failure.toString());
            available = false;
            return Integer.MIN_VALUE;
        }
    }

    /** 写女仆经验点数，返回是否写成功。 */
    static boolean setExperience(Mob mob, int points) {
        resolve();
        if (!available || !MAID_CLASS.equals(mob.getClass().getName())) {
            return false;
        }
        try {
            setExperience.invoke(mob, points);
            return true;
        } catch (ReflectiveOperationException failure) {
            LevelScale.LOGGER.warn("[{}] 写入女仆经验失败：{}", LevelScale.MOD_NAME, failure.toString());
            available = false;
            return false;
        }
    }

    /** 一次性解析类与方法，失败也打上标记，避免每次调用重复 {@code Class.forName}。 */
    private static void resolve() {
        if (resolved) {
            return;
        }
        synchronized (TlmBridge.class) {
            if (resolved) {
                return;
            }
            try {
                Class<?> maidClass = Class.forName(MAID_CLASS);
                getExperience = maidClass.getMethod("getExperience");
                setExperience = maidClass.getMethod("setExperience", int.class);
                available = true;
            } catch (ClassNotFoundException | NoSuchMethodException missing) {
                available = false;
            } finally {
                resolved = true;
            }
        }
    }

    private TlmBridge() {
    }
}
