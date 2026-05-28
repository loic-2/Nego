package com.lepetitdumarche.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * CatalogueImportResponse — Résultat d'un import catalogue.
 *
 * Contient le décompte des articles importés, ignorés (upsert),
 * et la liste des erreurs éventuelles par article.
 */
public record CatalogueImportResponse(

    @JsonProperty("itemsImported")
    int itemsImported,

    @JsonProperty("itemsSkipped")
    int itemsSkipped,

    @JsonProperty("errors")
    List<ImportError> errors
) {
    /**
     * Détail d'une erreur d'import pour un article spécifique.
     */
    public record ImportError(
        @JsonProperty("articleId")
        String articleId,

        @JsonProperty("articleName")
        String articleName,

        @JsonProperty("field")
        String field,

        @JsonProperty("message")
        String message
    ) {}
}
