package org.ywzj.rvp.client.visual;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.visual.S2CNapalmArea;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 火星仅为客户端视觉。玩家稍晚进入范围时，只重建尚未熄灭的火场。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class RVP_ClientNapalmAreas {
    /** 所有火场的每 tick 出粒子预算，爆炸火星与地表共享。 */
    private static final int PARTICLE_BUDGET = 96;
    /** 爆心和地表火焰共用的客户端粒子缩放。 */
    private static final float FLAME_SIZE_MULTIPLIER = 1.5F;
    /** 按到达顺序接收快照，同一地区仅生成一次爆炸火星。 */
    private static final Map<UUID, Visual> AREAS = new LinkedHashMap<>();
    /** 区分当前客户端世界，退出世界或改变维度时清除缓存。 */
    private static ClientLevel activeLevel;

    private RVP_ClientNapalmAreas() {}

    public static void accept(S2CNapalmArea packet) {
        ClientLevel level = Minecraft.getInstance().level;
        clearIfSwitched(level);
        if (level == null || !packet.dimension().equals(level.dimension().location())
                || level.getGameTime() >= packet.end()) return;
        AREAS.computeIfAbsent(packet.id(), ignored -> new Visual(packet,
                !packet.groundOnly() && level.getGameTime() - packet.start() <= 10));
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        clearIfSwitched(level);
        if (level == null || minecraft.player == null || minecraft.isPaused() || AREAS.isEmpty()) return;
        long now = level.getGameTime();
        Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
        int budget = PARTICLE_BUDGET;
        Iterator<Visual> iterator = AREAS.values().iterator();
        while (iterator.hasNext()) {
            Visual visual = iterator.next();
            S2CNapalmArea area = visual.packet;
            if (now >= area.end()) {
                iterator.remove();
                continue;
            }
            if (budget <= 0 || now < area.start()) continue;
            double distance = area.center().distanceTo(eye);
            int stride = distance < 72 ? 2 : distance < 200 ? 4 : 6;
            RandomSource random = RandomSource.create(area.id().getLeastSignificantBits() ^ now);
            if (visual.burstPending) {
                // 爆心短促喷出火星。晚到的一次性快照只会显示持续火场。
                if (distance <= S2CNapalmArea.VIEW_DISTANCE && now - area.start() <= 10) {
                    int count = Math.min(budget, Math.min(72, 18 + Math.round(area.radius() * 4)) / (stride / 2));
                    burst(minecraft, area.center(), random, count, 1.6F + (float) Math.min(2.0, distance / 170.0));
                    budget -= count;
                }
                visual.burstPending = false;
            }
            if (area.surfaces().isEmpty() || now % stride != 0
                    || distance > S2CNapalmArea.VIEW_DISTANCE + area.radius()) continue;
            int count = Math.min(budget, Math.min(30, 2 + area.surfaces().size() / 18) / (stride / 2));
            // 多个核爆分片共享原粒子上限，按有效面积分摊，避免前几片耗尽当刻预算。
            if (area.groundOnly()) count = Math.min(count, 1 + area.surfaces().size() / (360 * (stride / 2)));
            float scale = 2.35F + (float) Math.min(4.35, distance / 115.0);
            for (int i = 0; i < count; i++) {
                var cell = area.surfaces().get(random.nextInt(area.surfaces().size()));
                double x = cell.x() + jitterWithinCell(random);
                double z = cell.z() + jitterWithinCell(random);
                double dx = x - area.center().x;
                double dz = z - area.center().z;
                if (dx * dx + dz * dz > (double) area.radius() * area.radius()) continue;
                Vec3 point = new Vec3(x, cell.y() + 0.05, z);
                BlockPos block = BlockPos.containing(point);
                if (point.distanceToSqr(eye) > (double) S2CNapalmArea.VIEW_DISTANCE * S2CNapalmArea.VIEW_DISTANCE
                        || level.hasChunkAt(block) && !level.getFluidState(block).isEmpty()) continue;
                // 直接用原版火焰渲染器，使同一地表快照在远处也能生成并按距离放大。
                addFlame(minecraft, point, scale * (0.78F + random.nextFloat() * 0.44F),
                        (random.nextDouble() - 0.5) * 0.035, 0.028 + random.nextDouble() * 0.065,
                        (random.nextDouble() - 0.5) * 0.035);
                budget--;
            }
        }
    }

    private static double jitterWithinCell(RandomSource random) {
        return 0.18 + random.nextDouble() * 0.64;
    }

    private static void burst(Minecraft minecraft, Vec3 center, RandomSource random, int count, float scale) {
        Vec3 origin = center.add(0.0, 0.1, 0.0);
        for (int i = 0; i < count; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double speed = 0.14 + random.nextDouble() * 0.48;
            addFlame(minecraft, origin, scale,
                    Math.cos(angle) * speed, 0.08 + random.nextDouble() * 0.45, Math.sin(angle) * speed);
        }
    }

    private static void addFlame(Minecraft minecraft, Vec3 point, float scale, double dx, double dy, double dz) {
        Particle particle = minecraft.particleEngine.createParticle(ParticleTypes.FLAME,
                point.x, point.y, point.z, dx, dy, dz);
        if (particle != null) particle.scale(scale * FLAME_SIZE_MULTIPLIER);
    }

    private static void clearIfSwitched(ClientLevel level) {
        if (activeLevel == level) return;
        AREAS.clear();
        activeLevel = level;
    }

    private static final class Visual {
        /** 不可变地表与起止时间。 */
        final S2CNapalmArea packet;
        /** 只在靠近爆炸时渲染一次火星团。 */
        boolean burstPending;

        Visual(S2CNapalmArea packet, boolean burstPending) {
            this.packet = packet;
            this.burstPending = burstPending;
        }
    }
}
