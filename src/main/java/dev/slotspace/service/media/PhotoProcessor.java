package dev.slotspace.service.media;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.lang.GeoLocation;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.GpsDirectory;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Date;
import java.util.Iterator;
import java.util.TimeZone;

/**
 * Turns whatever a camera produced into two plain JPEGs.
 *
 * <p>The picture is decoded and drawn again rather than copied. That leaves
 * behind everything hidden in the original: the owner's GPS position and camera
 * serial number, and anything appended to the file that is not a picture.
 */
@Component
public class PhotoProcessor {

    static final int LARGE = 1800;
    static final int SMALL = 640;
    private static final long MAX_PIXELS = 120_000_000L;
    private static final int MIN_SIDE = 400;

    /** @param location null when the file did not say, which is common and proves nothing */
    public record Photo(byte[] large, byte[] small, GeoLocation location, Instant takenAt) {}

    public Photo process(byte[] original) {
        if (!FileKind.of(original).filter(FileKind::isImage).isPresent()) {
            throw new ValidationException("is not a JPEG or PNG picture");
        }
        Metadata meta = metadata(original);
        BufferedImage upright;
        try {
            upright = upright(decode(original), orientation(meta));
        } catch (IOException | RuntimeException e) {
            if (e instanceof ValidationException v) {
                throw v;
            }
            throw new ValidationException("could not be read as a picture");
        }
        GeoLocation where = meta == null ? null : meta.getDirectoriesOfType(GpsDirectory.class).stream()
                .map(GpsDirectory::getGeoLocation)
                .filter(g -> g != null && !g.isZero()).findFirst().orElse(null);
        return new Photo(jpeg(fit(upright, LARGE)), jpeg(fit(upright, SMALL)), where, takenAt(meta));
    }

    /** Skips pixels while reading, so a huge photo never sits in memory whole. */
    private static BufferedImage decode(byte[] original) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(original))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new ValidationException("could not be read as a picture");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    throw new ValidationException("has too many pixels; save a smaller copy");
                }
                if (Math.min(width, height) < MIN_SIDE) {
                    throw new ValidationException("is too small to be useful; use one at least "
                            + MIN_SIDE + " pixels on each side");
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(width, height) / (LARGE * 2));
                param.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    /** Phones store photos sideways and say so in a tag, which is about to be lost. */
    static BufferedImage upright(BufferedImage in, int orientation) {
        int w = in.getWidth();
        int h = in.getHeight();
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        boolean turned = orientation >= 5 && orientation <= 8;
        return draw(in, turned ? h : w, turned ? w : h, t);
    }

    private static BufferedImage fit(BufferedImage in, int longest) {
        BufferedImage out = in;
        double scale = (double) longest / Math.max(in.getWidth(), in.getHeight());
        // Halving in steps keeps detail that one big jump would drop.
        while (scale < 0.5) {
            out = scaled(out, 0.5);
            scale *= 2;
        }
        return scale < 1 ? scaled(out, scale) : out;
    }

    private static BufferedImage scaled(BufferedImage in, double scale) {
        int w = Math.max(1, (int) Math.round(in.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(in.getHeight() * scale));
        return draw(in, w, h, AffineTransform.getScaleInstance(
                (double) w / in.getWidth(), (double) h / in.getHeight()));
    }

    private static BufferedImage draw(BufferedImage in, int w, int h, AffineTransform t) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);   // behind a transparent PNG
        g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(in, t, null);
        g.dispose();
        return out;
    }

    private static byte[] jpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.84f);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write a JPEG", e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    /** Null when unreadable: a photo with broken metadata is still a photo. */
    private static Metadata metadata(byte[] original) {
        try {
            return ImageMetadataReader.readMetadata(new ByteArrayInputStream(original));
        } catch (ImageProcessingException | IOException | RuntimeException e) {
            return null;
        }
    }

    private static int orientation(Metadata meta) {
        ExifIFD0Directory d = meta == null ? null : meta.getFirstDirectoryOfType(ExifIFD0Directory.class);
        Integer tag = d == null ? null : d.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
        return tag == null ? 1 : tag;
    }

    /** Cameras record local time without a zone; the platform's listings are in India. */
    private static Instant takenAt(Metadata meta) {
        ExifSubIFDDirectory d = meta == null ? null : meta.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
        Date taken = d == null ? null : d.getDateOriginal(TimeZone.getTimeZone("Asia/Kolkata"));
        return taken == null ? null : taken.toInstant();
    }
}
