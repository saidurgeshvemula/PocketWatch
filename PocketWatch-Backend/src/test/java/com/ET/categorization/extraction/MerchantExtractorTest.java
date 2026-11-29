package com.ET.categorization.extraction;

import com.ET.categorization.dto.ExtractedMerchantInfo;
import com.ET.categorization.dto.PaymentMode;
import com.ET.transaction.entity.Transaction.TransactionType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MerchantExtractorTest {

    private final MerchantExtractor extractor = new MerchantExtractor();

    @Test
    void shouldExtractMerchantBankAndDirectionFromUpiDebit() {
        ExtractedMerchantInfo info = extractor.extract("UPI/DR/412345678901/SWIGGY/YESB/swiggy@ybl/Payment");

        assertThat(info.merchantFound()).isTrue();
        assertThat(info.merchantRaw()).isEqualTo("SWIGGY");
        assertThat(info.paymentMode()).isEqualTo(PaymentMode.UPI);
        assertThat(info.bankCode()).isEqualTo("YES");
        assertThat(info.direction()).isEqualTo(TransactionType.DEBIT);
    }

    @Test
    void shouldExtractPayeeFromUpiCredit() {
        ExtractedMerchantInfo info = extractor.extract("UPI/CR/412345678902/RAHUL KUMAR/HDFC/rahul@okhdfc");

        assertThat(info.merchantRaw()).isEqualTo("RAHUL KUMAR");
        assertThat(info.direction()).isEqualTo(TransactionType.CREDIT);
        assertThat(info.bankCode()).isEqualTo("HDFC");
    }

    @Test
    void shouldExtractMerchantFromNeftDescription() {
        ExtractedMerchantInfo info = extractor.extract("NEFT-HDFC0001234-ACME CORP PVT LTD-SALARY");

        assertThat(info.merchantRaw()).isEqualTo("ACME CORP PVT LTD");
        assertThat(info.paymentMode()).isEqualTo(PaymentMode.NEFT);
        assertThat(info.bankCode()).isEqualTo("HDFC");
        assertThat(info.direction()).isNull();
    }

    @Test
    void shouldExtractMerchantFromPosAndStripReferenceNumbers() {
        ExtractedMerchantInfo info = extractor.extract("POS AMAZON RETAIL INDIA 123456");

        assertThat(info.merchantRaw()).isEqualTo("AMAZON RETAIL INDIA");
        assertThat(info.paymentMode()).isEqualTo(PaymentMode.POS);
        assertThat(info.direction()).isEqualTo(TransactionType.DEBIT);
    }

    @Test
    void shouldMapAtmAndFastagToFixedMerchants() {
        ExtractedMerchantInfo atm = extractor.extract("ATM WDL/HYDERABAD MAIN/123456");
        ExtractedMerchantInfo fastag = extractor.extract("FASTAG RECHARGE 123456");

        assertThat(atm.merchantRaw()).isEqualTo("ATM Withdrawal");
        assertThat(atm.paymentMode()).isEqualTo(PaymentMode.ATM);
        assertThat(fastag.merchantRaw()).isEqualTo("FASTag Toll");
        assertThat(fastag.paymentMode()).isEqualTo(PaymentMode.FASTAG);
    }

    @Test
    void shouldExtractMandateBeneficiaryFromNach() {
        ExtractedMerchantInfo info = extractor.extract("NACH/HDFC LIFE INSURANCE/987654");

        assertThat(info.merchantRaw()).isEqualTo("HDFC LIFE INSURANCE");
        assertThat(info.paymentMode()).isEqualTo(PaymentMode.NACH);
    }

    @Test
    void shouldReportNotFoundForUnstructuredDescription() {
        ExtractedMerchantInfo info = extractor.extract("Monthly maintenance charges");

        assertThat(info.merchantFound()).isFalse();
        assertThat(info.merchantRaw()).isNull();
        assertThat(info.paymentMode()).isEqualTo(PaymentMode.UNKNOWN);
        assertThat(info.cleanedDescription()).isEqualTo("Monthly maintenance charges");
    }

    @Test
    void shouldReportNotFoundWhenUpiHasOnlyNumericTokens() {
        assertThat(extractor.extract("UPI/DR/412345678901/123456").merchantFound()).isFalse();
    }

    @Test
    void shouldHandleNullAndBlankDescriptions() {
        assertThat(extractor.extract(null).merchantFound()).isFalse();
        assertThat(extractor.extract("  ").merchantFound()).isFalse();
    }
}
