package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** 单侧链板提交。沿用本体模型和缓冲，所有回退判断在首块链板绘制前完成。 */
public final class RVP_TrackRenderer {
    /** 只在初始化时查找 Embeddium 注入的公开方法，无该能力时保持原版栈行为。 */
    private static final MethodHandle CACHE_TOGGLE = findCacheToggle();

    private RVP_TrackRenderer() {}

    private static MethodHandle findCacheToggle() {
        try {
            // 直接查询已变换的 PoseStack，避免对可选模组及其接口包名的硬依赖。
            return MethodHandles.lookup().findVirtual(PoseStack.class, "embeddium$setCachingEnabled",
                    MethodType.methodType(void.class, boolean.class));
        } catch (NoSuchMethodException | IllegalAccessException | LinkageError unavailable) {
            return null;
        }
    }

    private static void setCaching(PoseStack poses, boolean enabled) {
        if (CACHE_TOGGLE == null) return;
        try {
            // 使用精确签名调用，热路径不装箱、不分配反射参数数组。
            CACHE_TOGGLE.invokeExact(poses, enabled);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("切换履带矩阵栈复用失败", failure);
        }
    }

    public static boolean render(Object path, VehicleBedrockModel model, PoseStack poses,
                                 VertexConsumer buffer, int light) {
        if (!(path instanceof RVP_TrackPoses.Path track)) return false;
        // 本体已更新本侧悬挂和相位，输入不满足采样条件时整条回退。
        var links = track.rvp$poses().resolve(track, model);
        if (links == null) return false;
        // Embeddium 以嵌套计数控制复用。每条履带只进入一次，离开时归还本层计数。
        setCaching(poses, true);
        try {
            for (var link : links) {
                poses.pushPose();
                try {
                    poses.translate(link.position.x, link.position.y, link.position.z);
                    poses.mulPose(link.rotation);
                    // 保留当次镜头、光照和原 AR / SBM 调用，骨骼内部也使用同一矩阵栈。
                    model.renderToBuffer(poses, buffer, light, OverlayTexture.NO_OVERLAY);
                } finally {
                    poses.popPose();
                }
            }
        } finally {
            setCaching(poses, false);
        }
        return true;
    }
}
