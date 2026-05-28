package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorCatalogue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface VendorCatalogueRepository extends JpaRepository<VendorCatalogue, Long> {

    /**
     * Recherche un article actif par vendeur et articleId.
     * Guard F-7 (Story 1.1 déféré): appelant DOIT vérifier articleId != null avant appel.
     */
    @Query("SELECT vc FROM VendorCatalogue vc WHERE vc.vendor.id = :vendorId " +
           "AND vc.articleId = :articleId AND vc.active = true")
    Optional<VendorCatalogue> findByVendorIdAndArticleIdAndActiveTrue(
            @Param("vendorId") String vendorId,
            @Param("articleId") String articleId);

    /**
     * Recherche un article par vendeur et articleId (indépendamment du flag active).
     * Utilisé pour l'upsert — permet de retrouver un article même désactivé.
     */
    @Query("SELECT vc FROM VendorCatalogue vc WHERE vc.vendor.id = :vendorId " +
           "AND vc.articleId = :articleId")
    Optional<VendorCatalogue> findByVendorIdAndArticleId(
            @Param("vendorId") String vendorId,
            @Param("articleId") String articleId);

    /**
     * Native upsert — INSERT ... ON CONFLICT DO UPDATE.
     * Protège contre les race conditions lors d'imports concurrents (Code Review Story 3.1).
     * Tous les champs modifiables sont inclus dans la clause UPDATE.
     */
    @Modifying
    @Query(value = "INSERT INTO vendor_catalogue " +
           "(vendor_id, article_id, article_name, base_price, cost_price, " +
           "margin_min, margin_max, stock_quantity, volume_breakpoints, " +
           "allow_oversell, max_oversell_qty, active, updated_at) " +
           "VALUES (:#{#c.vendor.id}, :#{#c.articleId}, :#{#c.articleName}, " +
           ":#{#c.basePrice}, :#{#c.costPrice}, :#{#c.marginMin}, :#{#c.marginMax}, " +
           ":#{#c.stockQuantity}, :#{#c.volumeBreakpoints}::json, " +
           ":#{#c.allowOversell}, :#{#c.maxOversellQty}, " +
           "COALESCE(:#{#c.active}, true), NOW()) " +
           "ON CONFLICT (vendor_id, article_id) DO UPDATE SET " +
           "article_name = EXCLUDED.article_name, " +
           "base_price = EXCLUDED.base_price, " +
           "cost_price = EXCLUDED.cost_price, " +
           "margin_min = EXCLUDED.margin_min, " +
           "margin_max = EXCLUDED.margin_max, " +
           "stock_quantity = EXCLUDED.stock_quantity, " +
           "volume_breakpoints = EXCLUDED.volume_breakpoints, " +
           "allow_oversell = EXCLUDED.allow_oversell, " +
           "max_oversell_qty = EXCLUDED.max_oversell_qty, " +
           "active = COALESCE(EXCLUDED.active, true), " +
           "updated_at = NOW()",
           nativeQuery = true)
    void upsertNative(@Param("c") VendorCatalogue catalogue);

    /**
     * Liste tous les articles actifs d'un vendeur.
     */
    @Query("SELECT vc FROM VendorCatalogue vc WHERE vc.vendor.id = :vendorId AND vc.active = true")
    List<VendorCatalogue> findByVendorIdAndActiveTrue(@Param("vendorId") String vendorId);
}
