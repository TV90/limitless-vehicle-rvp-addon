package org.ywzj.rvp.artillery;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_DeployableUavCatalog;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.gps.GPSTargetManager;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.C2SRemoteArtillery.Action;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 用实际 M142 座位和侦察子机验证服务端遥控关系。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_RemoteArtilleryGameTests {
    /** 选择具有代理发射站和可切换子机的真实母车，子机和弹药均由配置决定。 */
    private static final ResourceLocation PARENT = ResourceLocation.parse("rvp:m142");

    /** 让世界自然推进远端空座武器，跨过回收半径和一次临时票据的有效期。 */
    @GameTest(template = "empty", batch = "rvp_remote_artillery", timeoutTicks = 1200)
    public static void distantReload(GameTestHelper h) {
        var level = h.getLevel();
        var far = h.absoluteVec(new Vec3(1617, 24, 1));
        // 仅在布置测试车辆时加载出生区块，随后由生产遥控逻辑维持母车。
        var pos = new net.minecraft.world.level.ChunkPos(net.minecraft.core.BlockPos.containing(far));
        h.assertTrue(level.setChunkForced(pos.x, pos.z, true), "测试区块已有其他强加载");
        // 模拟放飞前玩家在场，母车区块可见后才生成母车；接管后撤销测试票据。
        waitForChunk(h, far, pos, 60);
    }

    private static void waitForChunk(GameTestHelper h, Vec3 far, net.minecraft.world.level.ChunkPos pos, int attempts) {
        var level = h.getLevel();
        if (attempts > 0 && !level.isPositionEntityTicking(net.minecraft.core.BlockPos.containing(far))) {
            h.runAfterDelay(5, () -> waitForChunk(h, far, pos, attempts - 1));
            return;
        }
        try {
            h.assertTrue(attempts > 0, "远端区块准备超时");
            var pilot = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_far"));
            var parent = spawn(h, PARENT, far);
            checkReload(h, parent, spawnChild(h, parent, h.absoluteVec(new Vec3(1, 24, 1))), pilot);
        } finally {
            level.setChunkForced(pos.x, pos.z, false);
        }
    }

    private static void checkReload(GameTestHelper h, AbstractVehicle parent, AbstractVehicle child, FakePlayer pilot) {
        h.assertTrue(h.getLevel().getEntity(parent.getUUID()) == parent, "远端区块未进入实体可查询状态 " + parent.position());
        var weapon = prepare(h, parent, child, pilot);
        // 除了等装填完成，还要跨过临时区块票据的续租窗口。
        int capacity = weapon.getMaxCapacity();
        h.runAfterDelay(Math.max(330, weapon.getData().getReload().getTime() + 20), () -> {
            try {
                h.assertTrue(RVP_DeployableUavService.activeParent(pilot) == parent
                        && parent.distanceTo(child) > 1536 && parent.tickCount >= 310
                        && weapon.getRemainAmmo() == capacity && parent.getItemStacks().get(0).getCount() == capacity,
                        "远端装填异常 tick=" + parent.tickCount + " remaining=" + weapon.getReloadTime()
                                + " ammo=" + weapon.getRemainAmmo() + " pilot=" + (child.getDriver() == pilot)
                                + " distance=" + parent.distanceTo(child) + " stock=" + parent.getItemStacks().get(0)
                                + " linked=" + (RVP_DeployableUavService.activeParent(pilot) == parent));
            } finally {
                cleanup(parent, child, pilot);
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "rvp_remote_artillery")
    public static void remotePilot(GameTestHelper h) {
        // 构造真实世界内的母车和子机，不依赖客户端追踪。
        var column = h.absoluteVec(new Vec3(1, 0, 1));
        var parent = spawn(h, PARENT, new Vec3(column.x, 160, column.z));
        var child = spawnChild(h, parent, parent.position().add(0, 16, 0));
        // 固定发射车电源，炮架仍按本体供电门控和实际转速转动。
        parent.setPower(100);
        var pilot = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "rvp_pilot"));
        try {
            var weapon = prepare(h, parent, child, pilot);
            int capacity = weapon.getMaxCapacity();
            int reloadTicks = weapon.getData().getReload().getTime();
            weapon.tick();
            h.assertTrue(weapon.getReloadTime() == reloadTicks, "空座装填时间错误 " + weapon.getReloadTime());
            for (int remaining = reloadTicks; remaining > 0; remaining--) {
                h.assertTrue(weapon.getReloadTime() == remaining && weapon.getRemainAmmo() == 0, "装填提前完成");
                weapon.tick();
            }
            h.assertTrue(weapon.getRemainAmmo() == capacity && parent.getItemStacks().get(0).getCount() == capacity,
                    "装填扣弹异常");
            // 使用真实操作站和发射站验证切换、关图取消与实弹扣减。
            verifyFire(h, pilot, parent, child);
            // 断开反向链接，旧锁不能继续为玩家授权。
            RVP_LinkedUavStateTable.setLinkedChildVehicleUuid(parent, null);
            h.assertTrue(RVP_DeployableUavService.activeParent(pilot) == null, "过期关系仍可用");
        } finally {
            cleanup(parent, child, pilot);
        }
        h.succeed();
    }

    private static org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon<?> prepare(
            GameTestHelper h, AbstractVehicle parent, AbstractVehicle child, FakePlayer pilot) {
        // 使用真实座位，避开本体首刻清空乘员。此处不设置假操作员的备用加载坐标。
        RVP_LinkedUavStateTable.setLinkedParentVehicleUuid(child, parent.getUUID());
        RVP_LinkedUavStateTable.setLinkedChildVehicleUuid(parent, child.getUUID());
        RVP_LinkedUavStateTable.setDeployableUavInstance(child, true);
        // 部署子机拒绝直接登乘，先坐上母车，再走正式授权切换入口。
        child.tickCount = 2;
        h.assertTrue(pilot.startRiding(parent, true), "母车登乘失败");
        h.assertTrue(RVP_DeployableUavService.switchToLinkedUav(pilot), "子机切换失败");
        // FakePlayer 不登记在在线玩家表，通过重载恢复入口按驾驶员 UUID 恢复原座锁。
        RVP_DeployableUavService.cleanupSeatLock(parent);
        RVP_DeployableUavService.restoreActivePilotSeatLock(child);
        h.assertTrue(RVP_DeployableUavService.activeParent(pilot) == parent, "原座位授权丢失");
        // 放入实际库存，让本体自行启动并完成一次装填。
        var station = (org.ywzj.vehicle.vehicle.part.WeaponUnit) parent.seats.get(RVP_LinkedUavStateTable.getReturnSeatIndex(child)).partUnit;
        var weapon = station.getCurrentWeapon().orElseThrow();
        // 发射站的其他弹种也会自动装填同一种库存，预先装满以单独核对本弹仓消耗。
        for (var other : weapon.getWeaponUnit().weapons) {
            if (other != weapon) other.setRemainAmmo(other.getMaxCapacity());
        }
        // 库存给两次满装量，验收时必须还剩一份。
        var ammo = weapon.getData().getReload().getAmmo().getItems()[0];
        parent.setItem(0, ammo.copyWithCount(2 * weapon.getMaxCapacity()));
        weapon.setRemainAmmo(0);
        return weapon;
    }

    private static void cleanup(AbstractVehicle parent, AbstractVehicle child, FakePlayer pilot) {
        // 清理驾驶员的个人 GPS，避免测试结束后残留。
        GPSTargetManager.remove(pilot.getUUID());
        // 在下车前移除部署标志，避免创建测试玩家的回传请求。
        RVP_LinkedUavStateTable.setDeployableUavInstance(child, false);
        RVP_DeployableUavService.cleanupSeatLock(parent);
        pilot.stopRiding();
        child.discard();
        parent.discard();
    }

    private static void verifyFire(GameTestHelper h, FakePlayer pilot, AbstractVehicle parent, AbstractVehicle child) {
        // 验证授权上下文可以从座位代理解析到实际发射站。
        var c = RVP_RemoteArtillery.resolve(pilot);
        h.assertTrue(c != null && c.operatorUnit() != c.launchUnit(), "母车未解析到代理武器");
        var map = new RVP_RemoteArtillery(child.getId(), c);
        int u = child.getId(), p = parent.getId();
        // 高于其他 GameTest 建筑，按未加载目标列的地图高度预测。
        double range = RVP_ArtillerySolver.flatRange(c, RVP_ArtillerySolver.limits(c));
        var target = parent.position().add(0, 0, range * 0.6);
        int capacity = c.weapon().getMaxCapacity();
        // 从发射站实际顺序核对地图列表和切换结果，不把地图序号当作实体槽位。
        var options = c.launchUnit().weapons.stream()
                .filter(w -> w instanceof RVP_WeaponBase base && RVP_RocketBallistics.supportsArtilleryMap(base.getData()))
                .toList();
        int selected = options.indexOf(c.weapon());
        h.assertTrue(selected >= 0 && options.size() > 1, "切弹场景需要至少两种炮兵武器");
        // 用正式解算器生成本车的可达角度。关图时只有当前个人 GPS 能授权遥控调炮。
        var dim = h.getLevel().dimension().location();
        var side = target.add(range * 0.1, 0, 0);
        GPSTargetManager.set(pilot, dim, side);
        var initial = map.advance(pilot, c);
        h.assertTrue(initial.mount().names().size() == options.size() && initial.selected() == selected,
                "首次授权未提供当前弹种和完整列表");
        var sideAim = RVP_ArtillerySolver.solve(c, side, 1, false);
        map.accept(c, new C2SRemoteArtillery(u, p, Action.AIM, selected, 1,
                sideAim.localYaw(), (float) -sideAim.elevationDeg(), side));
        map.advance(pilot, c);
        h.assertTrue(c.weapon().getRemainAmmo() == capacity && Math.abs(c.yawUnit().getYAimRot()) > 1,
                "关图后未跟随 GPS 或发生误射");
        GPSTargetManager.set(pilot, dim, target);
        map.advance(pilot, c);
        var solution = RVP_ArtillerySolver.solve(c, target, 2, false);
        float yaw = solution.localYaw(), pitch = (float) -solution.elevationDeg();
        map.accept(c, new C2SRemoteArtillery(u, p, Action.AIM, selected, 2, yaw, pitch, target));
        map.advance(pilot, c);
        h.assertTrue(Math.abs(c.yawUnit().getYAimRot()) < 1, "未跟随新 GPS");
        map.accept(c, new C2SRemoteArtillery(u, p, Action.OPEN, selected, 3, 0, 0, null));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.FIRE, selected, 4, yaw, pitch, target));
        h.assertTrue(map.advance(pilot, c).pending(), "GPS 人工请求未进入待发");
        GPSTargetManager.clear(pilot);
        var cleared = map.advance(pilot, c);
        h.assertTrue(!cleared.pending() && cleared.ammo() == capacity, "清点未取消待发");
        map.accept(c, new C2SRemoteArtillery(u, p, Action.FIRE, selected, 5, yaw, pitch, null));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.CLOSE, selected, 6, 0, 0, null));
        var state = map.advance(pilot, c);
        h.assertTrue(!state.pending(), "关闭未清除待发");
        map.accept(c, new C2SRemoteArtillery(u, p, Action.OPEN, selected, 7, 0, 0, null));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.AIM, selected, 8, yaw, pitch, null));
        // 固定母车位置，仅驱动真实部件逐刻旋转。静止时没有重复回包。
        for (int i = 0; i < 120 && c.weapon().getRemainAmmo() == capacity; i++) {
            parent.tickCount++;
            parent.getPartUnits().forEach(unit -> unit.tick());
            var update = map.advance(pilot, c);
            if (update != null) state = update;
            if (i == 15) {
                h.assertTrue(!state.pending() && state.ammo() == capacity, "仅悬停发生射击");
                map.accept(c, new C2SRemoteArtillery(u, p, Action.FIRE, selected, 9, yaw, pitch, null));
            }
        }
        var shots = h.getLevel().getEntitiesOfClass(RVP_BaseBullet.class, parent.getBoundingBox().inflate(24),
                shot -> shot.getOwner() == pilot);
        try {
            h.assertTrue(c.weapon().getRemainAmmo() == capacity - 1 && !state.pending() && shots.size() == 1,
                    "母车未单发 " + state + " shots=" + shots.size() + " pitch=" + c.launchUnit().getXRot()
                            + " aim=" + c.launchUnit().getXAimRot() + " power=" + parent.hasPower());
        } finally {
            shots.forEach(shot -> shot.discard());
        }
        // 切弹作用于发射站，不能改动子机。
        int next = (selected + 1) % options.size();
        map.accept(c, new C2SRemoteArtillery(u, p, Action.SWITCH, next, 10, 0, 0, null));
        h.assertTrue(c.launchUnit().getCurrentWeapon().orElseThrow() == options.get(next), "未切换母车发射站");
    }

    private static AbstractVehicle spawnChild(GameTestHelper h, AbstractVehicle parent, Vec3 at) {
        // 与实际部署共用当前候选和信号、换乘策略。
        var option = RVP_DeployableUavCatalog.getSelectedOption(h.getLevel(), parent);
        h.assertTrue(option != null && option.effectiveConfig().allowControlSwitch(), "母车需要可切换的子机");
        var child = spawn(h, option.vehicleId(), at);
        RVP_LinkedUavStateTable.setDeploymentSnapshot(child, option.id(), option.effectiveConfig());
        RVP_LinkedUavStateTable.setDeployableUavControlSwitchAllowed(child, option.effectiveConfig().allowControlSwitch());
        return child;
    }

    private static AbstractVehicle spawn(GameTestHelper h, ResourceLocation id, Vec3 at) {
        // 通过本体加载载具包内实际座位、武器和炮管。
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElseThrow();
        var vehicle = data.construct(h.getLevel(), at, 0, 0);
        if (vehicle.seats.isEmpty()) vehicle.initData();
        h.assertTrue(h.getLevel().addFreshEntity(vehicle), "载具入世失败");
        return vehicle;
    }
}
