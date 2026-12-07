package org.ywzj.rvp.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.vehicle.RVP_GroupedAmmoCompatibility;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData.FireControlSensorType;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.ResourceScanner;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_VehicleExtendedConfigManager extends SimplePreparableReloadListener<Map<ResourceLocation, JsonElement>> {

    public static final RVP_VehicleExtendedConfigManager INSTANCE = new RVP_VehicleExtendedConfigManager();

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private Map<ResourceLocation, VehicleExtendedConfig> configs = Map.of();
    /** 原始载具 JSON（含 rvp_custom_mounts / modding_only_multi 等 RVP 扩展字段），供服务端向客户端同步。 */
    private Map<ResourceLocation, JsonElement> rawVehicleJson = Map.of();

    private RVP_VehicleExtendedConfigManager() {}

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
        rawVehicleJson = Map.copyOf(map);
        Map<ResourceLocation, VehicleExtendedConfig> loaded = new HashMap<>();
        map.forEach((vehicleId, json) -> {
            if (!json.isJsonObject()) {
                return;
            }
            VehicleExtendedConfig cfg = parseVehicle(json.getAsJsonObject());
            if (cfg.isEnabled()) {
                loaded.put(vehicleId, cfg);
            }
        });
        configs = Map.copyOf(loaded);
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        event.addListener(INSTANCE);
    }

    /**
     * 供客户端在收到服务端同步的配置包（{@code S2CVehicleRvpConfig}）后填充配置。
     * 专用服务器下客户端不触发 {@link AddReloadListenerEvent}，改装工具/挂架等功能依赖该配置，
     * 故必须复用同一套解析逻辑。
     */
    public void applyFromJsonMap(Map<ResourceLocation, JsonElement> jsonMap) {
        apply(jsonMap, null, null);
    }

    /**
     * 用指定资源仓库手动重载（{@code /rvp reload} 轻量热重载调用）：prepare/apply 为 protected，
     * 外部触发不了，此入口让 rvp 载具包的载具 JSON 在不重载渲染模型/贴图的前提下刷新。
     */
    public void reloadFrom(ResourceManager resourceManager) {
        apply(prepare(resourceManager, null), null, null);
    }

    /** 服务端用于向客户端同步的原始载具 JSON（仅服务端有完整数据）。 */
    public Map<ResourceLocation, JsonElement> getRawVehicleJson() {
        return rawVehicleJson;
    }

    /** 已配置（非 EMPTY）的载具 id 集合，服务端同步时据此过滤载荷。 */
    public Set<ResourceLocation> getConfiguredVehicleIds() {
        return configs.keySet();
    }

    public VehicleExtendedConfig get(AbstractVehicle vehicle) {
        return vehicle == null ? VehicleExtendedConfig.EMPTY : configs.getOrDefault(vehicle.getVehicleId(), VehicleExtendedConfig.EMPTY);
    }

    /** 读取指定载具的观瞄吊舱试点站 ID 集合（不可变）；未知载具或缺省配置返回空集合。 */
    public static Set<String> getOpticalPodStations(@Nullable ResourceLocation vehicleId) {
        VehicleExtendedConfig config = vehicleId == null ? null : INSTANCE.configs.get(vehicleId);
        // 读取已解析的站 ID，确保只使用该载具自己声明的配置。
        return config == null ? Set.of() : config.opticalPodStations();
    }

    public boolean hasGroundContact(AbstractVehicle vehicle) {
        return !get(vehicle).groundContactPartIds().isEmpty();
    }

    /**
     * [RVP] 载具的船转向 depth 倍率（{@code physics_info.turn_depth_scale}）：仅服务端消费
     * （{@code VesselVehicle.tickMove()} 仅在服务端 tick 执行），由
     * {@code RVP_VesselTurnDepthMixin} 逐字段读取调用；未配置/配置非法返回 1.0（不缩放）。
     */
    public static float getTurnDepthScale(AbstractVehicle vehicle) {
        return INSTANCE.get(vehicle).turnDepthScale();
    }

    /**
     * [RVP] 载具是否启用持久区块保活（{@code rvp_persistent_chunk_lease}）：仅服务端消费
     * （{@code RVP_PersistentChunkLeaseEventHandler} 每 tick 查询），未配置返回 false。
     */
    public static boolean isPersistentChunkLease(AbstractVehicle vehicle) {
        return INSTANCE.get(vehicle).persistentChunkLease();
    }

    /**
     * [RVP] 载具装甲类型（{@code rvp_armor_type}，2026-10-20）：非 null 时攻击方武器的
     * direct_damage_factor / explosion_damage_factor 载具倍率按该实体类型 ID 查表
     * （查表收口 {@code RVP_DamageFactor#getFactor}，直击/近炸/激光/爆炸四条路径统一生效）。
     * 未配置返回 null（按真实实体类型查表）。伤害结算仅服务端执行，本访问器仅服务端消费。
     */
    @Nullable
    public static ResourceLocation getArmorTypeId(@Nullable AbstractVehicle vehicle) {
        return vehicle == null ? null : INSTANCE.get(vehicle).armorType();
    }

    /**
     * [RVP] 载具入射角上界（{@code rvp_max_incidence_angle}，2026-10-21）：命中该载具时
     * 入射角在记录点钳到 min(实际角, 本值)，直击角度衰减、跳弹门槛判定、爆炸引信衰减与
     * 调试包统一使用钳后角度（消费方 {@code RVP_BaseBullet}）。未配置/非法输入返回 90f（不钳制）。
     */
    public static float getMaxIncidenceAngle(@Nullable AbstractVehicle vehicle) {
        Float bound = vehicle == null ? null : INSTANCE.get(vehicle).maxIncidenceAngle();
        return bound == null ? 90f : bound;
    }

    /**
     * [RVP] 载具是否配置了 {@code rvp_auto_collective} 参数块（不校验 enabled）：
     * 供三态切换资格前置判定——未配置的载具（非本包直升机等）不参与三态机，
     * Z 键直接保持本体原版悬停开/关。
     */
    public static boolean hasAutoCollectiveConfig(@Nullable ResourceLocation vehicleId) {
        if (vehicleId == null) {
            return false;
        }
        RVP_VehicleExtendedConfigManager.VehicleExtendedConfig config = INSTANCE.configs.get(vehicleId);
        return config != null && config.autoCollective() != null;
    }

    /**
     * [RVP] 载具的自动总距模式参数（{@code rvp_auto_collective}，2026-10-05）。
     * 消费方 {@code RVP_AutoCollectiveHandler}（VehicleMoveEvent 每 tick，服务端），
     * 未配置返回 null = 该载具不支持自动总距。
     */
    @Nullable
    public static VehicleExtendedConfig.AutoCollectiveConfig getAutoCollectiveConfig(ResourceLocation vehicleId) {
        if (vehicleId == null) {
            return null;
        }
        // 非本包载具（其它载具包的直升机等）没有任何 RVP 扩展配置：configs 无条目，
        // Map.get 返回 null——必须判空返回 null（= 不支持自动总距），不能直接解引用
        // （2026-10-12 玩家崩服：非 RVP 直升机切自动总距态即 NPE，见 RVP_AutoCollectiveHandler）。
        RVP_VehicleExtendedConfigManager.VehicleExtendedConfig config = INSTANCE.configs.get(vehicleId);
        return config == null ? null : config.autoCollective();
    }

    /**
     * [RVP] 载具的开火声是否走"方向机同款"相机相对路径（{@code audio_info.camera_relative_fire_sound_distance} > 0）：
     * 仅客户端消费（{@code RVP_ClientCameraRelativeFireSound}），服务端返回 false。
     */
    public static boolean isCameraRelativeFireSoundEnabled(AbstractVehicle vehicle) {
        return getCameraRelativeFireSoundDistance(vehicle) > 0f;
    }

    /**
     * [RVP] 载具开火声的相机相对 distance 因子（{@code audio_info.camera_relative_fire_sound_distance}）。
     * 语义与本体 {@code VehicleSound} 的 distance 参数一致：骑乘者声音恒渲染在相机 8 格内
     * （该分支数学上与 distance 无关），非骑乘者可听半径 ≈ distance × 16 格
     * （distance = 4 即与本体现行 volume=4 开火声的 64 格远域完全一致）。未配置返回 0（功能关闭）。
     */
    public static float getCameraRelativeFireSoundDistance(AbstractVehicle vehicle) {
        return INSTANCE.get(vehicle).cameraRelativeFireSoundDistance();
    }

    /** 改装换弹允许的最大载具速度（km/h）：低于该值才可更换弹种。 */
    public static final double MAX_MODDING_SPEED_KPH = 5.0;

    /**
     * 载具是否有玩家或 gunner 乘员。
     * 目的：作为改装类交互的"有人"判定单一语义源，供 {@link #canModVehicle} 与
     * 潜行右键改装守卫 {@code RVP_ModdingInteractGuard} 共用，避免两处判定漂移。
     */
    public boolean hasPilotOrGunnerPassenger(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        for (net.minecraft.world.entity.Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof net.minecraft.world.entity.player.Player
                    || passenger instanceof org.ywzj.rvp.entity.gunner.GunnerEntity) {
                return true;
            }
        }
        return false;
    }

    /**
     * 改装换弹条件校验：仅当载具速度低于 {@link #MAX_MODDING_SPEED_KPH} 且
     * 载具上无玩家或 gunner 乘员时才允许更换武器（服务端权威校验 + 客户端按钮显隐共用）。
     */
    public boolean canModVehicle(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        // block/tick -> km/h：1 block = 1 m，20 tick/s，×3.6 → ×72
        double speedKph = vehicle.getDeltaMovement().length() * 72.0;
        if (speedKph >= MAX_MODDING_SPEED_KPH) {
            return false;
        }
        return !hasPilotOrGunnerPassenger(vehicle);
    }

    public boolean isModdingOnlyMulti(WeaponUnit weaponUnit, int weaponIndex) {
        if (weaponUnit == null || weaponIndex < 0) {
            return false;
        }
        VehicleExtendedConfig cfg = get(weaponUnit.getVehicle());
        return cfg.isModdingOnlyMulti(weaponUnit.getId(), weaponIndex);
    }

    public boolean shouldBlockRuntimeMultiCycle(WeaponUnit weaponUnit, int weaponIndex) {
        if (weaponUnit == null || weaponIndex < 0) {
            return false;
        }
        VehicleExtendedConfig cfg = get(weaponUnit.getVehicle());
        return cfg.shouldBlockRuntimeMultiCycle(weaponUnit.getId(), weaponIndex);
    }

    /**
     * 判断 F 键多弹种循环是否应被拦截。
     * <p>
     * 普通 {@code modding_only_multi} 槽（如 LAV25 / ZBL08A）：F 键一律拦截，组内子武器只能由改装工具切换。
     * grouped slot carrier（如 T90M 的 AP 组 + HE 组 {@code merge_into_previous_slot}）：装配器已把 AP/HE 合并为
     * 外层 {@code VehicleMultiWeapons}，此处直接放行，由本体 {@code cycleMultiWeapon} → 外层 multi 的
     * {@code cycleSubWeapon} 完成 AP ↔ HE 大组切换；组内子武器仍由改装工具选择。
     * </p>
     * <p>
     * 除了当前武器索引本身，还需检查代理展开后的多武器：炮塔武器栏里放导弹代理时，
     * F 键在炮塔上展开的是 missile 部件的 multi，若只按炮塔索引判定会漏拦，
     * 因此按该 multi 真实所属部件的配置复核。
     * </p>
     */
    public boolean shouldBlockCurrentMultiCycle(WeaponUnit weaponUnit) {
        if (weaponUnit == null) {
            return false;
        }
        if (isGroupedSlotCarrier(weaponUnit.getVehicle(), weaponUnit.getId(), weaponUnit.getCurrentWeaponIndex())) {
            return false;
        }
        if (shouldBlockRuntimeMultiCycle(weaponUnit, weaponUnit.getCurrentWeaponIndex())) {
            return true;
        }
        AbstractVehicleWeapon<?> current = weaponUnit.getCurrentWeapon().orElse(null);
        if (current instanceof VehicleMultiWeapons multi) {
            WeaponUnit owner = multi.getWeaponUnit();
            if (owner != null && owner != weaponUnit) {
                if (isGroupedSlotCarrier(owner.getVehicle(), owner.getId(), owner.getCurrentWeaponIndex())) {
                    return false;
                }
                return shouldBlockRuntimeMultiCycle(owner, owner.getCurrentWeaponIndex());
            }
        }
        return false;
    }

    public boolean hasGroupedWeaponSlots(AbstractVehicle vehicle, String partId) {
        if (vehicle == null || partId == null || partId.isBlank()) {
            return false;
        }
        return get(vehicle).hasGroupedWeaponSlots(partId);
    }

    public boolean isGroupedSlotCarrier(AbstractVehicle vehicle, String partId, int weaponIndex) {
        if (vehicle == null || partId == null || partId.isBlank() || weaponIndex < 0) {
            return false;
        }
        return get(vehicle).isGroupedSlotCarrier(partId, weaponIndex);
    }

    public boolean isMergeIntoPreviousSlot(AbstractVehicle vehicle, String partId, int weaponIndex) {
        if (vehicle == null || partId == null || partId.isBlank() || weaponIndex < 0) {
            return false;
        }
        return get(vehicle).isMergeIntoPreviousSlot(partId, weaponIndex);
    }

    public VehicleMultiWeapons resolveModdingTargetMulti(WeaponUnit weaponUnit, int weaponIndex) {
        if (weaponUnit == null || weaponIndex < 0 || weaponIndex >= weaponUnit.weapons.size()) {
            return null;
        }
        AbstractVehicleWeapon<?> topLevel = weaponUnit.weapons.get(weaponIndex);
        if (!(topLevel instanceof VehicleMultiWeapons topMulti)) {
            return null;
        }
        VehicleExtendedConfig cfg = get(weaponUnit.getVehicle());
        if (!cfg.isGroupedSlotCarrier(weaponUnit.getId(), weaponIndex)) {
            return topMulti;
        }
        VehicleMultiWeapons nestedCarrier = findNestedModdingCarrier(topMulti);
        return nestedCarrier != null ? nestedCarrier : topMulti;
    }

    public List<ModdingMultiEntry> getModdingOnlyEntries(AbstractVehicle vehicle) {
        VehicleExtendedConfig cfg = get(vehicle);
        List<ModdingMultiEntry> out = new ArrayList<>();
        cfg.moddingOnlyMultiByPartId().forEach((partId, weaponIndexes) -> {
            for (Integer weaponIndex : weaponIndexes) {
                out.add(new ModdingMultiEntry(partId, weaponIndex));
            }
        });
        return out;
    }

    /**
     * 改装界面分栏条目：把 grouped slot carrier（如 T90M/VT4 的 AP 组 + HE 组并槽）展开为
     * <b>每个分组合一栏</b>，而不是整个合并槽只显示一个栏。
     *
     * <p>展开规则：</p>
     * <ul>
     *   <li>普通 {@code modding_only_multi} 槽（如 LAV25/ZBL08A）：一条目，{@code groupIndex = -1}，
     *       行为与 {@link #getModdingOnlyEntries} 一致；</li>
     *   <li>grouped slot carrier（载波槽 {@code modding_only_multi} + 后续 {@code merge_into_previous_slot}
     *       槽）：载波槽展开为第 0 组，其后每个并入槽依次为第 1、2… 组——组序号即外层
     *       {@code VehicleMultiWeapons} 的子武器下标。</li>
     * </ul>
     *
     * @param groupId 配置里的 {@code save_id}（如 {@code main_gun_ap}），供界面作分栏标题；可能为 null
     */
    public List<ModdingGroupEntry> getModdingGroupEntries(AbstractVehicle vehicle) {
        VehicleExtendedConfig cfg = get(vehicle);
        List<ModdingGroupEntry> out = new ArrayList<>();
        cfg.moddingOnlyMultiByPartId().forEach((partId, weaponIndexes) -> {
            for (Integer weaponIndex : weaponIndexes) {
                if (cfg.isGroupedSlotCarrier(partId, weaponIndex)) {
                    out.add(new ModdingGroupEntry(partId, weaponIndex, 0, cfg.saveId(partId, weaponIndex)));
                    int cursor = weaponIndex + 1;
                    int group = 1;
                    while (cfg.isMergeIntoPreviousSlot(partId, cursor)) {
                        out.add(new ModdingGroupEntry(partId, weaponIndex, group, cfg.saveId(partId, cursor)));
                        cursor++;
                        group++;
                    }
                } else {
                    out.add(new ModdingGroupEntry(partId, weaponIndex, -1, cfg.saveId(partId, weaponIndex)));
                }
            }
        });
        return out;
    }

    static VehicleExtendedConfig parseVehicle(JsonObject obj) {
        Set<String> groundContactPartIds = parseGroundContactPartIds(obj);
        ResourceLocation structureModel = parseStructureModel(obj);
        Set<String> physicsOnlyBones = parsePhysicsOnlyBones(obj);
        Map<String, Set<Integer>> moddingOnlyMulti = parseModdingOnlyMulti(obj);
        Map<String, Set<Integer>> mergeIntoPreviousSlots = parseMergeIntoPreviousSlots(obj);
        Map<String, Map<Integer, String>> saveIds = parseWeaponSaveIds(obj);
        var ammoExclusions = parseAmmoExclusions(obj, mergeIntoPreviousSlots);
        FireControlSensorType defaultFireControlSensor = parseDefaultFireControlSensor(obj);
        Set<String> explicitSensorParts = defaultFireControlSensor == null ? Set.of() : parseExplicitSensorParts(obj);
        float turnDepthScale = parseTurnDepthScale(obj);
        float cameraRelativeFireSoundDistance = parseCameraRelativeFireSoundDistance(obj);
        boolean persistentChunkLease = parsePersistentChunkLease(obj);
        VehicleExtendedConfig.AutoCollectiveConfig autoCollective = parseAutoCollective(obj);
        Set<String> helipadBones = parseHelipadBones(obj);
        ResourceLocation armorType = parseArmorType(obj);
        Float maxIncidenceAngle = parseMaxIncidenceAngle(obj);
        boolean obbTopIgnoresIncidence = GsonHelper.getAsBoolean(obj, "rvp_obb_top_ignore_incidence", true);
        // 用顶层站 ID 清单判定该载具是否有观瞄吊舱试点配置。
        Set<String> opticalPodStations = parseOpticalPodStations(obj);
        if (groundContactPartIds.isEmpty()
                && physicsOnlyBones.isEmpty()
                && moddingOnlyMulti.isEmpty()
                && mergeIntoPreviousSlots.isEmpty()
                && defaultFireControlSensor == null
                && turnDepthScale == 1.0f
                && cameraRelativeFireSoundDistance == 0f
                && !persistentChunkLease
                && autoCollective == null
                && helipadBones.isEmpty()
                && armorType == null
                && maxIncidenceAngle == null
                && obbTopIgnoresIncidence
                && opticalPodStations.isEmpty()) {
            return VehicleExtendedConfig.EMPTY;
        }
        return new VehicleExtendedConfig(
                Set.copyOf(groundContactPartIds),
                structureModel,
                Set.copyOf(physicsOnlyBones),
                immutableIndexMap(moddingOnlyMulti),
                immutableIndexMap(mergeIntoPreviousSlots),
                immutableSaveIdMap(saveIds),
                ammoExclusions,
                defaultFireControlSensor,
                explicitSensorParts,
                turnDepthScale,
                cameraRelativeFireSoundDistance,
                persistentChunkLease,
                autoCollective,
                Set.copyOf(helipadBones),
                armorType,
                maxIncidenceAngle,
                obbTopIgnoresIncidence,
                opticalPodStations
        );
    }

    /** 只读顶层字符串数组；忽略空白和非字符串项，原样保留有效站 ID 供精确匹配。 */
    private static Set<String> parseOpticalPodStations(JsonObject obj) {
        JsonElement value = obj.get("rvp_optical_pod_stations");
        if (value == null || !value.isJsonArray()) {
            return Set.of();
        }
        Set<String> stations = new LinkedHashSet<>();
        for (JsonElement entry : value.getAsJsonArray()) {
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                String stationId = entry.getAsString();
                if (!stationId.isBlank()) {
                    stations.add(stationId);
                }
            }
        }
        return Set.copyOf(stations);
    }

    /** 读取每个合并槽首项的互斥规则，索引沿用原始 weapons 数组。 */
    private static Map<String, Map<Integer, List<RVP_GroupedAmmoCompatibility.Exclusion>>> parseAmmoExclusions(
            JsonObject obj, Map<String, Set<Integer>> mergeSlots) {
        if (mergeSlots.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<Integer, List<RVP_GroupedAmmoCompatibility.Exclusion>>> result = new HashMap<>();
        for (JsonElement element : obj.getAsJsonArray("parts")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject part = element.getAsJsonObject();
            String partId = GsonHelper.getAsString(part, "id", "").trim();
            Set<Integer> linkedIndexes = mergeSlots.get(partId);
            if (linkedIndexes == null || !part.has("weapons") || !part.get("weapons").isJsonArray()) {
                continue;
            }
            JsonArray weapons = part.getAsJsonArray("weapons");
            Map<Integer, List<RVP_GroupedAmmoCompatibility.Exclusion>> slots = new HashMap<>();
            for (int linkedIndex : linkedIndexes) {
                int firstIndex = linkedIndex - 1;
                if (firstIndex < 0 || firstIndex >= weapons.size() || !weapons.get(firstIndex).isJsonObject()) {
                    continue;
                }
                // 调用统一互斥规则解析，未配置时不为该槽建立规则。
                var rules = RVP_GroupedAmmoCompatibility.parse(
                        weapons.get(firstIndex).getAsJsonObject().get("rvp_ammo_exclusions"));
                if (!rules.isEmpty()) {
                    slots.put(firstIndex, rules);
                }
            }
            if (!slots.isEmpty()) {
                result.put(partId, Map.copyOf(slots));
            }
        }
        return Map.copyOf(result);
    }

    /** 载具级默认火控传感器；为空时保留所有武器站当前的配置。 */
    @Nullable
    private static FireControlSensorType parseDefaultFireControlSensor(JsonObject obj) {
        JsonElement value = obj.get("rvp_default_fire_control_sensor_type");
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            try {
                return FireControlSensorType.valueOf(value.getAsString().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // 载具默认值拼写错误时回退到已配置的武器站传感器。
            }
        }
        LOGGER.warn("[RVP] 无法识别 rvp_default_fire_control_sensor_type {}", value);
        return null;
    }

    /** 显式的 NONE 与其他站级值同等优先，有意关掉传感器时不继承载具默认。 */
    private static Set<String> parseExplicitSensorParts(JsonObject obj) {
        if (!obj.has("parts") || !obj.get("parts").isJsonArray()) {
            return Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonElement element : obj.getAsJsonArray("parts")) {
            if (!element.isJsonObject()) {
                continue;
            }
            var part = element.getAsJsonObject();
            JsonElement sensor = part.get("fire_control_sensor_type");
            String id = GsonHelper.getAsString(part, "id", "").trim();
            if (sensor != null && !sensor.isJsonNull() && !id.isEmpty()) {
                ids.add(id);
            }
        }
        return Set.copyOf(ids);
    }

    /**
     * [RVP] 入射角上界（{@code rvp_max_incidence_angle}，2026-10-21）：顶层数字，单位度，
     * 合法区间 [0,90]。配置后，命中该载具（含部件实体归并到根载具）的入射角在**记录点**即钳到
     * {@code min(实际角, 上界)}——直击角度衰减（{@code damage_decay} 的 {@code angle} 分段）、
     * 跳弹门槛判定（{@code bounce_incidence_angle}）、爆炸引信衰减与调试包统一使用钳后角度。
     * 语义为该载具碰撞箱的角度上界（替代已撤销的 ERA 全局上界 {@code eraMaxIncidenceAngle}，
     * 且覆盖面从"仅直击衰减"扩大到"跳弹同样受约束"）。未配置 = 90 = 不钳制；
     * 方块命中无载具侧配置，恒不钳制。非法值载入时 WARN 并按未配置处理。
     * 注意：本字段必须纳入 parseVehicle 的"全空即 EMPTY"早退判定与 isEnabled()，否则只配
     * 此字段的载具配置会静默失效（§45 审计教训）。
     */
    private static Float parseMaxIncidenceAngle(JsonObject obj) {
        if (!obj.has("rvp_max_incidence_angle")) {
            return null;
        }
        JsonElement element = obj.get("rvp_max_incidence_angle");
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            LOGGER.warn("[RVP-ImpactAngle] {} rvp_max_incidence_angle 必须为数字（度，[0,90]），已忽略",
                    obj.has("name") ? obj.get("name").getAsString() : "未知载具");
            return null;
        }
        float value = element.getAsFloat();
        if (!Float.isFinite(value) || value < 0f || value > 90f) {
            LOGGER.warn("[RVP-ImpactAngle] {} rvp_max_incidence_angle={} 越界（合法 [0,90]），已忽略",
                    obj.has("name") ? obj.get("name").getAsString() : "未知载具", value);
            return null;
        }
        return value;
    }

    /**
     * [RVP] 装甲类型（{@code rvp_armor_type}，2026-10-20）：顶层字符串，值为 Forge 实体类型 ID
     * （如 {@code ywzj_vehicle:wheeled_vehicle}）。配置后，其它武器弹药对该车的
     * {@code direct_damage_factor} / {@code explosion_damage_factor} 载具倍率查表按该装甲类型 ID
     * 进行（{@code vehicles} 未列装甲类型时回落 {@code vehicle_default}），实现
     * "履带车按轮式装甲结算"一类需求；查表收口在 {@code RVP_DamageFactor.getFactor}，
     * 直击/近炸/激光/爆炸四条路径统一生效。仅影响攻击方武器倍率查表；受击侧命中箱系数、
     * 装甲（armor_min/max）与本车 {@code vehicle_explosion_damage_factor} 不受影响。
     * 未配置/非法值返回 null（按真实实体类型查表）。
     * 注意：本字段必须纳入 parseVehicle 的"全空即 EMPTY"早退判定与 isEnabled()，否则只配
     * 此字段的载具配置会静默失效（§45 审计教训）。
     */
    private static ResourceLocation parseArmorType(JsonObject obj) {
        if (!obj.has("rvp_armor_type")) {
            return null;
        }
        JsonElement element = obj.get("rvp_armor_type");
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            LOGGER.warn("[RVP-ArmorType] {} rvp_armor_type 必须为字符串（实体类型 ID，如 ywzj_vehicle:wheeled_vehicle），已忽略",
                    obj.has("name") ? obj.get("name").getAsString() : "未知载具");
            return null;
        }
        String raw = element.getAsString().trim();
        ResourceLocation parsed = raw.isEmpty() ? null : ResourceLocation.tryParse(raw);
        if (parsed == null) {
            LOGGER.warn("[RVP-ArmorType] {} rvp_armor_type 非法实体类型 ID: \"{}\"，已忽略",
                    obj.has("name") ? obj.get("name").getAsString() : "未知载具", raw);
        }
        return parsed;
    }

    /**
     * [RVP] 舰船直升机停机坪骨骼（{@code rvp_helipads}，2026-10-07）：顶层字符串数组（骨骼名列表）
     * 或单字符串。骨骼需存在于该载具结构模型（*.structure.json 具名骨 + cube 定坪位/尺寸），
     * 世界系 OBB 由 {@code OBB.getOBBsFromBone} 按舰船实时位姿现算。
     * 消费方 {@code org.ywzj.rvp.helidock.RVP_HeliDockManager}（直升机着舰）。
     * 注意：本字段必须纳入 parseVehicle 的"全空即 EMPTY"早退判定，否则只配此字段的载具配置会
     * 静默失效（§45 审计教训）。
     */
    private static Set<String> parseHelipadBones(JsonObject obj) {
        if (!obj.has("rvp_helipads")) {
            return Set.of();
        }
        JsonElement element = obj.get("rvp_helipads");
        if (element.isJsonPrimitive()) {
            String name = element.getAsString();
            return name == null || name.isBlank() ? Set.of() : Set.of(name);
        }
        if (!element.isJsonArray()) {
            return Set.of();
        }
        Set<String> bones = new java.util.LinkedHashSet<>();
        for (JsonElement entry : element.getAsJsonArray()) {
            if (entry.isJsonPrimitive()) {
                String name = entry.getAsString();
                if (name != null && !name.isBlank()) {
                    bones.add(name);
                }
            }
        }
        return bones;
    }

    /**
     * [RVP] 开火声相机相对 distance 因子（2026-10-02）：顶层 {@code audio_info.camera_relative_fire_sound_distance}，
     * float。缺省/非有限值/≤0 一律按 0（功能关闭，开火声保持本体的原版定位播放）；
     * >0 即启用——该载具全部武器的开火声由 {@code RVP_ClientCameraRelativeFireSound} 改走
     * 本体 {@code VehicleSound}（与方向机转动声相同的相机相对锚定路径）。
     * 注意：本字段必须纳入 parseVehicle 的"全空即 EMPTY"早退判定，否则只配此字段的载具配置会静默失效
     * （§45 审计教训）。
     */
    private static float parseCameraRelativeFireSoundDistance(JsonObject obj) {
        if (!obj.has("audio_info") || !obj.get("audio_info").isJsonObject()) {
            return 0f;
        }
        JsonObject audioObj = obj.getAsJsonObject("audio_info");
        if (!audioObj.has("camera_relative_fire_sound_distance") || !audioObj.get("camera_relative_fire_sound_distance").isJsonPrimitive()) {
            return 0f;
        }
        float distance = audioObj.get("camera_relative_fire_sound_distance").getAsFloat();
        return Float.isFinite(distance) && distance > 0f ? distance : 0f;
    }

    /**
     * [RVP] 船转向 depth 倍率（2026-10-01）：顶层 {@code physics_info.turn_depth_scale}，
     * float，缺省/非有限值/≤0 一律按 1.0（不缩放）。消费点 = {@code RVP_VesselTurnDepthMixin}
     * 对本体 {@code VesselVehicle.tickMove()} 内 {@code mainCubeOBB.depth} 字段读取（double）
     * 的单点缩放——只影响转向角速度，不碰碰撞路径（collectContacts/push/makeBoundingBox/tickPower）。
     */
    private static float parseTurnDepthScale(JsonObject obj) {
        if (!obj.has("physics_info") || !obj.get("physics_info").isJsonObject()) {
            return 1.0f;
        }
        JsonObject physicsObj = obj.getAsJsonObject("physics_info");
        if (!physicsObj.has("turn_depth_scale") || !physicsObj.get("turn_depth_scale").isJsonPrimitive()) {
            return 1.0f;
        }
        float scale = physicsObj.get("turn_depth_scale").getAsFloat();
        return Float.isFinite(scale) && scale > 0f ? scale : 1.0f;
    }

    /**
     * [RVP] 舰船持久区块保活（2026-10-03）：顶层 {@code rvp_persistent_chunk_lease}，
     * boolean，缺省/非布尔一律 false。true 时服务端每 tick 由
     * {@code RVP_PersistentChunkLeaseEventHandler} 调本体 {@code EntityUtil.keepChunkLoaded}
     * 提交临时区块票（POST_TELEPORT 超时仅 5 tick，必须每 tick 续），使舰船静止/无人也保持
     * 加载、可被超视距雷达主动发现。与 uav 无关（不设 uav 标志，无其 5 处副作用）。
     * 注意：本字段必须纳入 parseVehicle 的"全空即 EMPTY"早退判定，否则只配此字段的载具
     * 配置会静默失效（§45 审计教训）。
     */
    private static boolean parsePersistentChunkLease(JsonObject obj) {
        if (!obj.has("rvp_persistent_chunk_lease") || !obj.get("rvp_persistent_chunk_lease").isJsonPrimitive()) {
            return false;
        }
        return obj.get("rvp_persistent_chunk_lease").getAsBoolean();
    }

    /**
     * [RVP] 直升机自动总距模式参数（2026-10-05）：顶层 {@code rvp_auto_collective} 嵌套对象。
     * 字段：enabled（默认 true——写了本块即视为启用）、threshold_climb（爬升介入阈值，
     * 格/tick，默认 0.3）、threshold_descent（下坠介入阈值，默认 0.3）、rate_per_tick
     * （总距调整速率，点/tick，默认 1.0 与本体悬停阻尼同款）。阈值/速率非法值回退默认；
     * 未配置本块 = 该载具不支持自动总距（返回 null）。
     */
    @Nullable
    private static VehicleExtendedConfig.AutoCollectiveConfig parseAutoCollective(JsonObject obj) {
        if (!obj.has("rvp_auto_collective") || !obj.get("rvp_auto_collective").isJsonObject()) {
            return null;
        }
        JsonObject block = obj.getAsJsonObject("rvp_auto_collective");
        boolean enabled = !block.has("enabled") || !block.get("enabled").isJsonPrimitive()
                || block.get("enabled").getAsBoolean();
        return new VehicleExtendedConfig.AutoCollectiveConfig(
                enabled,
                readPositiveFloat(block, "threshold_climb", 0.3f),
                readPositiveFloat(block, "threshold_descent", 0.3f),
                readPositiveFloat(block, "rate_per_tick", 1.0f));
    }

    /** 读 float 字段：缺失/非数值/非有限/≤0 一律回退默认（防 JSON 手误零除或反向阈值）。 */
    private static float readPositiveFloat(JsonObject obj, String key, float fallback) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) {
            return fallback;
        }
        try {
            float value = obj.get(key).getAsFloat();
            return Float.isFinite(value) && value > 0f ? value : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static Set<String> parseGroundContactPartIds(JsonObject obj) {
        if (!obj.has("physics_info") || !obj.get("physics_info").isJsonObject()) {
            return Set.of();
        }
        JsonObject physicsObj = obj.getAsJsonObject("physics_info");
        if (!physicsObj.has("ground_contact_part_ids") || !physicsObj.get("ground_contact_part_ids").isJsonArray()) {
            return Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        JsonArray array = physicsObj.getAsJsonArray("ground_contact_part_ids");
        for (JsonElement element : array) {
            if (element == null || !element.isJsonPrimitive()) {
                continue;
            }
            String id = element.getAsString().trim();
            if (!id.isEmpty()) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static ResourceLocation parseStructureModel(JsonObject obj) {
        String structureModel = GsonHelper.getAsString(obj, "structure_model", "").trim();
        if (structureModel.isEmpty()) {
            return null;
        }
        return ResourceLocation.tryParse(structureModel);
    }

    private static Set<String> parsePhysicsOnlyBones(JsonObject obj) {
        if (!obj.has("physics_info") || !obj.get("physics_info").isJsonObject()) {
            return Set.of();
        }
        JsonObject physicsObj = obj.getAsJsonObject("physics_info");
        Set<String> bones = new LinkedHashSet<>();
        if (physicsObj.has("physics_only_bone") && physicsObj.get("physics_only_bone").isJsonPrimitive()) {
            String bone = physicsObj.get("physics_only_bone").getAsString().trim();
            if (!bone.isEmpty()) {
                bones.add(bone);
            }
        }
        if (physicsObj.has("physics_only_bones") && physicsObj.get("physics_only_bones").isJsonArray()) {
            JsonArray array = physicsObj.getAsJsonArray("physics_only_bones");
            for (JsonElement element : array) {
                if (element == null || !element.isJsonPrimitive()) {
                    continue;
                }
                String bone = element.getAsString().trim();
                if (!bone.isEmpty()) {
                    bones.add(bone);
                }
            }
        }
        return bones;
    }

    private static Map<String, Set<Integer>> parseModdingOnlyMulti(JsonObject obj) {
        if (!obj.has("parts") || !obj.get("parts").isJsonArray()) {
            return Map.of();
        }
        Map<String, Set<Integer>> out = new LinkedHashMap<>();
        JsonArray parts = obj.getAsJsonArray("parts");
        for (JsonElement partElement : parts) {
            if (partElement == null || !partElement.isJsonObject()) {
                continue;
            }
            JsonObject partObj = partElement.getAsJsonObject();
            String type = GsonHelper.getAsString(partObj, "type", "");
            if (!type.contains("weapon")) {
                continue;
            }
            String partId = GsonHelper.getAsString(partObj, "id", "").trim();
            if (partId.isEmpty()) {
                continue;
            }
            if (!partObj.has("weapons") || !partObj.get("weapons").isJsonArray()) {
                continue;
            }
            JsonArray weapons = partObj.getAsJsonArray("weapons");
            for (int i = 0; i < weapons.size(); i++) {
                JsonElement weaponElement = weapons.get(i);
                if (weaponElement == null || !weaponElement.isJsonObject()) {
                    continue;
                }
                JsonObject weaponObj = weaponElement.getAsJsonObject();
                if (!GsonHelper.getAsBoolean(weaponObj, "modding_only_multi", false)) {
                    continue;
                }
                if (!weaponObj.has("ids") || !weaponObj.get("ids").isJsonArray() || weaponObj.getAsJsonArray("ids").isEmpty()) {
                    continue;
                }
                out.computeIfAbsent(partId, key -> new LinkedHashSet<>()).add(i);
            }
        }
        return out;
    }

    private static Map<String, Set<Integer>> parseMergeIntoPreviousSlots(JsonObject obj) {
        if (!obj.has("parts") || !obj.get("parts").isJsonArray()) {
            return Map.of();
        }
        Map<String, Set<Integer>> out = new LinkedHashMap<>();
        JsonArray parts = obj.getAsJsonArray("parts");
        for (JsonElement partElement : parts) {
            if (partElement == null || !partElement.isJsonObject()) {
                continue;
            }
            JsonObject partObj = partElement.getAsJsonObject();
            String type = GsonHelper.getAsString(partObj, "type", "");
            if (!type.contains("weapon")) {
                continue;
            }
            String partId = GsonHelper.getAsString(partObj, "id", "").trim();
            if (partId.isEmpty() || !partObj.has("weapons") || !partObj.get("weapons").isJsonArray()) {
                continue;
            }
            JsonArray weapons = partObj.getAsJsonArray("weapons");
            for (int i = 0; i < weapons.size(); i++) {
                JsonElement weaponElement = weapons.get(i);
                if (weaponElement == null || !weaponElement.isJsonObject()) {
                    continue;
                }
                JsonObject weaponObj = weaponElement.getAsJsonObject();
                if (!GsonHelper.getAsBoolean(weaponObj, "merge_into_previous_slot", false)) {
                    continue;
                }
                if (i <= 0) {
                    continue;
                }
                out.computeIfAbsent(partId, key -> new LinkedHashSet<>()).add(i);
            }
        }
        return out;
    }

    private static Map<String, Set<Integer>> immutableIndexMap(Map<String, Set<Integer>> input) {
        Map<String, Set<Integer>> copy = new LinkedHashMap<>();
        input.forEach((key, value) -> copy.put(key, Set.copyOf(value)));
        return Map.copyOf(copy);
    }

    private static Map<String, Map<Integer, String>> immutableSaveIdMap(Map<String, Map<Integer, String>> input) {
        Map<String, Map<Integer, String>> copy = new LinkedHashMap<>();
        input.forEach((key, value) -> copy.put(key, Map.copyOf(value)));
        return Map.copyOf(copy);
    }

    /** 解析 parts→weapons 各条目的 {@code save_id}（存档标签，用作改装界面的分组标题）。 */
    private static Map<String, Map<Integer, String>> parseWeaponSaveIds(JsonObject obj) {
        if (!obj.has("parts") || !obj.get("parts").isJsonArray()) {
            return Map.of();
        }
        Map<String, Map<Integer, String>> out = new LinkedHashMap<>();
        JsonArray parts = obj.getAsJsonArray("parts");
        for (JsonElement partElement : parts) {
            if (partElement == null || !partElement.isJsonObject()) {
                continue;
            }
            JsonObject partObj = partElement.getAsJsonObject();
            String partId = GsonHelper.getAsString(partObj, "id", "").trim();
            if (partId.isEmpty() || !partObj.has("weapons") || !partObj.get("weapons").isJsonArray()) {
                continue;
            }
            JsonArray weapons = partObj.getAsJsonArray("weapons");
            for (int i = 0; i < weapons.size(); i++) {
                JsonElement weaponElement = weapons.get(i);
                if (weaponElement == null || !weaponElement.isJsonObject()) {
                    continue;
                }
                String saveId = GsonHelper.getAsString(weaponElement.getAsJsonObject(), "save_id", "").trim();
                if (!saveId.isEmpty()) {
                    out.computeIfAbsent(partId, key -> new LinkedHashMap<>()).put(i, saveId);
                }
            }
        }
        return out;
    }

    private static VehicleMultiWeapons findNestedModdingCarrier(VehicleMultiWeapons topMulti) {
        for (AbstractVehicleWeapon<?> subWeapon : topMulti.getSubWeapons()) {
            if (subWeapon instanceof VehicleMultiWeapons nested) {
                return nested;
            }
        }
        return null;
    }

    public record ModdingMultiEntry(String partId, int weaponIndex) {}

    /** 改装界面分组条目：{@code groupIndex = -1} 为整槽单组；≥0 为分组载波外层 multi 的子武器下标。 */
    public record ModdingGroupEntry(String partId, int weaponIndex, int groupIndex, String groupId) {}

    public record VehicleExtendedConfig(
            Set<String> groundContactPartIds,
            ResourceLocation structureModel,
            Set<String> physicsOnlyBones,
            Map<String, Set<Integer>> moddingOnlyMultiByPartId,
            Map<String, Set<Integer>> mergeIntoPreviousSlotsByPartId,
            Map<String, Map<Integer, String>> saveIdsByPartId,
            /** 合并槽首项按部件 ID 和原始索引绑定的互斥规则。 */
            Map<String, Map<Integer, List<RVP_GroupedAmmoCompatibility.Exclusion>>> ammoExclusionsByPartId,
            /** 载具默认传感器，未声明为 null。 */
            @Nullable FireControlSensorType defaultFireControlSensor,
            /** 明确声明传感器的部件，包括显式设为 NONE 的武器站。 */
            Set<String> explicitSensorParts,
            float turnDepthScale,
            /**
             * [RVP] 开火声相机相对 distance 因子（audio_info.camera_relative_fire_sound_distance）。
             * 单位：倍（VehicleSound.distance 同语义）。0 = 关闭（保持本体原版定位播放）；
             * >0 = 启用，非骑乘可听半径 ≈ 该值 × 16 格（4 = 与本体现行 volume=4 开火声的 64 格一致），
             * 骑乘者声音恒渲染在相机 8 格内（与该值无关，本体 VehicleSound.calRelativePos 骑乘分支决定）。
             */
            float cameraRelativeFireSoundDistance,
            /**
             * [RVP] 该载具是否持续保活所在区块（{@code rvp_persistent_chunk_lease}，2026-10-03）。
             * 服务端每 tick 提交本体临时区块票（{@code EntityUtil.keepChunkLoaded}）；
             * 仅影响加载，不影响渲染/碰撞/物理。
             */
            boolean persistentChunkLease,
            /**
             * [RVP] 直升机自动总距模式参数（{@code rvp_auto_collective}，2026-10-05）。
             * null = 未配置 = 该载具不支持自动总距（V 键循环到该态无效果）；
             * 非空 = 自动总距可用，字段见 {@link AutoCollectiveConfig}。
             * 消费方 {@code RVP_AutoCollectiveHandler}（VehicleMoveEvent 每 tick）。
             */
            @Nullable AutoCollectiveConfig autoCollective,
            /**
             * [RVP] 舰船直升机停机坪骨骼名集合（{@code rvp_helipads}，2026-10-07）。
             * 空 = 该载具无停机坪；消费方 {@code org.ywzj.rvp.helidock.RVP_HeliDockManager}。
             */
            Set<String> helipadBones,
            /**
             * [RVP] 装甲类型（{@code rvp_armor_type}，2026-10-20）：null = 未配置（按真实实体类型）。
             * 非 null 时攻击方武器的 direct_damage_factor / explosion_damage_factor 载具倍率
             * 按该实体类型 ID 查表（收口 {@code RVP_DamageFactor.getFactor}）。
             * 消费方 {@code RVP_VehicleExtendedConfigManager#getArmorTypeId}。
             */
            @Nullable ResourceLocation armorType,
            /**
             * [RVP] 入射角上界（{@code rvp_max_incidence_angle}，2026-10-21）：null = 未配置（90 不钳制）。
             * 非 null 时命中该载具的入射角在记录点钳到 min(实际角, 上界)，直击角度衰减、跳弹门槛
             * 判定、爆炸引信衰减与调试包统一使用钳后角度。消费方
             * {@code RVP_VehicleExtendedConfigManager#getMaxIncidenceAngle}。
             */
            @Nullable Float maxIncidenceAngle,
            /** OBB 局部 +Y 面是否免除跳弹和直击角度倍率，默认开启。 */
            boolean obbTopIgnoresIncidence,
            /** 顶层 {@code rvp_optical_pod_stations}：参与观瞄吊舱试点的本站 ID 集合，无单位；缺省为空，仅对精确匹配的站生效。 */
            Set<String> opticalPodStations
    ) {
        public static final VehicleExtendedConfig EMPTY = new VehicleExtendedConfig(
                Set.of(), null, Set.of(), Map.of(), Map.of(), Map.of(), Map.of(), null, Set.of(),
                1.0f, 0.0f, false, null, Set.of(), null, null, true, Set.of());

        /**
         * [RVP] 自动总距模式参数（{@code rvp_auto_collective} 块）：
         * 阈值单位格/tick（悬停模式内置阻尼阈值为固定 0.01，本模式默认 0.3 更宽松——
         * 只在大变化时介入）；速率单位总距点/tick（本体悬停固定 ±1，玩家手动输入为 ±5）。
         */
        public record AutoCollectiveConfig(
                boolean enabled,
                float thresholdClimb,
                float thresholdDescent,
                float ratePerTick
        ) {
        }

        /** 指定槽位配置的 {@code save_id}；未配置返回 null。 */
        @Nullable
        public String saveId(String partId, int weaponIndex) {
            Map<Integer, String> byIndex = saveIdsByPartId.get(partId);
            return byIndex == null ? null : byIndex.get(weaponIndex);
        }

        public boolean isEnabled() {
            return !groundContactPartIds.isEmpty()
                    || !physicsOnlyBones.isEmpty()
                    || !moddingOnlyMultiByPartId.isEmpty()
                    || !mergeIntoPreviousSlotsByPartId.isEmpty()
                    || defaultFireControlSensor != null
                    || Math.abs(turnDepthScale - 1.0f) > 1.0E-6f
                    || cameraRelativeFireSoundDistance > 0f
                    || persistentChunkLease
                    || autoCollective != null
                    || !helipadBones.isEmpty()
                    || armorType != null
                    || maxIncidenceAngle != null
                    || !obbTopIgnoresIncidence
                    || !opticalPodStations.isEmpty();
        }

        public List<RVP_GroupedAmmoCompatibility.Exclusion> ammoExclusions(String partId, int weaponIndex) {
            return ammoExclusionsByPartId.getOrDefault(partId, Map.of()).getOrDefault(weaponIndex, List.of());
        }

        @Nullable
        public FireControlSensorType inheritedFireControlSensor(String partId) {
            return explicitSensorParts.contains(partId) ? null : defaultFireControlSensor;
        }

        public boolean hasPhysicsOnlyBones() {
            return structureModel != null && !physicsOnlyBones.isEmpty();
        }

        public boolean isModdingOnlyMulti(String partId, int weaponIndex) {
            Set<Integer> indexes = moddingOnlyMultiByPartId.get(partId);
            return indexes != null && indexes.contains(weaponIndex);
        }

        public boolean isMergeIntoPreviousSlot(String partId, int weaponIndex) {
            Set<Integer> indexes = mergeIntoPreviousSlotsByPartId.get(partId);
            return indexes != null && indexes.contains(weaponIndex);
        }

        public boolean isGroupedSlotCarrier(String partId, int weaponIndex) {
            return isModdingOnlyMulti(partId, weaponIndex) && isMergeIntoPreviousSlot(partId, weaponIndex + 1);
        }

        /**
         * modding_only_multi 槽一律拦截 F 键 MULTI 循环（组内子武器只能由改装工具切换）。
         * grouped slot carrier（如 T90M 的 AP 组）拦截后由调用方重定向为武器槽切换（AP ↔ HE）。
         */
        public boolean shouldBlockRuntimeMultiCycle(String partId, int weaponIndex) {
            return isModdingOnlyMulti(partId, weaponIndex);
        }

        public boolean hasGroupedWeaponSlots(String partId) {
            Set<Integer> indexes = mergeIntoPreviousSlotsByPartId.get(partId);
            return indexes != null && !indexes.isEmpty();
        }
    }
}
