package org.ywzj.rvp.client.compat;

import com.mojang.logging.LogUtils;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.settings.IKeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 乘坐本体载具时，载具接管输入和准星，TACZ 枪械操作在下车后恢复。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_TaczClientCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** TACZ 的可选模组 ID。 */
    private static final String MOD_ID = "tacz";
    /** TACZ 单独注册的弹药、过热和击杀计数图层。 */
    private static final Set<ResourceLocation> GUN_OVERLAYS = Set.of(
            new ResourceLocation(MOD_ID, "tac_gun_hud_overlay"),
            new ResourceLocation(MOD_ID, "tac_heat_bar"),
            new ResourceLocation(MOD_ID, "tac_kill_amount_overlay"));
    /** TACZ 的枪械操作绑定，按注册名查找以保留自定义键和修饰键。 */
    private static final Set<String> GUN_ACTIONS = Set.of(
            "key.tacz.aim.desc", "key.tacz.shoot.desc", "key.tacz.inspect.desc",
            "key.tacz.refit.desc", "key.tacz.reload.desc", "key.tacz.unload.desc",
            "key.tacz.fire_select.desc", "key.tacz.melee.desc", "key.tacz.zoom.desc");
    /** TACZ 的枪械改装画面类名，用于拦截绕过绑定直接打开界面的入口。 */
    private static final String REFIT_SCREEN = "com.tacz.guns.client.gui.GunRefitScreen";
    /** 客户端首刻读取已注册的枪械绑定。未安装 TACZ 时缓存为空列表。 */
    private static @Nullable List<KeyMapping> gunKeys;
    /** 可选 API 调用出错后停止重复尝试，仍可拦截瞄准和 HUD。 */
    private static boolean aimReleaseFailed;

    private RVP_TaczClientCompat() {}

    /** 枪栈的冒险模式方块检查会持有旧世界。仅解绑已经加载的模型和动画，不卸载资源。 */
    public static void clearRenderedStacks() {
        if (!ModList.get().isLoaded(MOD_ID)) return;
        try {
            Class<?> index = Class.forName("com.tacz.guns.client.resource.ClientIndexManager");
            Map<?, ?> displays = (Map<?, ?>) index.getField("GUN_DISPLAY").get(null);
            // 公共 getter 会触发懒加载，换图时只读已有实例。
            Class<?> display = Class.forName("com.tacz.guns.client.resource.GunDisplayInstance");
            var model = display.getDeclaredField("gunModel");
            var animation = display.getDeclaredField("animationStateMachine");
            var stack = model.getType().getDeclaredField("currentGunItem");
            model.setAccessible(true);
            animation.setAccessible(true);
            stack.setAccessible(true);
            Method context = animation.getType().getMethod("getContext");
            Method setStack = Class.forName("com.tacz.guns.client.animation.statemachine.GunAnimationStateContext")
                    .getMethod("setCurrentGunItem", ItemStack.class);
            for (Object entry : displays.values()) {
                Object loadedModel = model.get(entry);
                if (loadedModel != null) stack.set(loadedModel, ItemStack.EMPTY);
                Object machine = animation.get(entry);
                if (machine == null) continue;
                Object state = context.invoke(machine);
                if (state != null) setStack.invoke(state, ItemStack.EMPTY);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LOGGER.warn("[RVP] 无法释放 TACZ 旧世界枪栈", e);
        }
    }

    public static boolean suppressHandheldGun() {
        return mountedGunApi(Minecraft.getInstance().player) != null;
    }

    private static boolean isMounted(@Nullable Player player) {
        return player != null && player.getVehicle() instanceof AbstractVehicle;
    }

    private static @Nullable TaczApi mountedGunApi(@Nullable Player player) {
        if (player == null || !isMounted(player)) {
            return null;
        }
        TaczApi api = ApiHolder.API;
        // 用 TACZ 的 IGun 类型识别当前主手，包括枪包提供的武器。
        return api != null && api.gunType().isInstance(player.getMainHandItem().getItem()) ? api : null;
    }

    @SubscribeEvent
    public static void beforeOverlay(RenderGuiOverlayEvent.Pre event) {
        if (GUN_OVERLAYS.contains(event.getOverlay().id()) && suppressHandheldGun()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void beforeRefitScreen(ScreenEvent.Opening event) {
        var screen = event.getNewScreen();
        // 改装界面即使经 TACZ 的其它入口打开，也由 Forge 在乘坐时拒绝。
        if (screen != null && REFIT_SCREEN.equals(screen.getClass().getName())
                && isMounted(Minecraft.getInstance().player)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (gunKeys == null) {
            gunKeys = ModList.get().isLoaded(MOD_ID) ? installGunKeyContexts(mc) : List.of();
        }
        if (isMounted(player)) {
            // 清除上车前的按住状态和未处理点击，避免下车后补触发枪械动作。
            for (KeyMapping key : gunKeys) {
                key.setDown(false);
                while (key.consumeClick()) {
                    // 只清理 TACZ 自己的按键队列。
                }
            }
        }
        if (aimReleaseFailed) {
            return;
        }
        TaczApi api = mountedGunApi(player);
        if (api == null || !api.isAim().getDeclaringClass().isInstance(player)) {
            return;
        }
        try {
            // 经 TACZ 的公开接口退出上车前的开镜状态，并让 TACZ 同步给服务端。
            if ((boolean) api.isAim().invoke(player)) {
                api.aim().invoke(player, false);
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            aimReleaseFailed = true;
            LOGGER.warn("[RVP] TACZ 退出开镜调用失败", e);
        }
    }

    private static List<KeyMapping> installGunKeyContexts(Minecraft mc) {
        // 通过 Forge 按键上下文只停用 TACZ 绑定，同键的载具操作照常收到原始输入。
        var keys = Arrays.stream(mc.options.keyMappings).filter(key -> GUN_ACTIONS.contains(key.getName())).toList();
        for (KeyMapping key : keys) {
            key.setKeyConflictContext(new OnFootGunKey(key.getKeyConflictContext()));
        }
        return keys;
    }

    /** 包装枪械原有的 Forge 按键上下文，保留原来的冲突比较和下车后的状态判定。 */
    private record OnFootGunKey(IKeyConflictContext original) implements IKeyConflictContext {
        @Override
        public boolean isActive() {
            return !isMounted(Minecraft.getInstance().player) && original.isActive();
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return original.conflicts(other instanceof OnFootGunKey key ? key.original() : other);
        }
    }

    /** 惰性链接公共接口，使未安装 TACZ 的客户端也能加载本类。 */
    private static final class ApiHolder {
        private static final @Nullable TaczApi API = load();

        private static @Nullable TaczApi load() {
            if (!ModList.get().isLoaded(MOD_ID)) {
                return null;
            }
            try {
                ClassLoader loader = RVP_TaczClientCompat.class.getClassLoader();
                Class<?> gunType = Class.forName("com.tacz.guns.api.item.IGun", false, loader);
                Class<?> operatorType = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator", false, loader);
                return new TaczApi(gunType, operatorType.getMethod("isAim"), operatorType.getMethod("aim", boolean.class));
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.warn("[RVP] 无法读取 TACZ 客户端瞄准接口", e);
                return null;
            }
        }
    }

    /** 枪械类型和用于读写开镜状态的公共 API。 */
    private record TaczApi(Class<?> gunType, Method isAim, Method aim) {}
}
