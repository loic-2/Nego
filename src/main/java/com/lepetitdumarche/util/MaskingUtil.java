package com.lepetitdumarche.util;

/**
 * MaskingUtil — utilitaires de masquage de données sensibles (NFR-14).
 *
 * Centralise le masquage des numéros de téléphone pour garantir
 * une implémentation cohérente dans tous les logs et erreurs.
 */
public final class MaskingUtil {

    private MaskingUtil() {
        // Utility class — pas d'instanciation
    }

    /**
     * Masque un numéro de téléphone WhatsApp pour les logs.
     * Format: "+237XXXXX1234"
     *
     * @param clientId l'identifiant WhatsApp complet (format +237XXXXXXXXX@s.whatsapp.net)
     * @return version masquée (ex: "+237670XXXXX@s.whatsapp.net" → "+237670XXXXX1234")
     */
    public static String maskClientId(String clientId) {
        if (clientId == null || clientId.length() < 8) return "***";
        // Conserver les 7 premiers caractères + "XXXX" + les 4 derniers
        String atPart = "";
        int atIndex = clientId.indexOf('@');
        if (atIndex > 0) {
            atPart = clientId.substring(atIndex);
            clientId = clientId.substring(0, atIndex);
        }
        int keepStart = Math.min(7, clientId.length() - 4);
        int keepEnd = clientId.length() - 4;
        if (keepStart >= keepEnd) {
            // Trop court pour masquer élégamment
            return clientId + "XXXX" + atPart;
        }
        return clientId.substring(0, keepStart)
                + "XXXX"
                + clientId.substring(keepEnd)
                + atPart;
    }
}
