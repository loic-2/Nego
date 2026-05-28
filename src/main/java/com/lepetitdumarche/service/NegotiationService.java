package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.AuditLog;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.Negotiation;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.exception.ArticleNotFoundException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.repository.AuditLogRepository;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.NegotiationRepository;
import com.lepetitdumarche.repository.VendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.ThreadLocalRandom;

/**
 * NegotiationService — Orchestrateur transactionnel du flux de négociation (Story 1.2).
 *
 * Responsabilités:
 * 1. Créer l'enregistrement Conversation (FR-9 — Universal Interaction History)
 * 2. Appeler PricingService (déterministe + circuit-breaker)
 * 3. Persister Negotiation (décision de prix + marginStatus)
 * 4. Persister AuditLog (JAMAIS de prix en clair — NFR-14)
 *
 * ARCH-1: Ce service ne génère, ne valide, ne modifie JAMAIS un prix.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NegotiationService {

    private final PricingService pricingService;
    private final VendorRepository vendorRepository;
    private final ConversationRepository conversationRepository;
    private final NegotiationRepository negotiationRepository;
    private final AuditLogRepository auditLogRepository;

    /**
     * Résultat de la négociation incluant la Negotiation persistée et le PricingResult.
     */
    public record NegotiationOutcome(Negotiation negotiation, PricingResult pricingResult) {}

    /**
     * Exécute le flux de négociation complet de manière transactionnelle.
     *
     * @param clientId    ID client (= numéro de téléphone normalisé)
     * @param vendorId    ID du vendeur
     * @param phoneNumber Numéro de téléphone complet
     * @param message     Message original du client
     * @param messageType text | voice
     * @param language    Langue détectée (Camfranglais | Pidgin | Français)
     * @param articleId   Article demandé (extrait du message — peut être null → ArticleNotFoundException)
     * @param quantity    Quantité demandée (>= 1)
     * @return NegotiationOutcome avec Negotiation persistée + PricingResult
     * @throws ArticleNotFoundException     si article introuvable
     * @throws PriceCircuitBreakerException si prix < marge minimale
     */
    @Transactional
    public NegotiationOutcome processNegotiation(String clientId, String vendorId,
                                                  String phoneNumber, String message,
                                                  String messageType, String language,
                                                  String articleId, int quantity) {
        String requestId = MDC.get("requestId");

        // 1. Charger le Vendor (entité JPA requise pour les relations)
        Vendor vendor = vendorRepository.findById(vendorId)
                .orElseThrow(() -> {
                    log.warn("Vendor not found: vendorId={}, requestId={}", vendorId, requestId);
                    return new VendorNotFoundException(vendorId);
                });

        // 2. Créer et persister la Conversation (FR-9 — loggue AVANT le pricing)
        Conversation conversation = new Conversation();
        conversation.setClientId(clientId);
        conversation.setVendor(vendor);
        conversation.setPhoneNumber(phoneNumber);
        conversation.setMessageText(message);
        conversation.setMessageType(messageType);
        conversation.setLanguageDetected(language);
        conversation.setIntentDetected("negotiation");
        conversation.setArticleMentioned(articleId);
        conversation.setQuantityRequested(quantity);
        Conversation savedConversation = conversationRepository.save(conversation);

        // 3. Calculer le prix (peut lever ArticleNotFoundException ou PriceCircuitBreakerException)
        // sessionId basé sur conversation pour snapshot H5
        String sessionId = "conv-" + savedConversation.getId();
        PricingResult pricingResult = pricingService.calculatePrice(vendorId, articleId, quantity, sessionId);

        // 4. Variable delay (45-120s) — calculé ici, appliqué par n8n
        int variableDelaySeconds = ThreadLocalRandom.current().nextInt(45, 121);

        // 5. Persister Negotiation (APPROVED)
        Negotiation negotiation = new Negotiation();
        negotiation.setConversation(savedConversation);
        negotiation.setVendor(vendor);
        negotiation.setClientId(clientId);
        negotiation.setArticleId(articleId);
        negotiation.setQuantityRequested(quantity);
        negotiation.setBasePrice(pricingResult.basePrice());
        negotiation.setSuggestedPrice(pricingResult.suggestedPrice());
        negotiation.setMinAllowedPrice(pricingResult.minAllowedPrice());
        negotiation.setMaxDiscount(pricingResult.maxDiscount());
        negotiation.setPricingDecision("APPROVED");
        negotiation.setMarginStatus(PricingResult.WITHIN_RANGE);
        negotiation.setVariableDelaySeconds(variableDelaySeconds);
        // llmResponse null — Story 2.5 (LLM pas encore implémenté)
        // warmthLevel null — Story 2.5
        Negotiation savedNegotiation = negotiationRepository.save(negotiation);

        // 6. Audit log — JAMAIS de prix en clair (NFR-14)
        persistAuditLog("price_decision", "negotiation", savedNegotiation.getId(),
                vendorId, clientId, "APPROVED", PricingResult.WITHIN_RANGE, null, requestId);

        log.info("Negotiation completed: negotiationId={}, decision=APPROVED, vendorId={}, requestId={}",
                savedNegotiation.getId(), vendorId, requestId);

        return new NegotiationOutcome(savedNegotiation, pricingResult);
    }

    /**
     * Persiste un AuditLog de rejet (circuit-breaker).
     * Appelé depuis le contrôleur sur PriceCircuitBreakerException.
     */
    @Transactional
    public void persistRejectionAudit(String vendorId, String clientId,
                                       String articleId, String requestId) {
        persistAuditLog("price_decision", "negotiation", null,
                vendorId, clientId, "REJECTED", PricingResult.BELOW_MIN,
                "PRICING_CIRCUIT_BREAKER", requestId);
        log.info("Rejection audit logged: vendorId={}, articleId={}, requestId={}",
                vendorId, articleId, requestId);
    }

    private void persistAuditLog(String actionType, String entityType, Long entityId,
                                  String vendorId, String clientId, String decision,
                                  String marginStatus, String errorCode, String requestId) {
        AuditLog audit = new AuditLog();
        audit.setActionType(actionType);
        audit.setEntityType(entityType);
        audit.setEntityId(entityId);
        audit.setVendorId(vendorId);
        audit.setClientId(clientId);
        audit.setDecision(decision);
        audit.setMarginStatus(marginStatus);
        audit.setErrorCode(errorCode);
        audit.setRequestId(requestId);
        // JAMAIS: audit.setBasePrice(...) ou tout champ de prix (NFR-14)
        auditLogRepository.save(audit);
    }
}
