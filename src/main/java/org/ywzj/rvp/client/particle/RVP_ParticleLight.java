package org.ywzj.rvp.client.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;

import java.util.Arrays;

/** 只复用一次 ParticleEngine.render 内、同世界同格普通空气的原版打包光照。 */
public final class RVP_ParticleLight {
    /** 负值要求调用方执行该粒子原有的完整光照逻辑，零亮度是合法结果。 */
    static final int ORIGINAL = -1;
    /** 每线程独立保存同步发射范围和当前绘制的临时表。 */
    private static final ThreadLocal<RVP_ParticleLight> LOCAL = ThreadLocal.withInitial(RVP_ParticleLight::new);
    /** 本体发射范围的嵌套深度，普通破坏方块和其他模组不参与。 */
    private int dustDepth;
    /** 当前绘制使用的世界，离开绘制或发生嵌套时清空。 */
    private ClientLevel world;
    /** 递归视图从内层开始到外层结束均回退，禁止跨视图读旧数据。 */
    private int depth;
    /** 固定容量，每个槽只保留最近一次成功查询，冲突时重新取光。 */
    private final Table table = new Table();

    private RVP_ParticleLight() {}

    public static void beginDust() {
        LOCAL.get().dustDepth++;
    }

    public static void endDust() {
        LOCAL.get().dustDepth--;
    }

    static boolean vehicleDust() {
        return LOCAL.get().dustDepth > 0;
    }

    public static void beginPass() {
        RVP_ParticleLight pass = LOCAL.get();
        // 确认当前通道允许复用，特殊管线完全保留原调用。
        pass.world = ++pass.depth == 1 && RVP_LightingCompatibility.canReuseParticleLight()
                ? Minecraft.getInstance().level : null;
        if (pass.world != null) {
            pass.table.clear();
        }
    }

    public static void endPass() {
        RVP_ParticleLight pass = LOCAL.get();
        pass.world = null;
        pass.depth--;
    }

    /** 调用方传入最终取光点，扬尘的高度偏移必须在向下取整前完成。 */
    static int sample(ClientLevel level, double x, double y, double z) {
        RVP_ParticleLight pass = LOCAL.get();
        if (level != pass.world || level == null) return ORIGINAL;
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        int slot = Table.index(bx, by, bz);
        // 先校验三轴，命中时不构造 BlockPos，也不依赖方块坐标的打包范围。
        int cached = pass.table.read(slot, bx, by, bz);
        if (cached != ORIGINAL) return cached;
        BlockPos pos = new BlockPos(bx, by, bz);
        // isLoaded 同时检查建造高度与区块。发光方块、非标准空气及未加载处均交回原粒子。
        if (!level.isLoaded(pos) || !level.getBlockState(pos).is(Blocks.AIR)) return ORIGINAL;
        int light = LevelRenderer.getLightColor(level, pos);
        pass.table.write(slot, bx, by, bz, light);
        return light;
    }

    /** 不保留粒子或方块引用，清除时只重置亮度标记。 */
    static final class Table {
        /** 槽数为二次幂，容量仅影响命中率。 */
        private static final int SIZE = 8192;
        /** 世界方块坐标 X。 */
        private final int[] xs = new int[SIZE];
        /** 世界方块坐标 Y。 */
        private final int[] ys = new int[SIZE];
        /** 世界方块坐标 Z。 */
        private final int[] zs = new int[SIZE];
        /** 原生打包光照，ORIGINAL 表示本次绘制尚未填充。 */
        private final int[] values = new int[SIZE];

        static int index(int x, int y, int z) {
            return (x * 73856093 ^ y * 19349663 ^ z * 83492791) & (SIZE - 1);
        }

        void clear() {
            Arrays.fill(values, ORIGINAL);
        }

        int read(int slot, int x, int y, int z) {
            return xs[slot] == x && ys[slot] == y && zs[slot] == z ? values[slot] : ORIGINAL;
        }

        void write(int slot, int x, int y, int z, int light) {
            xs[slot] = x;
            ys[slot] = y;
            zs[slot] = z;
            values[slot] = light;
        }
    }
}
