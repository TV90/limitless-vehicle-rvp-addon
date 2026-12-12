package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_AcceleratedMeshCompat;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_SharedOpaqueMesh;
import org.ywzj.rvp.client.particle.RVP_ThermalParticleChannel;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.vehicle.client.shader.ThermalHandler;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.IdentityHashMap;

/** 本体把主深度复制到热缓冲。同帧两遍绘制必须采用相同的实体矩阵、动画采样和顶点变换路径。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ThermalVehicleFrame {
    /** 只在世界实体阶段使用对象身份配对，不以实体编号、模型或材质共享姿态。 */
    private static final IdentityHashMap<AbstractVehicle, Snapshot> WORLD = new IdentityHashMap<>();
    /** 本体在 AFTER_ENTITIES 普通优先级重绘，在其后立即清空本帧相机并关闭配对窗口。 */
    private static Vec3 camera;
    /** 仅渲染线程使用，嵌套绘制退出时恢复外层。 */
    private static Scope current;
    /** 只向客户端调试日志输出计数，不回读像素、不记录坐标或玩家资料。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 上一次短周期统计输出时间。 */
    private static long lastReport;
    /** 统计期内主画面提交、同帧配对、无主画面记录的重绘次数。 */
    private static int submitted, paired, unmatched;
    /** 统计期内校正实体矩阵、复用动画、普通流回退次数。 */
    private static int corrected, reused, fallbacks;

    private RVP_ThermalVehicleFrame() { }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            // 新世界帧也主动失效，避免上一帧中断时重复使用旧相机或已卸载的载具。
            WORLD.clear();
            camera = ThermalHandler.isActive() && RVP_SharedOpaqueMesh.canDrawThermal()
                    ? event.getCamera().getPosition() : null;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES && camera != null) {
            WORLD.clear();
            camera = null;
            report();
        }
    }

    /** 多人场景偶发时从 debug.log 可复查配对情况，最长每十秒输出一次。 */
    private static void report() {
        long now = System.nanoTime();
        if (lastReport != 0 && now - lastReport < 10_000_000_000L) return;
        lastReport = now;
        LOGGER.debug("[RVP][ThermalFrame] world={} paired={} heatOnly={} corrected={} animation={} fallback={}",
                submitted, paired, unmatched, corrected, reused, fallbacks);
        submitted = paired = unmatched = corrected = reused = fallbacks = 0;
    }

    /** 仅普通主画面与实际热目标参与，界面、额外相机和带顶点修饰的缓冲保持原样。 */
    static Scope open(AbstractVehicle vehicle, PoseStack poses, MultiBufferSource source, float partialTick) {
        // 调用本体相同的距离筛选，远距代理、独立光电层与热像范围外的载具不参与。
        if (camera == null || !ThermalHandler.isActive() || RVP_EodasRenderer.submittingOwnship()
                || !RVP_ThermalParticleChannel.includesVehicle(vehicle, camera)) return null;
        Minecraft mc = Minecraft.getInstance();
        var buffers = mc.renderBuffers().bufferSource();
        // 调用 AR 透明转发检查，不绕过光影、描边或多路消费者。
        if (source != buffers && !RVP_AcceleratedMeshCompat.isPanelSource(source, buffers)) return null;
        int target = GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (target == mc.getMainRenderTarget().frameBufferId) {
            Snapshot snapshot = new Snapshot(poses, partialTick);
            WORLD.put(vehicle, snapshot);
            ++submitted;
            return new Scope(vehicle, source, snapshot, null);
        }
        // 本体可能只在热缓冲提交乘员所在载具，缺少同帧记录时保留原有重绘。
        if (!RVP_ThermalParticleChannel.isWritingThermalBuffer(target)) return null;
        Snapshot snapshot = WORLD.remove(vehicle);
        if (snapshot == null) {
            ++unmatched;
            return null;
        }
        ++paired;
        if (snapshot.partialTick != partialTick || !snapshot.position.equals(poses.last().pose())) ++corrected;
        return new Scope(vehicle, source, snapshot, poses);
    }

    /** 模型仅能复用当前实体实际传入的缓冲，不能把内部的离屏绘制改道。 */
    public static Scope current(MultiBufferSource source) {
        return current != null && current.source == source ? current : null;
    }

    /** 复用主画面已计算的专属骨架，避免同一帧再次 tick 动画、消耗事件。共享默认实例必须重新求姿。 */
    public static boolean reuseAnimation(AbstractVehicle vehicle, BakedModelInstance instance, boolean cabin) {
        Scope scope = current;
        if (scope == null || scope.vehicle != vehicle || instance == null
                || instance != (cabin ? vehicle.getCabinModelInstance() : vehicle.getVehicleModelInstance())) return false;
        boolean reuse = scope.reuseAnimation(instance);
        if (reuse) ++reused;
        return reuse;
    }

    /** 只保存实体变换、实例引用与本次配对的标记，不复制模型顶点或骨树。 */
    static final class Snapshot {
        /** 落到主深度的相机相对变换。 */
        private final Matrix4f position;
        /** 与主画面相同的法线矩阵。 */
        private final Matrix3f normal;
        /** 主画面插值系数。 */
        private final float partialTick;
        /** 实际执行过动画的实体专属模型。 */
        private BakedModelInstance animated;
        /** 与实体和世界解耦的身份标记，模型缓存保留它也不会阻碍实体回收。 */
        private final Object sampleKey = new Object();
        /** 仅上传未完成等回退场景分配，禁止同帧从普通顶点流切换到静态变换。 */
        private IdentityHashMap<BakedGeometryChunk, Boolean> uncached;

        Snapshot(PoseStack poses, float partialTick) {
            position = new Matrix4f(poses.last().pose());
            normal = new Matrix3f(poses.last().normal());
            this.partialTick = partialTick;
        }

        boolean reuseAnimation(BakedModelInstance instance, boolean replay) {
            if (!replay) animated = instance;
            return replay && animated == instance;
        }

        void fallback(BakedGeometryChunk chunk) {
            if (uncached == null) uncached = new IdentityHashMap<>();
            uncached.put(chunk, true);
        }

        boolean useStream(BakedGeometryChunk chunk) {
            return uncached != null && uncached.containsKey(chunk);
        }
    }

    /** 热重绘在栈顶应用主画面原值，离开实体时连同嵌套上下文一起还原。 */
    public static final class Scope implements AutoCloseable {
        /** 进入前的绘制上下文。 */
        private final Scope previous;
        /** 当前绘制的载具。 */
        private final AbstractVehicle vehicle;
        /** 当前实体传入的原始提交源。 */
        private final MultiBufferSource source;
        /** 本帧主画面数据。 */
        private final Snapshot snapshot;
        /** 仅热重绘需要临时覆盖实体原点，主画面为 null。 */
        private final PoseStack replayStack;
        /** 同一遍只允许主模型领取一次姿态，附属显示和重复提交仍独立计算。 */
        private boolean claimed;
        /** 只有本遍实际命中主画面动画时才可回放已计算的矩阵。 */
        private boolean replayMatched;

        Scope(AbstractVehicle vehicle, MultiBufferSource source, Snapshot snapshot, PoseStack replayStack) {
            this.previous = current;
            this.vehicle = vehicle;
            this.source = source;
            this.snapshot = snapshot;
            this.replayStack = replayStack;
            if (replayStack != null) {
                replayStack.pushPose();
                replayStack.last().pose().set(snapshot.position);
                replayStack.last().normal().set(snapshot.normal);
            }
            current = this;
        }

        float partialTick() { return snapshot.partialTick; }

        /** 仅用于区分两次实际提交的性能记录。 */
        public boolean isReplay() { return replayStack != null; }

        boolean reuseAnimation(BakedModelInstance instance) {
            replayMatched = snapshot.reuseAnimation(instance, isReplay());
            return replayMatched;
        }

        /** 只有通过本体动画入口校验的专属实例，才能在两遍之间共享骨骼变换。 */
        public Object claimPoseSample(BakedModelInstance instance) {
            if (claimed || instance == null || instance != snapshot.animated || (isReplay() && !replayMatched)) return null;
            claimed = true;
            return snapshot.sampleKey;
        }

        public boolean useStream(BakedGeometryChunk chunk) {
            return snapshot.useStream(chunk);
        }

        public void fallback(BakedGeometryChunk chunk) {
            if (replayStack == null) {
                ++fallbacks;
                snapshot.fallback(chunk);
            }
        }

        @Override
        public void close() {
            current = previous;
            if (replayStack != null) replayStack.popPose();
        }
    }
}
