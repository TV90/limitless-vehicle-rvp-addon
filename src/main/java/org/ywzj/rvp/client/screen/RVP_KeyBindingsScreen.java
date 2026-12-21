package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.screen.ApricityScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.vehicle.all.AllKeys;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

/** AUI 只编辑现有 Forge 绑定，不分发载具动作。 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID)
public final class RVP_KeyBindingsScreen extends ApricityScreen {
    /** 窗口缩放后重新挂载的页面。 */
    private Document document;
    /** 当前分类，搜索仅过滤显示，不改变恢复范围。 */
    private List<KeyMapping> keys;
    /** 当前选中的导航按钮。 */
    private Element selected;
    /** 等待录入的动作，没有录入时由 AUI 正常接收输入。 */
    private KeyMapping editing;
    /** 单按修饰键到松开时才提交，期间可以继续输入组合键。 */
    private InputConstants.Key modifier;
    /** 批量恢复需再次点击确认。 */
    private boolean confirming;

    public RVP_KeyBindingsScreen() {
        super("screens/rvp_keys.html");
        setPauseGame(false);
        setShowDefaultBackground(false);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        // 入口不依赖座位、武器或驾驶状态。
        while (RVP_Keys.OPEN_BINDINGS.consumeClick()) {
            if (mc.player != null && mc.screen == null) mc.setScreen(new RVP_KeyBindingsScreen());
        }
    }

    @Override
    protected void init() {
        super.init();
        document = getLinkedDocument();
        if (document == null) return;
        editing = null;
        selected = null;
        // 和设备面板一样，按实际像素补足 AUI 虚拟视口缩小时的中文字号。
        double scale = document.getViewport().renderScale() * minecraft.getWindow().getGuiScale();
        double factor = Math.max(1, .98 / scale);
        el("frame").setInlineStyleProperty("--base", Math.round(18 * factor) + "px");
        el("frame").setInlineStyleProperty("--detail", Math.round(15 * factor) + "px");
        el("frame").setInlineStyleProperty("--heading", Math.round(23 * factor) + "px");
        el("title").setTextContent(label("title"));
        el("done").setTextContent(I18n.get("gui.done"));
        el("done").addEventListener("click", e -> onClose());
        el("search").setAttribute("placeholder", label("search"));
        el("search").addEventListener("input", e -> renderRows(true));
        el("reset").addEventListener("click", e -> resetGroup());

        // 只读注册分组，全部 RVP 不包括本体，避免连带重置驾驶操作。
        var groups = RVP_Keys.Group.values();
        var all = Arrays.stream(groups).flatMap(group -> group.keys.stream()).toList();
        Element first = category(label("all"), all);
        for (var group : groups) category(label(group.name().toLowerCase(Locale.ROOT)), group.keys);
        // 按本体分类取已注册的映射，随本体更新，不复制本体按键表。
        category(label("vehicle"), Arrays.stream(minecraft.options.keyMappings)
                .filter(RVP_KeyBindingsScreen::isVehicleKey).toList());
        select(first, all);
    }

    private static boolean isVehicleKey(KeyMapping key) {
        return key.getCategory().equals(AllKeys.FORWARD.getCategory());
    }

    private Element el(String id) { return document.getElementById(id); }

    private static String label(String id, Object... args) {
        return I18n.get("gui.ywzj_rvp.keys." + id, args);
    }

    private Element append(Element parent, String tag, String style, String text) {
        Element node = document.createElement(tag);
        node.setClassName(style);
        if (!text.isEmpty()) node.setTextContent(text);
        // AUI 挂载后返回的节点才接收页面事件。
        return parent.appendChild(node);
    }

    private Element category(String name, List<KeyMapping> bindings) {
        Element button = append(el("nav"), "button", "category", name);
        button.addEventListener("click", e -> select(button, bindings));
        return button;
    }

    private void select(Element button, List<KeyMapping> bindings) {
        if (selected != null) selected.setClassName("category");
        selected = button;
        selected.setClassName("category active");
        keys = bindings;
        el("search").setValue("");
        renderRows(true);
    }

    private void renderRows(boolean scrollToTop) {
        confirming = false;
        el("reset").setTextContent(label("reset_group"));
        el("reset").setDisabled(keys.stream().allMatch(KeyMapping::isDefault));
        el("hint").setTextContent(label("hint"));
        Element list = el("rows");
        double scroll = scrollToTop ? 0 : list.getScrollTop();
        list.replaceChildren();
        String query = el("search").getValue().strip().toLowerCase(Locale.ROOT);
        int count = 0;
        for (KeyMapping key : keys) {
            String name = I18n.get(key.getName());
            String binding = key.isUnbound() ? label("unbound") : key.getTranslatedKeyMessage().getString();
            if (!(name + " " + binding).toLowerCase(Locale.ROOT).contains(query)) continue;
            count++;
            renderRow(list, key, name, binding);
        }
        if (count == 0) append(list, "div", "empty", label("empty"));
        list.setScrollTop(scroll);
    }

    /** 只提示 Forge 认定的冲突。独立动作绑定到具体的左键或右键，组合键则不区分左右。 */
    private void renderConflicts(Element info, KeyMapping key) {
        if (key.isUnbound()) return;
        var shared = new StringJoiner(" / ");
        var modifiers = new LinkedHashMap<String, StringJoiner>();
        var combos = new StringJoiner(" / ");
        for (KeyMapping other : minecraft.options.keyMappings) {
            if (other == key || other.isUnbound() || !key.same(other)) continue;
            // 本体与 RVP 的烟雾弹等动作同名，标出本体来源。
            String action = (isVehicleKey(other) ? "[" + label("vehicle") + "] " : "") + I18n.get(other.getName());
            if (other.getKeyModifier() == KeyModifier.NONE && key.getKeyModifier().matches(other.getKey())) {
                String side = other.getTranslatedKeyMessage().getString();
                modifiers.computeIfAbsent(side, ignored -> new StringJoiner(" / ")).add(action);
            } else if (key.getKeyModifier() == KeyModifier.NONE && other.getKeyModifier().matches(key.getKey())) {
                combos.add(other.getTranslatedKeyMessage().getString() + " · " + action);
            } else {
                shared.add(action);
            }
        }
        modifiers.forEach((side, actions) -> append(info, "div", "warning", label("modifier", side, actions)));
        if (combos.length() > 0) append(info, "div", "warning", label("combos", combos));
        if (shared.length() > 0) append(info, "div", "shared", label("shared", shared));
    }

    private void renderRow(Element list, KeyMapping key, String name, String binding) {
        Element row = append(list, "div", "row", "");
        Element info = append(row, "div", "info", "");
        append(info, "div", "name", name);
        renderConflicts(info, key);
        Element bind = append(row, "button", key.isUnbound() ? "bind unbound" : "bind", binding);
        bind.setAttribute("aria-label", info.getTextContent() + " " + binding);
        bind.addEventListener("click", e -> {
            editing = key;
            modifier = null;
            bind.setClassName("bind active");
            bind.setTextContent(label("waiting"));
            el("hint").setTextContent(label("capture", name));
        });
        Element clear = append(row, "button", "action", label("clear"));
        clear.setDisabled(key.isUnbound());
        clear.addEventListener("click", e -> setBinding(key, InputConstants.UNKNOWN, KeyModifier.NONE));
        Element reset = append(row, "button", "action", I18n.get("controls.reset"));
        reset.setDisabled(key.isDefault());
        reset.addEventListener("click", e -> {
            key.setToDefault();
            save();
        });
    }

    private void resetGroup() {
        if (!confirming) {
            confirming = true;
            el("reset").setTextContent(label("confirm"));
            el("hint").setTextContent(label("scope", selected.getTextContent()));
            return;
        }
        keys.forEach(KeyMapping::setToDefault);
        save();
    }

    private void setBinding(KeyMapping key, InputConstants.Key input, KeyModifier combo) {
        key.setKeyModifierAndCode(combo, input);
        editing = null;
        save();
    }

    private void save() {
        KeyMapping.resetMapping();
        minecraft.options.save();
        renderRows(false);
    }

    // AUI 在 Forge 的 Pre 事件中处理输入，录入期间先拦截，避免触发页面按钮和缩放。
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onKey(ScreenEvent.KeyPressed.Pre event) {
        if (!(event.getScreen() instanceof RVP_KeyBindingsScreen screen) || screen.editing == null) return;
        event.setCanceled(true);
        var input = InputConstants.getKey(event.getKeyCode(), event.getScanCode());
        if (event.getKeyCode() == GLFW.GLFW_KEY_ESCAPE) {
            screen.editing = null;
            screen.renderRows(false);
        } else if (KeyModifier.isKeyCodeModifier(input)) {
            screen.modifier = input;
        } else {
            screen.setBinding(screen.editing, input, KeyModifier.getActiveModifier());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRelease(ScreenEvent.KeyReleased.Pre event) {
        if (!(event.getScreen() instanceof RVP_KeyBindingsScreen screen) || screen.editing == null) return;
        if (InputConstants.getKey(event.getKeyCode(), event.getScanCode()).equals(screen.modifier)) {
            event.setCanceled(true);
            screen.setBinding(screen.editing, screen.modifier, KeyModifier.NONE);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouse(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != GLFW.GLFW_PRESS
                || !(Minecraft.getInstance().screen instanceof RVP_KeyBindingsScreen screen) || screen.editing == null) return;
        event.setCanceled(true);
        screen.setBinding(screen.editing, InputConstants.Type.MOUSE.getOrCreate(event.getButton()), KeyModifier.getActiveModifier());
    }
}
