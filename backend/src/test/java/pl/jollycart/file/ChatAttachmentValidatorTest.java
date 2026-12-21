package pl.jollycart.file;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import pl.jollycart.file.ChatAttachmentValidator.ValidatedAttachment;

class ChatAttachmentValidatorTest {

    private final ChatAttachmentValidator validator = new ChatAttachmentValidator();

    private static final byte[] PDF = "%PDF-1.4 test".getBytes();
    private static final byte[] PNG = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0
    };
    private static final byte[] JPG = {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0, 0, 0
    };
    private static final byte[] GIF = "GIF89a....".getBytes();
    private static final byte[] WEBP = "RIFF....WEBPVP8 ".getBytes();
    private static final byte[] ZIP = {'P', 'K', 0x03, 0x04, 0, 0, 0, 0};
    private static final byte[] OLE = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0
    };

    private MockMultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/octet-stream", content);
    }

    private String errorFor(MockMultipartFile file) {
        return assertThrows(IllegalArgumentException.class,
                () -> validator.validate(file)).getMessage();
    }

    @Test
    void acceptsPdf() {
        ValidatedAttachment result = validator.validate(file("doc.pdf", PDF));

        assertEquals("doc.pdf", result.fileName());
        assertEquals("application/pdf", result.contentType());
    }

    @Test
    void acceptsPngJpegGifAndWebp() {
        assertEquals("image/png", validator.validate(file("a.png", PNG)).contentType());
        assertEquals("image/jpeg", validator.validate(file("a.jpg", JPG)).contentType());
        assertEquals("image/jpeg", validator.validate(file("a.jpeg", JPG)).contentType());
        assertEquals("image/gif", validator.validate(file("a.gif", GIF)).contentType());
        assertEquals("image/webp", validator.validate(file("a.webp", WEBP)).contentType());
    }

    @Test
    void acceptsOfficeDocuments() {
        assertEquals("application/msword", validator.validate(file("a.doc", OLE)).contentType());
        assertEquals("application/vnd.ms-excel", validator.validate(file("a.xls", OLE)).contentType());
        assertEquals(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                validator.validate(file("a.docx", ZIP)).contentType());
        assertEquals(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                validator.validate(file("a.xlsx", ZIP)).contentType());
    }

    @Test
    void acceptsPlainTextAndCsv() {
        byte[] text = "kolumna1;kolumna2\n1;2".getBytes();

        assertEquals("text/plain", validator.validate(file("a.txt", text)).contentType());
        assertEquals("text/csv", validator.validate(file("a.csv", text)).contentType());
    }

    @Test
    void treatsExtensionAsCaseInsensitive() {
        assertDoesNotThrow(() -> validator.validate(file("SKAN.PDF", PDF)));
    }

    @Test
    void rejectsNullAndEmptyFile() {
        assertEquals("Plik nie może być pusty",
                assertThrows(IllegalArgumentException.class,
                        () -> validator.validate(null)).getMessage());
        assertEquals("Plik nie może być pusty", errorFor(file("a.pdf", new byte[0])));
    }

    @Test
    void rejectsTooLargeFile() {
        byte[] big = new byte[(int) ChatAttachmentValidator.MAX_FILE_SIZE + 1];

        assertEquals("Plik nie może być większy niż 5 MB", errorFor(file("a.pdf", big)));
    }

    @Test
    void rejectsUnsupportedExtension() {
        assertTrue(errorFor(file("virus.exe", PDF))
                .startsWith("Ten typ pliku nie jest obsługiwany"));
    }

    @Test
    void rejectsFileWithoutExtension() {
        assertTrue(errorFor(file("README", PDF))
                .startsWith("Ten typ pliku nie jest obsługiwany"));
    }

    @Test
    void rejectsBlankFileName() {
        assertEquals("Nazwa pliku jest wymagana", errorFor(file("  ", PDF)));
    }

    @Test
    void rejectsContentNotMatchingExtension() {
        assertEquals("Zawartość pliku nie pasuje do jego rozszerzenia",
                errorFor(file("fake.pdf", "to nie jest pdf".getBytes())));
        assertEquals("Zawartość pliku nie pasuje do jego rozszerzenia",
                errorFor(file("fake.png", JPG)));
    }

    @Test
    void rejectsRiffFileThatIsNotWebp() {
        assertEquals("Zawartość pliku nie pasuje do jego rozszerzenia",
                errorFor(file("a.webp", "RIFF....WAVEfmt ".getBytes())));
    }

    @Test
    void rejectsTextFileContainingNullByte() {
        assertEquals("Zawartość pliku nie pasuje do jego rozszerzenia",
                errorFor(file("a.txt", new byte[] {'a', 0, 'b'})));
    }

    @Test
    void stripsPathFromFileName() {
        assertEquals("a.pdf", validator.validate(file("..\\..\\tmp/a.pdf", PDF)).fileName());
        assertEquals("a.pdf", validator.validate(file("/etc/passwd/../a.pdf", PDF)).fileName());
    }

    @Test
    void truncatesTooLongFileNameKeepingExtension() {
        String longName = "a".repeat(300) + ".pdf";

        ValidatedAttachment result = validator.validate(file(longName, PDF));

        assertEquals(200, result.fileName().length());
        assertTrue(result.fileName().endsWith(".pdf"));
    }
}
