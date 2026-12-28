package org.ywzj.rvp.client.map.api;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;

/** 客户端战术地图扩展。纹理由提供方持有，地图只在当前帧借用。 */
public final class RVP_TacticalMapApi {
    /** 客户端初始化时注册的唯一地图提供方。 */
    private static Provider provider;

    private RVP_TacticalMapApi() {}

    public interface Provider {
        /** 每次开屏独立绑定当前世界，未参与时返回空。 */
        @Nullable Session open(ResourceLocation dimension);
    }

    /** 只读地图投影，使用原生地图的设计坐标，限绘制回调期间使用。 */
    public interface View {
        /** @return 地图左边界，单位 GUI 像素。 */ int mapLeft();
        /** @return 地图上边界，单位 GUI 像素。 */ int mapTop();
        /** @return 地图右边界，单位 GUI 像素。 */ int mapRight();
        /** @return 地图下边界，单位 GUI 像素。 */ int mapBottom();
        /** @return 当前地图比例，单位格/像素。 */ double blocksPerPixel();
        /** 把屏幕横坐标转换为世界 X。 */ double screenToWorldX(double screenX);
        /** 把屏幕纵坐标转换为世界 Z。 */ double screenToWorldZ(double screenY);
        /** 把世界 X 转换为屏幕横坐标。 */ double worldToScreenX(double worldX);
        /** 把世界 Z 转换为屏幕纵坐标。 */ double worldToScreenY(double worldZ);
        /** 绘制一条经过地图裁剪的世界坐标线段。 */
        void drawWorldLine(GuiGraphics graphics, double worldX0, double worldZ0,
                           double worldX1, double worldZ1, int color);
        /** 当前地图已有同一位置、半径和角宽的雷达范围。 */
        boolean hasRadar(double x, double z, double radius, double span);
        /** 当前地图已有同一轨道。 */
        boolean hasOrbit(double x, double z, double radius);
    }

    /** 只提供当帧可见性查询和纯绘制能力，不创建可点击目标或武器锁定。 */
    public interface Units {
        /** 本帧在当前世界已绘制的单位或即将绘制的原生远程标记。 */
        boolean drawn(int entityId);
        /** 在世界位置补画人员，返回是否在可见区域内。 */
        boolean drawPerson(GuiGraphics graphics, double x, double z, int color);
        /** 按载具资源和世界航向补画车型图标，返回是否在可见区域内。 */
        boolean drawVehicle(GuiGraphics graphics, double x, double z, float yaw,
                            ResourceLocation model, boolean uav, int color);
        /** 无实体身份的区域情报仅画中性位置点。 */
        void drawContact(GuiGraphics graphics, double x, double z);
    }

    public interface Session {
        /** 每帧复查归属，失效后本次开屏不再重新绑定。 */
        boolean valid(ResourceLocation dimension);
        /** 纹理未就绪时继续使用原生地形。 */
        @Nullable Background background();
        /** 网格之后、雷达之前绘制地面范围。 */
        default void drawGround(View view, GuiGraphics graphics) {}
        /** 雷达之后、实体之前绘制标注。 */
        default void drawSymbols(View view, GuiGraphics graphics, float partialTick) {}
        /** 原生单位绘制后同步补画，不得保存当帧查询或从绘制结果推断权限。 */
        default void drawUnits(Units units, GuiGraphics graphics) {}
    }

    /**
     * 北向底图，坐标表示整幅纹理最外缘，单位为格。
     * @param texture 已上传的纹理
     * @param minX 西边缘
     * @param minZ 北边缘
     * @param maxX 东边缘
     * @param maxZ 南边缘
     */
    public record Background(ResourceLocation texture, double minX, double minZ, double maxX, double maxZ) {
        /** 容纳整张图所需的最大缩放范围，保留原有缩小能力。 */
        public double zoomLimit(int width, int height) {
            return Math.max(32, Math.max((maxX - minX) / width, (maxZ - minZ) / height));
        }
    }

    public static void registerProvider(Provider value) {
        if (provider != null) throw new IllegalStateException("Tactical map provider already registered");
        provider = value;
    }

    public static @Nullable Session open(@Nullable ResourceLocation dimension) {
        // 只在实际开屏时向提供方申请会话。
        return provider == null || dimension == null ? null : provider.open(dimension);
    }
}
