package camsquirrel.media;

import camsquirrel.camera.Camera;
import camsquirrel.motion.Sensitivity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MediaServerTest {
    @Test
    void recognisesTheLogLinesOfMediamtx() {
        assertTrue(MediaServer.LOGIN_REFUSED.matcher("2026/12/23 18:20:00 ERR [path garage] [RTSP source] bad status code: 401 (Unauthorized)").find());
        var motion = MediaServer.LOGIN_REFUSED.matcher("ERR [path garage.motion] [RTSP source] bad status code: 401 (Unauthorized)");
        assertTrue(motion.find());
        assertEquals("garage", motion.group(1));
        assertFalse(MediaServer.LOGIN_REFUSED.matcher("2026/12/23 18:20:00 ERR [path garage] [RTSP source] bad status code: 404 (Not Found)").find());
        assertTrue(MediaServer.CONNECTED.matcher("2026/12/23 17:59:32 INF [path garage] stream is available and online, 2 tracks (H264, G711)").find());
    }

    @Test
    void connectsAgainOnlyForAChangeOfTheConnection() {
        Camera c = new Camera("hall", "Hall", "10.0.0.5", 554, "/a", "me", "pw", true, "/b", Sensitivity.LOW, Camera.RecordMode.ALL, true, true);
        assertFalse(MediaServer.needsConnection(c, c.withSwitches(true, false, false)));
        assertTrue(MediaServer.needsConnection(c, c.withSwitches(false, true, true)));
        assertTrue(MediaServer.needsConnection(c, new Camera("hall", "Hall", "10.0.0.5", 554, "/a", "me", "other", true, "/b", Sensitivity.LOW, Camera.RecordMode.ALL, true, true)));
    }

    @Test
    void waitsLongerAfterEachRefusal() {
        assertEquals(1, MediaServer.retryDelay(1).toMinutes());
        assertEquals(2, MediaServer.retryDelay(2).toMinutes());
        assertEquals(16, MediaServer.retryDelay(5).toMinutes());
        assertEquals(30, MediaServer.retryDelay(6).toMinutes());
        assertEquals(30, MediaServer.retryDelay(100).toMinutes());
    }
}
