package us.puter.feedtoplaylist.global.util;

import org.springframework.stereotype.Component;
import us.puter.feedtoplaylist.global.properties.SecurityProperties;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * refresh token 저장용 AES-256-GCM 암호화. 결과 형식: base64(iv(12) || ciphertext+tag)
 */
@Component
public class TokenCipher {

    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(SecurityProperties properties) {
        byte[] raw = Base64.getDecoder().decode(properties.tokenKey());
        if (raw.length != 32) {
            throw new IllegalStateException("feed.security.token-key 는 base64 인코딩된 32바이트여야 합니다.");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    /**
     * 평문 토큰의 AES-256-GCM 암호화 및 Base64 인코딩
     * @param plain 암호화할 평문 토큰
     * @return Base64 인코딩된 암호문
     */
    public String encrypt(String plain) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));

            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array());
        } catch (Exception e) {
            throw new IllegalStateException("토큰 암호화 실패", e);
        }
    }

    /**
     * 암호화된 Base64 문자열 복호화
     * @param encoded encrypt() 로 생성된 Base64 암호문
     * @return 복호화된 원본 토큰
     */
    public String decrypt(String encoded) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(encoded));
            byte[] iv = new byte[IV_LENGTH];
            buffer.get(iv);
            byte[] encrypted = new byte[buffer.remaining()];
            buffer.get(encrypted);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("토큰 복호화 실패 (암호화 키가 변경되었을 수 있음)", e);
        }
    }
}
