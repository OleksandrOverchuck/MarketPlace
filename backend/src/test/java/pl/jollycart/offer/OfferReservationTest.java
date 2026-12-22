package pl.jollycart.offer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import pl.jollycart.admin.ContentCleanupService;
import pl.jollycart.category.Category;
import pl.jollycart.category.CategoryRepository;
import pl.jollycart.offer.dto.UpdateOfferRequest;
import pl.jollycart.payment.SellerAccountService;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class OfferReservationTest {
    private static final String OWNER = "s@example.com";
    private final OfferRepository offers = mock(OfferRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final ContentCleanupService cleanup = mock(ContentCleanupService.class);
    private final OfferService service = new OfferService(offers, mock(UserRepository.class),
            categories, mock(SellerAccountService.class), cleanup);
    private final Offer offer = mock(Offer.class);
    private final UpdateOfferRequest request = mock(UpdateOfferRequest.class);

    @BeforeEach void setUp() {
        User owner = mock(User.class);
        when(owner.getEmail()).thenReturn(OWNER);
        when(offer.getUser()).thenReturn(owner);
        when(request.categoryId()).thenReturn(2L);
        when(categories.findById(2L)).thenReturn(Optional.of(mock(Category.class)));
        when(offers.findById(1L)).thenReturn(Optional.of(offer));
        when(offers.findByIdForUpdate(1L)).thenReturn(Optional.of(offer));
    }

    private void assertUpdateRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.updateOffer(1L, OWNER, request));
        verify(offers, never()).save(any(Offer.class));
    }

    @Test void reservedOfferCannotBeEdited() {
        when(offer.getStatus()).thenReturn(OfferStatus.RESERVED);
        assertUpdateRefused();
    }

    @Test void ownerCannotSetReservedStatus() {
        when(offer.getStatus()).thenReturn(OfferStatus.ACTIVE);
        when(request.status()).thenReturn(OfferStatus.RESERVED);
        assertUpdateRefused();
    }

    @Test void reservedOfferCannotBeDeleted() {
        when(offer.getStatus()).thenReturn(OfferStatus.RESERVED);
        assertThrows(IllegalArgumentException.class, () -> service.deleteOffer(1L, OWNER));
        verifyNoInteractions(cleanup);
    }

    @Test void ownerDeletesActiveOffer() {
        when(offer.getStatus()).thenReturn(OfferStatus.ACTIVE);
        service.deleteOffer(1L, OWNER);
        verify(cleanup).deleteOffer(1L);
    }
}
