package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.MessageReceptionRequest;
import com.lepetitdumarche.api.dto.MessageReceptionResponse;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.exception.MuteStateNotFoundException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.exception.WebhookProcessingException;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.NoRespondListRepository;
import com.lepetitdumarche.repository.VendorPhoneNumberRepository;
import com.lepetitdumarche.repository.VendorRepository;
import com.lepetitdumarche.util.MaskingUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.regex.Pattern;

/**
 * MessageReceptionService — Point d'entrée unique pour la réception
 * des messages WhatsApp (FR-1, FR-2, Story 2.2).
 *
 * Responsabilités :
 * 1. Vérifier NoRespondList (FR-21) — bloquer silencieusement les contacts blacklistés
 * 2. Persister le message brut dans conversations (FR-9 Universal Interaction History)
 * 3. Retourner le statut de réception à n8n
 *
 * Architecture :
 * - Appelé par MessageReceptionController (POST /api/v1/messages/receive)
 * - Appelé par n8n après réception webhook WhatsApp et STT éventuel
 * - NoRespondList check AVANT persistance (silence total pour les bloqués)
 *
 * NFR-14 : JAMAIS de contenu de message en clair dans les logs.
 *
 * Chaos hardening :
 * - H23 : DB KO → WebhookProcessingException → HTTP 503 → n8n retry backoff
 * - H26 : NoRespondList lookup DB direct — pas de cache pour MVP
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageReceptionService {

    private final ConversationRepository conversationRepository;
    private final VendorRepository vendorRepository;
    private final NoRespondListRepository noRespondListRepository;
    private final MuteStateService muteStateService;
    private final VendorPhoneNumberRepository vendorPhoneNumberRepository;

    // Pattern FR-10 : "continue +237XXXXXXXXX" — commande secrète de démutage
    private static final Pattern SECRET_CONTINUE_PATTERN =
            Pattern.compile("^continue\\s+\\+237[0-9]{9}$", Pattern.CASE_INSENSITIVE);
    // Pattern FR-10 : "admin" ou "menu" — force l'affichage du menu admin
    private static final Pattern ADMIN_MENU_PATTERN =
            Pattern.compile("^(admin|menu)$", Pattern.CASE_INSENSITIVE);

    /**
     * Résultat de la réception d'un message.
     */
    public record MessageReceptionResult(Long conversationId, String clientId, boolean received, boolean blocked) {

        public static MessageReceptionResult received(Long conversationId) {
            return new MessageReceptionResult(conversationId, null, true, false);
        }

        public static MessageReceptionResult blocked(String clientId) {
            return new MessageReceptionResult(null, clientId, true, true);
        }

        public MessageReceptionResponse toResponse() {
            if (blocked) {
                return MessageReceptionResponse.builder()
                        .conversationId(null)
                        .clientId(clientId)
                        .received(true)
                        .blocked(true)
                        .message("Message reçu d'un contact bloqué — ignoré silencieusement")
                        .build();
            }
            return MessageReceptionResponse.builder()
                    .conversationId(conversationId)
                    .clientId(clientId)
                    .received(true)
                    .blocked(false)
                    .message("Message reçu et enregistré")
                    .build();
        }
    }

    /**
     * Résultat du traitement d'une commande secrète FR-10.
     * Indique si le message a été intercepté comme commande secrète.
     */
    public record SecretCommandResult(boolean handled, String responseMessage, String commandType) {

        public static SecretCommandResult notHandled() {
            return new SecretCommandResult(false, null, null);
        }

        public static SecretCommandResult handled(String responseMessage, String commandType) {
            return new SecretCommandResult(true, responseMessage, commandType);
        }

        public boolean isContinueCommand() {
            return "CONTINUE".equals(commandType);
        }

        public boolean isAdminMenuCommand() {
            return "ADMIN_MENU".equals(commandType);
        }
    }

    /**
     * Reçoit un message WhatsApp brut (texte ou voice note transcrite).
     *
     * Logique :
     * 1. NoRespondList check → si bloqué, retour immédiat (pas de persistance)
     * 2. Charger Vendor → VendorNotFoundException si absent
     * 3. Créer et persister Conversation
     * 4. Retourner ReceptionResult.received(conversationId)
     *
     * @param request le payload de réception depuis n8n
     * @return ReceptionResult indiquant si le message a été reçu ou bloqué
     * @throws VendorNotFoundException      si le vendeur n'existe pas
     * @throws WebhookProcessingException   si la DB est KO
     */
    @Transactional
    public MessageReceptionResult receiveMessage(MessageReceptionRequest request) {
        String maskedClientId = MaskingUtil.maskClientId(request.getClientId());

        String phoneNumber = request.getPhoneNumber() != null ? request.getPhoneNumber().trim() : "";
        String vendorId = request.getVendorId() != null ? request.getVendorId().trim() : "";
        String messageType = request.getMessageType() != null ? request.getMessageType().toLowerCase() : "";
        String messageText = request.getMessageText();  // nullable: null = voice avant STT, "" = texte vide

        // 1. NoRespondList check (FR-21) — silence total pour les bloqués
        if (noRespondListRepository.findByVendorIdAndPhoneNumber(vendorId, phoneNumber).isPresent()) {
            log.info("MESSAGE_BLOCKED: clientId={}, vendorId={}", maskedClientId, vendorId);
            return MessageReceptionResult.blocked(request.getClientId());
        }

        // 2. Charger le Vendor + vérifier status
        Vendor vendor;
        try {
            vendor = vendorRepository.findById(vendorId)
                    .orElseThrow(() -> {
                        log.warn("VENDOR_NOT_FOUND: vendorId={}", vendorId);
                        return new VendorNotFoundException(vendorId);
                    });
            // Vérifier que le vendeur est actif
            if (!"ACTIVE".equals(vendor.getStatus())) {
                log.warn("VENDOR_NOT_ACTIVE: vendorId={}, status={}", vendorId, vendor.getStatus());
                throw new VendorNotFoundException(vendorId);
            }
        } catch (VendorNotFoundException e) {
            throw e;
        }



        // 3. Créer et persister la Conversation (FR-9)
        try {
            Conversation conversation = new Conversation();
            conversation.setClientId(request.getClientId());
            conversation.setVendor(vendor);
            conversation.setPhoneNumber(phoneNumber);
            conversation.setMessageText(messageText);  // null = voice avant STT, "" = texte vide
            conversation.setMessageType(messageType);
            // languageDetected, intentDetected, clientSegment, articleMentioned, quantityRequested
            // restent null — seront remplis par NLP (Story 2.3)

            conversation = conversationRepository.save(conversation);

            log.info("MESSAGE_RECEIVED: conversationId={}, clientId={}, type={}, vendorId={}",
                    conversation.getId(), maskedClientId,
                    messageType, vendorId);

            return MessageReceptionResult.received(conversation.getId());

        } catch (DataIntegrityViolationException e) {
            log.error("DB_CONSTRAINT: failed to persist message for clientId={}, vendorId={}",
                    maskedClientId, vendorId, e);
            throw new WebhookProcessingException("PostgreSQL",
                    "Contrainte DB violée — données invalides", e);
        } catch (TransientDataAccessException e) {
            log.warn("DB_TRANSIENT: timeout/lock for clientId={}, vendorId={}, will retry",
                    maskedClientId, vendorId);
            throw new WebhookProcessingException("PostgreSQL",
                    "Base de données temporairement indisponible — retry", e);
        } catch (DataAccessException e) {
            log.error("DB_UNAVAILABLE: failed to persist message for clientId={}, vendorId={}",
                    maskedClientId, vendorId, e);
            throw new WebhookProcessingException("PostgreSQL",
                    "Échec de persistance du message — erreur permanente", e);
        }
    }

    // ──────────────────────────────────────────────
    // FR-10: Commandes secrètes (Conversational Ops)
    // ──────────────────────────────────────────────

    /**
     * Détecte et traite les commandes secrètes FR-10.
     * Appelé par n8n AVANT le routage normal de négociation.
     *
     * Commandes supportées :
     * - "continue +237XXXXXXXXX" → démutage secret du bot
     * - "admin" / "menu" → forcer le menu admin
     *
     * @param messageText texte du message entrant
     * @param vendorId    identifiant du vendeur
     * @param phoneNumber numéro WhatsApp de l'expéditeur
     * @return SecretCommandResult indiquant si la commande a été interceptée
     */
    public SecretCommandResult detectAndHandleSecretCommand(
            String messageText, String vendorId, String phoneNumber) {

        if (messageText == null || messageText.isBlank()) {
            return SecretCommandResult.notHandled();
        }

        String trimmed = messageText.trim();

        // Commande "continue +237XXXXXXXXX" — démutage secret ciblé
        java.util.regex.Matcher continueMatcher = SECRET_CONTINUE_PATTERN.matcher(trimmed);
        if (continueMatcher.matches()) {
            String targetPhone = trimmed.substring("continue".length()).trim();

            if (phoneNumber == null || phoneNumber.isBlank()) {
                log.warn("SECRET_CONTINUE_REJECTED: vendorId={}, reason=NO_PHONE_NUMBER", vendorId);
                return SecretCommandResult.notHandled();
            }

            // Vérifier que le numéro expéditeur appartient au vendeur (whitelist admin)
            boolean phoneBelongsToVendor;
            try {
                phoneBelongsToVendor = vendorPhoneNumberRepository
                        .findByVendorId(vendorId).stream()
                        .anyMatch(vpn -> phoneNumber.equals(vpn.getPhoneNumber()));
            } catch (Exception e) {
                // H26: DB KO → safe default, ne pas intercepter
                log.warn("SECRET_CONTINUE_DB_ERROR: vendorId={}, error={}",
                        vendorId, e.getMessage());
                return SecretCommandResult.notHandled();
            }

            if (!phoneBelongsToVendor) {
                log.warn("SECRET_CONTINUE_REJECTED: vendorId={}, phone={}, reason=PHONE_NOT_VENDOR",
                        vendorId, MaskingUtil.maskClientId(phoneNumber));
                return SecretCommandResult.notHandled(); // Silencieux — ne pas exposer
            }

            // Démutage ciblé du client spécifié dans targetPhone
            try {
                muteStateService.clearMute(vendorId, targetPhone, "SECRET_COMMAND");
                log.info("SECRET_CONTINUE_EXECUTED: vendorId={}, targetPhone={}, phone={}",
                        vendorId, MaskingUtil.maskClientId(targetPhone),
                        MaskingUtil.maskClientId(phoneNumber));
            } catch (com.lepetitdumarche.exception.MuteStateNotFoundException e) {
                // Aucun mute actif pour ce client — idempotent
                log.info("SECRET_CONTINUE_NO_MUTE: vendorId={}, targetPhone={}, aucun mute actif",
                        vendorId, MaskingUtil.maskClientId(targetPhone));
            } catch (Exception e) {
                log.error("SECRET_CONTINUE_FAILED: vendorId={}, targetPhone={}, error={}",
                        vendorId, MaskingUtil.maskClientId(targetPhone), e.getMessage());
                return SecretCommandResult.handled(
                        "⚠️ Erreur lors du démutage. Réessayez.",
                        "CONTINUE");
            }

            return SecretCommandResult.handled(
                    "✅ Reprise du bot confirmée pour +237" + MaskingUtil.maskClientId(targetPhone)
                            + ". Le bot répondra aux prochains messages de ce client.",
                    "CONTINUE");
        }

        // Commande "admin" ou "menu" — forcer l'affichage du menu admin
        java.util.regex.Matcher adminMatcher = ADMIN_MENU_PATTERN.matcher(trimmed);
        if (adminMatcher.matches()) {
            if (phoneNumber == null || phoneNumber.isBlank()) {
                return SecretCommandResult.notHandled();
            }

            // Vérifier que l'expéditeur est admin whitelist
            boolean isAdmin;
            try {
                isAdmin = vendorPhoneNumberRepository
                        .findByVendorId(vendorId).stream()
                        .anyMatch(vpn -> phoneNumber.equals(vpn.getPhoneNumber()));
            } catch (Exception e) {
                // H26: DB KO → safe default
                log.warn("SECRET_ADMIN_DB_ERROR: vendorId={}, error={}",
                        vendorId, e.getMessage());
                return SecretCommandResult.notHandled();
            }

            if (!isAdmin) {
                log.info("SECRET_ADMIN_REJECTED: vendorId={}, phone={}, reason=NOT_VENDOR_PHONE",
                        vendorId, MaskingUtil.maskClientId(phoneNumber));
                return SecretCommandResult.notHandled(); // Silencieux
            }

            log.info("SECRET_ADMIN_TRIGGERED: vendorId={}, phone={}",
                    vendorId, MaskingUtil.maskClientId(phoneNumber));

            // Le n8n routera vers l'endpoint admin session
            return SecretCommandResult.handled("ADMIN_MENU_TRIGGER", "ADMIN_MENU");
        }

        return SecretCommandResult.notHandled();
    }

    // ──────────────────────────────────────────────
    // FR-10 : Commandes secrètes (Story 3.2)
    // ──────────────────────────────────────────────

    /**
     * Détecte si un message entrant est une commande secrète FR-10.
     *
     * Patterns reconnus :
     * - "continue +237XXXXXXXXX" → démutage d'un client (FR-10)
     * - "admin" ou "menu" → forcer l'affichage du menu admin
     *
     * @param messageText texte du message entrant
     * @return SecretCommandResult indiquant si le message est une commande secrète
     */
    public SecretCommandResult detectSecretCommand(String messageText) {
        if (messageText == null || messageText.isBlank()) {
            return SecretCommandResult.notHandled();
        }

        String trimmed = messageText.trim();

        // Commande "continue +237..."
        if (SECRET_CONTINUE_PATTERN.matcher(trimmed).matches()) {
            return SecretCommandResult.handled(null, "CONTINUE");
        }

        // Commande "admin" ou "menu"
        if (ADMIN_MENU_PATTERN.matcher(trimmed).matches()) {
            return SecretCommandResult.handled(null, "ADMIN_MENU");
        }

        return SecretCommandResult.notHandled();
    }

    /**
     * Traite une commande secrète "continue +237XXXXXXXXX".
     * Appelle MuteStateService.clearMute() pour réactiver le bot pour le client spécifié.
     *
     * @param vendorId    identifiant du vendeur
     * @param messageText texte complet de la commande (ex: "continue +237612345678")
     * @return message de confirmation WhatsApp
     */
    public String handleSecretContinueCommand(String vendorId, String messageText) {
        // Extraire le numéro de téléphone du message
        String[] parts = messageText.trim().split("\\s+", 2);
        if (parts.length < 2) {
            log.warn("FR10_CONTINUE_PARSE_ERROR: vendorId={}, messageText={}", vendorId, messageText);
            return "❌ Format invalide. Utilisez: continue +237XXXXXXXXX";
        }

        String targetPhone = parts[1].trim();

        try {
            muteStateService.clearMute(vendorId, targetPhone, "SECRET_COMMAND");
            String masked = MaskingUtil.maskClientId(targetPhone);
            log.info("FR10_CONTINUE_SUCCESS: vendorId={}, targetPhone={}", vendorId, masked);
            return "✅ Bot réactivé pour " + masked + ". Les messages reprennent normalement.";
        } catch (MuteStateNotFoundException e) {
            log.warn("FR10_CONTINUE_NOT_MUTED: vendorId={}, targetPhone={}",
                    vendorId, MaskingUtil.maskClientId(targetPhone));
            return "ℹ️ Le bot n'est pas en sourdine pour " + MaskingUtil.maskClientId(targetPhone) + ".";
        } catch (Exception e) {
            log.error("FR10_CONTINUE_FAILED: vendorId={}, targetPhone={}",
                    vendorId, MaskingUtil.maskClientId(targetPhone), e);
            return "❌ Erreur lors de la réactivation. Réessayez.";
        }
    }
}
