package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;
import org.ywzj.rvp.client.resource.vehicle.RVP_DeferredDisplay;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.custom.CommonAssetsManager;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.CompletableFuture;

/** 固定角度的离屏图鉴。当前页优先，空闲时预热载具，只保留像素。 */
final class RVP_AtvThumbnails implements AutoCloseable {
    /** 图像固定分辨率，缩放窗口不需要重新生成已缓存的模型。 */
    private static final int W = 192, H = 112;
    /** 图鉴多次打开共享固定角度的快照，不缓存实体、世界或屏幕。 */
    static final RVP_AtvThumbnails SHARED = new RVP_AtvThumbnails();
    /** 最多一整页，含深度附件约 42 MiB，按实际浏览量分配。 */
    private static final int CAPACITY = RVP_AtvGrid.MAX_TILES;
    /** 换世界或重载资源后让仍在显示的页面重新合成。 */
    private long revision;
    /** 最近访问的快照排到队尾，空值标记无法独立展示的模型。 */
    private final LinkedHashMap<Key, TextureTarget> tiles = new LinkedHashMap<>(CAPACITY, .75f, true);

    /** 磁盘索引与后台预热列表跟随本次世界会话。 */
    private RVP_AtvDiskCache disk;
    private final LinkedHashSet<Key> warm = new LinkedHashSet<>();
    /** 读盘队列完成后停止逐帧扫描所有缺失项。 */
    private boolean restoring;
    /** 异步读请求，不从渲染线程等待结果。 */
    private final LinkedHashMap<Key, CompletableFuture<byte[]>> reads = new LinkedHashMap<>(64, .75f, true);
    /** 每次只允许一张快照等待 GPU 异步复制。 */
    private final RVP_AtvPixelTransfer transfer = new RVP_AtvPixelTransfer();
    /** 后台任务截止时间、上一帧时间和玩家静止起点，单位纳秒。 */
    private long nextWarm, previousFrame, idleSince;
    /** 上一次检查的视角，用于转动镜头时推迟后台建模。 */
    private float yaw, pitch;

    long revision() { return revision; }

    private static String id(Key key) { return (key.vehicle() ? "vehicle/" : "mob/") + key.id(); }

    private void openDisk(Minecraft mc) {
        if (disk == null) {
            disk = new RVP_AtvDiskCache(mc.gameDirectory.toPath(),
                    String.join("|", mc.getResourcePackRepository().getSelectedIds()));
        }
    }

    void request(Key key) {
        if (has(key) || reads.containsKey(key)) return;
        openDisk(Minecraft.getInstance());
        // 当前页和预热各保留最多一页读取结果，快速翻页不会无限持有像素。
        if (reads.size() >= 2 * CAPACITY) reads.remove(reads.keySet().iterator().next());
        reads.put(key, disk.read(id(key)));
    }

    boolean onDisk(Key key) {
        var read = reads.get(key);
        return read != null && read.getNow(null) != null;
    }

    /** 等待磁盘结果而不阻塞。只有确认缺图后才允许走建模路径。 */
    boolean canBuild(Key key) {
        request(key);
        var read = reads.get(key);
        return read != null && read.isDone() && read.getNow(null) == null && !transfer.busy();
    }

    /** 复用最近最少访问的缓冲。快照载入和首次渲染共用同一显存预算。 */
    private TextureTarget allocate() {
        TextureTarget tile = tiles.size() >= CAPACITY ? tiles.remove(tiles.keySet().iterator().next()) : null;
        if (tile == null) {
            tile = new TextureTarget(W, H, true, Minecraft.ON_OSX);
            tile.setFilterMode(GL11.GL_LINEAR);
        }
        return tile;
    }

    void restore(Key key) {
        byte[] pixels = reads.remove(key).getNow(null);
        if (pixels == null) return;
        try {
            var tile = allocate();
            transfer.upload(tile, pixels);
            tiles.put(key, tile);
            warm.remove(key);
        } finally {
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
    }

    /** 帧末轮询回读。进世界先异步读磁盘，已有图片每帧最多上传一张。 */
    void onFrame(Minecraft mc) {
        if (disk != null) transfer.drain(disk);
        if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;
        long now = System.nanoTime();
        long interval = now - previousFrame;
        previousFrame = now;
        if (nextWarm == 0) {
            var ids = CommonAssetsManager.vehicleDataManager().getVehicleData().keySet();
            if (ids.isEmpty()) return;
            openDisk(mc);
            for (var name : ids) {
                var key = new Key(true, name);
                if (!has(key)) {
                    request(key);
                    warm.add(key);
                }
                if (warm.size() == CAPACITY) break;
            }
            restoring = true;
            nextWarm = now + 5_000_000_000L;
            idleSince = now;
        }
        if (warm.isEmpty() || mc.screen != null || mc.isPaused()) {
            idleSince = now;
            return;
        }
        var player = mc.player;
        if (interval > 25_000_000L || player.getX() != player.xo || player.getY() != player.yo
                || player.getZ() != player.zo || yaw != player.getYRot() || pitch != player.getXRot()) {
            idleSince = now;
        }
        yaw = player.getYRot();
        pitch = player.getXRot();
        // 文件命中时只还原纹理，不初始化实体或延迟加载的模型。
        if (restoring) {
            boolean waiting = false;
            for (var key : warm) {
                var read = reads.get(key);
                if (read == null) continue;
                if (!read.isDone()) waiting = true;
                else if (read.getNow(null) != null) {
                    restore(key);
                    return;
                }
            }
            restoring = waiting;
        }
        if (now < nextWarm || now - idleSince < 1_500_000_000L || transfer.busy()) return;
        nextWarm = now + 1_000_000_000L;
        var runtime = Runtime.getRuntime();
        if (runtime.totalMemory() - runtime.freeMemory() > runtime.maxMemory() * .75) return;
        Key cold = null;
        // 优先预热本体已加载的模型，冷模型放慢到每三秒最多一个。
        for (var key : warm) {
            if (!canBuild(key)) continue;
            var display = ClientAssetsManager.INSTANCE.getVehicleDisplay(key.id()).orElse(null);
            if (display == null) continue;
            if (RVP_DeferredDisplay.loadedModel(display) != null) {
                build(key);
                return;
            }
            if (cold == null) cold = key;
        }
        if (cold != null) {
            build(cold);
            nextWarm = System.nanoTime() + 3_000_000_000L;
        }
    }

    boolean has(Key key) { return tiles.containsKey(key); }

    void build(Key key) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || has(key)) return;
        warm.remove(key);
        reads.remove(key);
        TextureTarget tile = null;
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var stack = RenderSystem.getModelViewStack();
        stack.pushPose();
        try {
            tile = allocate();
            tile.setClearColor(0, 0, 0, 0);
            tile.clear(Minecraft.ON_OSX);
            tile.bindWrite(true);
            stack.setIdentity();
            stack.translate(0, 0, -11000);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, W, H, 0, 1000, 21000), VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.enableDepthTest();
            var gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            if (key.vehicle()) {
                var data = CommonAssetsManager.vehicleDataManager().getVehicleData(key.id()).orElseThrow();
                var model = data.construct(mc.level, Vec3.ZERO, 0, 0);
                model.initData();
                model.initDisplayData();
                // 延迟加载失败时继续显示原缩略图，不将透明画面持久化。
                if (model.getVehicleModelInstance() == null) throw new IllegalStateException("Missing vehicle model");
                RVP_WorkshopPreview.thumbnail(gui, model, W, H);
            } else {
                var entity = BuiltInRegistries.ENTITY_TYPE.get(key.id()).create(mc.level);
                if (!(entity instanceof LivingEntity mob)) throw new IllegalStateException("Missing preview");
                var pose = gui.pose();
                float size = Math.min(W * .65f / Math.max(.2f, mob.getBbWidth()), H * .78f / Math.max(.2f, mob.getBbHeight()));
                pose.translate(W / 2f, H / 2f + size * mob.getBbHeight() / 2, 400);
                pose.mulPoseMatrix(new Matrix4f().scaling(size, -size, size));
                pose.mulPose(Axis.YP.rotationDegrees(-28));
                Lighting.setupForEntityInInventory();
                mc.getEntityRenderDispatcher().getRenderer(mob).render(mob, 0, 1f, pose, gui.bufferSource(), LightTexture.FULL_BRIGHT);
                gui.flush();
            }
            // 发起像素复制后立刻展示；文件写入由后续帧交给后台线程。
            transfer.capture(id(key), tile);
            tiles.put(key, tile);
        } catch (RuntimeException unsupported) {
            // 某些第三方实体必须在世界内才能渲染，退回名称并避免每帧重试。
            if (tile != null) tile.destroyBuffers();
            tiles.put(key, null);
            com.mojang.logging.LogUtils.getLogger().debug("ATV preview unavailable {}", key.id(), unsupported);
        } finally {
            mc.getMainRenderTarget().bindWrite(true);
            RenderSystem.setProjectionMatrix(projection, sorting);
            stack.popPose();
            RenderSystem.applyModelViewMatrix();
            Lighting.setupFor3DItems();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
        }
    }

    boolean draw(GuiGraphics gui, Key key, int x, int y, int width, int height) {
        var tile = tiles.get(key);
        if (tile == null) return false;
        float scale = Math.min(width / (float) W, height / (float) H);
        float l = x + (width - scale * W) / 2, t = y + (height - scale * H) / 2;
        float r = l + W * scale, b = t + H * scale;
        gui.flush();
        blit(gui, tile, l, t, r, b, true);
        return true;
    }

    /** 离屏纹理的纵坐标与 GUI 相反。整页已有不透明底色，只有单张模型需要混合。 */
    static void blit(GuiGraphics gui, TextureTarget tile, float l, float t, float r, float b, boolean transparent) {
        if (transparent) RenderSystem.enableBlend();
        else RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        int previousTexture = RenderSystem.getShaderTexture(0);
        RenderSystem.setShaderTexture(0, tile.getColorTextureId());
        var matrix = gui.pose().last().pose();
        var buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // 略高于卡片背景，避免依赖上一个模型渲染器留下的等深比较方式。
        buf.vertex(matrix, l, t, 1).uv(0, 1).endVertex();
        buf.vertex(matrix, l, b, 1).uv(0, 0).endVertex();
        buf.vertex(matrix, r, b, 1).uv(1, 0).endVertex();
        buf.vertex(matrix, r, t, 1).uv(1, 1).endVertex();
        try {
            BufferUploader.drawWithShader(buf.end());
        } finally {
            RenderSystem.setShaderTexture(0, previousTexture);
            RenderSystem.disableBlend();
        }
    }

    @Override public void close() {
        for (var tile : tiles.values()) if (tile != null) tile.destroyBuffers();
        tiles.clear();
        warm.clear();
        reads.clear();
        transfer.close();
        disk = null;
        nextWarm = previousFrame = idleSince = 0;
        revision++;
    }
}
