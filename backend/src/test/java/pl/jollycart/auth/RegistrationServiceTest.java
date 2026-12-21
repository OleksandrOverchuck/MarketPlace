package pl.jollycart.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import pl.jollycart.auth.dto.PendingRegistrationResponse;
import pl.jollycart.auth.dto.RegisterRequest;
import pl.jollycart.user.AuthProvider;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;
import pl.jollycart.user.dto.UserResponse;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceTest {

    private static final String EMAIL = "jan@example.com";

    @Mock
    private UserRepository userRepository;

    @Mock
    private PendingRegistrationRepository pendingRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private EmailService emailService;

    private RegistrationService service;

    @BeforeEach
    void setUp() {
        service = new RegistrationService(
                userRepository, pendingRepository, passwordEncoder, emailService, 6);
    }

    private RegisterRequest request() {
        return new RegisterRequest("jan", EMAIL, "Haslo1234", "Haslo1234");
    }

    private PendingRegistration pending() {
        PendingRegistration p = new PendingRegistration();
        p.setEmail(EMAIL);
        p.setNickname("jan");
        p.setPasswordHash("pass-hash");
        p.setCodeHash("code-hash");
        p.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        p.setLastSentAt(LocalDateTime.now().minusMinutes(2));
        p.setAttempts(0);
        return p;
    }

    private String errorOf(Runnable action) {
        return assertThrows(IllegalArgumentException.class, action::run).getMessage();
    }

    /* ---------- startRegistration ---------- */

    @Test
    void shouldStartRegistrationAndSendCode() {
        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(false);
        when(pendingRepository.existsByNicknameAndEmailNot("jan", EMAIL)).thenReturn(false);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenReturn("hash");

        PendingRegistrationResponse response = service.startRegistration(request());

        assertEquals(EMAIL, response.email());
        assertEquals(600L, response.codeValidSeconds());
        assertEquals(60L, response.resendCooldownSeconds());

        ArgumentCaptor<PendingRegistration> saved = ArgumentCaptor.forClass(PendingRegistration.class);
        verify(pendingRepository).save(saved.capture());
        assertEquals(EMAIL, saved.getValue().getEmail());
        assertEquals("jan", saved.getValue().getNickname());
        assertEquals("hash", saved.getValue().getPasswordHash());
        assertEquals("hash", saved.getValue().getCodeHash());
        assertEquals(0, saved.getValue().getAttempts());

        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendVerificationCode(eq(EMAIL), code.capture(), eq(10L));
        assertTrue(code.getValue().matches("\\d{6}"));
    }

    @Test
    void shouldTrimEmailAndNickname() {
        RegisterRequest padded = new RegisterRequest(" jan ", "  " + EMAIL + " ", "Haslo1234", "Haslo1234");

        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(false);
        when(pendingRepository.existsByNicknameAndEmailNot("jan", EMAIL)).thenReturn(false);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenReturn("hash");

        service.startRegistration(padded);

        ArgumentCaptor<PendingRegistration> saved = ArgumentCaptor.forClass(PendingRegistration.class);
        verify(pendingRepository).save(saved.capture());
        assertEquals(EMAIL, saved.getValue().getEmail());
        assertEquals("jan", saved.getValue().getNickname());
    }

    @Test
    void shouldRejectMismatchedPasswords() {
        RegisterRequest bad = new RegisterRequest("jan", EMAIL, "Haslo1234", "Inne12345");

        assertEquals("Hasła nie są zgodne", errorOf(() -> service.startRegistration(bad)));
        verify(emailService, never()).sendVerificationCode(anyString(), anyString(), eq(10L));
    }

    @Test
    void shouldRejectTakenEmail() {
        when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

        assertEquals("Email jest już zajęty", errorOf(() -> service.startRegistration(request())));
        verify(pendingRepository, never()).save(any(PendingRegistration.class));
    }

    @Test
    void shouldRejectNicknameTakenByExistingUser() {
        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(true);

        assertEquals("Nickname jest już zajęty", errorOf(() -> service.startRegistration(request())));
    }

    @Test
    void shouldRejectNicknameReservedByOtherPendingRegistration() {
        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(false);
        when(pendingRepository.existsByNicknameAndEmailNot("jan", EMAIL)).thenReturn(true);

        assertEquals("Nickname jest już zajęty", errorOf(() -> service.startRegistration(request())));
    }

    @Test
    void shouldEnforceCooldownWhenRestartingRegistration() {
        PendingRegistration existing = pending();
        existing.setLastSentAt(LocalDateTime.now());

        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(false);
        when(pendingRepository.existsByNicknameAndEmailNot("jan", EMAIL)).thenReturn(false);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existing));

        String message = errorOf(() -> service.startRegistration(request()));

        assertTrue(message.startsWith("Odczekaj "));
        verify(pendingRepository, never()).save(any(PendingRegistration.class));
    }

    /* ---------- verify ---------- */

    @Test
    void shouldCreateUserWhenCodeIsCorrect() {
        PendingRegistration pending = pending();

        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.matches("123456", "code-hash")).thenReturn(true);
        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        UserResponse response = service.verify(EMAIL, "123456");

        assertEquals("jan", response.nickname());
        assertEquals(EMAIL, response.email());
        assertEquals(AuthProvider.LOCAL, response.authProvider());

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertEquals("pass-hash", saved.getValue().getPasswordHash());
        assertNull(saved.getValue().getProviderId());

        verify(pendingRepository).delete(pending);
    }

    @Test
    void shouldRejectVerificationWithoutPendingRegistration() {
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());

        assertEquals(
                "Nie znaleziono rejestracji dla tego adresu. Zarejestruj się ponownie.",
                errorOf(() -> service.verify(EMAIL, "123456")));
    }

    @Test
    void shouldRejectVerificationAfterTooManyAttempts() {
        PendingRegistration pending = pending();
        pending.setAttempts(5);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));

        assertEquals("Zbyt wiele błędnych prób. Wyślij nowy kod.",
                errorOf(() -> service.verify(EMAIL, "123456")));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectExpiredCode() {
        PendingRegistration pending = pending();
        pending.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));

        assertEquals("Kod wygasł. Wyślij nowy kod.",
                errorOf(() -> service.verify(EMAIL, "123456")));
    }

    @Test
    void shouldCountWrongCodeAttempts() {
        PendingRegistration pending = pending();
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.matches("000000", "code-hash")).thenReturn(false);

        assertEquals("Nieprawidłowy kod. Pozostało prób: 4",
                errorOf(() -> service.verify(EMAIL, "000000")));

        assertEquals(1, pending.getAttempts());
        verify(pendingRepository).save(pending);
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldReportLockoutOnLastWrongAttempt() {
        PendingRegistration pending = pending();
        pending.setAttempts(4);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.matches("000000", "code-hash")).thenReturn(false);

        assertEquals("Zbyt wiele błędnych prób. Wyślij nowy kod.",
                errorOf(() -> service.verify(EMAIL, "000000")));
        assertEquals(5, pending.getAttempts());
    }

    @Test
    void shouldRejectWhenEmailWasTakenMeanwhile() {
        PendingRegistration pending = pending();
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.matches("123456", "code-hash")).thenReturn(true);
        when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

        assertEquals("Email jest już zajęty", errorOf(() -> service.verify(EMAIL, "123456")));
        verify(pendingRepository).delete(pending);
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectWhenNicknameWasTakenMeanwhile() {
        PendingRegistration pending = pending();
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.matches("123456", "code-hash")).thenReturn(true);
        when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
        when(userRepository.existsByNickname("jan")).thenReturn(true);

        assertEquals("Nickname został w międzyczasie zajęty. Zarejestruj się ponownie.",
                errorOf(() -> service.verify(EMAIL, "123456")));
        verify(pendingRepository).delete(pending);
    }

    /* ---------- resendCode ---------- */

    @Test
    void shouldResendNewCodeAndResetAttempts() {
        PendingRegistration pending = pending();
        pending.setAttempts(3);
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));
        when(passwordEncoder.encode(anyString())).thenReturn("new-code-hash");

        PendingRegistrationResponse response = service.resendCode(" " + EMAIL + " ");

        assertEquals(EMAIL, response.email());
        assertEquals(0, pending.getAttempts());
        assertEquals("new-code-hash", pending.getCodeHash());
        verify(pendingRepository).save(pending);
        verify(emailService).sendVerificationCode(eq(EMAIL), anyString(), eq(10L));
    }

    @Test
    void shouldRejectResendWithoutPendingRegistration() {
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());

        assertEquals(
                "Nie znaleziono rejestracji dla tego adresu. Zarejestruj się ponownie.",
                errorOf(() -> service.resendCode(EMAIL)));
    }

    @Test
    void shouldEnforceCooldownOnResend() {
        PendingRegistration pending = pending();
        pending.setLastSentAt(LocalDateTime.now());
        when(pendingRepository.findByEmail(EMAIL)).thenReturn(Optional.of(pending));

        assertTrue(errorOf(() -> service.resendCode(EMAIL)).startsWith("Odczekaj "));
        verify(emailService, never()).sendVerificationCode(anyString(), anyString(), eq(10L));
    }
}
