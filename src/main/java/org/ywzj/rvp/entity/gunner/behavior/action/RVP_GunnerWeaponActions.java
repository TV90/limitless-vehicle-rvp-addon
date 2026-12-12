package org.ywzj.rvp.entity.gunner.behavior.action;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.RVP_GunnerEngagementNet;
import org.ywzj.rvp.entity.gunner.ai.RVP_GunnerFireControlPolicy;
import org.ywzj.rvp.entity.gunner.ai.RVP_GunnerLockDebug;
import org.ywzj.rvp.entity.gunner.ai.GunnerTargeting;
import org.ywzj.rvp.entity.gunner.ai.GunnerWeaponSuitability;
import org.ywzj.rvp.entity.gunner.ai.profile.GunnerProfile;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.client.lead.RVP_LeadSolution;
import org.ywzj.rvp.client.lead.RVP_MachinegunLeadSolver;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleDecoyFlare;
import org.ywzj.vehicle.vehicle.weapon.VehicleGrenade;

import java.util.Collections;

/** 封装 Gunner 的瞄准、锁定/制导准备、发射与冷却推进事务。 */
public final class RVP_GunnerWeaponActions {

    /** 所有 RVP 制导武器发射后的统一冷却，单位 tick。 */
    private static final int DEFAULT_MISSILE_COOLDOWN_TICK = 100;
    /** 发射事务使用的制导控制源适配器。 */
    private final RVP_GunnerGuidanceActions guidance;

    RVP_GunnerWeaponActions(RVP_GunnerGuidanceActions guidance) {
        this.guidance = guidance;
    }

    /**
     * 执行一次普通/CIWS 完整交战事务，保持阶段 A 的选择、门控与冷却语义。
     *
     * <p>本体 {@link WeaponUnit#shoot} 不返回真实发射结果，因此通过全部前置门控并调用后返回
     * DISPATCHED；该结果明确表示仍由本体武器舱、Forge 事件、弹药和武器冷却作最终裁决。</p>
     */
    public RVP_GunnerActionResult engage(GunnerEntity gunner,
                                         WeaponUnit weaponUnit,
                                         Entity target,
                                         GunnerProfile profile,
                                         boolean launcher) {
        if (gunner == null || weaponUnit == null || target == null || !target.isAlive() || profile == null) {
            return RVP_GunnerActionResult.INVALID;
        }
        AbstractVehicle vehicle = weaponUnit.getVehicle();
        if (vehicle == null || vehicle.level().isClientSide()) {
            return RVP_GunnerActionResult.INVALID;
        }
        // 事务批准前重新读取当前身份，禁止旧候选在换边后继续生效。
        var relation = RVP_IffApi.managedRelation(gunner, target);
        if (relation != null && relation != RVP_EnumIffRelation.HOSTILE) return RVP_GunnerActionResult.GATED;
        // 地面载具对地面载具的反击节拍：只对直接瞄准武器生效，导弹和发射架保持原冷却纪律。
        boolean groundDuel = isGroundDuelTarget(vehicle, target, launcher);
        if (groundDuel) {
            // 必须在选弹之前观察当前武器：装填中弹仓为空，selectWeaponIndex 会返回 -1，
            // 否则整段装填都看不到下降沿，换弹完成后的起射延迟永远不会触发。
            AbstractVehicleWeapon<?> watchWeapon = gunner.getReloadSettleWeapon();
            if (watchWeapon == null) {
                watchWeapon = weaponUnit.getCurrentWeapon().orElse(null);
            }
            updateReloadSettle(gunner, watchWeapon, profile);
        }
        if (!launcher) {
            Vec3 aimBase = org.ywzj.rvp.entity.gunner.ai.RVP_GunnerModuleAim.resolve(gunner, target);
            Vec3 aimPoint = GunnerTargeting.predictAimPoint(weaponUnit.worldPivotPosition(), target, aimBase)
                    .add(target.getDeltaMovement().scale(Math.max(0.0, profile.getLeadScale() - 1.0)));
            // 调用本体武器站瞄准 API，让炮塔在选弹和射界检查前更新目标姿态。
            weaponUnit.aim(aimPoint);
        }

        int weaponIndex = selectWeaponIndex(weaponUnit, target, profile);
        if (weaponIndex < 0) {
            gunner.setControlledWeaponIndex(-1);
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logEngage(vehicle, target, "NO_WEAPON", "");
            }
            return RVP_GunnerActionResult.UNSUPPORTED;
        }
        gunner.setControlledWeaponIndex(weaponIndex);
        AbstractVehicleWeapon<?> selectedWeapon = weaponUnit.getIndexedWeapons().get(weaponIndex);
        if (!launcher) {
            // 调用本项目 STABLE 资格与机炮求解入口，在机炮通过资格时用弹道预瞄覆盖旧目标点。
            applyStableMachinegunAim(gunner, weaponUnit, selectedWeapon, target);
            // 架束/激光/指令线制导：炮塔瞄准目标炮管 OBB，抬高瞄准线，避免 LBR/SACLOS 压到地面。
            aimOperatorGuidedBarrel(weaponUnit, selectedWeapon, target, profile);
        }
        boolean rvpMissile = isRvpHomingMissile(weaponUnit, selectedWeapon);
        boolean selfGuided = isSelfGuidedMissile(weaponUnit, selectedWeapon);
        boolean aircraftTarget = target instanceof FixedWingVehicle || target instanceof RotaryWingVehicle;

        // 对空导弹纪律：目标是飞机时，必须持锁满 5 秒（100 tick）才能发射；
        // 发射后 5 秒内不再对同一目标发射（目标切换时计时重置）
        if (rvpMissile && aircraftTarget) {
            int now = gunner.tickCount;
            if (gunner.getAirLockStartTick() == 0) {
                gunner.setAirLockStartTick(now);
            }
            if (now - gunner.getAirLockStartTick() < 100
                    || gunner.getLastAirMissileFireTick() != 0
                    && now - gunner.getLastAirMissileFireTick() < 100) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    RVP_GunnerLockDebug.logEngage(vehicle, target, "AIR_DISCIPLINE",
                            String.format("hold=%d/100 refire=%s", now - gunner.getAirLockStartTick(),
                                    gunner.getLastAirMissileFireTick() != 0
                                            ? (now - gunner.getLastAirMissileFireTick()) + "/100" : "clear"));
                }
                return RVP_GunnerActionResult.GATED;
            }
        }
        if (rvpMissile && gunner.getMissileCooldown() > 0 || !gunner.isBurstWindowOpen()) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logEngage(vehicle, target, "COOLDOWN",
                        String.format("missileCD=%d burstOpen=%b", gunner.getMissileCooldown(), gunner.isBurstWindowOpen()));
            }
            return RVP_GunnerActionResult.GATED;
        }

        // 炮塔对准窗口：非制导武器与架束/激光/指令线制导都要求炮口已对准目标。
        // 后三类沿炮塔实际轴向建立光束/视线，炮塔未转到位就发射会直接沿低指向飞向地面；
        // IR/ARH 等发射后自主转向的导弹仍跳过该检查（垂发车辆本就跳过）。
        boolean operatorGuided = isOperatorGuidedWeapon(weaponUnit, selectedWeapon);
        if (!launcher && (!rvpMissile || operatorGuided)) {
            float xError = Math.abs(Mth.wrapDegrees(weaponUnit.getXRot() - weaponUnit.getXAimRot()));
            float yError = Math.abs(Mth.wrapDegrees(weaponUnit.getYRot() - weaponUnit.getYAimRot()));
            if (xError > profile.getFireWindowDeg() || yError > profile.getFireWindowDeg()) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    RVP_GunnerLockDebug.logEngage(vehicle, target, "AIM_WINDOW",
                            String.format("err=%.1f,%.1f win=%.1f", xError, yError, profile.getFireWindowDeg()));
                }
                return RVP_GunnerActionResult.GATED;
            }
        }

        // 调用项目武器适配性入口，在发射事务内完成 RF/IR/GPS/AntiRadiation 等锁定准备。
        if (!GunnerWeaponSuitability.prepareLaunchLock(weaponUnit, selectedWeapon, target)) {
            // 制导武器无法发射（如缺雷达/锁不上/锥角不足）时回退到机炮等非制导武器，
            // 避免 gunner 卡死在"选中导弹但打不出"而不作战
            if (!rvpMissile) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    RVP_GunnerLockDebug.logEngage(vehicle, target, "LOCK_PREPARE_FAIL",
                            "weapon=" + weaponTag(selectedWeapon));
                }
                return RVP_GunnerActionResult.GATED;
            }
            int fallback = findGunWeaponIndex(weaponUnit, target);
            if (fallback < 0 || fallback == weaponIndex) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    RVP_GunnerLockDebug.logEngage(vehicle, target, "LOCK_PREPARE_FAIL",
                            "missile无备选机炮 weapon=" + weaponTag(selectedWeapon));
                }
                return RVP_GunnerActionResult.GATED;
            }
            selectedWeapon = weaponUnit.getIndexedWeapons().get(fallback);
            weaponIndex = fallback;
            gunner.setControlledWeaponIndex(fallback);
            // 调用本项目机炮火控入口，更新导弹锁定失败后切换到的 STABLE 机炮预瞄方向。
            boolean fallbackStableAim = !launcher
                    && applyStableMachinegunAim(gunner, weaponUnit, selectedWeapon, target);
            if (fallbackStableAim) {
                float xError = Math.abs(Mth.wrapDegrees(weaponUnit.getXRot() - weaponUnit.getXAimRot()));
                float yError = Math.abs(Mth.wrapDegrees(weaponUnit.getYRot() - weaponUnit.getYAimRot()));
                if (xError > profile.getFireWindowDeg() || yError > profile.getFireWindowDeg()) {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        RVP_GunnerLockDebug.logEngage(vehicle, target, "STABLE_FALLBACK_AIM_WINDOW",
                                String.format("err=%.1f,%.1f win=%.1f", xError, yError,
                                        profile.getFireWindowDeg()));
                    }
                    return RVP_GunnerActionResult.GATED;
                }
            }
            // 调用同一项目锁定准备入口，保证回退武器也经过完整门控。
            if (!GunnerWeaponSuitability.prepareLaunchLock(weaponUnit, selectedWeapon, target)) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    RVP_GunnerLockDebug.logEngage(vehicle, target, "LOCK_PREPARE_FAIL",
                            "fallback=" + weaponTag(selectedWeapon));
                }
                return RVP_GunnerActionResult.GATED;
            }
        }

        // 换弹完成后的反击等待：炮塔/瞄准继续更新，但不立刻把刚装填的弹打出去。
        if (groundDuel && !rvpMissile && gunner.getReloadSettleUntilTick() > gunner.tickCount) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logEngage(vehicle, target, "RELOAD_SETTLE",
                        "remain=" + (gunner.getReloadSettleUntilTick() - gunner.tickCount));
            }
            return RVP_GunnerActionResult.GATED;
        }
        // [RVP] 2026-10-21 IR 连续跟踪锁定（方案 D3）：AI 炮手同样必须等 dwell——
        // IR 发射武器在 shoot 前经服务端 tracker 自算包线驻留，满 D 才写服务端 armed 表；
        // 未满/目标丢失 → GATED（不发射），下一 tick 继续（目标切换清零由 tracker 处理）。
        if (selectedWeapon instanceof org.ywzj.rvp.weapon.core.RVP_WeaponBase rvpWeapon
                && org.ywzj.rvp.guidance.RVP_IrLockHelper.isIrLaunchWeapon(rvpWeapon.getData())) {
            if (!org.ywzj.rvp.entity.gunner.ai.RVP_ServerIrSeekerTracker.tickIrDwell(
                    weaponUnit.getRootParentWeaponUnit(), rvpWeapon, target)) {
                return RVP_GunnerActionResult.GATED;
            }
        }
        // 调用制导动作适配器，在本体 shoot 前准备本发 GPS/照射/HITL 控制源。
        guidance.prepareLaunch(gunner, vehicle, weaponUnit, selectedWeapon, target);
        // 使用实际发射武器站的 aimContexts（对 VehicleWeaponAgent 而言是目标武器站，如 launcher_weapon）
        WeaponUnit aimSource = selectedWeapon.getWeaponUnit();
        // 与手动发射保持一致：RIPPLE（轮射）只传当前管位 1 个瞄准上下文，SALVO（齐射）才一次全部发射。
        // 此前非垂发车辆一律传 aimSource.aimContexts()，多管发射架（如 cssa5/ps1sm 的 missile_barrel 有 2 根管）
        // 会一次把多管全打出去；垂发车辆也保留单上下文特判。
        boolean singleContext = launcher || aimSource.getFiringMode() == WeaponUnitData.FiringMode.RIPPLE;
        int ammoBeforeShot = selectedWeapon.getRemainAmmo();
        // 调用本体权威发射链，继续保留武器舱、Forge 事件、弹药与网络广播语义。
        weaponUnit.shoot(weaponIndex,
                singleContext ? Collections.singletonList(aimSource.aimContext()) : aimSource.aimContexts(), gunner);
        int firedRounds = Math.max(0, ammoBeforeShot - selectedWeapon.getRemainAmmo());
        if (firedRounds > 0 && groundDuel && !rvpMissile
                && selectedWeapon.getData() != null
                && selectedWeapon.getData().getReload().getTime() > 0) {
            AbstractVehicleWeapon<?> firedLeaf = RVP_WeaponResolveHelper.unwrap(selectedWeapon);
            gunner.armReloadSettle(firedLeaf == null ? selectedWeapon : firedLeaf);
        }
        // 地面 gunner 随机切弹：同一多弹种组累计 3-9 发后随机换一种有弹的弹种。
        RVP_GunnerAmmoSelector.onShotFired(gunner, vehicle, target, selectedWeapon, firedRounds);
        gunner.onBurstShot(launcher ? 1 : profile.getBurstFireTick(), profile.getBurstRestTick());
        if (rvpMissile) {
            gunner.setMissileCooldown(profile.getGuidedWeaponCooldownTick());
            if (aircraftTarget) {
                gunner.setLastAirMissileFireTick(gunner.tickCount);
            }
        }
        if (selfGuided && target instanceof AmmoEntity) {
            gunner.setCiwsTargetCooldown(target, profile.getCiwsTargetCooldownTick());
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            RVP_GunnerLockDebug.logEngage(vehicle, target, "FIRED", "weapon=" + weaponTag(selectedWeapon));
        }
        // 调用组网窗口策略，让发射记账与新目标跟踪记账使用相同的距离滑动窗口。
        long engagementWindowTick = RVP_GunnerEngagementNet.resolveWindowTick(
                vehicle, target, profile.getEngagementNetCooldownTick());
        if (engagementWindowTick > 0L) {
            // 调用本项目组网表记录已进入本体发射链的目标，同时启动排斥窗口与 60 tick 限位窗口。
            RVP_GunnerEngagementNet.markEngaged(gunner, target, engagementWindowTick);
        }
        return RVP_GunnerActionResult.DISPATCHED;
    }

    /** 以服务端 RVP 弹道解算结果瞄准符合 STABLE 资格的 Gunner 机炮。 */
    private static boolean applyStableMachinegunAim(GunnerEntity gunner,
                                                    WeaponUnit controlWeaponUnit,
                                                    AbstractVehicleWeapon<?> rawWeapon,
                                                    Entity target) {
        // 调用本项目火控资格解析器，拒绝非 RVP 机炮或不支持当前火控/传感器的武器站。
        if (!RVP_GunnerFireControlPolicy.supportsStableMachinegun(controlWeaponUnit, rawWeapon)) {
            return false;
        }
        // 调用本体代理解析与本项目解包器，取得本次 Gunner 选弹对应的实际 RVP 武器。
        AbstractVehicleWeapon<?> selectedWeapon = RVP_WeaponResolveHelper.unwrap(
                controlWeaponUnit.proxyWeapon(rawWeapon));
        if (!(selectedWeapon instanceof RVP_WeaponBase rvpWeapon)) {
            return false;
        }
        // 调用本项目 RVP 武器数据访问器，取得本次弹道解算所需的机炮参数。
        RVP_WeaponData data = rvpWeapon.getData();
        if (data == null) {
            return false;
        }
        // 调用本体武器对象读取真实挂载站，保持弹道解算枪口与弹体发射原点一致。
        WeaponUnit launchWeaponUnit = rvpWeapon.getWeaponUnit();
        if (launchWeaponUnit == null) {
            return false;
        }
        // 调用本体挂载站瞄准上下文，读取当前炮口世界位置。
        AimContext aimContext = launchWeaponUnit.aimContext();
        Vec3 muzzle = aimContext == null ? null : aimContext.from;
        if (muzzle == null) {
            // 调用本体炮闩坐标，在挂载站未提供瞄准上下文时回退到实际炮口位置。
            muzzle = launchWeaponUnit.worldCurrentBoltPosition();
        }
        // 调用双端安全的本项目机炮弹道解算器，按服务端实体位置和速度预测拦截点；
        // 偏移量让预测点落在模块 OBB 上，而不是整车 AABB 中心；空中目标偏移为零。
        Vec3 aimOffset = org.ywzj.rvp.entity.gunner.ai.RVP_GunnerModuleAim.resolveAimOffset(gunner, target);
        RVP_LeadSolution solution = RVP_MachinegunLeadSolver.solveForTarget(
                launchWeaponUnit, data, muzzle, target, 1.0F, aimOffset);
        if (solution == null || solution.leadWorldPos() == null) {
            return false;
        }
        // 调用本体武器站瞄准 API，让 Gunner 炮塔跟随本次机炮弹道预瞄点。
        controlWeaponUnit.aim(solution.leadWorldPos());
        return true;
    }

    /**
     * 架束/激光/指令线制导武器瞄准目标炮管 OBB。
     *
     * <p>这三类武器由炮塔实际轴向或操作手瞄准点驾驶，目标取车体中心时炮口/光束
     * 容易压向地面；改为瞄准炮管 OBB 中心可抬高瞄准线。非上述制导武器不做覆盖。</p>
     */
    private static void aimOperatorGuidedBarrel(WeaponUnit weaponUnit,
                                                AbstractVehicleWeapon<?> rawWeapon,
                                                Entity target,
                                                GunnerProfile profile) {
        if (!isOperatorGuidedWeapon(weaponUnit, rawWeapon)) {
            return;
        }
        // 提前量与普通瞄准口径一致：炮管点 + 距离缩放速度提前 + profile 附加提前。
        // 只瞄炮管当前位置会让光束/视线落后移动目标，导弹沿滞后光束扎到目标后方地面。
        Vec3 barrelPoint = GunnerTargeting.predictBarrelAimPoint(
                        weaponUnit.worldPivotPosition(), target)
                .add(target.getDeltaMovement().scale(Math.max(0.0, profile.getLeadScale() - 1.0)));
        // 调用本体武器站瞄准 API，把炮塔/发射架指向目标炮管 OBB 的预测位置。
        weaponUnit.aim(barrelPoint);
    }

    /** 当前选弹是否属于架束/激光/指令线制导（需要炮塔/发射架持续提供瞄准线）。 */
    private static boolean isOperatorGuidedWeapon(WeaponUnit weaponUnit,
                                                  AbstractVehicleWeapon<?> rawWeapon) {
        // 调用本体代理解析与本项目解包器，取得本次 Gunner 选弹对应的实际 RVP 武器。
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.unwrap(
                weaponUnit.proxyWeapon(rawWeapon));
        if (!(weapon instanceof RVP_WeaponBase rvpWeapon)) {
            return false;
        }
        RVP_WeaponData data = rvpWeapon.getData();
        return data != null && data.isOperatorGuided();
    }

    /** 尝试由本体式反制武器瞄准并拦截危险弹药。 */
    public RVP_GunnerActionResult fireCountermeasure(GunnerEntity gunner,
                                                     AbstractVehicle vehicle,
                                                     AmmoEntity threat) {
        if (gunner == null || vehicle == null || threat == null || !threat.isAlive()) {
            return RVP_GunnerActionResult.INVALID;
        }
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (!(partUnit instanceof WeaponUnit weaponUnit)) {
                continue;
            }
            for (int index = 0; index < weaponUnit.getIndexedWeapons().size(); index++) {
                AbstractVehicleWeapon<?> rawWeapon = weaponUnit.getIndexedWeapons().get(index);
                AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
                if (!isCountermeasureWeapon(weapon) || !weapon.hasAmmo()
                        || weapon.isCoolingDown() || weapon.isReloading()) {
                    continue;
                }
                // 调用本体武器站瞄准 API，使反制武器指向来袭弹药。
                weaponUnit.aim(threat.position());
                // 调用本体权威发射链；实际成功仍由武器自身和 Forge 事件裁决。
                weaponUnit.shoot(index, weaponUnit.aimContexts(), gunner);
                return RVP_GunnerActionResult.DISPATCHED;
            }
        }
        return RVP_GunnerActionResult.UNSUPPORTED;
    }

    /** 调试日志用的武器标识（weaponId，缺失时回退类名）。 */
    private static String weaponTag(AbstractVehicleWeapon<?> weapon) {
        if (weapon.getData() != null && weapon.getData().getWeaponId() != null) {
            return weapon.getData().getWeaponId().toString();
        }
        return weapon.getClass().getSimpleName();
    }

    /** 尝试向指定雷达辐射源发射一枚 AntiRadiation 武器。 */
    public RVP_GunnerActionResult fireAntiRadiation(GunnerEntity gunner,
                                                    WeaponUnit weaponUnit,
                                                    Entity target) {
        if (gunner == null || weaponUnit == null || target == null || !target.isAlive()) {
            return RVP_GunnerActionResult.INVALID;
        }
        if (gunner.getMissileCooldown() > 0) {
            return RVP_GunnerActionResult.GATED;
        }
        // 延迟执行的行为同样需要已确认敌方。
        var relation = RVP_IffApi.managedRelation(gunner, target);
        if (relation != null && relation != RVP_EnumIffRelation.HOSTILE) return RVP_GunnerActionResult.GATED;
        int index = findAntiRadiationWeaponIndex(weaponUnit);
        if (index < 0) {
            return RVP_GunnerActionResult.UNSUPPORTED;
        }
        AbstractVehicleWeapon<?> weapon = weaponUnit.getIndexedWeapons().get(index);
        // 调用项目武器适配性入口，完成 AntiRadiation 发射源预选与包线门控。
        if (!GunnerWeaponSuitability.prepareLaunchLock(weaponUnit, weapon, target)) {
            return RVP_GunnerActionResult.GATED;
        }
        // 调用制导动作适配器，保持特殊武器的发射前控制源准备边界一致。
        guidance.prepareLaunch(gunner, weaponUnit.getVehicle(), weaponUnit, weapon, target);
        WeaponUnit aimSource = weapon.getWeaponUnit();
        // 调用本体权威发射链；AntiRadiation 维持阶段 A 的单管上下文语义。
        weaponUnit.shoot(index, Collections.singletonList(aimSource.aimContext()), gunner);
        gunner.setMissileCooldown(DEFAULT_MISSILE_COOLDOWN_TICK);
        return RVP_GunnerActionResult.DISPATCHED;
    }

    /** 查找第一把当前可用的 AntiRadiation 武器。 */
    public int findAntiRadiationWeaponIndex(WeaponUnit weaponUnit) {
        if (weaponUnit == null) {
            return -1;
        }
        for (int index = 0; index < weaponUnit.getIndexedWeapons().size(); index++) {
            AbstractVehicleWeapon<?> weapon = weaponUnit.getIndexedWeapons().get(index);
            AbstractVehicleWeapon<?> proxy = weaponUnit.proxyWeapon(weapon);
            if (!(proxy instanceof RVP_WeaponBase rvpWeapon)) {
                continue;
            }
            RVP_WeaponData data = rvpWeapon.getData();
            if (data != null && data.isAntiRadiationMissile()
                    && proxy.hasAmmo() && !proxy.isCoolingDown() && !proxy.isReloading()) {
                return index;
            }
        }
        return -1;
    }

    /** 判断载具是否还有非反制用途的作战弹药。 */
    public boolean hasCombatAmmo(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (!(partUnit instanceof WeaponUnit weaponUnit)) {
                continue;
            }
            for (AbstractVehicleWeapon<?> rawWeapon : weaponUnit.getIndexedWeapons()) {
                AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
                if (!isCountermeasureWeapon(weapon) && weapon.hasAmmo()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 武器站是否处于"换弹窗口"（2026-11-06 用户定版）：所有仍有弹的作战武器都在装填/补弹，
     * 没有可立即开火的武器；反制武器与无弹武器不参与判断。
     *
     * <p>供地面 gunner 的战术倒车使用——主战武器装填期间倒车拉开距离，保持正面装甲对敌。</p>
     */
    public boolean isCombatReloading(@Nullable WeaponUnit weaponUnit) {
        if (weaponUnit == null) {
            return false;
        }
        boolean reloading = false;
        for (AbstractVehicleWeapon<?> rawWeapon : weaponUnit.getIndexedWeapons()) {
            AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
            if (isCountermeasureWeapon(weapon) || !weapon.hasAmmo()) {
                continue;
            }
            if (!weapon.isReloading()) {
                return false;
            }
            reloading = true;
        }
        return reloading;
    }

    /** 是否属于“地面载具对地面载具”的直接瞄准交战。 */
    private static boolean isGroundDuelTarget(AbstractVehicle vehicle, Entity target, boolean launcher) {
        return !launcher
                && (vehicle instanceof TrackedVehicle || vehicle instanceof WheeledVehicle)
                && (target instanceof TrackedVehicle || target instanceof WheeledVehicle);
    }

    /**
     * 跟踪实际弹种的装填下降沿：只有“开火打空后重新装填”完成，才写入 1-3 秒反击等待。
     * 主动切弹造成的装填由 {@link GunnerEntity#resetReloadSettle()} 清空，不会误触发。
     */
    private static void updateReloadSettle(GunnerEntity gunner, AbstractVehicleWeapon<?> weapon,
                                           GunnerProfile profile) {
        if (weapon == null) {
            return;
        }
        AbstractVehicleWeapon<?> leaf = RVP_WeaponResolveHelper.unwrap(weapon);
        if (leaf == null) {
            leaf = weapon;
        }
        int weaponKey = System.identityHashCode(leaf);
        boolean reloading = leaf.isReloading();
        if (gunner.getReloadSettleWeaponKey() != weaponKey) {
            // 换武器/换弹种后重新观察，避免把上一门炮的装填状态带过来。
            gunner.setReloadSettleWeaponKey(weaponKey);
            gunner.setReloadSettleWasReloading(reloading);
            gunner.setReloadSettleArmed(false);
            gunner.setReloadSettleUntilTick(0);
            return;
        }
        boolean wasReloading = gunner.isReloadSettleWasReloading();
        if (wasReloading && !reloading && gunner.isReloadSettleArmed()) {
            int min = Math.max(0, profile.getPostReloadDelayTickMin());
            int max = Math.max(min, profile.getPostReloadDelayTickMax());
            if (max > 0) {
                int delay = min >= max ? min : min + gunner.getRandom().nextInt(max - min + 1);
                gunner.setReloadSettleUntilTick(gunner.tickCount + delay);
            }
            gunner.setReloadSettleArmed(false);
        }
        gunner.setReloadSettleWasReloading(reloading);
    }

    /** 供调试监控只读查询当前会选择的武器索引。 */
    public int findWeaponIndex(WeaponUnit weaponUnit, Entity target, @Nullable GunnerProfile profile) {
        return selectWeaponIndex(weaponUnit, target, profile);
    }

    /** 按当前目标与 Profile 选择武器。 */
    private static int selectWeaponIndex(WeaponUnit weaponUnit, Entity target, @Nullable GunnerProfile profile) {
        Vec3 weaponPosition = weaponUnit.worldPivotPosition();
        double distance = weaponPosition.distanceTo(target.getBoundingBox().getCenter());
        boolean targetIsAmmo = target instanceof AmmoEntity;

        if (profile != null && profile.isGPSPreferFarthest()) {
            for (int index = 0; index < weaponUnit.getIndexedWeapons().size(); index++) {
                AbstractVehicleWeapon<?> rawWeapon = weaponUnit.getIndexedWeapons().get(index);
                AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
                if (weapon.hasAmmo() && !weapon.isCoolingDown() && !weapon.isReloading()
                        && !isCountermeasureWeapon(weapon) && isGPSWeapon(weapon)
                        && GunnerWeaponSuitability.canSelectForTarget(weaponUnit, rawWeapon, target)) {
                    return index;
                }
            }
        }
        if (targetIsAmmo) {
            return distance > 200.0
                    ? findGuidedWeaponIndex(weaponUnit, target) : findGunWeaponIndex(weaponUnit, target);
        }
        int guided = findGuidedWeaponIndex(weaponUnit, target);
        return guided >= 0 ? guided : findGunWeaponIndex(weaponUnit, target);
    }

    /** 查找优先级最高且可用的制导武器。 */
    private static int findGuidedWeaponIndex(WeaponUnit weaponUnit, Entity target) {
        int bestIndex = -1;
        int bestPriority = Integer.MAX_VALUE;
        for (int index = 0; index < weaponUnit.getIndexedWeapons().size(); index++) {
            AbstractVehicleWeapon<?> rawWeapon = weaponUnit.getIndexedWeapons().get(index);
            AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
            if (!weapon.hasAmmo() || weapon.isCoolingDown() || weapon.isReloading()
                    || isCountermeasureWeapon(weapon)) {
                continue;
            }
            int priority = guidedWeaponPriority(weapon);
            if (priority >= 0 && priority < bestPriority
                    && GunnerWeaponSuitability.canSelectForTarget(weaponUnit, rawWeapon, target)) {
                bestPriority = priority;
                bestIndex = index;
            }
        }
        return bestIndex;
    }

    /** 返回制导武器优先级，数值越小越优先，非制导返回 -1。 */
    private static int guidedWeaponPriority(AbstractVehicleWeapon<?> weapon) {
        if (!(weapon instanceof RVP_WeaponBase rvpWeapon) || rvpWeapon.getData() == null) {
            return -1;
        }
        RVP_WeaponData data = rvpWeapon.getData();
        if (data.isGPSMissile()) return 1;
        if (data.isAntiRadiationMissile()) return 2;
        if (data.usesGuidanceType(RVP_EnumGuidanceType.IR)
                || data.usesGuidanceType(RVP_EnumGuidanceType.AIR)) return 3;
        if (data.usesGuidanceType(RVP_EnumGuidanceType.ARH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.SARH)) return 4;
        if (data.usesGuidanceType(RVP_EnumGuidanceType.SACLOS)
                || data.usesGuidanceType(RVP_EnumGuidanceType.SALH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.LBR)
                || data.usesGuidanceType(RVP_EnumGuidanceType.LH)) return 5;
        if (data.usesGuidanceType(RVP_EnumGuidanceType.HITL_TV)
                || data.usesGuidanceType(RVP_EnumGuidanceType.HITL_CLOS_TV)) return 6;
        return -1;
    }

    /** 查找第一把可用的非制导作战武器。 */
    private static int findGunWeaponIndex(WeaponUnit weaponUnit, Entity target) {
        for (int index = 0; index < weaponUnit.getIndexedWeapons().size(); index++) {
            AbstractVehicleWeapon<?> rawWeapon = weaponUnit.getIndexedWeapons().get(index);
            AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
            if (weapon.hasAmmo() && !weapon.isCoolingDown() && !weapon.isReloading()
                    && !isCountermeasureWeapon(weapon)
                    && !isRvpHomingMissile(weaponUnit, rawWeapon)
                    && GunnerWeaponSuitability.canSelectForTarget(weaponUnit, rawWeapon, target)) {
                return index;
            }
        }
        return -1;
    }

    /** 通过本体武器运行时类型和 grenade 数据能力识别反制武器，不匹配武器 ID。 */
    private static boolean isCountermeasureWeapon(AbstractVehicleWeapon<?> weapon) {
        if (weapon instanceof VehicleDecoyFlare) {
            return true;
        }
        return weapon instanceof VehicleGrenade grenade
                && "aps".equals(grenade.getData().getGrenade());
    }

    /** 判断武器是否属于需统一导弹冷却的 RVP 制导武器。 */
    private static boolean isRvpHomingMissile(WeaponUnit weaponUnit, AbstractVehicleWeapon<?> rawWeapon) {
        AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
        if (!(weapon instanceof RVP_WeaponBase rvpWeapon) || rvpWeapon.getData() == null) {
            return false;
        }
        RVP_WeaponData data = rvpWeapon.getData();
        return data.isHomingProjectile()
                || data.usesGuidanceType(RVP_EnumGuidanceType.SARH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.ARH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.IR)
                || data.usesGuidanceType(RVP_EnumGuidanceType.AIR)
                || data.usesGuidanceType(RVP_EnumGuidanceType.SACLOS)
                || data.usesGuidanceType(RVP_EnumGuidanceType.SALH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.LBR);
    }

    /** 判断导弹是否能在发射后自行维持对 CIWS 目标的跟踪。 */
    private static boolean isSelfGuidedMissile(WeaponUnit weaponUnit, AbstractVehicleWeapon<?> rawWeapon) {
        AbstractVehicleWeapon<?> weapon = weaponUnit.proxyWeapon(rawWeapon);
        if (!(weapon instanceof RVP_WeaponBase rvpWeapon) || rvpWeapon.getData() == null) {
            return false;
        }
        // CIWS 目标冷却读取整发武器的寻的能力，发射许可另按主段判断。
        return rvpWeapon.getData().isHomingProjectile();
    }

    /** 判断武器是否使用 GPS 制导。 */
    private static boolean isGPSWeapon(AbstractVehicleWeapon<?> weapon) {
        return weapon instanceof RVP_WeaponBase rvpWeapon
                && rvpWeapon.getData() != null && rvpWeapon.getData().isGPSMissile();
    }
}
