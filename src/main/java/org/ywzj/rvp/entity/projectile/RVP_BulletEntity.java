package org.ywzj.rvp.entity.projectile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PlayMessages;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.debug.RVP_ProjectileLifecycleDebug;
import org.ywzj.vehicle.util.BulletHitResult;
import org.ywzj.rvp.weapon.data.RVP_EffectsData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.physics.RVP_UnguidedBallisticMath;
import org.ywzj.rvp.util.RVP_ChunkPathLoadManager;
import org.ywzj.rvp.util.RVP_ChunkPathLoader;
/**
 * Machinegun / cannon pellet. Both sides integrate motion; server runs {@link RVP_BaseBullet#tickHit()} before
 * movement. Clients with bounce predict block ricochet locally (no extra network packet).
 */
public class RVP_BulletEntity extends RVP_BaseBullet {

    private static final int LERP_SUPPRESS_TICKS_AFTER_BOUNCE = 3;
    /** 单刻最多追上半个预测步长，避免镜内曳光因收敛位置校正向后退。 */
    private static final double MAX_VISUAL_CORRECTION_STEP_FRACTION = 0.5;

    private Vec3 startPos = Vec3.ZERO;
    /** Suppress {@link org.ywzj.vehicle.entity.weapon.AmmoEntity} position lerp briefly after a bounce. */
    private int lerpSuppressTicks;
    /** 客户端已收到位置包，下一刻本体会在继续积分前消费它。 */
    private boolean clientPositionSyncPending;
    private Vec3 previousClientRenderCorrection = Vec3.ZERO;
    private Vec3 clientRenderCorrection = Vec3.ZERO;
    private int clientRenderCorrectionTicks;
    /** Position at tick start (after {@link #tick()} housekeeping), before hit-test / motion integration. */
    private Vec3 tickSegmentStart = Vec3.ZERO;
    /** 弹体物理口径（effects_data.caliber），供本体弹孔等物理/命中逻辑使用。 */
    private float caliber = 7.62f;
    /** 曳光/弹体视觉口径（effects_data.tracer_caliber），供客户端曳光宽度渲染使用。 */
    private float tracerCaliber = 7.62f;
    private float tracerR = 1f;
    private float tracerG = 0.85f;
    private float tracerB = 0.2f;
    /** 机枪曳光长度倍率（effects_data.tracer_length_scale），默认 1f = 现状；随生成包同步供客户端渲染。 */
    private float tracerLengthScale = 1f;

    public RVP_BulletEntity(EntityType<? extends Projectile> type, Level level) {
        super(type, level);
    }

    public RVP_BulletEntity(EntityType<? extends Projectile> type, Level level, ResourceLocation weaponId) {
        super(type, level, weaponId);
    }

    public RVP_BulletEntity(PlayMessages.SpawnEntity msg, Level level) {
        super(RVP_Entities.RVP_BULLET.get(), level);
    }

    /** 普通机枪 Bullet 保持既有行为；仅明确标记的远程炮火弹申请动态路径。 */
    @Override
    protected boolean shouldKeepDynamicChunkPathLoaded() {
        return isRemoteChunkPathEnabled();
    }

    @Override
    public void initFromWeapon(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                               org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle,
                               LivingEntity shooter, Vec3 spawnPos, AimRot aim, Vec3 initialMotion) {
        super.initFromWeapon(data, kind, vehicle, shooter, spawnPos, aim, initialMotion);
        // keepChunkLoaded 保持基类 RVP_BaseBullet 构造器的 false。
        this.startPos = spawnPos;
        RVP_EffectsData effects = data.getEffectsData();
        this.caliber = effects.getCaliber();
        this.tracerCaliber = effects.getTracerCaliber();
        this.tracerR = effects.getTracerR();
        this.tracerG = effects.getTracerG();
        this.tracerB = effects.getTracerB();
        this.tracerLengthScale = effects.getTracerLengthScale();
    }

    @Override
    protected Vec3 collisionSegmentOrigin() {
        return tickSegmentStart;
    }

    /** Entry from {@link RVP_BaseBullet#tick()}. */
    public void tickBullet() {
        tickSegmentStart = position();
        if (level().isClientSide()) {
            // 本体已在当前刻应用位置包。绘制时逐刻追上新位置，避免把校正量一次性画进曳光。
            updateClientRenderCorrection();
            if (bounceLeft > 0) {
                performAmmoEntityTickHit(tickSegmentStart, tickSegmentStart.add(getDeltaMovement()));
            } else {
                resetRicochetDisplacement();
            }
            // 调用本项目客户端桥：机枪类若启用纯粒子模式，同样按实体 Tick 生成主体与尾迹。
            RVP_ClientActionsAccess.tickParticleProjectile(this);
            // 客户端本地补渲轨迹粒子（force=true 绕过原版 32 格粒子裁剪，见基类注释）
            spawnClientLocalTrailParticles();
        } else if (!tickBulletServerPreMotion()) {
            return;
        }
        tickBulletMotionAndFacing();
        if (!level().isClientSide() && isAlive()) {
            tickBulletServerPostMotion();
        }
    }

    /**
     * Client-side bounce before motion (entity then block, same order as {@link #tickHit()}).
     */
    @Override
    protected Vec3 predictCollisionSegment(Vec3 start, Vec3 end, boolean reflected) {
        Vec3 motion = end.subtract(start);
        if (motion.lengthSqr() <= 1.0E-6) {
            return null;
        }
        BulletHitResult entityResult = findEntityOnPathForSegment(start, end, motion);
        // 发射安全期内服务端不结算方块碰撞，客户端预测必须保持一致，避免视觉提前反弹。
        boolean blockSafe = isBlockCollisionSafetyActive();
        BlockHitResult block = reflected && !blockSafe ? clipBlockSegment(start, end) : null;
        boolean blockFirst = block != null && block.getType() != HitResult.Type.MISS && entityResult != null
                && start.distanceToSqr(block.getLocation()) < start.distanceToSqr(entityResult.getLocation());
        if (!blockFirst && entityResult != null
                && entityResult.getEntity() != vehicle
                && (vehicle == null || !vehicle.getPassengers().contains(entityResult.getEntity()))) {
            if (!isObbTopImpactIgnoringIncidence(entityResult)
                    && tryBounceFromEntityHit(entityResult, ywzj_rvp$impactAngleCapFor(entityResult.getEntity()))) {
                applyBounceVisualState(position(), getDeltaMovement(), getYRot(), getXRot(), bounceLeft);
            }
            return entityResult.getLocation();
        }
        if (blockSafe) {
            return null;
        }
        if (block == null) block = clipBlockSegment(start, end);
        if (block.getType() == HitResult.Type.MISS) {
            return null;
        }
        if (tryBounceFromBlockHit(block)) {
            applyBounceVisualState(position(), getDeltaMovement(), getYRot(), getXRot(), bounceLeft);
        }
        return block.getLocation();
    }

    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int steps, boolean teleport) {
        if (level().isClientSide()) {
            if (lerpSuppressTicks > 0) {
                lerpSuppressTicks--;
                setPos(x, y, z);
                setRot(yRot, xRot);
                yRotO = yRot;
                xRotO = xRot;
                return;
            }
            // 高速炮弹的普通位置更新也可能用传送包，仍按同一时间线消化这次校正。
            clientPositionSyncPending = true;
        }
        super.lerpTo(x, y, z, yRot, xRot, steps, teleport);
    }

    private void updateClientRenderCorrection() {
        previousClientRenderCorrection = clientRenderCorrection;
        if (clientPositionSyncPending) {
            // 与 LevelRenderer 共用上一刻位置。此时只消费了位置包，尚未积分本刻飞行。
            clientRenderCorrection = clientRenderCorrection.add(xOld - getX(), yOld - getY(), zOld - getZ());
            clientRenderCorrectionTicks = Math.max(1, getType().updateInterval());
            clientPositionSyncPending = false;
        }
        if (clientRenderCorrectionTicks > 0) {
            // 调用有步长上限的校正计算，较大的位置差可以延长收敛时间。
            double fraction = renderCorrectionStepFraction(clientRenderCorrection.length(),
                    getDeltaMovement().length(), clientRenderCorrectionTicks);
            clientRenderCorrection = clientRenderCorrection.scale(1.0 - fraction);
            clientRenderCorrectionTicks = fraction >= 1.0 ? 0 : Math.max(1, clientRenderCorrectionTicks - 1);
        }
    }

    static double renderCorrectionStepFraction(double correctionDistance, double speed, int ticksRemaining) {
        double scheduledFraction = 1.0 / ticksRemaining;
        if (correctionDistance <= 1.0E-6 || speed <= 1.0E-6) {
            return scheduledFraction;
        }
        return Math.min(scheduledFraction, speed * MAX_VISUAL_CORRECTION_STEP_FRACTION / correctionDistance);
    }

    /** 模型和曳光使用同一帧的网络位置过渡，保留实体位置供运动与碰撞读取。 */
    public Vec3 getClientRenderCorrection(float partialTick) {
        return previousClientRenderCorrection.lerp(clientRenderCorrection, partialTick);
    }

    /** Snap client state after a locally predicted bounce. */
    public void applyBounceVisualState(Vec3 pos, Vec3 velocity, float yRot, float xRot, int bouncesLeft) {
        setPos(pos);
        setDeltaMovement(velocity);
        setYRot(yRot);
        setXRot(xRot);
        yRotO = yRot;
        xRotO = xRot;
        bounceLeft = bouncesLeft;
        lerpSuppressTicks = LERP_SUPPRESS_TICKS_AFTER_BOUNCE;
        // 权威或本地预测的反弹应沿新射段绘制，不能带着上一射段的视觉偏移。
        previousClientRenderCorrection = Vec3.ZERO;
        clientRenderCorrection = Vec3.ZERO;
        clientRenderCorrectionTicks = 0;
        clientPositionSyncPending = false;
    }

    private boolean tickBulletServerPreMotion() {
        if (resolveWeaponConfig() == null) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.CONFIG_MISSING,
                    () -> "action=discard path=machinegun");
            discard();
            return false;
        }
        if (shouldKeepDynamicChunkPathLoaded()) {
            if (tickChunkWaitGate()) return false;
            // 调用本项目动态路径加载器，远程炮火 Bullet 在推进引信和飞行时钟前等待路径就绪。
            RVP_ChunkPathLoader.PathLoadResult path = requestDynamicChunkPath(
                    RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
            if (!path.currentTickPathReady()) {
                enterChunkWait(path, false);
                return false;
            }
        }
        updateCount++;
        if (tickDelayFuse()) {
            return false;
        }
        if (!checkShooterValid()) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.SHOOTER_INVALID,
                    () -> "owner=" + RVP_ProjectileLifecycleDebug.formatEntity(getOwner())
                            + " shooterVehicle=" + RVP_ProjectileLifecycleDebug.formatEntity(shooterVehicle)
                            + " action=discard path=machinegun");
            discard();
            return false;
        }
        tickSubmunition();
        tickGuidance();
        // 普通机枪/机炮弹不申请动态路径，仍须在碰撞、近地引信前检查飞行段。
        if (flightStepRejected()) return false;
        // 调用本项目近地引信扫掠：机炮弹同样必须在本 Tick 碰撞检测前于配置高度起爆。
        if (tickGroundProximityFuse()) {
            return false;
        }
        // Hit test before motion (same as {@link org.ywzj.vehicle.entity.weapon.BulletEntity#tick()}).
        tickHit();
        return isAlive();
    }

    private void tickBulletServerPostMotion() {
        // 跳弹或穿透可能改变最终位置，刷新路径前确认当前位置仍然允许。
        if (enforceFlightArea(position(), position())) return;
        if (shouldKeepDynamicChunkPathLoaded()) {
            // 调用本项目动态路径加载器，为远程炮弹下一 Tick 的连续路径提前申请租约。
            requestDynamicChunkPath(RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
            RVP_ChunkPathLoadManager.recordPostMoveObservation(this);
        }
        tickProgrammableAirburst();
        tickProximityFuse();
        if (tickBounceFuse()) {
            return;
        }
        // [RVP] 自毁距离（2026-09-29 用户定版：机枪/机炮默认 1024 米）：越界即消失/爆炸
        if (tickSelfDestruct()) {
            return;
        }
        broadcastTrailParticles();
        life--;
        if (life < 0) {
            boolean detonate = rvpData.getFuseData().isDetonateOnLifeEnd();
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.LIFE_END,
                    () -> "detonate=" + detonate + " path=machinegun position="
                            + RVP_ProjectileLifecycleDebug.formatVec(position()));
            if (detonate) {
                explodeAndDiscard(position());
            } else {
                discard();
            }
        }
    }

    /**
     * Copied from {@link org.ywzj.vehicle.entity.weapon.BulletEntity#tick()} (motion / facing / life).
     */
    private void tickBulletMotionAndFacing() {
        Vec3 movement = getDeltaMovement();
        double x = movement.x;
        double y = movement.y;
        double z = movement.z;
        double distance = movement.horizontalDistance();
        setYRot((float) Math.toDegrees(Mth.atan2(x, z)));
        setXRot((float) Math.toDegrees(Mth.atan2(y, distance)));
        if (xRotO == 0.0F && yRotO == 0.0F) {
            yRotO = getYRot();
            xRotO = getXRot();
        }
        setXRot(lerpRotation(xRotO, getXRot()));
        setYRot(lerpRotation(yRotO, getYRot()));

        // 调用本项目共享无制导炮弹步进；位置与速度更新顺序保持本体 Bullet 语义。
        RVP_UnguidedBallisticMath.Step step = RVP_UnguidedBallisticMath.stepCannon(
                position(), movement, cannonFriction, cannonGravity);
        Vec3 displacement = motionDisplacement(movement);
        double nextPosX = getX() + displacement.x;
        double nextPosY = getY() + displacement.y;
        double nextPosZ = getZ() + displacement.z;
        // 调用服务端实体 Tick 就绪查询，在移动前确认目标区块不仅已加载且允许实体 Tick；
        // 普通机枪 Bullet 不强加载区块；远程炮火路径已在前置门确认就绪，仍用同一检查兜底。
        if (level() instanceof ServerLevel serverLevel
                && !serverLevel.isPositionEntityTicking(BlockPos.containing(nextPosX, nextPosY, nextPosZ))) {
            discard();
            return;
        }
        setPos(nextPosX, nextPosY, nextPosZ);
        flightDistance += displacement.length();

        float friction = cannonFriction;
        float gravity = cannonGravity;
        if (isInWater()) {
            for (int i = 0; i < 4; i++) {
                level().addParticle(ParticleTypes.BUBBLE,
                        nextPosX - x * 0.25F, nextPosY - y * 0.25F, nextPosZ - z * 0.25F, x, y, z);
            }
            friction = 0.4F;
            gravity *= 0.6F;
        }
        if (friction == cannonFriction && gravity == cannonGravity) {
            setDeltaMovement(step.velocity());
        } else {
            setDeltaMovement(getDeltaMovement().scale(1 - friction).add(0, -gravity, 0));
        }
        // 调用本项目弹体速率状态入口，使机枪弹当前基准跟随本 Tick 阻力与重力结果。
        updateFlightSpeedState(getDeltaMovement());
        if (level().isClientSide() && tickCount >= life - 1) {
            discard();
        }
    }

    public Vec3 getStartPos() {
        return startPos;
    }

    @Override
    public float getCaliber() {
        return caliber;
    }

    /** 返回曳光/弹体视觉口径，供客户端 RVP 弹体渲染计算宽度。 */
    public float getTracerCaliber() {
        return tracerCaliber;
    }

    public float getTracerR() {
        return tracerR;
    }

    public float getTracerG() {
        return tracerG;
    }

    public float getTracerB() {
        return tracerB;
    }

    public float getTracerLengthScale() {
        return tracerLengthScale;
    }

    @Override
    public void writeSpawnData(FriendlyByteBuf buffer) {
        super.writeSpawnData(buffer);
        buffer.writeFloat(cannonFriction);
        buffer.writeFloat(cannonGravity);
        buffer.writeInt(life);
        buffer.writeFloat(caliber);
        buffer.writeFloat(tracerR);
        buffer.writeFloat(tracerG);
        buffer.writeFloat(tracerB);
        buffer.writeVarInt(bounceLeft);
        buffer.writeFloat(bounceStrength);
        buffer.writeFloat(bounceIncidenceAngleMin);
        buffer.writeBoolean(bounceOnVehicle);
        buffer.writeFloat(tracerLengthScale);
        buffer.writeFloat(tracerCaliber);
        // 同步发射时的载具，客户端预测跳弹时才能与服务端一样排除本车受击盒。
        var launchVehicle = getShooterVehicle();
        buffer.writeVarInt(launchVehicle == null ? 0 : launchVehicle.getId());
    }

    @Override
    public void readSpawnData(FriendlyByteBuf buffer) {
        super.readSpawnData(buffer);
        cannonFriction = buffer.readFloat();
        cannonGravity = buffer.readFloat();
        life = buffer.readInt();
        caliber = buffer.readFloat();
        tracerR = buffer.readFloat();
        tracerG = buffer.readFloat();
        tracerB = buffer.readFloat();
        bounceLeft = buffer.readVarInt();
        bounceStrength = buffer.readFloat();
        bounceIncidenceAngleMin = buffer.readFloat();
        bounceOnVehicle = buffer.readBoolean();
        tracerLengthScale = buffer.readFloat();
        tracerCaliber = buffer.readFloat();
        // 字段位于炮弹生成数据末尾，接收旧包时先检查剩余字节。
        if (buffer.isReadable()) {
            restoreSpawnShooterVehicle(buffer.readVarInt());
        }
        startPos = position();
        applyCannonFacingFromVelocity(getDeltaMovement(), false);
        yRotO = getYRot();
        xRotO = getXRot();
    }
}
