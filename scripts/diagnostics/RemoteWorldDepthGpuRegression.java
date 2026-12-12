package org.ywzj.rvp.client.render.remotevisibility;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhProjectionMath;
import org.ywzj.rvp.client.render.RVP_GlStateSync;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.FarPlaneDemand;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.ProjectionPlan;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** 隐藏窗口中执行生产投影作用域、普通离屏入口和正式 GLSL；不把独立 GPU 结果当实机验收。 */
public final class RemoteWorldDepthGpuRegression {
    /** 原世界投影，反例参数不代表玩家设置。 */
    private static final Matrix4f WORLD = perspective(.05F, 512);
    /** 约 4096 格远平面的实际生产计划。 */
    private static final ProjectionPlan REMOTE = RVP_RemoteVehicleProjection.plan(WORLD,
            List.of(new FarPlaneDemand(4080, 0))).orElseThrow();
    /** 原世界空背景颜色。 */
    private static final float[] BACKGROUND = {.05F, .1F, .2F};
    /** 测试自有的世界 FBO、颜色、深度。 */
    private static int worldFramebuffer, worldColor, worldDepth;
    /** 测试几何程序及 VAO，只负责生成片元，遮挡和合成全部交给生产入口。 */
    private static int geometryProgram, geometryVao;
    /** 当前测试世界的像素边长。 */
    private static int size;
    /** 当前测试世界的深度格式，覆盖原版及常见带模板附件。 */
    private static int worldDepthFormat = GL30.GL_DEPTH_COMPONENT32F;
    /** 正式 shader 的诊断实例，运行结束关闭。 */
    private static ShaderInstance seedShader, compositeShader;

    public static void main(String[] args) throws Exception {
        require(GLFW.glfwInit(), "GLFW initialization");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 2);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        long window = GLFW.glfwCreateWindow(32, 32, "RVP ordinary remote depth regression", 0, 0);
        require(window != 0, "hidden OpenGL context");
        try {
            GLFW.glfwMakeContextCurrent(window);
            GL.createCapabilities();
            RenderSystem.initRenderThread();
            System.out.println("GPU=" + GL11.glGetString(GL11.GL_RENDERER));
            geometryProgram = program();
            geometryVao = GL30.glGenVertexArrays();
            loadProductionShaders(Path.of(args[0]));
            int failures = 0;
            for (String name : List.of("wall120-object130", "no-wall130", "beyond-world-far",
                    "in-front110", "two-layers", "color-only-flame", "color-only-particle",
                    "multiple-transparent-layers", "external-samplers", "cross-stage", "new-world-occluder",
                    "particle-batch-exception", "retained-far", "depth24-stencil", "viewport-offset",
                    "particles-target-switch", "invalid-projection", "state-and-exception", "resize-and-release",
                    "thermal-depth-replay",
                    "high-ammo-model", "high-ammo-particles", "high-ammo-cross-stage", "particle-only-source")) {
                try {
                    reset(16);
                    switch (name) {
                        case "wall120-object130" -> {
                            wall(120); remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true));
                            color(.35F, .35F, .35F);
                        }
                        case "no-wall130" -> {
                            remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true)); color(1, 0, 0);
                        }
                        case "beyond-world-far" -> {
                            remote(REMOTE, () -> geometry(2048, 1, 0, 0, 1, true)); color(1, 0, 0);
                        }
                        case "in-front110" -> {
                            wall(120); remote(REMOTE, () -> geometry(110, 1, 0, 0, 1, true)); color(1, 0, 0);
                        }
                        case "two-layers" -> {
                            remote(REMOTE, () -> {
                                geometry(130, 1, 0, 0, 1, true); geometry(150, 0, 1, 0, 1, true);
                            }); color(1, 0, 0);
                        }
                        case "color-only-flame", "color-only-particle" -> {
                            wall(120); float wallDepth = depth();
                            remote(REMOTE, () -> geometry(130, 1, 0, 0, .5F, false));
                            color(.35F, .35F, .35F);
                            require(Float.floatToIntBits(wallDepth) == Float.floatToIntBits(depth()), "color-only draw changed world depth");
                            remote(REMOTE, () -> geometry(110, 1, 0, 0, .5F, false));
                            color(.675F, .175F, .175F);
                            require(Float.floatToIntBits(wallDepth) == Float.floatToIntBits(depth()), "foreground color-only effect wrote depth");
                            reset(16);
                            remote(REMOTE, () -> geometry(2048, 1, 0, 0, .5F, false));
                            color(.525F, .05F, .1F);
                            require(Math.abs(depth() - 1) < .000001F, "color-only effect fabricated depth");
                        }
                        case "cross-stage" -> crossStage();
                        case "multiple-transparent-layers" -> {
                            remote(REMOTE, () -> {
                                geometry(2048, 1, 0, 0, .5F, false);
                                geometry(2048, 1, 0, 0, .5F, false);
                            }); color(.7625F, .025F, .05F);
                        }
                        case "external-samplers" -> externalSamplers();
                        case "depth24-stencil" -> {
                            for (int format : List.of(GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT24,
                                    GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8)) {
                                worldDepthFormat = format;
                                reset(16); wall(120); remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true)); color(.35F, .35F, .35F);
                            }
                            worldDepthFormat = GL30.GL_DEPTH_COMPONENT32F;
                        }
                        case "viewport-offset" -> {
                            reset(32); GL11.glViewport(3, 4, 16, 16);
                            wall(120); remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true)); color(.35F, .35F, .35F);
                        }
                        case "particles-target-switch" -> particlesTargetSwitch();
                        case "thermal-depth-replay" -> thermalDepthReplay();
                        case "invalid-projection" -> {
                            String original = state();
                            try {
                                RVP_RemoteWorldRenderPass.render(new Matrix4f(), REMOTE, new Camera(), () -> { throw new AssertionError("invalid projection drew"); });
                                throw new AssertionError("invalid projection accepted");
                            } catch (IllegalArgumentException expected) { require(original.equals(state()), "invalid projection modified state"); }
                        }
                        case "particle-batch-exception" -> {
                            BufferBuilder builder = Tesselator.getInstance().getBuilder();
                            for (int vertices : List.of(0, 1, 4)) {
                                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
                                for (int i = 0; i < vertices; i++) builder.vertex(0, 0, 0).endVertex();
                                RVP_RemoteAmmoVisualRenderer.discardParticleBatch();
                                require(!builder.building(), "partial particle batch still building");
                            }
                            remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true)); color(1, 0, 0);
                        }
                        case "retained-far" -> {
                            remote(REMOTE, () -> geometry(2000, 1, 0, 0, 1, true));
                            ProjectionPlan shortBatch = RVP_RemoteVehicleProjection.plan(WORLD,
                                    List.of(new FarPlaneDemand(800, 0, 800))).orElseThrow();
                            remote(shortBatch, () -> { });
                            remote(distantParticlePlan(), () -> geometry(3000, 0, 0, 1, .5F, false)); color(1, 0, 0);
                        }
                        case "new-world-occluder" -> {
                            remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true));
                            wall(120);
                            remote(REMOTE, () -> geometry(140, 0, 1, 0, 1, true)); color(.35F, .35F, .35F);
                        }
                        case "state-and-exception" -> stateRestoration();
                        case "resize-and-release" -> {
                            remote(REMOTE, () -> geometry(2048, 1, 0, 0, 1, true));
                            reset(32); remote(REMOTE, () -> geometry(2048, 0, 1, 0, 1, true)); color(0, 1, 0);
                            RVP_RemoteWorldRenderPass.release();
                            require(GL11.glIsTexture(worldColor) && GL11.glIsTexture(worldDepth), "released borrowed world textures");
                            reset(16); remote(REMOTE, () -> geometry(2048, 1, 0, 0, 1, true)); color(1, 0, 0);
                        }
                        case "high-ammo-model" -> highAmmoModel();
                        case "high-ammo-particles" -> highAmmoParticles();
                        case "high-ammo-cross-stage" -> highAmmoCrossStage();
                        case "particle-only-source" -> particleOnlySource();
                    }
                    require(GL11.glGetError() == GL11.GL_NO_ERROR, "OpenGL error");
                    System.out.println("PASS " + name);
                } catch (Throwable failure) {
                    failures++;
                    System.out.println("FAIL " + name + ": " + failure);
                    failure.printStackTrace(System.out);
                }
            }
            require(failures == 0, failures + " ordinary remote GPU regressions failed");
            System.out.println("PASS all ordinary remote depth regressions; OpenGL error=0");
        } finally {
            RVP_RemoteWorldRenderPass.release();
            if (seedShader != null) seedShader.close();
            if (compositeShader != null) compositeShader.close();
            releaseWorld();
            GL20.glDeleteProgram(geometryProgram);
            GL30.glDeleteVertexArrays(geometryVao);
            GLFW.glfwDestroyWindow(window);
            GLFW.glfwTerminate();
        }
    }

    /** 模拟本体复制主深度再重画白热斜面；逐像素检查自遮挡和前景遮挡，包含冷启动/缩放。 */
    private static void thermalDepthReplay() throws Exception {
        int originalFormat = worldDepthFormat;
        try {
            int side = 128;
            for (int format : List.of(GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT24,
                    GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_COMPONENT32F, GL30.GL_DEPTH32F_STENCIL8)) {
                worldDepthFormat = format;
                // 每次换尺寸强制重新分配远景附件，覆盖只含深度的绘制端遗留在绑定点的情况。
                reset(side += 16);
                geometry(.7F, 1, 1, 1, 1, true, .052F);
                RVP_GlStateSync.scissor(true);
                GL11.glScissor(0, 0, size / 4, size);
                wall(.16F);
                RVP_GlStateSync.scissor(false);
                // 调用真实远景播种和合成，远处几何不能改写近景遮挡。
                remote(REMOTE, () -> {
                    for (int i = 0; i < 12; ++i) geometry(1990 + i, 0, 1, 0, 1, true);
                });
                require(GL11.glGetError() == GL11.GL_NO_ERROR, "remote depth copy failed, format=" + format);
                int main = worldFramebuffer, color = worldColor, depth = worldDepth;
                try {
                    createWorld(size, new float[]{0, 0, 0});
                    RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main);
                    GL30.glBlitFramebuffer(0, 0, size, size, 0, 0, size, size, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
                    RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, worldFramebuffer);
                    geometry(.7F, 1, 1, 1, 1, true, .052F);
                    float[] pixels = new float[size * size];
                    GL11.glReadPixels(0, 0, size, size, GL11.GL_RED, GL11.GL_FLOAT, pixels);
                    int missing = 0, throughWall = 0;
                    for (int i = 0; i < pixels.length; ++i) {
                        if (i % size < size / 4) {
                            if (pixels[i] > .5F) ++throughWall;
                        } else if (pixels[i] < .5F) ++missing;
                    }
                    require(missing == 0 && throughWall == 0, "format=" + format
                            + " missing=" + missing + " throughWall=" + throughWall);
                } finally {
                    releaseWorld();
                    worldFramebuffer = main;
                    worldColor = color;
                    worldDepth = depth;
                    RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, main);
                }
            }
        } finally {
            worldDepthFormat = originalFormat;
        }
    }

    /** 使用普通弹体生产位置需求，不借用虚拟来源、同帧远载具或历史大 far。 */
    private static List<FarPlaneDemand> highAmmoDemands() {
        Vec3 displayed = new Vec3(4000, 1200, 0);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 0, 4000, 1200, 0, 0, 1, 0);
        var entries = List.of(new RVP_RemoteAmmoVisualRenderer.AmmoRenderEntry(null, displayed, false));
        // 调用真实需求生成入口，记录位置与渲染器随后消费的位置完全相同。
        var demands = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDemands(Vec3.ZERO, view, entries);
        double distance = RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(
                RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDistance(Vec3.ZERO, entries), 0, 0, false);
        require(Math.abs(demands.get(0).cameraDistance() - distance) < .001, "ordinary sampled position diverged");
        ProjectionPlan model = RVP_RemoteVehicleProjection.plan(WORLD, demands).orElseThrow();
        require(model.offscreenFarPlane() >= distance + 32 + RVP_RemoteVehicleProjection.SAFETY_MARGIN,
                "actual float projection does not cover high ammo bounds and margin");
        Frustum finalFrustum = new Frustum(view, model.offscreenProjection());
        finalFrustum.prepare(0, 0, 0);
        require(finalFrustum.isVisible(AABB.ofSize(displayed, 4, 4, 4)), "high ammo culled by final model frustum");
        return demands;
    }

    /** 空背景高空模型实际可见，原世界前景依旧能够遮挡。 */
    private static void highAmmoModel() throws Exception {
        List<FarPlaneDemand> demands = highAmmoDemands();
        float distance = (float) demands.get(0).cameraDistance();
        ProjectionPlan model = RVP_RemoteVehicleProjection.plan(WORLD, demands).orElseThrow();
        RVP_RemoteWorldRenderPass.render(WORLD, model, new Camera(), () -> geometry(distance, 1, 0, 0, 1, true));
        color(1, 0, 0);
        reset(16); wall(120);
        RVP_RemoteWorldRenderPass.render(WORLD, model, new Camera(), () -> geometry(distance, 1, 0, 0, 1, true));
        color(.35F, .35F, .35F);
    }

    /** 模型和远粒子读取同一实际需求，远粒子也不能落回旧 4096 距离。 */
    private static void highAmmoParticles() throws Exception {
        List<FarPlaneDemand> demands = highAmmoDemands();
        float distance = (float) demands.get(0).cameraDistance();
        ProjectionPlan model = RVP_RemoteVehicleProjection.plan(WORLD, demands).orElseThrow();
        ProjectionPlan particles = RVP_RemoteVehicleProjection.planDistantParticles(WORLD, demands).orElseThrow();
        require(model.requiredFarPlane() == particles.requiredFarPlane(), "model/particle demand diverged");
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(distance, 0, 0, 1, .5F, false));
        color(.025F, .05F, .6F);
        reset(16); wall(120);
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(distance, 0, 0, 1, .5F, false));
        color(.35F, .35F, .35F);
    }

    /** 不提交任何普通模型，只经生产来源标记和冻结位置需求进入既有远粒子通道。 */
    private static void particleOnlySource() throws Exception {
        Vec3 displayed = new Vec3(0, 0, -700);
        var entries = List.of(new RVP_RemoteAmmoVisualRenderer.AmmoRenderEntry(null, displayed, false));
        require(RVP_RemoteAmmoVisualRenderer.needsParticleProjection(!entries.isEmpty(), false, false),
                "particle source lost because it submitted no model geometry");
        var demands = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDemands(Vec3.ZERO, new Matrix4f(), entries);
        ProjectionPlan particles = RVP_RemoteVehicleProjection.planDistantParticles(WORLD, demands).orElseThrow();
        require(particles.offscreenFarPlane() >= 748, "particle-only frozen position not covered");
        // 诊断片元只提供输入，投影、前景遮挡、混合和合回仍走正式通道及 shader。
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(700, 0, 0, 1, .5F, false));
        color(.025F, .05F, .6F);
        reset(16); wall(120);
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(700, 0, 0, 1, .5F, false));
        color(.35F, .35F, .35F);
    }

    /** 新需求跨模型、短批次和粒子阶段后仍保留高空模型的远端深度。 */
    private static void highAmmoCrossStage() throws Exception {
        List<FarPlaneDemand> demands = highAmmoDemands();
        float distance = (float) demands.get(0).cameraDistance();
        ProjectionPlan model = RVP_RemoteVehicleProjection.plan(WORLD, demands).orElseThrow();
        ProjectionPlan particles = RVP_RemoteVehicleProjection.planDistantParticles(WORLD, demands).orElseThrow();
        RVP_RemoteWorldRenderPass.render(WORLD, model, new Camera(), () -> geometry(distance, 1, 0, 0, 1, true));
        ProjectionPlan shortBatch = RVP_RemoteVehicleProjection.plan(WORLD, List.of(new FarPlaneDemand(800, 0, 800))).orElseThrow();
        RVP_RemoteWorldRenderPass.render(WORLD, shortBatch, new Camera(), () -> { });
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(distance + 1, 0, 0, 1, .5F, false));
        color(1, 0, 0);
        RVP_RemoteWorldRenderPass.render(WORLD, particles, new Camera(), () -> geometry(distance - 1, 0, 0, 1, .5F, false));
        color(.5F, 0, .5F);
    }

    /** 不同 near/far 的载具、弹体、粒子连续提交，必须保留原 far 外的真实遮挡次序。 */
    private static void crossStage() throws Exception {
        ProjectionPlan vehicle = RVP_RemoteVehicleProjection.plan(WORLD,
                List.of(new FarPlaneDemand(4080, 0, 1000))).orElseThrow();
        remote(vehicle, () -> geometry(1000, 1, 0, 0, 1, true));
        remote(REMOTE, () -> geometry(1200, 0, 1, 0, 1, true));
        ProjectionPlan particles = distantParticlePlan();
        remote(particles, () -> geometry(1100, 0, 0, 1, .5F, false)); color(1, 0, 0);
        remote(particles, () -> geometry(900, 0, 0, 1, .5F, false)); color(.5F, 0, .5F);
        reset(16);
        remote(vehicle, () -> geometry(1200, 1, 0, 0, 1, true));
        remote(REMOTE, () -> geometry(1000, 0, 1, 0, 1, true)); color(0, 1, 0);
        remote(particles, () -> geometry(1100, 0, 0, 1, .5F, false)); color(0, 1, 0);
    }

    /** 外部的 mipmap sampler 不能破坏自有 mip0 深度/颜色采样，结束后必须原样恢复。 */
    private static void externalSamplers() throws Exception {
        int[] samplers = new int[3];
        try {
            for (int unit = 0; unit < samplers.length; unit++) {
                samplers[unit] = GL33.glGenSamplers();
                GL33.glSamplerParameteri(samplers[unit], GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
                GL33.glBindSampler(unit, samplers[unit]);
            }
            wall(120); remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true)); color(.35F, .35F, .35F);
            for (int unit = 0; unit < samplers.length; unit++) {
                require(GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, unit) == samplers[unit], "external sampler leakage");
            }
        } finally {
            for (int unit = 0; unit < samplers.length; unit++) { GL33.glBindSampler(unit, 0); GL33.glDeleteSamplers(samplers[unit]); }
        }
    }

    /** 模拟 Fabulous 在两阶段之间换成透明 particlesTarget；历史远深度不能因 FBO 更换丢失。 */
    private static void particlesTargetSwitch() throws Exception {
        remote(REMOTE, () -> geometry(1000, 1, 0, 0, 1, true));
        int main = worldFramebuffer, mainColor = worldColor, mainDepth = worldDepth;
        try {
            createWorld(16, new float[]{0, 0, 0});
            RVP_GlStateSync.depthMask(true); GL11.glClearColor(0, 0, 0, 0); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, worldFramebuffer);
            GL30.glBlitFramebuffer(0, 0, size, size, 0, 0, size, size, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, worldFramebuffer);
            remote(distantParticlePlan(), () -> geometry(1100, 0, 0, 1, .5F, false)); color(0, 0, 0);
            remote(distantParticlePlan(), () -> geometry(900, 0, 0, 1, .5F, false)); color(0, 0, .5F);
        } finally {
            releaseWorld(); worldFramebuffer = main; worldColor = mainColor; worldDepth = mainDepth;
            RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, main);
        }
    }

    /** 调用实际粒子计划，让裁剪面与生产接入保持一致。 */
    private static ProjectionPlan distantParticlePlan() {
        return RVP_RemoteVehicleProjection.planDistantParticles(WORLD,
                List.of(new FarPlaneDemand(4080, 0))).orElseThrow();
    }

    /** 在实际生产调用的正常/异常分支核对 GL、viewport、投影和雾，随后再走引擎缓存入口。 */
    private static void stateRestoration() throws Exception {
        GL11.glViewport(0, 0, size, size);
        RVP_GlStateSync.scissor(true); GL11.glScissor(1, 2, 10, 11);
        RVP_GlStateSync.depthTest(true); RVP_GlStateSync.depthFunction(GL11.GL_GREATER);
        RVP_GlStateSync.depthMask(false); RVP_GlStateSync.blend(true);
        RVP_GlStateSync.blendFunction(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        GL20.glBlendEquationSeparate(GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_FUNC_ADD);
        String original = state(); Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        float fogEnd = RenderSystem.getShaderFogEnd();
        remote(REMOTE, () -> geometry(130, 1, 0, 0, 1, true));
        require(original.equals(state()), "normal GL state leakage\nbefore=" + original + "\nafter=" + state());
        try {
            remote(REMOTE, () -> { geometry(130, 1, 0, 0, 1, true); throw new IllegalStateException("synthetic draw failure"); });
            throw new AssertionError("render exception swallowed");
        } catch (IllegalStateException expected) { require(expected.getMessage().equals("synthetic draw failure"), expected.toString()); }
        require(original.equals(state()), "exception GL state leakage");
        require(projection.equals(RenderSystem.getProjectionMatrix()), "projection leakage");
        require(fogEnd == RenderSystem.getShaderFogEnd(), "fog leakage");
        RenderSystem.depthMask(true);
        require(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK), "stale Minecraft depth cache");
    }

    /** 直接调用生产普通通道；诊断没有另一套深度换算或合成算法。 */
    private static void remote(ProjectionPlan plan, Runnable draw) throws Exception {
        RVP_RemoteWorldRenderPass.render(WORLD, plan, new Camera(), draw);
    }

    /** 只读加载真实 ShaderInstance；反射仅注入诊断实例，不替换生产深度算法。 */
    private static void loadProductionShaders(Path root) throws Exception {
        PathPackResources pack = new PathPackResources("rvp-remote-depth-regression", root.resolve("src/main/resources"), false);
        ResourceProvider provider = id -> {
            Path file = root.resolve("src/main/resources/assets").resolve(id.getNamespace()).resolve(id.getPath());
            return Files.isRegularFile(file) ? Optional.of(new Resource(pack, () -> Files.newInputStream(file))) : Optional.empty();
        };
        seedShader = new ShaderInstance(provider, ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "remote_depth_seed"), DefaultVertexFormat.POSITION);
        compositeShader = new ShaderInstance(provider, ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "remote_world_composite"), DefaultVertexFormat.POSITION);
        for (var entry : List.of(new Object[]{"depthSeedShader", seedShader}, new Object[]{"compositeShader", compositeShader})) {
            Field field = RVP_RemoteWorldRenderPass.class.getDeclaredField((String) entry[0]); field.setAccessible(true); field.set(null, entry[1]);
        }
    }

    /** 重新建立测试世界；只清测试自有附件，并显式开始新生产帧。 */
    private static void reset(int requestedSize) throws Exception {
        releaseWorld(); createWorld(requestedSize, BACKGROUND);
        RenderSystem.setProjectionMatrix(WORLD, VertexSorting.DISTANCE_TO_ORIGIN);
        RVP_RemoteWorldRenderPass.beginFrame();
    }

    /** 创建一个测试附件目标；可在同一生产帧中模拟 main→particlesTarget 的切换。 */
    private static void createWorld(int requestedSize, float[] background) {
        size = requestedSize;
        worldColor = texture(false); worldDepth = texture(true); worldFramebuffer = GL30.glGenFramebuffers();
        RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, worldFramebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, worldColor, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, worldDepth, 0);
        require(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE, "world framebuffer");
        GL11.glViewport(0, 0, size, size); RVP_GlStateSync.scissor(false); RVP_GlStateSync.colorMask(true, true, true, true);
        RVP_GlStateSync.depthMask(true); GL11.glClearDepth(1);
        GL11.glClearColor(background[0], background[1], background[2], 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    /** 用原世界投影绘制前景，不能清世界深度来满足后续断言。 */
    private static void wall(float distance) { geometry(distance, .35F, .35F, .35F, 1, true); }

    /** 只生成片元，深度由当前生产作用域的实际投影编码；不在诊断里实现深度转换。 */
    private static void geometry(float distance, float r, float g, float b, float alpha, boolean writeDepth) {
        geometry(distance, r, g, b, alpha, writeDepth, 0);
    }

    /** 热重绘用非零斜率覆盖不同的深度舍入位置，原有场景仍为等深平面。 */
    private static void geometry(float distance, float r, float g, float b, float alpha, boolean writeDepth, float slope) {
        RVP_GlStateSync.depthTest(true); RVP_GlStateSync.depthFunction(GL11.GL_LEQUAL); RVP_GlStateSync.depthMask(writeDepth);
        RVP_GlStateSync.colorMask(true, true, true, true); RVP_GlStateSync.cull(false); RVP_GlStateSync.blend(alpha < 1);
        // 调用与实际 ParticleRenderType 相同的默认混合，Alpha 为 ONE/ZERO，不能伪造累计覆盖率。
        RenderSystem.defaultBlendFunc();
        RVP_GlStateSync.blendFunction(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GL20.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        RVP_GlStateSync.useProgram(geometryProgram); GL30.glBindVertexArray(geometryVao);
        GL20.glUniform1f(GL20.glGetUniformLocation(geometryProgram, "RawDepth"),
                RVP_DhProjectionMath.projectViewZToDepth(RenderSystem.getProjectionMatrix(), -distance));
        GL20.glUniform1f(GL20.glGetUniformLocation(geometryProgram, "Slope"), slope);
        GL20.glUniform4f(GL20.glGetUniformLocation(geometryProgram, "Color"), r, g, b, alpha);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    /** 回读最终世界像素，并检查像素的颜色而不是只检查 draw 调用成功。 */
    private static void color(float r, float g, float b) {
        float[] actual = new float[4]; GL11.glReadPixels(size / 2, size / 2, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, actual);
        require(Math.abs(actual[0] - r) < .012F && Math.abs(actual[1] - g) < .012F && Math.abs(actual[2] - b) < .012F,
                "expected=" + Arrays.toString(new float[]{r, g, b}) + " actual=" + Arrays.toString(actual));
    }

    /** 回读世界深度，用于证明只写颜色的效果没有制造遮挡面。 */
    private static float depth() { float[] value = new float[1]; GL11.glReadPixels(size / 2, size / 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value); return value[0]; }

    /** 捕获本回归会触碰的实际 GL 状态。 */
    private static String state() {
        int[] viewport = new int[4], scissor = new int[4]; GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport); GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
        return GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) + "/" + GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
                + Arrays.toString(viewport) + Arrays.toString(scissor) + GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
                + GL11.glIsEnabled(GL11.GL_DEPTH_TEST) + "/" + GL11.glGetInteger(GL11.GL_DEPTH_FUNC) + GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
                + GL11.glIsEnabled(GL11.GL_BLEND) + "/" + GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB) + "/" + GL11.glGetInteger(GL14.GL_BLEND_DST_RGB)
                + "/" + GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA) + "/" + GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)
                + "/" + GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB) + "/" + GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA)
                + "/" + GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) + "/" + GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
    }

    /** 创建本测试自有的 RGBA8 或 DEPTH32F 纹理。 */
    private static int texture(boolean depth) {
        int texture = GL11.glGenTextures(); RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0); RVP_GlStateSync.bindTexture2D(texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        boolean stencil = depth && (worldDepthFormat == GL30.GL_DEPTH24_STENCIL8 || worldDepthFormat == GL30.GL_DEPTH32F_STENCIL8);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, depth ? worldDepthFormat : GL11.GL_RGBA8, size, size, 0,
                stencil ? GL30.GL_DEPTH_STENCIL : depth ? GL11.GL_DEPTH_COMPONENT : GL11.GL_RGBA,
                worldDepthFormat == GL30.GL_DEPTH32F_STENCIL8 && depth ? GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                        : stencil ? GL30.GL_UNSIGNED_INT_24_8 : GL11.GL_FLOAT, 0L);
        return texture;
    }

    /** 删除测试资源；生产 release 不负责这些借用的对象。 */
    private static void releaseWorld() { GL30.glDeleteFramebuffers(worldFramebuffer); GL11.glDeleteTextures(worldColor); GL11.glDeleteTextures(worldDepth); }
    /** 构造测试投影，不实现深度换算。 */
    private static Matrix4f perspective(float near, float far) { return new Matrix4f().perspective((float) Math.toRadians(70), 1, near, far); }
    /** 编译只负责片元生成的诊断几何 shader。 */
    private static int program() {
        int vertex = shader(GL20.GL_VERTEX_SHADER, "#version 150\nuniform float RawDepth;uniform float Slope;void main(){vec2 p=vec2((gl_VertexID==1)?3.0:-1.0,(gl_VertexID==2)?3.0:-1.0);gl_Position=vec4(p,RawDepth*2.0-1.0+Slope*(p.x+.5*p.y),1);}");
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, "#version 150\nuniform vec4 Color;out vec4 fragColor;void main(){fragColor=Color;}");
        int result = GL20.glCreateProgram(); GL20.glAttachShader(result, vertex); GL20.glAttachShader(result, fragment); GL20.glLinkProgram(result);
        require(GL20.glGetProgrami(result, GL20.GL_LINK_STATUS) != 0, GL20.glGetProgramInfoLog(result));
        GL20.glDeleteShader(vertex); GL20.glDeleteShader(fragment); return result;
    }
    /** 编译失败即中止，不把无效程序产生的空画面当遮挡通过。 */
    private static int shader(int type, String source) { int shader = GL20.glCreateShader(type); GL20.glShaderSource(shader, source); GL20.glCompileShader(shader); require(GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != 0, GL20.glGetShaderInfoLog(shader)); return shader; }
    /** 失败立即中止当前用例。 */
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
