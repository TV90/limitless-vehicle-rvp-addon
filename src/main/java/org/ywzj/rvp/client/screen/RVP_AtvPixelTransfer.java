package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.pipeline.TextureTarget;
import org.lwjgl.opengl.*;

import java.nio.ByteBuffer;

/** 用单个像素缓冲区异步取回快照，仅在渲染线程访问。保持 OpenGL 原始纵向，恢复时无需翻转。 */
final class RVP_AtvPixelTransfer implements AutoCloseable {
    /** 跨帧复用的回读缓冲与同步对象。 */
    private int buffer;
    private long fence;
    /** GPU 完成时交给磁盘线程的条目标识。 */
    private String pending;
    /** 仅在传输时复用，不交给后台线程。 */
    private final ByteBuffer stage = ByteBuffer.allocateDirect(RVP_AtvDiskCache.BYTES);

    boolean busy() { return fence != 0; }

    /** 在模型绘制后立即提交复制，绝不等待 GPU 完成。 */
    void capture(String key, TextureTarget tile) {
        if (busy()) return;
        int old = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try (var scope = new PixelScope(true)) {
            if (buffer == 0) {
                buffer = GL15.glGenBuffers();
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
                GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, stage.capacity(), GL15.GL_STREAM_READ);
            } else {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, tile.frameBufferId);
            GL11.glReadPixels(0, 0, tile.width, tile.height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            pending = key;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, old);
        }
    }

    /** 超时为零。尚未完成就留给下一帧，绝不在渲染线程做文件读写。 */
    void drain(RVP_AtvDiskCache disk) {
        if (!busy()) return;
        int status = GL32.glClientWaitSync(fence, 0, 0L);
        if (status == GL32.GL_TIMEOUT_EXPIRED) return;
        GL32.glDeleteSync(fence);
        fence = 0;
        if (status == GL32.GL_WAIT_FAILED) return;
        int old = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
            GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0, stage.clear());
            byte[] pixels = new byte[stage.capacity()];
            stage.get(pixels);
            disk.write(pending, pixels);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, old);
            pending = null;
        }
    }

    void upload(TextureTarget tile, byte[] pixels) {
        int old = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try (var scope = new PixelScope(false)) {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tile.getColorTextureId());
            stage.clear().put(pixels).flip();
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, tile.width, tile.height,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, stage);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, old);
        }
    }

    /** 保护其它模组设置的行跨度、跳过像素数及 PBO 绑定。 */
    private static final class PixelScope implements AutoCloseable {
        /** 根据传输方向保存对应的状态。 */
        private final int target, previous;
        private final int[] names, values = new int[4];

        PixelScope(boolean pack) {
            target = pack ? GL21.GL_PIXEL_PACK_BUFFER : GL21.GL_PIXEL_UNPACK_BUFFER;
            previous = GL11.glGetInteger(pack ? GL21.GL_PIXEL_PACK_BUFFER_BINDING : GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            names = pack ? new int[]{GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH,
                    GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS}
                    : new int[]{GL11.GL_UNPACK_ALIGNMENT, GL11.GL_UNPACK_ROW_LENGTH,
                    GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS};
            for (int i = 0; i < names.length; i++) {
                values[i] = GL11.glGetInteger(names[i]);
                GL11.glPixelStorei(names[i], i == 0 ? 1 : 0);
            }
        }

        @Override public void close() {
            for (int i = 0; i < names.length; i++) GL11.glPixelStorei(names[i], values[i]);
            GL15.glBindBuffer(target, previous);
        }
    }

    @Override public void close() {
        if (busy()) GL32.glDeleteSync(fence);
        if (buffer != 0) GL15.glDeleteBuffers(buffer);
        fence = 0;
        buffer = 0;
        pending = null;
    }
}
