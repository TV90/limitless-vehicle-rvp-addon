package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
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
                // 前段保留激波纹理，后段逐渐收束到中心线，末列完全透明。
                double tail = Math.max(0, (t - .36) / .64);
                double radius = (0.69 + 0.035 * wave * (1 - tail)) * (1 - 0.42 * t)
                        * Math.max(.001, 1 - tail * tail);
                double r = v / radius;
                double edge = Math.min(1, (1 - Math.abs(v)) * 5);
                double fade = Math.pow(1 - t, .76) * edge;
                double envelope = Math.exp(-1.55 * r * r) * fade;
                double core = .55 * Math.exp(-4 * r * r - 8 * t) * edge;
                double cell = Math.exp(-2.2 * (1 + Math.cos(phase - 1.35 * r * r))) * fade;
                double rim = Math.exp(-34 * Math.pow(Math.abs(r) - 0.81, 2)) * fade;
                double pink = cell * Math.exp(-1.15 * r * r) * (1 - tail * tail);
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

    /** 外焰和局部热折射共用的点火进度。 */
    public static float jetProgress(float power) {
        return ramp((power - .40f) / .60f);
    }

    /**
     * 先收集世界画面的喷流顶点，待透明方块阶段完成后一次绘制，兼容延迟提交的实体批次。
     * 让加速渲染先写完机身深度，避免后提交的发动机底面覆盖发光片。
     * 热像重绘使用独立帧缓冲，仍在原通道内提交。
     */
    @Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
    public static final class WorldPass {
        private static boolean collecting;
        private static boolean started;
        private static final BufferBuilder VERTICES = new BufferBuilder(16384);
        private static final MultiBufferSource SOURCE = type -> {
            if (!started) {
                VERTICES.begin(type.mode(), type.format());
                started = true;
            }
            return VERTICES;
        };

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void stage(RenderLevelStageEvent event) {
            var stage = event.getStage();
            if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
                if (started) {
                    VERTICES.end().release();
                    started = false;
                }
                collecting = true;
            } else if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
                collecting = false;
            } else if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && started) {
                started = false;
                PLUME.end(VERTICES, com.mojang.blaze3d.vertex.VertexSorting.DISTANCE_TO_ORIGIN);
            }
        }
    }

    public static void submit(Matrix4f m, MultiBufferSource buffers, double distanceSq, float time, float power, float heightRatio) {
        draw(m, WorldPass.collecting ? WorldPass.SOURCE : buffers, distanceSq, time, power, heightRatio);
    }

    public static void draw(Matrix4f m, MultiBufferSource buffers, double distanceSq, float time, float power) {
        draw(m, buffers, distanceSq, time, power, 1f);
    }

    private static void draw(Matrix4f m, MultiBufferSource buffers, double distanceSq, float time, float power,
                             float heightRatio) {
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
        float jet = jetProgress(power);
        float view = z > 0 ? z * z / (transverse + z * z) : 0;
        if (view > .02f) {
            // 管底、喉部、出口均保留机体深度测试。斜视时收敛片遮住管内光，不向镜头偏移。
            int core = (int) (light * Math.min(1f, (view - .02f) * 4f));
            float near = Mth.clamp((4096f - (float) distanceSq) / 1600f, 0f, 1f);
            if (near > 0) {
                disc(out, m, heightRatio, 1.31f, .55f, (int) (core * near));
                disc(out, m, heightRatio, .72f, .53f, (int) (core * near * .65f * ramp((power - .13f) * 3f)));
            }
            disc(out, m, heightRatio, .20f, .51f, (int) (core * (1f - .49f * near)
                    * ramp((power - .26f * near) * 3.6f)));
            if (near > 0 && jet > 0) disc(out, m, heightRatio, -.16f * jet, .55f, (int) (core * near * jet * .36f));
        }
        if (jet <= 0 || transverse <= 1e-6f) return;
        float length = (6.2f + .08f * flicker) * jet;
        int sideLight = (int) (light * ramp(jet * 3f) * Math.min(1f, 8f * (1f - view)));
        if (sideLight == 0) return;
        // 椭圆截面沿视线法向的支撑点。侧视压低高度，俯视保持宽度。
        float h2 = heightRatio * heightRatio;
        float width = .78f / Mth.sqrt(y * y + h2 * x * x);
        float dx = -y * width, dy = x * h2 * width;
        // 根部收窄并接入管内，避免宽贴片切穿瓣片。加色混合不写深度，两个喷口互不遮挡。
        vertex(out, m, -.72f * dx, -.72f * dy, .20f, .002f, .008f, sideLight);
        vertex(out, m, .72f * dx, .72f * dy, .20f, .002f, .992f, sideLight);
        vertex(out, m, dx, dy, -length, .748f, .992f, sideLight);
        vertex(out, m, -dx, -dy, -length, .748f, .008f, sideLight);
    }

    private static void disc(VertexConsumer out, Matrix4f m, float heightRatio, float z, float radius, int light) {
        if (light <= 0) return;
        vertex(out, m, -radius, -radius * heightRatio, z, .752f, .008f, light);
        vertex(out, m,  radius, -radius * heightRatio, z, .998f, .008f, light);
        vertex(out, m,  radius,  radius * heightRatio, z, .998f, .992f, light);
        vertex(out, m, -radius,  radius * heightRatio, z, .752f, .992f, light);
    }

    private static void vertex(VertexConsumer out, Matrix4f m, float x, float y, float z, float u, float v, int light) {
        out.vertex(m, x, y, z).uv(u, v).color(light, light, light, light).endVertex();
    }
}
