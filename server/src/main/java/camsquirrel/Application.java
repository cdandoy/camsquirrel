package camsquirrel;

import camsquirrel.desktop.Desktop;
import camsquirrel.desktop.Tray;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.PropertySource;
import io.micronaut.runtime.Micronaut;
import io.micronaut.runtime.server.EmbeddedServer;

import javax.swing.JOptionPane;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class Application {
    /** Below application.yml (-300): each other source of properties wins. */
    private static final int LOWEST = -1000;

    public static void main(String[] args) throws InterruptedException {
        Path standard = DataDirectory.standard(System.getProperty("os.name"), System.getenv(), System.getProperty("user.home"));
        // The launcher of the installed application sets it.
        if (System.getProperty("camsquirrel.app-dir") == null) start(standard, args);
        else runInstalled(standard, List.of(args));
    }

    private static ApplicationContext start(Path standard, String... args) {
        return Micronaut.build(args).mainClass(Application.class)
                .propertySources(PropertySource.of("standard-data-dir", Map.of("camsquirrel.data-dir", standard.toString()), LOWEST))
                .start();
    }

    /** Without an option: starts CamSquirrel if necessary, and opens its page. */
    private static void runInstalled(Path standard, List<String> args) throws InterruptedException {
        String configured = System.getenv("CAMSQUIRREL_DATA_DIR");
        Path dataDir = configured == null || configured.isBlank() ? standard : Path.of(configured).toAbsolutePath();
        if (args.contains("--stop")) System.exit(Desktop.stop(dataDir) ? 0 : 1);
        boolean background = args.contains("--background");
        try {
            Optional<String> running = Desktop.running(dataDir);
            if (running.isPresent()) {
                if (!background) Desktop.open(running.get());
                System.exit(0);
            }
            // Before the first use of a logger.
            System.setProperty("camsquirrel.log-dir", dataDir.resolve("logs").toString());
            String page = "http://127.0.0.1:" + start(standard).getBean(EmbeddedServer.class).getPort();
            Tray.show(Path.of(System.getProperty("camsquirrel.app-dir"), "page", "icon-192.png"), page);
            if (!background) Desktop.open(page);
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            String message = "CamSquirrel cannot start.\n\n" + cause.getMessage() + "\n\nMore details are in " + dataDir.resolve("logs");
            // A Linux server has no screen.
            if (GraphicsEnvironment.isHeadless()) System.err.println(message);
            else JOptionPane.showMessageDialog(null, message, "CamSquirrel", JOptionPane.ERROR_MESSAGE);
            System.exit(1);
        }
    }
}
