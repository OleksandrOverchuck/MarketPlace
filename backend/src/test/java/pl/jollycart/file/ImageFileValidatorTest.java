package pl.jollycart.file;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ImageFileValidatorTest {

    private static final long MAX = 5L * 1024 * 1024;

    private final ImageFileValidator validator = new ImageFileValidator();

    private static final byte[] PNG = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0
    };
    private static final byte[] JPG = {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0, 0, 0, 0
    };

    private MockMultipartFile file(String name, String type, byte[] content) {
        return new MockMultipartFile("file", name, type, content);
    }

    private String errorFor(MockMultipartFile file, long max) {
        return assertThrows(IllegalArgumentException.class,
                () -> validator.validate(file, max)).getMessage();
    }

    @Test
    void acceptsValidPng() {
        assertDoesNotThrow(() -> validator.validate(file("a.png", "image/png", PNG), MAX));
    }

    @Test
    void acceptsValidJpegWithUppercaseExtension() {
        assertDoesNotThrow(() -> validator.validate(file("PHOTO.JPG", "image/jpeg", JPG), MAX));
    }

    @Test
    void rejectsNullFile() {
        assertEquals("Zdjęcie nie może być puste",
                assertThrows(IllegalArgumentException.class,
                        () -> validator.validate(null, MAX)).getMessage());
    }

    @Test
    void rejectsEmptyFile() {
        assertEquals("Zdjęcie nie może być puste",
                errorFor(file("a.png", "image/png", new byte[0]), MAX));
    }

    @Test
    void rejectsTooLargeFile() {
        assertEquals("Zdjęcie nie może być większe niż 0 MB",
                errorFor(file("a.png", "image/png", PNG), 4));
    }

    @Test
    void rejectsWrongContentType() {
        assertEquals("Dozwolone są tylko pliki PNG i JPG",
                errorFor(file("a.png", "image/gif", PNG), MAX));
    }

    @Test
    void rejectsWrongExtension() {
        assertEquals("Dozwolone są tylko pliki PNG i JPG",
                errorFor(file("a.gif", "image/png", PNG), MAX));
    }

    @Test
    void rejectsBlankFileName() {
        assertEquals("Nazwa pliku jest wymagana",
                errorFor(file(" ", "image/png", PNG), MAX));
    }

    @Test
    void rejectsFileShorterThanSignature() {
        assertEquals("Nieprawidłowy plik graficzny",
                errorFor(file("a.png", "image/png", new byte[] {1, 2, 3}), MAX));
    }

    @Test
    void rejectsFakeImageWithValidExtensionAndContentType() {
        byte[] text = "to nie jest obraz".getBytes();
        assertEquals("Plik nie jest prawidłowym obrazem PNG lub JPG",
                errorFor(file("a.png", "image/png", text), MAX));
    }
}
