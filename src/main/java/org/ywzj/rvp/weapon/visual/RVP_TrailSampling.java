package org.ywzj.rvp.weapon.visual;

/** 尾迹显示采样的纯数学部分，公共弹体可用，不引用物理客户端。 */
public final class RVP_TrailSampling {
    private RVP_TrailSampling() {}

    /**
     * 满额时沿用原来的两端点。减量时把整段等分，每格只取一个点；
     * 同一枚弹保持固定相位，相邻弹药按黄金分割错开，避免相邻两刻叠点与齐射横纹。
     */
    public static double fraction(int source, int index, int count, int requested) {
        if (count >= requested) return count <= 1 ? 1 : (double) index / (count - 1);
        double phase = ((source * 0x9e3779b9 >>> 8) + 0.5) / 16777216.0;
        return (index + phase) / count;
    }

    /** 仅在减量时按面积补偿视觉密度，限制近景面片大小，避免烟雾遮住瞄具。 */
    public static float size(int count, int requested, float limit) {
        if (count <= 0 || count >= requested) return 1;
        return (float) Math.min(limit, Math.sqrt((double) requested / count));
    }
}
