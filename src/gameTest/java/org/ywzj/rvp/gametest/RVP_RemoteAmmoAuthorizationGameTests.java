package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileManager;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.network.remotevisibility.RVP_RemoteAmmoVisualBroadcastService;
import org.ywzj.rvp.network.RVP_RemoteAmmoSyncService;
import org.ywzj.rvp.network.S2CRemoteAmmoSnapshot;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.rvp.server.remotevisibility.RVP_EntityTrackingRange;
import org.ywzj.rvp.uav.RVP_DeployableUavLinkRegistry;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.RadarUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

/** 在真实已加载世界调用远距快照收集，验证视觉授权和雷达目标。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_RemoteAmmoAuthorizationGameTests {
    /** 直接检查发包条目，独立渲染可见不授予战术地图坐标。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void tacticalCoordinatesRequireViewerGrant(GameTestHelper helper) {
        try (var scene = new Scene(helper); var iff = new RVP_TestIff()) {
            var viewer = scene.player;
            var other = scene.observer("iff_remote_2");
            iff.assign(viewer, "A");
            iff.assign(other, "A");
            var shot = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), scene.level);
            var data = GsonUtil.GSON.fromJson("{\"life\":100}", RVP_WeaponData.class);
            data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
            data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_remote_ammo"));
            // 复用生产构造路径，当前载具不能改写对象的历史归属。
            shot.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, scene.vehicle, null,
                    scene.origin.add(0, 5, 0), new RVP_MissileEntity.AimRot(0, 0), Vec3.ZERO);
            scene.add(shot);
            try {
                helper.assertTrue(tacticalEntry(viewer, shot) == null, "未授权的未知坐标进入地图包");
                iff.assign(shot, "B");
                helper.assertTrue(tacticalEntry(viewer, shot) == null, "未授权的敌方坐标进入地图包");
                RVP_MarkedTargetManager.markEntity(viewer, shot, scene.level.getGameTime() + 30, false);
                var granted = tacticalEntry(viewer, shot);
                helper.assertTrue(granted != null && granted.affiliation() == S2CRemoteAmmoSnapshot.Affiliation.HOSTILE
                        && granted.guidancePos() == null && tacticalEntry(other, shot) == null, "私人标记泄漏或未生效");
                iff.assign(shot, "");
                helper.assertTrue(tacticalEntry(viewer, shot).affiliation() == S2CRemoteAmmoSnapshot.Affiliation.UNKNOWN,
                        "有标记的未知目标被擅自判敌");
                iff.assign(viewer, "A", false);
                helper.assertTrue(tacticalEntry(viewer, shot) == null, "撤销部署后仍能读取私人标记");
                iff.assign(shot, "A");
                helper.assertTrue(tacticalEntry(other, shot).affiliation() == S2CRemoteAmmoSnapshot.Affiliation.FRIEND,
                        "已确认的友军未进入地图包");
                // 相同编号跨局后即便保留标记，也不能作为普通未知对象发给原观察者。
                iff.assign(viewer, "A");
                iff.expire(shot);
                helper.assertTrue(tacticalEntry(viewer, shot) == null
                        && RVP_MarkedTargetManager.getMarkedEntityEntries(viewer).isEmpty(), "旧对局来源借标记恢复可见");
                // 模拟运行态持久化，快照不能与原对象共享可变的归属标签。
                shot.getPersistentData().putString("gameTestMatch", "original");
                var saved = shot.saveVirtualRuntimeData();
                shot.getPersistentData().putString("gameTestMatch", "changed");
                shot.restoreVirtualRuntimeData(saved);
                helper.assertTrue("original".equals(shot.getPersistentData().getString("gameTestMatch")), "重建丢失原始身份");
            } finally {
                RVP_MarkedTargetManager.removeOwner(scene.level, viewer.getUUID());
            }
        }
        helper.succeed();
    }

    /** 分别验证弹药与目标授权。队友能看到弹体也不应获得其制导信息。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void missileLinkRequiresTargetGrant(GameTestHelper h) {
        try (var scene = new Scene(h); var iff = new RVP_TestIff()) {
            var viewer = scene.player;
            var friend = scene.observer("link_friend");
            iff.assign(viewer, "A");
            iff.assign(friend, "A");
            var target = scene.missile(24);
            iff.assign(target, "B");
            // 通过实际快照入口检查导弹换靶、撤权及失锁，不能从车站推断。
            var id = ResourceLocation.parse("ywzj_rvp:gametest_link");
            var shot = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), scene.level, id);
            var data = GsonUtil.GSON.fromJson("""
                    {"life":100,"virtual_midcourse_data":{"enabled":true,"entry_min_distance_from_launch":0,
                    "entry_min_target_distance":10,"restore_target_distance":5}}
                    """, RVP_WeaponData.class);
            data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
            data.setWeaponId(id);
            shot.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, scene.vehicle, viewer,
                    scene.origin.add(0, 5, 0), new RVP_MissileEntity.AimRot(0, 0), new Vec3(0, 1, 0));
            scene.add(shot);
            iff.assignShot(shot, viewer);
            shot.setTargetEntity(target);
            shot.markAutonomousSeekerCatch();
            var hidden = tacticalEntry(viewer, shot);
            h.assertTrue(hidden.targetId() == null && hidden.guidancePos() == null && !hidden.caught(),
                    "自己的弹药泄漏未授权目标");
            RVP_MarkedTargetManager.markEntity(viewer, target, scene.level.getGameTime() + 30, false);
            var live = tacticalEntry(viewer, shot);
            h.assertTrue(live.targetId() != null && live.targetId() == target.getId()
                    && live.caught() && live.guidancePos() != null, "已授权目标未同步");
            var other = tacticalEntry(friend, shot);
            h.assertTrue(other.targetId() == null && other.guidancePos() == null && !other.caught(), "队友获得私人锁定");
            iff.expire(target);
            var revoked = tacticalEntry(viewer, shot);
            h.assertTrue(revoked.targetId() == null && revoked.guidancePos() == null, "撤权后继续追踪");
            // 改靶后进入真实的虚拟中段容器，旧目标和原版追踪实体均不可作为连线依据。
            var next = scene.missile(42);
            iff.assign(next, "B");
            RVP_MarkedTargetManager.markEntity(viewer, next, scene.level.getGameTime() + 30, false);
            shot.setTargetEntity(next);
            shot.setGuidanceTargetPos(next.position());
            h.assertTrue(RVP_VirtualMissileManager.tryVirtualize(shot), "未进入虚拟中段");
            try {
                var virtual = tacticalEntry(viewer, shot);
                h.assertTrue(scene.level.getEntity(shot.getId()) == null && virtual != null
                        && virtual.targetId() != null && virtual.targetId() == next.getId()
                        && tacticalEntry(friend, shot) == null, "虚拟中段丢失目标或泄漏私人连线");
                // 失锁只保留制导记忆，清除记忆后两项都为空。
                shot.clearTarget();
                var memory = tacticalEntry(viewer, shot);
                h.assertTrue(memory.targetId() == null && !memory.caught()
                        && next.position().equals(memory.guidancePos()), "失锁后仍绑定目标或丢失记忆");
                shot.clearGuidanceMemory();
                h.assertTrue(tacticalEntry(viewer, shot).guidancePos() == null, "记忆清空后仍有连线");
            } finally {
                RVP_VirtualMissileManager.removeTarget(shot);
            }
        }
        h.succeed();
    }

    private static S2CRemoteAmmoSnapshot.Entry tacticalEntry(ServerPlayer viewer, Entity target) {
        // 检查服务端坐标列表，不使用客户端颜色判断权限。
        return RVP_RemoteAmmoSyncService.buildSnapshot(viewer).entries.stream()
                .filter(entry -> entry.entityId() == target.getId()).findFirst().orElse(null);
    }

    /** 水平授权允许的高空第三方弹，必须先进入候选而不是被三维盒子漏掉。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void highAltitudeThirdPartyReachesFinalAuthorization(GameTestHelper helper)
            throws ReflectiveOperationException {
        try (var scene = new Scene(helper)) {
            var shot = scene.missile(1500);
            scene.observe(scene.player, shot, 500, 1500);
            helper.assertTrue(shot.getOwner() == null && scene.vehicle.getPartUnits().isEmpty(), "反例不应有归属或雷达");
            helper.assertFalse(shot.getBoundingBox().intersects(scene.player.getBoundingBox().inflate(1024)),
                    "反例未离开旧三维候选盒");
            helper.assertTrue(collect(scene.player).contains(shot), "水平 500 / 高差 1500 的已加载第三方弹在候选阶段漏选");
        }
        helper.succeed();
    }

    /** 两个水平边界均包含等号，边界外不会因候选扩充而获得额外授权。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void horizontalBoundariesAndOwnershipStayIntact(GameTestHelper helper)
            throws ReflectiveOperationException {
        try (var scene = new Scene(helper)) {
            var shot = scene.missile(64);
            scene.expect(shot, 1024, true);
            scene.expect(shot, 1024.01, false);
            shot.setOwner(scene.player);
            scene.expect(shot, 4096, true);
            scene.expect(shot, 4096.01, false);
            // 原版 setOwner(null) 不撤销已有 owner UUID；无归属边界使用新实体。
            scene.expect(scene.missile(64), 4096, false);
        }
        helper.succeed();
    }

    /** 远距视觉使用 10 格门限，低于门限的导弹仍可向有雷达覆盖的玩家同步。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void groundHeightAndEntityValidityStayIntact(GameTestHelper helper)
            throws ReflectiveOperationException {
        try (var scene = new Scene(helper)) {
            var shot = scene.missile(64);
            int ground = scene.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    shot.getBlockX(), shot.getBlockZ());
            shot.setPos(shot.getX(), ground + 10, shot.getZ());
            scene.expect(shot, 500, true);
            shot.setPos(shot.getX(), ground + 9.99, shot.getZ());
            scene.expect(shot, 500, false);

            scene.observe(scene.player, shot, 550, 0);
            scene.vehicle.setPos(scene.player.position());
            scene.vehicle.setOldPosAndRot();
            scene.vehicle.setPower(100);
            var radar = radar(scene.vehicle, 600);

            helper.assertTrue(RVP_EntityTrackingRange.resolve(scene.player, shot) < 550, "导弹未超出实体跟踪范围");
            helper.assertTrue(collect(scene.player, "clones").contains(shot), "雷达漏发低空导弹实体快照");
            helper.assertFalse(collect(scene.player).contains(shot), "低空导弹快照意外获得视觉授权");
            radar.toggle(false);
            helper.assertFalse(collect(scene.player, "clones").contains(shot), "关闭雷达后仍发送低空导弹");

            shot.setPos(shot.getX(), ground + 10, shot.getZ());
            shot.discard();
            helper.assertFalse(collect(scene.player).contains(shot), "已移除弹药仍获视觉授权");
            helper.assertFalse(collect(scene.player, "clones").contains(shot), "已移除弹药仍发送实体快照");
        }
        helper.succeed();
    }

    /** 保留玩家归属、发射载具归属、开启雷达和中继雷达各自的入口。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void ownerRadarAndRelayRemainObserverScoped(GameTestHelper helper)
            throws ReflectiveOperationException {
        try (var scene = new Scene(helper)) {
            var shot = scene.missile(64);
            scene.expect(shot, 2000, false);
            shot.setOwner(scene.player);
            scene.expect(shot, 2000, true);
            var other = scene.observer("rvp_other");
            scene.observe(other, shot, 2000, 0);
            helper.assertFalse(collect(other).contains(shot), "其他玩家继承了发射者授权");
            // 使用全新无归属弹药验证雷达，避免沿用前一发的 owner UUID。
            shot = scene.missile(64);

            var radar = radar(scene.vehicle);
            // 调用本体雷达发现入口设置缓存；零扫描距离使场景不依赖临时扇区或其他目标。
            radar.detect(shot);
            scene.expect(shot, 4096, true);
            scene.expect(shot, 4096.01, false);
            radar.toggle(false);
            scene.expect(shot, 2000, false);

            // 调用现有测试靶车和中继注册入口，实际收集入口须自行合并中继发现。
            var relay = RVP_MissileAlertGameTests.spawnTargetVehicle(scene.level, scene.origin.add(3, 0, 0));
            scene.entities.add(relay);
            radar(relay).detect(shot);
            RVP_DeployableUavLinkRegistry.link(scene.vehicle.getUUID(), relay.getUUID());
            scene.expect(shot, 2000, true);
            helper.assertFalse(collect(other).contains(shot), "其他观察者继承了中继发现");
            RVP_DeployableUavLinkRegistry.clearByParent(scene.vehicle.getUUID());
            scene.expect(shot, 2000, false);

            var vehicleShot = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), scene.level);
            var data = GsonUtil.GSON.fromJson("{\"life\":100}", RVP_WeaponData.class);
            data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
            data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_remote_ammo"));
            // 调用生产初始化入口保留发射载具；没有玩家 owner 时仍按原规则授权。
            vehicleShot.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, scene.vehicle, null,
                    shot.position(), new RVP_MissileEntity.AimRot(0, 0), Vec3.ZERO);
            scene.add(vehicleShot);
            scene.expect(vehicleShot, 2000, true);
            helper.assertFalse(collect(other).contains(vehicleShot), "发射载具归属泄漏到其他玩家");
        }
        helper.succeed();
    }

    /** RVP 普通机炮弹仍受 1024 格硬限制，不支持类型不能因近距离或雷达而放行。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void supportedTypesAndBulletLimitStayIntact(GameTestHelper helper)
            throws ReflectiveOperationException {
        try (var scene = new Scene(helper)) {
            var bullet = new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), scene.level,
                    ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_remote_bullet"));
            bullet.setPos(scene.origin.add(0, 64, 0));
            bullet.setOwner(scene.player);
            scene.add(bullet);
            radar(scene.vehicle).detect(bullet);
            scene.expect(bullet, 1024, true);
            scene.expect(bullet, 1024.01, false);
            var unsupported = new net.minecraft.world.entity.projectile.Arrow(EntityType.ARROW, scene.level);
            unsupported.setPos(bullet.position());
            unsupported.setOwner(scene.player);
            scene.add(unsupported);
            scene.expect(unsupported, 500, false);
        }
        helper.succeed();
    }

    /** 在真实服务端按两名玩家各自视距反复切换备用起点，128 格重叠区保持。 */
    @GameTest(template = "empty", batch = "rvp_remote_ammo")
    public static void viewDistancePreparationRemainsPerPlayer(GameTestHelper helper)
            throws ReflectiveOperationException {
        int previous = helper.getLevel().getServer().getPlayerList().getViewDistance();
        try (var scene = new Scene(helper)) {
            scene.level.getServer().getPlayerList().setViewDistance(32);
            var shot = scene.missile(64);
            var other = scene.observer("rvp_wide");
            scene.observe(scene.player, shot, 100, 0);
            scene.observe(other, shot, 100, 0);
            // 调用每玩家上报入口，候选与最终授权随后读取同一连接表。
            RVP_EntityTrackingRange.updateClientViewDistance(scene.player, 2, true);
            RVP_EntityTrackingRange.updateClientViewDistance(other, 32, true);
            helper.assertTrue(RVP_EntityTrackingRange.resolve(scene.player, shot) == 32
                    && RVP_EntityTrackingRange.resolve(other, shot) > 228, "未建立不同的实际追踪范围");
            helper.assertTrue(collect(scene.player).contains(shot) && !collect(other).contains(shot), "备用起点没有按玩家隔离");
            RVP_EntityTrackingRange.updateClientViewDistance(scene.player, 32, true);
            helper.assertFalse(collect(scene.player).contains(shot), "调大视距后旧备用授权未撤回");
            RVP_EntityTrackingRange.updateClientViewDistance(scene.player, 2, true);
            helper.assertTrue(collect(scene.player).contains(shot) && !collect(other).contains(shot), "往返调节污染另一玩家");
        } finally {
            helper.getLevel().getServer().getPlayerList().setViewDistance(previous);
        }
        helper.succeed();
    }

    private static List<Entity> collect(ServerPlayer player) throws ReflectiveOperationException {
        return collect(player, "visible");
    }

    /** 只读调用私有生产收集入口，不为测试扩大服务端公开 API。 */
    @SuppressWarnings("unchecked")
    private static List<Entity> collect(ServerPlayer player, String snapshot) throws ReflectiveOperationException {
        var method = RVP_RemoteAmmoVisualBroadcastService.class.getDeclaredMethod("collectEligible", ServerPlayer.class);
        method.setAccessible(true);
        Object selection = method.invoke(null, player);
        var accessor = selection.getClass().getDeclaredMethod(snapshot);
        accessor.setAccessible(true);
        return (List<Entity>) accessor.invoke(selection);
    }

    /** 只使用雷达的正常缓存入口，零扫描距离避免新测试扫描额外区块。 */
    private static RadarUnit radar(AbstractVehicle vehicle) {
        return radar(vehicle, 0);
    }

    /** 将使用指定范围的正常雷达装到靶车上。 */
    private static RadarUnit radar(AbstractVehicle vehicle, int range) {
        var data = new RadarUnitPojo();
        data.maxScanDistance = range;
        var radar = new RadarUnit(vehicle.getPartUnits().size(), vehicle, new RadarUnitData(data));
        vehicle.getPartUnits().add(radar);
        return radar;
    }

    /** 所有弹药留在 GameTest 已加载列；通过移动未入世界的观察者构造水平边界。 */
    private static final class Scene implements AutoCloseable {
        /** 本次场景断言与绝对坐标转换。 */
        final GameTestHelper helper;
        /** 真实服务端世界。 */
        final ServerLevel level;
        /** 模板中已加载区块内的固定采样列。 */
        final Vec3 origin;
        /** 当前观察者所乘载具。 */
        final AbstractVehicle vehicle;
        /** 主观察者，不加入联网玩家表。 */
        final ServerPlayer player;
        /** 场景创建的实体，失败时也统一移除。 */
        final List<Entity> entities = new ArrayList<>();
        /** 独立观察者实例，结束时清除视距上报。 */
        final List<ServerPlayer> observers = new ArrayList<>();

        Scene(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            Vec3 column = helper.absoluteVec(new Vec3(1, 8, 1));
            // 模板可能位于地表下；候选用例明确从真实地表上方开始，避免误触最低高度门。
            origin = new Vec3(column.x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    (int) Math.floor(column.x), (int) Math.floor(column.z)) + 16, column.z);
            // 复用现有真实靶车，只提供骑乘和部件容器，不读取载具包资产。
            vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin);
            entities.add(vehicle);
            player = observer("rvp_remote");
        }

        ServerPlayer observer(String name) {
            var observer = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
            AbstractVehicle mount = vehicle;
            if (!observers.isEmpty()) {
                // 其他观察者有自己的载具，不能继承主观察者的发射载具归属和雷达。
                mount = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(0, 0, 3));
                entities.add(mount);
            }
            helper.assertTrue(observer.startRiding(mount, true), "未建立载具观察者关系");
            observers.add(observer);
            return observer;
        }

        MissileEntity missile(double height) {
            var shot = new MissileEntity(AllEntities.MISSILE.get(), level);
            // 调用本体身份入口，便于实体跟踪和存档保持有效；不依赖任何武器 JSON。
            shot.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_remote_ammo"));
            shot.setPos(origin.add(0, height, 0));
            add(shot);
            return shot;
        }

        void add(Entity entity) {
            helper.assertTrue(level.addFreshEntity(entity), "测试弹药未加入真实世界");
            entities.add(entity);
            helper.assertTrue(level.getEntity(entity.getId()) == entity, "测试弹药不在已加载实体索引中");
        }

        void observe(ServerPlayer observer, Entity shot, double horizontal, double heightDifference) {
            observer.setPos(shot.getX() - horizontal, shot.getY() - heightDifference, shot.getZ());
        }

        void expect(Entity shot, double horizontal, boolean expected) throws ReflectiveOperationException {
            observe(player, shot, horizontal, 0);
            helper.assertTrue(collect(player).contains(shot) == expected,
                    shot.getType() + " 水平 " + horizontal + " 预期授权=" + expected
                            + "，弹药=" + shot.position() + "，玩家=" + player.position()
                            + "，AGL=" + (shot.getY() - level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                            shot.getBlockX(), shot.getBlockZ()))
                            + "，世界索引=" + (level.getEntity(shot.getId()) == shot));
        }

        @Override public void close() {
            // 调用运行期索引清理，失败用例也不向其他 GameTest 留下雷达中继或玩家范围。
            RVP_DeployableUavLinkRegistry.clearByParent(vehicle.getUUID());
            for (ServerPlayer observer : observers) {
                observer.stopRiding();
                RVP_EntityTrackingRange.onLogout(new PlayerEvent.PlayerLoggedOutEvent(observer));
            }
            entities.forEach(Entity::discard);
        }
    }
}
