package pl.jollycart.message;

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
import org.springframework.core.io.Resource;
import pl.jollycart.file.ChatAttachmentValidator;
import pl.jollycart.file.FileService;
import pl.jollycart.file.StoredFile;
import pl.jollycart.file.StoredFileRepository;
import pl.jollycart.notification.NotificationService;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class MessageDownloadTest {
    private final MessageRepository messages = mock(MessageRepository.class);
    private final ConversationParticipantRepository participants = mock(ConversationParticipantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final FileService files = mock(FileService.class);
    private final MessageService service = new MessageService(messages, mock(ConversationRepository.class),
            participants, users, mock(NotificationService.class), files,
            mock(StoredFileRepository.class), mock(ChatAttachmentValidator.class));
    private final Message message = mock(Message.class);

    @BeforeEach void signedIn() {
        User user = new User();
        user.setId(5L);
        when(users.findByEmail("u@x.pl")).thenReturn(Optional.of(user));
        when(messages.findById(44L)).thenReturn(Optional.of(message));
    }

    private void inConversation(long id) {
        Conversation conversation = mock(Conversation.class);
        when(conversation.getId()).thenReturn(id);
        when(message.getConversation()).thenReturn(conversation);
    }

    @Test void participantDownloadsAttachment() {
        when(participants.existsByConversationIdAndUserId(12L, 5L)).thenReturn(true);
        inConversation(12L);
        StoredFile stored = mock(StoredFile.class);
        when(stored.getStoredFileName()).thenReturn("s.pdf");
        when(message.getAttachment()).thenReturn(stored);
        Resource resource = mock(Resource.class);
        when(files.loadFile("s.pdf")).thenReturn(resource);
        assertSame(resource, service.getAttachment(12L, 44L, "u@x.pl").resource());
    }

    @Test void refusesNonParticipant() {
        assertThrows(IllegalArgumentException.class, () -> service.getAttachment(12L, 44L, "u@x.pl"));
        verifyNoInteractions(messages, files);
    }

    @Test void refusesMessageFromAnotherConversation() {
        when(participants.existsByConversationIdAndUserId(12L, 5L)).thenReturn(true);
        inConversation(99L);
        assertThrows(IllegalArgumentException.class, () -> service.getAttachment(12L, 44L, "u@x.pl"));
        verifyNoInteractions(files);
    }
}
