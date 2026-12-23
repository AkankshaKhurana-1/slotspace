package dev.slotspace.media;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.GpsDirectory;
import dev.slotspace.service.media.FileKind;
import dev.slotspace.service.media.PhotoProcessor;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** Photos come out upright, plain, and silent about where they were taken. */
class PhotoProcessorTest {

    private final PhotoProcessor processor = new PhotoProcessor();

    @Test
    @DisplayName("GPS is read for the reviewer and gone from the public file")
    void stripsLocation() throws Exception {
        byte[] original = withExif(jpeg(scene(1200, 800)), 1, true);
        assertThat(ImageMetadataReader.readMetadata(new ByteArrayInputStream(original))
                .getDirectoriesOfType(GpsDirectory.class)).as("the test photo really has GPS").isNotEmpty();

        PhotoProcessor.Photo p = processor.process(original);

        assertThat(p.location().getLatitude()).isCloseTo(30.5, within(0.001));
        assertThat(p.location().getLongitude()).isCloseTo(75.75, within(0.001));
        for (byte[] out : new byte[][]{p.large(), p.small()}) {
            assertThat(ImageMetadataReader.readMetadata(new ByteArrayInputStream(out))
                    .getDirectoriesOfType(GpsDirectory.class)).isEmpty();
            assertThat(new String(out, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        }
    }

    /** The scene is red top-left. Each tag says how the camera was held when it was stored. */
    @ParameterizedTest
    @CsvSource({"1,1200,800,TL", "2,1200,800,TR", "3,1200,800,BR", "4,1200,800,BL",
                "5,800,1200,TL", "6,800,1200,TR", "7,800,1200,BR", "8,800,1200,BL"})
    @DisplayName("a sideways photo is turned the way its tag says")
    void turnsUpright(int tag, int width, int height, String redCorner) throws IOException {
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(
                processor.process(withExif(jpeg(scene(1200, 800)), tag, false)).large()));

        assertThat(out.getWidth()).isEqualTo(width);
        assertThat(out.getHeight()).isEqualTo(height);
        int x = redCorner.endsWith("L") ? 40 : width - 40;
        int y = redCorner.startsWith("T") ? 40 : height - 40;
        Color c = new Color(out.getRGB(x, y));
        assertThat(c.getRed()).as("red at " + redCorner).isGreaterThan(200);
        assertThat(c.getBlue()).isLessThan(80);
    }

    @Test
    @DisplayName("large photos are scaled down, small ones are not blown up")
    void sizes() throws IOException {
        PhotoProcessor.Photo big = processor.process(jpeg(scene(5000, 3000)));
        assertThat(ImageIO.read(new ByteArrayInputStream(big.large())).getWidth()).isEqualTo(1800);
        assertThat(ImageIO.read(new ByteArrayInputStream(big.small())).getWidth()).isEqualTo(640);
        assertThat(ImageIO.read(new ByteArrayInputStream(processor.process(jpeg(scene(500, 450))).large()))
                .getWidth()).isEqualTo(500);
    }

    @Test
    @DisplayName("anything appended to a picture does not survive")
    void dropsPassengers() throws IOException {
        ByteArrayOutputStream both = new ByteArrayOutputStream();
        both.write(jpeg(scene(600, 500)));
        both.write("<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        assertThat(new String(processor.process(both.toByteArray()).large(), StandardCharsets.ISO_8859_1))
                .doesNotContain("<script>");
    }

    @Test
    @DisplayName("what is not a usable picture is refused with a reason")
    void refuses() throws IOException {
        assertThatThrownBy(() -> processor.process("<svg onload=alert(1)>".getBytes()))
                .isInstanceOf(ValidationException.class).hasMessageContaining("not a JPEG or PNG");
        assertThatThrownBy(() -> processor.process(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2}))
                .isInstanceOf(ValidationException.class).hasMessageContaining("could not be read");
        byte[] tiny = jpeg(scene(50, 50));
        assertThatThrownBy(() -> processor.process(tiny)).hasMessageContaining("too small");
        // a PNG header claiming 60,000 x 60,000 pixels must be refused before it is decoded
        byte[] bomb = png(scene(400, 400));
        ByteBuffer.wrap(bomb).putInt(16, 60_000).putInt(20, 60_000);
        assertThatThrownBy(() -> processor.process(bomb)).hasMessageContaining("too many pixels");
    }

    @Test
    @DisplayName("a file is what its bytes say, whatever it is called")
    void kinds() {
        assertThat(FileKind.of("%PDF-1.7".getBytes())).contains(FileKind.PDF);
        assertThat(FileKind.of("<html>".getBytes())).isEmpty();
        assertThat(FileKind.of(new byte[0])).isEmpty();
    }

    // ---- making photos ---------------------------------------------------------

    private static BufferedImage scene(int w, int h) {
        BufferedImage i = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = i.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.RED);
        g.fillRect(0, 0, w / 4, h / 4);
        g.dispose();
        return i;
    }

    private static byte[] jpeg(BufferedImage i) throws IOException { return encode(i, "jpg"); }
    private static byte[] png(BufferedImage i) throws IOException { return encode(i, "png"); }

    private static byte[] encode(BufferedImage i, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(i, format, out);
        return out.toByteArray();
    }

    /** Splices a real EXIF block in after the JPEG's first marker: 30°30'N 75°45'E. */
    static byte[] withExif(byte[] jpeg, int orientation, boolean gps) throws IOException {
        ByteBuffer t = ByteBuffer.allocate(gps ? 200 : 26);
        t.put("MM".getBytes()).putShort((short) 42).putInt(8);
        t.putShort((short) (gps ? 2 : 1));
        t.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        if (gps) {
            t.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(38);
            t.putInt(0);
            t.putShort((short) 4);                                      // GPS directory at 38
            t.putShort((short) 1).putShort((short) 2).putInt(2).put(new byte[]{'N', 0, 0, 0});
            t.putShort((short) 2).putShort((short) 5).putInt(3).putInt(92);
            t.putShort((short) 3).putShort((short) 2).putInt(2).put(new byte[]{'E', 0, 0, 0});
            t.putShort((short) 4).putShort((short) 5).putInt(3).putInt(116);
            t.putInt(0);
            t.position(92);
            for (int v : new int[]{30, 1, 30, 1, 0, 1, 75, 1, 45, 1, 0, 1}) {
                t.putInt(v);
            }
        } else {
            t.putInt(0);
        }
        byte[] tiff = java.util.Arrays.copyOf(t.array(), t.position());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(new byte[]{(byte) 0xFF, (byte) 0xE1, (byte) ((tiff.length + 8) >> 8), (byte) (tiff.length + 8)});
        out.write("Exif\0\0".getBytes());
        out.write(tiff);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }
}
