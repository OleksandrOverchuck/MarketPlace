package pl.jollycart.user;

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
import pl.jollycart.category.CategoryInitializer;
import pl.jollycart.category.CategoryService;

class UserLookupAndStartupTest {
    private final UserRepository users = mock(UserRepository.class);

    @Test void returnsUserById() {
        User user = new User();
        user.setId(5L);
        when(users.findById(5L)).thenReturn(Optional.of(user));
        assertEquals(5L, new UserService(users).getUserById(5L).id());
        assertThrows(RuntimeException.class, () -> new UserService(users).getUserById(6L));
    }

    @Test void startupCreatesInitialCategories() {
        CategoryService categories = mock(CategoryService.class);
        new CategoryInitializer(categories).run();
        verify(categories).createInitialCategories();
    }
}
