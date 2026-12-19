package org.ywzj.rvp.drive;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;

/** 3A 只传通路探测。主连接独立签发两把密钥，每个方向各有一个发送序号空间。 */
public final class RVP_DriveDatagram {
    /** 固定头为连接分派号、方向内序号与消息种类，全部参与认证。 */
    private static final int HEADER = 17;
    /** 8 字节挑战或回显，16 字节认证标签。 */
    public static final int SIZE = HEADER + 8 + 16;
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
        if (sent >= LIMIT || (kind.ordinal() >= 2) != server) throw new GeneralSecurityException("drive direction or sequence");
        var out = ByteBuffer.allocate(SIZE).putLong(id).putLong(++sent).put((byte)kind.ordinal());
        var c = cipher(Cipher.ENCRYPT_MODE, tx, server, sent);
        c.updateAAD(out.array(), 0, HEADER);
        out.put(c.doFinal(ByteBuffer.allocate(8).putLong(value).array()));
        return out.flip();
    }

    /** 仅在认证成功后移动窗口。返回空表示拒绝，坏标签与重放分开计数。 */
    public Frame open(ByteBuffer packet) throws GeneralSecurityException {
        if (packet.remaining() != SIZE || packet.getLong() != id) return null;
        long sequence = packet.getLong();
        int kind = Byte.toUnsignedInt(packet.get());
        if (sequence <= 0 || sequence > LIMIT || kind >= 4 || (kind < 2) != server) return null;
        long behind = highest - sequence;
        if (behind >= 64 || behind >= 0 && (seen & (1L << behind)) != 0) return null;
        var c = cipher(Cipher.DECRYPT_MODE, rx, !server, sequence);
        c.updateAAD(packet.slice(packet.position() - HEADER, HEADER));
        var value = ByteBuffer.allocate(8);
        c.doFinal(packet, value);
        if (behind < 0) {
            seen = behind <= -64 ? 1 : (seen << -behind) | 1;
            highest = sequence;
        } else seen |= 1L << behind;
        return new Frame(Kind.values()[kind], sequence, value.getLong(0));
    }
}
