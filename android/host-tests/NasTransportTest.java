import java.net.HttpURLConnection;
import java.lang.reflect.Method;

/** Runs against actual release classes; opens URL objects without sending requests. */
public class NasTransportTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].startsWith("https://")) {
            throw new IllegalArgumentException("Expected the release HTTPS origin");
        }
        Class<?> api = Class.forName("cn.heartdiary.m1.lab.sync.LabApi");
        Method apiConnection = api.getDeclaredMethod("connection", String.class);
        apiConnection.setAccessible(true);
        HttpURLConnection json = (HttpURLConnection) apiConnection.invoke(api.getConstructor().newInstance(), "/api/v2/home");
        try {
            if (!json.getURL().toString().equals(args[0] + "/api/v2/home")) throw new AssertionError("Wrong API origin");
        } finally { json.disconnect(); }
        Class<?> media = Class.forName("cn.heartdiary.m1.lab.media.MediaHttp");
        Method mediaConnection = media.getDeclaredMethod("connection", String.class, String.class, String.class);
        mediaConnection.setAccessible(true);
        HttpURLConnection photo = (HttpURLConnection) mediaConnection.invoke(media.getConstructor().newInstance(), "GET", "/api/v1/media/nas-test/thumb", "f".repeat(64));
        try {
            if (!photo.getURL().toString().equals(args[0] + "/api/v1/media/nas-test/thumb")) throw new AssertionError("Wrong media origin");
            if (photo.getInstanceFollowRedirects()) throw new AssertionError("Media redirects enabled");
        } finally { photo.disconnect(); }
        System.out.println("Release API and media use the configured NAS origin; no requests sent");
    }
}
