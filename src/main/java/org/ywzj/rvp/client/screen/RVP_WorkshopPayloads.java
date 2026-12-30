package org.ywzj.rvp.client.screen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import org.joml.Quaternionf;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 工坊弹体展位的可选规则。读取当前车辆的 display，不扫描整个载具包。 */
final class RVP_WorkshopPayloads {
    // 资源重载后废弃旧的显示对象、模型和规则。打开的工坊在下一帧重新取用。
    static int revision;

    /** display 指向武器显示资源；倍率默认 1，三个角度是竖立前的模型局部修正，单位为度。 */
    record Rule(ResourceLocation display, float scale, float x, float y, float z, boolean autoRotate) {
        Quaternionf upright() {
            float rad = (float) Math.PI / 180f;
            // 武器显示模型沿 +Z 指向前方。先修正模型轴，再将头部转到 +Y。
            return new Quaternionf().rotationX(-90 * rad).rotateXYZ(x * rad, y * rad, z * rad);
        }
    }

    private RVP_WorkshopPayloads() {}

    static Map<ResourceLocation, Rule> read(ResourceManager resources, ResourceLocation vehicle) {
        var file = FileToIdConverter.json("display/vehicle").idToFile(vehicle);
        var resource = resources.getResource(file);
        if (resource.isEmpty()) return Map.of();
        try (var reader = resource.get().openAsReader()) {
            return parse(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("无法读取 {} 的工坊弹体展示配置: {}", file, error.getMessage());
            return Map.of();
        }
    }

    static Map<ResourceLocation, Rule> parse(JsonObject root) {
        if (!root.has("workshop_payloads")) return Map.of();
        var result = new HashMap<ResourceLocation, Rule>();
        for (var entry : root.getAsJsonArray("workshop_payloads")) {
            try {
                var row = entry.getAsJsonObject();
                var weapon = Objects.requireNonNull(ResourceLocation.tryParse(GsonHelper.getAsString(row, "weapon")));
                var display = row.has("display")
                        ? Objects.requireNonNull(ResourceLocation.tryParse(GsonHelper.getAsString(row, "display"))) : weapon;
                float scale = GsonHelper.getAsFloat(row, "scale", 1);
                float x = 0, y = 0, z = 0;
                if (row.has("rotation")) {
                    var r = row.getAsJsonArray("rotation");
                    if (r.size() != 3) throw new IllegalArgumentException("rotation 需要三个角度");
                    x = r.get(0).getAsFloat();
                    y = r.get(1).getAsFloat();
                    z = r.get(2).getAsFloat();
                }
                if (!Float.isFinite(scale) || scale <= 0 || !Float.isFinite(x)
                        || !Float.isFinite(y) || !Float.isFinite(z)) throw new IllegalArgumentException("无效的展示变换");
                result.put(weapon, new Rule(display, scale, x, y, z, GsonHelper.getAsBoolean(row, "auto_rotate", true)));
            } catch (RuntimeException error) {
                LogUtils.getLogger().warn("跳过无效的工坊弹体展示项 {}: {}", entry, error.getMessage());
            }
        }
        return Map.copyOf(result);
    }
}
