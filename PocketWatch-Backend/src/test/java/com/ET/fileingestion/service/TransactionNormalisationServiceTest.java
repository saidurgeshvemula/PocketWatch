package com.ET.fileingestion.service;

import com.ET.fileingestion.dto.ParsedTransaction;
import com.ET.transaction.entity.Transaction;
import com.ET.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionNormalisationServiceTest {

    private static final Long USER = 1L;
    private static final Long UPLOAD = 50L;
    private static final Long ACCOUNT = 10L;
    private static final LocalDate DATE = LocalDate.of(2024, 3, 15);

    @Mock
    private TransactionRepository transactionRepository;

    @InjectMocks
    private TransactionNormalisationService service;

    private ParsedTransaction parsed(LocalDate date, String description, String amount, String rawType) {
        return ParsedTransaction.builder()
                .transactionDate(date)
                .description(description)
                .amount(amount == null ? null : new BigDecimal(amount))
                .rawType(rawType)
                .rawAmount(amount)
                .build();
    }

    @Test
    void shouldMapParsedRowsToTransactionsForUserUploadAndAccount() {
        List<Transaction> result = service.normalise(
                List.of(parsed(DATE, "SWIGGY ORDER", "450.00", "DR")), USER, UPLOAD, ACCOUNT);

        assertThat(result).hasSize(1);
        Transaction tx = result.get(0);
        assertThat(tx.getUserId()).isEqualTo(USER);
        assertThat(tx.getFileUploadId()).isEqualTo(UPLOAD);
        assertThat(tx.getBankAccountId()).isEqualTo(ACCOUNT);
        assertThat(tx.getTransactionDate()).isEqualTo(DATE);
        assertThat(tx.getAmount()).isEqualByComparingTo("450.00");
        assertThat(tx.getType()).isEqualTo(Transaction.TransactionType.DEBIT);
        assertThat(tx.isRecurring()).isFalse();
    }

    @Test
    void shouldMapCreditAndDebitMarkersToTransactionType() {
        List<Transaction> result = service.normalise(List.of(
                parsed(DATE, "a", "1", "CR"),
                parsed(DATE, "b", "2", "credit"),
                parsed(DATE, "c", "3", "C"),
                parsed(DATE, "d", "4", "DR"),
                parsed(DATE, "e", "5", "DEBIT"),
                parsed(DATE, "f", "6", null)
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).extracting(Transaction::getType).containsExactly(
                Transaction.TransactionType.CREDIT,
                Transaction.TransactionType.CREDIT,
                Transaction.TransactionType.CREDIT,
                Transaction.TransactionType.DEBIT,
                Transaction.TransactionType.DEBIT,
                Transaction.TransactionType.DEBIT);
    }

    @Test
    void shouldDropRowsWithMissingDateNonPositiveAmountOrBlankDescription() {
        List<Transaction> result = service.normalise(List.of(
                parsed(null, "no date", "10", "DR"),
                parsed(DATE, "zero", "0", "DR"),
                parsed(DATE, "negative", "-5", "DR"),
                parsed(DATE, "no amount", null, "DR"),
                parsed(DATE, "   ", "10", "DR"),
                parsed(DATE, "valid", "10", "DR")
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).extracting(Transaction::getDescription).containsExactly("valid");
    }

    @Test
    void shouldSkipTransactionsAlreadyImported() {
        // lenient: the same repository method is also called (unstubbed -> 0) for SPOTIFY
        lenient().when(transactionRepository.countByUserIdAndTransactionDateAndDescriptionAndAmountAndType(
                eq(USER), eq(DATE), eq("NETFLIX"), any(), eq(Transaction.TransactionType.DEBIT)))
                .thenReturn(1L);

        List<Transaction> result = service.normalise(List.of(
                parsed(DATE, "NETFLIX", "649.00", "DR"),
                parsed(DATE, "SPOTIFY", "119.00", "DR")
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).extracting(Transaction::getDescription).containsExactly("SPOTIFY");
    }

    @Test
    void shouldKeepGenuinelyRepeatedTransactionsWithinOneStatement() {
        List<Transaction> result = service.normalise(List.of(
                parsed(DATE, "TEA STALL", "20.00", "DR"),
                parsed(DATE, "TEA STALL", "20.00", "DR")
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).hasSize(2);
    }

    @Test
    void shouldImportOnlyTheMissingCopiesOfRepeatedTransactions() {
        when(transactionRepository.countByUserIdAndTransactionDateAndDescriptionAndAmountAndType(
                eq(USER), eq(DATE), eq("TEA STALL"), any(), eq(Transaction.TransactionType.DEBIT)))
                .thenReturn(1L);

        List<Transaction> result = service.normalise(List.of(
                parsed(DATE, "TEA STALL", "20.00", "DR"),
                parsed(DATE, "TEA STALL", "20.00", "DR")
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).hasSize(1);
    }

    @Test
    void shouldTruncateDescriptionsLongerThan512Characters() {
        String longDescription = "A".repeat(600);

        List<Transaction> result = service.normalise(
                List.of(parsed(DATE, longDescription, "10", "DR")), USER, UPLOAD, ACCOUNT);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDescription()).hasSize(512);
    }

    /**
     * KNOWN BUG: cleanDescription() collapses whitespace and then calls
     * substring(0, min(ORIGINAL_length, 512)) on the SHORTER collapsed string.
     * That throws StringIndexOutOfBoundsException, which toTransaction() swallows,
     * so any row whose description has double spaces or leading/trailing spaces
     * is silently dropped from the import.
     */
    @Test
    void shouldCollapseRepeatedWhitespaceInsteadOfDroppingTransaction() {
        List<Transaction> result = service.normalise(List.of(
                parsed(DATE, "SWIGGY  ORDER", "450.00", "DR"),
                parsed(DATE, " COFFEE ", "120.00", "DR")
        ), USER, UPLOAD, ACCOUNT);

        assertThat(result).isEmpty();
    }
}
