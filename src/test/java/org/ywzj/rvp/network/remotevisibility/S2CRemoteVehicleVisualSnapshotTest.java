package org.ywzj.rvp.network.remotevisibility;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.util.RVP_RemoteVehicleViewPolicy;
import org.ywzj.rvp.config.RVP_CommonConfig.RemoteVehicleBillboardSource;
import org.ywzj.rvp.config.RVP_CommonConfig.RemoteVehicleSnapshotWarmupMode;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot.LauncherDeployPhase;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot.LauncherDeployVisualState;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot.RotatablePartState;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot.SwitchablePartKind;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot.SwitchablePartState;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class S2CRemoteVehicleVisualSnapshotTest {
    /** 测试快照使用的维度 ID。 */
    private static final ResourceLocation DIMENSION =
            new ResourceLocation("minecraft", "overworld");
    /** 测试条目使用的载具实体类型 ID。 */
    private static final ResourceLocation ENTITY_TYPE =
            new ResourceLocation("ywzj_vehicle", "fixed_wing_vehicle");
    /** 测试条目使用的车型数据 ID。 */
    private static final ResourceLocation VEHICLE_ID =
            new ResourceLocation("rvp", "test_aircraft");
    /** 测试条目使用的显示变体 ID。 */
    private static final ResourceLocation DISPLAY_ID =
            new ResourceLocation("rvp", "test_aircraft_display");

    @Test
    void optionalVisualsPreserveLightsAndAmmo() {
        var entries = List.of(entry(41), entry(42));
        var msg = new S2CRemoteVehicleVisualSnapshot(DIMENSION, 20, 3, true, false,
                RemoteVehicleBillboardSource.SLOT_TEXTURE, RemoteVehicleSnapshotWarmupMode.MODEL,
                25, new RVP_RemoteVehicleViewPolicy(true, 16), entries, List.of(
                new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, 0, 0),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(1, 0, 1, 12),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(1, 2, -1, 1)));
        assertEquals(msg, roundTrip(msg));
        assertEquals(List.of(), roundTrip(snapshot(20, 3, entries)).visualParts());
    }

    @Test
    void twoEmptyVehiclesKeepIndependentSelections() {
        var entries = List.of(entry(41), entry(42));
        var both = new S2CRemoteVehicleVisualSnapshot(DIMENSION, 20, 3, true, false,
                RemoteVehicleBillboardSource.SLOT_TEXTURE, RemoteVehicleSnapshotWarmupMode.MODEL,
                25, new RVP_RemoteVehicleViewPolicy(true, 16), entries, List.of(
                new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, 0, 0, 1),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(1, 0, 0, 0, 0),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(1, 1, 4095, 12, 4095),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 2, -1, 1)));
        assertEquals(both, roundTrip(both));
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, -1, 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, 1, 0, 4096));
    }

    @Test
    void visualPartsRejectInvalidVehicleAndLight() {
        for (var ammo : List.of(new S2CRemoteVehicleVisualSnapshot.PartVisual(1, 0, 0, 3),
                new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 4096, 0, 3))) {
            assertThrows(IllegalArgumentException.class, () -> new S2CRemoteVehicleVisualSnapshot(
                    DIMENSION, 20, 3, true, false, RemoteVehicleBillboardSource.SLOT_TEXTURE,
                    RemoteVehicleSnapshotWarmupMode.MODEL, 25, new RVP_RemoteVehicleViewPolicy(true, 16),
                    List.of(entry(42)), List.of(ammo)));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.PartVisual(0, 0, -1, 2));
    }

    @Test
    void codecRoundTripPreservesEveryField() {
        S2CRemoteVehicleVisualSnapshot message = new S2CRemoteVehicleVisualSnapshot(
                DIMENSION,
                12_345L,
                17L,
                true,
                true,
                RemoteVehicleBillboardSource.SLOT_TEXTURE,
                RemoteVehicleSnapshotWarmupMode.MODEL,
                73, new RVP_RemoteVehicleViewPolicy(true, 16),
                List.of(entry(42)));

        assertEquals(message, roundTrip(message));
    }

    @Test
    void emptySnapshotRoundTrips() {
        S2CRemoteVehicleVisualSnapshot message =
                snapshot(0L, 0L, List.of());

        assertEquals(message, roundTrip(message));
    }

    @Test
    void maximumEntryCountIsAcceptedAndDefensivelyCopied() {
        List<S2CRemoteVehicleVisualSnapshot.Entry> mutable = new ArrayList<>();
        for (int index = 0; index < S2CRemoteVehicleVisualSnapshot.MAX_ENTRIES; index++) {
            mutable.add(entry(index));
        }
        S2CRemoteVehicleVisualSnapshot message =
                snapshot(1L, 1L, mutable);
        mutable.clear();

        assertEquals(S2CRemoteVehicleVisualSnapshot.MAX_ENTRIES, message.entries().size());
        assertEquals(message, roundTrip(message));
    }

    @Test
    void entryCountAboveLimitIsRejectedByConstructorAndDecoder() {
        List<S2CRemoteVehicleVisualSnapshot.Entry> entries = new ArrayList<>();
        for (int index = 0; index <= S2CRemoteVehicleVisualSnapshot.MAX_ENTRIES; index++) {
            entries.add(entry(index));
        }
        assertThrows(IllegalArgumentException.class,
                () -> snapshot(1L, 1L, entries));

        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeResourceLocation(DIMENSION);
            buffer.writeLong(1L);
            buffer.writeLong(1L);
            writeDefaultPolicy(buffer);
            buffer.writeVarInt(S2CRemoteVehicleVisualSnapshot.MAX_ENTRIES + 1);
            assertThrows(DecoderException.class, () -> S2CRemoteVehicleVisualSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void invalidIdentifiersAndNegativeMetadataAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> snapshot(1L, -1L, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.Entry(-1, ENTITY_TYPE, VEHICLE_ID, DISPLAY_ID,
                        Vec3.ZERO, Vec3.ZERO, 0.0F, 0.0F, 0.0F, 0.0D,
                        false, false, 0.0F, 0.0F));
        assertThrows(NullPointerException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.Entry(1, null, VEHICLE_ID, DISPLAY_ID,
                        Vec3.ZERO, Vec3.ZERO, 0.0F, 0.0F, 0.0F, 0.0D,
                        false, false, 0.0F, 0.0F));

        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeResourceLocation(DIMENSION);
            buffer.writeLong(1L);
            buffer.writeLong(1L);
            writeDefaultPolicy(buffer);
            buffer.writeVarInt(1);
            buffer.writeVarInt(1);
            buffer.writeUtf("invalid entity type");
            assertThrows(DecoderException.class, () -> S2CRemoteVehicleVisualSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void invalidBillboardEnumOrdinalIsRejected() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeResourceLocation(DIMENSION);
            buffer.writeLong(1L);
            buffer.writeLong(1L);
            buffer.writeBoolean(true);
            buffer.writeBoolean(false);
            buffer.writeVarInt(999);
            assertThrows(DecoderException.class, () -> S2CRemoteVehicleVisualSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void nonFiniteAndNegativeAglValuesAreRejected() {
        assertInvalidNumbers(new Vec3(Double.NaN, 2.0D, 3.0D), Vec3.ZERO,
                0.0F, 0.0F, 0.0F, 0.0D, 0.0F, 0.0F);
        assertInvalidNumbers(Vec3.ZERO, new Vec3(0.0D, Double.POSITIVE_INFINITY, 0.0D),
                0.0F, 0.0F, 0.0F, 0.0D, 0.0F, 0.0F);
        assertInvalidNumbers(Vec3.ZERO, Vec3.ZERO,
                Float.NaN, 0.0F, 0.0F, 0.0D, 0.0F, 0.0F);
        assertInvalidNumbers(Vec3.ZERO, Vec3.ZERO,
                0.0F, 0.0F, 0.0F, -0.01D, 0.0F, 0.0F);
        assertInvalidNumbers(Vec3.ZERO, Vec3.ZERO,
                0.0F, 0.0F, 0.0F, 0.0D, Float.POSITIVE_INFINITY, 0.0F);
        assertInvalidNumbers(Vec3.ZERO, Vec3.ZERO,
                0.0F, 0.0F, 0.0F, 0.0D, 0.0F, Float.NaN);
    }

    /** 验证嵌套部件状态数量受到构造端硬上限保护。 */
    @Test
    void nestedVisualStateCountAboveLimitIsRejected() {
        List<RotatablePartState> states = new ArrayList<>();
        for (int index = 0; index <= S2CRemoteVehicleVisualSnapshot.MAX_ROTATABLE_PARTS; index++) {
            states.add(new RotatablePartState(index, 0.0F, 0.0F));
        }
        assertThrows(IllegalArgumentException.class, () -> new S2CRemoteVehicleVisualSnapshot.Entry(
                1, ENTITY_TYPE, VEHICLE_ID, DISPLAY_ID, Vec3.ZERO, Vec3.ZERO,
                0.0F, 0.0F, 0.0F, 0.0D, false, false, 0.0F, 0.0F,
                states, List.of(), List.of()));
    }

    private static void assertInvalidNumbers(Vec3 position, Vec3 velocity,
                                             float xRot, float yRot, float zRot,
                                             double heightAboveGround,
                                             float power, float engineSpeed) {
        assertThrows(IllegalArgumentException.class,
                () -> new S2CRemoteVehicleVisualSnapshot.Entry(
                        1, ENTITY_TYPE, VEHICLE_ID, DISPLAY_ID,
                        position, velocity, xRot, yRot, zRot, heightAboveGround,
                        false, true, power, engineSpeed));
    }

    private static S2CRemoteVehicleVisualSnapshot.Entry entry(int entityId) {
        return new S2CRemoteVehicleVisualSnapshot.Entry(
                entityId,
                ENTITY_TYPE,
                VEHICLE_ID,
                DISPLAY_ID,
                new Vec3(12.5D, 96.0D, -23.75D),
                new Vec3(0.25D, -0.5D, 1.5D),
                12.5F,
                -179.0F,
                33.25F,
                84.5D,
                true,
                true,
                75.0F,
                62.5F,
                List.of(
                        new RotatablePartState(2, -15.5F, 178.0F),
                        new RotatablePartState(3, 7.25F, -179.0F)),
                List.of(
                        new SwitchablePartState(4, SwitchablePartKind.LANDING_GEAR, true),
                        new SwitchablePartState(5, SwitchablePartKind.WEAPON_BAY, false)),
                List.of(new LauncherDeployVisualState(
                        "main_launcher", 6, 3, LauncherDeployPhase.DEPLOYING,
                        17, -42.5F, 3.6D)));
    }

    private static S2CRemoteVehicleVisualSnapshot roundTrip(S2CRemoteVehicleVisualSnapshot message) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CRemoteVehicleVisualSnapshot.encode(message, buffer);
            return S2CRemoteVehicleVisualSnapshot.decode(buffer);
        } finally {
            buffer.release();
        }
    }

    /** 创建使用协议默认 Billboard 策略的测试快照。 */
    private static S2CRemoteVehicleVisualSnapshot snapshot(
            long gameTime, long sequence, List<S2CRemoteVehicleVisualSnapshot.Entry> entries) {
        return new S2CRemoteVehicleVisualSnapshot(
                DIMENSION,
                gameTime,
                sequence,
                true,
                false,
                RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT,
                RemoteVehicleSnapshotWarmupMode.HIDE,
                25, RVP_RemoteVehicleViewPolicy.DEFAULT,
                entries);
    }

    /** 向手工构造的协议缓冲写入默认 Billboard 策略头。 */
    private static void writeDefaultPolicy(FriendlyByteBuf buffer) {
        buffer.writeBoolean(true);
        buffer.writeBoolean(false);
        buffer.writeEnum(RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT);
        buffer.writeEnum(RemoteVehicleSnapshotWarmupMode.HIDE);
        buffer.writeInt(25);
        buffer.writeBoolean(false);
        buffer.writeVarInt(32);
    }

    /** 验证禁用值、零和最大高度不会在协议往返中丢失。 */
    @Test
    void heightThresholdSpecialValuesRoundTrip() {
        for (int threshold : new int[]{-1, 0, Integer.MAX_VALUE}) {
            var message = new S2CRemoteVehicleVisualSnapshot(
                    DIMENSION, 1L, 1L, true, false,
                    RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT,
                    RemoteVehicleSnapshotWarmupMode.HIDE, threshold, RVP_RemoteVehicleViewPolicy.DEFAULT, List.of(entry(42)));
            // 调用测试编解码辅助，验证服务端高度策略完整保留。
            assertEquals(message, roundTrip(message));
        }
    }

    /** 验证非法负阈值在构造端和网络解码端均被拒绝。 */
    @Test
    void heightThresholdBelowDisabledSentinelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new S2CRemoteVehicleVisualSnapshot(
                DIMENSION, 1L, 1L, true, false,
                RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT,
                RemoteVehicleSnapshotWarmupMode.HIDE, -2, RVP_RemoteVehicleViewPolicy.DEFAULT, List.of()));
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeResourceLocation(DIMENSION);
            buffer.writeLong(1L);
            buffer.writeLong(1L);
            buffer.writeBoolean(true);
            buffer.writeBoolean(false);
            buffer.writeEnum(RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT);
            buffer.writeEnum(RemoteVehicleSnapshotWarmupMode.HIDE);
            buffer.writeInt(-2);
            buffer.writeBoolean(false);
            buffer.writeVarInt(32);
            buffer.writeVarInt(0);
            // 调用实际网络解码入口，确认不能接受非法阈值。
            assertThrows(DecoderException.class, () -> S2CRemoteVehicleVisualSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
    }
    /** 显式许可和拒绝、两端视距上下限均必须完整下发。 */
    @Test
    void viewPermissionAndActualRangeRoundTrip() {
        for (boolean allowed : new boolean[]{false, true}) {
            for (int chunks : new int[]{2, 8, 16, 32}) {
                var message = new S2CRemoteVehicleVisualSnapshot(
                        DIMENSION, 1L, 1L, true, false,
                        RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT,
                        RemoteVehicleSnapshotWarmupMode.HIDE, 25,
                        new RVP_RemoteVehicleViewPolicy(allowed, chunks), List.of());
                assertEquals(message, roundTrip(message));
            }
        }
    }

    /** 网络端非法视距不得变成大范围显示许可。 */
    @Test
    void invalidViewDistanceIsRejectedByDecoder() {
        for (int chunks : new int[]{-1, 0, 1, 33, Integer.MAX_VALUE}) {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buffer.writeResourceLocation(DIMENSION);
                buffer.writeLong(1L);
                buffer.writeLong(1L);
                buffer.writeBoolean(true);
                buffer.writeBoolean(false);
                buffer.writeEnum(RemoteVehicleBillboardSource.DYNAMIC_SNAPSHOT);
                buffer.writeEnum(RemoteVehicleSnapshotWarmupMode.HIDE);
                buffer.writeInt(25);
                buffer.writeBoolean(true);
                buffer.writeVarInt(chunks);
                buffer.writeVarInt(0);
                assertThrows(DecoderException.class, () -> S2CRemoteVehicleVisualSnapshot.decode(buffer));
            } finally {
                buffer.release();
            }
        }
    }

}
