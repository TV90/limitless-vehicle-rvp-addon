package org.ywzj.rvp.client.state;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.settings.KeyModifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.RVP_Keys;

import static org.junit.jupiter.api.Assertions.*;

class RVP_AircraftMarkTest {
    /** 测试世界，避免启动原版注册表。 */
    private static final ResourceLocation WORLD = ResourceLocation.parse("test:flight");
    /** 客户端的个人点状态。 */
    private final RVP_AircraftMark mark = RVP_AircraftMark.INSTANCE;

    @AfterEach void cleanup() { mark.clear(); }

    @Test void defaultBinding() {
        // 默认组合键只在飞行上下文中激活。
        var key = RVP_Keys.AIRCRAFT_MARK;
        assertEquals(KeyModifier.CONTROL, key.getKeyModifier());
        assertEquals("key.keyboard.f", key.getDefaultKey().getName());
        assertSame(mark, key.getKeyConflictContext());
    }

    @Test void togglesOnlyOnHitAndCancelsWithoutPicking() {
        // 天空未命中不改变下次按键含义，取消时不取点。
        mark.toggle(WORLD, () -> null);
        assertNull(mark.position(WORLD));
        mark.toggle(WORLD, () -> Vec3.ZERO);
        assertEquals(Vec3.ZERO, mark.position(WORLD));
        mark.toggle(WORLD, () -> fail("取消时不应取点"));
        assertNull(mark.position(WORLD));
        var next = new Vec3(9, 2, -8);
        mark.toggle(WORLD, () -> next);
        assertEquals(next, mark.position(WORLD));
        assertNull(mark.position(ResourceLocation.parse("test:other")));
        mark.toggle(WORLD, () -> Vec3.ZERO);
        assertNull(mark.position(WORLD));
    }

    @Test void followsFocusOnlyWhileMarked() {
        // 单独锁定不创建个人点，拖动已开启的点后单独解锁仍保留最后坐标。
        var target = new Vec3(5, 9, 12);
        mark.follow(target);
        assertNull(mark.position(WORLD));
        mark.toggle(WORLD, () -> Vec3.ZERO);
        mark.follow(target);
        mark.follow(null);
        assertEquals(target, mark.position(WORLD));
        mark.toggle(WORLD, () -> fail("取消不取点"));
        mark.follow(target);
        assertNull(mark.position(WORLD));
    }

    @Test void clearRemovesPoint() {
        // 世界和对局清理入口都使用同一清除方法。
        mark.toggle(WORLD, () -> Vec3.ZERO);
        mark.clear();
        assertNull(mark.position(WORLD));
    }
}
