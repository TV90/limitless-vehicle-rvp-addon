package org.ywzj.rvp.config;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import org.apache.commons.lang3.tuple.Pair;
import org.ywzj.rvp.RVP_MOD;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class RVP_Config {

    private static RVP_Config INSTANCE;
    /** 服务端配置规范，用于识别本文件的加载和重载事件。 */
    private static ForgeConfigSpec SPEC;

    private final ForgeConfigSpec.ConfigValue<List<? extends String>> craterDepthRules;

    private final ForgeConfigSpec.BooleanValue forceImmediateExplosionDestruction;

    private final ForgeConfigSpec.DoubleValue hitlTvBreakLockTargetSpeedKph;

    /** 多人服是否允许在玩家实际视距外显示离地 25 格及以下的载具，默认 false。 */
    private final ForgeConfigSpec.BooleanValue allowVehiclesBeyondViewDistance;

    /** 地面载具可立即碾碎的方块 ID 和 #方块标签，默认包含全部树叶。 */
    private final ForgeConfigSpec.ConfigValue<List<? extends String>> vehicleCrushBlocks;
    /** 当前服务端配置解析后的白名单，供碰撞事件直接读取。 */
    private volatile VehicleCrushWhitelist vehicleCrushWhitelist = VehicleCrushWhitelist.EMPTY;

    /** Parsed cache: sorted by maxRadius ascending. */
    private volatile List<CraterRule> parsedRules = List.of();

    public RVP_Config(ForgeConfigSpec.Builder builder) {
        builder.push("explosion");

        forceImmediateExplosionDestruction = builder
                .comment(
                        "Force RVP projectile explosions to always use the vanilla-style immediate",
                        "destruction path (GridCollectionTask + destroyBlocksImmediately), even when",
                        "the radius exceeds the base mod's 32-block threshold that would normally",
                        "switch to the batched nuclear path (SphericalCollectionTask: split-tick",
                        "scorch-transforming block replacement + sustained multi-tick server load).",
                        "true (default): RVP projectile explosions never enter the batched path;",
                        "false: vanilla threshold behavior.",
                        "Only affects explosions triggered by RVP projectile triggerExplosion."
                )
                .define("forceImmediateExplosionDestruction", true);

        // [RVP] eraMaxIncidenceAngle 已于 2026-10-21 撤销：入射角上界改为载具侧
        // rvp_max_incidence_angle（见 RVP_VehicleExtendedConfigManager），且跳弹判定同受约束。

        builder.push("guidance");

        // HITL 电视制导速度脱锁反制（2026-09-21 用户需求）：被锁定实体速度超过该阈值（km/h）
        // 时立即脱锁，锁定位置冻结为最后一次持续跟踪的坐标；操作手可重新锁定，但再锁超速目标
        // 仍会立刻脱锁。0 = 关闭该反制（维持旧行为：可无限跟踪任意速度目标）。
        hitlTvBreakLockTargetSpeedKph = builder
                .comment(
                        "HITL TV guidance break-lock countermeasure: when the locked entity's speed",
                        "exceeds this threshold (km/h), the missile breaks lock immediately and its",
                        "aim point freezes at the last continuously tracked position. The operator",
                        "can keep controlling and re-lock, but re-locking a target above the speed",
                        "breaks lock again right away.",
                        "0 = disable (old behavior: track targets at any speed).",
                        "Default: 72 (equals 1 block/tick)"
                )
                .defineInRange("hitlTvBreakLockTargetSpeedKph", 72.0D, 0.0D, 10000.0D);

        builder.pop();

        craterDepthRules = builder
                .comment(
                        "Crater depth limits: how many layers below the explosion center blocks can be destroyed.",
                        "Each entry format: \"maxRadius:maxDepth\"",
                        "maxRadius = explosion radius threshold (blocks),",
                        "maxDepth  = max block layers below center Y that can be broken (0 = surface only).",
                        "Entries are sorted by maxRadius automatically on load.",
                        "Examples:",
                        "  [\"5:0\", \"15:1\", \"35:2\", \"65:3\", \"100:4\", \"9999:5\"]",
                        "  Empty list = no limit (vanilla behavior)."
                )
                .defineListAllowEmpty(
                        Collections.singletonList("craterDepthRules"),
                        () -> List.of("5:0", "15:1", "35:2", "65:3", "100:4", "9999:5"),
                        o -> o instanceof String s && s.matches("\\d+:\\d+")
                );

        builder.pop();

        builder.push("remoteVehicleRendering");
        allowVehiclesBeyondViewDistance = builder
                .comment("多人游戏是否允许离地 25 格及以下的载具显示超出玩家实际视距。默认 false。",
                        "实际视距取客户端渲染视距与服务端视距中较小值；安装 DH 也不能绕过。",
                        "false：视距外仅允许离地超过 25 格的载具；true：放开此高度限制。两者均受客户端显示偏好约束。",
                        "未开放 LAN 的普通单人世界不受服务端默认值钳制。")
                .define("allowBeyondViewDistance", false);
        builder.pop();

        builder.push("vehicleCollision");
        vehicleCrushBlocks = builder
                .comment("轮式和履带式载具与白名单中的方块发生碰撞时立即碾碎方块，不生成掉落物。",
                        "支持方块 ID（如 minecraft:glass）和 #方块标签（如 #minecraft:leaves）。",
                        "默认包含树叶、铁栏杆、木栅栏、墙和铁活板门。填 [] 可关闭。")
                .defineListAllowEmpty(List.of("blockWhitelist"), () -> List.of(
                                "#minecraft:leaves", "minecraft:iron_bars", "#minecraft:wooden_fences",
                                "#minecraft:walls", "minecraft:iron_trapdoor"),
                        value -> value instanceof String entry && crushBlockId(entry) != null);
        builder.pop();
    }

    /** 获取服务端当前生效的碾压方块白名单。 */
    public static VehicleCrushWhitelist getVehicleCrushWhitelist() {
        return INSTANCE == null ? VehicleCrushWhitelist.EMPTY : INSTANCE.vehicleCrushWhitelist;
    }

    /** 仅在本服务端配置加载或重载时解析白名单，避免逐接触点解析字符串。 */
    @SubscribeEvent
    public static void onConfigEvent(ModConfigEvent event) {
        if (INSTANCE == null || event.getConfig().getSpec() != SPEC) {
            return;
        }
        if (event instanceof ModConfigEvent.Loading || event instanceof ModConfigEvent.Reloading) {
            Set<ResourceLocation> blocks = new HashSet<>();
            Set<TagKey<Block>> tags = new HashSet<>();
            for (String entry : INSTANCE.vehicleCrushBlocks.get()) {
                ResourceLocation id = crushBlockId(entry);
                if (id == null) {
                    continue;
                }
                if (entry.trim().startsWith("#")) {
                    tags.add(TagKey.create(Registries.BLOCK, id));
                } else {
                    blocks.add(id);
                }
            }
            INSTANCE.vehicleCrushWhitelist = new VehicleCrushWhitelist(Set.copyOf(blocks), Set.copyOf(tags));
        } else if (event instanceof ModConfigEvent.Unloading) {
            INSTANCE.vehicleCrushWhitelist = VehicleCrushWhitelist.EMPTY;
        }
    }

    /** 解析方块 ID 或方块标签 ID。 */
    private static ResourceLocation crushBlockId(String entry) {
        String token = entry.trim();
        String id = token.startsWith("#") ? token.substring(1) : token;
        return id.isEmpty() ? null : ResourceLocation.tryParse(id);
    }

    /** 返回多人服低空超视距载具显示许可。 */
    public static boolean allowsVehiclesBeyondViewDistance() {
        return INSTANCE != null && INSTANCE.allowVehiclesBeyondViewDistance.get();
    }

    private CraterRule toRule(String entry) {
        String[] parts = entry.split(":");
        return new CraterRule(
                Float.parseFloat(parts[0]),
                Integer.parseInt(parts[1])
        );
    }

    private synchronized void ensureParsed() {
        if (!parsedRules.isEmpty()) {
            return;
        }
        List<String> raw = new ArrayList<>(craterDepthRules.get());
        List<CraterRule> rules = new ArrayList<>(raw.size());
        for (String s : raw) {
            rules.add(toRule(s));
        }
        rules.sort(Comparator.comparingDouble(CraterRule::maxRadius));
        parsedRules = List.copyOf(rules);
    }

    /** Call this after config reload to flush cache. */
    public static synchronized void invalidateCache() {
        if (INSTANCE != null) {
            INSTANCE.parsedRules = List.of();
        }
    }

    /**
     * Returns max depth (layers below center Y) allowed for the given explosion radius.
     * Returns -1 if no limit applies (no rules configured).
     */
    public static int getMaxDepthForRadius(float radius) {        RVP_Config cfg = INSTANCE;
        if (cfg == null) {
            return -1;
        }
        cfg.ensureParsed();
        List<CraterRule> rules = cfg.parsedRules;
        if (rules.isEmpty()) {
            return -1;
        }
        for (CraterRule rule : rules) {
            if (radius <= rule.maxRadius()) {
                return rule.maxDepth();
            }
        }
        // If radius exceeds the last rule's threshold, return the last rule's depth
        return rules.get(rules.size() - 1).maxDepth();
    }

    /**
     * RVP 弹体爆炸是否强制走即时破坏路径（true = 半径 &gt; 32 也不进本体核爆炸批量路径）。
     * 高频调用（mixin 常量修改处每条射线判定），直接读缓存的 ConfigValue。
     */
    public static boolean isForceImmediateExplosionDestruction() {
        RVP_Config cfg = INSTANCE;
        return cfg != null && cfg.forceImmediateExplosionDestruction.get();
    }

    // getEraMaxIncidenceAngle 已于 2026-10-21 随 eraMaxIncidenceAngle 配置项一并撤销，
    // 入射角上界改为载具侧 rvp_max_incidence_angle（RVP_VehicleExtendedConfigManager.getMaxIncidenceAngle）。

    /**
     * HITL 电视制导速度脱锁阈值（km/h）：被锁实体速度超过该值即脱锁并冻结跟踪点。
     * 返回 0 表示关闭该反制。速度换算：格/tick × 72 = km/h（72 kph = 1 格/tick）。
     */
    public static float getHitlTvBreakLockTargetSpeedKph() {
        RVP_Config cfg = INSTANCE;
        return cfg != null ? cfg.hitlTvBreakLockTargetSpeedKph.get().floatValue() : 72.0F;
    }

    /** Register the server config. Must be called from mod constructor. */
    public static void register(ModLoadingContext context) {
        Pair<RVP_Config, ForgeConfigSpec> specPair =
                new ForgeConfigSpec.Builder().configure(RVP_Config::new);
        INSTANCE = specPair.getLeft();
        SPEC = specPair.getRight();
        context.registerConfig(ModConfig.Type.SERVER, SPEC, "ywzj_rvp-server.toml");
    }

    /**
     * 碾压方块白名单。blocks 为显式方块 ID，tags 为随数据包重载更新的方块标签。
     */
    public record VehicleCrushWhitelist(Set<ResourceLocation> blocks, Set<TagKey<Block>> tags) {
        /** 配置未加载或禁用时使用的空白名单。 */
        private static final VehicleCrushWhitelist EMPTY = new VehicleCrushWhitelist(Set.of(), Set.of());

        public boolean isEmpty() {
            return blocks.isEmpty() && tags.isEmpty();
        }

        public boolean matches(BlockState state) {
            if (!blocks.isEmpty() && blocks.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) {
                return true;
            }
            for (TagKey<Block> tag : tags) {
                if (state.is(tag)) {
                    return true;
                }
            }
            return false;
        }
    }

    private record CraterRule(float maxRadius, int maxDepth) {
    }
}
