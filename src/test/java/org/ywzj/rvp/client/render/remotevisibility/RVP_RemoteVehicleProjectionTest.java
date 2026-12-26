package org.ywzj.rvp.client.render.remotevisibility;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhProjectionMath;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.FarPlaneDemand;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.ProjectionPlan;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_RemoteVehicleProjectionTest {
    @Test
    void sharedNativeFrustumKeepsPerVehicleCullingAndRejectsInvalidProjection() {
        // 同一帧逐车检测远平面两侧和相机背后，避免复用视锥时残留上一车结果。
        var nativeView = RVP_RemoteVehicleProjection.nativeFrustum(
                perspective(.05F, 256), new Matrix4f(), Vec3.ZERO);
        assertTrue(nativeView.isVisible(AABB.ofSize(new Vec3(0, 0, -200), 4, 4, 4)));
        assertFalse(nativeView.isVisible(AABB.ofSize(new Vec3(0, 0, -400), 4, 4, 4)));
        assertFalse(nativeView.isVisible(AABB.ofSize(new Vec3(0, 0, 200), 4, 4, 4)));
        assertTrue(RVP_RemoteVehicleProjection.nativeFrustum(new Matrix4f(), new Matrix4f(), Vec3.ZERO) == null);
    }

    /** 水平 100、高度差 1000 的目标在相机正前方，能否原生绘制由当前投影决定。 */
    @Test
    void nativeProjectionUsesCameraAndBoundsForHighAltitudeTargets() {
        Vec3 target = new Vec3(100, 1000, 0);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 0, 100, 1000, 0, 0, 0, 1);
        AABB bounds = AABB.ofSize(target, 8, 8, 8);
        // 调用两类渲染器共用的原生范围入口，同一相机只改变原生 far。
        assertTrue(RVP_RemoteVehicleProjection.isOutsideNativeProjection(perspective(.05F, 256), view, Vec3.ZERO, bounds));
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(perspective(.05F, 2048), view, Vec3.ZERO, bounds));
    }

    /** 球面距离超过 far 不代表正向视深度超过 far；相交包围盒仍保留原生来源。 */
    @Test
    void nativeFarBoundaryUsesFrustumInsteadOfSphericalDistance() {
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(90), 1, .05F, 512);
        // 调用生产包围盒判断，覆盖 far 前、相交及 far 后。
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(projection, new Matrix4f(), Vec3.ZERO,
                AABB.ofSize(new Vec3(400, 0, -450), 4, 4, 4)));
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(projection, new Matrix4f(), Vec3.ZERO,
                AABB.ofSize(new Vec3(0, 0, -510), 20, 20, 20)));
        assertTrue(RVP_RemoteVehicleProjection.isOutsideNativeProjection(projection, new Matrix4f(), Vec3.ZERO,
                AABB.ofSize(new Vec3(0, 0, -530), 4, 4, 4)));
    }

    /** 来源候选即使在原生视锥外，也必须通过最终 float 离屏视锥的侧面和背面裁剪。 */
    @Test
    void extendedCandidateStillUsesFinalSubmissionFrustum() {
        Matrix4f world = perspective(.05F, 256);
        var plan = RVP_RemoteVehicleProjection.plan(world, List.of(new FarPlaneDemand(1000, 32))).orElseThrow();
        Frustum actual = new Frustum(new Matrix4f(), plan.offscreenProjection());
        actual.prepare(0, 0, 0);
        // 调用真实 Minecraft 视锥与生产最终矩阵，不在测试中重写裁剪算法。
        assertTrue(actual.isVisible(AABB.ofSize(new Vec3(0, 0, -1000), 4, 4, 4)));
        assertFalse(actual.isVisible(AABB.ofSize(new Vec3(3000, 0, -1000), 4, 4, 4)));
        assertFalse(actual.isVisible(AABB.ofSize(new Vec3(0, 0, 1000), 4, 4, 4)));
    }

    /** 非标准投影、非法相机和包围体不能触发额外接管。 */
    @Test
    void invalidNativeProjectionOrGeometryDoesNotRequestHandover() {
        AABB target = AABB.ofSize(new Vec3(0, 0, -1000), 4, 4, 4);
        // 调用生产安全门，让无效输入沿用原有来源。
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(new Matrix4f(), new Matrix4f(), Vec3.ZERO, target));
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(perspective(.05F, 256), new Matrix4f().m00(Float.NaN), Vec3.ZERO, target));
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(perspective(.05F, 256), new Matrix4f(), new Vec3(Double.NaN, 0, 0), target));
        assertFalse(RVP_RemoteVehicleProjection.isOutsideNativeProjection(perspective(.05F, 256), new Matrix4f(), Vec3.ZERO,
                new AABB(0, 0, -1000, Double.POSITIVE_INFINITY, 1, -999)));
    }

    @Test
    void retainingNearDoesNotPreserveTheMeaningOfWorldDepth() {
        Matrix4f world = perspective(0.05F, 512);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(world,
                List.of(new FarPlaneDemand(4_080, 0))).orElseThrow();
        // 调用实际生产投影数学，固定输入仅用于证明旧路径的 LEQUAL 会放行墙后对象。
        float wall = RVP_DhProjectionMath.projectViewZToDepth(world, -120);
        float hidden = RVP_DhProjectionMath.projectViewZToDepth(plan.projection(), -130);
        assertEquals(0.999681F, wall, 0.000001F);
        assertEquals(0.999628F, hidden, 0.000001F);
        assertTrue(hidden < wall, "未经换算的世界深度会错误接受墙后对象");
    }

    @Test
    void productionDepthTransformRejectsWallBehindAndAcceptsObjectInFront() {
        Matrix4f world = perspective(.05F, 512);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(world,
                List.of(new FarPlaneDemand(4080, 0, 130))).orElseThrow();
        Matrix4f remote = plan.offscreenProjection();
        var transform = RVP_RemoteVehicleProjection.depthTransform(world, remote).orElseThrow();
        float wall = transform.apply(projectDepth(world, -120));
        assertEquals(projectDepth(remote, -120), wall, .0002F);
        assertTrue(projectDepth(remote, -130) > wall);
        assertTrue(projectDepth(remote, -110) < wall);
        var toWorld = RVP_RemoteVehicleProjection.depthTransform(remote, world).orElseThrow();
        assertEquals(projectDepth(world, -130), toWorld.apply(projectDepth(remote, -130)), .000001F);
    }

    @Test
    void emptyDepthStaysEmptyAndFarGeometryKeepsItsOffscreenDepth() {
        Matrix4f world = perspective(.05F, 512);
        Matrix4f remote = perspective(.05F, 4096);
        var toRemote = RVP_RemoteVehicleProjection.depthTransform(world, remote).orElseThrow();
        var toWorld = RVP_RemoteVehicleProjection.depthTransform(remote, world).orElseThrow();
        assertEquals(1, toRemote.apply(1));
        assertEquals(1, toRemote.apply(Float.NaN));
        assertTrue(toRemote.apply(Math.nextDown(1.0F)) < 1, "不能用宽松 epsilon 把远端有效像素判空");
        float farObject = projectDepth(remote, -2048);
        assertTrue(farObject < 1);
        assertEquals(1, toWorld.apply(farObject), "世界附件截到 far，离屏附件必须另保留原值");
    }

    @Test
    void previousVehicleDepthCanBeComparedWithAmmoAndParticleProjections() {
        Matrix4f world = perspective(.05F, 512);
        Matrix4f vehicle = perspective(256, 4096);
        Matrix4f ammo = perspective(.05F, 8192);
        var vehicleToAmmo = RVP_RemoteVehicleProjection.depthTransform(vehicle, ammo).orElseThrow();
        float vehicleDepth = vehicleToAmmo.apply(projectDepth(vehicle, -1200));
        assertTrue(projectDepth(ammo, -1000) < vehicleDepth);
        assertTrue(projectDepth(ammo, -1400) > vehicleDepth);
        Matrix4f particles = RVP_RemoteVehicleProjection.planDistantParticles(world,
                List.of(new FarPlaneDemand(4080, 0))).orElseThrow().offscreenProjection();
        var toParticles = RVP_RemoteVehicleProjection.depthTransform(ammo, particles).orElseThrow();
        float ammoDepth = toParticles.apply(projectDepth(ammo, -1000));
        assertTrue(projectDepth(particles, -900) < ammoDepth);
        assertTrue(projectDepth(particles, -1100) > ammoDepth);
    }

    @Test
    void distantParticlesOnlyCoverTheIntervalBeyondWorldFar() {
        Matrix4f world = perspective(.05F, 512).m20(.1F).m21(-.1F);
        ProjectionPlan particles = RVP_RemoteVehicleProjection.planDistantParticles(world,
                List.of(new FarPlaneDemand(4080, 0))).orElseThrow();
        assertEquals(particles.worldFarPlane(), particles.offscreenNearPlane(), .001);
        assertEquals(world.m20(), particles.offscreenProjection().m20());
        assertEquals(world.m21(), particles.offscreenProjection().m21());
        assertTrue(projectDepth(particles.offscreenProjection(), -130) < 0, "近景不得重复补绘");
        assertTrue(projectDepth(particles.offscreenProjection(), -1300) > 0);
        assertTrue(RVP_RemoteVehicleProjection.planDistantParticles(world,
                List.of(new FarPlaneDemand(100, 0))).isEmpty());
    }

    @Test
    void depthTransformRejectsInvalidAndObliqueProjection() {
        Matrix4f world = perspective(.05F, 512);
        for (Matrix4f invalid : List.of(new Matrix4f(), new Matrix4f(world).m22(-1),
                new Matrix4f(world).m32(Float.NaN), new Matrix4f(world).m02(.01F),
                new Matrix4f(world).m23(-.9999F), new Matrix4f(world).m33(.0001F))) {
            assertTrue(RVP_RemoteVehicleProjection.depthTransform(invalid, world).isEmpty());
            assertTrue(RVP_RemoteVehicleProjection.depthTransform(world, invalid).isEmpty());
            assertTrue(RVP_RemoteVehicleProjection.planDistantParticles(invalid, List.of()).isEmpty());
        }
    }

    @Test
    void shorterBatchRetainsFrameFarWithoutMovingItsNearOrChangingItsDemand() {
        Matrix4f world = perspective(.05F, 512);
        ProjectionPlan longBatch = RVP_RemoteVehicleProjection.plan(world,
                List.of(new FarPlaneDemand(8192, 0))).orElseThrow();
        ProjectionPlan shortBatch = RVP_RemoteVehicleProjection.plan(world,
                List.of(new FarPlaneDemand(800, 0, 800))).orElseThrow();
        ProjectionPlan retained = RVP_RemoteVehicleProjection.retainFrameFarPlane(shortBatch,
                longBatch.offscreenProjection());
        assertTrue(retained.offscreenFarPlane() >= longBatch.offscreenFarPlane());
        assertEquals(shortBatch.offscreenNearPlane(), retained.offscreenNearPlane(), .001);
        assertEquals(shortBatch.requiredFarPlane(), retained.requiredFarPlane());
        assertTrue(projectDepth(retained.offscreenProjection(), -6000) < 1);
    }

    @Test
    void currentFarPlaneIsNeverShortened() {
        Matrix4f projection = perspective(0.05F, 2_048.0F);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(projection,
                List.of(new FarPlaneDemand(800.0D, 20.0D))).orElseThrow();

        assertFalse(plan.extended());
        assertEquals(plan.worldFarPlane(), plan.requiredFarPlane(), 0.01D);
        assertMatrixEquals(projection, plan.projection(), 0.0F);
    }

    @Test
    void farthestCandidateIncludesRadiusAndSafetyMargin() {
        Matrix4f projection = perspective(0.05F, 1_024.0F);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(projection, List.of(
                new FarPlaneDemand(1_200.0D, 10.0D),
                new FarPlaneDemand(1_800.0D, 30.0D))).orElseThrow();

        assertTrue(plan.extended());
        assertEquals(1_800.0D + 30.0D + RVP_RemoteVehicleProjection.SAFETY_MARGIN,
                plan.requiredFarPlane(), 0.01D);
    }

    @Test
    void invalidDemandsAreIgnoredAndResultIsCapped() {
        double currentFar = 1_024.0D;
        double invalidOnly = RVP_RemoteVehicleProjection.calculateRequiredFarPlane(currentFar,
                List.of(new FarPlaneDemand(Double.NaN, 1.0D),
                        new FarPlaneDemand(Double.POSITIVE_INFINITY, 1.0D),
                        new FarPlaneDemand(2_000.0D, -1.0D),
                        new FarPlaneDemand(2_000.0D,
                                RVP_RemoteVehicleProjection.MAX_CULL_RADIUS + 1.0D)));
        double capped = RVP_RemoteVehicleProjection.calculateRequiredFarPlane(currentFar,
                List.of(new FarPlaneDemand(Double.MAX_VALUE, 1.0D)));

        assertEquals(currentFar, invalidOnly, 0.0D);
        assertEquals(RVP_RemoteVehicleProjection.MAX_FAR_PLANE, capped, 0.0D);
    }

    @Test
    void extensionPreservesLensAndNearPlaneTerms() {
        Matrix4f projection = perspective(0.125F, 1_000.0F)
                .m20(0.12F)
                .m21(-0.08F);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(projection,
                List.of(new FarPlaneDemand(3_000.0D, 25.0D))).orElseThrow();
        Matrix4f extended = plan.projection();

        assertEquals(0.125D, plan.nearPlane(), 1.0E-4D);
        assertEquals(projection.m00(), extended.m00(), 0.0F);
        assertEquals(projection.m11(), extended.m11(), 0.0F);
        assertEquals(projection.m20(), extended.m20(), 0.0F);
        assertEquals(projection.m21(), extended.m21(), 0.0F);
        assertEquals(projection.m23(), extended.m23(), 0.0F);
        assertEquals(projection.m33(), extended.m33(), 0.0F);
    }

    @Test
    void matchingFrustumKeepsSideBackAndNewFarPlaneCulling() {
        Matrix4f original = perspective(0.05F, 1_000.0F);
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(original,
                List.of(new FarPlaneDemand(2_000.0D, 10.0D))).orElseThrow();
        Frustum oldFrustum = new Frustum(new Matrix4f(), original);
        Frustum remoteFrustum = new Frustum(new Matrix4f(), plan.projection());
        oldFrustum.prepare(0.0D, 0.0D, 0.0D);
        remoteFrustum.prepare(0.0D, 0.0D, 0.0D);

        AABB beyondOldFar = AABB.ofSize(new Vec3(0.0D, 0.0D, -1_500.0D), 4.0D, 4.0D, 4.0D);
        AABB outsideSide = AABB.ofSize(new Vec3(5_000.0D, 0.0D, -1_500.0D), 4.0D, 4.0D, 4.0D);
        AABB behindCamera = AABB.ofSize(new Vec3(0.0D, 0.0D, 100.0D), 4.0D, 4.0D, 4.0D);
        AABB beyondDynamicFar = AABB.ofSize(new Vec3(0.0D, 0.0D, -2_100.0D), 4.0D, 4.0D, 4.0D);

        assertFalse(oldFrustum.isVisible(beyondOldFar));
        assertTrue(remoteFrustum.isVisible(beyondOldFar));
        assertFalse(remoteFrustum.isVisible(outsideSide));
        assertFalse(remoteFrustum.isVisible(behindCamera));
        assertFalse(remoteFrustum.isVisible(beyondDynamicFar));
    }

    @Test
    void offscreenProjectionRaisesNearAndCoversExtremeCandidateAfterFloatQuantization() {
        Matrix4f original = perspective(0.05F, 1_024.0F);
        double candidateDistance = 65_536.0D;
        double cullRadius = 16.0D;
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(original,
                List.of(new FarPlaneDemand(candidateDistance, cullRadius,
                        candidateDistance - cullRadius))).orElseThrow();

        assertEquals(RVP_RemoteVehicleProjection.OFFSCREEN_MAX_NEAR_PLANE,
                plan.offscreenNearPlane(), 0.01D);
        assertTrue(plan.offscreenFarPlane() >= plan.requiredFarPlane());
        assertTrue(plan.offscreenFarPlane() >= candidateDistance + cullRadius);
        Frustum offscreenFrustum = new Frustum(new Matrix4f(), plan.offscreenProjection());
        offscreenFrustum.prepare(0.0D, 0.0D, 0.0D);
        assertTrue(offscreenFrustum.isVisible(AABB.ofSize(
                new Vec3(0.0D, 0.0D, -candidateDistance),
                cullRadius * 2.0D, cullRadius * 2.0D, cullRadius * 2.0D)));
    }

    @Test
    void offscreenProjectionKeepsVehicleScaleDepthSeparationAtMaximumDistance() {
        Matrix4f original = perspective(0.05F, 1_024.0F);
        double candidateDistance = 65_536.0D;
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(original,
                List.of(new FarPlaneDemand(candidateDistance, 16.0D,
                        candidateDistance - 16.0D))).orElseThrow();

        float nearFaceDepth = projectDepth(plan.offscreenProjection(),
                (float) -(candidateDistance - 8.0D));
        float farFaceDepth = projectDepth(plan.offscreenProjection(),
                (float) -(candidateDistance + 8.0D));

        assertTrue(Float.isFinite(nearFaceDepth));
        assertTrue(Float.isFinite(farFaceDepth));
        assertTrue(nearFaceDepth < farFaceDepth);
        assertTrue(Float.floatToRawIntBits(farFaceDepth)
                - Float.floatToRawIntBits(nearFaceDepth) >= 4);
    }

    @Test
    void offscreenActualFarCoversRepresentativeLongRangeBands() {
        Matrix4f original = perspective(0.05F, 1_024.0F);
        for (double candidateDistance : List.of(
                4_096.0D, 8_192.0D, 16_384.0D, 32_768.0D, 65_536.0D)) {
            ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(original,
                    List.of(new FarPlaneDemand(candidateDistance, 16.0D,
                            candidateDistance - 16.0D))).orElseThrow();

            assertTrue(plan.offscreenFarPlane() >= plan.requiredFarPlane(),
                    "distance=" + candidateDistance);
        }
    }

    @Test
    void offscreenNearLeavesMarginBeforeNearestCandidateFront() {
        Matrix4f original = perspective(0.05F, 1_024.0F);
        double nearestFrontDepth = 180.0D;
        ProjectionPlan plan = RVP_RemoteVehicleProjection.plan(original,
                List.of(new FarPlaneDemand(800.0D, 10.0D, nearestFrontDepth))).orElseThrow();

        assertEquals(nearestFrontDepth - RVP_RemoteVehicleProjection.OFFSCREEN_NEAR_MARGIN,
                plan.offscreenNearPlane(), 0.01D);
    }

    @Test
    void orthographicOrNonFiniteProjectionIsRejected() {
        assertTrue(RVP_RemoteVehicleProjection.plan(
                new Matrix4f().ortho(-1.0F, 1.0F, -1.0F, 1.0F, 0.05F, 100.0F),
                List.of()).isEmpty());
        Matrix4f nonFinite = perspective(0.05F, 1_000.0F).m00(Float.NaN);
        assertTrue(RVP_RemoteVehicleProjection.plan(nonFinite, List.of()).isEmpty());
    }

    /** 创建具有固定动态 FOV 和宽高比的标准透视矩阵。 */
    private static Matrix4f perspective(float nearPlane, float farPlane) {
        return new Matrix4f().perspective((float) Math.toRadians(70.0D), 16.0F / 9.0F,
                nearPlane, farPlane);
    }

    /** 使用最终 float 投影矩阵把相机视空间 Z 转换到纹理深度。 */
    private static float projectDepth(Matrix4f projection, float viewZ) {
        float clipZ = projection.m22() * viewZ + projection.m32();
        float clipW = projection.m23() * viewZ + projection.m33();
        return clipZ / clipW * 0.5F + 0.5F;
    }

    /** 比较矩阵全部 16 个元素。 */
    private static void assertMatrixEquals(Matrix4f expected, Matrix4f actual, float delta) {
        float[] expectedValues = expected.get(new float[16]);
        float[] actualValues = actual.get(new float[16]);
        for (int index = 0; index < expectedValues.length; index++) {
            assertEquals(expectedValues[index], actualValues[index], delta, "matrix index " + index);
        }
    }
}
