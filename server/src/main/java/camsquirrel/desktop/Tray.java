package camsquirrel.desktop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.AWTException;
import java.awt.EventQueue;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.io.IOException;
import java.nio.file.Path;

/** The icon next to the clock. */
public final class Tray {
    private static final Logger LOG = LoggerFactory.getLogger(Tray.class);

    private Tray() {
    }

    public static void show(Path icon, String page) {
        if (!SystemTray.isSupported()) return;
        EventQueue.invokeLater(() -> {
            try {
                Image image = ImageIO.read(icon.toFile());
                PopupMenu menu = new PopupMenu();
                MenuItem open = new MenuItem("Open CamSquirrel");
                open.addActionListener(e -> Desktop.open(page));
                MenuItem quit = new MenuItem("Quit (stops the recording)");
                // Not in the thread of the events: the end of the application waits for it.
                quit.addActionListener(e -> Thread.ofPlatform().start(() -> System.exit(0)));
                menu.add(open);
                menu.addSeparator();
                menu.add(quit);
                TrayIcon tray = new TrayIcon(image, "CamSquirrel", menu);
                tray.setImageAutoSize(true);
                tray.addActionListener(e -> Desktop.open(page)); // A double click.
                SystemTray.getSystemTray().add(tray);
            } catch (IOException | AWTException | RuntimeException e) {
                LOG.warn("Cannot show the icon next to the clock: {}", e.getMessage());
            }
        });
    }
}
