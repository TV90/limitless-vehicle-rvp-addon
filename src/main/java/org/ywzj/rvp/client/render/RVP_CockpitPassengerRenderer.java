package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.resource.RVP_DisplayTransparentModeManager;
import org.ywzj.rvp.client.resource.vehicle.RVP_DisplayBackendUtil;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

public final class RVP_CockpitPassengerRenderer {

    // RenderPlayerEvent.Pre 和 RenderLivingEvent.Pre 也会收到座舱主动发起的绘制。
    // 仅在渲染线程的这一次调用内放行，保留普通实体遍历的去重和载具的隐藏配置。
    private static boolean renderingLocalPassenger;

    private RVP_CockpitPassengerRenderer() {}

    public static boolean shouldCustomRenderLocalPassenger(AbstractVehicle vehicle) {
        if (renderingLocalPassenger || vehicle == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.getVehicle() != vehicle) {
            return false;
        }
        // 载具的第三人称镜头会覆盖 Camera.isDetached()，此时原版选项仍可能是第一人称。
        if (!mc.gameRenderer.getMainCamera().isDetached()) {
            return false;
        }
        return ClientAssetsManager.INSTANCE.getVehicleDisplay(vehicle.getDisplayId())
                .map(display -> display.getModel())
                .filter(RVP_DisplayBackendUtil::isRvpBackend)
                .map(RVP_DisplayTransparentModeManager.INSTANCE::hasCockpitDepthFix)
                .orElse(false);
    }

    public static void renderLocalPassengerBeforeCockpit(VehicleBedrockModel model,
                                                         PoseStack poseStack,
                                                         MultiBufferSource source,
                                                         int packedLight) {
        if (renderingLocalPassenger || !RVP_DisplayTransparentModeManager.INSTANCE.hasCockpitDepthFix(model)) {
            return;
        }
        RVP_CockpitPassengerRenderContext.Context context = RVP_CockpitPassengerRenderContext.current();
        if (context == null) {
            return;
        }
        AbstractVehicle vehicle = context.vehicle();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (!shouldCustomRenderLocalPassenger(vehicle)) {
            return;
        }

        EntityRenderer<? super LocalPlayer> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
        if (renderer == null) {
            return;
        }

        float partialTick = context.partialTick();
        Vec3 vehiclePos = new Vec3(
                Mth.lerp(partialTick, vehicle.xo, vehicle.getX()),
                Mth.lerp(partialTick, vehicle.yo, vehicle.getY()),
                Mth.lerp(partialTick, vehicle.zo, vehicle.getZ())
        );
        Vec3 playerPos = new Vec3(
                Mth.lerp(partialTick, player.xo, player.getX()),
                Mth.lerp(partialTick, player.yo, player.getY()),
                Mth.lerp(partialTick, player.zo, player.getZ())
        );

        Vec3 root = vehicle.centerOffset;
        Vec3 playerOffset = playerPos.subtract(vehiclePos);
        float playerYaw = Mth.rotLerp(partialTick, player.yRotO, player.getYRot());

        poseStack.pushPose();
        try {
            // 撤销 VehicleRender.applyVehicleRotation。乘员渲染器会自行旋转载具上的玩家。
            poseStack.rotateAround(vehicle.rotYXZ(partialTick).invert(), (float) root.x, (float) root.y, (float) root.z);
            poseStack.translate(playerOffset.x, playerOffset.y, playerOffset.z);
            renderingLocalPassenger = true;
            renderer.render(player, playerYaw, partialTick, poseStack, source, packedLight);
        } finally {
            renderingLocalPassenger = false;
            poseStack.popPose();
        }
    }
}
