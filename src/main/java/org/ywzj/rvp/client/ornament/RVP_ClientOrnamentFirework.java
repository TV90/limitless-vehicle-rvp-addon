package org.ywzj.rvp.client.ornament;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.ywzj.rvp.network.S2COrnamentFirework;
import org.ywzj.rvp.ornament.RVP_OrnamentFireworkManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.DecorationUnit;

/** 客户端烟花饰品视觉：按饰品当前骨位生成一枚竖直向上的原版小烟花（本地实体，无伤害）。 */
@OnlyIn(Dist.CLIENT)
public final class RVP_ClientOrnamentFirework {

    /** 客户端本地视觉实体使用负数 ID 段，避免与服务端实体 ID 冲突。 */
    private static final int CLIENT_ENTITY_ID_BASE = -1_000_000;

    /** 下一个待分配的客户端本地实体 ID（递减）。 */
    private static int nextEntityId = CLIENT_ENTITY_ID_BASE;

    private RVP_ClientOrnamentFirework() {}

    /** 接收服务端烟花事件：定位载具与饰品，计算世界坐标并生成客户端本地原版烟花。 */
    public static void accept(S2COrnamentFirework message) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        Entity entity = level.getEntity(message.vehicleId());
        if (!(entity instanceof AbstractVehicle vehicle)) {
            return;
        }
        DecorationUnit unit = vehicle.getDecorationUnits().get(message.decorationUnitId());
        if (!RVP_OrnamentFireworkManager.isFireworkDecoration(unit)) {
            return;
        }
        Vec3 position = decorationWorldPosition(vehicle, unit);
        if (position == null) {
            return;
        }
        RVP_ClientFireworkRocket rocket = new RVP_ClientFireworkRocket(
                level, position.x, position.y + 0.05D, position.z, createFireworkItem());
        // 竖直向上：清除构造器随机横向初速，只保留 +Y 初速；tick 内按原版继续 +0.04/刻 加速上升。
        rocket.setDeltaMovement(0.0D, 0.05D, 0.0D);
        rocket.noPhysics = true;
        int id = nextFreeEntityId(level);
        rocket.setId(id);
        // 客户端本地实体：沿用原版上升粒子/发射声，爆散由 RVP_ClientFireworkRocket 本地收尾，不产生伤害。
        level.putNonPlayerEntity(id, rocket);
    }

    /** 分配当前客户端世界里未被占用的负数实体 ID。 */
    private static int nextFreeEntityId(ClientLevel level) {
        int id = nextEntityId--;
        while (level.getEntity(id) != null) {
            id = nextEntityId--;
        }
        return id;
    }

    /**
     * 与本体 {@code DecorationUnit.render}/{@code tick} 同源的锚点计算：
     * 饰品锚点先乘骨架当前全局变换，再随载具三轴旋转换算到世界坐标。
     */
    @Nullable
    private static Vec3 decorationWorldPosition(AbstractVehicle vehicle, DecorationUnit unit) {
        String bone = unit.baseBoneName;
        Matrix4f attachmentTransform = new Matrix4f();
        if (bone != null && !bone.isBlank()) {
            BakedModelInstance instance = vehicle.getVehicleModelInstance();
            if (instance == null) {
                return null;
            }
            int boneIndex = instance.getIndex(bone);
            if (boneIndex < 0 || instance.getBone(boneIndex) == null) {
                return null;
            }
            // 调用模型实例骨骼全局变换：与饰品渲染放置时使用的当前姿态一致。
            attachmentTransform.set(instance.getGlobalTransform(boneIndex));
        }
        Vec3 offset = unit.offsetFromBone == null ? Vec3.ZERO : unit.offsetFromBone;
        Vector3f pivot = offset.toVector3f().mulPosition(attachmentTransform);
        // 调用本体载具相对旋转入口：把模型空间锚点随载具姿态换算到世界坐标。
        return vehicle.relativeRotPos(vehicle.position().add(pivot.x, pivot.y, pivot.z), false);
    }

    /** 硬编码一枚“好看的小烟花”：短飞行、大球、金黄+橙红、青色渐变、带拖尾与闪烁。 */
    private static ItemStack createFireworkItem() {
        ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
        CompoundTag fireworks = stack.getOrCreateTagElement("Fireworks");
        fireworks.putByte("Flight", (byte) 0);
        ListTag explosions = new ListTag();
        CompoundTag burst = new CompoundTag();
        burst.putByte("Type", (byte) 1); // 1 = 原版 LARGE_BALL
        burst.putIntArray("Colors", new int[]{0xFFC83D, 0xFF7043});
        burst.putIntArray("FadeColors", new int[]{0x7CE7FF});
        burst.putBoolean("Trail", true);
        burst.putBoolean("Flicker", true);
        explosions.add(burst);
        fireworks.put("Explosions", explosions);
        return stack;
    }
}
