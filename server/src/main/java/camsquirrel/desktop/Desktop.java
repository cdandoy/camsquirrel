package camsquirrel.desktop;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** What the launcher of the installed application does with a CamSquirrel that already runs. */
public final class Desktop {
    /** The running application writes its process, its port and a secret for this file. */
    static final String CONTROL = "camsquirrel.control";
    static final String STOP = "/internal/stop";

    record Control(long pid, int port, String token) {
        static Optional<Control> read(Path dataDir) {
            try {
                String[] parts = Files.readString(dataDir.resolve(CONTROL)).strip().split(" ");
                return Optional.of(new Control(Long.parseLong(parts[0]), Integer.parseInt(parts[1]), parts[2]));
            } catch (IOException | RuntimeException e) {
                return Optional.empty();
            }
        }
    }

    private Desktop() {
    }

    /** The address of the page, if the application runs with this data folder. */
    public static Optional<String> running(Path dataDir) {
        return Control.read(dataDir).filter(c -> send(c, "GET", "/api/auth/state") == 200).map(c -> page(c.port()));
    }

    static String page(int port) {
        return "http://127.0.0.1:" + port;
    }

    public static void open(String page) {
        try {
            // Java opens a browser only on some desktops of Linux.
            if (System.getProperty("os.name").equals("Linux")) {
                new ProcessBuilder("xdg-open", page).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            } else java.awt.Desktop.getDesktop().browse(URI.create(page));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Open " + page + " in a browser.", e);
        }
    }

    /** Returns when the application has ended. False if it still runs. */
    public static boolean stop(Path dataDir) throws InterruptedException {
        Control control = Control.read(dataDir).orElse(null);
        if (control == null) return true;
        ProcessHandle process = ProcessHandle.of(control.pid()).orElse(null);
        // After a crash, the file is old and another program can have the number of the process.
        if (process == null || send(control, "POST", STOP) != 204) return true;
        try {
            process.onExit().get(20, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException | java.util.concurrent.ExecutionException e) {
            return false;
        }
    }

    private static int send(Control c, String method, String path) {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            return client.send(HttpRequest.newBuilder(URI.create(page(c.port()) + path)).timeout(Duration.ofSeconds(5))
                    .header("X-Stop-Token", c.token()).method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }
}
