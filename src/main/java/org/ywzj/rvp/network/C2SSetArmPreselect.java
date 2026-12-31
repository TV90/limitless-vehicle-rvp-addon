package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.weapon.RVP_ArmIff;
import org.ywzj.rvp.weapon.AntiRadiationSeekerHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.function.Supplier;

public class C2SSetArmPreselect {

    public int targetVehicleId;
    public int targetRadarIndex;
    public boolean hasTargetPos;
    public double targetPosX;
    public double targetPosY;
    public double targetPosZ;

    public static C2SSetArmPreselect clear() {
        C2SSetArmPreselect msg = new C2SSetArmPreselect();
        msg.targetVehicleId = -1;
        msg.targetRadarIndex = -1;
        msg.hasTargetPos = false;
        return msg;
    }

    public static C2SSetArmPreselect set(int vehicleId, int radarIndex, Vec3 pos) {
        C2SSetArmPreselect msg = new C2SSetArmPreselect();
        msg.targetVehicleId = vehicleId;
        msg.targetRadarIndex = radarIndex;
        msg.hasTargetPos = true;
        msg.targetPosX = pos.x;
        msg.targetPosY = pos.y;
        msg.targetPosZ = pos.z;
        return msg;
    }

    public static void encode(C2SSetArmPreselect msg, FriendlyByteBuf buf) {
        buf.writeInt(msg.targetVehicleId);
        buf.writeInt(msg.targetRadarIndex);
        buf.writeBoolean(msg.hasTargetPos);
        if (msg.hasTargetPos) {
            buf.writeDouble(msg.targetPosX);
            buf.writeDouble(msg.targetPosY);
            buf.writeDouble(msg.targetPosZ);
        }
    }

    public static C2SSetArmPreselect decode(FriendlyByteBuf buf) {
        C2SSetArmPreselect msg = new C2SSetArmPreselect();
        msg.targetVehicleId = buf.readInt();
        msg.targetRadarIndex = buf.readInt();
        msg.hasTargetPos = buf.readBoolean();
        if (msg.hasTargetPos) {
            msg.targetPosX = buf.readDouble();
            msg.targetPosY = buf.readDouble();
            msg.targetPosZ = buf.readDouble();
        }
        return msg;
    }

    public static void handle(C2SSetArmPreselect msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) {
                return;
            }
            if (!(player.getVehicle() instanceof AbstractVehicle vehicle)) {
                return;
            }
            for (PartUnit<?> unit : vehicle.getPartUnits()) {
                if (!(unit instanceof WeaponUnit weaponUnit)) {
                    continue;
                }
                if (weaponUnit.getOwner() != player) {
                    continue;
                }
                WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
                if (root != null) {
                    // 在服务端核对辐射源身份和遮挡，客户端远端区块可能未加载。
                    Vec3 pos = msg.hasTargetPos ? new Vec3(msg.targetPosX, msg.targetPosY, msg.targetPosZ) : null;
                    if (msg.targetVehicleId >= 0) {
                        Entity targetEntity = player.level().getEntity(msg.targetVehicleId);
                        if (!(targetEntity instanceof AbstractVehicle targetVehicle)
                                || !RVP_ArmIff.allowsTarget(player, vehicle, targetVehicle)
                                || AntiRadiationSeekerHelper.isPreselectionBlocked(root, targetVehicle, msg.targetRadarIndex, pos)) {
                            RVP_WeaponLockStateTable.setArmPreselected(root, -1, -1, null);
                            return;
                        }
                    }
                    RVP_WeaponLockStateTable.setArmPreselected(root, msg.targetVehicleId, msg.targetRadarIndex, pos);
                }
                return;
            }
        });
    }
}
