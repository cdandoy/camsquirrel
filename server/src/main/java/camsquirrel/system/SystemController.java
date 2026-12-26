package camsquirrel.system;

import camsquirrel.InputException;
import camsquirrel.recording.RetentionSettings;
import camsquirrel.recording.SegmentRepository;
import camsquirrel.store.RemoteSettings;
import camsquirrel.store.RemoteStorage;
import com.sun.management.OperatingSystemMXBean;
import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Controller("/api")
@ExecuteOn(TaskExecutors.BLOCKING)
class SystemController {
    private static final int MAX_DAYS = 3650;

    private static final int MAX_HOURS = 168;

    private final SegmentRepository segments;
    private final RetentionSettings retention;
    private final RemoteStorage storage;
    private final Path dataDir;
    private final OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

    SystemController(SegmentRepository segments, RetentionSettings retention, RemoteStorage storage,
                     @Value("${camsquirrel.data-dir}") String dataDir) {
        this.segments = segments;
        this.retention = retention;
        this.storage = storage;
        this.dataDir = Path.of(dataDir).toAbsolutePath();
    }

    @Serdeable
    record Remote(boolean enabled, boolean lock, String bucket, @Nullable String endpoint, long recordingBytes, long pendingBytes) {
    }

    /** CPU and memory are those of the whole computer. {@code remote} is null if no remote store was ever configured. */
    @Serdeable
    record SystemView(int cpuPercent, long memoryUsed, long memoryTotal, String dataDir, long diskFree, long diskTotal,
                      long recordingBytes, @Nullable Remote remote) {
    }

    @Serdeable
    record RetentionView(int fullHours, int localDays, int remoteDays) {
    }

    @Get("/system")
    SystemView system() throws IOException {
        SegmentRepository.Usage usage = segments.usage();
        FileStore disk = Files.getFileStore(dataDir);
        RemoteSettings remote = storage.settings();
        long total = os.getTotalMemorySize();
        return new SystemView((int) Math.round(Math.max(0, os.getCpuLoad()) * 100), total - os.getFreeMemorySize(), total,
                dataDir.toString(), disk.getUsableSpace(), disk.getTotalSpace(), usage.local(),
                remote == null ? null : new Remote(remote.enabled(), remote.lock(), remote.bucket(), remote.endpoint(), usage.remote(), usage.pending()));
    }

    /**
     * Of the last 30 days, today included. A day without recordings is missing. {@code store}: LOCAL or REMOTE.
     * {@code zone}: of the browser, such as America/Chicago. The server can be in another one, for example UTC in Docker.
     */
    @Get("/system/daily-volumes/{store}")
    List<SegmentRepository.DailyVolume> dailyVolumes(String store, @QueryValue Optional<String> zone) {
        ZoneId days;
        try {
            days = zone.map(ZoneId::of).orElseGet(ZoneId::systemDefault);
        } catch (DateTimeException e) {
            throw new InputException("This time zone is not known.");
        }
        return segments.dailyVolumes(store, LocalDate.now(days).minusDays(29).atStartOfDay(days).toInstant().toEpochMilli(), days);
    }

    @Get("/settings/retention")
    RetentionView retention() {
        RetentionSettings.Retention r = retention.get();
        return new RetentionView((int) Math.max(1, r.full().toHours()), days(r.local()), days(r.remote()));
    }

    @Put("/settings/retention")
    HttpResponse<?> setRetention(@Body RetentionView view) {
        if (view.localDays() < 1 || view.remoteDays() < 1 || view.localDays() > MAX_DAYS || view.remoteDays() > MAX_DAYS) {
            return HttpResponse.badRequest(Map.of("message", "Enter a number of days from 1 to " + MAX_DAYS + "."));
        }
        // The playback needs at least one hour, see RecordingController.playlist().
        if (view.fullHours() < 1 || view.fullHours() > MAX_HOURS) {
            return HttpResponse.badRequest(Map.of("message", "Enter a number of hours from 1 to " + MAX_HOURS + "."));
        }
        retention.set(new RetentionSettings.Retention(Duration.ofHours(view.fullHours()), Duration.ofDays(view.localDays()), Duration.ofDays(view.remoteDays())));
        return HttpResponse.ok(view);
    }

    private static int days(Duration d) {
        return (int) Math.max(1, Math.ceilDiv(d.toSeconds(), 86_400L));
    }
}
