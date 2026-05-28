package com.lepetitdumarche.service.nlp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LocalFallbackClassifierTest — Tests du classifieur local par règles regex.
 *
 * AC-8e : fallback local fonctionne pour le français standard.
 */
@DisplayName("LocalFallbackClassifier — Tests")
class LocalFallbackClassifierTest {

    private final LocalFallbackClassifier classifier = new LocalFallbackClassifier();

    @Test
    @DisplayName("Détecte intent=inquiry pour une question de prix")
    void classifyInquiryInFrench() {
        GeminiClassificationResult result = classifier.classifyLocal("Combien pour 50 tomates ?");
        assertThat(result.intent()).isEqualTo("inquiry");
        assertThat(result.language()).isEqualTo("fr");
        assertThat(result.segment()).isEqualTo("street");
        assertThat(result.confidence()).isEqualTo(0.5);
    }

    @Test
    @DisplayName("Détecte intent=negotiation pour une tentative de négociation")
    void classifyNegotiation() {
        GeminiClassificationResult result = classifier.classifyLocal("C'est trop cher, baisse le prix");
        assertThat(result.intent()).isEqualTo("negotiation");
    }

    @Test
    @DisplayName("Détecte intent=confirmation pour une acceptation")
    void classifyConfirmation() {
        GeminiClassificationResult result = classifier.classifyLocal("D'accord je prends 3 sacs");
        assertThat(result.intent()).isEqualTo("confirmation");
    }

    @Test
    @DisplayName("Détecte intent=confusion pour incompréhension")
    void classifyConfusion() {
        GeminiClassificationResult result = classifier.classifyLocal("Je comprends pas ton prix la");
        assertThat(result.intent()).isEqualTo("confusion");
    }

    @Test
    @DisplayName("Détecte intent=cancellation pour un refus")
    void classifyCancellation() {
        GeminiClassificationResult result = classifier.classifyLocal("Laisse tomber c'est trop");
        assertThat(result.intent()).isEqualTo("cancellation");
    }

    @Test
    @DisplayName("Détecte intent=unknown pour message sans intention claire")
    void classifyUnknown() {
        GeminiClassificationResult result = classifier.classifyLocal("Bonjour");
        assertThat(result.intent()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("Détecte langue anglaise sur marqueurs anglais")
    void detectEnglish() {
        GeminiClassificationResult result = classifier.classifyLocal("How much for 50 tomatoes please?");
        assertThat(result.language()).isEqualTo("en");
    }

    @Test
    @DisplayName("Message null retourne unknown avec confiance 0")
    void nullMessage() {
        GeminiClassificationResult result = classifier.classifyLocal(null);
        assertThat(result.intent()).isEqualTo("unknown");
        assertThat(result.confidence()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Message vide retourne unknown avec confiance 0")
    void emptyMessage() {
        GeminiClassificationResult result = classifier.classifyLocal("");
        assertThat(result.intent()).isEqualTo("unknown");
        assertThat(result.confidence()).isEqualTo(0.0);
    }
}
