package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.server.warn.RVP_LaserWarnService;
import org.ywzj.rvp.sight.RVP_ScopeOrigin;
import org.ywzj.rvp.vehicle.RVP_FcsState;
import org.ywzj.rvp.weapon.laser.RVP_LaserRangefinder;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** 可见载具的测距告警，服务端重新验证操作席、视线和首个命中。 */
public record C2SLaserRangefinder(int targetId, Vec3 direction, int viewDistance) {
    private static final Map<ServerPlayer, Integer> LAST_REQUEST_TICK = new WeakHashMap<>();
    private static final double MIN_AIM_DOT = Math.cos(Math.toRadians(45));

    public static void encode(C2SLaserRangefinder msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.targetId());
        buf.writeFloat((float) msg.direction().x);
        buf.writeFloat((float) msg.direction().y);
        buf.writeFloat((float) msg.direction().z);
        buf.writeVarInt(msg.viewDistance());
    }

    public static C2SLaserRangefinder decode(FriendlyByteBuf buf) {
        return new C2SLaserRangefinder(buf.readVarInt(),
                new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()), buf.readVarInt());
    }

    public static void handle(C2SLaserRangefinder msg, Supplier<NetworkEvent.Context> context) {
        NetworkEvent.Context ctx = context.get();
        ServerPlayer player = ctx.getSender();
        ctx.setPacketHandled(true);
        double lengthSquared = msg.direction().lengthSqr();
        if (player == null || !player.isAlive() || player.isSpectator() || !Double.isFinite(lengthSquared)
                || Math.abs(lengthSquared - 1.0) > 0.01 || msg.viewDistance() <= 0
                || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                || !(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit station)
                || !station.rotByAim || station.getOpticalSightType() == WeaponUnitData.OpticalSightType.NONE
                || RVP_LaserRangefinder.isCoincidence(station)
                || RVP_LaserRangefinder.selectedWeapon(station) == null || RVP_FcsState.isDestroyed(station)) {
            return;
        }
        Vec3 direction = msg.direction().normalize();
        Vec3 bore = station.worldVec(station.getXRot() + station.xBarrelSelfRot,
                station.getYRot() + station.yBarrelSelfRot);
        Vec3 ordered = station.worldVec(station.getXAimRot() + station.xBarrelSelfRot,
                station.getYAimRot() + station.yBarrelSelfRot);
        if (bore.dot(direction) < MIN_AIM_DOT && ordered.dot(direction) < MIN_AIM_DOT) {
            return;
        }
        Integer recent = LAST_REQUEST_TICK.get(player);
        if (recent != null && player.tickCount - recent < 2) {
            return;
        }
        LAST_REQUEST_TICK.put(player, player.tickCount);
        int chunks = Math.min(msg.viewDistance(), player.server.getPlayerList().getViewDistance());
        var hit = RVP_LaserRangefinder.measure(player.level(), vehicle, player,
                RVP_ScopeOrigin.position(station, 1), direction, chunks * 16.0);
        if (hit != null && hit.targetVehicle() != null && hit.targetVehicle().getId() == msg.targetId()) {
            RVP_LaserWarnService.warnLaserHit(vehicle, hit.targetVehicle());
        }
    }
}
