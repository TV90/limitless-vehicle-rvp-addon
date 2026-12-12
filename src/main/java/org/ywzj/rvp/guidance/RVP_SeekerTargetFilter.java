package org.ywzj.rvp.guidance;

import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.countermeasure.RVP_DecoyEntity;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 搜索、授权、截获及持续跟踪共用的弹药归属门；不改变普通载具的既有友伤规则。 */
public final class RVP_SeekerTargetFilter {
    private RVP_SeekerTargetFilter() {}

    /** 同一飞行、本车及仍有乘员的友方载具弹药不能成为寻的目标。 */
    public static boolean allows(RVP_BaseBullet seeker, @Nullable Entity target) {
        if (target == null || sameIdentity(seeker, target)) return false;
        if (target instanceof RVP_BaseBullet || target instanceof RVP_DecoyEntity) {
            // 已存在的事件以自身历史身份比较，不能回查操作者当前归属。
            var relation = RVP_IffApi.managedRelation(seeker, target);
            if (relation != null) return relation == RVP_EnumIffRelation.HOSTILE;
        }
        return allows(seeker.getOwner(), seeker.getShooterVehicle(), target);
    }

    /** 发射前尚无弹体实例，使用操作手与发射载具检查同一归属关系。 */
    public static boolean allows(@Nullable Entity shooter, @Nullable AbstractVehicle carrier, @Nullable Entity target) {
        if (target == null) return false;
        // 持续跟踪、转锁与发射前搜索都排除友方箔条和热焰弹。
        if (target instanceof RVP_DecoyEntity decoy) return !decoy.isFriendlyTo(shooter, carrier);
        if (!(target instanceof RVP_BaseBullet ammo)) return true;
        // 只有预检没有历史对象，按实际操作者判断。独立运行保留原有乘员语义。
        var relation = RVP_IffApi.managedRelation(shooter != null ? shooter : carrier, ammo);
        if (relation != null) return relation == RVP_EnumIffRelation.HOSTILE;
        // 调用弹体发射来源，先排除本车前一发；owner 相同不代表来自同一发射平台。
        AbstractVehicle ammoCarrier = ammo.getShooterVehicle();
        if (sameIdentity(carrier, ammoCarrier)) return false;
        // 读取发射载具当前所有座位的乘员。空车弹药允许其它载具拦截，仍保留发射来源和伤害归属。
        if (carrier != null && ammoCarrier != null && ammoCarrier.getPassengers().isEmpty()) return true;
        // 炮火支援的无载具弹药把呼叫者记为 owner，只用于伤害/击杀归属。
        // 有载具的拦截方仍可拦截这些独立来袭弹；手持自弹与有载具同射手弹继续沿用原过滤。
        if (sameIdentity(shooter, ammo.getOwner()) && (carrier == null || ammoCarrier != null)) return false;
        // 调用已有载具IFF，保留同队/联盟/Gunner阵营规则；敌方弹药仍可用于反导。
        return !RVP_EcmIff.areVehiclesFriendly(carrier, ammoCarrier);
    }

    /** UUID覆盖虚拟/真实交接后的不同Java对象；双方无归属时不能误判为同射手。 */
    private static boolean sameIdentity(@Nullable Entity a, @Nullable Entity b) {
        return a != null && b != null && (a == b || a.getUUID() != null && a.getUUID().equals(b.getUUID()));
    }
}
