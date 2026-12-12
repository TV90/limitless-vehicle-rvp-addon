package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RVP_ClientTacticalRevealState {

    @Nullable
    private static ResourceLocation dimension;
    /** 用世界实例区分相同维度 ID 的不同存档和连接。 */
    private static @Nullable ClientLevel snapshotLevel;
    private static final Set<Integer> FIRE_REVEAL_IDS = new LinkedHashSet<>();
    /** 仅记录服务端发给当前观察者的身份，不会把名单外的目标推断为敌人。 */
    private static final Map<Integer, RVP_EnumIffRelation> RELATIONS = new LinkedHashMap<>();
    private static final Map<Integer, S2CTacticalRevealSnapshot.MarkedEntry> MARKED_ENTITIES = new LinkedHashMap<>();
    /** 客户端已加载且可绘制的友军本体，载具内乘员归到车体。 */
    private static final Set<Entity> FRIENDLY_TARGETS = new LinkedHashSet<>();

    private RVP_ClientTacticalRevealState() {}

    /** 在客户端收包时取当前世界，交给快照处理入口。 */
    public static void applySnapshot(S2CTacticalRevealSnapshot msg) {
        applySnapshot(Minecraft.getInstance().level, msg);
    }

    public static void applySnapshot(@Nullable ClientLevel level, S2CTacticalRevealSnapshot msg) {
        // 同一身份的其他战术包可能先到，保留同版本数据。
        if (!RVP_ClientIff.accept(level, msg.dimension, msg.scope)) return;
        snapshotLevel = level;
        dimension = msg.dimension;
        FIRE_REVEAL_IDS.clear();
        MARKED_ENTITIES.clear();
        FIRE_REVEAL_IDS.addAll(msg.fireRevealIds);
        RELATIONS.clear();
        for (int id : msg.friendlyEntityIds) RELATIONS.put(id, RVP_EnumIffRelation.FRIENDLY);
        for (int id : msg.ownEntityIds) RELATIONS.put(id, RVP_EnumIffRelation.OWN);
        for (int id : msg.hostileEntityIds) RELATIONS.put(id, RVP_EnumIffRelation.HOSTILE);
        for (S2CTacticalRevealSnapshot.MarkedEntry entry : msg.markedEntries) {
            MARKED_ENTITIES.put(entry.entityId(), entry);
            // 未追踪实体仍携带单独确认的标记关系。
            if (msg.scope.managed()) {
                RELATIONS.putIfAbsent(entry.entityId(), switch (entry.iffType()) {
                    case RVP_MarkedTargetManager.IFF_FRIENDLY -> RVP_EnumIffRelation.FRIENDLY;
                    case RVP_MarkedTargetManager.IFF_HOSTILE -> RVP_EnumIffRelation.HOSTILE;
                    default -> RVP_EnumIffRelation.UNKNOWN;
                });
            }
        }
        // 新快照可能在两次客户端 Tick 之间到达，只移除失效目标，避免友军标记周期性闪烁。
        if (msg.scope.managed()) FRIENDLY_TARGETS.removeIf(target -> !isFriendly(dimension, target.getId()));
    }

    public static boolean isVisible(@Nullable ResourceLocation currentDimension, int entityId) {
        if (!matchesDimension(currentDimension)) {
            return false;
        }
        return FIRE_REVEAL_IDS.contains(entityId) || MARKED_ENTITIES.containsKey(entityId);
    }

    public static boolean isFriendly(ResourceLocation currentDimension, int entityId) {
        // 仅确认过的本人和友方具备常显关系。
        return matchesDimension(currentDimension) && RELATIONS.getOrDefault(entityId, RVP_EnumIffRelation.UNKNOWN).friendly();
    }

    /** 空值表示本包未涉及这个 ID，与服务端明确给出的未知区分。 */
    static @Nullable RVP_EnumIffRelation confirmedRelation(int entityId) {
        return RELATIONS.get(entityId);
    }

    /** 当前世界已收到服务器快照时，其友军 ID 列表具有优先权。 */
    public static boolean hasSnapshot(ClientLevel level) {
        return snapshotLevel == level;
    }

    /** 雷达、IRST、EODAS 和地图共用的客户端敌我判定。 */
    public static boolean isFriendlyContact(@Nullable Player viewer, @Nullable Entity contact) {
        if (viewer == null || contact == null || viewer.level() != contact.level()) return false;
        // 对局内实体有各自的归属，显示乘员图标时由调用者先归并车体。
        if (RVP_ClientIff.managed()) return RVP_ClientIff.relation(contact).friendly();
        // 调用标记目标归并，避免把车内乘员按另一种图标画出来。
        Entity target = RVP_MarkedTargetManager.markerTarget(contact);
        if (target == RVP_MarkedTargetManager.markerTarget(viewer)) return true;
        if (snapshotLevel == viewer.level() && (target instanceof AbstractVehicle || target instanceof Player)) {
            return isFriendly(dimension, target.getId());
        }
        // 快照首包到达前使用已有乘员和记分板规则。
        return target instanceof AbstractVehicle vehicle ? RVP_EcmIff.isFriendlyVehicleFor(viewer, vehicle)
                : RVP_MarkedTargetManager.classifyIff(viewer, target) == RVP_MarkedTargetManager.IFF_FRIENDLY;
    }

    /** 获取标记实体的 IFF 类型，未标记返回 -1 */
    public static int getMarkedIffType(@Nullable ResourceLocation currentDimension, int entityId) {
        if (!matchesDimension(currentDimension)) {
            return -1;
        }
        var entry = MARKED_ENTITIES.get(entityId);
        return entry != null ? entry.iffType() : -1;
    }

    public static Set<Integer> getVisibleIds(@Nullable ResourceLocation currentDimension) {
        if (!matchesDimension(currentDimension)) {
            return Set.of();
        }
        Set<Integer> ids = new LinkedHashSet<>(FIRE_REVEAL_IDS);
        ids.addAll(MARKED_ENTITIES.keySet());
        return ids;
    }

    public static List<S2CTacticalRevealSnapshot.MarkedEntry> getMarkedEntries(@Nullable ResourceLocation currentDimension) {
        return matchesDimension(currentDimension) ? List.copyOf(MARKED_ENTITIES.values()) : List.of();
    }

    public static Iterable<Entity> getFriendlyTargets() {
        return FRIENDLY_TARGETS;
    }

    public static void clientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            clear();
            return;
        }
        if (snapshotLevel != null && snapshotLevel != mc.level) {
            clear();
        }
        FRIENDLY_TARGETS.clear();
        var player = mc.player;
        if (player == null || player.isSpectator() || mc.options.hideGui) {
            return;
        }
        Entity ownTarget = RVP_MarkedTargetManager.markerTarget(player);
        // 每游戏刻更新阵营与乘坐关系，逐帧绘制使用实体插值位置。
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity || entity instanceof AbstractVehicle) || entity.isSpectator()) {
                continue;
            }
            Entity target = RVP_MarkedTargetManager.markerTarget(entity);
            if (target == ownTarget || !target.isAlive() || FRIENDLY_TARGETS.contains(target)) {
                continue;
            }
            // 调用同一客户端敌我判定，让战术地图和传感器使用一致的队伍数据。
            if (isFriendlyContact(player, target)) {
                FRIENDLY_TARGETS.add(target);
            }
        }
    }

    public static void clear() {
        dimension = null;
        snapshotLevel = null;
        FIRE_REVEAL_IDS.clear();
        RELATIONS.clear();
        MARKED_ENTITIES.clear();
        FRIENDLY_TARGETS.clear();
    }

    private static boolean matchesDimension(@Nullable ResourceLocation currentDimension) {
        return currentDimension != null && dimension != null && dimension.equals(currentDimension);
    }
}
