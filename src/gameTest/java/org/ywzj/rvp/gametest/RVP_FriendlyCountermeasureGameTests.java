package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamHelper;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureDecoyData;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.countermeasure.RVP_DecoyEntity;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.dircm.RVP_DircmRuntimeManager;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_SeekerTargetFilter;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.UUID;

/** 在真实服务端验证友方诱饵与飞越攻顶引信的阵营行为。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_FriendlyCountermeasureGameTests {
    @GameTest(template = "empty", batch = "rvp_friendly_dircm")
    public static void dircmIgnoresAlliedInfraredRound(GameTestHelper helper) {
        var level = helper.getLevel();
        var friendly = newTeam(level);
        Vec3 origin = helper.absoluteVec(new Vec3(1, 8, 1));
        var defense = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, 0, 4));
        var ally = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(-2, 0, -2));
        defense.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_dircm"));
        defense.setPower(100);
        setDriverTeam(defense, friendly);
        setDriverTeam(ally, friendly);
        String infrared = """
                {"guidance_data":{"guidance_type":"IR"}}
                """;
        var alliedShot = missile(level, ally, origin.add(0, 0, 1), infrared);
        var hostileShot = missile(level, null, origin, infrared);
        try {
            // 友方弹更近，通道仍应照射后方的非友方弹。
            RVP_DircmRuntimeManager.tick(defense);
            helper.assertTrue(!alliedShot.dircmJammed && hostileShot.dircmJammed,
                    "DIRCM 未跳过更近的友军红外弹");
        } finally {
            hostileShot.discard();
            alliedShot.discard();
            ally.discard();
            defense.discard();
            level.getScoreboard().removePlayerTeam(friendly);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_friendly_chaff")
    public static void chaffIgnoresFriendlyRounds(GameTestHelper helper) {
        verifyDecoyGuidance(helper, RVP_EnumGuidanceType.ARH, RVP_EnumCountermeasureType.CHAFF);
    }

    @GameTest(template = "empty", batch = "rvp_friendly_flares")
    public static void flaresIgnoreFriendlyRounds(GameTestHelper helper) {
        verifyDecoyGuidance(helper, RVP_EnumGuidanceType.IR, RVP_EnumCountermeasureType.FLARE);
    }

    @GameTest(template = "empty", batch = "rvp_friendly_top_attack")
    public static void topAttackArmsOnlyOverNonFriendlyVehicle(GameTestHelper helper) {
        var level = helper.getLevel();
        var friendly = newTeam(level);
        // 攻顶下视范围内只放本场景目标，避开其他批次在模板周围遗留的车辆。
        Vec3 column = helper.absoluteVec(new Vec3(1, 0, 4));
        Vec3 origin = new Vec3(column.x, level.getMaxBuildHeight() - 40, column.z);
        var launcher = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, 0, -20));
        var ally = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, -4, 0));
        var mob = EntityType.PIG.create(level);
        helper.assertTrue(mob != null, "未创建普通生物测试目标");
        mob.setPos(origin.add(0, -4, 0));
        level.addFreshEntity(mob);
        var shot = missile(level, launcher, origin, """
                {"fuse_data":{"top_attack_fuse_enabled":true,"top_attack_fuse_distance":8,
                 "top_attack_fuse_fov":35,"top_attack_smart_enabled":true}}
                """);
        try {
            setDriverTeam(launcher, friendly);
            setDriverTeam(ally, friendly);
            shot.tickFlyoverFuse();
            helper.assertTrue(shot.detectedTarget() == null, "友方载具或普通生物触发了攻顶引信");
            var opponent = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, -5, 0));
            try {
                shot.tickFlyoverFuse();
                helper.assertTrue(shot.detectedTarget() == opponent, "非友方载具未触发飞越攻顶");
            } finally {
                opponent.discard();
            }
        } finally {
            shot.discard();
            mob.discard();
            ally.discard();
            launcher.discard();
            level.getScoreboard().removePlayerTeam(friendly);
        }
        helper.succeed();
    }

    /** 通过实际数量门、持续跟踪筛选和转锁选择验证每种诱饵。 */
    private static void verifyDecoyGuidance(GameTestHelper helper, RVP_EnumGuidanceType guidance,
                                            RVP_EnumCountermeasureType type) {
        var level = helper.getLevel();
        var scoreboard = level.getScoreboard();
        var friendly = newTeam(level);
        var hostile = newTeam(level);
        // 高空空域避开其它批次遗留的地面方块、烟雾和干扰物。
        Vec3 anchor = helper.absoluteVec(new Vec3(1, 0, 1));
        Vec3 origin = new Vec3(anchor.x, level.getMaxBuildHeight() - 20, anchor.z);
        var launcher = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, -5, 0));
        var ally = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(1, 0, 7));
        var opponent = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(-1, 0, 7));
        setDriverTeam(launcher, friendly);
        setDriverTeam(ally, friendly);
        setDriverTeam(opponent, hostile);
        var shot = missile(level, launcher, origin, """
                {"guidance_data":{"guidance_type":"%s","max_lock_angle":60,
                 "interference_data":{"seeker_jam_limit":1}}}
                """.formatted(guidance.name()));
        var config = shot.getResolvedWeaponConfig().resolveActiveGuidanceConfig(RVP_GuidancePhase.MAIN);
        var own1 = decoy(helper, ally, type, origin.add(0, 0, 4));
        var own2 = decoy(helper, ally, type, origin.add(0, 0, 5));
        try {
            helper.assertTrue(launcher.getTeam() == friendly && ally.getTeam() == friendly && opponent.getTeam() == hostile,
                    type + " 测试载具的记分板阵营错误");
            helper.assertTrue(config.seekerJamLimit() == 1 && config.guidanceType() == guidance,
                    type + " 测试制导配置未解析");
            helper.assertTrue(RVP_CountermeasureState.isOpticalTargetVisible(shot, opponent),
                    type + " 测试弹与目标之间存在光学遮挡");
            helper.assertTrue(!RVP_SeekerTargetFilter.allows(shot, own1), type + " 友方诱饵可被继续追踪");
            var alliedResult = RVP_CountermeasureState.query(shot, opponent, guidance, config);
            helper.assertTrue(!alliedResult.isDenied(),
                    type + " 仅有友方诱饵时发生了脱锁 " + alliedResult
                            + " " + RVP_CountermeasureState.debugNearestDecoyString(shot, opponent, type, config));
            helper.assertTrue(RVP_CountermeasureState.findDecoyInSeekerCone(shot, opponent, type, config).isEmpty(),
                    type + " 友方诱饵进入了转锁候选");
            helper.assertTrue(RVP_ChaffJamHelper.countDecoysNear(launcher, opponent, 8, type) == 0,
                    type + " 友方诱饵计入中继雷达干扰");
            var enemy1 = decoy(helper, opponent, type, origin.add(0, 0, 6));
            var enemy2 = decoy(helper, opponent, type, origin.add(0, 0, 7));
            try {
                helper.assertTrue(RVP_SeekerTargetFilter.allows(shot, enemy1)
                                && RVP_SeekerTargetFilter.allows(shot, enemy2),
                        type + " 敌方诱饵被归为友方");
                var disruption = RVP_CountermeasureState.query(shot, opponent, guidance, config);
                helper.assertTrue(disruption.decoyed(), type + " 敌方诱饵未触发脱锁 " + disruption
                        + " " + RVP_CountermeasureState.debugNearestDecoyString(shot, opponent, type, config));
                var retargeted = RVP_CountermeasureState.findDecoyInSeekerCone(shot, opponent, type, config);
                helper.assertTrue(retargeted.filter(entity -> entity == enemy1 || entity == enemy2).isPresent(),
                        type + " 未转锁到刚抛撒的敌方诱饵 " + retargeted.map(Entity::getId));
                // 已计入记忆的诱饵，改为友方后应立即失效。
                scoreboard.addPlayerToTeam(opponent.getDriver().getScoreboardName(), friendly);
                helper.assertTrue(!RVP_CountermeasureState.query(shot, opponent, guidance, config).isDenied(),
                        type + " 改为友方后仍在导引头记忆中生效");
                // 恢复敌方后在真实服务端重新采样，再用同一弹的时钟验证失去接触后的边界。
                scoreboard.addPlayerToTeam(opponent.getDriver().getScoreboardName(), hostile);
                helper.assertTrue(RVP_CountermeasureState.query(shot, opponent, guidance, config).decoyed(),
                        type + " 未重新计入敌方诱饵");
                enemy1.discard();
                enemy2.discard();
                shot.tickCount += 19;
                helper.assertTrue(RVP_CountermeasureState.query(shot, opponent, guidance, config).decoyed(),
                        type + " 干扰物记忆提前过期");
                shot.tickCount++;
                helper.assertTrue(!RVP_CountermeasureState.query(shot, opponent, guidance, config).decoyed(),
                        type + " 离开视场达到 20 tick 后仍计入干扰");
            } finally {
                enemy1.discard();
                enemy2.discard();
            }
        } finally {
            own1.discard();
            own2.discard();
            shot.discard();
            launcher.discard();
            ally.discard();
            opponent.discard();
            scoreboard.removePlayerTeam(friendly);
            scoreboard.removePlayerTeam(hostile);
        }
        helper.succeed();
    }

    /** 使用生产弹体初始化和真实实体查询。 */
    private static TestMissile missile(ServerLevel level, AbstractVehicle launcher, Vec3 origin, String json) {
        var data = GsonUtil.GSON.fromJson(json, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_friendly_countermeasures"));
        // 玩家跟踪时本体从弹体自身读取武器 ID 编码生成包，必须在入世前传入。
        var shot = new TestMissile(level, data.getWeaponId());
        shot.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, launcher, launcher == null ? null : launcher.getDriver(), origin,
                new TestMissile.AimRot(0, 0), new Vec3(0, 0, 1));
        level.addFreshEntity(shot);
        return shot;
    }

    /** 按服务端抛撒流程在入世前写入诱饵来源。 */
    private static RVP_DecoyEntity decoy(GameTestHelper helper, AbstractVehicle source, RVP_EnumCountermeasureType type,
                                        Vec3 position) {
        var decoy = new RVP_DecoyEntity(RVP_Entities.RVP_DECOY.get(), source.level());
        decoy.initDecoy(type, GsonUtil.GSON.fromJson("{\"gravity\":0}", RVP_CountermeasureDecoyData.class));
        decoy.setSourceVehicle(source);
        decoy.setPos(position);
        helper.assertTrue(source.level().addFreshEntity(decoy), type + " 测试诱饵未加入世界");
        helper.assertTrue(source.level().getEntity(decoy.getId()) == decoy, type + " 测试诱饵无法从世界查询");
        return decoy;
    }

    /** 每个测试使用独立 Minecraft 队伍。 */
    private static PlayerTeam newTeam(ServerLevel level) {
        return level.getScoreboard().addPlayerTeam("rvp_" + UUID.randomUUID().toString().substring(0, 8));
    }

    /** 让本体载具的队伍由实际操作手派生。 */
    private static void setDriverTeam(AbstractVehicle vehicle, PlayerTeam team) {
        UUID id = UUID.randomUUID();
        var player = FakePlayerFactory.get((ServerLevel) vehicle.level(),
                new GameProfile(id, "rvp_" + id.toString().substring(0, 8)));
        vehicle.level().getScoreboard().addPlayerToTeam(player.getScoreboardName(), team);
        RVP_TestDriver.seat(vehicle).setOwner(player);
    }

    /** 通过生产引信执行一次飞越检测并读取它接管的实体。 */
    private static final class TestMissile extends RVP_MissileEntity {
        private TestMissile(ServerLevel level, ResourceLocation weaponId) {
            super(RVP_Entities.RVP_MISSILE.get(), level, weaponId);
        }

        private void tickFlyoverFuse() {
            tickTopAttackFuse();
        }

        private Entity detectedTarget() {
            return smartFuseDetectEntity;
        }
    }
}
