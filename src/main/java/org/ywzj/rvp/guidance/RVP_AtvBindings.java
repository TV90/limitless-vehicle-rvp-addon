package org.ywzj.rvp.guidance;

import com.google.gson.JsonElement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.player.Player;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.*;

/** 装订识别游戏注册类型。缩略图、实体实例和玩家名均不写入存档。 */
public final class RVP_AtvBindings {
    public static final int DEFAULT = 3, MAX = 32;
    private static final String STORAGE = "ywzj_rvp:atv_models";
    private RVP_AtvBindings() {}

    /** 两个注册表即使有同名条目也不能互相匹配。 */
    public record Key(boolean vehicle, ResourceLocation id) {
        public Key { Objects.requireNonNull(id); }

        public boolean available() {
            return vehicle ? CommonAssetsManager.vehicleDataManager().getVehicleData(id).isPresent()
                    : BuiltInRegistries.ENTITY_TYPE.getOptional(id).filter(RVP_AtvBindings::isCreature).isPresent();
        }
    }

    public static boolean isCreature(EntityType<?> type) {
        // 普通生物由生成分类确定。杂项中另有村民、傀儡和模组生物，用注册属性补齐。
        return type != null && type != EntityType.PLAYER && type != EntityType.ARMOR_STAND
                && (type.getCategory() != MobCategory.MISC || DefaultAttributes.hasSupplier(type));
    }

    public static Key key(Entity entity) {
        if (entity instanceof AbstractVehicle vehicle && vehicle.getVehicleId() != null)
            return new Key(true, vehicle.getVehicleId());
        // 扫描中已有真实的 LivingEntity，无需反复访问默认属性表。
        if (entity instanceof LivingEntity && !(entity instanceof Player) && entity.getType() != null
                && entity.getType() != EntityType.ARMOR_STAND && entity.getType() != EntityType.PLAYER)
            return new Key(false, BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
        return null;
    }

    public static int limit(ResourceLocation vehicle) {
        return parseLimit(RVP_VehicleExtendedConfigManager.INSTANCE.getRawVehicleJson().get(vehicle));
    }

    static int parseLimit(JsonElement json) {
        if (json == null || !json.isJsonObject()) return DEFAULT;
        var value = json.getAsJsonObject().get("rvp_atv_binding_limit");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return DEFAULT;
        double n = value.getAsDouble();
        return n >= 1 && n == Math.rint(n) ? (int)Math.min(n, MAX) : DEFAULT;
    }

    /** 重复装订不改变顺序。只有超出容量才从最早的条目开始替换。 */
    public static List<Key> normalize(Collection<Key> input, int limit) {
        var keys = new ArrayList<>(new LinkedHashSet<>(input));
        return List.copyOf(keys.subList(Math.max(0, keys.size() - limit), keys.size()));
    }

    public static ListTag encode(Collection<Key> keys) {
        var out = new ListTag();
        for (var key : keys) {
            var entry = new CompoundTag();
            entry.putBoolean("vehicle", key.vehicle());
            entry.putString("id", key.id().toString());
            out.add(entry);
        }
        return out;
    }

    public static List<Key> decode(ListTag tags) {
        var out = new ArrayList<Key>();
        for (int i = 0; i < Math.min(MAX, tags.size()); i++) {
            var tag = tags.getCompound(i);
            var id = ResourceLocation.tryParse(tag.getString("id"));
            if (id != null) out.add(new Key(tag.getBoolean("vehicle"), id));
        }
        return normalize(out, MAX);
    }

    /** 跟随玩家存档，按载具型号隔离，同型号换车、重连及重生均保留。 */
    public static List<Key> read(ServerPlayer player, ResourceLocation vehicle) {
        var storage = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(STORAGE);
        var keys = decode(storage.getList(vehicle.toString(), Tag.TAG_COMPOUND));
        return normalize(keys.stream().filter(Key::available).toList(), limit(vehicle));
    }

    public static void write(ServerPlayer player, ResourceLocation vehicle, List<Key> keys) {
        var root = player.getPersistentData();
        var persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        var storage = persisted.getCompound(STORAGE);
        if (keys.isEmpty()) storage.remove(vehicle.toString());
        else storage.put(vehicle.toString(), encode(normalize(keys, limit(vehicle))));
        persisted.put(STORAGE, storage);
        root.put(Player.PERSISTED_NBT_TAG, persisted);
    }
}
