package org.ywzj.rvp.drive;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 同机试验。每次接管单独签发随机密钥，TCP 与 UDP 的序号共用，UDP 只回签负序号。 */
public final class RVP_DriveWire {
    /** 固定长度，拒绝尾随内容及截断的数据报。 */
    public static final int BYTES = 8 + 8 + 2 + 4 + 4 + 32;
    /** 回包只有负序号和认证码，不能反射成驾驶输入。 */
    public static final int ACK_BYTES = 8 + 32;
    /** 仅由所属游戏主线程使用。 */
    private final Mac signer;

    public RVP_DriveWire(byte[] secret) {
        try {
            signer = Mac.getInstance("HmacSHA256");
            signer.init(new SecretKeySpec(secret, "HmacSHA256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 连续按键位、俯仰及偏航均对应本体同一次采样。 */
    public record Input(long sequence, long sentMs, int flags, float pitch, float yaw) {
        public boolean fresh(long nowMs) {
            return sentMs > 0 && sentMs <= nowMs && nowMs - sentMs < RVP_DriveGuard.TIMEOUT_MS;
        }
    }

    public byte[] encode(Input input) {
        return sign(ByteBuffer.allocate(BYTES).putLong(input.sequence).putLong(input.sentMs)
                .putShort((short) input.flags).putFloat(input.pitch).putFloat(input.yaw));
    }

    public Input read(byte[] bytes, long last, long nowMs) {
        if (bytes.length != BYTES || !valid(bytes)) return null;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        Input input = new Input(data.getLong(), data.getLong(), Short.toUnsignedInt(data.getShort()),
                data.getFloat(), data.getFloat());
        return input.sequence > last && input.fresh(nowMs) && input.flags < (1 << 14)
                && Float.isFinite(input.pitch) && Float.isFinite(input.yaw) ? input : null;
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
