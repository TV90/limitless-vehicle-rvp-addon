package org.ywzj.rvp.drive;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;

/** 登录时协商两把方向密钥，每个方向的探测和运动共用序号空间与防重放窗口。 */
public final class RVP_DriveDatagram {
    /** 固定头为连接分派号、方向内序号与消息种类，全部参与认证。 */
    private static final int HEADER = 17;
    /** 8 字节挑战或回显，16 字节认证标签。 */
    public static final int SIZE = HEADER + 8 + 16;
    /** 控制帧固定为类型 0～3。输入和单次操作只允许上行，运动和采纳回执只允许下行。 */
    private static final int MOTION = 4, INPUT = 5, APPLIED = 6, ACTION = 7, PAIR = 8;
    /** 同一登录下用驾驶代次区分换车。输入正文另含序号、时间、按键与两轴。 */
    public static final int INPUT_SIZE = HEADER + 34 + 16;
    /** 无可捎带的运动快照时单独确认驾驶代次及已采纳序号。 */
    public static final int APPLIED_SIZE = HEADER + 16 + 16;
    /** 单次操作与连续输入独立确认。 */
    public static final int ACTION_SIZE = HEADER + RVP_DriveAction.BYTES + 16;
    /** 同一认证封装，固定长度，额外字节和截断均拒绝。 */
    public static final int MOTION_SIZE = HEADER + RVP_DriveSnapshot.BYTES + 16;
    /** 自车在前，只读邻车在后，共用原有认证封装。 */
    public static final int PAIR_SIZE = MOTION_SIZE + RVP_DriveSnapshot.BYTES;
    public record Pair(RVP_DriveSnapshot self, RVP_DriveSnapshot observed) {}
    /** 单个密钥到达保守上限前换新会话，绝不归零复用。 */
    private static final long LIMIT = 0xffff_ffffL;
    /** 主连接签发的分派号，不能据此授予驾驶权。 */
    public final long id;
    /** 本端是否为服务端，决定收发密钥与允许的消息类型。 */
    private final boolean server;
    /** 本端发送密钥。 */
    private final SecretKeySpec tx;
    /** 另一方向的独立接收密钥。 */
    private final SecretKeySpec rx;
    /** 已消耗的发送序号，发送失败也不回退。 */
    private long sent;
    /** 最近已认证序号的高水位。 */
    private long highest;
    /** 覆盖最近 64 个序号，允许有限乱序。 */
    private long seen;

    public enum Kind { PING, PROOF, CHALLENGE, READY }
    public record Frame(Kind kind, long sequence, long value) {}
    public record Command(long driving, RVP_DriveWire.Input input) {}
    public record Applied(long driving, long sequence) {}

    public RVP_DriveDatagram(long id, byte[] keys, boolean server) {
        if (id == 0 || keys.length != 32) throw new IllegalArgumentException("drive link");
        this.id = id;
        this.server = server;
        tx = new SecretKeySpec(keys, server ? 16 : 0, 16, "AES");
        rx = new SecretKeySpec(keys, server ? 0 : 16, 16, "AES");
    }

    /** 随机的会话密钥每次登录重新生成。方向和序号组成 96 位 IV。 */
    private static Cipher cipher(int mode, SecretKeySpec key, boolean down, long sequence) throws GeneralSecurityException {
        var iv = ByteBuffer.allocate(12).putInt(down ? 1 : 0).putLong(sequence);
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, iv.array()));
        return cipher;
    }

    public boolean expiring() {
        return sent >= LIMIT - 256 || highest >= LIMIT - 256;
    }

    public long sent() { return sent; }

    public ByteBuffer seal(Kind kind, long value) throws GeneralSecurityException {
        return seal(kind.ordinal(), ByteBuffer.allocate(8).putLong(value).array());
    }

    public ByteBuffer sealMotion(RVP_DriveSnapshot value) throws GeneralSecurityException {
        // 超范围时交回可靠通道，不产生有损回绕的运动报文。
        return seal(MOTION, value.encode());
    }

    public ByteBuffer sealInput(long driving, RVP_DriveWire.Input input) throws GeneralSecurityException {
        return seal(INPUT, input.write(ByteBuffer.allocate(34).putLong(driving)).array());
    }

    public ByteBuffer sealAction(RVP_DriveAction action) throws GeneralSecurityException {
        return seal(ACTION, action.encode());
    }

    ByteBuffer sealApplied(long driving, long sequence) throws GeneralSecurityException {
        return seal(APPLIED, ByteBuffer.allocate(16).putLong(driving).putLong(sequence).array());
    }

    /** 两条快照保留各自的实体、跟踪及运动代次，观察帧没有驾驶回执。 */
    ByteBuffer sealPair(RVP_DriveSnapshot self, RVP_DriveSnapshot observed) throws GeneralSecurityException {
        if (!validPair(self, observed)) throw new IllegalArgumentException("invalid motion pair");
        return seal(PAIR, ByteBuffer.allocate(2 * RVP_DriveSnapshot.BYTES)
                .put(self.encode()).put(observed.encode()).array());
    }

    private static boolean validPair(RVP_DriveSnapshot self, RVP_DriveSnapshot observed) {
        return self != null && observed != null && self.entity() != observed.entity()
                && self.tracking() != observed.tracking() && observed.input() == 0;
    }

    private static boolean down(int kind) {
        return kind == 2 || kind == 3 || kind == MOTION || kind == APPLIED || kind == PAIR;
    }

    private ByteBuffer seal(int kind, byte[] payload) throws GeneralSecurityException {
        if (sent >= LIMIT || down(kind) != server) throw new GeneralSecurityException("drive direction or sequence");
        var out = ByteBuffer.allocate(HEADER + payload.length + 16).putLong(id).putLong(++sent).put((byte)kind);
        var c = cipher(Cipher.ENCRYPT_MODE, tx, server, sent);
        c.updateAAD(out.array(), 0, HEADER);
        out.put(c.doFinal(payload));
        return out.flip();
    }

    public Frame open(ByteBuffer packet) throws GeneralSecurityException {
        int start = packet.position();
        var value = open(packet, SIZE, -1);
        return value == null ? null : new Frame(Kind.values()[packet.get(start + 16)], packet.getLong(start + 8), value.getLong());
    }

    public RVP_DriveSnapshot openMotion(ByteBuffer packet) throws GeneralSecurityException {
        var value = open(packet, MOTION_SIZE, MOTION);
        // 确认长度、方向与认证标签后才解码车辆字段。
        return value == null ? null : RVP_DriveSnapshot.decode(value);
    }

    public Pair openPair(ByteBuffer packet) throws GeneralSecurityException {
        var data = open(packet, PAIR_SIZE, PAIR);
        if (data == null) return null;
        // 认证整个数据报后再分别检查两个固定长度的绝对状态。
        var self = RVP_DriveSnapshot.decode(data.slice(0, RVP_DriveSnapshot.BYTES));
        var observed = RVP_DriveSnapshot.decode(data.position(RVP_DriveSnapshot.BYTES));
        return validPair(self, observed) ? new Pair(self, observed) : null;
    }

    Command openInput(ByteBuffer packet) throws GeneralSecurityException {
        var value = open(packet, INPUT_SIZE, INPUT);
        return value == null ? null : new Command(value.getLong(), RVP_DriveWire.Input.read(value));
    }

    RVP_DriveAction openAction(ByteBuffer packet) throws GeneralSecurityException {
        var value = open(packet, ACTION_SIZE, ACTION);
        return value == null ? null : RVP_DriveAction.decode(value);
    }

    public Applied openApplied(ByteBuffer packet) throws GeneralSecurityException {
        var value = open(packet, APPLIED_SIZE, APPLIED);
        return value == null ? null : new Applied(value.getLong(), value.getLong());
    }

    /** 仅在认证成功后移动窗口。返回空表示拒绝，坏标签与重放分开计数。 */
    private ByteBuffer open(ByteBuffer packet, int size, int expected) throws GeneralSecurityException {
        if (packet.remaining() != size || packet.getLong() != id) return null;
        long sequence = packet.getLong();
        int kind = Byte.toUnsignedInt(packet.get());
        if (sequence <= 0 || sequence > LIMIT || down(kind) == server
                || (expected < 0 ? kind >= MOTION : kind != expected)) return null;
        long behind = highest - sequence;
        if (behind >= 64 || behind >= 0 && (seen & (1L << behind)) != 0) return null;
        var c = cipher(Cipher.DECRYPT_MODE, rx, !server, sequence);
        c.updateAAD(packet.slice(packet.position() - HEADER, HEADER));
        var value = ByteBuffer.allocate(size - HEADER - 16);
        c.doFinal(packet, value);
        if (behind < 0) {
            seen = behind <= -64 ? 1 : (seen << -behind) | 1;
            highest = sequence;
        } else seen |= 1L << behind;
        return value.flip();
    }
}
