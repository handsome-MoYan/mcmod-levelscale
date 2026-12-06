package com.neomoyelle.levelscale.client;

import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * 配置界面接入：把 NeoForge 自带的 {@link ConfigurationScreen} 注册给本模组。
 *
 * <p>为什么需要这一步：NeoForge 只在它自己的模组上注册了这个屏幕，其它模组要自己注册，
 * 否则「模组列表 → 选中本模组」右侧的 Config 按钮一直是灰色的
 * （{@code ModListScreen} 里 {@code configButton.active = IConfigScreenFactory.getForMod(...).isPresent()}）。
 * 注册之后玩家不需要额外装 Configured 之类的模组就能改配置。</p>
 *
 * <p>只能在客户端调用：本类引用了客户端专属的 GUI 类，专用服务器上没有这些类。</p>
 */
public final class ClientConfigScreens {

    /**
     * 注册配置屏工厂。
     *
     * <p>{@code ConfigurationScreen} 的构造参数正好是 {@code (ModContainer, Screen parent)}，
     * 与 {@link IConfigScreenFactory#createScreen(ModContainer, net.minecraft.client.gui.screens.Screen)}
     * 一致，所以可以直接用方法引用。同一容器下的 COMMON 与 CLIENT 两份配置会分行列出。</p>
     */
    public static void register(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }

    private ClientConfigScreens() {
    }
}
