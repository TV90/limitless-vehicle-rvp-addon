package org.ywzj.rvp.sight;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 武器站俯角上限动态控制，单点写回 {@code x_rot_max}。
 *
 * <p><b>本体坐标约定：{@code xRot} 负值 = 仰角（炮管向上），正值 = 俯角（炮管向下）；
 * {@code x_rot_min} 是仰角上限，{@code x_rot_max} 是俯角上限。</b>本类只动俯角上限，
 * 不碰仰角。</p>
 *
 * <ul>
 *   <li>摄像机射弹俯角补偿：观瞄（SCOPE）期间把本站 {@code x_rot_max} 增加配置角度
 *       （正数 = 额外下压）；</li>
 *   <li>按武器站局部方向限制俯角，默认仍为车尾最低水平。
 *       偏置安装的武器站可单独指定扇区中心与最低仰角。</li>
 * </ul>
 *
 * <p>两个效果共用同一张原始 {@code x_rot_max} 基准表，避免互相把对方改过的值当基准；
 * 每 tick 从基准重算而非累乘。服务端在 LevelTick START 扫描已加载载具（先于 tickParts），
 * 客户端在 ClientTickEvent START 做同样的事，保证鼠标输入门限、AI 瞄准与远端渲染一致。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_DynamicPitchLimits {

    private static final Map<WeaponUnit, Float> SERVER_BASE_MAX = new WeakHashMap<>();
    private static final Set<WeaponUnit> SERVER_APPLIED =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<WeaponUnit, Float> CLIENT_BASE_MAX = new WeakHashMap<>();
    private static final Set<WeaponUnit> CLIENT_APPLIED =
            Collections.newSetFromMap(new WeakHashMap<>());

    private RVP_DynamicPitchLimits() {
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !(event.level instanceof ServerLevel level)) {
            return;
        }
        Set<WeaponUnit> active = applyVehicles(level.getEntities().getAll(), scopedUnits(level), false);
        restoreAllExcept(active, false);
    }

    /** 客户端入口：本地观瞄站 + 所有已加载载具的车尾限位。 */
    public static void tickClient(Iterable<Entity> entities, WeaponUnit scopedUnit) {
        Set<WeaponUnit> scoped = scopedUnit == null ? Set.of() : Set.of(scopedUnit);
        Set<WeaponUnit> active = applyVehicles(entities, scoped, true);
        restoreAllExcept(active, true);
    }

    private static Set<WeaponUnit> applyVehicles(Iterable<Entity> entities, Set<WeaponUnit> scoped,
                                                 boolean clientSide) {
        Set<WeaponUnit> active = new HashSet<>();
        if (entities == null) {
            return active;
        }
        for (Entity entity : entities) {
            if (!(entity instanceof AbstractVehicle vehicle)) {
                continue;
            }
            for (PartUnit<?> part : vehicle.getPartUnits()) {
                if (!(part instanceof WeaponUnit unit)) {
                    continue;
                }
                boolean camera = scoped.contains(unit);
                RVP_RearDepressionBlockConfig rear = rearConfig(unit);
                if (!camera && rear == null) {
                    continue;
                }
                apply(unit, camera, rear, clientSide);
                active.add(unit);
            }
        }
        return active;
    }

    private static void apply(WeaponUnit unit, boolean cameraActive,
                              RVP_RearDepressionBlockConfig rear, boolean clientSide) {
        // 数值上限 = 俯角上限；baseMax 是 JSON 原值（M1 系列 +10 = 俯 10°）
        float baseMax = maxBases(clientSide).computeIfAbsent(unit, WeaponUnit::getXRotMax);
        // 摄像机补偿正数 = 额外下压 = 放大俯角上限
        float limit = baseMax + cameraCompensation(unit, cameraActive);
        if (rear != null) {
            // 按当前站局部偏航解算，抬升要求不得越过本站最高仰角。
            limit = Math.max(unit.getXRotMin(), rear.pitchLimit(unit.getYRot(), baseMax, limit));
        }
        unit.setXRotMax(limit);
        if (clientSide && cameraActive) {
            // 观瞄时意图角跟随新俯角上限，避免镜头已被限位抬起、瞄准角却还停在下方，
            // 导致鼠标俯仰变钝；只改本地客户端，服务端由上行 xAimRot 跟随，避免伪造观瞄包
            unit.setXAimRot(Mth.clamp(unit.getXAimRot(),
                    unit.getXRotMin() - unit.xSelfRot, limit - unit.xSelfRot));
        }
    }

    /**
     * 正最低仰角的非稳定站，在父类转向后、结构刷新和开火前按实际新偏航复查。
     * 若抬炮跟不上转向，沿过渡带限速进入。只收短本刻实际行程，保留目标偏航。
     */
    public static void afterTraverse(WeaponUnit unit) {
        // 读取本站配置，旧式车尾 0° 限位保持原行为。
        RVP_RearDepressionBlockConfig sector = rearConfig(unit);
        if (sector == null || sector.minElevationDeg() <= 0.0f) return;
        // 复用原始机械限位，防止上刻的负角被当作本刻的基准。
        boolean client = unit.getVehicle().level().isClientSide();
        float baseMax = maxBases(client).computeIfAbsent(unit, WeaponUnit::getXRotMax);
        float yaw = unit.getYRot();
        float limit = Math.max(unit.getXRotMin(), sector.pitchLimit(yaw, baseMax, baseMax));
        float pitch = unit.getXRot() + unit.xSelfRot;
        if (pitch > limit) {
            float previous = unit.xRotO + unit.xSelfRot;
            float fastest = previous - Math.max(0.0f, unit.getXRotSpeed());
            // 读档或外部强制放入禁区时，只纠正俯仰，避免把炮塔推到其他方向。
            if (fastest > limit && previous <= sector.pitchLimit(unit.yRotO, baseMax, baseMax) + 0.001f) {
                // 本体已将 yRotO 对齐到同一圈。二分当前一步内可达的最远安全方位。
                float start = unit.yRotO;
                float end = yaw;
                for (int i = 0; i < 16; ++i) {
                    float mid = (start + end) * 0.5f;
                    if (sector.pitchLimit(mid, baseMax, baseMax) >= fastest) start = mid;
                    else end = mid;
                }
                // 写回本刻机械角，随后由本体统一刷新炮口、相机和碰撞体。
                unit.setYRot(Mth.wrapDegrees(start));
                limit = Math.max(unit.getXRotMin(), sector.pitchLimit(start, baseMax, baseMax));
                pitch = fastest;
            }
            unit.setXRot(Math.min(pitch, limit) - unit.xSelfRot);
        }
        unit.setXRotMax(limit);
    }

    private static float cameraCompensation(WeaponUnit unit, boolean cameraActive) {
        if (!cameraActive) {
            return 0.0f;
        }
        RVP_SightFireDisguiseConfig config = sightConfig(unit);
        return config == null ? 0.0f : config.cameraDepressionCompensationDeg();
    }

    /** 恢复所有不在 active 内的站，覆盖载具卸载、配置移除与退出观瞄。 */
    private static void restoreAllExcept(Set<WeaponUnit> active, boolean clientSide) {
        Set<WeaponUnit> applied = appliedSet(clientSide);
        Map<WeaponUnit, Float> bases = maxBases(clientSide);
        applied.removeIf(unit -> {
            if (active.contains(unit)) {
                return false;
            }
            unit.setXRotMax(bases.getOrDefault(unit, unit.getXRotMax()));
            bases.remove(unit);
            return true;
        });
        applied.addAll(active);
    }

    private static Set<WeaponUnit> scopedUnits(ServerLevel level) {
        Set<WeaponUnit> units = new HashSet<>();
        long gameTime = level.getGameTime();
        for (ServerPlayer player : level.players()) {
            RVP_ScopeViewStateTable.ScopeState state = RVP_ScopeViewStateTable.get(player, gameTime);
            if (state == null) {
                continue;
            }
            Entity entity = level.getEntity(state.vehicleId());
            if (!(entity instanceof AbstractVehicle vehicle)) {
                continue;
            }
            int index = state.partUnitIndex();
            if (index < 0 || index >= vehicle.getPartUnits().size()) {
                continue;
            }
            if (vehicle.getPartUnits().get(index) instanceof WeaponUnit unit) {
                units.add(unit);
            }
        }
        return units;
    }

    private static RVP_RearDepressionBlockConfig rearConfig(WeaponUnit unit) {
        return unit.getData() instanceof WeaponUnitDataExt ext
                ? ext.ywzj_rvp$getRearDepressionBlock()
                : null;
    }

    private static RVP_SightFireDisguiseConfig sightConfig(WeaponUnit unit) {
        return unit.getData() instanceof WeaponUnitDataExt ext
                ? ext.ywzj_rvp$getSightFireDisguise()
                : null;
    }

    private static Map<WeaponUnit, Float> maxBases(boolean clientSide) {
        return clientSide ? CLIENT_BASE_MAX : SERVER_BASE_MAX;
    }

    private static Set<WeaponUnit> appliedSet(boolean clientSide) {
        return clientSide ? CLIENT_APPLIED : SERVER_APPLIED;
    }
}
