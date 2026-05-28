package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.NlpExtractionData;
import com.lepetitdumarche.api.dto.NlpExtractionRequest;
import com.lepetitdumarche.domain.ClientProfile;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.exception.GeminiApiException;
import com.lepetitdumarche.exception.GeminiRateLimitException;
import com.lepetitdumarche.exception.GeminiTimeoutException;
import com.lepetitdumarche.repository.ClientProfileRepository;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.service.nlp.GeminiClassificationResult;
import com.lepetitdumarche.service.nlp.GeminiNlpClient;
import com.lepetitdumarche.service.nlp.LocalFallbackClassifier;
import com.lepetitdumarche.util.MaskingUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Service d'extraction NLP — extrait article, quantité, intention, langue
 * et segment client d'un message WhatsApp brut.
 *
 * Pipeline hybride :
 * - Article matching : déterministe en DB (PAS via LLM)
 * - Classification (intent, langue, segment) : Gemini (fallback local si KO)
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class NlpExtractionService {

    private final VendorCatalogueRepository vendorCatalogueRepository;
    private final ClientProfileRepository clientProfileRepository;
    private final ConversationRepository conversationRepository;
    private final GeminiNlpClient geminiNlpClient;
    private final LocalFallbackClassifier fallbackClassifier = new LocalFallbackClassifier();

    // Stopwords FR/CM pour le filtrage avant article matching
    private static final Set<String> STOPWORDS = Set.of(
            "le", "la", "les", "de", "du", "des", "pour", "je", "tu", "il", "elle",
            "nous", "vous", "ils", "elles", "un", "une", "et", "en", "au",
            "aux", "ce", "cette", "ces", "mon", "ma", "mes", "ton", "ta", "tes",
            "est", "sont", "pas", "plus", "avec", "dans", "sur", "tout", "toute",
            "que", "qui", "quoi", "a", "à", "c'est", "ça", "me", "te", "se",
            "combien", "comment", "pourquoi", "quand", "ou", "où"
    );

    // Pattern pour extraire la quantité : nombre + unité optionnelle
    private static final Pattern QUANTITY_PATTERN = Pattern.compile(
            "(\\d+)\\s*(pi[eè]ces?|unit[eé]s?|sacs?|caisses?|kg|kilos?|litres?|l\\b|bo[iî]tes?|paquets?|cartons?)?",
            Pattern.CASE_INSENSITIVE);

    // Pattern pour extraire un nombre simple (fallback si pas d'unité)
    private static final Pattern BARE_NUMBER_PATTERN = Pattern.compile("\\b(\\d+)\\b");

    // Messages de clarification par langue
    private static final Map<String, String> CLARIFICATION_MESSAGES = Map.of(
            "fr", "Désolé, je n'ai pas bien compris. Tu peux me dire quel article t'intéresse et en quelle quantité ?",
            "cm", "Désolé, je n'ai pas bien compris. Dis-moi quel article tu veux et combien ?",
            "en", "Sorry, I didn't understand. Which item are you looking for and how many?"
    );

    private static final String FALLBACK_CLARIFICATION_MSG = "Désolé, je n'ai pas bien compris. Tu peux me dire quel article t'intéresse et en quelle quantité ?";

    /**
     * Extrait les informations NLP d'un message client.
     *
     * @param request la requête d'extraction
     * @return les données NLP structurées
     */
    @Transactional
    public NlpExtractionData extractIntent(NlpExtractionRequest request) {
        String clientIdMasked = MaskingUtil.maskClientId(request.getClientId());

        // 1. Charger la Conversation
        Conversation conversation = conversationRepository.findById(request.getConversationId())
                .orElseThrow(() -> new ConversationNotFoundException(request.getConversationId()));

        // Idempotence : si déjà traité, retourner le résultat existant (H33)
        if (conversation.getIntentDetected() != null) {
            log.info("NLP_ALREADY_PROCESSED: conversationId={}", request.getConversationId());
            return buildAlreadyProcessedResult(conversation);
        }

        String message = request.getMessage();

        // 2. Article Matching (DB-first, déterministe)
        ArticleMatch articleMatch = matchArticle(request.getVendorId(), message);

        // 3. Extraction quantité
        Integer quantity = extractQuantity(message);

        // 4. Classification Gemini (intent, langue, segment)
        GeminiClassificationResult classification = classifyWithFallback(message, request.getDetectedLanguageHint());

        // 5. Détermination segment client (ClientProfile prioritaire)
        String clientSegment = determineClientSegment(request.getClientId(), classification.segment());

        // 6. Déterminer si clarification nécessaire
        boolean needsClarification = articleMatch == null || articleMatch.confidence() < 0.3;

        // 7. Mise à jour de la Conversation (FR-9)
        conversation.setLanguageDetected(classification.language());
        conversation.setIntentDetected(classification.intent());
        conversation.setClientSegment(clientSegment);
        conversation.setArticleMentioned(articleMatch != null ? articleMatch.articleId() : null);
        conversation.setQuantityRequested(quantity);
        conversation.setUpdatedAt(LocalDateTime.now());
        conversationRepository.save(conversation);

        // 8. Log (NFR-14 compliant : jamais le contenu du message ni le clientId en clair)
        log.info("NLP_EXTRACTION: conversationId={}, articleId={}, quantity={}, intent={}, lang={}, segment={}, confidence={}",
                request.getConversationId(),
                articleMatch != null ? articleMatch.articleId() : "null",
                quantity,
                classification.intent(),
                classification.language(),
                clientSegment,
                classification.confidence());

        // 9. Construire le résultat
        Map<String, Object> extractedWords = new HashMap<>();
        extractedWords.put("articleReference", articleMatch != null ? articleMatch.matchedToken() : null);
        extractedWords.put("quantityReference", quantity != null ? String.valueOf(quantity) : null);

        return NlpExtractionData.builder()
                .conversationId(request.getConversationId())
                .articleId(articleMatch != null ? articleMatch.articleId() : null)
                .articleName(articleMatch != null ? articleMatch.articleName() : null)
                .quantity(quantity)
                .intent(classification.intent())
                .detectedLanguage(classification.language())
                .clientSegment(clientSegment)
                .confidence(articleMatch != null ? Math.min(articleMatch.confidence(), classification.confidence()) : classification.confidence())
                .extractedWords(extractedWords)
                .needsClarification(needsClarification)
                .clarificationMessage(needsClarification
                        ? CLARIFICATION_MESSAGES.getOrDefault(classification.language(), FALLBACK_CLARIFICATION_MSG)
                        : null)
                .build();
    }

    /**
     * Match un article dans le catalogue vendeur.
     * Stratégie : exact match → fuzzy Levenshtein → null.
     */
    private ArticleMatch matchArticle(String vendorId, String message) {
        if (message == null || message.isBlank()) {
            log.debug("NLP_MATCH: message vide, aucun matching possible");
            return null;
        }
        String cleaned = cleanMessage(message);
        if (cleaned.isBlank()) return null;

        List<VendorCatalogue> catalogue = vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId);
        if (catalogue.isEmpty()) return null;

        String[] rawTokens = cleaned.split("\\s+");

        // Filtrer les tokens valides (alphabétiques + chiffres, min 2 chars)
        List<String> validTokens = new ArrayList<>();
        for (String t : rawTokens) {
            if (t.length() >= 2 && t.matches(".*[a-zA-Z0-9à-ÿ].*")) {
                validTokens.add(t);
            }
        }
        if (validTokens.isEmpty()) return null;

        String[] tokens = validTokens.toArray(new String[0]);

        // 1. Exact match sur chaque token
        for (String token : tokens) {
            for (VendorCatalogue item : catalogue) {
                String articleName = item.getArticleName().toLowerCase();
                if (articleName.contains(token) || token.contains(articleName)) {
                    return new ArticleMatch(item.getArticleId(), item.getArticleName(), token, 1.0);
                }
                // Match sur mots individuels du nom d'article
                String[] articleWords = articleName.split("[\\s()\\-]+");
                for (String articleWord : articleWords) {
                    if (articleWord.length() >= 3 && token.equals(articleWord)) {
                        return new ArticleMatch(item.getArticleId(), item.getArticleName(), token, 0.95);
                    }
                }
            }
        }

        // 2. Fuzzy matching Levenshtein (distance < 3)
        ArticleMatch bestFuzzy = null;
        double bestScore = 0.0;
        for (String token : tokens) {
            if (token.length() < 3) continue;
            for (VendorCatalogue item : catalogue) {
                String articleName = item.getArticleName().toLowerCase();
                // Comparer avec le nom complet
                double score = fuzzyScore(token, articleName);
                if (score > bestScore && score > 0.6) {
                    bestScore = score;
                    bestFuzzy = new ArticleMatch(item.getArticleId(), item.getArticleName(), token, score);
                }
                // Comparer avec chaque mot du nom
                for (String articleWord : articleName.split("[\\s()\\-]+")) {
                    if (articleWord.length() < 3) continue;
                    score = fuzzyScore(token, articleWord);
                    if (score > bestScore && score > 0.6) {
                        bestScore = score;
                        bestFuzzy = new ArticleMatch(item.getArticleId(), item.getArticleName(), token, score);
                    }
                }
            }
        }

        return bestFuzzy;
    }

    /**
     * Calcule un score de similarité fuzzy basé sur la distance de Levenshtein.
     *
     * @return score entre 0.0 (rien en commun) et 1.0 (match exact)
     */
    private double fuzzyScore(String token, String candidate) {
        int maxLen = Math.max(token.length(), candidate.length());
        if (maxLen == 0) return 1.0;
        int distance = levenshteinDistance(token, candidate);
        return 1.0 - ((double) distance / maxLen);
    }

    /**
     * Calcule la distance de Levenshtein entre deux chaînes.
     */
    private int levenshteinDistance(String a, String b) {
        int[][] dp = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) dp[i][0] = i;
        for (int j = 0; j <= b.length(); j++) dp[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                dp[i][j] = Math.min(dp[i - 1][j] + 1,
                        Math.min(dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost));
            }
        }
        return dp[a.length()][b.length()];
    }

    /**
     * Extrait la quantité du message.
     * Stratégie : pattern nombre+unité → premier nombre trouvé → null.
     */
    private Integer extractQuantity(String message) {
        if (message == null || message.isBlank()) return null;

        try {
            // Pattern avec unité
            Matcher m = QUANTITY_PATTERN.matcher(message.toLowerCase());
            if (m.find()) {
                int qty = Integer.parseInt(m.group(1));
                if (qty > 999999) {
                    log.warn("Quantité anormalement élevée : {}", qty);
                    return null;
                }
                return qty;
            }

            // Fallback : premier nombre
            m = BARE_NUMBER_PATTERN.matcher(message);
            if (m.find()) {
                int qty = Integer.parseInt(m.group(1));
                if (qty > 999999) {
                    log.warn("Quantité anormalement élevée : {}", qty);
                    return null;
                }
                return qty;
            }
        } catch (NumberFormatException e) {
            log.warn("Format de quantité invalide : {}", e.getMessage());
            return null;
        }

        return null;
    }

    /**
     * Nettoie le message pour l'article matching : lowercase, suppression ponctuation.
     */
    private String cleanMessage(String message) {
        if (message == null) return "";
        return message.toLowerCase()
                .replaceAll("[.,!?;:()\\[\\]{}\"']", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * Classification avec fallback local si Gemini échoue.
     */
    private GeminiClassificationResult classifyWithFallback(String message, String languageHint) {
        try {
            return geminiNlpClient.classify(message, languageHint);
        } catch (GeminiTimeoutException e) {
            log.warn("NLP_GEMINI_TIMEOUT: messageLen={}, hint={} — fallback local",
                    message != null ? message.length() : 0, languageHint);
        } catch (GeminiRateLimitException e) {
            log.warn("NLP_GEMINI_RATE_LIMITED: messageLen={}, hint={} — fallback local",
                    message != null ? message.length() : 0, languageHint);
        } catch (GeminiApiException e) {
            log.error("NLP_GEMINI_API_ERROR: {} — fallback local", e.getMessage());
        }
        GeminiClassificationResult fallback = fallbackClassifier.classifyLocal(message);
        log.info("NLP_FALLBACK_USED: intent={}, lang={}, segment={}",
                fallback.intent(), fallback.language(), fallback.segment());
        return fallback;
    }

    /**
     * Détermine le segment client : priorité ClientProfile → Gemini → street par défaut.
     */
    private String determineClientSegment(String clientId, String geminiSegment) {
        Optional<ClientProfile> profile = clientProfileRepository.findByClientId(clientId);
        if (profile.isPresent() && profile.get().getSegment() != null) {
            return profile.get().getSegment();
        }
        return geminiSegment != null ? geminiSegment : "street";
    }

    /**
     * Construit un résultat pour une conversation déjà traitée (idempotence).
     */
    private NlpExtractionData buildAlreadyProcessedResult(Conversation conversation) {
        return NlpExtractionData.builder()
                .conversationId(conversation.getId())
                .articleId(conversation.getArticleMentioned())
                .articleName(null) // pas stocké dans Conversation
                .quantity(conversation.getQuantityRequested())
                .intent(conversation.getIntentDetected())
                .detectedLanguage(conversation.getLanguageDetected())
                .clientSegment(conversation.getClientSegment())
                .confidence(1.0) // déjà traité = confiance max
                .extractedWords(Map.of())
                .needsClarification(false)
                .clarificationMessage(null)
                .build();
    }

    /**
     * Résultat d'un matching d'article.
     */
    private record ArticleMatch(
            String articleId,
            String articleName,
            String matchedToken,
            double confidence
    ) {}
}
