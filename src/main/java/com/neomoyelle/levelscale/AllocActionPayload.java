package com.neomoyelle.levelscale;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 升级界面的操作包：客户端 → 服务端。
 *
 * <p>界面只发「我想对第几行做什么」，<b>点数、上限、剩余全部由服务端重新校验</b>
 * （{@link AllocationService#apply}），客户端传来的 amount 只是一个请求值，
 * 改包最多让操作被夹到合法范围内，不可能凭空多出点数。</p>
 *
 * <p>动作码直接引用 {@link AllocationService} 的常量，避免两边各写一套数字漂移。
 * 界面用 {@link #ACTION_ADD_SMART} / {@link #ACTION_REMOVE_SMART}：
 * 点数没用完自动进正式表，用完了自动转预分配。</p>
 *
 * @param line     {@link ScaleAttributes#PLAYER} 的下标，RESET / SYNC 时传 -1
 * @param action   动作码
 * @param amount   请求的点数
 * @param pending  true = 强制改预分配表（智能动作忽略此值）
 */
public record AllocActionPayload(int line, int action, int amount, boolean pending)
        implements CustomPacketPayload {

    /** 加点（指定正式表）。 */
    public static final int ACTION_ADD = AllocationService.ACTION_ADD;

    /** 退点（指定正式表）。 */
    public static final int ACTION_REMOVE = AllocationService.ACTION_REMOVE;

    /** 直接设值（界面暂未使用，留给以后做输入框）。 */
    public static final int ACTION_SET = AllocationService.ACTION_SET;

    /** 洗点。 */
    public static final int ACTION_RESET = AllocationService.ACTION_RESET;

    /** 智能加点：正式表吃不下就自动进预分配。 */
    public static final int ACTION_ADD_SMART = AllocationService.ACTION_ADD_SMART;

    /** 智能退点：有预分配先退预分配。 */
    public static final int ACTION_REMOVE_SMART = AllocationService.ACTION_REMOVE_SMART;

    /** 只要一份最新状态，不做修改（打开界面时发一次）。 */
    public static final int ACTION_SYNC = 4;

    public static final CustomPacketPayload.Type<AllocActionPayload> TYPE =
            new CustomPacketPayload.Type<>(
                    ResourceLocation.fromNamespaceAndPath(LevelScale.MODID, "alloc_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AllocActionPayload> STREAM_CODEC =
            StreamCodec.of(AllocActionPayload::write, AllocActionPayload::read);

    /** 请求一次状态同步。 */
    public static AllocActionPayload sync() {
        return new AllocActionPayload(-1, ACTION_SYNC, 0, false);
    }

    private static void write(RegistryFriendlyByteBuf buf, AllocActionPayload payload) {
        buf.writeVarInt(payload.line + 1);
        buf.writeVarInt(payload.action);
        buf.writeVarInt(Math.max(0, Math.min(AllocationService.MAX_AMOUNT, payload.amount)));
        buf.writeBoolean(payload.pending);
    }

    private static AllocActionPayload read(RegistryFriendlyByteBuf buf) {
        int line = buf.readVarInt() - 1;
        int action = buf.readVarInt();
        int amount = buf.readVarInt();
        boolean pending = buf.readBoolean();
        return new AllocActionPayload(line, action, amount, pending);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
