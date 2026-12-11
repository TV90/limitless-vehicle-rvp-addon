package org.ywzj.rvp.weapon.visual;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.server.visual.RVP_NetworkVisualEventPublisher;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.visual.api.RVP_VisualEffectEvent;

/** 使用公共视觉协议发送一次蘑菇云与折射冲击波事件。 */
public final class RVP_NuclearExplosionVisualService {
    /** 客户端用该 ID 选择 RVP 核爆视觉工厂。 */
    public static final ResourceLocation EFFECT_TYPE = ResourceLocation.fromNamespaceAndPath("rvp", "nuclear_explosion");
    /** 在本体大爆炸的 1024 格可见范围内发送一次视觉事件。 */
    private static final double BROADCAST_DISTANCE = 1024.0D;
    /** 使用 RVP 已注册的同维度客户端视觉消息。 */
    private static final RVP_NetworkVisualEventPublisher PUBLISHER = new RVP_NetworkVisualEventPublisher();
    /** 视觉发送失败时记录错误，允许同一次爆炸继续结算。 */
    private static final Logger LOGGER = LogUtils.getLogger();

    private RVP_NuclearExplosionVisualService() {}

    /** 按最终杀伤半径发布，只在发送成功时替换普通爆炸视觉。 */
    public static boolean spawn(ServerLevel level, Vec3 position, float radius,
                                RVP_EnumWeaponKind weaponKind, @Nullable String explosionSound) {
        if (!Float.isFinite(radius) || radius <= 0.0F) {
            return false;
        }
        try {
            // 复用普通爆音载荷，保留武器类型及已配置的爆音 ID。
            String soundData = RVP_DefaultExplosionEventData.encode(weaponKind, explosionSound);
            var event = new RVP_VisualEffectEvent(EFFECT_TYPE, EFFECT_TYPE, soundData,
                    level.dimension(), position, radius, 1.0F, 1.0F, -1, BROADCAST_DISTANCE,
                    level.random.nextLong(), level.getGameTime(), true, false, true, false, null);
            // 调用公共发布器向同维度、广播范围内的客户端发送纯视觉消息。
            PUBLISHER.publish(level, event);
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("RVP 核爆视觉发送失败，将使用默认爆炸视觉", exception);
            return false;
        }
    }
}
