package com.neomoyelle.levelscale.client;

import com.neomoyelle.levelscale.AllocStatePayload;

import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

import net.neoforged.api.distmarker.Dist;

/**
 * 客户端侧的状态缓存。
 *
 * <p>服务端每推一包就整份替换（不做增量合并，界面永远只显示服务端最新算出的数）。
 * 只保存「最后一次收到的状态」，所以退出存档 / 换服务器时必须清掉，
 * 否则下次进别的世界会先闪一下旧数据。</p>
 */
@EventBusSubscriber(modid = com.neomoyelle.levelscale.LevelScale.MODID, value = Dist.CLIENT)
public final class AllocClientCache {

    private static volatile AllocStatePayload state;

    /** 收到服务端状态：存起来，界面开着就直接刷新。 */
    public static void accept(AllocStatePayload payload) {
        state = payload;
        if (Minecraft.getInstance().screen instanceof AllocationScreen screen) {
            screen.onState(payload);
        }
    }

    /** 最后一次收到的状态，没收到过时为 null。 */
    public static AllocStatePayload state() {
        return state;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        state = null;
    }

    private AllocClientCache() {
    }
}
