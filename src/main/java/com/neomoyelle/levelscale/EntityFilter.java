package com.neomoyelle.levelscale;

import java.util.List;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 实体过滤：把配置里的字符串列表当「白/黑名单」用。
 *
 * <p>支持三种写法，查询成本极低（列表通常只有几项）：</p>
 * <ul>
 *     <li>{@code "modid:entity"} —— 精确匹配一个实体；</li>
 *     <li>{@code "modid"} / {@code "modid:*"} —— 匹配整个模组；</li>
 *     <li>{@code "*"} —— 匹配一切（一般只在调试时用）。</li>
 * </ul>
 *
 * <p>这是和其它生物模组联动的唯一接口：不需要写任何兼容代码，也不需要对方提供 API，
 * 只要把实体 id 填进配置就能改变它在等级系统里的角色。</p>
 */
public final class EntityFilter {

    /** 配置项里是否命中这个实体 id。 */
    public static boolean matches(ModConfigSpec.ConfigValue<List<? extends String>> config,
                                  ResourceLocation id) {
        return id != null && matches(config.get(), id);
    }

    public static boolean matches(List<? extends String> entries, ResourceLocation id) {
        if (id == null || entries == null || entries.isEmpty()) {
            return false;
        }
        String namespace = id.getNamespace();
        String path = id.toString();
        for (String raw : entries) {
            if (raw == null) {
                continue;
            }
            String entry = raw.trim();
            if (entry.isEmpty()) {
                continue;
            }
            if (entry.equals("*")) {
                return true;
            }
            if (entry.endsWith(":*")) {
                if (namespace.equals(entry.substring(0, entry.length() - 2))) {
                    return true;
                }
                continue;
            }
            if (entry.indexOf(':') < 0) {
                if (namespace.equals(entry)) {
                    return true;
                }
                continue;
            }
            if (path.equals(entry)) {
                return true;
            }
        }
        return false;
    }

    private EntityFilter() {
    }
}
