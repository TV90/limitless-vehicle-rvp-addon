package org.ywzj.rvp.client.performance;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.custom.part.data.PartUnitData;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 只使用合成几何，与本体 OBB.toAABB 的浮点结果逐位比较。 */
class RVP_VehicleBoundsTest {
    private static VehicleCubeOBB cube(float x) {
        // 构造独立结构块，避免引入具体载具配置和游戏世界。
        return new VehicleCubeOBB(new OBB(new Vector3f(x, 0, 0), new Vector3f(.25f), new Quaternionf()));
    }

    private static long[] bits(AABB box) {
        return new long[]{Double.doubleToRawLongBits(box.minX), Double.doubleToRawLongBits(box.minY),
                Double.doubleToRawLongBits(box.minZ), Double.doubleToRawLongBits(box.maxX),
                Double.doubleToRawLongBits(box.maxY), Double.doubleToRawLongBits(box.maxZ)};
    }

    @Test
    void matchesOriginalAfterEveryPoseChange() {
        Random random = new Random(812317L);
        var body = cube(0);
        var main = cube(0);
        for (int i = 0; i < 4096; i++) {
            // 同一对象连续改变位置、半长和三轴旋转，覆盖大坐标、退化轴及正负零。
            OBB box = body.obb();
            float scale = i % 2 == 0 ? 160 : 20_000_000;
            box.center().set(random.nextFloat(-scale, scale), random.nextFloat(-64, 320), random.nextFloat(-scale, scale));
            box.extents().set(i % 3 == 0 ? -0f : random.nextFloat(100), random.nextFloat(40), random.nextFloat(90));
            box.rotation().rotationYXZ(random.nextFloat(-4, 4), random.nextFloat(-4, 4), random.nextFloat(-4, 4));
            main.obb().center().set(box.center()).add(5, -3, 2);
            // 每次以本体重新生成的顶点和极值为准，不允许沿用上一姿态。
            AABB expected = OBB.toAABB(List.of(box, main.obb()));
            AABB actual = RVP_VehicleBounds.combine(List.of(body), List.of(), main);
            assertArrayEquals(bits(expected), bits(actual));
        }
    }

    @Test
    void emptyOrDetachedKeepsOriginalFallback() {
        var main = cube(8);
        var part = mock(PartUnit.class);
        // 脱落后不再参与计算，不能因主块存在而扩展空车辆边界。
        when(part.isDetached()).thenReturn(true);
        assertNull(RVP_VehicleBounds.combine(List.of(), List.of(), main));
        assertNull(RVP_VehicleBounds.combine(List.of(), List.of(part), main));
        verify(part, never()).getPartCubeOBBs();
    }

    @Test
    void attachedPartAndMainDefineCollisionEdges() {
        var part = mock(PartUnit.class);
        var block = cube(-9);
        var main = cube(8);
        // 仅有部件也必须纳入主块。检查擦边、微小交叠和射线交点。
        when(part.getPartCubeOBBs()).thenReturn(List.of(block));
        AABB expected = OBB.toAABB(List.of(block.obb(), main.obb()));
        AABB actual = RVP_VehicleBounds.combine(List.of(), List.of(part), main);
        assertArrayEquals(bits(expected), bits(actual));
        assertFalse(actual.intersects(new AABB(actual.maxX, 0, 0, 12, 1, 1)));
        assertTrue(actual.intersects(new AABB(Math.nextDown(actual.maxX), 0, 0, 12, 1, 1)));
        Vec3 start = new Vec3(-40, 0, 0);
        assertEquals(expected.clip(start, Vec3.ZERO), actual.clip(start, Vec3.ZERO));
    }

    /** 模拟自定义部件过滤结构块。测试替身只使用重写的方法。 */
    private static class CustomPart extends PartUnit<PartUnitData> {
        CustomPart(PartUnitData data) {
            super(0, null, data);
        }

        @Override
        public List<OBB> getOBBs() {
            return List.of();
        }
    }

    @Test
    void customPartKeepsItsOwnObbsAndCannotCorruptOuterBounds() {
        var body = cube(12);
        var main = cube(0);
        var extra = cube(-25);
        var part = mock(CustomPart.class);
        // 模拟部件查询时重入，内层交还本体且不能覆写外层边界。
        when(part.getOBBs()).thenAnswer(call -> {
            assertNull(RVP_VehicleBounds.combine(List.of(main), List.of(), main));
            return List.of(extra.obb());
        });
        AABB actual = RVP_VehicleBounds.combine(List.of(body), List.of(part), main);
        assertArrayEquals(bits(OBB.toAABB(List.of(body.obb(), extra.obb(), main.obb()))), bits(actual));
        verify(part, never()).getPartCubeOBBs();
    }
}
