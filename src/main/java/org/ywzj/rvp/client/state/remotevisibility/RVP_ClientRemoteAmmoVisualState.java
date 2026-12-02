package org.ywzj.rvp.client.state.remotevisibility;

import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 客户端弹药超视距视觉完整集合状态。 */
public final class RVP_ClientRemoteAmmoVisualState {
    /** 当前完整集合所属维度。 */
    private static ResourceLocation dimension;
    /** 当前允许扩展绘制的弹药实体 ID。 */
    private static Set<Integer> entityIds = Set.of();
    /** 当前发动机仍在燃烧的弹药实体 ID 到剩余燃烧 Tick 的服务端权威映射。 */
    private static Map<Integer, Integer> motorBurnRemainingTicksByEntityId = Map.of();
    /** 各实体最近一次出现在服务端授权集合中的客户端世界 Tick。 */
    private static Map<Integer, Long> lastSeenEntityGameTimeById = Map.of();
    /** 各实体最近一次出现在服务端燃烧映射中的客户端世界 Tick。 */
    private static Map<Integer, Long> lastSeenMotorBurnGameTimeById = Map.of();
    /** 最近一次完整快照的本地世界 Tick；无有效世界时间或清理后为 Long.MIN_VALUE，用于识别收包时钟回退。 */
    private static long lastSnapshotGameTime = Long.MIN_VALUE;

    private RVP_ClientRemoteAmmoVisualState() {
    }

    /** 使用最新服务端完整集合替换客户端弹药视觉状态。 */
    public static void replace(ResourceLocation newDimension, Set<Integer> newEntityIds,
                               Map<Integer, Integer> newMotorBurnRemainingTicksByEntityId,
                               long clientGameTime) {
        boolean keepHistory = newDimension != null && newDimension.equals(dimension)
                && clientGameTime >= lastSnapshotGameTime;
        dimension = newDimension;
        entityIds = newEntityIds == null ? Set.of() : Set.copyOf(new HashSet<>(newEntityIds));
        motorBurnRemainingTicksByEntityId = newMotorBurnRemainingTicksByEntityId == null
                ? Map.of()
                : Map.copyOf(new HashMap<>(newMotorBurnRemainingTicksByEntityId));

        // 调用同一时间边界，只复制有效宽限历史；换维度、时钟回退或无世界时间均不继承旧时间线。
        Map<Integer, Long> entitySeen = copyRecentHistory(lastSeenEntityGameTimeById, clientGameTime, keepHistory);
        Map<Integer, Long> motorSeen = copyRecentHistory(lastSeenMotorBurnGameTimeById, clientGameTime, keepHistory);
        if (clientGameTime != Long.MIN_VALUE) {
            for (Integer entityId : entityIds) {
                entitySeen.put(entityId, clientGameTime);
                // 当前快照明确燃尽时撤销旧燃烧宽限，避免后续空快照再次点火。
                if (!motorBurnRemainingTicksByEntityId.containsKey(entityId)) {
                    motorSeen.remove(entityId);
                }
            }
            for (Integer entityId : motorBurnRemainingTicksByEntityId.keySet()) {
                motorSeen.put(entityId, clientGameTime);
            }
        }
        lastSeenEntityGameTimeById = Map.copyOf(entitySeen);
        lastSeenMotorBurnGameTimeById = Map.copyOf(motorSeen);
        lastSnapshotGameTime = clientGameTime;
    }

    /** 判断指定维度和实体 ID 是否在服务端授权集合内。 */
    public static boolean contains(ResourceLocation currentDimension, int entityId) {
        return currentDimension != null && currentDimension.equals(dimension) && entityIds.contains(entityId);
    }

    /**
     * 判断尾迹是否仍可使用指定弹药；服务端完整快照短暂漏掉实体时保留 10 Tick 的视觉宽限。
     *
     * @param currentDimension 当前客户端维度
     * @param entityId 弹药实体 ID
     * @param clientGameTime 当前客户端世界 Tick
     * @return 当前授权或处于尾迹宽限期
     */
    public static boolean containsForTrail(ResourceLocation currentDimension, int entityId,
                                           long clientGameTime) {
        if (contains(currentDimension, entityId)) {
            return true;
        }
        return withinTrailGrace(currentDimension, entityId, clientGameTime,
                lastSeenEntityGameTimeById);
    }

    /** 判断指定弹药实体的发动机是否仍在燃烧。 */
    public static boolean isMotorBurning(ResourceLocation currentDimension, int entityId) {
        return currentDimension != null
                && currentDimension.equals(dimension)
                && motorBurnRemainingTicksByEntityId.containsKey(entityId);
    }

    /** 灯光和模型尾焰使用严格的新鲜快照；不把旧集合存在误当作发动机永久燃烧。 */
    public static boolean isMotorBurningFresh(ResourceLocation currentDimension, int entityId, long now) {
        // 调用原授权判断，当前快照明确熄火时不使用历史宽限。
        if (!isMotorBurning(currentDimension, entityId)) { return false; }
        Long received = lastSeenMotorBurnGameTimeById.get(entityId);
        // 调用共用时间边界，拒绝无世界时间、未来时间和减法溢出，不改变严格燃烧倒计时。
        if (received == null || !isWithinGraceWindow(now, received)) { return false; }
        return now - received < motorBurnRemainingTicksByEntityId.getOrDefault(entityId, 0);
    }

    /**
     * 判断尾迹发动机是否仍应视为燃烧；仅在实体连同完整快照一起暂时缺失时使用宽限。
     * 当前快照明确包含实体但燃烧映射已移除时，视为真实燃尽，不延长尾焰。
     *
     * @param currentDimension 当前客户端维度
     * @param entityId 弹药实体 ID
     * @param clientGameTime 当前客户端世界 Tick
     * @return 当前燃烧或处于授权快照缺失宽限期
     */
    public static boolean isMotorBurningForTrail(ResourceLocation currentDimension, int entityId,
                                                 long clientGameTime) {
        if (isMotorBurning(currentDimension, entityId)) {
            return true;
        }
        if (contains(currentDimension, entityId)) {
            return false;
        }
        return withinTrailGrace(currentDimension, entityId, clientGameTime,
                lastSeenMotorBurnGameTimeById);
    }

    /** 返回指定燃烧中弹药距最后燃尽的剩余 Tick；不存在或维度不匹配时返回 0。 */
    public static int getMotorBurnRemainingTicks(ResourceLocation currentDimension, int entityId) {
        if (currentDimension == null || !currentDimension.equals(dimension)) {
            return 0;
        }
        return motorBurnRemainingTicksByEntityId.getOrDefault(entityId, 0);
    }

    /** 喷焰按收包后的游戏刻递减倒计时，防止每帧复用快照原值而在燃尽时突然消失。 */
    public static int getMotorBurnRemainingTicks(ResourceLocation currentDimension, int entityId, long now) {
        // 调用严格燃烧授权：明确熄火、换维度、过期和时钟回退均不能继续播放。
        if (!isMotorBurningFresh(currentDimension, entityId, now)) { return 0; }
        // 调用原始快照出口后扣除本地已过去时间，保留尾烟调用所需的原有出口语义。
        return (int) Math.max(0, getMotorBurnRemainingTicks(currentDimension, entityId)
                - (now - lastSeenMotorBurnGameTimeById.get(entityId)));
    }

    /** 清除退出世界或切换维度后遗留的弹药视觉集合。 */
    public static void clear() {
        dimension = null;
        entityIds = Set.of();
        motorBurnRemainingTicksByEntityId = Map.of();
        lastSeenEntityGameTimeById = Map.of();
        lastSeenMotorBurnGameTimeById = Map.of();
        lastSnapshotGameTime = Long.MIN_VALUE;
    }

    /** 判断指定实体的最近授权时间是否仍在尾迹宽限窗口内。 */
    private static boolean withinTrailGrace(ResourceLocation currentDimension, int entityId,
                                            long clientGameTime, Map<Integer, Long> lastSeenById) {
        if (currentDimension == null || !currentDimension.equals(dimension)
                || clientGameTime < lastSnapshotGameTime) {
            return false;
        }
        Long lastSeenGameTime = lastSeenById.get(entityId);
        // 调用与收包回收一致的含等号窗口；查询只读，不延长或删除历史。
        return lastSeenGameTime != null && isWithinGraceWindow(clientGameTime, lastSeenGameTime);
    }

    /** 仅把当前时间线中未过期的历史复制到新快照，避免复制量随整局 ID 总量增长。 */
    private static Map<Integer, Long> copyRecentHistory(Map<Integer, Long> previous, long now,
                                                       boolean keepHistory) {
        Map<Integer, Long> recent = new HashMap<>();
        if (keepHistory) {
            previous.forEach((entityId, lastSeen) -> {
                // 调用共用边界，在合并当前事实前排除过期、未来或无效记录。
                if (isWithinGraceWindow(now, lastSeen)) {
                    recent.put(entityId, lastSeen);
                }
            });
        }
        return recent;
    }

    /** 年龄 0～10 Tick 均有效；先排除无效／未来时间，再拒绝大时间差溢出的负年龄。 */
    private static boolean isWithinGraceWindow(long now, long received) {
        long age = now - received;
        return now != Long.MIN_VALUE && received != Long.MIN_VALUE && now >= received
                && age >= 0 && age <= TRAIL_AUTHORIZATION_GRACE_TICKS;
    }

    /** 尾迹授权快照缺失后的视觉宽限时间，单位 Tick。 */
    private static final long TRAIL_AUTHORIZATION_GRACE_TICKS = 10L;
}
