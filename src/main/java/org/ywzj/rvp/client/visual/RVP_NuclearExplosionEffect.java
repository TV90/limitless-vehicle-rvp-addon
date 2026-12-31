package org.ywzj.rvp.client.visual;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.ywzj.rvp.client.nuclear.RVP_NuclearShockwaveRenderer;
import org.ywzj.rvp.client.particle.RVP_NuclearExplosionParticle;
import org.ywzj.rvp.client.nuclear.RVP_NuclearVisualManager;
import org.ywzj.rvp.weapon.visual.api.RVP_VisualEffectEvent;
import org.ywzj.vehicle.particle.SmokeCloudOption;

import java.util.Optional;

/** 用本体烟云粒子绘制核爆的烟柱、云盖、云环及地表烟尘。 */
public final class RVP_NuclearExplosionEffect implements RVP_ClientVisualEffect {
    /** 将主云团分摊到 12 刻内生成，避免同一刻提交全部烟云。 */
    private static final int EMISSION_TICKS = 12;
    /** 晚于爆心 2 秒进入的事件仅补播尚未结束的地面波、球壳和声音。 */
    private static final int MAX_FIRST_CLOUD_AGE = 40;
    /** 本体进入核爆视觉时的参考半径，单位格。 */
    private static final float REFERENCE_RADIUS = 32.0F;
    /** 蘑菇云尺寸达到上限的爆炸半径，单位格。 */
    private static final float MAX_SCALED_RADIUS = 200.0F;
    /** RVP 烟柱和云盖在本体默认尺寸上的视觉放大倍率。 */
    private static final float CLOUD_SIZE_MULTIPLIER = 1.4F;
    /** 临时开关：改用本体 1.0.0 NuclearExplosionParticle 的 RVP 三倍时长版本；旧的烟云复制实现保留供对比回退。 */
    static final boolean USE_BASE_NUCLEAR_PARTICLE = true;

    /** 粒子和声音所属的客户端世界。 */
    private final ClientLevel level;
    /** 服务端权威爆心、种子和效果开关。 */
    private final RVP_VisualEffectEvent event;
    /** 只为本次蘑菇云使用的随机序列。 */
    private final RandomSource random;
    /** 本体蘑菇云烟柱高度与云盖半径。 */
    private final MushroomSize size;
    /** 本体粒子量公式采用的爆炸半径，单位格。 */
    private final float cappedExplosionRadius;
    /** 距离、粒子选项和事件密度合并后的粒子预算倍率。 */
    private final float density;
    /** 声音从爆心传播至玩家。负数表示静音或已经播放。 */
    private int soundArrival;
    /** 沿地表推进并在外缘留下烟尘的冲击波。 */
    private final RVP_NuclearGroundWave groundWave;
    /** 自爆炸以来经过的 Tick。 */
    private int age;
    /** 已完成的粒子生成批次数。 */
    private int emissionTick;
    /** 波面只在收到爆炸事件后的第一刻启动一次。 */
    private boolean waveStarted;

    private RVP_NuclearExplosionEffect(ClientLevel level, RVP_VisualEffectEvent event) {
        this.level = level;
        this.event = event;
        random = RandomSource.create(event.seed());
        age = (int) Mth.clamp(level.getGameTime() - event.startGameTime(), 0L, 1200L);
        cappedExplosionRadius = Mth.clamp(event.baseExplosionRadius(), 1.0F, MAX_SCALED_RADIUS);
        // 调用本类尺寸公式，根据本体的原始云盖和烟柱比例设置视觉范围。
        size = mushroomSize(cappedExplosionRadius);
        emissionTick = USE_BASE_NUCLEAR_PARTICLE || age > MAX_FIRST_CLOUD_AGE ? EMISSION_TICKS : 0;
        Minecraft minecraft = Minecraft.getInstance();
        double distance = minecraft.gameRenderer.getMainCamera().getPosition().distanceTo(event.position());
        float particleSetting = switch (minecraft.options.particles().get()) {
            case ALL -> 1.0F;
            case DECREASED -> 0.70F;
            case MINIMAL -> 0.40F;
        };
        density = Mth.clamp(event.density(), 0.0F, 1.0F) * particleSetting
                * (distance > 512.0D ? 0.55F : distance > 256.0D ? 0.80F : 1.0F);
        // 调用地面波实例，复用主云团的视觉基准并按实际地表生成烟环。
        groundWave = new RVP_NuclearGroundWave(level, event.position(), cappedExplosionRadius * CLOUD_SIZE_MULTIPLIER,
                density, event.seed());
        double listenerDistance = minecraft.player == null ? distance
                : minecraft.player.position().distanceTo(event.position());
        soundArrival = event.sound() ? RVP_NuclearVisualManager.nuclearSoundDelay(listenerDistance) : -1;
        playSoundIfDue();
    }

    /** 由客户端视觉分派器按公共事件 ID 调用。 */
    public static Optional<RVP_ClientVisualEffect> create(ClientLevel level, RVP_VisualEffectEvent event) {
        if (event.baseExplosionRadius() <= 0.0F) {
            return Optional.empty();
        }
        RVP_NuclearExplosionEffect effect = new RVP_NuclearExplosionEffect(level, event);
        if (USE_BASE_NUCLEAR_PARTICLE) {
            Vec3 pos = event.position();
            Minecraft.getInstance().particleEngine.add(new RVP_NuclearExplosionParticle(
                    level, pos.x, pos.y, pos.z, event.baseExplosionRadius(), effect.age));
        }
        return Optional.of(effect);
    }

    @Override
    public void tick() {
        if (!waveStarted) {
            // 调用原 HBM 折射球壳，生命周期由其渲染器管理。
            RVP_NuclearShockwaveRenderer.spawn(level, event.position(), age, event.seed(), event.shake());
            waveStarted = true;
        }
        if (emissionTick < EMISSION_TICKS) {
            // 按本体各层密度分批发射，云盖下沿另有一道可见的卷烟环。
            emitStem(batchCount(CloudLayer.STEM.particleCount(cappedExplosionRadius)));
            emitCap(batchCount(CloudLayer.CAP.particleCount(cappedExplosionRadius)));
            emitCollar();
            emitFallout(batchCount(CloudLayer.FALLOUT.particleCount(cappedExplosionRadius)));
            emissionTick++;
        }
        // 调用独立地面波时序推进，即使主云已经发完，地表波也会走完扩张过程。
        if (!USE_BASE_NUCLEAR_PARTICLE) {
            groundWave.tick(age);
        }
        age++;
        playSoundIfDue();
    }

    private void playSoundIfDue() {
        if (soundArrival < 0 || age < soundArrival) return;
        soundArrival = -1;
        if (Minecraft.getInstance().level == level) {
            RVP_NuclearVisualManager.playNuclearSound(level, event.position());
        }
    }

    private int batchCount(int maximum) {
        int total = Math.round(maximum * density);
        return total * (emissionTick + 1) / EMISSION_TICKS - total * emissionTick / EMISSION_TICKS;
    }

    private void emitStem(int count) {
        for (int i = 0; i < count; i++) {
            double angle = angle();
            double radial = size.capRadius() * 0.22D * Math.sqrt(random.nextDouble());
            double height = random.nextDouble();
            float heat = random.nextFloat();
            addSmoke(angle, radial, size.stemHeight() * (height * 1.04D - 0.17D),
                    0.03D + random.nextDouble() * 0.08D, 0.18D + (1.0D - height) * 0.45D,
                    0.45F + heat * 0.35F, 0.24F + heat * 0.12F, 0.12F,
                    0.08F + heat * 0.12F, CloudLayer.STEM.lifetime(random),
                    5.0F + heat * 2.8F, -0.004F);
        }
    }

    private void emitCap(int count) {
        for (int i = 0; i < count; i++) {
            double angle = angle();
            double fill = Math.sqrt(random.nextDouble());
            double height = size.stemHeight()
                    + size.capRadius() * ((random.nextDouble() - 0.5D) * 0.35D + (1.0D - fill) * 0.22D);
            float heat = random.nextFloat();
            addSmoke(angle, size.capRadius() * fill, height, 0.22D + fill * 0.12D, 0.06D + (1.0D - fill) * 0.18D,
                    0.45F + heat * 0.45F, 0.24F + heat * 0.18F, 0.12F + heat * 0.04F,
                    0.06F + heat * 0.08F, CloudLayer.CAP.lifetime(random), 7.0F + heat * 4.5F, -0.002F);
        }
    }

    private void emitCollar() {
        int total = Math.round(CloudLayer.COLLAR.particleCount(cappedExplosionRadius) * density);
        int first = total * emissionTick / EMISSION_TICKS;
        int end = total * (emissionTick + 1) / EMISSION_TICKS;
        for (int i = first; i < end; i++) {
            // 沿整周均匀布点，再用环面截面偏移塑造云盖下翻的厚度。
            double azimuth = 2.0D * Math.PI * (i + random.nextDouble()) / total;
            double roll = angle();
            double radial = size.capRadius() * (0.68D + 0.12D * Math.cos(roll));
            double height = size.stemHeight() * 0.74D + size.capRadius() * 0.09D * Math.sin(roll);
            float shade = 0.24F + random.nextFloat() * 0.13F;
            addSmoke(azimuth, radial, height, 0.06D + 0.04D * Math.cos(roll), 0.025D + 0.045D * Math.sin(roll),
                    shade, shade * 0.83F, shade * 0.70F, 0.04F, CloudLayer.COLLAR.lifetime(random),
                    4.5F + random.nextFloat() * 2.5F, 0.0004F);
        }
    }

    private void emitFallout(int count) {
        for (int i = 0; i < count; i++) {
            double angle = angle();
            double radial = size.capRadius() * (0.6D + random.nextDouble() * 0.55D);
            double height = size.stemHeight() * 0.82D + (random.nextDouble() - 0.5D) * size.capRadius() * 0.3D;
            float shade = 0.14F + random.nextFloat() * 0.16F;
            addSmoke(angle, radial, height, 0.03D + random.nextDouble() * 0.06D,
                    -0.02D - random.nextDouble() * 0.05D,
                    shade, shade, shade, 0.02F, CloudLayer.FALLOUT.lifetime(random),
                    4.5F + random.nextFloat() * 2.5F, 0.002F);
        }
    }

    private double angle() {
        return random.nextDouble() * Math.PI * 2.0D;
    }

    /** 调用本体烟雾粒子选项和原版客户端粒子引擎，按每层的分布生成烟云。 */
    private void addSmoke(double angle, double radial, double height, double outward, double upward,
                          float red, float green, float blue, float end, int life, float spriteSize, float gravity) {
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        Vec3 center = event.position();
        var smoke = new SmokeCloudOption(red, green, blue, end, end, end, life,
                spriteSize * size.spriteScale(), gravity);
        level.addParticle(smoke, true, center.x + cos * radial, center.y + height, center.z + sin * radial,
                cos * outward * size.spriteScale(), upward * size.spriteScale(), sin * outward * size.spriteScale());
    }

    /** 调用本体云柱比例并增加整体视觉基准，小半径保留连续缩放。 */
    static MushroomSize mushroomSize(float explosionRadius) {
        float radius = Mth.clamp(explosionRadius, 1.0F, MAX_SCALED_RADIUS);
        float shapeRadius = Math.max(radius, REFERENCE_RADIUS);
        float scale = CLOUD_SIZE_MULTIPLIER * Math.min(1.0F, radius / REFERENCE_RADIUS);
        float height = Math.min(28.0F + shapeRadius * 0.35F, 72.0F) * scale;
        float cap = Math.min(12.0F + shapeRadius * 0.45F, 60.0F) * scale;
        return new MushroomSize(height, cap, scale);
    }

    /** 烟柱高度、云盖半径均以格计，spriteScale 为粒径及速度倍率。 */
    record MushroomSize(float stemHeight, float capRadius, float spriteScale) {}

    /** 各烟云层的粒子量与寿命，主烟云采用本体的寿命范围。 */
    enum CloudLayer {
        STEM(180, 1.4F, 420, 350, 200),
        CAP(320, 2.3F, 720, 550, 250),
        COLLAR(100, 0.55F, 184, 450, 200),
        FALLOUT(120, 1.0F, 260, 450, 200);

        /** 参考公式的起始粒子数。 */
        private final int baseCount;
        /** 爆炸半径每增加一格补充的粒子数。 */
        private final float countPerBlock;
        /** 该层的粒子数上限。 */
        private final int maxCount;
        /** 最短粒子寿命，单位刻。 */
        private final int minimumLifetime;
        /** 粒子寿命的随机范围，单位刻。 */
        private final int lifetimeVariance;

        CloudLayer(int baseCount, float countPerBlock, int maxCount, int minimumLifetime, int lifetimeVariance) {
            this.baseCount = baseCount;
            this.countPerBlock = countPerBlock;
            this.maxCount = maxCount;
            this.minimumLifetime = minimumLifetime;
            this.lifetimeVariance = lifetimeVariance;
        }

        int particleCount(float radius) {
            return Math.min(maxCount, baseCount + (int) (radius * countPerBlock));
        }

        int lifetime(RandomSource source) {
            return minimumLifetime + source.nextInt(lifetimeVariance);
        }
    }

    @Override
    public void render(RenderLevelStageEvent event) {
        // 烟云由本体粒子引擎绘制，球壳由独立 HBM 渲染器绘制。
    }

    @Override
    public boolean isFinished() {
        // 地面波结束后，已生成的长寿命烟云由本体粒子引擎继续推进。
        return emissionTick >= EMISSION_TICKS && (USE_BASE_NUCLEAR_PARTICLE || groundWave.isFinished(age))
                && (soundArrival < 0 || Minecraft.getInstance().level != level);
    }

    @Override
    public void close() {
        soundArrival = -1;
    }
}
