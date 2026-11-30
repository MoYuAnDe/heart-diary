import cn.heartdiary.buildlogic.CommunityBuildPolicy;
import cn.heartdiary.m1.lab.data.MemberNames;

/** Runs the actual shared build/name policies without Gradle or the Android SDK. */
public final class CommunityPolicyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void rejects(Runnable action, String message) {
        checks++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(message);
    }

    public static void main(String[] args) {
        String signer = "a".repeat(64);
        check(CommunityBuildPolicy.applicationId(null).equals("cn.heartdiary.community"), "community package default");
        check(CommunityBuildPolicy.applicationId("org.example.ourdiary").equals("org.example.ourdiary"), "custom package");
        for (String id : new String[] {"", "oneword", "org.2bad.app", "org.example.-app", "org.example.app\"", "org.example.app\n"}) {
            rejects(() -> CommunityBuildPolicy.applicationId(id), "invalid package must fail: " + id);
        }
        check(CommunityBuildPolicy.httpsOrigin("https://diary.example.org"), "HTTPS origin");
        check(CommunityBuildPolicy.httpsOrigin("https://diary.example.org:8443"), "custom HTTPS port");
        for (String origin : new String[] {"http://diary.example.org", "https://user@diary.example.org", "https://diary.example.org/api", "https://diary.example.org?q=1", "https://diary.example.org#fragment", "https://diary.example.org:0", "https://diary.example.org:65536", "https://diary.example.org:"}) {
            check(!CommunityBuildPolicy.httpsOrigin(origin), "unsafe origin must fail: " + origin);
        }
        check(CommunityBuildPolicy.sameHttpsOrigin("https://diary.example.org", "https://DIARY.example.org:443"), "default HTTPS port equivalence");
        check(!CommunityBuildPolicy.sameHttpsOrigin("https://diary.example.org", "https://other.example.org"), "separate host rejected");
        check(!CommunityBuildPolicy.sameHttpsOrigin("https://diary.example.org", "https://diary.example.org:444"), "separate port rejected");
        check(CommunityBuildPolicy.fingerprint("AA:".repeat(31) + "AA", true).equals(signer), "keytool fingerprint normalization");
        check(CommunityBuildPolicy.fingerprint(null, false).isEmpty(), "unset debug signer stays untrusted");
        rejects(() -> CommunityBuildPolicy.fingerprint(null, true), "release signer required");
        rejects(() -> CommunityBuildPolicy.fingerprint("not-a-certificate", true), "invalid signer rejected");
        CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, false, "1", "0.1.0", signer, true, signer);
        checks++;
        rejects(() -> CommunityBuildPolicy.validateRelease(null, "https://diary.example.org", "https://diary.example.org", false, false, "1", "0.1.0", signer, true, signer), "release must explicitly select a server");
        rejects(() -> CommunityBuildPolicy.validateRelease("http://127.0.0.1:47831", "http://127.0.0.1:47831", "https://127.0.0.1:47832", false, false, "1", "0.1.0", signer, true, signer), "release cannot use fixture HTTP");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://updates.example.org", false, false, "1", "0.1.0", signer, true, signer), "updates must use the authenticated API origin");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", true, false, "1", "0.1.0", signer, true, signer), "fixture authentication must not ship");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, true, "1", "0.1.0", signer, true, signer), "isolated upgrade target must not ship");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, false, null, "0.1.0", signer, true, signer), "explicit release version required");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, false, "1", null, signer, true, signer), "explicit release name required");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, false, "1", "0.1.0", signer, false, signer), "signing files required");
        rejects(() -> CommunityBuildPolicy.validateRelease("https://diary.example.org", "https://diary.example.org", "https://diary.example.org", false, false, "1", "0.1.0", signer, true, "b".repeat(64)), "certificate must match the supplied signing store");
        for (String version : new String[] {"0", "-1", "01", "2147483647", "1e3"}) {
            rejects(() -> CommunityBuildPolicy.versionCode(version), "invalid version rejected");
        }
        check(MemberNames.displayName("peng", "小禾", "未知").equals("小禾"), "profile name takes priority");
        check(MemberNames.displayName("ping", "  云朵  ", "未知").equals("云朵"), "trim profile name");
        check(MemberNames.displayName("peng", null, "未知").equals("成员一"), "first neutral fallback");
        for (String missing : new String[] {"", "  ", "null"}) {
            check(MemberNames.displayName("ping", missing, "未知").equals("成员二"), "second neutral fallback");
        }
        check(MemberNames.displayName("admin", "a member's name", "未知").equals("管理员"), "admin never inherits a member name");
        check(MemberNames.displayName("unrecognized", "a member's name", "未知").equals("未知"), "unknown role never impersonates a member");
        System.out.println("Community policy checks passed: " + checks);
    }
}
