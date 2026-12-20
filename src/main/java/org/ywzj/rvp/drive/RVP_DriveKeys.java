package org.ywzj.rvp.drive;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.X509EncodedKeySpec;

/** 每次登录独立协商。主连接可以是明文，只交换临时公钥，身份仍由游戏服负责。 */
public final class RVP_DriveKeys {
    /** Java 17 的 X25519 公钥采用固定长度的 X.509 SubjectPublicKeyInfo。 */
    public static final int PUBLIC_BYTES = 44;
    /** 收到同一主连接的应答后即释放临时私钥。 */
    private KeyPair local;
    /** 仅在游戏主线程派生各次驾驶的签名密钥。 */
    private Mac driving;

    public RVP_DriveKeys() throws GeneralSecurityException {
        local = KeyPairGenerator.getInstance("X25519").generateKeyPair();
    }

    public byte[] publicKey() {
        return local.getPublic().getEncoded();
    }

    public RVP_DriveDatagram agree(long id, byte[] peer, boolean server) throws GeneralSecurityException {
        if (local == null || peer.length != PUBLIC_BYTES) throw new GeneralSecurityException("Invalid drive handshake");
        var pair = local;
        local = null;
        var agreement = KeyAgreement.getInstance("X25519");
        agreement.init(pair.getPrivate());
        agreement.doPhase(KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(peer)), true);
        // RFC 5869 HKDF-SHA256，按专服、客户端顺序绑定双方公钥和本次会话。
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("RVP drive v79".getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
        mac.init(new SecretKeySpec(mac.doFinal(agreement.generateSecret()), "HmacSHA256"));
        byte[] own = pair.getPublic().getEncoded();
        byte[] info = ByteBuffer.allocate(Long.BYTES + 2 * PUBLIC_BYTES).putLong(id)
                .put(server ? own : peer).put(server ? peer : own).array();
        mac.update(info);
        mac.update((byte) 1);
        byte[] udp = mac.doFinal();
        // 第一块供上下行 AES-GCM 各取 16 字节，第二块专供可靠输入。
        mac.update(udp);
        mac.update(info);
        mac.update((byte) 2);
        mac.init(new SecretKeySpec(mac.doFinal(), "HmacSHA256"));
        driving = mac;
        return new RVP_DriveDatagram(id, udp, server);
    }

    public RVP_DriveWire driving(byte[] nonce) {
        // 正式通路的上车授权只传随机数，独立于 UDP 的密钥和序号。
        return new RVP_DriveWire(driving.doFinal(nonce));
    }
}
