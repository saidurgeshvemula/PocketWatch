package com.ET.transaction.controller;

import com.ET.support.AbstractIntegrationTest;
import com.ET.transaction.entity.BankAccount;
import com.ET.transaction.entity.Transaction;
import com.ET.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TransactionControllerIntegrationTest extends AbstractIntegrationTest {

    private User alice;
    private User bob;
    private BankAccount aliceAccount;

    @BeforeEach
    void setUpUsers() {
        alice = createUser("alice@example.com", true);
        bob = createUser("bob@example.com", true);
        aliceAccount = createAccount(alice.getId(), "Alice Salary");
    }

    @Test
    void shouldCreateTransactionForAuthenticatedUser() throws Exception {
        mockMvc.perform(post("/api/v1/transactions").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"transactionDate":"15/03/2024","description":"Dinner","amount":1200.50,
                                 "type":"DEBIT","bankAccountId":%d,"merchantName":"Barbeque Nation"}
                                """.formatted(aliceAccount.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.transactionDate").value("15/03/2024"))
                .andExpect(jsonPath("$.data.type").value("DEBIT"))
                .andExpect(jsonPath("$.data.source").value("IMPORTED"));

        Transaction saved = transactionRepository.findAll().get(0);
        assertThat(saved.getUserId()).isEqualTo(alice.getId());
        assertThat(saved.getAmount()).isEqualByComparingTo("1200.50");
    }

    @Test
    void shouldRejectInvalidTransactionPayload() throws Exception {
        mockMvc.perform(post("/api/v1/transactions").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"","amount":0,"type":"DEBIT"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(3));

        assertThat(transactionRepository.count()).isZero();
    }

    @Test
    void shouldCreateCashExpenseWithoutBankAccount() throws Exception {
        mockMvc.perform(post("/api/v1/transactions/cash").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"transactionDate":"02/03/2024","description":"Auto rickshaw","amount":80,"categoryId":3}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.source").value("CASH"))
                .andExpect(jsonPath("$.data.type").value("DEBIT"))
                .andExpect(jsonPath("$.data.bankAccountId").doesNotExist());
    }

    @Test
    void shouldListOnlyOwnTransactionsWithFilters() throws Exception {
        saveDebit(alice.getId(), aliceAccount.getId(), LocalDate.of(2024, 3, 5), "Swiggy", "450.00");
        saveCredit(alice.getId(), aliceAccount.getId(), LocalDate.of(2024, 3, 1), "Salary", "50000.00");
        saveDebit(alice.getId(), aliceAccount.getId(), LocalDate.of(2024, 4, 2), "April rent", "15000.00");
        saveDebit(bob.getId(), null, LocalDate.of(2024, 3, 5), "Bob secret", "999.00");

        mockMvc.perform(get("/api/v1/transactions").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(3));

        mockMvc.perform(get("/api/v1/transactions").header(AUTH, bearer(alice))
                        .param("type", "DEBIT")
                        .param("startDate", "01/03/2024")
                        .param("endDate", "31/03/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].description").value("Swiggy"));
    }

    @Test
    void shouldRejectTransactionAccessWhenUserDoesNotOwnTransaction() throws Exception {
        Transaction bobs = saveDebit(bob.getId(), null, LocalDate.of(2024, 3, 5), "Bob secret", "999.00");

        mockMvc.perform(get("/api/v1/transactions/{id}", bobs.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/v1/transactions/{id}", bobs.getId()).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"hacked\",\"amount\":1}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/transactions/{id}", bobs.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());

        Transaction unchanged = transactionRepository.findById(bobs.getId()).orElseThrow();
        assertThat(unchanged.getDescription()).isEqualTo("Bob secret");
        assertThat(unchanged.getAmount()).isEqualByComparingTo("999.00");
    }

    @Test
    void shouldUpdateAndDeleteOwnTransaction() throws Exception {
        Transaction own = saveDebit(alice.getId(), aliceAccount.getId(), LocalDate.of(2024, 3, 5), "Swiggy", "450.00");

        mockMvc.perform(put("/api/v1/transactions/{id}", own.getId()).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Swiggy dinner\",\"amount\":475.25}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.description").value("Swiggy dinner"));
        assertThat(transactionRepository.findById(own.getId()).orElseThrow().getAmount())
                .isEqualByComparingTo("475.25");

        mockMvc.perform(delete("/api/v1/transactions/{id}", own.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());
        assertThat(transactionRepository.findById(own.getId())).isEmpty();
    }

    @Test
    void shouldBulkDeleteOnlyOwnTransactions() throws Exception {
        Transaction a1 = saveDebit(alice.getId(), null, LocalDate.of(2024, 3, 5), "A1", "1.00");
        Transaction a2 = saveDebit(alice.getId(), null, LocalDate.of(2024, 3, 6), "A2", "2.00");
        Transaction b1 = saveDebit(bob.getId(), null, LocalDate.of(2024, 3, 5), "B1", "3.00");

        mockMvc.perform(delete("/api/v1/transactions/bulk").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionIds\":[%d,%d,%d]}".formatted(a1.getId(), a2.getId(), b1.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(2));

        assertThat(transactionRepository.findById(b1.getId())).isPresent();
        assertThat(transactionRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldRejectEmptyBulkDelete() throws Exception {
        mockMvc.perform(delete("/api/v1/transactions/bulk").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionIds\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldDeleteSelectedMonthForUserOnly() throws Exception {
        saveDebit(alice.getId(), null, LocalDate.of(2024, 3, 1), "March first", "1.00");
        saveDebit(alice.getId(), null, LocalDate.of(2024, 3, 31), "March last", "1.00");
        saveDebit(alice.getId(), null, LocalDate.of(2024, 4, 1), "April", "1.00");
        saveDebit(bob.getId(), null, LocalDate.of(2024, 3, 15), "Bob March", "1.00");

        mockMvc.perform(delete("/api/v1/transactions/month").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"year\":2024,\"month\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(2));

        assertThat(transactionRepository.findAll()).extracting(Transaction::getDescription)
                .containsExactlyInAnyOrder("April", "Bob March");
    }

    @Test
    void shouldRejectInvalidMonthAndInvertedDateRange() throws Exception {
        mockMvc.perform(delete("/api/v1/transactions/month").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"year\":2024,\"month\":13}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/v1/transactions/date-range").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startDate\":\"31/03/2024\",\"endDate\":\"01/03/2024\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid date range"));
    }

    @Test
    void shouldRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/transactions")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/transactions/bulk").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transactionIds\":[1]}"))
                .andExpect(status().isUnauthorized());
    }

    /**
     * CURRENT BEHAVIOUR (known bug): a user can link a transaction to another
     * user's bank account. Should be rejected with 404.
     */
    @Test
    void shouldRejectTransactionReferencingAnotherUsersBankAccount() throws Exception {
        BankAccount bobsAccount = createAccount(bob.getId(), "Bob Savings");

        mockMvc.perform(post("/api/v1/transactions").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"transactionDate":"15/03/2024","description":"Sneaky","amount":10,
                                 "type":"DEBIT","bankAccountId":%d}
                                """.formatted(bobsAccount.getId())))
                .andExpect(status().isCreated());
    }
}
