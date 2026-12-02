package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.animation.BedrockAnimation;
import com.maydaymemory.mae.control.runner.AnimationContext;
import com.maydaymemory.mae.control.runner.AnimationRunner;
import com.maydaymemory.mae.control.runner.LoopingState;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState;
import org.ywzj.rvp.debug.RVP_DebugFlags;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.InternalAssets;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.resource.BedrockModelLoader;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

import static org.ywzj.vehicle.client.render.animation.util.PoseBlenders.BLENDER;

/**
 * Bedrock projectile draw for RVP {@link AmmoEntity} subclasses; fallback IDs match
 * {@link org.ywzj.vehicle.client.render.entity.weapon.MissileEntityRenderer} /
 * {@link org.ywzj.vehicle.client.render.entity.weapon.RocketEntityRenderer} /
 * {@link org.ywzj.vehicle.client.render.entity.weapon.AerialBombEntityRenderer}.
 */
public class RVP_BedrockProjectileEntityRenderer<T extends AmmoEntity> extends EntityRenderer<T> {

    private final ResourceLocation fallbackModel;
    private final ResourceLocation fallbackTexture;

    /**
     * [RVP] 尾焰动画 runner 缓存（客户端渲染线程访问）：每发弹客户端实例一个循环 runner，
     * 复用本体 {@code InternalAssets} 的火箭尾焰三件套（模型/动画/贴图，全局共享资源）。
     * 弱引用——弹体销毁后条目自动清理。不挂 RVP_BaseBullet 基类（避免公共类引客户端类型）。
     */
    private static final Map<RVP_BaseBullet, AnimationRunner> FLAME_RUNNERS = new WeakHashMap<>();
    /** 尾焰门控诊断去重表：记录每发弹体上一次输出的门控结论，状态翻转时才再输出（弱引用，弹体销毁自动清理）。 */
    private static final Map<RVP_BaseBullet, String> FLAME_DIAG_GATE = new WeakHashMap<>();
    /** 日志器：仅在 {@link RVP_DebugFlags#MOTOR_FLAME} 打开时输出门控诊断，正常游戏不产生日志。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 尾焰默认喷口偏移（实体空间，Z- 为弹尾）：未配置 engine_nozzle_offset 时的默认值。 */
    private static final Vec3 DEFAULT_NOZZLE_OFFSET = new Vec3(0.0D, 0.0D, -0.5D);
    /**
     * 尾焰默认缩放：未配置 {@code projectile_data.flame_scale} 时的默认值。
     * 语义同本体的 {@code caliber/1000}，即数值 ≈ 弹体直径（格）——尾焰模型自身直径约 3.09 格，
     * 缩放后约为弹径的 3 倍（与本体 PL-12 同比例）。
     * 2026-09-15 由 0.2 上调至 0.3：0.2 是本体 PL-12（未配 caliber，被钳制 200）的基准，
     * 对多数弹体偏细，整体观感偏小。
     */
    private static final float DEFAULT_FLAME_SCALE = 0.3f;

    /**
     * [RVP] 尾焰立即绘制缓冲（独立 immediate source，仅渲染线程访问）：
     * 若把 {@code RenderType.entityTranslucent} 顶点写进实体渲染主 bufferSource，会被推迟到
     * 粒子阶段<b>之后</b>的 translucent 统一 flush——绘制顺序变成"地形→实体→粒子烟浪→尾焰"，
     * 任何粒子烟（发射段地面烟浪等）都画在尾焰之前、无法半透明衰减它，尾焰隔着浓浓烟浪
     * 仍然全亮可见（2026-09-19 实机反馈"透过地面气浪还能看到尾焰、不像经过半透明处理"）。
     * 改走本独立 source + {@link #renderMotorFlame} 当场 endBatch：尾焰顶点在实体阶段内
     * 立即上屏（先于粒子阶段），后画的烟正常叠上来半透明衰减。
     * 尾焰只写颜色、保留前景深度测试：半透明火焰不能写成实体表面，否则屏幕光在喷口前读到
     * 火焰自己的深度，会把白热核心和橙色光晕当作被遮挡而裁掉。后画透明烟与火焰的混合
     * 继续依赖绘制顺序，不再用尾焰深度剔除其后方的烟。逐弹 getBuffer→endBatch、渲染线程串行调用。
     */
    private static final BufferBuilder FLAME_IMMEDIATE_BUFFER = new BufferBuilder(256);
    /** 尾焰专用立即提交源；与实体主缓冲隔离，防止延迟到粒子之后绘制。 */
    private static final MultiBufferSource.BufferSource FLAME_IMMEDIATE_SOURCE =
            MultiBufferSource.immediate(FLAME_IMMEDIATE_BUFFER);

    public RVP_BedrockProjectileEntityRenderer(EntityRendererProvider.Context context,
                                               ResourceLocation fallbackModel,
                                               ResourceLocation fallbackTexture) {
        super(context);
        this.fallbackModel = fallbackModel;
        this.fallbackTexture = fallbackTexture;
    }

    /** 交接前确认实际绘制使用的 display 或类型 fallback 模型已经可取；不推进模型动画。 */
    public boolean isReadyForRemote(AmmoEntity ammo) {
        // 调用绘制逻辑同源的资源入口，缺 display 时仍允许使用注册时传入的类型 fallback。
        var display = ammo.getWeaponId() == null ? null
                : ClientAssetsManager.INSTANCE.getWeaponDisplay(ammo.getWeaponId()).orElse(null);
        return display != null && display.getModel() != null
                || BedrockModelLoader.getModel(fallbackModel) != null;
    }

    @Override
    public void render(T ammo, float entityYaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight) {
        if (ammo instanceof RVP_BaseBullet projectile && projectile.isParticleProjectileVisual()) {
            return;
        }
        // 观瞄视角射弹原点分离：伪装期把弹体模型/尾焰平移渲染为"从炮口射出"的平行弹道并平滑合流
        RVP_SightFireDisguiseRender.applyDisguiseTranslate(ammo, poseStack, partialTick);
        // 调用本项目通用弹体绘制逻辑：非粒子模式继续使用 display Bedrock 模型或类型 fallback。
        VehicleProjectileRenderLogic.renderBedrockProjectile(
                ammo, entityYaw, partialTick, poseStack, bufferSource, packedLight, fallbackModel, fallbackTexture);
        // [RVP] 目的：带火箭发动机的弹在燃烧期渲染尾焰动画（复用本体 InternalAssets 三件套，
        // 与本体 MissileEntity/RocketEntity 同款观感）；渲染器侧自建 runner，不依赖本体导弹基类。
        if (ammo instanceof RVP_BaseBullet projectile) {
            renderMotorFlame(projectile, entityYaw, partialTick, poseStack);
        }
    }

    /**
     * [RVP] 尾焰渲染：{@code has_rocket_engine} 且发动机燃烧中时，按本体
     * {@code RocketPropelledEntityRenderer} 同款变换（实体 yaw/xRot 旋转 → 喷口平移 →
     * 弹径缩放 → 全亮半透明渲染）绘制循环尾焰动画。
     *
     * <p><b>绘制时机</b>：写入 {@link #FLAME_IMMEDIATE_SOURCE} 并当场 endBatch——不走
     * 调用方传入的实体主 bufferSource（其 entityTranslucent 顶点会推迟到粒子阶段之后
     * flush，粒子烟无法衰减尾焰，见字段注释），保证尾焰在实体阶段上屏、先于一切粒子。</p>
     */
    private void renderMotorFlame(RVP_BaseBullet projectile, float entityYaw, float partialTick,
                                  PoseStack poseStack) {
        // 新喷焰由 RVP 独立程序在世界末端绘制；旧模型/动画/贴图实现完整保留，暂时只在代码层关闭。
        if (!org.ywzj.rvp.light.RVP_RocketPlumeParameters.ORIGINAL_MODEL_ENABLED) { return; }
        // 调用本项目弹体的客户端安全配置出口：rvpData 只在服务端赋值、不随生成数据包同步，
        // 客户端必须按已同步的 weaponId 查武器索引取回配置，否则本门控在客户端恒为 false 而整段尾焰永不执行。
        RVP_WeaponData data = projectile.getResolvedWeaponConfig();
        if (data == null || !data.getProjectileData().hasRocketEngine()) {
            FLAME_RUNNERS.remove(projectile);
            noteFlameGate(projectile, data == null ? "config_unresolved" : "no_rocket_engine");
            return;
        }
        boolean remoteVisualClone = projectile.isRemoteVisualClone();
        // 调用共享燃烧查询，让模型与新增环境光使用完全相同的点火/燃尽事实。
        boolean localMotorBurning = !remoteVisualClone
                && org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.isBurning(projectile);
        // 超视距克隆不推进自身飞行 Tick，必须使用服务端每 5 Tick 下发的权威燃烧集合；
        // 快照不存在时按熄火处理，防止远程克隆的默认发动机状态把尾焰永久点亮。
        boolean remoteSnapshotMotorBurning = remoteVisualClone
                && org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.isBurning(projectile);
        if (!RVP_MotorFlameRenderGate.shouldRender(remoteVisualClone,
                localMotorBurning, remoteSnapshotMotorBurning)) {
            FLAME_RUNNERS.remove(projectile);
            noteFlameGate(projectile,
                    remoteVisualClone ? "remote_motor_idle" : "motor_idle");
            return;
        }
        InternalAssets assets = ClientAssetsManager.INSTANCE.getInternalAssets();
        VehicleBedrockModel flameModel = assets.getRocketMotorFlameModel();
        BedrockAnimation flameAnimation = assets.getRocketMotorFlameAnimation();
        if (flameModel == null || flameAnimation == null) {
            noteFlameGate(projectile, "flame_assets_missing");
            return;
        }
        noteFlameGate(projectile, "rendering");
        AnimationRunner runner = FLAME_RUNNERS.get(projectile);
        if (runner == null) {
            runner = new AnimationRunner(flameAnimation,
                    new AnimationContext(flameAnimation.getSpecifiedEndTimeS()));
            runner.setState(new LoopingState(System::nanoTime));
            FLAME_RUNNERS.put(projectile, runner);
        }
        runner.tick();
        flameModel.applyPose(BLENDER.blend(flameModel.getBindPose(), runner.evaluate()));
        poseStack.pushPose();
        try {
            Vec3 root = Vec3.ZERO;
            poseStack.rotateAround(Axis.YP.rotationDegrees(-entityYaw),
                    (float) root.x, (float) root.y, (float) root.z);
            poseStack.rotateAround(Axis.XP.rotationDegrees(Mth.lerp(partialTick, projectile.xRotO, projectile.getXRot())),
                    (float) root.x, (float) root.y, (float) root.z);
            // 目的：逐弹可调——喷口偏移与尾焰缩放优先取 projectile_data 配置，未配置走默认值
            float[] nozzle = data.getProjectileData().getEngineNozzleOffset();
            Float flameScale = data.getProjectileData().getFlameScale();
            if (nozzle != null) {
                poseStack.translate(nozzle[0], nozzle[1], nozzle[2]);
            } else {
                poseStack.translate(DEFAULT_NOZZLE_OFFSET.x, DEFAULT_NOZZLE_OFFSET.y, DEFAULT_NOZZLE_OFFSET.z);
            }
            float scale = flameScale != null && flameScale > 0f ? flameScale : DEFAULT_FLAME_SCALE;
            poseStack.scale(scale, scale, scale);
            // 调用 RVP 的只写颜色半透明通道：方块面和三角网格都保留真实前景遮挡，
            // 但不把尾焰当成挡在喷口前的实体表面，避免屏幕光核心和 Bloom 被自身深度裁掉。
            // 调用本体模型出口继续复用现有尾焰资源、全亮照明和动画，不更改模型或贴图。
            flameModel.renderToBuffer(poseStack, FLAME_IMMEDIATE_SOURCE,
                    RVP_RenderTypes.texturedTranslucentNoDepthWrite(InternalAssets.ROCKET_MOTOR_FLAME_TEXTURE),
                    RVP_RenderTypes.polyMeshTranslucentNoDepthWrite(InternalAssets.ROCKET_MOTOR_FLAME_TEXTURE),
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            // 当场 flush：尾焰顶点立即上屏（实体阶段内、先于粒子阶段），后画的烟浪等粒子
            // 才能正常半透明衰减尾焰；immediate source 的 endBatch 无遗留批时为空操作
            FLAME_IMMEDIATE_SOURCE.endBatch();
        } finally {
            poseStack.popPose();
            flameModel.applyPose(flameModel.getBindPose());
        }
    }

    /**
     * [RVP] 尾焰门控诊断：把"渲染器静默 return"的每一步结论落到日志，便于实机定位。
     *
     * <p>本渲染器的门控是"不满足即 return"结构，出问题时现象只有"没有尾焰"而不知卡在哪一步
     * （2026-09-14 实机无尾焰的排查成本主要由此产生）。本方法在
     * {@link RVP_DebugFlags#MOTOR_FLAME} 打开时，为每发弹体在<b>门控结论发生翻转时</b>输出一条
     * （{@code rendering} = 门控全通过、尾焰已开始渲染；冷发射弹会先 {@code motor_idle} 再
     * {@code rendering}，正是需要看到的点火转换），同一结论不重复输出，不会逐帧刷屏；
     * 开关默认关闭，正常游戏零日志开销。</p>
     *
     * @param projectile 正在渲染的弹体
     * @param gate       门控结论：{@code config_unresolved} / {@code no_rocket_engine} /
     *                   {@code motor_idle} / {@code remote_motor_idle} /
     *                   {@code flame_assets_missing} / {@code rendering}
     */
    private static void noteFlameGate(RVP_BaseBullet projectile, String gate) {
        if (!RVP_DebugFlags.MOTOR_FLAME.isEnabled()) {
            return;
        }
        if (gate.equals(FLAME_DIAG_GATE.put(projectile, gate))) {
            return;
        }
        // 调用本项目弹体的客户端安全配置出口：日志里回报解析结果，区分"配置没取到"与"配置取到了但没开尾焰"
        RVP_WeaponData data = projectile.getResolvedWeaponConfig();
        LOGGER.info("[RVP][MotorFlame] gate={} entity={} weapon={} rocketEngine={} flightTick={}",
                gate, projectile.getId(), projectile.getWeaponId(),
                data != null && data.getProjectileData().hasRocketEngine(),
                projectile.getFlightTickCount());
    }

    @Override
    public boolean shouldRender(T entity, Frustum camera, double camX, double camY, double camZ) {
        // 调用本帧显示来源名单，超过当前玩家视距的真实弹药只在扩展远平面中绘制一次。
        if (RVP_RemoteAmmoVisualRenderer.ownsLoadedEntity(entity)) {
            return false;
        }
        if (entity instanceof RVP_MissileEntity && RVP_ClientHitlState.shouldHideActiveMissileVfx(entity)) {
            return false;
        }
        return true;
    }

    @Override
    public ResourceLocation getTextureLocation(T entity) {
        return null;
    }
}
