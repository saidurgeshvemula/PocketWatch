package com.ET.analytics.controller;

import com.ET.category.entity.Category;
import com.ET.support.AbstractIntegrationTest;
import com.ET.support.TestTransactions;
import com.ET.transaction.entity.BankAccount;
import com.ET.transaction.entity.Transaction;
import com.ET.transaction.entity.TransactionSource;
import com.ET.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.hamcrest.Matchers.closeTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalyticsControllerIntegrationTest extends AbstractIntegrationTest {

    private User alice;
    private User bob;
    private BankAccount salary;
    private BankAccount card;
    private Long foodId;
    private Long shoppingId;

    @BeforeEach
    void seed() {
        alice = createUser("alice@example.com", true);
        bob = createUser("bob@example.com", true);
        salary = createAccount(alice.getId(), "Salary");
        card = createAccount(alice.getId(), "Card");
        foodId = categoryRepository.save(Category.builder().name("Food & Dining").isSystem(true).build()).getId();
        shoppingId = categoryRepository.save(Category.builder().name("Shopping").isSystem(true).build()).getId();

        saveCredit(alice.getId(), salary.getId(), LocalDate.of(2024, 3, 1), "Salary", "1000.00");
        save(alice.getId(), salary.getId(), LocalDate.of(2024, 3, 5), "200.00", foodId, "Swiggy");
        save(alice.getId(), card.getId(), LocalDate.of(2024, 3, 9), "100.00", shoppingId, "Amazon");
        save(alice.getId(), salary.getId(), LocalDate.of(2024, 4, 2), "5000.00", foodId, "Swiggy"); // other month
        // Bob's data must never show up in Alice's analytics
        saveCredit(bob.getId(), null, LocalDate.of(2024, 3, 1), "Bob salary", "99999.00");
        save(bob.getId(), null, LocalDate.of(2024, 3, 3), "88888.00", foodId, "Swiggy");
    }

    private void save(Long userId, Long accountId, LocalDate date, String amount, Long categoryId, String merchant) {
        transactionRepository.save(TestTransactions.tx(userId, accountId, date, merchant + " purchase", amount,
                Transaction.TransactionType.DEBIT, categoryId, merchant, TransactionSource.IMPORTED));
    }

    @Test
    void shouldReturnMonthlyExpenseSummaryForAuthenticatedUserOnly() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/summary").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.month").value("2024-03"))
                .andExpect(jsonPath("$.data.totalIncome").value(closeTo(1000.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.totalExpenses").value(closeTo(300.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.netSavings").value(closeTo(700.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.transactionCount").value(3));
    }

    @Test
    void shouldReturnAccountSpecificSummary() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/summary").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024")
                        .param("bankAccountId", String.valueOf(card.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalIncome").value(closeTo(0.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.totalExpenses").value(closeTo(100.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.transactionCount").value(1));
    }

    @Test
    void shouldNotExposeOtherUsersDataThroughTheirAccountId() throws Exception {
        BankAccount bobsAccount = createAccount(bob.getId(), "Bob account");
        saveDebit(bob.getId(), bobsAccount.getId(), LocalDate.of(2024, 3, 10), "Bob only", "12345.00");

        mockMvc.perform(get("/api/v1/analytics/summary").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024")
                        .param("bankAccountId", String.valueOf(bobsAccount.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalExpenses").value(closeTo(0.0, 0.001), Double.class))
                .andExpect(jsonPath("$.data.transactionCount").value(0));
    }

    @Test
    void shouldReturnCategoryBreakdownWithPercentages() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/by-category").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].categoryName").value("Food & Dining"))
                .andExpect(jsonPath("$.data[0].percentage").value(closeTo(66.67, 0.01), Double.class))
                .andExpect(jsonPath("$.data[1].categoryName").value("Shopping"))
                .andExpect(jsonPath("$.data[1].percentage").value(closeTo(33.33, 0.01), Double.class));
    }

    @Test
    void shouldReturnTopMerchantsForSelectedRange() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/top-merchants").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].merchantName").value("Swiggy"))
                .andExpect(jsonPath("$.data[0].totalAmount").value(closeTo(200.0, 0.001), Double.class));
    }

    @Test
    void shouldReflectNewTransactionsAfterCacheEviction() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/summary").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024"))
                .andExpect(jsonPath("$.data.transactionCount").value(3));

        mockMvc.perform(post("/api/v1/transactions").header(AUTH, bearer(alice))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"transactionDate":"20/03/2024","description":"Movie","amount":50,"type":"DEBIT"}
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/analytics/summary").header(AUTH, bearer(alice))
                        .param("startDate", "01/03/2024").param("endDate", "31/03/2024"))
                .andExpect(jsonPath("$.data.transactionCount").value(4))
                .andExpect(jsonPath("$.data.totalExpenses").value(closeTo(350.0, 0.001), Double.class));
    }

    @Test
    void shouldRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/analytics/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analytics/by-category")).andExpect(status().isUnauthorized());
    }
}
