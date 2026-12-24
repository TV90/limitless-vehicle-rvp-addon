package org.ywzj.rvp.client.light;

import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_LightingConfig;
import org.ywzj.rvp.light.RVP_RocketPlumeParameters;
import org.ywzj.rvp.light.RVP_LightRuntimeTuning;
import org.ywzj.rvp.light.RVP_LightRuntimeTuning.Group;
import org.ywzj.rvp.light.RVP_LightRuntimeTuning.Parameter;
import static org.ywzj.rvp.light.RVP_RocketPlumeRuntimeTuning.Parameter.*;
import org.ywzj.rvp.weapon.visual.RVP_PressureWaveGeometry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 独立定向喷焰程序；复用同帧近景/DH 输入和光晕，只绘制每条喷流的屏幕包围区域。 */
final class RVP_RocketPlumePass {
    /** 由 Minecraft 资源重载持有的程序；不缓存或改写光影包的程序。 */
    private static ShaderInstance shader;
    /** 新增的显示 LOD 变体；只改变喷焰显示模式的采样步数，原程序保留用于光照/光晕与回退。 */
    private static ShaderInstance lodShader;

    private RVP_RocketPlumePass() { }

    /** 在现有 Forge 着色器注册事件中加入 RVP 自有程序，不添加 Mixin。 */
    static void register(RegisterShadersEvent event) throws IOException {
        shader = null;
        lodShader = null;
        // 调用另名的独立橙晕程序，保留旧版资源，喷流几何和深度来源继续共用。
        event.registerShader(new ShaderInstance(event.getResourceProvider(), RVP_MOD.modLocation("rocket_plume_ranges"),
                DefaultVertexFormat.POSITION), loaded -> shader = loaded);
        // 新增轻量变体只用于显示模式 LOD，不覆盖原程序资源。
        event.registerShader(new ShaderInstance(event.getResourceProvider(), RVP_MOD.modLocation("rocket_plume_ranges_lod"),
                DefaultVertexFormat.POSITION), loaded -> lodShader = loaded);
    }

    /** 新程序可用、代码总开关开启且客户端配置允许喷焰时，才申请相关逐帧工作。 */
    static boolean available() {
        return shader != null && RVP_RocketPlumeParameters.ENABLED && RVP_LightingConfig.plumeEnabled();
    }

    /** 包围完整喷流并补足极远处的像素覆盖，不按环境灯距离截掉可见的远端发动机。 */
    static RVP_PressureWaveGeometry.Bounds bounds(RVP_RocketPlume plume, Matrix4f view,
            Matrix4f projection, Vec3 camera, int height) {
        // 调用几何和广域光晕两种包围框并取并集，光晕还在画面内时不能按细尾焰剔除整条输入。
        var shape = shapeBounds(plume, view, projection, camera, height);
        // 调用光晕开关：关闭时只按真实喷流范围裁剪，不再为不可见的外圈扩大作用域。
        if (!RVP_LightingConfig.bloomEnabled() || !RVP_LightingConfig.missileHaloEnabled()) { return shape; }
        var halo = haloBounds(plume, view, projection, camera);
        if (shape == null) { return halo; }
        if (halo == null) { return shape; }
        return new RVP_PressureWaveGeometry.Bounds(Math.min(shape.left(), halo.left()),
                Math.min(shape.bottom(), halo.bottom()), Math.max(shape.right(), halo.right()), Math.max(shape.top(), halo.top()));
    }

    /** 原喷流范围仍使用实际长宽；广域光晕不能让二十步喷焰采样扩大到整屏。 */
    static RVP_PressureWaveGeometry.Bounds shapeBounds(RVP_RocketPlume plume, Matrix4f view,
            Matrix4f projection, Vec3 camera, int height) {
        Vector3f center = viewPosition(plume.center(), view, camera);
        float pixelRadius = 4F * Math.abs(center.z) / Math.max(height * Math.abs(projection.m11()), 0.0001F);
        return RVP_PressureWaveGeometry.screenBounds(projection, center.x, center.y, center.z,
                plume.boundRadius() + pixelRadius);
    }

    /** 以实际喷口为中心投影世界半径，距离/FOV/窗口变化时自动改变像素覆盖。 */
    static RVP_PressureWaveGeometry.Bounds haloBounds(RVP_RocketPlume plume, Matrix4f view,
            Matrix4f projection, Vec3 camera) {
        Vector3f center = viewPosition(plume.position(), view, camera);
        if (center.z >= -0.0001F || plume.haloRadius() <= 0) { return null; }
        return RVP_PressureWaveGeometry.screenBounds(projection, center.x, center.y, center.z, plume.haloRadius());
    }

    /** 为显示专用帧计算每条喷焰需要复制的深度像素矩形（与绘制 scissor 同源，多留 1 像素）。 */
    static List<RVP_ScreenFrameResources.Region> depthRegions(List<RVP_RocketPlume> plumes, Matrix4f view,
                                                             Matrix4f projection, Vec3 camera, int width, int height) {
        if (plumes == null || plumes.isEmpty() || width <= 0 || height <= 0) {
            return List.of();
        }
        List<RVP_ScreenFrameResources.Region> regions = new ArrayList<>(plumes.size());
        for (RVP_RocketPlume plume : plumes) {
            RVP_PressureWaveGeometry.Bounds bounds = shapeBounds(plume, view, projection, camera, height);
            if (bounds == null) {
                continue;
            }
            int left = Math.max(0, (int) Math.floor((bounds.left() + 1) * 0.5 * width) - 3);
            int bottom = Math.max(0, (int) Math.floor((bounds.bottom() + 1) * 0.5 * height) - 3);
            int right = Math.min(width, (int) Math.ceil((bounds.right() + 1) * 0.5 * width) + 3);
            int top = Math.min(height, (int) Math.ceil((bounds.top() + 1) * 0.5 * height) + 3);
            if (right > left && top > bottom) {
                regions.add(new RVP_ScreenFrameResources.Region(left, bottom, right - left, top - bottom));
            }
        }
        return regions;
    }

    /** 按喷焰屏幕包围尺寸选择显示采样步数；近处大喷焰保持 20 步，小/远喷焰降低片元开销。 */
    static int displayRaySteps(RVP_RocketPlume plume, Matrix4f view, Matrix4f projection, Vec3 camera,
                               int width, int height) {
        RVP_PressureWaveGeometry.Bounds bounds = shapeBounds(plume, view, projection, camera, height);
        if (bounds == null) {
            return 20;
        }
        float pixelWidth = (bounds.right() - bounds.left()) * 0.5F * width;
        float pixelHeight = (bounds.top() - bounds.bottom()) * 0.5F * height;
        return rayStepsForScreenSize(Math.max(pixelWidth, pixelHeight));
    }

    /** 纯尺寸分档，供回归确认近处完整 20 步、远处逐级减少。 */
    static int rayStepsForScreenSize(float pixels) {
        if (!Float.isFinite(pixels) || pixels >= 96F) {
            return 20;
        }
        if (pixels >= 48F) {
            return 12;
        }
        if (pixels >= 20F) {
            return 8;
        }
        return 6;
    }

    /** 模式 1 合入 HDR/光晕输入，模式 2 叠加显示峰值；同一形状、同一深度裁剪。 */
    static void render(RVP_ScreenFrameResources frame, List<RVP_RocketPlume> plumes,
            Matrix4f view, Matrix4f projection, Vec3 camera, float time, int mode) {
        if (!available() || plumes.isEmpty()) { return; }
        // 调用导弹广域橙晕开关：关闭后喷焰不再写亮部输入，只保留显示模式的真实白热喷流，
        // 远处亚像素喷流因此不会再被光晕放大成固定像素亮斑。
        if (mode == 1 && !RVP_LightingConfig.missileHaloEnabled()) { return; }
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.PLUME)) {
            // 显示模式按配置优先使用轻量 LOD 着色器；光照/光晕模式保持原完整着色器。
            boolean lod = mode == 2 && RVP_LightingConfig.plumeLodEnabled() && lodShader != null;
            ShaderInstance target = lod ? lodShader : shader;
            // 调用共用场景上传，近景、DH、光影手持物使用与环境照明完全相同的配对矩阵。
            RVP_ScreenLightPass.uploadScene(target);
            target.safeGetUniform("OutputMode").set(mode);
            target.safeGetUniform("Time").set(time);
            // 调用光晕开关：关闭时远距喷流按真实尺寸缩小消失，不再保留固定像素亮斑。
            target.safeGetUniform("HaloEnabled").set(RVP_LightingConfig.missileHaloEnabled() ? 1 : 0);
            for (RVP_RocketPlume plume : plumes) {
                // 光晕范围为零时仅取消模糊来源，显示模式仍保留真实白热喷焰。
                if (mode == 1 && (plume.haloRadius() <= 0 || plume.haloStrength() <= 0)) { continue; }
                // 调用整条喷流的包围框，不要求喷口本身在屏幕内。
                RVP_PressureWaveGeometry.Bounds bounds = shapeBounds(plume, view, projection, camera, frame.height());
                if (bounds == null) { continue; }
                int steps = 20;
                if (lod) {
                    steps = displayRaySteps(plume, view, projection, camera, frame.width(), frame.height());
                    target.safeGetUniform("RaySteps").set(steps);
                }
                // 调用同一喷口、朝向、燃烧强度上传，细尾焰与广域光晕不能各自推算弹体姿态。
                uploadPlume(target, plume, view, camera, mode == 1);
                // 未使用可见度采样的模式也绑定有效外部输入，避免采样器别名指向正在写入的附件。
                target.setSampler("PlumeVisibility", frame.depth());
                frame.bind(mode == 1 ? frame.glowTarget() : frame.mainTarget(), frame.width(), frame.height());
                // 调用实际包围框裁剪，不额外执行离屏片元的二十次采样。
                scissor(frame, bounds);
                frame.profileRaySteps(steps);
                // 调用有限峰值合并或显示叠加，保持原世界 Alpha，不写深度，不读写同一颜色纹理。
                if (mode == 1) { frame.drawContribution(target); }
                else { frame.drawEmission(target); }
            }
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }
    }

    /** 先以一像素求可见发光比例，再绘制世界尺寸光晕；所有喷流共用一份小目标，不新增数量上限。 */
    static void renderHalos(RVP_ScreenFrameResources frame, List<RVP_RocketPlume> plumes,
            Matrix4f view, Matrix4f projection, Vec3 camera, float time) {
        // 调用客户端画质配置：导弹广域光圈默认关闭，关闭时保留喷焰核心与世界受光。
        if (!available() || !RVP_LightingConfig.bloomEnabled()
                || !RVP_LightingConfig.missileHaloEnabled() || plumes.isEmpty()) { return; }
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.PLUME_HALO)) {
            // 调用共享目标与矩阵输入，支持原版、DH、光影及组合路径。
            frame.ensurePlumeVisibility();
            RVP_ScreenLightPass.uploadScene(shader);
            shader.safeGetUniform("Time").set(time);
            // 本方法只在光晕开关打开时进入，可见度采样仍按完整喷流计算。
            shader.safeGetUniform("HaloEnabled").set(1);
            for (RVP_RocketPlume plume : plumes) {
                if (plume.haloStrength() <= 0) { continue; }
                var bounds = haloBounds(plume, view, projection, camera);
                if (bounds == null) { continue; }
                // 调用独立光晕快照；照亮范围和光晕范围分别调参，阶段仍仅改变亮度。
                // 调用光晕自身亮度作为可见度开关，预览核心先结束时仍能正确显示尚在淡出的光晕。
                uploadPlume(shader, plume, view, camera, true);
                // 可见度模式只写一像素；此时采样器指向近景深度，绝不读写自己的同一附件。
                shader.setSampler("PlumeVisibility", frame.depth());
                shader.safeGetUniform("OutputMode").set(3);
                frame.bind(frame.plumeVisibilityTarget(), 1, 1);
                // 一像素可见度最多7×3条视线，每条最多20步，不误记为一次普通喷流积分。
                frame.profileArea(1, 1, 7 * 3 * 20);
                frame.draw(shader);
                // 广域模式只读上一步结果；每像素不再重复二十步喷流采样或查询光源可见度。
                shader.setSampler("PlumeVisibility", frame.plumeVisibility());
                shader.safeGetUniform("OutputMode").set(4);
                frame.bind(frame.mainTarget(), frame.width(), frame.height());
                scissor(frame, bounds);
                // 广域光晕仅做一像素可见度读取，不把它误计为每像素20步体积采样。
                frame.profileRaySteps(0);
                frame.drawEmission(shader);
            }
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }
    }

    /** 上传真实几何、世界光晕半径与代码亮度；不把照明半径用作喷焰模型缩放。 */
    private static void uploadPlume(ShaderInstance target, RVP_RocketPlume plume, Matrix4f view, Vec3 camera, boolean glowSource) {
        // 调用同一份F8业务参数上传轮廓、分层、波纹及光晕；所有模式共用，避免可见度与画面不一致。
        target.safeGetUniform("PlumeShape").set(NOZZLE_WIDTH.value(), EXPANSION_POWER.value(), TIP_POWER.value(), AXIAL_FADE.value());
        target.safeGetUniform("PlumeLayers").set(ROOT_FADE.value(), CORE_WIDTH_SCALE.value(), CORE_EDGE_POWER.value(), OUTER_EDGE_POWER.value());
        target.safeGetUniform("PlumeMotion").set(ANIMATION_SPEED.value(), WAVE_STRENGTH.value(), WAVE_DENSITY.value(), SHOCK_DENSITY.value());
        target.safeGetUniform("PlumeShocks").set(SHOCK_CONTRAST.value(), SHOCK_SHARPNESS.value(), SHOCK_DRIFT.value(), CORE_FILL.value());
        target.safeGetUniform("PlumeCoreColor").set(CORE_RED.value(), CORE_GREEN.value(), CORE_BLUE.value());
        target.safeGetUniform("PlumeOuterColor").set(OUTER_RED.value(), OUTER_GREEN.value(), OUTER_BLUE.value());
        target.safeGetUniform("PlumeHaloColor").set(HALO_RED.value(), HALO_GREEN.value(), HALO_BLUE.value());
        target.safeGetUniform("PlumeHaloShape").set(HALO_FALLOFF.value(), HALO_EDGE_POWER.value());
        // 调用喷口附近的同帧环境亮度；显卡只对外围光晕使用，喷焰主体和可见度保持原值。
        target.safeGetUniform("PlumeAmbient").set(RVP_ScreenLightPass.ambientBrightness(plume.position()));
        Vector3f position = viewPosition(plume.position(), view, camera);
        Vector3f axis = view.transformDirection(new Vector3f((float) plume.direction().x,
                (float) plume.direction().y, (float) plume.direction().z)).normalize();
        target.safeGetUniform("PlumeOriginLength").set(position.x, position.y, position.z, plume.length());
        target.safeGetUniform("PlumeAxisRadius").set(axis.x, axis.y, axis.z, plume.radius());
        target.safeGetUniform("PlumeHaloRadius").set(plume.haloRadius());
        // 调用同一启停包络，映射后的核心、局部光晕和广域光晕均平滑显隐，避免 HDR 饱和吞掉淡出。
        target.safeGetUniform("PlumeTransition").set(plume.transition());
        // 模糊来源使用独立光晕亮度，直接显示和可见度采样仍使用喷焰本体亮度。
        float emissionStrength = glowSource ? plume.haloStrength() : plume.strength();
        // 调用会话亮度入口，只替换已有程序输入；阶段包络、二十步采样、遮挡和显示映射保持原算法。
        target.safeGetUniform("PlumeEmission").set(
                RVP_LightRuntimeTuning.get(Group.engine, Parameter.coreIntensity) * emissionStrength,
                RVP_LightRuntimeTuning.get(Group.engine, Parameter.haloIntensity) * emissionStrength, plume.seed(),
                RVP_LightRuntimeTuning.get(Group.bloom, Parameter.inputPeak));
        // 调用独立广域亮度；只乘一次推进阶段，不再借用外围橙焰的亮度。
        target.safeGetUniform("PlumeHaloIntensity").set(
                RVP_LightRuntimeTuning.get(Group.engine, Parameter.worldHaloIntensity) * plume.haloStrength());
    }

    /** 所有局部绘制共用保守矩形，视口仍为完整世界画面。 */
    private static void scissor(RVP_ScreenFrameResources frame, RVP_PressureWaveGeometry.Bounds bounds) {
        int x = Math.max(0, (int) Math.floor((bounds.left() + 1) * 0.5 * frame.width()) - 2);
        int y = Math.max(0, (int) Math.floor((bounds.bottom() + 1) * 0.5 * frame.height()) - 2);
        int right = Math.min(frame.width(), (int) Math.ceil((bounds.right() + 1) * 0.5 * frame.width()) + 2);
        int top = Math.min(frame.height(), (int) Math.ceil((bounds.top() + 1) * 0.5 * frame.height()) + 2);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(x, y, right - x, top - y);
        // 调用保守矩形工作量统计；程序喷流主积分每像素最多20步。
        frame.profileArea(right - x, top - y, 20);
        RVP_RenderPerformance.add(RVP_RenderMetric.ITEMS, 1);
    }

    /** 先用 double 相减，避免远世界坐标的喷焰抖动。 */
    private static Vector3f viewPosition(Vec3 position, Matrix4f view, Vec3 camera) {
        return view.transformPosition(new Vector3f((float) (position.x - camera.x),
                (float) (position.y - camera.y), (float) (position.z - camera.z)));
    }
}
