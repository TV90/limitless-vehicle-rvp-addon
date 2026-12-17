package org.ywzj.rvp.ornament;

import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 烟花饰品战果事件：监听生物/玩家死亡，按车载武器或载具撞击归因触发烟花。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_OrnamentFireworkEvents {

    private RVP_OrnamentFireworkEvents() {}

    /** 生物/玩家死亡：只有伤害源归属于某台载具（车载弹药/爆炸或载具撞击）时才触发该车载烟花。 */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        AbstractVehicle attacker = RVP_OrnamentFireworkManager.resolveAttackerVehicle(event.getSource());
        if (attacker == null || !attacker.isAlive() || attacker.isDestroyed() || attacker.isRemoved()) {
            return;
        }
        // 调用烟花管理器：冷却与饰品检查在管理器内统一处理。
        RVP_OrnamentFireworkManager.trigger(attacker);
    }
}
