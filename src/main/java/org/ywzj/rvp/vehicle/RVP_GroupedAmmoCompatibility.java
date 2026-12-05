package org.ywzj.rvp.vehicle;

import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 两个改装弹种组之间的对称互斥规则。 */
public final class RVP_GroupedAmmoCompatibility {

    private RVP_GroupedAmmoCompatibility() {}

    /** first 和 second 是两组弹药 ID，任一侧的弹药与另一侧的任一弹药互斥。 */
    public record Exclusion(Set<ResourceLocation> first, Set<ResourceLocation> second) {
        public Exclusion {
            first = Set.copyOf(first);
            second = Set.copyOf(second);
        }

        boolean excludes(ResourceLocation a, ResourceLocation b) {
            return first.contains(a) && second.contains(b) || first.contains(b) && second.contains(a);
        }
    }

    /** 合并槽首条武器数据的 rvp_ammo_exclusions，缺省时不限制配对。 */
    public static List<Exclusion> parse(@Nullable JsonElement json) {
        if (json == null || !json.isJsonArray()) {
            return List.of();
        }
        List<Exclusion> rules = new ArrayList<>();
        for (JsonElement entry : json.getAsJsonArray()) {
            if (!entry.isJsonObject()) {
                continue;
            }
            var rule = entry.getAsJsonObject();
            Set<ResourceLocation> first = parseIds(rule.get("first"));
            Set<ResourceLocation> second = parseIds(rule.get("second"));
            if (!first.isEmpty() && !second.isEmpty()) {
                rules.add(new Exclusion(first, second));
            }
        }
        return List.copyOf(rules);
    }

    private static Set<ResourceLocation> parseIds(@Nullable JsonElement json) {
        if (json == null || !json.isJsonArray()) {
            return Set.of();
        }
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        for (JsonElement entry : json.getAsJsonArray()) {
            if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                ResourceLocation id = ResourceLocation.tryParse(entry.getAsString());
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    /** 保留兼容的现有弹种，否则按槽内顺序选择首个兼容项。-1 表示本次改装无合法配对。 */
    public static int compatibleIndex(List<Exclusion> rules, ResourceLocation requested,
                                      List<ResourceLocation> candidates, int currentIndex) {
        if (currentIndex >= 0 && currentIndex < candidates.size()
                && allows(rules, requested, candidates.get(currentIndex))) {
            return currentIndex;
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (allows(rules, requested, candidates.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean allows(List<Exclusion> rules, ResourceLocation first, ResourceLocation second) {
        return first != null && second != null && rules.stream().noneMatch(rule -> rule.excludes(first, second));
    }
}
