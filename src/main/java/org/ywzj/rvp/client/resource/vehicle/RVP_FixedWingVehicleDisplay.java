package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.animation.BedrockAnimation;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import org.ywzj.vehicle.api.scripts.ScriptContextFactory;
import org.ywzj.vehicle.custom.ScriptManager;
import net.minecraft.resources.ResourceLocation;
import org.ywzj.rvp.client.render.animation.runner.RVP_SwitchableRunnerFactory;
import org.ywzj.rvp.util.RadarUnitSwitchableAdapter;
import org.ywzj.vehicle.client.render.animation.VehicleAnimationInstance;
import org.ywzj.vehicle.client.render.animation.context.ClientFixedWingVehicleContext;
import org.ywzj.vehicle.client.render.animation.controller.AnimationController;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RVP_FixedWingVehicleDisplay extends FixedWingVehicleDisplay implements RVP_DeferredDisplay {

    protected final RVP_BedrockBackend bedrockBackend;
    /** 主体模型和动画控制器的按需加载入口。 */
    private final RVP_DeferredVehicleModel deferredModel;

    protected final List<String> noCullBones;

    protected final List<RVP_StateHiddenBone> stateHiddenBones;

    protected final List<RVP_DistanceHiddenBone> distanceHiddenBones;

    protected final List<RVP_LodModel> lodModels;

    /** 每个外观单独选择加力效果，资源重载后随外观一起更新。 */
    private final boolean proceduralAfterburner;
    /** 当前外观只渲染热折射，沿用原加力开关。 */
    private final boolean exhaustHeatHaze;
    /** 与发动机排列顺序一致，保留空位，支持同机固定与可动喷口混用。 */
    private final List<String> afterburnerBones;
    private final float afterburnerHeightRatio;
    private final boolean sharedAircraftSight;

    public static boolean sharesSight(org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle) {
        return vehicle instanceof FixedWingVehicle
                && ClientAssetsManager.INSTANCE.getVehicleDisplay(vehicle.getDisplayId()).orElse(null)
                instanceof RVP_FixedWingVehicleDisplay display && display.sharedAircraftSight;
    }
    private final VehicleBedrockModel afterburnerModel;
    private final ResourceLocation afterburnerTexture;
    private final Map<String, BedrockAnimation> afterburnerAnimations;

    public RVP_FixedWingVehicleDisplay(RVP_FixedWingVehicleDisplayPojo pojo) {
        super(RVP_DeferredVehicleModel.fixedWingBase(pojo, pojo.bedrockBackend));
        this.bedrockBackend = RVP_BedrockBackend.fromString(pojo.bedrockBackend);
        this.noCullBones = pojo.noCullBones == null ? List.of() : List.copyOf(pojo.noCullBones);
        this.stateHiddenBones = pojo.stateHiddenBones == null ? List.of()
                : pojo.stateHiddenBones.stream()
                        .filter(p -> p != null && p.state != null && !p.state.isBlank()
                                && p.bones != null && !p.bones.isEmpty())
                        .map(RVP_StateHiddenBone.Pojo::toRule)
                        .toList();
        this.distanceHiddenBones = pojo.distanceHiddenBones == null ? List.of()
                : pojo.distanceHiddenBones.stream()
                        .filter(p -> p != null && p.bones != null && !p.bones.isEmpty())
                        .map(RVP_DistanceHiddenBone.Pojo::toRule)
                        .toList();
        this.lodModels = RVP_LodModel.parse(pojo.lodModels);
        this.deferredModel = bedrockBackend == RVP_BedrockBackend.RVP
                ? new RVP_DeferredVehicleModel(this, pojo, this::installModel) : null;
        if (deferredModel != null) {
            this.modelPath = pojo.model;
        }

        this.sharedAircraftSight = pojo.sharedAircraftSight;
        this.exhaustHeatHaze = pojo.exhaustHeatHaze;
        this.proceduralAfterburner = pojo.proceduralAfterburner || exhaustHeatHaze;
        this.afterburnerBones = pojo.afterburnerBones == null ? List.of()
                : pojo.afterburnerBones.stream().map(name -> name == null ? "" : name.trim()).toList();
        this.afterburnerHeightRatio = Float.isFinite(pojo.afterburnerHeightRatio)
                && pojo.afterburnerHeightRatio > 0f && pojo.afterburnerHeightRatio <= 1f
                ? pojo.afterburnerHeightRatio : 1f;
        if (!proceduralAfterburner && pojo.afterburnerModel != null) {
            var modelPojo = ClientAssetsManager.INSTANCE.getModel(pojo.afterburnerModel);
            this.afterburnerModel = modelPojo
                    .map(bedrockModelPOJO -> RVP_VehicleModelFactory.createEffectlessModel(bedrockModelPOJO, bedrockBackend))
                    .orElse(null);
            if (this.afterburnerModel != null) {
                this.afterburnerModel.getBoneMap().values().forEach(bone -> bone.illuminated = true);
            }
        } else {
            this.afterburnerModel = null;
        }

        this.afterburnerTexture = pojo.afterburnerTexture;

        if (pojo.afterburnerAnimations != null && this.afterburnerModel != null) {
            var animPojo = ClientAssetsManager.INSTANCE.getAnimation(pojo.afterburnerAnimations);
            var anims = animPojo
                    .map(animationPOJO -> BedrockAnimation.createAnimation(animationPOJO, this.afterburnerModel))
                    .orElse(java.util.List.of());
            var map = new HashMap<String, BedrockAnimation>();
            for (var anim : anims) {
                map.put(anim.getName(), anim);
            }
            this.afterburnerAnimations = map;
        } else {
            this.afterburnerAnimations = Map.of();
        }
    }

    public float getAfterburnerHeightRatio() {
        return afterburnerHeightRatio;
    }

    /** 按喷口序号读取绑定。部件全局编号还包含驾驶位等部件，不能用作此处下标。 */
    public String getAfterburnerBone(int nozzle) {
        return nozzle >= 0 && nozzle < afterburnerBones.size() ? afterburnerBones.get(nozzle) : "";
    }

    public boolean usesProceduralAfterburner() {
        return proceduralAfterburner;
    }

    /** 供既有喷口渲染入口选择无火焰分支。 */
    public boolean usesExhaustHeatHaze() {
        return exhaustHeatHaze;
    }

    @Override
    public VehicleBedrockModel getModel() {
        return deferredModel == null ? super.getModel() : deferredModel.get();
    }

    @Override
    public RVP_DeferredVehicleModel deferredBody() {
        return deferredModel;
    }

    @Override
    public VehicleBedrockModel getLoadedModel() {
        return super.getModel();
    }

    @Override
    public BedrockModelPOJO getModelPojo() {
        return deferredModel == null ? super.getModelPojo() : deferredModel.getModelPojo();
    }

    @Override
    public Map<String, BedrockAnimation> getAnimations() {
        getModel();
        return super.getAnimations();
    }

    @Override
    public void initializeAnimationController(ScriptManager scripts, ScriptContextFactory factory) {
        if (deferredModel == null) {
            super.initializeAnimationController(scripts, factory);
        } else {
            deferredModel.initializeController(() -> super.initializeAnimationController(scripts, factory));
        }
    }

    private void installModel(VehicleBedrockModel loadedModel, Map<String, BedrockAnimation> loadedAnimations) {
        this.model = loadedModel;
        this.animations = loadedAnimations;
        if (loadedModel == null) {
            // 旧控制器和脚本可能保留骨骼索引；重新建模时用新索引一起初始化。
            animationController = null;
            scriptFunctions.clear();
        }
    }

    @Override
    public VehicleAnimationInstance<ClientFixedWingVehicleContext> createAnimationInstance(FixedWingVehicle entity) {
        // 本体创建动画实例前先就绪该车的模型和控制器。
        getModel();
        VehicleAnimationInstance<ClientFixedWingVehicleContext> result = super.createAnimationInstance(entity);
        if (result == null) {
            return null;
        }

        ClientFixedWingVehicleContext context = result.getContext();
        AnimationController<ClientFixedWingVehicleContext> controller = animationController;
        if (controller == null) {
            return result;
        }

        for (var entry : controller.getSwitchableAnimations().entrySet()) {
            String key = entry.getKey();
            if (context.getSwitchableRunner(key) != null) {
                continue;
            }
            String partId = entry.getValue().getPartId();
            String animName = entry.getValue().getAnimation();
            boolean invert = entry.getValue().isInvert();
            BedrockAnimation anim = context.getAnimation(animName);
            if (anim == null) {
                continue;
            }
            entity.getPartUnit(partId).ifPresent(part -> {
                if (part instanceof RadarUnit radarUnit) {
                    context.addSwitchableRunner(key, RVP_SwitchableRunnerFactory.create(
                            new RadarUnitSwitchableAdapter(radarUnit), anim, invert));
                }
            });
        }
        return result;
    }

    public VehicleBedrockModel getAfterburnerModel() {
        return afterburnerModel;
    }

    public ResourceLocation getAfterburnerTexture() {
        return afterburnerTexture;
    }

    public Map<String, BedrockAnimation> getAfterburnerAnimations() {
        return afterburnerAnimations;
    }

    public RVP_BedrockBackend getBedrockBackend() {
        return bedrockBackend;
    }

    public List<String> getNoCullBones() {
        return noCullBones;
    }

    public List<RVP_StateHiddenBone> getStateHiddenBones() {
        return stateHiddenBones;
    }

    public List<RVP_DistanceHiddenBone> getDistanceHiddenBones() {
        return distanceHiddenBones;
    }

    public List<RVP_LodModel> getLodModels() {
        return lodModels;
    }
}
