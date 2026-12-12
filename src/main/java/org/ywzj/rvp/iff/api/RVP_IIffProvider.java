package org.ywzj.rvp.iff.api;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 可选对局模组启动时注册。提供器不持有任何世界、房间或玩家实例。 */
@FunctionalInterface
public interface RVP_IIffProvider {
    /** 仅无活动对局时返回 null。 */
    @Nullable RVP_IffMatch findMatch(ServerLevel level);

    /** 使用原始事件执行对局的伤害策略，通知接收者 shooter 单独传入。 */
    default boolean blocksModuleDamage(AbstractVehicle vehicle, @Nullable DamageSource source,
                                       @Nullable Entity direct, @Nullable Entity shooter) {
        return false;
    }
}
