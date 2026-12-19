package org.ywzj.rvp.drive;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 每次接管单独签发随机密钥，TCP 与 UDP 的序号共用，UDP 只回签负序号。 */
public final class RVP_DriveWire {
    /** 固定长度，拒绝尾随内容及截断的数据报。 */
    public static final int BYTES = 8 + 8 + 8 + 2 + 4 + 4 + 32;
    /** 回包只有负序号和认证码，不能反射成驾驶输入。 */
    public static final int ACK_BYTES = 8 + 32;
    /** 仅由所属游戏主线程使用。 */
    private final Mac signer;
    /** 空消息认证码的前八字节只用于共享端口分派，输入仍须逐帧验签。 */
    public final long session;

    public RVP_DriveWire(byte[] secret) {
        try {
            signer = Mac.getInstance("HmacSHA256");
            signer.init(new SecretKeySpec(secret, "HmacSHA256"));
            session = ByteBuffer.wrap(signer.doFinal()).getLong();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 只接受本机明确开启的驾驶模式。纯 TCP 不解释任何 UDP 地址或端口设置。 */
    public enum Mode {
        /** 本体原生 TCP，无额外授权。 */
        NATIVE,
        /** 主连接增强输入，禁止数据报。 */
        TCP_ONLY,
        /** 允许用户在主连接与试验数据报之间切换。 */
        UDP_TEST;

        public static Mode select(boolean tcpOnly, boolean udpTest) {
            return tcpOnly ? TCP_ONLY : udpTest ? UDP_TEST : NATIVE;
        }

        /** 回环允许离线夹具。跨机必须通过加密主连接，专服另查在线认证。 */
        public boolean accepts(boolean loopback, boolean encrypted, int configured, int offered, long stamp) {
            if (!loopback && !encrypted) return false;
            // 端口、时间戳同时为零始终表示撤销。纯 TCP 必须收到正的专服时间戳。
            if (this == TCP_ONLY) return offered == 0 && stamp > 0;
            if (this != UDP_TEST || offered < 1 || offered > 65535) return false;
            if (configured == 0) return loopback && stamp == 0;
            return configured == offered && stamp > 0;
        }
    }

    /** 连续按键位、俯仰及偏航均对应本体同一次采样。 */
    public record Input(long sequence, long sentMs, int flags, float pitch, float yaw) {
        /** 两路使用同一份采样格式和同一序号上界。 */
        ByteBuffer write(ByteBuffer out) {
            return out.putLong(sequence).putLong(sentMs).putShort((short)flags).putFloat(pitch).putFloat(yaw);
        }

        static Input read(ByteBuffer in) {
            return new Input(in.getLong(), in.getLong(), Short.toUnsignedInt(in.getShort()), in.getFloat(), in.getFloat());
        }

        boolean valid(long last, long nowMs) {
            return sequence > last && fresh(nowMs) && flags >= 0 && flags < (1 << 14)
                    && Float.isFinite(pitch) && Float.isFinite(yaw);
        }

        public boolean fresh(long nowMs) {
            return sentMs > 0 && sentMs <= nowMs && nowMs - sentMs < RVP_DriveGuard.TIMEOUT_MS;
        }
    }

    public byte[] encode(Input input) {
        return sign(input.write(ByteBuffer.allocate(BYTES).putLong(session)));
    }

    public Input read(byte[] bytes, long last, long nowMs) {
        if (bytes.length != BYTES || !valid(bytes)) return null;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        if (data.getLong() != session) return null;
        var input = Input.read(data);
        return input.valid(last, nowMs) ? input : null;
    }

    public byte[] ack(long sequence) {
        return sign(ByteBuffer.allocate(ACK_BYTES).putLong(-sequence));
    }

    public long acknowledged(byte[] bytes, long last, long sent) {
        if (bytes.length != ACK_BYTES || !valid(bytes)) return last;
        long sequence = -ByteBuffer.wrap(bytes).getLong();
        return sequence > last && sequence <= sent ? sequence : last;
    }

    private byte[] sign(ByteBuffer data) {
        signer.update(data.array(), 0, data.position());
        return data.put(signer.doFinal()).array();
    }

    private boolean valid(byte[] bytes) {
        int length = bytes.length - signer.getMacLength();
        signer.update(bytes, 0, length);
        return MessageDigest.isEqual(signer.doFinal(), Arrays.copyOfRange(bytes, length, bytes.length));
    }
}
