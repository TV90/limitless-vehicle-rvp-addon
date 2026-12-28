package org.ywzj.rvp.client.map.api;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** 客户端战术地图扩展。纹理由提供方持有，地图只在当前帧借用。 */
public final class RVP_TacticalMapApi {
    /** 客户端初始化时注册的唯一地图提供方。 */
    private static Provider provider;

    private RVP_TacticalMapApi() {}

    public interface Provider {
        /** 每次开屏独立绑定当前世界，未参与时返回空。 */
        @Nullable Session open(ResourceLocation dimension);
    }

    public interface Session {
        /** 每帧复查归属，失效后本次开屏不再重新绑定。 */
        boolean valid(ResourceLocation dimension);
        /** 纹理未就绪时继续使用原生地形。 */
        @Nullable Background background();
    }

    /**
     * 北向底图，坐标表示整幅纹理最外缘，单位为格。
     * @param texture 已上传的纹理
     * @param minX 西边缘
     * @param minZ 北边缘
     * @param maxX 东边缘
     * @param maxZ 南边缘
     */
    public record Background(ResourceLocation texture, double minX, double minZ, double maxX, double maxZ) {
        /** 容纳整张图所需的最大缩放范围，保留原有缩小能力。 */
        public double zoomLimit(int width, int height) {
            return Math.max(32, Math.max((maxX - minX) / width, (maxZ - minZ) / height));
        }
    }

    public static void registerProvider(Provider value) {
        if (provider != null) throw new IllegalStateException("Tactical map provider already registered");
        provider = value;
    }

    public static @Nullable Session open(@Nullable ResourceLocation dimension) {
        // 只在实际开屏时向提供方申请会话。
        return provider == null || dimension == null ? null : provider.open(dimension);
    }
}
