package camsquirrel.recognition;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Runs a YOLOX model on this computer. It only tells what is in a picture, not where. */
class YoloxDetector implements AutoCloseable {
    /** Of one detection: 4 numbers for the place, the score of "there is something", then a score per class. */
    private static final int OBJECTNESS = 4;
    private static final int THREADS = 2;

    private final OrtSession session;
    private final String input;
    private final int size;

    YoloxDetector(Path model) throws OrtException {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(THREADS);
            session = OrtEnvironment.getEnvironment().createSession(model.toString(), options);
        }
        input = session.getInputNames().iterator().next();
        size = (int) ((TensorInfo) session.getInputInfo().get(input).getInfo()).getShape()[2];
    }

    Set<Thing> detect(BufferedImage picture, float minScore) throws OrtException {
        Set<Thing> result = EnumSet.noneOf(Thing.class);
        try (OnnxTensor tensor = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), pixels(picture), new long[]{1, 3, size, size});
             OrtSession.Result output = session.run(Map.of(input, tensor))) {
            for (float[] detection : ((float[][][]) output.get(0).getValue())[0]) {
                if (detection[OBJECTNESS] < minScore) continue;
                for (Thing thing : Thing.values()) {
                    for (int c : thing.classes) {
                        if (detection[OBJECTNESS] * detection[OBJECTNESS + 1 + c] >= minScore) result.add(thing);
                    }
                }
            }
        }
        return result;
    }

    /** The picture at the top left of a grey square. First all blue values from 0 to 255, then green, then red. */
    private FloatBuffer pixels(BufferedImage picture) {
        double scale = Math.min((double) size / picture.getWidth(), (double) size / picture.getHeight());
        BufferedImage square = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = square.createGraphics();
        g.setColor(new Color(114, 114, 114));
        g.fillRect(0, 0, size, size);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(picture, 0, 0, (int) (picture.getWidth() * scale), (int) (picture.getHeight() * scale), null);
        g.dispose();
        int[] rgb = square.getRGB(0, 0, size, size, null, 0, size);
        FloatBuffer pixels = ByteBuffer.allocateDirect(4 * 3 * rgb.length).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int shift = 0; shift <= 16; shift += 8) {
            for (int p : rgb) pixels.put(p >> shift & 255);
        }
        return pixels.rewind();
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
