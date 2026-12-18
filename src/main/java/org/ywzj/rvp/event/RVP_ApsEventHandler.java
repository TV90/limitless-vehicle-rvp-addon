package org.ywzj.rvp.event;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.util.RVP_ServerVehicleIndex;
import org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/**
 * APS（主动防护系统）运行时驱动（替代被删 {@code AbstractVehicleApsMixin} 的 tick 注入）：
 * <ul>
 *   <li>载具加入世界 → 从 {@link org.ywzj.rvp.vehicle.RVP_ApsStateSavedData} 恢复状态；</li>
 *   <li>每 tick（服务端）→ 对所有载具推进 {@link RVP_ApsRuntimeManager#tick}（扫描/拦截/装填/HUD 同步）；</li>
 *   <li>载具离开世界 → 状态写回独立存档并清理内存。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class RVP_ApsEventHandler {

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof AbstractVehicle vehicle)) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }
        RVP_ApsRuntimeManager.onVehicleJoin(vehicle, serverLevel);
    }

    @SubscribeEvent
    public static void onEntityLeaveWorld(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof AbstractVehicle vehicle)) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }
        RVP_ApsRuntimeManager.onVehicleLeave(vehicle, serverLevel);
    }

    /** 玩家开始追踪载具时补发该车 APS 总开关，保证关闭态对反辐射 HUD 立即生效。 */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof AbstractVehicle vehicle
                && event.getEntity() instanceof ServerPlayer player) {
            RVP_ApsRuntimeManager.sendPowerSync(vehicle, player);
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            // 拦截会移除弹体或生成子弹药，使用当前维度的载具快照，避免遍历中修改世界实体表。
            for (AbstractVehicle vehicle : RVP_ServerVehicleIndex.getVehicles(level)) {
                // 只推进仍在本世界登记的原载具，跳过本刻已离场或被替换的条目。
                if (level.getEntity(vehicle.getId()) == vehicle) {
                    RVP_ApsRuntimeManager.tick(vehicle);
                }
            }
        }
    }
}
