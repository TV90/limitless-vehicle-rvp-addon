package org.ywzj.rvp.client.particle;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class RVP_ParticleQuadTest {
    @Test
    void rotationCacheTracksValuesAndIgnoresScratchDeformation() {
        RVP_ParticleQuad q = new RVP_ParticleQuad();
        Quaternionf camera = new Quaternionf().rotationXYZ(.33f, -.47f, .8f);
        Vector3f[] unit = q.facing(camera);
        Vector3f corner = new Vector3f(unit[0]);
        q.reset(-.1f, .1f)[0].mul(5);
        assertEquals(corner, q.facing(camera)[0]);
        camera.rotateZ(.6f);
        assertEquals(new Vector3f(-1, -1, 0).rotate(camera), q.facing(camera)[0]);
        assertNotEquals(corner, q.facing(camera)[0]);
    }

    @Test
    void packedBytesMatchVanillaAcrossFullAndPartialBatches() {
        for (int count : new int[]{1, 128, 129, 261}) {
            assertArrayEquals(capture(count, true), capture(count, false), "quads=" + count);
        }
    }

    /** 逐字节比较顶点位置、非整幅 UV、颜色量化和两路光照。 */
    private byte[] capture(int count, boolean shaders) {
        BufferBuilder builder = new BufferBuilder(128);
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        RVP_ParticleQuad.beginBatch(builder, shaders);
        RVP_ParticleQuad q = RVP_ParticleQuad.LOCAL.get();
        var points = q.facing(new Quaternionf().rotationXYZ(.3f, -.5f, .72f));
        try {
            for (int i = 0; i < count; i++) {
                q.submit(builder, points, i * .1f, 3, -5, .864f,
                        .2f, .7f, .15f, .83f, .91f, .39f, .25f, (i & 127) / 128f, 0x007000e0);
                if (i == 0 && !shaders && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) {
                    // 首片应仍在暂存区，避免两条路径都回退时出现误通过。
                    assertTrue(builder.isCurrentBatchEmpty());
                }
            }
        } finally {
            RVP_ParticleQuad.endBatch();
        }
        var rendered = builder.end();
        try {
            var data = rendered.vertexBuffer();
            assertEquals(count * RVP_ParticleQuad.QUAD_BYTES, data.remaining());
            byte[] out = new byte[data.remaining()];
            data.get(out);
            return out;
        } finally {
            rendered.release();
        }
    }

    @Test
    void tracksMatchOriginalBytesInMixedTranslucentOrder() {
        for (int count : new int[]{1, 128, 129, 261}) {
            // 逐属性写入同时作为外部光影启用时的回退基准。
            assertArrayEquals(tracks(count, true), tracks(count, false), "tracks=" + count);
        }
    }

    /** 使用小缓冲触发扩容，车辙之间插入其它半透明粒子，最后一片之后不做额外冲刷。 */
    private static byte[] tracks(int count, boolean shaders) {
        BufferBuilder out = new BufferBuilder(32);
        out.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        var writer = RVP_ParticleQuad.LOCAL.get();
        float[] offsets = new float[12];
        for (int n = 0; n < count; n++) {
            if (n > 0) {
                for (int i = 0; i < 4; i++) {
                    out.vertex(n, i, -1).uv(0, 1).color(23, 4, 56, 78).uv2(0x00f00080).endVertex();
                }
            }
            // 复现贴花出生时缓存的四角以及远坐标下先减相机、后转 float 的顺序。
            var rotation = new Quaternionf().rotateY(n * -.37f).rotateX((float) (Math.PI / 2));
            for (int i = 0; i < 4; i++) {
                var corner = new Vector3f(i < 2 ? -1 : 1, i == 0 || i == 3 ? -1 : 1, 0)
                        .rotate(rotation).mul(.175f + n * .001f);
                offsets[3*i] = corner.x;
                offsets[3*i+1] = corner.y;
                offsets[3*i+2] = corner.z;
            }
            float x = (float) (29_999_940.0123 + n * .01 - 29_999_950.8712);
            float y = (float) (-37.25 + .001 - 4.3);
            float z = (float) (-29_999_999.875 + 29_999_998.432);
            float alpha = (200 - n % 201) / 200f;
            int light = ((n % 16) << 20) | (((n / 16) % 16) << 4);
            // 明确断言命中，避免两边都回退造成假阳性。
            boolean packed = writer.tryTrack(out, shaders, offsets, x, y, z,
                    .15f, .24f, .57f, .76f, .91f, .4f, .08f, alpha, light);
            assertEquals(!shaders && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN, packed);
            if (!packed) {
                for (int i = 0; i < 4; i++) {
                    out.vertex(x+offsets[i*3], y+offsets[i*3+1], z+offsets[i*3+2])
                            .uv(i < 2 ? .57f : .15f, i == 0 || i == 3 ? .76f : .24f)
                            .color(.91f, .4f, .08f, alpha).uv2(light).endVertex();
                }
            }
            assertFalse(out.isCurrentBatchEmpty());
            assertSame(DefaultVertexFormat.ELEMENT_POSITION, out.currentElement());
        }
        var rendered = out.end();
        try {
            var data = rendered.vertexBuffer();
            assertEquals((2 * count - 1) * RVP_ParticleQuad.QUAD_BYTES, data.remaining());
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            return bytes;
        } finally {
            rendered.release();
        }
    }

    @Test
    void tracksLeaveUnsupportedBuffersUntouched() {
        BufferBuilder out = new BufferBuilder(64);
        // 同样以 POSITION 起始的布局不能误判为粒子。
        out.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        rejected(out);
        out.endOrDiscardIfEmpty();
        out.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.PARTICLE);
        rejected(out);
        out.endOrDiscardIfEmpty();
        out.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        out.vertex(1, 2, 3);
        rejected(out);
        out.endOrDiscardIfEmpty();
        BufferBuilder custom = new BufferBuilder(64) {};
        custom.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        rejected(custom);
        custom.endOrDiscardIfEmpty();
    }

    private static void rejected(BufferBuilder out) {
        var cursor = out.currentElement();
        // 回退前不能提前追加顶点或改变属性位置。
        assertFalse(RVP_ParticleQuad.LOCAL.get().tryTrack(out, false, new float[12],
                0, 0, 0, 0, 0, 1, 1, 1, 1, 1, .5f, 0));
        assertSame(cursor, out.currentElement());
        assertTrue(out.isCurrentBatchEmpty());
    }

    @Test
    void sectionBoundsIncludeAdjacentShapesExactPlanesAndNegativeCoordinates() {
        assertEquals(-1, RVP_WreckSparkParticle.lowSection(1, 0));
        assertEquals(1, RVP_WreckSparkParticle.highSection(15, 0));
        assertEquals(-2, RVP_WreckSparkParticle.lowSection(-12.2, -3.2));
        assertEquals(0, RVP_WreckSparkParticle.highSection(-3, 2.1));
        assertEquals(0, RVP_WreckSparkParticle.lowSection(3.125, 4));
        assertEquals(0, RVP_WreckSparkParticle.highSection(13.75, -4));
    }
}
