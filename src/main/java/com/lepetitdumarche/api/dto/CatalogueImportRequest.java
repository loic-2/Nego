package com.lepetitdumarche.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * CatalogueImportRequest — Requête d'import en masse du catalogue vendeur.
 * Contient une liste d'articles à importer (upsert).
 */
public record CatalogueImportRequest(

    @NotEmpty(message = "La liste d'articles ne peut pas être vide")
    @Size(max = 1000, message = "Maximum 1000 articles par import")
    @Valid
    @JsonProperty("items")
    List<CatalogueItemImportRequest> items
) {}
