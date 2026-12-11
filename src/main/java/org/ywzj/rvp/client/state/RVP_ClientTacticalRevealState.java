package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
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
    private static final Set<Integer> FIRE_REVEAL_IDS = new LinkedHashSet<>();
    private static final Set<Integer> FRIENDLY_ENTITY_IDS = new LinkedHashSet<>();
    private static final Map<Integer, S2CTacticalRevealSnapshot.MarkedEntry> MARKED_ENTITIES = new LinkedHashMap<>();
    /** 客户端已加载且可绘制的友军本体，载具内乘员归到车体。 */
    private static final Set<Entity> FRIENDLY_TARGETS = new LinkedHashSet<>();

    private RVP_ClientTacticalRevealState() {}

    public static void applySnapshot(S2CTacticalRevealSnapshot msg) {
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
        ResourceLocation levelDimension = mc.level.dimension().location();
        if (dimension != null && !dimension.equals(levelDimension)) {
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
            // 已同步的友军按服务端结论显示，本地队伍判定补齐当前附近的实体。
            if (isFriendly(levelDimension, target.getId())
                    || RVP_MarkedTargetManager.classifyIff(player, target) == RVP_MarkedTargetManager.IFF_FRIENDLY) {
                FRIENDLY_TARGETS.add(target);
            }
        }
    }

    public static void clear() {
        dimension = null;
        FIRE_REVEAL_IDS.clear();
        FRIENDLY_ENTITY_IDS.clear();
        MARKED_ENTITIES.clear();
        FRIENDLY_TARGETS.clear();
    }

    private static boolean matchesDimension(@Nullable ResourceLocation currentDimension) {
        return currentDimension != null && dimension != null && dimension.equals(currentDimension);
    }
}
