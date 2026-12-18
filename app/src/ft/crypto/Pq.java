package ft.crypto;

import java.security.SecureRandom;

import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.CipherParameters;
import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.crypto.agreement.X25519Agreement;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.modes.GCMBlockCipher;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.X25519PublicKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;

import ft.util.Codec;

/**
 * 抗量子密码原语封装（FIPS 203 ML-KEM-768 / FIPS 204 ML-DSA-65 / X25519 / AES-256-GCM / HKDF-SHA256）。
 *
 * 基于 BouncyCastle 1.81 提供的后量子与原语实现，供本机字段加密与密钥派生使用。
 */
public final class Pq {

    public static final MLKEMParameters KEM = MLKEMParameters.ml_kem_768;
    public static final MLDSAParameters DSA = MLDSAParameters.ml_dsa_65;

    public static final int DSA_PUB_LEN = 1952;
    public static final int KEM_PUB_LEN = 1184;

    private Pq() {}

    /* ---------------- ML-DSA-65 签名 ---------------- */

    public static AsymmetricCipherKeyPair dsaKeyPair() {
        MLDSAParameters p = DSA;
        MLDSAKeyPairGenerator g = new MLDSAKeyPairGenerator();
        g.init(new MLDSAKeyGenerationParameters(Codec.RNG, p));
        return g.generateKeyPair();
    }

    public static byte[] dsaPubEncoded(AsymmetricCipherKeyPair kp) {
        return ((MLDSAPublicKeyParameters) kp.getPublic()).getEncoded();
    }

    public static byte[] dsaPrivEncoded(AsymmetricCipherKeyPair kp) {
        return ((MLDSAPrivateKeyParameters) kp.getPrivate()).getEncoded();
    }

    public static byte[] dsaSign(byte[] privEnc, byte[] msg) {
        try {
            MLDSAPrivateKeyParameters sk = new MLDSAPrivateKeyParameters(DSA, privEnc);
            MLDSASigner s = new MLDSASigner();
            s.init(true, (CipherParameters) sk);
            s.update(msg, 0, msg.length);
            return s.generateSignature();
        } catch (Exception e) {
            throw new IllegalStateException("dsa sign failed", e);
        }
    }

    public static boolean dsaVerify(byte[] pubEnc, byte[] msg, byte[] sig) {
        try {
            MLDSAPublicKeyParameters pk = new MLDSAPublicKeyParameters(DSA, pubEnc);
            MLDSASigner s = new MLDSASigner();
            s.init(false, (CipherParameters) pk);
            s.update(msg, 0, msg.length);
            return s.verifySignature(sig);
        } catch (Exception e) {
            return false;
        }
    }

    /* ---------------- ML-KEM-768 密钥封装 ---------------- */

    public static AsymmetricCipherKeyPair kemKeyPair() {
        MLKEMKeyPairGenerator g = new MLKEMKeyPairGenerator();
        g.init(new MLKEMKeyGenerationParameters(Codec.RNG, KEM));
        return g.generateKeyPair();
    }

    public static byte[] kemPubEncoded(AsymmetricCipherKeyPair kp) {
        return ((MLKEMPublicKeyParameters) kp.getPublic()).getEncoded();
    }

    public static byte[] kemPrivEncoded(AsymmetricCipherKeyPair kp) {
        return ((MLKEMPrivateKeyParameters) kp.getPrivate()).getEncoded();
    }

    /** 校验 ML-KEM-768 私钥编码是否合法（导入密钥文件时使用）。 */
    public static boolean validKemPriv(byte[] privEnc) {
        if (privEnc == null || privEnc.length == 0) return false;
        try {
            new MLKEMPrivateKeyParameters(KEM, privEnc);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 用对方公钥封装，返回 {密文, 共享密钥}。 */
    public static byte[][] kemEncapsulate(byte[] pubEnc) {
        MLKEMPublicKeyParameters pk = new MLKEMPublicKeyParameters(KEM, pubEnc);
        MLKEMGenerator g = new MLKEMGenerator(new SecureRandom());
        SecretWithEncapsulation r = g.generateEncapsulated(pk);
        return new byte[][] { r.getEncapsulation(), r.getSecret() };
    }

    /** 用本方私钥解封装，返回共享密钥。 */
    public static byte[] kemDecapsulate(byte[] privEnc, byte[] ct) {
        MLKEMPrivateKeyParameters sk = new MLKEMPrivateKeyParameters(KEM, privEnc);
        MLKEMExtractor ex = new MLKEMExtractor(sk);
        return ex.extractSecret(ct);
    }

    /* ---------------- X25519 ---------------- */

    public static byte[][] x25519KeyPair() {
        X25519PrivateKeyParameters sk = new X25519PrivateKeyParameters(new SecureRandom());
        X25519PublicKeyParameters pk = sk.generatePublicKey();
        return new byte[][] { pk.getEncoded(), sk.getEncoded() };
    }

    public static byte[] x25519Agree(byte[] privEnc, byte[] peerPub) {
        X25519PrivateKeyParameters sk = new X25519PrivateKeyParameters(privEnc);
        X25519Agreement ag = new X25519Agreement();
        ag.init(sk);
        byte[] out = new byte[ag.getAgreementSize()];
        ag.calculateAgreement(new X25519PublicKeyParameters(peerPub), out, 0);
        return out;
    }

    /* ---------------- HKDF-SHA256 ---------------- */

    public static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int len) {
        HKDFBytesGenerator g = new HKDFBytesGenerator(new SHA256Digest());
        g.init(new HKDFParameters(ikm, salt, info));
        byte[] out = new byte[len];
        g.generateBytes(out, 0, len);
        return out;
    }

    /* ---------------- AES-256-GCM 信封 ---------------- */

    /** 校验密钥严格为 32 字节，防止调用方误传短密钥被静默降为 AES-128/192。 */
    private static void require256(byte[] key) {
        if (key == null || key.length != 32) {
            throw new IllegalArgumentException("AES-256 密钥必须为 32 字节");
        }
    }

    /** 加密：输出 IV(12) || 密文 || TAG(16)。 */
    public static byte[] seal(byte[] key, String aad, byte[] plain) {
        require256(key);
        byte[] iv = Codec.random(12);
        GCMBlockCipher c = new GCMBlockCipher(new AESEngine());
        c.init(true, new AEADParameters(new KeyParameter(key), 128, iv, aad.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        byte[] out = new byte[c.getOutputSize(plain.length)];
        int n = c.processBytes(plain, 0, plain.length, out, 0);
        try {
            n += c.doFinal(out, n);
        } catch (Exception e) {
            throw new IllegalStateException("gcm seal failed", e);
        }
        byte[] res = new byte[12 + n];
        System.arraycopy(iv, 0, res, 0, 12);
        System.arraycopy(out, 0, res, 12, n);
        return res;
    }

    /** 解密并校验 AAD；认证失败抛 IllegalStateException。 */
    public static byte[] open(byte[] key, String aad, byte[] sealed) {
        require256(key);
        if (sealed.length < 12 + 16) throw new IllegalStateException("envelope too short");
        byte[] iv = new byte[12];
        System.arraycopy(sealed, 0, iv, 0, 12);
        GCMBlockCipher c = new GCMBlockCipher(new AESEngine());
        c.init(false, new AEADParameters(new KeyParameter(key), 128, iv, aad.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        int ctLen = sealed.length - 12;
        byte[] out = new byte[c.getOutputSize(ctLen)];
        int n = c.processBytes(sealed, 12, ctLen, out, 0);
        try {
            n += c.doFinal(out, n);
        } catch (Exception e) {
            throw new IllegalStateException("envelope auth failed", e);
        }
        byte[] res = new byte[n];
        System.arraycopy(out, 0, res, 0, n);
        return res;
    }
}
