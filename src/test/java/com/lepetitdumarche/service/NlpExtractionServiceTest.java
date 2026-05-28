package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.NlpExtractionData;
import com.lepetitdumarche.api.dto.NlpExtractionRequest;
import com.lepetitdumarche.domain.ClientProfile;
import com.lepetitdumarche.domain.Conversation;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.repository.ClientProfileRepository;
import com.lepetitdumarche.repository.ConversationRepository;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.service.nlp.GeminiClassificationResult;
import com.lepetitdumarche.service.nlp.GeminiNlpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * NlpExtractionServiceTest — Tests unitaires du pipeline NLP (AC-7a à AC-7l).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("NlpExtractionService — Tests Unitaires")
class NlpExtractionServiceTest {

    @Mock
    private VendorCatalogueRepository vendorCatalogueRepository;

    @Mock
    private ClientProfileRepository clientProfileRepository;

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private GeminiNlpClient geminiNlpClient;

    @InjectMocks
    private NlpExtractionService nlpExtractionService;

    private static final String VENDOR_ID = "vendor_001";
    private static final String CLIENT_ID = "+237670123456@s.whatsapp.net";
    private static final Long CONVERSATION_ID = 42L;

    private NlpExtractionRequest request;
    private Conversation conversation;
    private VendorCatalogue tomateArticle;

    @BeforeEach
    void setUp() {
        request = NlpExtractionRequest.builder()
                .message("Combien pour 50 tomates ?")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();

        Vendor vendor = new Vendor();
        vendor.setId(VENDOR_ID);

        conversation = new Conversation();
        conversation.setId(CONVERSATION_ID);
        conversation.setClientId(CLIENT_ID);
        conversation.setVendor(vendor);
        conversation.setMessageText("Combien pour 50 tomates ?");

        tomateArticle = new VendorCatalogue();
        tomateArticle.setId(1L);
        tomateArticle.setVendor(vendor);
        tomateArticle.setArticleId("tomate_caisse");
        tomateArticle.setArticleName("Tomate (caisse)");
        tomateArticle.setActive(true);
        tomateArticle.setBasePrice(3500);
        tomateArticle.setCostPrice(2500);
    }

    // ── AC-7a : Exact Article Match ──

    @Test
    @DisplayName("AC-7a: Match exact d'article dans le catalogue")
    void exactArticleMatch() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.9));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getArticleId()).isEqualTo("tomate_caisse");
        assertThat(result.getArticleName()).isEqualTo("Tomate (caisse)");
        assertThat(result.getQuantity()).isEqualTo(50);
        assertThat(result.getIntent()).isEqualTo("inquiry");
        assertThat(result.isNeedsClarification()).isFalse();
        verify(conversationRepository).save(any(Conversation.class));
    }

    // ── AC-7b : Fuzzy Article Match ──

    @Test
    @DisplayName("AC-7b: Fuzzy match avec typo proche (tomat → Tomate)")
    void fuzzyArticleMatch() {
        request = NlpExtractionRequest.builder()
                .message("50 tomat")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();
        conversation.setMessageText("50 tomat");

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.85));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        // Le fuzzy match Levenshtein "tomat" vs "tomate" = distance 1, score 0.83
        assertThat(result.getArticleId()).isEqualTo("tomate_caisse");
        assertThat(result.getConfidence()).isLessThan(1.0);
    }

    // ── AC-7c : No Article Match → Needs Clarification ──

    @Test
    @DisplayName("AC-7c: Pas d'article trouvé → needsClarification=true")
    void noArticleMatchNeedsClarification() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of()); // catalogue vide
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("unknown", "fr", "street", 0.3));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getArticleId()).isNull();
        assertThat(result.isNeedsClarification()).isTrue();
        assertThat(result.getClarificationMessage()).isNotNull();
    }

    // ── AC-7d : Quantity Extraction With Unit ──

    @Test
    @DisplayName("AC-7d: Extraction quantité avec unité (3 sacs de riz → 3)")
    void quantityExtractionWithUnit() {
        request = NlpExtractionRequest.builder()
                .message("3 sacs de riz")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of());
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.8));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);
        assertThat(result.getQuantity()).isEqualTo(3);
    }

    // ── AC-7e : Quantity Extraction Bare Number ──

    @Test
    @DisplayName("AC-7e: Extraction quantité sans unité (riz 10 → 10)")
    void quantityExtractionBareNumber() {
        request = NlpExtractionRequest.builder()
                .message("riz 10")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of());
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.8));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);
        assertThat(result.getQuantity()).isEqualTo(10);
    }

    // ── AC-7f : No Quantity → null ──

    @Test
    @DisplayName("AC-7f: Pas de quantité → null")
    void noQuantityReturnsNull() {
        request = NlpExtractionRequest.builder()
                .message("tomate")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.9));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);
        assertThat(result.getQuantity()).isNull();
    }

    // ── AC-7g : Gemini result used for intent ──

    @Test
    @DisplayName("AC-7g: Le résultat Gemini est utilisé pour intent/language/segment")
    void geminiResultUsedForIntent() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("negotiation", "cm", "street", 0.88));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getIntent()).isEqualTo("negotiation");
        assertThat(result.getDetectedLanguage()).isEqualTo("cm");
    }

    // ── AC-7i : Known client segment from profile ──

    @Test
    @DisplayName("AC-7i: Segment du ClientProfile prioritaire sur Gemini")
    void knownClientSegmentUsed() {
        ClientProfile profile = new ClientProfile();
        profile.setClientId(CLIENT_ID);
        profile.setSegment("b2b");

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.9));
        when(clientProfileRepository.findByClientId(CLIENT_ID)).thenReturn(Optional.of(profile));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getClientSegment()).isEqualTo("b2b"); // prioritaire sur Gemini "street"
    }

    // ── AC-7j : Conversation updated after extraction ──

    @Test
    @DisplayName("AC-7j: La Conversation est mise à jour avec les champs NLP")
    void conversationUpdatedAfterExtraction() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("inquiry", "fr", "street", 0.9));

        nlpExtractionService.extractIntent(request);

        verify(conversationRepository).save(argThat(c ->
                "inquiry".equals(c.getIntentDetected()) &&
                "fr".equals(c.getLanguageDetected()) &&
                "street".equals(c.getClientSegment()) &&
                "tomate_caisse".equals(c.getArticleMentioned()) &&
                c.getQuantityRequested() == 50
        ));
    }

    // ── H33 : Idempotence ──

    @Test
    @DisplayName("H33: Conversation déjà traitée → retourne résultat existant (idempotence)")
    void alreadyProcessedReturnsExistingResult() {
        conversation.setIntentDetected("inquiry");
        conversation.setLanguageDetected("fr");
        conversation.setClientSegment("street");
        conversation.setArticleMentioned("tomate_caisse");
        conversation.setQuantityRequested(50);

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getIntent()).isEqualTo("inquiry");
        assertThat(result.getConfidence()).isEqualTo(1.0);
        verify(vendorCatalogueRepository, never()).findByVendorIdAndActiveTrue(anyString());
        verify(geminiNlpClient, never()).classify(anyString(), any());
    }

    // ── ConversationNotFound ──

    @Test
    @DisplayName("Conversation inexistante → ConversationNotFoundException")
    void conversationNotFoundThrowsException() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.empty());

        assertThrows(ConversationNotFoundException.class, () ->
                nlpExtractionService.extractIntent(request));
    }

    // ── AC-6k (unit): Confirmation sans article ──

    @Test
    @DisplayName("Intent=confirmation sans article → clarification nécessaire (review fix D1)")
    void confirmationWithoutArticleNeedsClarification() {
        request = NlpExtractionRequest.builder()
                .message("D'accord je prends")
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();

        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of()); // pas d'article trouvé
        when(geminiNlpClient.classify(anyString(), any()))
                .thenReturn(new GeminiClassificationResult("confirmation", "fr", "street", 0.85));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        assertThat(result.getArticleId()).isNull();
        assertThat(result.getIntent()).isEqualTo("confirmation");
        assertThat(result.isNeedsClarification()).isTrue(); // toujours clarifier sans article
    }

    // ── AC-6g / P14: Gemini timeout fallback ──

    @Test
    @DisplayName("AC-6g: Gemini timeout → fallback local utilisé sans crash")
    void geminiTimeoutUsesLocalFallback() {
        when(conversationRepository.findById(CONVERSATION_ID)).thenReturn(Optional.of(conversation));
        when(vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID))
                .thenReturn(List.of(tomateArticle));
        when(geminiNlpClient.classify(anyString(), any()))
                .thenThrow(new com.lepetitdumarche.exception.GeminiTimeoutException("Gemini timeout simulé"));

        NlpExtractionData result = nlpExtractionService.extractIntent(request);

        // Le fallback local est utilisé → résultat non null, confiance réduite
        assertThat(result).isNotNull();
        assertThat(result.getIntent()).isIn("inquiry", "negotiation", "unknown");
        assertThat(result.getArticleId()).isEqualTo("tomate_caisse");
        assertThat(result.getConfidence()).isLessThanOrEqualTo(0.9); // fallback = 0.5, article = 1.0 → min(1.0, 0.5) = 0.5
    }
}
