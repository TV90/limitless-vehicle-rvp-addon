package org.ywzj.rvp.countermeasure;

import net.minecraft.util.RandomSource;

/** 热诱弹/箔条烟粒子按镜头距离降密的分档规则，近处保持原密度。 */
public final class RVP_CountermeasureParticleLod {

    private RVP_CountermeasureParticleLod() {}

    /** 距离平方（格²）对应的粒子生成概率：64/128/256 格内为 1/0.5/0.25，更远为 0.125。 */
    public static float density(double distanceSq) {
        if (!Double.isFinite(distanceSq) || distanceSq <= 64.0 * 64.0) {
            return 1.0F;
        }
        if (distanceSq <= 128.0 * 128.0) {
            return 0.5F;
        }
        if (distanceSq <= 256.0 * 256.0) {
            return 0.25F;
        }
        return 0.125F;
    }

    /** 按概率决定本次是否生成粒子；密度 1 时不消耗随机数，0 时直接跳过。 */
    public static boolean roll(float density, RandomSource random) {
        if (density >= 1.0F) {
            return true;
        }
        return density > 0.0F && random.nextFloat() < density;
    }
}
