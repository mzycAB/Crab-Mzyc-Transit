package com.nanchangmetro.client;

import com.nanchangmetro.block.BlockNcmStationNameWall;
import com.nanchangmetro.block.StationNameGrid;
import com.nanchangmetro.block.TileEntityNcmStationName;
import com.nanchangmetro.net.StationNameConfigPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 石斧右键打开的「站名设定」。
 * <p>
 * <b>全屏界面</b>（铺满整块屏幕，不是居中一个小窗）：标题在最上面，
 * 下面「缩放」「颜色」「RGB」三行按屏幕高度均分，控件撑满中间那一整列的宽度。
 * 退出 UI（Esc）时才把修改发给服务端；服务端会在聊天栏回复「UI操作成功 / UI操作失败」。
 * <p>
 * <b>颜色模式</b>（四个按钮同样大小，选中的那个描白边）：
 * <ul>
 *   <li>方块颜色（按钮上直接写「白色 / 灰色 / 黑色」）：用方块本身的颜色；</li>
 *   <li>车站：跟随 MTR 车站颜色；</li>
 *   <li>线路：跟随该站台所属线路的颜色（和吊板色带同一套规则）；</li>
 *   <li>RGB：点输入框右边的「应用」才算选中；不足 6 位在最前面补 0，
 *       空着当 {@code 000000}（和 MTR 一样按十六进制数处理）。</li>
 * </ul>
 * 只在输入框里打字<b>不会</b>偷偷把模式切成 RGB —— 必须点「应用」，
 * 否则「填了字但没应用」和「想用方块颜色」在界面上看不出区别。
 */
public class StationNameConfigScreen extends Screen {

    /** 标签列宽（「缩放 / 颜色 / RGB」这三个小标题）。 */
    private static final int LABEL_WIDTH = 72;
    /** 控件之间的横向间隙。 */
    private static final int GAP = 10;
    /** 按钮 / 输入框统一高度。 */
    private static final int ROW_HEIGHT = 20;
    /** 标题顶边。 */
    private static final int TITLE_Y = 32;

    private final BlockPos pos;
    private final BlockNcmStationNameWall.NameColor defaultColor;
    private final int initialScale;
    private final int initialRgb;

    private int mode;
    private EditBox scaleBox;
    private EditBox rgbBox;
    private Button defaultButton;
    private Button stationButton;
    private Button routeButton;
    private Button applyButton;
    private boolean applied;

    private StationNameConfigScreen(BlockPos pos, BlockNcmStationNameWall.NameColor defaultColor,
                                    int scale, int mode, int rgb) {
        super(Component.literal("站名设定"));
        this.pos = pos;
        this.defaultColor = defaultColor;
        this.initialScale = scale;
        this.initialRgb = rgb;
        this.mode = mode;
    }

    /** 由方块在客户端调用；读<b>整块牌子</b>当前的设定作为初值。 */
    public static void open(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        BlockState state = minecraft.level.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockNcmStationNameWall block)
                || !state.hasProperty(HorizontalDirectionalBlock.FACING)) {
            return;
        }
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);

        // 吸附在一起的牌子共用一份设定：和渲染器一样读「左下角那一格」的缩放 / 颜色模式 / RGB。
        // 读被点中的那一格是不对的 —— 点上面那格 / 下面那格会看到不同的值，像在各调各的。
        int scale = TileEntityNcmStationName.DEFAULT_SCALE;
        int mode = TileEntityNcmStationName.COLOR_DEFAULT;
        int rgb = 0xFFFFFF;
        BlockPos anchor = StationNameGrid.anchor(minecraft.level, pos, block, facing);
        if (minecraft.level.getBlockEntity(anchor) instanceof TileEntityNcmStationName tileEntity) {
            scale = tileEntity.scalePercent();
            mode = tileEntity.colorMode();
            rgb = tileEntity.rgb();
        }
        minecraft.setScreen(new StationNameConfigScreen(pos, block.color(), scale, mode, rgb));
    }

    @Override
    protected void init() {
        // 窗口缩放会重新调用 init：保留用户已经输入的内容，不要退回初始值。
        String scaleValue = scaleBox != null ? scaleBox.getValue() : Integer.toString(initialScale);
        String rgbValue = rgbBox != null ? rgbBox.getValue()
                : String.format("%06X", initialRgb & 0xFFFFFF);

        int labelX = contentLeft() + LABEL_WIDTH;
        int scaleY = rowY(0);
        int colorY = rowY(1);
        int rgbY = rowY(2);
        int buttonWidth = buttonWidth();

        scaleBox = new EditBox(this.font, labelX, scaleY, 140, ROW_HEIGHT, Component.empty());
        scaleBox.setMaxLength(4);
        scaleBox.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        scaleBox.setValue(scaleValue);
        addRenderableWidget(scaleBox);

        // 方块颜色 / 车站 / 线路：三个按钮完全一样大，横向排开。
        defaultButton = Button.builder(Component.literal(defaultColor.label()),
                        button -> selectMode(TileEntityNcmStationName.COLOR_DEFAULT))
                .bounds(labelX, colorY, buttonWidth, ROW_HEIGHT)
                .build();
        stationButton = Button.builder(Component.literal("车站"),
                        button -> selectMode(TileEntityNcmStationName.COLOR_STATION))
                .bounds(labelX + buttonWidth + GAP, colorY, buttonWidth, ROW_HEIGHT)
                .build();
        routeButton = Button.builder(Component.literal("线路"),
                        button -> selectMode(TileEntityNcmStationName.COLOR_ROUTE))
                .bounds(labelX + (buttonWidth + GAP) * 2, colorY, buttonWidth, ROW_HEIGHT)
                .build();
        addRenderableWidget(defaultButton);
        addRenderableWidget(stationButton);
        addRenderableWidget(routeButton);

        // RGB 输入框吃满剩下的宽度，「应用」按钮尺寸和上面三个一致、右端对齐。
        int rgbWidth = Math.max(80, contentWidth() - LABEL_WIDTH - buttonWidth - GAP);
        rgbBox = new EditBox(this.font, labelX, rgbY, rgbWidth, ROW_HEIGHT, Component.empty());
        rgbBox.setMaxLength(6);
        rgbBox.setFilter(text -> text.matches("[0-9a-fA-F]*"));
        rgbBox.setValue(rgbValue);
        addRenderableWidget(rgbBox);

        applyButton = Button.builder(Component.literal("应用"), button -> applyRgb())
                .bounds(labelX + rgbWidth + GAP, rgbY, buttonWidth, ROW_HEIGHT)
                .build();
        addRenderableWidget(applyButton);
    }

    private void selectMode(int newMode) {
        mode = newMode;
    }

    /**
     * 「应用」= 选中 RGB 模式。顺手把补满 0 的 6 位值回写到输入框，
     * 这样点了之后看到的就是真正会生效的颜色（{@code F00} → {@code 000F00}）。
     */
    private void applyRgb() {
        Integer rgb = parseRgb(rgbBox.getValue());
        if (rgb == null) {
            return;
        }
        rgbBox.setValue(String.format("%06X", rgb));
        mode = TileEntityNcmStationName.COLOR_RGB;
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);

        // 全屏：整块屏幕都是这个界面，边框贴着屏幕四边。
        guiGraphics.fill(0, 0, this.width, this.height, 0xD0101010);
        guiGraphics.fill(0, 0, this.width, 1, 0xFF606060);
        guiGraphics.fill(0, this.height - 1, this.width, this.height, 0xFF606060);
        guiGraphics.fill(0, 0, 1, this.height, 0xFF606060);
        guiGraphics.fill(this.width - 1, 0, this.width, this.height, 0xFF606060);

        guiGraphics.drawCenteredString(this.font, this.title, this.width / 2, TITLE_Y, 0xFFFFFF);

        int left = contentLeft();
        // 三行的小标题都和各自控件竖直居中对齐（控件 20 高、字高 9）。
        guiGraphics.drawString(this.font, "缩放", left, rowY(0) + 6, 0xFFFFFF, false);
        guiGraphics.drawString(this.font, "颜色", left, rowY(1) + 6, 0xFFFFFF, false);
        guiGraphics.drawString(this.font, "RGB", left, rowY(2) + 6, 0xFFFFFF, false);
        guiGraphics.drawString(this.font, "%",
                scaleBox.getX() + scaleBox.getWidth() + 6, rowY(0) + 6, 0xFFFFFF, false);

        // 1.20.4 的 Screen#renderables 是 private，只能走公开的 children() 再筛 Renderable
        for (GuiEventListener child : this.children()) {
            if (child instanceof Renderable renderable) {
                renderable.render(guiGraphics, mouseX, mouseY, partialTick);
            }
        }

        if (mode == TileEntityNcmStationName.COLOR_DEFAULT) {
            outline(guiGraphics, defaultButton);
        } else if (mode == TileEntityNcmStationName.COLOR_STATION) {
            outline(guiGraphics, stationButton);
        } else if (mode == TileEntityNcmStationName.COLOR_ROUTE) {
            outline(guiGraphics, routeButton);
        } else {
            outline(guiGraphics, applyButton);
        }
    }

    /** 控件列宽：屏幕两侧各留一点边，最宽 720（再宽按钮就太空了）。 */
    private int contentWidth() {
        return Math.max(280, Math.min(this.width - 48, 720));
    }

    /** 控件列左边：整页水平居中，但控件本身撑满这一列，不是缩在中间一小块。 */
    private int contentLeft() {
        return (this.width - contentWidth()) / 2;
    }

    /**
     * 四个按钮共用的宽度：三个颜色按钮正好平分这一行（右侧和 RGB 行的「应用」对齐）。
     * 不设上限，否则宽屏上颜色按钮会提前结束、和「应用」右端对不齐。
     */
    private int buttonWidth() {
        return Math.max(64, (contentWidth() - LABEL_WIDTH - GAP * 2) / 3);
    }

    /**
     * 第 {@code index} 行（0 缩放 / 1 颜色 / 2 RGB）的顶边。
     * 三行按屏幕高度均分剩下的高度，不会三行挤在画面正中。
     */
    private int rowY(int index) {
        int top = TITLE_Y + ROW_HEIGHT + 24;
        int bottom = Math.max(top + 40, this.height - 56);
        return top + (bottom - top) / 2 * index;
    }

    private static void outline(GuiGraphics guiGraphics, Button button) {
        outline(guiGraphics, button.getX(), button.getY(), button.getWidth(), button.getHeight());
    }

    private static void outline(GuiGraphics guiGraphics, int x, int y, int width, int height) {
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

    /**
     * 兜底：无论 UI 是被 Esc、被其他界面顶掉还是世界退出移除的，都走一次「退出即应用」。
     * {@link #applied} 保证只会发一次包。
     */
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

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        // 极端情况下 removed() 可能在 init() 之前被调用（界面刚创建就被顶掉），此时没有输入框。
        if (scaleBox == null || rgbBox == null) {
            return;
        }

        Integer scale = parseScale(scaleBox.getValue());
        Integer rgb = parseRgb(rgbBox.getValue());
        if (scale == null || (mode == TileEntityNcmStationName.COLOR_RGB && rgb == null)) {
            fail(minecraft);
            return;
        }

        try {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                    new StationNameConfigPacket(
                    pos, scale, mode, rgb == null ? 0xFFFFFF : rgb));
        } catch (Throwable throwable) {
            fail(minecraft);
        }
    }

    private static Integer parseScale(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            return value >= 1 && value <= TileEntityNcmStationName.MAX_RENDER_SCALE ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * RGB 输入框 → 0xRRGGBB。
     * <p>
     * 和 MTR 一样按「十六进制数」处理：不足 6 位就在最前面补 0
     * （{@code F00} → {@code 000F00}、{@code E600} → {@code 00E600}），空着当 {@code 000000}。
     */
    private static Integer parseRgb(String text) {
        String value = text.trim();
        if (value.isEmpty()) {
            return 0;
        }
        if (value.length() > 6) {
            return null;
        }
        if (value.length() < 6) {
            value = "0".repeat(6 - value.length()) + value;
        }
        try {
            return Integer.parseInt(value, 16) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static void fail(Minecraft minecraft) {
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal("UI操作失败"), false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
