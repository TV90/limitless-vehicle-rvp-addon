package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.gametest.RVP_SuspensionGameTests.Observer;
import org.ywzj.rvp.vehicle.RVP_AimSync;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.List;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_AimGameTests {
    private static void check(GameTestHelper h, Observer player, float yaw, boolean full) {
        h.assertTrue(player.received.size() == 1, "偏航包数 " + player.received.size() + " 目标 " + yaw);
        var fields = player.received.remove(0).entries();
        h.assertTrue((full ? fields.size() > 7 : fields.size() == 1)
                && fields.stream().anyMatch(e -> e.index() == 4 && e.value().equals(yaw)), "偏航数据错误 " + fields);
    }

    @GameTest(template = "empty")
    public static void aimTracking(GameTestHelper h) {
        var level = h.getLevel();
        // 以实际装配的主站验证单人全量不会消费其他观察者的微差。
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(
                ResourceLocation.fromNamespaceAndPath("rvp", "lav25")).orElseThrow();
        var car = data.construct(level, h.absoluteVec(new Vec3(1, 3, 1)), 0, 0);
        if (car.seats.isEmpty()) car.initData();
        h.assertTrue(level.addFreshEntity(car), "测试车辆未入世");
        try {
            var unit = (WeaponUnit) car.seats.get(0).partUnit;
            var sync = unit.getSyncData();
            h.assertTrue(sync instanceof RVP_AimSync, "主武器站未接入");
            unit.setYAimRot(1);
            sync.tick();
            try (var a = new Observer(level, unit, "aim_a")) {
                check(h, a, 1, true);
                sync.tick();
                unit.setYAimRot(1.02f);
                sync.tick();
                h.assertTrue(a.received.isEmpty(), "单次微差提前发出");
                try (var b = new Observer(level, unit, "aim_b")) {
                    check(h, b, 1.02f, true);
                    sync.tick();
                    for (var viewer : List.of(a, b)) check(h, viewer, 1.02f, false);
                    unit.setYAimRot(1.03f);
                    sync.tick();
                    h.assertTrue(a.received.isEmpty() && b.received.isEmpty(), "稳定前微差应略去");
                    sync.tick();
                    for (var viewer : List.of(a, b)) check(h, viewer, 1.03f, false);

                    // 真实乘坐和换座路径，离开主站不能遗留未发送的最后角度。
                    h.assertTrue(a.player.startRiding(car, true) && car.getDriver() == a.player, "未坐上主驾驶位");
                    unit.setYAimRot(1.04f);
                    sync.tick();
                    h.assertTrue(car.changeSeat(a.player, 1), "换座失败");
                    for (var viewer : List.of(a, b)) check(h, viewer, 1.04f, false);

                    var origin = b.player.position();
                    b.player.setPos(origin.add(2048, 0, 0));
                    level.getChunkSource().move(b.player);
                    unit.setYAimRot(1.05f);
                    sync.tick();
                    b.player.setPos(origin);
                    level.getChunkSource().move(b.player);
                    check(h, b, 1.05f, true);
                    sync.tick();
                    check(h, a, 1.05f, false);
                }
            }
        } finally {
            car.discard();
        }
        h.succeed();
    }
}
