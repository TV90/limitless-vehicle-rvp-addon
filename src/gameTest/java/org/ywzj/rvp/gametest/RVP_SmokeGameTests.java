package org.ywzj.rvp.gametest;

import com.google.gson.Gson;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureSmokeData;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.countermeasure.RVP_SmokeEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;

/** 在真实服务端逐刻核对烟雾的视觉层和导弹干扰层。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_SmokeGameTests {
    @GameTest(template = "empty", batch = "rvp_smoke_fan", timeoutTicks = 80)
    public static void missileOnlyOuterLayer(GameTestHelper helper) {
        var level = helper.getLevel();
        Vec3 center = helper.absoluteVec(new Vec3(1, 60, 1));
        // 固定云心以隔离弹道，使用正式实体和双层参数推进生命周期。
        var cloud = new RVP_SmokeEntity(RVP_Entities.RVP_SMOKE.get(), level);
        cloud.initSmoke(new Gson().fromJson("""
                {"explode_tick":5,"grow_tick":45,"radius":10,"interference_radius":20,"gravity":0}
                """, RVP_CountermeasureSmokeData.class));
        cloud.setPos(center);
        level.addFreshEntity(cloud);
        var observer = new Marker(EntityType.MARKER, level);
        var missile = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level);
        helper.onEachTick(() -> {
            int age = cloud.tickCount;
            // 起爆前无干扰，两个范围都只在第 50 tick 达到上限。
            double progress = Math.max(0, age - 5) / 45.0;
            helper.assertTrue(Math.abs(cloud.getCurrentRadius() - 10 * progress) < 1e-4, "视觉展开时刻错误");
            helper.assertTrue(Math.abs(cloud.getCurrentInterferenceRadius() - 20 * progress) < 1e-4, "干扰展开时刻错误");
            if (age != 50) return;
            Vec3 start = center.add(15, 0, -25);
            Vec3 end = center.add(15, 0, 25);
            // 射线只穿过干扰层，普通观瞄仍可通视，导弹应被阻断。
            helper.assertTrue(RVP_CountermeasureState.findSightObstruction(observer, start, end) == null, "观瞄误用干扰层");
            helper.assertTrue(RVP_CountermeasureState.findSightObstruction(missile, start, end) == cloud, "导弹漏检外层");
            observer.setPos(center.add(15, 0, 0));
            // 校验目标中心与干扰边界，以及干扰层外的射线。
            helper.assertTrue(RVP_CountermeasureState.findSmokeContaining(observer) == cloud, "目标入烟漏判");
            observer.setPos(center.add(21, 0, 0));
            helper.assertTrue(RVP_CountermeasureState.findSmokeContaining(observer) == null, "干扰范围越界");
            helper.assertTrue(RVP_CountermeasureState.findSightObstruction(missile,
                    start.add(6, 0, 0), end.add(6, 0, 0)) == null, "粗筛盒被误用为干扰层");
            cloud.discard();
            helper.succeed();
        });
    }
}
