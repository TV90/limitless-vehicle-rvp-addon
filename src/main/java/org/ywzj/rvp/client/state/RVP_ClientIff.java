package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelAccessor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.screen.RVP_TacticalMapScreen;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.network.RVP_IffScope;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;

import java.util.UUID;

import static org.ywzj.rvp.iff.api.RVP_EnumIffRelation.*;

/** 客户端只读服务端确认的关系。身份版本跨维度递增，重新连接才重置。 */
public final class RVP_ClientIff {
    /** 当前收到有效战术数据的世界实例，同名维度之间不复用实体 ID。 */
    private static @Nullable ClientLevel world;
    /** 当前连接已接收的最高身份版本。世界卸载后仍用它拒收延迟包。 */
    private static @Nullable RVP_IffScope scope;

    private RVP_ClientIff() {}

    public static boolean managed() {
        // 提供器存在时，首包到达前禁止用记分板推断阵营。
        return world == null ? RVP_IffApi.hasProvider() : scope.managed();
    }

    /** BFMC 地图事件与 RVP 快照必须来自同一局、同一观察身份。 */
    public static boolean matches(UUID matchId, long version) {
        return world != null && scope.managed() && scope.version() == version && scope.matchId().equals(matchId);
    }

    /** 战术包可以任意顺序抵达，仅第一个新版本包负责清除上个身份的数据。 */
    static boolean accept(@Nullable ClientLevel level, ResourceLocation dimension, RVP_IffScope incoming) {
        if (level == null || !dimension.equals(level.dimension().location())) return false;
        if (scope != null) {
            if (incoming.version() < scope.version()) return false;
            if (incoming.version() == scope.version()) {
                return incoming.equals(scope) && world == level;
            }
        }
        // 先撤销旧身份下的显示权限，不能把两个批次的情报合进一个地图。
        // 同维度换局也清除私人地点，同局的身份刷新则保留。
        if (scope != null && !java.util.Objects.equals(scope.matchId(), incoming.matchId())) {
            RVP_AircraftMark.INSTANCE.clear();
        }
        if (world != null) clearWorld();
        world = level;
        scope = incoming;
        return true;
    }

    /** 迟到的旧世界卸载事件不能清空新世界刚接收的版本。 */
    public static void onUnload(LevelAccessor level) {
        if (world == level) clearWorld();
    }

    private static void clearWorld() {
        world = null;
        // 清空快照及其派生的实体、选择框和历史位置，保留玩家个人显示开关。
        RVP_ClientTacticalRevealState.clear();
        RVP_ClientMarkedBlockState.clear();
        RVP_ClientRemoteAmmoState.clear();
        RVP_ClientHbmMissileState.clear();
        RVP_ClientExternalRadarState.clear();
        RVP_ClientLoiterState.clear();
        RVP_ClientGunnerVehicleState.clear();
        RVP_ClientInfraredSearch.clear();
        var client = Minecraft.getInstance();
        if (client != null && client.screen instanceof RVP_TacticalMapScreen map) map.clearTacticalContacts();
    }

    public static void disconnect() {
        // 新连接的版本计数从服务器重新获取。
        clearWorld();
        scope = null;
    }

    public static RVP_EnumIffRelation relation(@Nullable Entity target) {
        if (target == null) return UNKNOWN;
        // 局内直接查询目标自己的身份，不能用当前驾驶员替换历史事件来源。
        if (managed()) return world == target.level() ? relation(target.getId()) : UNKNOWN;
        var client = Minecraft.getInstance();
        var player = client == null ? null : client.player;
        if (player == null || player.level() != target.level()) return UNKNOWN;
        if (target == player || player.getVehicle() == target) return OWN;
        // 独立环境保留本地乘员、已同步的友方名单和原版队伍。
        if (RVP_ClientTacticalRevealState.isFriendlyContact(player, target)) return FRIENDLY;
        return RVP_MarkedTargetManager.classifyIff(player, target) == RVP_MarkedTargetManager.IFF_HOSTILE
                ? HOSTILE : UNKNOWN;
    }

    /** 未追踪的代理可用各自的服务端分类，缺少关系记录时保持未知。 */
    public static RVP_EnumIffRelation relation(int entityId) {
        if (world == null) return UNKNOWN;
        // 优先读取与标记同批的战术关系，远距和外置航迹只补充缺失的条目。
        var known = RVP_ClientTacticalRevealState.confirmedRelation(entityId);
        if (known != null) return known;
        var dimension = world.dimension().location();
        var ammo = RVP_ClientRemoteAmmoState.getEntry(dimension, entityId);
        if (ammo != null) return switch (ammo.affiliation()) {
            case OWN -> OWN;
            case FRIEND -> FRIENDLY;
            case HOSTILE -> HOSTILE;
            case UNKNOWN -> UNKNOWN;
        };
        var proxy = RVP_ClientHbmMissileState.getEntry(dimension, entityId);
        if (proxy != null) return switch (proxy.affiliation()) {
            case OWN -> OWN;
            case FRIEND -> FRIENDLY;
            case HOSTILE -> HOSTILE;
            case UNKNOWN -> UNKNOWN;
        };
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.player.getVehicle() == null) return UNKNOWN;
        // 外置航迹只接受当前车辆授权的快照。
        var entry = RVP_ClientExternalRadarState.getEntry(dimension, mc.player.getVehicle().getUUID(), entityId);
        if (entry == null) return UNKNOWN;
        return switch (entry.affiliation()) {
            case OWN -> OWN;
            case FRIEND -> FRIENDLY;
            case HOSTILE -> HOSTILE;
            case UNKNOWN -> UNKNOWN;
        };
    }
}
