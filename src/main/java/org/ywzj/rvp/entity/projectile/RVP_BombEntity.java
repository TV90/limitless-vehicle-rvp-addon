package org.ywzj.rvp.entity.projectile;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.network.PlayMessages;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.all.RVP_Sounds;
import org.ywzj.rvp.debug.RVP_ProjectileLifecycleDebug;
import org.ywzj.rvp.physics.RVP_PhysicsOnlyCollisionHelper;
import org.ywzj.rvp.util.RVP_ServerVehicleIndex;
import org.ywzj.rvp.vehicle.RVP_DeployAnchorResolver;
import org.ywzj.rvp.weapon.data.RVP_DeploymentData;
import org.ywzj.rvp.weapon.data.RVP_DetonateData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.audio.VehicleSound;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bomb entity with gravity-first motion for {@code rvp:bomb}.
 *
 * <p>武器配置顶层 {@code deployment_data.enabled=true} 时支持可部署（待发）态：撞方块吸附、撞载具附着跟随、
 * 武装后接近触发以及外部遥控起爆；未配置或 {@code enabled=false} 时保持原有碰撞起爆行为。</p>
 */
public class RVP_BombEntity extends RVP_BaseBullet {

    /** 已部署（待发）态同步标志；服务端进入部署态或读档恢复时置 true，客户端据此跳过飞行粒子与音效并保留位置插值。 */
    public static final EntityDataAccessor<Boolean> DATA_DEPLOYED =
            SynchedEntityData.defineId(RVP_BombEntity.class, EntityDataSerializers.BOOLEAN);
    /** 吸附方块时沿命中面法线外移的距离，单位格；避免弹体中心贴在方块表面边界上。 */
    private static final double STICK_SURFACE_OFFSET = 0.05D;
    /** 宿主载具暂时查不到（跨区块加载顺序）时允许等待的最长部署 Tick 数；超过后停在最后位置并解除附着。 */
    private static final int MAX_HOST_MISSING_TICKS = 20;

    /**
     * 客户端插值步数，对齐原版移动包请求的 3 步。
     *
     * <p>基类 {@code AmmoEntity#lerpTo} 把所有弹体固定成 1 步（收到位置包当刻直接瞬移），
     * 对子弹/导弹是精度优先；炸弹飞行时间长、下落慢，客户端刻与网络包相位错开时会
     * 出现「包到才动、没包就停」的一顿一顿。这里恢复原版 3 步平滑，与普通实体一致。</p>
     */
    private static final int CLIENT_LERP_STEPS = 3;
    /**
     * 目标点前瞻刻数 = 步数 − 1：3 步指数平滑在稳态下会滞后 2 刻，
     * 按估计速度把目标点前移同样的量，炸弹模型才不会明显落在真实弹道/爆炸点后面。
     */
    private static final int CLIENT_PREDICT_TICKS = CLIENT_LERP_STEPS - 1;
    /** 位移速度估计的安全上限（格/刻）：超过按传送处理，不做前瞻。 */
    private static final double MAX_PREDICT_SPEED = 32.0D;
    /** 两次位置包间隔超过该刻数视为断流，丢弃速度估计。 */
    private static final long MAX_SAMPLE_INTERVAL_TICKS = 4L;

    private double clientLerpX;
    private double clientLerpY;
    private double clientLerpZ;
    private float clientLerpYRot;
    private float clientLerpXRot;
    private int clientLerpSteps;
    private double clientPredictX;
    private double clientPredictY;
    private double clientPredictZ;
    private double clientSampleX;
    private double clientSampleY;
    private double clientSampleZ;
    private long clientSampleTick;
    private boolean clientHasSample;

    /** 服务端：是否处于已部署（待发）态；客户端通过同步标志 {@link #DATA_DEPLOYED} 读取。 */
    private boolean deployed;
    /** 服务端：进入已部署态时的世界刻（gameTime），与 deployment_data.arm_ticks 比较判断是否已武装。 */
    private long armStartTick;
    /** 服务端：附着宿主载具 UUID；null 表示未附着载具（吸附方块、已脱离或飞行中）。 */
    @Nullable
    private UUID hostVehicleUuid;
    /** 服务端：附着时相对宿主载具当前位置与姿态的局部锚点，单位格；每 Tick 按宿主当前姿态还原世界坐标。 */
    @Nullable
    private Vec3 hostLocalAnchor;
    /** 服务端：部件锚点部件序号；-1 表示使用整车局部锚点（无部件锚点）。 */
    private int hostAnchorPartIndex = -1;
    /** 服务端：部件锚点部件 ID；读档后与序号共同校验并恢复同一部件。 */
    @Nullable
    private String hostAnchorPartId;
    /** 服务端：部件锚点结构骨名；null 表示直接使用部件根 structureGroup，非 null 时按结构骨层级定位子组。 */
    @Nullable
    private String hostAnchorStructureBone;
    /** 服务端：部件/结构骨局部锚点偏移，单位格；null 表示未使用部件锚点（走整车局部锚点）。 */
    @Nullable
    private Vec3 hostAnchorLocalOffset;
    /** 服务端：宿主短暂查不到时的连续部署 Tick 数，用于区分区块加载顺序与宿主真正移除。 */
    private int hostMissingTicks;

    /**
     * 划破空气哨音（客户端专属，服务端永不触碰）。
     * 移植自本体 {@code AerialBombEntity#tickSound} 的 whistle 分支：RVP 炸弹继承
     * {@link RVP_BaseBullet} 而非 {@code AerialBombEntity}，本体那套音效不会生效。
     */
    private VehicleSound soundWhistle;

    /**
     * 临近命中的来袭轰鸣（客户端专属，服务端永不触碰），仅徒步玩家可闻，见 {@link #tickSound()}。
     *
     * <p>注：本体的同位置字段名叫 {@code soundWhistle} 却装 {@code BOMBS_INCOMING}、
     * {@code soundIncoming} 反而装 {@code BOMB_WHISTLE}——字段名是反的。此处按语义正确命名。</p>
     */
    private VehicleSound soundIncoming;

    public RVP_BombEntity(EntityType<? extends Projectile> type, Level level) {
        super(type, level);
    }

    public RVP_BombEntity(EntityType<? extends Projectile> type, Level level, ResourceLocation weaponId) {
        super(type, level, weaponId);
    }

    public RVP_BombEntity(PlayMessages.SpawnEntity msg, Level level) {
        super(RVP_Entities.RVP_BOMB.get(), level);
    }

    @Override
    protected void defineSynchedData() {
        // 调用基类同步数据定义，保留弹体既有的粒子、线导与雷达等字段。
        super.defineSynchedData();
        this.entityData.define(DATA_DEPLOYED, false);
    }

    /** 当前是否处于已部署（待发）态；客户端读取同步标志，服务端读取权威字段。 */
    public boolean rvp$isDeployed() {
        return level().isClientSide() ? entityData.get(DATA_DEPLOYED) : deployed;
    }

    /** 已部署且部署后经过的 Tick 数已达到 deployment_data.arm_ticks；未部署或未配置时返回 false，仅服务端有意义。 */
    public boolean rvp$isArmed() {
        if (!rvp$isDeployed()) {
            return false;
        }
        RVP_DeploymentData deployment = deploymentData();
        int armTicks = deployment == null ? 0 : deployment.getArmTicks();
        return level().getGameTime() - armStartTick >= armTicks;
    }

    /** 本炸弹生效的部署配置；服务端武器配置（含读档后按 weaponId 回查索引）存在且 deployment_data.enabled=true 时返回，否则 null。 */
    @Nullable
    private RVP_DeploymentData deploymentData() {
        // 调用基类配置解析：生成期缓存的配置优先，区块卸载/读档后按武器 ID 从索引恢复同一份配置。
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            return null;
        }
        RVP_DeploymentData deployment = config.getDeploymentData();
        return deployment != null && deployment.isEnabled() ? deployment : null;
    }

    /** 本炸弹是否启用爆炸殉爆（deployment_data.chain_detonation）；未配置或部署未启用时返回 false，仅服务端爆炸链读取。 */
    public boolean rvp$allowsChainDetonation() {
        RVP_DeploymentData deployment = deploymentData();
        return deployment != null && deployment.isChainDetonation();
    }

    /** 实体存档保留已部署态、武装起始刻与附着宿主锚点，供区块卸载/世界重载后恢复。 */
    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // 调用基类存档入口，保留飞行与弹体字段。
        super.addAdditionalSaveData(tag);
        if (!deployed) {
            return;
        }
        tag.putBoolean("rvpDeployed", true);
        tag.putLong("rvpDeployArmStartTick", armStartTick);
        if (hostVehicleUuid != null) {
            tag.putUUID("rvpDeployHostVehicle", hostVehicleUuid);
        }
        if (hostLocalAnchor != null) {
            tag.putDouble("rvpDeployLocalX", hostLocalAnchor.x);
            tag.putDouble("rvpDeployLocalY", hostLocalAnchor.y);
            tag.putDouble("rvpDeployLocalZ", hostLocalAnchor.z);
        }
        if (hostAnchorPartIndex >= 0 && hostAnchorPartId != null && hostAnchorLocalOffset != null) {
            tag.putString("rvpDeployAnchorType", "part");
            tag.putInt("rvpDeployAnchorPartIndex", hostAnchorPartIndex);
            tag.putString("rvpDeployAnchorPartId", hostAnchorPartId);
            if (hostAnchorStructureBone != null && !hostAnchorStructureBone.isBlank()) {
                tag.putString("rvpDeployAnchorBone", hostAnchorStructureBone);
            }
            tag.putDouble("rvpDeployAnchorX", hostAnchorLocalOffset.x);
            tag.putDouble("rvpDeployAnchorY", hostAnchorLocalOffset.y);
            tag.putDouble("rvpDeployAnchorZ", hostAnchorLocalOffset.z);
        } else {
            tag.putString("rvpDeployAnchorType", "vehicle");
        }
    }

    /** 读取部署状态；缺失字段按飞行态（未部署）处理，不涉及武器 JSON schema 迁移。 */
    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // 调用基类读档入口，恢复飞行与弹体字段后再恢复部署状态。
        super.readAdditionalSaveData(tag);
        deployed = tag.getBoolean("rvpDeployed");
        armStartTick = tag.getLong("rvpDeployArmStartTick");
        hostVehicleUuid = tag.hasUUID("rvpDeployHostVehicle") ? tag.getUUID("rvpDeployHostVehicle") : null;
        hostLocalAnchor = tag.contains("rvpDeployLocalX", Tag.TAG_DOUBLE)
                ? new Vec3(tag.getDouble("rvpDeployLocalX"), tag.getDouble("rvpDeployLocalY"), tag.getDouble("rvpDeployLocalZ"))
                : null;
        // 旧存档没有锚点类型/部件字段：保持整车局部锚点恢复，不迁移 JSON。
        hostAnchorPartIndex = -1;
        hostAnchorPartId = null;
        hostAnchorStructureBone = null;
        hostAnchorLocalOffset = null;
        if ("part".equals(tag.getString("rvpDeployAnchorType"))
                && tag.contains("rvpDeployAnchorPartIndex", Tag.TAG_INT)
                && tag.contains("rvpDeployAnchorPartId", Tag.TAG_STRING)
                && tag.contains("rvpDeployAnchorX", Tag.TAG_DOUBLE)
                && tag.contains("rvpDeployAnchorY", Tag.TAG_DOUBLE)
                && tag.contains("rvpDeployAnchorZ", Tag.TAG_DOUBLE)) {
            int partIndex = tag.getInt("rvpDeployAnchorPartIndex");
            String partId = tag.getString("rvpDeployAnchorPartId");
            if (partIndex >= 0 && !partId.isBlank()) {
                hostAnchorPartIndex = partIndex;
                hostAnchorPartId = partId;
                hostAnchorStructureBone = tag.contains("rvpDeployAnchorBone", Tag.TAG_STRING)
                        ? tag.getString("rvpDeployAnchorBone") : null;
                hostAnchorLocalOffset = new Vec3(tag.getDouble("rvpDeployAnchorX"),
                        tag.getDouble("rvpDeployAnchorY"), tag.getDouble("rvpDeployAnchorZ"));
            }
        }
        if (hostLocalAnchor == null && hostAnchorPartIndex < 0) {
            // 只有 UUID 没有锚点无法还原位置，按未附着处理。
            hostVehicleUuid = null;
        }
        hostMissingTicks = 0;
        if (deployed) {
            entityData.set(DATA_DEPLOYED, true);
        }
    }

    /** 部署态绕过 AmmoEntity.tick，需让 AmmoManager 知道本刻已由世界推进。 */
    private void tickDeployedOnce() {
        if (level() instanceof ServerLevel serverLevel) {
            lastServerTick = serverLevel.getServer().getTickCount();
        }
        tickDeployed();
    }

    @Override
    public void tick() {
        if (rvp$isDeployed()) {
            if (level().isClientSide()) {
                // 客户端已部署：跳过基类飞行粒子与哨音/来袭音，只保留位置姿态同步插值。
                // 先记录上一刻位置/朝向供渲染插值，再由 tickClientLerp 应用服务端位置/旋转包（含附属模组 setYRot/setXRot）。
                setOldPosAndRot();
                tickClientLerp();
                stopFlightSounds();
            } else {
                // 服务端已部署：只跑部署逻辑并返回，不调用 super.tick()（跳过运动、制导、碰撞、引信、区块路径、射手校验与默认重力）。
                tickDeployedOnce();
            }
            return;
        }
        if (!level().isClientSide()) {
            RVP_DeploymentData deployment = deploymentData();
            if (deployment != null && deployment.isDeployOnSpawn()) {
                // 出生即部署：服务端首个 Tick 直接停在原位置进入已部署态，不依赖落地命中与 tickMotion 默认重力。
                enterDeployed(null, position());
                tickDeployedOnce();
                return;
            }
        }
        super.tick();
        // 基类 tick 在客户端分支提前 return，音效与插值需在其后独立驱动
        if (level().isClientSide()) {
            tickClientLerp();
            if (!rvp$isDeployed()) {
                tickSound();
            }
        }
    }

    /** 服务端进入已部署态：停住速度、记录武装起始刻与宿主局部锚点，并同步客户端标志。 */
    private void enterDeployed(@Nullable AbstractVehicle host, Vec3 stopPosition) {
        // 调用原版位置与速度设置，把弹体固定在命中点并停止运动。
        setPos(stopPosition);
        setDeltaMovement(Vec3.ZERO);
        deployed = true;
        armStartTick = level().getGameTime();
        hostMissingTicks = 0;
        // 每次重新部署先清空部件锚点，由专用入口在进入部署态后写入。
        hostAnchorPartIndex = -1;
        hostAnchorPartId = null;
        hostAnchorStructureBone = null;
        hostAnchorLocalOffset = null;
        if (host != null) {
            hostVehicleUuid = host.getUUID();
            // 调用本体姿态四元数求逆：把世界偏移换算为宿主局部坐标，后续跟随宿主移动与转向。
            Vector3f local = new Vector3f(
                    (float) (stopPosition.x - host.position().x),
                    (float) (stopPosition.y - host.position().y),
                    (float) (stopPosition.z - host.position().z));
            host.rotYXZ().invert().transform(local);
            hostLocalAnchor = new Vec3(local.x, local.y, local.z);
        } else {
            hostVehicleUuid = null;
            hostLocalAnchor = null;
        }
        entityData.set(DATA_DEPLOYED, true);
    }

    /** 服务端已部署 Tick：跟随宿主、递减寿命、检查接近触发；不跑任何飞行逻辑。 */
    private void tickDeployed() {
        if (level().isClientSide()) {
            return;
        }
        // 已部署弹跳过基类 Tick，须独立处理区域收缩和宿主载具携弹越界。
        Vec3 beforeFollow = position();
        if (enforceFlightArea(beforeFollow, beforeFollow)) return;
        tickHostFollow();
        if (position() != beforeFollow && enforceFlightArea(beforeFollow, position())) return;
        life--;
        if (life < 0) {
            // 调用基类配置解析：读档后 rvpData 为空时仍按 weaponId 回查 fuse_data.detonate_on_life_end。
            RVP_WeaponData config = resolveWeaponConfig();
            boolean detonate = config != null && config.getFuseData().isDetonateOnLifeEnd();
            if (detonate) {
                // 调用本项目统一起爆链：已部署态寿命耗尽时按 fuse_data.detonate_on_life_end 原生起爆并移除。
                explodeAndDiscard(position());
            } else {
                discard();
            }
            return;
        }
        tickDeployedProximityTrigger();
    }

    /** 宿主载具跟随：按宿主当前位置与姿态（或部件锚点当前骨组变换）更新弹体位置；宿主/部件失效后停在最后位置且保持已部署态。 */
    private void tickHostFollow() {
        if (hostVehicleUuid == null || (hostLocalAnchor == null && hostAnchorPartIndex < 0)) {
            return;
        }
        Entity hostEntity = level() instanceof ServerLevel serverLevel ? serverLevel.getEntity(hostVehicleUuid) : null;
        if (hostEntity == null) {
            // 区块加载顺序可能让宿主晚于炸弹进入世界：短暂等待后再判定移除。
            if (++hostMissingTicks > MAX_HOST_MISSING_TICKS) {
                detachHost();
            }
            return;
        }
        if (!(hostEntity instanceof AbstractVehicle host) || !host.isAlive() || host.isDestroyed()) {
            // 宿主死亡、被移除或已进入残骸态：停在最后位置并解除附着。
            detachHost();
            return;
        }
        hostMissingTicks = 0;
        if (hostAnchorPartIndex >= 0 && hostAnchorLocalOffset != null) {
            // 调用部件/结构骨锚点解析：部件分离、移除或结构骨缺失时解除附着并停在最后位置。
            VehicleCubeGroup anchorGroup = RVP_DeployAnchorResolver.resolveGroup(
                    host, hostAnchorPartIndex, hostAnchorPartId, hostAnchorStructureBone);
            if (anchorGroup == null) {
                detachHost();
                return;
            }
            // 调用骨组世界位置换算：按部件 pivot/旋转与宿主姿态还原弹体位置。
            Vec3 anchored = RVP_DeployAnchorResolver.worldPosition(host, anchorGroup, hostAnchorLocalOffset);
            setPos(anchored.x, anchored.y, anchored.z);
            return;
        }
        if (hostLocalAnchor == null) {
            detachHost();
            return;
        }
        Vector3f local = new Vector3f((float) hostLocalAnchor.x, (float) hostLocalAnchor.y, (float) hostLocalAnchor.z);
        // 调用本体姿态四元数：把附着时记录的局部锚点按宿主当前朝向旋转为世界偏移。
        host.rotYXZ().transform(local);
        Vec3 hostPos = host.position();
        setPos(hostPos.x + local.x, hostPos.y + local.y, hostPos.z + local.z);
    }

    /** 解除宿主附着：保留当前位置与已部署态，不再跟随；同时清空部件锚点。 */
    private void detachHost() {
        hostVehicleUuid = null;
        hostLocalAnchor = null;
        hostAnchorPartIndex = -1;
        hostAnchorPartId = null;
        hostAnchorStructureBone = null;
        hostAnchorLocalOffset = null;
        hostMissingTicks = 0;
    }

    /** 已部署且已武装时按 deployment_data 的接近设置搜索目标，命中就起爆并移除（只触发一次）。 */
    private void tickDeployedProximityTrigger() {
        RVP_DeploymentData deployment = deploymentData();
        if (deployment == null || !deployment.isProximityTrigger()) {
            return;
        }
        float radius = deployment.getTriggerRadius();
        if (radius <= 0f || !rvp$isArmed()) {
            return;
        }
        Entity target = findDeploymentTriggerTarget(deployment, radius);
        if (target == null) {
            return;
        }
        detonateDeployedByProximity(target);
    }

    /** 以弹体位置取膨胀 trigger_radius 的 AABB 搜索第一个合法目标；优先最近的碰撞根。 */
    @Nullable
    private Entity findDeploymentTriggerTarget(RVP_DeploymentData deployment, float radius) {
        Vec3 pos = position();
        AABB box = new AABB(pos.x - radius, pos.y - radius, pos.z - radius, pos.x + radius, pos.y + radius, pos.z + radius);
        Predicate<Entity> filter = entity -> isDeploymentTriggerCandidate(entity, deployment);
        // 调用原版实体查询，再调用项目载具索引补筛，避免巨型载具分节盲区漏掉目标。
        List<Entity> candidates = new ArrayList<>(level().getEntities(this, box, filter));
        candidates = RVP_ServerVehicleIndex.mergeWithVehicleIndex(level(), box, candidates, filter);
        Entity nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (Entity candidate : candidates) {
            // 调用 PartEntity 碰撞根解析：分件命中统一归并到宿主载具，避免同一目标重复判定。
            Entity root = resolveDeploymentRoot(candidate);
            if (root == null || !isDeploymentTriggerRoot(root, deployment)) {
                continue;
            }
            if (!root.getBoundingBox().intersects(box)) {
                continue;
            }
            double distance = root.getBoundingBox().distanceToSqr(pos);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = root;
            }
        }
        return nearest;
    }

    /** 实体查询候选过滤：只保留存活、非本弹且根节点符合触发目标类型的实体。 */
    private boolean isDeploymentTriggerCandidate(@Nullable Entity entity, RVP_DeploymentData deployment) {
        if (entity == null || entity == this || !entity.isAlive() || entity.isSpectator()) {
            return false;
        }
        Entity root = resolveDeploymentRoot(entity);
        return root != null && isDeploymentTriggerRoot(root, deployment);
    }

    /** 碰撞根是否可作为接近触发目标：按 trigger_targets 分类，并应用己方免疫与宿主排除。 */
    private boolean isDeploymentTriggerRoot(Entity root, RVP_DeploymentData deployment) {
        if (root instanceof AbstractVehicle targetVehicle) {
            // vehicle：AbstractVehicle 碰撞根，已摧毁残骸不触发。
            if (!deployment.triggersVehicle() || !targetVehicle.isAlive() || targetVehicle.isDestroyed()) {
                return false;
            }
        } else if (root instanceof LivingEntity living) {
            // living：LivingEntity（不含载具，载具已在上一分支）。
            if (!deployment.triggersLiving() || !living.isAlive()) {
                return false;
            }
        } else {
            return false;
        }
        if (deployment.isOwnerImmune() && isOwnerRelatedForTrigger(root)) {
            return false;
        }
        // 宿主载具不能作为接近触发目标：自身压不炸自己车上的地雷；爆炸结算仍正常伤害宿主。
        if (hostVehicleUuid != null && hostVehicleUuid.equals(root.getUUID())) {
            return false;
        }
        return true;
    }

    /** owner_immune=true 时忽略 owner 本身、owner 所在载具与发射来源载具。 */
    private boolean isOwnerRelatedForTrigger(Entity root) {
        Entity owner = getOwner();
        if (owner == null) {
            return false;
        }
        if (root == owner || root == resolveDeploymentRoot(owner)) {
            return true;
        }
        Entity ownerMount = owner.getVehicle();
        if (ownerMount != null && root == resolveDeploymentRoot(ownerMount)) {
            return true;
        }
        return root == vehicle || root == shooterVehicle;
    }

    /** 与应用到弹体碰撞目标的碰撞根口径一致：沿 PartEntity 父链上溯（最多 8 层）。 */
    @Nullable
    private static Entity resolveDeploymentRoot(@Nullable Entity entity) {
        Entity current = entity;
        int guard = 0;
        while (current instanceof PartEntity<?> partEntity && guard++ < 8) {
            current = partEntity.getParent();
        }
        return current;
    }

    /** 接近触发后的原生起爆链：先自定义落点效果与爆炸，再移除弹体；爆炸不排除宿主或其他实体。 */
    private void detonateDeployedByProximity(@Nullable Entity trigger) {
        Vec3 pos = position();
        RVP_ProjectileLifecycleDebug.noteEvent(this, RVP_ProjectileLifecycleDebug.Event.FUSE,
                () -> "type=DEPLOY_PROXIMITY position=" + RVP_ProjectileLifecycleDebug.formatVec(pos)
                        + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(trigger)
                        + " exclude=null");
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            // 无配置时与基类一致：按默认爆炸路径结算后移除。
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            discard();
            return;
        }
        RVP_DetonateData detonate = config.getDetonateData();
        // 与基类 detonateFuseAt 相同的自定义效果/爆炸顺序；本链未对目标先结算直击或近炸直伤，
        // 故不排除目标或宿主（与 rvp$detonateExternally 口径一致），避免破坏防重复伤害规则。
        if (detonate.isEffectsBeforeExplosion()) {
            applyDetonateAt(pos, null, false);
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
        } else {
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            applyDetonateAt(pos, null, false);
        }
        discard();
    }

    /**
     * 外部遥控起爆：仅服务端生效，飞行态与已部署态均可用。与 APS 拦截链同序（自定义落点效果 + 爆炸 + 移除），
     * 但不触发 on_aps_intercept 子母弹释放。
     *
     * @param cause 触发来源（如战术道具持有者），仅保留给调用方语义；爆炸归属仍沿用弹体 owner/发射载具
     * @return 成功起爆并移除返回 true；客户端或实体已死亡返回 false
     */
    public boolean rvp$detonateExternally(@Nullable Entity cause) {
        if (level().isClientSide() || !isAlive()) {
            return false;
        }
        Vec3 pos = position();
        // 调用基类武器配置解析：服务端优先读取生成期缓存的配置，缺失时按武器 ID 回查索引。
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            discard();
            return true;
        }
        RVP_DetonateData detonate = config.getDetonateData();
        if (detonate.isEffectsBeforeExplosion()) {
            applyDetonateAt(pos, null, false);
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
        } else {
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            applyDetonateAt(pos, null, false);
        }
        discard();
        return true;
    }

    /**
     * 按指定世界表面点附着到宿主载具并进入已部署待发态：仅服务端生效，要求弹体存活且尚未部署。
     * 不对载具 OBB 做裁剪，{@code stopPosition} 原样作为停靠点；不触发 APS、拦截、碰撞直伤或爆炸。
     * 后续宿主跟随、NBT 存读档、宿主排除触发、寿命与殉爆逻辑与 {@code tickHit} 吸附路径完全一致。
     *
     * @param host          附着宿主载具，非空；记录其 UUID 与按当前姿态换算的局部锚点
     * @param stopPosition  停靠世界坐标（格），原样设置到弹体位置
     * @param outwardNormal 命中表面朝外法线（无单位方向向量），保留给调用方语义；当前不影响停靠位置与朝向
     * @return 成功进入已部署态返回 true；客户端、宿主或停靠点为空、弹体已死亡或已部署返回 false
     */
    public boolean rvp$deployOnVehicle(AbstractVehicle host, Vec3 stopPosition, @Nullable Vec3 outwardNormal) {
        return rvp$deployOnVehicle(host, stopPosition, outwardNormal, null, null);
    }

    /**
     * 带可选部件/骨骼锚点的服务端附着入口：{@code anchorBoneName} 匹配宿主部件渲染骨名或结构模型骨名时，
     * 以该部件当前世界变换跟随（支持炮塔等活动部件）；{@code anchorOffset} 为骨局部偏移（格，饰品挂点语义）。
     * 骨名/偏移为空或解析不到锚点时回退现有整车局部锚点逻辑；所有失败分支均保留原三参行为。
     *
     * @param host           附着宿主载具，非空
     * @param stopPosition   兜底停靠世界坐标（格），无部件锚点时原样设置到弹体位置
     * @param outwardNormal  命中表面朝外法线（无单位方向向量），保留给调用方语义；当前不影响停靠位置与朝向
     * @param anchorBoneName 可选锚点骨名：优先匹配未分离部件 getRenderBoneName()，否则尝试结构模型骨名
     * @param anchorOffset   可选骨局部偏移（格）；与 anchorBoneName 同时提供才启用部件锚点
     * @return 成功进入已部署态返回 true；客户端、宿主或停靠点为空、弹体已死亡或已部署返回 false
     */
    public boolean rvp$deployOnVehicle(AbstractVehicle host, Vec3 stopPosition, @Nullable Vec3 outwardNormal,
                                       @Nullable String anchorBoneName, @Nullable Vec3 anchorOffset) {
        if (level().isClientSide() || host == null || stopPosition == null || !isAlive() || rvp$isDeployed()) {
            return false;
        }
        if (anchorBoneName != null && !anchorBoneName.isBlank() && anchorOffset != null) {
            // 调用部件/结构骨锚点解析：匹配失败时继续走下方整车局部锚点兜底。
            RVP_DeployAnchorResolver.PartAnchor anchor = RVP_DeployAnchorResolver.resolve(host, anchorBoneName);
            if (anchor != null) {
                VehicleCubeGroup group = RVP_DeployAnchorResolver.resolveGroup(
                        host, anchor.partIndex(), anchor.partId(), anchor.structureBone());
                if (group != null) {
                    // 调用骨锚点世界换算：用部件当前 tick 变换得到停靠点，再走统一进入已部署态入口。
                    Vec3 anchored = RVP_DeployAnchorResolver.worldPosition(host, group, anchorOffset);
                    enterDeployed(host, anchored);
                    hostAnchorPartIndex = anchor.partIndex();
                    hostAnchorPartId = anchor.partId();
                    hostAnchorStructureBone = anchor.structureBone();
                    hostAnchorLocalOffset = anchorOffset;
                    return true;
                }
            }
        }
        // 调用已部署态统一入口：无骨锚点或解析失败时保持旧整车局部锚点行为。
        enterDeployed(host, stopPosition);
        return true;
    }

    /**
     * 命中检测拦截：部署配置启用且尚未部署时，先沿本 Tick 位移段预扫载具（含 PartEntity）；
     * 命中载具且 stick_to_vehicle=true 则附着宿主并返回，否则沿用基类碰撞链。
     */
    @Override
    protected void tickHit() {
        if (rvp$isDeployed()) {
            return;
        }
        RVP_DeploymentData deployment = deploymentData();
        if (deployment != null && deployment.isStickToVehicle()) {
            VehicleImpact impact = findStickVehicleOnSegment(collisionSegmentStart(), collisionSegmentEnd());
            if (impact != null) {
                // 吸附载具：附着宿主并跟随移动，不起爆也不结算直击伤害。
                enterDeployed(impact.vehicle(), impact.position());
                return;
            }
        }
        super.tickHit();
    }

    /** 本 Tick 位移段上最近的载具命中（OBB 命中点）。 */
    private record VehicleImpact(AbstractVehicle vehicle, Vec3 position) {}

    /** 沿位移段预扫载具（含 PartEntity，解析为碰撞根）并返回最近命中；使用与基类相同的载具 OBB 裁剪口径。 */
    @Nullable
    private VehicleImpact findStickVehicleOnSegment(Vec3 start, Vec3 end) {
        Vec3 step = end.subtract(start);
        if (step.lengthSqr() < 1.0E-12D) {
            return null;
        }
        AABB queryBox = getBoundingBox().expandTowards(step).inflate(1.0D);
        Predicate<Entity> filter = entity -> entity instanceof AbstractVehicle || entity instanceof PartEntity<?>;
        // 调用原版实体查询与项目载具索引补筛，收集位移段附近的载具与分件候选。
        List<Entity> candidates = new ArrayList<>(level().getEntities(this, queryBox, filter));
        candidates = RVP_ServerVehicleIndex.mergeWithVehicleIndex(level(), queryBox, candidates,
                entity -> entity instanceof AbstractVehicle);
        Set<Integer> examined = new HashSet<>();
        VehicleImpact closest = null;
        double closestDistance = Double.MAX_VALUE;
        for (Entity candidate : candidates) {
            Entity root = resolveDeploymentRoot(candidate);
            if (!(root instanceof AbstractVehicle targetVehicle) || !examined.add(targetVehicle.getId())) {
                continue;
            }
            if (!targetVehicle.isAlive() || targetVehicle.isDestroyed() || targetVehicle.isSpectator()) {
                continue;
            }
            // 调用基类可伤害目标判定：排除发射者/发射载具等与基类碰撞链一致的实体。
            if (targetVehicle == getOwner() || !canDamageEntity(targetVehicle)) {
                continue;
            }
            // 调用项目纯物理碰撞助手：对载具 OBB（排除纯物理体积）做线段裁剪得到命中点。
            var obbHit = RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHit(targetVehicle, start, end);
            if (obbHit == null) {
                continue;
            }
            double distance = start.distanceToSqr(obbHit.position());
            if (distance < closestDistance) {
                closestDistance = distance;
                closest = new VehicleImpact(targetVehicle, obbHit.position());
            }
        }
        return closest;
    }

    /** 方块命中：stick_to_block=true 时沿命中面法线外移约 0.05 格停住进入已部署态，否则沿用基类起爆链。 */
    @Override
    protected boolean handleBlockImpact(BlockHitResult firstHit) {
        RVP_DeploymentData deployment = deploymentData();
        if (!rvp$isDeployed() && deployment != null && deployment.isStickToBlock()
                && firstHit.getType() != HitResult.Type.MISS) {
            lastBlockHit = firstHit;
            // 调用方块命中面法线：沿法线外移避免弹体中心压在方块表面。
            Vec3 normal = Vec3.atLowerCornerOf(firstHit.getDirection().getNormal());
            enterDeployed(null, firstHit.getLocation().add(normal.scale(STICK_SURFACE_OFFSET)));
            return true;
        }
        return super.handleBlockImpact(firstHit);
    }

    /** 部署中途发生的同一 Tick 剩余飞行步骤：已部署时不再推进运动。 */
    @Override
    protected void tickMotion() {
        if (rvp$isDeployed()) {
            return;
        }
        // 仅简化弹道且未配置 gravity 时补默认重力；推进模式在 tickPropulsionMotion 内处理，避免重复叠加 G
        if (rvpData != null && !rvpData.usesPropulsion() && rvpData.getGravity() == 0f) {
            setDeltaMovement(getDeltaMovement().add(0, -PhysicsEngine.G, 0));
        }
        super.tickMotion();
    }

    /** 已部署时跳过自毁距离结算，保持待发态。 */
    @Override
    protected boolean tickSelfDestruct() {
        return !rvp$isDeployed() && super.tickSelfDestruct();
    }

    /** 已部署时跳过基类近炸引信，待发态不参与近炸自爆。 */
    @Override
    protected void tickProximityFuse() {
        if (!rvp$isDeployed()) {
            super.tickProximityFuse();
        }
    }

    /** 已部署时跳过基类攻顶引信。 */
    @Override
    protected void tickTopAttackFuse() {
        if (!rvp$isDeployed()) {
            super.tickTopAttackFuse();
        }
    }

    /** 已部署时跳过基类可编程空爆。 */
    @Override
    protected void tickProgrammableAirburst() {
        if (!rvp$isDeployed()) {
            super.tickProgrammableAirburst();
        }
    }

    /** 已部署时跳过基类跳弹引信。 */
    @Override
    protected boolean tickBounceFuse() {
        return !rvp$isDeployed() && super.tickBounceFuse();
    }

    /** 已部署时不再广播飞行尾迹粒子。 */
    @Override
    protected void broadcastTrailParticles() {
        if (!rvp$isDeployed()) {
            super.broadcastTrailParticles();
        }
    }

    /** 客户端停止飞行哨音与来袭音（已部署或落地时）；服务端不调用。 */
    @OnlyIn(Dist.CLIENT)
    private void stopFlightSounds() {
        if (soundWhistle != null) {
            soundWhistle.stop();
        }
        if (soundIncoming != null) {
            soundIncoming.stop();
        }
    }

    /**
     * 客户端位置/姿态插值：接管 {@code AmmoEntity#lerpTo} 的 1 步瞬移语义。
     *
     * <p>不调用 {@code super.lerpTo}，避免基类私有 lerp 状态被同时激活；
     * 服务端不会收到此调用，保留原路径以防未来调用方误用。</p>
     *
     * <p>目标点按最近两次位置包的位移估计做 {@link #CLIENT_PREDICT_TICKS} 刻前瞻，
     * 抵消指数平滑的稳态滞后；传送包/断流/异常速度不做前瞻。</p>
     */
    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int steps, boolean teleport) {
        if (!level().isClientSide()) {
            super.lerpTo(x, y, z, yRot, xRot, steps, teleport);
            return;
        }
        if (rvp$isDeployed()) {
            // 已部署/贴附态：关闭速度前瞻并清空采样，目标直接用服务端包位置，
            // 与宿主载具原版 Entity.lerpTo 的 3 步平滑对齐，避免相对车身前漂与抖动。
            clientHasSample = false;
            clientSampleX = 0.0D;
            clientSampleY = 0.0D;
            clientSampleZ = 0.0D;
            clientSampleTick = 0L;
            clientPredictX = 0.0D;
            clientPredictY = 0.0D;
            clientPredictZ = 0.0D;
            this.clientLerpX = x;
            this.clientLerpY = y;
            this.clientLerpZ = z;
            this.clientLerpYRot = yRot;
            this.clientLerpXRot = xRot;
            this.clientLerpSteps = CLIENT_LERP_STEPS;
            return;
        }
        updateClientPredict(x, y, z, teleport);
        this.clientLerpX = x + clientPredictX * CLIENT_PREDICT_TICKS;
        this.clientLerpY = y + clientPredictY * CLIENT_PREDICT_TICKS;
        this.clientLerpZ = z + clientPredictZ * CLIENT_PREDICT_TICKS;
        this.clientLerpYRot = yRot;
        this.clientLerpXRot = xRot;
        this.clientLerpSteps = CLIENT_LERP_STEPS;
    }

    /** 用相邻位置包的时间差估计每刻位移；同一客户端刻内的多个包共用同一样本基线。 */
    private void updateClientPredict(double x, double y, double z, boolean teleport) {
        long now = level().getGameTime();
        if (teleport) {
            clientHasSample = false;
            clientPredictX = 0.0D;
            clientPredictY = 0.0D;
            clientPredictZ = 0.0D;
        } else if (clientHasSample) {
            long elapsed = now - clientSampleTick;
            if (elapsed >= 1L && elapsed <= MAX_SAMPLE_INTERVAL_TICKS) {
                clientPredictX = (x - clientSampleX) / elapsed;
                clientPredictY = (y - clientSampleY) / elapsed;
                clientPredictZ = (z - clientSampleZ) / elapsed;
                clientSampleX = x;
                clientSampleY = y;
                clientSampleZ = z;
                clientSampleTick = now;
            } else if (elapsed > MAX_SAMPLE_INTERVAL_TICKS) {
                clientPredictX = 0.0D;
                clientPredictY = 0.0D;
                clientPredictZ = 0.0D;
                clientSampleX = x;
                clientSampleY = y;
                clientSampleZ = z;
                clientSampleTick = now;
            }
        } else {
            clientHasSample = true;
            clientSampleX = x;
            clientSampleY = y;
            clientSampleZ = z;
            clientSampleTick = now;
        }
        double speedSq = clientPredictX * clientPredictX
                + clientPredictY * clientPredictY
                + clientPredictZ * clientPredictZ;
        if (speedSq > MAX_PREDICT_SPEED * MAX_PREDICT_SPEED) {
            clientPredictX = 0.0D;
            clientPredictY = 0.0D;
            clientPredictZ = 0.0D;
        }
    }

    private void tickClientLerp() {
        if (clientLerpSteps <= 0) {
            return;
        }
        double nextX = getX() + (clientLerpX - getX()) / clientLerpSteps;
        double nextY = getY() + (clientLerpY - getY()) / clientLerpSteps;
        double nextZ = getZ() + (clientLerpZ - getZ()) / clientLerpSteps;
        float nextYRot = getYRot() + (float) Mth.wrapDegrees(clientLerpYRot - getYRot()) / clientLerpSteps;
        float nextXRot = getXRot() + (clientLerpXRot - getXRot()) / clientLerpSteps;
        --clientLerpSteps;
        setPos(nextX, nextY, nextZ);
        setRot(nextYRot, nextXRot);
    }

    /**
     * 炸弹飞行音效（移植自本体 {@code AerialBombEntity#tickSound}，两个声部）：
     * <ul>
     *   <li>{@code bomb_whistle}——本地玩家 32 格内播放一次划破空气的哨音（渐入渐出各 50 tick），
     *       无附加条件，投弹者与旁观者都听得见。</li>
     *   <li>{@code bombs_incoming}——8 格内<b>且玩家不在载具上</b>时播放一次临近命中的来袭轰鸣，
     *       条件与本体一致：只作用于地面上将被命中的<b>徒步目标</b>，投弹者自己在座舱里不会响。</li>
     * </ul>
     * 落地时全部停止；弹药被移除时由 {@code VehicleSound#updateRelativePos} 自行停止。
     * 与本体一致每个声部只播放一次（字段非空后不再重放），避免多枚炸弹并发时反复触发。
     */
    @OnlyIn(Dist.CLIENT)
    public void tickSound() {
        if (onGround()) {
            stopFlightSounds();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null) {
            return;
        }
        double distance = player.distanceTo(this);
        // 来袭轰鸣：仅步兵（不在载具上）——投弹者自身不响
        if (soundIncoming == null && distance < 8 && !(player.getVehicle() instanceof AbstractVehicle)) {
            soundIncoming = new VehicleSound(RVP_Sounds.BOMBS_INCOMING.get(), 1f, 2f, 1f, false, 50, true, true, this.getId());
            soundIncoming.play();
        }
        // 划破空气哨音：任何人 32 格内都听得到
        if (soundWhistle == null && distance < 32) {
            soundWhistle = new VehicleSound(RVP_Sounds.BOMB_WHISTLE.get(), 1f, 2f, 1f, false, 50, true, true, this.getId());
            soundWhistle.play();
        }
    }
}
