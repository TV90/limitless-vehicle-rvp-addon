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
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;

import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;

/** 仅为生物页生成固定视角快照。载具使用资源包图标，不进入快照缓存。 */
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

    /** 首次浏览生物时才初始化磁盘缓存。 */
    private RVP_AtvDiskCache disk;
    /** 异步读请求，不从渲染线程等待结果。 */
    private final LinkedHashMap<Key, CompletableFuture<byte[]>> reads = new LinkedHashMap<>(64, .75f, true);
    /** 每次只允许一张快照等待 GPU 异步复制。 */
    private final RVP_AtvPixelTransfer transfer = new RVP_AtvPixelTransfer();

    long revision() { return revision; }

    private static String id(Key key) { return "mob/" + key.id(); }

    private void openDisk(Minecraft mc) {
        if (disk == null) {
            disk = new RVP_AtvDiskCache(mc.gameDirectory.toPath(),
                    String.join("|", mc.getResourcePackRepository().getSelectedIds()));
        }
    }

    /** 仅待生成或待读盘的生物入队，载具即使缺图也不能回退到实体渲染。 */
    boolean request(Key key) {
        if (key.vehicle() || has(key)) return false;
        if (reads.containsKey(key)) return true;
        openDisk(Minecraft.getInstance());
        // 最多保留两页生物读取结果，限制快速翻页时的内存占用。
        if (reads.size() >= 2 * CAPACITY) reads.remove(reads.keySet().iterator().next());
        reads.put(key, disk.read(id(key)));
        return true;
    }

    boolean onDisk(Key key) {
        var read = reads.get(key);
        return read != null && read.getNow(null) != null;
    }

    /** 等待磁盘结果而不阻塞。只有确认缺图后才允许走建模路径。 */
    boolean canBuild(Key key) {
        if (!request(key)) return false;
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
        } finally {
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
    }

    /** 只收尾生物页已经提交的读回，不在游戏帧中启动新任务。 */
    void drain() {
        if (disk != null) transfer.drain(disk);
    }

    boolean has(Key key) { return tiles.containsKey(key); }

    void build(Key key) {
        if (key.vehicle()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || has(key)) return;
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
        reads.clear();
        transfer.close();
        disk = null;
        revision++;
    }
}
