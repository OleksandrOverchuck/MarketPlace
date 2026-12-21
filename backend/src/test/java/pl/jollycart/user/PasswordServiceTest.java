package pl.jollycart.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import pl.jollycart.user.dto.ChangePasswordRequest;

@ExtendWith(MockitoExtension.class)
class PasswordServiceTest {

    private static final String EMAIL = "test@example.com";

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    private PasswordService passwordService;

    @BeforeEach
    void setUp() {
        passwordService = new PasswordService(userRepository, passwordEncoder);
    }

    private User localUser() {
        User user = new User();
        user.setId(1L);
        user.setEmail(EMAIL);
        user.setAuthProvider(AuthProvider.LOCAL);
        user.setPasswordHash("old-hash");
        user.setPasswordChangeRequired(true);
        return user;
    }

    @Test
    void shouldChangePassword() {
        User user = localUser();
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");

        passwordService.changePassword(EMAIL,
                new ChangePasswordRequest("OldPass123", "NewPass123", "NewPass123"));

        assertEquals("new-hash", user.getPasswordHash());
        assertFalse(user.isPasswordChangeRequired());
        verify(userRepository).save(user);
    }

    @Test
    void shouldRejectUnknownUser() {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> passwordService.changePassword(EMAIL,
                        new ChangePasswordRequest("a", "bbbbbbbb", "bbbbbbbb")));

        assertEquals("Użytkownik nie został znaleziony", ex.getMessage());
    }

    @Test
    void shouldRejectGoogleAccount() {
        User user = localUser();
        user.setAuthProvider(AuthProvider.GOOGLE);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> passwordService.changePassword(EMAIL,
                        new ChangePasswordRequest("a", "bbbbbbbb", "bbbbbbbb")));

        assertEquals("To konto nie używa hasła (logowanie przez Google)", ex.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectWrongCurrentPassword() {
        User user = localUser();
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Wrong", "old-hash")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> passwordService.changePassword(EMAIL,
                        new ChangePasswordRequest("Wrong", "NewPass123", "NewPass123")));

        assertEquals("Obecne hasło jest nieprawidłowe", ex.getMessage());
        assertEquals("old-hash", user.getPasswordHash());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectMismatchedConfirmation() {
        User user = localUser();
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> passwordService.changePassword(EMAIL,
                        new ChangePasswordRequest("OldPass123", "NewPass123", "Different1")));

        assertEquals("Hasła nie są zgodne", ex.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectNewPasswordEqualToCurrent() {
        User user = localUser();
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("SamePass123", "old-hash")).thenReturn(true);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> passwordService.changePassword(EMAIL,
                        new ChangePasswordRequest("SamePass123", "SamePass123", "SamePass123")));

        assertEquals("Nowe hasło musi różnić się od obecnego", ex.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }
}
