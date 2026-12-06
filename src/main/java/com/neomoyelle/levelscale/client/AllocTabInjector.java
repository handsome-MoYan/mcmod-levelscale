package com.neomoyelle.levelscale.client;

import com.neomoyelle.levelscale.LevelScale;
import com.neomoyelle.levelscale.LevelScaleConfig;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * 在原版物品栏右侧挂一个「升级」按钮（自己实现的标签，不依赖 L2 库）。
 *
 * <p>做法和 L2Tabs 的思路一致但更简单：<b>不写 mixin</b>，
 * 只在 {@link ScreenEvent.Init.Post} 里判断当前界面是不是 {@link InventoryScreen}，
 * 是就把一个普通 {@link Button} 加进界面的控件表。</p>
 *
 * <p>为什么加 {@code Button} 就够：{@code ScreenEvent.Init.addListener} 会把它塞进
 * {@code screen.children}，原版的点击分发和 render 都会自动带上它，
 * 尤其是原版背包重新打开（返回物品栏）时会重新触发 Init 事件，按钮自然就回来了。</p>
 *
 * <p>坐标用 {@code getGuiLeft() + getXSize()} 相对计算，所以 GUI 缩放、窗口大小变化都不用管。
 * 位置压在<b>物品栏贴图自身的右上角</b>（贴图内，不伸到面板外面）：
 * 原版那块只有边框和底色，2×2 合成格 / 成品格都在更下方，不会挡到任何槽位。</p>
 */
@EventBusSubscriber(modid = LevelScale.MODID, value = Dist.CLIENT)
public final class AllocTabInjector {

    /** 按钮尺寸：够放「升级」两个字；高度压到 14，能整块塞进贴图上边那条留白。 */
    private static final int WIDTH = 26;
    private static final int HEIGHT = 14;

    /** 距贴图右边缘 / 上边缘的距离（贴图边框 4px，正好贴着内沿）。 */
    private static final int MARGIN_RIGHT = 4;
    private static final int MARGIN_TOP = 4;

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof InventoryScreen screen)) {
            return;
        }
        // 玩家侧整体关掉时（playerEnabled=false）入口也一起藏起来，避免点了没反应
        if (!playerEnabled()) {
            return;
        }
        Button tab = Button.builder(Component.translatable("levelscale.ui.tab"),
                        b -> Minecraft.getInstance().setScreen(new AllocationScreen()))
                .bounds(screen.getGuiLeft() + screen.getXSize() - MARGIN_RIGHT - WIDTH,
                        screen.getGuiTop() + MARGIN_TOP,
                        WIDTH, HEIGHT)
                .build();
        event.addListener(tab);
    }

    private static boolean playerEnabled() {
        try {
            return LevelScaleConfig.PLAYER_ENABLED.get();
        } catch (IllegalStateException configNotLoaded) {
            return true;
        }
    }

    private AllocTabInjector() {
    }
}
