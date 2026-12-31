package org.ywzj.rvp.client.particle;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.util.ResourceScanner;

import java.util.HashMap;
import java.util.Map;

/** 载具 display 的 launch_cover_effects 为可选数组。未声明的载具不读模型、不加入事件匹配。 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class RVP_PodCoverLibrary extends SimplePreparableReloadListener<Map<ResourceLocation, RVP_PodCoverLibrary.Display>> {
    // 炮位 ID → 真实炮闩下标 → 独立盖骨。下标以载具部件数据为准，禁止多个规则覆盖同一出口。
    record Display(Map<String, Map<Integer, RVP_PodCoverMesh>> stations) {}
    // 客户端重载时整表替换，空表也清除上次资源包的规则。
    private static Map<ResourceLocation, Display> displays = Map.of();

    @SubscribeEvent
    public static void register(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new RVP_PodCoverLibrary());
    }

    static Display display(ResourceLocation id) {
        return displays.get(id);
    }

    static Map<Integer, RVP_PodCoverMesh> find(ResourceLocation id, String station) {
        Display display = displays.get(id);
        return display == null ? Map.of() : display.stations.getOrDefault(station, Map.of());
    }

    @Override
    protected Map<ResourceLocation, Display> prepare(ResourceManager manager, ProfilerFiller profiler) {
        // 与已有显示资源一致，由本体收集当前资源包栈内生效的 display。
        Map<ResourceLocation, JsonElement> all = ResourceScanner.scanDirectory(manager,
                FileToIdConverter.json("display/vehicle"), GsonUtil.GSON);
        Map<ResourceLocation, Display> loaded = new HashMap<>();
        for (var entry : all.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            var root = entry.getValue().getAsJsonObject();
            if (!root.has("launch_cover_effects")) continue;
            try {
                var id = java.util.Objects.requireNonNull(ResourceLocation.tryParse(root.get("model").getAsString()));
                var file = FileToIdConverter.json("models/bedrock").idToFile(id);
                try (var reader = manager.openAsReader(file)) {
                    var geometry = JsonParser.parseReader(reader).getAsJsonObject()
                            .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
                    loaded.put(entry.getKey(), bake(root, geometry));
                }
            } catch (Exception error) {
                LogUtils.getLogger().warn("载具 {} 未加载破盖效果: {}", entry.getKey(), error.getMessage());
            }
        }
        return Map.copyOf(loaded);
    }

    static Display bake(JsonObject root, JsonObject geometry) {
        var texture = java.util.Objects.requireNonNull(ResourceLocation.tryParse(root.get("texture").getAsString()));
        var description = geometry.getAsJsonObject("description");
        float width = description.get("texture_width").getAsFloat();
        float height = description.get("texture_height").getAsFloat();
        Map<String, JsonObject> bones = new HashMap<>();
        for (var element : geometry.getAsJsonArray("bones")) {
            var bone = element.getAsJsonObject();
            bones.put(bone.get("name").getAsString(), bone);
        }
        Map<String, Map<Integer, RVP_PodCoverMesh>> stations = new HashMap<>();
        for (var element : root.getAsJsonArray("launch_cover_effects")) {
            var rule = element.getAsJsonObject();
            String station = rule.get("part_unit").getAsString();
            var bolts = rule.getAsJsonArray("bolt_indices");
            var names = rule.getAsJsonArray("cover_bones");
            if (station.isBlank() || bolts.size() == 0 || bolts.size() != names.size())
                throw new IllegalArgumentException("part_unit 或出口与盖骨数量不匹配");
            boolean rectangle = switch (rule.get("shape").getAsString()) {
                case "circle" -> false;
                case "rectangle" -> true;
                default -> throw new IllegalArgumentException("shape 须为 circle 或 rectangle");
            };
            // 可选 front_axis 是盖骨在 Bedrock 模型空间的出口方向，不干预实时发射朝向。
            int front = switch (GsonHelper.getAsString(rule, "front_axis", "+z")) {
                case "+z" -> 1;
                case "-z" -> -1;
                default -> throw new IllegalArgumentException("front_axis 须为 +z 或 -z");
            };
            var map = stations.computeIfAbsent(station, k -> new HashMap<>());
            for (int i = 0; i < bolts.size(); i++) {
                int index = bolts.get(i).getAsBigDecimal().intValueExact();
                var name = names.get(i).getAsString();
                if (index < 0 || map.containsKey(index) || !bones.containsKey(name))
                    throw new IllegalArgumentException(station + " 出口或盖骨无效 " + index + " / " + name);
                map.put(index, RVP_PodCoverMesh.bake(bones.get(name), texture, rectangle, front, width, height));
            }
        }
        stations.replaceAll((key, value) -> Map.copyOf(value));
        return new Display(Map.copyOf(stations));
    }

    @Override
    protected void apply(Map<ResourceLocation, Display> loaded, ResourceManager manager, ProfilerFiller profiler) {
        RVP_PodCoverEffects.clear();
        displays = loaded;
    }
}
