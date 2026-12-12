package org.ywzj.rvp.client.compat.acceleratedrendering;

import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.cache.IdleMeshCache;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.cache.MeshCacheResidency;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.cache.StaticMeshCache;
import com.mojang.logging.LogUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/** SBM 2.6.0 在构造共享缓存时直接传入 128，修改默认策略对象无法影响实际淘汰。 */
public final class RVP_SbmIdleCache {
    /** 仅增加闲置条目上限，字节预算、生命周期、每帧上传预算均由 SBM 管理。 */
    private static final int IDLE_ENTRIES = 512;

    private RVP_SbmIdleCache() {}

    /** 客户端主线程一次性调用。若依赖变更或模块禁止访问，保留原库行为。 */
    public static void install() {
        try {
            Field field = StaticMeshCache.class.getDeclaredField("RESIDENCY");
            field.setAccessible(true);
            int actual = configure((MeshCacheResidency<?, ?>) field.get(null));
            LogUtils.getLogger().info("[RVP][SBM] idle mesh entries limit={}", actual);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            LogUtils.getLogger().warn("[RVP][SBM] Cannot adjust idle mesh entries, using library settings", error);
        }
    }

    /** 只识别原版 128 条的实例字段，不覆盖其他模组或后续版本已经设置的容量。 */
    static int configure(MeshCacheResidency<?, ?> residency) throws ReflectiveOperationException {
        Field idle = MeshCacheResidency.class.getDeclaredField("idle");
        idle.setAccessible(true);
        IdleMeshCache<?, ?> cache = (IdleMeshCache<?, ?>) idle.get(residency);
        Field limit = IdleMeshCache.class.getDeclaredField("maxEntries");
        if (limit.getType() != int.class || Modifier.isStatic(limit.getModifiers())) {
            throw new NoSuchFieldException("Expected an instance int for IdleMeshCache.maxEntries");
        }
        limit.setAccessible(true);
        if (limit.getInt(cache) == 128) limit.setInt(cache, IDLE_ENTRIES);
        return limit.getInt(cache);
    }
}
