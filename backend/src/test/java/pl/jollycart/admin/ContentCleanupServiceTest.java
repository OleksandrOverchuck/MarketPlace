package pl.jollycart.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import pl.jollycart.file.FileService;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

/** Checks order of JPQL statements and file removal; JPQL itself is not executed. */
class ContentCleanupServiceTest {
    private final FileService files = mock(FileService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final EntityManager em = mock(EntityManager.class);
    private final ContentCleanupService service = new ContentCleanupService(files, users);
    private final List<String> deletes = new ArrayList<>();

    @BeforeEach void setUp() {
        ReflectionTestUtils.setField(service, "em", em);
        when(em.createQuery(anyString())).thenAnswer(invocation -> {
            deletes.add(invocation.getArgument(0));
            return mock(Query.class, RETURNS_SELF);
        });
        when(em.createQuery(anyString(), eq(Long.class))).thenAnswer(invocation -> {
            String jpql = invocation.getArgument(0);
            List<Long> result = jpql.contains("from Offer o") ? List.of(10L)
                    : jpql.contains("ConversationParticipant") ? List.of(20L)
                    : jpql.contains("m.attachment.id") ? List.of(30L) : List.of(40L);
            return query(result);
        });
        when(em.createQuery(anyString(), eq(String.class))).thenAnswer(invocation -> {
            String jpql = invocation.getArgument(0);
            return query(jpql.contains("OfferImage") ? List.of("image.png") : List.of("stored.pdf"));
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> TypedQuery<T> query(List<T> result) {
        TypedQuery<T> query = mock(TypedQuery.class, RETURNS_SELF);
        doReturn(result).when(query).getResultList();
        return query;
    }

    private int position(String prefix) {
        for (int i = 0; i < deletes.size(); i++) {
            if (deletes.get(i).startsWith(prefix)) return i;
        }
        return fail("No statement: " + prefix);
    }

    @Test void deletesOfferDependenciesBeforeOffer() {
        service.deleteOffer(10L);
        int offer = position("delete from Offer o");
        assertTrue(position("delete from OfferImage") < offer);
        assertTrue(position("delete from JobApplication") < offer);
        verify(files).deleteFile("image.png");
        verify(files).deleteFile("stored.pdf");
    }

    @Test void removesFilesOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.deleteOffer(10L);
            verifyNoInteractions(files);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(files).deleteFile("image.png");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test void deletesAllUserDataAndAvatar() {
        User user = mock(User.class);
        when(user.getAvatarUrl()).thenReturn("/api/users/avatar/face.png");
        when(users.findById(5L)).thenReturn(Optional.of(user));
        service.deleteUser(5L);
        int account = position("delete from User u");
        for (String entity : List.of("Notification", "Message", "ConversationParticipant",
                "Conversation", "JobApplication", "OfferImage", "Offer", "StoredFile")) {
            assertTrue(position("delete from " + entity + " ") < account, entity);
        }
        verify(files).deleteFile("face.png");
        verify(em).clear();
    }

    @Test void rejectsMissingUserWithoutDeletingAnything() {
        when(users.findById(5L)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.deleteUser(5L));
        verifyNoInteractions(em, files);
    }
}
