package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeController;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.RadarUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 实际反辐射选源、关机记忆与换源后的弧线参考保存。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_ArcLoftGameTests {
    @GameTest(template = "empty", batch = "rvp_arc_loft")
    public static void keepsLaunchReferenceAcrossRadarChanges(GameTestHelper helper) throws IOException {
        var level = helper.getLevel();
        // 读取权威试点武器，两个真实雷达留在测试区块，弹体只执行制导入口。
        var json = Files.readString(Path.of("../../limitless_vehicle/rvp/data/rvp/weapons/ea18g_agm88.json"));
        var data = GsonUtil.GSON.fromJson(json, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath("rvp", "ea18g_agm88"));
        Vec3 point = helper.absoluteVec(new Vec3(1, 80, 1));
        Vec3 launch = point.add(0, 0, -500);
        var first = RVP_MissileAlertGameTests.spawnTargetVehicle(level, point);
        var second = RVP_MissileAlertGameTests.spawnTargetVehicle(level, point.add(3, 0, 0));
        try {
            // 用真实发射初始化与雷达锁定信号，不注入外部意图。
            var shot = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level, data.getWeaponId());
            var aim = new RVP_BaseBullet.AimRot(0, 0);
            shot.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, null, null, launch, aim, new Vec3(0, 0, 1));
            shot.finalizeSpawnOrientation(aim);
            var radar = activateRadar(first, shot);
            // 模拟点火后的连续三次观测，保持真实扫描间隔和记忆逻辑。
            shot.tickCount = 12;
            helper.assertTrue(RVP_GuidanceRuntimeController.tick(shot)
                    && shot.hasAntiRadiationSignalAcquired(), "未获得首个雷达信号");
            Vec3 original = shot.getLastGuidancePos();
            helper.assertTrue(original != null && original.distanceTo(point) < 1, "弧线污染了真实雷达记忆");
            // 关机后应继续使用原目标记忆，开启另一部雷达后重新扫描。
            radar.toggle(false);
            shot.tickCount++;
            helper.assertTrue(RVP_GuidanceRuntimeController.tick(shot)
                    && original.equals(shot.getLastGuidancePos()), "关机后目标记忆丢失");
            activateRadar(second, shot);
            shot.tickCount++;
            helper.assertTrue(RVP_GuidanceRuntimeController.tick(shot)
                    && shot.getLastGuidancePos().distanceTo(original) > 2, "未切换目标");
            // 在不同于原点的位置存档，读回后不能用当前目标重新初始化弧线。
            shot.setPos(launch.add(0, 20, 150));
            CompoundTag tag = shot.saveWithoutId(new CompoundTag());
            var restored = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level, data.getWeaponId());
            restored.load(tag);
            helper.assertTrue(launch.equals(restored.getVirtualMidcourseLaunchPosition())
                    && original.equals(restored.rememberArcLoftOriginTarget(second.position())), "存档恢复后弧线重置");
        } finally {
            first.discard();
            second.discard();
        }
        helper.succeed();
    }

    private static RadarUnit activateRadar(AbstractVehicle vehicle, RVP_MissileEntity shot) {
        // 调用本体雷达的锁定入口，产生可持续观测的信号。
        var pojo = new RadarUnitPojo();
        // 辐射源按雷达部件 ID 检查损伤模块，空 ID 无法作为有效辐射源。
        pojo.id = "test_radar";
        pojo.maxScanDistance = 1000;
        var radar = new RadarUnit(vehicle.getPartUnits().size(), vehicle, new RadarUnitData(pojo));
        vehicle.getPartUnits().add(radar);
        radar.setLockedEntity(shot);
        return radar;
    }
}
