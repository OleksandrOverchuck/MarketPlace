package pl.jollycart.offer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import pl.jollycart.category.CategoryRepository;
import pl.jollycart.user.UserRepository;

class OfferServicePaginationTest {

    @Test
    @SuppressWarnings("unchecked")
    void passesLimitedSortedPageRequestToDatabase() {
        OfferRepository repository = mock(OfferRepository.class);
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<Offer>(List.of(), PageRequest.of(2, 20), 45));
        OfferService service = new OfferService(
                repository, mock(UserRepository.class), mock(CategoryRepository.class));

        var result = service.searchOffers(null, null, null, null, null, null, 2, 20);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findAll(any(Specification.class), pageable.capture());
        assertEquals(PageRequest.of(2, 20, Sort.by(Sort.Direction.DESC, "createdAt", "id")),
                pageable.getValue());
        assertEquals(45, result.totalItems());
    }
}
