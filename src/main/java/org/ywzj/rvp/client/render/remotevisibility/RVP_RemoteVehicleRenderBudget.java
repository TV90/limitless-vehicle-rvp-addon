package org.ywzj.rvp.client.render.remotevisibility;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/** 远距载具的纯数值稳定预算器，不读取或创建任何模型资源。 */
public final class RVP_RemoteVehicleRenderBudget {
    /** 屏幕贡献降序、距离升序、实体 ID 升序的稳定优先级。 */
    private static final Comparator<Candidate> PRIORITY = Comparator
            .comparingDouble(Candidate::screenContribution).reversed()
            .thenComparingDouble(Candidate::distanceSquared)
            .thenComparingInt(Candidate::entityId);

    private RVP_RemoteVehicleRenderBudget() {
    }

    /** 已写回或已让真实实体让位的首轮项必须保留，其余首轮项按原有顺序使用补画剩下的名额。 */
    static List<Candidate> retainEarly(List<Candidate> early, List<Candidate> locked,
                                        List<Candidate> extra, int maxTotal, int maxHighModels) {
        if (locked.size() == early.size()) return early;
        int slots = maxTotal - extra.size() - locked.size();
        for (Candidate item : extra) if (item.fallbackHighModel()) maxHighModels--;
        for (Candidate item : locked) if (item.fallbackHighModel()) maxHighModels--;
        var fixed = Set.copyOf(locked);
        var retained = new ArrayList<Candidate>(early.size());
        for (Candidate item : early) {
            if (fixed.contains(item)) {
                retained.add(item);
            } else if (slots > 0 && (!item.fallbackHighModel() || maxHighModels > 0)) {
                retained.add(item);
                slots--;
                if (item.fallbackHighModel()) maxHighModels--;
            }
        }
        return retained;
    }

    /** 补画只使用本帧剩余名额，已经接管的目标不能被再次排序挤出。 */
    static List<Candidate> selectRemaining(List<Candidate> candidates, List<Candidate> reserved,
                                           int maxTotal, int maxHighModels) {
        // 纯数值候选已经完成资源判断。
        return selectReady(candidates, reserved, maxTotal, maxHighModels, UnaryOperator.identity());
    }

    /** 纯数值候选沿用同一排序、总量和高模上限。 */
    public static List<Candidate> select(List<Candidate> candidates, int maxTotal, int maxFallbackHighModels) {
        return selectRemaining(candidates, List.of(), maxTotal, maxFallbackHighModels);
    }

    /** 按优先级逐个解析实际绘制来源，未就绪项不占名额，预算满后不再解析模型。 */
    static List<Candidate> selectReady(List<Candidate> candidates, List<Candidate> reserved,
                                       int maxTotal, int maxFallbackHighModels, UnaryOperator<Candidate> resolve) {
        maxTotal -= reserved.size();
        for (Candidate candidate : reserved) {
            if (candidate.fallbackHighModel()) maxFallbackHighModels--;
        }
        if (candidates.isEmpty() || maxTotal <= 0) {
            return List.of();
        }
        int totalLimit = Math.max(0, maxTotal);
        int fallbackLimit = Math.max(0, Math.min(maxFallbackHighModels, totalLimit));
        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.sort(PRIORITY);

        List<Candidate> selected = new ArrayList<>(Math.min(totalLimit, sorted.size()));
        int fallbackCount = 0;
        for (Candidate item : sorted) {
            if (selected.size() >= totalLimit) {
                break;
            }
            Candidate candidate = resolve.apply(item);
            if (candidate == null || candidate.fallbackHighModel && fallbackCount >= fallbackLimit) {
                continue;
            }
            selected.add(candidate);
            if (candidate.fallbackHighModel) {
                fallbackCount++;
            }
        }
        return List.copyOf(selected);
    }

    /**
     * 已通过距离和视锥初筛的纯数值候选。
     *
     * @param entityId 服务端实体 ID，用作最终稳定排序键
     * @param distanceSquared 相机三维距离平方
     * @param screenContribution 结构尺寸相对距离得到的屏幕贡献分数
     * @param fallbackHighModel 本帧是否实际使用基础高模
     */
    public record Candidate(int entityId, double distanceSquared, double screenContribution,
                            boolean fallbackHighModel) {
    }
}
