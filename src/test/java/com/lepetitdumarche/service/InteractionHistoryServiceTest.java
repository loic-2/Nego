package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.Negotiation;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorMessage;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.NegotiationRepository;
import com.lepetitdumarche.repository.VendorMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("InteractionHistoryService")
class InteractionHistoryServiceTest {

    @Mock private ConversationRepository conversationRepository;
    @Mock private NegotiationRepository negotiationRepository;
    @Mock private VendorMessageRepository vendorMessageRepository;

    private InteractionHistoryService service;
    private Vendor vendor;
    private Conversation conversation;
    private Negotiation negotiation;

    @BeforeEach
    void setUp() {
        service = new InteractionHistoryService(
                conversationRepository, negotiationRepository, vendorMessageRepository);

        vendor = new Vendor();
        vendor.setId("vendor_001");

        conversation = new Conversation();
        conversation.setId(1L);
        conversation.setClientId("+237670123456@s.whatsapp.net");
        conversation.setVendor(vendor);
        conversation.setMessageText("Combien pour 50 tomates ?");
        conversation.setCreatedAt(LocalDateTime.of(2026, 5, 25, 10, 30));

        negotiation = new Negotiation();
        negotiation.setId(1L);
        negotiation.setConversation(conversation);
        negotiation.setVendor(vendor);
        negotiation.setClientId("+237670123456@s.whatsapp.net");
        negotiation.setLlmResponse("Yo ! 50 tomates à 3500 FCFA.");
        negotiation.setCreatedAt(LocalDateTime.of(2026, 5, 25, 10, 31));
    }

    private void mockConversationLookup() {
        when(conversationRepository.findById(1L)).thenReturn(Optional.of(conversation));
        when(conversationRepository.findByClientIdAndVendorIdOrderByCreatedAtDesc(
                "+237670123456@s.whatsapp.net", "vendor_001"))
                .thenReturn(List.of(conversation));
    }

    @Test
    @DisplayName("Should aggregate history from 3 sources")
    void shouldAggregateHistoryFromThreeSources() {
        mockConversationLookup();
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(List.of(negotiation));

        VendorMessage vm = new VendorMessage();
        vm.setId(1L);
        vm.setConversation(conversation);
        vm.setVendor(vendor);
        vm.setClientId("+237670123456@s.whatsapp.net");
        vm.setCreatedAt(LocalDateTime.of(2026, 5, 25, 10, 32));

        when(vendorMessageRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(List.of(vm));

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(1L, 50, true);

        assertThat(history).hasSize(3);
        assertThat(history.get(0).role()).isEqualTo("client");
        assertThat(history.get(1).role()).isEqualTo("bot");
        assertThat(history.get(2).role()).isEqualTo("vendor");
    }

    @Test
    @DisplayName("Should mask vendor message content")
    void shouldMaskVendorMessageContent() {
        mockConversationLookup();
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(Collections.emptyList());

        VendorMessage vm = new VendorMessage();
        vm.setId(1L);
        vm.setConversation(conversation);
        vm.setVendor(vendor);
        vm.setClientId("+237670123456@s.whatsapp.net");
        vm.setMessageText("4000 FCFA et je te livre ce soir");
        vm.setCreatedAt(LocalDateTime.of(2026, 5, 25, 10, 32));

        when(vendorMessageRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(List.of(vm));

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(1L, 50, true);

        assertThat(history).hasSize(2);
        LlmGenerateRequest.MessageEntry vendorMsg = history.get(1);
        assertThat(vendorMsg.role()).isEqualTo("vendor");
        assertThat(vendorMsg.content()).isEqualTo("[Message vendeur masqué — confidentiel]");
    }

    @Test
    @DisplayName("Should respect maxMessages limit")
    void shouldRespectMaxMessagesLimit() {
        mockConversationLookup();
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(List.of(negotiation, negotiation));
        when(vendorMessageRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(Collections.emptyList());

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(1L, 1, true);

        assertThat(history).hasSize(1);
    }

    @Test
    @DisplayName("Should exclude vendor messages when flagged false")
    void shouldExcludeVendorMessagesWhenFlagged() {
        mockConversationLookup();
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(Collections.emptyList());

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(1L, 50, false);

        assertThat(history.stream().noneMatch(e -> "vendor".equals(e.role()))).isTrue();
        verify(vendorMessageRepository, never()).findByConversationIdInOrderByCreatedAtAsc(anyList());
    }

    @Test
    @DisplayName("Should throw ConversationNotFoundException for invalid ID")
    void shouldThrowConversationNotFoundException() {
        when(conversationRepository.findById(99999L)).thenReturn(Optional.empty());

        assertThrows(ConversationNotFoundException.class, () ->
                service.getHistory(99999L, 50, true));
    }

    @Test
    @DisplayName("Should clamp maxMessages when > 100")
    void shouldClampMaxMessagesWhenExceedsCap() {
        mockConversationLookup();
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(Collections.emptyList());
        when(vendorMessageRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(1L)))
                .thenReturn(Collections.emptyList());

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(1L, 200, true);

        assertThat(history).hasSize(1);
    }

    @Test
    @DisplayName("Should return empty list for empty conversation")
    void shouldReturnEmptyListForEmptyConversation() {
        Conversation emptyConv = new Conversation();
        emptyConv.setId(2L);
        emptyConv.setClientId("+237670123456@s.whatsapp.net");
        emptyConv.setVendor(vendor);
        emptyConv.setMessageText("");
        emptyConv.setCreatedAt(LocalDateTime.now());

        when(conversationRepository.findById(2L)).thenReturn(Optional.of(emptyConv));
        when(conversationRepository.findByClientIdAndVendorIdOrderByCreatedAtDesc(
                "+237670123456@s.whatsapp.net", "vendor_001"))
                .thenReturn(List.of(emptyConv));
        when(negotiationRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(2L)))
                .thenReturn(Collections.emptyList());
        when(vendorMessageRepository.findByConversationIdInOrderByCreatedAtAsc(List.of(2L)))
                .thenReturn(Collections.emptyList());

        List<LlmGenerateRequest.MessageEntry> history = service.getHistory(2L, 50, true);

        assertThat(history).isEmpty();
    }
}
