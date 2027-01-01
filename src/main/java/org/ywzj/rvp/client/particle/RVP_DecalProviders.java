package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterParticleProvidersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;
import org.ywzj.vehicle.all.AllParticleTypes;
import org.ywzj.vehicle.client.particle.BulletHoleParticle;
import org.ywzj.vehicle.client.particle.TrackDustParticle;
import org.ywzj.vehicle.particle.BulletHoleOption;
import org.ywzj.vehicle.particle.TrackDustOption;
import org.ywzj.vehicle.particle.TrackParticle;

/** 地面贴花只缓存局部几何，复用原粒子引擎的视锥剔除、同材质批次和生命周期。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class RVP_DecalProviders {
    private RVP_DecalProviders() {}

    // RVP 的加载顺序早于载具本体。在本体完成 provider 注册后、首次资源重载前绑定，
    // 让原版粒子图集在每次资源重载时给同一 SpriteSet 填入实际纹理。
    @SubscribeEvent
    public static void bind(RegisterClientReloadListenersEvent event) {
        var engine = Minecraft.getInstance().particleEngine;
        var providers = new RegisterParticleProvidersEvent(engine);
        // 只包装本体和原版确切的工厂。第三方替换工厂时不改变其注册和精灵集。
        var dust = AllParticleTypes.TRACK_DUST.get();
        var dustProvider = engine.providers.get(BuiltInRegistries.PARTICLE_TYPE.getKey(dust));
        if (dustProvider != null && dustProvider.getClass() == TrackDustParticle.Provider.class) {
            providers.registerSpriteSet(dust, sprites -> {
                // 本体其它来源复用同一精灵集，只有车辆接地扬尘覆盖光照查询。
                var originalDust = new TrackDustParticle.Provider(sprites);
                return (option, level, x, y, z, vx, vy, vz) -> RVP_ParticleLight.vehicleDust()
                        ? new Dust(level, x, y, z, vx, vy, vz, option, sprites)
                        : originalDust.createParticle(option, level, x, y, z, vx, vy, vz);
            });
        }
        var block = engine.providers.get(BuiltInRegistries.PARTICLE_TYPE.getKey(ParticleTypes.BLOCK));
        if (block instanceof TerrainParticle.Provider originalBlock && block.getClass() == TerrainParticle.Provider.class) {
            providers.registerSpecial(ParticleTypes.BLOCK, (option, level, x, y, z, vx, vy, vz) -> {
                // 普通破坏方块等始终委托旧工厂。车辆碎屑保留 Forge 的纹理更新和源位置。
                BlockState state = option.getState();
                if (!RVP_ParticleLight.vehicleDust() || state.isAir() || state.is(Blocks.MOVING_PISTON)) {
                    return originalBlock.createParticle(option, level, x, y, z, vx, vy, vz);
                }
                return new Debris(level, x, y, z, vx, vy, vz, state).updateSprite(state, option.getPos());
            });
        }
        providers.registerSpriteSet(AllParticleTypes.TRACK.get(), sprites ->
                (type, level, x, y, z, scale, yaw, speed) -> new Track(level, x, y, z, scale, yaw, speed, sprites));
        // 复用原版两套烟雾贴图，碰撞范围明确为空时省去逐方块查询。
        providers.registerSpriteSet(ParticleTypes.CAMPFIRE_COSY_SMOKE, sprites ->
                (type, level, x, y, z, vx, vy, vz) -> new RVP_CampfireSmoke(level, x, y, z, vx, vy, vz, false, sprites));
        providers.registerSpriteSet(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, sprites ->
                (type, level, x, y, z, vx, vy, vz) -> new RVP_CampfireSmoke(level, x, y, z, vx, vy, vz, true, sprites));
        var original = new BulletHoleParticle.Provider();
        providers.registerSpecial(AllParticleTypes.BULLET_HOLE.get(), (hit, level, x, y, z, dx, dy, dz) -> {
            // 车体弹孔由本体骨骼矩阵驱动，不能按静态方块缓存。
            if (hit.getEntityId() >= 0) return original.createParticle(hit, level, x, y, z, dx, dy, dz);
            return new Hole(hit, level, x, y, z);
        });
    }

    /** 保留本体的尺寸、精灵、运动及透明度，仅复用上方一格的光照。 */
    private static final class Dust extends TrackDustParticle {
        Dust(ClientLevel level, double x, double y, double z, double vx, double vy, double vz,
             TrackDustOption option, SpriteSet sprites) {
            super(level, x, y, z, vx, vy, vz, option, sprites);
        }

        @Override public int getLightColor(float partialTick) {
            // 与 TrackDustParticle 保持相同的世界坐标和高度偏移。
            int sampled = RVP_ParticleLight.sample(level, x, y + 1, z);
            return sampled == RVP_ParticleLight.ORIGINAL ? super.getLightColor(partialTick) : sampled;
        }
    }

    /** 继承原版方块碎屑的全部物理行为和随机纹理。 */
    private static final class Debris extends TerrainParticle {
        Debris(ClientLevel level, double x, double y, double z, double vx, double vy, double vz, BlockState state) {
            super(level, x, y, z, vx, vy, vz, state);
        }

        @Override public int getLightColor(float partialTick) {
            // 零亮度时原版还可能回查出生点。该结果属于具体碎屑，不写入当前位置的表。
            int sampled = RVP_ParticleLight.sample(level, x, y, z);
            return sampled <= 0 ? super.getLightColor(partialTick) : sampled;
        }
    }

    /** 固定平面的四个角。以粒子为原点，远离世界中心时也保留坐标精度。 */
    private static final class Quad {
        /** 每个顶点三个偏移量，按原始绕序保存。 */
        private final float[] offsets = new float[12];

        Quad(Quaternionf rotation, float size, boolean floor) {
            var v = new Vector3f();
            for (int i = 0; i < 4; i++) {
                float a = i < 2 ? -1 : 1, b = i == 0 || i == 3 ? -1 : 1;
                v.set(a, floor ? .01f : b, floor ? b : 0).rotate(rotation).mul(size);
                offsets[3*i] = v.x;
                offsets[3*i+1] = v.y;
                offsets[3*i+2] = v.z;
            }
        }

        void emit(VertexConsumer out, Camera camera, double x, double y, double z,
                  float u0, float v0, float u1, float v1, float r, float g, float b,
                  float alpha, int light, boolean both) {
            var eye = camera.getPosition();
            float cx = (float)(x-eye.x), cy = (float)(y-eye.y), cz = (float)(z-eye.z);
            // 只有单面车辙尝试立即写入。实时检查光影，双面弹孔始终保留原顺反两遍。
            if (!both && RVP_ParticleQuad.LOCAL.get().tryTrack(out, RVP_LightingCompatibility.shadersActive(),
                    offsets, cx, cy, cz, u0, v0, u1, v1, r, g, b, alpha, light)) return;
            for (int j = 0; j < (both ? 8 : 4); j++) {
                int i = j < 4 ? j : 7-j;
                out.vertex(cx+offsets[i*3], cy+offsets[i*3+1], cz+offsets[i*3+2])
                        .uv(i < 2 ? u1 : u0, i == 0 || i == 3 ? v1 : v0)
                        .color(r, g, b, alpha).uv2(light).endVertex();
            }
        }
    }

    private static final class Track extends TrackParticle {
        /** 出生时确定的地面方向和宽度。 */
        private final Quad quad;
        /** 接地位置固定，不再每刻分配向量与方块坐标。 */
        private final BlockPos support;
        /** 仅可见时按粒子刻更新，保留动态光照变化。 */
        private int lightAge = -1;
        /** 上次查询到的天空光和方块光。 */
        private int light;

        Track(ClientLevel level, double x, double y, double z, double scale, double yaw, double speed, SpriteSet sprites) {
            super(level, x, y, z, scale, yaw, speed);
            // 地面履带印按 20 刻每秒淡出，持续 10 秒。
            lifetime = 10 * 20;
            pickSprite(sprites);
            support = BlockPos.containing(x, y - .01f, z);
            quad = new Quad(new Quaternionf().rotateY((float)-Math.toRadians((float)yaw + 180f))
                    .rotateX((float)(Math.PI / 2)), (float)scale, false);
        }

        @Override public void tick() {
            // 印迹静止，无运动积分。仍在每刻确认接地，地面爆破后立即消失。
            if (++age >= lifetime || level.getBlockState(support).isAir()) {
                remove();
                return;
            }
            alpha = (lifetime - age) / (float)lifetime;
        }

        @Override public void render(VertexConsumer out, Camera camera, float partialTick) {
            if (lightAge != age) {
                // 保留原本每个可见粒子刻第一次查询的时机；取光点与接地检查点不同。
                int sampled = RVP_ParticleLight.sample(level, x, y, z);
                light = sampled == RVP_ParticleLight.ORIGINAL ? getLightColor(partialTick) : sampled;
                lightAge = age;
            }
            quad.emit(out, camera, x, y+.001, z, getU0(), getV0(), getU1(), getV1(),
                    rCol, gCol, bCol, alpha, light, false);
        }
    }

    private static final class Hole extends BulletHoleParticle {
        /** 本体选取材质和口径，缓存命中面决定的双面四边形。 */
        private final Quad quad;

        Hole(BulletHoleOption hit, ClientLevel level, double x, double y, double z) {
            super(level, x, y, z, hit.getDirection(), hit.getPos(), hit.getR(), hit.getG(), hit.getB(), hit.getCaliber());
            quad = new Quad(hit.getDirection().getRotation(), getQuadSize(0), true);
        }

        @Override public void render(VertexConsumer out, Camera camera, float partialTick) {
            int heat = Math.max(0, 15 - age / 2);
            float k = heat / 15f;
            quad.emit(out, camera, x, y, z, getU0(), getV0(), getU1(), getV1(),
                    rCol*k, gCol*k, bCol*k, alpha*(1f-age/(float)lifetime), LightTexture.pack(heat, heat), true);
        }
    }
}
