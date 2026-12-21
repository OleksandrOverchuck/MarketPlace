package pl.jollycart.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import pl.jollycart.file.StoredFile;
import pl.jollycart.message.Conversation;
import pl.jollycart.message.ConversationParticipant;
import pl.jollycart.message.Message;
import pl.jollycart.notification.dto.NotificationResponse;
import pl.jollycart.user.User;
import pl.jollycart.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private NotificationService service;

    private User sender;
    private User recipient;
    private Conversation conversation;
    private Message message;

    @BeforeEach
    void setUp() {
        service = new NotificationService(notificationRepository, userRepository, eventPublisher);

        sender = user(1L, "sender", "sender@example.com");
        recipient = user(2L, "recipient", "recipient@example.com");

        conversation = new Conversation();
        conversation.setId(10L);

        List<ConversationParticipant> participants = new ArrayList<>();
        participants.add(participant(sender));
        participants.add(participant(recipient));
        conversation.setParticipants(participants);

        message = new Message();
        message.setId(100L);
        message.setConversation(conversation);
        message.setSender(sender);
        message.setContent("Cześć!");
    }

    private static User user(Long id, String nickname, String email) {
        User u = new User();
        u.setId(id);
        u.setNickname(nickname);
        u.setEmail(email);
        return u;
    }

    private ConversationParticipant participant(User user) {
        ConversationParticipant p = new ConversationParticipant();
        p.setUser(user);
        p.setConversation(conversation);
        return p;
    }

    private Notification notificationFor(User owner) {
        Notification n = new Notification();
        n.setRecipient(owner);
        n.setSender(sender);
        n.setConversation(conversation);
        n.setMessage(message);
        n.setType(NotificationType.MESSAGE);
        return n;
    }

    @Test
    void shouldCreateNotificationOnlyForRecipientAndPublishEmailEvent() {
        when(notificationRepository
                .existsByRecipientIdAndConversationIdAndCreatedAtAfter(
                        anyLong(), anyLong(), any(LocalDateTime.class)))
                .thenReturn(false);

        service.createMessageNotifications(message);

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(saved.capture());
        assertEquals(recipient, saved.getValue().getRecipient());
        assertEquals(sender, saved.getValue().getSender());
        assertEquals(NotificationType.MESSAGE, saved.getValue().getType());
        assertFalse(saved.getValue().isRead());

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        MessageEmailEvent emailEvent = (MessageEmailEvent) event.getValue();
        assertEquals("recipient@example.com", emailEvent.recipientEmail());
        assertEquals("sender", emailEvent.senderNickname());
        assertEquals(10L, emailEvent.conversationId());
        assertEquals("Cześć!", emailEvent.text());
        assertNull(emailEvent.attachmentName());
    }

    @Test
    void shouldIncludeAttachmentNameInEmailEvent() {
        StoredFile attachment = new StoredFile();
        attachment.setOriginalFileName("faktura.pdf");
        message.setAttachment(attachment);

        when(notificationRepository
                .existsByRecipientIdAndConversationIdAndCreatedAtAfter(
                        anyLong(), anyLong(), any(LocalDateTime.class)))
                .thenReturn(false);

        service.createMessageNotifications(message);

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertEquals("faktura.pdf", ((MessageEmailEvent) event.getValue()).attachmentName());
    }

    @Test
    void shouldSkipEmailWhenRecentNotificationExistsInCooldownWindow() {
        when(notificationRepository
                .existsByRecipientIdAndConversationIdAndCreatedAtAfter(
                        anyLong(), anyLong(), any(LocalDateTime.class)))
                .thenReturn(true);

        service.createMessageNotifications(message);

        verify(notificationRepository).save(any(Notification.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldNotNotifyAuthorOfMessage() {
        conversation.setParticipants(new ArrayList<>(List.of(participant(sender))));

        service.createMessageNotifications(message);

        verify(notificationRepository, never()).save(any(Notification.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void shouldReturnUserNotifications() {
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findByRecipientIdOrderByCreatedAtDesc(2L))
                .thenReturn(List.of(notificationFor(recipient)));

        List<NotificationResponse> result = service.getUserNotifications("recipient@example.com");

        assertEquals(1, result.size());
        assertEquals("Cześć!", result.get(0).content());
        assertEquals("sender", result.get(0).senderNickname());
        assertEquals(10L, result.get(0).conversationId());
        assertEquals(100L, result.get(0).messageId());
    }

    @Test
    void shouldShowAttachmentNameWhenMessageHasNoText() {
        StoredFile attachment = new StoredFile();
        attachment.setOriginalFileName("zdjecie.png");
        message.setContent("");
        message.setAttachment(attachment);

        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findByRecipientIdOrderByCreatedAtDesc(2L))
                .thenReturn(List.of(notificationFor(recipient)));

        List<NotificationResponse> result = service.getUserNotifications("recipient@example.com");

        assertTrue(result.get(0).content().endsWith("zdjecie.png"));
    }

    @Test
    void shouldRejectNotificationsForUnknownUser() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.getUserNotifications("ghost@example.com"));

        assertEquals("Użytkownik nie został znaleziony", ex.getMessage());
    }

    @Test
    void shouldReturnUnreadCount() {
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.countByRecipientIdAndReadFalse(2L)).thenReturn(4L);

        assertEquals(4L, service.getUnreadCount("recipient@example.com"));
    }

    @Test
    void shouldMarkOwnNotificationAsRead() {
        Notification notification = notificationFor(recipient);
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findById(5L)).thenReturn(Optional.of(notification));

        service.markAsRead(5L, "recipient@example.com");

        assertTrue(notification.isRead());
        verify(notificationRepository).save(notification);
    }

    @Test
    void shouldRejectMarkingSomeoneElsesNotification() {
        Notification notification = notificationFor(sender);
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findById(5L)).thenReturn(Optional.of(notification));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.markAsRead(5L, "recipient@example.com"));

        assertEquals("Nie masz dostępu do tego powiadomienia", ex.getMessage());
        assertFalse(notification.isRead());
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void shouldRejectMarkingMissingNotification() {
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findById(5L)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.markAsRead(5L, "recipient@example.com"));

        assertEquals("Powiadomienie nie zostało znalezione", ex.getMessage());
    }

    @Test
    void shouldMarkAllNotificationsAsRead() {
        Notification first = notificationFor(recipient);
        Notification second = notificationFor(recipient);
        when(userRepository.findByEmail("recipient@example.com")).thenReturn(Optional.of(recipient));
        when(notificationRepository.findByRecipientIdOrderByCreatedAtDesc(2L))
                .thenReturn(List.of(first, second));

        service.markAllAsRead("recipient@example.com");

        assertTrue(first.isRead());
        assertTrue(second.isRead());
    }
}
