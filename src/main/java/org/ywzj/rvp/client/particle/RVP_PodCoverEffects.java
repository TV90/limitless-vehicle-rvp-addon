package org.ywzj.rvp.client.particle;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.List;

/** 以服务端生成包为准，未指明发射车时配对成功开火广播。装填、改装、重新跟踪和空击均不会单独触发。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_PodCoverEffects {
    // 记录发射当时的炮口和朝向，后续转动不牵引飞出的碎片。
    private record Port(Vec3 center, Vec3 normal, RVP_PodCoverMesh mesh) {}
    private record Shot(AbstractVehicle vehicle, ResourceLocation weapon, List<Port> ports, int tick) {}
    private record Birth(RVP_BaseBullet bullet, Vec3 position, int tick) {}
    private record Mask(AbstractVehicle vehicle, String bone, int tick) {}
    // 两类网络事件到达顺序不固定。只保留短窗口，近邻匹配逐项消费。
    private static final List<Shot> shots = new ArrayList<>();
    private static final List<Birth> births = new ArrayList<>();
    // 遮挡仅按具体车辆实例生效。长期显隐与重装依旧由原有弹量脚本接管。
    private static final List<Mask> masks = new ArrayList<>();
    // 不经 ParticleEngine 的下一刻待加入队列，当前帧即可绘制。
    private static final List<RVP_PodCoverShard> active = new ArrayList<>();
    private static int clock; // 本地世界刻，暂停游戏时冻结

    private RVP_PodCoverEffects() {}

    @SubscribeEvent
    public static void onFire(VehicleFireEvent.Post event) {
        if (!event.isClientSide()) return;
        var vehicle = event.getVehicle();
        // 解开本体多选武器和代理，读取实际装备使用的炮位和可用出弹点。
        if (!(RVP_WeaponResolveHelper.unwrap(event.getWeapon()) instanceof RVP_WeaponBase weapon)) return;
        Shot shot = snapshot(vehicle, weapon);
        if (shot != null) shots.add(shot);
    }

    private static Shot snapshot(AbstractVehicle vehicle, RVP_WeaponBase weapon) {
        var station = weapon.getWeaponUnit();
        if (station == null) return null;
        var caps = RVP_PodCoverLibrary.find(vehicle.getDisplayId(), station.getId());
        if (caps.isEmpty()) return null;
        var data = weapon.getData();
        var indices = data.getLaunchBoltIndices();
        var bolts = station.getBolts();
        List<Port> ports = new ArrayList<>();
        for (var cap : caps.entrySet()) {
            int index = cap.getKey();
            if (index >= bolts.size() || (!indices.isEmpty() && !indices.contains(index))) continue;
            // 使用炮位实时变换，与 RVP 出生点使用相同的车辆位移补偿。
            var aim = station.aimContext(bolts.get(index));
            ports.add(new Port(aim.from.add(vehicle.getDeltaMovement()),
                    Vec3.directionFromRotation(aim.direction.x, aim.direction.y), cap.getValue()));
        }
        return ports.isEmpty() ? null : new Shot(vehicle, data.getWeaponId(), ports, clock);
    }

    // 服务端生成包已能证明发射成功。若其先于开火广播到达，用已同步的车、当前选装、实际出生点三者交叉确认。
    // 首次跟踪到已飞行弹体、远距替身和本地按键都没有资格触发这个入口。
    private static Port fromSpawn(AbstractVehicle vehicle, ResourceLocation weaponId, Vec3 spawn) {
        var display = RVP_PodCoverLibrary.display(vehicle.getDisplayId());
        if (display == null) return null;
        Port closest = null;
        double best = .32 * .32;
        // 配置指向物理炮位，但多选代理可能挂在乘员席。沿该车已装配的武器解析实际炮位。
        for (var part : vehicle.getPartUnits()) {
            if (!(part instanceof WeaponUnit station)) continue;
            for (var slot : station.weapons) {
                // 核对本车装备，其他车辆在同一时刻的同型号弹体不能借用该出口。
                if (!(RVP_WeaponResolveHelper.unwrap(slot) instanceof RVP_WeaponBase weapon)
                        || !weaponId.equals(weapon.getData().getWeaponId())) continue;
                Shot candidate = snapshot(vehicle, weapon);
                if (candidate == null) continue;
                for (var port : candidate.ports) {
                    double distance = spawn.distanceToSqr(port.center);
                    if (distance < best) {
                        best = distance;
                        closest = port;
                    }
                }
            }
        }
        return closest;
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ClientLevel) || !(event.getEntity() instanceof RVP_BaseBullet bullet)) return;
        // Forge 的扩展生成数据可能在加入后才填充，此处先冻结出生位置，渲染前再读身份。
        if (near(bullet.position())) births.add(new Birth(bullet, bullet.position(), clock));
    }

    private static boolean near(Vec3 center) {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceToSqr(center) <= 96 * 96;
    }

    @SubscribeEvent
    public static void beforeFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START || births.isEmpty()) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        for (int n = births.size() - 1; n >= 0; n--) {
            Birth birth = births.get(n);
            // 按出生数据中的实际武器和发射载具过滤，再在当前炮位内匹配最近出口。
            var id = birth.bullet.getWeaponId();
            if (id == null || birth.bullet.level() != level) continue;
            if (birth.bullet.isRemoteVisualClone()) {
                births.remove(n);
                continue;
            }
            var owner = birth.bullet.getShooterVehicle();
            if (owner == null && birth.bullet.getOwner() != null
                    && birth.bullet.getOwner().getRootVehicle() instanceof AbstractVehicle ride) owner = ride;
            double best = .32 * .32;
            Shot found = null;
            Port selected = null;
            for (Shot shot : shots) {
                if (!shot.weapon.equals(id) || (owner != null && owner != shot.vehicle)
                        || shot.vehicle.isRemoved() || shot.vehicle.level() != level) continue;
                for (Port port : shot.ports) {
                    double distance = birth.position.distanceToSqr(port.center);
                    if (distance < best) {
                        best = distance;
                        found = shot;
                        selected = port;
                    }
                }
            }
            if (selected == null && owner != null && !owner.isRemoved()
                    && birth.bullet.getDisplayFlightTickCount() <= birth.bullet.tickCount + 1) {
                selected = fromSpawn(owner, id, birth.position);
            }
            if (selected == null) continue;
            // 出生记录只消费一次。迟到的开火广播本身不会产生第二组碎片。
            if (found != null) {
                owner = found.vehicle;
                found.ports.remove(selected);
                if (found.ports.isEmpty()) shots.remove(found);
            }
            births.remove(n);
            masks.add(new Mask(owner, selected.mesh.bone(), clock));
            burst(level, selected, birth.bullet.getId());
        }
    }

    public static void mask(AbstractVehicle vehicle, BakedModelInstance instance) {
        if (masks.isEmpty()) return;
        for (Mask mask : masks) {
            if (mask.vehicle != vehicle) continue;
            int index = instance.getIndex(mask.bone);
            if (index >= 0 && instance.getBone(index) != null) instance.getBone(index).visible = false;
        }
    }

    private static void burst(ClientLevel level, Port port, int seed) {
        if (!near(port.center)) return;
        var layouts = port.mesh.layouts();
        var pieces = layouts.get(Math.floorMod(seed, layouts.size()));
        // 沿用车辆粒子预算，降级时均匀抽取扇区，限制持续齐射的总开销。
        int count = Math.min(256 - active.size(), RVP_ClientParticleBudget.vehicleHit(level, port.center, pieces.size()));
        for (int i = 0; i < count; i++) {
            int part = i * pieces.size() / count;
            active.add(new RVP_PodCoverShard(level, port.center, port.normal, port.mesh, pieces.get(part), part, seed));
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || Minecraft.getInstance().isPaused()) return;
        clock++;
        if (!shots.isEmpty()) shots.removeIf(s -> clock - s.tick > 4);
        if (!births.isEmpty()) births.removeIf(b -> clock - b.tick > 10 || b.bullet.isRemoved());
        if (!masks.isEmpty()) masks.removeIf(m -> clock - m.tick >= 3);
        if (active.isEmpty()) return;
        for (var shard : active) shard.tick();
        active.removeIf(s -> !s.isAlive());
    }

    @SubscribeEvent
    public static void draw(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || active.isEmpty()) return;
        // 与既有自绘烟粒子一致，恢复相机旋转；开启场景深度测试，碎片不会透过墙面。
        var stack = RenderSystem.getModelViewStack();
        var light = Minecraft.getInstance().gameRenderer.lightTexture();
        var tess = Tesselator.getInstance();
        var buffer = tess.getBuilder();
        stack.pushPose();
        stack.mulPoseMatrix(event.getPoseStack().last().pose());
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShader(GameRenderer::getParticleShader);
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(false);
        light.turnOnLightLayer();
        try {
            ResourceLocation current = null;
            for (var shard : active) {
                if (!shard.texture.equals(current)) {
                    if (current != null) tess.end();
                    current = shard.texture;
                    RenderSystem.setShaderTexture(0, current);
                    buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.PARTICLE);
                }
                shard.render(buffer, event.getCamera(), event.getPartialTick());
            }
            if (current != null) tess.end();
        } finally {
            light.turnOffLightLayer();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            stack.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) clear();
    }

    static void clear() {
        shots.clear();
        births.clear();
        masks.clear();
        active.clear();
    }
}
