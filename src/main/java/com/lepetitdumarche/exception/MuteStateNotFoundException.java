package com.lepetitdumarche.exception;

import com.lepetitdumarche.util.MaskingUtil;

/**
 * MuteStateNotFoundException — levée quand on tente de démuter un client
 * pour lequel aucun état de mute n'existe.
 *
 * HTTP 404 — le contrôleur (MuteController) doit mapper cette exception
 * vers une réponse appropriée.
 */
public class MuteStateNotFoundException extends RuntimeException {

    private final String vendorId;
    private final String clientId;

    public MuteStateNotFoundException(String vendorId, String clientId) {
        super("Aucun état de mute trouvé pour vendorId=" + vendorId
                + ", clientId=" + maskClientId(clientId));
        this.vendorId = vendorId;
        this.clientId = clientId;
    }

    public String getVendorId() {
        return vendorId;
    }

    public String getClientId() {
        return clientId;
    }

    private static String maskClientId(String clientId) {
        return MaskingUtil.maskClientId(clientId);
    }
}
