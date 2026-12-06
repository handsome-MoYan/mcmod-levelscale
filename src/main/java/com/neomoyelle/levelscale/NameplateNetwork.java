package com.neomoyelle.levelscale;

import com.neomoyelle.levelscale.client.ClientNameplates;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 铭牌同步包的注册入口（通用侧）。
 *
 * <p>必须在<b>两端</b>都注册 codec：服务端要用 {@code sendToPlayersTrackingEntity} 发包，
 * 没注册过的自定义包会被拒。所以注册放在通用类里，处理函数用 {@code playToClient} 声明，
 * 服务端永远不会走到处理逻辑，也就不会去碰客户端类。</p>
 */
@EventBusSubscriber(modid = LevelScale.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class NameplateNetwork {

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(NameplatePayload.TYPE, NameplatePayload.STREAM_CODEC,
                NameplateNetwork::handle);
    }

    private static void handle(NameplatePayload payload, IPayloadContext context) {
        // 切回主线程再写缓存，避免在 netty 线程里碰渲染数据
        context.enqueueWork(() -> ClientNameplates.accept(payload));
    }

    private NameplateNetwork() {
    }
}
