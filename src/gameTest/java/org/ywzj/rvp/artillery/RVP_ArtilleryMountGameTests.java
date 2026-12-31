package org.ywzj.rvp.artillery;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.LauncherDeployRuntimeManager;
import org.ywzj.rvp.config.RVP_LauncherDeployConfigCache;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

/** 使用实际赞助包检查驾驶位、展开限制、发射口选择与两种转台结构。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_ArtilleryMountGameTests {
    @GameTest(template = "empty", batch = "rvp_artillery_mount")
    public static void singleStationAndIndependentCradle(GameTestHelper helper) {
        verify(helper, "phl191");
        verify(helper, "pcl181");
        helper.succeed();
    }

    private static void verify(GameTestHelper h, String path) {
        // 让本体按正式配置构建车辆、父子组、操作站和多选弹种。
        var id = ResourceLocation.parse("rvp_sponsor:" + path);
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElseThrow();
        var vehicle = data.construct(h.getLevel(), h.absoluteVec(new Vec3(1, 20, 1)), 0, 0);
        if (vehicle.seats.isEmpty()) vehicle.initData();
        h.assertTrue(h.getLevel().addFreshEntity(vehicle), "炮车入世失败 " + path);
        try {
            var seat = (WeaponUnit) vehicle.seats.get(0).partUnit;
            // 只检查驾驶位实际能切到的炮兵弹种，按发射站绑定展开规则。
            int checked = 0;
            for (int i = 0; i < seat.weapons.size(); i++) {
                seat.setCurrentWeaponIndex(i);
                if (!(seat.getCurrentWeapon().orElseThrow() instanceof VehicleMultiWeapons slot)) continue;
                for (int index = 0; index < slot.getSubWeapons().size(); index++) {
                    slot.setSelectedIndex(index);
                    if (!(slot.getSelectedWeapon() instanceof RVP_WeaponBase weapon)
                            || !RVP_RocketBallistics.supportsArtilleryMap(weapon.getData())) continue;
                    var rule = RVP_LauncherDeployConfigCache.get(id).stream()
                            .filter(r -> r.pitchPartUnitId().equals(weapon.getWeaponUnit().getId()))
                            .findFirst().orElseThrow();
                    checked++;
                    weapon.setRemainAmmo(weapon.getMaxCapacity());
                    // 显式切换两种部署快照。收放时可读射界，但不能逆解或提交待发。
                    LauncherDeployRuntimeManager.clearVehicle(vehicle.getId(), false);
                    h.assertTrue(RVP_ArtillerySolver.resolveContext(vehicle, seat) == null, "未展开也能解算");
                    var preview = RVP_ArtillerySolver.inspectMount(vehicle, seat, null);
                    h.assertTrue(preview != null && !preview.deployed(), "未展开丢失射界");
                    LauncherDeployRuntimeManager.put(vehicle.getId(), rule.id(),
                            new LauncherDeployRuntimeManager.Snapshot(LauncherDeployRuntimeManager.State.OPEN,
                                    rule.deployTimeTick(), rule.deployedPitch(), 0), false);
                    var c = RVP_ArtillerySolver.resolveContext(vehicle, seat);
                    // 驾驶位可直接回转，也可代理独立转台。核对配置实际指向的部件实例。
                    var turn = vehicle.getPartUnit(rule.freeAimYawPartUnitId()).orElseThrow();
                    h.assertTrue(c != null && c.operatorUnit() == seat && c.weapon() == weapon
                                    && c.launchUnit() == weapon.getWeaponUnit() && c.yawUnit() == turn,
                            path + " 未识别实际发射站 " + weapon.getData().getWeaponId());
                    var limits = RVP_ArtillerySolver.limits(c);
                    h.assertTrue(limits.right() > limits.left()
                                    && RVP_ArtillerySolver.flatRange(c, limits) > 0, path + " 射程或水平射界为空 " + c.weaponId());
                    var ports = c.data().getLaunchBoltIndices();
                    if (ports.size() > 1) {
                        h.assertTrue(c.bolt() == c.launchUnit().getBolts().get(ports.get(0)), "首发出口错误");
                        weapon.setRemainAmmo(weapon.getMaxCapacity() - 1);
                        var next = RVP_ArtillerySolver.resolveContext(vehicle, seat);
                        h.assertTrue(next.bolt() == next.launchUnit().getBolts().get(ports.get(1)), "余弹未切换预测出口");
                    }
                }
            }
            h.assertTrue(checked > 0, path + " 驾驶位未找到炮兵弹种");
        } finally {
            LauncherDeployRuntimeManager.clearVehicle(vehicle.getId(), false);
            vehicle.discard();
        }
    }
}
