package top.iencand.translex.client.config;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Lightweight local-at-rest protection for user secrets.
 *
 * <p>This is intentionally a replaceable backend. It keeps the API key out of
 * the TOML file in plaintext, but it is not an OS-backed security boundary:
 * the randomly generated local key is stored beside the configuration. A
 * future DPAPI/Keychain backend can implement the same boundary without
 * changing the rest of the configuration code.</p>
 */
public final class LocalSecretStore {
    private static final String PREFIX = "enc:v1:";
    private static final int KEY_LENGTH = 32;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final Path keyFile;
    private final SecureRandom random = new SecureRandom();
    private volatile SecretKeySpec key;

    public LocalSecretStore(Path configDirectory) {
        this.keyFile = configDirectory.resolve(".translex-local-key");
    }

    /**
     * Encrypt a secret for persistence. Empty values and the legacy placeholder
     * are deliberately left as-is so a first-run config does not create a key.
     */
    public String encrypt(String value) {
        if (!isConfigured(value)) {
            return value == null ? "" : value;
        }

        byte[] plain = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey(true), new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            byte[] encrypted = cipher.doFinal(plain);
            byte[] payload = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, payload, 0, nonce.length);
            System.arraycopy(encrypted, 0, payload, nonce.length, encrypted.length);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to encrypt local secret", e);
        } finally {
            Arrays.fill(plain, (byte) 0);
            Arrays.fill(nonce, (byte) 0);
        }
    }

    /**
     * Decrypt a persisted value. Plain values are accepted for one-way
     * migration from older Translex versions.
     */
    public String decrypt(String storedValue) {
        if (storedValue == null || storedValue.isEmpty() || !storedValue.startsWith(PREFIX)) {
            return storedValue == null ? "" : storedValue;
        }

        byte[] payload;
        try {
            payload = Base64.getUrlDecoder().decode(storedValue.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Malformed encrypted local secret", e);
        }
        if (payload.length <= NONCE_LENGTH) {
            throw new IllegalStateException("Encrypted local secret is truncated");
        }

        byte[] nonce = Arrays.copyOfRange(payload, 0, NONCE_LENGTH);
        byte[] encrypted = Arrays.copyOfRange(payload, NONCE_LENGTH, payload.length);
        byte[] plain = null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getKey(false), new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            plain = cipher.doFinal(encrypted);
            return new String(plain, java.nio.charset.StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to decrypt local secret", e);
        } finally {
            Arrays.fill(payload, (byte) 0);
            Arrays.fill(nonce, (byte) 0);
            Arrays.fill(encrypted, (byte) 0);
            if (plain != null) Arrays.fill(plain, (byte) 0);
        }
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public static boolean sameService(String url, String provider, String previousUrl, String previousProvider) {
        return url != null && url.equals(previousUrl) && provider != null && provider.equalsIgnoreCase(previousProvider);
    }

    public static boolean isConfigured(String value) {
        return value != null
                && !value.isBlank()
                && !"YOUR_API_KEY_HERE".equals(value);
    }

    public static String mask(String value) {
        if (!isConfigured(value)) return "";
        if (value.length() <= 4) return "********";
        int suffixLength = Math.min(4, value.length());
        return "********" + value.substring(value.length() - suffixLength);
    }

    private SecretKeySpec getKey(boolean mayCreate) {
        SecretKeySpec cached = key;
        if (cached != null) return cached;
        synchronized (this) {
            if (key == null) {
                if (!mayCreate && !Files.isRegularFile(keyFile)) {
                    throw new IllegalStateException("Missing local secret key");
                }
                key = new SecretKeySpec(loadOrCreateKey(), "AES");
            }
            return key;
        }
    }

    private byte[] loadOrCreateKey() {
        try {
            Files.createDirectories(keyFile.getParent());
            if (Files.exists(keyFile)) {
                byte[] existing = Files.readAllBytes(keyFile);
                if (existing.length != KEY_LENGTH) {
                    Arrays.fill(existing, (byte) 0);
                    throw new IllegalStateException("Local secret key has invalid length");
                }
                return existing;
            }

            byte[] generated = new byte[KEY_LENGTH];
            random.nextBytes(generated);
            try {
                Files.write(keyFile, generated, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return generated;
            } catch (FileAlreadyExistsException race) {
                Arrays.fill(generated, (byte) 0);
                byte[] existing = Files.readAllBytes(keyFile);
                if (existing.length != KEY_LENGTH) {
                    Arrays.fill(existing, (byte) 0);
                    throw new IllegalStateException("Local secret key has invalid length", race);
                }
                return existing;
            }
        } catch (IOException e) {
            throw new IllegalStateException("Unable to load local secret key", e);
        }
    }
}
