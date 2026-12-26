package camsquirrel.camera;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Asks a camera to describe a stream (RTSP DESCRIBE), with its login. The stream does not start: many cameras allow only
 * one or two connections, and the test must not disturb the recording.
 */
final class CameraTester {
    private static final int TIMEOUT_MS = 5000;
    private static final int MAX_BODY = 100_000;

    /** {@code problem}: null if the stream works. */
    record Result(@Nullable String problem, @Nullable String video, @Nullable String sound) {
        static Result problem(String text) {
            return new Result(text, null, null);
        }
    }

    private record Response(int status, String reason, List<String> challenges, String body) {
    }

    private CameraTester() {
    }

    static Result test(Camera camera, String path) {
        String host = camera.host().replaceAll("^\\[|]$", "");
        // Without the login, and the camera also gets it in this form
        String url = "rtsp://" + camera.host() + ":" + camera.port() + path;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, camera.port()), TIMEOUT_MS);
            socket.setSoTimeout(TIMEOUT_MS);
            Response response = describe(socket, url, 1, null);
            if (response.status() == 401) {
                if (camera.username() == null) return Result.problem("This camera needs a username and a password.");
                String login = authorization(response.challenges(), camera.username(), camera.password() == null ? "" : camera.password(), url);
                if (login == null) return Result.problem("The camera asks for a login method that CamSquirrel does not know.");
                response = describe(socket, url, 2, login);
            }
            return result(response, path);
        } catch (UnknownHostException e) {
            return Result.problem("There is no device with the name " + host + ".");
        } catch (ConnectException e) {
            return e.getMessage() != null && e.getMessage().toLowerCase(Locale.ROOT).contains("refused")
                    ? Result.problem("The device at " + host + " does not accept connections on port " + camera.port() + ".")
                    : noAnswer(host);
        } catch (SocketTimeoutException e) {
            return noAnswer(host);
        } catch (IOException e) {
            return Result.problem("The device at " + host + " does not answer like a camera (RTSP).");
        }
    }

    private static Result noAnswer(String host) {
        return Result.problem("No answer from " + host + ". Check the address, and that the camera is on the same network.");
    }

    private static Result result(Response r, String path) {
        if (r.status() == 401 || r.status() == 403) return Result.problem("The camera refused the username or the password.");
        if (r.status() == 404) return Result.problem("The camera has no stream " + path + ".");
        if (r.status() != 200) return Result.problem("The camera does not give the stream " + path + " (" + (r.status() + " " + r.reason()).trim() + "). Check the path.");
        String video = codec(r.body(), "video");
        return video == null ? Result.problem("The stream " + path + " has no video.") : new Result(null, video, codec(r.body(), "audio"));
    }

    private static Response describe(Socket socket, String url, int sequence, @Nullable String login) throws IOException {
        String request = "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: " + sequence + "\r\nUser-Agent: CamSquirrel\r\nAccept: application/sdp\r\n"
                + (login == null ? "" : "Authorization: " + login + "\r\n") + "\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
        socket.getOutputStream().flush();

        InputStream in = socket.getInputStream();
        String[] status = line(in).split(" ", 3);
        if (status.length < 2 || !status[0].startsWith("RTSP/") || !status[1].matches("\\d{3}")) throw new IOException("Not RTSP");
        List<String> challenges = new ArrayList<>();
        int length = 0;
        for (String header = line(in); !header.isEmpty(); header = line(in)) {
            int colon = header.indexOf(':');
            if (colon < 0) continue;
            String name = header.substring(0, colon).trim(), value = header.substring(colon + 1).trim();
            if (name.equalsIgnoreCase("WWW-Authenticate")) challenges.add(value);
            if (name.equalsIgnoreCase("Content-Length") && value.matches("\\d{1,6}")) length = Integer.parseInt(value);
        }
        if (length > MAX_BODY) throw new IOException("Too long");
        String body = new String(in.readNBytes(length), StandardCharsets.UTF_8);
        return new Response(Integer.parseInt(status[1]), status.length > 2 ? status[2] : "", challenges, body);
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0 || line.length() > 4000) throw new IOException("Not RTSP");
            if (c != '\r') line.append((char) c);
        }
        return line.toString();
    }

    /** Digest, or else Basic. Null if the camera offers neither. */
    static @Nullable String authorization(List<String> challenges, String username, String password, String url) {
        for (String c : challenges) {
            if (!c.regionMatches(true, 0, "Digest ", 0, 7)) continue;
            String realm = parameter(c, "realm"), nonce = parameter(c, "nonce"), algorithm = parameter(c, "algorithm"), opaque = parameter(c, "opaque");
            String hash = algorithm == null || algorithm.equalsIgnoreCase("MD5") ? "MD5" : algorithm.equalsIgnoreCase("SHA-256") ? "SHA-256" : null;
            if (realm == null || nonce == null || hash == null) continue;
            String user = hash(hash, username + ":" + realm + ":" + password), request = hash(hash, "DESCRIBE:" + url);
            String qop = parameter(c, "qop");
            boolean auth = qop != null && List.of(qop.split("\\s*,\\s*")).contains("auth");
            String count = "00000001", own = HexFormat.of().toHexDigits(System.nanoTime());
            String response = hash(hash, user + ":" + nonce + ":" + (auth ? count + ":" + own + ":auth:" : "") + request);
            return "Digest username=\"" + username.replace("\\", "\\\\").replace("\"", "\\\"") + "\", realm=\"" + realm + "\", nonce=\"" + nonce
                    + "\", uri=\"" + url + "\", response=\"" + response + "\"" + (algorithm == null ? "" : ", algorithm=" + algorithm)
                    + (opaque == null ? "" : ", opaque=\"" + opaque + "\"") + (auth ? ", qop=auth, nc=" + count + ", cnonce=\"" + own + "\"" : "");
        }
        for (String c : challenges) {
            if (c.regionMatches(true, 0, "Basic", 0, 5)) {
                return "Basic " + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
            }
        }
        return null;
    }

    private static @Nullable String parameter(String challenge, String name) {
        Matcher m = Pattern.compile("[\\s,]" + name + "\\s*=\\s*(?:\"([^\"]*)\"|([^\\s,]+))", Pattern.CASE_INSENSITIVE).matcher(challenge);
        return !m.find() ? null : m.group(1) != null ? m.group(1) : m.group(2);
    }

    private static String hash(String algorithm, String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The first format of the first media of this kind in the SDP. */
    static @Nullable String codec(String sdp, String kind) {
        Matcher m = Pattern.compile("(?m)^m=" + kind + " \\S+ \\S+ (\\d+)").matcher(sdp);
        if (!m.find()) return null;
        String format = m.group(1);
        Matcher map = Pattern.compile("(?m)^a=rtpmap:" + format + " ([^/\\s]+)").matcher(sdp);
        String name = map.find() ? map.group(1).toUpperCase(Locale.ROOT) : format;
        return switch (name) {
            case "PCMA", "PCMU", "0", "8" -> "G711";
            case "MPEG4-GENERIC", "MP4A-LATM" -> "AAC";
            default -> name;
        };
    }
}
