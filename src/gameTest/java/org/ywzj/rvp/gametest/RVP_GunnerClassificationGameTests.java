package org.ywzj.rvp.gametest;

import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.gunner.ai.GunnerTargeting;
import org.ywzj.rvp.entity.gunner.ai.RVP_GunnerEngagementNet;
import org.ywzj.rvp.entity.gunner.behavior.runtime.RVP_GunnerObservationService;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.entity.gunner.ai.profile.GunnerProfile;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerActionGateway;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerActionResult;
import org.ywzj.rvp.entity.gunner.behavior.config.RVP_GunnerBehaviorPlan;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.weapon.core.RVP_ProjectileWeapon;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.RadarUnitPojo;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;

/** 从 Gunner 实际发射事务观察自导分类的结果，再单独验证玩家的服务端发射许可。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_GunnerClassificationGameTests {
    @GameTest(template = "empty", batch = "rvp_gunner_iff")
    public static void authoritativeRelationsExpireAndSeparateGroups(GameTestHelper helper) {
        var level = helper.getLevel();
        // 使用真实服务端实体验证固定档案相同、实际阵营不同的分组与复核。
        var vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 8, 1)));
        var other = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 12, 1)));
        var gunner = helper.spawn(RVP_Entities.GUNNER.get(), 1, 8, 1);
        var ally = helper.spawn(RVP_Entities.GUNNER.get(), 1, 8, 2);
        var target = helper.spawn(RVP_Entities.GUNNER.get(), 1, 12, 1);
        var profile = new GunnerProfile("test", RVP_EnumGunnerFaction.ENEMY, RVP_GunnerBehaviorPlan.empty())
                .targeting(List.of("living"), false, 20, 1, 20);
        try (var iff = new RVP_TestIff()) {
            // 同一实体先为敌方，之后转友、最后未知，不能复用较早的观察结果。
            iff.assign(gunner, "A");
            iff.assign(vehicle, "A");
            iff.assign(ally, "A");
            iff.assign(target, "B");
            iff.assign(other, "B");
            var observation = RVP_GunnerObservationService.create(gunner, vehicle);
            helper.assertTrue(observation.managedRelation(target) == RVP_EnumIffRelation.HOSTILE
                    && GunnerTargeting.isValidDesignationTarget(gunner, vehicle, target, profile), "对局敌方未正确认定");
            helper.assertTrue(RVP_EcmIff.isHostileVehicle(vehicle, other), "对局内有归属的空车错误使用独立中立规则");
            // 同阵营共享，仅个人执行者豁免硬限制。
            RVP_GunnerEngagementNet.markEngaged(gunner, target, 60);
            helper.assertTrue(RVP_GunnerEngagementNet.isHardLockedFor(ally, target)
                    && !RVP_GunnerEngagementNet.isHardLockedFor(gunner, target), "同阵营共享记录错误");
            iff.assign(ally, "B");
            helper.assertTrue(!RVP_GunnerEngagementNet.isRecentlyEngaged(ally, target), "共享记录随成员跨阵营转移");
            iff.assign(ally, "");
            helper.assertTrue(!RVP_GunnerEngagementNet.isRecentlyEngaged(ally, target), "未知成员越权读取共享记录");
            iff.assign(target, "A");
            helper.assertTrue(!GunnerTargeting.isValidDesignationTarget(gunner, vehicle, target, profile),
                    "固定敌方档案覆盖了当前阵营");
            // 用已切换的目标执行旧候选，应在动作入口被拦截。
            var result = RVP_GunnerActionGateway.INSTANCE.weapons().engage(gunner, station(vehicle, 0), target, profile, false);
            helper.assertTrue(result == RVP_GunnerActionResult.GATED, "旧候选未在执行前按当前身份复核");
            iff.assign(target, "");
            iff.assign(other, "");
            helper.assertTrue(!GunnerTargeting.isValidDesignationTarget(gunner, vehicle, target, profile),
                    "未知身份被选为确认敌方");
            helper.assertTrue(!RVP_EcmIff.isHostileVehicle(vehicle, other)
                    && RVP_EcmIff.isHostileIllumination(other, vehicle), "未知身份的主动和被动处理混用");
        } finally {
            vehicle.discard();
            other.discard();
            gunner.discard();
            ally.discard();
            target.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_gunner_classification")
    public static void engageClassifiesTheSelectedProxyWeapon(GameTestHelper helper) {
        var level = helper.getLevel();
        // 雷达方块遮挡按真实地形判定；测试车放在地表上方，避免目标与本车之间隔着原版地形。
        var base = helper.absoluteVec(new Vec3(1, 0, 1));
        int surfaceY = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                net.minecraft.util.Mth.floor(base.x), net.minecraft.util.Mth.floor(base.z));
        var vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level,
                new Vec3(base.x, Math.max(base.y + 8, surfaceY + 4), base.z));
        var profile = new GunnerProfile("gametest", RVP_EnumGunnerFaction.FRIENDLY, RVP_GunnerBehaviorPlan.empty());
        var target = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level,
                ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_ciws_target"));
        target.setPos(vehicle.position().add(0, 210, 0));
        helper.assertTrue(level.addFreshEntity(target), "CIWS 测试目标未入世");
        for (String type : List.of("SARH", "ARH", "IR", "AIR", "NONE")) {
            boolean guided = !type.equals("NONE");
            // CIWS 在 200 格外选择制导弹，近处选择普通弹；同一列内改变高度，避开远方区块。
            target.setPos(vehicle.position().add(0, guided ? 210 : 40, 0));
            var gunner = helper.spawn(RVP_Entities.GUNNER.get(), 1, 8, 1);
            var root = station(vehicle, 0);
            var leaf = station(vehicle, 1);
            root.getRadarUnits().add(new RadarUnit(2, vehicle, new RadarUnitData(new RadarUnitPojo())));
            var weapon = weapon(leaf, "{\"guidance_type\":\"" + type + "\",\"guidance_target_distance_range\":\"[[0,512]]\"}", false);
            // 使用本体的真实代理及展开路径，分类只在 engage 的 CIWS 目标冷却中显现。
            root.indexedWeapons.add(new VehicleWeaponAgent(vehicle, leaf, 0));
            var result = RVP_GunnerActionGateway.INSTANCE.weapons().engage(gunner, root, target, profile, true);
            helper.assertTrue(result == RVP_GunnerActionResult.DISPATCHED, type + " 未发出：" + result);
            helper.assertTrue(weapon.getRemainAmmo() == 0, type + " 代理武器未实际出弹");
            helper.assertTrue(gunner.isCiwsTargetOnCooldown(target) == guided, type + " CIWS 自导分类错误");
            var fired = level.getEntitiesOfClass(RVP_MissileEntity.class, vehicle.getBoundingBox().inflate(5),
                    missile -> missile.getOwner() == gunner && missile.getRvpData() == weapon.getData());
            helper.assertTrue(fired.size() == 1, type + " 未找到本次发射实体");
            fired.get(0).discard();
            gunner.discard();
        }
        target.discard();
        vehicle.discard();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_gunner_classification")
    public static void gpsLaunchWithTerminalRadarNeedsNoEntityLock(GameTestHelper helper) {
        var level = helper.getLevel();
        var vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 8, 1)));
        var unit = station(vehicle, 0);
        var mixed = weapon(unit, "{\"guidance_type\":\"GPS\",\"terminal_guidance\":{\"guidance_type\":\"ARH\"}}", true);
        var player = FakePlayerFactory.getMinecraft(level);
        helper.assertTrue(unit.getLockedEntity() == null && mixed.getData().isHomingProjectile()
                && !mixed.getData().launchPhaseRequiresSeekerLock(), "混合配置的能力或初始锁错误");
        helper.assertTrue(mixed.shoot(List.of(unit.aimContext()), player) && mixed.getRemainAmmo() == 0,
                "GPS 主段在服务端被要求先锁实体");
        var fired = level.getEntitiesOfClass(RVP_MissileEntity.class, vehicle.getBoundingBox().inflate(5),
                missile -> missile.getOwner() == player && missile.getRvpData() == mixed.getData());
        helper.assertTrue(fired.size() == 1 && fired.get(0).getTargetEntity() == null, "无锁服务端发射未生成本发实体");
        fired.get(0).discard();
        vehicle.discard();
        helper.succeed();
    }

    /** 按本体部件构造器建立带默认枪口的武器站。 */
    private static WeaponUnit station(AbstractVehicle vehicle, int index) {
        var pojo = new WeaponUnitPojo();
        pojo.id = "station_" + index;
        return new WeaponUnit(index, vehicle, new WeaponUnitData(pojo));
    }

    /** 真实 RVP 武器装一发弹，让代理解包和服务端扣弹都能从同一对象核验。 */
    private static RVP_ProjectileWeapon weapon(WeaponUnit unit, String guidance, boolean requireLock) {
        var data = GsonUtil.GSON.fromJson("""
                {"life":40,"projectile_data":{"velocity":1},"guidance_data":%s,"fire_data":{"require_lock":%s}}
                """.formatted(guidance, requireLock), RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_gunner_weapon"));
        var weapon = new RVP_ProjectileWeapon(unit.getVehicle(), unit, 0, data, "test", RVP_Entities.RVP_MISSILE::get);
        weapon.setRemainAmmo(1);
        unit.weapons.add(weapon);
        unit.indexedWeapons.add(weapon);
        return weapon;
    }
}
