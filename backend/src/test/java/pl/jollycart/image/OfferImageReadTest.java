package pl.jollycart.image;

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
import pl.jollycart.file.FileService;
import pl.jollycart.file.ImageFileValidator;
import pl.jollycart.offer.OfferRepository;

class OfferImageReadTest {
    private final OfferImageRepository images = mock(OfferImageRepository.class);
    private final OfferRepository offers = mock(OfferRepository.class);
    private final OfferImageService service = new OfferImageService(
            images, offers, mock(FileService.class), mock(ImageFileValidator.class));

    @Test void listsImagesOfExistingOffer() {
        when(offers.existsById(1L)).thenReturn(true);
        when(images.findByOfferIdOrderByCreatedAtAsc(1L)).thenReturn(List.of());
        assertTrue(service.getImagesByOfferId(1L).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.getImagesByOfferId(2L));
    }

    @Test void findsImageById() {
        OfferImage image = mock(OfferImage.class);
        when(images.findById(7L)).thenReturn(Optional.of(image));
        assertSame(image, service.getImageById(7L));
        assertThrows(IllegalArgumentException.class, () -> service.getImageById(8L));
    }
}
