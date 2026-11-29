package com.ET.transaction.service;

import com.ET.exception.ResourceNotFoundException;
import com.ET.transaction.dto.BankAccountResponse;
import com.ET.transaction.dto.CreateBankAccountRequest;
import com.ET.transaction.dto.UpdateBankAccountRequest;
import com.ET.transaction.entity.BankAccount;
import com.ET.transaction.repository.BankAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BankAccountServiceTest {

    private static final Long OWNER = 1L;
    private static final Long OTHER_USER = 2L;

    @Mock
    private BankAccountRepository repository;

    @InjectMocks
    private BankAccountService service;

    private BankAccount account() {
        return BankAccount.builder()
                .id(10L).userId(OWNER).nickname("Salary").bankName("HDFC")
                .accountNumberMasked("********1111")
                .accountType(BankAccount.AccountType.SAVINGS)
                .build();
    }

    private void saveReturnsArgumentWithId() {
        when(repository.save(any(BankAccount.class))).thenAnswer(inv -> {
            BankAccount a = inv.getArgument(0);
            if (a.getId() == null) a.setId(10L);
            return a;
        });
    }

    @Test
    void shouldCreateAccountForUserAndMaskAccountNumber() {
        saveReturnsArgumentWithId();

        BankAccountResponse response = service.create(
                new CreateBankAccountRequest("Salary", "HDFC", "123456789012", BankAccount.AccountType.SAVINGS),
                OWNER);

        assertThat(response.accountNumberMasked()).isEqualTo("********9012");
        assertThat(response.nickname()).isEqualTo("Salary");

        ArgumentCaptor<BankAccount> captor = ArgumentCaptor.forClass(BankAccount.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(OWNER);
        assertThat(captor.getValue().getCurrency()).isEqualTo("INR");
    }

    @Test
    void shouldKeepShortAccountNumberAndAllowMissingNumber() {
        saveReturnsArgumentWithId();

        BankAccountResponse shortNumber = service.create(
                new CreateBankAccountRequest("Wallet", "SBI", "1234", BankAccount.AccountType.CHECKING), OWNER);
        BankAccountResponse noNumber = service.create(
                new CreateBankAccountRequest("Card", "ICICI", null, BankAccount.AccountType.CREDIT_CARD), OWNER);

        assertThat(shortNumber.accountNumberMasked()).isEqualTo("1234");
        assertThat(noNumber.accountNumberMasked()).isNull();
    }

    @Test
    void shouldReturnOnlyAccountsOfRequestingUser() {
        when(repository.findByUserIdOrderByCreatedAtDesc(OWNER)).thenReturn(List.of(account()));

        List<BankAccountResponse> result = service.getAllByUser(OWNER);

        assertThat(result).extracting(BankAccountResponse::id).containsExactly(10L);
    }

    @Test
    void shouldRejectAccessToAnotherUsersAccount() {
        when(repository.findByIdAndUserId(10L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(10L, OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("10");
    }

    @Test
    void shouldUpdateOwnAccount() {
        BankAccount existing = account();
        when(repository.findByIdAndUserId(10L, OWNER)).thenReturn(Optional.of(existing));
        saveReturnsArgumentWithId();

        BankAccountResponse response = service.update(10L,
                new UpdateBankAccountRequest("Primary", "HDFC Bank", "999988887777", BankAccount.AccountType.CHECKING),
                OWNER);

        assertThat(response.nickname()).isEqualTo("Primary");
        assertThat(response.bankName()).isEqualTo("HDFC Bank");
        assertThat(response.accountType()).isEqualTo(BankAccount.AccountType.CHECKING);
        assertThat(response.accountNumberMasked()).isEqualTo("********7777");
    }

    @Test
    void shouldKeepExistingMaskedNumberWhenUpdateOmitsIt() {
        when(repository.findByIdAndUserId(10L, OWNER)).thenReturn(Optional.of(account()));
        saveReturnsArgumentWithId();

        BankAccountResponse response = service.update(10L,
                new UpdateBankAccountRequest("Primary", "HDFC", null, BankAccount.AccountType.SAVINGS), OWNER);

        assertThat(response.accountNumberMasked()).isEqualTo("********1111");
    }

    @Test
    void shouldRejectUpdateOfAnotherUsersAccount() {
        when(repository.findByIdAndUserId(10L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(10L,
                new UpdateBankAccountRequest("Hacked", "X", null, BankAccount.AccountType.SAVINGS), OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void shouldDeleteOwnAccount() {
        BankAccount existing = account();
        when(repository.findByIdAndUserId(10L, OWNER)).thenReturn(Optional.of(existing));

        service.delete(10L, OWNER);

        verify(repository).delete(existing);
    }

    @Test
    void shouldRejectDeletionOfAnotherUsersAccount() {
        when(repository.findByIdAndUserId(10L, OTHER_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(10L, OTHER_USER))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).delete(any());
    }
}
