package top.iencand.translex.client.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;

/**
 * JVM-only regression tests for {@link LocalSecretStore}.
 *
 * <p>Run with {@code gradlew runLocalSecretStoreTest}.</p>
 */
public final class LocalSecretStoreTest {
    private static int passed;
    private static int failed;

    private LocalSecretStoreTest() {
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== LocalSecretStore Tests ===\n");

        Path root = Files.createTempDirectory("translex-local-secret-store-test-");
        try {
            run("round-trip", () -> testRoundTrip(root));
            run("ciphertext does not contain plaintext", () -> testCiphertextDoesNotContainPlaintext(root));
            run("re-instantiated store decrypts", () -> testReinstantiatedStoreDecrypts(root));
            run("legacy plaintext remains readable", () -> testLegacyPlaintextCompatibility(root));
            run("corrupted ciphertext fails", () -> testCorruptedCiphertextFails(root));
            run("short secrets stay masked", LocalSecretStoreTest::testShortSecretsStayMasked);
        } finally {
            deleteRecursively(root);
        }

        System.out.println("\n---");
        System.out.println("Passed: " + passed + "  Failed: " + failed);
        if (failed > 0) {
            System.out.println("Some LocalSecretStore tests failed.");
            System.exit(1);
        }
        System.out.println("All LocalSecretStore tests passed.");
    }

    private static void testRoundTrip(Path root) {
        Path directory = root.resolve("round-trip");
        LocalSecretStore store = new LocalSecretStore(directory);
        String secret = "sk-translex-round-trip-中文-123";

        String encrypted = store.encrypt(secret);

        assertTrue(LocalSecretStore.isEncrypted(encrypted), "encrypted value has version prefix");
        assertEq(secret, store.decrypt(encrypted), "decrypt(encrypt(secret)) returns the original secret");
        assertTrue(Files.exists(directory.resolve(".translex-local-key")), "encryption creates a local key file");
    }

    private static void testCiphertextDoesNotContainPlaintext(Path root) {
        LocalSecretStore store = new LocalSecretStore(root.resolve("ciphertext"));
        String secret = "sk-translex-plaintext-must-not-appear-9f4b2c7e";

        String encrypted = store.encrypt(secret);

        assertTrue(!encrypted.contains(secret), "ciphertext does not contain the plaintext");
        assertTrue(!encrypted.equals(secret), "ciphertext is not the plaintext value");
    }

    private static void testReinstantiatedStoreDecrypts(Path root) {
        Path directory = root.resolve("reinstantiated");
        String secret = "sk-translex-restart-check-7d0a";

        String encrypted = new LocalSecretStore(directory).encrypt(secret);
        String decryptedByNewInstance = new LocalSecretStore(directory).decrypt(encrypted);

        assertEq(secret, decryptedByNewInstance, "a new store instance can reuse the persisted key");
    }

    private static void testLegacyPlaintextCompatibility(Path root) {
        LocalSecretStore store = new LocalSecretStore(root.resolve("legacy"));
        String legacySecret = "legacy-plaintext-api-key";

        assertEq(legacySecret, store.decrypt(legacySecret), "legacy plaintext is returned unchanged");
        assertTrue(!LocalSecretStore.isEncrypted(legacySecret), "legacy plaintext is not classified as encrypted");
    }

    private static void testCorruptedCiphertextFails(Path root) {
        LocalSecretStore store = new LocalSecretStore(root.resolve("corrupted"));
        String encrypted = store.encrypt("sk-translex-authenticated-secret");
        String corrupted = flipLastPayloadBit(encrypted);

        assertThrows(IllegalStateException.class, () -> store.decrypt(corrupted),
                "tampering with the authenticated payload is rejected");
    }

    private static void testShortSecretsStayMasked() {
        assertEq("********", LocalSecretStore.mask("abcd"),
                "a four-character secret is not exposed by the mask");
        assertEq("********fghi", LocalSecretStore.mask("abcdefghi"),
                "longer secrets expose only the final four characters");
    }

    private static String flipLastPayloadBit(String encrypted) {
        String encodedPayload = encrypted.substring("enc:v1:".length());
        byte[] payload = Base64.getUrlDecoder().decode(encodedPayload);
        try {
            payload[payload.length - 1] ^= 0x01;
            return "enc:v1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    private static void run(String name, ThrowingRunnable test) {
        System.out.print("  " + name + " ... ");
        try {
            test.run();
            passed++;
            System.out.println("PASS");
        } catch (Throwable error) {
            failed++;
            System.out.println("FAIL");
            System.out.println("    " + error.getClass().getSimpleName() + ": " + error.getMessage());
        }
    }

    private static void assertEq(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected <" + expected + ">, got <" + actual + ">)");
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertThrows(Class<? extends Throwable> expectedType,
                                     ThrowingRunnable action,
                                     String message) {
        try {
            action.run();
        } catch (Throwable error) {
            if (expectedType.isInstance(error)) {
                return;
            }
            throw new AssertionError(message + " (expected " + expectedType.getSimpleName()
                    + ", got " + error.getClass().getSimpleName() + ")", error);
        }
        throw new AssertionError(message + " (no exception was thrown)");
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException error) {
                    throw new UncheckedIOException(error);
                }
            });
        } catch (UncheckedIOException error) {
            throw error.getCause();
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
