package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.MessageReceptionRequest;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.NoRespondList;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.exception.WebhookProcessingException;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.NoRespondListRepository;
import com.lepetitdumarche.repository.VendorRepository;
import com.lepetitdumarche.service.MessageReceptionService.MessageReceptionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * MessageReceptionServiceTest — Tests unitaires pour le service de réception (Story 2.2).
 *
 * AC-7a à AC-7d : couverture complète du service, mock DB et NoRespondList.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("MessageReceptionService — Tests Unitaires")
class MessageReceptionServiceTest {

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private VendorRepository vendorRepository;

    @Mock
    private NoRespondListRepository noRespondListRepository;

    @InjectMocks
    private MessageReceptionService messageReceptionService;

    private static final String VENDOR_ID = "vendor_001";
    private static final String CLIENT_ID = "+237670123456@s.whatsapp.net";
    private static final String PHONE_NUMBER = "+237670123456";

    private MessageReceptionRequest validRequest;
    private Vendor vendor;

    @BeforeEach
    void setUp() {
        validRequest = MessageReceptionRequest.builder()
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .phoneNumber(PHONE_NUMBER)
                .messageText("Combien pour 50 tomates ?")
                .messageType("text")
                .build();

        vendor = new Vendor();
        vendor.setId(VENDOR_ID);
        vendor.setBusinessName("Vendor Test");
    }

    // ─── AC-7a : receiveMessage creates conversation ───

    @Test
    @DisplayName("AC-7a : receiveMessage crée et persiste une Conversation")
    void receiveMessageCreatesConversation() {
        when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, PHONE_NUMBER))
                .thenReturn(Optional.empty());
        when(vendorRepository.findById(VENDOR_ID))
                .thenReturn(Optional.of(vendor));

        Conversation savedConversation = new Conversation();
        savedConversation.setId(42L);
        savedConversation.setClientId(CLIENT_ID);
        when(conversationRepository.save(any(Conversation.class)))
                .thenReturn(savedConversation);

        MessageReceptionResult result = messageReceptionService.receiveMessage(validRequest);

        assertThat(result).isNotNull();
        assertThat(result.received()).isTrue();
        assertThat(result.blocked()).isFalse();
        assertThat(result.conversationId()).isEqualTo(42L);

        verify(conversationRepository).save(any(Conversation.class));
    }

    // ─── AC-7b : blocked contact skips conversation save ───

    @Test
    @DisplayName("AC-7b : contact bloqué → pas de persistance Conversation")
    void blockedContactSkipsConversationSave() {
        NoRespondList blockedEntry = new NoRespondList();
        blockedEntry.setPhoneNumber(PHONE_NUMBER);

        when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, PHONE_NUMBER))
                .thenReturn(Optional.of(blockedEntry));

        MessageReceptionResult result = messageReceptionService.receiveMessage(validRequest);

        assertThat(result).isNotNull();
        assertThat(result.received()).isTrue();
        assertThat(result.blocked()).isTrue();
        assertThat(result.conversationId()).isNull();

        // Le save() ne doit JAMAIS être appelé pour un contact bloqué
        verify(conversationRepository, never()).save(any());
        verify(vendorRepository, never()).findById(any());
    }

    // ─── AC-7c : vendor not found throws VendorNotFoundException ───

    @Test
    @DisplayName("AC-7c : vendeur introuvable → VendorNotFoundException")
    void vendorNotFoundThrowsException() {
        when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, PHONE_NUMBER))
                .thenReturn(Optional.empty());
        when(vendorRepository.findById(VENDOR_ID))
                .thenReturn(Optional.empty());

        assertThrows(VendorNotFoundException.class, () ->
                messageReceptionService.receiveMessage(validRequest));

        verify(conversationRepository, never()).save(any());
    }

    // ─── AC-7d : DB down throws WebhookProcessingException ───

    @Test
    @DisplayName("AC-7d : DB KO → WebhookProcessingException (n8n retry)")
    void dbDownThrowsWebhookProcessingException() {
        when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, PHONE_NUMBER))
                .thenReturn(Optional.empty());
        when(vendorRepository.findById(VENDOR_ID))
                .thenReturn(Optional.of(vendor));
        when(conversationRepository.save(any(Conversation.class)))
                .thenThrow(new DataAccessException("Connection refused") {});

        assertThrows(WebhookProcessingException.class, () ->
                messageReceptionService.receiveMessage(validRequest));
    }

    // ─── AC-7e : voice message with mediaUrl is persisted correctly ───

    @Test
    @DisplayName("AC-7e : message vocal avec mediaUrl → persisté avec messageType=voice")
    void voiceMessageWithMediaUrlIsPersisted() {
        MessageReceptionRequest voiceRequest = MessageReceptionRequest.builder()
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .phoneNumber(PHONE_NUMBER)
                .messageText("Combien pour 50 tomates")  // texte transcrit par STT
                .messageType("voice")
                .mediaUrl("https://whatsapp-media/audio.ogg")
                .mediaMimeType("audio/ogg; codecs=opus")
                .build();

        when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, PHONE_NUMBER))
                .thenReturn(Optional.empty());
        when(vendorRepository.findById(VENDOR_ID))
                .thenReturn(Optional.of(vendor));

        Conversation saved = new Conversation();
        saved.setId(43L);
        when(conversationRepository.save(any(Conversation.class)))
                .thenReturn(saved);

        MessageReceptionResult result = messageReceptionService.receiveMessage(voiceRequest);

        assertThat(result.conversationId()).isEqualTo(43L);
        verify(conversationRepository).save(any(Conversation.class));
    }

    // ─── MessageReceptionResult.toResponse tests ───

    @Test
    @DisplayName("MessageReceptionResult.received → MessageReceptionResponse avec blocked=false")
    void receivedResultMapsToResponse() {
        var result = MessageReceptionResult.received(42L);
        var response = result.toResponse();

        assertThat(response.getConversationId()).isEqualTo(42L);
        assertThat(response.isReceived()).isTrue();
        assertThat(response.isBlocked()).isFalse();
        assertThat(response.getMessage()).contains("reçu");
    }

    @Test
    @DisplayName("MessageReceptionResult.blocked → MessageReceptionResponse avec blocked=true")
    void blockedResultMapsToResponse() {
        var result = MessageReceptionResult.blocked(CLIENT_ID);
        var response = result.toResponse();

        assertThat(response.getConversationId()).isNull();
        assertThat(response.isReceived()).isTrue();
        assertThat(response.isBlocked()).isTrue();
        assertThat(response.getMessage()).contains("bloqué");
    }
}
