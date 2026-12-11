package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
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
    private static final Set<Integer> FRIENDLY_ENTITY_IDS = new LinkedHashSet<>();
    private static final Map<Integer, S2CTacticalRevealSnapshot.MarkedEntry> MARKED_ENTITIES = new LinkedHashMap<>();
    /** 客户端已加载且可绘制的友军本体，载具内乘员归到车体。 */
    private static final Set<Entity> FRIENDLY_TARGETS = new LinkedHashSet<>();

    private RVP_ClientTacticalRevealState() {}

    /** 在客户端收包时取当前世界，交给快照处理入口。 */
    public static void applySnapshot(S2CTacticalRevealSnapshot msg) {
        applySnapshot(Minecraft.getInstance().level, msg);
    }

    public static void applySnapshot(@Nullable ClientLevel level, S2CTacticalRevealSnapshot msg) {
        if (level == null || !msg.dimension.equals(level.dimension().location())) return;
        snapshotLevel = level;
        dimension = msg.dimension;
        FIRE_REVEAL_IDS.clear();
        MARKED_ENTITIES.clear();
        FIRE_REVEAL_IDS.addAll(msg.fireRevealIds);
        FRIENDLY_ENTITY_IDS.clear();
        FRIENDLY_ENTITY_IDS.addAll(msg.friendlyEntityIds);
        for (S2CTacticalRevealSnapshot.MarkedEntry entry : msg.markedEntries) {
            MARKED_ENTITIES.put(entry.entityId(), entry);
        }
    }

    public static boolean isVisible(@Nullable ResourceLocation currentDimension, int entityId) {
        if (!matchesDimension(currentDimension)) {
            return false;
        }
        return FIRE_REVEAL_IDS.contains(entityId) || MARKED_ENTITIES.containsKey(entityId);
    }

    public static boolean isFriendly(ResourceLocation currentDimension, int entityId) {
        return matchesDimension(currentDimension) && FRIENDLY_ENTITY_IDS.contains(entityId);
    }

    /** 当前世界已收到服务器快照时，其友军 ID 列表具有优先权。 */
    public static boolean hasSnapshot(ClientLevel level) {
        return snapshotLevel == level;
    }

    /** 雷达、IRST、EODAS 和地图共用的客户端敌我判定。 */
    public static boolean isFriendlyContact(@Nullable Player viewer, @Nullable Entity contact) {
        if (viewer == null || contact == null || viewer.level() != contact.level()) return false;
        // 调用标记目标归并，避免把车内乘员按另一种图标画出来。
        Entity target = RVP_MarkedTargetManager.markerTarget(contact);
        if (target == RVP_MarkedTargetManager.markerTarget(viewer)) return true;
        if (snapshotLevel == viewer.level() && (target instanceof AbstractVehicle || target instanceof Player)) {
            return FRIENDLY_ENTITY_IDS.contains(target.getId());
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
        FRIENDLY_ENTITY_IDS.clear();
        MARKED_ENTITIES.clear();
        FRIENDLY_TARGETS.clear();
    }

    private static boolean matchesDimension(@Nullable ResourceLocation currentDimension) {
        return currentDimension != null && dimension != null && dimension.equals(currentDimension);
    }
}
