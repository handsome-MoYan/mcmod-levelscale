package com.neomoyelle.levelscale;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 升级界面的状态包：服务端 → 客户端。
 *
 * <p>每一行（五条属性）的<b>全部显示数字都由服务端算好</b>，客户端只负责排版。
 * 原因是每点增益 / 档位系数都读 common 配置，而 common 配置不会同步到客户端，
 * 客户端自己算必然和服务端对不上。</p>
 *
 * <p>但<b>文字一律不发</b>：档位、单位这些东西只发数据（第几档、系数、步长、开关），
 * 客户端自己用 {@code Component.translatable} 拼 —— 服务端的语言环境和客户端不一定相同，
 * 在服务端拼中文句子会让英文客户端看到中文。</p>
 *
 * <p>用 {@link StreamCodec#of} 手写读写而不是 {@code composite}：字段是变长列表，
 * 手写一遍反而更短、更不容易在类型推导上出错。</p>
 *
 * @param tierStep    每升一档需要多少点
 * @param tierEnabled 档位系统是否开启
 * @param perPoint    下一点的实际增益（已乘当前档位系数）
 * @param tier        当前落在第几档（从 0 开始）
 * @param tierMult    当前档位系数（已格式化，客户端直接显示）
 */
public record AllocStatePayload(
        int level, int pool, int used, int remaining, int pending,
        int tierStep, boolean tierEnabled,
        List<String> keys, List<Integer> alloc, List<Integer> pre,
        List<String> effect, List<String> perPoint, List<Integer> lineCap,
        List<Integer> tier, List<String> tierMult)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AllocStatePayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "alloc_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AllocStatePayload> STREAM_CODEC =
            StreamCodec.of(AllocStatePayload::write, AllocStatePayload::read);

    /** 由服务端快照转成网络包。 */
    public static AllocStatePayload of(AllocationService.State state) {
        return new AllocStatePayload(state.level(), state.pool(), state.used(),
                state.remaining(), state.pending(),
                state.tierStep(), state.tierEnabled(),
                state.keys(), state.alloc(), state.pre(),
                state.effect(), state.perPoint(), state.lineCap(),
                state.tier(), state.tierMult());
    }

    /** 行数；界面遍历用它，不依赖客户端的属性表。 */
    public int size() {
        return keys.size();
    }

    private static void write(RegistryFriendlyByteBuf buf, AllocStatePayload payload) {
        buf.writeVarInt(payload.level);
        buf.writeVarInt(Math.max(0, payload.pool));
        buf.writeVarInt(Math.max(0, payload.used));
        buf.writeVarInt(payload.remaining);
        buf.writeVarInt(Math.max(0, payload.pending));
        buf.writeVarInt(payload.tierStep);
        buf.writeBoolean(payload.tierEnabled);

        int size = payload.size();
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            buf.writeUtf(payload.keys.get(i));
            buf.writeVarInt(payload.alloc.get(i));
            buf.writeVarInt(payload.pre.get(i));
            buf.writeUtf(payload.effect.get(i));
            buf.writeUtf(payload.perPoint.get(i));
            buf.writeVarInt(payload.lineCap.get(i));
            buf.writeVarInt(payload.tier.get(i));
            buf.writeUtf(payload.tierMult.get(i));
        }
    }

    private static AllocStatePayload read(RegistryFriendlyByteBuf buf) {
        int level = buf.readVarInt();
        int pool = buf.readVarInt();
        int used = buf.readVarInt();
        int remaining = buf.readVarInt();
        int pending = buf.readVarInt();
        int tierStep = buf.readVarInt();
        boolean tierEnabled = buf.readBoolean();

        int size = buf.readVarInt();
        List<String> keys = new ArrayList<>(size);
        List<Integer> alloc = new ArrayList<>(size);
        List<Integer> pre = new ArrayList<>(size);
        List<String> effect = new ArrayList<>(size);
        List<String> perPoint = new ArrayList<>(size);
        List<Integer> lineCap = new ArrayList<>(size);
        List<Integer> tier = new ArrayList<>(size);
        List<String> tierMult = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            keys.add(buf.readUtf());
            alloc.add(buf.readVarInt());
            pre.add(buf.readVarInt());
            effect.add(buf.readUtf());
            perPoint.add(buf.readUtf());
            lineCap.add(buf.readVarInt());
            tier.add(buf.readVarInt());
            tierMult.add(buf.readUtf());
        }
        return new AllocStatePayload(level, pool, used, remaining, pending, tierStep, tierEnabled,
                Collections.unmodifiableList(keys), Collections.unmodifiableList(alloc),
                Collections.unmodifiableList(pre), Collections.unmodifiableList(effect),
                Collections.unmodifiableList(perPoint), Collections.unmodifiableList(lineCap),
                Collections.unmodifiableList(tier), Collections.unmodifiableList(tierMult));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
