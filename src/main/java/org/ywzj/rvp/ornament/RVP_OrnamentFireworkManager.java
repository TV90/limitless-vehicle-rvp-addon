package org.ywzj.rvp.ornament;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2COrnamentFirework;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.vehicle.part.DecorationUnit;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 烟花饰品（{@code rvp:firework}）战果触发：击毁载具 / 击杀生物玩家 / 成功拦截敌方弹药时，
 * 由服务端向追踪客户端广播一次小烟花事件；同一载具 2 秒冷却，一次只发一枚。
 */
public final class RVP_OrnamentFireworkManager {

    /** 主包烟花饰品的 displayId（assets/rvp/display/decoration/firework.json 经本体 DisplayManager("decoration") 注册）。 */
    public static final ResourceLocation FIREWORK_DECORATION_ID = new ResourceLocation("rvp", "firework");

    /** 同一载具两次触发的最小间隔（游戏刻）：40 刻 = 2 秒。 */
    public static final int COOLDOWN_TICKS = 40;

    /** 冷却表超过该大小时顺手清理过期记录，防止长期运行残留。 */
    private static final int COOLDOWN_PRUNE_THRESHOLD = 256;

    /** 载具 UUID → 上次触发游戏刻（服务端权威，不持久化）。 */
    private static final Map<UUID, Long> LAST_TRIGGER_TICK = new HashMap<>();

    private RVP_OrnamentFireworkManager() {}

    /** 判断饰品单元是否是主包烟花饰品。 */
    public static boolean isFireworkDecoration(@Nullable DecorationUnit unit) {
        return unit != null && FIREWORK_DECORATION_ID.equals(unit.getDisplayId());
    }

    /**
     * 从伤害源解析归属载具：只认车载弹药、车载爆炸与载具撞击。
     * 玩家/Gunner 手持物品直接击杀不解析到其所乘载具。
     */
    @Nullable
    public static AbstractVehicle resolveAttackerVehicle(@Nullable DamageSource source) {
        if (source == null) {
            return null;
        }
        AbstractVehicle direct = resolveAttackerEntity(source.getDirectEntity());
        if (direct != null) {
            return direct;
        }
        return resolveAttackerEntity(source.getEntity());
    }

    @Nullable
    private static AbstractVehicle resolveAttackerEntity(@Nullable Entity entity) {
        if (entity instanceof RVP_BaseBullet bullet) {
            // 调用 RVP 弹体发射载具字段：弹体生成时记录 shooterVehicle。
            return bullet.getShooterVehicle();
        }
        if (entity instanceof AmmoEntity ammo) {
            // 调用本体弹药实体发射载具字段（AmmoEntity.vehicle）；RVP_BaseBullet 已在上方先行处理。
            return ammo.vehicle;
        }
        if (entity instanceof AbstractVehicle vehicle) {
            // 车载爆炸直击实体与本体 vehicleCollision 伤害源都直接挂载所属载具。
            return vehicle;
        }
        return null;
    }

    /** 服务端触发入口：载具存活、挂有烟花饰品且冷却已过时，广播一枚小烟花。 */
    public static void trigger(@Nullable AbstractVehicle vehicle) {
        if (vehicle == null) {
            return;
        }
        Level level = vehicle.level();
        if (level.isClientSide() || vehicle.isRemoved() || vehicle.isDestroyed()) {
            return;
        }
        String unitId = findFireworkUnitId(vehicle);
        if (unitId == null) {
            return;
        }
        long now = level.getGameTime();
        UUID uuid = vehicle.getUUID();
        Long last = LAST_TRIGGER_TICK.get(uuid);
        if (last != null && now - last < COOLDOWN_TICKS) {
            return;
        }
        LAST_TRIGGER_TICK.put(uuid, now);
        if (LAST_TRIGGER_TICK.size() > COOLDOWN_PRUNE_THRESHOLD) {
            LAST_TRIGGER_TICK.entrySet().removeIf(entry -> now - entry.getValue() >= COOLDOWN_TICKS * 2L);
        }
        // 调用 RVP 网络通道广播给追踪该载具的客户端；客户端按当前显示模型骨位计算烟花位置。
        RVP_Network.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY.with(() -> vehicle),
                new S2COrnamentFirework(vehicle.getId(), unitId));
    }

   /** 取该车第一枚烟花饰品的单元键（按单元 ID 字典序，保证多枚时选择稳定）。 */
    @Nullable
    public static String findFireworkUnitId(AbstractVehicle vehicle) {
        String best = null;
        for (Map.Entry<String, DecorationUnit> entry : vehicle.getDecorationUnits().entrySet()) {
            if (isFireworkDecoration(entry.getValue())
                    && (best == null || entry.getKey().compareTo(best) < 0)) {
                best = entry.getKey();
            }
        }
        return best;
    }
}
