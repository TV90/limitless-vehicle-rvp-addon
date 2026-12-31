package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/**
 * [RVP] 第三人称/座舱炮管瞄准取点：只让 MC 方块阻挡相机瞄准射线，忽略载具、玩家与生物。
 *
 * <p>对齐本体 {@code LocalVehiclePlayer.freeAimPos()} 的起点、上仰角与距离，仅去掉
 * {@code VectorUtil.hitPosition} 中的实体命中部分：射线穿过载具后落到后方最近的碰撞方块
 * （缺块时补查地形，落空沿用原视距末端），避免近处载具表面成为瞄准点导致炮管上抬。</p>
 */
public final class RVP_ThirdPersonAim {
    private RVP_ThirdPersonAim() {}

    /** 第三人称/座舱炮管取点：相机当前位置 + 本体同款上仰角，只做方块碰撞裁剪。 */
    public static Vec3 blockOnlyFreeAimPoint(LocalVehiclePlayer local) {
        Minecraft minecraft = Minecraft.getInstance();
        // 调用本体公开的相机射线方向：与 freeAimPos() 相同，在相机视线基础上上仰 CAMERA_UPWARD_ANGLE。
        Vec3 direction = local.cameraDirection(LocalVehiclePlayer.CAMERA_UPWARD_ANGLE);
        // 调用本体公开的渲染视距，保持射线长度与 freeAimPos() 一致。
        Vec3 start = minecraft.gameRenderer.getMainCamera().getPosition();
        Vec3 end = start.add(direction.scale(LocalVehiclePlayer.renderDistance()));
        Player player = local.getPlayer();
        if (minecraft.level == null || player == null) {
            return end;
        }
        // 调用原版方块裁剪，方块语义与 VectorUtil.hitPosition 的 ClipContext 完全一致；不做实体命中查询。
        BlockHitResult blockHit = minecraft.level.clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        boolean miss = blockHit.getType() == HitResult.Type.MISS;
        if (RVP_WorldMotion.active()) {
            // 仅将缺块查询延至远景；原有炮管取点仍忽略实体，天空仍回退到原视距。
            Vec3 limit = miss ? start.add(direction.scale(RVP_WorldMotion.RANGE)) : blockHit.getLocation();
            Vec3 terrain = RVP_WorldMotion.terrainHit(start, limit);
            if (terrain != null && (miss || start.distanceToSqr(terrain) < start.distanceToSqr(limit))) return terrain;
        }
        return miss ? end : blockHit.getLocation();
    }
}
