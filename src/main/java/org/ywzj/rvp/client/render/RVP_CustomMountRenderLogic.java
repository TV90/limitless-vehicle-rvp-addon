package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.ywzj.rvp.client.laser.RVP_LaserWeapons;
import org.ywzj.rvp.client.resource.pylon.RVP_PylonDisplay;
import org.ywzj.rvp.client.resource.pylon.RVP_PylonDisplayCache;
import org.ywzj.rvp.client.resource.vehicle.RVP_BedrockBackend;
import org.ywzj.rvp.client.resource.vehicle.RVP_VehicleModelFactory;
import org.ywzj.rvp.config.RVP_CustomMountConfig;
import org.ywzj.rvp.config.RVP_CustomMountConfigCache;
import org.ywzj.rvp.mount.RVP_CustomMountAmmoVisibility;
import org.ywzj.rvp.mount.RVP_ShootBoltQueueResolver;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.DisplayManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.SpecialBoneEffect;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.misc.VehiclePart;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.pojo.Bolt;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.slf4j.Logger;
import net.minecraftforge.fml.loading.FMLPaths;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RVP_CustomMountRenderLogic {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, VehicleBedrockModel> MODEL_CACHE = new ConcurrentHashMap<>();
    /** 按载具缓存当前已解析挂架与烘焙模型实例，每 tick 只复核挂点状态，不再每帧扫描整张挂架表。 */
    private static final Map<Integer, VehicleMountCache> RENDER_CACHE = new HashMap<>();
    private static final Map<PredictionKey, PredictedAmmo> PREDICTED_AMMO = new ConcurrentHashMap<>();
    private static final AtomicBoolean DEBUG_ENABLED = new AtomicBoolean(false);
    private static final Map<String, String> LAST_DEBUG_STATES = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> AUTO_TRACE_KEYS = new ConcurrentHashMap<>();
    private static final Path DEBUG_LOG_PATH = FMLPaths.GAMEDIR.get().resolve("logs").resolve("custommountdebug.log");
    private static final DateTimeFormatter DEBUG_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private RVP_CustomMountRenderLogic() {}

    public static void clearModelCache() {
        MODEL_CACHE.clear();
        AUTO_TRACE_KEYS.clear();
        RENDER_CACHE.clear();
    }

    /** 世界卸载/断线时清空弹药消耗预测，避免按实体 id 累积。 */
    public static void clearPredictedAmmo() {
        PREDICTED_AMMO.clear();
        RENDER_CACHE.clear();
    }

    public static boolean isDebugEnabled() {
        return DEBUG_ENABLED.get();
    }

    public static Path getDebugLogPath() {
        return DEBUG_LOG_PATH;
    }

    public static void setDebugEnabled(boolean enabled) {
        DEBUG_ENABLED.set(enabled);
        LAST_DEBUG_STATES.clear();
        AUTO_TRACE_KEYS.clear();
        if (!enabled) {
            PREDICTED_AMMO.clear();
        }
        appendDebugLog("toggle enabled=" + enabled);
    }

    public static void clearDebugLog() {
        LAST_DEBUG_STATES.clear();
        AUTO_TRACE_KEYS.clear();
        try {
            Files.deleteIfExists(DEBUG_LOG_PATH);
        } catch (IOException e) {
            LOGGER.error("[RVP][CustomMountDebug] Failed to clear {}", DEBUG_LOG_PATH, e);
        }
    }

    public static String dumpDebugSnapshot(@Nullable AbstractVehicle vehicle) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== RVP Custom Mount Debug ===\n");
        sb.append("enabled=").append(isDebugEnabled()).append('\n');
        sb.append("logPath=").append(DEBUG_LOG_PATH).append('\n');
        if (vehicle == null) {
            sb.append("vehicle=<null>\n");
            return sb.toString();
        }
        sb.append("vehicleEntityId=").append(vehicle.getId()).append('\n');
        sb.append("vehicleId=").append(vehicle.getVehicleId()).append('\n');
        List<RVP_CustomMountConfig> configs = RVP_CustomMountConfigCache.get(vehicle.getVehicleId());
        sb.append("configCount=").append(configs.size()).append('\n');
        for (ResolvedMount mount : resolveMounts(vehicle, configs)) {
            sb.append(formatResolvedMountState(vehicle, mount)).append('\n');
        }
        return sb.toString();
    }

    public static void noteClientFire(WeaponUnit weaponUnit) {
        WeaponResolution resolution = resolveCurrentWeaponForDisplay(weaponUnit);
        if (resolution == null || resolution.currentWeapon().getData() == null
                || resolution.currentWeapon().getData().getWeaponId() == null
                || resolution.displayWeaponUnit().getVehicle() == null) {
            return;
        }
        PredictionKey key = new PredictionKey(
                resolution.displayWeaponUnit().getVehicle().getId(),
                resolution.displayWeaponUnit().getId(),
                resolution.currentWeapon().getData().getWeaponId()
        );
        // consumeAmmo() 已在 shoot() 中本地扣减 remainAmmo，
        // 预测值直接取当前 remainAmmo 即可，不再额外扣减。
        int predictedAmmo = Math.max(0, resolution.currentWeapon().getRemainAmmo());
        PREDICTED_AMMO.put(key, new PredictedAmmo(predictedAmmo, System.currentTimeMillis()));
        // 开火瞬间隐藏对应弹体，下一帧重建该载具挂架缓存；不等下一秒同步。
        RENDER_CACHE.remove(resolution.displayWeaponUnit().getVehicle().getId());
        if (DEBUG_ENABLED.get()) {
            appendDebugLog("clientFire vehicle=" + resolution.displayWeaponUnit().getVehicle().getVehicleId()
                    + " entityId=" + resolution.displayWeaponUnit().getVehicle().getId()
                    + " partUnit=" + resolution.displayWeaponUnit().getId()
                    + " weapon=" + resolution.currentWeapon().getData().getWeaponId()
                    + " remainAmmo=" + predictedAmmo
                    + " predictedAmmo=" + predictedAmmo
                    + " sourceUnit=" + weaponUnit.getId());
        }
    }

    public static void render(AbstractVehicle vehicle,
                              VehicleBedrockModel vehicleModel,
                              PoseStack poseStack,
                              MultiBufferSource bufferSource,
                              int packedLight) {
        ResourceLocation vehicleId = vehicle.getVehicleId();
        List<RVP_CustomMountConfig> configs = RVP_CustomMountConfigCache.get(vehicleId);
        if (configs.isEmpty()) {
            RENDER_CACHE.remove(vehicle.getId());
            return;
        }
        long gameTime = vehicle.level().getGameTime();
        boolean workshopRendering = RVP_WorkshopAmmo.isRendering(vehicle);
        VehicleMountCache cache = RENDER_CACHE.get(vehicle.getId());
        if (cache == null || !cache.uuid.equals(vehicle.getUUID())
                || !vehicleId.equals(cache.vehicleId) || cache.configs != configs
                || cache.workshopRendering != workshopRendering) {
            cache = new VehicleMountCache(vehicle.getUUID(), vehicleId, configs, workshopRendering);
            RENDER_CACHE.put(vehicle.getId(), cache);
        }
        if (cache.gameTime != gameTime) {
            rebuildRenderCache(vehicle, configs, cache);
            cache.gameTime = gameTime;
        }
        List<ResolvedMount> resolvedMounts = cache.resolvedMounts;
        if (DEBUG_ENABLED.get()) {
            autoTraceRuntimeState(vehicle, vehicleModel, configs, resolvedMounts);
            noteResolvedMountStates(vehicle, resolvedMounts);
        }
        int actualLight = vehicle.isDestroyed() ? 64 : packedLight;
        boolean localPlayerVehicle = vehicle == org.ywzj.vehicle.vehicle.LocalVehiclePlayer.instance.vehicle;
        for (RenderMount mount : cache.mounts) {
            RVP_CustomMountConfig config = mount.config;
            ResolvedMount resolved = mount.resolved;
            AttachmentTransform attachmentTransform = resolveAttachmentTransform(vehicle, vehicleModel, config);
            if (attachmentTransform == null) {
                if (DEBUG_ENABLED.get()) {
                    appendDebugLog("render SKIP: attachmentTransform null vehicle=" + vehicle.getVehicleId()
                            + " partUnit=" + config.partUnitId()
                            + " attachPart=" + config.attachPartUnitId()
                            + " attachBone=" + config.attachBone());
                }
                continue;
            }
            if (mount.appliedVisibleCount != resolved.visibleMissileCount()
                    || mount.appliedHideMissile != resolved.shouldHideMissile()) {
                applyArmamentVisibility(mount.instance, config, resolved.visibleMissileCount(),
                        resolved.shouldHideMissile());
                mount.appliedVisibleCount = resolved.visibleMissileCount();
                mount.appliedHideMissile = resolved.shouldHideMissile();
            }
            if (DEBUG_ENABLED.get()) {
                noteRenderPose(vehicle, resolved);
            }
            poseStack.pushPose();
            try {
                poseStack.mulPoseMatrix(attachmentTransform.transform());
                RVP_CustomMountConfig.Vec3fConfig offset = config.offset();
                poseStack.translate(offset.x(), offset.y(), offset.z());
                RVP_CustomMountConfig.Vec3fConfig rotation = config.rotationDeg();
                poseStack.mulPose(Axis.XP.rotationDegrees(rotation.x()));
                poseStack.mulPose(Axis.YP.rotationDegrees(rotation.y()));
                poseStack.mulPose(Axis.ZP.rotationDegrees(rotation.z()));
                RVP_CustomMountConfig.Vec3fConfig scale = config.scale();
                poseStack.scale(scale.x(), scale.y(), scale.z());
                mount.model.renderToBuffer(mount.instance, poseStack, bufferSource, config.texture(), actualLight);
                mount.model.renderSpecialBones(
                        mount.instance,
                        poseStack,
                        bufferSource,
                        config.texture(),
                        actualLight,
                        OverlayTexture.NO_OVERLAY,
                        null,
                        localPlayerVehicle
                );
            } finally {
                poseStack.popPose();
            }
        }
    }

    /** 每 tick 按当前选中武器重建解析列表；仅新出现或状态变化的挂架重新创建烘焙实例。 */
    private static void rebuildRenderCache(AbstractVehicle vehicle, List<RVP_CustomMountConfig> configs,
                                           VehicleMountCache cache) {
        List<ResolvedMount> resolvedMounts = resolveMounts(vehicle, configs);
        cache.resolvedMounts = resolvedMounts;
        List<RenderMount> mounts = new ArrayList<>(resolvedMounts.size());
        Map<RVP_CustomMountConfig, RenderMount> nextByConfig =
                new IdentityHashMap<>(Math.max(4, resolvedMounts.size() * 2));
        for (ResolvedMount resolved : resolvedMounts) {
            RVP_CustomMountConfig config = resolved.config();
            RenderMount existing = cache.byConfig.get(config);
            if (existing != null && existing.model.hasBakedModel()) {
                existing.resolved = resolved;
                mounts.add(existing);
                nextByConfig.put(config, existing);
                continue;
            }
            VehicleBedrockModel attachmentModel = getAttachmentModel(config.model());
            if (attachmentModel == null || !attachmentModel.hasBakedModel()) {
                if (DEBUG_ENABLED.get()) {
                    appendDebugLog("render SKIP: attachmentModel null vehicle=" + vehicle.getVehicleId()
                            + " model=" + config.model()
                            + " weapon=" + config.weaponId());
                }
                continue;
            }
            RenderMount created = new RenderMount(config, attachmentModel,
                    attachmentModel.createBakedInstance(), resolved);
            mounts.add(created);
            nextByConfig.put(config, created);
        }
        cache.byConfig.clear();
        cache.byConfig.putAll(nextByConfig);
        cache.mounts = mounts;
    }

    /**
     * 脱落炮塔只有自己的部件副本，本体的整车挂架渲染入口不再执行。
     * 在残件模型同一坐标系内重画其子武器当前选中的外置挂架。
     */
    public static void renderDetachedPart(VehiclePart part, PoseStack poseStack,
                                          MultiBufferSource bufferSource, int packedLight) {
        PartUnit<?> root = part.getPartUnit();
        BakedModelInstance partModel = part.getVehicleModelInstance();
        if (root == null || partModel == null) {
            return;
        }
        var selectedMounts = org.ywzj.rvp.client.state.RVP_ClientWreckHiddenBonesCache.detachedMounts(part);
        for (RVP_CustomMountConfig config : RVP_CustomMountConfigCache.get(part.getVehicleId())) {
            if (selectedMounts != null) {
                if (!config.weaponId().toString().equals(selectedMounts.getString(config.partUnitId()))) continue;
            } else {
                // 老存档没有母车快照时，沿用本体恢复出的残件状态。
                if (!(findDetachedUnit(root, config.partUnitId()) instanceof WeaponUnit weaponUnit)) continue;
                AbstractVehicleWeapon<?> current = resolveCurrentWeapon(weaponUnit);
                if (current == null || current.getData() == null
                        || !config.weaponId().equals(current.getData().getWeaponId())) continue;
            }
            VehicleBedrockModel attachmentModel = getAttachmentModel(config.model());
            if (attachmentModel == null || !attachmentModel.hasBakedModel()) {
                continue;
            }
            Matrix4f transform;
            if (!config.attachPartUnitId().isEmpty()) {
                PartUnit<?> anchor = findDetachedUnit(root, config.attachPartUnitId());
                if (!(anchor instanceof WeaponUnit anchorUnit)) {
                    continue;
                }
                VehicleCubeGroup group = resolveMountAnchorGroup(anchorUnit);
                if (group == null) {
                    continue;
                }
                Vec3 point = group.pivotOffset;
                if (!group.cubeOBBs.isEmpty()) {
                    point = point.add(group.cubeOBBs.get(0).position);
                }
                transform = new Matrix4f().translation((float) point.x, (float) point.y, (float) point.z);
            } else {
                int boneIndex = partModel.getIndex(config.attachBone());
                if (boneIndex < 0) {
                    continue;
                }
                transform = partModel.getGlobalTransform(boneIndex);
            }
            BakedModelInstance attachment = attachmentModel.createBakedInstance();
            poseStack.pushPose();
            try {
                poseStack.mulPoseMatrix(transform);
                RVP_CustomMountConfig.Vec3fConfig offset = config.offset();
                poseStack.translate(offset.x(), offset.y(), offset.z());
                RVP_CustomMountConfig.Vec3fConfig rotation = config.rotationDeg();
                poseStack.mulPose(Axis.XP.rotationDegrees(rotation.x()));
                poseStack.mulPose(Axis.YP.rotationDegrees(rotation.y()));
                poseStack.mulPose(Axis.ZP.rotationDegrees(rotation.z()));
                RVP_CustomMountConfig.Vec3fConfig scale = config.scale();
                poseStack.scale(scale.x(), scale.y(), scale.z());
                attachmentModel.renderToBuffer(attachment, poseStack, bufferSource, config.texture(), packedLight);
            } finally {
                poseStack.popPose();
            }
        }
    }

    @Nullable
    private static PartUnit<?> findDetachedUnit(PartUnit<?> root, String id) {
        if (root.getId().equals(id)) {
            return root;
        }
        for (PartUnit<?> child : root.getAttPartUnits()) {
            if (child.isDetachable()) continue;
            PartUnit<?> found = findDetachedUnit(child, id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public static boolean shouldSuppressDefaultWeaponDisplay(WeaponUnit weaponUnit) {
        if (weaponUnit == null || weaponUnit.getVehicle() == null) {
            return false;
        }
        ResourceLocation vehicleId = weaponUnit.getVehicle().getVehicleId();
        if (vehicleId == null) {
            return false;
        }
        WeaponResolution resolution = resolveCurrentWeaponForDisplay(weaponUnit);
        if (resolution == null || resolution.currentWeapon() == null || resolution.currentWeapon().getData() == null
                || resolution.currentWeapon().getData().getWeaponId() == null) {
            return false;
        }
        ResourceLocation weaponId = resolution.currentWeapon().getData().getWeaponId();
        for (WeaponUnit current = weaponUnit; current != null; current = current.getParentWeaponUnit()) {
            if (isOnDetachedStation(current) || !matchesConfiguredPartUnit(weaponUnit, current.getId())) {
                continue;
            }
            WeaponResolution station = resolveCurrentWeaponForDisplay(current);
            if (station == null || station.currentWeapon() == null || station.currentWeapon().getData() == null
                    || !weaponId.equals(station.currentWeapon().getData().getWeaponId())) {
                continue;
            }
            for (RVP_CustomMountConfig config : RVP_CustomMountConfigCache.forPartAndWeapon(
                    vehicleId, current.getId(), weaponId)) {
                if (config.replaceWeaponDisplay()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isOnDetachedStation(WeaponUnit unit) {
        for (WeaponUnit current = unit; current != null; current = current.getParentWeaponUnit()) {
            if (current.isDetached()) return true;
        }
        return false;
    }

    private static List<ResolvedMount> resolveMounts(AbstractVehicle vehicle, List<RVP_CustomMountConfig> configs) {
        if (configs.isEmpty()) {
            return List.of();
        }
        ResourceLocation vehicleId = vehicle.getVehicleId();
        List<ResolvedMount> resolved = new ArrayList<>();
        Map<GroupKey, List<ResolvedMount>> grouped = new HashMap<>();
        // 按挂点索引只取当前选中武器对应的候选，不再逐条扫描整张挂架表。
        for (String partUnitId : RVP_CustomMountConfigCache.partUnitIds(vehicleId)) {
            if (!(vehicle.getPartUnit(partUnitId).orElse(null) instanceof WeaponUnit weaponUnit)
                    || isOnDetachedStation(weaponUnit)) {
                continue;
            }
            WeaponResolution resolution = resolveCurrentWeaponForDisplay(weaponUnit);
            if (resolution == null || resolution.currentWeapon() == null
                    || resolution.currentWeapon().getData() == null
                    || resolution.currentWeapon().getData().getWeaponId() == null) {
                continue;
            }
            ResourceLocation weaponId = resolution.currentWeapon().getData().getWeaponId();
            List<RVP_CustomMountConfig> matching =
                    RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, partUnitId, weaponId);
            if (matching.isEmpty()) {
                continue;
            }
            VisibleAmmo visibleAmmo = resolveVisibleAmmo(vehicle, partUnitId, resolution.currentWeapon());
            GroupKey key = new GroupKey(partUnitId, weaponId);
            List<ResolvedMount> group = grouped.computeIfAbsent(key, ignored -> new ArrayList<>());
            for (RVP_CustomMountConfig config : matching) {
                ResolvedMount entry = new ResolvedMount(config, visibleAmmo.syncedAmmo(), visibleAmmo.visibleAmmo(),
                        visibleAmmo.predictedAmmo(), 0, false, resolution.displayWeaponUnit().getFiringMode());
                resolved.add(entry);
                group.add(entry);
            }
        }
        grouped.values().forEach(RVP_CustomMountRenderLogic::assignAmmoVisibility);
        // 目的：assignAmmoVisibility 会把组内元素替换为新实例（补 slot / 可见枚数），
        // 故需按 config 回写。用 IdentityHashMap 与渲染侧身份比较语义保持一致。
        Map<RVP_CustomMountConfig, ResolvedMount> updatedByConfig =
                new IdentityHashMap<>(Math.max(4, resolved.size() * 2));
        for (List<ResolvedMount> mounts : grouped.values()) {
            for (ResolvedMount mount : mounts) {
                updatedByConfig.put(mount.config(), mount);
            }
        }
        for (int i = 0; i < resolved.size(); i++) {
            ResolvedMount replacement = updatedByConfig.get(resolved.get(i).config());
            if (replacement != null) {
                resolved.set(i, replacement);
            }
        }
        // 保持与原整表遍历相同的配置顺序，透明特殊骨的绘制顺序不因索引分组改变。
        resolved.sort(Comparator.comparingInt(mount -> mount.config().configOrder()));
        return resolved;
    }

    @Nullable
    private static VehicleCubeGroup resolveMountAnchorGroup(WeaponUnit mountUnit) {
        // [RVP] 反射读取逻辑收敛到公共层（与出弹队列功能共用，见 RVP_ShootBoltQueueResolver）
        return RVP_ShootBoltQueueResolver.findXTurnGroup(mountUnit);
    }

    @Nullable
    private static AttachmentTransform resolveAttachmentTransform(AbstractVehicle vehicle,
                                                                 VehicleBedrockModel vehicleModel,
                                                                 RVP_CustomMountConfig config) {
        if (!config.attachPartUnitId().isEmpty()) {
            if (!(vehicle.getPartUnit(config.attachPartUnitId()).orElse(null) instanceof WeaponUnit mountUnit)) {
                return null;
            }
            // [RVP] accessor 已移除：反射读取在公共层 RVP_ShootBoltQueueResolver.findXTurnGroup（退化为 structureGroup）
            VehicleCubeGroup xTurnGroup = resolveMountAnchorGroup(mountUnit);
            if (xTurnGroup == null) {
                return null;
            }
            Vec3 translate;
            if (!xTurnGroup.cubeOBBs.isEmpty()) {
                // [RVP] 衔接点 = 锚定骨组首 Cube 中心：与旧"首 Bolt 炮口中点"逐点等价，
                // 且不再依赖 bolts 列表——出弹队列（shoot_structure_bones）替换 bolts 后
                // 衔接点仍固定在锚定骨，实现衔接/出弹解耦
                Vec3 firstCubeCenter = xTurnGroup.cubeOBBs.get(0).position;
                translate = xTurnGroup.pivotOffset.add(firstCubeCenter.x, firstCubeCenter.y, firstCubeCenter.z);
            } else {
                // 回退：组无 Cube（Bolt 由子骨递归产生等边界情况），沿用旧首 Bolt 口径
                List<Bolt> bolts = mountUnit.getBolts();
                if (bolts.isEmpty()) {
                    translate = xTurnGroup.pivotOffset;
                } else {
                    Bolt bolt = bolts.get(0);
                    translate = xTurnGroup.pivotOffset.add(bolt.offset).add(0.0, 0.0, bolt.barrelLength / 2.0);
                }
            }
            Matrix4f matrix = new Matrix4f().translation((float) translate.x, (float) translate.y, (float) translate.z);
            return new AttachmentTransform(matrix);
        }
        BakedModelInstance vehicleModelInstance = vehicle.getVehicleModelInstance();
        int attachBoneIndex = vehicleModelInstance.getIndex(config.attachBone());
        if (attachBoneIndex < 0 || vehicleModelInstance.getBone(attachBoneIndex) == null) {
            return null;
        }
        return new AttachmentTransform(vehicleModelInstance.getGlobalTransform(attachBoneIndex));
    }

    @Nullable
    private static AbstractVehicleWeapon<?> resolveCurrentWeapon(WeaponUnit weaponUnit) {
        AbstractVehicleWeapon<?> weapon = weaponUnit.getCurrentWeapon().orElse(null);
        while (weapon != null) {
            AbstractVehicleWeapon<?> unwrapped = RVP_LaserWeapons.unwrap(weapon);
            if (unwrapped == weapon) {
                return weapon;
            }
            weapon = unwrapped;
            if (!(weapon instanceof VehicleWeaponAgent) && !(weapon instanceof VehicleMultiWeapons)) {
                return weapon;
            }
        }
        return null;
    }

    @Nullable
    private static WeaponResolution resolveCurrentWeaponForDisplay(WeaponUnit weaponUnit) {
        WeaponUnit displayWeaponUnit = weaponUnit;
        while (displayWeaponUnit != null) {
            AbstractVehicleWeapon<?> currentWeapon = resolveCurrentWeapon(displayWeaponUnit);
            if (currentWeapon != null) {
                return new WeaponResolution(displayWeaponUnit, currentWeapon);
            }
            displayWeaponUnit = displayWeaponUnit.getParentWeaponUnit();
        }
        return null;
    }

    private static VisibleAmmo resolveVisibleAmmo(AbstractVehicle vehicle,
                                                  String partUnitId,
                                                  AbstractVehicleWeapon<?> currentWeapon) {
        int syncedAmmo = Math.max(0, currentWeapon.getRemainAmmo());
        if (RVP_WorkshopAmmo.isRendering(vehicle)
                || currentWeapon.getData() == null || currentWeapon.getData().getWeaponId() == null) {
            return new VisibleAmmo(syncedAmmo, syncedAmmo, null);
        }
        PredictionKey key = new PredictionKey(vehicle.getId(), partUnitId, currentWeapon.getData().getWeaponId());
        PredictedAmmo predicted = PREDICTED_AMMO.get(key);
        if (predicted == null) {
            return new VisibleAmmo(syncedAmmo, syncedAmmo, null);
        }
        if (syncedAmmo <= predicted.ammo() || syncedAmmo >= currentWeapon.getMaxCapacity()) {
            PREDICTED_AMMO.remove(key);
            return new VisibleAmmo(syncedAmmo, syncedAmmo, null);
        }
        return new VisibleAmmo(syncedAmmo, Math.min(syncedAmmo, predicted.ammo()), predicted.ammo());
    }

    @Nullable
    private static VehicleBedrockModel getAttachmentModel(ResourceLocation modelId) {
        return MODEL_CACHE.computeIfAbsent(modelId, id -> {
            // 优先读取 RVP 自有挂架 display（display/pylon）：不注册进本体饰品/武器管理器，
            // 避免挂架模型出现在饰品选择界面；未配置时继续走下方 decoration/weapon/直读兜底。
            RVP_PylonDisplay pylonDisplay = RVP_PylonDisplayCache.find(id);
            if (pylonDisplay != null) {
                VehicleBedrockModel pylonModel = loadAttachmentModelDirect(pylonDisplay.model(),
                        pylonDisplay.effects(), collectCustomMountPreservedBones(pylonDisplay.model()));
                if (pylonModel != null) {
                    return pylonModel;
                }
            }
            BaseDisplay persistedDisplay = resolveAttachmentDisplay(id);
            if (persistedDisplay != null) {
                VehicleBedrockModel rebuiltDisplayModel = rebuildAttachmentModelFromDisplay(id, persistedDisplay);
                if (rebuiltDisplayModel != null) {
                    return rebuiltDisplayModel;
                }
                if (persistedDisplay.getModel() != null) {
                    return persistedDisplay.getModel();
                }
            }
            Set<String> preservedBones = collectCustomMountPreservedBones(id);
            VehicleBedrockModel directModel = ClientAssetsManager.INSTANCE.getModel(id)
                    .map(modelPojo -> RVP_VehicleModelFactory.createVehicleModel(
                            modelPojo,
                            List.of(),
                            RVP_BedrockBackend.RVP,
                            preservedBones
                    ))
                    .orElseGet(() -> loadAttachmentModelDirect(id, List.of(), preservedBones));
            if (directModel != null) {
                return directModel;
            }
            return null;
        });
    }

    @Nullable
    private static BaseDisplay resolveAttachmentDisplay(ResourceLocation modelId) {
        BaseDisplay byDecorationId = ClientAssetsManager.INSTANCE.getDecorationDisplay(modelId).orElse(null);
        if (byDecorationId != null) {
            return byDecorationId;
        }
        BaseDisplay byWeaponId = ClientAssetsManager.INSTANCE.getWeaponDisplay(modelId).orElse(null);
        if (byWeaponId != null) {
            return byWeaponId;
        }
        BaseDisplay byDecorationModelPath = ClientAssetsManager.INSTANCE.getDecorationDisplays().stream()
                .filter(display -> modelId.equals(display.getModelPath()))
                .findFirst()
                .orElse(null);
        if (byDecorationModelPath != null) {
            return byDecorationModelPath;
        }
        return getWeaponDisplays().stream()
                .filter(display -> modelId.equals(display.getModelPath()))
                .findFirst()
                .orElse(null);
    }

    private static List<BaseDisplay> getWeaponDisplays() {
        try {
            Field field = ClientAssetsManager.class.getDeclaredField("weaponDisplayManager");
            field.setAccessible(true);
            Object value = field.get(ClientAssetsManager.INSTANCE);
            if (value instanceof DisplayManager manager) {
                return new ArrayList<>(manager.getDisplayMap().values());
            }
        } catch (ReflectiveOperationException exception) {
            if (DEBUG_ENABLED.get()) {
                appendDebugLog("weaponDisplay reflect FAIL reason=" + exception.getClass().getSimpleName());
            }
        }
        return List.of();
    }

    @Nullable
    private static VehicleBedrockModel rebuildAttachmentModelFromDisplay(ResourceLocation modelId,
                                                                         BaseDisplay display) {
        Set<String> preservedBones = collectCustomMountPreservedBones(modelId);
        if (preservedBones.isEmpty() && display.getModel() != null && display.getModel().hasBakedModel()) {
            return display.getModel();
        }
        ResourceLocation modelPath = display.getModelPath();
        if (modelPath == null) {
            return display.getModel();
        }
        List<SpecialBoneEffect> effects = display.getSpecialBoneEffects() == null
                ? List.of()
                : display.getSpecialBoneEffects();
        VehicleBedrockModel directModel = ClientAssetsManager.INSTANCE.getModel(modelPath)
                .map(modelPojo -> RVP_VehicleModelFactory.createVehicleModel(
                        modelPojo,
                        effects,
                        RVP_BedrockBackend.RVP,
                        preservedBones
                ))
                .orElseGet(() -> loadAttachmentModelDirect(modelPath, effects, preservedBones));
        return directModel != null ? directModel : display.getModel();
    }

    @Nullable
    private static VehicleBedrockModel loadAttachmentModelDirect(ResourceLocation modelId,
                                                                 List<SpecialBoneEffect> effects,
                                                                 Set<String> preservedBones) {
        ResourceLocation resourcePath = new ResourceLocation(
                modelId.getNamespace(),
                "models/bedrock/" + modelId.getPath() + ".json"
        );
        try {
            var resourceOptional = Minecraft.getInstance().getResourceManager().getResource(resourcePath);
            if (resourceOptional.isEmpty()) {
                return null;
            }
            try (Reader reader = resourceOptional.get().openAsReader()) {
                BedrockModelPOJO pojo = GsonUtil.GSON.fromJson(reader, BedrockModelPOJO.class);
                return pojo == null ? null : RVP_VehicleModelFactory.createVehicleModel(
                        pojo,
                        effects == null ? List.of() : effects,
                        RVP_BedrockBackend.RVP,
                        preservedBones
                );
            }
        } catch (Exception exception) {
            if (DEBUG_ENABLED.get()) {
                appendDebugLog("attachmentModel direct-load FAIL model=" + modelId + " reason=" + exception.getClass().getSimpleName());
            }
            return null;
        }
    }

    /** 按可见弹药数同步复用实例上的导弹骨显隐，恢复从隐藏回到可见的状态。 */
    private static void applyArmamentVisibility(BakedModelInstance instance, RVP_CustomMountConfig config,
                                                int visibleMissileCount, boolean hideMissile) {
        List<String> bones = config.missileBones();
        if (bones.size() > 1) {
            for (int index = 0; index < bones.size(); index++) {
                setBoneVisible(instance, bones.get(index), index < visibleMissileCount);
            }
        } else {
            for (String bone : bones) {
                setBoneVisible(instance, bone, !hideMissile);
            }
        }
    }

    private static Set<String> collectCustomMountPreservedBones(ResourceLocation modelId) {
        Set<String> preservedBones = new java.util.LinkedHashSet<>();
        for (List<RVP_CustomMountConfig> configs : RVP_CustomMountConfigCache.all().values()) {
            for (RVP_CustomMountConfig config : configs) {
                if (!modelId.equals(config.model())) {
                    continue;
                }
                preservedBones.addAll(config.rackBones());
                preservedBones.addAll(config.missileBones());
            }
        }
        return preservedBones;
    }

    private static void setBoneVisible(BakedModelInstance instance, String boneName, boolean visible) {
        int boneIndex = instance.getIndex(boneName);
        if (boneIndex < 0) {
            return;
        }
        var bone = instance.getBone(boneIndex);
        if (bone != null) {
            bone.visible = visible;
        }
    }

    /**
     * [RVP v3] 按出弹队列顺序为每个挂架分配可见导弹数量（队列对齐算法）。
     *
     * <p>出弹队列 = 条目按 {@code (ammo_slot, 配置顺序)} 排序后 {@code missile_bones}
     * 的拼接（与服务端 {@code RVP_ShootBoltQueueResolver} 的出弹队列同序），第 k 发
     * 打的是队列第 k 项。已发射数 {@code fired = 队列总弹数 - visibleAmmo}，第 i 个
     * 条目（队列偏移 {@code offset_i = Σ 前序条目弹数}）隐藏
     * {@code clamp(fired - offset_i, 0, c_i)} 枚。</p>
     *
     * <p>相比旧公式（{@code visibleAmmo < slot}，高 slot 先隐）的修正：旧方向与
     * RIPPLE 升序开火相反（第 1 发从低 slot 打出、消失的却是高 slot 弹体）；
     * 单弹模式是多弹模式 c=1 的特例，两模式统一为同一队列公式；
     * SALVO 整队列齐射时可见态按整队列步进，公式同样成立。</p>
     */
    private static void assignAmmoVisibility(List<ResolvedMount> mounts) {
        mounts.sort(Comparator
                .comparingInt((ResolvedMount mount) -> mount.config().ammoSlot() > 0 ? mount.config().ammoSlot() : Integer.MAX_VALUE)
                .thenComparingInt(mount -> mount.config().configOrder()));
        if (mounts.isEmpty()) {
            return;
        }
        // 目的：队列总弹数 = 排序后各条目 missile_bones 数之和（与出弹队列同序同长）
        int[] missileCounts = new int[mounts.size()];
        int totalQueue = 0;
        for (int i = 0; i < mounts.size(); i++) {
            int count = Math.max(0, mounts.get(i).config().missileBones().size());
            missileCounts[i] = count;
            totalQueue += count;
        }
        // 目的：已发射数由"队列总弹数 - 可见弹药"得出（可见弹药 = 服务端同步与客户端
        // 开火预测取小，见 resolveVisibleAmmo）
        int visibleAmmo = mounts.get(0).visibleAmmo();
        int fired = Math.max(0, totalQueue - visibleAmmo);
        // 目的：开启 round_robin_ammo_hide 的分组按开火轮转逐发消耗各挂架的下一枚；
        // 该语义只在"每个挂架恰好一根出弹骨"时与 countFire 的单 bolt 轮转一致，
        // 其他情况自动回退旧的整段消耗，避免多出弹骨条目出现新的错位。
        boolean roundRobinMode = mounts.stream().anyMatch(mount -> mount.config().roundRobinAmmoHide())
                && mounts.stream().allMatch(mount -> mount.config().shootStructureBones().size() == 1);
        int[] hiddenCounts = roundRobinMode
                ? RVP_CustomMountAmmoVisibility.roundRobin(missileCounts, fired)
                : RVP_CustomMountAmmoVisibility.sequential(missileCounts, fired);
        // 目的：逐条目按分配结果折算可见枚数（单弹条目 c=1 自然退化为全显/全隐）
        int fallbackSlot = 1;
        for (int i = 0; i < mounts.size(); i++) {
            ResolvedMount mount = mounts.get(i);
            int slot = mount.config().ammoSlot() > 0 ? mount.config().ammoSlot() : fallbackSlot++;
            int visibleOnThis = missileCounts[i] - hiddenCounts[i];
            mounts.set(i, new ResolvedMount(mount.config(), mount.syncedAmmo(), mount.visibleAmmo(),
                    mount.predictedAmmo(), slot, visibleOnThis <= 0, visibleOnThis, mount.firingMode()));
        }
    }

    private static void noteResolvedMountStates(AbstractVehicle vehicle, List<ResolvedMount> mounts) {
        for (ResolvedMount mount : mounts) {
            String key = debugKey(vehicle, mount);
            String state = formatResolvedMountState(vehicle, mount);
            String previous = LAST_DEBUG_STATES.put(key, state);
            if (!state.equals(previous)) {
                appendDebugLog("state " + state);
            }
        }
    }

    private static void autoTraceRuntimeState(AbstractVehicle vehicle,
                                              VehicleBedrockModel vehicleModel,
                                              List<RVP_CustomMountConfig> configs,
                                              List<ResolvedMount> resolvedMounts) {
        // [RVP] 目的：本方法是"自动追踪首次状态"的诊断，原先**无条件执行**——每帧每车都要付一次
        // 当前武器解析（→ resolveMounts 全量解析）+ getWeaponId().toString() + 拼 traceKey +
        // ConcurrentHashMap.putIfAbsent，即玩家从未开过调试也在烧帧预算（2026-09-14 性能审查 P0）。
        // 现改为由既有调试命令控制：执行 `/rvpdebug custommount on` 后才会自动抓取。
        // 能力不变：on 会先 clearDebugLog()（内部清 AUTO_TRACE_KEYS），因此开启后每个
        // 「载具实体|载具类型|当前武器」组合首次出现时仍会被记录一次；默认关闭时零开销。
        if (!DEBUG_ENABLED.get()) {
            return;
        }
        if (configs.isEmpty()) {
            return;
        }
        String currentWeaponId = "<none>";
        WeaponUnit localWeaponUnit = org.ywzj.vehicle.vehicle.LocalVehiclePlayer.instance != null
                ? org.ywzj.vehicle.vehicle.LocalVehiclePlayer.instance.getWeaponUnit()
                : null;
        if (localWeaponUnit != null) {
            WeaponResolution resolution = resolveCurrentWeaponForDisplay(localWeaponUnit);
            if (resolution != null && resolution.currentWeapon() != null && resolution.currentWeapon().getData() != null
                    && resolution.currentWeapon().getData().getWeaponId() != null) {
                currentWeaponId = resolution.currentWeapon().getData().getWeaponId().toString();
            }
        }
        String traceKey = vehicle.getId() + "|" + vehicle.getVehicleId() + "|" + currentWeaponId;
        if (AUTO_TRACE_KEYS.putIfAbsent(traceKey, Boolean.TRUE) != null) {
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== AUTO TRACE ===\n");
        sb.append("vehicle=").append(vehicle.getVehicleId()).append('\n');
        sb.append("entityId=").append(vehicle.getId()).append('\n');
        sb.append("currentWeapon=").append(currentWeaponId).append('\n');
        sb.append("configCount=").append(configs.size()).append('\n');
        sb.append("resolvedCount=").append(resolvedMounts.size()).append('\n');
        sb.append("vehicleModelClass=").append(vehicleModel == null ? "<null>" : vehicleModel.getClass().getName()).append('\n');

        for (RVP_CustomMountConfig config : configs) {
            sb.append("-- config --\n");
            sb.append("partUnit=").append(config.partUnitId()).append('\n');
            sb.append("attachPart=").append(config.attachPartUnitId()).append('\n');
            sb.append("attachBone=").append(config.attachBone()).append('\n');
            sb.append("weaponId=").append(config.weaponId()).append('\n');
            sb.append("model=").append(config.model()).append('\n');

            PartUnit<?> partUnit = vehicle.getPartUnit(config.partUnitId()).orElse(null);
            sb.append("partUnitClass=").append(partUnit == null ? "<null>" : partUnit.getClass().getName()).append('\n');
            if (partUnit instanceof WeaponUnit weaponUnit) {
                WeaponResolution resolution = resolveCurrentWeaponForDisplay(weaponUnit);
                sb.append("partCurrentWeapon=")
                        .append(resolution == null || resolution.currentWeapon() == null || resolution.currentWeapon().getData() == null
                                || resolution.currentWeapon().getData().getWeaponId() == null
                                ? "<null>"
                                : resolution.currentWeapon().getData().getWeaponId())
                        .append('\n');
            }

            PartUnit<?> attachPart = config.attachPartUnitId().isEmpty() ? null : vehicle.getPartUnit(config.attachPartUnitId()).orElse(null);
            sb.append("attachPartClass=").append(attachPart == null ? "<null>" : attachPart.getClass().getName()).append('\n');
            if (attachPart instanceof WeaponUnit attachWeaponUnit) {
                sb.append("attachPartBolts=").append(attachWeaponUnit.getBolts().size()).append('\n');
                sb.append("attachPartPivot=").append(attachWeaponUnit.getPivotOffset()).append('\n');
            }

            BaseDisplay display = resolveAttachmentDisplay(config.model());
            sb.append("displayFound=").append(display != null).append('\n');
            if (display != null) {
                sb.append("displayClass=").append(display.getClass().getName()).append('\n');
                sb.append("displayModelClass=").append(display.getModel() == null ? "<null>" : display.getModel().getClass().getName()).append('\n');
                sb.append("displayModelPath=").append(display.getModelPath()).append('\n');
            }

            VehicleBedrockModel attachmentModel = getAttachmentModel(config.model());
            sb.append("attachmentModelClass=").append(attachmentModel == null ? "<null>" : attachmentModel.getClass().getName()).append('\n');

            AttachmentTransform transform = resolveAttachmentTransform(vehicle, vehicleModel, config);
            sb.append("attachmentTransform=").append(transform == null ? "<null>" : transform.transform()).append('\n');

            ResolvedMount resolvedMount = resolvedMounts.stream()
                    .filter(entry -> entry.config() == config)
                    .findFirst()
                    .orElse(null);
            sb.append("resolvedMount=").append(resolvedMount != null).append('\n');
            if (resolvedMount != null) {
                sb.append("syncedAmmo=").append(resolvedMount.syncedAmmo()).append('\n');
                sb.append("visibleAmmo=").append(resolvedMount.visibleAmmo()).append('\n');
                sb.append("visibleMissileCount=").append(resolvedMount.visibleMissileCount()).append('\n');
                sb.append("hideMissile=").append(resolvedMount.shouldHideMissile()).append('\n');
            }
            if (partUnit instanceof WeaponUnit weaponUnit) {
                WeaponResolution resolution = resolveCurrentWeaponForDisplay(weaponUnit);
                sb.append("currentWeaponClass=")
                        .append(resolution == null || resolution.currentWeapon() == null
                                ? "<null>"
                                : resolution.currentWeapon().getClass().getName())
                        .append('\n');
                if (resolution != null && resolution.currentWeapon() instanceof VehicleMultiWeapons multi) {
                    sb.append("multiSelectedIndex=").append(multi.getSelectedIndex()).append('\n');
                    sb.append("multiSelectedWeapon=")
                            .append(multi.getSelectedWeapon().getData() == null
                                    || multi.getSelectedWeapon().getData().getWeaponId() == null
                                    ? "<null>"
                                    : multi.getSelectedWeapon().getData().getWeaponId())
                            .append('\n');
                    sb.append("multiSelectedRemain=").append(multi.getSelectedWeapon().getRemainAmmo()).append('\n');
                }
            }
        }

        appendTraceLog(sb.toString().trim());
    }

    private static void noteRenderPose(AbstractVehicle vehicle, ResolvedMount mount) {
        String key = debugKey(vehicle, mount) + "|pose";
        String hiddenBones;
        if (mount.config().missileBones().size() > 1) {
            List<String> hidden = new ArrayList<>();
            for (int i = 0; i < mount.config().missileBones().size(); i++) {
                if (i >= mount.visibleMissileCount()) {
                    hidden.add(mount.config().missileBones().get(i));
                }
            }
            hiddenBones = hidden.toString();
        } else {
            hiddenBones = mount.shouldHideMissile() ? mount.config().missileBones().toString() : "[]";
        }
        String state = "render vehicle=" + vehicle.getVehicleId()
                + " partUnit=" + mount.config().partUnitId()
                + " attachPart=" + mount.config().attachPartUnitId()
                + " weapon=" + mount.config().weaponId()
                + " visibleMissileCount=" + mount.visibleMissileCount()
                + " hiddenBones=" + hiddenBones;
        String previous = LAST_DEBUG_STATES.put(key, state);
        if (!state.equals(previous)) {
            appendDebugLog(state);
        }
    }

    private static String debugKey(AbstractVehicle vehicle, ResolvedMount mount) {
        return vehicle.getId() + "|" + mount.config().partUnitId() + "|" + mount.config().attachPartUnitId()
                + "|" + mount.config().weaponId() + "|" + mount.ammoSlot();
    }

    private static boolean matchesConfiguredPartUnit(WeaponUnit queryUnit, String configuredPartUnitId) {
        WeaponUnit current = queryUnit;
        while (current != null) {
            if (configuredPartUnitId.equals(current.getId())) {
                return true;
            }
            current = current.getParentWeaponUnit();
        }
        if (queryUnit.getVehicle() == null) {
            return false;
        }
        if (!(queryUnit.getVehicle().getPartUnit(configuredPartUnitId).orElse(null) instanceof WeaponUnit configuredUnit)) {
            return false;
        }
        current = configuredUnit.getParentWeaponUnit();
        while (current != null) {
            if (current == queryUnit) {
                return true;
            }
            current = current.getParentWeaponUnit();
        }
        return false;
    }

    private static String formatResolvedMountState(AbstractVehicle vehicle, ResolvedMount mount) {
        return "vehicle=" + vehicle.getVehicleId()
                + " entityId=" + vehicle.getId()
                + " partUnit=" + mount.config().partUnitId()
                + " attachPart=" + mount.config().attachPartUnitId()
                + " weapon=" + mount.config().weaponId()
                + " ammoSlot=" + mount.ammoSlot()
                + " syncedAmmo=" + mount.syncedAmmo()
                + " predictedAmmo=" + (mount.predictedAmmo() == null ? "<none>" : mount.predictedAmmo())
                + " visibleAmmo=" + mount.visibleAmmo()
                + " hideMissile=" + mount.shouldHideMissile()
                + " visibleMissileCount=" + mount.visibleMissileCount()
                + " missileBones=" + mount.config().missileBones();
    }

    private static synchronized void appendDebugLog(String message) {
        if (!DEBUG_ENABLED.get() && !message.startsWith("toggle")) {
            return;
        }
        appendLogInternal(message);
    }

    private static synchronized void appendTraceLog(String message) {
        appendLogInternal(message);
    }

    private static void appendLogInternal(String message) {
        try {
            Files.createDirectories(DEBUG_LOG_PATH.getParent());
            String line = "[" + LocalDateTime.now().format(DEBUG_TIME_FORMAT) + "] " + message + System.lineSeparator();
            Files.writeString(DEBUG_LOG_PATH, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            LOGGER.error("[RVP][CustomMountDebug] Failed to append debug log to {}", DEBUG_LOG_PATH, e);
        }
    }

    private record GroupKey(String partUnitId, ResourceLocation weaponId) {}

    private static final class VehicleMountCache {
        private final UUID uuid;
        private final ResourceLocation vehicleId;
        private final List<RVP_CustomMountConfig> configs;
        private final boolean workshopRendering;
        private long gameTime = Long.MIN_VALUE;
        private List<ResolvedMount> resolvedMounts = List.of();
        private final Map<RVP_CustomMountConfig, RenderMount> byConfig = new IdentityHashMap<>();
        private List<RenderMount> mounts = List.of();

        private VehicleMountCache(UUID uuid, ResourceLocation vehicleId, List<RVP_CustomMountConfig> configs,
                                  boolean workshopRendering) {
            this.uuid = uuid;
            this.vehicleId = vehicleId;
            this.configs = configs;
            this.workshopRendering = workshopRendering;
        }
    }

    private static final class RenderMount {
        private final RVP_CustomMountConfig config;
        private final VehicleBedrockModel model;
        private final BakedModelInstance instance;
        private ResolvedMount resolved;
        private int appliedVisibleCount = Integer.MIN_VALUE;
        private boolean appliedHideMissile;

        private RenderMount(RVP_CustomMountConfig config, VehicleBedrockModel model,
                            BakedModelInstance instance, ResolvedMount resolved) {
            this.config = config;
            this.model = model;
            this.instance = instance;
            this.resolved = resolved;
        }
    }

    private record ResolvedMount(RVP_CustomMountConfig config,
                                 int syncedAmmo,
                                 int visibleAmmo,
                                 @Nullable Integer predictedAmmo,
                                 int ammoSlot,
                                 boolean shouldHideMissile,
                                 int visibleMissileCount,
                                 WeaponUnitData.FiringMode firingMode) {

        /** 兼容旧调用点的便利构造器（单枚导弹模式，shouldHideMissile 与 visibleMissileCount 一致）。 */
        ResolvedMount(RVP_CustomMountConfig config,
                      int syncedAmmo,
                      int visibleAmmo,
                      @Nullable Integer predictedAmmo,
                      int ammoSlot,
                      boolean shouldHideMissile,
                      WeaponUnitData.FiringMode firingMode) {
            this(config, syncedAmmo, visibleAmmo, predictedAmmo, ammoSlot,
                    shouldHideMissile, shouldHideMissile ? 0 : 1, firingMode);
        }
    }

    private record VisibleAmmo(int syncedAmmo, int visibleAmmo, @Nullable Integer predictedAmmo) {}

    private record AttachmentTransform(Matrix4f transform) {}

    private record PredictionKey(int vehicleEntityId, String partUnitId, ResourceLocation weaponId) {}

    private record PredictedAmmo(int ammo, long updateTimeMs) {}

    private record WeaponResolution(WeaponUnit displayWeaponUnit, AbstractVehicleWeapon<?> currentWeapon) {}
}
