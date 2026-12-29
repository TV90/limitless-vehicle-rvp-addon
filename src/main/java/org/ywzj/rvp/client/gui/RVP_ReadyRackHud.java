package org.ywzj.rvp.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

/** 只读取服务端同步的弹膛、弹架、库存，不用客户端不存在的库存能力。 */
public final class RVP_ReadyRackHud {
    private RVP_ReadyRackHud() {}

    private static RVP_WeaponBase active(AbstractVehicleWeapon<?> weapon) {
        return RVP_WeaponResolveHelper.unwrap(weapon) instanceof RVP_WeaponBase w && w.rackDisplay() >= 0 ? w : null;
    }

    public static String readout(AbstractVehicleWeapon<?> weapon) {
        var w = active(weapon);
        if (w == null) return null;
        return org.ywzj.rvp.weapon.core.RVP_ReadyRack.readout(w.getRemainAmmo(), w.rackDisplay(), w.rackReserve());
    }

    /** 兼容原生面板的 40% 宽度限制，按文字实际像素等比收缩。 */
    public static boolean draw(GuiGraphics g, Font font, AbstractVehicleWeapon<?> weapon,
                               float left, float top, float width, boolean compact) {
        String text = readout(weapon);
        if (text == null) return false;
        int sep = text.indexOf('/');
        String chamber = text.substring(0, sep);
        String rest = text.substring(sep);
        float first = font.width(chamber) * 1.45f;
        float scale = Math.min(compact ? .7f : 1.45f, width / (first + font.width(rest)));
        g.pose().pushPose();
        g.pose().translate(left + width, top, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, rest, -font.width(rest), 2, 0xffe0e4e7, true);
        g.pose().translate(-font.width(rest), 0, 0);
        g.pose().scale(1.45f, 1.45f, 1);
        g.drawString(font, chamber, -font.width(chamber), 0, chamber.equals("0") ? 0xffffb46b : -1, true);
        g.pose().popPose();
        return true;
    }

    /** 替换本体固定的 reload.time 分母。灰色为装膛，底部浅蓝细线为不停火补架。 */
    public static boolean progress(GuiGraphics g, AbstractVehicleWeapon<?> weapon, float left, float top,
                                   float right, float bottom) {
        var w = active(weapon);
        if (w == null) return false;
        int status = w.rackDisplay();
        boolean feed = (status & (1 << 18)) != 0;
        float fraction = ((status >>> 8) & 1023) / 1000f;
        if (fraction > 0) {
            g.fill(Math.round(left), Math.round(feed ? bottom - 2 : top),
                    Math.round(left + (right - left) * fraction), Math.round(bottom),
                    feed ? 0xd594d8ee : 0x70808080);
        }
        return true;
    }
}
