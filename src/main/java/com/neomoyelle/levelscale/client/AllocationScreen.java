package com.neomoyelle.levelscale.client;

import java.util.ArrayList;
import java.util.List;

import com.neomoyelle.levelscale.AllocActionPayload;
import com.neomoyelle.levelscale.AllocStatePayload;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 升级 / 加点界面（信息集成页）。
 *
 * <p>从物品栏右上角的「升级」按钮进入，版式仿原版容器界面。
 * 每条属性各带一个减号 / 加号，<b>所有数字都来自 {@link AllocStatePayload}，
 * 本类不做任何计算</b>，只负责排版和发请求 —— 权威永远在服务端。</p>
 *
 * <h2>加减的语义（不需要再手选模式）</h2>
 * <ul>
 *     <li>{@code +}：点数池还有剩余就进正式加点；<b>点数用完（或该线到上限）自动转为预分配</b>；</li>
 *     <li>{@code -}：该线有预分配先退预分配，否则退正式加点；</li>
 *     <li>「每点」列显示的是<b>下一点的实际增益</b>（服务端按当前档位系数算好），跨档会变大，
 *         鼠标悬停可看当前档位与升档间隔；</li>
 *     <li>「重置」需要按住 Shift，未按住时按钮置灰不可点；</li>
 *     <li>Shift ×10、Ctrl ×100。</li>
 * </ul>
 *
 * <h2>高度不够时滚动</h2>
 * <p>面板高度取「内容需要的高度」与「屏幕可用高度」的较小值：放得下就整块居中显示，
 * 放不下就把<b>只读区域（属性行）</b>裁成一个固定高度的滚动窗口 —— 标题、表头、
 * 底部按钮与脚注都钉在原位不动，只有中间的行跟着滚动。滚轮 + 右侧滚动条，
 * 一次滚一行；滚出窗口的行连按钮一起隐藏，不会在窗口外响应点击。</p>
 */
public class AllocationScreen extends Screen {

    /** 面板宽度；比列区宽 12px，右侧留给滚动条，不会压到 +/- 按钮。 */
    private static final int PANEL_W = 322;

    /** 面板高度按行数算：表头 42 + 行数 × 20 + 底部按钮与脚注 46。 */
    private static final int ROW_BOTTOM_PAD = 46;

    /** 还没收到服务端状态时按 8 条线（核心五条 + 三条生存续航）先画个大概。 */
    private static final int FALLBACK_ROWS = 8;

    private static final int ROW_TOP = 42;
    private static final int ROW_H = 20;

    /** 各列的右边界（相对面板左上角）；数字一律右对齐，长度变化也不会压到下一列。 */
    private static final int COL_NAME = 8;
    private static final int COL_ALLOC_R = 106;
    private static final int COL_PRE_R = 154;
    private static final int COL_PER_R = 220;
    private static final int COL_EFFECT_R = 268;
    private static final int COL_MINUS = 274;
    private static final int COL_PLUS = 292;

    /** 滚动条：贴在右侧空白里（按钮到 310 结束，面板右边 321）。 */
    private static final int SCROLL_X = 313;
    private static final int SCROLL_W = 6;
    /** 面板上下至少留出的空隙。 */
    private static final int SCREEN_MARGIN = 16;

    private static final int COLOR_TEXT = 0xFF202020;
    private static final int COLOR_LABEL = 0xFF505050;
    private static final int COLOR_GOOD = 0xFF1D6B1D;
    private static final int COLOR_BAD = 0xFFA01818;
    private static final int COLOR_PRE = 0xFF3A5BA0;
    private static final int COLOR_HINT = 0xFF6A6A6A;

    private int leftPos;
    private int topPos;
    /** 面板高度按当前行数现算，加线 / 减线不用改常量。 */
    private int panelH;
    /** 滚动窗口能显示几行（>= 1）。 */
    private int visibleRows = FALLBACK_ROWS;
    /** 第一行可见行在整张表里的下标。 */
    private int scrollRow = 0;
    /** 最多能滚到第几行（= 总行数 - 可见行数，最小 0 = 不用滚）。 */
    private int maxScroll = 0;

    private final List<Button> minusButtons = new ArrayList<>();
    private final List<Button> plusButtons = new ArrayList<>();
    private Button resetButton;
    private AllocStatePayload state;

    public AllocationScreen() {
        super(Component.translatable("levelscale.ui.title"));
        this.state = AllocClientCache.state();
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    @Override
    protected void init() {
        layout();
        // 每次（重新）打开或窗口缩放都重新要一份，保证数字是服务端当前的
        PacketDistributor.sendToServer(AllocActionPayload.sync());
        buildWidgets();
    }

    /** 服务端回包：整份替换后重新布局并重建控件（行数、置灰状态都可能变）。 */
    public void onState(AllocStatePayload payload) {
        this.state = payload;
        if (this.minecraft == null) {
            return;
        }
        layout();
        clearWidgets();
        buildWidgets();
    }

    /** 行数：以服务端发的为准，没数据时用兜底值。 */
    private int rows() {
        return state == null ? FALLBACK_ROWS : Math.max(1, state.size());
    }

    /**
     * 居中 + 按行数算面板高度，并决定滚动窗口能放几行。
     *
     * <p>{@code neededH} 是「全部行都画出来」需要的高度；屏幕放不下就压成
     * {@code maxH}，此时中间的属性行区域变成滚动窗口。</p>
     */
    private void layout() {
        int rows = rows();
        int neededH = ROW_TOP + rows * ROW_H + ROW_BOTTOM_PAD;
        int maxH = Math.max(ROW_TOP + ROW_H + ROW_BOTTOM_PAD, height - SCREEN_MARGIN);
        panelH = Math.min(neededH, maxH);

        visibleRows = Math.max(1, Math.min(rows, (panelH - ROW_TOP - ROW_BOTTOM_PAD) / ROW_H));
        maxScroll = Math.max(0, rows - visibleRows);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        leftPos = (width - PANEL_W) / 2;
        topPos = (height - panelH) / 2;
    }

    private void buildWidgets() {
        int rows = rows();
        minusButtons.clear();
        plusButtons.clear();

        for (int i = 0; i < rows; i++) {
            final int line = i;
            int rowY = topPos + ROW_TOP + i * ROW_H;

            Button minus = Button.builder(Component.translatable("levelscale.ui.btn.minus"),
                            b -> click(line, AllocActionPayload.ACTION_REMOVE_SMART))
                    .bounds(leftPos + COL_MINUS, rowY, 18, 18)
                    .build();
            Button plus = Button.builder(Component.translatable("levelscale.ui.btn.plus"),
                            b -> click(line, AllocActionPayload.ACTION_ADD_SMART))
                    .bounds(leftPos + COL_PLUS, rowY, 18, 18)
                    .build();

            if (state != null) {
                // 只是视觉提示；真正的夹取在服务端，这里算错最多让按钮多亮一下
                int points = state.alloc().get(i);
                int pending = state.pre().get(i);
                int cap = state.lineCap().get(i);
                plus.active = state.remaining() > 0 ? points < cap : points + pending < cap;
                minus.active = points > 0 || pending > 0;
            } else {
                plus.active = false;
                minus.active = false;
            }

            minusButtons.add(addRenderableWidget(minus));
            plusButtons.add(addRenderableWidget(plus));
        }

        // 底部按钮钉在面板底边：滚动时不动
        int bottomY = topPos + panelH - ROW_BOTTOM_PAD + 8;
        resetButton = Button.builder(Component.translatable("levelscale.ui.reset"), b -> reset())
                .bounds(leftPos + 8, bottomY, 52, 20)
                .build();
        addRenderableWidget(resetButton);

        addRenderableWidget(Button.builder(Component.translatable("levelscale.ui.back"),
                        b -> backToInventory())
                .bounds(leftPos + PANEL_W - 8 - 94, bottomY, 94, 20)
                .build());

        applyScroll();
    }

    /** 把滚动量落到控件上：窗口内的行重新定位，窗口外整行隐藏。 */
    private void applyScroll() {
        for (int i = 0; i < minusButtons.size(); i++) {
            int rel = i - scrollRow;
            boolean shown = rel >= 0 && rel < visibleRows;
            Button minus = minusButtons.get(i);
            Button plus = plusButtons.get(i);
            minus.visible = shown;
            plus.visible = shown;
            if (shown) {
                int y = topPos + ROW_TOP + rel * ROW_H;
                minus.setY(y);
                plus.setY(y);
            }
        }
    }

    // ------------------------------------------------------------------
    // 滚动
    // ------------------------------------------------------------------

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (maxScroll > 0 && scrollY != 0.0) {
            int step = scrollY > 0 ? -1 : 1;
            if (hasShiftDown()) {
                step *= 3;
            }
            int next = Mth.clamp(scrollRow + step, 0, maxScroll);
            if (next != scrollRow) {
                scrollRow = next;
                applyScroll();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // ------------------------------------------------------------------
    // 交互
    // ------------------------------------------------------------------

    /** 智能加减：Shift ×10、Ctrl ×100。 */
    private void click(int line, int action) {
        int step = hasControlDown() ? 100 : hasShiftDown() ? 10 : 1;
        PacketDistributor.sendToServer(new AllocActionPayload(line, action, step, false));
    }

    /** 洗点：必须按住 Shift（未按住时按钮是灰的，这里再挡一次）。 */
    private void reset() {
        if (!hasShiftDown()) {
            return;
        }
        PacketDistributor.sendToServer(
                new AllocActionPayload(-1, AllocActionPayload.ACTION_RESET, 0, false));
    }

    private void backToInventory() {
        if (minecraft != null && minecraft.player != null) {
            minecraft.setScreen(new InventoryScreen(minecraft.player));
        }
    }

    // ------------------------------------------------------------------
    // 绘制
    // ------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 不调用 super：原版会先糊一张模糊背景，这里只要压暗 + 自己的面板
        graphics.fill(0, 0, width, height, 0x99000000);
        panel(graphics, leftPos, topPos, PANEL_W, panelH);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 重置按钮跟着 Shift 实时变灰：按钮的 active 状态每个渲染帧都可以改
        if (resetButton != null) {
            resetButton.active = hasShiftDown();
        }
        super.render(graphics, mouseX, mouseY, partialTick);

        AllocStatePayload data = state;
        if (data == null) {
            graphics.drawString(font, Component.translatable("levelscale.ui.loading"),
                    leftPos + 8, topPos + 8, COLOR_LABEL, false);
            return;
        }

        // 第一行：等级 + 概况（钉在顶部）
        graphics.drawString(font, Component.translatable("levelscale.ui.level", data.level()),
                leftPos + COL_NAME, topPos + 8, COLOR_TEXT, false);
        Component summary = Component.translatable("levelscale.ui.summary",
                data.used(), data.pool(), data.remaining(), data.pending());
        graphics.drawString(font, summary, leftPos + PANEL_W - 8 - font.width(summary),
                topPos + 8, data.remaining() > 0 ? COLOR_TEXT : COLOR_BAD, false);

        // 表头（钉在顶部）
        int headerY = topPos + 28;
        graphics.drawString(font, Component.translatable("levelscale.ui.col.attr"),
                leftPos + COL_NAME, headerY, COLOR_LABEL, false);
        drawRight(graphics, Component.translatable("levelscale.ui.col.alloc"), COL_ALLOC_R, headerY, COLOR_LABEL);
        drawRight(graphics, Component.translatable("levelscale.ui.col.pre"), COL_PRE_R, headerY, COLOR_LABEL);
        drawRight(graphics, Component.translatable("levelscale.ui.col.per"), COL_PER_R, headerY, COLOR_LABEL);
        drawRight(graphics, Component.translatable("levelscale.ui.col.effect"), COL_EFFECT_R, headerY, COLOR_LABEL);
        graphics.fill(leftPos + 6, headerY + 10, leftPos + PANEL_W - 6, headerY + 11, 0xFF8A8A8A);

        // 只画滚动窗口内的行（行高是整块 20px，不会出现半行）
        int hoverRow = -1;
        int first = scrollRow;
        int last = Math.min(data.size(), scrollRow + visibleRows);
        for (int i = first; i < last; i++) {
            int rel = i - scrollRow;
            int rowTop = topPos + ROW_TOP + rel * ROW_H;
            int rowY = rowTop + 5;
            int points = data.alloc().get(i);
            int pending = data.pre().get(i);
            boolean capped = points >= data.lineCap().get(i);

            Component name = Component.translatable("levelscale.attr." + data.keys().get(i));
            graphics.drawString(font, name, leftPos + COL_NAME, rowY, COLOR_TEXT, false);

            // 纯数字不需要翻译，直接字面量
            drawRight(graphics, Component.literal(String.valueOf(points)), COL_ALLOC_R, rowY,
                    capped ? COLOR_GOOD : COLOR_TEXT);
            if (pending > 0) {
                drawRight(graphics, Component.translatable("levelscale.ui.value.plus",
                        String.valueOf(pending)), COL_PRE_R, rowY, COLOR_PRE);
            }
            drawRight(graphics, Component.translatable("levelscale.ui.value.plus",
                    data.perPoint().get(i)), COL_PER_R, rowY, COLOR_LABEL);
            drawRight(graphics, Component.translatable("levelscale.ui.value.plus",
                    data.effect().get(i)), COL_EFFECT_R, rowY, COLOR_GOOD);

            // 「每点」列的悬停热区：显示当前档位与升档间隔
            if (mouseX >= leftPos + COL_PER_R - 70 && mouseX <= leftPos + COL_PER_R
                    && mouseY >= rowTop && mouseY <= rowTop + ROW_H) {
                hoverRow = i;
            }
        }

        // 滚动条：只有放不下时才画
        if (maxScroll > 0) {
            drawScrollbar(graphics, data.size());
        }

        // 脚注：同一位置只画一行，避免两段文字叠在一起（钉在底部）
        Component footer;
        int footerColor = COLOR_HINT;
        if (hasShiftDown()) {
            footer = Component.translatable("levelscale.ui.reset.hint");
            footerColor = COLOR_BAD;
        } else if (data.remaining() <= 0) {
            footer = Component.translatable("levelscale.ui.auto.pre");
            footerColor = COLOR_PRE;
        } else {
            footer = Component.translatable("levelscale.ui.hint");
        }
        graphics.drawString(font, footer, leftPos + 8, topPos + panelH - 14, footerColor, false);

        if (hoverRow >= 0) {
            // 档位说明在客户端拼：服务端只发「第几档 / 系数 / 步长」，语言跟着客户端走
            Component tierText = data.tierEnabled()
                    ? Component.translatable("levelscale.ui.tier",
                    data.tier().get(hoverRow) + 1, data.tierMult().get(hoverRow), data.tierStep())
                    : Component.translatable("levelscale.ui.tier.off");
            graphics.renderTooltip(font,
                    Component.translatable("levelscale.ui.per.tooltip",
                            Component.translatable("levelscale.ui.value.plus", data.perPoint().get(hoverRow)),
                            tierText),
                    mouseX, mouseY);
        }
    }

    /** 右侧细滚动条：1px 凹槽 + 一块按比例算高度的滑块。 */
    private void drawScrollbar(GuiGraphics graphics, int totalRows) {
        int trackTop = topPos + ROW_TOP;
        int trackBottom = trackTop + visibleRows * ROW_H;

        graphics.fill(leftPos + SCROLL_X, trackTop, leftPos + SCROLL_X + SCROLL_W, trackBottom, 0xFF8B8B8B);
        graphics.fill(leftPos + SCROLL_X, trackTop, leftPos + SCROLL_X + 1, trackBottom, 0xFF555555);

        int trackH = trackBottom - trackTop;
        int thumbH = Math.max(8, trackH * visibleRows / Math.max(1, totalRows));
        int travel = trackH - thumbH;
        int thumbY = trackTop + (maxScroll == 0 ? 0 : travel * scrollRow / maxScroll);

        graphics.fill(leftPos + SCROLL_X + 1, thumbY, leftPos + SCROLL_X + SCROLL_W - 1, thumbY + thumbH,
                0xFFE8E8E8);
        graphics.fill(leftPos + SCROLL_X + 1, thumbY, leftPos + SCROLL_X + SCROLL_W - 1, thumbY + 1, 0xFFFFFFFF);
    }

    private void drawRight(GuiGraphics graphics, Component text, int rightX, int y, int color) {
        graphics.drawString(font, text, leftPos + rightX - font.width(text), y, color, false);
    }

    /** 仿原版 GUI 的浅灰面板：底色 + 上左提亮 + 下右压暗。 */
    private static void panel(GuiGraphics graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + h, 0xFFC6C6C6);
        graphics.fill(x, y, x + w, y + 1, 0xFFFFFFFF);
        graphics.fill(x, y, x + 1, y + h, 0xFFFFFFFF);
        graphics.fill(x, y + h - 1, x + w, y + h, 0xFF555555);
        graphics.fill(x + w - 1, y, x + w, y + h, 0xFF555555);
        graphics.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFFFFFFFF);
        graphics.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xFF8B8B8B);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
