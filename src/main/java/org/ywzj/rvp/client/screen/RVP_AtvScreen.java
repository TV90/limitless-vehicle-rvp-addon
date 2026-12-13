package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.render.Base;
import com.sighs.apricityui.screen.ApricityScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import org.ywzj.rvp.client.state.RVP_ClientAtv;
import org.ywzj.rvp.client.util.RVP_LangHelper;
import org.ywzj.rvp.guidance.RVP_AtvBindings;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.custom.CommonAssetsManager;

import java.util.*;

/** 使用改造台同款 Ore 主题。控件由 AUI 挂载，图鉴在画布内按页绘制静态缩略图。 */
public final class RVP_AtvScreen extends ApricityScreen {
    /** 跨界面共享静态模型快照，不保留临时实体。 */
    private final RVP_AtvThumbnails previews = RVP_AtvThumbnails.SHARED;
    /** 仅当前屏幕持有整页底图。 */
    private final RVP_AtvPage sheet = new RVP_AtvPage();
    /** 翻页或搜索时替换队列，避免生成已不可见的条目。 */
    private final RVP_AtvPreviewQueue<Cell> queue = new RVP_AtvPreviewQueue<>();
    /** 已合成页面对应的布局与资源版本。 */
    private RVP_AtvGrid cachedLayout;
    private long cachedRevision;
    private final Map<Key, String> names = new LinkedHashMap<>();
    private final boolean chinese = RVP_LangHelper.isChineseUi();
    private Element grid, vehicleTab, creatureTab, query, selection, heading, pageLabel;
    private List<Key> entries = List.of(), displayed;
    private boolean vehicles = true;
    private String filter = "", status = "", pager = "";
    /** 当前分页与首次可见条目，窗口反复缩放时保持浏览位置。 */
    private int page, size = 1, anchor;
    /** AUI 的矩形以 GUI 为单位，网格内部和命中判断使用基准坐标。 */
    private double unitsPerGui = 1;
    private final List<Cell> cells = new ArrayList<>();

    private record Cell(Key key, int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    public RVP_AtvScreen() {
        // 复用既有 AUI 样式表，仅替换此屏幕独立文档的内容。
        super("screens/rvp_auxiliary_vehicles.html");
        setPauseGame(false);
        CommonAssetsManager.vehicleDataManager().getVehicleData().forEach((id, data) ->
                names.put(new Key(true, id), data.getName() == null ? id.getPath() : data.getName().getString()));
        for (var type : BuiltInRegistries.ENTITY_TYPE) {
            if (RVP_AtvBindings.isCreature(type))
                names.put(new Key(false, BuiltInRegistries.ENTITY_TYPE.getKey(type)), type.getDescription().getString());
        }
    }

    private String tr(String cn, String en) { return chinese ? cn : en; }

    private Element node(Element parent, String tag, String css, String text) {
        var element = getLinkedDocument().createElement(tag);
        element.setClassName(css);
        if (!text.isEmpty()) element.setTextContent(text);
        return parent.appendChild(element);
    }

    private Element button(Element parent, String text, Runnable action) {
        var button = node(parent, "button", "button", text);
        button.addEventListener("click", ignored -> action.run());
        return button;
    }

    @Override protected void init() {
        super.init();
        var doc = getLinkedDocument();
        if (doc == null || doc.body == null) { grid = null; return; }
        var body = doc.body;
        body.setTextContent("");
        // 独立图鉴不使用改造台的场景背景，隔开世界画面和调试文字。
        body.setInlineStyleProperty("background", "#1b1e21");
        // AUI 按浏览器视口布局。宽屏把分类、搜索和分页收进一行，窄屏保留独立操作行。
        boolean wide = doc.getViewport().layoutWidth() >= 900;
        var bar = node(body, "nav", "navbar", "");
        bar.setInlineStyleCssText("display:flex;align-items:center;gap:8px;padding:5px 9px 8px;");
        node(bar, "div", "navbar-brand", tr("ATV  /  图像装订", "ATV  /  Model library"))
                .setInlineStyleCssText("flex:0 0 auto;white-space:nowrap;font-size:16px;");
        var main = node(body, "main", "aux-workspace", "");
        var right = node(main, "section", "card card-accent-green aux-panel", "");
        right.setInlineStyleCssText("flex:1 1 0;min-width:0;");
        var controls = node(wide ? bar : right, "div", wide ? "" : "card-header", "");
        controls.setInlineStyleCssText("display:flex;align-items:center;gap:6px;min-width:0;"
                + (wide ? "flex:1 1 0;" : "padding:3px 5px;"));
        vehicleTab = button(controls, tr("载具", "Vehicles"), () -> changeTab(true));
        creatureTab = button(controls, tr("生物", "Mobs"), () -> changeTab(false));
        query = node(controls, "input", "", "");
        query.setAttribute("placeholder", tr("搜索名称或 ID", "Name or ID"));
        query.setInlineStyleCssText("min-width:0;flex:1 1 0;height:28px;padding:4px 7px;");
        query.setValue(filter);
        query.addEventListener("input", event -> {
            filter = query.getValue();
            refresh();
        });
        grid = node(right, "div", "card-body", "");
        grid.setInlineStyleCssText("min-height:0;flex:1 1 0;background:#202428;");
        var footer = node(wide ? bar : right, "div", wide ? "" : "aux-status-row", "");
        footer.setInlineStyleCssText("display:flex;align-items:center;gap:7px;flex:0 0 auto;"
                + (wide ? "white-space:nowrap;" : "padding:3px 5px;"));
        button(footer, "<", () -> turn(-1));
        pageLabel = node(footer, "span", "", "");
        pageLabel.setInlineStyleCssText("min-width:116px;text-align:center;font-size:12px;white-space:nowrap;");
        button(footer, ">", () -> turn(1));
        button(bar, tr("完成", "Done"), this::onClose).setClassName("button button-primary");
        var sidebar = node(main, "aside", "card card-accent-gold aux-panel aux-list-panel", "");
        int sidebarWidth = Math.min(206, Math.max(136, Math.round(doc.getViewport().layoutWidth() * .17f)));
        sidebar.setInlineStyleCssText("width:" + sidebarWidth + "px;flex:0 0 " + sidebarWidth + "px;");
        heading = node(sidebar, "div", "card-header", "");
        var details = node(sidebar, "div", "card-body", "");
        details.setInlineStyleCssText("display:flex;flex-direction:column;gap:8px;min-height:0;flex:1 1 0;");
        selection = node(details, "div", "aux-option-list", "");
        selection.setInlineStyleCssText("overflow-y:auto;flex:1 1 0;min-height:0;");
        node(details, "div", "", tr("点击条目移除。满额时替换最早一项。", "Click to remove. Oldest replaced when full."))
                .setInlineStyleCssText("font-size:12px;color:var(--ore-ink-muted);");
        button(details, tr("全部清空", "Clear all"), () -> RVP_ClientAtv.update(List.of()));
        displayed = null;
        status = pager = "";
        int old = anchor;
        refresh();
        anchor = old;
    }

    private void changeTab(boolean next) {
        if (next == vehicles) return;
        vehicles = next;
        filter = "";
        query.setValue("");
        refresh();
    }

    private void refresh() {
        vehicleTab.setClassName(vehicles ? "button button-primary" : "button");
        creatureTab.setClassName(vehicles ? "button" : "button button-primary");
        String match = filter.strip().toLowerCase(Locale.ROOT);
        entries = names.keySet().stream().filter(k -> k.vehicle() == vehicles)
                .filter(k -> k.id().toString().contains(match) || names.get(k).toLowerCase(Locale.ROOT).contains(match))
                .sorted(Comparator.comparing((Key k) -> names.get(k), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(k -> k.id().toString())).toList();
        anchor = page = 0;
        invalidatePage();
    }

    private void invalidatePage() {
        cachedLayout = null;
        cells.clear();
    }

    private int pages() { return Math.max(1, (entries.size() + size - 1) / size); }

    private void turn(int direction) {
        int next = Math.max(0, Math.min(pages() - 1, page + direction));
        if (next == page) return;
        page = next;
        anchor = page * size;
        invalidatePage();
    }

    private void toggle(Key key) {
        var keys = new ArrayList<>(RVP_ClientAtv.keys());
        if (!keys.remove(key)) keys.add(key);
        RVP_ClientAtv.update(keys);
    }

    private void syncSidebar() {
        var keys = RVP_ClientAtv.keys();
        String label = (RVP_ClientAtv.pending() ? tr("同步中", "Syncing") : tr("已装订", "Saved"))
                + "  " + keys.size() + " / " + RVP_ClientAtv.capacity();
        if (!status.equals(label)) heading.setTextContent(status = label);
        if (keys.equals(displayed)) return;
        displayed = keys;
        selection.setTextContent("");
        if (keys.isEmpty()) node(selection, "span", "aux-option-id", tr("从左侧选择模型", "Pick a model"));
        int i = 0;
        for (var key : keys) {
            var item = button(selection, "", () -> {
                if (RVP_ClientAtv.keys().contains(key)) toggle(key);
            });
            item.setClassName("button aux-option");
            node(item, "span", "aux-option-name", ++i + "   " + names.getOrDefault(key, key.id().getPath()));
            node(item, "span", "aux-option-id", key.id().toString());
        }
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        if (grid != null) syncSidebar();
        super.render(g, mx, my, delta);
        if (grid == null) return;
        var rect = grid.getBoundingClientRect();
        double scale = getLinkedDocument().getViewport().renderScale();
        var layout = RVP_AtvGrid.fit(rect.x * scale, rect.y * scale, rect.width * scale, rect.height * scale,
                minecraft.getWindow().getGuiScale());
        unitsPerGui = layout.unitsPerGui();
        if (layout.width() < 48 || layout.height() < 32) {
            invalidatePage();
            return;
        }
        // 先提交 AUI，再切离屏目标，避免文档的批次意外画进卡片。
        g.flush();
        long now = System.nanoTime();
        if (!layout.equals(cachedLayout) || cachedRevision != previews.revision()) rebuild(layout, now);
        Cell over = null;
        for (var cell : cells) if (cell.contains(mx * unitsPerGui, my * unitsPerGui)) {
            over = cell;
            break;
        }
        // 载具页全程只画物品栏图标，旧快照不会覆盖图标。
        if (!vehicles) updateMobPreviews(layout, now, over);
        // AUI 在正 Z 绘制文档并写深度，保留其前景层坐标。
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(0, 0, Base.getFlatOverlayZ());
            // 只缩放卡片。原生悬停提示和 AUI 输入框仍使用屏幕坐标。
            pose.pushPose();
            try {
                float factor = (float)(1 / unitsPerGui);
                pose.scale(factor, factor, 1);
                sheet.draw(g, layout);
                pose.translate(0, 0, 2);
                // 每帧只重绘悬停框、选中序号和提示。
                var selected = RVP_ClientAtv.keys();
                for (var cell : cells) {
                    int index = selected.indexOf(cell.key);
                    if (index >= 0 || cell == over) drawFeedback(g, cell, index);
                }
                g.flush();
            } finally {
                pose.popPose();
            }
            if (over != null) g.renderTooltip(font, Component.literal(names.get(over.key) + " · " + over.key.id()), mx, my);
        } finally {
            pose.popPose();
        }
    }

    private void updateMobPreviews(RVP_AtvGrid layout, long now, Cell over) {
        // 当前页优先恢复磁盘命中项，限制单帧上传量。实体创建与合成互不嵌套。
        int uploaded = 0;
        while (uploaded < 4 && (uploaded == 0 || System.nanoTime() - now < 1_500_000L)) {
            var cached = queue.takeCached(cell -> previews.onDisk(cell.key));
            if (cached == null) break;
            previews.restore(cached.key);
            repaint(layout, cached);
            uploaded++;
        }
        if (uploaded == 0) {
            var next = queue.poll(now, over);
            if (next != null) {
                if (previews.canBuild(next.key)) {
                    previews.build(next.key);
                    repaint(layout, next);
                    queue.completed(now, System.nanoTime());
                } else queue.add(next);
            }
        }
    }

    private void repaint(RVP_AtvGrid layout, Cell cell) {
        sheet.paint(layout, false, canvas -> {
            // 先擦除整张占位图，防止不同角度的模型叠在一起。
            drawBase(canvas, cell);
            drawLabel(canvas, cell, -1, 0xFFDBE1E8);
            drawPicture(canvas, cell);
        });
    }

    private void rebuild(RVP_AtvGrid layout, long now) {
        cells.clear();
        queue.reset(now);
        size = layout.size();
        page = layout.pageFor(anchor, entries.size());
        String text = (page + 1) + " / " + pages() + "    ·    " + entries.size() + tr(" 项", " models");
        if (!text.equals(pager)) pageLabel.setTextContent(pager = text);
        for (int i = 0; i < size && page * size + i < entries.size(); i++) {
            Key key = entries.get(page * size + i);
            int col = i % layout.columns(), row = i / layout.columns();
            int x = layout.x(col), y = layout.y(row);
            var cell = new Cell(key, x, y, layout.x(col + 1) - x - 2, layout.y(row + 1) - y - 2);
            cells.add(cell);
            // 生物按需生成预览，载具不查磁盘、不创建临时实体。
            if (!key.vehicle() && previews.request(key)) queue.add(cell);
        }
        sheet.paint(layout, true, canvas -> {
            if (cells.isEmpty()) {
                canvas.drawCenteredString(font, tr("没有匹配的模型", "No matches"),
                        layout.left() + layout.width()/2, layout.top() + layout.height()/2, 0xFFDDDDDD);
                return;
            }
            // 合并同层的填充和文字，全部提交后再切换到各自的缩略图纹理。
            canvas.drawManaged(() -> {
                for (var cell : cells) drawBase(canvas, cell);
                for (var cell : cells) drawLabel(canvas, cell, -1, 0xFFDBE1E8);
            });
            for (var cell : cells) drawPicture(canvas, cell);
        });
        cachedRevision = previews.revision();
        cachedLayout = layout;
    }

    private void drawBase(GuiGraphics g, Cell cell) {
        int x = cell.x, y = cell.y, w = cell.w, h = cell.h;
        g.fillGradient(x, y, x+w, y+h, 0xFF43494E, 0xFF282D31);
        g.renderOutline(x, y, w, h, 0xFF62686B);
    }

    private void drawPicture(GuiGraphics g, Cell cell) {
        int x = cell.x, y = cell.y, w = cell.w, h = cell.h;
        if (cell.key.vehicle()) {
            // 直接用本体资源管理器已加载的物品栏图片，无需创建载具或解码文件。
            var display = ClientAssetsManager.INSTANCE.getVehicleDisplay(cell.key.id()).orElse(null);
            var slot = display == null ? null : display.getSlotTexture();
            if (slot != null && minecraft.getTextureManager().getTexture(slot) != MissingTextureAtlasSprite.getTexture()) {
                int side = Math.min(w-2, h-14);
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                try {
                    g.blit(slot, x+(w-side)/2, y+1+(h-14-side)/2, 0f, 0f, side, side, side, side);
                } finally {
                    RenderSystem.disableBlend();
                }
            } else {
                // 缺图条目保留名称、悬停提示及完整点击区域。
                g.drawCenteredString(font, "—", x+w/2, y+h/2-10, 0xFFA2ADB5);
            }
            return;
        }
        if (previews.draw(g, cell.key, x+1, y+1, w-2, h-14)) return;
        g.drawCenteredString(font, previews.has(cell.key) ? "—" : "···", x+w/2, y+h/2-10, 0xFFA2ADB5);
    }

    private void drawLabel(GuiGraphics g, Cell cell, int index, int ink) {
        int x = cell.x, y = cell.y, w = cell.w, h = cell.h;
        g.fill(x+1, y+h-13, x+w-1, y+h-1, index >= 0 ? 0xFF53452E : 0xFF1C2125);
        g.drawCenteredString(font, font.plainSubstrByWidth(names.get(cell.key), w-6), x+w/2, y+h-11, ink);
    }

    private void drawFeedback(GuiGraphics g, Cell cell, int index) {
        int ink = index >= 0 ? 0xFFFFD77D : 0xFFAAF4B2;
        g.renderOutline(cell.x, cell.y, cell.w, cell.h, ink);
        drawLabel(g, cell, index, ink);
        if (index >= 0) {
            g.fill(cell.x+1, cell.y+1, cell.x+16, cell.y+12, 0xFF57462C);
            g.drawCenteredString(font, Integer.toString(index+1), cell.x+8, cell.y+3, ink);
        }
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == 0) for (var cell : cells) if (cell.contains(x * unitsPerGui, y * unitsPerGui)) {
            toggle(cell.key);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        if (!hasControlDown() && cells.stream().anyMatch(c -> c.contains(x * unitsPerGui, y * unitsPerGui))) {
            turn(delta > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override public void removed() {
        invalidatePage();
        sheet.close();
        super.removed();
    }
}
