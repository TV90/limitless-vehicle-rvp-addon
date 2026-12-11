package org.ywzj.rvp.vehicle;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

public final class RVP_OpticalSightPosition {
    private RVP_OpticalSightPosition() {
    }

    /**
     * 在载具局部空间绕显示模型的观瞄轴旋转已配置的零位视点。
     *
     * @param modelPivot 已从模型像素换算为格的 Bedrock 枢轴
     * @param neutralPosition 由观瞄枢轴配置和偏移按原有规则得出的零位视点（格）
     * @param yawDeg 武器站局部偏航角（度），正方向与本体武器骨和观瞄动画相同
     */
    public static Vec3 rotateAroundModelPivot(Vec3 modelPivot, Vec3 neutralPosition, float yawDeg) {
        // 显示模型使用镜像的 X 轴。沿用已配置的零位视点，只转换旋转中心。
        Vec3 pivot = new Vec3(-modelPivot.x, modelPivot.y, modelPivot.z);
        return neutralPosition.subtract(pivot).yRot(-yawDeg * Mth.DEG_TO_RAD).add(pivot);
    }
}
