package org.ywzj.rvp.entity.projectile;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.all.RVP_Entities;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 直击距离衰减必须按当前碰撞段起点到真实命中点采样，而不是按整段计划位移。 */
class RVP_HitDistanceDecayTest {
    @BeforeAll
    static void bootstrap() {
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void directHitDistanceUsesHitPointInsteadOfFullPlannedSegment() {
        RVP_ProjectileSimulationLevel level = RVP_ProjectileSimulationLevel.create(0, null);
        ProbeBullet bullet = new ProbeBullet(RVP_Entities.RVP_BULLET.get(), level);
        bullet.setPos(0, 0, 0);
        // 模拟 LAHAT 战斗部继承母弹的 5.5 格/刻速度，但生成当刻立刻命中在起点。
        bullet.setDeltaMovement(0, 0, 5.5);
        bullet.setFlightDistance(10.0);

        assertEquals(10.0f, bullet.directDistance(new Vec3(0, 0, 0)), 1.0E-5f,
                "贴脸命中不应把未走完的整段计划位移算进已飞距离");
        assertEquals(10.5f, bullet.directDistance(new Vec3(0, 0, 0.5)), 1.0E-5f);
        assertEquals(15.5f, bullet.previousSampleDistance(), 1.0E-5f,
                "旧的整段采样仍会把未走的 5.5 格速度算进距离");
    }

    private static final class ProbeBullet extends RVP_BulletEntity {
        private ProbeBullet(EntityType<? extends Projectile> type, Level level) {
            super(type, level);
        }

        @Override
        protected Vec3 collisionSegmentOrigin() {
            return Vec3.ZERO;
        }

        private void setFlightDistance(double distance) {
            flightDistance = distance;
        }

        private float directDistance(Vec3 hitLocation) {
            return directHitDecayDistanceM(hitLocation);
        }

        private float previousSampleDistance() {
            return decaySampleDistanceM();
        }
    }
}
