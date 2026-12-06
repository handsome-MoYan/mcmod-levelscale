package com.neomoyelle.levelscale.client;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.neomoyelle.levelscale.NameplatePayload;

/**
 * 客户端铭牌缓存：实体 id → 等级 / 档位 / 词条串。
 *
 * <p>服务端只推数据不渲染，渲染完全在 {@link NameplateRenderer} 里做。
 * 缓存以实体 id 为键：退出世界时整个清空，实体卸载后 id 会被复用、新包直接覆盖，
 * 所以不需要监听实体移除事件。</p>
 */
public final class ClientNameplates {

    /** 一条铭牌数据。{@code tier} 是 {@code MobLevels.Tier} 的序号。 */
    public record Plate(int level, int tier, String entries, String gear) {
    }

    private static final Map<Integer, Plate> CACHE = new ConcurrentHashMap<>();

    /** 收到同步包时调用（已在主线程）。 */
    public static void accept(NameplatePayload payload) {
        CACHE.put(payload.entityId(), new Plate(
                payload.level(), payload.tier(), payload.entries(), payload.gear()));
    }

    public static Plate get(int entityId) {
        return CACHE.get(entityId);
    }

    /** 退出世界时清空，避免上一局的残留数据糊到新世界的同 id 实体上。 */
    public static void clear() {
        CACHE.clear();
    }

    private ClientNameplates() {
    }
}
