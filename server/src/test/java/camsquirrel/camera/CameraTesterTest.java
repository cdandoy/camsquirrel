package camsquirrel.camera;

import camsquirrel.motion.Sensitivity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraTesterTest {
    private static final String SDP = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\nm=audio 0 RTP/AVP 8\r\na=rtpmap:8 PCMA/8000\r\n";
    private ServerSocket server;
    private Thread serving;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile String challenge = "Digest realm=\"cam\", nonce=\"abc\"";

    @BeforeEach
    void start() throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        serving = Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    serve(s);
                } catch (IOException e) {
                    // The next connection, or the end of the test
                }
            }
        });
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    /** Accepts the user "Aladdin" with the password "open sesame". */
    private void serve(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        for (String first = in.readLine(); first != null; first = in.readLine()) {
            requests.add(first);
            List<String> headers = new ArrayList<>();
            for (String h = in.readLine(); h != null && !h.isEmpty(); h = in.readLine()) headers.add(h);
            String login = headers.stream().filter(h -> h.startsWith("Authorization: ")).map(h -> h.substring(15)).findFirst().orElse(null);
            String url = first.split(" ")[1];
            String answer = challenge != null && !valid(login, url) ? "401 Unauthorized\r\nWWW-Authenticate: " + challenge + "\r\n\r\n"
                    : url.endsWith("/none") ? "404 Not Found\r\n\r\n"
                    : "200 OK\r\nContent-Length: " + SDP.length() + "\r\n\r\n" + SDP;
            s.getOutputStream().write(("RTSP/1.0 " + answer).getBytes(StandardCharsets.UTF_8));
        }
    }

    private boolean valid(String login, String url) {
        if (login == null) return false;
        if (challenge.startsWith("Basic")) return login.equals("Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==");
        // Without qop, the answer to a challenge is always the same.
        return login.equals(CameraTester.authorization(List.of(challenge), "Aladdin", "open sesame", url));
    }

    private CameraTester.Result test(String user, String password, String path) {
        return CameraTester.test(new Camera("t", "T", "127.0.0.1", server.getLocalPort(), path, user, password, true, null,
                Sensitivity.OFF, Camera.RecordMode.ALL, true, true), path);
    }

    @Test
    void describesAStream() {
        assertEquals(new CameraTester.Result(null, "H264", "G711"), test("Aladdin", "open sesame", "/stream1"));
        assertEquals(2, requests.size());
        assertTrue(requests.stream().noneMatch(r -> r.contains("sesame")));
        challenge = "Basic realm=\"cam\"";
        assertNull(test("Aladdin", "open sesame", "/stream1").problem());
        challenge = null;
        assertNull(test(null, null, "/stream1").problem());
    }

    /** The expected value comes from another program. */
    @Test
    void calculatesTheDigest() {
        String login = CameraTester.authorization(List.of("Digest realm=\"r\", nonce=\"n\""), "u", "p", "rtsp://h:554/s");
        assertTrue(login.contains("response=\"b91d58b8b47044ffb265da02db92dcba\""), login);
    }

    @Test
    void explainsTheProblem() throws IOException, InterruptedException {
        assertEquals("The camera refused the username or the password.", test("Aladdin", "wrong", "/stream1").problem());
        assertEquals("This camera needs a username and a password.", test(null, null, "/stream1").problem());
        assertEquals("The camera has no stream /none.", test("Aladdin", "open sesame", "/none").problem());
        server.close();
        serving.join(); // On Linux, the port accepts connections until the thread leaves accept().
        assertTrue(test("Aladdin", "open sesame", "/stream1").problem().contains("does not accept connections on port"));
    }
}
