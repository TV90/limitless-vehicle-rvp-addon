package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.BoneIndexProvider;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.animation.BedrockAnimation;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockAnimationFile;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.client.resource.RVP_ModelScan;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplayPojo;
import org.ywzj.vehicle.client.resource.vehicle.SpecialBoneEffect;
import org.ywzj.vehicle.client.resource.vehicle.TrackedVehicleDisplayPojo;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplayPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** 保留资源入口，在载具初始化或预览首次使用时生成渲染模型和动画。 */
final class RVP_DeferredVehicleModel {
    // 记录资源不可读或模型构建失败。
    private static final Logger LOGGER = LogUtils.getLogger();
    // 可重新从当前这次重载的资源入口读取，避免 display 长期持有完整网格 POJO。
    private final ResourceHandle<BedrockModelPOJO> modelSource;
    // 与主体一起按需恢复的骨骼动画文件。
    private final ResourceHandle<BedrockAnimationFile> animationSource;
    // 烘焙时要保留的特殊骨。
    private final List<SpecialBoneEffect> effects;
    // 重建时按新骨骼索引重新绑定各部件材质。
    private final Map<String, ResourceLocation> boneTextures;
    // 对应这次重载的本体显示对象。
    private final BaseDisplay display;
    // 将模型和动画一起交给本体的显示对象，控制器随后使用同一份骨骼索引。
    private final BiConsumer<VehicleBedrockModel, Map<String, BedrockAnimation>> install;
    // 控制器工厂在模型释放后继续可用。
    private @Nullable Runnable initializeController;
    // 只保存已交给显示对象使用的模型。
    private @Nullable VehicleBedrockModel model;
    // 控制器初始化期间可能重入同一显示对象。
    private boolean loading;
    // 通知后台任务本次构建已经完成，避免重复发布。
    private volatile boolean loaded;
    // 只由真实访问续期。扫描候选、检查活跃代理和后台解析都不算使用。
    private volatile long lastUsed;

    RVP_DeferredVehicleModel(BaseDisplay display, VehicleDisplayPojo pojo,
                             BiConsumer<VehicleBedrockModel, Map<String, BedrockAnimation>> install) {
        this.display = display;
        boneTextures = RVP_BoneTextures.read(pojo);
        this.install = install;
        this.effects = pojo.specialBoneEffects == null ? List.of() : List.copyOf(pojo.specialBoneEffects);
        this.modelSource = new ResourceHandle<>(pojo.model, "models/bedrock", BedrockModelPOJO.class);
        this.animationSource = new ResourceHandle<>(pojo.animations, "animations/bedrock", BedrockAnimationFile.class);
    }

    /** 取用与摘除共享短锁。后台构建不持此锁，前台无需等待预热结果。 */
    synchronized @Nullable VehicleBedrockModel get() {
        if (!loaded) {
            load(RVP_MatchVehicleAssets.ready(this));
        }
        lastUsed = System.nanoTime();
        return model;
    }

    /** 仅可从 RVP 原包重新读取的主模型参与预热或回收。 */
    boolean reloadable() {
        return modelSource.file != null && modelSource.resource != null
                && RVP_ModelScan.bundled(modelSource.file.getNamespace(), modelSource.resource.sourcePackId());
    }

    boolean canPrefetch() {
        return !loaded && reloadable();
    }

    /** 使用独立的解析对象构建 CPU 网格，后台不读写当前显示对象，也不绑定脚本或上传显存。 */
    @Nullable VehicleBedrockModel prepare(BooleanSupplier obsolete) throws IOException {
        if (!canPrefetch() || obsolete.getAsBoolean()) return null;
        BedrockModelPOJO pojo;
        try (var reader = modelSource.resource.openAsReader()) {
            pojo = GsonUtil.GSON.fromJson(reader, BedrockModelPOJO.class);
        }
        if (pojo == null || loaded || obsolete.getAsBoolean()) return null;
        return RVP_VehicleModelFactory.createVehicleModel(pojo, effects, RVP_BedrockBackend.RVP);
    }

    /** 活实例可能来自预览、回放或代理。即便不在实体列表中也要等实例自然释放。 */
    boolean idleCandidate() {
        return loaded && model instanceof RVP_VehicleBedrockModel rvp && reloadable() && !rvp.hasLiveInstances();
    }

    @Nullable ResourceLocation modelId() {
        return modelSource.file;
    }

    long lastUsed() {
        return lastUsed;
    }

    /** 主线程摘除闲置显示对象的强引用。保留原始资源、控制器初始化入口和共享的远景资源。 */
    synchronized boolean evict(long observedUse) {
        if (loading || lastUsed != observedUse || !idleCandidate()) return false;
        install.accept(null, Map.of());
        model = null;
        loaded = false;
        return true;
    }

    @Nullable BedrockModelPOJO getModelPojo() {
        return modelSource.read();
    }

    synchronized void initializeController(Runnable action) {
        // 每次回收后都需要用新骨骼索引重新编译，不能复用旧控制器。
        initializeController = action;
        if (loaded || loading) action.run();
    }

    BaseDisplay display() {
        return display;
    }

    boolean isLoaded() {
        return loaded;
    }

    /** 仍有实体、预览或远景代理引用的旧车体，留给下一轮回收。 */
    synchronized boolean retire() {
        return !loaded || model == null || evict(lastUsed);
    }

    synchronized void load(@Nullable VehicleBedrockModel prepared) {
        if (loaded || loading) {
            return;
        }
        loading = true;
        try {
            build(prepared);
        } catch (RuntimeException error) {
            // 延迟后此入口也可能从渲染触发。坏的资源沿用无模型回退并只记一次错误。
            LOGGER.warn("按需构建载具模型失败：{}", display.getModelPath(), error);
            model = null;
            install.accept(null, Map.of());
            initializeController = null;
        } finally {
            loading = false;
        }
        loaded = true;
    }

    private void build(@Nullable VehicleBedrockModel prepared) {
        // 只接收同一显示对象已完成的任务。未完成时立即沿用同步路径，不等后台、不返回占位空模型。
        model = prepared != null ? prepared : RVP_VehicleModelMemory.takeReady(this);
        if (model == null) {
            BedrockModelPOJO pojo = modelSource.read();
            if (pojo != null) {
                model = RVP_VehicleModelFactory.createVehicleModel(pojo, effects, RVP_BedrockBackend.RVP);
            }
        }
        Map<String, BedrockAnimation> animations = new HashMap<>();
        if (model != null) {
            BedrockAnimationFile source = animationSource.read();
            if (source != null) {
                BoneIndexProvider indices = model.getBakedModel();
                for (BedrockAnimation animation : BedrockAnimation.createAnimation(source, indices == null ? model : indices)) {
                    animations.put(animation.getName(), animation);
                }
            }
        }
        install.accept(model, animations.isEmpty() ? Map.of() : animations);
        if (model != null) {
            // 资源重载时的全量遍历会跳过未使用模型，这里补齐当前模型的渲染规则。
            RVP_DisplayBackendUtil.bindModel(display, model);
            if (model instanceof RVP_VehicleBedrockModel rvp) rvp.bindTextures(boneTextures);
        }
        if (initializeController != null) {
            initializeController.run();
        }
    }

    /** 只将轻量配置交给本体构造方法。原 POJO 仍供 RVP 延迟读取主体，舱内模型沿用本体流程。 */
    static VehicleDisplayPojo base(VehicleDisplayPojo pojo, RVP_BedrockBackend backend) {
        return backend == RVP_BedrockBackend.RVP ? copyMetadata(pojo, new VehicleDisplayPojo()) : pojo;
    }

    static TrackedVehicleDisplayPojo trackedBase(TrackedVehicleDisplayPojo pojo, String backend) {
        if (!isRvp(backend)) {
            return pojo;
        }
        TrackedVehicleDisplayPojo result = copyMetadata(pojo, new TrackedVehicleDisplayPojo());
        result.trackConfig = pojo.trackConfig;
        return result;
    }

    static FixedWingVehicleDisplayPojo fixedWingBase(FixedWingVehicleDisplayPojo pojo, String backend) {
        FixedWingVehicleDisplayPojo result = copyMetadata(pojo, new FixedWingVehicleDisplayPojo());
        if (!isRvp(backend)) {
            result.model = pojo.model;
        }
        // 固定翼由 RVP 子类创建尾焰，本体这一步只保留尾焰贴图地址。
        result.afterburnerModel = null;
        result.afterburnerAnimations = null;
        result.afterburnerTexture = pojo.afterburnerTexture;
        return result;
    }

    private static boolean isRvp(String backend) {
        return RVP_BedrockBackend.fromString(backend) == RVP_BedrockBackend.RVP;
    }

    private static <T extends VehicleDisplayPojo> T copyMetadata(VehicleDisplayPojo pojo, T result) {
        result.displayGroup = pojo.displayGroup;
        result.texture = pojo.texture;
        result.slotTexture = pojo.slotTexture;
        // 主体模型为空时本体不会生成主体动画，保留动画地址供独立的舱内模型使用。
        result.animations = pojo.animations;
        result.animationController = pojo.animationController;
        result.specialBoneEffects = pojo.specialBoneEffects;
        result.sounds = pojo.sounds;
        result.description = pojo.description;
        result.tabName = pojo.tabName;
        result.tabIndex = pojo.tabIndex;
        result.tabIcon = pojo.tabIcon;
        result.cabinModel = pojo.cabinModel;
        result.cabinTexture = pojo.cabinTexture;
        return result;
    }

    /** 资源重载期间可复用本体所读的对象，重载完成后仅用弱引用复用临时解析结果。 */
    private static final class ResourceHandle<T> {
        private final @Nullable ResourceLocation file;
        private final @Nullable Resource resource;
        private final Class<T> type;
        // 仅为本体注册但没有独立资源文件的模型保留对象，以兼容运行时生成的资源。
        private final @Nullable T generated;
        private WeakReference<T> parsed;
        private boolean failed;

        private ResourceHandle(@Nullable ResourceLocation id, String directory, Class<T> type) {
            this.type = type;
            this.file = id == null ? null : id.withPath(path -> directory + "/" + path + ".json");
            this.resource = file == null ? null : Minecraft.getInstance().getResourceManager().getResource(file).orElse(null);
            Object existing = id == null ? null : type == BedrockModelPOJO.class
                    ? ClientAssetsManager.INSTANCE.getModel(id).orElse(null)
                    : ClientAssetsManager.INSTANCE.getAnimation(id).orElse(null);
            T initial = type.cast(existing);
            this.generated = resource == null ? initial : null;
            this.parsed = new WeakReference<>(initial);
        }

        private synchronized @Nullable T read() {
            if (resource == null) {
                return generated;
            }
            T existing = parsed.get();
            if (existing != null || failed) {
                return existing;
            }
            try (var reader = resource.openAsReader()) {
                T result = GsonUtil.GSON.fromJson(reader, type);
                parsed = new WeakReference<>(result);
                failed = result == null;
                return result;
            } catch (IOException | JsonParseException | IllegalStateException error) {
                failed = true;
                LOGGER.warn("读取按需载具资源失败：{}", file, error);
                return null;
            }
        }
    }
}
