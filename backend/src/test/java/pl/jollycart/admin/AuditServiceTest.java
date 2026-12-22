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
import pl.jollycart.user.User;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

class AuditServiceTest {
    private final AuditLogRepository logs = mock(AuditLogRepository.class);
    private final AuditService service = new AuditService(logs);

    @Test void truncatesLongDetails() {
        User actor = mock(User.class);
        when(actor.getId()).thenReturn(1L);
        service.log(actor, AuditAction.USER_BANNED, "USER", 2L, "x".repeat(1200));
        ArgumentCaptor<AuditLog> saved = ArgumentCaptor.forClass(AuditLog.class);
        verify(logs).save(saved.capture());
        assertEquals(1000, saved.getValue().getDetails().length());
    }

    @Test void clampsPaging() {
        when(logs.findAll(any(Pageable.class))).thenReturn(new PageImpl<AuditLog>(List.of()));
        service.list(-3, 500);
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(logs).findAll(page.capture());
        assertEquals(0, page.getValue().getPageNumber());
        assertEquals(100, page.getValue().getPageSize());
    }
}
