package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Random;

/** 端盖的异形双面碎片。随开口方向散开，脱离车体后在世界空间翻滚。 */
@OnlyIn(Dist.CLIENT)
final class RVP_PodCoverShard extends Particle {
    // 飞行与接地用两个独立计时。空中上限只回收飞出地形的碎片。
    private static final int MAX_AIR_TICKS = 160;
    private static final int REST_TICKS = 60;
    private static final int FADE_TICKS = 15;

    private int firstTouch = -1;
    private int settledAt = -1;
    private Quaternionf rest;
    private final Quaternionf base;
    private final Quaternionf rotation = new Quaternionf();
    private final Vector3f vertex = new Vector3f();
    // 使用车辆显示资源与切割后保留的顶点，无额外粒子图集。
    final ResourceLocation texture;
    private final RVP_PodCoverMesh.Piece piece;
    // 初始三刻的附加横向速度，随后恢复自然抛落。
    private final Vector3f kick;
    private final float spin, tilt, roll;

    RVP_PodCoverShard(ClientLevel level, Vec3 center, Vec3 axis, RVP_PodCoverMesh cap,
                      RVP_PodCoverMesh.Piece piece, int i, int seed) {
        super(level, center.x, center.y, center.z);
        Random rng = new Random(31L * seed + i * 7349L);
        texture = cap.texture();
        this.piece = piece;
        boolean vertical = Math.abs(axis.y) > .9999;
        base = new Quaternionf().lookAlong((float)-axis.x, (float)-axis.y, (float)-axis.z,
                0, vertical ? 0 : 1, vertical ? 1 : 0).conjugate();
        float angle = (float)Math.atan2(piece.y(), piece.x());
        float dx = Mth.cos(angle), dy = Mth.sin(angle);
        float radius = (cap.halfWidth() + cap.halfHeight()) * .5f;
        // 同一帧露出切缝，按各盖半径分开，避免较大的扇片在烟焰中仍贴成一整块。
        Vector3f offset = new Vector3f(piece.x() + dx * radius * .18f,
                piece.y() + dy * radius * .18f, .065f).rotate(base);
        setPos(center.x + offset.x, center.y + offset.y, center.z + offset.z);
        xo = x;
        yo = y;
        zo = z;
        float spread = .125f + .095f * rng.nextFloat();
        kick = new Vector3f(dx, dy, 0).mul(Math.min(.32f, radius * .43f)).rotate(base);
        Vector3f velocity = new Vector3f(dx * spread, dy * spread, .54f + .22f * rng.nextFloat()).rotate(base);
        xd = velocity.x;
        yd = velocity.y + .025;
        zd = velocity.z;
        spin = (.34f + .43f * rng.nextFloat()) * (rng.nextBoolean() ? 1 : -1);
        tilt = angle + rng.nextFloat() * .6f;
        roll = (rng.nextFloat() - .5f) * .6f;
        // 用原版粒子的方块碰撞，不注册实体或伤害。小包围盒用于探测落点。
        hasPhysics = true;
        gravity = .92f;
        friction = .972f;
        lifetime = MAX_AIR_TICKS;
        setSize(.12f, .06f);
    }

    private void airborneRotation(float time) {
        rotation.set(base).rotateAxis(spin * time, Mth.cos(tilt), Mth.sin(tilt), 0).rotateZ(roll * time);
    }

    @Override public void tick() {
        if (settledAt >= 0) {
            // 着地后不再查询碰撞，也不再累积位移。只保留寿命与淡出。
            xo = x;
            yo = y;
            zo = z;
            if (++age >= lifetime) remove();
            return;
        }

        double px = x, py = y, pz = z;
        if (age < 3 && firstTouch < 0) {
            float fraction = (3 - age) / 3f;
            move(kick.x * fraction, kick.y * fraction, kick.z * fraction);
        }
        double fallingSpeed = -yd;
        super.tick();
        xo = px;
        yo = py;
        zo = pz;
        if (!onGround || !isAlive()) return;
        if (firstTouch < 0) {
            firstTouch = age;
            airborneRotation(age);
            // 保留落下时朝上的一面，将面片法向转到竖直方向，避免侧立或翻面。
            vertex.set(0, 0, 1).rotate(rotation);
            rest = new Quaternionf().rotationTo(vertex.x, vertex.y, vertex.z,
                    0, Math.copySign(1f, vertex.y), 0).mul(rotation);
            if (fallingSpeed > .2 && y < yo - 1e-5) {
                // 只反弹一次。水平速度也损失大半，避免落地后滑出镜头。
                yd = Math.min(.16, fallingSpeed * .21);
                xd *= .41;
                zd *= .41;
                return;
            }
        }
        settledAt = age;
        lifetime = age + REST_TICKS;
        xd = yd = zd = 0;
    }

    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.NO_RENDER; }

    @Override public void render(VertexConsumer out, Camera camera, float partial) {
        float time = age + partial;
        Vec3 eye = camera.getPosition();
        float cx = (float) (Mth.lerp(partial, xo, x) - eye.x);
        float cy = (float) (Mth.lerp(partial, yo, y) - eye.y);
        float cz = (float) (Mth.lerp(partial, zo, z) - eye.z);
        if (firstTouch < 0) {
            airborneRotation(time);
        } else {
            airborneRotation(firstTouch);
            rotation.slerp(rest, Mth.clamp((time - firstTouch) / 4f, 0f, 1f));
            // 贴地方向抬高极少量，避免与地面深度冲突。
            cy += .009f;
        }
        vertex.set(0, 0, 1).rotate(rotation);
        boolean outer = vertex.dot(cx, cy, cz) < 0;
        float shade = .77f + .23f * (outer ? vertex.y : -vertex.y);
        float fade = Mth.clamp((lifetime - time) / FADE_TICKS, 0f, 1f);
        int light = getLightColor(partial);
        for (var point : piece.vertices()) {
            vertex.set(point.x() - piece.x(), point.y() - piece.y(), 0).rotate(rotation);
            out.vertex(cx + vertex.x, cy + vertex.y, cz + vertex.z)
                    .uv(point.u(), point.v())
                    .color(shade * (outer ? 1f : .32f), shade * (outer ? 1f : .37f),
                            shade * (outer ? 1f : .43f), fade).uv2(light).endVertex();
        }
    }
}
