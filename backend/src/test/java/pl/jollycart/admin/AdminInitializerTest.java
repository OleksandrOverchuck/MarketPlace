package pl.jollycart.admin;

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
import pl.jollycart.user.Role;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;

class AdminInitializerTest {
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder hasher = mock(PasswordEncoder.class);

    private AdminInitializer init(String password) {
        return new AdminInitializer(users, hasher, "admin@x.pl", "admin", password);
    }

    @Test void doesNothingWhenAdminExists() {
        when(users.existsByRole(Role.ADMIN)).thenReturn(true);
        init("").run();
        verify(users, never()).save(any(User.class));
    }

    @Test void promotesExistingAccount() {
        User user = new User();
        when(users.findByEmail("admin@x.pl")).thenReturn(Optional.of(user));
        init("").run();
        assertEquals(Role.ADMIN, user.getRole());
        verify(users).save(user);
    }

    @Test void createsAdminWithTemporaryPasswordAndFreeNickname() {
        when(users.existsByNickname("admin")).thenReturn(true);
        when(hasher.encode(AdminInitializer.DEFAULT_PASSWORD)).thenReturn("hash");
        init("").run();
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertEquals("admin_1", saved.getValue().getNickname());
        assertEquals("hash", saved.getValue().getPasswordHash());
        assertTrue(saved.getValue().isPasswordChangeRequired());
    }

    @Test void rejectsShortConfiguredPassword() {
        assertThrows(IllegalStateException.class, () -> init("short").run());
        verify(users, never()).save(any(User.class));
    }
}
