package pl.jollycart.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import pl.jollycart.offer.OfferRepository;
import pl.jollycart.user.Role;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    private static final String ADMIN_EMAIL = "admin@example.com";

    @Mock
    private UserRepository userRepository;

    @Mock
    private OfferRepository offerRepository;

    @Mock
    private ContentCleanupService contentCleanupService;

    @Mock
    private AuditService auditService;

    private AdminService adminService;

    private User admin;
    private User target;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(
                userRepository, offerRepository, contentCleanupService, auditService);

        admin = user(1L, "admin", ADMIN_EMAIL, Role.ADMIN);
        target = user(2L, "jan", "jan@example.com", Role.USER);
    }

    private static User user(Long id, String nickname, String email, Role role) {
        User u = new User();
        u.setId(id);
        u.setNickname(nickname);
        u.setEmail(email);
        u.setRole(role);
        return u;
    }

    private void stubActorAndTarget() {
        when(userRepository.findByEmail(ADMIN_EMAIL)).thenReturn(Optional.of(admin));
        when(userRepository.findById(2L)).thenReturn(Optional.of(target));
    }

    @Test
    void shouldDeleteUserAndWriteAuditLog() {
        stubActorAndTarget();

        adminService.deleteUser(ADMIN_EMAIL, 2L);

        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(
                eq(admin), eq(AuditAction.USER_DELETED), eq("USER"), eq(2L), details.capture());
        assertTrue(details.getValue().contains("jan@example.com"));
        verify(contentCleanupService).deleteUser(2L);
    }

    @Test
    void shouldRejectDeletingOwnAccount() {
        when(userRepository.findByEmail(ADMIN_EMAIL)).thenReturn(Optional.of(admin));
        when(userRepository.findById(1L)).thenReturn(Optional.of(admin));

        StaffOperationException ex = assertThrows(StaffOperationException.class,
                () -> adminService.deleteUser(ADMIN_EMAIL, 1L));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("Nie możesz wykonać tej akcji na własnym koncie", ex.getMessage());
        verify(contentCleanupService, never()).deleteUser(any(Long.class));
    }

    @Test
    void shouldRejectDeletingAnotherAdministrator() {
        target.setRole(Role.ADMIN);
        stubActorAndTarget();

        StaffOperationException ex = assertThrows(StaffOperationException.class,
                () -> adminService.deleteUser(ADMIN_EMAIL, 2L));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("Nie można zmieniać ani usuwać konta administratora", ex.getMessage());
        verify(contentCleanupService, never()).deleteUser(any(Long.class));
    }

    @Test
    void shouldFailWhenActorDoesNotExist() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        StaffOperationException ex = assertThrows(StaffOperationException.class,
                () -> adminService.deleteUser("ghost@example.com", 2L));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("Nie znaleziono konta wykonującego akcję", ex.getMessage());
    }

    @Test
    void shouldReturnNotFoundWhenTargetDoesNotExist() {
        when(userRepository.findByEmail(ADMIN_EMAIL)).thenReturn(Optional.of(admin));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        StaffOperationException ex = assertThrows(StaffOperationException.class,
                () -> adminService.deleteUser(ADMIN_EMAIL, 99L));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals("Użytkownik nie został znaleziony", ex.getMessage());
    }

    @Test
    void shouldPromoteUserToModerator() {
        stubActorAndTarget();
        when(offerRepository.countByUserId(2L)).thenReturn(3L);

        StaffUserResponse response = adminService.changeRole(ADMIN_EMAIL, 2L, Role.MODERATOR);

        assertEquals(Role.MODERATOR, response.role());
        assertEquals(3L, response.offersCount());
        verify(userRepository).save(target);
        verify(auditService).log(
                eq(admin), eq(AuditAction.ROLE_CHANGED), eq("USER"), eq(2L), anyString());
    }

    @Test
    void shouldNotSaveOrLogWhenRoleIsUnchanged() {
        stubActorAndTarget();
        when(offerRepository.countByUserId(2L)).thenReturn(0L);

        StaffUserResponse response = adminService.changeRole(ADMIN_EMAIL, 2L, Role.USER);

        assertEquals(Role.USER, response.role());
        verify(userRepository, never()).save(any(User.class));
        verify(auditService, never()).log(any(), any(), anyString(), any(), anyString());
    }

    @Test
    void shouldRejectGrantingAdminRole() {
        stubActorAndTarget();

        StaffOperationException ex = assertThrows(StaffOperationException.class,
                () -> adminService.changeRole(ADMIN_EMAIL, 2L, Role.ADMIN));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("Można nadać tylko rolę USER lub MODERATOR", ex.getMessage());
        assertEquals(Role.USER, target.getRole());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void shouldRejectChangingRoleOfAdministrator() {
        target.setRole(Role.ADMIN);
        stubActorAndTarget();

        assertThrows(StaffOperationException.class,
                () -> adminService.changeRole(ADMIN_EMAIL, 2L, Role.USER));

        verify(userRepository, never()).save(any(User.class));
    }
}
