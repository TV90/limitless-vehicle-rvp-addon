package org.ywzj.rvp.weapon.core;

import com.google.gson.Gson;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.fml.loading.FMLPaths;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerWeaponActions;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_FireData;
import org.ywzj.rvp.weapon.data.RVP_GuidanceData;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataGPS;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataIR;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleGrenade;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 执行真实发射调度与本体扣弹逻辑，只替换需要游戏世界的弹体生成/后坐力边界。 */
class RVP_ProjectileWeaponLaunchTest {
    @BeforeAll
    static void initializeGameDirectory() {
        // 初始化真实飞行器类所需的实体数据注册表，不启动客户端或游戏世界。
        RVP_ProjectileSimulationBootstrap.initialize();
        // 为真实诊断类提供 Forge 游戏目录；监测保持关闭，测试不创建游戏世界或日志。
        FMLPaths.loadAbsolutePaths(Path.of("build", "launch-test-game"));
    }

    @Test
    void serverArmSelectionIsBoundToOperatorAndTargetWithoutTrustingOldCoordinates() throws Exception {
        WeaponUnit root = allocate(WeaponUnit.class);
        var operator = java.util.UUID.randomUUID();
        var target = java.util.UUID.randomUUID();
        try {
            // 预选只存身份。换人、复用实体编号或改为 AI 预选均不能沿用玩家授权。
            RVP_WeaponLockStateTable.setArmPreselected(root, 8, 1, net.minecraft.world.phys.Vec3.ZERO);
            RVP_WeaponLockStateTable.requestArmEmitter(root, operator, target, 8, 1);
            assertNull(RVP_WeaponLockStateTable.getArmPreselectedPos(root));
            assertTrue(RVP_WeaponLockStateTable.matchesArmRequest(root, operator, target));
            assertFalse(RVP_WeaponLockStateTable.matchesArmRequest(root, target, target));
            assertFalse(RVP_WeaponLockStateTable.matchesArmRequest(root, operator, operator));
            RVP_WeaponLockStateTable.setArmPreselected(root, 8, 1, net.minecraft.world.phys.Vec3.ZERO);
            assertFalse(RVP_WeaponLockStateTable.matchesArmRequest(root, operator, target));
        } finally {
            RVP_WeaponLockStateTable.clearArmPreselected(root);
        }
        assertEquals(-1, RVP_WeaponLockStateTable.getArmPreselectedVehicleId(root));
    }

    @Test
    void unarmedInfraredMissileCannotFireOrConsumeAmmo() throws Exception {
        TestWeapon weapon = weapon();
        weapon.useRealGate = true;
        Gson gson = new Gson();
        RVP_WeaponData data = weapon.getData();
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        set(RVP_WeaponData.class, data, "guidanceData",
                gson.fromJson("{\"guidance_type\":\"IR\"}", RVP_GuidanceDataIR.class));
        set(RVP_WeaponData.class, data, "fireData",
                gson.fromJson("{\"require_lock\":true}", RVP_FireData.class));

        assertTrue(weapon.requiresEntityLock(data));
        assertFalse(dispatch(weapon, List.of(new AimContext())));
        assertEquals(6, weapon.getRemainAmmo());
        assertEquals(20, weapon.getChargeTickValue());
        assertEquals(0, weapon.spawnCalls);
        assertEquals(0, weapon.chargeConsumes);
    }

    @Test
    void unarmedInfraredBombIsRejectedBeforeAmmoOrChargeConsumption() throws Exception {
        TestWeapon weapon = weapon();
        weapon.useRealGate = true;
        // 使用实际 IR 数据与空服务端授权表复现 GB-3 的无锁投弹，不以武器 ID 特判。
        set(RVP_WeaponData.class, weapon.getData(), "guidanceData",
                new Gson().fromJson("{\"guidance_type\":\"IR\"}", RVP_GuidanceDataIR.class));
        weapon.getData().setWeaponKind(RVP_EnumWeaponKind.BOMB);

        assertTrue(weapon.requiresEntityLock(weapon.getData()), "制导炸弹必须进入客户端锁定检查");
        assertFalse(dispatch(weapon, List.of(new AimContext())));
        assertEquals(6, weapon.getRemainAmmo());
        assertEquals(20, weapon.getChargeTickValue());
        assertEquals(0, weapon.spawnCalls);
        assertEquals(0, weapon.chargeConsumes);
    }

    @Test
    void gpsWeaponWithTerminalRadarSeekerStillLaunchesWithoutEntityLock() throws Exception {
        // 复现 YJ-20 的数据形状：GPS 主段 + 末端 ARH。末端阶段令 isRadarHoming() 为真，
        // 但发射段是 GPS 装订点，发射前不需要实体锁；服务端与客户端必须同口径。
        Gson gson = new Gson();
        RVP_WeaponData gpsData = allocate(RVP_WeaponData.class);
        set(RVP_WeaponData.class, gpsData, "guidanceData",
                gson.fromJson("{\"guidance_type\":\"GPS\",\"terminal_guidance\":{\"guidance_type\":\"ARH\"}}",
                        RVP_GuidanceDataGPS.class));
        set(RVP_WeaponData.class, gpsData, "fireData",
                gson.fromJson("{\"require_lock\":true}", RVP_FireData.class));
        gpsData.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        TestWeapon playerWeapon = weapon();
        set(AbstractVehicleWeapon.class, playerWeapon, "data", gpsData);
        // 执行玩家侧正常射击使用的锁定门；本场景无站级、红外或外部实体锁。
        assertTrue(gpsData.isHomingProjectile());
        assertFalse(playerWeapon.requiresEntityLock(gpsData));
        assertTrue(playerWeapon.passesShootLockGates());
        assertTrue(gpsData.isGPSMissile());
        assertTrue(gpsData.isRadarHoming(), "末端 ARH 会让 GPS 弹也被判为雷达制导");
        assertFalse(gpsData.launchPhaseRequiresSeekerLock(), "只按发射段制导判定，末端 ARH 不改变发射门");
        assertFalse(RVP_ProjectileWeapon.requiresServerSeekerLock(gpsData, null,
                        WeaponUnitData.FireControlSensorType.RF),
                "GPS 发射段使用装订点，不依赖实体锁，服务端必须放行");

        // 对比用例：主段 ARH 且 require_lock 的弹无锁仍拒射，本次修复不能放宽真雷达制导。
        RVP_WeaponData radarData = allocate(RVP_WeaponData.class);
        set(RVP_WeaponData.class, radarData, "guidanceData",
                gson.fromJson("{\"guidance_type\":\"ARH\"}", RVP_GuidanceData.class));
        set(RVP_WeaponData.class, radarData, "fireData",
                gson.fromJson("{\"require_lock\":true}", RVP_FireData.class));
        assertTrue(radarData.launchPhaseRequiresSeekerLock());
        assertTrue(RVP_ProjectileWeapon.requiresServerSeekerLock(radarData, null,
                WeaponUnitData.FireControlSensorType.RF));
        assertFalse(RVP_ProjectileWeapon.requiresServerSeekerLock(radarData, null,
                WeaponUnitData.FireControlSensorType.EO), "EO 直瞄豁免保持不变");

        // 反辐射（ARM）走预选通道，不属于实体锁定门；激光/指令发射段同样不要求实体锁。
        RVP_WeaponData armData = allocate(RVP_WeaponData.class);
        set(RVP_WeaponData.class, armData, "guidanceData",
                gson.fromJson("{\"guidance_type\":\"ARM\"}", RVP_GuidanceData.class));
        set(RVP_WeaponData.class, armData, "fireData",
                gson.fromJson("{\"require_lock\":true}", RVP_FireData.class));
        assertFalse(armData.launchPhaseRequiresSeekerLock());
    }

    @Test
    void gunnerClassificationPreservesProxyAndEmptyDataResults() throws Exception {
        TestWeapon leaf = weapon();
        WeaponUnit station = leaf.getWeaponUnit();
        set(WeaponUnit.class, station, "weapons", List.of(leaf));
        VehicleWeaponAgent agent = allocate(VehicleWeaponAgent.class);
        set(AbstractVehicleWeapon.class, agent, "weaponUnit", station);
        // 与 engage 相同的分类入口，解包走本体 proxyWeapon；空数据无法进入 engage 的选弹分支。
        Method classify = RVP_GunnerWeaponActions.class.getDeclaredMethod("isSelfGuidedMissile",
                WeaponUnit.class, AbstractVehicleWeapon.class);
        classify.setAccessible(true);
        for (String type : List.of("SARH", "ARH", "IR", "AIR", "NONE")) {
            set(RVP_WeaponData.class, leaf.getData(), "guidanceData",
                    new Gson().fromJson("{\"guidance_type\":\"" + type + "\"}", RVP_GuidanceData.class));
            assertEquals(!type.equals("NONE"), classify.invoke(null, station, agent), type);
        }
        set(AbstractVehicleWeapon.class, leaf, "data", null);
        assertEquals(false, classify.invoke(null, station, agent));
        assertEquals(false, classify.invoke(null, station, allocate(VehicleGrenade.class)));
        assertEquals(false, classify.invoke(null, station, null));
    }

    @Test
    void aircraftGunRecoilFollowsGroundContactDuringContinuousFire() throws Exception {
        for (var type : List.of(FixedWingVehicle.class, RotaryWingVehicle.class)) {
            var aircraft = allocate(type);
            TestWeapon weapon = weapon();
            set(AbstractVehicleWeapon.class, weapon, "vehicle", aircraft);
            weapon.getData().setWeaponKind(RVP_EnumWeaponKind.MACHINEGUN);
            // 同一门机炮滑跑、离地双发、再接地，仅两发地面射击产生冲量。
            // 只注入物理解算结果，避免无世界的测试实体在 setOnGround 中查询支撑方块。
            set(Entity.class, aircraft, "onGround", true);
            assertTrue(dispatch(weapon, List.of(new AimContext())));
            assertEquals(1, weapon.recoilCalls);
            set(Entity.class, aircraft, "onGround", false);
            assertTrue(dispatch(weapon, List.of(new AimContext(), new AimContext())));
            assertEquals(1, weapon.recoilCalls);
            set(Entity.class, aircraft, "onGround", true);
            assertTrue(dispatch(weapon, List.of(new AimContext())));
            assertEquals(2, weapon.recoilCalls);
            assertEquals(4, weapon.spawnCalls);
            assertEquals(2, weapon.getRemainAmmo());
        }
    }

    @Test
    void aircraftRocketsAndAirborneWheeledVehiclesKeepRecoil() throws Exception {
        TestWeapon weapon = weapon();
        // 其他航空武器以及腾空的地面载具仍调用本体后坐力。
        set(AbstractVehicleWeapon.class, weapon, "vehicle", allocate(FixedWingVehicle.class));
        weapon.getData().setWeaponKind(RVP_EnumWeaponKind.ROCKET);
        assertTrue(dispatch(weapon, List.of(new AimContext())));
        assertEquals(1, weapon.recoilCalls);
        set(AbstractVehicleWeapon.class, weapon, "vehicle", allocate(WheeledVehicle.class));
        weapon.getData().setWeaponKind(RVP_EnumWeaponKind.MACHINEGUN);
        assertTrue(dispatch(weapon, List.of(new AimContext())));
        assertEquals(2, weapon.recoilCalls);
    }

    @Test
    void rejectedFollowupPreservesAmmoAfterSuccessfulFirstShot() throws Exception {
        TestWeapon weapon = weapon();
        List<AimContext> aim = List.of(new AimContext());
        assertTrue(dispatch(weapon, aim));
        weapon.reject = true;
        assertFalse(dispatch(weapon, aim));
        assertEquals(5, weapon.getRemainAmmo(), "下一发脱锁后不能继续扣弹");
        assertEquals(1, weapon.spawnCalls);
        assertEquals(1, weapon.recoilCalls);
        assertEquals(1, weapon.chargeConsumes);
    }

    @Test
    void failedWorldInsertionRefundsAmmoAndCharge() throws Exception {
        TestWeapon weapon = weapon();
        weapon.failSpawn = true;
        assertFalse(dispatch(weapon, List.of(new AimContext())));
        assertEquals(6, weapon.getRemainAmmo());
        assertEquals(20, weapon.getChargeTickValue());
        assertEquals(0, weapon.recoilCalls);
    }

    @Test
    void partialSalvoOnlyConsumesSuccessfulLaunches() throws Exception {
        TestWeapon weapon = weapon();
        weapon.failFirstSpawn = true;
        assertTrue(dispatch(weapon, List.of(new AimContext(), new AimContext())));
        assertEquals(5, weapon.getRemainAmmo());
        assertEquals(2, weapon.spawnCalls);
        assertEquals(1, weapon.recoilCalls);
    }

    @Test
    void insufficientAmmoDoesNotMutateCallerAimList() throws Exception {
        TestWeapon weapon = weapon();
        weapon.setRemainAmmo(1);
        List<AimContext> aims = List.of(new AimContext(), new AimContext());
        assertTrue(dispatch(weapon, aims));
        assertEquals(2, aims.size());
        assertEquals(0, weapon.getRemainAmmo());
        assertEquals(1, weapon.spawnCalls);
    }

    @Test
    void emptyVolleyAndEmptyMagazineCannotReportSuccess() throws Exception {
        TestWeapon weapon = weapon();
        assertFalse(dispatch(weapon, List.of()));
        weapon.setRemainAmmo(0);
        assertFalse(dispatch(weapon, List.of(new AimContext())));
        assertEquals(0, weapon.spawnCalls);
        assertEquals(0, weapon.chargeConsumes);
    }

    @Test
    void unguidedBombAndOptionalLockKeepTheirExistingExemptions() throws Exception {
        TestWeapon weapon = weapon();
        weapon.getData().setWeaponKind(RVP_EnumWeaponKind.BOMB);
        assertFalse(weapon.requiresEntityLock(weapon.getData()));
        set(RVP_WeaponData.class, weapon.getData(), "guidanceData",
                new Gson().fromJson("{\"guidance_type\":\"IR\"}", RVP_GuidanceDataIR.class));
        set(RVP_WeaponData.class, weapon.getData(), "fireData",
                new Gson().fromJson("{\"require_lock\":false}", RVP_FireData.class));
        assertFalse(weapon.requiresEntityLock(weapon.getData()));
    }

    /** 调用真实私有调度入口，绕开外部冷却/网络输入，直接验证扣弹与拒射的先后关系。 */
    private static boolean dispatch(TestWeapon weapon, List<AimContext> aims) throws Exception {
        Method method = RVP_ProjectileWeapon.class.getDeclaredMethod("dispatchShots", List.class, LivingEntity.class);
        method.setAccessible(true);
        return (boolean) method.invoke(weapon, aims, null);
    }

    /** 沿用项目现有测试的无世界夹具；仅绕过构造器，不替换待验证的本体扣弹代码。 */
    private static TestWeapon weapon() throws Exception {
        TestWeapon weapon = allocate(TestWeapon.class);
        RVP_WeaponData data = allocate(RVP_WeaponData.class);
        set(AbstractVehicleWeapon.class, weapon, "data", data);
        set(AbstractVehicleWeapon.class, weapon, "weaponUnit", allocate(WeaponUnit.class));
        weapon.setRemainAmmo(6);
        weapon.setChargeTick(20);
        return weapon;
    }

    /** 按声明类写入测试夹具字段，不触发 Forge 物品注册表初始化。 */
    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** 仅供测试分配无游戏世界的对象；生产代码始终走正常构造器。 */
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((sun.misc.Unsafe) field.get(null)).allocateInstance(type));
    }

    /** 世界边界替身，其余发射流程仍执行生产方法。 */
    private static final class TestWeapon extends RVP_ProjectileWeapon {
        /** 是否执行真正的 IR 发射前检查。 */
        boolean useRealGate;
        /** 模拟下一发锁定条件不满足。 */
        boolean reject;
        /** 模拟世界拒绝所有弹体。 */
        boolean failSpawn;
        /** 模拟齐射中第一个出弹点失败。 */
        boolean failFirstSpawn;
        /** 实际尝试生成次数。 */
        int spawnCalls;
        /** 实际后坐力次数。 */
        int recoilCalls;
        /** 实际蓄力消费次数。 */
        int chargeConsumes;

        private TestWeapon() { super(null, null, 0, null, "", null); }

        @Override
        protected ApprovedShot prepareShot(List<AimContext> aims, LivingEntity shooter) {
            // GB-3 复现使用生产检查，其他用例只替换目标授权这一外部状态。
            return useRealGate ? super.prepareShot(aims, shooter)
                    : reject ? null : new ApprovedShot(null, null, null);
        }

        @Override
        protected boolean spawnShot(RVP_WeaponData data, LivingEntity shooter, AimContext aim,
                                    ApprovedShot approved, float chargeScale) {
            spawnCalls++;
            return !failSpawn && !(failFirstSpawn && spawnCalls == 1);
        }

        @Override
        protected void applyShotRecoil(RVP_WeaponData data) { recoilCalls++; }

        @Override
        protected float consumeChargeScale() {
            chargeConsumes++;
            // 模拟一次真实蓄力消费，验证全部失败时生产调度会恢复它。
            setChargeTick(0);
            return 2f;
        }
    }

}
