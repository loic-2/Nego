package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.Negotiation;
import com.lepetitdumarche.domain.VendorMessage;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.NegotiationRepository;
import com.lepetitdumarche.repository.VendorMessageRepository;
import com.lepetitdumarche.util.MaskingUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * InteractionHistoryService — Agrégation et formatage de l'historique d'interaction (FR-9, Story 2.6).
 *
 * Fusionne TROIS sources en un historique chronologique formaté pour le LLM :
 * 1. conversations    — messages clients (un record = un message)
 * 2. negotiations     — réponses du bot
 * 3. vendor_messages  — messages vendeur
 *
 * Logique : À partir du conversationId d'un message reçu, on retrouve le client+vendeur
 * et on agrège TOUS les messages de ce couple.
 *
 * NFR-14 : Le contenu des messages vendeur est MASQUÉ pour le LLM.
 *
 * @see LlmGenerateRequest.MessageEntry pour le format de sortie
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InteractionHistoryService {

    private static final String VENDOR_MESSAGE_MASK = "[Message vendeur masqué — confidentiel]";
    private static final int DEFAULT_MAX_MESSAGES = 50;
    private static final int MAX_MESSAGES_CAP = 100;
    private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_DATE_TIME;

    private final ConversationRepository conversationRepository;
    private final NegotiationRepository negotiationRepository;
    private final VendorMessageRepository vendorMessageRepository;

    /**
     * Récupère et fusionne l'historique complet pour un client+vendeur.
     *
     * À partir du conversationId, on retrouve clientId/vendorId, puis on agrège
     * TOUS les messages (Conversations + Negotiations + VendorMessages) pour ce couple.
     *
     * @param conversationId        ID du message de référence
     * @param maxMessages           Nombre max de messages à retourner (1-100)
     * @param includeVendorMessages Inclure les messages vendeur
     * @return Liste ordonnée de MessageEntry formatés pour LLM (plus récents en dernier)
     * @throws ConversationNotFoundException si conversationId invalide
     */
    @Transactional(readOnly = true)
    public List<LlmGenerateRequest.MessageEntry> getHistory(
            Long conversationId,
            int maxMessages,
            boolean includeVendorMessages) {

        int effectiveMax = clampMaxMessages(maxMessages);

        // 1. Charger le message de référence
        Conversation reference = conversationRepository.findById(conversationId)
                .orElseThrow(() -> {
                    log.warn("CONVERSATION_NOT_FOUND: conversationId={}", conversationId);
                    return new ConversationNotFoundException(conversationId);
                });

        // P6: Null-check vendor reference
        if (reference.getVendor() == null) {
            log.error("CONVERSATION_MISSING_VENDOR: conversationId={}", conversationId);
            throw new IllegalStateException("Conversation " + conversationId + " has no vendor reference");
        }

        String clientId = reference.getClientId();
        String vendorId = reference.getVendor().getId();

        // 2. Récupérer tous les messages clients de ce couple
        List<Conversation> clientMessages = conversationRepository
                .findByClientIdAndVendorIdOrderByCreatedAtDesc(clientId, vendorId);
        Collections.reverse(clientMessages); // ordre chronologique

        // P8: Batch-load negotiations and vendor messages to avoid N+1 queries
        List<Long> conversationIds = clientMessages.stream()
                .map(Conversation::getId).toList();

        java.util.Map<Long, List<Negotiation>> negotiationsByConvId = new java.util.HashMap<>();
        if (!conversationIds.isEmpty()) {
            List<Negotiation> allNegotiations = negotiationRepository
                    .findByConversationIdInOrderByCreatedAtAsc(conversationIds);
            for (Negotiation n : allNegotiations) {
                negotiationsByConvId
                        .computeIfAbsent(n.getConversation().getId(), k -> new ArrayList<>())
                        .add(n);
            }
        }

        java.util.Map<Long, List<VendorMessage>> vendorMsgsByConvId = new java.util.HashMap<>();
        if (includeVendorMessages && !conversationIds.isEmpty()) {
            List<VendorMessage> allVendorMsgs = vendorMessageRepository
                    .findByConversationIdInOrderByCreatedAtAsc(conversationIds);
            for (VendorMessage vm : allVendorMsgs) {
                vendorMsgsByConvId
                        .computeIfAbsent(vm.getConversation().getId(), k -> new ArrayList<>())
                        .add(vm);
            }
        }

        // 3. Construire la liste fusionnée
        List<HistoryEntry> allEntries = new ArrayList<>();

        for (Conversation c : clientMessages) {
            // 3a. Messages clients
            if (c.getMessageText() != null && !c.getMessageText().isBlank()) {
                allEntries.add(new HistoryEntry("client", c.getMessageText(),
                        c.getCreatedAt(), c.getId()));
            }

            // 3b. Réponses bot liées à ce message (batch-loaded)
            List<Negotiation> negotiations = negotiationsByConvId.getOrDefault(
                    c.getId(), Collections.emptyList());
            for (Negotiation n : negotiations) {
                String content = n.getLlmResponse();
                if (content == null || content.isBlank()) {
                    content = "[Réponse technique]";
                }
                allEntries.add(new HistoryEntry("bot", content, n.getCreatedAt(),
                        n.getId() + 1_000_000L));
            }

            // 3c. Messages vendeur — masqués (NFR-14) (batch-loaded)
            if (includeVendorMessages) {
                List<VendorMessage> vendorMessages = vendorMsgsByConvId.getOrDefault(
                        c.getId(), Collections.emptyList());
                for (VendorMessage vm : vendorMessages) {
                    allEntries.add(new HistoryEntry("vendor", VENDOR_MESSAGE_MASK,
                            vm.getCreatedAt(), vm.getId() + 2_000_000L));
                }
            }
        }

        // 4. Trier par timestamp ASC
        Collections.sort(allEntries);

        // 5. Limiter au max (garder les plus récents)
        if (allEntries.size() > effectiveMax) {
            allEntries = allEntries.subList(allEntries.size() - effectiveMax, allEntries.size());
        }

        // 6. Convertir en MessageEntry
        List<LlmGenerateRequest.MessageEntry> result = new ArrayList<>();
        for (HistoryEntry entry : allEntries) {
            result.add(new LlmGenerateRequest.MessageEntry(
                    entry.role(),
                    entry.content(),
                    entry.timestamp().format(ISO_FORMATTER)
            ));
        }

        log.info("HISTORY_BUILT: refConvId={}, clientId={}, total={}, returned={}, vendorIncl={}",
                conversationId, MaskingUtil.maskClientId(clientId),
                allEntries.size(), result.size(), includeVendorMessages);

        return result;
    }

    /**
     * Vérifie qu'une conversation existe.
     */
    public boolean conversationExists(Long conversationId) {
        return conversationRepository.existsById(conversationId);
    }

    /**
     * P7: Récupère l'historique AVEC métadonnées en un seul appel transactionnel.
     * Évite les 4 appels DB séparés du contrôleur.
     */
    @Transactional(readOnly = true)
    public HistoryResult getHistoryWithMeta(
            Long conversationId, int maxMessages, boolean includeVendorMessages) {

        List<LlmGenerateRequest.MessageEntry> history = getHistory(
                conversationId, maxMessages, includeVendorMessages);

        // Récupérer clientId/vendorId depuis la référence (déjà chargée dans getHistory)
        Conversation reference = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ConversationNotFoundException(conversationId));
        if (reference.getVendor() == null) {
            throw new IllegalStateException("Conversation " + conversationId + " has no vendor reference");
        }

        long totalMessages = getTotalMessageCount(conversationId);

        return new HistoryResult(
                history,
                totalMessages,
                reference.getClientId(),
                reference.getVendor().getId()
        );
    }

    /**
     * Résultat combiné pour le contrôleur (P7).
     */
    public record HistoryResult(
            List<LlmGenerateRequest.MessageEntry> history,
            long totalMessages,
            String clientId,
            String vendorId
    ) {}

    /**
     * Retourne le nombre total de messages dans l'historique.
     */
    @Transactional(readOnly = true)
    public long getTotalMessageCount(Long conversationId) {
        Conversation reference = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ConversationNotFoundException(conversationId));

        String clientId = reference.getClientId();
        String vendorId = reference.getVendor().getId();
        List<Conversation> clientMessages = conversationRepository
                .findByClientIdAndVendorIdOrderByCreatedAtDesc(clientId, vendorId);

        return clientMessages.size();
    }

    private int clampMaxMessages(int maxMessages) {
        if (maxMessages < 1) return DEFAULT_MAX_MESSAGES;
        return Math.min(maxMessages, MAX_MESSAGES_CAP);
    }

    /**
     * Récupère le clientId à partir d'un conversationId (pour le contrôleur).
     */
    @Transactional(readOnly = true)
    public String getClientIdForConversation(Long conversationId) {
        Conversation c = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ConversationNotFoundException(conversationId));
        return c.getClientId();
    }

    /**
     * Récupère le vendorId à partir d'un conversationId (pour le contrôleur).
     */
    @Transactional(readOnly = true)
    public String getVendorIdForConversation(Long conversationId) {
        Conversation c = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ConversationNotFoundException(conversationId));
        return c.getVendor().getId();
    }

    /**
     * Entrée interne pour le tri chronologique.
     */
    private record HistoryEntry(
            String role,
            String content,
            java.time.LocalDateTime timestamp,
            long messageId
    ) implements Comparable<HistoryEntry> {
        @Override
        public int compareTo(HistoryEntry other) {
            int cmp = this.timestamp.compareTo(other.timestamp);
            if (cmp == 0) {
                return Long.compare(this.messageId, other.messageId);
            }
            return cmp;
        }
    }
}
