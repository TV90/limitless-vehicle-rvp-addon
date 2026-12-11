package org.ywzj.rvp.compat;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/** 在 BFMC 对局内读取核心模组的真实房间和队伍。其余世界仍由 RVP 的通用阵营规则处理。 */
public final class RVP_BfmcIff {
    /** 可选兼容不可用时的日志入口。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 只报告一次反射调用失败，避免按雷达同步频率刷日志。 */
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private RVP_BfmcIff() {}

    /** 按实际对局构造友机判定，非 BFMC 对局时交回调用方处理。 */
    public static @Nullable Predicate<Entity> forViewer(ServerPlayer viewer) {
        if (!ModList.get().isLoaded("bfmc") || ApiHolder.API == null) {
            return null;
        }
        Api api = ApiHolder.API;
        Level level = viewer.level();
        // 调用 BFMC 的对局和队伍接口，避免使用跨房间可重复的队名比较。
        String match = read(api.activeMatch(), level);
        String side = read(api.teamId(), viewer);
        if (match.isEmpty() || side.isEmpty() || !match.equals(read(api.matchId(), viewer))) {
            return null;
        }
        return target -> {
            if (target.level() != level) {
                return false;
            }
            String targetSide = teamOf(api, match, target);
            if (targetSide.isEmpty() && target instanceof AbstractVehicle vehicle) {
                targetSide = RVP_DeployableUavService.getLinkedParent(vehicle)
                        .map(parent -> teamOf(api, match, parent)).orElse("");
            }
            return side.equals(targetSide);
        };
    }

    private static String teamOf(Api api, String match, Entity target) {
        if (target instanceof ServerPlayer player) {
            return match.equals(read(api.matchId(), player)) ? read(api.teamId(), player) : "";
        }
        String side = read(api.botTeam(), target);
        if (!side.isEmpty() || !(target instanceof AbstractVehicle vehicle)) {
            return side;
        }
        side = read(api.vehicleTeam(), vehicle);
        if (!side.isEmpty()) {
            return side;
        }
        for (Entity passenger : vehicle.getIndirectPassengers()) {
            if (passenger instanceof ServerPlayer player && match.equals(read(api.matchId(), player))) {
                side = read(api.teamId(), player);
                if (!side.isEmpty()) return side;
            }
        }
        return "";
    }

    private static String read(Method method, Object argument) {
        try {
            return method.invoke(null, argument) instanceof String value ? value : "";
        } catch (ReflectiveOperationException | LinkageError exception) {
            if (WARNED.compareAndSet(false, true)) {
                LOGGER.warn("无法读取 BFMC 对局敌我关系", exception);
            }
            return "";
        }
    }

    /** BFMC 公开的服务端查询入口。 */
    private record Api(Method activeMatch, Method matchId, Method teamId, Method botTeam, Method vehicleTeam) {}

    private static final class ApiHolder {
        /** 仅在安装 BFMC 后解析一次 API。 */
        private static final @Nullable Api API = findApi();

        private static @Nullable Api findApi() {
            try {
                ClassLoader loader = RVP_BfmcIff.class.getClassLoader();
                Class<?> game = Class.forName("top.tv90.bfmc.game.GameService", false, loader);
                Class<?> bots = Class.forName("top.tv90.bfmc.game.BotBattles", false, loader);
                Class<?> supply = Class.forName("top.tv90.bfmc.rules.VehicleSupply", false, loader);
                return new Api(game.getMethod("activeMatch", Level.class), game.getMethod("matchId", ServerPlayer.class),
                        game.getMethod("teamId", ServerPlayer.class), bots.getMethod("team", Entity.class),
                        supply.getMethod("teamOf", Entity.class));
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("当前 BFMC 版本不提供所需的对局敌我接口", exception);
                return null;
            }
        }
    }
}
