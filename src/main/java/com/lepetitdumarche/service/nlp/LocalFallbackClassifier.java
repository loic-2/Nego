package com.lepetitdumarche.service.nlp;

import lombok.extern.slf4j.Slf4j;

import java.util.regex.Pattern;

/**
 * Classifieur local par règles regex — utilisé quand Gemini est indisponible.
 *
 * Couvre ~60-70% des cas en français standard. Moins précis que Gemini
 * pour le Camfranglais/Pidgin (confiance fixée à 0.5).
 */
@Slf4j
public class LocalFallbackClassifier {

    // Patterns d'intention (ordre important : les plus spécifiques d'abord)
    private static final Pattern CANCEL = Pattern.compile(
            ".*\\b(laisse tomber|annule|plus int[ée]ress[ée]|no|non merci|j'arr[êe]te)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONFUSION = Pattern.compile(
            ".*\\b(comprends? pas|hein\\b|comment\\b|which one|quoi\\b|explique|what do you mean)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONFIRM = Pattern.compile(
            ".*\\b(d'accord|ok\\b|je prends|valide|je confirme|i take|i go take|okay|dacc|ok je|ca va|je valide)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGOTIATE = Pattern.compile(
            ".*\\b(trop cher|baisse|r[ée]duis|dernier prix|last price|peux-tu|peux tu|diminue|r[ée]duction)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INQUIRY = Pattern.compile(
            ".*\\b(combien|how much|prix|price|dispo|available|c'est [àa] combien|[àa] combien|je veux|je cherche)\\b.*",
            Pattern.CASE_INSENSITIVE);

    // Patterns de langue
    private static final Pattern ENGLISH = Pattern.compile(
            ".*\\b(how much|i wan|i go|i take|which|make|give|price|buy|need|want|please|thanks)\\b.*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CAMFRANGLAIS = Pattern.compile(
            ".*\\b(mollah|ndamba|dash|chaba|comment [çc]a va|trouver comment|boss|comment tu fais|na how|how much|i wan|i go|i take|chaba|ndamba|dash)\\b.*",
            Pattern.CASE_INSENSITIVE);

    /**
     * Classifie un message avec des règles regex simples.
     *
     * @param message texte brut du message client
     * @return résultat de classification avec confiance = 0.5
     */
    public GeminiClassificationResult classifyLocal(String message) {
        if (message == null || message.isBlank()) {
            return new GeminiClassificationResult("unknown", "fr", "street", 0.0);
        }

        String lower = message.toLowerCase().trim();

        // Intent (ordre important : du plus spécifique au plus général)
        String intent = "unknown";
        if (CANCEL.matcher(lower).matches()) {
            intent = "cancellation";
        } else if (CONFUSION.matcher(lower).matches()) {
            intent = "confusion";
        } else if (CONFIRM.matcher(lower).matches()) {
            intent = "confirmation";
        } else if (NEGOTIATE.matcher(lower).matches()) {
            intent = "negotiation";
        } else if (INQUIRY.matcher(lower).matches()) {
            intent = "inquiry";
        }

        // Language : mutuellement exclusif — Camfranglais uniquement si pas Anglais
        String language = "fr";
        if (ENGLISH.matcher(lower).matches()) {
            language = "en";
        } else if (CAMFRANGLAIS.matcher(lower).matches()) {
            language = "cm";
        }

        // Segment : street par défaut (la classification regex est trop fragile)
        String segment = "street";

        return new GeminiClassificationResult(intent, language, segment, 0.5);
    }
}
