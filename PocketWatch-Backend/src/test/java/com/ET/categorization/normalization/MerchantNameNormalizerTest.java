package com.ET.categorization.normalization;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MerchantNameNormalizerTest {

    private final MerchantNameNormalizer normalizer = new MerchantNameNormalizer();

    @Test
    void shouldUppercaseAndStripPunctuationAndSpaces() {
        assertThat(normalizer.normalize("Swiggy Pvt. Ltd.")).isEqualTo("SWIGGYPVTLTD");
    }

    @Test
    void shouldNormalizeAmazonMerchantNameVariantsToSameKey() {
        assertThat(normalizer.normalize("amazon.in")).isEqualTo("AMAZONIN");
        assertThat(normalizer.normalize("AMAZON IN")).isEqualTo("AMAZONIN");
        assertThat(normalizer.normalize("Amazon-In")).isEqualTo("AMAZONIN");
    }

    @Test
    void shouldRemoveDiacritics() {
        assertThat(normalizer.normalize("Café Coffee Day")).isEqualTo("CAFECOFFEEDAY");
    }

    @Test
    void shouldReturnEmptyStringForNullBlankOrSymbolOnlyInput() {
        assertThat(normalizer.normalize(null)).isEmpty();
        assertThat(normalizer.normalize("  ")).isEmpty();
        assertThat(normalizer.normalize("***")).isEmpty();
    }
}
