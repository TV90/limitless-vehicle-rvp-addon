package org.ywzj.rvp.client.resource;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.JsonDataManager;
import org.ywzj.vehicle.util.ResourceScanner;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 每次资源重载独立建立清单，只延后有直接读取入口的模型。这里既不缓存实体，
 * 也不清理已烘焙的模型、贴图或远景代理，显示对象的生命周期仍由本体管理。
 */
public final class RVP_ModelScan {
    // 记录本轮分流数量，便于发现资源包覆盖或本体版本变化导致的回退。
    private static final Logger LOGGER = LogUtils.getLogger();
    // 范围限于随 RVP 分发的资源域，不按前缀猜测第三方包。
    private static final Set<String> PACKS = Set.of("rvp", "rvp_america", "rvp_asia", "rvp_eu",
            "rvp_fixed_weapons", "rvp_sponsor");
    // 这些显示类均有 RVP_DeferredVehicleModel 直接从资源管理器读取主模型的路径。
    private static final Set<String> TYPES = Set.of("ywzj_rvp:generic", "ywzj_rvp:tracked_vehicle",
            "ywzj_rvp:wheeled_vehicle", "ywzj_rvp:rotary_wing_vehicle", "ywzj_rvp:fixed_wing_vehicle");
    // 与本体的 Bedrock 主模型目录完全相同，动画与碰撞数据不参与。
    private static final String DIRECTORY = "models/bedrock";
    // 同一 ID 有任何必须立即取用的引用时，必须保留在本体清单。
    private final Set<ResourceLocation> required = new HashSet<>();
    // 本轮明确使用按需后端的主模型。
    private final Set<ResourceLocation> deferred = new HashSet<>();

    public static @Nullable Map<ResourceLocation, BedrockModelPOJO> prepare(JsonDataManager<?> loader,
                                                                           ResourceManager manager) {
        // 以本体注册的管理器实例为准，避免截获其他模组创建的同类型管理器。
        if (Boolean.getBoolean("ywzj_rvp.disableLazyModels") || loader.getDataClass() != BedrockModelPOJO.class
                || !"BedrockModelPojo".equals(loader.getMarker().getName())
                || loader.getAllData() != ClientAssetsManager.INSTANCE.getModels()) return null;

        long start = System.nanoTime();
        Map<ResourceLocation, Resource> eager = new LinkedHashMap<>();
        int total;
        try {
            RVP_ModelScan scan = new RVP_ModelScan();
            // 按当前资源优先级读取显示引用，包含其他包对 RVP 资源的引用。
            for (var entry : manager.listResources("display", id -> id.getPath().endsWith(".json")).entrySet()) {
                try (var reader = entry.getValue().openAsReader()) {
                    scan.index(entry.getKey(), entry.getValue().sourcePackId(), JsonParser.parseReader(reader).getAsJsonObject());
                }
            }
            var converter = FileToIdConverter.json(DIRECTORY);
            var files = converter.listMatchingResources(manager);
            total = files.size();
            for (var entry : files.entrySet()) {
                ResourceLocation file = entry.getKey();
                String source = entry.getValue().sourcePackId();
                // 直接按路径读取时也必须命中同一个来源。虚拟资源或覆盖包沿用本体加载。
                if (!scan.canDefer(converter.fileToId(file), source)
                        || manager.getResource(file).filter(r -> source.equals(r.sourcePackId())).isEmpty()) {
                    eager.put(file, entry.getValue());
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("RVP 模型引用检查失败，本次使用原始全量扫描", failure);
            return null;
        }
        LOGGER.info("RVP Bedrock scan: deferred={}, eager={}, indexMs={}", total - eager.size(), eager.size(),
                (System.nanoTime() - start) / 1_000_000);
        if (total == eager.size()) return null;

        // 复用本体解析器、线程池和解析错误处理，只替换本轮要提交的文件清单。
        return ResourceScanner.scanDirectory(manager, new FileToIdConverter(DIRECTORY, ".json") {
            @Override
            public Map<ResourceLocation, Resource> listMatchingResources(ResourceManager ignored) {
                return eager;
            }
        }, loader.getGson(), BedrockModelPOJO.class);
    }

    void index(ResourceLocation file, String source, JsonObject display) {
        // 挂架由 RVP_CustomMountRenderLogic 直接读取，不能把武器或船舶的显示当作此类挂架。
        boolean own = bundled(file.getNamespace(), source);
        boolean vehicle = own && file.getPath().startsWith("display/vehicle/")
                && TYPES.contains(string(display, "type")) && "rvp".equalsIgnoreCase(string(display, "bedrock_backend"));
        boolean pylon = own && file.getPath().startsWith("display/pylon/");
        for (var field : display.entrySet()) {
            if ("model".equals(field.getKey()) && (vehicle || pylon) && field.getValue().isJsonPrimitive()) {
                var model = ResourceLocation.tryParse(field.getValue().getAsString());
                if (model != null && (vehicle || mount(model))) {
                    deferred.add(model);
                    continue;
                }
            }
            // 轨道、座舱、尾焰、LOD 等嵌套模型及共享资源一律优先保留。
            protect(field.getValue(), field.getKey().contains("model"));
        }
    }

    private void protect(JsonElement value, boolean modelField) {
        if (value.isJsonObject()) {
            value.getAsJsonObject().entrySet().forEach(field ->
                    protect(field.getValue(), modelField || field.getKey().contains("model")));
        } else if (value.isJsonArray()) {
            value.getAsJsonArray().forEach(child -> protect(child, modelField));
        } else if (modelField && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            ResourceLocation id = ResourceLocation.tryParse(value.getAsString());
            if (id != null) required.add(id);
        }
    }

    boolean canDefer(ResourceLocation model, String source) {
        // 专用挂架目录也包含仅由载具数据引用、没有单独显示文件的挂架。
        return bundled(model.getNamespace(), source) && !required.contains(model)
                && (deferred.contains(model) || mount(model));
    }

    private static boolean mount(ResourceLocation model) {
        return model.getPath().startsWith("entity/weapon_mount/");
    }

    /** 只接管随 RVP 发布的资源，服务器或第三方覆盖的同名文件沿用原生命周期。 */
    public static boolean bundled(String namespace, String source) {
        return PACKS.contains(namespace) && (source.equals(namespace) || source.equals("ywzj_vehicle_resources_" + namespace));
    }

    private static String string(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : "";
    }
}
