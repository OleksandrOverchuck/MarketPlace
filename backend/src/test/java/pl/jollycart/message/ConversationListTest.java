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
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

class ConversationListTest {
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final ConversationParticipantRepository participants = mock(ConversationParticipantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ConversationService service = new ConversationService(conversations, participants, users);

    @Test void listsOwnConversations() {
        User user = new User();
        user.setId(5L);
        when(users.findByEmail("u@x.pl")).thenReturn(Optional.of(user));
        Conversation conversation = new Conversation();
        ConversationParticipant participant = new ConversationParticipant();
        participant.setConversation(conversation);
        when(participants.findByUserId(5L)).thenReturn(List.of(participant));
        assertEquals(List.of(conversation), service.getUserConversations("u@x.pl"));
    }
}
