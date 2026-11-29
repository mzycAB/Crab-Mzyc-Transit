package com.nanchangmetro.client;

import com.nanchangmetro.data.PidsTimeStyle;
import com.nanchangmetro.net.PidsTimeStylePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * 石斧右键 PIDS 打开的「PIDS时间样式」。
 * <p>
 * 版式和「站名设定」UI 完全一致：全屏深色底 + 四边细框、标题居中、按钮大小和站名 UI 相同、
 * 选中的按钮描一圈白边。界面上只有标题和两个按钮，没有多余说明文字。
 * <p>
 * 这是<b>全局</b>设定：退出 UI（Esc）时发给服务端，服务端改掉世界里所有 PIDS 的时间样式
 * 并广播给所有客户端。
 */
public class PidsTimeStyleScreen extends Screen {

    // 和 StationNameConfigScreen 完全相同的尺寸参数，保证按钮大小一致。
    private static final int LABEL_WIDTH = 72;
    private static final int GAP = 10;
    private static final int ROW_HEIGHT = 20;
    private static final int TITLE_Y = 32;

    private final BlockPos pos;

    private int style;
    private Button gameButton;
    private Button realButton;
    private boolean applied;

    private PidsTimeStyleScreen(BlockPos pos, int style) {
        super(Component.literal("PIDS时间样式"));
        this.pos = pos;
        this.style = PidsTimeStyle.clamp(style);
    }

    /** 由 PIDS 方块在客户端调用。 */
    public static void open(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        minecraft.setScreen(new PidsTimeStyleScreen(pos, PidsTimeStyle.clientStyle()));
    }

    @Override
    protected void init() {
        int buttonWidth = buttonWidth();
        int totalWidth = buttonWidth * 2 + GAP;
        int startX = (this.width - totalWidth) / 2;
        int y = this.height / 2 - ROW_HEIGHT / 2;

        gameButton = Button.builder(Component.literal("游戏时间"),
                        button -> style = PidsTimeStyle.GAME_TIME)
                .bounds(startX, y, buttonWidth, ROW_HEIGHT)
                .build();
        realButton = Button.builder(Component.literal("现实时间"),
                        button -> style = PidsTimeStyle.REAL_TIME)
                .bounds(startX + buttonWidth + GAP, y, buttonWidth, ROW_HEIGHT)
                .build();
        addRenderableWidget(gameButton);
        addRenderableWidget(realButton);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);

        // 和站名 UI 同一套全屏底与边框。
        guiGraphics.fill(0, 0, this.width, this.height, 0xD0101010);
        guiGraphics.fill(0, 0, this.width, 1, 0xFF606060);
        guiGraphics.fill(0, this.height - 1, this.width, this.height, 0xFF606060);
        guiGraphics.fill(0, 0, 1, this.height, 0xFF606060);
        guiGraphics.fill(this.width - 1, 0, this.width, this.height, 0xFF606060);

        guiGraphics.drawCenteredString(this.font, this.title, this.width / 2, TITLE_Y, 0xFFFFFF);

        // 1.20.4 的 Screen#renderables 是 private，只能走公开的 children() 再筛 Renderable
        for (GuiEventListener child : this.children()) {
            if (child instanceof Renderable renderable) {
                renderable.render(guiGraphics, mouseX, mouseY, partialTick);
            }
        }

        outline(guiGraphics, style == PidsTimeStyle.REAL_TIME ? realButton : gameButton);
    }

    /** 控件列宽：和站名 UI 同一公式。 */
    private int contentWidth() {
        return Math.max(280, Math.min(this.width - 48, 720));
    }

    /** 按钮宽度：和站名 UI 的颜色按钮完全一样（三个按钮平分一行的宽度）。 */
    private int buttonWidth() {
        return Math.max(64, (contentWidth() - LABEL_WIDTH - GAP * 2) / 3);
    }

    private static void outline(GuiGraphics guiGraphics, Button button) {
        int x = button.getX();
        int y = button.getY();
        int width = button.getWidth();
        int height = button.getHeight();
        int color = 0xFFFFFFFF;
        guiGraphics.fill(x, y, x + width, y + 1, color);
        guiGraphics.fill(x, y + height - 1, x + width, y + height, color);
        guiGraphics.fill(x, y, x + 1, y + height, color);
        guiGraphics.fill(x + width - 1, y, x + width, y + height, color);
    }

    @Override
    public void onClose() {
        applyAndClose();
        super.onClose();
    }

    /** 兜底：被其他界面顶掉 / 世界退出时也只提交一次。 */
    @Override
    public void removed() {
        applyAndClose();
        super.removed();
    }

    private void applyAndClose() {
        if (applied) {
            return;
        }
        applied = true;
        if (Minecraft.getInstance().player == null) {
            return;
        }
        try {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                    new PidsTimeStylePacket(pos, style));
        } catch (Throwable ignored) {
            // 网络不可用时保持原样式，不崩客户端。
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
