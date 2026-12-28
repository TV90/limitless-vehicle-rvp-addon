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
    void sectionBoundsIncludeAdjacentShapesExactPlanesAndNegativeCoordinates() {
        assertEquals(-1, RVP_WreckSparkParticle.lowSection(1, 0));
        assertEquals(1, RVP_WreckSparkParticle.highSection(15, 0));
        assertEquals(-2, RVP_WreckSparkParticle.lowSection(-12.2, -3.2));
        assertEquals(0, RVP_WreckSparkParticle.highSection(-3, 2.1));
        assertEquals(0, RVP_WreckSparkParticle.lowSection(3.125, 4));
        assertEquals(0, RVP_WreckSparkParticle.highSection(13.75, -4));
    }
}
