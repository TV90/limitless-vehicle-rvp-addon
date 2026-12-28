package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 每线程复用一个粒子面片写入器。只在 RVP 自己的粒子绘制批次内暂存顶点。 */
final class RVP_ParticleQuad {
    /** 火花和尾焰使用同一个线程内临时区。 */
    static final ThreadLocal<RVP_ParticleQuad> LOCAL = ThreadLocal.withInitial(RVP_ParticleQuad::new);
    /** 位置、纹理、颜色、光照各占 12、8、4、4 字节。 */
    static final int QUAD_BYTES = 4 * 28;
    /** 叠加滚转时先从相机复制。 */
    final Quaternionf rotation = new Quaternionf();
    /** 形变粒子的临时向量，独立于单位面片缓存。 */
    final Vector3f[] corners = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    /** 共用相机朝向的圆形粒子只需旋转一次四角。 */
    private final Vector3f[] facing = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    /** 拷贝四元数的值，同一个相机对象可能在原地改写旋转。 */
    private final Quaternionf last = new Quaternionf(Float.NaN, 0, 0, 0);
    /** 128 个四边形占 14 KiB，按需分配并复用。 */
    private ByteBuffer vertices;
    /** 仅在 begin 与 end 之间绑定，不能跨渲染类型留存。 */
    private BufferBuilder active;

    /** 仅对确定使用标准粒子布局的原生缓冲开启批写，其他消费者走逐顶点路径。 */
    static void beginBatch(BufferBuilder builder) {
        // 活动光影可能逐顶点补充属性，沿用原有兼容分支。
        beginBatch(builder, RVP_LightingCompatibility.shadersActive());
    }

    /** 将兼容条件与写入分开，便于离线验证两条路径的顶点完全相同。 */
    static void beginBatch(BufferBuilder builder, boolean shadersActive) {
        RVP_ParticleQuad q = LOCAL.get();
        q.active = null;
        if (builder.getClass() != BufferBuilder.class || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN
                || DefaultVertexFormat.PARTICLE.getVertexSize() * 4 != QUAD_BYTES
                || builder.currentElement() != DefaultVertexFormat.ELEMENT_POSITION
                || shadersActive) return;
        var layout = DefaultVertexFormat.PARTICLE.getElements();
        if (layout.size() != 4 || layout.get(0) != DefaultVertexFormat.ELEMENT_POSITION
                || layout.get(1) != DefaultVertexFormat.ELEMENT_UV0
                || layout.get(2) != DefaultVertexFormat.ELEMENT_COLOR
                || layout.get(3) != DefaultVertexFormat.ELEMENT_UV2) return;
        if (q.vertices == null) q.vertices = ByteBuffer.allocateDirect(128 * QUAD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        q.vertices.clear();
        q.active = builder;
    }

    /** 尾批在 Tesselator.end 前提交，避免跨纹理、混合方式重排。 */
    static void endBatch() {
        RVP_ParticleQuad q = LOCAL.get();
        try {
            if (q.active != null) q.flush();
        } finally {
            q.active = null;
        }
    }

    private void flush() {
        if (vertices.position() == 0) return;
        vertices.flip();
        active.putBulkData(vertices);
        vertices.clear();
    }

    /** 返回值只读，不能用于烟浪变形或火星拉伸。 */
    Vector3f[] facing(Quaternionf value) {
        if (value.x != last.x || value.y != last.y || value.z != last.z || value.w != last.w) {
            last.set(value);
            for (int i = 0; i < 4; i++) {
                facing[i].set(i < 2 ? -1 : 1, i == 0 || i == 3 ? -1 : 1, 0).rotate(value);
            }
        }
        return facing;
    }

    /** 全幅贴图共用朝向。 */
    static void billboard(VertexConsumer buffer, Quaternionf orientation, float x, float y, float z, float size,
                          float r, float g, float b, float a, int light) {
        RVP_ParticleQuad q = LOCAL.get();
        q.submit(buffer, q.facing(orientation), x, y, z, size, 0, 1, 0, 1, r, g, b, a, light);
    }

    /** 保持原有顶点次序、颜色量化和 UV 方向，带单独旋转或形变的面片也可复用。 */
    void submit(VertexConsumer buffer, Vector3f[] quad, float x, float y, float z, float size,
                float u0, float u1, float v0, float v1, float r, float g, float b, float a, int light) {
        if (active != null && buffer == active) {
            if (vertices.remaining() < QUAD_BYTES) flush();
            int rgba = ((int) (255 * r) & 255) | (((int) (255 * g) & 255) << 8)
                    | (((int) (255 * b) & 255) << 16) | ((int) (255 * a) << 24);
            for (int i = 0; i < 4; i++) {
                Vector3f c = quad[i];
                vertices.putFloat(x + size * c.x).putFloat(y + size * c.y).putFloat(z + size * c.z)
                        .putFloat(i < 2 ? u1 : u0).putFloat(i == 0 || i == 3 ? v1 : v0)
                        .putInt(rgba).putInt(light);
            }
            return;
        }
        if (active != null) flush();
        for (int i = 0; i < 4; i++) {
            Vector3f c = quad[i];
            buffer.vertex(x + size * c.x, y + size * c.y, z + size * c.z)
                    .uv(i < 2 ? u1 : u0, i == 0 || i == 3 ? v1 : v0)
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
