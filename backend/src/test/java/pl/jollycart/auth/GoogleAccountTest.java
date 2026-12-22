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
import pl.jollycart.auth.dto.LoginRequest;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.AuthProvider;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

class GoogleAccountTest {
    private final UserRepository users = mock(UserRepository.class);
    private final AuthenticationManager manager = mock(AuthenticationManager.class);
    private final AuthService service = new AuthService(users, mock(PasswordEncoder.class), manager);

    private User login(String name) {
        return service.getOrCreateGoogleUser("jan@x.pl", "g1", name, "pic");
    }

    @Test void returnsAlreadyLinkedAccount() {
        User user = new User();
        when(users.findByAuthProviderAndProviderId(AuthProvider.GOOGLE, "g1")).thenReturn(Optional.of(user));
        assertSame(user, login("Jan"));
        verify(users, never()).save(any(User.class));
    }

    @Test void linksAccountWithSameEmail() {
        User user = new User();
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(user));
        when(users.save(user)).thenReturn(user);
        assertSame(user, login("Jan"));
        assertEquals("g1", user.getProviderId());
    }

    @Test void refusesEmailLinkedToAnotherGoogleAccount() {
        User user = new User();
        user.setProviderId("other");
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(user));
        assertThrows(IllegalArgumentException.class, () -> login("Jan"));
    }

    @Test void createsAccountWithUniqueNickname() {
        when(users.existsByNickname("Jan_Kowalski")).thenReturn(true);
        when(users.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        assertEquals("Jan_Kowalski_1", login("Jan Kowalski").getNickname());
    }

    @Test void bannedUserCannotAuthenticate() {
        Authentication authentication = mock(Authentication.class);
        when(authentication.getName()).thenReturn("jan@x.pl");
        when(manager.authenticate(any())).thenReturn(authentication);
        User banned = new User();
        banned.setStatus(AccountStatus.BANNED);
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(banned));
        assertThrows(AccountBannedException.class,
                () -> service.authenticate(new LoginRequest("jan@x.pl", "password")));
    }

    @Test void findsUserByEmail() {
        User user = new User();
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(user));
        assertSame(user, service.getUserByEmail("jan@x.pl"));
        assertThrows(IllegalArgumentException.class, () -> service.getUserByEmail("none@x.pl"));
    }
}
