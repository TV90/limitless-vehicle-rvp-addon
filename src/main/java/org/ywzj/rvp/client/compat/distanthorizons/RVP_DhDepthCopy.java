package org.ywzj.rvp.client.compat.distanthorizons;

import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.ywzj.rvp.client.render.RVP_GlStateSync;

/** 普通远距与 DH 共用的 RVP 自有 DEPTH32F 副本，消除采样/写回同纹理的未定义反馈环。 */
public final class RVP_DhDepthCopy {
    /** 深度副本纹理 ID。 */
    private int textureId;
    /** 持有深度副本附件的 RVP 自有 FBO。 */
    private int framebufferId;
    /** 当前副本宽度。 */
    private int width;
    /** 当前副本高度。 */
    private int height;

    /** 确保深度副本与 DH 纹理同尺寸。 */
    public void ensureSize(int requestedWidth, int requestedHeight) {
        if (textureId != 0 && width == requestedWidth && height == requestedHeight) {
            return;
        }
        release();
        width = requestedWidth;
        height = requestedHeight;
        textureId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F,
                width, height, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, 0L);
        framebufferId = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebufferId);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                GL11.GL_TEXTURE_2D, textureId, 0);
        GL11.glDrawBuffer(GL11.GL_NONE);
        GL11.glReadBuffer(GL11.GL_NONE);
        int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("RVP_DH_DEPTH_COPY framebuffer incomplete: 0x"
                    + Integer.toHexString(status));
        }
    }

    /** 从只附加 DH 深度的借用 FBO blit 到 RVP 自有深度副本。 */
    void copyFrom(int sourceFramebuffer) {
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.DH_DEPTH_COPY)) {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFramebuffer);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebufferId);
            GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height,
                    GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            // 调用独立深度复制计数，保留原DH的读取/写回顺序。
            RVP_RenderPerformance.copy(width, height, 4);
        }
    }

    /** 普通世界附件可能为 DEPTH24/带模板格式；用纹理复制做格式转换，避免异格式 depth blit 无效。 */
    public void copyFrom(int sourceFramebuffer, int x, int y) {
        // 首帧/缩放后 ensureSize 留下只含深度的绘制目标。Intel 在此状态只切读端会拒绝复制。
        // 调用双向绑定同步，让读写端均回到源 FBO；调用方在播种/合成前另行绑定目标。
        RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, sourceFramebuffer);
        RVP_GlStateSync.bindTexture2D(textureId);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, width, height);
        // 调用现有复制统计，不引入 GPU 回读或等待。
        RVP_RenderPerformance.copy(width, height, 4);
    }

    /** 返回只属于 RVP 的可采样深度副本纹理。 */
    public int textureId() {
        return textureId;
    }

    /** 删除 RVP 自有深度副本资源。 */
    public void release() {
        if (framebufferId != 0) {
            GL30.glDeleteFramebuffers(framebufferId);
            framebufferId = 0;
        }
        if (textureId != 0) {
            GL11.glDeleteTextures(textureId);
            textureId = 0;
        }
        width = 0;
        height = 0;
    }
}
