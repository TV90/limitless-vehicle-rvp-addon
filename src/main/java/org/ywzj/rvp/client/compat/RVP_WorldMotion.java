package org.ywzj.rvp.client.compat;

import net.minecraft.world.phys.Vec3;
import java.lang.reflect.Method;

/** 可选的客户端远景接口。旧版或未安装 WorldMotion 时保留原生视距和渲染流程。 */
public final class RVP_WorldMotion {
    /** 与当前战场的远距观察上限一致，单位为格。 */
    public static final double RANGE = 4096.0;
    /** 仅在类初始化时探测接口，不在逐帧循环内查找方法。 */
    private static final Hooks HOOKS = hooks();

    private RVP_WorldMotion() {}

    private record Hooks(Method active, Method request, Method depth, Method ray, Method surface) {}

    private static Hooks hooks() {
        try {
            var api = Class.forName("top.tv90.worldmotion.WorldMotion$Client", false, RVP_WorldMotion.class.getClassLoader());
            Method surface;
            try {
                surface = api.getMethod("terrainSurfaceY", int.class, int.class);
            } catch (NoSuchMethodException previousVersion) {
                surface = null;
            }
            return new Hooks(api.getMethod("hasTerrain"), api.getMethod("requestTerrainDepth"),
                    api.getMethod("terrainDepth"), api.getMethod("terrainHit", Vec3.class, Vec3.class), surface);
        } catch (ClassNotFoundException | NoSuchMethodException unavailable) {
            return null;
        }
    }

    private static Object call(Method method, Object... args) {
        try {
            return method.invoke(null, args);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("WorldMotion terrain call failed: " + method.getName(), failure);
        }
    }

    public static boolean active() {
        return HOOKS != null && (boolean) call(HOOKS.active);
    }

    public static void requestDepth() {
        if (HOOKS != null) call(HOOKS.request);
    }

    public static int depth() {
        return HOOKS == null ? -1 : (int) call(HOOKS.depth);
    }

    /** 只查询当前场景缺块位置的静态实体表面，不生成实体或请求区块。 */
    public static Vec3 terrainHit(Vec3 from, Vec3 to) {
        return HOOKS == null ? null : (Vec3) call(HOOKS.ray, from, to);
    }

    /** 判定目标前方的遮挡，保留与远景深度合成相同的表面容差。 */
    public static boolean obstructed(Vec3 from, Vec3 target) {
        Vec3 hit = terrainHit(from, target);
        return hit != null && hit.distanceToSqr(target) > 0.35 * 0.35;
    }

    /** 缺块时的远景表面上方第一格，无覆盖时保留调用方原有回退。 */
    public static Integer surfaceY(int x, int z) {
        return HOOKS == null || HOOKS.surface == null ? null : (Integer) call(HOOKS.surface, x, z);
    }
}
