package com.trippulse.supplier.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OfferTest {

    static final Instant START = Instant.parse("2026-12-07T15:00:00Z");
    static final Instant END = Instant.parse("2026-12-07T18:00:00Z");

    @Test
    void offerIdDescribesTheOfferAndDecodesBack() {
        Offer offer = Offer.of(SupplierType.TOUR, "TOUR-FCO-VATICAN", "Vatican", "FCO", START, END);

        Offer.Key key = Offer.decode(offer.offerId());

        assertThat(key).isEqualTo(new Offer.Key(SupplierType.TOUR, "TOUR-FCO-VATICAN", "FCO", START, END));
        assertThat(offer.offerId()).startsWith("OFR_").doesNotContain("=", "+", "/");
    }

    @Test
    void sameOfferAlwaysGetsTheSameId() {
        assertThat(Offer.of(SupplierType.HOTEL, "H1", "a", "FCO", START, END).offerId())
                .isEqualTo(Offer.of(SupplierType.HOTEL, "H1", "another name", "FCO", START, END).offerId())
                .isNotEqualTo(Offer.of(SupplierType.HOTEL, "H1", "a", "FCO", START, END.plusSeconds(1)).offerId());
    }

    @Test
    void anIdThatDoesNotMatchItsOfferIsRejected() {
        String other = Offer.of(SupplierType.HOTEL, "H2", "b", "FCO", START, END).offerId();

        assertThatThrownBy(() -> new Offer(other, SupplierType.HOTEL, "H1", "a", "FCO", START, END))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedIdsAreRejected() {
        assertThatThrownBy(() -> Offer.decode("nope")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Offer.decode("OFR_!!!")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Offer.decode("OFR_" + java.util.Base64.getUrlEncoder().encodeToString("X|a|b|1|2".getBytes())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void windowMustNotBeEmpty() {
        assertThatThrownBy(() -> Offer.of(SupplierType.TOUR, "T", "t", "FCO", START, START))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
