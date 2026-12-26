package org.ywzj.rvp.countermeasure;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PlayMessages;
import org.jetbrains.annotations.NotNull;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.vehicle.api.entity.SightObstruction;
import org.ywzj.vehicle.particle.SmokeCloudOption;

/**
 * 烟雾弹实体（地面载具干扰物）。
 *
 * 服务端推进弹道，起爆后静止。普通视线和粒子使用视觉半径，导弹按同一进度展开独立干扰范围。
 */
public class RVP_SmokeEntity extends Entity implements RVP_Decoy, SightObstruction {

    private static final EntityDataAccessor<Integer> DATA_LIFETIME =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_RADIUS =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_EXPLODE_TICK =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_EXPLODED =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.BOOLEAN);

    /** 双端共用的展开时间，单位 tick。 */
    private static final EntityDataAccessor<Integer> DATA_GROW_TICK =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.INT);
    /** 导弹干扰半径，单位格，供服务端制导与客户端电视导弹选点使用。 */
    private static final EntityDataAccessor<Float> DATA_INTERFERENCE_RADIUS =
            SynchedEntityData.defineId(RVP_SmokeEntity.class, EntityDataSerializers.FLOAT);

    /** 爆炸生成的完整烟幕复用已有同步字段，-1 表示无需弹道飞行和膨胀。 */
    private static final int INSTANT_CLOUD = -1;

    /** 下落加速度（仅服务端弹道飞行段用）。 */
    private float gravity;

    public RVP_SmokeEntity(EntityType<?> type, Level level) {
        super(type, level);
    }

    /** 客户端生成工厂（存活/半径/爆炸时刻经 SynchedEntityData 随生成包同步）。 */
    public RVP_SmokeEntity(PlayMessages.SpawnEntity spawn, Level level) {
        this(RVP_Entities.RVP_SMOKE.get(), level);
    }

    /** 服务端生成后初始化（存活 / 目标半径 / 爆炸时刻 / 运动参数）。 */
    public void initSmoke(RVP_CountermeasureSmokeData data) {
        // 读取载具弹道与两层烟幕参数，客户端只同步展开所需的数据。
        this.gravity = data.getGravity();
        entityData.set(DATA_GROW_TICK, data.getGrowTick());
        entityData.set(DATA_INTERFERENCE_RADIUS, data.getInterferenceRadius());
        this.entityData.set(DATA_LIFETIME, data.getLifetimeTick());
        this.entityData.set(DATA_RADIUS, data.getRadius());
        this.entityData.set(DATA_EXPLODE_TICK, data.getExplodeTick());
        this.entityData.set(DATA_EXPLODED, false);
    }

    /** 创建一个已展开的烟幕，装入世界前就建立完整遮挡体积。 */
    public static RVP_SmokeEntity createDetonationCloud(Level level, Vec3 center, float size, int lifetimeTick) {
        // 调用现有反制烟幕实体，客户端渲染和 SightObstruction 都沿用原注册。
        RVP_SmokeEntity cloud = new RVP_SmokeEntity(RVP_Entities.RVP_SMOKE.get(), level);
        cloud.entityData.set(DATA_LIFETIME, lifetimeTick);
        cloud.entityData.set(DATA_RADIUS, size * 0.5F);
        cloud.entityData.set(DATA_INTERFERENCE_RADIUS, size * 0.5F);
        cloud.entityData.set(DATA_EXPLODE_TICK, INSTANT_CLOUD);
        cloud.entityData.set(DATA_EXPLODED, true);
        cloud.setPos(center);
        cloud.setBoundingBox(cloud.makeBoundingBox());
        return cloud;
    }

    /** 目标（最终）半径（格）。 */
    public float getTargetRadius() {
        return entityData.get(DATA_RADIUS);
    }

    /** 存活时长（tick）。 */
    public int getLifetimeTick() {
        return entityData.get(DATA_LIFETIME);
    }

    /** 出膛后延迟多少 tick 爆炸生成烟幕。 */
    public int getExplodeTick() {
        return Math.max(0, entityData.get(DATA_EXPLODE_TICK));
    }

    /** 是否已爆炸（生成烟幕）。 */
    public boolean isExploded() {
        return entityData.get(DATA_EXPLODED);
    }

    /**
     * 当前半径（格）：爆炸前为 0；爆炸后从 0 随时间膨胀到目标半径。
     * 客户端用同一公式（基于 tickCount 与 DATA_EXPLODE_TICK），无需逐 tick 同步当前半径。
     */
    public float getCurrentRadius() {
        // 用统一进度缩放视觉半径。
        return getTargetRadius() * growth();
    }

    /** 导弹遮挡独立于渲染、普通光学和 AI 停车范围。 */
    public float getCurrentInterferenceRadius() {
        // 两层使用同一次起爆计时。
        return entityData.get(DATA_INTERFERENCE_RADIUS) * growth();
    }

    public AABB getInterferenceBounds() {
        // 按当前干扰半径构造导弹检测盒，保留实体原有视觉包围盒。
        return new AABB(position(), position()).inflate(getCurrentInterferenceRadius());
    }

    private float growth() {
        // 爆点烟幕创建即全展开，载具烟雾弹从起爆刻开始线性增长。
        if (!isExploded()) return 0;
        if (entityData.get(DATA_EXPLODE_TICK) == INSTANT_CLOUD) return 1;
        return Math.min(1, Math.max(0, tickCount - getExplodeTick()) / (float) entityData.get(DATA_GROW_TICK));
    }

    @Override
    public @NotNull RVP_EnumCountermeasureType rvp$decoyType() {
        return RVP_EnumCountermeasureType.SMOKE;
    }

    /**
     * 客户端位置直接快照，不做插值追赶：位置包一到就落位，避免爆炸后客户端还在 lerp
     * 追赶旧位置导致粒子沿移动轨迹生成拖尾/位移。
     */
    @Override
    public void lerpTo(double pX, double pY, double pZ, float pYaw, float pPitch,
                       int pPosRotationIncrements, boolean pTeleport) {
        this.setPos(pX, pY, pZ);
        this.setRot(pYaw, pPitch);
    }

    @Override
    public void tick() {
        super.tick();
        // 半径/形态变化后刷新碰撞箱，使 AABB 与当前状态一致（禁视区实时生效）
        this.setBoundingBox(makeBoundingBox());
        if (level().isClientSide) {
            tickParticle();
            return;
        }
        // 存活到期销毁
        if (tickCount >= getLifetimeTick()) {
            this.discard();
            return;
        }
        if (tickCount >= getExplodeTick()) {
            // 爆炸：置位（同步客户端），播放烟雾爆炸音效（对齐本体 SmokeGrenadeEntity.onHit），
            // 停止弹道运动。爆炸后严格静止在 AABB 中心不动（不做上浮/位移，
            // 避免客户端渲染插值把烟云拉向车体、与 AABB 位置不一致）
            if (!isExploded()) {
                this.entityData.set(DATA_EXPLODED, true);
                level().playSound(null, getX(), getY(), getZ(),
                        org.ywzj.vehicle.all.AllSounds.SMOKE_GRENADE_EXPLOSION.get(),
                        net.minecraft.sounds.SoundSource.NEUTRAL, 1.0F, 1.0F);
            }
            this.setDeltaMovement(0, 0, 0);
        } else {
            // 弹道飞行段：重力 + 位移（出膛初速由生成方 setDeltaMovement 注入）
            Vec3 v = getDeltaMovement();
            if (gravity > 0.0F) {
                v = v.subtract(0, gravity, 0);
            }
            this.setDeltaMovement(v);
            this.setPos(getX() + v.x, getY() + v.y, getZ() + v.z);
        }
    }

    /** 客户端粒子：爆炸后在云团体积内撒大量不透明大灰烟粒子（对齐本体 SmokeGrenadeEntity 样式，
     * 形成真正可见的烟幕遮蔽）。 */
    private void tickParticle() {
        if (!isExploded()) {
            return;
        }
        float cur = getCurrentRadius();
        if (cur <= 0.0F) {
            return;
        }
        Vec3 pos = position();
        // 爆点烟幕的最后一批粒子随云团到期，维持配置的可见持续时间。
        int particleLife = entityData.get(DATA_EXPLODE_TICK) == INSTANT_CLOUD
                ? Math.min(20, getLifetimeTick() - tickCount) : 20;
        if (particleLife <= 0) {
            return;
        }
        SmokeCloudOption option = new SmokeCloudOption(true, 1, 1, 1, 1, 1, 1, 1f, 1f, particleLife, 1f, 1.5f, 0f);
        for (int i = 0; i < 48; i++) {
            // random.triangle(base, spread) = base + (r1-r2)*spread：
            // 必须 base=0 才得到对称区间 [-cur, cur]；若写成 triangle(-cur, cur) 会得到 [-2cur, 0]，
            // 粒子全部偏向一侧 → 云团整体位移
            double ox = this.random.triangle(0.0, cur);
            double oy = this.random.triangle(0.0, cur);
            double oz = this.random.triangle(0.0, cur);
            level().addParticle(option, true, pos.x + ox, pos.y + oy, pos.z + oz, 0, 0, 0);
        }
    }

    @Override
    protected AABB makeBoundingBox() {
        if (isExploded()) {
            float cur = getCurrentRadius();
            return AABB.ofSize(position(), cur * 2.0, cur * 2.0, cur * 2.0);
        }
        // 爆炸前：小弹体（禁视区未形成）
        return AABB.ofSize(position(), 0.5, 0.5, 0.5);
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(DATA_GROW_TICK, 40);
        entityData.define(DATA_INTERFERENCE_RADIUS, 10.0F);
        entityData.define(DATA_LIFETIME, 200);
        entityData.define(DATA_RADIUS, 10.0F);
        entityData.define(DATA_EXPLODE_TICK, 10);
        entityData.define(DATA_EXPLODED, false);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // 短期实体（noSave），无需持久化
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // 无持久化字段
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
