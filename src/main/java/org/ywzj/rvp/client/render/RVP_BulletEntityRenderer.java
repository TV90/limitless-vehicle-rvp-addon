package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer;

/**
 * {@link org.ywzj.vehicle.client.render.entity.weapon.BulletEntityRenderer} for {@link RVP_BulletEntity}.
 */
public class RVP_BulletEntityRenderer extends EntityRenderer<RVP_BulletEntity> {

    public RVP_BulletEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void render(RVP_BulletEntity bullet, float entityYaw, float partialTicks, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight) {
        if (bullet.isParticleProjectileVisual()) {
            return;
        }
        var local = org.ywzj.vehicle.vehicle.LocalVehiclePlayer.instance;
        // 偏置机炮的炮口可处于瞄具后方。射手开镜时直接看真实弹道，旁观者仍看炮口出弹和合流。
        boolean ownSight = local != null && local.viewType == org.ywzj.vehicle.vehicle.LocalVehiclePlayer.ViewType.SCOPE
                && local.vehicle != null && local.vehicle == bullet.getShooterVehicle()
                && bullet.getOwner() == local.getPlayer();
        Vec3 visualOffset = bullet.getClientRenderCorrection(partialTicks);
        if (!ownSight) {
            visualOffset = visualOffset.add(RVP_SightFireDisguiseRender.renderOffset(bullet, partialTicks));
        }
        poseStack.translate(visualOffset.x, visualOffset.y, visualOffset.z);
        // 调用本项目通用 Bullet 绘制逻辑：非粒子模式继续绘制既有曳光弹体。
        VehicleProjectileRenderLogic.renderBullet(bullet, partialTicks, poseStack, bufferSource, packedLight);
    }

    @Override
    protected int getBlockLightLevel(@NotNull RVP_BulletEntity entity, @NotNull BlockPos blockPos) {
        return 15;
    }

    @Override
    public boolean shouldRender(RVP_BulletEntity bullet, Frustum camera, double camX, double camY, double camZ) {
        // 调用本帧交接名单，真实子弹超过本玩家视距后由远距批次绘制，粒子逻辑仍照常更新。
        return !RVP_RemoteAmmoVisualRenderer.ownsLoadedEntity(bullet);
    }

    @Override
    public ResourceLocation getTextureLocation(@NotNull RVP_BulletEntity entity) {
        return null;
    }
}
