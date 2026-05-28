package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * NlpExtractionData — payload de réponse pour POST /api/v1/nlp/extract.
 *
 * Contient le résultat structuré de l'extraction NLP : article,
 * quantité, intention, langue, segment, confiance et métadonnées.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NlpExtractionData {

    private Long conversationId;
    private String articleId;
    private String articleName;
    private Integer quantity;
    private String intent;
    private String detectedLanguage;
    private String clientSegment;
    private double confidence;
    private Map<String, Object> extractedWords;
    private boolean needsClarification;
    private String clarificationMessage;
}
