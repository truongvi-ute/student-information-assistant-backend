package vn.hcmute.edu.sia.validation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;

@Component
public class AvatarUploadValidator {
    private static final long MAX_FILE_SIZE = 2 * 1024 * 1024;
    private static final byte[] PNG_IEND = HexFormat.of().parseHex("0000000049454E44AE426082");
    private static final byte[] JPEG_EOI = HexFormat.of().parseHex("FFD9");
    private static final String INVALID_IMAGE = "Avatar must be a valid JPG, JPEG or PNG image";

    public AvatarFile validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Avatar file is required");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("Avatar size must not exceed 2 MiB");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.contains(".")) {
            throw new IllegalArgumentException(INVALID_IMAGE);
        }
        String format = switch (filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "jpeg";
            case "png" -> "png";
            default -> throw new IllegalArgumentException(INVALID_IMAGE);
        };

        try {
            byte[] content = file.getBytes();
            validateImage(content, format);
            return new AvatarFile("image/" + format, content);
        } catch (IOException exception) {
            throw new IllegalArgumentException(INVALID_IMAGE, exception);
        }
    }

    private void validateImage(byte[] content, String format) throws IOException {
        // ImageIO có thể đọc đủ điểm ảnh dù tệp bị cắt mất phần kết thúc.
        byte[] end = format.equals("png") ? PNG_IEND : JPEG_EOI;
        if (content.length < end.length
                || !Arrays.equals(content, content.length - end.length, content.length, end, 0, end.length)) {
            throw new IllegalArgumentException(INVALID_IMAGE);
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException(INVALID_IMAGE);
            }
            ImageReader reader = readers.next();
            try {
                if (!reader.getFormatName().equalsIgnoreCase(format)) {
                    throw new IllegalArgumentException(INVALID_IMAGE);
                }
                reader.setInput(input, true, true);
                reader.addIIOReadWarningListener((source, warning) -> {
                    throw new IllegalArgumentException(INVALID_IMAGE);
                });
                // Giới hạn bộ nhớ khi kiểm tra ảnh có độ phân giải lớn, giữ nguyên tệp gốc.
                int size = Math.max(reader.getWidth(0), reader.getHeight(0));
                int step = Math.ceilDiv(size, 1024);
                ImageReadParam params = reader.getDefaultReadParam();
                params.setSourceSubsampling(step, step, 0, 0);
                reader.read(0, params);
            } finally {
                reader.dispose();
            }
        }
    }
}
