package org.ywzj.rvp.vehicle;

import com.google.gson.JsonElement;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.message.ClientVehicleAction;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.HashMap;
import java.util.Map;

/** 单武器子站。父站始终负责射击索引、存档和武器 Tick，接管席只借用选武项和瞄准。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_FallbackWeaponUnit extends RVP_AimSync.SyncedWeapon {
    /** 载具内允许接管的席位部件 ID。 */
    private final String seatId;
    /** 原席位，使用乘员 ID 判空以覆盖客户端尚未加载的乘员。 */
    private AbstractVehicle.Seat source;
    /** 借用武器的席位。 */
    private WeaponUnit pilot;
    /** 原站直接挂载的唯一武器实例。 */
    private AbstractVehicleWeapon<?> gun;
    /** 是否已把选择项挂在接管席末尾。 */
    private boolean borrowed;
    /** 接管席切到机炮前的常规武器槽。 */
    private int previous;

    RVP_FallbackWeaponUnit(int index, AbstractVehicle vehicle, WeaponUnitData data, String seatId) {
        super(index, vehicle, data);
        this.seatId = seatId;
    }

    static Map<String, String> bindings(JsonElement json) {
        if (!json.isJsonObject()) return Map.of();
        var entries = json.getAsJsonObject().get("rvp_fallback_weapons");
        if (entries == null || !entries.isJsonObject()) return Map.of();
        Map<String, String> result = new HashMap<>();
        entries.getAsJsonObject().entrySet().forEach(entry -> {
            var value = entry.getValue();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && !value.getAsString().isBlank())
                result.put(entry.getKey(), value.getAsString());
        });
        return result;
    }

    /** 首刻各站已完成装配，按实际父站找武器，避免依赖 JSON 部件顺序。 */
    private void bind() {
        WeaponUnit parent = getParentWeaponUnit();
        for (var seat : getVehicle().seats) {
            if (seat.partUnit == parent) source = seat;
            if (seat.partUnit instanceof WeaponUnit unit && unit.getId().equals(seatId)) pilot = unit;
        }
        if (source == null || pilot == null || pilot == parent || pilot.weapons.isEmpty()) return;
        // 只支持直接挂载的单武器子站，禁止借用整组挂架。
        for (var weapon : parent.weapons) {
            if (weapon.getWeaponUnit() != this) continue;
            if (gun != null || !(weapon instanceof RVP_WeaponBase)) {
                gun = null;
                return;
            }
            gun = weapon;
        }
    }

    @Override public void tick() {
        // 双端由同一份席位同步结果派生可选列表，无需新增包。
        if (source == null) bind();
        if (gun != null) {
            boolean available = source.passengerId == -1 && pilot.getOwner() != null;
            if (available != borrowed) transfer(available);
            // 记录主驾最后选中的常规槽，交还时恢复。
            int selected = pilot.getCurrentWeaponIndex();
            if (borrowed && selected >= 0 && selected < pilot.weapons.size()
                    && pilot.indexedWeapons.contains(pilot.weapons.get(selected))) previous = selected;
        }
        super.tick();
    }

    private void transfer(boolean take) {
        WeaponUnit parent = getParentWeaponUnit();
        // 本体会把瞄准点传给全部子站，两边只能保留一条瞄准路径。
        if (take) {
            parent.getSubWeaponUnits().remove(this);
            pilot.addSubWeaponUnit(this);
            pilot.weapons.add(gun);
        } else {
            pilot.getSubWeaponUnits().remove(this);
            parent.addSubWeaponUnit(this);
            int slot = pilot.weapons.indexOf(gun);
            int selected = pilot.getCurrentWeaponIndex();
            if (selected == slot) {
                // 复用切出、切入回调，避免自动交还弹出手动切武提示。
                gun.onSwitchFrom();
                pilot.setCurrentWeaponIndex(previous);
                pilot.getCurrentWeapon().ifPresent(AbstractVehicleWeapon::onSwitchTo);
            } else if (selected > slot) {
                pilot.setCurrentWeaponIndex(selected - 1);
            }
            pilot.weapons.remove(slot);
        }
        borrowed = take;
    }

    @Override public WeaponUnit getRootParentWeaponUnit() {
        // 火控和射手跟随操纵席，getParentWeaponUnit 仍返回本体发包使用的原站。
        return borrowed && source.passengerId == -1 ? pilot : super.getRootParentWeaponUnit();
    }

    @Override public LivingEntity getOwner() {
        return borrowed && source.passengerId == -1 ? pilot.getOwner() : super.getOwner();
    }

    @Override public void onClientMessageReceived(ClientVehicleAction message, Player player) {
        // 丢弃换座后迟到的炮塔转角。开火发往原站，由下方事件统一检查。
        if (player == getOwner()) super.onClientMessageReceived(message, player);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeFire(VehicleFireEvent.Pre event) {
        // 每次开火重查乘员，副驾上座当刻即可挡住主驾尚在途中的连射请求。
        if (!(event.getWeapon().getWeaponUnit() instanceof RVP_FallbackWeaponUnit unit)) return;
        if (event.getOperator() == null || event.getOperator() != unit.getOwner()
                || (unit.getRootParentWeaponUnit() == unit.pilot
                && unit.pilot.getCurrentWeapon().orElse(null) != event.getWeapon())) {
            event.setCanceled(true);
        }
    }
}
