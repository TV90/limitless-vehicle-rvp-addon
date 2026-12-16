package org.ywzj.rvp.weapon.effects;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * [RVP] 已部署待发弹（C4/地雷）的爆炸殉爆队列。
 *
 * <p>{@link RVP_BombEntity} 配置了 {@code deployment_data.enabled=true} 且 {@code chain_detonation=true} 时，
 * 其服务端真实爆炸结算后由 {@code RVP_BaseBullet.triggerExplosion} 调用 {@link #onExplosion}：把本次爆炸实际半径内
 * 其他已部署待发、且同样启用殉爆的 RVP_BombEntity 入队，延迟 {@value #CHAIN_DELAY_TICKS} Tick 后从服务端世界
 * 按 UUID 再次确认存活，再调用其自身公开的 {@code rvp$detonateExternally(null)} 原生起爆链（保留各自
 * weaponData/owner/爆炸配置，不走 APS/拦截）。每颗弹按 (世界, UUID) 去重，最多入队/引爆一次。</p>
 *
 * <p>队列仅存在于服务端内存，不持久化；服务端 Tick 推进，世界卸载与服务器停止时清理。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_DeployedBombChain {
    /** 殉爆延迟刻数，单位 Tick；入队后经过该世界刻数再由服务端队列确认起爆。 */
    private static final int CHAIN_DELAY_TICKS = 2;

    /** 每个服务端世界的待执行队列与已入队去重集合；不持久化，世界卸载/服务器停止时清理。 */
    private static final Map<ServerLevel, WorldQueue> QUEUES = new HashMap<>();

    /** 单条待殉爆记录：实体 UUID、到点世界刻与实体引用（到点仍按 UUID 从世界重新确认）。 */
    private record Pending(UUID entityId, long dueGameTime, RVP_BombEntity bomb) {}

    /** 单个世界的殉爆队列与去重集合。 */
    private static final class WorldQueue {
        /** 按入队顺序保存的待殉爆条目。 */ private final Deque<Pending> pending = new ArrayDeque<>();
        /** 已入队过的实体 UUID；保证每颗弹最多入队一次（按 世界+UUID 去重）。 */ private final Set<UUID> scheduled = new HashSet<>();
    }

    private RVP_DeployedBombChain() {}

    /**
     * 真实爆炸结算后的殉爆扫描入口（{@code RVP_BaseBullet.triggerExplosion} 调用）。
     * 只接受 {@code deployment_data.enabled=true} 且 {@code chain_detonation=true} 的 RVP_BombEntity 爆源。
     */
    public static void onExplosion(ServerLevel level, Entity source, Vec3 center, float radius) {
        if (level == null || center == null) {
            return;
        }
        // 殉爆开关门控：非 RVP_BombEntity 或未开启 chain_detonation 的爆源不扫描，现有武器行为保持不变。
        if (!(source instanceof RVP_BombEntity sourceBomb) || !sourceBomb.rvp$allowsChainDetonation()) {
            return;
        }
        if (!Float.isFinite(radius) || radius <= 0f) {
            return;
        }
        AABB searchBox = new AABB(
                center.x - radius, center.y - radius, center.z - radius,
                center.x + radius, center.y + radius, center.z + radius);
        // 调用原版实体查询：候选限定为 RVP_BombEntity，再按存活、待发态、殉爆开关与爆心距离过滤。
        List<Entity> found = level.getEntities((Entity) null, searchBox,
                entity -> entity instanceof RVP_BombEntity candidate
                        && isChainCandidate(candidate, source, center, radius));
        if (found.isEmpty()) {
            return;
        }
        WorldQueue queue = QUEUES.computeIfAbsent(level, ignored -> new WorldQueue());
        long dueGameTime = level.getGameTime() + CHAIN_DELAY_TICKS;
        for (Entity entity : found) {
            if (!(entity instanceof RVP_BombEntity candidate)) {
                continue;
            }
            UUID entityId = candidate.getUUID();
            if (entityId == null || !queue.scheduled.add(entityId)) {
                continue;
            }
            queue.pending.addLast(new Pending(entityId, dueGameTime, candidate));
        }
    }

    /** 殉爆候选过滤：存活、非爆源、已部署待发、启用殉爆，且与爆心距离不超过本次爆炸实际半径。 */
    private static boolean isChainCandidate(RVP_BombEntity candidate, Entity source, Vec3 center, float radius) {
        if (candidate == null || candidate == source || !candidate.isAlive() || candidate.isRemoved()) {
            return false;
        }
        if (!candidate.rvp$isDeployed() || !candidate.rvp$allowsChainDetonation()) {
            return false;
        }
        if (!(candidate.level() instanceof ServerLevel)) {
            return false;
        }
        // 调用实体位置距离：按爆心到待发弹实体位置的距离与爆炸实际半径比较，不计遮挡。
        return candidate.position().distanceToSqr(center) <= (double) radius * radius;
    }

    /** 服务端 Tick 推进队列：到点后在世界内按 UUID 再次确认实体存活，再走其自身原生起爆链（不触发 APS/拦截）。 */
    public static void tick(ServerLevel level) {
        WorldQueue queue = QUEUES.get(level);
        if (queue == null || queue.pending.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        while (!queue.pending.isEmpty()) {
            Pending entry = queue.pending.peekFirst();
            if (entry.dueGameTime() > now) {
                break;
            }
            queue.pending.removeFirst();
            // 调用服务端已加载实体查询：按 (世界, UUID) 重新确认，实体已卸载/移除或引用不一致时跳过。
            Entity resolved = level.getEntity(entry.entityId());
            if (resolved != entry.bomb() || !(resolved instanceof RVP_BombEntity bomb)
                    || !bomb.isAlive() || bomb.isRemoved()
                    || !bomb.rvp$isDeployed() || !bomb.rvp$allowsChainDetonation()) {
                continue;
            }
            // 调用公开外部起爆入口：保留各自 weaponData/owner/爆炸配置，且不走拦截/APS 路径。
            bomb.rvp$detonateExternally(null);
        }
    }

    /** 清除指定世界的队列（世界卸载时调用）。 */
    public static void clear(ServerLevel level) {
        if (level != null) {
            QUEUES.remove(level);
        }
    }

    /** 清除全部队列（服务器停止时调用）。 */
    public static void clearAll() {
        QUEUES.clear();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            tick(level);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        clearAll();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            clear(level);
        }
    }
}
