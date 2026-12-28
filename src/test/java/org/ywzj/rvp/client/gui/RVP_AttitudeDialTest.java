package org.ywzj.rvp.client.gui;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;

/** 使用与游戏相同的三角形输出验证边界、方向和座位避让。 */
class RVP_AttitudeDialTest {
    @Test void staysClearOfStatusAndSeats() {
        for (int[] screen : new int[][]{{1920,991},{2560,1440},{1024,768},{3440,1440},{800,800},{540,960}}) {
            for (int seats : new int[]{1,2,3,4,6,8,12}) {
                float width = screen[0] * 480f / screen[1];
                float size = Math.min(112,Math.min(252,Math.max(140,width/2 - 36)) * .52f);
                var dial = RVP_AttitudeDial.layout(width, seats);
                float r = dial.diameter() / 2;
                assertTrue(dial.x() - r >= 0 && dial.x() + r <= width);
                assertTrue(dial.y() + r <= 456 && dial.y() - r >= 0);
                assertTrue(dial.y()+r <= 456-size-18 || (dial.x()-r >= 18+size+4
                        && dial.y()-r >= 456-size+14*seats && dial.x()+r <= width/2-112));
            }
        }
        var shot = RVP_AttitudeDial.layout(1920*480f/991, 2);
        assertEquals(76, shot.diameter());
        assertEquals(172, shot.x());
    }

    @Test void noFlippedOrOutOfBoundsTriangles() {
        for (int pitch=-180; pitch<=180; pitch+=5) {
            RVP_AttitudeDial.draw(pitch, 2.3*pitch, (color, ax,ay,bx,by,cx,cy) -> {
                assertTrue((bx-ax)*(cy-ay) <= (by-ay)*(cx-ax) + 1e-7);
                assertTrue(Math.hypot(ax,ay) <= 80.001 && Math.hypot(bx,by) <= 80.001 && Math.hypot(cx,cy) <= 80.001);
            });
        }
    }

    @Test void squareScreenAtAllResolutions() throws IOException {
        for (int size : new int[]{256,512,1024}) {
            var image = new BufferedImage(5*size,size,BufferedImage.TYPE_INT_RGB);
            int index = 0;
            for (int[] angles : new int[][]{{0,0},{12,-24},{-14,38},{0,180},{78,5}}) {
                var part = image.getSubimage(index++*size,0,size,size);
                var g = part.createGraphics();
                g.translate(size/2,size/2);
                g.scale(size/160d,size/160d);
                RVP_AttitudeDial.draw(angles[0],angles[1],true,(color, ax,ay,bx,by,cx,cy) -> {
                    assertTrue((bx-ax)*(cy-ay) <= (by-ay)*(cx-ax) + 1e-7);
                    var path = new Path2D.Double();
                    path.moveTo(ax,ay);path.lineTo(bx,by);path.lineTo(cx,cy);path.closePath();
                    g.setColor(new Color(color));
                    g.fill(path);
                });
                g.dispose();
                for (int x : new int[]{0,size-1}) for (int y : new int[]{0,size-1}) {
                    assertNotEquals(0xff000000,part.getRGB(x,y));
                }
                assertEquals(0xffffc450,part.getRGB(size/2,size/2));
            }
            assertEquals(0xff21618b,image.getRGB(size/8,size/4));
            assertEquals(0xff835337,image.getRGB(size/8,3*size/4));
            assertEquals(0xff835337,image.getRGB(3*size+size/8,size/4));
            assertEquals(0xff21618b,image.getRGB(4*size+size/8,3*size/4));
            if (size==256) ImageIO.write(image,"png",new File("build/attitude-screen-preview.png"));
        }
    }

    @Test void attitudePreview() throws IOException {
        var image = new BufferedImage(5*180,180,BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new Color(0x26333d));
        g.fillRect(0,0,image.getWidth(),image.getHeight());
        g.translate(90,90);
        for (int[] angles : new int[][]{{0,0},{12,-24},{-14,38},{0,180},{78,5}}) {
            // 直接栅格化生产几何，保留离线预览供人工核对。
            RVP_AttitudeDial.draw(angles[0],angles[1],(color, ax,ay,bx,by,cx,cy) -> {
                var path = new Path2D.Double();
                path.moveTo(ax,ay);path.lineTo(bx,by);path.lineTo(cx,cy);path.closePath();
                g.setColor(new Color(color));
                g.fill(path);
            });
            g.translate(180,0);
        }
        g.dispose();
        ImageIO.write(image,"png",new File("build/attitude-preview.png"));
        // 平飞上蓝下棕，抬头天空增加，俯冲地面增加，倒飞天地交换。
        assertEquals(0xff21618b,image.getRGB(56,72));
        assertEquals(0xff835337,image.getRGB(56,108));
        assertEquals(0xff21618b,image.getRGB(270,104));
        assertEquals(0xff835337,image.getRGB(450,76));
        assertEquals(0xff835337,image.getRGB(596,72));
        assertEquals(0xff21618b,image.getRGB(596,108));
    }
}
