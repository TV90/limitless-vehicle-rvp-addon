package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.RVP_TacticalRevealSyncService;
import org.ywzj.rvp.iff.RVP_TacticalVisibility;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.rvp.weapon.core.RVP_TargetingPodWeapon;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;

import java.util.List;
import java.util.UUID;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_TargetingPodMarkersGameTests {

    /** 同维度的两队各自得到自己的坐标，加入他队后只看到新队伍的标记。 */
    @GameTest(template = "empty", batch = "rvp_targeting_pod")
    public static void blockMarksStayWithTheirTeam(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var owner = player(level, "rvp_pod_owner");
        var ally = player(level, "rvp_pod_ally");
        var enemy = player(level, "rvp_pod_enemy");
        var unteamed = player(level, "rvp_pod_solo");
        var scores = level.getScoreboard();
        var blue = scores.addPlayerTeam("rvp_pod_blue");
        var red = scores.addPlayerTeam("rvp_pod_red");
        Vec3 point = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO));
        Vec3 enemyPoint = point.add(1, 0, 0);
        Vec3 privatePoint = point.add(0, 0, 1);
        long expires = level.getGameTime() + 2;
        try {
            scores.addPlayerToTeam(owner.getScoreboardName(), blue);
            scores.addPlayerToTeam(ally.getScoreboardName(), blue);
            scores.addPlayerToTeam(enemy.getScoreboardName(), red);
            RVP_MarkedTargetManager.markBlock(owner, point, expires, true);
            helper.assertTrue(point.equals(blockPos(ally)), "同队玩家未收到方块标记");
            helper.assertTrue(blockPos(enemy) == null && blockPos(unteamed) == null,
                    "敌对或无队玩家看到了方块标记");

            RVP_MarkedTargetManager.markBlock(enemy, enemyPoint, expires, true);
            RVP_MarkedTargetManager.markBlock(owner, privatePoint, expires, false);
            helper.assertTrue(privatePoint.equals(blockPos(owner)) && point.equals(blockPos(ally)),
                    "关闭共享的标记影响了队友的标记");
            helper.assertTrue(enemyPoint.equals(blockPos(enemy)), "敌方标记被其他队伍覆盖");
            scores.addPlayerToTeam(ally.getScoreboardName(), red);
            helper.assertTrue(enemyPoint.equals(blockPos(ally)), "换队后没有按新阵营计算可见坐标");
            for (ServerLevel anotherLevel : level.getServer().getAllLevels()) {
                if (anotherLevel != level) {
                    var otherDimension = new FakePlayer(anotherLevel, owner.getGameProfile());
                    helper.assertTrue(blockPos(otherDimension) == null, "方块标记跨维度泄漏");
                }
            }
        } finally {
            scores.removePlayerTeam(blue);
            scores.removePlayerTeam(red);
        }
        helper.runAfterDelay(3, () -> {
            RVP_MarkedTargetManager.tick(level);
            helper.assertTrue(blockPos(owner) == null, "方块标记到期后仍可见");
            helper.succeed();
        });
    }

    /** 用实际吊舱射击入口扫描近距离的玩家和生物，并验证网络快照携带世界坐标。 */
    @GameTest(template = "empty", batch = "rvp_targeting_pod")
    public static void entityScanIncludesPlayerAndMobPositions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var owner = player(level, "rvp_pod_scanner");
        Vec3 start = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 5, 0);
        var vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start.add(0, -2, 0));
        var target = RVP_MissileAlertGameTests.listen(level, "rvp_pod_target", start.add(0, 0, 4));
        var cow = EntityType.COW.create(level);
        try {
            // 眼睛在锥内，脚底在窄锥外。分别验证玩家和生物类别。
            target.player().setPos(start.add(0.05, -target.player().getEyeHeight(), 4));
            cow.setPos(start.add(-0.05, -cow.getEyeHeight(), 5));
            cow.setNoAi(true);
            helper.assertTrue(level.addFreshEntity(cow), "测试目标未加入世界");
            var pojo = new WeaponUnitPojo();
            pojo.id = "targeting_pod_test";
            var unit = new WeaponUnit(0, vehicle, new WeaponUnitData(pojo));
            var data = GsonUtil.GSON.fromJson("""
                    {"targeting_pod_data":{"mode":"entity","spot_range":10,"spot_angle":5,
                    "mark_duration":20,"target_filter":["player","living"]}}
                    """, RVP_WeaponData.class);
            data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_targeting_pod"));
            data.setWeaponKind(RVP_EnumWeaponKind.TARGETING_POD);
            var weapon = new RVP_TargetingPodWeapon(vehicle, unit, 0, data, "targeting_pod_test");
            weapon.setRemainAmmo(1);
            var aim = new AimContext();
            aim.from = start;
            aim.direction = Vec2.ZERO;
            helper.assertTrue(weapon.shoot(List.of(aim), owner), "实体吊舱未执行扫描");

            // 直接构造真实服务端快照，不依赖私有方法签名。
            var snapshot = RVP_TacticalRevealSyncService.buildSnapshot(owner);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                S2CTacticalRevealSnapshot.encode(snapshot, buffer);
                var decoded = S2CTacticalRevealSnapshot.decode(buffer);
                helper.assertTrue(decoded.markedEntries.size() == 2, "服务端未同时标记玩家和生物");
                for (var entity : List.of(target.player(), cow)) {
                    Vec3 head = new Vec3(entity.getX(), entity.getBoundingBox().maxY + 0.8, entity.getZ());
                    helper.assertTrue(decoded.markedEntries.stream()
                            .anyMatch(entry -> entry.entityId() == entity.getId() && entry.pos().equals(head)),
                            "客户端未追踪实体时无法从快照取得标记位置");
                }
            } finally {
                buffer.release();
            }
        } finally {
            target.close();
            cow.discard();
            vehicle.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_targeting_pod")
    public static void occupiedVehicleReplacesPassengerMarks(GameTestHelper helper) {
        var level = helper.getLevel();
        var observer = player(level, "rvp_pod_mount_observer");
        Vec3 start = helper.absoluteVec(new Vec3(0.5, 18, 0.5));
        var source = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start.add(0, -2, 0));
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start.add(0, -0.5, 5));
        var driver = RVP_MissileAlertGameTests.listen(level, "rvp_pod_mount_driver", target.position());
        var rider = RVP_MissileAlertGameTests.listen(level, "rvp_pod_mount_rider", target.position());
        var board = level.getScoreboard();
        var blue = board.addPlayerTeam("rvp_pod_mount");
        try {
            helper.assertTrue(driver.player().startRiding(target, true) && rider.player().startRiding(target, true),
                    "测试乘员未上车");
            var pojo = new WeaponUnitPojo();
            pojo.id = "targeting_pod_test";
            var unit = new WeaponUnit(0, source, new WeaponUnitData(pojo));
            var data = GsonUtil.GSON.fromJson("""
                    {"targeting_pod_data":{"mode":"entity","spot_range":8,"spot_angle":20,
                    "mark_duration":20,"target_filter":["vehicle","player"]}}
                    """, RVP_WeaponData.class);
            data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_targeting_pod"));
            data.setWeaponKind(RVP_EnumWeaponKind.TARGETING_POD);
            var weapon = new RVP_TargetingPodWeapon(source, unit, 0, data, "targeting_pod_test");
            weapon.setRemainAmmo(1);
            var aim = new AimContext();
            aim.from = start;
            aim.direction = Vec2.ZERO;
            helper.assertTrue(weapon.shoot(List.of(aim), observer), "实体吊舱未执行扫描");

            var marks = RVP_MarkedTargetManager.getMarkedEntityEntries(observer);
            helper.assertTrue(marks.size() == 1 && marks.get(0).entityId() == target.getId()
                            && marks.get(0).iffType() == RVP_MarkedTargetManager.IFF_HOSTILE,
                    "同一辆车上的乘员产生了多余的标记，或载具阵营错误");
            rider.player().stopRiding();
            helper.assertTrue(RVP_MarkedTargetManager.getMarkedEntityEntries(observer).size() == 1,
                    "下车后复现了扫描时错误生成的个人标记");
            RVP_MarkedTargetManager.markEntity(observer, rider.player(), level.getGameTime() + 20, true);
            helper.assertTrue(RVP_MarkedTargetManager.getMarkedEntityEntries(observer).size() == 2,
                    "徒步目标未取得单独标记");
            helper.assertTrue(rider.player().startRiding(target, true), "带标记的测试乘员未上车");
            helper.assertTrue(RVP_MarkedTargetManager.getMarkedEntityEntries(observer).size() == 1,
                    "上车后的旧个人标记未归并到载具");

            for (var teammate : List.of(observer, driver.player(), rider.player())) {
                board.addPlayerToTeam(teammate.getScoreboardName(), blue);
            }
            helper.assertTrue(RVP_MarkedTargetManager.getMarkedEntityEntries(observer).get(0).iffType()
                            == RVP_MarkedTargetManager.IFF_FRIENDLY,
                    "乘员换队后载具未按最新阵营显示");
        } finally {
            board.removePlayerTeam(blue);
            rider.close();
            driver.close();
            target.discard();
            source.discard();
        }
        helper.succeed();
    }

    /** 同一原版队伍中的敌对方不得读取标记，死亡与换边的清理时机不同。 */
    @GameTest(template = "empty", batch = "rvp_targeting_pod")
    public static void matchMarksAndViewerScope(GameTestHelper helper) {
        var level = helper.getLevel();
        var owner = player(level, "iff_owner");
        var ally = player(level, "iff_ally");
        var enemy = player(level, "iff_enemy");
        var board = level.getScoreboard();
        var same = board.addPlayerTeam("iff_opposite");
        var pos = helper.absoluteVec(new Vec3(0.5, 3, 0.5));
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, pos);
        long until = level.getGameTime() + 30;
        try (var iff = new RVP_TestIff()) {
            board.addPlayerToTeam(owner.getScoreboardName(), same);
            board.addPlayerToTeam(enemy.getScoreboardName(), same);
            // 同局同阵营无原版同队。敌对方与标记者反而原版同队。
            iff.assign(owner, "A");
            iff.assign(ally, "A");
            iff.assign(enemy, "B");
            helper.assertTrue(RVP_IffApi.relation(owner, ally) == RVP_EnumIffRelation.FRIENDLY
                    && RVP_IffApi.relation(owner, enemy) == RVP_EnumIffRelation.HOSTILE, "阵营被原版队伍覆盖");
            helper.assertTrue(RVP_IffApi.relation(owner, target) == RVP_EnumIffRelation.UNKNOWN
                    && !RVP_TacticalVisibility.canSee(ally, target), "未知直接取得常显权限");
            iff.assign(target, "B");
            // 未追踪、未揭示的敌车没有位置和敌方编号。
            var before = RVP_TacticalRevealSyncService.buildSnapshot(ally);
            helper.assertTrue(before.hostileEntityIds.isEmpty() && !RVP_TacticalVisibility.canSee(ally, target), "未授权敌车泄漏");
            var first = RVP_MarkedTargetManager.markOrRefresh(owner, target, until, true);
            helper.assertTrue(first != null && first.owner().equals(owner.getUUID()), "首次发现未记录");
            helper.assertTrue(RVP_MarkedTargetManager.markOrRefresh(ally, target, until + 10, true) == null,
                    "延长标记被当成新发现");
            RVP_MarkedTargetManager.markEntity(ally, target, level.getGameTime(), true);
            helper.assertTrue(RVP_MarkedTargetManager.sharedMark(level, iff.matchId(), "A", target.getUUID()) == first
                    && RVP_MarkedTargetManager.sharedMark(level, iff.matchId(), "B", target.getUUID()) == null,
                    "短时刷新覆盖了原标记或跨阵营可读");
            RVP_MarkedTargetManager.markBlock(owner, pos, until, true);
            var shown = RVP_TacticalRevealSyncService.buildSnapshot(ally);
            helper.assertTrue(shown.scope.matchId().equals(iff.matchId()) && shown.markedEntries.size() == 1
                    && shown.hostileEntityIds.contains(target.getId()) && RVP_TacticalVisibility.canSee(ally, target),
                    "已授权对象未出现在真实快照中");
            helper.assertTrue(pos.equals(blockPos(ally)) && blockPos(enemy) == null
                    && RVP_MarkedTargetManager.getMarkedEntityEntries(enemy).isEmpty(), "共享范围错误");
            // 个体私有坐标不得覆盖同阵营的共享范围。
            var personal = pos.add(1, 0, 0);
            RVP_MarkedTargetManager.markBlock(owner, personal, until, false);
            helper.assertTrue(personal.equals(blockPos(owner)) && pos.equals(blockPos(ally)), "个人标记越权");
            iff.assign(owner, "A", false);
            helper.assertTrue(blockPos(owner) == null && pos.equals(blockPos(ally)), "阵亡清理影响队友");
            iff.assign(ally, "A", false);
            var revoked = RVP_TacticalRevealSyncService.buildSnapshot(ally);
            helper.assertTrue(revoked.scope.version() > shown.scope.version() && revoked.markedEntries.isEmpty()
                    && blockPos(ally) == null && !RVP_TacticalVisibility.canSee(ally, target), "待部署仍有旧权限");
            iff.assign(ally, "A");
            iff.assign(target, "A");
            helper.assertTrue(RVP_MarkedTargetManager.getMarkedEntityEntries(ally).isEmpty()
                    && RVP_IffApi.relation(ally, target).friendly(), "缴获后继续显示敌方标记");
            RVP_MarkedTargetManager.removeOwner(level, owner.getUUID());
            iff.assign(owner, "B");
            helper.assertTrue(blockPos(ally) == null && blockPos(owner) == null, "换边残留标记");
        } finally {
            // 仅清理本例的标记者与原版测试队伍。
            RVP_MarkedTargetManager.removeOwner(level, owner.getUUID());
            board.removePlayerTeam(same);
            target.discard();
        }
        helper.succeed();
    }

    private static FakePlayer player(ServerLevel level, String name) {
        return new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
    }

    private static Vec3 blockPos(ServerPlayer player) {
        var mark = RVP_MarkedTargetManager.getMarkedBlock(player);
        return mark != null ? mark.pos() : null;
    }
}
