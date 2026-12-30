package org.ywzj.rvp.client.resource.vehicle;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.client.RVP_PlacementTiming;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteVehicleVisualState;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.io.IOException;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 只管理 RVP 可重建的客户端主模型。远景代理、票据、共享网格和原版纹理管理器各自保留生命周期。 */
public final class RVP_VehicleModelMemory {
    // 调试沿用放置计时开关，两个优化可分别回退。
    private static final Logger LOGGER = LogUtils.getLogger();
    // 仅放置诊断模式记录每次命中和释放。
    private static final boolean TRACE = Boolean.getBoolean("ywzj_rvp.tracePlacement");
    // 允许给主手选择的车型准备一份网格。
    private static final boolean PREFETCH = !Boolean.getBoolean("ywzj_rvp.disableModelPrefetch");
    // 允许堆压力下释放闲置主模型。
    private static final boolean EVICT = !Boolean.getBoolean("ywzj_rvp.disableModelEviction");
    // 不排队。即便切换世界或快速滚动快捷栏，前一任务退出前也不启动第二个。
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    // 唯一有效的预加载槽。后台只读槽身份，结果写在独立的任务对象里。
    private static volatile @Nullable Job job;
    // 以下状态只由客户端线程维护。连续持有三刻才开始读取。
    private static @Nullable RVP_DeferredVehicleModel selected;
    // 快捷栏停留时间，避免滚轮选车时连续读大文件。
    private static int heldTicks;
    // 跨采样保留高低水位状态。
    private static final RVP_ModelMemoryPolicy POLICY = new RVP_ModelMemoryPolicy();
    // 上一次检查压力的单调时间。
    private static long lastSample;

    private RVP_VehicleModelMemory() {}

    /** 任务身份绑定本次资源重载得到的显示对象。作废后旧任务只能写自己的结果。 */
    private static final class Job implements Runnable {
        // 精确匹配当前资源代的主模型，避免仅用同名 ID 复用。
        private final RVP_DeferredVehicleModel target;
        // 用于放置计时日志的道具 ID。
        private final ResourceLocation id;
        // 仅在烘焙成功后一次性发布完整结果。
        private volatile @Nullable VehicleBedrockModel ready;

        private Job(RVP_DeferredVehicleModel target, ResourceLocation id) {
            this.target = target;
            this.id = id;
        }

        @Override
        public void run() {
            long start = System.nanoTime();
            try {
                // 只烘焙 CPU 数据，所有显示对象安装和动画初始化仍在原调用点进行。
                var prepared = target.prepare(() -> job != this);
                if (job == this && prepared != null) {
                    ready = prepared;
                    if (TRACE) LOGGER.info("RVP model prepared {} in {} ms", id,
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            } catch (IOException | RuntimeException e) {
                // 预热失败不污染正式读取的错误标记，保持选中时也不反复重试。
                LOGGER.debug("RVP model prefetch skipped {}", id, e);
            } finally {
                BUSY.set(false);
            }
        }
    }

    /** 同一资源代、同一主模型才可消费，取不到时不阻塞客户端。 */
    static @Nullable VehicleBedrockModel takeReady(RVP_DeferredVehicleModel target) {
        Job current = job;
        if (current == null || current.target != target) return null;
        job = null;
        var result = current.ready;
        if (TRACE) LOGGER.info("RVP model prefetch {} {}", result == null ? "miss" : "hit", current.id);
        return result;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || (!PREFETCH && !EVICT)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        Runtime runtime = Runtime.getRuntime();
        double used = (runtime.totalMemory() - runtime.freeMemory()) / (double) runtime.maxMemory();
        long now = System.nanoTime();
        // 只看当前道具，不扫描整个背包或创造栏。
        var held = RVP_PlacementTiming.heldDisplay(mc.player.getMainHandItem());
        if (lastSample == 0 || now - lastSample >= TimeUnit.SECONDS.toNanos(1)) {
            lastSample = now;
            var budget = POLICY.sample(used);
            if (EVICT && budget.limit() > 0) trim(mc, held, budget, now);
        }
        if (PREFETCH) select(POLICY.allowPrefetch(used) ? held : null);
    }

    /** 查询显示元数据，不触发 getModel。客户端线程是任务槽的唯一写入者。 */
    private static void select(@Nullable ResourceLocation id) {
        var display = id == null ? null : ClientAssetsManager.INSTANCE.getVehicleDisplay(id).orElse(null);
        var next = display instanceof RVP_DeferredDisplay d ? d.deferredBody() : null;
        if (next != null && (!next.canPrefetch() || RVP_MatchVehicleAssets.preparingModel(next))) next = null;
        if (selected != next) {
            job = null;
            selected = next;
            heldTicks = 0;
        }
        if (next == null || job != null || ++heldTicks < 3 || !BUSY.compareAndSet(false, true)) return;
        Job task = new Job(next, id);
        job = task;
        try {
            Util.backgroundExecutor().execute(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            BUSY.set(false);
            LOGGER.debug("RVP model prefetch unavailable", e);
        }
    }

    /** 保护所有被追踪的载具和远景代理，包括载具仍在世界中但玩家背对它的情况。 */
    private static void trim(Minecraft mc, @Nullable ResourceLocation held,
                             RVP_ModelMemoryPolicy.Budget budget, long now) {
        var displays = ClientAssetsManager.INSTANCE.getVehicleDisplays();
        if (displays == null) return;
        Set<ResourceLocation> protectedIds = new HashSet<>();
        if (held != null) protectedIds.add(held);
        if (mc.player.getVehicle() instanceof AbstractVehicle ride) protectedIds.add(ride.getDisplayId());
        for (var entity : mc.level.entitiesForRendering()) {
            if (entity instanceof AbstractVehicle vehicle) protectedIds.add(vehicle.getDisplayId());
        }
        // 原生追踪外的代理也需保护。只读取显示 ID，不向远景管理器申请实体。
        RVP_ClientRemoteVehicleVisualState.collectDisplayIds(protectedIds);
        // 用对象身份去重。多个 ID 指向同一显示对象时，任意一个仍在使用都不可回收。
        var candidates = new IdentityHashMap<RVP_DeferredVehicleModel, Long>();
        for (var display : displays.values()) {
            if (display instanceof RVP_DeferredDisplay d) {
                var target = d.deferredBody();
                if (target != null && target.idleCandidate()) candidates.put(target, target.lastUsed());
            }
        }
        for (var id : protectedIds) {
            if (id != null && displays.get(id) instanceof RVP_DeferredDisplay d) candidates.remove(d.deferredBody());
        }
        for (var entry : budget.oldest(candidates, now)) {
            if (entry.getKey().evict(entry.getValue()) && TRACE) {
                LOGGER.info("RVP model evicted {} after {} s idle", entry.getKey().modelId(),
                        TimeUnit.NANOSECONDS.toSeconds(now - entry.getValue()));
            }
        }
    }

    @SubscribeEvent
    public static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) reset();
    }

    /** 不打断共享线程池，过期任务完成后不再可见。 */
    public static void reset() {
        job = null;
        selected = null;
        heldTicks = 0;
        lastSample = 0;
        POLICY.reset();
    }
}
