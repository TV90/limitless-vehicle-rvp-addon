package org.ywzj.rvp.client.resource.vehicle;

import net.minecraft.sounds.SoundEvent;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.AmmoDisplay;
import org.ywzj.vehicle.client.resource.vehicle.AmmoDisplayPojo;

import java.util.List;

public class RVP_BaseDisplay extends AmmoDisplay {

    /** 绑定近远音轨后的开火声配置，缺失或无效时沿用本体播放。 */
    private final org.ywzj.rvp.config.RVP_DisplayFireSound fireSound;

    public org.ywzj.rvp.config.RVP_DisplayFireSound getFireSoundSettings() { return fireSound; }

    protected final RVP_BedrockBackend bedrockBackend;

    protected final List<String> noCullBones;

    protected final List<RVP_StateHiddenBone> stateHiddenBones;

    protected final List<RVP_DistanceHiddenBone> distanceHiddenBones;

    protected final List<RVP_LodModel> lodModels;

    public RVP_BaseDisplay(RVP_BaseDisplayPojo pojo) {
        this(pojo, RVP_BedrockBackend.fromString(pojo.bedrockBackend));
    }

    protected RVP_BaseDisplay(RVP_BaseDisplayPojo pojo, RVP_BedrockBackend backend) {
        // 本体 0.6.4 起 getWeaponDisplay 只接受 AmmoDisplay；构造时仅传入光源字段且清空
        // model/animations/sounds，避免 BaseDisplay(pojo) 先完整烘焙一份模型（随后必然被
        // RVP_VehicleModelFactory 再烘一份覆盖）；其余展示字段仍由 initBaseFields 补齐。
        super(lightOnly(pojo));
        initBaseFields(pojo);
        var fire = getSoundEvents().get("fire");
        var far = getSoundEvents().get("fire_far");
        this.fireSound = org.ywzj.rvp.config.RVP_DisplayFireSound.bind(pojo.fireSound,
                fire == null ? null : fire.getLocation(), far == null ? null : far.getLocation());
        this.bedrockBackend = backend == null ? RVP_BedrockBackend.VEHICLE : backend;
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
    }

    /** 只保留本体 AmmoDisplay 光源配置，避免基类构造阶段提前读取模型与动画。 */
    private static AmmoDisplayPojo lightOnly(RVP_BaseDisplayPojo pojo) {
        AmmoDisplayPojo light = new AmmoDisplayPojo();
        light.hasLight = pojo.hasLight;
        light.lightColor = pojo.lightColor;
        light.lightRadius = pojo.lightRadius;
        light.lightIntensity = pojo.lightIntensity;
        return light;
    }

    /**
     * 手工复制 {@code BaseDisplay(BaseDisplayPojo)} 中与武器 display 有关的字段初始化，
     * 唯一省略的是模型烘焙（由 RVP 工厂完成）和动画表构建（由 {@code RVP_WeaponDisplay} 完成）。
     */
    private void initBaseFields(RVP_BaseDisplayPojo pojo) {
        this.displayGroup = pojo.displayGroup;
        this.modelPath = pojo.model;
        if (pojo.model != null) {
            // 调用本体资源管理器取已缓存的模型 POJO，供渲染/调试读取 modelPojo。
            ClientAssetsManager.INSTANCE.getModel(pojo.model).ifPresent(model -> this.modelPojo = model);
        }
        this.texture = pojo.texture;
        this.slotTexture = pojo.slotTexture;
        this.animationControllerPath = pojo.animationController;
        this.specialBoneEffects = pojo.specialBoneEffects == null ? List.of() : List.copyOf(pojo.specialBoneEffects);
        if (pojo.sounds != null) {
            // 与本体构造同款：把 sounds 配置转成可变范围音效，供 fire/fire_far 绑定与渲染读取。
            pojo.sounds.forEach((name, location) ->
                    this.soundEvents.put(name, SoundEvent.createVariableRangeEvent(location)));
        }
        this.description = pojo.description;
        this.tabName = pojo.tabName;
        this.tabIndex = pojo.tabIndex;
        this.tabIcon = pojo.tabIcon;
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
