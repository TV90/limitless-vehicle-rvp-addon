package org.ywzj.rvp.countermeasure;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import net.minecraftforge.network.PlayMessages;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.vehicle.api.entity.TargetObstruction;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.particle.SmokeCloudOption;

/**
 * 干扰物实体（热焰弹 / 箔条共用）。
 *
 * <p>双端安全：服务端负责运动（出膛初速 + 阻力 + 重力）与 {@code lifetimeTick} 存活销毁；
 * 客户端仅按 spawn 数据渲染（{@link #getGlowColor()} / {@link #getHaloScale()} / 类型）。
 * 干扰物不参与碰撞、不可拾取、不触发近炸（近炸/命中忽略见 M4 的引信判定）。
 * 外观数据经 {@link SynchedEntityData} 随生成包同步，无需逐 tick 同步。</p>
 */
public class RVP_DecoyEntity extends Entity implements RVP_Decoy, TargetObstruction {

    private static final EntityDataAccessor<Integer> DATA_TYPE =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_LIFETIME =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_GLOW_COLOR =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_HALO_SCALE =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.FLOAT);
    /** 发射箔条或热焰弹的载具，供两端制导识别友方。 */
    private static final EntityDataAccessor<Integer> DATA_SOURCE_VEHICLE =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.INT);
    /** 发射时的 Minecraft 队伍，载具离开追踪范围或驾驶者下车后仍可识别。 */
    private static final EntityDataAccessor<String> DATA_SOURCE_TEAM =
            SynchedEntityData.defineId(RVP_DecoyEntity.class, EntityDataSerializers.STRING);

    /** 空气阻力系数（仅服务端运动用，无需同步）。 */
    private float drag;
    /** 下落加速度（仅服务端运动用，无需同步）。 */
    private float gravity;

    /** 服务端短期实体生成时的对局归属，独立存档为空，不向客户端下发阵营。 */
    @org.jetbrains.annotations.Nullable
    private RVP_IffIdentity sourceIdentity;

    /** 向当前对局的身份提供器返回原始归属，载具转手后不重新计算。 */
    @org.jetbrains.annotations.Nullable
    public RVP_IffIdentity getSourceIdentity() {
        return sourceIdentity;
    }

    public RVP_DecoyEntity(EntityType<?> type, Level level) {
        super(type, level);
        // 区块强载由每 tick EntityUtil.keepChunkLoaded 承担（对本实体保持当前+漂移方向区块加载）
    }

    /** 客户端生成工厂（spawn 数据经 SynchedEntityData 随包同步）。 */
    public RVP_DecoyEntity(PlayMessages.SpawnEntity spawn, Level level) {
        this(RVP_Entities.RVP_DECOY.get(), level);
    }

    /** 服务端生成后初始化（类型 / 存活 / 外观 / 运动参数）。 */
    public void initDecoy(RVP_EnumCountermeasureType type, RVP_CountermeasureDecoyData decoy) {
        this.drag = decoy.getDrag();
        this.gravity = decoy.getGravity();
        this.entityData.set(DATA_TYPE, type.ordinal());
        this.entityData.set(DATA_LIFETIME, decoy.getLifetimeTick());
        this.entityData.set(DATA_GLOW_COLOR, decoy.getGlowColor());
        this.entityData.set(DATA_HALO_SCALE, decoy.getHaloScale());
    }

    /** 实体进入世界前记录抛撒载具和队伍。 */
    public void setSourceVehicle(AbstractVehicle vehicle) {
        entityData.set(DATA_SOURCE_VEHICLE, vehicle.getId());
        // 保存生成时的服务端身份，避免车辆被接管后改变既有对象归属。
        sourceIdentity = RVP_IffApi.identityOf(vehicle);
        Team team = vehicle.getTeam();
        entityData.set(DATA_SOURCE_TEAM, team == null ? "" : team.getName());
    }

    /** 使用弹药原发射载具和发射者判定诱饵是否友方。 */
    public boolean isFriendlyTo(Projectile projectile) {
        // 双方均按创建时身份确认，独立环境继续检查来源载具和乘员。
        var relation = RVP_IffApi.managedRelation(projectile, this);
        if (relation != null) return relation.friendly();
        return isFriendlyTo(projectile.getOwner(), RVP_EcmIff.getProjectileLauncher(projectile));
    }

    /** 根据抛撒方阵营过滤诱饵，支持发射前尚未创建弹体的预检。 */
    public boolean isFriendlyTo(@Nullable Entity shooter, @Nullable AbstractVehicle launcher) {
        // 对局内未识别的来源不能由原版记分板补判为友军。
        var relation = RVP_IffApi.managedRelation(shooter != null ? shooter : launcher, this);
        if (relation != null) return relation.friendly();
        int sourceId = entityData.get(DATA_SOURCE_VEHICLE);
        if (sourceId < 0) {
            return false;
        }
        if (launcher != null && launcher.getId() == sourceId) {
            return true;
        }
        if (level().getEntity(sourceId) instanceof AbstractVehicle source
                && RVP_EcmIff.isFriendlyFireSource(source, launcher, shooter)) {
            return true;
        }
        String sourceTeamName = entityData.get(DATA_SOURCE_TEAM);
        if (sourceTeamName.isEmpty()) {
            return false;
        }
        Team sourceTeam = level().getScoreboard().getPlayerTeam(sourceTeamName);
        return RVP_EcmIff.areTeamsAllied(sourceTeam, launcher == null ? null : launcher.getTeam())
                || RVP_EcmIff.areTeamsAllied(sourceTeam, shooter == null ? null : shooter.getTeam());
    }

    @Override
    public @NotNull RVP_EnumCountermeasureType rvp$decoyType() {
        int ordinal = entityData.get(DATA_TYPE);
        RVP_EnumCountermeasureType[] values = RVP_EnumCountermeasureType.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : RVP_EnumCountermeasureType.FLARE;
    }

    public int getLifetimeTick() {
        return entityData.get(DATA_LIFETIME);
    }

    public int getGlowColor() {
        return entityData.get(DATA_GLOW_COLOR);
    }

    public float getHaloScale() {
        return entityData.get(DATA_HALO_SCALE);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            tickParticle();
            return;
        }
        // 区块强载：持续保持自身（及漂移方向）区块加载，避免飞出视距后区块卸载导致实体冻结不消失
        org.ywzj.vehicle.util.EntityUtil.keepChunkLoaded(this, this.position());
        // 存活期到期销毁
        if (tickCount >= getLifetimeTick()) {
            this.discard();
            return;
        }
        // 阻力：velocity *= (1 - drag)；重力：y -= gravity
        Vec3 v = getDeltaMovement().scale(Math.max(0.0, 1.0 - drag));
        v = v.subtract(0, gravity, 0);
        this.setDeltaMovement(v);
        this.setPos(position().add(v));
    }

    /** 客户端粒子：热焰弹 = 爆闪 + 后段浓烟；箔条 = 灰色细粒子云。 */
    private void tickParticle() {
        Vec3 pos = position();
        boolean optimized = org.ywzj.rvp.config.RVP_ClientConfig.isCountermeasureSmokeOptimized();
        float density = optimized
                ? RVP_ClientActionsAccess.countermeasureParticleDensity(pos.x, pos.y, pos.z)
                : 1.0F;
        if (rvp$decoyType() == RVP_EnumCountermeasureType.FLARE) {
            if (tickCount % 2 == 0 && (!optimized || RVP_CountermeasureParticleLod.roll(density, level().random))) {
                level().addParticle(ParticleTypes.FLASH, true, pos.x, pos.y, pos.z, 0, 0, 0);
            }
            // 热诱弹拖尾烟：改用车顶殉燃同一套静态贴图烟（textures/wreck_cookoff/particle/）。
            // 性能模式下前 40 tick 每 tick 一颗，之后每 2 tick 一颗，并按镜头距离降密；
            // 关闭性能模式时完整保留旧的 60 tick 后每 tick 两颗。
            int smokeCount;
            if (optimized) {
                smokeCount = tickCount < 40 ? 1 : (tickCount % 2 == 0 ? 1 : 0);
            } else {
                smokeCount = tickCount < 60 ? 1 : 2;
            }
            for (int i = 0; i < smokeCount; i++) {
                if (optimized && !RVP_CountermeasureParticleLod.roll(density, level().random)) {
                    continue;
                }
                // 调用本项目双端安全桥：公共实体类不直接引用 @OnlyIn(CLIENT) 的粒子类，服务端为 NOOP。
                RVP_ClientActionsAccess.addFlareTrailSmokeParticle(pos.x, pos.y, pos.z, 1.0F);
            }
        } else {
            // 箔条：性能模式隔 tick 生成并按距离降密，远处不再持续叠加烟云粒子。
            if (!optimized) {
                level().addParticle(new SmokeCloudOption(0.7F, 0.7F, 0.7F, 20, 0.3F, 0.0F), true,
                        pos.x, pos.y, pos.z, 0, 0, 0);
            } else if (tickCount % 2 == 0 && RVP_CountermeasureParticleLod.roll(density, level().random)) {
                level().addParticle(new SmokeCloudOption(0.7F, 0.7F, 0.7F, 20, 0.3F, 0.0F), true,
                        pos.x, pos.y, pos.z, 0, 0, 0);
            }
        }
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(DATA_TYPE, 0);
        entityData.define(DATA_LIFETIME, 160);
        entityData.define(DATA_GLOW_COLOR, 0xFFFFFF);
        entityData.define(DATA_HALO_SCALE, 1.0F);
        entityData.define(DATA_SOURCE_VEHICLE, -1);
        entityData.define(DATA_SOURCE_TEAM, "");
    }

    /**
     * 干扰物判定盒对齐本体 {@code DecoyFlareEntity} 的 16×16×16：
     * 本体 {@code Radar.detectTargets} 会跳过尺寸 &lt; 1 的实体，红外导引头射线也只按 AABB 求交。
     * 0.2 的小盒无法被本体导弹当作干扰物，故放大为纯判定盒（不可拾取、不参与碰撞）。
     */
    @Override
    protected AABB makeBoundingBox() {
        return AABB.ofSize(position(), 16.0, 16.0, 16.0);
    }

    @Override
    protected void addAdditionalSaveData(net.minecraft.nbt.CompoundTag tag) {
        // 干扰物为短期实体（noSave），无需持久化；保留空实现以满足 Entity 抽象要求
    }

    @Override
    protected void readAdditionalSaveData(net.minecraft.nbt.CompoundTag tag) {
        // 无持久化字段，空实现
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean shouldRender(double x, double y, double z) {
        return true;
    }
}
