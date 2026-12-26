package camsquirrel;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DataDirectoryTest {
    @Test
    void eachSystemHasItsOwnFolder() {
        assertEquals(Path.of("/local/CamSquirrel"), DataDirectory.standard("Windows 11", Map.of("LOCALAPPDATA", "/local"), "/home/me"));
        assertEquals(Path.of("/home/me/AppData/Local/CamSquirrel"), DataDirectory.standard("Windows 11", Map.of(), "/home/me"));
        assertEquals(Path.of("/home/me/Library/Application Support/CamSquirrel"), DataDirectory.standard("Mac OS X", Map.of(), "/home/me"));
        assertEquals(Path.of("/home/me/.local/share/camsquirrel"), DataDirectory.standard("Linux", Map.of(), "/home/me"));
        assertEquals(Path.of("/xdg/camsquirrel"), DataDirectory.standard("Linux", Map.of("XDG_DATA_HOME", "/xdg"), "/home/me"));
        assertEquals(Path.of("/home/me/.local/share/camsquirrel"), DataDirectory.standard("Linux", Map.of("XDG_DATA_HOME", "relative"), "/home/me"));
    }
}
