package com.ET.transaction.service;

import com.ET.categorization.dto.CategorizationSource;
import com.ET.categorization.merchant.MerchantLookupService;
import com.ET.exception.BusinessException;
import com.ET.exception.ResourceNotFoundException;
import com.ET.transaction.dto.CreateCashTransactionRequest;
import com.ET.transaction.dto.CreateTransactionRequest;
import com.ET.transaction.dto.TransactionResponse;
import com.ET.transaction.dto.UpdateTransactionRequest;
import com.ET.transaction.entity.Transaction;
import com.ET.transaction.entity.TransactionSource;
import com.ET.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    private static final Long OWNER = 1L;
    private static final Long OTHER_USER = 2L;

    @Mock private TransactionRepository repository;
    @Mock private MerchantLookupService merchantLookupService;

    @InjectMocks
    private TransactionService service;

    private Transaction existing() {
        return Transaction.builder()
                .id(100L).userId(OWNER).bankAccountId(10L)
                .transactionDate(LocalDate.of(2024, 3, 15))
                .description("UPI/DR/123456789/SWIGGY").amount(new BigDecimal("450.00"))
                .type(Transaction.TransactionType.DEBIT)
                .categoryId(5L).merchantName("Swiggy")
                .categorySource(CategorizationSource.AI).categoryConfidence(80)
                .build();
    }

    private void saveReturnsArgumentWithId() {
        when(repository.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction t = inv.getArgument(0);
            if (t.getId() == null) t.setId(100L);
            return t;
        });
    }

    @Test
    void shouldCreateTransactionForAuthenticatedUser() {
        saveReturnsArgumentWithId();
        CreateTransactionRequest request = new CreateTransactionRequest(
                LocalDate.of(2024, 3, 15), "Dinner", new BigDecimal("1200.50"),
                Transaction.TransactionType.DEBIT, 5L, 10L, "Barbeque Nation", "team dinner");

        TransactionResponse response = service.create(request, OWNER);

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(repository).save(captor.capture());
        Transaction saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(OWNER);
        assertThat(saved.getSource()).isEqualTo(TransactionSource.IMPORTED);
        assertThat(saved.isRecurring()).isFalse();
        assertThat(response.amount()).isEqualByComparingTo("1200.50");
        assertThat(response.type()).isEqualTo("DEBIT");
        assertThat(response.bankAccountId()).isEqualTo(10L);
    }

    @Test
    void shouldCreateCashExpenseAsManualDebitWithoutBankAccount() {
        saveReturnsArgumentWithId();

        TransactionResponse response = service.createCashExpense(new CreateCashTransactionRequest(
                LocalDate.of(2024, 3, 2), "Auto rickshaw", new BigDecimal("80"), 3L, null), OWNER);

        assertThat(response.source()).isEqualTo("CASH");
        assertThat(response.type()).isEqualTo("DEBIT");
        assertThat(response.bankAccountId()).isNull();
        assertThat(response.categorySource()).isEqualTo("USER_OVERRIDE");
        assertThat(response.categoryConfidence()).isEqualTo(100);
    }

    @Test
    void shouldReturnOwnTransaction() {
        when(repository.findByIdAndUserId(100L, OWNER)).thenReturn(Optional.of(existing()));

        assertThat(service.getById(100L, OWNER).description()).isEqualTo("UPI/DR/123456789/SWIGGY");
    }

    @Test
    void shouldRejectTransactionAccessWhenUserDoesNotOwnTransaction() {
        when(repository.findByIdAndUserId(100L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(100L, OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void shouldRecordMerchantOverrideWhenUserChangesCategory() {
        Transaction tx = existing();
        when(repository.findByIdAndUserId(100L, OWNER)).thenReturn(Optional.of(tx));
        saveReturnsArgumentWithId();

        TransactionResponse response = service.update(100L,
                new UpdateTransactionRequest(null, null, null, null, 9L, null, null), OWNER);

        assertThat(response.categoryId()).isEqualTo(9L);
        assertThat(response.categorySource()).isEqualTo("USER_OVERRIDE");
        assertThat(response.categoryConfidence()).isEqualTo(100);
        verify(merchantLookupService).recordUserOverride("Swiggy", 9L);
    }

    @Test
    void shouldUseDescriptionAsMerchantKeyWhenMerchantNameMissing() {
        Transaction tx = existing();
        tx.setMerchantName(null);
        when(repository.findByIdAndUserId(100L, OWNER)).thenReturn(Optional.of(tx));
        saveReturnsArgumentWithId();

        service.update(100L, new UpdateTransactionRequest(null, null, null, null, 9L, null, null), OWNER);

        verify(merchantLookupService).recordUserOverride("UPI/DR/123456789/SWIGGY", 9L);
    }

    @Test
    void shouldUpdateFieldsWithoutOverrideWhenCategoryUnchanged() {
        when(repository.findByIdAndUserId(100L, OWNER)).thenReturn(Optional.of(existing()));
        saveReturnsArgumentWithId();

        TransactionResponse response = service.update(100L, new UpdateTransactionRequest(
                LocalDate.of(2024, 3, 16), "Edited", new BigDecimal("500.00"),
                Transaction.TransactionType.CREDIT, 5L, null, "note"), OWNER);

        assertThat(response.description()).isEqualTo("Edited");
        assertThat(response.amount()).isEqualByComparingTo("500.00");
        assertThat(response.type()).isEqualTo("CREDIT");
        assertThat(response.transactionDate()).isEqualTo(LocalDate.of(2024, 3, 16));
        assertThat(response.categorySource()).isEqualTo("AI");
        verifyNoInteractions(merchantLookupService);
    }

    @Test
    void shouldRejectUpdateOfAnotherUsersTransaction() {
        when(repository.findByIdAndUserId(100L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(100L,
                new UpdateTransactionRequest(null, "hacked", null, null, null, null, null), OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
        verify(merchantLookupService, never()).recordUserOverride(anyString(), anyLong());
    }

    @Test
    void shouldDeleteOwnTransaction() {
        Transaction tx = existing();
        when(repository.findByIdAndUserId(100L, OWNER)).thenReturn(Optional.of(tx));

        service.delete(100L, OWNER);

        verify(repository).delete(tx);
    }

    @Test
    void shouldRejectDeletionOfAnotherUsersTransaction() {
        when(repository.findByIdAndUserId(100L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(100L, OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).delete(any());
    }

    @Test
    void shouldRejectBulkDeleteWithNoIds() {
        assertThatThrownBy(() -> service.deleteSelected(List.of(), OWNER))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.deleteSelected(null, OWNER))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void shouldScopeBulkDeleteToRequestingUser() {
        when(repository.deleteSelected(OWNER, List.of(1L, 2L, 3L))).thenReturn(2);

        assertThat(service.deleteSelected(List.of(1L, 2L, 3L), OWNER)).isEqualTo(2);
    }

    @Test
    void shouldDeleteWholeCalendarMonthIncludingLeapDay() {
        when(repository.deleteByDateRange(OWNER, LocalDate.of(2024, 2, 1), LocalDate.of(2024, 2, 29)))
                .thenReturn(4);

        assertThat(service.deleteByMonth(2024, 2, OWNER)).isEqualTo(4);
    }

    @Test
    void shouldRejectDateRangeWhereStartIsAfterEnd() {
        assertThatThrownBy(() -> service.deleteByDateRange(
                LocalDate.of(2024, 3, 31), LocalDate.of(2024, 3, 1), OWNER))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Invalid date range");
        verifyNoInteractions(repository);
    }
}
