package org.ywzj.rvp.server.warn;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CMissileTrackAlert;
import org.ywzj.rvp.network.S2CRvpWarn;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ServerVehicleWarn;
import org.ywzj.vehicle.vehicle.pojo.WarnType;

/** 服务端按弹体的实体年龄和本刻追踪状态向目标侧玩家发包。 */
public final class RVP_MissileWarnService {
    private RVP_MissileWarnService() {}

    /** 共用制导后的实体和干扰状态。真实目标保留原有 RWR 与跟踪提示各自的刷新周期。 */
    public static void tickWarnings(RVP_MissileEntity missile, RVP_EnumGuidanceType type, boolean countermeasurePhase) {
        // 已经转锁诱饵、关闭导引头或进入干扰滑行时，不用残留的实体引用续报。
        boolean interrupted = missile.dircmJammed || missile.hasSmokeBreakLock() || missile.isJammedByDecoy()
                || type == RVP_EnumGuidanceType.ARH && missile.ecmActiveNoReacquire;
        Entity target = missile.getTargetEntity();
        if (type == RVP_EnumGuidanceType.ARH && !interrupted) {
            tickRwr(missile, target, countermeasurePhase || missile.isActiveRadarOn());
        }
        tickTracking(missile, type, target, missile.isAutonomousSeekerOn() && missile.hasAutonomousSeekerCatch(), interrupted);
    }

    /** ARH 在偶数实体刻广播本体 RWR，并通过 RVP 频道给目标载具的玩家乘客补发。 */
    public static void tickRwr(Entity missile, @Nullable Entity target, boolean warningActive) {
        if (missile.level().isClientSide() || !warningActive || missile.tickCount % 2 != 0
                || target == null || !target.isAlive()) return;

        // 本体广播走目标的跟踪列表；乘客另收一份可越过本体俯仰角显示限制的 RVP 包。
        Channel.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> target),
                new ServerVehicleWarn(missile.getId(), target.getId(), WarnType.MISSILE_LAUNCH, "MSL"));
        if (target instanceof AbstractVehicle vehicle) {
            for (Entity passenger : vehicle.getPassengers()) {
                if (passenger instanceof ServerPlayer player) {
                    RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                            new S2CRvpWarn(missile.getId(), target.getId(), WarnType.MISSILE_LAUNCH, "MSL"));
                }
            }
        }
    }

    /** 四刻一次，只有当前存活目标的跟踪玩家接收 RVP 追踪提示。 */
    public static void tickTracking(Entity missile, RVP_EnumGuidanceType type, @Nullable Entity target,
                                    boolean autonomousTracking, boolean interrupted) {
        if (missile.level().isClientSide() || missile.tickCount % 4 != 0 || target == null
                || !target.isAlive() || missile.level().players().isEmpty()) return;

        // 用本刻的生效制导类型选择告警；ARM 预选和被动跟踪始终返回 0。
        byte code = trackingAlertType(type, autonomousTracking, interrupted);
        if (code != 0) {
            RVP_Network.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> target),
                    new S2CMissileTrackAlert(missile.getId(), target.getId(), code));
        }
    }

    /** 解析游戏内跟踪告警类型码，0 表示该制导阶段静默。 */
    static byte trackingAlertType(RVP_EnumGuidanceType type, boolean autonomousTracking, boolean interrupted) {
        if (interrupted) return 0;
        return switch (type) {
            case ARH -> autonomousTracking ? S2CMissileTrackAlert.TYPE_ARH : 0;
            case AIR -> autonomousTracking ? S2CMissileTrackAlert.TYPE_AIR : 0;
            case IR -> S2CMissileTrackAlert.TYPE_IR;
            case HITL_TV -> S2CMissileTrackAlert.TYPE_HITL_TV;
            case ARM -> 0;
            default -> 0;
        };
    }
}
