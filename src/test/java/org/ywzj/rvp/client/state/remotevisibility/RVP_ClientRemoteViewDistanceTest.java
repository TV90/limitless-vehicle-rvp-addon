package org.ywzj.rvp.client.state.remotevisibility;

import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_ClientRemoteViewDistanceTest {
    /** 尾迹复用模型来源门，8/16/32 区块都按当前玩家水平边界交接，等号保留原生。 */
    @Test
    void trailHandoverReusesModelRangeAtEightSixteenAndThirtyTwoChunks() {
        for (int chunks : new int[]{8, 16, 32}) {
            double boundary = chunks * 16.0D;
            // 调用模型正在使用的生产范围及来源门，尾迹不另建固定 512 格交接半径。
            assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(boundary * boundary, chunks));
            boolean beyond = RVP_ClientRemoteViewDistance.isBeyondClientRange((boundary + .01) * (boundary + .01), chunks);
            assertTrue(beyond);
            assertFalse(RVP_ClientRemoteViewDistance.keepsNativeSource(false, beyond, true, false));
        }
        for (int chunks : new int[]{32, 8, 16, 32}) {
            boolean beyond = RVP_ClientRemoteViewDistance.isBeyondClientRange(200 * 200, chunks);
            assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(false, beyond, true, false) == (chunks != 8));
        }
    }

    /** 高空目标仍在水平视距内时，原生投影不足也必须选择远距来源。 */
    @Test
    void loadedHighAltitudeTargetUsesRemoteOnlyWhenNativeProjectionCannotDrawIt() {
        // 调用两类渲染器实际共用的来源门；100 格水平距离在 8 区块内。
        boolean beyond = RVP_ClientRemoteViewDistance.isBeyondClientRange(100 * 100, 8);
        Vec3 position = new Vec3(100, 1000, 0);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 0, 100, 1000, 0, 0, 0, 1);
        for (float far : new float[]{256, 2048}) {
            boolean outside = RVP_RemoteVehicleProjection.isOutsideNativeProjection(
                    new Matrix4f().perspective((float) Math.toRadians(70), 16F / 9F, .05F, far),
                    view, Vec3.ZERO, AABB.ofSize(position, 8, 8, 8));
            assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(false, beyond, true, outside) == (far == 2048));
        }
    }

    /** 本机载具不交接；正常近景及水平视距往返保留同一个来源。 */
    @Test
    void localVehicleAndNearTargetsKeepNativeProtection() {
        // 调用实际来源门，覆盖本机保护、普通近景和已被显示策略禁止的原生来源。
        assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(true, true, true, true));
        assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(false, false, true, false));
        assertFalse(RVP_ClientRemoteViewDistance.keepsNativeSource(false, true, true, false));
        assertFalse(RVP_ClientRemoteViewDistance.keepsNativeSource(false, false, false, false));
    }

    /** 同一目标在调小视距后交给远距绘制，调大后回到真实实体绘制。 */
    @Test
    void changingClientRangeMovesHandoverBothWays() {
        double distanceSquared = 200 * 200;
        // 调用渲染器共用的生产边界判断，按 16→8→16 区块模拟游戏内动态调整。
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(distanceSquared, 16));
        assertTrue(RVP_ClientRemoteViewDistance.isBeyondClientRange(distanceSquared, 8));
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(distanceSquared, 16));
    }

    /** 边界本身保留原生显示，边界外接管，且无效位置不触发隐藏。 */
    @Test
    void horizontalBoundaryAndInvalidPositionsAreHandled() {
        // 调用生产边界判断，覆盖等号、边界两侧及异常坐标。
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(127.99 * 127.99, 8));
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(128 * 128, 8));
        assertTrue(RVP_ClientRemoteViewDistance.isBeyondClientRange(128.01 * 128.01, 8));
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(Double.NaN, 8));
        assertFalse(RVP_ClientRemoteViewDistance.isBeyondClientRange(Double.POSITIVE_INFINITY, 8));
    }

    /** 视距改变只影响此调用的观察者，投影可绘时按水平边界双向交接。 */
    @Test
    void perObserverSourceDecisionMovesBothWays() {
        // 调用生产范围及来源门；每次重新计算，没有全局玩家范围缓存。
        for (int chunks : new int[]{16, 8, 16}) {
            boolean beyond = RVP_ClientRemoteViewDistance.isBeyondClientRange(200 * 200, chunks);
            assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(false, beyond, true, false) == (chunks == 16));
            assertTrue(RVP_ClientRemoteViewDistance.keepsNativeSource(false,
                    RVP_ClientRemoteViewDistance.isBeyondClientRange(200 * 200, 32), true, false));
        }
    }
}
