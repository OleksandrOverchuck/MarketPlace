package pl.jollycart.offer;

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
import pl.jollycart.category.Category;
import pl.jollycart.category.CategoryRepository;
import pl.jollycart.user.AccountStatus;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class OfferReadTest {
    private final OfferRepository offers = mock(OfferRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OfferService service = new OfferService(offers, users, mock(CategoryRepository.class));

    private static Offer offer() {
        User user = new User();
        user.setId(5L);
        Category category = new Category();
        category.setId(2L);
        category.setName("Dom");
        Offer offer = new Offer();
        offer.setTitle("Stół");
        offer.setUser(user);
        offer.setCategory(category);
        return offer;
    }

    @Test void listsActiveAndUserOffers() {
        User user = new User();
        user.setId(5L);
        when(users.findByEmail("jan@x.pl")).thenReturn(Optional.of(user));
        List<Offer> found = List.of(offer());
        when(offers.findByStatusOrderByCreatedAtDesc(OfferStatus.ACTIVE)).thenReturn(found);
        when(offers.findByUserIdOrderByCreatedAtDesc(5L)).thenReturn(found);
        assertEquals("Stół", service.getAllActiveOffers().get(0).title());
        assertEquals(1, service.getOffersByUser(5L).size());
        assertEquals(1, service.getOffersByUserEmail("jan@x.pl").size());
    }

    @Test void countsOnlyActiveOffersOfActiveUsers() {
        when(offers.countByStatusAndUserStatus(OfferStatus.ACTIVE, AccountStatus.ACTIVE)).thenReturn(4L);
        assertEquals(4L, service.countActiveOffers());
    }
}
