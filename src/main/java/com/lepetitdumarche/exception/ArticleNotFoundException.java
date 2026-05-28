package com.lepetitdumarche.exception;

/**
 * ArticleNotFoundException — levée si l'article est introuvable dans le catalogue vendeur.
 *
 * Déclenché avant toute tentative d'insertion en DB pour éviter la violation
 * de la contrainte NOT NULL sur negotiations.base_price (déféré F-10 de Story 1.1).
 */
public class ArticleNotFoundException extends RuntimeException {

    private final String articleId;
    private final String vendorId;

    public ArticleNotFoundException(String articleId, String vendorId) {
        super("Article not found in vendor catalogue: articleId=" + articleId + ", vendorId=" + vendorId);
        this.articleId = articleId;
        this.vendorId = vendorId;
    }

    public String getArticleId() {
        return articleId;
    }

    public String getVendorId() {
        return vendorId;
    }
}
