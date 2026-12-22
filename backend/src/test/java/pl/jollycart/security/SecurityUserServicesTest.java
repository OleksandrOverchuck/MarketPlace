package pl.jollycart.security;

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
import java.time.Instant;
import java.util.Map;
import pl.jollycart.auth.AuthService;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

class SecurityUserServicesTest {
    private final UserRepository users = mock(UserRepository.class);
    private final AuthService auth = mock(AuthService.class);

    private static OidcUserRequest request(boolean verified) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("google")
                .clientId("id").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost/cb").authorizationUri("http://localhost/a")
                .tokenUri("http://localhost/t").build();
        Instant now = Instant.now();
        OAuth2AccessToken token = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, "token", now, now.plusSeconds(60));
        OidcIdToken idToken = new OidcIdToken("id-token", now, now.plusSeconds(60),
                Map.of("sub", "g1", "email", "jan@x.pl", "email_verified", verified));
        return new OidcUserRequest(registration, token, idToken);
    }

    @Test void acceptsVerifiedGoogleUser() {
        User user = new User();
        when(auth.getOrCreateGoogleUser("jan@x.pl", "g1", null, null)).thenReturn(user);
        assertEquals("jan@x.pl", new CustomOAuth2UserService(auth).loadUser(request(true)).getName());
    }

    @Test void rejectsUnverifiedEmail() {
        assertThrows(OAuth2AuthenticationException.class,
                () -> new CustomOAuth2UserService(auth).loadUser(request(false)));
        verifyNoInteractions(auth);
    }

    @Test void rejectsBannedGoogleUser() {
        User banned = new User();
        banned.setStatus(AccountStatus.BANNED);
        when(auth.getOrCreateGoogleUser("jan@x.pl", "g1", null, null)).thenReturn(banned);
        assertThrows(OAuth2AuthenticationException.class,
                () -> new CustomOAuth2UserService(auth).loadUser(request(true)));
    }

    @Test void loadsLocalUserWithRole() {
        User user = new User();
        user.setEmail("jan@x.pl");
        user.setPasswordHash("hash");
        user.setRole(Role.ADMIN);
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(user));
        var details = new CustomUserDetailsService(users).loadUserByUsername("jan@x.pl");
        assertEquals("ROLE_ADMIN", details.getAuthorities().iterator().next().getAuthority());
    }

    @Test void refusesUnknownAndPasswordlessUsers() {
        CustomUserDetailsService service = new CustomUserDetailsService(users);
        assertThrows(UsernameNotFoundException.class, () -> service.loadUserByUsername("none@x.pl"));
        when(users.findByEmail("g@x.pl")).thenReturn(Optional.of(new User()));
        assertThrows(UsernameNotFoundException.class, () -> service.loadUserByUsername("g@x.pl"));
    }
}
