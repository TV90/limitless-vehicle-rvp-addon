package org.ywzj.rvp.client.resource.vehicle;

import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.PreloadedTexture;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.render.RVP_AnimationPose;

import java.util.*;
import java.util.concurrent.*;

/** 对局车池。仅在客户端主线程提交和回收，后台解码不修改任何显示对象。 */
public final class RVP_MatchVehicleAssets {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 限制并行解析和排队的原始贴图数，空闲时退出工作线程。 */
    private static final int PARALLEL = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 3));
    private static final ThreadPoolExecutor WORKERS = pool(PARALLEL, "RVP-Prep");
    private static final ThreadPoolExecutor IMAGES = pool(Math.max(1, PARALLEL * 2 / 3), "RVP-Decode");
    private static final Set<BaseDisplay> wanted = new LinkedHashSet<>();
    private static final Set<RVP_DeferredVehicleModel> retiring = new HashSet<>();
    private static final Set<ResourceLocation> textures = new LinkedHashSet<>();
    /** 只回收本轮主动创建且未被资源重载或其他模组替换的贴图。 */
    private static final Map<ResourceLocation, AbstractTexture> owned = new HashMap<>();
    private static final List<Image> decoding = new ArrayList<>();
    private static final Deque<RVP_DeferredVehicleModel> waiting = new ArrayDeque<>();
    private static final List<Job> jobs = new ArrayList<>();
    private static final Deque<ResourceLocation> uploads = new ArrayDeque<>();
    /** 目标维度到达后，在部署前逐帧准备可共享静态几何。 */
    private static final Deque<BaseDisplay> meshes = new ArrayDeque<>();
    private static Object catalog;
    private static String current = "";
    private static volatile long epoch;
    private static long start, retry, bodiesReady, texturesReady, installNanos, worstInstall;
    private static long meshNanos, worstMesh;
    private static int meshCursor;
    private static boolean animationReady;
    private static ResourceLocation previewId;
    private static int built, reused, missed, released, failed;
    private static boolean reporting;

    private static ThreadPoolExecutor pool(int size, String name) {
        var executor = new ThreadPoolExecutor(size, size, 10, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), task -> {
                    Thread worker = new Thread(task, name);
                    worker.setDaemon(true);
                    worker.setPriority(Thread.NORM_PRIORITY - 1);
                    return worker;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private RVP_MatchVehicleAssets() {}

    /** 不把未解码的空贴图发布给渲染器。过期任务只关闭 CPU 图像，不创建 GL 对象。 */
    private static final class Image extends PreloadedTexture {
        final ResourceLocation path;
        final Object generation = catalog;
        final CompletableFuture<Void> ready;
        private TextureImage decoded;
        private AlphaMask mask;

        Image(ResourceLocation id) {
            this(id, Minecraft.getInstance().getResourceManager());
        }

        Image(ResourceLocation id, ResourceManager resources) {
            super(resources, id, IMAGES);
            path = id;
            ready = getFuture().thenRunAsync(() -> {
                decoded = super.getTextureImage(resources);
                try {
                    var pixels = decoded.getImage();
                    if (pixels.format() == NativeImage.Format.RGBA && pixels.getWidth() <= 4096 && pixels.getHeight() <= 4096)
                        mask = new AlphaMask(pixels);
                } catch (java.io.IOException ignored) {
                    // 交给原纹理注册逻辑处理损坏或缺失的图片。
                }
            }, IMAGES);
        }

        @Override
        protected TextureImage getTextureImage(ResourceManager resources) {
            if (decoded == null) {
                mask = null;
                return super.getTextureImage(resources);
            }
            var result = decoded;
            decoded = null;
            return result;
        }

        void discard() {
            getTextureImage(Minecraft.getInstance().getResourceManager()).close();
        }
    }

    /** 只记录零与非零透明度，供快速渲染初次建立三角网格时查询。 */
    public static final class AlphaMask {
        public final int width, height;
        private final BitSet covered;

        private AlphaMask(NativeImage image) {
            width = image.getWidth();
            height = image.getHeight();
            covered = new BitSet(width * height);
            for (int y = 0; y < height; ++y)
                for (int x = 0; x < width; ++x)
                    if ((image.getPixelRGBA(x, y) >>> 24) != 0) covered.set(y * width + x);
        }

        public boolean opaque(int x, int y) {
            return covered.get(y * width + x);
        }
    }

    static boolean preparingModel(RVP_DeferredVehicleModel model) {
        return reporting && wanted.contains(model.display());
    }

    public static boolean hasAssets() {
        return !current.isEmpty() && !wanted.isEmpty();
    }

    public static AlphaMask alpha(ResourceLocation id) {
        if (!(owned.get(id) instanceof Image image) || Minecraft.getInstance().getTextureManager().getTexture(id, null) != image)
            return null;
        return image.mask;
    }

    /** 避免远景代理和本局预热队列同时读取同一张车体图。 */
    public static boolean preparing(ResourceLocation id) {
        return com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread() && reporting && textures.contains(id);
    }

    private record Job(RVP_DeferredVehicleModel body, CompletableFuture<VehicleBedrockModel> result) {}

    /** 载具已进入视距时也能直接取走就绪结果，主线程从不等待工作线程。 */
    static VehicleBedrockModel ready(RVP_DeferredVehicleModel body) {
        if (com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread() && reporting) {
            for (var job : jobs) {
                if (job.body == body && job.result.isDone() && !job.result.isCompletedExceptionally())
                    return job.result.getNow(null);
            }
        }
        return null;
    }

    private static RVP_DeferredVehicleModel body(BaseDisplay display) {
        return display instanceof RVP_DeferredDisplay deferred ? deferred.deferredBody() : null;
    }

    /** 由对局快照驱动。空键表示离开房间，不预加载未列出的创造模式车辆。 */
    public static void select(String key, Collection<String> ids) {
        select(key, ids, null);
    }

    public static void select(String key, Collection<String> ids, ResourceLocation sceneTexture) {
        var manager = ClientAssetsManager.INSTANCE;
        var all = manager.getVehicleDisplays();
        if (key.equals(current) && (key.isEmpty() || catalog == all)) return;
        if (all == null || all.isEmpty()) return;
        current = key;
        epoch++;
        // 前一局的 CPU 工作只占用原有并行槽位，迟到的结果不能覆盖新一局。
        for (var job : jobs) job.result.cancel(false);
        jobs.clear();
        catalog = key.isEmpty() ? null : all;
        start = System.nanoTime();
        bodiesReady = texturesReady = installNanos = worstInstall = 0;
        meshNanos = worstMesh = 0;
        meshCursor = 0;
        built = reused = missed = released = failed = 0;
        waiting.clear();
        uploads.clear();
        meshes.clear();
        wanted.clear();
        previewId = null;
        textures.clear();
        retiring.clear();
        // 大型场景贴图与车体同一批解码，首次进入可视范围时不再临时读盘。
        if (sceneTexture != null && Minecraft.getInstance().getResourceManager().getResource(sceneTexture).isPresent()) {
            textures.add(sceneTexture);
        }
        for (String name : ids) {
            ResourceLocation id = ResourceLocation.tryParse(name);
            if (id == null) continue;
            var vehicle = manager.getVehicleDisplay(id).orElse(null);
            if (vehicle == null) {
                missed++;
                continue;
            }
            wanted.add(vehicle);
            if (!animationReady && previewId == null && vehicle instanceof RVP_TrackedVehicleDisplay) previewId = id;
        }
        // 实测射击、履带和受击特效首次出现时还会同步解码，和本局车体共用同一队列与释放流程。
        if (!wanted.isEmpty()) {
            addEffect("ywzj_vehicle:textures/bedrock/effect/muzzle_flash_1.png");
            addEffect("ywzj_rvp:textures/nuclear/flare.png");
            if (wanted.stream().anyMatch(RVP_TrackedVehicleDisplay.class::isInstance))
                addEffect("rvp:textures/effect/rvp_track.png");
            if (ids.contains("rvp_eu:l2rev")) addEffect("rvp_eu:textures/effect/barrel_fracture_metal.png");
        }
        for (BaseDisplay display : wanted) {
            RVP_DeferredVehicleModel model = body(display);
            if (model != null) {
                if (model.isLoaded()) reused++;
                else if (model.canPrefetch() && jobs.stream().noneMatch(job -> job.body == model)) waiting.add(model);
            }
            if (display.getTexture() != null) textures.add(display.getTexture());
            if (display instanceof VehicleDisplay<?, ?> vehicle && vehicle.getCabinDisplay() != null) {
                var cabin = vehicle.getCabinDisplay().getTexture();
                if (cabin != null) textures.add(cabin);
            }
        }
        for (BaseDisplay display : all.values()) {
            var model = body(display);
            if (model != null && model.isLoaded() && model.reloadable() && !wanted.contains(display)) retiring.add(model);
        }
        uploads.addAll(textures);
        meshes.addAll(wanted);
        retry = 0;
        reporting = true;
        LOGGER.info("[RVP pool] start {} listed={} displays={} bodies={} textures={} reused={} unknown={} old={}",
                key, ids.size(), wanted.size(), waiting.size(), textures.size(), reused, missed, retiring.size());
    }

    private static void addEffect(String name) {
        var id = ResourceLocation.tryParse(name);
        if (id != null && Minecraft.getInstance().getResourceManager().getResource(id).isPresent()) textures.add(id);
    }

    public static void prepareMesh() {
        if (meshes.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (int n = meshes.size(); n > 0; --n) {
            var display = meshes.remove();
            var texture = display.getTexture();
            if (texture == null) continue;
            if (RVP_DeferredDisplay.loadedModel(display) instanceof RVP_VehicleBedrockModel model) {
                if (previewId != null && ClientAssetsManager.INSTANCE.getVehicleDisplay(previewId).orElse(null) == display) {
                    var id = previewId;
                    previewId = null;
                    meshes.addFirst(display);
                    // 复用车库预览的初始化流程，只算一次首帧姿态。临时对象不加入世界、不执行实体刻。
                    long before = System.nanoTime();
                    try {
                        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElse(null);
                        var preview = data == null ? null : data.construct(mc.level, Vec3.ZERO, 0, 0);
                        if (preview != null) {
                            preview.initData();
                            preview.initDisplayData();
                            preview.updateOBBs();
                            var instance = preview.getVehicleModelInstance();
                            if (instance != null) {
                                RVP_AnimationPose.apply(preview, 1f, instance, false);
                                animationReady = true;
                            }
                        }
                    } catch (RuntimeException e) {
                        LOGGER.warn("[RVP pool] skipping pose for {}", id, e);
                    }
                    LOGGER.info("[RVP pool] pose={} ready={} us={}", id, animationReady, (System.nanoTime()-before)/1000);
                    return;
                }
                long t = System.nanoTime();
                meshCursor = model.warmWorldMeshes(texture, meshCursor);
                if (meshCursor != 0) meshes.addFirst(display);
                long duration = System.nanoTime() - t;
                meshNanos += duration;
                worstMesh = Math.max(duration, worstMesh);
                break;
            }
            if (reporting && body(display) != null && !body(display).isLoaded()) meshes.add(display);
        }
        if (meshes.isEmpty()) LOGGER.info("[RVP pool] meshesMs={} totalUs={} worstUs={}",
                (System.nanoTime() - start) / 1_000_000, meshNanos / 1000, worstMesh / 1000);
    }

    /** 每帧只接收已完成的结果。新地图不接受旧任务；临时实体需要模型时仍可走原同步路径。 */
    public static void frame() {
        if (!reporting && retiring.isEmpty()) return;
        long now = System.nanoTime();
        if (now >= retry) {
            retry = now + 1_000_000_000L;
            int before = retiring.size();
            retiring.removeIf(RVP_DeferredVehicleModel::retire);
            released += before - retiring.size();
            if (before != retiring.size() || !reporting) {
                releaseTextures();
                if (!reporting && before != retiring.size()) {
                    LOGGER.info("[RVP pool] reaped={} late={} remainingTextures={}", released, retiring.size(), owned.size());
                }
            }
        }
        if (!reporting) return;
        boolean committed = false;
        for (var iterator = jobs.iterator(); iterator.hasNext();) {
            var job = iterator.next();
            if (!job.result.isDone()) continue;
            iterator.remove();
            if (wanted.contains(job.body.display()) && !job.body.isLoaded()) {
                try {
                    var prepared = job.result.join();
                    if (prepared == null) {
                        failed++;
                        continue;
                    }
                    long t = System.nanoTime();
                    job.body.load(prepared);
                    long duration = System.nanoTime() - t;
                    installNanos += duration;
                    worstInstall = Math.max(worstInstall, duration);
                    built++;
                } catch (CompletionException e) {
                    failed++;
                    LOGGER.warn("[RVP pool] {} falls back to lazy loading", job.body.display().getModelPath(), e.getCause());
                }
                committed = true;
                break;
            }
        }
        while (jobs.size() < PARALLEL && !waiting.isEmpty()) {
            var next = waiting.remove();
            if (next.isLoaded()) {
                reused++;
                continue;
            }
            long generation = epoch;
            jobs.add(new Job(next, CompletableFuture.supplyAsync(() -> {
                try {
                    return next.prepare(() -> generation != epoch);
                } catch (java.io.IOException e) {
                    throw new CompletionException(e);
                }
            }, WORKERS)));
        }
        var tm = Minecraft.getInstance().getTextureManager();
        for (var iterator = decoding.iterator(); iterator.hasNext();) {
            var image = iterator.next();
            if (!image.ready.isDone()) continue;
            iterator.remove();
            if (image.ready.isCompletedExceptionally()) {
                failed++;
                LOGGER.warn("[RVP pool] texture falls back to lazy loading: {}", image.path);
                continue;
            }
            if (catalog != image.generation || !textures.contains(image.path) || tm.getTexture(image.path, null) != null) {
                image.discard();
                continue;
            }
            tm.register(image.path, image);
            if (tm.getTexture(image.path, null) == image) owned.put(image.path, image);
            break;
        }
        while (decoding.size() < IMAGES.getCorePoolSize() + 1 && !uploads.isEmpty()) {
            var id = uploads.remove();
            if (tm.getTexture(id, null) != null) continue;
            decoding.add(new Image(id));
        }
        if (bodiesReady == 0 && jobs.isEmpty() && waiting.isEmpty()) bodiesReady = System.nanoTime() - start;
        if (texturesReady == 0 && uploads.isEmpty() && decoding.isEmpty()) texturesReady = System.nanoTime() - start;
        if (committed || bodiesReady == 0 || texturesReady == 0) return;
        reporting = false;
        releaseTextures();
        LOGGER.info("[RVP pool] workers={} modelMs={} texturesMs={} installUs={} worstInstallUs={}",
                PARALLEL, bodiesReady / 1_000_000L, texturesReady / 1_000_000L, installNanos / 1000L, worstInstall / 1000L);
        long ready = wanted.stream().filter(d -> RVP_DeferredDisplay.loadedModel(d) != null).count();
        LOGGER.info("[RVP pool] done {} elapsedMs={} ready={}/{} built={} reused={} failed={} unknown={} residentTextures={} released={} live={}",
                current, (System.nanoTime() - start) / 1_000_000L, ready, wanted.size(), built, reused, failed, missed,
                owned.size(), released, retiring.size());
    }

    private static void releaseTextures() {
        var manager = Minecraft.getInstance().getTextureManager();
        Set<ResourceLocation> live = new HashSet<>(textures);
        for (var body : retiring) {
            var display = body.display();
            live.add(display.getTexture());
            if (display instanceof VehicleDisplay<?, ?> d && d.getCabinDisplay() != null) {
                live.add(d.getCabinDisplay().getTexture());
            }
        }
        owned.entrySet().removeIf(entry -> {
            var previous = entry.getValue();
            var id = entry.getKey();
            if (manager.getTexture(id, null) != previous) return true;
            if (live.contains(id)) return false;
            manager.release(id);
            return true;
        });
    }
}
