package org.ywzj.rvp.firesupport.server;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.firesupport.api.RVP_FireSupportDeliveryContext;
import org.ywzj.rvp.firesupport.api.RVP_FireSupportPattern;
import org.ywzj.rvp.firesupport.data.RVP_FireSupportImpactPoint;
import org.ywzj.rvp.firesupport.delivery.RVP_FireSupportDeliveryTypes;
import org.ywzj.rvp.firesupport.schedule.RVP_FireSupportSchedulePlanner;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 为航线规划、投送准备和实际发射组装同一轮次的上下文。投送时刻和载机状态由调用方提供。 */
final class RVP_FireSupportDeliveryContextFactory {
    private RVP_FireSupportDeliveryContextFactory() {}

    static RVP_FireSupportDeliveryContext create(
            ServerLevel level, RVP_FireSupportMission mission, RVP_FireSupportSchedulePlanner.PlannedRound round,
            long scheduledTick, @Nullable AbstractVehicle sourceVehicle, @Nullable Vec3 sourcePosition,
            @Nullable Vec3 sourceMotion, boolean inheritVehicleVelocity) {
        // 按投送世界解析伤害归属，按任务冻结的种子和全局弹序计算本发落点。
        LivingEntity owner = resolveOwner(level, mission);
        RVP_FireSupportImpactPoint impact = mission.patternPreset.pattern().resolve(new RVP_FireSupportPattern.Context(
                mission.targetX, mission.targetZ, mission.headingDegrees, round.roundIndex(),
                mission.plan.rounds().size(), mission.authoritativeSeed, mission.parameters,
                mission.fireMode.dispersionMultiplier()));
        RVP_FireSupportMissionWeapon missionWeapon = mission.weapons.get(round.munitionWeaponIndex());
        Vec3 designatedTarget = null;
        // 只有空射和地射 GPS 弹使用本发落点的地表高度，不读取玩家的 GPS 队列。
        boolean gpsDelivery = missionWeapon.weaponData().usesGuidanceType(RVP_EnumGuidanceType.GPS)
                && (RVP_FireSupportDeliveryTypes.AIR_LAUNCHED_PROJECTILE.equals(missionWeapon.delivery().typeId())
                || RVP_FireSupportDeliveryTypes.GROUND_LAUNCHED_PROJECTILE.equals(missionWeapon.delivery().typeId()));
        if (gpsDelivery) {
            int x = Mth.floor(impact.x());
            int z = Mth.floor(impact.z());
            int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            designatedTarget = new Vec3(impact.x(), groundY, impact.z());
        }
        // 保留任务冻结的入场方向和区块预算，并传递本次投送的实际挂架状态。
        return new RVP_FireSupportDeliveryContext(level, owner, missionWeapon.weaponData(), impact,
                mission.targetX, mission.targetZ, mission.headingDegrees, mission.inboundHeadingDegrees,
                mission.missionId, round.roundIndex(), mission.authoritativeSeed, scheduledTick,
                mission.profile.limits().maxLoadedChunksPerMission(), sourceVehicle, sourcePosition, sourceMotion,
                designatedTarget, inheritVehicleVelocity);
    }

    private static LivingEntity resolveOwner(ServerLevel level, RVP_FireSupportMission mission) {
        ServerPlayer online = level.getServer().getPlayerList().getPlayer(mission.ownerId);
        if (online != null && online.level() == level && online.isAlive()) return online;
        // 发起者离线、死亡或已换维度时，由投送世界的 Forge 假玩家保留伤害归属。
        return FakePlayerFactory.get(level, new GameProfile(mission.ownerId, mission.ownerName));
    }
}
