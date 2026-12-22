package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import org.joml.Matrix4f;
import org.ywzj.rvp.client.shader.RVP_NvgHandler;
import org.ywzj.vehicle.client.shader.ThermalHandler;

/** 喷口圆盘和沿喷流轴转向相机的侧面共用一张程序生成的发光图，无粒子、光源或屏幕后处理。 */
public final class RVP_AircraftPlumeRenderer {
    /** 第一次使用时生成一次，所有喷口共用同一个批次类型。 */
    private static final RenderType PLUME = createPlume();

    private RVP_AircraftPlumeRenderer() {}

    private static RenderType createPlume() {
        // 左侧 192 列是纵向喷流，右侧 64 列是径向亮斑。边缘保留黑色，叠加时没有矩形边界。
        NativeImage image = new NativeImage(256, 64, false);
        for (int y = 0; y < 64; y++) {
            double v = (y - 31.5) / 31.5;
            for (int x = 0; x < 192; x++) {
                double t = x / 191.0;
                double phase = 2 * Math.PI * (7.2 * t + 1.7 * t * t);
                double wave = Math.cos(phase);
                double radius = (0.69 + 0.035 * wave) * (1 - 0.42 * t);
                double r = v / radius;
                double edge = Math.min(1, (1 - Math.abs(v)) * 5);
                double fade = Math.pow(1 - t, .96) * edge;
                double envelope = Math.exp(-1.55 * r * r) * fade;
                double core = .55 * Math.exp(-4 * r * r - 8 * t) * edge;
                double cell = Math.exp(-2.2 * (1 + Math.cos(phase - 1.35 * r * r))) * fade;
                double rim = Math.exp(-34 * Math.pow(Math.abs(r) - 0.81, 2)) * fade;
                double pink = cell * Math.exp(-1.15 * r * r);
                double hot = .48 * Math.exp(-11 * t - 2.35 * r * r) * edge;
                image.setPixelRGBA(x, y, rgb(hot + core + .53 * envelope + .92 * pink + .20 * rim,
                        hot + core + .48 * envelope + .53 * pink + .20 * rim,
                        hot + core + .94 * envelope + .16 * pink + .39 * rim));
            }
            for (int x = 0; x < 64; x++) {
                double u = (x - 31.5) / 31.5;
                double r2 = u * u + v * v;
                double center = 1.23 * Math.exp(-4.5 * r2 * r2);
                double rim = Math.exp(-64 * Math.pow(r2 - .54, 2));
                image.setPixelRGBA(192 + x, y, rgb(center + .63 * rim, center + .31 * rim, center + .15 * rim));
            }
        }
        // TextureManager 托管动态纹理。绘制时只读取纹理，夜视和推力均通过顶点颜色调制。
        var id = Minecraft.getInstance().getTextureManager().register("rvp_aircraft_plume", new DynamicTexture(image));
        return RVP_RenderTypes.aircraftPlume(id);
    }

    private static int rgb(double r, double g, double b) {
        // LV 热像按透明度混合热目标，空白处必须为零，避免喷流整块矩形发热。
        int alpha = (int) Math.min(255, Math.max(r, Math.max(g, b)) * 510);
        return alpha << 24 | (int) Math.min(255, b * 255) << 16
                | (int) Math.min(255, g * 255) << 8 | (int) Math.min(255, r * 255);
    }

    private static float ramp(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    public static void draw(Matrix4f m, MultiBufferSource buffers, double distanceSq, float time, float power) {
        var player = Minecraft.getInstance().player;
        boolean enhanced = ThermalHandler.isActive() || RVP_NvgHandler.isActive()
                || player != null && player.hasEffect(MobEffects.NIGHT_VISION);
        float flicker = Mth.sin(time * 1.83f);
        float fade = (float) Math.min(1, (256 * 256 - distanceSq) / (256 * 256 - 192 * 192));
        int light = (int) ((enhanced ? 248 : 193) * (1 + .025f * flicker) * ramp(power * 3.6f) * fade);
        if (light <= 0) return;
        VertexConsumer out = buffers.getBuffer(PLUME);
        // 用相机相对喷口位置在局部 XY 平面的投影求侧面宽度方向，避免交叉贴片的接缝。
        float x = m.m00() * m.m30() + m.m01() * m.m31() + m.m02() * m.m32();
        float y = m.m10() * m.m30() + m.m11() * m.m31() + m.m12() * m.m32();
        float transverse = x * x + y * y;
        float z = m.m20() * m.m30() + m.m21() * m.m31() + m.m22() * m.m32();
        // 喷口定位点略靠外。+Z 指向发动机内部。先在管底点火，热芯向出口扩展，再拉长外焰。
        float jet = ramp((power - .40f) / .60f);
        float view = z > 0 ? z * z / (transverse + z * z) : 0;
        if (view > .02f) {
            // 管底、喉部、出口均保留机体深度测试。斜视时收敛片遮住管内光，不向镜头偏移。
            int core = (int) (light * Math.min(1f, (view - .02f) * 4f));
            float near = Mth.clamp((4096f - (float) distanceSq) / 1600f, 0f, 1f);
            if (near > 0) {
                disc(out, m, 1.31f, .55f, (int) (core * near));
                disc(out, m, .72f, .53f, (int) (core * near * .65f * ramp((power - .13f) * 3f)));
            }
            disc(out, m, .20f, .51f, (int) (core * (1f - .49f * near)
                    * ramp((power - .26f * near) * 3.6f)));
            if (near > 0 && jet > 0) disc(out, m, -.16f * jet, .55f, (int) (core * near * jet * .36f));
        }
        if (jet <= 0 || transverse <= 1e-6f) return;
        float length = (6.2f + .08f * flicker) * jet;
        int sideLight = (int) (light * ramp(jet * 3f) * Math.min(1f, 8f * (1f - view)));
        if (sideLight == 0) return;
        float width = .78f / Mth.sqrt(transverse);
        float dx = -y * width, dy = x * width;
        // 根部收窄并接入管内，避免宽贴片切穿瓣片。加色混合不写深度，两个喷口互不遮挡。
        vertex(out, m, -.72f * dx, -.72f * dy, .20f, .002f, .008f, sideLight);
        vertex(out, m, .72f * dx, .72f * dy, .20f, .002f, .992f, sideLight);
        vertex(out, m, dx, dy, -length, .748f, .992f, sideLight);
        vertex(out, m, -dx, -dy, -length, .748f, .008f, sideLight);
    }

    private static void disc(VertexConsumer out, Matrix4f m, float z, float radius, int light) {
        if (light <= 0) return;
        vertex(out, m, -radius, -radius, z, .752f, .008f, light);
        vertex(out, m,  radius, -radius, z, .998f, .008f, light);
        vertex(out, m,  radius,  radius, z, .998f, .992f, light);
        vertex(out, m, -radius,  radius, z, .752f, .992f, light);
    }

    private static void vertex(VertexConsumer out, Matrix4f m, float x, float y, float z, float u, float v, int light) {
        out.vertex(m, x, y, z).uv(u, v).color(light, light, light, light).endVertex();
    }
}
