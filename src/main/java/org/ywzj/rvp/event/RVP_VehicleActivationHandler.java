package org.ywzj.rvp.event;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.lang.reflect.Field;

/** 在带 Spigot 激活范围的服务端保持载具物理连续，不改变区块加载或实体跟踪范围。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_VehicleActivationHandler {
    /** 缓存 Mohist 的实例字段。纯 Forge 没有激活范围机制，直接跳过。 */
    private static final Field DEFAULT_ACTIVATION = findDefaultActivation();

    private static Field findDefaultActivation() {
        try {
            Field field = Entity.class.getDeclaredField("defaultActivationState");
            // Mohist 将此布尔字段声明为 final，写入前需要开放实例字段访问。
            if (field.getType() == boolean.class && !java.lang.reflect.Modifier.isStatic(field.getModifiers())
                    && field.trySetAccessible()) {
                return field;
            }
            LogUtils.getLogger().warn("无法访问实体激活状态，保留服务端默认激活规则");
        } catch (NoSuchFieldException ignored) {
            // 纯 Forge。
        }
        return null;
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (DEFAULT_ACTIVATION == null || event.getLevel().isClientSide()
                || !(event.getEntity() instanceof AbstractVehicle vehicle)) {
            return;
        }
        try {
            // 新生成与读档载具都只在入世时设置。击毁沿用同一实体，乘员离车后仍能正常减速。
            DEFAULT_ACTIVATION.setBoolean(vehicle, true);
        } catch (IllegalAccessException e) {
            LogUtils.getLogger().error("无法为载具解除实体激活范围限制", e);
        }
    }
}
