package com.finkkk.sable_quota.client;

import com.finkkk.sable_quota.network.DeleteQuotaStructurePayload;
import com.finkkk.sable_quota.network.OpenQuotaTerminalPayload;
import com.finkkk.sable_quota.network.RequestQuotaTerminalRefreshPayload;
import com.finkkk.sable_quota.network.TerminalStructureEntry;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 物理结构终端客户端界面。
 *
 * <p>功能特性：</p>
 * <ul>
 *     <li>普通玩家查看自身创建的全部物理结构、加载状态与三维坐标，并支持一键复制坐标。</li>
 *     <li>OP 玩家查看全服所有玩家创建的物理结构，支持按“全部玩家 / 仅看自己”切换、实时关键字搜索，
 *         以及二次确认后触发服务端内置的跨维度远程彻底删除机制。</li>
 * </ul>
 */
public final class QuotaTerminalScreen extends Screen {

    private static final int MAX_PANEL_WIDTH = 432;
    private static final int MAX_PANEL_HEIGHT = 296;
    private static final int PANEL_PADDING = 12;
    private static final int ROW_HEIGHT = 40;
    private static final int ROW_GAP = 4;
    private static final int ROW_STRIDE = ROW_HEIGHT + ROW_GAP;
    private static final int SCROLLBAR_WIDTH = 5;
    private static final int ACTION_BUTTON_HEIGHT = 16;
    private static final int COPY_BUTTON_WIDTH = 56;
    private static final int DELETE_BUTTON_WIDTH = 56;
    private static final int ACTION_BUTTON_GAP = 4;

    private static final int COLOR_PANEL_BG = 0xEE131822;
    private static final int COLOR_PANEL_BORDER = 0xFF334155;
    private static final int COLOR_ACCENT_BAR = 0xFF38BDF8;
    private static final int COLOR_LIST_BG = 0xBB0D1119;
    private static final int COLOR_ROW_BG = 0xCC1B2332;
    private static final int COLOR_ROW_HOVER = 0xDD232E42;
    private static final int COLOR_ROW_BORDER = 0xFF2B384F;
    private static final int COLOR_LOADED = 0xFF22C55E;
    private static final int COLOR_UNLOADED = 0xFF64748B;
    private static final int COLOR_COPY_BG = 0xFF1E3A5F;
    private static final int COLOR_COPY_HOVER = 0xFF2563EB;
    private static final int COLOR_DELETE_BG = 0xFF5B1F29;
    private static final int COLOR_DELETE_HOVER = 0xFF991B1B;
    private static final int COLOR_CONFIRM_BG = 0xFFDC2626;
    private static final int COLOR_CONFIRM_HOVER = 0xFFEF4444;

    private OpenQuotaTerminalPayload snapshot;
    private final List<TerminalStructureEntry> filteredEntries = new ArrayList<>();

    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int panelHeight;
    private int listLeft;
    private int listTop;
    private int listWidth;
    private int listHeight;

    private EditBox searchBox;
    private Button scopeToggleButton;
    private String searchQuery = "";
    private boolean onlyOwnFilter = false;
    private double scrollOffset = 0.0;
    private boolean draggingScrollbar = false;

    /** 当前处于“二次确认删除”状态的结构 UUID，避免 OP 误点瞬间删船。 */
    private UUID pendingDeleteId;
    private UUID deletingId;
    private String feedbackMessage = "";
    private boolean feedbackError = false;

    public QuotaTerminalScreen(OpenQuotaTerminalPayload initialSnapshot) {
        super(Component.translatable("screen.sable_quota.terminal.title"));
        this.snapshot = initialSnapshot;
        this.feedbackMessage = initialSnapshot.feedbackMessage();
        this.feedbackError = initialSnapshot.feedbackError();
    }

    /** 服务端回传新快照时原地更新列表与状态提示，保留当前搜索与滚动位置。 */
    public void applySnapshot(OpenQuotaTerminalPayload newSnapshot) {
        this.snapshot = newSnapshot;
        this.deletingId = null;
        this.pendingDeleteId = null;
        if (!newSnapshot.operatorView()) {
            this.onlyOwnFilter = false;
        }
        if (newSnapshot.feedbackMessage() != null && !newSnapshot.feedbackMessage().isBlank()) {
            this.feedbackMessage = newSnapshot.feedbackMessage();
            this.feedbackError = newSnapshot.feedbackError();
        }
        rebuildFilteredEntries();
        if (this.scopeToggleButton != null) {
            this.scopeToggleButton.visible = snapshot.operatorView();
            updateScopeButtonLabel();
        }
    }

    @Override
    protected void init() {
        this.panelWidth = Math.min(this.width - 24, MAX_PANEL_WIDTH);
        this.panelHeight = Math.min(this.height - 24, MAX_PANEL_HEIGHT);
        this.panelLeft = (this.width - this.panelWidth) / 2;
        this.panelTop = (this.height - this.panelHeight) / 2;

        int innerLeft = this.panelLeft + PANEL_PADDING;
        int innerWidth = this.panelWidth - PANEL_PADDING * 2;
        int toolbarY = this.panelTop + 40;
        int refreshWidth = 54;
        int scopeWidth = snapshot.operatorView() ? 76 : 0;
        int spacing = 6;
        int searchWidth = Math.max(80, innerWidth - refreshWidth - spacing
                - (scopeWidth > 0 ? scopeWidth + spacing : 0));

        this.searchBox = new EditBox(
                this.font,
                innerLeft,
                toolbarY,
                searchWidth,
                18,
                Component.translatable("screen.sable_quota.terminal.search_hint"));
        this.searchBox.setHint(Component.translatable("screen.sable_quota.terminal.search_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
        this.searchBox.setMaxLength(64);
        this.searchBox.setValue(this.searchQuery);
        this.searchBox.setResponder(value -> {
            this.searchQuery = value;
            this.pendingDeleteId = null;
            rebuildFilteredEntries();
        });
        addRenderableWidget(this.searchBox);

        int nextButtonX = innerLeft + searchWidth + spacing;
        if (snapshot.operatorView()) {
            this.scopeToggleButton = Button.builder(Component.empty(), button -> {
                this.onlyOwnFilter = !this.onlyOwnFilter;
                this.pendingDeleteId = null;
                updateScopeButtonLabel();
                rebuildFilteredEntries();
            }).bounds(nextButtonX, toolbarY - 1, scopeWidth, 20).build();
            updateScopeButtonLabel();
            addRenderableWidget(this.scopeToggleButton);
            nextButtonX += scopeWidth + spacing;
        } else {
            this.scopeToggleButton = null;
        }

        addRenderableWidget(Button.builder(
                        Component.translatable("screen.sable_quota.terminal.refresh"),
                        button -> requestRefresh())
                .bounds(nextButtonX, toolbarY - 1, refreshWidth, 20)
                .build());

        this.listLeft = innerLeft;
        this.listTop = toolbarY + 25;
        this.listWidth = innerWidth;
        this.listHeight = Math.max(ROW_HEIGHT, this.panelHeight - 108);

        int closeWidth = 64;
        addRenderableWidget(Button.builder(
                        Component.translatable("gui.done"),
                        button -> onClose())
                .bounds(this.panelLeft + this.panelWidth - PANEL_PADDING - closeWidth,
                        this.panelTop + this.panelHeight - PANEL_PADDING - 20,
                        closeWidth,
                        20)
                .build());

        rebuildFilteredEntries();
    }

    private void updateScopeButtonLabel() {
        if (this.scopeToggleButton != null) {
            this.scopeToggleButton.setMessage(Component.translatable(
                    this.onlyOwnFilter
                            ? "screen.sable_quota.terminal.filter_mine"
                            : "screen.sable_quota.terminal.filter_all"));
        }
    }

    private void requestRefresh() {
        this.pendingDeleteId = null;
        PacketDistributor.sendToServer(RequestQuotaTerminalRefreshPayload.INSTANCE);
    }

    private void rebuildFilteredEntries() {
        this.filteredEntries.clear();
        UUID selfId = Minecraft.getInstance().player != null
                ? Minecraft.getInstance().player.getUUID()
                : null;
        String query = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);

        for (TerminalStructureEntry entry : this.snapshot.entries()) {
            if (this.onlyOwnFilter && selfId != null && !entry.ownerId().equals(selfId)) {
                continue;
            }
            if (!query.isEmpty() && !matchesQuery(entry, query)) {
                continue;
            }
            this.filteredEntries.add(entry);
        }
        clampScroll();
    }

    private static boolean matchesQuery(TerminalStructureEntry entry, String query) {
        if (entry.ownerName().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (entry.structureId().toString().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        if (entry.hasLocation()) {
            if (entry.dimension().toLowerCase(Locale.ROOT).contains(query)) {
                return true;
            }
            String coords = entry.x() + " " + entry.y() + " " + entry.z();
            if (coords.contains(query)) {
                return true;
            }
        }
        return false;
    }

    private int maxScroll() {
        int contentHeight = this.filteredEntries.isEmpty()
                ? 0
                : this.filteredEntries.size() * ROW_STRIDE - ROW_GAP + 8;
        return Math.max(0, contentHeight - this.listHeight);
    }

    private void clampScroll() {
        this.scrollOffset = Mth.clamp(this.scrollOffset, 0.0, maxScroll());
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        renderPanelFrame(graphics);
        renderHeader(graphics);
        renderStructureList(graphics, mouseX, mouseY);
        renderFooter(graphics);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderRowTooltip(graphics, mouseX, mouseY);
    }

    private void renderPanelFrame(GuiGraphics graphics) {
        int right = this.panelLeft + this.panelWidth;
        int bottom = this.panelTop + this.panelHeight;

        graphics.fill(this.panelLeft, this.panelTop, right, bottom, COLOR_PANEL_BG);
        graphics.fill(this.panelLeft, this.panelTop, right, this.panelTop + 2, COLOR_ACCENT_BAR);
        graphics.renderOutline(this.panelLeft, this.panelTop, this.panelWidth, this.panelHeight, COLOR_PANEL_BORDER);
    }

    private void renderHeader(GuiGraphics graphics) {
        int left = this.panelLeft + PANEL_PADDING;
        int titleY = this.panelTop + 11;
        graphics.drawString(this.font, this.title, left, titleY, 0xFFF8FAFC, false);

        if (this.snapshot.operatorView()) {
            Component opBadge = Component.translatable("screen.sable_quota.terminal.op_badge");
            int badgeWidth = this.font.width(opBadge) + 8;
            int badgeX = left + this.font.width(this.title) + 8;
            graphics.fill(badgeX, titleY - 1, badgeX + badgeWidth, titleY + 10, 0xFF7C2D12);
            graphics.renderOutline(badgeX, titleY - 1, badgeWidth, 11, 0xFFF59E0B);
            graphics.drawString(this.font, opBadge, badgeX + 4, titleY + 1, 0xFFFDE68A, false);
        }

        String formattedLimit = QuotaService.formatLimit(this.snapshot.viewerLimit());
        Component summary = this.snapshot.operatorView()
                ? Component.translatable(
                        "screen.sable_quota.terminal.summary_op",
                        this.snapshot.entries().size(),
                        this.snapshot.viewerOwned(),
                        formattedLimit)
                : Component.translatable(
                        "screen.sable_quota.terminal.summary_player",
                        this.snapshot.viewerOwned(),
                        formattedLimit);
        graphics.drawString(this.font, summary, left, this.panelTop + 24, 0xFF94A3B8, false);
    }

    private void renderStructureList(GuiGraphics graphics, int mouseX, int mouseY) {
        int listRight = this.listLeft + this.listWidth;
        int listBottom = this.listTop + this.listHeight;

        graphics.fill(this.listLeft, this.listTop, listRight, listBottom, COLOR_LIST_BG);
        graphics.renderOutline(this.listLeft, this.listTop, this.listWidth, this.listHeight, 0xFF223047);

        if (this.filteredEntries.isEmpty()) {
            Component emptyText = this.snapshot.entries().isEmpty()
                    ? Component.translatable("screen.sable_quota.terminal.empty")
                    : Component.translatable("screen.sable_quota.terminal.no_matches");
            int textX = this.listLeft + (this.listWidth - this.font.width(emptyText)) / 2;
            int textY = this.listTop + (this.listHeight - this.font.lineHeight) / 2;
            graphics.drawString(this.font, emptyText, textX, textY, 0xFF64748B, false);
            return;
        }

        int maxScroll = maxScroll();
        int rowLeft = this.listLeft + 4;
        int rowWidth = this.listWidth - 8 - (maxScroll > 0 ? SCROLLBAR_WIDTH + 4 : 0);
        UUID selfId = Minecraft.getInstance().player != null
                ? Minecraft.getInstance().player.getUUID()
                : null;

        graphics.enableScissor(this.listLeft + 1, this.listTop + 1, listRight - 1, listBottom - 1);
        for (int index = 0; index < this.filteredEntries.size(); index++) {
            int rowTop = this.listTop + 4 + index * ROW_STRIDE - (int) this.scrollOffset;
            int rowBottom = rowTop + ROW_HEIGHT;
            if (rowBottom < this.listTop || rowTop > listBottom) {
                continue;
            }
            TerminalStructureEntry entry = this.filteredEntries.get(index);
            boolean rowHovered = isInsideList(mouseX, mouseY)
                    && mouseX >= rowLeft && mouseX < rowLeft + rowWidth
                    && mouseY >= rowTop && mouseY < rowBottom;
            renderEntryRow(graphics, entry, rowLeft, rowTop, rowWidth, rowHovered, mouseX, mouseY, selfId);
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            renderScrollbar(graphics, listRight - SCROLLBAR_WIDTH - 3, this.listTop + 3, this.listHeight - 6, maxScroll);
        }
    }

    private void renderEntryRow(GuiGraphics graphics,
                                TerminalStructureEntry entry,
                                int x, int y, int width,
                                boolean hovered,
                                int mouseX, int mouseY,
                                UUID selfId) {
        graphics.fill(x, y, x + width, y + ROW_HEIGHT, hovered ? COLOR_ROW_HOVER : COLOR_ROW_BG);
        graphics.fill(x, y, x + 3, y + ROW_HEIGHT, entry.loaded() ? COLOR_LOADED : COLOR_UNLOADED);
        graphics.renderOutline(x, y, width, ROW_HEIGHT, COLOR_ROW_BORDER);

        int actionAreaWidth = COPY_BUTTON_WIDTH + (this.snapshot.operatorView()
                ? DELETE_BUTTON_WIDTH + ACTION_BUTTON_GAP : 0);
        int textMaxX = x + width - actionAreaWidth - 10;
        int textX = x + 9;

        // 第一行：加载状态 + 维度 + 三维坐标
        Component statusText = Component.translatable(entry.loaded()
                ? "screen.sable_quota.terminal.status_loaded"
                : "screen.sable_quota.terminal.status_unloaded");
        int statusColor = entry.loaded() ? 0xFF4ADE80 : 0xFF94A3B8;
        graphics.drawString(this.font, statusText, textX, y + 6, statusColor, false);

        int coordX = textX + this.font.width(statusText) + 6;
        Component locationText = formatLocationText(entry);
        drawTrimmedString(graphics, locationText.getString(), coordX, y + 6, textMaxX - coordX, 0xFFF1F5F9);

        // 第二行：所有者名称 + 简短结构 UUID
        boolean isOwn = selfId != null && entry.ownerId().equals(selfId);
        Component ownerLabel = Component.translatable("screen.sable_quota.terminal.owner", entry.ownerName());
        int ownerColor = isOwn ? 0xFF38BDF8 : 0xFFCBD5E1;
        graphics.drawString(this.font, ownerLabel, textX, y + 23, ownerColor, false);

        int uuidX = textX + this.font.width(ownerLabel) + 8;
        String shortUuid = "ID: " + entry.structureId().toString().substring(0, 8);
        drawTrimmedString(graphics, shortUuid, uuidX, y + 23, textMaxX - uuidX, 0xFF64748B);

        // 右侧操作按钮区
        int buttonY = y + (ROW_HEIGHT - ACTION_BUTTON_HEIGHT) / 2;
        int copyX = x + width - 6 - actionAreaWidth;
        boolean copyHovered = isInsideList(mouseX, mouseY)
                && isInsideRect(mouseX, mouseY, copyX, buttonY, COPY_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT);
        Component copyLabel = Component.translatable(entry.hasLocation()
                ? "screen.sable_quota.terminal.copy_coords"
                : "screen.sable_quota.terminal.copy_uuid");
        drawActionButton(graphics, copyX, buttonY, COPY_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT,
                copyHovered ? COLOR_COPY_HOVER : COLOR_COPY_BG, 0xFF60A5FA, copyLabel);

        if (this.snapshot.operatorView()) {
            int deleteX = copyX + COPY_BUTTON_WIDTH + ACTION_BUTTON_GAP;
            boolean isConfirming = entry.structureId().equals(this.pendingDeleteId);
            boolean isDeleting = entry.structureId().equals(this.deletingId);
            boolean deleteHovered = !isDeleting && isInsideList(mouseX, mouseY)
                    && isInsideRect(mouseX, mouseY, deleteX, buttonY, DELETE_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT);
            int bgColor = isDeleting
                    ? 0xFF475569
                    : isConfirming
                    ? (deleteHovered ? COLOR_CONFIRM_HOVER : COLOR_CONFIRM_BG)
                    : (deleteHovered ? COLOR_DELETE_HOVER : COLOR_DELETE_BG);
            int borderColor = isConfirming ? 0xFFFCA5A5 : 0xFFEF4444;
            Component deleteLabel = Component.translatable(isDeleting
                    ? "screen.sable_quota.terminal.deleting"
                    : isConfirming
                    ? "screen.sable_quota.terminal.confirm_delete"
                    : "screen.sable_quota.terminal.delete");
            drawActionButton(graphics, deleteX, buttonY, DELETE_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT,
                    bgColor, borderColor, deleteLabel);
        }
    }

    private void drawActionButton(GuiGraphics graphics, int x, int y, int width, int height,
                                  int bgColor, int borderColor, Component label) {
        graphics.fill(x, y, x + width, y + height, bgColor);
        graphics.renderOutline(x, y, width, height, borderColor);
        int textX = x + (width - this.font.width(label)) / 2;
        int textY = y + (height - this.font.lineHeight) / 2 + 1;
        graphics.drawString(this.font, label, textX, textY, 0xFFFFFFFF, false);
    }

    private void renderScrollbar(GuiGraphics graphics, int x, int y, int trackHeight, int maxScroll) {
        graphics.fill(x, y, x + SCROLLBAR_WIDTH, y + trackHeight, 0x801E293B);
        int totalHeight = this.listHeight + maxScroll;
        int thumbHeight = Math.max(20, (int) ((double) this.listHeight * trackHeight / totalHeight));
        int thumbY = y + (int) ((this.scrollOffset / maxScroll) * (trackHeight - thumbHeight));
        graphics.fill(x, thumbY, x + SCROLLBAR_WIDTH, thumbY + thumbHeight, 0xFF64748B);
    }

    private void renderFooter(GuiGraphics graphics) {
        int left = this.panelLeft + PANEL_PADDING;
        int footerY = this.panelTop + this.panelHeight - PANEL_PADDING - 15;
        int maxTextWidth = this.panelWidth - PANEL_PADDING * 2 - 74;

        if (this.feedbackMessage != null && !this.feedbackMessage.isBlank()) {
            int color = this.feedbackError ? 0xFFF87171 : 0xFF4ADE80;
            drawTrimmedString(graphics, this.feedbackMessage, left, footerY, maxTextWidth, color);
        } else {
            Component countText = Component.translatable(
                    "screen.sable_quota.terminal.footer_count",
                    this.filteredEntries.size(),
                    this.snapshot.entries().size());
            drawTrimmedString(graphics, countText.getString(), left, footerY, maxTextWidth, 0xFF94A3B8);
        }
    }

    private void renderRowTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!isInsideList(mouseX, mouseY)) {
            return;
        }
        TerminalStructureEntry hovered = findEntryAt(mouseX, mouseY);
        if (hovered == null) {
            return;
        }

        // 鼠标停留在右侧按钮区域时不遮挡按钮文字。
        int maxScroll = maxScroll();
        int rowLeft = this.listLeft + 4;
        int rowWidth = this.listWidth - 8 - (maxScroll > 0 ? SCROLLBAR_WIDTH + 4 : 0);
        int actionAreaWidth = COPY_BUTTON_WIDTH + (this.snapshot.operatorView()
                ? DELETE_BUTTON_WIDTH + ACTION_BUTTON_GAP : 0);
        if (mouseX >= rowLeft + rowWidth - actionAreaWidth - 8) {
            return;
        }

        List<Component> lines = new ArrayList<>(3);
        lines.add(Component.literal("UUID: " + hovered.structureId()).withStyle(ChatFormatting.AQUA));
        lines.add(Component.translatable("screen.sable_quota.terminal.owner", hovered.ownerName())
                .withStyle(ChatFormatting.GRAY));
        if (hovered.hasLocation()) {
            lines.add(Component.literal(hovered.dimension() + "  [" + hovered.x() + ", "
                    + hovered.y() + ", " + hovered.z() + "]").withStyle(ChatFormatting.YELLOW));
        }
        graphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
    }

    private void drawTrimmedString(GuiGraphics graphics, String text, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 8) {
            return;
        }
        String trimmed = this.font.width(text) > maxWidth
                ? this.font.plainSubstrByWidth(text, Math.max(0, maxWidth - this.font.width("..."))) + "..."
                : text;
        graphics.drawString(this.font, trimmed, x, y, color, false);
    }

    private Component formatLocationText(TerminalStructureEntry entry) {
        if (!entry.hasLocation()) {
            return Component.translatable("screen.sable_quota.terminal.unknown_location");
        }
        String dimLabel = switch (entry.dimension()) {
            case "minecraft:overworld" -> Component.translatable("screen.sable_quota.terminal.dim_overworld").getString();
            case "minecraft:the_nether" -> Component.translatable("screen.sable_quota.terminal.dim_nether").getString();
            case "minecraft:the_end" -> Component.translatable("screen.sable_quota.terminal.dim_end").getString();
            default -> entry.dimension();
        };
        return Component.literal(dimLabel + "  [" + entry.x() + ", " + entry.y() + ", " + entry.z() + "]");
    }

    private TerminalStructureEntry findEntryAt(double mouseX, double mouseY) {
        int maxScroll = maxScroll();
        int rowLeft = this.listLeft + 4;
        int rowWidth = this.listWidth - 8 - (maxScroll > 0 ? SCROLLBAR_WIDTH + 4 : 0);
        if (mouseX < rowLeft || mouseX >= rowLeft + rowWidth) {
            return null;
        }
        int relativeY = (int) (mouseY - (this.listTop + 4) + this.scrollOffset);
        if (relativeY < 0) {
            return null;
        }
        int index = relativeY / ROW_STRIDE;
        int offsetInRow = relativeY % ROW_STRIDE;
        if (index < 0 || index >= this.filteredEntries.size() || offsetInRow >= ROW_HEIGHT) {
            return null;
        }
        return this.filteredEntries.get(index);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && isInsideList(mouseX, mouseY)) {
            int maxScroll = maxScroll();
            int scrollbarX = this.listLeft + this.listWidth - SCROLLBAR_WIDTH - 3;
            if (maxScroll > 0 && mouseX >= scrollbarX - 2 && mouseX <= scrollbarX + SCROLLBAR_WIDTH + 2) {
                this.draggingScrollbar = true;
                updateScrollFromMouse(mouseY);
                return true;
            }

            if (handleRowButtonClick(mouseX, mouseY)) {
                return true;
            }
            this.pendingDeleteId = null;
        } else if (button == 0) {
            this.pendingDeleteId = null;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private boolean handleRowButtonClick(double mouseX, double mouseY) {
        int maxScroll = maxScroll();
        int rowLeft = this.listLeft + 4;
        int rowWidth = this.listWidth - 8 - (maxScroll > 0 ? SCROLLBAR_WIDTH + 4 : 0);
        int actionAreaWidth = COPY_BUTTON_WIDTH + (this.snapshot.operatorView()
                ? DELETE_BUTTON_WIDTH + ACTION_BUTTON_GAP : 0);

        for (int index = 0; index < this.filteredEntries.size(); index++) {
            int rowTop = this.listTop + 4 + index * ROW_STRIDE - (int) this.scrollOffset;
            if (mouseY < rowTop || mouseY >= rowTop + ROW_HEIGHT) {
                continue;
            }

            TerminalStructureEntry entry = this.filteredEntries.get(index);
            int buttonY = rowTop + (ROW_HEIGHT - ACTION_BUTTON_HEIGHT) / 2;
            int copyX = rowLeft + rowWidth - 6 - actionAreaWidth;
            if (isInsideRect(mouseX, mouseY, copyX, buttonY, COPY_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT)) {
                playClickSound();
                this.pendingDeleteId = null;
                copyEntryLocationOrUuid(entry);
                return true;
            }

            if (this.snapshot.operatorView()) {
                int deleteX = copyX + COPY_BUTTON_WIDTH + ACTION_BUTTON_GAP;
                if (isInsideRect(mouseX, mouseY, deleteX, buttonY, DELETE_BUTTON_WIDTH, ACTION_BUTTON_HEIGHT)) {
                    if (entry.structureId().equals(this.deletingId)) {
                        return true;
                    }
                    playClickSound();
                    if (entry.structureId().equals(this.pendingDeleteId)) {
                        this.pendingDeleteId = null;
                        this.deletingId = entry.structureId();
                        this.feedbackMessage = Component.translatable("screen.sable_quota.terminal.deleting_status")
                                .getString();
                        this.feedbackError = false;
                        PacketDistributor.sendToServer(new DeleteQuotaStructurePayload(entry.structureId()));
                    } else {
                        this.pendingDeleteId = entry.structureId();
                        this.feedbackMessage = Component.translatable("screen.sable_quota.terminal.confirm_hint")
                                .getString();
                        this.feedbackError = true;
                    }
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    private void copyEntryLocationOrUuid(TerminalStructureEntry entry) {
        Minecraft minecraft = Minecraft.getInstance();
        if (entry.hasLocation()) {
            String coords = entry.x() + " " + entry.y() + " " + entry.z();
            minecraft.keyboardHandler.setClipboard(coords);
            this.feedbackMessage = Component.translatable("screen.sable_quota.terminal.copied_coords", coords)
                    .getString();
        } else {
            minecraft.keyboardHandler.setClipboard(entry.structureId().toString());
            this.feedbackMessage = Component.translatable(
                    "screen.sable_quota.terminal.copied_uuid",
                    entry.structureId().toString().substring(0, 8)).getString();
        }
        this.feedbackError = false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.draggingScrollbar = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScrollbar && button == 0) {
            updateScrollFromMouse(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    private void updateScrollFromMouse(double mouseY) {
        int maxScroll = maxScroll();
        if (maxScroll <= 0) {
            return;
        }
        double trackTop = this.listTop + 3;
        double trackHeight = this.listHeight - 6;
        double fraction = Mth.clamp((mouseY - trackTop) / trackHeight, 0.0, 1.0);
        this.scrollOffset = fraction * maxScroll;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (isInsideList(mouseX, mouseY) && maxScroll() > 0) {
            this.scrollOffset -= scrollY * 18.0;
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private boolean isInsideList(double mouseX, double mouseY) {
        return mouseX >= this.listLeft && mouseX < this.listLeft + this.listWidth
                && mouseY >= this.listTop && mouseY < this.listTop + this.listHeight;
    }

    private static boolean isInsideRect(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    private static void playClickSound() {
        Minecraft.getInstance().getSoundManager()
                .play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}
