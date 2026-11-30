package cn.heartdiary.buildlogic;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/** Shared, SDK-independent checks used by the Gradle release gate. */
public final class CommunityBuildPolicy {
    private CommunityBuildPolicy() {}

    public static String applicationId(String value) {
        String id = value == null ? "cn.heartdiary.community" : value;
        require(id.length() <= 200 && id.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"),
                "heartDiaryApplicationId must be a valid Android application ID");
        return id;
    }

    public static boolean httpsOrigin(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && !uri.getHost().isBlank()
                    && uri.getRawUserInfo() == null && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getPort() == -1 || uri.getPort() >= 1 && uri.getPort() <= 65535)
                    && !uri.getRawAuthority().endsWith(":");
        } catch (RuntimeException failure) {
            return false;
        }
    }

    public static boolean sameHttpsOrigin(String first, String second) {
        if (!httpsOrigin(first) || !httpsOrigin(second)) return false;
        URI a = URI.create(first);
        URI b = URI.create(second);
        return a.getHost().equalsIgnoreCase(b.getHost()) && port(a) == port(b);
    }

    private static int port(URI origin) { return origin.getPort() == -1 ? 443 : origin.getPort(); }

    public static String fingerprint(String value, boolean required) {
        String normalized = value == null ? "" : value.trim().replace(":", "").toLowerCase(Locale.ROOT);
        require(!normalized.isEmpty() || !required, "Release requires HEART_DIARY_ANDROID_SIGNER_SHA256");
        require(normalized.isEmpty() || normalized.matches("[0-9a-f]{64}"), "Signing certificate fingerprint must be SHA-256 hex");
        return normalized;
    }

    public static int versionCode(String value) {
        require(value != null && value.matches("[1-9][0-9]{0,9}"), "Invalid heartDiaryVersionCode");
        long parsed = Long.parseLong(value);
        require(parsed <= 2_100_000_000L, "heartDiaryVersionCode exceeds Android's supported maximum");
        return (int) parsed;
    }

    public static String certificateFingerprint(Path path, String storeType, char[] password, String alias) {
        try (InputStream input = Files.newInputStream(path)) {
            KeyStore store = KeyStore.getInstance(storeType);
            store.load(input, password);
            require(alias != null && store.isKeyEntry(alias), "Signing alias must name a private-key entry");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(store.getCertificate(alias).getEncoded()));
        } catch (Exception failure) {
            throw new IllegalArgumentException("Cannot read the configured signing certificate; check the store, password file, type and alias", failure);
        }
    }

    public static void validateRelease(String explicitApi, String api, String update, boolean fixtureLogin,
            boolean isolatedTarget, String version, String versionName, String signer, boolean signingReady,
            String actualSigner) {
        require(explicitApi != null && httpsOrigin(api), "Release requires explicit HTTPS heartDiaryApiBase");
        require(sameHttpsOrigin(api, update), "Release API and updates must use the same HTTPS origin");
        require(!fixtureLogin && !isolatedTarget, "Release cannot use fixture login or an isolated upgrade target");
        versionCode(version);
        require(versionName != null && versionName.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,79}"),
                "Release requires an explicit valid heartDiaryVersionName");
        String expected = fingerprint(signer, true);
        require(signingReady, "Release requires your explicit signing store, password file and alias");
        require(expected.equals(fingerprint(actualSigner, true)), "Configured signer fingerprint does not match the signing store certificate");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
