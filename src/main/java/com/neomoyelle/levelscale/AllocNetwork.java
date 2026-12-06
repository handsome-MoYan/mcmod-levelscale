package com.neomoyelle.levelscale;

import com.neomoyelle.levelscale.client.AllocClientCache;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 升级界面的网络入口：一读一写两个包。
 *
 * <ul>
 *     <li>{@link AllocStatePayload}（服务端 → 客户端）：界面显示用的全部数字；</li>
 *     <li>{@link AllocActionPayload}（客户端 → 服务端）：一次加减 / 洗点 / 请求同步。</li>
 * </ul>
 *
 * <p><b>权威性</b>：客户端任何时候都不改本地数据，只发请求；服务端处理完
 * <b>一定回一包 {@link AllocStatePayload}</b>，界面整体按回包重画。
 * 所以就算界面上的数字因为延迟暂时旧了，下一次点击就会自动对齐。</p>
 *
 * <p>服务端在玩家「等级变化 / 登录 / 重生 / 预分配自动补入」时也会主动推一包
 * （{@link AllocationHandler#apply} 的末尾），界面不必轮询。</p>
 *
 * <p>和 {@link NameplateNetwork} 一样必须<b>两端</b>都注册 codec；处理函数用
 * {@code playToClient} 声明，服务端永远不会执行到客户端那段 lambda。</p>
 */
@EventBusSubscriber(modid = LevelScale.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class AllocNetwork {

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");

        registrar.playToClient(AllocStatePayload.TYPE, AllocStatePayload.STREAM_CODEC,
                (payload, context) ->
                        // 切回主线程再写缓存：网络线程里碰渲染数据会崩
                        context.enqueueWork(() -> AllocClientCache.accept(payload)));

        registrar.playToServer(AllocActionPayload.TYPE, AllocActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> handle(payload, context)));
    }

    /** 客户端请求 → 服务端校验执行 → 回发最新状态。 */
    private static void handle(AllocActionPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        if (payload.action() != AllocActionPayload.ACTION_SYNC) {
            if (!playerEnabled()) {
                return;
            }
            AllocationService.apply(player, payload.line(), payload.action(),
                    payload.amount(), payload.pending());
        }
        sendState(player);
    }

    /** 给玩家推一份最新状态；连接还没建好（极早期登录）时静默跳过。 */
    public static void sendState(ServerPlayer player) {
        if (player == null || player.connection == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player, AllocStatePayload.of(AllocationService.snapshot(player)));
    }

    private static boolean playerEnabled() {
        try {
            return LevelScaleConfig.PLAYER_ENABLED.get();
        } catch (IllegalStateException configNotLoaded) {
            return false;
        }
    }

    private AllocNetwork() {
    }
}
