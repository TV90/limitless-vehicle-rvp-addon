package org.ywzj.rvp.mixin;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.config.RVP_WorkshopData;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.VehicleDataManager;
import org.ywzj.vehicle.custom.VehicleWeaponManager;

import java.util.Map;

/**
 * 本体 1.0.0 已把公共资源同步改为 {@code CommonAssetsPayload}（单串上限 1MB，并包含结构动画），
 * 不再需要覆写编解码；这里只在客户端导入完成后，用同一批原始 JSON 刷新 RVP 改装面板快照。
 */
@Mixin(value = CommonAssetsManager.class, remap = false)
public abstract class CommonAssetsManagerSyncMixin {
    private static Map<ResourceLocation, String> rvp$pendingWeapons;

    @Inject(method = "fromNetwork", at = @At("HEAD"), remap = false)
    private static void rvp$clearPending(FriendlyByteBuf buf, CallbackInfo ci) {
        rvp$pendingWeapons = null;
    }

    @Redirect(method = "fromNetwork", remap = false, at = @At(value = "INVOKE",
            target = "Lorg/ywzj/vehicle/custom/VehicleWeaponManager;fromNetwork(Ljava/util/Map;)V"))
    private static void rvp$captureWeapons(Map<ResourceLocation, String> weapons) {
        VehicleWeaponManager.fromNetwork(weapons);
        rvp$pendingWeapons = weapons;
    }

    @Redirect(method = "fromNetwork", remap = false, at = @At(value = "INVOKE",
            target = "Lorg/ywzj/vehicle/custom/VehicleDataManager;fromNetwork(Ljava/util/Map;)V"))
    private static void rvp$syncWorkshopData(Map<ResourceLocation, String> vehicles) {
        VehicleDataManager.fromNetwork(vehicles);
        Map<ResourceLocation, String> weapons = rvp$pendingWeapons;
        rvp$pendingWeapons = null;
        if (weapons != null) {
            RVP_WorkshopData.replace(vehicles, weapons);
        }
    }
}
