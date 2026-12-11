package org.ywzj.rvp.event;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_Config;
import org.ywzj.vehicle.api.event.VehicleCollectCollisionEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.util.HashMap;
import java.util.Map;

/** 在本体碰撞结算前立即碾碎白名单中的接触方块。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_VehicleBlockCrushHandler {
    private RVP_VehicleBlockCrushHandler() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onVehicleCollectCollision(VehicleCollectCollisionEvent event) {
        AbstractVehicle vehicle = event.getVehicle();
        if (!(vehicle.level() instanceof ServerLevel level) || !vehicle.collision || vehicle.noPhysics
                || !(vehicle instanceof TrackedVehicle || vehicle instanceof WheeledVehicle)
                || vehicle.isDestroyed() || event.getTouchPoints().isEmpty()) {
            return;
        }

        // 从 RVP 服务端配置读取本次碰撞使用的白名单。
        var whitelist = RVP_Config.getVehicleCrushWhitelist();
        if (whitelist.isEmpty()) {
            return;
        }

        // 本体和 RVP 部件都可能在同一方块生成多个接触点，每个位置只尝试破坏一次。
        Map<BlockPos, Boolean> crushed = new HashMap<>();
        event.getTouchPoints().removeIf(point -> {
            var contact = point.cubePointContext;
            BlockState state = contact.blockState();
            // 本体用 null 表示实体接触点。
            if (state == null || contact.blockPos() == null || !whitelist.matches(state)) {
                return false;
            }

            BlockPos pos = BlockPos.containing(contact.blockPos());
            // 仅在破坏成功后撤销该方块的接触点，阻止本体继续计算该方块的阻力。
            return crushed.computeIfAbsent(pos, key -> level.isLoaded(key)
                    && level.getBlockState(key) == state
                    && !state.isAir() && state.getDestroySpeed(level, key) >= 0
                    && state.canEntityDestroy(level, key, vehicle)
                    && level.destroyBlock(key, false, vehicle));
        });
    }
}
