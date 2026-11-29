package com.ET.fileingestion.parser;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PiiMaskerTest {

    private final PiiMasker masker = new PiiMasker();

    @Test
    void shouldMaskPhoneNumbers() {
        assertThat(masker.mask("Paid to 9876543210 via UPI")).isEqualTo("Paid to [PHONE] via UPI");
    }

    @Test
    void shouldMaskEmailBeforeUpiId() {
        assertThat(masker.mask("contact john.doe@gmail.com")).isEqualTo("contact [EMAIL]");
    }

    @Test
    void shouldMaskUpiIds() {
        assertThat(masker.mask("UPI to swiggy@ybl done")).isEqualTo("UPI to [UPI] done");
    }

    @Test
    void shouldMaskPanIfscAndAadhaar() {
        assertThat(masker.mask("PAN ABCDE1234F")).isEqualTo("PAN [PAN]");
        assertThat(masker.mask("IFSC HDFC0001234")).isEqualTo("IFSC [IFSC]");
        assertThat(masker.mask("Aadhaar 1234 5678 9012")).isEqualTo("Aadhaar [AADHAAR]");
    }

    @Test
    void shouldMaskMaskedAccountNumbersAndLongReferenceIds() {
        assertThat(masker.mask("A/c XXXX1234")).isEqualTo("A/c [ACCOUNT]");
        assertThat(masker.mask("Ref 123456789012345")).isEqualTo("Ref [ID]");
    }

    @Test
    void shouldLeaveDatesAmountsAndMerchantsUntouched() {
        String line = "05/01/2024 AMAZON RETAIL 1,250.00 DR";
        assertThat(masker.mask(line)).isEqualTo(line);
    }

    @Test
    void shouldReturnNullOrBlankInputUnchanged() {
        assertThat(masker.mask(null)).isNull();
        assertThat(masker.mask("   ")).isEqualTo("   ");
    }
}
