package org.ywzj.rvp.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.sight.RVP_ScopeOrigin;
import org.ywzj.rvp.vehicle.RVP_VehicleMultiWeapons;
import org.ywzj.rvp.weapon.core.RVP_ProjectileWeapon;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.laser.RVP_LaserRangefinder;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_LaserRangefinderGameTests {
    /** 测距使用发射部件当前的自定义弹药，覆盖组内换弹和 F 键换组。 */
    @GameTest(template = "empty", batch = "rvp_laser_rangefinder")
    public static void resolvesCustomAmmoWithinAndAcrossGroups(GameTestHelper helper) {
        var vehicle = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), helper.getLevel());
        // 使用包 JSON 的同一反序列化入口开启测距。
        var pojo = GsonUtil.GSON.fromJson("""
                {"id":"rangefinder_group_test","optical_sight_type":"crt_ui",
                "rvp_laser_rangefinder":true,"rvp_scope_reticle":"china_scope"}
                """,
                WeaponUnitPojo.class);
        var station = new WeaponUnit(0, vehicle, new WeaponUnitData(pojo));
        helper.assertTrue(station.getData() instanceof WeaponUnitDataExt ext
                && "china_scope".equals(ext.ywzj_rvp$getScopeReticle()), "武器站未加载自定义 CRT 准星");
        var cannon = new WeaponUnit(1, vehicle, new WeaponUnitData(new WeaponUnitPojo()));
        var first = customAmmo(cannon, 0, "first");
        var alternative = customAmmo(cannon, 1, "alternative");
        var otherGroup = customAmmo(cannon, 2, "other_group");
        var group = new RVP_VehicleMultiWeapons(vehicle, cannon, 0, List.of(first, alternative), "first_group");
        var secondGroup = new RVP_VehicleMultiWeapons(vehicle, cannon, 1, List.of(otherGroup), "second_group");
        var slot = new RVP_VehicleMultiWeapons(vehicle, cannon, 0, List.of(group, secondGroup), "combined");
        cannon.weapons.add(slot);
        station.weapons.add(new VehicleWeaponAgent(vehicle, cannon, 0));
        cannon.setCurrentWeaponIndex(0);
        station.setCurrentWeaponIndex(0);

        helper.assertTrue(RVP_LaserRangefinder.selectedWeapon(station) == first, "测距未识别初始弹种");
        // 调用组内弹种切换和外层 F 键使用的本体换弹入口。
        group.cycleSubWeapon(true);
        helper.assertTrue(RVP_LaserRangefinder.selectedWeapon(station) == alternative, "组内换弹后测距仍使用旧弹种");
        slot.cycleSubWeapon(true);
        helper.assertTrue(RVP_LaserRangefinder.selectedWeapon(station) == otherGroup, "组间换弹后测距仍使用上一组");
        slot.cycleSubWeapon(true);
        helper.assertTrue(RVP_LaserRangefinder.selectedWeapon(station) == alternative, "返回原组后测距未保留组选项");
        helper.succeed();
    }

    /** 暂不发射的自定义机炮弹，用于核对测距读取的具体弹药对象。 */
    private static RVP_ProjectileWeapon customAmmo(WeaponUnit cannon, int index, String name) {
        var data = new RVP_WeaponData();
        data.setWeaponKind(RVP_EnumWeaponKind.MACHINEGUN);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_rangefinder_" + name));
        return new RVP_ProjectileWeapon(cannon.getVehicle(), cannon, index, data, name, RVP_Entities.RVP_BULLET::get);
    }

    @GameTest(template = "empty", batch = "rvp_laser_rangefinder")
    public static void usesNearestVisibleVehicleBoxCenter(GameTestHelper helper) {
        var level = helper.getLevel();
        Vec3 anchor = helper.absoluteVec(new Vec3(1.5, 0.5, 1.5));
        Vec3 origin = new Vec3(anchor.x, level.getMaxBuildHeight() - 20.5, anchor.z);
        Vec3 direction = new Vec3(0, 0, 1);
        Vec3 center = origin.add(0, 0.15, 6);
        var source = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.subtract(0, 1, 1));
        var target = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), level) {
            {
                centerOffset = Vec3.ZERO;
                mainCubeOBB = VehicleCubeOBB.defaultCube();
                dataInitialized = true;
            }
            @Override public void tick() { baseTick(); }
            @Override public List<OBB> getOBBs() { return new ArrayList<>(List.of(getMainCubeOBB().obb())); }
        };
        target.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "rangefinder_target_test"));
        target.getMainCubeOBB().obb().setCenter(center.toVector3f());
        target.setPos(center);
        helper.assertTrue(level.addFreshEntity(target), "测试载具未入世");
        var shooter = FakePlayerFactory.getMinecraft(level);
        BlockPos wall = BlockPos.containing(origin.add(direction.scale(3)));
        var originalWall = level.getBlockState(wall);
        try {
            var pojo = new WeaponUnitPojo();
            pojo.id = "rangefinder_test";
            pojo.opticalSightType = WeaponUnitData.OpticalSightType.OPERATOR;
            pojo.operatorViewOffset = new Vec3(0, 1, 1);
            pojo.operatorOnWeaponUnit = false;
            var station = new WeaponUnit(0, source, new WeaponUnitData(pojo));
            Vec3 sight = RVP_ScopeOrigin.position(station, 1);
            helper.assertTrue(sight.distanceTo(origin) < 0.001, "专服观瞄挂点与测试位置不一致：" + sight);
            helper.assertTrue(level.getBlockState(BlockPos.containing(sight)).isAir() && originalWall.isAir(),
                    "测距测试需要开阔空域");
            var hit = RVP_LaserRangefinder.measure(level, source, shooter, sight, direction, 10);
            helper.assertTrue(hit != null && hit.targetVehicle() == target && hit.point().distanceTo(center) < 0.001,
                    "没有取到近处载具命中盒中心。实测=" + hit + " AABB=" + target.getBoundingBox());
            helper.assertTrue(RVP_LaserRangefinder.measure(level, source, shooter, origin, direction, 2) == null,
                    "超出视距的载具仍返回测距结果");

            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            var blocked = RVP_LaserRangefinder.measure(level, source, shooter, origin, direction, 10);
            helper.assertTrue(blocked != null && blocked.targetVehicle() == null
                    && BlockPos.containing(blocked.point().add(direction.scale(0.01))).equals(wall),
                    "测距穿过了遮挡方块");
        } finally {
            level.setBlockAndUpdate(wall, originalWall);
            target.discard();
            source.discard();
        }
        helper.succeed();
    }
}
