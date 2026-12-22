package pl.jollycart.job;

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
import org.junit.jupiter.api.BeforeEach;
import org.springframework.web.multipart.MultipartFile;
import pl.jollycart.file.CvFileService;
import pl.jollycart.file.StoredFile;
import pl.jollycart.offer.Offer;
import pl.jollycart.offer.OfferRepository;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class JobApplicationReadAndCvTest {
    private final JobApplicationRepository applications = mock(JobApplicationRepository.class);
    private final OfferRepository offers = mock(OfferRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CvFileService cv = mock(CvFileService.class);
    private final JobApplicationService service = new JobApplicationService(applications, offers, users, cv);
    private final MultipartFile file = mock(MultipartFile.class);
    private final User user = user(5L);

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setEmail("u" + id + "@x.pl");
        return user;
    }

    private JobApplication application(User applicant) {
        Offer offer = new Offer();
        offer.setId(1L);
        offer.setUser(user);
        JobApplication application = new JobApplication();
        application.setId(3L);
        application.setOffer(offer);
        application.setUser(applicant);
        return application;
    }

    @BeforeEach void signedIn() {
        when(users.findByEmail("u5@x.pl")).thenReturn(Optional.of(user));
    }

    @Test void listsOwnAndOfferApplications() {
        JobApplication application = application(user);
        when(applications.findByUserIdOrderByCreatedAtDesc(5L)).thenReturn(List.of(application));
        when(applications.findByOfferIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(application));
        when(offers.findById(1L)).thenReturn(Optional.of(application.getOffer()));
        assertEquals(3L, service.getMyApplications("u5@x.pl").get(0).id());
        assertEquals(1, service.getApplicationsForOffer(1L, "u5@x.pl").size());
    }

    @Test void refusesApplicationsOfForeignOffer() {
        Offer offer = new Offer();
        offer.setUser(user(9L));
        when(offers.findById(1L)).thenReturn(Optional.of(offer));
        assertThrows(IllegalArgumentException.class, () -> service.getApplicationsForOffer(1L, "u5@x.pl"));
        verifyNoInteractions(applications);
    }

    @Test void attachesCvToOwnApplication() {
        JobApplication application = application(user);
        StoredFile stored = mock(StoredFile.class);
        when(applications.findById(3L)).thenReturn(Optional.of(application));
        when(cv.storeCv(file)).thenReturn(stored);
        service.uploadCv(3L, "u5@x.pl", file);
        assertSame(stored, application.getCvFile());
        verify(applications).save(application);
    }

    @Test void refusesForeignApplicationAndSecondCv() {
        when(applications.findById(3L)).thenReturn(Optional.of(application(user(9L))));
        assertThrows(IllegalArgumentException.class, () -> service.uploadCv(3L, "u5@x.pl", file));
        JobApplication withCv = application(user);
        withCv.setCvFile(mock(StoredFile.class));
        when(applications.findById(4L)).thenReturn(Optional.of(withCv));
        assertThrows(IllegalArgumentException.class, () -> service.uploadCv(4L, "u5@x.pl", file));
        verifyNoInteractions(cv);
    }
}
