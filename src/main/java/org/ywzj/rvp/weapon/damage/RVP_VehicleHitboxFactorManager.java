package org.ywzj.rvp.weapon.damage;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockBone;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockModel;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.DamageSource;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.visual.RVP_DefaultExplosionVisualService;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CBoneModuleState;
import org.ywzj.rvp.network.S2CModuleHitNotify;
import org.ywzj.rvp.physics.RVP_PhysicsOnlyCollisionHelper;
import org.ywzj.rvp.util.RVP_NamedVehicleObbs;
import org.ywzj.rvp.radar.RVP_RadarModuleEnforcer;
import org.ywzj.rvp.vehicle.BoneApsConfig;
import org.ywzj.rvp.vehicle.BoneBarrelConfig;
import org.ywzj.rvp.vehicle.BoneEcmActiveConfig;
import org.ywzj.rvp.vehicle.BoneMaintenanceConfig;
import org.ywzj.rvp.vehicle.BoneEcmPassiveConfig;
import org.ywzj.rvp.vehicle.BoneDircmConfig;
import org.ywzj.rvp.vehicle.BoneEngineConfig;
import org.ywzj.rvp.vehicle.BoneInfraredSearchConfig;
import org.ywzj.rvp.vehicle.BoneJammerConfig;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.rvp.vehicle.BoneTurretTraverseConfig;

import org.ywzj.rvp.vehicle.RVP_BoneModuleStateTable;
import org.ywzj.rvp.vehicle.RVP_BoneCumulativeDamageTable;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.util.ResourceScanner;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class RVP_VehicleHitboxFactorManager extends SimplePreparableReloadListener<Map<ResourceLocation, JsonElement>> {

    public static final RVP_VehicleHitboxFactorManager INSTANCE = new RVP_VehicleHitboxFactorManager();


    private Map<ResourceLocation, VehicleHitboxConfig> configs = Map.of();
    private Set<ResourceLocation> hidePassengerVehicles = Set.of();
    /** 重载时冻结的模块视图；HUD 逐 OBB 查询只读共享表，不重复复制整车配置。 */
    private Map<ResourceLocation, Map<String, Set<BoneModuleType>>> boneModuleViews = Map.of();

    @Override
    protected Map<ResourceLocation, JsonElement> prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return ResourceScanner.scanDirectory(resourceManager, "vehicles", GsonUtil.GSON);
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> map, ResourceManager resourceManager, ProfilerFiller profiler) {
        // 客户端单机时 AddReloadListenerEvent（数据仓库）可能扫不到 rvp 包（VehiclePackLoader 以资源包注册），
        // 空 map 不覆盖，避免清空客户端资源重载 / 服务端同步已填充的配置。
        if (map == null || map.isEmpty()) {
            return;
        }
        Map<ResourceLocation, VehicleHitboxConfig> loaded = new HashMap<>();
        Set<ResourceLocation> hideSet = new HashSet<>();
        map.forEach((vehicleId, json) -> {
            if (!json.isJsonObject()) {
                return;
            }
            JsonObject obj = json.getAsJsonObject();
            if (GsonHelper.getAsBoolean(obj, "hide_passenger", false)) {
                hideSet.add(vehicleId);
            }
            VehicleHitboxConfig cfg = VehicleHitboxConfig.parse(obj);
            if (cfg != null) {
                loaded.put(vehicleId, cfg);
            }
        });
        configs = Map.copyOf(loaded);
        Map<ResourceLocation, Map<String, Set<BoneModuleType>>> views = new HashMap<>();
        loaded.forEach((id, cfg) -> {
            Map<String, Set<BoneModuleType>> bones = new HashMap<>();
            cfg.moduleByBoneName.forEach((name, module) -> {
                if (module != null && module.hasModules()) bones.put(name, Set.copyOf(module.modules()));
            });
            if (!bones.isEmpty()) views.put(id, Map.copyOf(bones));
        });
        boneModuleViews = Map.copyOf(views);
        hidePassengerVehicles = Set.copyOf(hideSet);
    }

    /**
     * 供客户端在收到服务端同步的配置包（{@code S2CVehicleRvpConfig}）后填充配置。
     * 专用服务器下客户端不触发 {@link AddReloadListenerEvent}，隐藏乘员（hide_passenger）
     * 依赖该配置，故必须复用同一套解析逻辑。
     */
    public void applyFromJsonMap(Map<ResourceLocation, JsonElement> jsonMap) {
        apply(jsonMap, null, null);
    }

    /**
     * 用指定资源仓库手动重载（{@code /rvp reload} 轻量热重载调用）：prepare/apply 为 protected，
     * 外部触发不了，此入口让 rvp 载具包的载具 JSON（命中箱系数/骨模块等）在不重载渲染模型/贴图的前提下刷新。
     */
    public void reloadFrom(ResourceManager resourceManager) {
        apply(prepare(resourceManager, null), null, null);
    }

    public boolean isHidePassenger(ResourceLocation vehicleId) {
        return hidePassengerVehicles.contains(vehicleId);
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(INSTANCE);
    }

    public float resolveHitboxDamageFactor(AbstractVehicle vehicle, Vec3 segmentStart, Vec3 segmentEnd) {
        return resolveHitboxDamage(vehicle, segmentStart, segmentEnd).factor();
    }

    /**
     * 爆炸伤害倍率（2026-09-20 拆分自 hitbox_damage_factor，独立参数
     * {@code vehicle_explosion_damage_factor} / {@code vehicle_vehicle_explosion_damage_factor_default}）：
     * 以「爆心 → 目标载具包围盒中心」线段与各配置骨 OBB 求交，取最近命中骨的
     * 爆炸倍率（天然命中面向爆心的装甲面）；未配置爆炸倍率时返回 1（不缩放）。
     * 供 {@code RVP_VehicleHurtScalingHandler} 的爆炸分支乘算——爆炸伤害此前
     * 完全绕过命中箱倍率。
     */
    public float resolveVehicleExplosionHitboxDamageFactor(AbstractVehicle vehicle, Vec3 explosionPos, Vec3 targetCenter) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || !cfg.isEnabled()) {
            return 1f;
        }
        ResourceLocation structureModelId = cfg.structureModel();
        if (structureModelId == null) {
            return cfg.vehicleExplosionFactorDefault();
        }
        BedrockModel model = CommonAssetsManager.structureModelManager().getStructureModel(structureModelId).orElse(null);
        if (model == null) {
            return cfg.vehicleExplosionFactorDefault();
        }
        return cfg.resolve(model, vehicle, explosionPos, targetCenter, true).factor();
    }

    /** 未设置爆炸弱点倍率的载具也可能带有独立部件血量。 */
    public boolean needsExplosionHitbox(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        return cfg != null && (!cfg.hitboxExplosionFactorByBoneName().isEmpty()
                || (cfg.moduleByBoneName() != null && !cfg.moduleByBoneName().isEmpty()));
    }

    /** 是否有额外的爆炸弱点倍率。 */
    public boolean hasHitboxExplosionDamageFactors(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        return cfg != null && !cfg.hitboxExplosionFactorByBoneName().isEmpty();
    }

    /** 新增受击 OBB 爆炸倍率：未配置时快速返回 1，选面不复用直击倍率或旧爆炸射线。 */
    public float resolveHitboxExplosionDamageFactor(AbstractVehicle vehicle, Vec3 center) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.hitboxExplosionFactorByBoneName().isEmpty()) return 1F;
        Map<String, Float> factors = cfg.hitboxExplosionFactorByBoneName();
        if (!cfg.moduleAliasByBoneName().isEmpty()) {
            Map<String, Float> merged = null;
            for (Map.Entry<String, String> entry : cfg.moduleAliasByBoneName().entrySet()) {
                if (!factors.containsKey(entry.getKey()) && factors.containsKey(entry.getValue())) {
                    if (merged == null) merged = new HashMap<>(factors);
                    merged.put(entry.getKey(), factors.get(entry.getValue()));
                }
            }
            if (merged != null) factors = merged;
        }
        // 调用同源具名几何与当前直击上下文；未配置骨参与最近距离竞争但倍率仍为 1。
        return RVP_ExplosionHitboxContext.factor(vehicle.getUUID(),
                org.ywzj.rvp.util.RVP_NamedVehicleObbs.collect(vehicle),
                factors, center, RVP_ExplosionHitboxContext.current());
    }

    /**
     * [RVP] 命中箱入射角上界查询（2026-10-22 扩展）：优先命中骨的骨级上界
     * （{@code hitbox_max_incidence_angle}），骨未配置或未归属时回退全车缺省
     * （{@code hitbox_max_incidence_angle_default}），两者都未配置返回 90（不钳制）。
     * 消费方 {@code RVP_BaseBullet}（记录点与跳弹门槛的组合钳制）。
     */
    public float resolveBoneMaxIncidenceAngle(AbstractVehicle vehicle, @Nullable String boneName) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return 90f;
        }
        if (boneName != null && cfg.maxIncidenceAngleByBone() != null && !cfg.maxIncidenceAngleByBone().isEmpty()) {
            Float bound = cfg.maxIncidenceAngleByBone().get(boneName);
            if (bound == null) {
                // 关联命中骨未单独配置时沿用模块主骨的骨级上界。
                String canonical = resolveModuleBoneName(vehicle, boneName);
                if (canonical != null && !canonical.equals(boneName)) {
                    bound = cfg.maxIncidenceAngleByBone().get(canonical);
                }
            }
            if (bound != null) {
                return Math.max(0f, Math.min(bound, 90f));
            }
        }
        return cfg.maxIncidenceAngleDefault();
    }

    public float resolveCoreDistanceScaleMultiplier(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return 1f;
        }
        float m = cfg.coreDistanceScaleMultiplier;
        if (!Float.isFinite(m) || m < 0f) {
            return 1f;
        }
        return m;
    }

    /** 装甲固定扣减值；未配置 / 非法值返回 0（= 不启用装甲）。 */
    public float resolveArmorMinDamage(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return 0f;
        }
        float m = cfg.armorMinDamage;
        return Float.isFinite(m) && m > 0f ? m : 0f;
    }

    /** 最终伤害上限；<=0 表示不封顶。 */
    public float resolveArmorMaxDamage(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return 0f;
        }
        float m = cfg.armorMaxDamage;
        return Float.isFinite(m) && m > 0f ? m : 0f;
    }

    /** 该载具是否配置了装甲（armor_min_damage 或 armor_max_damage 任一 > 0）。 */
    public boolean isArmorConfigured(AbstractVehicle vehicle) {
        return resolveArmorMinDamage(vehicle) > 0f || resolveArmorMaxDamage(vehicle) > 0f;
    }

    public HitboxDamageResult resolveHitboxDamage(AbstractVehicle vehicle, Vec3 segmentStart, Vec3 segmentEnd) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || !cfg.isEnabled()) {
            return HitboxDamageResult.disabled();
        }
        sanitizeModuleState(vehicle, cfg);
        ResourceLocation structureModelId = cfg.structureModel;
        if (structureModelId == null) {
            return HitboxDamageResult.defaulted(cfg.defaultFactor, null, 0, Double.NaN);
        }
        BedrockModel model = CommonAssetsManager.structureModelManager().getStructureModel(structureModelId).orElse(null);
        if (model == null) {
            return HitboxDamageResult.defaulted(cfg.defaultFactor, structureModelId, 0, Double.NaN);
        }
        return cfg.resolve(model, vehicle, segmentStart, segmentEnd);
    }

    /** 光束已命中实时受击盒，直接对该骨读取伤害倍率与设备配置。 */
    public HitboxDamageResult resolveHitboxDamage(AbstractVehicle vehicle, RVP_NamedVehicleObbs.Hit hit) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || !cfg.isEnabled()) {
            return HitboxDamageResult.disabled();
        }
        sanitizeModuleState(vehicle, cfg);
        String bone = hit.box().key().bone();
        String moduleBone = cfg.moduleBoneName(bone);
        return cfg.result(new HitCandidate(Math.sqrt(hit.distanceSquared()), hit.point(), bone,
                moduleBone == null ? bone : moduleBone,
                cfg.directFactorFor(bone),
                cfg.moduleConfigFor(bone), vehicle.getUUID()), 0);
    }

    public boolean isEraActive(AbstractVehicle vehicle, @Nullable String boneName) {
        return RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), resolveModuleBoneName(vehicle, boneName), BoneModuleType.ERA);
    }

    /** 骨块的某模块是否已失效（供候选穿透判定与叠加骨块多属性查询）。 */
    public boolean isModuleDestroyed(UUID vehicleId, @Nullable String boneName, BoneModuleType type) {
        return RVP_BoneModuleStateTable.isModuleDestroyed(vehicleId, boneName, type);
    }

    /**
     * 返回车辆所有声明了干扰机设备（{@code jammer} 子对象）的骨块配置（骨块名 → 配置）。
     * 设备是否存活（对应 JAMMER 骨块被击毁）由调用方通过
     * {@link RVP_BoneModuleStateTable#isModuleActive} 判定；未配置干扰机的车辆返回 null。
     */
    public @Nullable Map<String, BoneJammerConfig> resolveJammerDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneJammerConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneJammerConfig jammer = entry.getValue() == null ? null : entry.getValue().jammer();
            if (jammer != null) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), jammer);
            }
        }
        return out;
    }

    /**
     * 返回车辆所有声明了主动防护发射器（{@code aps} 子对象）的骨块配置（骨块名 → 配置）。
     * 设备是否存活（对应 APS 骨块被击毁）由调用方通过
     * {@link RVP_BoneModuleStateTable#isModuleActive} 判定；未配置 APS 的车辆返回 null。
     */
    public @Nullable Map<String, BoneApsConfig> resolveApsDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneApsConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneApsConfig aps = entry.getValue() == null ? null : entry.getValue().aps();
            if (aps != null && aps.isEnabled()) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), aps);
            }
        }
        return out;
    }

    /**
     * 解析载具上全部存活的 DIRCM 照射模块（{@code bone_modules} 的 {@code dircm} 子对象）。
     * 返回 {@code Map<骨块名, 配置>}；无配置或全部禁用返回 null。
     * 供 {@code RVP_DircmRuntimeManager} 按骨块名 + {@code RVP_BoneModuleStateTable} 判定通道可用性。
     */
    public @Nullable Map<String, BoneDircmConfig> resolveDircmDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneDircmConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneDircmConfig dircm = entry.getValue() == null ? null : entry.getValue().dircm();
            if (dircm != null && dircm.isEnabled()) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), dircm);
            }
        }
        return out;
    }

    /** 读取载具配置中已经绑定受击骨的 EODAS 和 IRST。 */
    public List<BoneInfraredSearchConfig.Mount> resolveInfraredSearchDevices(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        return cfg == null ? List.of() : cfg.infraredSearchDevices();
    }

    /**
     * 解析载具上全部存活的主动电子战（{@code ecm_active}）骨块配置。
     *
     * <p>返回 {@code Map<骨块名, 配置>}；无配置返回 null。
     * 供 {@code RVP_EcmActiveManager} 判定载具是否具备主动ECM能力
     * （结合 {@code RVP_BoneModuleStateTable} 的骨块存活状态）。</p>
     */
    public @Nullable Map<String, BoneEcmActiveConfig> resolveEcmActiveDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneEcmActiveConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneEcmActiveConfig active = entry.getValue() == null ? null : entry.getValue().ecmActive();
            if (active != null) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), active);
            }
        }
        return out;
    }

    /** 只有显式列装 MAINTENANCE 的载具才具有快速维修能力；已列装设备可省略数值参数。 */
    public @Nullable MaintenanceModuleBinding resolveMaintenanceModule(@Nullable AbstractVehicle vehicle) {
        // 调用同一配置入口；不再为未配置的本体包或其它载具包自动列装快修。
        return resolveMaintenanceModule(vehicle == null ? null : vehicle.getVehicleId());
    }

    /** 按载具配置 ID 解析快修；数值默认值只补全已明确声明的设备参数。 */
    public @Nullable MaintenanceModuleBinding resolveMaintenanceModule(@Nullable ResourceLocation vehicleId) {
        VehicleHitboxConfig cfg = vehicleId == null ? null : configs.get(vehicleId);
        if (cfg != null) {
            for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
                BoneModuleConfig module = entry.getValue();
                if (module != null && module.maintenance() != null && module.modules().contains(BoneModuleType.MAINTENANCE)) {
                    return new MaintenanceModuleBinding(entry.getKey(), module.maintenance());
                }
            }
        }
        return null;
    }

    /**
     * 解析载具全部引擎部件骨（{@code modules} 含 ENGINE 的 {@code bone_modules} 条目）。
     * 返回 {@code Map<骨块名, 配置>}；未写 {@code engine} 子对象时回退 {@link BoneEngineConfig#defaults()}。
     * 无配置返回 null。供 {@code RVP_EngineDamageTable}（累计衰减）与
     * {@code RVP_EnginePowerHandler}（动力覆写）按骨取阈值/倍率。
     */
    public @Nullable Map<String, BoneEngineConfig> resolveEngineModules(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneEngineConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneModuleConfig moduleConfig = entry.getValue();
            if (moduleConfig != null && moduleConfig.hasModules()
                    && moduleConfig.modules().contains(BoneModuleType.ENGINE)) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), moduleConfig.engine() != null
                        ? moduleConfig.engine() : BoneEngineConfig.defaults());
            }
        }
        return out;
    }

    /** 单块引擎骨的配置（无配置返回 null）；供直击累计路径按命中骨取阈值。 */
    public @Nullable BoneEngineConfig resolveEngineConfig(AbstractVehicle vehicle, String boneName) {
        var modules = resolveEngineModules(vehicle);
        return modules == null ? null : modules.get(boneName);
    }

    /**
     * 解析载具全部炮管部件骨（{@code modules} 含 BARREL 的 {@code bone_modules} 条目）。
     * 返回 {@code Map<骨块名, 配置>}；未写 {@code barrel} 子对象时回退 {@link BoneBarrelConfig#defaults()}。
     * 无配置返回 null。供 {@code RVP_BarrelDamageTable}（累计）与射击 gate 按骨取阈值。
     */
    public @Nullable Map<String, BoneBarrelConfig> resolveBarrelModules(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneBarrelConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneModuleConfig moduleConfig = entry.getValue();
            if (moduleConfig != null && moduleConfig.hasModules()
                    && moduleConfig.modules().contains(BoneModuleType.BARREL)) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), moduleConfig.barrel() != null
                        ? moduleConfig.barrel() : BoneBarrelConfig.defaults());
            }
        }
        return out;
    }

    /** 单块炮管骨的配置（无配置返回 null）；供直击累计路径按命中骨取阈值。 */
    public @Nullable BoneBarrelConfig resolveBarrelConfig(AbstractVehicle vehicle, String boneName) {
        if (vehicle == null || boneName == null) {
            return null;
        }
        var modules = resolveBarrelModules(vehicle);
        if (modules == null) {
            return null;
        }
        BoneBarrelConfig direct = modules.get(boneName);
        if (direct != null) {
            return direct;
        }
        String canonical = resolveModuleBoneName(vehicle, boneName);
        return canonical == null ? null : modules.get(canonical);
    }

    /**
     * 把炮管附件和爆反上的设备命中骨归一到模块主骨；几何位置和命中名称仍使用原骨。
     */
    public String resolveModuleBoneName(AbstractVehicle vehicle, String boneName) {
        return vehicle == null ? boneName : resolveModuleBoneName(vehicle.getVehicleId(), boneName);
    }

    /** 按载具 ID 的归一化入口（数据包解析/测试与运行期共用同一映射）。 */
    public String resolveModuleBoneName(@Nullable ResourceLocation vehicleId, @Nullable String boneName) {
        if (vehicleId == null || boneName == null) {
            return boneName;
        }
        VehicleHitboxConfig cfg = configs.get(vehicleId);
        if (cfg == null) {
            return boneName;
        }
        String canonical = cfg.moduleBoneName(boneName);
        return canonical == null ? boneName : canonical;
    }

    /**
     * [RVP] 部件失效冒烟开关（2026-09-28，用户定版按部件选配）：{@code bone_modules}
     * 条目 {@code smoke} 字段，缺省 true（不写即冒烟）。供
     * {@code RVP_DamagedPartSmokeEmitter} 决定该骨失效时是否生成黑烟。
     */
    public boolean isPartSmokeEnabled(AbstractVehicle vehicle, String boneName) {
        if (vehicle == null || boneName == null) {
            return true;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null) {
            return true;
        }
        // 设备跟随爆反脱落，不在原位发烟。附属碰撞骨和主骨返回相同结果。
        BoneModuleConfig moduleConfig = cfg.moduleConfigFor(boneName);
        return moduleConfig == null || (!moduleConfig.modules().contains(BoneModuleType.ERA) && moduleConfig.smoke());
    }

    /**
     * [RVP] 武器站炮管骨解析（2026-09-28 炮管部件）：本体 {@code WeaponUnitData.initStructureModel}
     * 约定炮管骨 = {@code structure_bone + "_barrel"}（如 turret→turret_barrel，炮管俯仰组与
     * 炮管 OBB 挂该骨）；结构模型无该骨时回退 {@code structure_bone} 本名（同轴机枪站
     * {@code turret_machine_gun_barrel} 形态——structure_bone 本身即炮管骨）。
     * 结构模型不可用或两骨均不存在时返回 null（无炮管语义，射击 gate 放行）。
     */
    public @Nullable String resolveBarrelBone(AbstractVehicle vehicle, WeaponUnit weaponUnit) {
        if (vehicle == null || weaponUnit == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return null;
        }
        String structureBone = weaponUnit.getData() == null ? null : weaponUnit.getData().getStructureBone();
        if (structureBone == null || structureBone.isBlank()) {
            return null;
        }
        String candidate = structureBone + "_barrel";
        if (boneExistsInStructureModel(cfg, candidate)) {
            return candidate;
        }
        if (boneExistsInStructureModel(cfg, structureBone)) {
            return structureBone;
        }
        return null;
    }

    /** 结构模型是否含指定骨（炮管骨候选存在性判定）。 */
    private boolean boneExistsInStructureModel(VehicleHitboxConfig cfg, String boneName) {
        if (cfg.structureModel == null) {
            return false;
        }
        BedrockModel model = CommonAssetsManager.structureModelManager()
                .getStructureModel(cfg.structureModel).orElse(null);
        return model != null && model.getBoneMap().containsKey(boneName);
    }

    /**
     * [RVP] 武器站炮管是否已损坏（BARREL 模块失效，2026-09-28）。
     * 炮管骨未配置 BARREL 部件时 {@code isModuleActive} 恒真 → 放行（未配置部件的炮管不会坏）。
     * 供 {@code RVP_WeaponBase.canShootOnServer} 射击 gate 与 gunner 选弹排除——站级判定，
     * 同武器站全部武器/弹种共享该结论。
     */
    public boolean isBarrelDestroyed(AbstractVehicle vehicle, WeaponUnit weaponUnit) {
        String barrelBone = resolveBarrelBone(vehicle, weaponUnit);
        if (barrelBone == null) {
            return false;
        }
        return !RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), barrelBone, BoneModuleType.BARREL);
    }

    /** 快速维修模块绑定：骨块名（可为虚拟骨 {@code __vehicle__}）+ 配置。 */
    public record MaintenanceModuleBinding(String bone, BoneMaintenanceConfig config) {
    }

    /**
     * 解析载具上全部启用中的被动电子战（{@code ecm_passive}）骨块配置。
     *
     * <p>返回 {@code Map<骨块名, 配置>}；无配置返回 null。
     * 供 {@code RVP_EcmPassiveManager} 判定载具是否具备被动电子战能力
     * （结合 {@code RVP_BoneModuleStateTable} 的骨块存活状态）。</p>
     */
    public @Nullable Map<String, BoneEcmPassiveConfig> resolveEcmDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return null;
        }
        Map<String, BoneEcmPassiveConfig> out = null;
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            BoneEcmPassiveConfig ecm = entry.getValue() == null ? null : entry.getValue().ecmPassive();
            if (ecm != null && !ecm.bands().isEmpty()) {
                if (out == null) {
                    out = new HashMap<>();
                }
                out.put(entry.getKey(), ecm);
            }
        }
        return out;
    }

    /**
     * 直击消耗骨块上全部"可被弹药击毁"的模块（机制一：OBB 单发命中）。
     *
     * <p>泛化了原 {@code tryTriggerEra}：命中骨块若挂多个模块（如 ERA + JAMMER 叠加），
     * 触发阈值判定通过后一次性全部置失效，各模块独立写状态、独立同步。
     * 仅当其中包含 ERA 模块时播放爆炸粒子/音效（ERA 专属观感）。</p>
     *
     * @param vehicle        目标载具
     * @param result         命中判定结果（必须携带骨块模块信息）
     * @param triggerDamage  触发判定用伤害值（低于 {@code minTriggerDamage} 不消耗）
     * @return 是否消耗了至少一个模块
     */
    public boolean tryDestroyBoneModules(AbstractVehicle vehicle, @Nullable HitboxDamageResult result, float triggerDamage) {
        return tryDestroyBoneModules(vehicle, result, triggerDamage, null, false, 0f);
    }

    /** 兼容入口：带射手、ERA 仍按模块前伤害判定（2026-09-27 前旧语义）。 */
    public boolean tryDestroyBoneModules(AbstractVehicle vehicle, @Nullable HitboxDamageResult result,
                                         float triggerDamage, @Nullable Entity shooter) {
        return tryDestroyBoneModules(vehicle, result, triggerDamage, shooter, false, 0f);
    }

    /**
     * 直击骨骼模块消耗（含引擎累计与部件战果通知）。
     *
     * <p>triggerDamage 语义（2026-09-27 用户定版分轨）：<b>ERA 用模块前伤害</b>（erode 骨倍率
     * 装甲前的值，保持旧平衡——装甲车 ERA 门槛按裸弹伤设计）；<b>其余模块（雷达/引擎/APS/
     * 干扰机等）用实际到骨伤害</b>（乘命中倍率、过装甲层后的最终入账值）——防弹衣逻辑：
     * 大倍率装甲骨上的雷达被小倍率弹蹭一下不该打坏。useFinalDamageForModules=true 时
     * triggerDamage 必须传入 applyArmor 之后的最终伤害。</p>
     *
     * @param shooter                   本次伤害的射手实体（弹体 owner / 激光射手 / 伤害源攻击者，
     *                                  可空——gunner 等非玩家射手不发展板通知）
     * @param useFinalDamageForModules  true = 非 ERA 模块（含引擎累计）按 finalBoneDamage
     *                                  （实际到骨伤害）判定，ERA 仍用 triggerDamage（模块前伤害）；
     *                                  false = 全模块按 triggerDamage（旧语义）
     * @param finalBoneDamage           实际到骨伤害：乘命中倍率、过装甲层后的最终入账值
     *                                  （useFinalDamageForModules=false 时不读）
     */
    public boolean tryDestroyBoneModules(AbstractVehicle vehicle, @Nullable HitboxDamageResult result,
                                         float triggerDamage, @Nullable Entity shooter,
                                         boolean useFinalDamageForModules, float finalBoneDamage) {
        // 无原始事件的调用保留旧的通知接收人。
        return tryDestroyBoneModules(vehicle, result, triggerDamage, shooter, useFinalDamageForModules, finalBoneDamage, null);
    }

    /** 对局策略读取原始伤害事件，通知仍发给 shooter。 */
    public boolean tryDestroyBoneModules(AbstractVehicle vehicle, @Nullable HitboxDamageResult result,
                                         float triggerDamage, @Nullable Entity shooter,
                                         boolean useFinalDamageForModules, float finalBoneDamage,
                                         @Nullable DamageSource source) {
        // 在任何独立部件记账之前检查与车体相同的对局规则。
        if (RVP_IffApi.blocksModuleDamage(vehicle, source, source == null ? null : source.getDirectEntity(), shooter)) return false;
        // [RVP] 引擎部件（2026-09-26）：窗口累计直击伤害——必须在无模块/低伤早退之前累计，
        // 三个调用方（RVP_BaseBullet 直击 / RVP_LaserWeapon 激光 / RVP_VehicleHurtScalingHandler
        // 本体武器重放）全部经过本方法，一处埋点全覆盖；累计跨过重损阈值即触发 ENGINE 模块失效。
        // 引擎累计在 useFinalDamageForModules=true 时同样用实际到骨伤害（用户 2026-09-27 定版）
        accumulateEngineDamage(vehicle, result,
                useFinalDamageForModules ? finalBoneDamage : triggerDamage, shooter);
        // [RVP] 炮管部件（2026-09-28，单档累计）：埋点与引擎同位（早退之前，三调用方全覆盖），
        // 累计跨过阈值即 BARREL 模块失效（炮管所在武器站禁止射击）
        accumulateBarrelDamage(vehicle, result,
                useFinalDamageForModules ? finalBoneDamage : triggerDamage, shooter);
        if (vehicle == null || result == null || result.modules().isEmpty()) {
            return false;
        }
        if (!(vehicle.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        // 命中附属骨时，累计伤害和状态都记在模块主骨上；旧写法骨名原样不变。
        String boneName = resolveModuleBoneName(vehicle, result.hitBoneName());
        if (boneName == null) {
            return false;
        }
        UUID vehicleId = vehicle.getUUID();
        // [RVP] 2026-09-27 分轨判定（用户定版）：ERA 按模块前伤害（旧平衡，装甲车 ERA 门槛
        // 按裸弹伤设计）；其余模块（雷达/引擎/APS/干扰机等）按实际到骨伤害 finalBoneDamage——
        // 乘命中倍率、过装甲层后的最终入账值（防弹衣逻辑：大倍率装甲骨上的雷达被小倍率弹
        // 蹭一下不该打坏）。useFinalDamageForModules=false 时两轨同值（旧语义兼容）。
        float moduleTriggerDamage = useFinalDamageForModules ? finalBoneDamage : triggerDamage;
        if (!Float.isFinite(moduleTriggerDamage) || moduleTriggerDamage < 0f) {
            return false;
        }
        // [RVP] 全模块累计化（2026-09-28 用户定版）：命中配置模块骨即把实际到骨伤害累入通用
        // 累计表（含 ERA）——各模块按自身累计阈值（min_damage 字段，语义改为"累计失效阈值"）
        // 判定失效：小口径蹭伤可攒、大口径一发照旧超阈。
        // 排除引擎/炮管骨：它们走下方专属累计段（子对象阈值）——2026-09-28 实测双重入账
        //（同一发 ×2：面板一发满 0/300 但两炮才失效，即本 bug），专属骨不通用入账
        boolean exclusiveBone = result.modules().contains(BoneModuleType.ENGINE)
                || result.modules().contains(BoneModuleType.ENGINE_DAMAGED)
                || result.modules().contains(BoneModuleType.BARREL);
        if (!result.modules().isEmpty() && !exclusiveBone) {
            RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, moduleTriggerDamage, vehicle.level().getGameTime());
            syncBoneDamageProgress(vehicle);
        }
        boolean anyDestroyed = updateTurretTraverseStage(vehicle, boneName, shooter);
        boolean destroyedEra = false;
        String destroyedRadarBone = null;
        for (BoneModuleType type : result.modules()) {
            if (type == BoneModuleType.ENGINE || type == BoneModuleType.ENGINE_DAMAGED
                    || type == BoneModuleType.BARREL || type.isTurretTraverse()) {
                // 分档部件按自身配置阈值处理，通用 min_damage 不得提前击毁。
                continue;
            }
            // [RVP] 累计失效判定（原单发 min_damage 门槛废除）：通用累计 ≥ 累计阈值（min_damage）
            // 即失效；min_damage 未配置（∞）＝该模块不可被直击打坏（保持现状）
            float threshold = result.minTriggerDamage();
            if (!Float.isFinite(threshold)
                    || RVP_BoneCumulativeDamageTable.getAccumulated(vehicleId, boneName) < threshold) {
                continue;
            }
            if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, type)) {
                anyDestroyed = true;
                if (type == BoneModuleType.ERA) {
                    destroyedEra = true;
                }
                if (type == BoneModuleType.RADAR) {
                    destroyedRadarBone = boneName;
                }
                // [RVP] 部件战果通知：摧毁部件推送给射手（展板下方 60 tick 文案）
                notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, type);
            }
        }
        if (!anyDestroyed) {
            return false;
        }
        syncBoneModuleState(vehicle);
        if (destroyedEra) {
            // 命中点优先（ERA 块在命中位置爆），无命中点回退载具包围盒中心
            Vec3 hitPoint = result.hitPoint() != null ? result.hitPoint() : vehicle.getBoundingBox().getCenter();
            float explosionScale = result.explosion() > 0f ? result.explosion() : 1f;
            spawnMchrEraExplosion(serverLevel, hitPoint, explosionScale);
        }
        if (destroyedRadarBone != null) {
            // [RVP] 雷达部件：模块失效即强制关闭对应雷达（toggle(false) 清锁定目标）；
            // 巡检兜底见 RVP_RadarModuleEnforcer，外置中继链经 hasAnyRadarOn 自动断开
            RVP_RadarModuleEnforcer.forceRadarOff(vehicle, destroyedRadarBone);
        }
        return true;
    }

    /**
     * [RVP] 引擎部件累计段：命中骨配置了 ENGINE 模块时，把本次直击伤害累入
     * {@link RVP_BoneCumulativeDamageTable}（无衰减永久累计）；累计跨过重损阈值
     * 且模块仍存活时触发 ENGINE 模块失效（进失效表 → 瘫痪档，可维修恢复）。
     * 累计值变化随 {@code RVP_EnginePowerHandler} 的档位差分自动同步客户端。
     */
    private void accumulateEngineDamage(@Nullable AbstractVehicle vehicle,
                                        @Nullable HitboxDamageResult result, float triggerDamage,
                                        @Nullable Entity shooter) {
        if (vehicle == null || result == null || triggerDamage <= 0f || vehicle.level().isClientSide()) {
            return;
        }
        // 关联命中骨归一到模块主骨后再查引擎配置（旧写法原样不变）。
        String boneName = resolveModuleBoneName(vehicle, result.hitBoneName());
        if (boneName == null) {
            return;
        }
        BoneEngineConfig engineConfig = resolveEngineConfig(vehicle, boneName);
        if (engineConfig == null) {
            return; // 命中骨未配置引擎部件：不累计
        }
        UUID vehicleId = vehicle.getUUID();
        float accumulated = RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, triggerDamage, vehicle.level().getGameTime());
        syncBoneDamageProgress(vehicle);
        boolean moduleAlive = RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.ENGINE);
        // [RVP] 引擎部件诊断（/rvpdebug engine on）：每次直击入账的完整数值链——
        // 入账伤害（分轨后实际到骨值）、累计（无衰减，永久）、阈值、模块存活，写入专有日志
        // logs/rvp_engine_debug.log（不污染 latest.log），供"累计是裸伤还是实际伤害"的实机对账
        org.ywzj.rvp.debug.RVP_EngineDebug.log(String.format(
                "%s(%d) 引擎骨=%s 入账=%.1f 累计=%.1f 受损阈=%.0f 瘫痪阈=%.0f 模块存活=%s",
                vehicle.getVehicleId(), vehicle.getId(), boneName,
                triggerDamage, accumulated,
                engineConfig.thresholdLight(), engineConfig.thresholdHeavy(), moduleAlive));
        if (!moduleAlive) {
            return; // 已瘫痪：不再重复通知
        }
        // 档位跨越判定：before = 本次累计前值（accumulate 为同步加法，差值即本次伤害）
        float before = accumulated - triggerDamage;
        if (accumulated + 1.0E-3f >= engineConfig.thresholdHeavy()) {
            // 跨过重损阈值：ENGINE 模块失效（瘫痪档），走标准失效广播（面板红框 / dev 队列 / 动画）
            RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.ENGINE);
            syncBoneModuleState(vehicle);
            // [RVP] 部件战果通知：单发跨两档时只报"摧毁引擎"，不叠报"重创发动机"
            notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.ENGINE);
        } else if (before < engineConfig.thresholdLight() && accumulated + 1.0E-3f >= engineConfig.thresholdLight()) {
            // 跨过受损阈值（功率降低）：ENGINE_DAMAGED 进入失效表（用户 2026-09-28 定版：重创=
            // 可修的失效设备）——随失效表持久化（跨退出重进保持）、维修面板失效置顶、
            // 可入维修顺序队列指定优先级、快修按设备配额恢复（恢复时清该骨累计）
            if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.ENGINE_DAMAGED)) {
                // 失效表变化广播（辅助设备面板/俯视图/冒烟/维修队列联动）
                syncBoneModuleState(vehicle);
            }
            // 同时向射手报"重创发动机"——一个受损窗期内只报一次
            // （tryMarkDamagedNotified 首次登记返回 true 即发；累计清零/快修后重新武装）
            if (RVP_BoneCumulativeDamageTable.tryMarkDamagedNotified(vehicleId, boneName)) {
                notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_ENGINE_DAMAGED, BoneModuleType.ENGINE);
            }
        }
    }

    /**
     * 哑火封锁（2026-09-28 用户定版）：哑火后 30 tick 内禁止再次射击（key = vehicleId|bone
     * → 解封 gameTime）。防连射窗口内连续 roll（连续哑火/哑火接炸膛），也给装填节奏留缓冲。
     */
    private static final java.util.Map<String, Long> BARREL_MISFIRE_UNTIL = new java.util.HashMap<>();

    /** 哑火封锁剩余 tick（<0 未封锁）。 */
    public static long getBarrelMisfireRemain(AbstractVehicle vehicle, String barrelBone, long gameTime) {
        if (vehicle == null || barrelBone == null) {
            return -1;
        }
        Long until = BARREL_MISFIRE_UNTIL.get(vehicle.getUUID() + "|" + barrelBone);
        return until == null ? -1 : until - gameTime;
    }

    /** 设置哑火封锁（哑火 roll 时调用）。 */
    public static void markBarrelMisfire(AbstractVehicle vehicle, String barrelBone, long gameTime, int durationTicks) {
        if (vehicle != null && barrelBone != null) {
            BARREL_MISFIRE_UNTIL.put(vehicle.getUUID() + "|" + barrelBone, gameTime + durationTicks);
        }
    }

    /** 炮管是否处于受损档（两档中间态：射击三选一判定用）——查失效表 BARREL_DAMAGED。 */
    public static boolean isBarrelDamagedStage(AbstractVehicle vehicle, String barrelBone) {
        return vehicle != null && barrelBone != null
                && !RVP_BoneModuleStateTable.isModuleActive(
                        vehicle.getUUID(), barrelBone, BoneModuleType.BARREL_DAMAGED);
    }

    /** 清除炮管受损档（快修/焊枪恢复 BARREL_DAMAGED 时；restore 幂等）。 */
    public static void clearBarrelDamagedStage(AbstractVehicle vehicle, String barrelBone) {
        if (vehicle != null && barrelBone != null) {
            RVP_BoneModuleStateTable.restoreModule(
                    vehicle.getUUID(), barrelBone, BoneModuleType.BARREL_DAMAGED);
        }
    }

    /**
     * [RVP] 炮管部件累计段（2026-09-28，单档）：命中骨配置了 BARREL 模块时，把本次直击
     * 实际到骨伤害累入 {@link RVP_BoneCumulativeDamageTable}（无衰减，只增不减）；累计跨过
     * {@link BoneBarrelConfig#getThreshold} 即 BARREL 模块失效（进失效表 → 整个炮管所在
     * 武器站禁止射击 + 持久化 + 冒烟 + 维修队列，战果通知"摧毁炮管"）。埋点与引擎累计
     * 同位（tryDestroyBoneModules 开头，弹体/激光/本体武器重放三调用方全覆盖）。
     */
    private void accumulateBarrelDamage(@Nullable AbstractVehicle vehicle,
                                        @Nullable HitboxDamageResult result, float triggerDamage,
                                        @Nullable Entity shooter) {
        if (vehicle == null || result == null || triggerDamage <= 0f || vehicle.level().isClientSide()) {
            return;
        }
        // 炮管附件的伤害统一累入主炮管并更新主骨状态（旧写法原样不变）。
        String boneName = resolveModuleBoneName(vehicle, result.hitBoneName());
        if (boneName == null) {
            return;
        }
        BoneBarrelConfig barrelConfig = resolveBarrelConfig(vehicle, boneName);
        if (barrelConfig == null) {
            return; // 命中骨未配置炮管部件：不累计
        }
        UUID vehicleId = vehicle.getUUID();
        float accumulated = RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, triggerDamage, vehicle.level().getGameTime());
        syncBoneDamageProgress(vehicle);
        // [RVP] 累计诊断（/rvpdebug engine on 专有日志）：炮管入账同写，供实机对账
        org.ywzj.rvp.debug.RVP_EngineDebug.log(String.format(
                "%s(%d) 炮管骨=%s 入账=%.1f 累计=%.1f 损坏阈=%.0f 模块存活=%s",
                vehicle.getVehicleId(), vehicle.getId(), boneName,
                triggerDamage, accumulated, barrelConfig.threshold(),
                RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.BARREL)));
        // [RVP] 两档判定（2026-09-28 用户定版）：先判彻底损坏（heavy），否则判受损档（light）
        //（+1e-3 浮点容差：累计恰等于阈值时必须立即失效，面板虚拟血量已显示 0）
        org.ywzj.rvp.debug.RVP_BarrelDebug.log(String.format(
                "入账: %s(%d) 骨=%s 本次=%.1f 累计=%.1f 损坏阈=%.0f 受损阈=%s 存活=%s",
                vehicle.getVehicleId(), vehicle.getId(), boneName, triggerDamage, accumulated,
                barrelConfig.threshold(), barrelConfig.hasDamagedStage() ? barrelConfig.thresholdLight() : -1,
                RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.BARREL)));
        if (accumulated + 1.0E-3f >= barrelConfig.threshold()) {
            clearBarrelDamagedStage(vehicle, boneName);
            org.ywzj.rvp.debug.RVP_BarrelDebug.log("跨损坏阈: 入失效表前");
            if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.BARREL)) {
                org.ywzj.rvp.debug.RVP_BarrelDebug.log("跨损坏阈: BARREL 已失效(广播+战果)");
                // 跨过损坏阈值：BARREL 模块失效（标准失效广播——面板红框/维修队列/冒烟/持久化）
                syncBoneModuleState(vehicle);
                // [RVP] 部件战果通知：向射手报"摧毁炮管"
                notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.BARREL);
            }
        } else if (barrelConfig.hasDamagedStage() && accumulated + 1.0E-3f >= barrelConfig.thresholdLight()) {
            // 跨过受损阈值（两档配置）：BARREL_DAMAGED 进失效表（2026-09-28 对齐引擎重创档——
            // 快修/焊枪可修、面板红框置顶、维修队列、持久化），此后每次射击三选一
            if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.BARREL_DAMAGED)) {
                org.ywzj.rvp.debug.RVP_BarrelDebug.log("跨受损阈: BARREL_DAMAGED 已失效(广播)");
                syncBoneModuleState(vehicle);
            }
        }
    }

    /**
     * [RVP] 部件战果通知：摧毁模块/引擎受损时向射手本人推送（命中展板下方 60 tick 文案）。
     * 射手非玩家（gunner/无人武器站）或被命中载具关闭 {@code hit_indicator_rvp} 时不发
     * （通知挂靠展板显隐，与展板一致）。
     */
    private static void notifyModuleHit(@Nullable Entity shooter, AbstractVehicle vehicle,
                                        int kind, BoneModuleType type) {
        if (!(shooter instanceof ServerPlayer player)) {
            return;
        }
        if (!INSTANCE.isHitIndicatorRvpEnabled(vehicle)) {
            return;
        }
        RVP_Network.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                S2CModuleHitNotify.create(kind, type.name()));
    }

    public String resolveHitboxDisplayName(AbstractVehicle vehicle, @Nullable String boneName) {
        if (boneName == null || boneName.isBlank()) {
            // 载具未配置 RVP 命中箱骨块（倍率骨骼）时，显示载具名称的翻译 key
            // （如 entity.rvp.t90m → 客户端渲染为 "T-90M 突破3"），取代原 "default"。
            // 非直击爆炸不经过本方法（boneDisplayName 为空串，客户端显示"爆炸"）。
            if (vehicle == null || vehicle.getVehicleId() == null) {
                return "default";
            }
            ResourceLocation id = vehicle.getVehicleId();
            return "entity." + id.getNamespace() + "." + id.getPath();
        }
        if (vehicle == null) {
            return boneName;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.aliasByBoneName == null || cfg.aliasByBoneName.isEmpty()) {
            return boneName;
        }
        String alias = cfg.aliasByBoneName.get(boneName);
        if (alias == null) {
            // 关联命中骨未单独配别名时回退模块主骨别名。
            String canonical = resolveModuleBoneName(vehicle, boneName);
            if (canonical != null && !canonical.equals(boneName)) {
                alias = cfg.aliasByBoneName.get(canonical);
            }
        }
        return alias == null ? boneName : alias;
    }

    /**
     * [RVP] 命中箱别名语言感知重载（2026-09-28 数据文件双语名机制）：中文环境（zh_*）
     * 且载具 JSON 配置了 {@code hitbox_display_name_CN}（与 hitbox_display_name 同构的
     * 顶层对象）时返回 CN 别名，否则回退英文名。服务端调用恒英文（isChineseUi dist 门）。
     * 回退链：CN 别名 → 英文别名 → 骨名/entity 翻译 key。
     */
    public String resolveHitboxDisplayNameLocalized(AbstractVehicle vehicle, @Nullable String boneName) {
        String fallback = resolveHitboxDisplayName(vehicle, boneName);
        if (boneName == null || boneName.isBlank() || !org.ywzj.rvp.client.util.RVP_LangHelper.isChineseUi()) {
            return fallback;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.aliasCnByBoneName == null || cfg.aliasCnByBoneName.isEmpty()) {
            return fallback;
        }
        String aliasCn = cfg.aliasCnByBoneName.get(boneName);
        if (aliasCn == null) {
            String canonical = resolveModuleBoneName(vehicle, boneName);
            if (canonical != null && !canonical.equals(boneName)) {
                aliasCn = cfg.aliasCnByBoneName.get(canonical);
            }
        }
        return aliasCn == null ? fallback : aliasCn;
    }

    /**
     * 解析载具全部骨模块配置的"骨名 → 模块类型集合"只读视图（辅助设备面板用）。
     *
     * <p>注意：底层 {@code moduleByBoneName} 为 HashMap 不保序，需要"载具数据出现顺序"
     * 的消费方（如辅助设备面板的行序号）应拿本表键集合去对照 {@code vehicle.getPartUnits()}
     * 的 JSON 顺序自行排序；无配置返回空 Map。</p>
     */
    public Map<String, Set<BoneModuleType>> resolveBoneModules(@Nullable AbstractVehicle vehicle) {
        return modulesForVehicleId(vehicle == null ? null : vehicle.getVehicleId());
    }

    /** 查询已显式声明的只读模块视图；命名空间不影响选择是否接管原生损伤配色。 */
    public Map<String, Set<BoneModuleType>> modulesForVehicleId(@Nullable ResourceLocation vehicleId) {
        return vehicleId == null ? Map.of() : boneModuleViews.getOrDefault(vehicleId, Map.of());
    }

    /**
     * [RVP] 快修默认维修优先级序列（2026-09-29 用户定版，§40；2026-11-06 方向机调到炮管之后）：
     * 未在面板配置维修顺序的设备按此序列排序——炮管最高（能还手才有维修窗口）→ 方向机
     * → 发动机（能走位）→ 雷达（能索敌）→ 主动对抗类（干扰物/DIRCM/ECM/干扰机，用户点名提前）
     * → APS（硬拦截收尾）→ 其它未来新增类型兜底尾位。骨的位次 = 骨上**最靠前的失效可修类型**
     * 在序列中的位置。
     */
    public static final List<BoneModuleType> DEVICE_REPAIR_PRIORITY = List.of(
            BoneModuleType.BARREL,
            BoneModuleType.BARREL_DAMAGED,
            BoneModuleType.TURRET_TRAVERSE,
            BoneModuleType.TURRET_TRAVERSE_DAMAGED,
            BoneModuleType.FCS,
            BoneModuleType.ENGINE,
            BoneModuleType.ENGINE_DAMAGED,
            BoneModuleType.RADAR,
            BoneModuleType.EODAS,
            BoneModuleType.IRST,
            BoneModuleType.COUNTERMEASURE,
            BoneModuleType.DIRCM,
            BoneModuleType.ECM_ACTIVE,
            BoneModuleType.ECM_PASSIVE,
            BoneModuleType.JAMMER,
            BoneModuleType.APS
    );

    /**
     * 骨的默认维修优先级位次（越小越先修）：骨上失效模块在
     * {@link #DEVICE_REPAIR_PRIORITY} 中最靠前者的下标；序列未点名的类型（未来新增/兜底）
     * 返回 {@code Integer.MAX_VALUE - 1}（排在点名类型之后、并列尾位）。
     */
    public static int resolveDevicePriorityRank(Set<BoneModuleType> inactiveTypes) {
        if (inactiveTypes == null || inactiveTypes.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE - 1;
        for (BoneModuleType type : inactiveTypes) {
            int index = DEVICE_REPAIR_PRIORITY.indexOf(type);
            if (index >= 0 && index < best) {
                best = index;
            }
        }
        return best;
    }

    /** 载具 JSON 顶层 {@code hit_indicator_rvp}（默认 true）：是否对命中该载具显示 RVP 命中提示。 */
    public boolean isHitIndicatorRvpEnabled(AbstractVehicle vehicle) {
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        return cfg == null || cfg.hitIndicatorRvp();
    }

    private void sanitizeModuleState(AbstractVehicle vehicle, VehicleHitboxConfig cfg) {
        if (RVP_BoneModuleStateTable.retainValidBones(vehicle.getUUID(), cfg.moduleByBoneName.keySet())
                && vehicle.level() instanceof ServerLevel) {
            syncBoneModuleState(vehicle);
        }
    }

    /**
     * 向跟踪该载具的客户端（含自身）广播骨骼模块失效状态。
     * 供本类与快速维修（{@code RVP_MaintenanceRuntimeManager}）在模块状态变化后统一调用：
     * 客户端 JS 动画（rvp_isEraActive / isModuleActive）与 HUD 据此恢复/隐藏渲染骨。
     */
    /** 累计进度差分缓存：UUID → 上次已推送快照（相同不发）。 */
    private static final Map<UUID, Map<String, Float>> LAST_DAMAGE_PROGRESS = new HashMap<>();

    /**
     * [RVP] 骨骼模块累计进度推送（2026-09-28 全模块累计化配套）：该载具全部骨累计快照
     * 差分发 {@code S2CBoneDamageProgress}（相同不发）——面板虚拟血量（阈值−已累计）消费。
     * 调用点：各累计段 + syncBoneModuleState（失效恢复全量补发）。
     */
    private static void syncBoneDamageProgress(AbstractVehicle vehicle) {
        if (vehicle == null || vehicle.level().isClientSide()) {
            return;
        }
        java.util.UUID vehicleId = vehicle.getUUID();
        Map<String, Float> snapshot = RVP_BoneCumulativeDamageTable.snapshotOf(vehicleId);
        Map<String, Float> last = LAST_DAMAGE_PROGRESS.get(vehicleId);
        if (last != null && last.equals(snapshot)) {
            return;
        }
        LAST_DAMAGE_PROGRESS.put(vehicleId, new HashMap<>(snapshot));
        RVP_Network.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> vehicle),
                org.ywzj.rvp.network.S2CBoneDamageProgress.create(vehicle.getId(), snapshot));
    }

    /** 载具离开世界：清累计进度差分缓存（实体 id 变化防陈旧推送）。 */
    public static void clearBoneDamageProgressCache(AbstractVehicle vehicle) {
        if (vehicle != null) {
            LAST_DAMAGE_PROGRESS.remove(vehicle.getUUID());
        }
    }

    /** 停服/断线：清空全部累计进度差分缓存，避免静态表跨世界残留。 */
    public static void clearBoneDamageProgressCacheAll() {
        LAST_DAMAGE_PROGRESS.clear();
    }

    /**
     * [RVP] 骨的累计失效阈值（面板虚拟血量分母）：bone_modules 骨 = 条目 min_damage；
     * 引擎骨 = 瘫痪阈（threshold_heavy）；炮管骨 = barrel threshold。未配置/∞ 返回 -1（无限）。
     * 方向机单档配置（threshold_heavy=0）没有二级损坏，分母退回一级阈值。
     */
    public float resolveBoneDamageThreshold(AbstractVehicle vehicle, String boneName) {
        if (vehicle == null || boneName == null) {
            return -1f;
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return -1f;
        }
        BoneModuleConfig moduleConfig = cfg.moduleByBoneName.get(boneName);
        var traverse = resolveTurretTraverseConfig(vehicle, boneName);
        if (traverse != null) {
            return traverse.thresholdHeavy() > 0 ? traverse.thresholdHeavy() : traverse.thresholdLight();
        }
        if (moduleConfig != null && Float.isFinite(moduleConfig.minTriggerDamage())) {
            return moduleConfig.minTriggerDamage();
        }
        BoneEngineConfig engine = resolveEngineConfig(vehicle, boneName);
        if (engine != null) {
            return engine.thresholdHeavy();
        }
        BoneBarrelConfig barrel = resolveBarrelConfig(vehicle, boneName);
        if (barrel != null) {
            return barrel.threshold();
        }
        return -1f;
    }

    /** 按骨取得方向机配置，验证绑定指向本车可回转武器站。 */
    public @Nullable BoneTurretTraverseConfig resolveTurretTraverseConfig(AbstractVehicle vehicle, String boneName) {
        VehicleHitboxConfig config = configs.get(vehicle.getVehicleId());
        if (config == null || "__vehicle__".equals(boneName)) return null;
        BoneModuleConfig bone = config.moduleByBoneName.get(boneName);
        if (bone == null || bone.turretTraverse() == null) return null;
        var part = vehicle.getPartUnit(bone.turretTraverse().partId()).orElse(null);
        if (!(part instanceof WeaponUnit unit)) return null;
        float nominalSpeed = unit.getData().getRotInfo().yRotSpeed;
        return Float.isFinite(nominalSpeed) && nominalSpeed > 0f ? bone.turretTraverse() : null;
    }

    /** 直击与爆炸共用骨累计值，只在跨档时更新持久化状态。 */
    private boolean updateTurretTraverseStage(AbstractVehicle vehicle, String boneName, @Nullable Entity shooter) {
        var config = resolveTurretTraverseConfig(vehicle, boneName);
        if (config == null) return false;
        UUID id = vehicle.getUUID();
        if (RVP_BoneModuleStateTable.isModuleDestroyed(id, boneName, BoneModuleType.TURRET_TRAVERSE)) return false;
        int stage = config.stage(RVP_BoneCumulativeDamageTable.getAccumulated(id, boneName));
        if (stage == 2 && RVP_BoneModuleStateTable.destroyModule(id, boneName, BoneModuleType.TURRET_TRAVERSE)) {
            RVP_BoneModuleStateTable.restoreModule(id, boneName, BoneModuleType.TURRET_TRAVERSE_DAMAGED);
            notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.TURRET_TRAVERSE);
            return true;
        }
        return stage == 1 && RVP_BoneModuleStateTable.destroyModule(id, boneName, BoneModuleType.TURRET_TRAVERSE_DAMAGED);
    }

    public static void syncBoneModuleState(AbstractVehicle vehicle) {
        // [RVP] 累计进度全量补发（2026-09-28）：失效恢复（余弹回满场景）时客户端虚拟血量同步刷新
        syncBoneDamageProgress(vehicle);
        RVP_Network.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> vehicle),
                S2CBoneModuleState.create(vehicle, RVP_BoneModuleStateTable.getInactiveModules(vehicle.getUUID()))
        );
    }

    // ─────────────────────────────────────────────────────────────
    // 机制二：按爆炸半径百分比破坏 ERA（HE 高爆弹 + 附近爆炸）
    // ─────────────────────────────────────────────────────────────

    /**
     * 按爆炸半径查阈值表，百分比破坏载具骨块上的"参与爆炸破坏"的模块（默认仅 ERA；
     * 叠加骨块如 ERA+JAMMER 只破坏 ERA，保留 JAMMER 功能）。
     *
     * @param vehicle          目标载具
     * @param explosionRadius  爆炸配置半径
     * @param hitPos           直击命中位（非直击传 null）
     * @param isDirectHit      true = 直击（有至少1块保底），false = 附近爆炸（无保底/距离衰减）
     */
    public static void destroyModulesByExplosionRadius(
            AbstractVehicle vehicle,
            float explosionRadius,
            @Nullable Vec3 hitPos,
            boolean isDirectHit
    ) {
        destroyModulesByExplosionRadius(vehicle, explosionRadius, hitPos, isDirectHit, null);
    }

    /**
     * 爆炸波及骨骼模块百分比破坏（shooter = 爆炸弹射手，可空；用于部件战果通知）。
     */
    public static void destroyModulesByExplosionRadius(
            AbstractVehicle vehicle,
            float explosionRadius,
            @Nullable Vec3 hitPos,
            boolean isDirectHit,
            @Nullable Entity shooter
    ) {
        // 无直接来源时保留原入口。
        destroyModulesByExplosionRadius(vehicle, explosionRadius, hitPos, isDirectHit, shooter, null);
    }

    /** 原事件实体可携带发出时的对局身份，不能由当前操作者替代。 */
    public static void destroyModulesByExplosionRadius(AbstractVehicle vehicle, float explosionRadius,
                                                       @Nullable Vec3 hitPos, boolean isDirectHit,
                                                       @Nullable Entity shooter, @Nullable Entity direct) {
        // 先让对局提供器校验原始归属。
        if (RVP_IffApi.blocksModuleDamage(vehicle, null, direct, shooter)) return;
        if (vehicle == null || vehicle.level().isClientSide()) {
            return;
        }
        // [RVP] 半径阈值前置（2026-09-29 视距判定性能保险）：≤5 百分比为 0，零开销直接返回
        //（遮挡映射都不建）
        if (explosionRadius <= 5f) {
            return;
        }
        VehicleHitboxConfig cfg = INSTANCE.configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return;
        }
        UUID vehicleId = vehicle.getUUID();
        // 收集"参与爆炸破坏"的候选骨块（骨块 → 其中参与爆炸破坏且仍激活的模块）
        List<String> activeBones = new ArrayList<>();
        for (String boneName : cfg.moduleByBoneName.keySet()) {
            boolean anyBlastActive = false;
            for (BoneModuleType type : cfg.moduleByBoneName.get(boneName).modules()) {
                if (type.participatesInBlastDestruction()
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, type)) {
                    anyBlastActive = true;
                    break;
                }
            }
            if (anyBlastActive) {
                activeBones.add(boneName);
            }
        }
        if (activeBones.isEmpty()) {
            return;
        }
        // [RVP] 爆心视距判定（2026-09-29 用户定版）：爆心到 ERA 骨 OBB 中心的连线被本车
        // 其它骨骼 OBB 阻挡 → 该 ERA 不参与爆炸破坏（半径再大也不炸，正面挨导弹不掉侧后
        // ERA）；百分比基数 = 可见块数。hitPos 为空（理论不发生）或模型解析失败时保持原行为。
        if (hitPos != null) {
            activeBones = filterBonesByLineOfSightWithResolution(vehicle, cfg, activeBones, hitPos);
            if (activeBones.isEmpty()) {
                return;
            }
        }

        int totalActive = activeBones.size();
        int destroyCount = calcDestroyCount(explosionRadius, totalActive, isDirectHit);
        if (destroyCount <= 0) {
            return;
        }

        // 按位置排序或随机
        List<String> sorted;
        if (isDirectHit && hitPos != null) {
            sorted = sortBonesByDistance(cfg, vehicle, activeBones, hitPos);
        } else {
            sorted = new ArrayList<>(activeBones);
            java.util.Collections.shuffle(sorted);
        }

        if (!(vehicle.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        int destroyed = 0;
        for (int i = 0; i < Math.min(destroyCount, sorted.size()); i++) {
            String boneName = sorted.get(i);
            BoneModuleConfig eCfg = cfg.moduleByBoneName.get(boneName);
            boolean destroyedAny = false;
            // 只对已经选中脱落的爆反联动其烟幕筒。独立发射器不参加爆反概率抽样，也不多占名额。
            for (BoneModuleType type : eCfg.modules()) {
                boolean attachedLauncher = type == BoneModuleType.COUNTERMEASURE && eCfg.modules().contains(BoneModuleType.ERA);
                if ((type.participatesInBlastDestruction() || attachedLauncher)
                        && RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, type)) {
                    destroyedAny = true;
                    // [RVP] 部件战果通知：爆炸波及摧毁的部件同样推送给射手
                    notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, type);
                }
            }
            if (destroyedAny) {
                float explosionScale = (eCfg != null && eCfg.explosion() > 0f) ? eCfg.explosion() : 1f;
                spawnEraEffect(serverLevel, vehicle, cfg, boneName, explosionScale);
                destroyed++;
            }
        }
        if (destroyed > 0) {
            INSTANCE.syncBoneModuleState(vehicle);
        }
    }

    /** 查阈值表决定破坏数量。 */
    private static int calcDestroyCount(float radius, int totalActive, boolean isDirectHit) {
        float percentage;
        if (radius <= 5f) {
            percentage = 0f;
        } else if (radius <= 8f) {
            percentage = 0.10f;
        } else if (radius <= 12f) {
            percentage = 0.25f;
        } else if (radius <= 18f) {
            percentage = 0.50f;
        } else {
            percentage = 1.0f; // 全毁
        }
        if (percentage <= 0f) {
            return 0;
        }
        int raw = (int) Math.floor(totalActive * percentage);
        if (isDirectHit && raw < 1) {
            raw = 1; // 直击至少 1 块保底
        }
        return Math.min(raw, totalActive);
    }

    /** 按每个 ERA bone 的 OBB 中心到 hitPos 的距离从小到大排序。 */
    private static List<String> sortBonesByDistance(
            VehicleHitboxConfig cfg, AbstractVehicle vehicle,
            List<String> boneNames, Vec3 hitPos
    ) {
        ResourceLocation structureId = cfg.structureModel;
        if (structureId == null) {
            return new ArrayList<>(boneNames);
        }
        BedrockModel model = CommonAssetsManager.structureModelManager().getStructureModel(structureId).orElse(null);
        if (model == null) {
            return new ArrayList<>(boneNames);
        }
        Map<String, BedrockBone> boneMap = model.getBoneMap();
        HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());

        Map<String, Double> distances = new HashMap<>();
        for (String name : boneNames) {
            List<ResolvedObb> resolvedObbs = resolveBoneObbs(vehicle, boneMap, namedBones, name, null);
            if (resolvedObbs.isEmpty()) {
                distances.put(name, Double.MAX_VALUE);
                continue;
            }
            double minDist = Double.MAX_VALUE;
            for (ResolvedObb resolvedObb : resolvedObbs) {
                Vector3f center = resolvedObb.obb().center();
                double d = new Vec3(center).distanceToSqr(hitPos);
                if (d < minDist) {
                    minDist = d;
                }
            }
            distances.put(name, minDist);
        }

        List<String> result = new ArrayList<>(boneNames);
        result.sort(Comparator.comparingDouble(distances::get));
        return result;
    }

    // ─────────────────────────────────────────────────────────────
    // [RVP] 爆心视距判定（2026-09-29 用户定版）：机制二破坏前按"爆心→ERA 骨 OBB 中心"
    // 连线做本车骨骼 OBB 遮挡测试——被挡住的 ERA 不参与爆炸破坏（半径再大也不炸）
    // ─────────────────────────────────────────────────────────────

    /** 遮挡入射判定 ε：命中点距爆心至少 0.2 格（防贴板 grazing 误挡 ERA 安装面）。 */
    private static final double LOS_MIN_ENTRY_DISTANCE = 0.2;
    /** 遮挡入射判定 ε：命中点至少位于线段 5% 处（与上条取与，双条件同满足才算遮挡）。 */
    private static final double LOS_MIN_ENTRY_FRACTION = 0.05;

    /** 直击车近距部件忽略遮挡的半径比例，只决定可见性。 */
    private static final float OVERPRESSURE_RADIUS_RATIO = 0.1f;
    /** 同车未直接命中的部件按实收伤害的比例入账。 */
    private static final float INDIRECT_MODULE_RATIO = 0.8f;
    /** 在距离衰减前封顶，介于常见火控失效值 100 和炮管轻损值 150 之间。 */
    private static final float INDIRECT_MODULE_CAP = 120f;
    /** 部件虚拟血量的距离衰减下限。 */
    private static final float DEVICE_FALLOFF_MIN = 0.05f;
    /** [RVP] 外源 mod 爆炸半径未知时的距离衰减参考半径（格，可调）；≤0 = 外源爆炸不衰减。 */
    private static final float FALLOFF_DEFAULT_RADIUS = 24f;

    /**
     * [RVP] 当前爆炸半径登记（§41.9）：RVP 弹 {@code triggerExplosion} 触发前 push 真实
     * 半径、finally pop——爆炸伤害结算（VehicleAttackEvent 钩子）在 同 tick 同线程 内发生，
     * 读到的即本次爆炸真实半径；外源 mod 爆炸无登记 → peek 返回
     * {@link #FALLOFF_DEFAULT_RADIUS}（固定参考半径）。仅服务端主线程使用。
     */
    private static final ThreadLocal<Float> CURRENT_EXPLOSION_RADIUS = new ThreadLocal<>();

    /** 登记本次爆炸半径（RVP 弹触发前调用，finally 必须 pop）。 */
    public static void pushExplosionRadius(float radius) {
        CURRENT_EXPLOSION_RADIUS.set(radius);
    }

    /** 清除登记（triggerExplosion 的 finally 调用）。 */
    public static void popExplosionRadius() {
        CURRENT_EXPLOSION_RADIUS.remove();
    }

    /** 读取登记的爆炸半径；无登记（外源 mod 爆炸）返回 {@link #FALLOFF_DEFAULT_RADIUS}。 */
    public static float peekExplosionRadius() {
        Float radius = CURRENT_EXPLOSION_RADIUS.get();
        return radius == null ? FALLOFF_DEFAULT_RADIUS : radius;
    }

    /**
     * 视距过滤入口：解析结构模型**全骨**实时 OBB（车体/装甲骨无模块但才是主要遮挡物，
     * {@code moduleByBoneName} 不含它们），每次爆炸建一次 {@code 骨名→OBB列表} 映射后走
     * 纯函数 {@link #filterBonesByLineOfSight}。模型/骨解析失败时原样返回候选（保守，
     * 不因解析问题静默清零全部破坏）。
     *
     * <p>2026-09-29 用户定版补充：**已被引爆的 ERA 骨 OBB 不再作为遮挡物**——ERA 爆掉后
     * 该块已不存在（JS 动画隐藏/实体上不参与爆炸破坏），其残影 OBB 挡住身后设备的视距线
     * 会造成"爆掉一块反而保护一片"的悖论，故构建遮挡映射时跳过 ERA 模块已失效的骨。</p>
     */
    private static List<String> filterBonesByLineOfSightWithResolution(
            AbstractVehicle vehicle, VehicleHitboxConfig cfg, List<String> candidates, Vec3 blastCenter) {
        ResourceLocation structureId = cfg.structureModel;
        if (structureId == null) {
            return candidates;
        }
        BedrockModel model = CommonAssetsManager.structureModelManager().getStructureModel(structureId).orElse(null);
        if (model == null) {
            return candidates;
        }
        Map<String, BedrockBone> boneMap = model.getBoneMap();
        HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
        UUID vehicleId = vehicle.getUUID();
        Map<String, List<OBB>> obbsByBone = new HashMap<>();
        for (String boneName : boneMap.keySet()) {
            // 已引爆的 ERA 骨不作为遮挡物（2026-09-29 用户定版，见方法注释）
            BoneModuleConfig moduleConfig = cfg.moduleConfigFor(boneName);
            if (moduleConfig != null && moduleConfig.modules().contains(BoneModuleType.ERA)
                    && !RVP_BoneModuleStateTable.isModuleActive(vehicleId, cfg.moduleBoneName(boneName), BoneModuleType.ERA)) {
                continue;
            }
            List<ResolvedObb> resolved = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, null);
            if (resolved.isEmpty()) {
                continue;
            }
            // 与爆反一体的发射筒也计入该侧的可见体积，不能反过来遮挡自身。
            String owner = moduleConfig != null && moduleConfig.modules().contains(BoneModuleType.ERA)
                    ? cfg.moduleBoneName(boneName) : boneName;
            List<OBB> obbs = obbsByBone.computeIfAbsent(owner, k -> new ArrayList<>(resolved.size()));
            for (ResolvedObb resolvedObb : resolved) {
                obbs.add(resolvedObb.obb());
            }
        }
        if (obbsByBone.isEmpty()) {
            return candidates;
        }
        return filterBonesByLineOfSight(blastCenter, obbsByBone, candidates);
    }

    /**
     * 视距过滤（纯逻辑，可 JUnit）：候选 ERA 骨**任一** OBB 中心到爆心的连线不被本车其它
     * 骨骼 OBB 阻挡即视为可见。防误挡三则：①候选自身骨的 OBB 不算遮挡；②爆心位于某
     * 遮挡 OBB 内部时该遮挡物不计（贴板/入车爆炸不应全挡）；③遮挡入射点需满足
     * {@link #LOS_MIN_ENTRY_DISTANCE}/{@link #LOS_MIN_ENTRY_FRACTION} 双 ε。无法解析 OBB
     * 的候选视为可见（保守）。
     */
    static List<String> filterBonesByLineOfSight(
            Vec3 blastCenter, Map<String, List<OBB>> obbsByBone, Collection<String> candidates) {
        return filterExplosionBones(blastCenter, obbsByBone, candidates, 0f);
    }

    // 只放宽直击车的模块可见性。球与任一 OBB 相交即放行一次，伤害仍按原中心距衰减。
    static List<String> filterExplosionBones(Vec3 blastCenter, Map<String, List<OBB>> obbsByBone,
                                             Collection<String> candidates, float directBlastRadius) {
        return filterExplosionBones(blastCenter, obbsByBone, candidates, directBlastRadius, null);
    }

    /** 直接命中的骨即使中心被遮挡也计入，所有路径共用一次候选遍历。 */
    static List<String> filterExplosionBones(Vec3 blastCenter, Map<String, List<OBB>> obbsByBone,
                                             Collection<String> candidates, float directBlastRadius,
                                             @Nullable String directBone) {
        double radius = Float.isFinite(directBlastRadius) ? directBlastRadius * OVERPRESSURE_RADIUS_RATIO : 0;
        Vector3f origin = radius > 0 ? blastCenter.toVector3f() : null;
        List<String> visible = new ArrayList<>();
        for (String bone : candidates) {
            List<OBB> own = obbsByBone.get(bone);
            if (bone.equals(directBone) || own == null || own.isEmpty()) {
                visible.add(bone);
                continue;
            }
            if (origin != null && own.stream().anyMatch(box ->
                    OBB.getClosestPointOBB(origin, box).distanceSquared(origin) <= radius * radius)) {
                visible.add(bone);
                continue;
            }
            for (OBB obb : own) {
                Vector3f center = obb.center();
                if (isLineUnblocked(blastCenter, new Vec3(center.x, center.y, center.z), bone, obbsByBone)) {
                    visible.add(bone);
                    break;
                }
            }
        }
        return visible;
    }

    /** 爆心→目标点连线是否无遮挡（遮挡物 = 除候选自身骨外的全部骨骼 OBB，见三则防误挡）。 */
    private static boolean isLineUnblocked(
            Vec3 blastCenter, Vec3 target, String candidateBone, Map<String, List<OBB>> obbsByBone) {
        double totalLength = target.subtract(blastCenter).length();
        if (totalLength < 1.0E-4) {
            return true; // 爆心就在 OBB 中心：视为可见
        }
        Vector3f from = new Vector3f((float) blastCenter.x, (float) blastCenter.y, (float) blastCenter.z);
        Vector3f to = new Vector3f((float) target.x, (float) target.y, (float) target.z);
        for (Map.Entry<String, List<OBB>> entry : obbsByBone.entrySet()) {
            if (entry.getKey().equals(candidateBone)) {
                continue; // ①候选自身骨的 OBB 不算遮挡
            }
            for (OBB blocker : entry.getValue()) {
                if (blocker.contains(blastCenter)) {
                    continue; // ②爆心在该遮挡物内部：不遮挡（贴板/入车爆炸不全挡）
                }
                var hit = blocker.clip(from, to);
                if (hit.isEmpty()) {
                    continue;
                }
                // ③双 ε 容差：入射点距爆心足够远才算真遮挡
                Vector3f hitPoint = hit.get();
                double entryDistance = new Vec3(hitPoint.x, hitPoint.y, hitPoint.z)
                        .subtract(blastCenter).length();
                if (entryDistance > LOS_MIN_ENTRY_DISTANCE
                        && entryDistance / totalLength > LOS_MIN_ENTRY_FRACTION) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 仅分配部件虚拟血量。直击骨全额，同车其它部件限额，旁车和近炸沿用原衰减。 */
    static float moduleExplosionCredit(float damage, float radius, Vec3 center, @Nullable List<OBB> boxes,
                                       boolean directVehicle, boolean directBone) {
        if (directVehicle && directBone) return damage;
        float base = directVehicle ? Math.min(INDIRECT_MODULE_CAP, damage * INDIRECT_MODULE_RATIO) : damage;
        if (!(radius > 0f) || boxes == null || boxes.isEmpty()) return base;
        double nearestSq = Double.MAX_VALUE;
        for (OBB box : boxes) {
            Vector3f c = box.center();
            nearestSq = Math.min(nearestSq, center.distanceToSqr(c.x, c.y, c.z));
        }
        return base * (float) Math.max(DEVICE_FALLOFF_MIN, 1.0 - 0.95 * Math.sqrt(nearestSq) / radius);
    }

    /**
     * 每个部件骨只结算一次，ERA 保留原有独立流程。
     * <p>设备骨：累计 ≥ min_damage → 逐模块失效；引擎骨：累计走专属两档（重创 ENGINE_DAMAGED
     * /瘫痪 ENGINE，与直击同构）；炮管骨：累计走专属两档（受损 BARREL_DAMAGED/损坏 BARREL）。
     * <b>虚拟骨排除</b>（2026-09-29 用户实测反馈）：结构模型中不存在的配置骨（如 {@code
     * ecm_bone}、{@code __vehicle__}）不参与——无空间位置、视距判定无意义，全车级系统
     * （ECM）不再被单发爆炸秒掉（要坏仍走直击累计/快修）。</p>
     *
     * <p>调用方 = RVP_VehicleHurtScalingHandler 爆炸伤害两入账点（RVP 弹 skip 路 amount /
     * 本体武器重放路 desiredFinal，REAPPLY_GUARD 防双计）。面板虚拟血量经
     * syncBoneDamageProgress 自动更新，失效三态随失效表自动刷新。</p>
     *
     * <p>直击骨不按中心距离打折。其余部件按最近 OBB 中心距离线性衰减，最低 5%。
     * 未知半径或无几何时只跳过距离衰减，仍执行同车分担上限。</p>
     */
    public void accumulateExplosionEquipmentDamage(
            AbstractVehicle vehicle, Vec3 blastCenter, float damage,
            @Nullable Entity shooter, float explosionRadius) {
        // 原有无上下文接口继续支持独立模组调用。
        accumulateExplosionEquipmentDamage(vehicle, blastCenter, damage, shooter, explosionRadius, null);
    }

    /** 复用实际伤害事件，避免失去已登记的延迟来源。 */
    public void accumulateExplosionEquipmentDamage(AbstractVehicle vehicle, Vec3 blastCenter, float damage,
                                                     @Nullable Entity shooter, float explosionRadius,
                                                     @Nullable DamageSource source) {
        // 由对局模块校验直接来源和原始事件。
        if (RVP_IffApi.blocksModuleDamage(vehicle, source, source == null ? null : source.getDirectEntity(), shooter)) return;
        if (vehicle == null || vehicle.level().isClientSide()
                || !Float.isFinite(damage) || damage <= 0f || blastCenter == null) {
            return;
        }
        VehicleHitboxConfig cfg = INSTANCE.configs.get(vehicle.getVehicleId());
        if (cfg == null || cfg.moduleByBoneName == null || cfg.moduleByBoneName.isEmpty()) {
            return;
        }
        UUID vehicleId = vehicle.getUUID();
        // 候选：设备骨 + 引擎骨 + 炮管骨（ERA 排除；模块仍激活；虚拟骨排除）
        List<String> candidates = new ArrayList<>();
        List<String> engineBones = new ArrayList<>();
        List<String> barrelBones = new ArrayList<>();
        for (Map.Entry<String, BoneModuleConfig> entry : cfg.moduleByBoneName.entrySet()) {
            String boneName = entry.getKey();
            BoneModuleConfig moduleConfig = entry.getValue();
            if (moduleConfig == null || !moduleConfig.hasModules()) {
                continue;
            }
            boolean hasEra = false;
            boolean hasEngine = false;
            boolean hasBarrel = false;
            boolean hasDestroyableDevice = false;
            for (BoneModuleType type : moduleConfig.modules()) {
                if (type == BoneModuleType.ERA) {
                    hasEra = true;
                } else if (type == BoneModuleType.ENGINE || type == BoneModuleType.ENGINE_DAMAGED) {
                    hasEngine = true;
                } else if (type == BoneModuleType.BARREL || type == BoneModuleType.BARREL_DAMAGED) {
                    hasBarrel = true;
                } else if (!type.isTurretTraverse() && type != BoneModuleType.MAINTENANCE
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, type)
                        && Float.isFinite(moduleConfig.minTriggerDamage())
                        && moduleConfig.minTriggerDamage() > 0f) {
                    hasDestroyableDevice = true;
                }
            }
            boolean hasTraverse = resolveTurretTraverseConfig(vehicle, boneName) != null
                    && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.TURRET_TRAVERSE);
            if (hasEra || (!hasEngine && !hasBarrel && !hasDestroyableDevice && !hasTraverse)) {
                continue; // ERA 排除；无任何可损伤角色（如纯维修骨）排除
            }
            candidates.add(boneName);
            if (hasEngine) {
                engineBones.add(boneName);
            }
            if (hasBarrel) {
                barrelBones.add(boneName);
            }
        }
        if (candidates.isEmpty()) {
            return;
        }
        // 视距过滤（§36 同款：爆心连线被本车其它骨骼 OBB 挡住即剔除；虚拟骨在此一并剔除）——
        // 遮挡映射在方法内构建一次（§41.9），视距过滤与逐骨距离衰减共用。
        // 读取本次同步爆炸的直击身份。只有车级信息时仍限制分担，不猜测全额部件。
        boolean directVehicle = RVP_ExplosionHitboxContext.isDirectVehicle(vehicleId);
        // 直击附属骨时归一到模块主骨，直击全额与可见性按同一部件结算。
        String directBone = cfg.moduleBoneName(RVP_ExplosionHitboxContext.directBone(vehicleId));
        ResourceLocation structureId = cfg.structureModel;
        BedrockModel model = structureId == null ? null
                : CommonAssetsManager.structureModelManager().getStructureModel(structureId).orElse(null);
        Map<String, List<OBB>> obbsByBone = new HashMap<>();
        List<String> visible;
        if (model == null) {
            // 保守回退（§36 定版）：结构模型解析失败时跳过遮挡和距离衰减
            visible = candidates;
        } else {
            Map<String, BedrockBone> boneMap = model.getBoneMap();
            // 虚拟骨排除（§38.4）：结构模型中不存在的配置骨不参与爆炸损伤
            List<String> realBones = new ArrayList<>();
            for (String bone : candidates) {
                if (boneMap.containsKey(bone)) {
                    realBones.add(bone);
                }
            }
            if (realBones.isEmpty()) {
                return;
            }
            HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
            for (String boneName : boneMap.keySet()) {
                // 已引爆的 ERA 骨不作为遮挡物（§38.6 同款）
                BoneModuleConfig occlCfg = cfg.moduleConfigFor(boneName);
                if (occlCfg != null && occlCfg.modules().contains(BoneModuleType.ERA)
                        && !RVP_BoneModuleStateTable.isModuleActive(vehicleId, cfg.moduleBoneName(boneName), BoneModuleType.ERA)) {
                    continue;
                }
                List<ResolvedObb> resolved = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, null);
                if (resolved.isEmpty()) {
                    continue;
                }
                // 关联命中骨 OBB 并入模块主骨条目：同部件共享可见性/距离衰减，同时仍可遮挡其它部件。
                String owner = cfg.moduleBoneName(boneName);
                if (owner == null) {
                    owner = boneName;
                }
                List<OBB> obbs = obbsByBone.computeIfAbsent(owner, k -> new ArrayList<>());
                for (ResolvedObb resolvedObb : resolved) {
                    obbs.add(resolvedObb.obb());
                }
            }
            if (obbsByBone.isEmpty()) {
                // 保守回退（§36 定版）：OBB 全部解析失败时跳过遮挡和距离衰减
                visible = realBones;
            } else {
                visible = filterExplosionBones(blastCenter, obbsByBone, realBones,
                        directVehicle ? explosionRadius : 0f, directBone);
            }
        }
        if (visible.isEmpty()) {
            return;
        }
        boolean anyAccumulated = false;
        boolean anyDestroyed = false;
        for (String boneName : visible) {
            // 所有虚拟血量共用一次结算，多个 OBB 不会重复扣血。
            float credit = moduleExplosionCredit(damage, explosionRadius, blastCenter, obbsByBone.get(boneName),
                    directVehicle, boneName.equals(directBone));
            if (credit <= 0f) {
                continue;
            }
            if (engineBones.contains(boneName)) {
                // 引擎骨：分配后入账专属两档（重创/瘫痪判定与直击 accumulateEngineDamage 同构）
                BoneEngineConfig engineConfig = resolveEngineConfig(vehicle, boneName);
                if (engineConfig == null) {
                    continue;
                }
                float accumulated = RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, credit, vehicle.level().getGameTime());
                anyAccumulated = true;
                float before = accumulated - credit;
                if (accumulated + 1.0E-3f >= engineConfig.thresholdHeavy()
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.ENGINE)) {
                    if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.ENGINE)) {
                        anyDestroyed = true;
                        notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.ENGINE);
                    }
                } else if (before < engineConfig.thresholdLight()
                        && accumulated + 1.0E-3f >= engineConfig.thresholdLight()
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.ENGINE)) {
                    if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.ENGINE_DAMAGED)) {
                        anyDestroyed = true;
                    }
                    if (RVP_BoneCumulativeDamageTable.tryMarkDamagedNotified(vehicleId, boneName)) {
                        notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_ENGINE_DAMAGED, BoneModuleType.ENGINE);
                    }
                }
            } else if (barrelBones.contains(boneName)) {
                // 炮管骨：分配后入账专属两档（受损/损坏判定与直击 accumulateBarrelDamage 同构）
                BoneBarrelConfig barrelConfig = resolveBarrelConfig(vehicle, boneName);
                if (barrelConfig == null) {
                    continue;
                }
                float accumulated = RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, credit, vehicle.level().getGameTime());
                anyAccumulated = true;
                if (accumulated + 1.0E-3f >= barrelConfig.threshold()
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.BARREL)) {
                    clearBarrelDamagedStage(vehicle, boneName);
                    if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.BARREL)) {
                        anyDestroyed = true;
                        notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.BARREL);
                    }
                } else if (barrelConfig.hasDamagedStage()
                        && accumulated + 1.0E-3f >= barrelConfig.thresholdLight()
                        && RVP_BoneModuleStateTable.isModuleActive(vehicleId, boneName, BoneModuleType.BARREL)) {
                    if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, BoneModuleType.BARREL_DAMAGED)) {
                        anyDestroyed = true;
                    }
                }
            } else {
                // 设备骨：累计 ≥ min_damage → 逐模块失效（只毁设备类型）
                BoneModuleConfig moduleConfig = cfg.moduleByBoneName.get(boneName);
                if (moduleConfig == null || ((!Float.isFinite(moduleConfig.minTriggerDamage())
                        || moduleConfig.minTriggerDamage() <= 0f) && moduleConfig.turretTraverse() == null)) {
                    continue;
                }
                float accumulated = RVP_BoneCumulativeDamageTable.accumulate(vehicleId, boneName, credit, vehicle.level().getGameTime());
                anyAccumulated = true;
                anyDestroyed |= updateTurretTraverseStage(vehicle, boneName, shooter);
                float deviceThreshold = moduleConfig.minTriggerDamage();
                if (!Float.isFinite(deviceThreshold) || deviceThreshold <= 0f
                        || accumulated + 1.0E-3f < deviceThreshold) {
                    continue;
                }
                for (BoneModuleType type : moduleConfig.modules()) {
                    if (type == BoneModuleType.ERA || type == BoneModuleType.ENGINE
                            || type == BoneModuleType.ENGINE_DAMAGED || type == BoneModuleType.BARREL
                            || type == BoneModuleType.BARREL_DAMAGED || type.isTurretTraverse()
                            || type == BoneModuleType.MAINTENANCE) {
                        continue;
                    }
                    if (RVP_BoneModuleStateTable.destroyModule(vehicleId, boneName, type)) {
                        anyDestroyed = true;
                        // [RVP] 部件战果通知：爆炸波及摧毁的设备同样推送给射手
                        notifyModuleHit(shooter, vehicle, S2CModuleHitNotify.KIND_MODULE_DESTROYED, type);
                    }
                }
                continue;
            }
            anyDestroyed |= updateTurretTraverseStage(vehicle, boneName, shooter);
        }
        if (anyAccumulated) {
            syncBoneDamageProgress(vehicle);
        }
        if (anyDestroyed) {
            syncBoneModuleState(vehicle);
        }
    }

    public String dumpResolveDebug(AbstractVehicle vehicle) {
        StringBuilder sb = new StringBuilder();
        sb.append("vehicleId=").append(vehicle == null ? "<null>" : vehicle.getVehicleId()).append('\n');
        if (vehicle == null) {
            return sb.toString();
        }
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            sb.append("config=<missing>\n");
            return sb.toString();
        }
        sb.append("structureModel=").append(cfg.structureModel).append('\n');
        sb.append("defaultFactor=").append(cfg.defaultFactor).append('\n');
        sb.append("loadedFactorKeys=").append(new ArrayList<>(cfg.factorByBoneName.keySet())).append('\n');
        for (var entry : cfg.factorByBoneName.entrySet()) {
            sb.append("factor[").append(entry.getKey()).append("]=").append(entry.getValue()).append('\n');
        }
        for (var entry : cfg.aliasByBoneName.entrySet()) {
            sb.append("alias[").append(entry.getKey()).append("]=").append(entry.getValue()).append('\n');
        }
        BedrockModel model = cfg.structureModel == null
                ? null
                : CommonAssetsManager.structureModelManager().getStructureModel(cfg.structureModel).orElse(null);
        if (model == null) {
            sb.append("model=<missing>\n");
            return sb.toString();
        }
        Map<String, BedrockBone> boneMap = model.getBoneMap();
        HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
        Set<String> allConfigBones = new LinkedHashSet<>();
        allConfigBones.addAll(cfg.factorByBoneName.keySet());
        allConfigBones.addAll(cfg.moduleByBoneName.keySet());
        for (String boneName : allConfigBones) {
            Optional<PartUnit<?>> partUnitOptional = vehicle.getPartUnit(boneName);
            int partUnitObbCount = partUnitOptional.map(partUnit -> partUnit.getOBBs().size()).orElse(0);
            BedrockBone bone = boneMap.get(boneName);
            int boneObbCount = bone == null ? 0 : OBB.getOBBsFromBone(bone, vehicle, namedBones).size();
            List<ResolvedObb> resolvedObbs = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, null);
            String source = resolvedObbs.isEmpty() ? "missing" : resolvedObbs.get(0).source();
            sb.append("bone=").append(boneName)
                    .append(" source=").append(source)
                    .append(" alias=").append(resolveHitboxDisplayName(vehicle, boneName))
                    .append(" resolvedObbs=").append(resolvedObbs.size())
                    .append(" partUnitPresent=").append(partUnitOptional.isPresent())
                    .append(" partUnitObbs=").append(partUnitObbCount)
                    .append(" boneExists=").append(bone != null)
                    .append(" boneObbs=").append(boneObbCount)
                    .append('\n');
        }
        return sb.toString();
    }

    private static List<ResolvedObb> resolveBoneObbs(
            AbstractVehicle vehicle,
            Map<String, BedrockBone> boneMap,
            HashSet<BedrockBone> namedBones,
            String boneName,
            @Nullable Set<String> configBones
    ) {
        // [RVP] 武器站按组细分（2026-09-28 命中修复）：炮管骨/站骨从归属 WeaponUnit 的
        // 实时 OBB 按组拆分——原实现对炮管骨（structureBone+"_barrel"，无同名 PartUnit）
        // 走 bone_fallback（静态 bind-pose），炮塔转动后残留"初始朝前位置"的固定命中盒；
        // 且炮管组实时 OBB 整包归入站骨（炮塔）骨名。见 {@link #resolveWeaponUnitSplitObbs}。
        List<ResolvedObb> weaponUnitSplit = resolveWeaponUnitSplitObbs(vehicle, boneName, configBones);
        if (weaponUnitSplit != null) {
            return weaponUnitSplit;
        }
        Optional<PartUnit<?>> partUnitOptional = vehicle.getPartUnit(boneName);
        if (partUnitOptional.isPresent()) {
            List<OBB> partUnitObbs = partUnitOptional.get().getOBBs();
            if (partUnitObbs != null && !partUnitObbs.isEmpty()) {
                List<ResolvedObb> resolved = new ArrayList<>(partUnitObbs.size());
                for (OBB obb : partUnitObbs) {
                    resolved.add(new ResolvedObb(obb, "part_unit"));
                }
                return resolved;
            }
        }
        // [RVP] 部件 structureBone 匹配（2026-09-28）：部件 id ≠ 骨名的部件（如烟幕发射器
        // 部件 turret_smoke_grenade_l 的 structure_bone = turret_smoke_grenade_l_barrel）——
        // 直接走 bone_fallback 会得到静态 bind-pose 残留命中盒（§29 同款问题），此处优先
        // 用该部件的实时 OBB（每 tick 随炮塔/车体更新）
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (partUnit.getData() != null && boneName.equals(partUnit.getData().getStructureBone())) {
                List<OBB> structureObbs = partUnit.getOBBs();
                if (structureObbs != null && !structureObbs.isEmpty()) {
                    List<ResolvedObb> resolved = new ArrayList<>(structureObbs.size());
                    for (OBB obb : structureObbs) {
                        resolved.add(new ResolvedObb(obb, "part_structure"));
                    }
                    return resolved;
                }
            }
        }
        BedrockBone bone = boneMap.get(boneName);
        if (bone == null) {
            return List.of();
        }
        // 调用与爆炸判定同源的具名盒，炮管下的独立骨保持当前炮塔、炮管姿态。
        var named = org.ywzj.rvp.util.RVP_NamedVehicleObbs.resolveBone(vehicle, boneName);
        if (!named.isEmpty()) {
            return named.stream().map(box -> new ResolvedObb(box.obb(), "bone_follow")).toList();
        }
        List<ResolvedObb> resolved = new ArrayList<>();
        for (OBB.CubeOBB cubeObb : OBB.getOBBsFromBone(bone, vehicle, namedBones)) {
            resolved.add(new ResolvedObb(cubeObb.obb(), "bone_fallback"));
        }
        return resolved;
    }

    /**
     * [RVP] 武器站按组细分 OBB 源（2026-09-28 命中修复，零 Mixin）。
     *
     * <p>本体 {@code WeaponUnitData.initStructureModel} 只把<b>炮塔组</b>（structureBone 骨，
     * yTurnGroup）与<b>炮管组</b>（structureBone+"_barrel" 骨，xTurnGroup）两组 cube 塞入
     * WeaponUnit 的 {@code partCubeOBBs}，两组实时跟随炮塔 yaw/炮管 pitch（每 tick
     * {@code updateOBBs} 刷新）。遍历 WeaponUnit：骨名匹配炮管骨 → 返回炮管组 OBB；
     * 匹配站骨 → 返回<b>非</b>炮管组 OBB（仅当炮管骨也是配置骨时才拆分，否则维持炮管组
     * 归站骨的旧行为保证兼容）。{@code partCubeOBBs} 经 {@code VehicleCubeOBB.update} 的
     * {@code group.globalTransform()} 吃到组旋转——实时正确。</p>
     *
     * <p>组判定零 Mixin：{@code PartUnit.getStructureGroup()} 公共、
     * {@code VehicleCubeOBB.group}/{@code VehicleCubeGroup.parent} 公共字段——
     * cube 的 group 沿 parent 链可达 structureGroup 且不等于它，即为炮管俯仰组。</p>
     *
     * @return 匹配武器站时返回细分 OBB；未匹配任何武器站（Engine 等非武器骨，其骨不随
     *         炮塔转、静态 fallback 正确）返回 null 走原逻辑
     */
    private static @Nullable List<ResolvedObb> resolveWeaponUnitSplitObbs(
            AbstractVehicle vehicle, String boneName, @Nullable Set<String> configBones) {
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (!(partUnit instanceof WeaponUnit weaponUnit)) {
                continue;
            }
            String structureBone = weaponUnit.getData() == null
                    ? null : weaponUnit.getData().getStructureBone();
            if (structureBone == null || structureBone.isBlank()) {
                continue;
            }
            String barrelBone = structureBone + "_barrel";
            boolean wantBarrel = boneName.equals(barrelBone);
            if (!wantBarrel && !boneName.equals(structureBone)) {
                continue;
            }
            if (!wantBarrel && (configBones == null || !configBones.contains(barrelBone))) {
                // 站骨且炮管骨未配置为独立命中骨：炮管组维持归站骨（旧行为），走原 part_unit 全量
                return null;
            }
            List<ResolvedObb> out = new ArrayList<>();
            for (VehicleCubeOBB cube : weaponUnit.getPartCubeOBBs()) {
                if (wantBarrel == isBarrelGroupCube(cube, weaponUnit)) {
                    out.add(new ResolvedObb(cube.obb(),
                            wantBarrel ? "weapon_unit_barrel" : "weapon_unit_structure"));
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
            // 该站无对应组 cube（异常结构）：继续尝试其它站 / 走原逻辑
        }
        return null;
    }

    /**
     * cube 是否属于武器站炮管组（xTurnGroup 及其子组）：group 沿 parent 链可达 structureGroup
     * 且非其本身。公共：俯视图（{@code RVP_EquipSkeletonRenderer}）按组拆分炮管线框复用。
     */
    public static boolean isBarrelGroupCube(VehicleCubeOBB cube, WeaponUnit weaponUnit) {
        VehicleCubeGroup group = cube.group;
        VehicleCubeGroup structureGroup = weaponUnit.getStructureGroup();
        if (group == null || structureGroup == null || group == structureGroup) {
            return false;
        }
        for (VehicleCubeGroup g = group.parent; g != null; g = g.parent) {
            if (g == structureGroup) {
                return true;
            }
        }
        return false;
    }

    /**
     * [RVP] 骨名 → 实时命中 OBB 列表（客户端部件损坏冒烟取样公共入口，2026-09-28）。
     *
     * <p>与命中判定同源：首选部件实例实时 OBB（{@code PartUnit.getOBBs()}，本体
     * {@code AbstractVehicle.tick → updateOBBs()} 每 tick 随载具旋转/位移更新，双端有效）；
     * 无部件实例的骨（如 Engine 结构骨）回退 {@link OBB#getOBBsFromBone}——namedBones 传
     * 全部具名骨，即<b>仅该骨自身 cubes + 匿名子骨</b>（不含具名子骨骼的 OBB，用户定版），
     * 且叠加 {@code vehicle.rotYXZ()/position()} 跟随车体实时变换（骨姿势为静态，车体变换实时）。
     * 无任何配置/模型时返回空列表（调用方跳过冒烟）。</p>
     */
    public List<OBB> resolveBoneObbsForSampling(AbstractVehicle vehicle, String boneName) {
        if (vehicle == null || boneName == null) {
            return List.of();
        }
        // 无 RVP 命中配置的载具：仍可尝试部件实例 OBB（部件 id=骨名时可用）
        VehicleHitboxConfig cfg = configs.get(vehicle.getVehicleId());
        if (cfg == null) {
            return vehicle.getPartUnit(boneName)
                    .map(partUnit -> partUnit.getOBBs() == null ? List.<OBB>of() : partUnit.getOBBs())
                    .orElse(List.of());
        }
        BedrockModel model = cfg.structureModel == null
                ? null
                : CommonAssetsManager.structureModelManager().getStructureModel(cfg.structureModel).orElse(null);
        if (model == null) {
            // 无结构模型：部件实例 OBB 兜底
            return vehicle.getPartUnit(boneName)
                    .map(partUnit -> partUnit.getOBBs() == null ? List.<OBB>of() : partUnit.getOBBs())
                    .orElse(List.of());
        }
        Map<String, BedrockBone> boneMap = model.getBoneMap();
        HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
        // [RVP] 冒烟骨都来自 bone_modules 配置键——传配置键集合启用武器站按组细分
        // （炮管骨 → 实时炮管组 OBB，冒烟取样点随炮塔/炮管转动正确）
        java.util.Set<String> samplingBones = new java.util.HashSet<>();
        if (cfg.moduleByBoneName != null) {
            samplingBones.addAll(cfg.moduleByBoneName.keySet());
        }
        if (cfg.factorByBoneName != null) {
            samplingBones.addAll(cfg.factorByBoneName.keySet());
        }
        List<ResolvedObb> resolved = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, samplingBones);
        List<OBB> result = new ArrayList<>(resolved.size());
        for (ResolvedObb resolvedObb : resolved) {
            result.add(resolvedObb.obb());
        }
        return result;
    }

    /**
     * 播放 ERA 模块爆炸特效（2026-09-19 用户定版：MCHR 爆炸特效，烟雾规模对齐
     * 武器爆炸半径 3 × 模块 {@code explosion} 缩放）。
     *
     * <p>特效位置优先取失效骨块的 OBB 中心（比旧实现的车体包围盒中心更符合
     * "这一块 ERA 爆了"的观感，多块连爆也不在同一点叠加）；结构模型不可解析时
     * 回退车体中心。音效由 {@code rvp:mchr_explosion} 事件在客户端按声速延迟播放
     * 近/远音（MISSILE 战斗部音色），服务端不再补播 {@code GENERIC_EXPLODE}。</p>
     */
    private static void spawnEraEffect(ServerLevel serverLevel, AbstractVehicle vehicle,
                                        VehicleHitboxConfig cfg, String boneName, float explosionScale) {
        spawnMchrEraExplosion(serverLevel, resolveBoneEffectPos(vehicle, cfg, boneName), explosionScale);
    }

    /** 解析失效骨块 OBB 的世界系中心（复用 {@link #resolveBoneObbs}）；不可解析时回退车体包围盒中心。 */
    private static Vec3 resolveBoneEffectPos(AbstractVehicle vehicle, @Nullable VehicleHitboxConfig cfg, String boneName) {
        // 无命中配置（cfg null）：回退载具包围盒中心（调用方多为特效定位，不做硬失败）
        if (cfg == null) {
            return vehicle.getBoundingBox().getCenter();
        }
        ResourceLocation structureId = cfg.structureModel;
        if (structureId != null) {
            BedrockModel model = CommonAssetsManager.structureModelManager()
                    .getStructureModel(structureId).orElse(null);
            if (model != null) {
                Map<String, BedrockBone> boneMap = model.getBoneMap();
                HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
                List<ResolvedObb> resolved = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, null);
                if (!resolved.isEmpty()) {
                    Vector3f center = resolved.get(0).obb().center();
                    return new Vec3(center.x(), center.y(), center.z());
                }
            }
        }
        return vehicle.getBoundingBox().getCenter();
    }

    /**
     * ERA 爆炸统一发布 MCHR 爆炸视觉事件：烟雾规模 = 武器爆炸半径 3 × 模块
     * {@code explosion} 缩放（未配置即 3，与武器 JSON {@code explosion_radius: 3} 的
     * 爆炸烟雾同规模）；MISSILE 音色（战斗部爆轰观感）。
     */
    private static void spawnMchrEraExplosion(ServerLevel serverLevel, Vec3 pos, float explosionScale) {
        // ERA 模块爆炸无武器爆炸配置，自定义音效传 null 按MISSILE 默认音色。
        RVP_DefaultExplosionVisualService.spawn(serverLevel, pos,
                3.0f * Math.max(explosionScale, 0.25f), RVP_EnumWeaponKind.MISSILE, null);
    }

    /**
     * [RVP] 炮管炸膛特效（2026-09-28 两档炮管）：复用 ERA 的 MCHR 爆炸视觉，规模与单块
     * ERA 同级（scale 1.0 = 基准半径 3 格；0.67 实测被车体遮挡不可见）。在炮管骨 OBB
     * 中心爆（无 OBB 回退载具包围盒中心）。
     */
    public static void spawnBarrelBurstEffect(AbstractVehicle vehicle, String barrelBone) {
        if (vehicle == null || !(vehicle.level() instanceof ServerLevel serverLevel)) {
            org.ywzj.rvp.debug.RVP_BarrelDebug.log("炸膛特效: 非 ServerLevel 或 vehicle 为空，跳过");
            return;
        }
        try {
            Vec3 pos = resolveBoneEffectPos(vehicle, INSTANCE.configs.get(vehicle.getVehicleId()), barrelBone);
            org.ywzj.rvp.debug.RVP_BarrelDebug.log(String.format(
                    "炸膛特效: pos=[%.2f, %.2f, %.2f] radius=%.1f", pos.x, pos.y, pos.z, 3.0f));
            spawnMchrEraExplosion(serverLevel, pos, 1.0f);
            org.ywzj.rvp.debug.RVP_BarrelDebug.log("炸膛特效: 视觉事件已发布");
        } catch (Exception exception) {
            org.ywzj.rvp.debug.RVP_BarrelDebug.log("炸膛特效: 异常 " + exception);
            com.mojang.logging.LogUtils.getLogger().error("[RVP-Barrel] 炸膛特效发布失败", exception);
        }
    }

    /**
     * [RVP] 炮管炸膛升级流程（两档受损档射击 roll 命中时，由射击 gate 调用）：
     * 清受损档 → BARREL 进失效表（彻底损坏：站级禁射/持久化/冒烟/维修队列）→
     * 一次失效广播 → 炮管处爆炸特效 → 向射手战果通知"摧毁炮管"。
     *
     * @return 是否实际发生升级（BARREL 此前未失效）
     */
    public static boolean burstBarrel(AbstractVehicle vehicle, String barrelBone, @Nullable Entity shooter) {
        if (vehicle == null || barrelBone == null || vehicle.level().isClientSide()) {
            return false;
        }
        clearBarrelDamagedStage(vehicle, barrelBone);
        if (!RVP_BoneModuleStateTable.destroyModule(vehicle.getUUID(), barrelBone, BoneModuleType.BARREL)) {
            return false;
        }
        syncBoneModuleState(vehicle);
        org.ywzj.rvp.debug.RVP_BarrelDebug.log("炸膛流程: destroy=true sync完成 → 发布特效 @bone=" + barrelBone);
        spawnBarrelBurstEffect(vehicle, barrelBone);
        org.ywzj.rvp.debug.RVP_BarrelDebug.log("炸膛流程: 特效已发布");
        notifyModuleHit(shooter, vehicle, org.ywzj.rvp.network.S2CModuleHitNotify.KIND_MODULE_DESTROYED, BoneModuleType.BARREL);
        return true;
    }

    private static String fmt(float v) {
        if (!Float.isFinite(v)) {
            return "NaN";
        }
        return String.format("%.2f", v);
    }

    public record HitboxDamageResult(
            boolean enabled,
            float factor,
            float defaultFactor,
            @Nullable String hitBoneName,
            @Nullable ResourceLocation structureModel,
            int missingConfigBones,
            double hitDistance,
            @Nullable Vec3 hitPoint,
            Set<BoneModuleType> modules,
            Set<BoneModuleType> destroyedModules,
            float minTriggerDamage,
            float explosion
    ) {
        public static HitboxDamageResult disabled() {
            return new HitboxDamageResult(false, 1f, 1f, null, null, 0, Double.NaN,
                    null, Set.of(), Set.of(), Float.POSITIVE_INFINITY, 0f);
        }

        public static HitboxDamageResult defaulted(float defaultFactor, @Nullable ResourceLocation structureModel,
                                                   int missingBones, double hitDistance) {
            float def = Float.isFinite(defaultFactor) ? defaultFactor : 1f;
            return new HitboxDamageResult(true, Math.max(0f, def), def, null, structureModel,
                    missingBones, hitDistance, null, Set.of(), Set.of(), Float.POSITIVE_INFINITY, 0f);
        }

        /** 命中骨块是否挂有模块（ERA/TRACK/JAMMER 等）。 */
        public boolean hasModules() {
            return !modules.isEmpty();
        }

        /** 命中骨块是否仍存在"可被弹药击毁"的激活模块。 */
        public boolean hasActiveModules() {
            return modules.size() > destroyedModules.size();
        }

        /**
         * 骨块是否已失去对后续弹药的阻挡（ERA 模块失效 → 穿透）。
         * 由 resolve 候选循环用 passThrough() 判定，其余模块失效不穿透。
         */
        public boolean passThrough() {
            return destroyedModules.contains(BoneModuleType.ERA);
        }

        /** 兼容旧语义：该骨块是否包含 ERA 模块。 */
        public boolean era() {
            return modules.contains(BoneModuleType.ERA);
        }

        /** 触发阈值判定：有可击毁的激活模块且伤害超过阈值。 */
        public boolean shouldTriggerModules(float triggerDamage) {
            return hasActiveModules() && Float.isFinite(triggerDamage) && triggerDamage > minTriggerDamage;
        }
    }

    private record VehicleHitboxConfig(
            @Nullable ResourceLocation structureModel,
            float defaultFactor,
            Map<String, Float> factorByBoneName,
            Map<String, Float> vehicleExplosionFactorByBoneName,
            /** 独立受击 OBB 爆炸弱点倍率，缺省 1，不替代旧爆心射线倍率。 */
            Map<String, Float> hitboxExplosionFactorByBoneName,
            float vehicleExplosionFactorDefault,
            Map<String, BoneModuleConfig> moduleByBoneName,
            /**
             * 附加命中骨 → 共享累计伤害的模块主骨。未声明关联关系时为空表。
             */
            Map<String, String> moduleAliasByBoneName,
            /** 已解析的被动红外设备，供扫描、滤镜和调试命令共用。 */
            List<BoneInfraredSearchConfig.Mount> infraredSearchDevices,
            Map<String, String> aliasByBoneName,
            Map<String, String> aliasCnByBoneName,
            float coreDistanceScaleMultiplier,
            float armorMinDamage,
            float armorMaxDamage,
            boolean hitIndicatorRvp,
            /**
             * [RVP] 命中箱骨级入射角上界（{@code hitbox_max_incidence_angle}，2026-10-21）：
             * 骨名 → 上界（度）。命中该骨时入射角按 min(记录角, 骨上界) 再钳一次，
             * 使正面装甲（如首上/首上爆反）不吃大角度衰减折扣。空/缺省 = 不钳制。
             */
            @Nullable Map<String, Float> maxIncidenceAngleByBone,
            /**
             * [RVP] 全车入射角上界缺省（{@code hitbox_max_incidence_angle_default}，2026-10-22）：
             * 命中骨未在骨级表内（或骨未归属）时使用的全车上界（度）。
             * 优先级：骨名精确匹配 > 本缺省 > 90。90 = 不钳制。
             */
            float maxIncidenceAngleDefault
    ) {
        boolean isEnabled() {
            return defaultFactor != 1f
                    || (factorByBoneName != null && !factorByBoneName.isEmpty())
                    || (vehicleExplosionFactorByBoneName != null && !vehicleExplosionFactorByBoneName.isEmpty())
                    || vehicleExplosionFactorDefault != 1f
                    || !hitboxExplosionFactorByBoneName.isEmpty()
                    || (aliasByBoneName != null && !aliasByBoneName.isEmpty())
                    || (moduleByBoneName != null && !moduleByBoneName.isEmpty())
                    || (moduleAliasByBoneName != null && !moduleAliasByBoneName.isEmpty())
                    || (maxIncidenceAngleByBone != null && !maxIncidenceAngleByBone.isEmpty())
                    || maxIncidenceAngleDefault != 90f;
        }

        /** 把关联命中骨归一到模块主骨；未命中关联表时原样返回。 */
        @Nullable String moduleBoneName(@Nullable String boneName) {
            if (boneName == null) {
                return null;
            }
            return moduleAliasByBoneName == null ? boneName
                    : moduleAliasByBoneName.getOrDefault(boneName, boneName);
        }

        /** 命中骨对应的模块配置：关联命中骨取模块主骨的模块条目。 */
        @Nullable BoneModuleConfig moduleConfigFor(@Nullable String boneName) {
            String moduleBone = moduleBoneName(boneName);
            return moduleBone == null || moduleByBoneName == null ? null : moduleByBoneName.get(moduleBone);
        }

        /** 直击命中倍率：关联命中骨未单独配置时继承模块主骨倍率，再回退全车缺省。 */
        float directFactorFor(String boneName) {
            if (factorByBoneName != null && factorByBoneName.containsKey(boneName)) {
                return factorByBoneName.get(boneName);
            }
            String canonical = moduleAliasByBoneName == null ? null : moduleAliasByBoneName.get(boneName);
            if (canonical != null) {
                return factorByBoneName == null ? defaultFactor
                        : factorByBoneName.getOrDefault(canonical, defaultFactor);
            }
            return defaultFactor;
        }

        /** 载具爆炸倍率：关联命中骨未单独配置时继承模块主骨倍率，再回退全车缺省。 */
        float vehicleExplosionFactorFor(String boneName) {
            if (vehicleExplosionFactorByBoneName != null && vehicleExplosionFactorByBoneName.containsKey(boneName)) {
                return vehicleExplosionFactorByBoneName.get(boneName);
            }
            String canonical = moduleAliasByBoneName == null ? null : moduleAliasByBoneName.get(boneName);
            if (canonical != null && vehicleExplosionFactorByBoneName != null) {
                return vehicleExplosionFactorByBoneName.getOrDefault(canonical, vehicleExplosionFactorDefault);
            }
            return vehicleExplosionFactorDefault;
        }

        HitboxDamageResult resolve(BedrockModel model, AbstractVehicle vehicle, Vec3 segmentStart, Vec3 segmentEnd) {
            return resolve(model, vehicle, segmentStart, segmentEnd, false);
        }

        /**
         * useVehicleExplosionFactor=true：倍率取爆炸伤害倍率（{@code vehicle_explosion_damage_factor}，
         * 供爆炸伤害乘算，2026-09-20 拆分）；false：原直击命中箱倍率。
         */
        HitboxDamageResult resolve(BedrockModel model, AbstractVehicle vehicle, Vec3 segmentStart, Vec3 segmentEnd,
                boolean useVehicleExplosionFactor) {
            if ((factorByBoneName == null || factorByBoneName.isEmpty())
                    && (moduleByBoneName == null || moduleByBoneName.isEmpty())
                    && (!useVehicleExplosionFactor
                        || vehicleExplosionFactorByBoneName == null || vehicleExplosionFactorByBoneName.isEmpty())) {
                return HitboxDamageResult.defaulted(
                        useVehicleExplosionFactor ? vehicleExplosionFactorDefault : defaultFactor,
                        structureModel, 0, Double.NaN);
            }
            if (!RVP_PhysicsOnlyCollisionHelper.getPhysicsOnlyCubes(vehicle).isEmpty()
                    && RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHitPosition(vehicle, segmentStart, segmentEnd) == null
                    && RVP_PhysicsOnlyCollisionHelper.closestPhysicsOnlyHitPosition(vehicle, segmentStart, segmentEnd) != null) {
                return HitboxDamageResult.disabled();
            }
            Vector3f from = segmentStart.toVector3f();
            Vector3f to = segmentEnd.toVector3f();
            Map<String, BedrockBone> boneMap = model.getBoneMap();
            HashSet<BedrockBone> namedBones = new HashSet<>(boneMap.values());
            int missingBones = 0;

            List<HitCandidate> candidates = new ArrayList<>();
            Set<String> allConfigBones = new LinkedHashSet<>();
            allConfigBones.addAll(factorByBoneName.keySet());
            if (useVehicleExplosionFactor && vehicleExplosionFactorByBoneName != null) {
                allConfigBones.addAll(vehicleExplosionFactorByBoneName.keySet());
            }
            allConfigBones.addAll(moduleByBoneName.keySet());
            if (moduleAliasByBoneName != null) {
                allConfigBones.addAll(moduleAliasByBoneName.keySet());
            }

            for (String boneName : allConfigBones) {
                String moduleBone = moduleBoneName(boneName);
                BoneModuleConfig moduleConfig = moduleBone == null ? null : moduleByBoneName.get(moduleBone);
                // 爆炸倍率：per-bone vehicle_explosion_damage_factor → 关联模块主骨倍率 → 模块骨共用骨倍率 → 默认；
                // 直击倍率唯一来源 = hitbox_damage_factor（关联命中骨未单独配置时继承模块主骨倍率）。
                float factor = useVehicleExplosionFactor ? vehicleExplosionFactorFor(boneName)
                        : directFactorFor(boneName);
                List<ResolvedObb> resolvedObbs = resolveBoneObbs(vehicle, boneMap, namedBones, boneName, allConfigBones);
                if (resolvedObbs.isEmpty()) {
                    if (boneMap.get(boneName) == null && vehicle.getPartUnit(boneName).isEmpty()) {
                        missingBones++;
                    }
                    continue;
                }
                for (ResolvedObb resolvedObb : resolvedObbs) {
                    Vector3f hit = resolvedObb.obb().clip(from, to).orElse(null);
                    if (hit == null) {
                        continue;
                    }
                    Vec3 hitPoint = new Vec3(hit);
                    double distance = hitPoint.distanceTo(segmentStart);
                    candidates.add(new HitCandidate(
                            distance,
                            hitPoint,
                            boneName,
                            moduleBone == null ? boneName : moduleBone,
                            factor,
                            moduleConfig,
                            vehicle.getUUID()
                    ));
                }
            }

            if (candidates.isEmpty()) {
                return HitboxDamageResult.defaulted(defaultFactor, structureModel, missingBones, Double.NaN);
            }
            candidates.sort(Comparator.comparingDouble(HitCandidate::distance));
            for (HitCandidate candidate : candidates) {
                if (candidate.passThrough()) {
                    // ERA 模块失效 → 该骨块不再阻拦弹药（穿透）；其余模块失效不穿透
                    continue;
                }
                return result(candidate, missingBones);
            }
            return HitboxDamageResult.defaulted(defaultFactor, structureModel, missingBones, Double.NaN);
        }

        /** 将已选中的骨块转换为装甲与设备结算所用的结果。 */
        private HitboxDamageResult result(HitCandidate candidate, int missingBones) {
            float factor = Float.isFinite(candidate.factor()) ? candidate.factor() : defaultFactor;
            BoneModuleConfig moduleConfig = candidate.moduleConfig();
            boolean hasModules = moduleConfig != null && moduleConfig.hasModules();
            return new HitboxDamageResult(true, Math.max(0f, factor), defaultFactor, candidate.boneName(),
                    structureModel, missingBones, candidate.distance(), candidate.hitPoint(),
                    hasModules ? moduleConfig.modules() : Set.of(),
                    hasModules ? candidate.destroyedModules() : Set.of(),
                    hasModules ? moduleConfig.minTriggerDamage() : Float.POSITIVE_INFINITY,
                    hasModules ? moduleConfig.explosion() : 0f);
        }

        static @Nullable VehicleHitboxConfig parse(JsonObject obj) {
            ResourceLocation structure = parseId(GsonHelper.getAsString(obj, "structure_model", null));
            float def = GsonHelper.getAsFloat(obj, "hitbox_damage_factor_default", 1f);
            Map<String, Float> map = parseFactorMap(obj.get("hitbox_damage_factor"));
            // 爆炸伤害倍率（2026-09-20 拆分）：与直击 hitbox_damage_factor 同构，独立配置
            float explosionDef = GsonHelper.getAsFloat(obj, "vehicle_vehicle_explosion_damage_factor_default", 1f);
            Map<String, Float> explosionMap = parseFactorMap(obj.get("vehicle_explosion_damage_factor"));
            // 用户新增：实际直击骨 / 最近 OBB 的受爆倍率，与原爆心到车体中心射线倍率独立。
            Map<String, Float> blastHitboxMap = parseFactorMap(obj.get("hitbox_explosion_damage_factor"));
            // 新配置 bone_modules：骨骼模块体系（模块/门槛/爆炸档位/设备子对象）；
            // 命中倍率统一由 hitbox_damage_factor 提供（2026-09-27 统合，条目不再带 damage_factor）
            Map<String, BoneModuleConfig> moduleMap = parseBoneModuleMap(obj.get("bone_modules"));
            // 炮管附件与爆反挂载设备均可共用主骨的累计伤害、失效、贯穿与维修状态。
            Map<String, String> moduleAliasMap = parseModuleAliases(moduleMap, obj.get("bone_modules"));
            Map<String, String> aliasMap = parseAliasMap(obj.get("hitbox_display_name"));
            // 中文名映射（可选，2026-09-28）：与 hitbox_display_name 同构，缺省 null=未配置
            Map<String, String> aliasCnMap = parseAliasMap(obj.get("hitbox_display_name_CN"));
            // [RVP] 命中箱骨级入射角上界（2026-10-21）：骨名 → 上界（度），如首上/首上爆反 20。
            Map<String, Float> maxIncidenceMap = parseFactorMap(obj.get("hitbox_max_incidence_angle"));
            // [RVP] 全车入射角上界缺省（2026-10-22）：未命中骨级表时对全车生效；90 = 不钳制。
            float maxIncidenceDefault = Math.max(0f,
                    Math.min(GsonHelper.getAsFloat(obj, "hitbox_max_incidence_angle_default", 90f), 90f));
            float coreM = GsonHelper.getAsFloat(obj, "core_distance_scale_multiplier", 1f);
            // 装甲：armor_min_damage 与本体 damage_threshold 互斥（同时存在仅装甲生效）；
            // armor_max_damage 封在全部系数算完之后（最终伤害上限）。<=0 均视为未配置。
            float armorMin = Math.max(0f, GsonHelper.getAsFloat(obj, "armor_min_damage", 0f));
            float armorMax = Math.max(0f, GsonHelper.getAsFloat(obj, "armor_max_damage", 0f));
            boolean hitIndicatorRvp = GsonHelper.getAsBoolean(obj, "hit_indicator_rvp", true);
            // 显式载具级能力合并到虚拟骨；同一骨可同时挂 ECM 和快修，不能相互覆盖。
            BoneEcmActiveConfig vehicleEcmActive = BoneEcmActiveConfig.parse(obj.get("ecm_active"));
            BoneMaintenanceConfig vehicleMaintenance = BoneMaintenanceConfig.parse(obj.get("maintenance"));
            if (vehicleEcmActive != null || vehicleMaintenance != null) {
                if (moduleMap == null) moduleMap = new HashMap<>();
                moduleMap.put("__vehicle__", BoneModuleConfig.mergeVehicleCapabilities(
                        moduleMap.get("__vehicle__"), vehicleEcmActive, vehicleMaintenance));
            }
            if ((map == null || map.isEmpty())
                    && (moduleMap == null || moduleMap.isEmpty())
                    && (aliasMap == null || aliasMap.isEmpty())
                    && (aliasCnMap == null || aliasCnMap.isEmpty())
                    && def == 1f
                    && (explosionMap == null || explosionMap.isEmpty())
                    && explosionDef == 1f
                    && (blastHitboxMap == null || blastHitboxMap.isEmpty())
                    && coreM == 1f
                    && armorMin <= 0f
                    && armorMax <= 0f
                    && hitIndicatorRvp
                    && (maxIncidenceMap == null || maxIncidenceMap.isEmpty())
                    && maxIncidenceDefault == 90f) {
                return null;
            }
            return new VehicleHitboxConfig(
                    structure,
                    def,
                    map == null ? Map.of() : Map.copyOf(map),
                    explosionMap == null ? Map.of() : Map.copyOf(explosionMap),
                    blastHitboxMap == null ? Map.of() : Map.copyOf(blastHitboxMap),
                    explosionDef,
                    moduleMap == null ? Map.of() : Map.copyOf(moduleMap),
                    moduleAliasMap,
                    collectInfraredSearchDevices(moduleMap),
                    aliasMap == null ? Map.of() : Map.copyOf(aliasMap),
                    aliasCnMap == null ? Map.of() : Map.copyOf(aliasCnMap),
                    coreM,
                    armorMin,
                    armorMax,
                    hitIndicatorRvp,
                    maxIncidenceMap == null ? Map.of() : Map.copyOf(maxIncidenceMap),
                    maxIncidenceDefault
            );
        }

        private static List<BoneInfraredSearchConfig.Mount> collectInfraredSearchDevices(
                @Nullable Map<String, BoneModuleConfig> modules) {
            if (modules == null) return List.of();
            List<BoneInfraredSearchConfig.Mount> devices = new ArrayList<>();
            modules.forEach((bone, entry) -> {
                if (entry.infraredSearch() == null) return;
                for (BoneModuleType type : entry.modules()) {
                    if (type == BoneModuleType.EODAS || type == BoneModuleType.IRST) {
                        devices.add(new BoneInfraredSearchConfig.Mount(bone, type, entry.infraredSearch()));
                    }
                }
            });
            return List.copyOf(devices);
        }

        private static @Nullable ResourceLocation parseId(@Nullable String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String s = raw.trim();
            if (!s.contains(":")) {
                s = RVP_MOD.MOD_ID + ":" + s;
            }
            return ResourceLocation.tryParse(s);
        }

        private static @Nullable Map<String, Float> parseFactorMap(@Nullable JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            JsonObject obj = element.getAsJsonObject();
            Map<String, Float> map = new HashMap<>();
            for (var entry : obj.entrySet()) {
                String key = normalizeBone(entry.getKey());
                if (key == null) {
                    continue;
                }
                Optional<Float> val = tryFloat(entry.getValue());
                if (val.isPresent()) {
                    map.put(key, val.get());
                }
            }
            return map;
        }

        private static @Nullable Map<String, String> parseAliasMap(@Nullable JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            JsonObject obj = element.getAsJsonObject();
            Map<String, String> map = new HashMap<>();
            for (var entry : obj.entrySet()) {
                String key = normalizeBone(entry.getKey());
                if (key == null) {
                    continue;
                }
                if (entry.getValue() == null || !entry.getValue().isJsonPrimitive()) {
                    continue;
                }
                String alias = entry.getValue().getAsString();
                if (alias == null) {
                    continue;
                }
                alias = alias.trim();
                if (!alias.isEmpty()) {
                    map.put(key, alias);
                }
            }
            return map;
        }

        /** 解析新配置 {@code bone_modules}：每个骨块可挂多个模块（era/track/jammer 叠加）。 */
        private static @Nullable Map<String, BoneModuleConfig> parseBoneModuleMap(@Nullable JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            JsonObject obj = element.getAsJsonObject();
            Map<String, BoneModuleConfig> map = new HashMap<>();
            for (var entry : obj.entrySet()) {
                String key = normalizeBone(entry.getKey());
                if (key == null) {
                    continue;
                }
                BoneModuleConfig config = BoneModuleConfig.parse(entry.getValue());
                if (config != null && config.hasModules()) {
                    map.put(key, config);
                }
            }
            return map.isEmpty() ? null : map;
        }

        /**
         * 炮管保留 barrel.linked_bones；带设备的爆反可直接用 linked_bones 指定附属碰撞骨。
         * 独立配置过模块的骨仍归自己，避免重复受损或同一命中被左右两侧同时计算。
         */
        private static Map<String, String> parseModuleAliases(@Nullable Map<String, BoneModuleConfig> moduleMap,
                                                               @Nullable JsonElement rawModules) {
            if (moduleMap == null || moduleMap.isEmpty() || rawModules == null || !rawModules.isJsonObject()) {
                return Map.of();
            }
            Map<String, String> aliases = new HashMap<>();
            // 按声明顺序解析，重复声明时保留第一个主骨。
            for (var entry : rawModules.getAsJsonObject().entrySet()) {
                String owner = normalizeBone(entry.getKey());
                BoneModuleConfig config = moduleMap.get(owner);
                if (config == null) continue;
                List<String> linkedBones;
                if (config.modules().contains(BoneModuleType.BARREL) && config.barrel() != null) {
                    linkedBones = config.barrel().linkedBones();
                } else if (config.modules().contains(BoneModuleType.ERA) && config.modules().size() > 1) {
                    // 调用通用骨名列表解析，忽略空白、非字符串和重复项。
                    linkedBones = BoneBarrelConfig.parseLinkedBones(entry.getValue().getAsJsonObject().get("linked_bones"));
                } else {
                    continue;
                }
                for (String rawLinked : linkedBones) {
                    String linked = normalizeBone(rawLinked);
                    if (linked == null || linked.equals(owner) || moduleMap.containsKey(linked)) {
                        continue;
                    }
                    aliases.putIfAbsent(linked, owner);
                }
            }
            return aliases.isEmpty() ? Map.of() : Map.copyOf(aliases);
        }

        private static @Nullable String normalizeBone(@Nullable String raw) {
            if (raw == null) {
                return null;
            }
            String trimmed = raw.trim();
            return trimmed.isEmpty() ? null : trimmed;
        }

        private static Optional<Float> tryFloat(@Nullable JsonElement element) {
            if (element == null) {
                return Optional.empty();
            }
            try {
                if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
                    return Optional.of(element.getAsFloat());
                }
                if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                    String s = element.getAsString();
                    if (s == null || s.isBlank()) {
                        return Optional.empty();
                    }
                    return Optional.of(Float.parseFloat(s.trim()));
                }
            } catch (Exception ignored) {
            }
            return Optional.empty();
        }
    }

    private record HitCandidate(
            double distance,
            Vec3 hitPoint,
            /** 实际命中骨名（保留给命中显示/倍率/入射角等按骨配置使用）。 */
            String boneName,
            /** 承载模块状态与累计伤害的骨名（附属骨归一到模块主骨）。 */
            String moduleBoneName,
            float factor,
            @Nullable BoneModuleConfig moduleConfig,
            UUID vehicleId
    ) {
        /** 骨块是否已失去对后续弹药的阻挡（ERA 模块失效 → 穿透）。 */
        boolean passThrough() {
            return moduleConfig != null
                    && moduleConfig.modules().contains(BoneModuleType.ERA)
                    && INSTANCE.isModuleDestroyed(vehicleId, moduleBoneName, BoneModuleType.ERA);
        }

        /** 该骨块已失效的模块集合（用于结果携带，供 tryDestroyBoneModules 判定剩余激活模块）。 */
        Set<BoneModuleType> destroyedModules() {
            if (moduleConfig == null) {
                return Set.of();
            }
            Set<BoneModuleType> destroyed = java.util.EnumSet.noneOf(BoneModuleType.class);
            for (BoneModuleType type : moduleConfig.modules()) {
                if (INSTANCE.isModuleDestroyed(vehicleId, moduleBoneName, type)) {
                    destroyed.add(type);
                }
            }
            return destroyed;
        }
    }

    /**
     * 单块骨块的模块配置：伤害倍率 + 触发阈值 + ERA 特效 + 模块集合。
     * 一个骨块可挂多个模块（如 {@code ["era","jammer"]} 叠加），各模块独立失效。
     */
    private record BoneModuleConfig(
            float minTriggerDamage,
            float explosion,
            Set<BoneModuleType> modules,
            @Nullable BoneJammerConfig jammer,
            @Nullable BoneApsConfig aps,
            @Nullable BoneDircmConfig dircm,
            @Nullable BoneEcmPassiveConfig ecmPassive,
            @Nullable BoneEcmActiveConfig ecmActive,
            @Nullable BoneMaintenanceConfig maintenance,
            @Nullable BoneEngineConfig engine,
            @Nullable BoneBarrelConfig barrel,
            @Nullable BoneTurretTraverseConfig turretTraverse,
            /** 两种红外设备共用的扫描角度和距离参数。 */
            @Nullable BoneInfraredSearchConfig infraredSearch,
            boolean smoke
    ) {
        boolean hasModules() {
            return modules != null && !modules.isEmpty();
        }

        /**
         * 新配置 {@code bone_modules} 条目：模块集合 + 失效门槛 + ERA 爆炸档位 + 设备子对象。
         * ★命中倍率不在条目内（2026-09-27 统合）——统一由顶层 {@code hitbox_damage_factor} 提供；
         * 显式 modules 数组缺省或为空时不列装模块。
         * {@code smoke} 为部件失效冒烟开关（缺省 true，用户 2026-09-28 定版按部件选配）。
         */
        static @Nullable BoneModuleConfig parse(@Nullable JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            JsonObject obj = element.getAsJsonObject();
            float minTriggerDamage = parseMinTriggerDamage(obj);
            float explosion = GsonHelper.getAsFloat(obj, "explosion", 0f);
            Set<BoneModuleType> modules = parseModules(obj.get("modules"));
            // 空条目不自动获得 ERA 或其它模块，设备列装必须由 modules 显式声明。
            if (modules == null || modules.isEmpty()) return null;
            if (!Float.isFinite(minTriggerDamage) || minTriggerDamage < 0f) {
                minTriggerDamage = Float.POSITIVE_INFINITY;
            }
            if (!Float.isFinite(explosion) || explosion < 0f) {
                explosion = 0f;
            }
            // 一级标记只能由累计伤害写入。缺少合法绑定的方向机条目不注册。
            modules.remove(BoneModuleType.TURRET_TRAVERSE_DAMAGED);
            var traverse = modules.contains(BoneModuleType.TURRET_TRAVERSE)
                    ? BoneTurretTraverseConfig.parse(obj.get("turret_traverse")) : null;
            if (traverse == null) modules.remove(BoneModuleType.TURRET_TRAVERSE);
            var infraredSearch = modules.contains(BoneModuleType.EODAS) || modules.contains(BoneModuleType.IRST)
                    ? BoneInfraredSearchConfig.parse(obj.get("infrared_search")) : null;
            if (infraredSearch == null) {
                modules.remove(BoneModuleType.EODAS);
                modules.remove(BoneModuleType.IRST);
            }
            return new BoneModuleConfig(minTriggerDamage, explosion, modules,
                    BoneJammerConfig.parse(obj.get("jammer")), BoneApsConfig.parse(obj.get("aps")),
                    BoneDircmConfig.parse(obj.get("dircm")),
                    BoneEcmPassiveConfig.parse(obj.get("ecm_passive")),
                    BoneEcmActiveConfig.parse(obj.get("ecm_active")),
                    modules.contains(BoneModuleType.MAINTENANCE)
                            ? (obj.has("maintenance") ? BoneMaintenanceConfig.parse(obj.get("maintenance"))
                            : BoneMaintenanceConfig.defaults()) : null,
                    BoneEngineConfig.parse(obj.get("engine")),
                    BoneBarrelConfig.parse(obj.get("barrel")),
                    traverse,
                    infraredSearch,
                    GsonHelper.getAsBoolean(obj, "smoke", true));
        }

        /** 合并两个显式载具级能力；骨条目已有的参数优先，保留其余模块与绑定。 */
        private static BoneModuleConfig mergeVehicleCapabilities(@Nullable BoneModuleConfig original,
                @Nullable BoneEcmActiveConfig ecm, @Nullable BoneMaintenanceConfig maintenance) {
            BoneModuleConfig base = original == null ? new BoneModuleConfig(Float.POSITIVE_INFINITY, 0,
                    Set.of(), null, null, null, null, null, null, null, null, null, null, true) : original;
            Set<BoneModuleType> merged = java.util.EnumSet.noneOf(BoneModuleType.class);
            merged.addAll(base.modules());
            if (ecm != null) merged.add(BoneModuleType.ECM_ACTIVE);
            if (maintenance != null) merged.add(BoneModuleType.MAINTENANCE);
            return new BoneModuleConfig(base.minTriggerDamage(), base.explosion(), Set.copyOf(merged),
                    base.jammer(), base.aps(), base.dircm(), base.ecmPassive(),
                    base.ecmActive() == null ? ecm : base.ecmActive(),
                    base.maintenance() == null ? maintenance : base.maintenance(),
                    base.engine(), base.barrel(), base.turretTraverse(), base.infraredSearch(), base.smoke());
        }

        /** 通用触发阈值：优先 {@code min_damage}（新通用字段），回退 {@code min_trigger_damage}（旧 ERA 字段）。 */
        private static float parseMinTriggerDamage(JsonObject obj) {
            if (obj.has("min_damage")) {
                return GsonHelper.getAsFloat(obj, "min_damage", Float.POSITIVE_INFINITY);
            }
            return GsonHelper.getAsFloat(obj, "min_trigger_damage", Float.POSITIVE_INFINITY);
        }

        private static @Nullable Set<BoneModuleType> parseModules(@Nullable JsonElement element) {
            if (element == null || !element.isJsonArray()) {
                return null;
            }
            Set<BoneModuleType> modules = java.util.EnumSet.noneOf(BoneModuleType.class);
            for (JsonElement item : element.getAsJsonArray()) {
                if (item == null || !item.isJsonPrimitive()) {
                    continue;
                }
                BoneModuleType type = BoneModuleType.byName(item.getAsString());
                if (type != null) {
                    modules.add(type);
                }
            }
            return modules;
        }
    }

    private static final class ResolvedObb {
        private final OBB obb;
        private final String source;

        private ResolvedObb(OBB obb, String source) {
            this.obb = obb;
            this.source = source;
        }

        private OBB obb() {
            return obb;
        }

        private String source() {
            return source;
        }
    }
}
