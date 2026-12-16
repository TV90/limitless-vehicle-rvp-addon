package org.ywzj.rvp.weapon;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/**
 * 反辐射导弹（ARM）敌我识别：判断某个辐射源载具是否可作为 ARM 锁定、发射预选与飞行制导目标。
 *
 * <p>对局内（BFMC 等通过 {@link RVP_IffApi#registerProvider} 注册的提供器）只使用同局身份关系，
 * 仅已确认敌对 {@link RVP_EnumIffRelation#HOSTILE} 的辐射源可攻击；OWN、FRIENDLY、UNKNOWN
 * 都不满足主动锁定/制导条件。局外沿用 RVP 独立规则，排除本人、本车、同队/联盟及友方炮手关系，
 * 保留对无主和中立辐射源的攻击能力。</p>
 */
public final class RVP_ArmIff {

    private RVP_ArmIff() {
    }

    /** 对局托管关系下的 ARM 可攻击条件：只接受已确认敌方。 */
    public static boolean allowsManagedRelation(@Nullable RVP_EnumIffRelation relation) {
        return relation == RVP_EnumIffRelation.HOSTILE;
    }

    /**
     * 以观察者身份判断 ARM 能否攻击该辐射源载具。
     * 观察者可为弹体、发射载具、操作者或炮手；未显式给出时从观察者解析发射载具。
     */
    public static boolean allowsTarget(@Nullable Entity observer, @Nullable AbstractVehicle emitterVehicle) {
        return allowsTarget(observer, resolveShooterVehicle(observer), emitterVehicle);
    }

    /**
     * 判断 ARM 能否攻击该辐射源载具，并显式指定发射载具用于局外友方回退判定。
     * 对局内由观察者身份决定（弹体按历史来源继承），发射载具仅在观察者缺省时作为身份来源。
     */
    public static boolean allowsTarget(@Nullable Entity observer,
                                       @Nullable AbstractVehicle shooterVehicle,
                                       @Nullable AbstractVehicle emitterVehicle) {
        if (emitterVehicle == null) {
            return false;
        }
        // 自身、本车与弹体发射载具上的辐射源不锁定（含本车 APS/雷达）。
        if (observer == emitterVehicle || shooterVehicle == emitterVehicle) {
            return false;
        }
        if (observer instanceof RVP_BaseBullet bullet && bullet.getShooterVehicle() == emitterVehicle) {
            return false;
        }
        Entity relationObserver = observer != null ? observer : shooterVehicle;
        if (relationObserver == null) {
            return false;
        }
        var relation = RVP_IffApi.managedRelation(relationObserver, emitterVehicle);
        if (relation != null) {
            return allowsManagedRelation(relation);
        }
        // 局外独立规则：只排除己方/友方，未知与中立保留原有可攻击行为。
        AbstractVehicle carrier = shooterVehicle != null ? shooterVehicle : resolveShooterVehicle(observer);
        if (carrier != null) {
            if (RVP_EcmIff.isFriendlyOpticalTarget(carrier, emitterVehicle)) {
                return false;
            }
        }
        if (observer instanceof Player player) {
            if (RVP_EcmIff.isFriendlyVehicleFor(player, emitterVehicle)
                    || RVP_EcmIff.areTeamsAllied(player.getTeam(), emitterVehicle.getTeam())) {
                return false;
            }
        } else if (observer != null && observer != carrier
                && RVP_EcmIff.areTeamsAllied(observer.getTeam(), emitterVehicle.getTeam())) {
            return false;
        }
        return true;
    }

    /** 从弹体历史发射来源、载具或乘员当前所在载具解析发射平台。 */
    @Nullable
    private static AbstractVehicle resolveShooterVehicle(@Nullable Entity observer) {
        if (observer == null) {
            return null;
        }
        if (observer instanceof AbstractVehicle vehicle) {
            return vehicle;
        }
        if (observer instanceof RVP_BaseBullet bullet) {
            AbstractVehicle vehicle = bullet.getShooterVehicle();
            if (vehicle != null) {
                return vehicle;
            }
            Entity owner = bullet.getOwner();
            if (owner instanceof AbstractVehicle ownerVehicle) {
                return ownerVehicle;
            }
            if (owner != null && owner.getVehicle() instanceof AbstractVehicle ownerCarrier) {
                return ownerCarrier;
            }
        }
        return observer.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
    }
}
