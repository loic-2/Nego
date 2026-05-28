package com.lepetitdumarche.config;

import com.lepetitdumarche.domain.Negotiation;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.domain.Order;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC-8, NFR-14: Price sanitization in logs.
 *
 * Validates that toString() of price-sensitive entities does NOT expose
 * price values. This is the first line of defence against price data leaks
 * in structured logs.
 *
 * If any of these tests fail, it means a developer added a price field
 * to toString() — this is a CRITICAL violation of NFR-14.
 */
class LogSanitizationTest {

    private static final Integer SENTINEL_PRICE = 999999; // unique sentinel to detect leaks

    @Test
    void negotiation_toString_doesNotExposeBasePrice() {
        Negotiation negotiation = new Negotiation();
        negotiation.setBasePrice(SENTINEL_PRICE);
        negotiation.setSuggestedPrice(SENTINEL_PRICE);
        negotiation.setMinAllowedPrice(SENTINEL_PRICE);
        negotiation.setMaxDiscount(SENTINEL_PRICE);
        negotiation.setClientId("client-test");
        negotiation.setPricingDecision("APPROVED");

        String logOutput = negotiation.toString();

        assertThat(logOutput)
                .as("NFR-14: base_price must NOT appear in Negotiation.toString()")
                .doesNotContain(SENTINEL_PRICE.toString());
        assertThat(logOutput)
                .as("NFR-14: suggested_price must NOT appear in Negotiation.toString()")
                .doesNotContain("suggestedPrice");
        assertThat(logOutput)
                .as("NFR-14: min_allowed_price must NOT appear in Negotiation.toString()")
                .doesNotContain("minAllowedPrice");
        assertThat(logOutput)
                .as("NFR-14: max_discount must NOT appear in Negotiation.toString()")
                .doesNotContain("maxDiscount");
    }

    @Test
    void vendorCatalogue_toString_doesNotExposeBasePrice() {
        VendorCatalogue catalogue = new VendorCatalogue();
        catalogue.setBasePrice(SENTINEL_PRICE);
        catalogue.setCostPrice(SENTINEL_PRICE);
        catalogue.setArticleName("Tomates");
        catalogue.setArticleId("tomates-1kg");

        String logOutput = catalogue.toString();

        assertThat(logOutput)
                .as("NFR-14: base_price must NOT appear in VendorCatalogue.toString()")
                .doesNotContain(SENTINEL_PRICE.toString());
        assertThat(logOutput)
                .as("NFR-14: cost_price must NOT appear in VendorCatalogue.toString()")
                .doesNotContain("costPrice");
        assertThat(logOutput)
                .as("NFR-14: basePrice field name must NOT appear in VendorCatalogue.toString()")
                .doesNotContain("basePrice");
    }

    @Test
    void order_toString_doesNotExposeAgreedPrice() {
        Order order = new Order();
        order.setAgreedPrice(SENTINEL_PRICE);
        order.setTotalAmount(SENTINEL_PRICE);
        order.setClientId("client-test");
        order.setStatus("PENDING");
        order.setDeliveryCity("Yaoundé");

        String logOutput = order.toString();

        assertThat(logOutput)
                .as("NFR-14: agreed_price must NOT appear in Order.toString()")
                .doesNotContain(SENTINEL_PRICE.toString());
        assertThat(logOutput)
                .as("NFR-14: totalAmount must NOT appear in Order.toString()")
                .doesNotContain("totalAmount");
        assertThat(logOutput)
                .as("NFR-14: agreedPrice field name must NOT appear in Order.toString()")
                .doesNotContain("agreedPrice");
    }

    @Test
    void negotiation_toString_containsNonSensitiveFields() {
        Negotiation negotiation = new Negotiation();
        negotiation.setClientId("client-abc");
        negotiation.setPricingDecision("APPROVED");
        negotiation.setMarginStatus("WITHIN_RANGE");
        negotiation.setLlmUsed("GEMINI");

        String logOutput = negotiation.toString();

        // Non-sensitive fields SHOULD appear
        assertThat(logOutput).contains("client-abc");
        assertThat(logOutput).contains("APPROVED");
        assertThat(logOutput).contains("WITHIN_RANGE");
    }
}
