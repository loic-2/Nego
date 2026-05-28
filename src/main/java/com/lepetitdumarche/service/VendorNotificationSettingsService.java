package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorNotificationSettings;
import com.lepetitdumarche.repository.VendorNotificationSettingsRepository;
import com.lepetitdumarche.repository.VendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * VendorNotificationSettingsService — Gestion de la configuration des rapports automatiques WhatsApp.
 *
 * FR-18: Vendor Report Configuration.
 * Garantit qu'une ligne existe toujours pour un vendeur donné (getOrCreate).
 * Pattern: la table vendor_notification_settings est créée en lazy — première
 * utilisation via le menu admin "4️⃣ Configurer les rapports" crée la ligne.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VendorNotificationSettingsService {

    private final VendorNotificationSettingsRepository settingsRepository;
    private final VendorRepository vendorRepository;

    /**
     * Récupère ou crée les paramètres de notification pour un vendeur.
     * Si aucune ligne n'existe, crée avec les valeurs par défaut (rapports désactivés).
     *
     * @param vendorId identifiant du vendeur
     * @return les paramètres existants ou nouvellement créés
     */
    @Transactional
    public VendorNotificationSettings getOrCreate(String vendorId) {
        return settingsRepository.findByVendorId(vendorId)
                .orElseGet(() -> {
                    log.info("VENDOR_NOTIF_SETTINGS_CREATE: vendorId={} (first access, defaults)", vendorId);
                    Vendor vendor = vendorRepository.findById(vendorId)
                            .orElseThrow(() -> new IllegalArgumentException("Vendor not found: " + vendorId));

                    VendorNotificationSettings settings = new VendorNotificationSettings();
                    settings.setVendor(vendor);
                    settings.setDailyReportEnabled(false);
                    settings.setDailyReportTime("07:00");
                    settings.setWeeklyReportEnabled(false);
                    settings.setWeeklyReportDay("FRIDAY");
                    settings.setWeeklyReportTime("19:00");
                    settings.setReportRecipientNumber(null);
                    settings.setUpdatedAt(LocalDateTime.now());

                    return settingsRepository.save(settings);
                });
    }

    /**
     * Sauvegarde les paramètres modifiés.
     *
     * @param settings l'entité à persister
     * @return l'entité sauvegardée
     */
    @Transactional
    public VendorNotificationSettings updateSettings(VendorNotificationSettings settings) {
        settings.touchUpdatedAt();
        log.debug("VENDOR_NOTIF_SETTINGS_UPDATE: vendorId={}, dailyEnabled={}, weeklyEnabled={}",
                settings.getVendor().getId(), settings.getDailyReportEnabled(), settings.getWeeklyReportEnabled());
        return settingsRepository.save(settings);
    }

    /**
     * Récupère les paramètres pour un vendeur, ou empty si jamais configuré.
     */
    public Optional<VendorNotificationSettings> findByVendorId(String vendorId) {
        return settingsRepository.findByVendorId(vendorId);
    }
}
