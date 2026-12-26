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
    /** 让世界自然推进远端空座武器，跨过回收半径和一次临时票据的有效期。 */
    @GameTest(template = "empty", batch = "rvp_remote_artillery", timeoutTicks = 700)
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
            checkReload(h, spawn(h, "m142", far), spawn(h, "uav_recon_deployed", 24), pilot);
        } finally {
            level.setChunkForced(pos.x, pos.z, false);
        }
    }

    private static void checkReload(GameTestHelper h, AbstractVehicle parent, AbstractVehicle child, FakePlayer pilot) {
        h.assertTrue(h.getLevel().getEntity(parent.getUUID()) == parent, "远端区块未进入实体可查询状态 " + parent.position());
        var weapon = prepare(h, parent, child, pilot);
        h.runAfterDelay(330, () -> {
            try {
                h.assertTrue(RVP_DeployableUavService.activeParent(pilot) == parent
                        && parent.distanceTo(child) > 1536 && parent.tickCount >= 310
                        && weapon.getRemainAmmo() == 6 && parent.getItemStacks().get(0).getCount() == 6,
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
        var parent = spawn(h, "m142", 160);
        var child = spawn(h, "uav_recon_deployed", 176);
        // 固定发射车电源，炮架仍按本体供电门控和实际转速转动。
        parent.setPower(100);
        var pilot = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "rvp_pilot"));
        try {
            var weapon = prepare(h, parent, child, pilot);
            weapon.tick();
            h.assertTrue(weapon.getReloadTime() == 200, "空座未开始装填 " + weapon.getReloadTime());
            for (int i = 0; i < 199; i++) weapon.tick();
            h.assertTrue(weapon.getReloadTime() == 1 && weapon.getRemainAmmo() == 0, "装填计时偏差");
            weapon.tick();
            h.assertTrue(weapon.getRemainAmmo() == 6 && parent.getItemStacks().get(0).getCount() == 6, "装填扣弹异常");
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
        RVP_LinkedUavStateTable.setReturnSeatIndex(child, 0);
        // FakePlayer 不登记在在线玩家表，通过重载恢复入口按驾驶员 UUID 恢复原座锁。
        h.assertTrue(pilot.startRiding(child, true), "子机登乘失败");
        child.tickCount = 2;
        RVP_DeployableUavService.cleanupSeatLock(parent);
        RVP_DeployableUavService.restoreActivePilotSeatLock(child);
        h.assertTrue(RVP_DeployableUavService.activeParent(pilot) == parent, "原座位授权丢失");
        // 放入实际库存，让本体自行启动并完成一次装填。
        var station = (org.ywzj.vehicle.vehicle.part.WeaponUnit) parent.seats.get(0).partUnit;
        var weapon = station.getCurrentWeapon().orElseThrow();
        // 发射站的其他弹种也会自动装填同一种库存，预先装满以单独核对本弹仓消耗。
        for (var other : weapon.getWeaponUnit().weapons) {
            if (other != weapon) other.setRemainAmmo(other.getMaxCapacity());
        }
        parent.setItem(0, new net.minecraft.world.item.ItemStack(org.ywzj.vehicle.all.AllItems.AMMO_ROCKET.get(), 12));
        weapon.setRemainAmmo(0);
        return weapon;
    }

    private static void cleanup(AbstractVehicle parent, AbstractVehicle child, FakePlayer pilot) {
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
        var target = parent.position().add(0, 0, 500);
        map.accept(c, new C2SRemoteArtillery(u, p, Action.OPEN, 0, null, false, 1));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.FIRE, 0, target, false, 2));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.CLOSE, 0, null, false, 3));
        var state = map.advance(pilot, c);
        h.assertTrue(!state.pending() && state.target() == null && state.weapons().size() >= 3, "关闭未清除待发或列表不完整");
        map.accept(c, new C2SRemoteArtillery(u, p, Action.OPEN, 0, null, false, 4));
        map.accept(c, new C2SRemoteArtillery(u, p, Action.AIM, 0, target, false, 5));
        // 固定母车位置，仅驱动真实部件逐刻旋转，避免测试平台下落干扰对照。
        for (int i = 0; i < 120 && c.weapon().getRemainAmmo() == 6; i++) {
            parent.tickCount++;
            parent.getPartUnits().forEach(unit -> unit.tick());
            state = map.advance(pilot, c);
            if (i == 15) {
                h.assertTrue(!state.pending() && state.ammo() == 6, "仅悬停发生射击");
                map.accept(c, new C2SRemoteArtillery(u, p, Action.FIRE, 0, target, false, 6));
            }
        }
        var shots = h.getLevel().getEntitiesOfClass(RVP_BaseBullet.class, parent.getBoundingBox().inflate(24),
                shot -> shot.getOwner() == pilot);
        try {
            h.assertTrue(c.weapon().getRemainAmmo() == 5 && !state.pending() && shots.size() == 1,
                    "母车未单发 " + state + " shots=" + shots.size() + " pitch=" + c.launchUnit().getXRot()
                            + " aim=" + c.launchUnit().getXAimRot() + " power=" + parent.hasPower());
        } finally {
            shots.forEach(shot -> shot.discard());
        }
        // 切弹作用于发射站，不能改动子机。
        map.accept(c, new C2SRemoteArtillery(u, p, Action.SWITCH, 1, null, false, 7));
        h.assertTrue(c.launchUnit().getCurrentWeaponIndex() == 1, "未切换母车发射站");
    }

    private static AbstractVehicle spawn(GameTestHelper h, String id, int height) {
        return spawn(h, id, h.absoluteVec(new Vec3(1, height, 1)));
    }

    private static AbstractVehicle spawn(GameTestHelper h, String id, Vec3 at) {
        // 通过本体加载载具包内实际座位、武器和炮管。
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(ResourceLocation.parse("rvp:" + id)).orElseThrow();
        var vehicle = data.construct(h.getLevel(), at, 0, 0);
        if (vehicle.seats.isEmpty()) vehicle.initData();
        h.assertTrue(h.getLevel().addFreshEntity(vehicle), "载具入世失败");
        return vehicle;
    }
}
