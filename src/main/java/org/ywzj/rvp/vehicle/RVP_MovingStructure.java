package org.ywzj.rvp.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockCube;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockModel;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;
import org.ywzj.rvp.mixin.accessor.BaseVehicleDataAccessor;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.PartUnitEntry;
import org.ywzj.vehicle.custom.part.PartUnitType;
import org.ywzj.vehicle.custom.part.PartUnitTypes;
import org.ywzj.vehicle.custom.part.data.SwitchableUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.SwitchableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 仅替换显式列装车辆的支腿开关工厂，保留原开关、存档、进度和同步字段。 */
public final class RVP_MovingStructure extends SwitchableUnit<SwitchableUnitData> {
    /** 已解析的车辆配置及只读备用模型。 */
    private final JsonObject config;
    private final BedrockModel alternate;
    /** 下面的所有绑定均属于当前实体，不保存共享模板上的可变碰撞箱。 */
    private final List<Link> changes = new ArrayList<>();
    private final List<Steering> steering = new ArrayList<>();
    private final List<PartUnit<?>> supports = new ArrayList<>();
    private VehicleMultiWeapons selection;
    private WeaponUnit rack;
    private int applied;

    private RVP_MovingStructure(int index, AbstractVehicle car, SwitchableUnitData data,
                                JsonObject config, BedrockModel alternate) {
        super(index, car, data);
        this.config = config;
        this.alternate = alternate;
    }

    /** 本体和 RVP 已装入本轮数据之后按 ID 找到配置，不替换未声明能力的车型。 */
    public static void install(Map<ResourceLocation, JsonElement> resources) {
        resources.forEach((id, json) -> {
            if (!json.isJsonObject() || !json.getAsJsonObject().has("rvp_moving_structure")) return;
            var cfg = json.getAsJsonObject().getAsJsonObject("rvp_moving_structure");
            var car = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElse(null);
            if (car == null) return;
            var model = CommonAssetsManager.structureModelManager()
                    .getStructureModel(ResourceLocation.tryParse(cfg.get("alternate").getAsString())).orElseThrow();
            var parts = ((BaseVehicleDataAccessor) (Object) car).ywzj_rvp$getParts();
            var base = PartUnitTypes.SWITCHABLE;
            for (int i = 0; i < parts.size(); ++i) {
                var part = parts.get(i);
                if (part.type() != base || !(part.data() instanceof SwitchableUnitData data)
                        || !data.getId().equals(cfg.get("switch_part").getAsString())) continue;
                var factory = new PartUnitType<>(base.id(), base.dataSerializer(),
                        (int n, AbstractVehicle v, SwitchableUnitData d) -> new RVP_MovingStructure(n, v, d, cfg, model));
                parts.set(i, new PartUnitEntry<>(factory, data));
            }
        });
    }

    /** 两份 P8 模型使用同一骨架与盒序。读取 SBM 解码后的骨内坐标，单位为格。 */
    record Shape(double x, double y, double z, double width, double height, double depth) {
        static Shape from(VehicleCubeOBB box) {
            return new Shape(box.x, box.y, box.z, box.width, box.height, box.depth);
        }
        static Shape from(BedrockCube box) {
            return new Shape(box.x(), box.y(), box.z(), box.width(), box.height(), box.depth());
        }
        void set(VehicleCubeOBB target) {
            target.x = x; target.y = y; target.z = z;
            target.width = width; target.height = height; target.depth = depth;
            // 原地更新已有对象的半长、采样面及底部接触点，保持整车索引和部件引用。
            target.rebuild();
        }
    }

    record Link(VehicleCubeOBB target, Shape first, Shape second) {
        void apply(int index) { (index == 1 ? second : first).set(target); }
    }

    /** 按实际所属组筛选，兼容本体先列俯仰组再列回转组的顺序。 */
    static List<Link> differences(List<VehicleCubeOBB> boxes, VehicleCubeGroup group,
                                  List<BedrockCube> other) {
        List<Link> result = new ArrayList<>();
        int i = 0;
        for (var box : boxes) {
            if (box.group != group) continue;
            var first = Shape.from(box);
            var second = Shape.from(other.get(i++));
            if (!first.equals(second)) result.add(new Link(box, first, second));
        }
        if (i != other.size()) throw new IllegalArgumentException("上装结构盒数不一致");
        return result;
    }

    /** 悬挂位移仍由本体负责。前轴只转父级主销，禁止再旋转轮胎滚动角。 */
    record Steering(VehicleCubeGroup knuckle, float multiplier, float limit) {
        void update(float turn) {
            float angle = Math.max(-limit, Math.min(limit, -16f * turn * multiplier));
            knuckle.rotationO = knuckle.rotation;
            knuckle.rotation = new Quaternionf(knuckle.baseRotation).rotateY((float)Math.toRadians(angle));
        }
    }

    @Override public void combineAndInit(Map<String, PartUnit<?>> parts, AbstractVehicle vehicle) {
        // 支腿开关在站位、轮组和四腿之后装配。先保留本体对子部件的关联。
        super.combineAndInit(parts, vehicle);
        var owner = (WeaponUnit) parts.get(config.get("owner").getAsString());
        selection = (VehicleMultiWeapons) owner.getIndexedWeapons().get(config.get("slot").getAsInt());
        rack = (WeaponUnit) parts.get(config.get("unit").getAsString());
        var name = rack.getData().getStructureBone();
        var boxes = rack.getPartCubeOBBs();
        changes.addAll(differences(boxes, rack.getStructureGroup(), alternate.getBoneMap().get(name).cubes));
        changes.addAll(differences(boxes, rack.xTurnGroup, alternate.getBoneMap().get(name + "_barrel").cubes));
        for (var s : config.getAsJsonArray("supports")) supports.add(parts.get(s.getAsString()));
        for (var entry : config.getAsJsonArray("steering")) {
            var item = entry.getAsJsonObject();
            var group = parts.get(item.get("part").getAsString()).getStructureGroup();
            steering.add(new Steering(group.parent, item.get("multiplier").getAsFloat(), item.get("limit").getAsFloat()));
        }
    }

    boolean operational() {
        if (rack.isDestroyed()) return false;
        for (var support : supports) if (support.isDestroyed()) return false;
        return true;
    }

    /** 仅同步当前选装的局部包围盒，远距代理无需运行部件 tick。 */
    public void syncSelection() {
        int index = selection.getSelectedIndex();
        if (applied != index) {
            for (var change : changes) change.apply(index);
            applied = index;
        }
    }

    @Override public void tick() {
        super.tick();
        syncSelection();
        float turn = ((WheeledVehicle) getVehicle()).getTurnAngle();
        for (var link : steering) link.update(turn);
    }
}
