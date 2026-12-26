package camsquirrel.store;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.context.ApplicationContext;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;

/** The requests of S3 that CamSquirrel uses, without locks. The keys of the map start with the bucket. */
public final class FakeS3 implements AutoCloseable {
    public final Map<String, byte[]> objects = new ConcurrentSkipListMap<>();
    public volatile String refusal;
    volatile String authorization;
    volatile String token;
    private final HttpServer server;

    public FakeS3() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::answer);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** As an administrator does on the page Settings. */
    public void use(ApplicationContext context) throws IOException {
        context.getBean(RemoteStorageController.class).set(new RemoteStorageController.Input(true, url(), "us-east-1", "videos", "", "key", "secret-of-s3", null, true, false));
    }

    private void answer(HttpExchange e) throws IOException {
        authorization = e.getRequestHeaders().getFirst("Authorization");
        token = e.getRequestHeaders().getFirst("X-Amz-Security-Token");
        String path = e.getRequestURI().getPath();
        String query = String.valueOf(e.getRequestURI().getQuery());
        byte[] body = e.getRequestBody().readAllBytes();
        byte[] answer = new byte[0];
        int status = 200;
        if (refusal != null) {
            status = 403;
            answer = ("<Error><Code>" + refusal + "</Code><Message>no</Message></Error>").getBytes(StandardCharsets.UTF_8);
        } else if (e.getRequestMethod().equals("PUT")) {
            objects.put(path, e.getRequestHeaders().containsKey("x-amz-decoded-content-length") ? unwrap(body) : body);
        } else if (e.getRequestMethod().equals("DELETE")) {
            objects.remove(path);
            status = 204;
        } else if (query.startsWith("versioning")) {
            answer = "<VersioningConfiguration/>".getBytes(StandardCharsets.UTF_8);
        } else if (query.contains("list-type=2")) {
            answer = list(path, query).getBytes(StandardCharsets.UTF_8);
        } else if (!objects.containsKey(path)) {
            status = 404;
            answer = "<Error><Code>NoSuchKey</Code><Message>no</Message></Error>".getBytes(StandardCharsets.UTF_8);
        } else {
            answer = objects.get(path);
            String wanted = e.getRequestHeaders().getFirst("Range");
            if (wanted != null) {
                String[] range = wanted.substring(6).split("-");
                answer = Arrays.copyOfRange(answer, Integer.parseInt(range[0]), Integer.parseInt(range[1]) + 1);
                status = 206;
            }
        }
        e.sendResponseHeaders(status, answer.length == 0 ? -1 : answer.length);
        e.getResponseBody().write(answer);
        e.close();
    }

    private String list(String path, String query) {
        String bucket = path.replaceAll("/$", "") + "/";
        String prefix = Arrays.stream(query.split("&")).filter(p -> p.startsWith("prefix=")).findFirst().map(p -> p.substring(7)).orElse("");
        StringBuilder xml = new StringBuilder("<ListBucketResult><IsTruncated>false</IsTruncated>");
        objects.forEach((key, content) -> {
            if (key.startsWith(bucket + prefix)) {
                xml.append("<Contents><Key>").append(key.substring(bucket.length())).append("</Key><Size>").append(content.length).append("</Size></Contents>");
            }
        });
        return xml.append("</ListBucketResult>").toString();
    }

    /** The AWS client sends signed chunks: "size in hex;signature", the bytes, and so on, until a chunk of 0 bytes. */
    private static byte[] unwrap(byte[] body) {
        String text = new String(body, StandardCharsets.ISO_8859_1);
        StringBuilder result = new StringBuilder();
        for (int at = 0; ; ) {
            int line = text.indexOf("\r\n", at);
            int size = Integer.parseInt(text.substring(at, line).split(";")[0], 16);
            if (size == 0) return result.toString().getBytes(StandardCharsets.ISO_8859_1);
            result.append(text, line + 2, line + 2 + size);
            at = line + 2 + size + 2;
        }
    }
}
