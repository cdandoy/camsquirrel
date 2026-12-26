package camsquirrel.recognition;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class YoloxDetectorTest {
    private static final Path DIR = Path.of(System.getProperty("yolox.dir"));

    @Test
    void recognizesPeoplePetsAndCars() throws Exception {
        try (YoloxDetector detector = new YoloxDetector(DIR.resolve("yolox_s.onnx"))) {
            // A dog and a bicycle in front of a pickup truck.
            assertEquals(Set.of(Thing.PET, Thing.CAR), detector.detect(ImageIO.read(DIR.resolve("dog.jpg").toFile()), 0.4f));
            // A person with a dog and a horse.
            assertEquals(Set.of(Thing.PERSON, Thing.PET), detector.detect(ImageIO.read(DIR.resolve("person.jpg").toFile()), 0.4f));
            BufferedImage wall = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = wall.createGraphics();
            g.setColor(Color.LIGHT_GRAY);
            g.fillRect(0, 0, 1280, 720);
            g.dispose();
            assertEquals(Set.of(), detector.detect(wall, 0.4f));
        }
    }
}
