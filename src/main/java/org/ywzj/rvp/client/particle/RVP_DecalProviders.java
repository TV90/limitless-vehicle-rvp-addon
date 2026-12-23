package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterParticleProvidersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.all.AllParticleTypes;
import org.ywzj.vehicle.client.particle.BulletHoleParticle;
import org.ywzj.vehicle.particle.BulletHoleOption;
import org.ywzj.vehicle.particle.TrackParticle;

/** 地面贴花只缓存局部几何，复用原粒子引擎的视锥剔除、同材质批次和生命周期。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class RVP_DecalProviders {
    private RVP_DecalProviders() {}

    // RVP 的加载顺序早于载具本体。在本体完成 provider 注册后、首次资源重载前绑定，
    // 让原版粒子图集在每次资源重载时给同一 SpriteSet 填入实际纹理。
    @SubscribeEvent
    public static void bind(RegisterClientReloadListenersEvent event) {
        var providers = new RegisterParticleProvidersEvent(Minecraft.getInstance().particleEngine);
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
                light = getLightColor(partialTick);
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
