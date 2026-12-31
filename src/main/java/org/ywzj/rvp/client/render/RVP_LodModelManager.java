package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakerOptions;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.google.gson.JsonParseException;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.Heightmap;
import org.ywzj.rvp.client.resource.vehicle.RVP_LodModel;
import org.ywzj.rvp.client.state.RVP_ClientZoomState;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 整模型 LOD：
 * <p>
 * 依据 display JSON 的 {@code lod_models} 配置，在当前玩家与载具的距离（或载具离地状态）
 * 达到阈值时，用低面数模型整体替换载具主体渲染：
 * <ul>
 *   <li>默认静态，显式 dynamic 的档位按骨名复用主模型姿态；</li>
 *   <li>贴图随 LOD 更换（{@code texture} 缺省沿用原贴图）；</li>
 *   <li>离地判定：载具相对地面高度 {@code >= air_height} 视为飞行，使用 {@code air_distance} 阈值；</li>
 *   <li>滞后防抖：进入用配置阈值 T，退回用 {@code T × 0.85}；</li>
 *   <li>评估频率：每 20 tick（1 秒）一次；</li>
 *   <li>每车独立 LOD 实例缓存（{@link WeakHashMap}，载具卸载自动回收）。</li>
 * </ul>
 * 资源重载后只索引规则。首次需要某个 display 的低模时才烘焙并注册贴图，
 * 避免首次渲染任意载具时同步加载整批飞机。
 */
public final class RVP_LodModelManager {

    /** 尚未使用的规则。近景不解析低模文件，也不注册远景贴图。 */
    private static final Map<BaseDisplay, List<RVP_LodModel>> PENDING_RULES = new HashMap<>();

    /** 上次渲染或指令看到的开关，用于识别配置重载和手动切换。 */
    private static boolean lastEnabled = true;

    /** display → 已完成烘焙校验的规则。 */
    private static final Map<BaseDisplay, List<RVP_LodModel>> DISPLAY_RULES = new ConcurrentHashMap<>();

    /** 同一资源可被静态、动态规则分别引用。两种烘焙使用不同的骨合并策略。 */
    private record ModelKey(ResourceLocation id, boolean dynamic) {}
    private static final Map<ModelKey, VehicleBedrockModel> MODEL_CACHE = new HashMap<>();

    /** 载具 → 当前激活的 LOD 状态（每车独立实例）。 */
    private static final Map<AbstractVehicle, VehicleLodState> VEHICLE_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** 载具 → 最近一次 LOD 评估 Tick；用于远端代理首次立即评估并统一 20 Tick 节流。 */
    private static final Map<AbstractVehicle, Long> LAST_EVALUATION_TICKS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final int EVALUATE_INTERVAL = 20;
    private static final double HYSTERESIS_RETREAT = 0.85;

    private RVP_LodModelManager() {}

    /**
     * 每车当前激活的 LOD 状态；未激活时 {@code model}/{@code instance} 为 null。
     * 渲染 mixin 只读该状态以重定向模型/实例/贴图/动画。
     */
    public static final class VehicleLodState {
        public final int levelIndex;
        public final boolean air;
        public final VehicleBedrockModel model;
        public final BakedModelInstance instance;
        public final ResourceLocation texture;
        /** 此实例绑定的显示变体。几何可以共享，贴图和动画绑定属于当前显示。 */
        private final ResourceLocation displayId;

        /** 每车独立的动画源和同名骨绑定；静态档位不分配。 */
        public final RVP_LodPose pose;

        public VehicleLodState(int levelIndex, boolean air, VehicleBedrockModel model,
                               BakedModelInstance instance, ResourceLocation texture) {
            this(levelIndex, air, model, instance, texture, null, null);
        }

        private VehicleLodState(int levelIndex, boolean air, VehicleBedrockModel model,
                                BakedModelInstance instance, ResourceLocation texture, RVP_LodPose pose, ResourceLocation displayId) {
            this.displayId = displayId;
            this.pose = pose;
            this.levelIndex = levelIndex;
            this.air = air;
            this.model = model;
            this.instance = instance;
            this.texture = texture;
        }
    }

    /** 切换后立即丢弃每车选级与节流时间，保留仍有效的共享模型，避免重复烘焙。 */
    public static boolean isEnabled() {
        // 读取本机设置，兼顾指令和客户端配置文件热重载。
        boolean enabled = RVP_ClientConfig.isLodModelsEnabled();
        if (enabled != lastEnabled) {
            VEHICLE_STATES.clear();
            LAST_EVALUATION_TICKS.clear();
            lastEnabled = enabled;
        }
        return enabled;
    }

    /** 清掉对上一批 display 与 LOD 模型的引用，首次渲染时再绑定新资源。 */
    public static void clearCache() {
        PENDING_RULES.clear();
        DISPLAY_RULES.clear();
        MODEL_CACHE.clear();
        VEHICLE_STATES.clear();
        LAST_EVALUATION_TICKS.clear();
        boundVehicleDisplays = null;
        bound = false;
    }

    /** 资源重载后，在首次使用 LOD 时索引规则。 */
    public static void rebindAll() {
        clearCache();
        Map<?, BaseDisplay> vehicleDisplays = ClientAssetsManager.INSTANCE.getVehicleDisplays();
        if (vehicleDisplays != null) {
            bindDisplays(vehicleDisplays.values());
        }
        bindDisplays(ClientAssetsManager.INSTANCE.getDecorationDisplays());
        boundVehicleDisplays = vehicleDisplays;
        bound = true;
    }

    /** 规则表是否已绑定；首次渲染时若未绑定则补一次重建（资源重载挂钩漏掉时的兜底）。 */
    private static volatile boolean bound = false;
    /**
     * 绑定时所依据的 display 表实例。
     *
     * <p>本体 {@code DisplayManager.apply(...)} 每次都 {@code build()} 出新的 ImmutableMap
     * （DisplayManager.java:93），资源重载后引用必变。据此即可在重载后自动重建规则缓存，
     * 不再需要混入 {@code Minecraft.reloadResourcePacks()} / {@code ClientAssetsManager.reload()}
     * （原 MinecraftReloadResourcePacksMixin + ClientAssetsManagerCustomMountMixin，2026-10-28 退休）。</p>
     */
    private static Map<?, BaseDisplay> boundVehicleDisplays;

    /** 供渲染线程在加载页提前绑定低模规则。沿用首次绘制的检查，已绑定的资源无需重建。 */
    public static void ensureBound() {
        if (!bound) {
            rebindAll();
            return;
        }
        // 资源重载会整体替换 display 表（新的 ImmutableMap 实例）⇒ 引用变了就重建规则。
        if (ClientAssetsManager.INSTANCE.getVehicleDisplays() != boundVehicleDisplays) {
            rebindAll();
        }
    }

    private static void bindDisplays(Iterable<? extends BaseDisplay> displays) {
        if (displays == null) {
            return;
        }
        for (BaseDisplay display : displays) {
            // 注册 LOD 配置仅依赖 display 字段，无需触发主体模型加载。
            if (display == null) {
                continue;
            }
            List<RVP_LodModel> rules = resolveLodModels(display);
            if (rules.isEmpty()) {
                continue;
            }
            PENDING_RULES.put(display, rules);
        }
    }

    /** 首次远景需要时只准备这一种显示配置，损坏的规则不参与选级，重载时再试。 */
    private static List<RVP_LodModel> readyRules(BaseDisplay display) {
        List<RVP_LodModel> ready = DISPLAY_RULES.get(display);
        if (ready != null) {
            return ready;
        }
        List<RVP_LodModel> pending = PENDING_RULES.remove(display);
        if (pending == null) {
            return List.of();
        }
        List<RVP_LodModel> valid = new ArrayList<>();
        var minecraft = Minecraft.getInstance();
        for (RVP_LodModel rule : pending) {
            if (rule.texture != null && minecraft.getResourceManager().getResource(rule.texture).isEmpty()) {
                continue;
            }
            if (!bakeLodModel(new ModelKey(rule.model, rule.dynamic)) || (rule.modelAir != null && !bakeLodModel(new ModelKey(rule.modelAir, rule.dynamic)))) {
                continue;
            }
            if (rule.texture != null) {
                // 复用已注册的贴图，避免同涂装多车重复上传。
                minecraft.getTextureManager().getTexture(rule.texture);
            }
            valid.add(rule);
        }
        ready = List.copyOf(valid);
        DISPLAY_RULES.put(display, ready);
        return ready;
    }

    /** 按资源 ID 烘焙 LOD 静态模型（已存在则跳过）；成功返回 true。 */
    private static boolean bakeLodModel(ModelKey modelId) {
        if (MODEL_CACHE.containsKey(modelId)) {
            return true;
        }
        VehicleBedrockModel lodModel = buildLodModel(modelId);
        if (lodModel == null || !lodModel.hasBakedModel()) {
            return false;
        }
        MODEL_CACHE.put(modelId, lodModel);
        return true;
    }

    /**
     * 按规则保留动态骨或折叠静态几何；两个档位都不重复加载控制器。
     * <p>
     * 注意：不走 {@code ClientAssetsManager.getModel}——车辆资源包（limitless_vehicle）通过
     * SecureJar 挂载，其目录扫描（listResources）不进入深层子目录（如 entity/lod/），
     * 直接按文件路径读取不受影响。
     */
    private static VehicleBedrockModel buildLodModel(ModelKey key) {
        ResourceLocation modelId = key.id();
        ResourceLocation fileRl = new ResourceLocation(modelId.getNamespace(),
                "models/bedrock/" + modelId.getPath() + ".json");
        var rm = Minecraft.getInstance().getResourceManager();
        var resourceOpt = rm.getResource(fileRl);
        if (resourceOpt.isEmpty()) {
            return null;
        }
        try (InputStream in = resourceOpt.get().open()) {
            BedrockModelPOJO pojo = GsonUtil.GSON.fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8),
                    BedrockModelPOJO.class);
            if (pojo == null) {
                return null;
            }
            // 动态低模的保留骨由模型自己提供，不能复用主模型编译后的数字索引。
            BakerOptions options = new BakerOptions(Set.of(), Set.of(),
                    key.dynamic() ? Set.of(java.util.regex.Pattern.compile(".*")) : Set.of(), true, false, true);
            return new VehicleBedrockModel(pojo, List.of(), options);
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<RVP_LodModel> resolveLodModels(BaseDisplay display) {
        try {
            Method getter = display.getClass().getMethod("getLodModels");
            Object result = getter.invoke(display);
            if (result instanceof List<?> list) {
                return list.stream()
                        .filter(x -> x instanceof RVP_LodModel)
                        .map(x -> (RVP_LodModel) x)
                        .toList();
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return List.of();
    }

    /**
     * 渲染热路径（每帧调用）：按评估周期刷新选择结果，返回当前激活的 LOD 状态；
     * 未激活时返回 null（渲染方继续使用原模型/实例/贴图/动画）。
     */
    public static VehicleLodState resolve(AbstractVehicle vehicle) {
        // 改装界面使用独立相机，不能拿玩家到实体的世界距离选低模，也不能改掉世界渲染缓存。
        if (RVP_WorkshopAmmo.isRendering(vehicle)) return null;
        if (!isEnabled()) {
            return null;
        }
        ensureBound();
        long tick = currentTick();
        if (shouldEvaluate(vehicle, tick, true)) {
            evaluate(vehicle, distanceToPlayer(vehicle), null);
        }
        return validState(vehicle);
    }

    /**
     * 为非世界远距代理解析 LOD。
     *
     * @param vehicle 非世界载具代理
     * @param cameraDistance 当前渲染相机到代理的三维距离，单位格
     * @param heightAboveGround 服务端权威离地高度，单位格
     * @return 当前激活的静态 LOD 状态；未达到阈值或未配置时返回 {@code null}
     */
    public static VehicleLodState resolveRemote(AbstractVehicle vehicle, double cameraDistance,
                                                double heightAboveGround) {
        if (!isEnabled()) {
            return null;
        }
        ensureBound();
        long tick = currentTick();
        if (shouldEvaluate(vehicle, tick, true)) {
            evaluate(vehicle, Math.max(0.0D, cameraDistance), Math.max(0.0D, heightAboveGround));
        }
        return validState(vehicle);
    }

    /** 状态骨隐藏在本体渲染提交前执行，使用刚选中的动态实例，不再触发选级。 */
    public static BakedModelInstance visibilityInstance(AbstractVehicle vehicle) {
        // 预览的武器显隐也必须作用在完整骨架上。
        if (RVP_WorkshopAmmo.isRendering(vehicle)) return vehicle.getVehicleModelInstance();
        var state = VEHICLE_STATES.get(vehicle);
        return state != null && state.pose != null ? state.instance : vehicle.getVehicleModelInstance();
    }

    /**
     * 仅查询代理 display 是否具有已成功烘焙的 LOD 规则，不创建每车模型实例。
     * 预算器用它在 LOD 解析前区分静态低模与原模型回退。
     */
    public static boolean hasRemoteLod(AbstractVehicle vehicle) {
        if (!isEnabled()) {
            return false;
        }
        ensureBound();
        BaseDisplay display = ClientAssetsManager.INSTANCE
                .getVehicleDisplay(vehicle.getDisplayId()).orElse(null);
        return display != null && !readyRules(display).isEmpty();
    }

    /** 删除指定远端代理的选级和节流状态，供完整快照移除与资源重载清理。 */
    public static void forgetVehicle(AbstractVehicle vehicle) {
        VEHICLE_STATES.remove(vehicle);
        LAST_EVALUATION_TICKS.remove(vehicle);
    }

    /** 返回仍然绑定有效模型与实例的当前状态。 */
    private static VehicleLodState validState(AbstractVehicle vehicle) {
        VehicleLodState state = VEHICLE_STATES.get(vehicle);
        if (state == null) {
            return null;
        }
        if (state.model == null || state.instance == null) {
            // 配置被 reload 清除后的兜底：视为未激活
            VEHICLE_STATES.remove(vehicle);
            return null;
        }
        return state;
    }

    /** 判断本 Tick 是否需要评估；远端代理无历史记录时必须立即评估。 */
    private static boolean shouldEvaluate(AbstractVehicle vehicle, long tick, boolean immediateFirst) {
        // 本体的涂装同步会重建主模。同档位也要立即换图并重新匹配骨骼，保留距离回差。
        VehicleLodState state = VEHICLE_STATES.get(vehicle);
        if (state != null && !bindingMatches(state.displayId, vehicle.getDisplayId(),
                state.pose == null || state.pose.usesSource(vehicle.getVehicleModelInstance()))) {
            LAST_EVALUATION_TICKS.put(vehicle, tick);
            return true;
        }
        Long lastTick = LAST_EVALUATION_TICKS.get(vehicle);
        if (!shouldEvaluate(tick, lastTick, immediateFirst)) {
            return false;
        }
        LAST_EVALUATION_TICKS.put(vehicle, tick);
        return true;
    }

    /** 共享同一几何的涂装也必须分别校验显示 ID 和动态实例。 */
    static boolean bindingMatches(ResourceLocation bound, ResourceLocation current, boolean sourceMatches) {
        return sourceMatches && current.equals(bound);
    }

    /** 可单元测试的首次评估与 20 Tick 节流判定。 */
    static boolean shouldEvaluate(long tick, Long lastTick, boolean immediateFirst) {
        if (lastTick == null) {
            return immediateFirst || tick % EVALUATE_INTERVAL == 0L;
        }
        return tick - lastTick >= EVALUATE_INTERVAL;
    }

    /** 使用显式距离及可选服务端 AGL 刷新选择结果。 */
    private static void evaluate(AbstractVehicle vehicle, double distance, Double explicitHeightAboveGround) {
        BaseDisplay display = ClientAssetsManager.INSTANCE
                .getVehicleDisplay(vehicle.getDisplayId()).orElse(null);
        if (display == null) {
            VEHICLE_STATES.remove(vehicle);
            return;
        }
        List<RVP_LodModel> rules = DISPLAY_RULES.get(display);
        if (rules == null) {
            // 初次进入远景才读取模型。未配置 LOD 的车辆直接走原渲染路径。
            List<RVP_LodModel> pending = PENDING_RULES.get(display);
            if (pending == null || (selectLevel(pending, false, distance, -1) < 0
                    && selectLevel(pending, true, distance, -1) < 0)) {
                VEHICLE_STATES.remove(vehicle);
                return;
            }
            rules = readyRules(display);
        }
        if (rules.isEmpty()) {
            VEHICLE_STATES.remove(vehicle);
            return;
        }
        VehicleLodState current = VEHICLE_STATES.get(vehicle);
        int currentLevel = current != null ? current.levelIndex : -1;
        double heightAboveGround = explicitHeightAboveGround != null
                ? explicitHeightAboveGround
                : heightAboveGroundFromWorld(vehicle);
        boolean air = isAirborne(rules, currentLevel, heightAboveGround);
        int target = selectLevel(rules, air, distance, currentLevel);
        // 档位、离地状态和本体的显示实例均未改变时才可沿用缓存。
        if (target == currentLevel && current != null && current.air == air
                && bindingMatches(current.displayId, vehicle.getDisplayId(),
                        current.pose == null || current.pose.usesSource(vehicle.getVehicleModelInstance()))) {
            return; // 选择结果无变化
        }
        if (target < 0) {
            VEHICLE_STATES.remove(vehicle);
            return;
        }
        RVP_LodModel rule = rules.get(target);
        ResourceLocation modelId = rule.modelId(air);
        VehicleBedrockModel lodModel = MODEL_CACHE.get(new ModelKey(modelId, rule.dynamic));
        if (lodModel == null) {
            VEHICLE_STATES.remove(vehicle);
            return;
        }
        BakedModelInstance instance = lodModel.createBakedInstance();
        ResourceLocation texture = rule.texture != null ? rule.texture : display.getTexture();
        RVP_LodPose pose = null;
        if (rule.dynamic) {
            // 使用本车已有动画实例。初始化还未完成时继续走主模型，下一轮重新评估。
            var source = vehicle.getVehicleModelInstance();
            if (source == null) {
                VEHICLE_STATES.remove(vehicle);
                return;
            }
            pose = new RVP_LodPose(vehicle, source, instance);
        }
        VEHICLE_STATES.put(vehicle, new VehicleLodState(target, air, lodModel, instance, texture, pose, vehicle.getDisplayId()));
    }

    /** 从最远级向最近级选择：激活中的级用退回阈值（T×0.85）保持，未激活的级用进入阈值（T）。 */
    private static int selectLevel(List<RVP_LodModel> rules, boolean air, double dist, int currentLevel) {
        // 缩放过滤：缩放中视场载具少、压力低，阈值放大（更远才替换 LOD 模型）；
        // 某级配置了显式缩放阈值（zoom_distance/zoom_air_distance）则优先使用
        boolean zoomed = RVP_ClientZoomState.isZoomed();
        double factor = RVP_ClientZoomState.lodDistanceMultiplier();
        return selectLevel(rules, air, dist, currentLevel, zoomed, factor);
    }

    /** 可单元测试的纯选级逻辑。 */
    static int selectLevel(List<RVP_LodModel> rules, boolean air, double dist, int currentLevel,
                           boolean zoomed, double factor) {
        for (int i = rules.size() - 1; i >= 0; i--) {
            RVP_LodModel rule = rules.get(i);
            double threshold;
            if (zoomed && rule.hasZoomDistance(air)) {
                threshold = rule.zoomThreshold(air);
            } else {
                threshold = rule.threshold(air) * factor;
            }
            if (i == currentLevel) {
                if (dist > threshold * HYSTERESIS_RETREAT) {
                    return i;
                }
                // 本层已不满足保持条件，继续向更近的层判断
            } else if (dist > threshold) {
                return i;
            }
        }
        return -1;
    }

    /** 按当前激活级或首级的 air_height 判断服务端 AGL 是否属于离地状态。 */
    static boolean isAirborne(List<RVP_LodModel> rules, int currentLevel, double heightAboveGround) {
        double airHeight;
        if (currentLevel >= 0 && currentLevel < rules.size()) {
            airHeight = rules.get(currentLevel).airHeight;
        } else {
            airHeight = rules.get(0).airHeight;
        }
        return heightAboveGround >= airHeight;
    }

    /** 正常世界载具沿用现有高度图离地高度计算。 */
    private static double heightAboveGroundFromWorld(AbstractVehicle vehicle) {
        var level = vehicle.level();
        int x = vehicle.getBlockX();
        int z = vehicle.getBlockZ();
        double ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        return Math.max(0.0D, vehicle.getY() - ground);
    }

    private static double distanceToPlayer(AbstractVehicle vehicle) {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return 0.0;
        }
        return player.position().distanceTo(vehicle.position());
    }

    private static long currentTick() {
        var level = Minecraft.getInstance().level;
        return level != null ? level.getGameTime() : 0L;
    }
}
