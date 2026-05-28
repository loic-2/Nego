-- ================================================================
-- Données synthétiques — Catalogue vendeur pilote (Story 3.1, AC-4)
-- ================================================================
-- Objectif : Permettre à l'Epic 4 (Gestion des Commandes) de
--            démarrer en parallèle sans attendre le catalogue réel.
--
-- 18 articles réalistes marché camerounais.
-- Volume breakpoints pour articles à fort volume.
-- Configuration oversell cohérente.
--
-- Usage:
--   psql -h localhost -U lepetit -d lepetit -f synthetic-catalogue.sql
--   Ou via le endpoint POST /api/v1/admin/catalogue/import
-- ================================================================

-- Vendor synthétique
INSERT INTO vendors (id, business_name, primary_city, service_cities, status, created_at)
VALUES ('vendor_synthetic', 'Chez Mami Ngoh (TEST)', 'Yaoundé',
        '["Yaoundé", "Douala", "Bafoussam"]', 'ACTIVE', NOW())
ON CONFLICT (id) DO NOTHING;

-- Vendor phone numbers
INSERT INTO vendor_phone_numbers (vendor_id, phone_number, is_primary, is_admin, created_at)
VALUES ('vendor_synthetic', '+237670000001', true, true, NOW())
ON CONFLICT DO NOTHING;

-- ================================================================
-- CATALOGUE : 18 articles
-- ================================================================

-- 1. Riz 25kg (fort volume, oversell activé)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'riz_25kg', 'Riz 25kg', 12500, 11000,
    8.0, 15.0, 200,
    '[{"qty": 5, "discount": 2}, {"qty": 20, "discount": 5}, {"qty": 50, "discount": 8}]',
    true, 10, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    volume_breakpoints = EXCLUDED.volume_breakpoints,
    allow_oversell = EXCLUDED.allow_oversell,
    max_oversell_qty = EXCLUDED.max_oversell_qty,
    updated_at = NOW();

-- 2. Riz 5kg
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'riz_5kg', 'Riz 5kg', 2800, 2400,
    5.0, 12.0, 150,
    NULL,
    false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 3. Tomate (caisse) — oversell activé
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'tomate_caisse', 'Tomate (caisse)', 3500, 2800,
    10.0, 20.0, 80,
    '[{"qty": 10, "discount": 3}, {"qty": 50, "discount": 7}]',
    true, 20, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    volume_breakpoints = EXCLUDED.volume_breakpoints,
    allow_oversell = EXCLUDED.allow_oversell,
    max_oversell_qty = EXCLUDED.max_oversell_qty,
    updated_at = NOW();

-- 4. Huile de palme 5L — oversell activé
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'huile_palme_5L', 'Huile de palme 5L', 6500, 5500,
    8.0, 15.0, 45,
    NULL,
    true, 5, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    allow_oversell = EXCLUDED.allow_oversell,
    max_oversell_qty = EXCLUDED.max_oversell_qty,
    updated_at = NOW();

-- 5. Oignon (sac 25kg)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'oignon_sac', 'Oignon (sac 25kg)', 18000, 15000,
    8.0, 15.0, 30,
    '[{"qty": 5, "discount": 3}, {"qty": 15, "discount": 7}]',
    false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    volume_breakpoints = EXCLUDED.volume_breakpoints,
    updated_at = NOW();

-- 6. Sucre 1kg
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'sucre_1kg', 'Sucre 1kg', 900, 750,
    3.0, 8.0, 500, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 7. Lait en poudre 500g
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'lait_poudre_500g', 'Lait en poudre 500g', 1500, 1200,
    5.0, 10.0, 200, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 8. Pain de mie
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'pain_mie', 'Pain de mie', 400, 300,
    5.0, 10.0, 100, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 9. Café moulu 250g
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'cafe_250g', 'Café moulu 250g', 2200, 1800,
    10.0, 18.0, 75, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 10. Spaghetti (carton) — oversell activé
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'spaghetti_carton', 'Spaghetti (carton)', 4500, 3800,
    5.0, 12.0, 60,
    NULL,
    true, 15, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    allow_oversell = EXCLUDED.allow_oversell,
    max_oversell_qty = EXCLUDED.max_oversell_qty,
    updated_at = NOW();

-- 11. Sardine (boîte)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'sardine_boite', 'Sardine (boîte)', 350, 270,
    3.0, 10.0, 1000, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 12. Concentré de tomate
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'concentre_tomate', 'Concentré de tomate', 250, 200,
    5.0, 10.0, 800, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 13. Huile végétale 1L
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'huile_vegetale_1L', 'Huile végétale 1L', 1200, 1000,
    5.0, 12.0, 300, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 14. Sel de cuisine 1kg
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'sel_1kg', 'Sel de cuisine 1kg', 500, 400,
    3.0, 8.0, 600, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 15. Pâte d'arachide 500g
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'pate_arachide_500g', 'Pâte d''arachide 500g', 1800, 1500,
    8.0, 15.0, 90, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 16. Plantain (régime)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'plantain_regime', 'Plantain (régime)', 12000, 9500,
    8.0, 18.0, 25, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 17. Poisson fumé (lot)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'poisson_fume', 'Poisson fumé (lot)', 2500, 2000,
    10.0, 20.0, 40, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- 18. Eau minérale (pack 6)
INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price,
    margin_min, margin_max, stock_quantity, volume_breakpoints, allow_oversell, max_oversell_qty, active, updated_at)
VALUES ('vendor_synthetic', 'eau_minerale_pack', 'Eau minérale (pack 6)', 3000, 2400,
    10.0, 20.0, 120, NULL, false, 0, true, NOW())
ON CONFLICT (vendor_id, article_id) DO UPDATE SET
    article_name = EXCLUDED.article_name,
    base_price = EXCLUDED.base_price,
    cost_price = EXCLUDED.cost_price,
    updated_at = NOW();

-- ================================================================
-- PERSONA SYNTHÉTIQUE
-- ================================================================
INSERT INTO vendor_personas (vendor_id, tone_baseline,
    warmth_level_street_market, warmth_level_b2b, warmth_level_youth,
    negotiation_tactics, updated_at)
VALUES ('vendor_synthetic', 'professional',
    4, 3, 4,
    '["scarcity", "loyalty", "alternatives"]',
    NOW())
ON CONFLICT (vendor_id) DO UPDATE SET
    warmth_level_street_market = EXCLUDED.warmth_level_street_market,
    warmth_level_b2b = EXCLUDED.warmth_level_b2b,
    warmth_level_youth = EXCLUDED.warmth_level_youth,
    negotiation_tactics = EXCLUDED.negotiation_tactics,
    updated_at = NOW();
