package org.ywzj.rvp.client.performance;

import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.List;

/** 客户端整车粗筛边界。每次读取当前 OBB，只复用计算空间，不保留上次边界或实体引用。 */
public final class RVP_VehicleBounds {
    /** 不同线程独立累计，避免为每个结构块创建八个向量和两个数组。 */
    private static final ThreadLocal<RVP_VehicleBounds> WORK = ThreadLocal.withInitial(RVP_VehicleBounds::new);

    /** 仅对本体默认的数据来源展开列表。子类可自行定义命中块，不能用结构块替代。 */
    private static final ClassValue<Boolean> DEFAULT_SOURCE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                if (PartUnit.class.isAssignableFrom(type)) {
                    return type.getMethod("getOBBs").getDeclaringClass() == PartUnit.class
                            && type.getMethod("getPartCubeOBBs").getDeclaringClass() == PartUnit.class;
                }
                return type.getMethod("getOBBs").getDeclaringClass() == AbstractVehicle.class
                        && type.getMethod("getVehicleCubeOBBs").getDeclaringClass() == AbstractVehicle.class
                        && type.getMethod("getPartUnits").getDeclaringClass() == AbstractVehicle.class
                        && type.getMethod("getMainCubeOBB").getDeclaringClass() == AbstractVehicle.class;
            } catch (NoSuchMethodException ignored) {
                return false;
            }
        }
    };

    /** 仅用于当前角点的局部坐标、旋转及平移。 */
    private final Vector3f corner = new Vector3f();
    /** 自定义部件回调重入时让内层回到本体，保护外层极值。 */
    private boolean active;
    /** 已处理的车体与部件中是否至少有一个 OBB。 */
    private boolean populated;
    /** 世界坐标各轴的下界。 */
    private double minX, minY, minZ;
    /** 世界坐标各轴的上界。 */
    private double maxX, maxY, maxZ;

    private RVP_VehicleBounds() {}

    /** 返回 null 表示由本体处理，包括远端占位、未初始化和自定义整车 OBB。 */
    @Nullable
    public static AABB calculate(AbstractVehicle vehicle, boolean initialized) {
        if (!initialized || vehicle.remote || !vehicle.level().isClientSide()
                || !DEFAULT_SOURCE.get(vehicle.getClass())) {
            return null;
        }
        // 按本体 getOBBs 的车体、部件顺序读取本次结构，主块始终最后处理。
        return combine(vehicle.getVehicleCubeOBBs(), vehicle.getPartUnits(), vehicle.getMainCubeOBB());
    }

    /** 车体和有效部件均为空时，主块不能单独构成包围盒。 */
    @Nullable
    static AABB combine(List<VehicleCubeOBB> body, List<PartUnit<?>> parts, VehicleCubeOBB main) {
        RVP_VehicleBounds work = WORK.get();
        if (work.active) {
            return null;
        }
        work.active = true;
        try {
            work.populated = false;
            work.minX = work.minY = work.minZ = Double.POSITIVE_INFINITY;
            work.maxX = work.maxY = work.maxZ = Double.NEGATIVE_INFINITY;
            // 读取车体及未脱落部件。保留自定义部件的筛选和空列表语义。
            work.includeCubes(body);
            for (int i = 0; i < parts.size(); i++) {
                PartUnit<?> part = parts.get(i);
                if (part.isDetached()) {
                    continue;
                }
                if (DEFAULT_SOURCE.get(part.getClass())) {
                    work.includeCubes(part.getPartCubeOBBs());
                } else {
                    for (OBB obb : part.getOBBs()) {
                        work.include(obb);
                    }
                }
            }
            if (!work.populated) {
                return null;
            }
            // 补入本体的主物理块，结果不持有工作区。
            work.include(main.obb());
            return new AABB(work.minX, work.minY, work.minZ, work.maxX, work.maxY, work.maxZ);
        } finally {
            work.active = false;
        }
    }

    private void includeCubes(List<VehicleCubeOBB> cubes) {
        for (int i = 0; i < cubes.size(); i++) {
            // 直接读取已更新的结构块，避免中间 OBB 列表。
            include(cubes.get(i).obb());
        }
    }

    private void include(OBB box) {
        populated = true;
        // 保持 OBB.getVertices 的角点次序及单精度旋转后再平移的舍入顺序。
        Vector3f e = box.extents();
        for (int i = 0; i < 8; i++) {
            int xy = i & 3;
            corner.set(xy == 0 || xy == 3 ? -e.x : e.x, xy < 2 ? -e.y : e.y, i < 4 ? -e.z : e.z);
            corner.rotate(box.rotation()).add(box.center());
            if (corner.x < minX) minX = corner.x;
            if (corner.y < minY) minY = corner.y;
            if (corner.z < minZ) minZ = corner.z;
            if (corner.x > maxX) maxX = corner.x;
            if (corner.y > maxY) maxY = corner.y;
            if (corner.z > maxZ) maxZ = corner.z;
        }
    }
}
