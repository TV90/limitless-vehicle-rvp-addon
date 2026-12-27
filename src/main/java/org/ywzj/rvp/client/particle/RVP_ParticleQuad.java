package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** 粒子提交顶点后即可复用的临时空间，不保存世界、粒子或相机的引用。 */
final class RVP_ParticleQuad {
    /** 各渲染线程独立使用，避免多层尾焰每层分配数组和四个向量。 */
    static final ThreadLocal<RVP_ParticleQuad> LOCAL = ThreadLocal.withInitial(RVP_ParticleQuad::new);
    /** 叠加滚转时先从相机复制。 */
    final Quaternionf rotation = new Quaternionf();
    /** 局部四角，写入顶点缓冲后不能再持有。 */
    final Vector3f[] corners = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};

    /** 全幅贴图共用的四角提交，调用者传入相机旋转或叠加粒子滚转后的朝向。 */
    static void billboard(VertexConsumer buffer, Quaternionf orientation, float x, float y, float z, float size,
                          float r, float g, float b, float a, int light) {
        // 先复位四角，避免上一粒拉伸或烟浪形变污染本粒。
        Vector3f[] corners = LOCAL.get().reset(-1, 1);
        for (int i = 0; i < 4; i++) {
            Vector3f c = corners[i].rotate(orientation);
            buffer.vertex(x + c.x * size, y + c.y * size, z + c.z * size)
                    .uv(i < 2 ? 1 : 0, i == 0 || i == 3 ? 1 : 0)
                    .color(r, g, b, a).uv2(light).endVertex();
        }
    }

    Vector3f[] reset(float lower, float upper) {
        corners[0].set(-1, lower, 0);
        corners[1].set(-1, upper, 0);
        corners[2].set(1, upper, 0);
        corners[3].set(1, lower, 0);
        return corners;
    }
}
