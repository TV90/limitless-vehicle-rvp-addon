package org.ywzj.rvp.client.ornament;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/**
 * 客户端本地原版烟花火箭：沿用原版上升、粒子与发射声；
 * 因客户端本地实体不会执行服务端的 {@code explode()}，到寿命后手动触发原版爆散事件并移除。
 */
@OnlyIn(Dist.CLIENT)
final class RVP_ClientFireworkRocket extends FireworkRocketEntity {

    /** 到点爆发所用的刻数（按 Fireworks.Flight 以原版同型公式估算）。 */
    private final int burstTick;

    /** 客户端本地存活刻计数。 */
    private int clientLife;

    RVP_ClientFireworkRocket(Level level, double x, double y, double z, ItemStack stack) {
        super(level, x, y, z, stack);
        CompoundTag fireworks = stack.getTagElement("Fireworks");
        int flight = fireworks == null ? 0 : Math.max(0, fireworks.getByte("Flight"));
        // 原版寿命约为 10*(Flight+1)+0~11 刻；这里取 10*(Flight+1)+8 作为本地爆发点。
        this.burstTick = 10 * (flight + 1) + 8;
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide) {
            this.discard();
            return;
        }
        this.clientLife++;
        if (this.clientLife >= this.burstTick) {
            // 原版实体事件 17：客户端 createFireworks 生成爆散粒子与爆炸音效，不执行服务端伤害结算。
            this.handleEntityEvent((byte) 17);
            this.discard();
        }
    }
}
