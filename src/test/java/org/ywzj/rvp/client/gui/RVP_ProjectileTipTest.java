package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_ProjectileTipTest {
    @Test void tipStaysOnReplayPointAndTailFacesIncomingOrigin() {
        var hit = new Vector3f(1, -2, 3);
        for (var incoming : new Vector3f[]{new Vector3f(0, 0, 1), new Vector3f(0, 0, -1),
                new Vector3f(1, -2, 4).normalize()}) {
            var pose = new PoseStack();
            pose.translate(hit.x, hit.y, hit.z);
            RVP_ProjectileTip.align(pose, incoming, .92231f);
            var matrix = pose.last().pose();
            var tip = matrix.transformPosition(new Vector3f(0, 0, .92231f));
            var tail = matrix.transformPosition(new Vector3f(0, 0, -.9f));
            assertEquals(0f, tip.distance(hit), 1e-5f);
            assertEquals(0f, tail.sub(hit).normalize().distance(incoming), 1e-5f);
        }
    }

    @Test void rollKeepsNoseFixedEvenWithLongerTail() {
        float[] xyz = {0, 0, -.947f, 0, 0, .869f, .6f, .5f, .1f};
        for (float angle : new float[]{0, 1.57f, 3.141593f}) {
            var pose = new Matrix4f().rotationZ(angle);
            assertEquals(.869f, RVP_ProjectileTip.furthestZ(xyz, pose, Float.NEGATIVE_INFINITY), 1e-6f);
        }
    }

    @Test void mergesRootAndAnimatedGeometryInModelSpace() {
        float root = RVP_ProjectileTip.furthestZ(new float[]{0, 0, .4f}, null, Float.NEGATIVE_INFINITY);
        var pose = new Matrix4f().translation(0, 0, .25f).rotateY(1.5707963f);
        float tip = RVP_ProjectileTip.furthestZ(new float[]{-.75f, 0, 0}, pose, root);
        assertEquals(1f, tip, 1e-6f);
    }
}
