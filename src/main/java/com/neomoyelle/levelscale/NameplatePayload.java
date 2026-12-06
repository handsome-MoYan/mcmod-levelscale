package com.neomoyelle.levelscale;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 铭牌同步包：服务端 → 客户端。
 *
 * <p>铭牌不再占用实体的自定义名（那样会和命名牌打架），因此等级与词条必须单独同步。
 * 每只生物每 {@code nameplateRefreshTicks}（默认 40 tick）发一次给正在追踪它的玩家，
 * 包体只有「实体 id + 等级 + 档位 + 词条串」，几十字节，比用实体数据省事得多
 * （用 SynchedEntityData 需要 Mixin 或自建实体类）。</p>
 *
 * <p>词条串形如 {@code max_health=42|attack_damage=2.4|armor=3.0}：服务端只负责算数值，
 * 文案留给客户端按 {@code levelscale.name.attr.*} 翻译 —— 这样颜色也能按每个玩家自己的
 * 等级分别决定，而不是像以前那样只能按「最近的玩家」取一个全局色。</p>
 */
public record NameplatePayload(int entityId, int level, int tier, String entries, String gear)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<NameplatePayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "nameplate"));

    public static final StreamCodec<RegistryFriendlyByteBuf, NameplatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, NameplatePayload::entityId,
                    ByteBufCodecs.VAR_INT, NameplatePayload::level,
                    ByteBufCodecs.VAR_INT, NameplatePayload::tier,
                    ByteBufCodecs.STRING_UTF8, NameplatePayload::entries,
                    ByteBufCodecs.STRING_UTF8, NameplatePayload::gear,
                    NameplatePayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
