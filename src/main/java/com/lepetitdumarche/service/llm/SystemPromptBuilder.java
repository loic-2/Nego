package com.lepetitdumarche.service.llm;

import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.domain.VendorPersona;
import com.lepetitdumarche.repository.VendorPersonaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Constructeur de prompt système pour Gemini/Groq.
 * Story 2.5 — LLM Response Generation.
 *
 * Construit le prompt complet avec :
 * - Règles CRITIQUES anti-hallucination (ARCH-1)
 * - Template de tonalité par segment client (ARCH-3)
 * - Persona vendeur (street_vendor / professional / friendly_uncle)
 * - Historique de conversation formaté
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemPromptBuilder {

    private final VendorPersonaRepository vendorPersonaRepository;

    private static final String CRITICAL_RULES = """
            CRITICAL RULES (NON-NEGOTIABLE):
            - NEVER GENERATE PRICES. Prices are provided as input only. Always repeat back the exact suggested_price provided.
            - NEVER exceed max_discount provided. This protects vendor margin.
            - NEVER make promises about availability beyond what's provided.
            - NEVER invent product names, features, or qualities not in the vendor catalogue.
            - NEVER accept a price below min_allowed_price. If the client insists below this, politely decline.
            """;

    private static final String NEGOTIATION_TACTICS = """
            NEGOTIATION TACTICS (Use if client hesitates):
            - Offer alternatives: "Veux 50 pièces? Plus pas cher par pièce"
            - Mention scarcity: "Attention, seulement 50 restantes!"
            - Loyalty bonus: "Client régulier? +5% reduction pour toi"
            - Bundle suggestion: "Prends aussi X, je te fais un prix d'ensemble"
            """;

    /**
     * Construit le prompt système complet pour l'appel LLM.
     */
    public String build(LlmGenerateRequest request) {
        StringBuilder sb = new StringBuilder();

        // 1. Règles critiques (toujours en premier)
        sb.append(CRITICAL_RULES).append("\n");

        // 2. Tonalité par segment client
        sb.append(buildSegmentTone(request.getClientSegment())).append("\n");

        // 3. Persona vendeur
        sb.append(buildPersonaDirective(request.getVendorId())).append("\n");

        // 4. Tactiques de négociation
        sb.append(NEGOTIATION_TACTICS).append("\n");

        // 5. Input data (prix, article, contexte)
        sb.append(buildInputSection(request)).append("\n");

        // 6. Historique de conversation
        sb.append(buildHistorySection(request.getMessageHistory())).append("\n");

        // 7. Format de sortie attendu
        sb.append(buildOutputFormat()).append("\n");

        return sb.toString();
    }

    /**
     * Template de tonalité selon le segment client (ARCH-3: Immediate Warmth).
     */
    private String buildSegmentTone(String clientSegment) {
        return switch (clientSegment != null ? clientSegment.toLowerCase() : "street") {
            case "b2b" -> """
                    TONE: Professional, efficient, structured.
                    - Use "vous" (formal French), no slang, no abbreviations
                    - Present prices clearly with units
                    - Example: "Bonjour. [article] disponible à [prix] FCFA/unité pour [quantité] unités."
                    """;
            case "youth" -> """
                    TONE: Quick, responsive, trendy.
                    - Use casual language, light slang acceptable
                    - Keep responses short, energetic
                    - Example: "Hey! [article] à [prix] FCFA. C'est un bon prix ça! Tu prends?"
                    """;
            default -> """
                    TONE: Warm, conversational, natural haggling.
                    - Use "tu" (informal), market expressions
                    - Build rapport, make the client feel at home
                    - Example: "Yo! [article] à [prix] FCFA. Je peux faire un effort si tu prends plus. Tu dis quoi?"
                    """;
        };
    }

    /**
     * Directive de persona vendeur (depuis VendorPersona).
     */
    private String buildPersonaDirective(String vendorId) {
        Optional<VendorPersona> personaOpt = vendorPersonaRepository.findByVendorId(vendorId);

        if (personaOpt.isEmpty()) {
            return """
                    PERSONA: Friendly market vendor (default).
                    - Warm, welcoming, treats every client like a neighbor
                    - Uses local expressions naturally
                    """;
        }

        VendorPersona persona = personaOpt.get();
        String toneBaseline = persona.getToneBaseline() != null ? persona.getToneBaseline() : "default";

        return switch (toneBaseline.toLowerCase()) {
            case "professional" -> """
                    PERSONA: Professional business owner.
                    - Vouvoiement, polite formulas, commercial efficiency
                    - "Je vous propose", "Merci de votre confiance"
                    """;
            case "friendly_uncle" -> """
                    PERSONA: Friendly uncle/auntie figure.
                    - Paternal/maternal warmth, caring advice, light humor
                    - "Ma fille/mon fils", gentle teasing, helpful suggestions
                    """;
            default -> """
                    PERSONA: Street market vendor.
                    - Tutoiement, local expressions, "dash" culture included
                    - Natural haggling flow, makes client feel smart for negotiating
                    """;
        };
    }

    /**
     * Section des données d'entrée (prix, article, contexte NLP).
     */
    private String buildInputSection(LlmGenerateRequest request) {
        return String.format("""
                INPUT PROVIDED:
                - suggested_price: %s FCFA
                - max_discount: %s FCFA
                - min_allowed_price: %s FCFA
                - article: %s (%s)
                - quantity_requested: %s
                - client_intent: %s
                - client_segment: %s
                - language: %s
                """,
                request.getSuggestedPrice(),
                request.getMaxDiscount(),
                request.getMinAllowedPrice(),
                request.getArticleName(),
                request.getArticleId(),
                request.getQuantity() != null ? request.getQuantity().toString() : "non spécifié",
                request.getIntent(),
                request.getClientSegment(),
                request.getDetectedLanguage()
        );
    }

    /**
     * Section historique de conversation.
     */
    private String buildHistorySection(List<LlmGenerateRequest.MessageEntry> history) {
        if (history == null || history.isEmpty()) {
            return "HISTORY: No previous messages. This is the first interaction.";
        }

        String formatted = history.stream()
                .limit(10) // Limiter à 10 derniers messages pour éviter de dépasser le contexte
                .map(e -> String.format("[%s] %s: %s", e.timestamp(), e.role(), e.content()))
                .collect(Collectors.joining("\n"));

        return "HISTORY (last messages):\n" + formatted;
    }

    /**
     * Format de sortie JSON attendu.
     */
    private String buildOutputFormat() {
        return """
                REQUIRED OUTPUT (JSON ONLY, no markdown, no explanations):
                {
                  "response_text": "natural language response in the appropriate tone and language",
                  "warmth_level": 1-5,
                  "confidence": 0.0-1.0,
                  "tactics_used": ["list", "of", "tactics"]
                }
                
                warmth_level scale: 1=cold, 2=professional, 3=warm, 4=very_warm, 5=overly_casual
                """;
    }
}
