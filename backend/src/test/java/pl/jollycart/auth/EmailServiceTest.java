package pl.jollycart.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class EmailServiceTest {
    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final EmailService service = new EmailService(sender, "noreply@jollycart.pl");

    private SimpleMailMessage sent() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(captor.capture());
        return captor.getValue();
    }

    @Test void sendsVerificationCode() {
        service.sendVerificationCode("a@b.pl", "123456", 15);
        assertEquals("a@b.pl", sent().getTo()[0]);
        assertTrue(sent().getText().contains("123456"));
    }

    @Test void shortensMessagePreviewAndCleansSubject() {
        service.sendNewMessageNotification("a@b.pl", "ala", "ola\r\nBcc", "x".repeat(600), "cv.pdf", "http://chat");
        assertFalse(sent().getSubject().contains("\n"));
        assertTrue(sent().getText().contains("x".repeat(500) + "..."));
        assertFalse(sent().getText().contains("x".repeat(501)));
        assertTrue(sent().getText().contains("cv.pdf"));
    }

    @Test void sendsOrderDetails() {
        service.sendOrderPaidNotification("a@b.pl", "ala", "ola", "Rower", "110,00 zł", "2 dni", "02.01.2026", "http://orders");
        assertTrue(sent().getText().contains("Rower"));
        assertTrue(sent().getText().contains("http://orders"));
    }

    @Test void wrapsMailFailure() {
        doThrow(new MailSendException("down")).when(sender).send(any(SimpleMailMessage.class));
        assertThrows(EmailSendException.class, () -> service.sendVerificationCode("a@b.pl", "1", 15));
    }
}
