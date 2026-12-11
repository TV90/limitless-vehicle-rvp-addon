package org.ywzj.rvp.weapon.effects;

/**
 * 普通方块破坏窗口。活跃期间，RVP 弹体使用即时射线收集和普通掉落路径。
 * 弹体引爆时按服务端配置或 RVP 核爆视觉模式进入该窗口，地形与实体分开结算时两次调用均适用。
 */
public final class RVP_ExplosionImmediatePath {

    /** 当前线程是否正在结算普通地形破坏，允许爆炸事件同步引发另一次爆炸。 */
    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

    private RVP_ExplosionImmediatePath() {}

    public static boolean active() {
        return Boolean.TRUE.equals(ACTIVE.get());
    }

    public static void run(Runnable action) {
        if (active()) {
            action.run();
            return;
        }
        ACTIVE.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            ACTIVE.remove();
        }
    }
}
