package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * VendorNotificationSettings — Configuration des rapports automatiques WhatsApp par vendeur.
 *
 * FR-18: Vendor Report Configuration
 * UX-DR-5: vendor_notification_settings table schema
 * UX-DR-8: Report Recipient Configuration
 *
 * Une seule ligne par vendeur (vendor_id UNIQUE).
 * Si aucune ligne n'existe, le service crée une ligne avec les valeurs par défaut (rapports désactivés).
 * Toute modification invalide Redis immédiatement (H18 — Config parity Web ↔ WhatsApp).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_notification_settings")
public class VendorNotificationSettings {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false, unique = true)
    private Vendor vendor;

    // ── Rapport journalier ──
    @Column(name = "daily_report_enabled", nullable = false)
    private Boolean dailyReportEnabled = false;

    @Column(name = "daily_report_time", length = 5)
    private String dailyReportTime = "07:00";  // format 'HH:MM'

    // ── Rapport hebdomadaire ──
    @Column(name = "weekly_report_enabled", nullable = false)
    private Boolean weeklyReportEnabled = false;

    @Column(name = "weekly_report_day", length = 10)
    private String weeklyReportDay = "FRIDAY";  // 'MONDAY'..'SUNDAY'

    @Column(name = "weekly_report_time", length = 5)
    private String weeklyReportTime = "19:00";

    // ── Destinataire ──
    // NULL = utilise vendor_phone_numbers WHERE is_primary = true
    @Column(name = "report_recipient_number", length = 20)
    private String reportRecipientNumber;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @PreUpdate
    @PrePersist
    public void touchUpdatedAt() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * Retourne le numéro destinataire effectif :
     * - Si reportRecipientNumber est défini → ce numéro
     * - Sinon → null (le service appelant utilisera le numéro principal du shop)
     */
    public String getEffectiveRecipientNumber() {
        return (reportRecipientNumber != null && !reportRecipientNumber.isBlank())
                ? reportRecipientNumber
                : null;
    }

    /**
     * Affiche le numéro destinataire de façon masquée (4 derniers chiffres visibles).
     */
    public String getMaskedRecipientNumber() {
        if (reportRecipientNumber == null || reportRecipientNumber.isBlank()) {
            return null;
        }
        if (reportRecipientNumber.length() <= 4) {
            return "****";
        }
        return "***" + reportRecipientNumber.substring(reportRecipientNumber.length() - 4);
    }

    @Override
    public String toString() {
        return "VendorNotificationSettings{id=" + id
                + ", dailyEnabled=" + dailyReportEnabled + ", dailyTime=" + dailyReportTime
                + ", weeklyEnabled=" + weeklyReportEnabled + ", weeklyDay=" + weeklyReportDay + "}";
    }
}
